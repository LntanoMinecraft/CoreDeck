package com.lntano.coredeck.domain.model

import androidx.compose.runtime.Immutable

/** 底层实现类型 */
enum class BackendKind {
    PRIMARY,
    KSU,
    APATCH,
    UNKNOWN
}

/** 隔离联动策略 */
enum class LinkagePolicy {
    DEFAULT,
    WHITELIST,
    UNKNOWN
}

/** 系统更新快照合并状态 */
enum class SnapshotPhase {
    INITIATED,
    MERGING,
    COMPLETED,
    FAILED,
    NEEDS_REBOOT,
    UNKNOWN
}

@Immutable
data class SnapshotStatus(
    val phase: SnapshotPhase,
    val progressPercent: Int? = null,
    val sourceFile: String = ""
)

/** 概览环境快照 */
@Immutable
data class EnvSnapshot(
    val privilegeGranted: Boolean = false,
    val backendKind: BackendKind = BackendKind.UNKNOWN,
    val backendLabel: String = "",
    val backendVersion: String = "",
    val slotSuffix: String = "",
    val selinuxState: String = "",
    val currentUserId: Int = 0,
    val linkageAvailable: Boolean = false,
    val linkagePolicy: LinkagePolicy = LinkagePolicy.UNKNOWN,
    val snapshotAvailable: Boolean = false,
    val snapshotStatus: SnapshotStatus? = null,
    val imageToolAvailable: Boolean = false
)

enum class RebootTarget {
    SYSTEM,
    BOOTLOADER,
    RECOVERY
}

/** 模块条目 */
@Immutable
data class AddonItem(
    val id: String,
    val name: String,
    val version: String,
    val author: String,
    val description: String,
    val disabled: Boolean,
    val pendingRemove: Boolean,
    val pendingUpdate: Boolean,
    val hasAction: Boolean
)

/** 通过底层 pm 解析出的已安装应用记录 */
@Immutable
data class InstalledPkg(
    val packageName: String,
    val uid: Int,
    val apkPath: String,
    val isUserApp: Boolean,
    val lastInstallOrUpdateMs: Long = 0L
)

/** 授权策略条目 */
@Immutable
data class PolicyItem(
    val uid: Int,
    val policy: Int,
    val packageName: String,
    val apkPath: String,
    val isUserApp: Boolean,
    val lastInstallOrUpdateMs: Long = 0L,
    val isShell: Boolean = false,
    val isUnknown: Boolean = false
) {
    val isGranted: Boolean get() = policy == 2
}

/** 排除列表按包名聚合分组 */
@Immutable
data class ExclusionGroup(
    val packageName: String,
    val processes: List<String>
) {
    val count: Int get() = processes.size
}

/** 缓存清理汇总统计 */
@Immutable
data class CleanSummary(
    val dryRun: Boolean,
    val beforeKb: Long,
    val afterKb: Long,
    val freedKb: Long,
    val cacheDirs: Int,
    val cacheItems: Int,
    val oldItems: Int,
    val skippedLocked: Int,
    val failedCount: Int
) {
    val freedMb: Double get() = freedKb / 1024.0
}
