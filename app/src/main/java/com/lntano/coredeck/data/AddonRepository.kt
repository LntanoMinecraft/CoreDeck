package com.lntano.coredeck.data

import com.lntano.coredeck.core.exec.BackendTokens
import com.lntano.coredeck.core.exec.CommandSpec
import com.lntano.coredeck.core.exec.ExecEvent
import com.lntano.coredeck.core.exec.ShellEngine
import com.lntano.coredeck.core.exec.ShellEscaper
import com.lntano.coredeck.core.exec.ShellParsers
import com.lntano.coredeck.domain.model.AddonItem
import kotlinx.coroutines.flow.Flow

/**
 * 模块管理仓库（跨后端通用扫描、启用/禁用、标记卸载、action.sh 与本地 zip 流式安装）。
 */
class AddonRepository(
    private val shell: ShellEngine
) {
    suspend fun listAddons(): List<AddonItem> {
        val modsDir = BackendTokens.modsDir
        val script = """
            if [ -d "$modsDir" ]; then
              for d in "$modsDir"/*; do
                [ -d "${'$'}d" ] || continue
                id="${'$'}{d##*/}"
                [ "${'$'}id" = "*" ] && continue
                echo "__CD_MOD_BEGIN__:${'$'}id"
                [ -f "${'$'}d/disable" ] && echo "__F_DIS=1" || echo "__F_DIS=0"
                [ -f "${'$'}d/remove" ] && echo "__F_REM=1" || echo "__F_REM=0"
                [ -f "${'$'}d/update" ] && echo "__F_UPD=1" || echo "__F_UPD=0"
                [ -f "${'$'}d/action.sh" ] && echo "__F_ACT=1" || echo "__F_ACT=0"
                if [ -r "${'$'}d/module.prop" ]; then
                  echo "__CD_PROP_BEGIN__"
                  cat "${'$'}d/module.prop" 2>/dev/null
                  echo "__CD_PROP_END__"
                fi
                echo "__CD_MOD_END__"
              done
            fi
        """.trimIndent()

        val res = shell.exec(CommandSpec(script, timeoutMs = 15_000L))
        if (!res.isSuccess && res.stdout.isBlank()) return emptyList()

        val list = ArrayList<AddonItem>()
        var currentId: String? = null
        var disabled = false
        var remove = false
        var update = false
        var hasAction = false
        var inProp = false
        val propBuf = StringBuilder()

        res.stdout.lineSequence().forEach { line ->
            when {
                line.startsWith("__CD_MOD_BEGIN__:") -> {
                    currentId = line.removePrefix("__CD_MOD_BEGIN__:").trim()
                    disabled = false
                    remove = false
                    update = false
                    hasAction = false
                    inProp = false
                    propBuf.setLength(0)
                }
                line == "__F_DIS=1" -> disabled = true
                line == "__F_REM=1" -> remove = true
                line == "__F_UPD=1" -> update = true
                line == "__F_ACT=1" -> hasAction = true
                line == "__CD_PROP_BEGIN__" -> inProp = true
                line == "__CD_PROP_END__" -> inProp = false
                line == "__CD_MOD_END__" -> {
                    val id = currentId
                    if (!id.isNullOrBlank()) {
                        val props = ShellParsers.parseModuleProp(propBuf.toString())
                        list.add(
                            AddonItem(
                                id = id,
                                name = props["name"].orEmpty().ifBlank { id },
                                version = props["version"].orEmpty(),
                                author = props["author"].orEmpty(),
                                description = props["description"].orEmpty(),
                                disabled = disabled,
                                pendingRemove = remove,
                                pendingUpdate = update,
                                hasAction = hasAction
                            )
                        )
                    }
                    currentId = null
                }
                inProp -> {
                    if (propBuf.isNotEmpty()) propBuf.append('\n')
                    propBuf.append(line)
                }
            }
        }
        return list.sortedBy { it.name.lowercase() }
    }

    suspend fun setEnabled(moduleId: String, enabled: Boolean): Boolean {
        val safeId = ShellEscaper.requireValidModuleId(moduleId)
        val flag = ShellEscaper.quote("${BackendTokens.modsDir}/$safeId/disable")
        val cmd = if (enabled) "rm -f $flag" else "touch $flag"
        return shell.exec(CommandSpec(cmd, timeoutMs = 10_000L)).isSuccess
    }

    suspend fun setMarkedRemove(moduleId: String, markedRemove: Boolean): Boolean {
        val safeId = ShellEscaper.requireValidModuleId(moduleId)
        val flag = ShellEscaper.quote("${BackendTokens.modsDir}/$safeId/remove")
        val cmd = if (markedRemove) "touch $flag" else "rm -f $flag"
        return shell.exec(CommandSpec(cmd, timeoutMs = 10_000L)).isSuccess
    }

    fun streamAction(moduleId: String): Flow<ExecEvent> {
        val safeId = ShellEscaper.requireValidModuleId(moduleId)
        val modPath = "${BackendTokens.modsDir}/$safeId"
        val quotedPath = ShellEscaper.quote(modPath)
        val busybox = BackendTokens.busyboxPath

        val script = """
            MODPATH=$quotedPath
            export MODPATH
            if [ ! -f "${'$'}MODPATH/action.sh" ]; then
              printf '\033[1;31m[!] action.sh not found in %s\033[0m\n' "${'$'}MODPATH" >&2
              exit 1
            fi
            cd "${'$'}MODPATH" || exit 1
            printf '\033[1;36m>>> Executing action.sh for %s\033[0m\n' ${ShellEscaper.quote(safeId)}
            if [ -x "$busybox" ]; then
              "$busybox" sh "${'$'}MODPATH/action.sh"
            else
              sh "${'$'}MODPATH/action.sh"
            fi
            rc=${'$'}?
            if [ "${'$'}rc" -eq 0 ]; then
              printf '\n\033[1;32m[OK] Done (exit 0)\033[0m\n'
            else
              printf '\n\033[1;31m[ERR] Failed (exit %d)\033[0m\n' "${'$'}rc"
            fi
            exit ${'$'}rc
        """.trimIndent()
        return shell.stream(CommandSpec(script, timeoutMs = 300_000L))
    }

    fun streamInstallZip(cachedZipPath: String): Flow<ExecEvent> {
        val quotedZip = ShellEscaper.quote(cachedZipPath)
        val bin = BackendTokens.primaryBin
        val binPath = BackendTokens.primaryPath
        val argInstall = BackendTokens.argInstallMod

        val script = """
            if [ ! -f $quotedZip ]; then
              printf '\033[1;31m[!] Archive not found: %s\033[0m\n' $quotedZip >&2
              exit 1
            fi
            printf '\033[1;36m>>> Installing archive...\033[0m\n'
            if command -v $bin >/dev/null 2>&1; then
              $bin $argInstall $quotedZip
            elif [ -x "$binPath" ]; then
              "$binPath" $argInstall $quotedZip
            else
              printf '\033[1;31m[!] Installer backend unavailable.\033[0m\n' >&2
              exit 127
            fi
            rc=${'$'}?
            if [ "${'$'}rc" -eq 0 ]; then
              printf '\n\033[1;32m[OK] Installation finished.\033[0m\n'
            else
              printf '\n\033[1;31m[ERR] Installation failed (exit %d)\033[0m\n' "${'$'}rc"
            fi
            exit ${'$'}rc
        """.trimIndent()
        return shell.stream(CommandSpec(script, timeoutMs = 300_000L))
    }
}
