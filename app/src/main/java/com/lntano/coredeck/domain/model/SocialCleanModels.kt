package com.lntano.coredeck.domain.model

import androidx.compose.runtime.Immutable
import java.util.Locale

/** 社交应用深度清理目标 */
enum class SocialAppTarget(val packageName: String) {
    WECHAT("com.tencent.mm"),
    QQ("com.tencent.mobileqq")
}

/** 分级清理档位（与系统缓存清理完全解耦） */
enum class SocialCleanCategory(
    val app: SocialAppTarget,
    val defaultEnabled: Boolean,
    val requiresCaution: Boolean
) {
    WECHAT_BASIC(SocialAppTarget.WECHAT, defaultEnabled = true, requiresCaution = false),
    WECHAT_ONDEMAND(SocialAppTarget.WECHAT, defaultEnabled = true, requiresCaution = false),
    WECHAT_REBUILDABLE(SocialAppTarget.WECHAT, defaultEnabled = false, requiresCaution = true),
    QQ_BASIC(SocialAppTarget.QQ, defaultEnabled = true, requiresCaution = false),
    QQ_MEDIA(SocialAppTarget.QQ, defaultEnabled = false, requiresCaution = true),
    QQ_EMOJI(SocialAppTarget.QQ, defaultEnabled = false, requiresCaution = true);

    companion object {
        val defaultSelection: Set<SocialCleanCategory> = entries
            .filter { it.defaultEnabled }
            .toSet()

        fun categoriesFor(app: SocialAppTarget): List<SocialCleanCategory> = entries
            .filter { it.app == app }
    }
}

/** 单个社交应用的只读扫描结果 */
@Immutable
data class SocialAppScanState(
    val installed: Boolean = false,
    val accountCount: Int = 0,
    val categoryBytes: Map<SocialCleanCategory, Long> = emptyMap()
) {
    val totalBytes: Long get() = categoryBytes.values.sum()

    fun bytesFor(category: SocialCleanCategory): Long = categoryBytes[category] ?: 0L
}

/** 双应用只读扫描总报告 */
@Immutable
data class SocialScanReport(
    val wechat: SocialAppScanState = SocialAppScanState(),
    val qq: SocialAppScanState = SocialAppScanState(),
    val scannedAtMs: Long = 0L
) {
    fun stateFor(app: SocialAppTarget): SocialAppScanState = when (app) {
        SocialAppTarget.WECHAT -> wechat
        SocialAppTarget.QQ -> qq
    }

    fun isInstalled(app: SocialAppTarget): Boolean = stateFor(app).installed

    fun bytesFor(category: SocialCleanCategory): Long = stateFor(category.app).bytesFor(category)

    fun selectedBytes(selected: Set<SocialCleanCategory>): Long = selected
        .filter { isInstalled(it.app) }
        .sumOf { bytesFor(it) }
}

/** 只读扫描显式结果（严禁在失败或缺少哨兵时静默回退为未安装 + 0 B） */
sealed interface SocialScanOutcome {
    data class Success(
        val report: SocialScanReport,
        val mountIsolated: Boolean = false,
        val diagnosticNote: String = ""
    ) : SocialScanOutcome

    data class Error(
        val reason: String,
        val exitCode: Int = -1,
        val timedOut: Boolean = false,
        val stdoutSnippet: String = "",
        val stderrSnippet: String = ""
    ) : SocialScanOutcome
}

/** 社交应用深度清理完成后结构化统计 */
@Immutable
data class SocialCleanSummary(
    val beforeKb: Long,
    val afterKb: Long,
    val freedKb: Long,
    val cleanedItems: Int,
    val skippedLocked: Int,
    val failedCount: Int,
    val stoppedApps: List<String>
) {
    val freedBytes: Long get() = freedKb * 1024L
}

/** 容量格式化工具（1024 进制，tnum 显示稳定） */
object SocialSizeFormatter {
    fun formatBytes(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe == 0L -> "0 B"
            safe < 1024L -> "$safe B"
            safe < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", safe / 1024.0)
            safe < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f MB", safe / (1024.0 * 1024.0))
            else -> String.format(Locale.US, "%.2f GB", safe / (1024.0 * 1024.0 * 1024.0))
        }
    }
}
