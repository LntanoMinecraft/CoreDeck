package com.lntano.coredeck.data

import com.lntano.coredeck.core.exec.BackendTokens
import com.lntano.coredeck.core.exec.CommandSpec
import com.lntano.coredeck.core.exec.ShellEngine
import com.lntano.coredeck.core.exec.ShellEscaper
import com.lntano.coredeck.core.exec.ShellParsers
import com.lntano.coredeck.domain.model.ExclusionGroup
import com.lntano.coredeck.domain.model.InstalledPkg
import com.lntano.coredeck.domain.model.PolicyItem

/**
 * 权限预授权（严格不修改 requester 字段）与排除列表管理仓库。
 * 所有应用信息均通过底层 Shell 获取，不依赖 QUERY_ALL_PACKAGES。
 */
class AccessRepository(
    private val shell: ShellEngine
) {
    /** 快速拉取包名、UID 与 APK 物理路径（不阻塞冷启动） */
    suspend fun loadInstalledPackages(userId: Int): List<InstalledPkg> {
        val safeUser = ShellEscaper.requireValidUid(userId)
        val userCmd = """
            out=$(pm list packages -3 --user $safeUser 2>/dev/null)
            [ -z "${'$'}out" ] && out=$(pm list packages -3 2>/dev/null)
            printf '%s\n' "${'$'}out"
        """.trimIndent()
        val userRes = shell.exec(CommandSpec(userCmd, timeoutMs = 15_000L))
        val userSet = ShellParsers.parsePackageNameSet(userRes.stdout)

        val allCmd = """
            out=$(pm list packages -f -U --user $safeUser 2>/dev/null)
            [ -z "${'$'}out" ] && out=$(pm list packages -f -U 2>/dev/null)
            printf '%s\n' "${'$'}out"
        """.trimIndent()
        val allRes = shell.exec(CommandSpec(allCmd, timeoutMs = 20_000L))
        return ShellParsers.parsePackageLines(allRes.stdout, userSet)
    }

    /** 懒加载最近安装/更新时间（单次 dumpsys 管道提取，避免解析 Android 12+ 二进制 ABX） */
    suspend fun loadInstallTimes(): Map<String, Long> {
        val script = """
            dumpsys package packages 2>/dev/null | awk '
              /^  Package \[/ {
                if (pkg != "") print pkg "|" ft "|" ut
                s = index(${'$'}0, "[") + 1
                e = index(${'$'}0, "]")
                if (e > s) pkg = substr(${'$'}0, s, e - s); else pkg = ""
                ft = ""; ut = ""
              }
              pkg != "" && ${'$'}1 ~ /^firstInstallTime=/ { ft = substr(${'$'}0, index(${'$'}0, "=") + 1) }
              pkg != "" && ${'$'}1 ~ /^lastUpdateTime=/ { ut = substr(${'$'}0, index(${'$'}0, "=") + 1) }
              END { if (pkg != "") print pkg "|" ft "|" ut }
            '
        """.trimIndent()
        val res = shell.exec(CommandSpec(script, timeoutMs = 30_000L))
        if (!res.isSuccess && res.stdout.isBlank()) return emptyMap()
        return ShellParsers.parseDumpsysInstallTimes(res.stdout)
    }

    /** 读取已配置的授权策略并关联已安装应用映射 */
    suspend fun loadPolicies(packages: List<InstalledPkg>): List<PolicyItem> {
        val bin = BackendTokens.primaryBin
        val sqlFlag = BackendTokens.argSql
        val tbl = BackendTokens.tblPolicy
        val res = shell.exec(
            CommandSpec("$bin $sqlFlag \"SELECT uid, policy FROM $tbl;\"", timeoutMs = 10_000L)
        )
        if (!res.isSuccess) return emptyList()

        val byUid = packages.groupBy { it.uid }
        return ShellParsers.parsePolicyRows(res.stdout).map { (uid, policy) ->
            if (uid == SHELL_UID) {
                PolicyItem(
                    uid = uid,
                    policy = policy,
                    packageName = SHELL_PKG,
                    apkPath = "",
                    isUserApp = false,
                    isShell = true
                )
            } else {
                val matched = byUid[uid]?.firstOrNull()
                PolicyItem(
                    uid = uid,
                    policy = policy,
                    packageName = matched?.packageName.orEmpty(),
                    apkPath = matched?.apkPath.orEmpty(),
                    isUserApp = matched?.isUserApp ?: false,
                    lastInstallOrUpdateMs = matched?.lastInstallOrUpdateMs ?: 0L,
                    isUnknown = matched == null
                )
            }
        }
    }

    /** 预授权 / 撤销：动态检测 until 列，严禁写入 requester；变更后对非 Shell 应用执行 force-stop */
    suspend fun setPolicy(uid: Int, packageName: String, grant: Boolean): Boolean {
        val safeUid = ShellEscaper.requireValidUid(uid)
        val bin = BackendTokens.primaryBin
        val sqlFlag = BackendTokens.argSql
        val tbl = BackendTokens.tblPolicy
        val colUntil = BackendTokens.policyColUntil

        val writeScript = if (grant) {
            """
                if $bin $sqlFlag "PRAGMA table_info($tbl);" 2>/dev/null | grep -q "name=$colUntil"; then
                  $bin $sqlFlag "REPLACE INTO $tbl (uid, policy, $colUntil, logging, notification) VALUES ($safeUid, 2, 0, 1, 1);"
                else
                  $bin $sqlFlag "REPLACE INTO $tbl (uid, policy, logging, notification) VALUES ($safeUid, 2, 1, 1);"
                fi
            """.trimIndent()
        } else {
            "$bin $sqlFlag \"DELETE FROM $tbl WHERE uid=$safeUid;\""
        }

        val writeRes = shell.exec(CommandSpec(writeScript, timeoutMs = 10_000L))
        if (!writeRes.isSuccess) return false

        if (safeUid != SHELL_UID && packageName.isNotBlank() && packageName != SHELL_PKG) {
            val safePkg = runCatching { ShellEscaper.requireValidPackageName(packageName) }.getOrNull()
            if (safePkg != null) {
                shell.exec(CommandSpec("am force-stop ${ShellEscaper.quote(safePkg)}", timeoutMs = 5_000L))
            }
        }
        return true
    }

    suspend fun isExclusionEnabled(): Boolean {
        val cmd = "${BackendTokens.primaryBin} ${BackendTokens.argDeny} status"
        return shell.exec(CommandSpec(cmd, timeoutMs = 8_000L)).isSuccess
    }

    suspend fun setExclusionEnabled(enabled: Boolean): Boolean {
        val op = if (enabled) "enable" else "disable"
        val cmd = "${BackendTokens.primaryBin} ${BackendTokens.argDeny} $op"
        return shell.exec(CommandSpec(cmd, timeoutMs = 8_000L)).isSuccess
    }

    suspend fun loadExclusions(): List<ExclusionGroup> {
        val cmd = "${BackendTokens.primaryBin} ${BackendTokens.argDeny} ls"
        val res = shell.exec(CommandSpec(cmd, timeoutMs = 10_000L))
        if (!res.isSuccess && res.stdout.isBlank()) return emptyList()
        return ShellParsers.parseExclusionLines(res.stdout)
    }

    /** 移除整包或指定子进程 */
    suspend fun removeExclusion(packageName: String, processName: String? = null): Boolean {
        val safePkg = ShellEscaper.requireValidPackageName(packageName)
        val cmd = if (processName.isNullOrBlank()) {
            "${BackendTokens.primaryBin} ${BackendTokens.argDeny} rm ${ShellEscaper.quote(safePkg)}"
        } else {
            val safeProc = ShellEscaper.requireValidProcessName(processName)
            "${BackendTokens.primaryBin} ${BackendTokens.argDeny} rm ${ShellEscaper.quote(safePkg)} ${ShellEscaper.quote(safeProc)}"
        }
        return shell.exec(CommandSpec(cmd, timeoutMs = 10_000L)).isSuccess
    }

    /** 批量移除多个整包 */
    suspend fun removeExclusionPackages(packages: Collection<String>): Boolean {
        if (packages.isEmpty()) return true
        val lines = packages.mapNotNull { pkg ->
            runCatching { ShellEscaper.requireValidPackageName(pkg) }.getOrNull()
        }.joinToString("\n") { safePkg ->
            "${BackendTokens.primaryBin} ${BackendTokens.argDeny} rm ${ShellEscaper.quote(safePkg)} >/dev/null 2>&1"
        }
        if (lines.isBlank()) return false
        return shell.exec(CommandSpec(lines, timeoutMs = 20_000L)).isSuccess
    }

    /** 批量添加主进程，并可选自动抓取运行中的子进程 (`ps -A -o ARGS`) */
    suspend fun addExclusions(packages: Collection<String>, includeRunningSubprocs: Boolean): Int {
        val validPkgs = packages.mapNotNull { pkg ->
            runCatching { ShellEscaper.requireValidPackageName(pkg) }.getOrNull()
        }
        if (validPkgs.isEmpty()) return 0

        val bin = BackendTokens.primaryBin
        val flag = BackendTokens.argDeny
        val script = buildString {
            appendLine("added=0")
            if (includeRunningSubprocs) {
                appendLine("running=$(ps -A -o ARGS 2>/dev/null)")
            }
            for (pkg in validPkgs) {
                val qp = ShellEscaper.quote(pkg)
                appendLine("$bin $flag add $qp >/dev/null 2>&1")
                appendLine("added=\$((added + 1))")
                if (includeRunningSubprocs) {
                    appendLine(
                        "for rp in \$(printf '%s\\n' \"\$running\" | grep -E '^${pkg.replace(".", "\\.")}:[a-zA-Z0-9_.-]+$' | sort -u); do " +
                            "$bin $flag add $qp \"\$rp\" >/dev/null 2>&1; " +
                            "done"
                    )
                }
            }
            appendLine("echo \"\$added\"")
        }
        val res = shell.exec(CommandSpec(script, timeoutMs = 30_000L))
        return res.stdout.trim().lines().lastOrNull()?.toIntOrNull() ?: validPkgs.size
    }

    companion object {
        const val SHELL_UID = 2000
        const val SHELL_PKG = "com.android.shell"
    }
}
