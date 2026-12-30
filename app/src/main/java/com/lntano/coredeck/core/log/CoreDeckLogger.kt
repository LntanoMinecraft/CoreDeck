package com.lntano.coredeck.core.log

import androidx.compose.runtime.Immutable
import com.lntano.coredeck.core.exec.BackendTokens
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.ArrayDeque

/** 应用日志级别 */
enum class AppLogLevel {
    INFO,
    WARN,
    ERROR,
    SHELL
}

/** 日志筛选器 */
enum class AppLogFilter {
    ALL,
    SHELL,
    WARN,
    ERROR
}

/** 各级别日志预计算计数 */
@Immutable
data class AppLogCounts(
    val all: Int = 0,
    val shell: Int = 0,
    val warn: Int = 0,
    val error: Int = 0
)

/** 不可变日志条目（时间戳与耗时在写入/反序列化时预格式化，避免列表组合期重复计算） */
@Immutable
data class AppLogEntry(
    val id: Long,
    val timestampMs: Long,
    val level: AppLogLevel,
    val tag: String,
    val summary: String,
    val detail: String = "",
    val exitCode: Int? = null,
    val durationMs: Long? = null,
    val formattedTime: String = CoreDeckLogger.formatTimestampShort(timestampMs),
    val metaText: String = CoreDeckLogger.buildMetaText(exitCode, durationMs)
)

/**
 * 轻量级本地应用日志中心：
 * - 内存环形缓冲（默认 800 条），最新在前通过 StateFlow 发布；
 * - 可选异步单线程落盘到私有目录，按文件大小滚动（current + prev）；
 * - 纯 JVM 实现（无 android.util.Log 依赖），运行时基于 BackendTokens 做敏感特征脱敏。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CoreDeckLogger(
    private val logDir: File? = null,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val maxFileBytes: Long = DEFAULT_MAX_FILE_BYTES
) {
    private val lock = Any()
    private val buffer = ArrayDeque<AppLogEntry>(maxEntries.coerceAtLeast(1))
    private var nextId = 1L

    private val ioDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val ioScope = CoroutineScope(SupervisorJob() + ioDispatcher)

    private val _entries = MutableStateFlow<List<AppLogEntry>>(emptyList())
    val entries: StateFlow<List<AppLogEntry>> = _entries.asStateFlow()

    @Volatile
    private var clearedGeneration = 0L

    init {
        if (logDir != null) {
            val genAtStart = clearedGeneration
            ioScope.launch {
                val restored = loadFromDisk(logDir)
                if (restored.isEmpty()) return@launch
                synchronized(lock) {
                    if (clearedGeneration != genAtStart) return@synchronized
                    val existing = buffer.toList()
                    val merged = ArrayList<AppLogEntry>(restored.size + existing.size)
                    val maxRestoredId = restored.maxOfOrNull { it.id } ?: 0L
                    var idOffset = 0L
                    if (existing.isNotEmpty()) {
                        val minExistingId = existing.minOf { it.id }
                        if (minExistingId <= maxRestoredId) {
                            idOffset = maxRestoredId - minExistingId + 1L
                        }
                    }
                    restored.forEach { merged.add(it) }
                    existing.forEach { entry ->
                        merged.add(if (idOffset > 0L) entry.copy(id = entry.id + idOffset) else entry)
                    }
                    val trimmed = if (merged.size > maxEntries) {
                        merged.subList(merged.size - maxEntries, merged.size)
                    } else {
                        merged
                    }
                    buffer.clear()
                    trimmed.forEach { buffer.addLast(it) }
                    val highest = trimmed.maxOfOrNull { it.id } ?: 0L
                    if (nextId <= highest) {
                        nextId = highest + 1L
                    }
                    _entries.value = buffer.toList().asReversed()
                }
            }
        }
    }

    fun info(tag: String, summary: String, detail: String = "") {
        append(AppLogLevel.INFO, tag, summary, detail, exitCode = null, durationMs = null)
    }

    fun warn(tag: String, summary: String, detail: String = "") {
        append(AppLogLevel.WARN, tag, summary, detail, exitCode = null, durationMs = null)
    }

    fun error(
        tag: String,
        summary: String,
        detail: String = "",
        exitCode: Int? = null,
        durationMs: Long? = null
    ) {
        append(AppLogLevel.ERROR, tag, summary, detail, exitCode = exitCode, durationMs = durationMs)
    }

    /** 记录 Shell 执行摘要；失败命令以 ERROR + TAG_SHELL 记录，同时命中 Shell 与错误筛选 */
    fun shell(
        summary: String,
        detail: String = "",
        exitCode: Int? = null,
        durationMs: Long? = null,
        isError: Boolean = false
    ) {
        val level = if (isError) AppLogLevel.ERROR else AppLogLevel.SHELL
        append(level, TAG_SHELL, summary, detail, exitCode = exitCode, durationMs = durationMs)
    }

    private fun append(
        level: AppLogLevel,
        tag: String,
        summary: String,
        detail: String,
        exitCode: Int?,
        durationMs: Long?
    ) {
        val safeTag = sanitize(tag).trim().ifEmpty { "App" }.take(MAX_TAG_CHARS)
        val safeSummary = sanitize(summary).replace('\n', ' ').replace('\r', ' ').trim().take(MAX_SUMMARY_CHARS)
        val safeDetail = sanitize(detail).trimEnd().take(MAX_DETAIL_CHARS)

        val entry: AppLogEntry
        val gen: Long
        synchronized(lock) {
            entry = AppLogEntry(
                id = nextId++,
                timestampMs = System.currentTimeMillis(),
                level = level,
                tag = safeTag,
                summary = safeSummary,
                detail = safeDetail,
                exitCode = exitCode,
                durationMs = durationMs
            )
            val cap = maxEntries.coerceAtLeast(1)
            while (buffer.size >= cap) {
                buffer.removeFirst()
            }
            buffer.addLast(entry)
            _entries.value = buffer.toList().asReversed()
            gen = clearedGeneration
        }

        if (logDir != null) {
            val serialized = serializeLine(entry)
            ioScope.launch {
                synchronized(lock) {
                    if (clearedGeneration != gen) return@launch
                }
                persistLine(logDir, serialized)
            }
        }
    }

    fun clear() {
        synchronized(lock) {
            clearedGeneration++
            buffer.clear()
            _entries.value = emptyList()
        }
        if (logDir != null) {
            ioScope.launch {
                runCatching {
                    File(logDir, CURRENT_LOG_FILE).delete()
                    File(logDir, PREV_LOG_FILE).delete()
                }
            }
        }
    }

    /** 仅供单元测试等待异步落盘或恢复任务完成 */
    internal suspend fun flushForTest() {
        withContext(ioDispatcher) { }
    }

    private fun loadFromDisk(dir: File): List<AppLogEntry> {
        return runCatching {
            val result = ArrayList<AppLogEntry>()
            val prevFile = File(dir, PREV_LOG_FILE)
            val curFile = File(dir, CURRENT_LOG_FILE)
            if (prevFile.isFile) {
                prevFile.forEachLine(Charsets.UTF_8) { line ->
                    deserializeLine(line)?.let(result::add)
                }
            }
            if (curFile.isFile) {
                curFile.forEachLine(Charsets.UTF_8) { line ->
                    deserializeLine(line)?.let(result::add)
                }
            }
            if (result.size > maxEntries) {
                result.subList(result.size - maxEntries, result.size).toList()
            } else {
                result
            }
        }.getOrDefault(emptyList())
    }

    private fun persistLine(dir: File, serialized: String) {
        runCatching {
            if (!dir.exists()) {
                dir.mkdirs()
            }
            val current = File(dir, CURRENT_LOG_FILE)
            val prev = File(dir, PREV_LOG_FILE)
            if (current.exists() && current.length() >= maxFileBytes) {
                if (prev.exists()) prev.delete()
                if (!current.renameTo(prev)) {
                    current.writeText("", Charsets.UTF_8)
                }
            }
            current.appendText(serialized + "\n", Charsets.UTF_8)
        }
    }

    companion object {
        const val TAG_SHELL = "Shell"
        const val TAG_SOCIAL = "SocialCleaner"
        const val TAG_SYSTEM_CLEAN = "SystemCleaner"
        const val TAG_OVERVIEW = "Overview"

        const val DEFAULT_MAX_ENTRIES = 800
        const val DEFAULT_MAX_FILE_BYTES = 512L * 1024L

        internal const val CURRENT_LOG_FILE = "app_log_current.log"
        internal const val PREV_LOG_FILE = "app_log_prev.log"

        private const val MAX_TAG_CHARS = 40
        private const val MAX_SUMMARY_CHARS = 320
        private const val MAX_DETAIL_CHARS = 4000

        private val ansiRegex = Regex("\u001B\\[[0-9;]*[a-zA-Z]")
        private val exportTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")
        private val rowTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")

        /** 脱敏规则按长度倒序生成，避免短词抢先替换长路径 */
        private val redactionRules: List<Pair<Regex, String>> by lazy {
            val raw = listOf(
                BackendTokens.primaryPath to "[backend]",
                BackendTokens.bootToolPath to "[backend-tool]",
                BackendTokens.primaryDir to "[backend-dir]",
                BackendTokens.adbRoot to "[adb]",
                BackendTokens.bootToolBin to "[backend-tool]",
                BackendTokens.primaryBin to "[backend]",
                BackendTokens.implPrimaryLabel to "[backend]",
                BackendTokens.implKsuLabel to "[backend]",
                BackendTokens.implApLabel to "[backend]",
                BackendTokens.ksuBin to "[backend-daemon]",
                BackendTokens.apBin to "[backend-daemon]",
                BackendTokens.znPrefix to "[linkage]"
            )
            raw
                .filter { it.first.isNotEmpty() }
                .distinctBy { it.first.lowercase() }
                .sortedByDescending { it.first.length }
                .map { (token, replacement) ->
                    Regex(Regex.escape(token), RegexOption.IGNORE_CASE) to replacement
                }
        }

        /** 剥离 ANSI 转义色码并对敏感特征词做运行时脱敏，保留包名、路径与错误码 */
        fun sanitize(raw: String): String {
            if (raw.isEmpty()) return ""
            var text = ansiRegex.replace(raw, "")
            for ((regex, replacement) in redactionRules) {
                text = regex.replace(text, replacement)
            }
            return text
        }

        fun filterEntries(entries: List<AppLogEntry>, filter: AppLogFilter): List<AppLogEntry> {
            return when (filter) {
                AppLogFilter.ALL -> entries
                AppLogFilter.SHELL -> entries.filter { it.level == AppLogLevel.SHELL || it.tag == TAG_SHELL }
                AppLogFilter.WARN -> entries.filter { it.level == AppLogLevel.WARN }
                AppLogFilter.ERROR -> entries.filter { it.level == AppLogLevel.ERROR }
            }
        }

        /** 单遍遍历计算各筛选维度数量 */
        fun computeCounts(entries: List<AppLogEntry>): AppLogCounts {
            var shell = 0
            var warn = 0
            var error = 0
            for (entry in entries) {
                if (entry.level == AppLogLevel.SHELL || entry.tag == TAG_SHELL) shell++
                if (entry.level == AppLogLevel.WARN) warn++
                if (entry.level == AppLogLevel.ERROR) error++
            }
            return AppLogCounts(
                all = entries.size,
                shell = shell,
                warn = warn,
                error = error
            )
        }

        fun buildMetaText(exitCode: Int?, durationMs: Long?): String {
            if (exitCode == null && durationMs == null) return ""
            return buildString {
                if (exitCode != null) append("rc=").append(exitCode)
                if (exitCode != null && durationMs != null) append(" · ")
                if (durationMs != null) append(durationMs).append(" ms")
            }
        }

        fun formatTimestampShort(timestampMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): String {
            return rowTimeFormatter.format(Instant.ofEpochMilli(timestampMs).atZone(zoneId))
        }

        fun formatEntryText(entry: AppLogEntry, zoneId: ZoneId = ZoneId.systemDefault()): String {
            val time = exportTimeFormatter.format(Instant.ofEpochMilli(entry.timestampMs).atZone(zoneId))
            val meta = buildString {
                if (entry.exitCode != null) append(" rc=${entry.exitCode}")
                if (entry.durationMs != null) append(" ${entry.durationMs}ms")
            }
            return buildString {
                append("[$time] [${entry.level.name}] [${entry.tag}]$meta ${entry.summary}")
                if (entry.detail.isNotBlank()) {
                    append('\n')
                    entry.detail.lineSequence().forEach { line ->
                        append("  ").append(line).append('\n')
                    }
                    setLength(length - 1)
                }
            }
        }

        fun formatExportText(entries: List<AppLogEntry>, zoneId: ZoneId = ZoneId.systemDefault()): String {
            val sorted = entries.sortedWith(compareBy<AppLogEntry> { it.timestampMs }.thenBy { it.id })
            return buildString {
                append("CoreDeck Diagnostic Log (entries=").append(sorted.size).append(")\n")
                append("==================================================\n")
                sorted.forEach { entry ->
                    append(formatEntryText(entry, zoneId)).append('\n')
                }
            }.trimEnd()
        }

        internal fun serializeLine(entry: AppLogEntry): String {
            return buildString {
                append(entry.id).append('\t')
                append(entry.timestampMs).append('\t')
                append(entry.level.name).append('\t')
                append(escapeField(entry.tag)).append('\t')
                append(entry.exitCode?.toString().orEmpty()).append('\t')
                append(entry.durationMs?.toString().orEmpty()).append('\t')
                append(escapeField(entry.summary)).append('\t')
                append(escapeField(entry.detail))
            }
        }

        internal fun deserializeLine(line: String): AppLogEntry? {
            if (line.isEmpty()) return null
            val parts = line.split('\t', limit = 8)
            if (parts.size < 8) return null
            val id = parts[0].toLongOrNull() ?: return null
            val ts = parts[1].toLongOrNull() ?: return null
            val level = runCatching { AppLogLevel.valueOf(parts[2]) }.getOrNull() ?: return null
            return AppLogEntry(
                id = id,
                timestampMs = ts,
                level = level,
                tag = unescapeField(parts[3]),
                exitCode = parts[4].takeIf { it.isNotEmpty() }?.toIntOrNull(),
                durationMs = parts[5].takeIf { it.isNotEmpty() }?.toLongOrNull(),
                summary = unescapeField(parts[6]),
                detail = unescapeField(parts[7])
            )
        }

        private fun escapeField(value: String): String {
            return value
                .replace("\\", "\\\\")
                .replace("\t", "\\t")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
        }

        private fun unescapeField(value: String): String {
            val sb = StringBuilder(value.length)
            var i = 0
            while (i < value.length) {
                val c = value[i]
                if (c == '\\' && i + 1 < value.length) {
                    when (val next = value[i + 1]) {
                        '\\' -> sb.append('\\')
                        't' -> sb.append('\t')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        else -> {
                            sb.append('\\').append(next)
                        }
                    }
                    i += 2
                } else {
                    sb.append(c)
                    i++
                }
            }
            return sb.toString()
        }
    }
}
