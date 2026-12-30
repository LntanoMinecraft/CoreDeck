package com.lntano.coredeck.data

import com.lntano.coredeck.core.exec.BackendTokens
import com.lntano.coredeck.core.exec.CommandSpec
import com.lntano.coredeck.core.exec.ShellEngine
import com.lntano.coredeck.core.exec.ShellEscaper
import com.lntano.coredeck.core.exec.ShellParsers
import com.lntano.coredeck.domain.model.BackendKind
import com.lntano.coredeck.domain.model.EnvSnapshot
import com.lntano.coredeck.domain.model.LinkagePolicy
import com.lntano.coredeck.domain.model.RebootTarget

/**
 * 概览环境探测、条件策略联动、更新快照日志解析与快捷电源动作仓库。
 */
class OverviewRepository(
    private val shell: ShellEngine
) {
    suspend fun loadEnvironment(): EnvSnapshot {
        val primary = BackendTokens.primaryPath
        val primaryBin = BackendTokens.primaryBin
        val ksuBin = BackendTokens.ksuBin
        val ksuPath = "${BackendTokens.ksuDir}/$ksuBin"
        val apBin = BackendTokens.apBin
        val apPath = "${BackendTokens.apDir}/$apBin"
        val znBin = BackendTokens.znBin
        val znStateDir = BackendTokens.znStateDir
        val znPolicyCmd = BackendTokens.znPolicyCmd
        val logDir = BackendTokens.updateLogDir
        val utilScript = BackendTokens.utilScript
        val patchScript = BackendTokens.patchScript
        val bootTool = BackendTokens.bootToolPath

        val probeScript = """
            uid=$(id -u 2>/dev/null)
            echo "UID=${'$'}uid"
            if [ "${'$'}uid" = "0" ]; then
              impl="unknown"
              ver=""
              if command -v $primaryBin >/dev/null 2>&1 || [ -x "$primary" ]; then
                impl="primary"
                ver=$($primaryBin -v 2>/dev/null | head -n 1)
                [ -z "${'$'}ver" ] && ver=$($primary -v 2>/dev/null | head -n 1)
                vc=$($primaryBin -V 2>/dev/null | head -n 1)
                [ -z "${'$'}vc" ] && vc=$($primary -V 2>/dev/null | head -n 1)
                [ -n "${'$'}vc" ] && [ -n "${'$'}ver" ] && ver="${'$'}ver (${'$'}vc)"
              elif command -v $ksuBin >/dev/null 2>&1 || [ -x "$ksuPath" ]; then
                impl="ksu"
                ver=$($ksuBin --version 2>/dev/null | head -n 1)
                [ -z "${'$'}ver" ] && ver=$($ksuPath --version 2>/dev/null | head -n 1)
              elif command -v $apBin >/dev/null 2>&1 || [ -x "$apPath" ]; then
                impl="apatch"
                ver=$($apBin -V 2>/dev/null | head -n 1)
                [ -z "${'$'}ver" ] && ver=$($apPath -V 2>/dev/null | head -n 1)
              fi
              echo "IMPL=${'$'}impl"
              echo "VER=${'$'}ver"
              echo "SLOT=$(getprop ro.boot.slot_suffix 2>/dev/null)"
              echo "SELINUX=$(getenforce 2>/dev/null)"
              cu=$(am get-current-user 2>/dev/null)
              case "${'$'}cu" in ''|*[!0-9]*) cu=0 ;; esac
              echo "USER=${'$'}cu"
              if [ -r "$utilScript" ] && [ -r "$patchScript" ] && [ -x "$bootTool" ]; then
                echo "IMG_TOOL=1"
              else
                echo "IMG_TOOL=0"
              fi
              if [ -x "$znBin" ]; then
                echo "ZN_AVAIL=1"
                zpol=$($znBin $znPolicyCmd 2>/dev/null | head -n 1)
                if [ -z "${'$'}zpol" ] && [ -r "$znStateDir/${znPolicyCmd.replace('-', '_')}" ]; then
                  zpol=$(cat "$znStateDir/${znPolicyCmd.replace('-', '_')}" 2>/dev/null | head -n 1)
                fi
                echo "ZN_POLICY=${'$'}zpol"
              else
                echo "ZN_AVAIL=0"
              fi
              if [ -d "$logDir" ]; then
                echo "SNAP_AVAIL=1"
                latest=$(ls -1t "$logDir" 2>/dev/null | head -n 1)
                if [ -n "${'$'}latest" ] && [ -r "$logDir/${'$'}latest" ]; then
                  echo "SNAP_FILE=${'$'}latest"
                  echo "__CD_SNAP_BEGIN__"
                  tail -n 300 "$logDir/${'$'}latest" 2>/dev/null
                  echo "__CD_SNAP_END__"
                fi
              else
                echo "SNAP_AVAIL=0"
              fi
            fi
        """.trimIndent()

        val res = shell.exec(CommandSpec(probeScript, timeoutMs = 12_000L, label = "overview.probe"))
        if (res.timedOut) return EnvSnapshot(privilegeGranted = false)

        val kv = HashMap<String, String>()
        val snapLines = ArrayList<String>()
        var inSnap = false
        res.stdout.lineSequence().forEach { line ->
            when {
                line == "__CD_SNAP_BEGIN__" -> inSnap = true
                line == "__CD_SNAP_END__" -> inSnap = false
                inSnap -> snapLines.add(line)
                else -> {
                    val eq = line.indexOf('=')
                    if (eq > 0) {
                        kv[line.substring(0, eq)] = line.substring(eq + 1).trim()
                    }
                }
            }
        }

        if (kv["UID"] != "0") {
            return EnvSnapshot(privilegeGranted = false)
        }

        val kind = when (kv["IMPL"]) {
            "primary" -> BackendKind.PRIMARY
            "ksu" -> BackendKind.KSU
            "apatch" -> BackendKind.APATCH
            else -> BackendKind.UNKNOWN
        }
        val label = when (kind) {
            BackendKind.PRIMARY -> BackendTokens.implPrimaryLabel
            BackendKind.KSU -> BackendTokens.implKsuLabel
            BackendKind.APATCH -> BackendTokens.implApLabel
            BackendKind.UNKNOWN -> ""
        }
        val znRaw = kv["ZN_POLICY"].orEmpty().lowercase()
        val policy = when {
            znRaw.contains(BackendTokens.znPolicyWhitelist) || znRaw == "1" -> LinkagePolicy.WHITELIST
            znRaw.contains(BackendTokens.znPolicyDefault) || znRaw == "0" -> LinkagePolicy.DEFAULT
            else -> LinkagePolicy.UNKNOWN
        }
        val snapStatus = if (kv["SNAP_AVAIL"] == "1" && snapLines.isNotEmpty()) {
            ShellParsers.parseSnapshotState(snapLines.joinToString("\n"), kv["SNAP_FILE"].orEmpty())
        } else {
            null
        }

        return EnvSnapshot(
            privilegeGranted = true,
            backendKind = kind,
            backendLabel = label,
            backendVersion = kv["VER"].orEmpty(),
            slotSuffix = kv["SLOT"].orEmpty(),
            selinuxState = kv["SELINUX"].orEmpty(),
            currentUserId = kv["USER"]?.toIntOrNull() ?: 0,
            linkageAvailable = kv["ZN_AVAIL"] == "1",
            linkagePolicy = policy,
            snapshotAvailable = kv["SNAP_AVAIL"] == "1",
            snapshotStatus = snapStatus,
            imageToolAvailable = kv["IMG_TOOL"] == "1"
        )
    }

    suspend fun setLinkagePolicy(policy: LinkagePolicy): Boolean {
        val value = when (policy) {
            LinkagePolicy.DEFAULT -> BackendTokens.znPolicyDefault
            LinkagePolicy.WHITELIST -> BackendTokens.znPolicyWhitelist
            LinkagePolicy.UNKNOWN -> return false
        }
        val cmd = "${ShellEscaper.quote(BackendTokens.znBin)} ${BackendTokens.znPolicyCmd} $value"
        val res = shell.exec(CommandSpec(cmd, timeoutMs = 10_000L, label = "overview.linkage_policy"))
        return res.isSuccess
    }

    suspend fun reboot(target: RebootTarget): Boolean {
        val cmd = when (target) {
            RebootTarget.SYSTEM -> "reboot"
            RebootTarget.BOOTLOADER -> "reboot bootloader"
            RebootTarget.RECOVERY -> "reboot recovery"
        }
        return shell.exec(CommandSpec(cmd, timeoutMs = 10_000L, label = "overview.reboot")).isSuccess
    }
}
