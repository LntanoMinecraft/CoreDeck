package com.lntano.coredeck.data

import com.lntano.coredeck.core.exec.BackendTokens
import com.lntano.coredeck.core.exec.CommandSpec
import com.lntano.coredeck.core.exec.ExecEvent
import com.lntano.coredeck.core.exec.ShellEngine
import com.lntano.coredeck.domain.model.SocialAppScanState
import com.lntano.coredeck.domain.model.SocialAppTarget
import com.lntano.coredeck.domain.model.SocialCleanCategory
import com.lntano.coredeck.domain.model.SocialCleanSummary
import com.lntano.coredeck.domain.model.SocialScanReport
import kotlinx.coroutines.flow.Flow

/**
 * 社交应用（微信 / QQ）深度清理引擎（与系统 5 步安全缓存清理完全解耦）。
 *
 * 性能与安全保障：
 * - 外部路径扫描（`du -sk`）与清理统一优先走 `/data/media/0/` 物理路径绕过 FUSE，不存在时回退 `/sdcard/`。
 * - 目录清理采用单次 `lsattr -d` + 单次 `lsattr -R` 批量检测，避免在 `find` 循环中对小文件逐项 fork `lsattr`；
 *   无锁目录走 `find -exec rm -rf -- {} +` 批量快速清空内容，绝不删除父目录本身以保留 UID/GID 与 SELinux 上下文。
 * - 微信账号目录在 Shell 内按纯 POSIX `is_hex32` 动态匹配（32 位 `[0-9a-f]`），兼容多账号。
 * - 仅对本次实际勾选且已安装的目标应用执行 `am force-stop <pkg>`，只读扫描绝不强停任何应用。
 *
 * 绝对禁删白名单（代码注释 + Shell 运行时双重兜底，绝不触碰）：
 * - 微信（`com.tencent.mm`）：`EnMicroMsg.db*`、`shared_prefs`、`MicroMsg/systemInfo.cfg`、
 *   `MicroMsg/CompatibleInfo.cfg`、`files/mmkv`、`app_xweb_data`、`no_backup`、`files/wekit*`、
 *   `files/<runtime-zn-prefix>-*`、`message/media`、`image2`、`voice2`、`video`、`record`。
 * - QQ（`com.tencent.mobileqq`）：`databases/nt_db`、`databases/<QQ号>.db*`、`app_xwalk_*`、
 *   `app_libs`、`files/qqso`、`files/mmkv`、`shared_prefs`。
 */
class SocialCleanerEngine(
    private val shell: ShellEngine
) {
    /** 执行只读安装探测与分档体积扫描（走常驻短命令会话，脚本内严禁提前 exit 0） */
    suspend fun scan(): SocialScanReport {
        val result = shell.exec(CommandSpec(buildScanScript(), timeoutMs = 120_000L))
        if (!result.isSuccess && result.stdout.isBlank()) {
            return SocialScanReport()
        }
        return parseScanOutput(result.stdout, System.currentTimeMillis())
    }

    /** 流式执行勾选档位的深度清理（独立子进程，支持取消与 ANSI 彩色输出） */
    fun streamCleanup(selected: Set<SocialCleanCategory>): Flow<ExecEvent> {
        return shell.stream(CommandSpec(buildCleanupScript(selected), timeoutMs = 300_000L))
    }

    internal fun buildScanScript(): String {
        val d = '$'
        val znPattern = "*/files/${BackendTokens.znPrefix}-*"
        return """
            MM_PKG="com.tencent.mm"
            QQ_PKG="com.tencent.mobileqq"
            MM_BASE="/data/data/${d}MM_PKG"
            QQ_BASE="/data/data/${d}QQ_PKG"

            is_hex32() {
              local n="${d}1"
              [ "${d}{#n}" -eq 32 ] || return 1
              case "${d}n" in
                *[!0-9a-f]*) return 1 ;;
                *) return 0 ;;
              esac
            }

            resolve_ext_path() {
              local rel="${d}1"
              local phys="/data/media/0/${d}rel"
              if [ -e "${d}phys" ] || [ -L "${d}phys" ]; then
                printf "%s" "${d}phys"
              else
                printf "%s" "/sdcard/${d}rel"
              fi
            }

            is_social_protected_path() {
              case "${d}1" in
                ""|"/"|"/data"|"/data/data"|"/data/media"|"/data/media/0"|"/sdcard"|"/storage"|"/storage/emulated"|"/storage/emulated/0") return 0 ;;
                "/data/data/com.tencent.mm"|"/data/data/com.tencent.mobileqq") return 0 ;;
                */EnMicroMsg.db*|*/shared_prefs|*/shared_prefs/*|*/MicroMsg/systemInfo.cfg|*/MicroMsg/CompatibleInfo.cfg|*/files/mmkv|*/files/mmkv/*|*/app_xweb_data|*/app_xweb_data/*|*/no_backup|*/no_backup/*|*/files/wekit*|${znPattern}|*/message/media|*/message/media/*|*/image2|*/image2/*|*/voice2|*/voice2/*|*/video|*/video/*|*/record|*/record/*) return 0 ;;
                */databases/nt_db|*/databases/nt_db/*|*/databases/[0-9]*.db*|*/app_xwalk_*|*/app_libs|*/app_libs/*|*/files/qqso|*/files/qqso/*) return 0 ;;
              esac
              return 1
            }

            dir_content_kb() {
              local target="${d}1"
              [ -d "${d}target" ] && [ ! -L "${d}target" ] || { printf "0"; return 0; }
              is_social_protected_path "${d}target" && { printf "0"; return 0; }
              local first
              first=${d}(find "${d}target" -mindepth 1 -maxdepth 1 2>/dev/null | head -n 1)
              [ -z "${d}first" ] && { printf "0"; return 0; }
              local kb
              kb=${d}(du -sk "${d}target" 2>/dev/null | awk 'END{print ${d}1}')
              case "${d}kb" in ''|*[!0-9]*) kb=0 ;; esac
              printf "%s" "${d}kb"
            }

            glob_files_kb() {
              local parent="${d}1"
              local pat="${d}2"
              [ -d "${d}parent" ] && [ ! -L "${d}parent" ] || { printf "0"; return 0; }
              local kb
              kb=${d}(find "${d}parent" -mindepth 1 -maxdepth 1 -name "${d}pat" -exec du -sk {} + 2>/dev/null | awk '{s+=${d}1} END{print s+0}')
              case "${d}kb" in ''|*[!0-9]*) kb=0 ;; esac
              printf "%s" "${d}kb"
            }

            MM_INST=0
            MM_ACC=0
            MM_BASIC_KB=0
            MM_ONDEMAND_KB=0
            MM_REBUILD_KB=0

            if [ -d "${d}MM_BASE" ]; then
              MM_INST=1
              MM_EXT_XLOG=${d}(resolve_ext_path "Android/data/com.tencent.mm/MicroMsg/xlog")
              MM_BASIC_KB=${d}((MM_BASIC_KB + ${d}(dir_content_kb "${d}MM_BASE/files/xlog")))
              MM_BASIC_KB=${d}((MM_BASIC_KB + ${d}(dir_content_kb "${d}MM_BASE/cache")))
              MM_BASIC_KB=${d}((MM_BASIC_KB + ${d}(dir_content_kb "${d}MM_BASE/code_cache")))
              MM_BASIC_KB=${d}((MM_BASIC_KB + ${d}(dir_content_kb "${d}MM_EXT_XLOG")))

              MM_ONDEMAND_KB=${d}((MM_ONDEMAND_KB + ${d}(dir_content_kb "${d}MM_BASE/files/public/xlab")))
              MM_ONDEMAND_KB=${d}((MM_ONDEMAND_KB + ${d}(dir_content_kb "${d}MM_BASE/files/public/websearch")))
              MM_ONDEMAND_KB=${d}((MM_ONDEMAND_KB + ${d}(dir_content_kb "${d}MM_BASE/files/public/box")))

              MM_REBUILD_KB=${d}((MM_REBUILD_KB + ${d}(dir_content_kb "${d}MM_BASE/MicroMsg/emoji")))

              if [ -d "${d}MM_BASE/MicroMsg" ]; then
                for acc in "${d}MM_BASE/MicroMsg"/*; do
                  [ -d "${d}acc" ] && [ ! -L "${d}acc" ] || continue
                  acc_name=${d}(basename "${d}acc")
                  is_hex32 "${d}acc_name" || continue
                  MM_ACC=${d}((MM_ACC + 1))
                  MM_BASIC_KB=${d}((MM_BASIC_KB + ${d}(dir_content_kb "${d}acc/cdn")))
                  MM_BASIC_KB=${d}((MM_BASIC_KB + ${d}(dir_content_kb "${d}acc/c2c_temp")))
                  MM_BASIC_KB=${d}((MM_BASIC_KB + ${d}(dir_content_kb "${d}acc/avatar")))
                  MM_REBUILD_KB=${d}((MM_REBUILD_KB + ${d}(glob_files_kb "${d}acc" "FTS5IndexMicroMsg_encrypt.db*")))
                  MM_REBUILD_KB=${d}((MM_REBUILD_KB + ${d}(dir_content_kb "${d}acc/emoji")))
                done
              fi
            fi

            QQ_INST=0
            QQ_BASIC_KB=0
            QQ_MEDIA_KB=0
            QQ_EMOJI_KB=0

            if [ -d "${d}QQ_BASE" ]; then
              QQ_INST=1
              QQ_EXT_TC=${d}(resolve_ext_path "Android/data/com.tencent.mobileqq/files/tencent")
              QQ_EXT_PIC=${d}(resolve_ext_path "Android/data/com.tencent.mobileqq/Tencent/MobileQQ/chatpic")
              QQ_EXT_SV=${d}(resolve_ext_path "Android/data/com.tencent.mobileqq/Tencent/MobileQQ/shortvideo")

              QQ_BASIC_KB=${d}((QQ_BASIC_KB + ${d}(dir_content_kb "${d}QQ_BASE/cache")))
              QQ_BASIC_KB=${d}((QQ_BASIC_KB + ${d}(glob_files_kb "${d}QQ_BASE/databases" "beacon_db_*")))
              QQ_BASIC_KB=${d}((QQ_BASIC_KB + ${d}(glob_files_kb "${d}QQ_BASE/databases" "argus_db_release_v6*")))
              QQ_BASIC_KB=${d}((QQ_BASIC_KB + ${d}(glob_files_kb "${d}QQ_BASE/databases" "bugly_db_*")))
              QQ_BASIC_KB=${d}((QQ_BASIC_KB + ${d}(dir_content_kb "${d}QQ_BASE/files/ZRes")))
              QQ_BASIC_KB=${d}((QQ_BASIC_KB + ${d}(dir_content_kb "${d}QQ_BASE/files/files/vas_material_folder")))
              QQ_BASIC_KB=${d}((QQ_BASIC_KB + ${d}(dir_content_kb "${d}QQ_EXT_TC")))

              QQ_MEDIA_KB=${d}((QQ_MEDIA_KB + ${d}(dir_content_kb "${d}QQ_EXT_PIC")))
              QQ_MEDIA_KB=${d}((QQ_MEDIA_KB + ${d}(dir_content_kb "${d}QQ_EXT_SV")))

              QQ_EMOJI_KB=${d}((QQ_EMOJI_KB + ${d}(dir_content_kb "${d}QQ_BASE/files/emoji")))
            fi

            printf "MM_INST=%s\n" "${d}MM_INST"
            printf "MM_ACC=%s\n" "${d}MM_ACC"
            printf "CAT_WECHAT_BASIC=%s\n" "${d}MM_BASIC_KB"
            printf "CAT_WECHAT_ONDEMAND=%s\n" "${d}MM_ONDEMAND_KB"
            printf "CAT_WECHAT_REBUILDABLE=%s\n" "${d}MM_REBUILD_KB"
            printf "QQ_INST=%s\n" "${d}QQ_INST"
            printf "CAT_QQ_BASIC=%s\n" "${d}QQ_BASIC_KB"
            printf "CAT_QQ_MEDIA=%s\n" "${d}QQ_MEDIA_KB"
            printf "CAT_QQ_EMOJI=%s\n" "${d}QQ_EMOJI_KB"
        """.trimIndent()
    }

    internal fun buildCleanupScript(selected: Set<SocialCleanCategory>): String {
        val d = '$'
        val znPattern = "*/files/${BackendTokens.znPrefix}-*"
        val selMmBasic = if (SocialCleanCategory.WECHAT_BASIC in selected) "1" else "0"
        val selMmOnDemand = if (SocialCleanCategory.WECHAT_ONDEMAND in selected) "1" else "0"
        val selMmRebuild = if (SocialCleanCategory.WECHAT_REBUILDABLE in selected) "1" else "0"
        val selQqBasic = if (SocialCleanCategory.QQ_BASIC in selected) "1" else "0"
        val selQqMedia = if (SocialCleanCategory.QQ_MEDIA in selected) "1" else "0"
        val selQqEmoji = if (SocialCleanCategory.QQ_EMOJI in selected) "1" else "0"
        val stopWechat = if (selected.any { it.app == SocialAppTarget.WECHAT }) "1" else "0"
        val stopQq = if (selected.any { it.app == SocialAppTarget.QQ }) "1" else "0"

        return """
            SEL_MM_BASIC=$selMmBasic
            SEL_MM_ONDEMAND=$selMmOnDemand
            SEL_MM_REBUILD=$selMmRebuild
            SEL_QQ_BASIC=$selQqBasic
            SEL_QQ_MEDIA=$selQqMedia
            SEL_QQ_EMOJI=$selQqEmoji
            NEED_STOP_MM=$stopWechat
            NEED_STOP_QQ=$stopQq

            MM_PKG="com.tencent.mm"
            QQ_PKG="com.tencent.mobileqq"
            MM_BASE="/data/data/${d}MM_PKG"
            QQ_BASE="/data/data/${d}QQ_PKG"

            C_RESET=${d}(printf '\033[0m')
            C_BOLD=${d}(printf '\033[1m')
            C_DIM=${d}(printf '\033[2m')
            C_GREEN=${d}(printf '\033[32m')
            C_YELLOW=${d}(printf '\033[33m')
            C_CYAN=${d}(printf '\033[36m')
            C_BRED=${d}(printf '\033[1;31m')
            C_BGREEN=${d}(printf '\033[1;32m')
            C_BYELLOW=${d}(printf '\033[1;33m')
            C_BCYAN=${d}(printf '\033[1;36m')

            NL=${d}(printf '\nX')
            NL=${d}{NL%X}
            HAS_LSATTR=0
            command -v lsattr >/dev/null 2>&1 && HAS_LSATTR=1

            CLEANED_ITEMS=0
            SKIP_LOCKED_COUNT=0
            FAIL_COUNT=0
            STOPPED_APPS=""

            is_hex32() {
              local n="${d}1"
              [ "${d}{#n}" -eq 32 ] || return 1
              case "${d}n" in
                *[!0-9a-f]*) return 1 ;;
                *) return 0 ;;
              esac
            }

            resolve_ext_path() {
              local rel="${d}1"
              local phys="/data/media/0/${d}rel"
              if [ -e "${d}phys" ] || [ -L "${d}phys" ]; then
                printf "%s" "${d}phys"
              else
                printf "%s" "/sdcard/${d}rel"
              fi
            }

            is_social_protected_path() {
              case "${d}1" in
                ""|"/"|"/data"|"/data/data"|"/data/media"|"/data/media/0"|"/sdcard"|"/storage"|"/storage/emulated"|"/storage/emulated/0") return 0 ;;
                "/data/data/com.tencent.mm"|"/data/data/com.tencent.mobileqq") return 0 ;;
                */EnMicroMsg.db*|*/shared_prefs|*/shared_prefs/*|*/MicroMsg/systemInfo.cfg|*/MicroMsg/CompatibleInfo.cfg|*/files/mmkv|*/files/mmkv/*|*/app_xweb_data|*/app_xweb_data/*|*/no_backup|*/no_backup/*|*/files/wekit*|${znPattern}|*/message/media|*/message/media/*|*/image2|*/image2/*|*/voice2|*/voice2/*|*/video|*/video/*|*/record|*/record/*) return 0 ;;
                */databases/nt_db|*/databases/nt_db/*|*/databases/[0-9]*.db*|*/app_xwalk_*|*/app_libs|*/app_libs/*|*/files/qqso|*/files/qqso/*) return 0 ;;
              esac
              return 1
            }

            is_dir_locked_self() {
              local target="${d}1"
              [ "${d}HAS_LSATTR" -eq 1 ] || return 1
              local attr_out
              attr_out=${d}(lsattr -d "${d}target" 2>/dev/null)
              [ -z "${d}attr_out" ] && return 1
              printf "%s\n" "${d}attr_out" | awk 'NF >= 2 && ${d}1 ~ /^[-a-zA-Z]+${d}/ && ${d}1 ~ /-/ && ${d}1 ~ /[ia]/ {found=1; exit} END{exit !found}'
            }

            # 使用预取的整树锁定列表在纯 Shell 内递归跳过锁定项，零额外 lsattr fork
            clean_with_locked_blob() {
              local parent_dir="${d}1"
              local locked_blob="${d}2"
              local sub_list sub_item
              sub_list=${d}(find "${d}parent_dir" -mindepth 1 -maxdepth 1 2>/dev/null)
              [ -z "${d}sub_list" ] && return 0
              while IFS= read -r sub_item; do
                [ -z "${d}sub_item" ] && continue
                if is_social_protected_path "${d}sub_item"; then
                  continue
                fi
                case "${d}locked_blob" in
                  *"${d}{NL}${d}{sub_item}${d}{NL}"*)
                    SKIP_LOCKED_COUNT=${d}((SKIP_LOCKED_COUNT + 1))
                    printf "%s\n" "    ${d}{C_YELLOW}[-] Skipped (locked):${d}{C_RESET} ${d}sub_item"
                    continue
                    ;;
                  *"${d}{NL}${d}{sub_item}/"*)
                    if [ -d "${d}sub_item" ] && [ ! -L "${d}sub_item" ]; then
                      SKIP_LOCKED_COUNT=${d}((SKIP_LOCKED_COUNT + 1))
                      printf "%s\n" "    ${d}{C_YELLOW}[-] Descend (locked child):${d}{C_RESET} ${d}sub_item/"
                      clean_with_locked_blob "${d}sub_item" "${d}locked_blob"
                      continue
                    fi
                    ;;
                esac
                rm -rf -- "${d}sub_item" >/dev/null 2>&1
                if [ ! -e "${d}sub_item" ] && [ ! -L "${d}sub_item" ]; then
                  CLEANED_ITEMS=${d}((CLEANED_ITEMS + 1))
                else
                  FAIL_COUNT=${d}((FAIL_COUNT + 1))
                fi
              done <<EOF
${d}sub_list
EOF
            }

            # 仅清空目录子项，绝不删除父目录本身（保留 UID/GID 与 SELinux 上下文）
            clean_dir_contents() {
              local dir="${d}1"
              [ -d "${d}dir" ] && [ ! -L "${d}dir" ] || return 0
              if is_social_protected_path "${d}dir"; then
                printf "%s\n" "  ${d}{C_BRED}[!] Blocked protected path:${d}{C_RESET} ${d}dir" >&2
                FAIL_COUNT=${d}((FAIL_COUNT + 1))
                return 1
              fi
              local first
              first=${d}(find "${d}dir" -mindepth 1 -maxdepth 1 2>/dev/null | head -n 1)
              if [ -z "${d}first" ]; then
                printf "%s\n" "  ${d}{C_DIM}[Empty] ${d}dir${d}{C_RESET}"
                return 0
              fi
              if is_dir_locked_self "${d}dir"; then
                SKIP_LOCKED_COUNT=${d}((SKIP_LOCKED_COUNT + 1))
                printf "%s\n" "  ${d}{C_YELLOW}[-] Skipped locked dir:${d}{C_RESET} ${d}dir"
                return 0
              fi

              local locked_raw=""
              if [ "${d}HAS_LSATTR" -eq 1 ]; then
                locked_raw=${d}(lsattr -R "${d}dir" 2>/dev/null | awk 'NF >= 2 && ${d}1 ~ /^[-a-zA-Z]+${d}/ && ${d}1 ~ /-/ && ${d}1 ~ /[ia]/ { sub(/^[^ \t]+[ \t]+/, ""); print }')
              fi

              if [ -z "${d}locked_raw" ]; then
                local before_cnt rem_cnt
                before_cnt=${d}(find "${d}dir" -mindepth 1 -maxdepth 1 2>/dev/null | wc -l | awk '{print ${d}1}')
                case "${d}before_cnt" in ''|*[!0-9]*) before_cnt=0 ;; esac
                find "${d}dir" -mindepth 1 -maxdepth 1 -exec rm -rf -- {} + >/dev/null 2>&1
                rem_cnt=${d}(find "${d}dir" -mindepth 1 -maxdepth 1 2>/dev/null | wc -l | awk '{print ${d}1}')
                case "${d}rem_cnt" in ''|*[!0-9]*) rem_cnt=0 ;; esac
                if [ "${d}rem_cnt" -eq 0 ]; then
                  CLEANED_ITEMS=${d}((CLEANED_ITEMS + before_cnt))
                  printf "%s\n" "  ${d}{C_BGREEN}[Clean]${d}{C_RESET} ${d}{C_CYAN}${d}dir/*${d}{C_RESET} (items=${d}before_cnt)"
                else
                  local ok_cnt=${d}((before_cnt - rem_cnt))
                  [ "${d}ok_cnt" -lt 0 ] && ok_cnt=0
                  CLEANED_ITEMS=${d}((CLEANED_ITEMS + ok_cnt))
                  FAIL_COUNT=${d}((FAIL_COUNT + 1))
                  printf "%s\n" "  ${d}{C_BRED}[Partial]${d}{C_RESET} ${d}{C_CYAN}${d}dir/*${d}{C_RESET} (ok=${d}ok_cnt rem=${d}rem_cnt)" >&2
                fi
              else
                printf "%s\n" "  ${d}{C_BYELLOW}[Guarded]${d}{C_RESET} ${d}{C_CYAN}${d}dir/*${d}{C_RESET} (locked flags detected)"
                clean_with_locked_blob "${d}dir" "${d}{NL}${d}{locked_raw}${d}{NL}"
              fi
            }

            # 按前缀精准清理文件（单次 lsattr -d 批量检查，绝不逐文件 fork）
            clean_glob_prefix() {
              local parent="${d}1"
              local pat="${d}2"
              [ -d "${d}parent" ] && [ ! -L "${d}parent" ] || return 0
              if is_dir_locked_self "${d}parent"; then
                SKIP_LOCKED_COUNT=${d}((SKIP_LOCKED_COUNT + 1))
                printf "%s\n" "  ${d}{C_YELLOW}[-] Skipped locked parent:${d}{C_RESET} ${d}parent"
                return 0
              fi
              local matched
              matched=${d}(find "${d}parent" -mindepth 1 -maxdepth 1 -name "${d}pat" 2>/dev/null)
              [ -z "${d}matched" ] && { printf "%s\n" "  ${d}{C_DIM}[None] ${d}parent/${d}pat${d}{C_RESET}"; return 0; }

              local locked_raw=""
              if [ "${d}HAS_LSATTR" -eq 1 ]; then
                locked_raw=${d}(find "${d}parent" -mindepth 1 -maxdepth 1 -name "${d}pat" -exec lsattr -d {} + 2>/dev/null | awk 'NF >= 2 && ${d}1 ~ /^[-a-zA-Z]+${d}/ && ${d}1 ~ /-/ && ${d}1 ~ /[ia]/ { sub(/^[^ \t]+[ \t]+/, ""); print }')
              fi
              local locked_blob="${d}{NL}${d}{locked_raw}${d}{NL}"
              local ok_c=0 sk_c=0 err_c=0 item
              while IFS= read -r item; do
                [ -z "${d}item" ] && continue
                if is_social_protected_path "${d}item"; then
                  printf "%s\n" "  ${d}{C_BRED}[!] Blocked protected item:${d}{C_RESET} ${d}item" >&2
                  FAIL_COUNT=${d}((FAIL_COUNT + 1))
                  continue
                fi
                case "${d}locked_blob" in
                  *"${d}{NL}${d}{item}${d}{NL}"*)
                    sk_c=${d}((sk_c + 1))
                    SKIP_LOCKED_COUNT=${d}((SKIP_LOCKED_COUNT + 1))
                    continue
                    ;;
                esac
                rm -rf -- "${d}item" >/dev/null 2>&1
                if [ ! -e "${d}item" ] && [ ! -L "${d}item" ]; then
                  ok_c=${d}((ok_c + 1))
                  CLEANED_ITEMS=${d}((CLEANED_ITEMS + 1))
                else
                  err_c=${d}((err_c + 1))
                fi
              done <<EOF
${d}matched
EOF
              [ "${d}err_c" -gt 0 ] && FAIL_COUNT=${d}((FAIL_COUNT + 1))
              printf "%s\n" "  ${d}{C_BGREEN}[Clean]${d}{C_RESET} ${d}{C_CYAN}${d}parent/${d}pat${d}{C_RESET} (ok=${d}ok_c skip=${d}sk_c fail=${d}err_c)"
            }

            append_stopped() {
              if [ -z "${d}STOPPED_APPS" ]; then
                STOPPED_APPS="${d}1"
              else
                STOPPED_APPS="${d}{STOPPED_APPS},${d}1"
              fi
            }

            printf "%s\n" "${d}{C_BGREEN}[Apply] Starting social app deep cleanup${d}{C_RESET}"
            BEFORE_KB=${d}(df -k /data 2>/dev/null | awk 'END{print ${d}4}')
            case "${d}BEFORE_KB" in ''|*[!0-9]*) BEFORE_KB=0 ;; esac
            printf "%s\n" "${d}{C_BCYAN}[*]${d}{C_RESET} Free /data before: ${d}{C_BOLD}${d}{BEFORE_KB} KB${d}{C_RESET}"

            # 微信（仅在勾选且已安装时强停与清理）
            if [ "${d}NEED_STOP_MM" -eq 1 ] && [ -d "${d}MM_BASE" ]; then
              printf "\n%s\n" "${d}{C_BCYAN}[WeChat]${d}{C_RESET} ${d}{C_BOLD}Force-stopping ${d}MM_PKG${d}{C_RESET}"
              am force-stop "${d}MM_PKG" >/dev/null 2>&1
              append_stopped "${d}MM_PKG"

              MM_ACCS=""
              if [ -d "${d}MM_BASE/MicroMsg" ]; then
                for acc in "${d}MM_BASE/MicroMsg"/*; do
                  [ -d "${d}acc" ] && [ ! -L "${d}acc" ] || continue
                  acc_name=${d}(basename "${d}acc")
                  is_hex32 "${d}acc_name" || continue
                  if [ -z "${d}MM_ACCS" ]; then MM_ACCS="${d}acc"; else MM_ACCS="${d}{MM_ACCS}${d}{NL}${d}acc"; fi
                done
              fi

              if [ "${d}SEL_MM_BASIC" -eq 1 ]; then
                printf "%s\n" "${d}{C_GREEN}[WeChat / Basic]${d}{C_RESET}"
                clean_dir_contents "${d}MM_BASE/files/xlog"
                if [ -n "${d}MM_ACCS" ]; then
                  while IFS= read -r acc; do
                    [ -z "${d}acc" ] && continue
                    clean_dir_contents "${d}acc/cdn"
                    clean_dir_contents "${d}acc/c2c_temp"
                    clean_dir_contents "${d}acc/avatar"
                  done <<EOF
${d}MM_ACCS
EOF
                fi
                clean_dir_contents "${d}MM_BASE/cache"
                clean_dir_contents "${d}MM_BASE/code_cache"
                MM_EXT_XLOG=${d}(resolve_ext_path "Android/data/com.tencent.mm/MicroMsg/xlog")
                clean_dir_contents "${d}MM_EXT_XLOG"
              fi

              if [ "${d}SEL_MM_ONDEMAND" -eq 1 ]; then
                printf "%s\n" "${d}{C_GREEN}[WeChat / On-demand]${d}{C_RESET}"
                clean_dir_contents "${d}MM_BASE/files/public/xlab"
                clean_dir_contents "${d}MM_BASE/files/public/websearch"
                clean_dir_contents "${d}MM_BASE/files/public/box"
              fi

              if [ "${d}SEL_MM_REBUILD" -eq 1 ]; then
                printf "%s\n" "${d}{C_BYELLOW}[WeChat / Rebuildable]${d}{C_RESET}"
                if [ -n "${d}MM_ACCS" ]; then
                  while IFS= read -r acc; do
                    [ -z "${d}acc" ] && continue
                    clean_glob_prefix "${d}acc" "FTS5IndexMicroMsg_encrypt.db*"
                    clean_dir_contents "${d}acc/emoji"
                  done <<EOF
${d}MM_ACCS
EOF
                fi
                clean_dir_contents "${d}MM_BASE/MicroMsg/emoji"
              fi
            elif [ "${d}NEED_STOP_MM" -eq 1 ]; then
              printf "\n%s\n" "${d}{C_DIM}[Skip] ${d}MM_PKG not installed${d}{C_RESET}"
            fi

            # QQ（仅在勾选且已安装时强停与清理）
            if [ "${d}NEED_STOP_QQ" -eq 1 ] && [ -d "${d}QQ_BASE" ]; then
              printf "\n%s\n" "${d}{C_BCYAN}[QQ]${d}{C_RESET} ${d}{C_BOLD}Force-stopping ${d}QQ_PKG${d}{C_RESET}"
              am force-stop "${d}QQ_PKG" >/dev/null 2>&1
              append_stopped "${d}QQ_PKG"

              if [ "${d}SEL_QQ_BASIC" -eq 1 ]; then
                printf "%s\n" "${d}{C_GREEN}[QQ / Basic]${d}{C_RESET}"
                clean_dir_contents "${d}QQ_BASE/cache"
                clean_glob_prefix "${d}QQ_BASE/databases" "beacon_db_*"
                clean_glob_prefix "${d}QQ_BASE/databases" "argus_db_release_v6*"
                clean_glob_prefix "${d}QQ_BASE/databases" "bugly_db_*"
                clean_dir_contents "${d}QQ_BASE/files/ZRes"
                clean_dir_contents "${d}QQ_BASE/files/files/vas_material_folder"
                QQ_EXT_TC=${d}(resolve_ext_path "Android/data/com.tencent.mobileqq/files/tencent")
                clean_dir_contents "${d}QQ_EXT_TC"
              fi

              if [ "${d}SEL_QQ_MEDIA" -eq 1 ]; then
                printf "%s\n" "${d}{C_BYELLOW}[QQ / Media cache]${d}{C_RESET}"
                QQ_EXT_PIC=${d}(resolve_ext_path "Android/data/com.tencent.mobileqq/Tencent/MobileQQ/chatpic")
                QQ_EXT_SV=${d}(resolve_ext_path "Android/data/com.tencent.mobileqq/Tencent/MobileQQ/shortvideo")
                clean_dir_contents "${d}QQ_EXT_PIC"
                clean_dir_contents "${d}QQ_EXT_SV"
              fi

              if [ "${d}SEL_QQ_EMOJI" -eq 1 ]; then
                printf "%s\n" "${d}{C_BYELLOW}[QQ / Emoji cache]${d}{C_RESET}"
                clean_dir_contents "${d}QQ_BASE/files/emoji"
              fi
            elif [ "${d}NEED_STOP_QQ" -eq 1 ]; then
              printf "\n%s\n" "${d}{C_DIM}[Skip] ${d}QQ_PKG not installed${d}{C_RESET}"
            fi

            sync
            AFTER_KB=${d}(df -k /data 2>/dev/null | awk 'END{print ${d}4}')
            case "${d}AFTER_KB" in ''|*[!0-9]*) AFTER_KB=${d}BEFORE_KB ;; esac
            DIFF_KB=${d}((AFTER_KB - BEFORE_KB))
            [ "${d}DIFF_KB" -lt 0 ] && DIFF_KB=0
            printf "\n%s\n" "${d}{C_BCYAN}[*]${d}{C_RESET} Free /data after: ${d}{C_BOLD}${d}{AFTER_KB} KB${d}{C_RESET} (freed ~${d}((DIFF_KB / 1024)) MB, items=${d}CLEANED_ITEMS, locked=${d}SKIP_LOCKED_COUNT, fail=${d}FAIL_COUNT)"
            printf "%s\n" "${SOCIAL_SUMMARY_PREFIX}${d}{BEFORE_KB}|${d}{AFTER_KB}|${d}{DIFF_KB}|${d}{CLEANED_ITEMS}|${d}{SKIP_LOCKED_COUNT}|${d}{FAIL_COUNT}|${d}{STOPPED_APPS}"
            [ "${d}FAIL_COUNT" -gt 0 ] && exit 1
            exit 0
        """.trimIndent()
    }

    companion object {
        const val SOCIAL_SUMMARY_PREFIX = "__CD_SOCIAL_SUM__|"

        /** 解析只读扫描键值输出 */
        fun parseScanOutput(stdout: String, nowMs: Long = 0L): SocialScanReport {
            val map = HashMap<String, String>()
            stdout.lineSequence().forEach { raw ->
                val line = raw.trim()
                val eq = line.indexOf('=')
                if (eq > 0) {
                    val key = line.substring(0, eq).trim()
                    val value = line.substring(eq + 1).trim()
                    map[key] = value
                }
            }

            fun kbToBytes(key: String): Long = (map[key]?.toLongOrNull() ?: 0L).coerceAtLeast(0L) * 1024L

            val mmInstalled = map["MM_INST"] == "1"
            val mmAccounts = (map["MM_ACC"]?.toIntOrNull() ?: 0).coerceAtLeast(0)
            val wechatState = if (mmInstalled) {
                SocialAppScanState(
                    installed = true,
                    accountCount = mmAccounts,
                    categoryBytes = mapOf(
                        SocialCleanCategory.WECHAT_BASIC to kbToBytes("CAT_WECHAT_BASIC"),
                        SocialCleanCategory.WECHAT_ONDEMAND to kbToBytes("CAT_WECHAT_ONDEMAND"),
                        SocialCleanCategory.WECHAT_REBUILDABLE to kbToBytes("CAT_WECHAT_REBUILDABLE")
                    )
                )
            } else {
                SocialAppScanState(installed = false)
            }

            val qqInstalled = map["QQ_INST"] == "1"
            val qqState = if (qqInstalled) {
                SocialAppScanState(
                    installed = true,
                    accountCount = 0,
                    categoryBytes = mapOf(
                        SocialCleanCategory.QQ_BASIC to kbToBytes("CAT_QQ_BASIC"),
                        SocialCleanCategory.QQ_MEDIA to kbToBytes("CAT_QQ_MEDIA"),
                        SocialCleanCategory.QQ_EMOJI to kbToBytes("CAT_QQ_EMOJI")
                    )
                )
            } else {
                SocialAppScanState(installed = false)
            }

            return SocialScanReport(
                wechat = wechatState,
                qq = qqState,
                scannedAtMs = nowMs
            )
        }

        /**
         * 解析深度清理末尾结构化统计哨兵行：
         * `__CD_SOCIAL_SUM__|beforeKb|afterKb|freedKb|cleanedItems|skippedLocked|failCount|stoppedApps`
         */
        fun parseCleanSummary(line: String): SocialCleanSummary? {
            if (!line.startsWith(SOCIAL_SUMMARY_PREFIX)) return null
            val parts = line.removePrefix(SOCIAL_SUMMARY_PREFIX).split('|')
            if (parts.size < 7) return null
            val stopped = parts[6]
                .split(',')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            return SocialCleanSummary(
                beforeKb = parts[0].toLongOrNull() ?: 0L,
                afterKb = parts[1].toLongOrNull() ?: 0L,
                freedKb = parts[2].toLongOrNull() ?: 0L,
                cleanedItems = parts[3].toIntOrNull() ?: 0,
                skippedLocked = parts[4].toIntOrNull() ?: 0,
                failedCount = parts[5].toIntOrNull() ?: 0,
                stoppedApps = stopped
            )
        }
    }
}
