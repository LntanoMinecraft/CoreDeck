package com.lntano.coredeck.core.exec

import com.lntano.coredeck.domain.model.CleanSummary
import com.lntano.coredeck.domain.model.ExclusionGroup
import com.lntano.coredeck.domain.model.InstalledPkg
import com.lntano.coredeck.domain.model.SnapshotPhase
import com.lntano.coredeck.domain.model.SnapshotStatus
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 纯函数解析器集合，覆盖模块属性、应用包映射、安装时间、策略行、排除列表、容量与快照日志。
 */
object ShellParsers {
    private val timeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    private val mergePctRegex = Regex("""(\d{1,3}(?:\.\d+)?)\s*%""")

    /** 解析 module.prop（按首个 '=' 切分，兼容值中包含 '='） */
    fun parseModuleProp(content: String): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        content.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEach
            val eqIdx = line.indexOf('=')
            if (eqIdx <= 0) return@forEach
            val key = line.substring(0, eqIdx).trim()
            val value = line.substring(eqIdx + 1).trim()
            if (key.isNotEmpty()) {
                result[key] = value
            }
        }
        return result
    }

    /**
     * 解析 `pm list packages -f -U` 输出。
     * 先按 lastIndexOf(" uid:") 剥离 UID，再对左半段按 lastIndexOf('=') 拆分路径与包名，
     * 兼容 Android 11+ 随机目录名内含 Base64 '==' 的场景。
     */
    fun parsePackageLines(
        output: String,
        userPackages: Set<String>
    ): List<InstalledPkg> {
        val seen = LinkedHashMap<String, InstalledPkg>()
        output.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (!line.startsWith("package:")) return@forEach
            val body = line.removePrefix("package:")
            val uidIdx = body.lastIndexOf(" uid:")
            if (uidIdx <= 0) return@forEach
            val left = body.substring(0, uidIdx).trim()
            val uidToken = body.substring(uidIdx + 5).trim().substringBefore(',')
            val uid = uidToken.toIntOrNull() ?: return@forEach

            val eqIdx = left.lastIndexOf('=')
            if (eqIdx <= 0 || eqIdx >= left.lastIndex) return@forEach
            val apkPath = left.substring(0, eqIdx).trim()
            val pkg = left.substring(eqIdx + 1).trim()
            if (pkg.isEmpty() || apkPath.isEmpty()) return@forEach

            if (pkg !in seen) {
                seen[pkg] = InstalledPkg(
                    packageName = pkg,
                    uid = uid,
                    apkPath = apkPath,
                    isUserApp = pkg in userPackages
                )
            }
        }
        return seen.values.toList()
    }

    /** 解析 `pm list packages -3` 仅包名列表 */
    fun parsePackageNameSet(output: String): Set<String> {
        val set = HashSet<String>()
        output.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (!line.startsWith("package:")) return@forEach
            val name = line.removePrefix("package:").trim().substringBefore(' ')
            if (name.isNotEmpty()) set.add(name)
        }
        return set
    }

    /**
     * 解析 dumpsys 提取的 `pkg|firstInstallTime|lastUpdateTime` 文本为毫秒时间戳映射。
     * 优先取 lastUpdateTime 与 firstInstallTime 的较大值，便于新安装/更新应用置顶。
     */
    fun parseDumpsysInstallTimes(
        output: String,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Map<String, Long> {
        val map = HashMap<String, Long>()
        output.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty()) return@forEach
            val parts = line.split('|')
            if (parts.size < 2) return@forEach
            val pkg = parts[0].trim()
            if (pkg.isEmpty()) return@forEach
            val firstMs = parseTimestamp(parts.getOrNull(1), zoneId)
            val updateMs = parseTimestamp(parts.getOrNull(2), zoneId)
            val best = maxOf(firstMs, updateMs)
            if (best > 0L) {
                map[pkg] = best
            }
        }
        return map
    }

    private fun parseTimestamp(raw: String?, zoneId: ZoneId): Long {
        val text = raw?.trim().orEmpty()
        if (text.length < 19) return 0L
        return runCatching {
            LocalDateTime.parse(text.substring(0, 19), timeFormatter)
                .atZone(zoneId)
                .toInstant()
                .toEpochMilli()
        }.getOrDefault(0L)
    }

    /** 解析 `SELECT uid, policy FROM policies;` 输出（格式 `uid=...|policy=...`） */
    fun parsePolicyRows(output: String): List<Pair<Int, Int>> {
        val result = ArrayList<Pair<Int, Int>>()
        output.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty()) return@forEach
            var uid: Int? = null
            var policy: Int? = null
            line.split('|').forEach { segment ->
                val eq = segment.indexOf('=')
                if (eq > 0) {
                    val k = segment.substring(0, eq).trim()
                    val v = segment.substring(eq + 1).trim()
                    when (k) {
                        "uid" -> uid = v.toIntOrNull()
                        "policy" -> policy = v.toIntOrNull()
                    }
                }
            }
            val safeUid = uid
            val safePolicy = policy
            if (safeUid != null && safeUid >= 0 && safePolicy != null) {
                result.add(safeUid to safePolicy)
            }
        }
        return result
    }

    /** 解析排除列表原始行（`pkg|proc`），按包名聚合折叠并保持出现顺序 */
    fun parseExclusionLines(output: String): List<ExclusionGroup> {
        val grouped = LinkedHashMap<String, LinkedHashSet<String>>()
        output.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty()) return@forEach
            val sep = line.indexOf('|')
            val pkg = if (sep > 0) line.substring(0, sep).trim() else line
            val proc = if (sep > 0) line.substring(sep + 1).trim().ifEmpty { pkg } else pkg
            if (pkg.isEmpty()) return@forEach
            grouped.getOrPut(pkg) { LinkedHashSet() }.add(proc)
        }
        return grouped.map { (pkg, procs) ->
            ExclusionGroup(packageName = pkg, processes = procs.toList())
        }
    }

    /** 格式化子进程简称（主进程标记，同包前缀缩写为 ~:suffix） */
    fun shortProcessName(packageName: String, processName: String): String {
        return when {
            processName.isEmpty() || processName == packageName -> packageName
            processName.startsWith("$packageName:") -> "~:" + processName.removePrefix("$packageName:")
            else -> processName
        }
    }

    /** 解析 `df -k` 可用容量（KB），优先定位百分号列前一项，失败回退第 4 列 */
    fun parseDfAvailableKb(output: String): Long? {
        val lines = output.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()
        if (lines.isEmpty()) return null
        val dataLine = lines.last()
        val cols = dataLine.split(Regex("\\s+"))
        val pctIdx = cols.indexOfFirst { it.endsWith("%") }
        if (pctIdx >= 1) {
            cols[pctIdx - 1].toLongOrNull()?.let { return it }
        }
        if (cols.size >= 4) {
            cols[3].toLongOrNull()?.let { return it }
        }
        return null
    }

    /** 解析系统更新引擎日志尾部快照合并状态 */
    fun parseSnapshotState(logContent: String, sourceFile: String): SnapshotStatus? {
        if (logContent.isBlank()) return null
        var lastPhase: SnapshotPhase? = null
        var lastPct: Int? = null

        logContent.lineSequence().forEach { line ->
            when {
                line.contains("MergeCompleted") -> {
                    lastPhase = SnapshotPhase.COMPLETED
                    lastPct = 100
                }
                line.contains("MergeFailed") -> {
                    lastPhase = SnapshotPhase.FAILED
                }
                line.contains("MergeNeedsReboot") -> {
                    lastPhase = SnapshotPhase.NEEDS_REBOOT
                }
                line.contains("Merging") -> {
                    lastPhase = SnapshotPhase.MERGING
                    mergePctRegex.find(line)?.groupValues?.getOrNull(1)
                        ?.toDoubleOrNull()
                        ?.let { lastPct = it.toInt().coerceIn(0, 100) }
                }
                line.contains("Initiated") -> {
                    lastPhase = SnapshotPhase.INITIATED
                }
            }
        }
        val phase = lastPhase ?: return null
        return SnapshotStatus(
            phase = phase,
            progressPercent = if (phase == SnapshotPhase.MERGING || phase == SnapshotPhase.COMPLETED) lastPct else null,
            sourceFile = sourceFile
        )
    }

    /**
     * 解析缓存清理流末尾的结构化统计哨兵行：
     * `__CD_CLEAN_SUM__|dryRun|beforeKb|afterKb|freedKb|dirs|items|old|locked|fail`
     */
    fun parseCleanSummary(line: String): CleanSummary? {
        if (!line.startsWith(CLEAN_SUMMARY_PREFIX)) return null
        val parts = line.removePrefix(CLEAN_SUMMARY_PREFIX).split('|')
        if (parts.size < 9) return null
        return CleanSummary(
            dryRun = parts[0] == "1",
            beforeKb = parts[1].toLongOrNull() ?: 0L,
            afterKb = parts[2].toLongOrNull() ?: 0L,
            freedKb = parts[3].toLongOrNull() ?: 0L,
            cacheDirs = parts[4].toIntOrNull() ?: 0,
            cacheItems = parts[5].toIntOrNull() ?: 0,
            oldItems = parts[6].toIntOrNull() ?: 0,
            skippedLocked = parts[7].toIntOrNull() ?: 0,
            failedCount = parts[8].toIntOrNull() ?: 0
        )
    }

    const val CLEAN_SUMMARY_PREFIX = "__CD_CLEAN_SUM__|"
}
