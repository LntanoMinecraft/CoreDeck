package com.lntano.coredeck.data

import com.lntano.coredeck.core.exec.CommandSpec
import com.lntano.coredeck.core.exec.ExecEvent
import com.lntano.coredeck.core.exec.ShellEngine
import com.lntano.coredeck.core.exec.ShellParsers
import com.lntano.coredeck.core.log.CoreDeckLogger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.onEach

/**
 * 5 步安全缓存清理仓库（1:1 复刻黑名单、FUSE 物理路径映射与 lsattr i/a 锁定跳过）。
 */
class CleanerRepository(
    private val shell: ShellEngine,
    private val logger: CoreDeckLogger? = null
) {
    fun streamCleanup(dryRun: Boolean): Flow<ExecEvent> {
        val dryFlag = if (dryRun) "1" else "0"
        val prefix = ShellParsers.CLEAN_SUMMARY_PREFIX

        val script = """
            DRY_RUN=$dryFlag
            ANR_DAYS=7
            TOMBSTONE_DAYS=14
            DROPBOX_DAYS=7
            TMP_DAYS=7
            VMDL_MINS=10080

            C_RESET=$(printf '\033[0m')
            C_BOLD=$(printf '\033[1m')
            C_DIM=$(printf '\033[2m')
            C_RED=$(printf '\033[31m')
            C_GREEN=$(printf '\033[32m')
            C_YELLOW=$(printf '\033[33m')
            C_CYAN=$(printf '\033[36m')
            C_BRED=$(printf '\033[1;31m')
            C_BGREEN=$(printf '\033[1;32m')
            C_BYELLOW=$(printf '\033[1;33m')
            C_BBLUE=$(printf '\033[1;34m')
            C_BCYAN=$(printf '\033[1;36m')

            HAS_LSATTR=0
            command -v lsattr >/dev/null 2>&1 && HAS_LSATTR=1

            is_protected_path() {
              case "${'$'}1" in
                ""|"/"|"/data"|"/sdcard"|"/storage"|"/storage/emulated"|"/storage/emulated/0") return 0 ;;
                /sdcard/DCIM*|/sdcard/Download*|/sdcard/Documents*|/sdcard/Pictures*|/sdcard/Music*|/sdcard/Movies*|/sdcard/Podcasts*|/sdcard/Ringtones*|/sdcard/Alarms*|/sdcard/Notifications*) return 0 ;;
                /storage/emulated/0/DCIM*|/storage/emulated/0/Download*|/storage/emulated/0/Documents*|/storage/emulated/0/Pictures*|/storage/emulated/0/Music*|/storage/emulated/0/Movies*|/storage/emulated/0/Podcasts*|/storage/emulated/0/Ringtones*|/storage/emulated/0/Alarms*|/storage/emulated/0/Notifications*) return 0 ;;
                /sdcard/Android/obb*|/sdcard/Android/media*|/storage/emulated/0/Android/obb*|/storage/emulated/0/Android/media*) return 0 ;;
                */files|*/files/*|*/databases|*/databases/*|*/shared_prefs|*/shared_prefs/*|*/no_backup|*/no_backup/*|*/lib|*/lib/*|*/code_cache|*/code_cache/*|*/app_*) return 0 ;;
              esac
              return 1
            }

            get_phys_path() {
              local in_path="${'$'}1"
              case "${'$'}in_path" in
                /sdcard/*)
                  local alt="/data/media/0/${'$'}{in_path#/sdcard/}"
                  if [ -e "${'$'}alt" ] || [ -L "${'$'}alt" ]; then printf "%s" "${'$'}alt"; return 0; fi
                  ;;
                /storage/emulated/0/*)
                  local alt="/data/media/0/${'$'}{in_path#/storage/emulated/0/}"
                  if [ -e "${'$'}alt" ] || [ -L "${'$'}alt" ]; then printf "%s" "${'$'}alt"; return 0; fi
                  ;;
              esac
              printf "%s" "${'$'}in_path"
            }

            is_self_immutable() {
              local target="${'$'}1"
              [ "${'$'}HAS_LSATTR" -eq 1 ] || return 1
              [ -L "${'$'}target" ] && return 1
              [ -e "${'$'}target" ] || return 1
              local phys_t attr_out
              phys_t=$(get_phys_path "${'$'}target")
              attr_out=$(lsattr -d "${'$'}phys_t" 2>/dev/null || lsattr -d "${'$'}target" 2>/dev/null)
              [ -z "${'$'}attr_out" ] && return 1
              printf "%s\n" "${'$'}attr_out" | awk 'NF >= 2 && ${'$'}1 ~ /^[-a-zA-Z]+${'$'}/ && ${'$'}1 ~ /-/ && ${'$'}1 ~ /[ia]/ {found=1; exit} END{exit !found}'
            }

            has_child_immutable() {
              local target="${'$'}1"
              [ "${'$'}HAS_LSATTR" -eq 1 ] || return 1
              [ -L "${'$'}target" ] && return 1
              [ -d "${'$'}target" ] || return 1
              local phys_t attr_out
              phys_t=$(get_phys_path "${'$'}target")
              attr_out=$(lsattr -R "${'$'}phys_t" 2>/dev/null || lsattr -R "${'$'}target" 2>/dev/null)
              [ -z "${'$'}attr_out" ] && return 1
              printf "%s\n" "${'$'}attr_out" | awk 'NF >= 2 && ${'$'}1 ~ /^[-a-zA-Z]+${'$'}/ && ${'$'}1 ~ /-/ && ${'$'}1 ~ /[ia]/ {found=1; exit} END{exit !found}'
            }

            clean_unlocked_children() {
              local parent_dir="${'$'}1"
              local sub_list sub_item
              sub_list=$(find "${'$'}parent_dir" -mindepth 1 -maxdepth 1 2>/dev/null)
              [ -z "${'$'}sub_list" ] && return 0
              while IFS= read -r sub_item; do
                [ -z "${'$'}sub_item" ] && continue
                if is_self_immutable "${'$'}sub_item"; then
                  continue
                elif [ -d "${'$'}sub_item" ] && [ ! -L "${'$'}sub_item" ] && has_child_immutable "${'$'}sub_item"; then
                  clean_unlocked_children "${'$'}sub_item"
                else
                  rm -rf -- "${'$'}sub_item" 2>/dev/null
                fi
              done <<EOF
${'$'}sub_list
EOF
            }

            CACHE_DIR_COUNT=0
            CACHE_ITEM_COUNT=0
            OLD_ITEM_COUNT=0
            SKIP_LOCKED_COUNT=0
            FAIL_COUNT=0

            if [ "${'$'}DRY_RUN" -eq 1 ]; then
              printf "%s\n" "${'$'}{C_BYELLOW}[Dry-Run] Preview only (no files deleted)${'$'}{C_RESET}"
            else
              printf "%s\n" "${'$'}{C_BGREEN}[Apply] Starting safe cleanup${'$'}{C_RESET}"
            fi

            BEFORE_KB=$(df -k /data 2>/dev/null | awk 'END{print ${'$'}4}')
            case "${'$'}BEFORE_KB" in ''|*[!0-9]*) BEFORE_KB=0 ;; esac
            printf "%s\n" "${'$'}{C_BCYAN}[*]${'$'}{C_RESET} Free /data before: ${'$'}{C_BOLD}${'$'}{BEFORE_KB} KB${'$'}{C_RESET}"

            clean_app_cache_dir() {
              local d="${'$'}1"
              [ -d "${'$'}d" ] || return 0
              if is_protected_path "${'$'}d"; then
                printf "%s\n" "  ${'$'}{C_BRED}[!] Blocked protected path:${'$'}{C_RESET} ${'$'}d" >&2
                FAIL_COUNT=${'$'}((FAIL_COUNT + 1))
                return 1
              fi
              case "${'$'}d" in
                */cache) ;;
                *)
                  printf "%s\n" "  ${'$'}{C_BRED}[!] Blocked invalid cache path:${'$'}{C_RESET} ${'$'}d" >&2
                  FAIL_COUNT=${'$'}((FAIL_COUNT + 1))
                  return 1
                  ;;
              esac

              local entries find_rc
              entries=$(find "${'$'}d" -mindepth 1 -maxdepth 1 2>&1)
              find_rc=${'$'}?
              if [ "${'$'}find_rc" -ne 0 ]; then
                printf "%s\n" "  ${'$'}{C_BRED}[!] Scan failed:${'$'}{C_RESET} ${'$'}d" >&2
                FAIL_COUNT=${'$'}((FAIL_COUNT + 1))
                return 1
              fi
              [ -z "${'$'}entries" ] && return 0

              CACHE_DIR_COUNT=${'$'}((CACHE_DIR_COUNT + 1))
              local del_cnt=0 skip_cnt=0 rem_cnt=0 item is_d name
              while IFS= read -r item; do
                [ -z "${'$'}item" ] && continue
                is_d=0
                [ -d "${'$'}item" ] && [ ! -L "${'$'}item" ] && is_d=1
                name=$(basename "${'$'}item")
                if is_self_immutable "${'$'}item"; then
                  skip_cnt=${'$'}((skip_cnt + 1))
                  SKIP_LOCKED_COUNT=${'$'}((SKIP_LOCKED_COUNT + 1))
                  printf "%s\n" "    ${'$'}{C_YELLOW}[-] Skipped (locked):${'$'}{C_RESET} ${'$'}name"
                  continue
                fi
                if [ "${'$'}is_d" -eq 1 ] && has_child_immutable "${'$'}item"; then
                  if [ "${'$'}DRY_RUN" -eq 0 ]; then
                    clean_unlocked_children "${'$'}item"
                  fi
                  skip_cnt=${'$'}((skip_cnt + 1))
                  SKIP_LOCKED_COUNT=${'$'}((SKIP_LOCKED_COUNT + 1))
                  printf "%s\n" "    ${'$'}{C_YELLOW}[-] Skipped dir (locked child):${'$'}{C_RESET} ${'$'}{C_BBLUE}${'$'}{name}/${'$'}{C_RESET}"
                  continue
                fi
                if [ "${'$'}DRY_RUN" -eq 1 ]; then
                  del_cnt=${'$'}((del_cnt + 1))
                  CACHE_ITEM_COUNT=${'$'}((CACHE_ITEM_COUNT + 1))
                else
                  rm -rf -- "${'$'}item" >/dev/null 2>&1
                  if [ ! -e "${'$'}item" ] && [ ! -L "${'$'}item" ]; then
                    del_cnt=${'$'}((del_cnt + 1))
                    CACHE_ITEM_COUNT=${'$'}((CACHE_ITEM_COUNT + 1))
                  else
                    rem_cnt=${'$'}((rem_cnt + 1))
                  fi
                fi
              done <<EOF
${'$'}entries
EOF
              if [ "${'$'}rem_cnt" -gt 0 ]; then
                FAIL_COUNT=${'$'}((FAIL_COUNT + 1))
                printf "%s\n" "  ${'$'}{C_BRED}[ERR]${'$'}{C_RESET} ${'$'}{C_CYAN}${'$'}{d}${'$'}{C_RESET} (ok=${'$'}del_cnt skip=${'$'}skip_cnt fail=${'$'}rem_cnt)" >&2
              elif [ "${'$'}DRY_RUN" -eq 1 ]; then
                printf "%s\n" "  ${'$'}{C_BYELLOW}[Preview]${'$'}{C_RESET} ${'$'}{C_CYAN}${'$'}{d}${'$'}{C_RESET} (items=${'$'}del_cnt skip=${'$'}skip_cnt)"
              else
                printf "%s\n" "  ${'$'}{C_BGREEN}[Clean]${'$'}{C_RESET} ${'$'}{C_CYAN}${'$'}{d}${'$'}{C_RESET} (ok=${'$'}del_cnt skip=${'$'}skip_cnt)"
              fi
            }

            # Step 1/5
            printf "\n%s\n" "${'$'}{C_BCYAN}[1/5]${'$'}{C_RESET} ${'$'}{C_BOLD}Package cache trim${'$'}{C_RESET}"
            if [ "${'$'}DRY_RUN" -eq 1 ]; then
              printf "%s\n" "  ${'$'}{C_BYELLOW}[Preview]${'$'}{C_RESET} Would call cmd package trim-caches 42949672960"
            else
              TRIM_DONE=0
              if command -v cmd >/dev/null 2>&1; then
                cmd package trim-caches 42949672960 >/dev/null 2>&1 && TRIM_DONE=1
                [ "${'$'}TRIM_DONE" -eq 1 ] && printf "%s\n" "  ${'$'}{C_BGREEN}[OK]${'$'}{C_RESET} cmd package trim-caches"
              fi
              if [ "${'$'}TRIM_DONE" -eq 0 ] && command -v pm >/dev/null 2>&1; then
                if pm trim-caches 42949672960 >/dev/null 2>&1; then
                  printf "%s\n" "  ${'$'}{C_BGREEN}[OK]${'$'}{C_RESET} pm trim-caches (fallback)"
                else
                  printf "%s\n" "  ${'$'}{C_BRED}[ERR]${'$'}{C_RESET} pm trim-caches failed" >&2
                  FAIL_COUNT=${'$'}((FAIL_COUNT + 1))
                fi
              fi
            fi

            # Step 2/5
            printf "\n%s\n" "${'$'}{C_BCYAN}[2/5]${'$'}{C_RESET} ${'$'}{C_BOLD}Multi-user internal cache${'$'}{C_RESET}"
            BEFORE_D=${'$'}CACHE_DIR_COUNT
            for d in /data/user/*/*/cache /data/user_de/*/*/cache; do
              [ -d "${'$'}d" ] || continue
              clean_app_cache_dir "${'$'}d"
            done
            [ "${'$'}CACHE_DIR_COUNT" -eq "${'$'}BEFORE_D" ] && printf "%s\n" "  ${'$'}{C_DIM}-> No non-empty internal cache directories${'$'}{C_RESET}"

            # Step 3/5
            printf "\n%s\n" "${'$'}{C_BCYAN}[3/5]${'$'}{C_RESET} ${'$'}{C_BOLD}External Android/data/*/cache${'$'}{C_RESET}"
            BEFORE_D=${'$'}CACHE_DIR_COUNT
            for d in /sdcard/Android/data/*/cache; do
              [ -d "${'$'}d" ] || continue
              clean_app_cache_dir "${'$'}d"
            done
            [ "${'$'}CACHE_DIR_COUNT" -eq "${'$'}BEFORE_D" ] && printf "%s\n" "  ${'$'}{C_DIM}-> No non-empty external cache directories${'$'}{C_RESET}"

            # Step 4/5
            printf "\n%s\n" "${'$'}{C_BCYAN}[4/5]${'$'}{C_RESET} ${'$'}{C_BOLD}Aged system logs & vmdl residuals${'$'}{C_RESET}"
            clean_old_top_files() {
              local sys_dir="${'$'}1"
              local days="${'$'}2"
              [ -d "${'$'}sys_dir" ] || { printf "%s\n" "  ${'$'}{C_DIM}[Skip] Missing: ${'$'}sys_dir${'$'}{C_RESET}"; return 0; }
              local matched f ok_c=0 sk_c=0 err_c=0
              matched=$(find "${'$'}sys_dir" -mindepth 1 -maxdepth 1 -type f -mtime +"${'$'}days" 2>/dev/null)
              [ -z "${'$'}matched" ] && { printf "%s\n" "  ${'$'}{C_DIM}[None] ${'$'}sys_dir (> ${'$'}days d)${'$'}{C_RESET}"; return 0; }
              while IFS= read -r f; do
                [ -z "${'$'}f" ] && continue
                if is_self_immutable "${'$'}f"; then
                  sk_c=${'$'}((sk_c + 1)); SKIP_LOCKED_COUNT=${'$'}((SKIP_LOCKED_COUNT + 1)); continue
                fi
                if [ "${'$'}DRY_RUN" -eq 1 ]; then
                  ok_c=${'$'}((ok_c + 1)); OLD_ITEM_COUNT=${'$'}((OLD_ITEM_COUNT + 1))
                else
                  rm -f -- "${'$'}f" >/dev/null 2>&1
                  if [ ! -e "${'$'}f" ]; then
                    ok_c=${'$'}((ok_c + 1)); OLD_ITEM_COUNT=${'$'}((OLD_ITEM_COUNT + 1))
                  else
                    err_c=${'$'}((err_c + 1))
                  fi
                fi
              done <<EOF
${'$'}matched
EOF
              [ "${'$'}err_c" -gt 0 ] && FAIL_COUNT=${'$'}((FAIL_COUNT + 1))
              printf "%s\n" "  ${'$'}{C_CYAN}${'$'}{sys_dir}${'$'}{C_RESET} (ok=${'$'}ok_c skip=${'$'}sk_c fail=${'$'}err_c)"
            }
            clean_old_top_files "/data/anr" "${'$'}ANR_DAYS"
            clean_old_top_files "/data/tombstones" "${'$'}TOMBSTONE_DAYS"
            clean_old_top_files "/data/system/dropbox" "${'$'}DROPBOX_DAYS"

            if [ -d "/data/app" ]; then
              vmdl=$(find /data/app -mindepth 1 -maxdepth 1 -type d -name 'vmdl*.tmp' -mmin +"${'$'}VMDL_MINS" 2>/dev/null)
              if [ -n "${'$'}vmdl" ]; then
                v_ok=0; v_err=0
                while IFS= read -r vd; do
                  [ -z "${'$'}vd" ] && continue
                  if [ "${'$'}DRY_RUN" -eq 1 ]; then
                    v_ok=${'$'}((v_ok + 1)); OLD_ITEM_COUNT=${'$'}((OLD_ITEM_COUNT + 1))
                  else
                    rm -rf -- "${'$'}vd" >/dev/null 2>&1
                    if [ ! -e "${'$'}vd" ]; then v_ok=${'$'}((v_ok + 1)); OLD_ITEM_COUNT=${'$'}((OLD_ITEM_COUNT + 1)); else v_err=${'$'}((v_err + 1)); fi
                  fi
                done <<EOF
${'$'}vmdl
EOF
                [ "${'$'}v_err" -gt 0 ] && FAIL_COUNT=${'$'}((FAIL_COUNT + 1))
                printf "%s\n" "  ${'$'}{C_CYAN}/data/app/vmdl*.tmp${'$'}{C_RESET} (ok=${'$'}v_ok fail=${'$'}v_err)"
              else
                printf "%s\n" "  ${'$'}{C_DIM}[None] /data/app/vmdl*.tmp${'$'}{C_RESET}"
              fi
            fi

            # Step 5/5
            printf "\n%s\n" "${'$'}{C_BCYAN}[5/5]${'$'}{C_RESET} ${'$'}{C_BOLD}Aged /data/local/tmp files${'$'}{C_RESET}"
            clean_old_top_files "/data/local/tmp" "${'$'}TMP_DAYS"

            [ "${'$'}DRY_RUN" -eq 0 ] && sync
            AFTER_KB=$(df -k /data 2>/dev/null | awk 'END{print ${'$'}4}')
            case "${'$'}AFTER_KB" in ''|*[!0-9]*) AFTER_KB=${'$'}BEFORE_KB ;; esac
            DIFF_KB=${'$'}((AFTER_KB - BEFORE_KB))
            [ "${'$'}DIFF_KB" -lt 0 ] && DIFF_KB=0
            [ "${'$'}DRY_RUN" -eq 1 ] && DIFF_KB=0
            printf "\n%s\n" "${'$'}{C_BCYAN}[*]${'$'}{C_RESET} Free /data after: ${'$'}{C_BOLD}${'$'}{AFTER_KB} KB${'$'}{C_RESET} (freed ~${'$'}((DIFF_KB / 1024)) MB)"
            printf "%s\n" "${prefix}${'$'}{DRY_RUN}|${'$'}{BEFORE_KB}|${'$'}{AFTER_KB}|${'$'}{DIFF_KB}|${'$'}{CACHE_DIR_COUNT}|${'$'}{CACHE_ITEM_COUNT}|${'$'}{OLD_ITEM_COUNT}|${'$'}{SKIP_LOCKED_COUNT}|${'$'}{FAIL_COUNT}"
            [ "${'$'}FAIL_COUNT" -gt 0 ] && exit 1
            exit 0
        """.trimIndent()
        val label = if (dryRun) "system.clean.preview" else "system.clean.apply"
        return shell.stream(CommandSpec(script, timeoutMs = 300_000L, label = label)).onEach { event ->
            when (event) {
                is ExecEvent.Stdout -> {
                    if (event.line.startsWith(prefix)) {
                        ShellParsers.parseCleanSummary(event.line)?.let { s ->
                            val msg = "Cleanup summary (dryRun=${s.dryRun}): freed=${s.freedKb}KB dirs=${s.cacheDirs} items=${s.cacheItems} old=${s.oldItems} locked=${s.skippedLocked} fail=${s.failedCount}"
                            if (s.failedCount > 0) {
                                logger?.warn(CoreDeckLogger.TAG_SYSTEM_CLEAN, msg)
                            } else {
                                logger?.info(CoreDeckLogger.TAG_SYSTEM_CLEAN, msg)
                            }
                        }
                    }
                }
                is ExecEvent.Exit -> {
                    if (event.code != 0) {
                        logger?.error(
                            CoreDeckLogger.TAG_SYSTEM_CLEAN,
                            "System cleanup exited with code ${event.code}",
                            exitCode = event.code
                        )
                    }
                }
                is ExecEvent.Stderr -> Unit
            }
        }
    }
}
