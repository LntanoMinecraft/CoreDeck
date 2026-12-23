package com.lntano.coredeck.data

import com.lntano.coredeck.core.exec.BackendTokens
import com.lntano.coredeck.core.exec.CommandSpec
import com.lntano.coredeck.core.exec.ExecEvent
import com.lntano.coredeck.core.exec.ShellEngine
import com.lntano.coredeck.core.exec.ShellEscaper
import kotlinx.coroutines.flow.Flow

/**
 * 槽位与启动镜像维护仓库（严格复现原脚本全部安全校验 + 独立临时目录回读校验）。
 * 备份命名：stock_ota_<slot>_<ts>.img / stock_current_<slot>_<ts>.img
 * 本地输出命名：boot_modified_<ts>.img
 */
class SlotRepository(
    private val shell: ShellEngine
) {
    private fun preamble(): String {
        val dir = BackendTokens.primaryDir
        val util = BackendTokens.utilScript
        val patch = BackendTokens.patchScript
        val bootTool = BackendTokens.bootToolPath
        val newBoot = BackendTokens.newBootImg
        val dl = BackendTokens.downloadDir
        val tmpDir = BackendTokens.tmpDir

        return """
            MDIR="$dir"
            export PATH="${'$'}MDIR:${'$'}PATH"
            export ASH_STANDALONE=1
            KEEP_NEW=0
            VERIFY_DIR="$tmpDir/.cd_verify_${'$'}${'$'}"

            cleanup_all() {
              if [ -d "${'$'}VERIFY_DIR" ]; then
                rm -rf "${'$'}VERIFY_DIR" 2>/dev/null
              fi
              if [ -x "$bootTool" ]; then
                (cd "${'$'}MDIR" && ./${BackendTokens.bootToolBin} cleanup >/dev/null 2>&1 && rm -f "${'$'}MDIR/config" 2>/dev/null)
              fi
              if [ "${'$'}KEEP_NEW" -eq 0 ]; then
                rm -f "$newBoot" 2>/dev/null
              fi
            }
            trap 'KEEP_NEW=0; cleanup_all; exit 130' INT TERM
            trap 'cleanup_all' EXIT

            if [ ! -d "${'$'}MDIR" ] || [ ! -r "$util" ] || [ ! -r "$patch" ] || [ ! -x "$bootTool" ]; then
              printf '\033[1;31m[ERR] Required tooling missing in %s\033[0m\n' "${'$'}MDIR" >&2
              exit 1
            fi

            . "$util"
            ui_print() {
              printf '  \033[2m|\033[0m %s\n' "${'$'}*"
            }
            for fn in get_flags find_boot_image flash_image; do
              if ! command -v "${'$'}fn" >/dev/null 2>&1; then
                printf '\033[1;31m[ERR] Missing helper function: %s\033[0m\n' "${'$'}fn" >&2
                exit 1
              fi
            done
            get_flags
            export KEEPVERITY KEEPFORCEENCRYPT RECOVERYMODE PATCHVBMETAFLAG IS64BIT LEGACYSAR
            CURRENT_SLOT=$(getprop ro.boot.slot_suffix 2>/dev/null)
            SLOT="${'$'}CURRENT_SLOT"

            check_free_space() {
              local target_dir="${'$'}1"
              local min_kb="${'$'}2"
              if [ ! -d "${'$'}target_dir" ]; then
                mkdir -p "${'$'}target_dir" 2>/dev/null || return 1
              fi
              local avail_kb
              avail_kb=$(df -k "${'$'}target_dir" 2>/dev/null | awk 'END { for (i=1; i<=NF; i++) if (${'$'}i ~ /%${'$'}/) { print ${'$'}(i-1); exit } }')
              case "${'$'}avail_kb" in
                ''|*[!0-9]*) return 0 ;;
              esac
              if [ "${'$'}avail_kb" -lt "${'$'}min_kb" ]; then
                printf '\033[1;31m[ERR] Insufficient space in %s (%s KB < %s KB)\033[0m\n' "${'$'}target_dir" "${'$'}avail_kb" "${'$'}min_kb" >&2
                return 1
              fi
              return 0
            }

            run_modify() {
              local target_input="${'$'}1"
              local rc=0
              KEEP_NEW=0
              rm -f "$newBoot"
              cd "${'$'}MDIR" || return 1
              ./${BackendTokens.bootToolBin} cleanup >/dev/null 2>&1
              if [ -x "$patch" ]; then
                "$patch" "${'$'}target_input"
                rc=${'$'}?
              else
                sh "$patch" "${'$'}target_input"
                rc=${'$'}?
              fi
              if [ "${'$'}rc" -ne 0 ] || [ ! -s "$newBoot" ]; then
                printf '\033[1;31m[ERR] Image processing failed (exit %d)\033[0m\n' "${'$'}rc" >&2
                rm -f "$newBoot"
                ./${BackendTokens.bootToolBin} cleanup >/dev/null 2>&1
                return 1
              fi
              return 0
            }

            verify_flashed_slot() {
              local dev="${'$'}1"
              printf '\033[1;36m>>> Verifying written partition in isolated directory...\033[0m\n'
              rm -rf "${'$'}VERIFY_DIR" 2>/dev/null
              mkdir -p "${'$'}VERIFY_DIR" || return 1
              (
                cd "${'$'}VERIFY_DIR" || exit 1
                "$bootTool" unpack "${'$'}dev" >/dev/null 2>&1 || exit 2
                if [ ! -f ramdisk.cpio ]; then
                  exit 3
                fi
                "$bootTool" cpio ramdisk.cpio test >/dev/null 2>&1
                local st=${'$'}?
                if [ "${'$'}((st & 3))" -eq 1 ]; then
                  exit 0
                fi
                exit 4
              )
              local vrc=${'$'}?
              rm -rf "${'$'}VERIFY_DIR" 2>/dev/null
              if [ "${'$'}vrc" -eq 0 ]; then
                printf '\033[1;32m[OK] Read-back verification passed.\033[0m\n'
                return 0
              fi
              printf '\033[1;33m[WARN] Read-back check returned code %d\033[0m\n' "${'$'}vrc" >&2
              return "${'$'}vrc"
            }

            DL_DIR="$dl"
        """.trimIndent()
    }

    /** 安装到未激活槽位（OTA 完成后重启前专用） */
    fun streamInstallInactiveSlot(): Flow<ExecEvent> {
        val script = buildString {
            appendLine(preamble())
            appendLine(
                """
                if [ -z "${'$'}CURRENT_SLOT" ]; then
                  printf '\033[1;31m[ERR] Device does not support A/B slots.\033[0m\n' >&2
                  exit 1
                fi
                if [ "${'$'}CURRENT_SLOT" = "_a" ]; then
                  TARGET_SLOT="_b"
                elif [ "${'$'}CURRENT_SLOT" = "_b" ]; then
                  TARGET_SLOT="_a"
                else
                  printf '\033[1;31m[ERR] Unknown current slot: %s\033[0m\n' "${'$'}CURRENT_SLOT" >&2
                  exit 1
                fi
                BOOTIMAGE=""
                SLOT="${'$'}TARGET_SLOT"
                find_boot_image
                SLOT="${'$'}CURRENT_SLOT"
                if [ -z "${'$'}BOOTIMAGE" ] || [ ! -b "${'$'}BOOTIMAGE" ]; then
                  printf '\033[1;31m[ERR] Invalid target block device: %s\033[0m\n' "${'$'}BOOTIMAGE" >&2
                  exit 1
                fi
                printf '\033[1;36m>>> Current slot: %s | Target slot: %s\033[0m\n' "${'$'}CURRENT_SLOT" "${'$'}TARGET_SLOT"
                printf '\033[1;36m>>> Target block device: %s\033[0m\n' "${'$'}BOOTIMAGE"
                check_free_space "${'$'}DL_DIR" 131072 || exit 1

                TS=$(date +%Y%m%d_%H%M%S)
                BACKUP_FILE="${'$'}DL_DIR/${BackendTokens.backupPrefixOta}${'$'}{TARGET_SLOT}_${'$'}{TS}.img"
                printf '\n\033[1;35m[1/4]\033[0m Backing up target slot to %s\n' "${'$'}BACKUP_FILE"
                dd if="${'$'}BOOTIMAGE" of="${'$'}BACKUP_FILE" bs=4096 conv=fsync
                dd_rc=${'$'}?
                sync
                if [ "${'$'}dd_rc" -ne 0 ] || [ ! -s "${'$'}BACKUP_FILE" ]; then
                  printf '\033[1;31m[ERR] Backup failed (exit %d). Aborted.\033[0m\n' "${'$'}dd_rc" >&2
                  rm -f "${'$'}BACKUP_FILE"
                  exit 1
                fi

                printf '\n\033[1;35m[2/4]\033[0m Unpacking and modifying target image...\n'
                SLOT="${'$'}TARGET_SLOT"
                run_modify "${'$'}BOOTIMAGE"
                prc=${'$'}?
                SLOT="${'$'}CURRENT_SLOT"
                if [ "${'$'}prc" -ne 0 ]; then
                  printf '\033[1;33m[INFO] Target slot untouched. Backup kept at %s\033[0m\n' "${'$'}BACKUP_FILE"
                  exit 1
                fi

                printf '\n\033[1;35m[3/4]\033[0m Writing modified image to %s...\n' "${'$'}BOOTIMAGE"
                flash_image "${BackendTokens.newBootImg}" "${'$'}BOOTIMAGE"
                frc=${'$'}?
                sync
                if [ "${'$'}frc" -ne 0 ]; then
                  KEEP_NEW=1
                  printf '\033[1;31m[ERR] Write failed (exit %d). Kept %s for diagnostics.\033[0m\n' "${'$'}frc" "${BackendTokens.newBootImg}" >&2
                  exit 1
                fi

                printf '\n\033[1;35m[4/4]\033[0m Checking written slot...\n'
                verify_flashed_slot "${'$'}BOOTIMAGE"
                vrc=${'$'}?
                if [ "${'$'}vrc" -ne 0 ]; then
                  KEEP_NEW=1
                  printf '\033[1;33m[WARN] Verification warning. Backup at %s\033[0m\n' "${'$'}BACKUP_FILE" >&2
                  exit 1
                fi
                rm -f "${BackendTokens.newBootImg}"
                KEEP_NEW=0
                printf '\n\033[1;32m[OK] Inactive slot (%s) completed and verified.\033[0m\n' "${'$'}TARGET_SLOT"
                printf '\033[1;36m[INFO] Stock backup saved: %s\033[0m\n' "${'$'}BACKUP_FILE"
                """.trimIndent()
            )
        }
        return shell.stream(CommandSpec(script, timeoutMs = 300_000L))
    }

    /** 直接安装到当前活动槽位（救援/重刷） */
    fun streamInstallCurrentSlot(): Flow<ExecEvent> {
        val script = buildString {
            appendLine(preamble())
            appendLine(
                """
                BOOTIMAGE=""
                SLOT="${'$'}CURRENT_SLOT"
                find_boot_image
                if [ -z "${'$'}BOOTIMAGE" ] || [ ! -b "${'$'}BOOTIMAGE" ]; then
                  printf '\033[1;31m[ERR] Invalid current block device: %s\033[0m\n' "${'$'}BOOTIMAGE" >&2
                  exit 1
                fi
                printf '\033[1;36m>>> Current slot: %s | Device: %s\033[0m\n' "${'$'}{CURRENT_SLOT:-none}" "${'$'}BOOTIMAGE"
                check_free_space "${'$'}DL_DIR" 131072 || exit 1

                TS=$(date +%Y%m%d_%H%M%S)
                BACKUP_FILE="${'$'}DL_DIR/${BackendTokens.backupPrefixCur}${'$'}{CURRENT_SLOT}_${'$'}{TS}.img"
                printf '\n\033[1;35m[1/4]\033[0m Backing up current slot to %s\n' "${'$'}BACKUP_FILE"
                dd if="${'$'}BOOTIMAGE" of="${'$'}BACKUP_FILE" bs=4096 conv=fsync
                dd_rc=${'$'}?
                sync
                if [ "${'$'}dd_rc" -ne 0 ] || [ ! -s "${'$'}BACKUP_FILE" ]; then
                  printf '\033[1;31m[ERR] Backup failed (exit %d). Aborted.\033[0m\n' "${'$'}dd_rc" >&2
                  rm -f "${'$'}BACKUP_FILE"
                  exit 1
                fi

                printf '\n\033[1;35m[2/4]\033[0m Processing current image...\n'
                run_modify "${'$'}BOOTIMAGE" || exit 1

                printf '\n\033[1;35m[3/4]\033[0m Writing to %s...\n' "${'$'}BOOTIMAGE"
                flash_image "${BackendTokens.newBootImg}" "${'$'}BOOTIMAGE"
                frc=${'$'}?
                sync
                if [ "${'$'}frc" -ne 0 ]; then
                  KEEP_NEW=1
                  printf '\033[1;31m[ERR] Write failed (exit %d). Kept %s for diagnostics.\033[0m\n' "${'$'}frc" "${BackendTokens.newBootImg}" >&2
                  exit 1
                fi

                printf '\n\033[1;35m[4/4]\033[0m Verifying written slot...\n'
                verify_flashed_slot "${'$'}BOOTIMAGE"
                vrc=${'$'}?
                if [ "${'$'}vrc" -ne 0 ]; then
                  KEEP_NEW=1
                  printf '\033[1;33m[WARN] Verification warning. Backup at %s\033[0m\n' "${'$'}BACKUP_FILE" >&2
                  exit 1
                fi
                rm -f "${BackendTokens.newBootImg}"
                KEEP_NEW=0
                printf '\n\033[1;32m[OK] Current slot completed and verified.\033[0m\n'
                printf '\033[1;36m[INFO] Previous backup saved: %s\033[0m\n' "${'$'}BACKUP_FILE"
                """.trimIndent()
            )
        }
        return shell.stream(CommandSpec(script, timeoutMs = 300_000L))
    }

    /** 处理本地 SAF 选择的 .img 并导出到 /sdcard/Download/boot_modified_<timestamp>.img */
    fun streamModifyLocalImage(cachedImgPath: String): Flow<ExecEvent> {
        val quotedInput = ShellEscaper.quote(cachedImgPath)
        val script = buildString {
            appendLine(preamble())
            appendLine(
                """
                TARGET_IMG=$quotedInput
                if [ ! -f "${'$'}TARGET_IMG" ]; then
                  printf '\033[1;31m[ERR] Input image not found: %s\033[0m\n' "${'$'}TARGET_IMG" >&2
                  exit 1
                fi
                check_free_space "${'$'}DL_DIR" 131072 || exit 1

                printf '\n\033[1;35m[1/2]\033[0m Modifying local image...\n'
                run_modify "${'$'}TARGET_IMG" || exit 1

                TS=$(date +%Y%m%d_%H%M%S)
                OUT_IMG="${'$'}DL_DIR/${BackendTokens.modifiedPrefix}_${'$'}{TS}.img"
                printf '\n\033[1;35m[2/2]\033[0m Exporting to %s...\n' "${'$'}OUT_IMG"
                if cp -f "${BackendTokens.newBootImg}" "${'$'}OUT_IMG" && [ -s "${'$'}OUT_IMG" ]; then
                  sync
                  rm -f "${BackendTokens.newBootImg}"
                  KEEP_NEW=0
                  printf '\n\033[1;32m[OK] Exported: %s\033[0m\n' "${'$'}OUT_IMG"
                else
                  rm -f "${'$'}OUT_IMG" 2>/dev/null
                  KEEP_NEW=1
                  printf '\033[1;31m[ERR] Failed to export. Kept %s\033[0m\n' "${BackendTokens.newBootImg}" >&2
                  exit 1
                fi
                """.trimIndent()
            )
        }
        return shell.stream(CommandSpec(script, timeoutMs = 300_000L))
    }

    /** 还原当前槽位原厂镜像（兼容旧版 restore_imgs 与 SHA1 备份目录匹配） */
    fun streamRestoreStock(): Flow<ExecEvent> {
        val bootTool = BackendTokens.bootToolPath
        val cfgPath = BackendTokens.backupCfgPath
        val bPrefixA = BackendTokens.backupPrefixA
        val bPrefixB = BackendTokens.backupPrefixB

        val script = buildString {
            appendLine(preamble())
            appendLine(
                """
                BOOTIMAGE=""
                SLOT="${'$'}CURRENT_SLOT"
                find_boot_image
                if [ -z "${'$'}BOOTIMAGE" ] || [ ! -b "${'$'}BOOTIMAGE" ]; then
                  printf '\033[1;31m[ERR] Invalid current block device: %s\033[0m\n' "${'$'}BOOTIMAGE" >&2
                  exit 1
                fi
                printf '\033[1;36m>>> Inspecting SHA1 from %s...\033[0m\n' "${'$'}BOOTIMAGE"
                rm -rf "${'$'}VERIFY_DIR" 2>/dev/null
                mkdir -p "${'$'}VERIFY_DIR" || exit 1
                SHA1_VAL=$(
                  cd "${'$'}VERIFY_DIR" || exit 1
                  "$bootTool" unpack "${'$'}BOOTIMAGE" >/dev/null 2>&1 || exit 1
                  if [ -f ramdisk.cpio ]; then
                    "$bootTool" cpio ramdisk.cpio "extract $cfgPath config" >/dev/null 2>&1 || exit 1
                    grep "^SHA1=" config 2>/dev/null | head -n 1 | cut -d= -f2-
                  fi
                )
                rm -rf "${'$'}VERIFY_DIR" 2>/dev/null

                if [ -n "${'$'}SHA1_VAL" ] && command -v restore_imgs >/dev/null 2>&1; then
                  SHA1="${'$'}SHA1_VAL"
                  if restore_imgs; then
                    sync
                    printf '\n\033[1;32m[OK] Stock image restored via built-in handler.\033[0m\n'
                    printf '\033[1;31m[!] DO NOT REBOOT! Complete OTA first, then install to inactive slot.\033[0m\n'
                    exit 0
                  fi
                fi

                BACKUP_DIR=""
                if [ -n "${'$'}SHA1_VAL" ]; then
                  printf '\033[1;36m>>> Matched SHA1:\033[0m \033[1;33m%s\033[0m\n' "${'$'}SHA1_VAL"
                  if [ -d "${bPrefixA}${'$'}{SHA1_VAL}" ]; then
                    BACKUP_DIR="${bPrefixA}${'$'}{SHA1_VAL}"
                  elif [ -d "${bPrefixB}${'$'}{SHA1_VAL}" ]; then
                    BACKUP_DIR="${bPrefixB}${'$'}{SHA1_VAL}"
                  fi
                fi

                if [ -n "${'$'}BACKUP_DIR" ] && [ -f "${'$'}BACKUP_DIR/boot.img.gz" ]; then
                  printf '\033[1;32m>>> Found stock backup:\033[0m %s/boot.img.gz\n' "${'$'}BACKUP_DIR"
                  printf '\033[1;36m>>> Restoring to %s...\033[0m\n' "${'$'}BOOTIMAGE"
                  flash_image "${'$'}BACKUP_DIR/boot.img.gz" "${'$'}BOOTIMAGE"
                  rc=${'$'}?
                  sync
                  if [ "${'$'}rc" -eq 0 ]; then
                    printf '\n\033[1;32m[OK] Stock image restored.\033[0m\n'
                    printf '\033[1;31m[!] DO NOT REBOOT! Complete OTA first, then install to inactive slot.\033[0m\n'
                    exit 0
                  fi
                  printf '\033[1;31m[ERR] Restore flash failed (exit %d).\033[0m\n' "${'$'}rc" >&2
                  exit 1
                fi

                printf '\033[1;31m[ERR] No matching stock backup found for SHA1.\033[0m\n' >&2
                printf '\033[1;33m[TIP] Manual recovery: dd if=/sdcard/Download/<stock.img> of=%s bs=4096 conv=fsync\033[0m\n' "${'$'}BOOTIMAGE"
                exit 1
                """.trimIndent()
            )
        }
        return shell.stream(CommandSpec(script, timeoutMs = 300_000L))
    }
}
