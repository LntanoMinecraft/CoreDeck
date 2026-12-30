package com.lntano.coredeck.core.exec

import kotlinx.coroutines.flow.Flow

/** 当前执行权限状态 */
enum class PrivilegeState {
    GRANTED,
    DENIED,
    UNAVAILABLE
}

/** 命令执行规格 */
data class CommandSpec(
    val script: String,
    val timeoutMs: Long = 30_000L,
    val label: String = ""
)

/** 短命令同步返回结果 */
data class ShellResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val timedOut: Boolean = false
) {
    val isSuccess: Boolean get() = exitCode == 0 && !timedOut
}

/** 流式执行输出事件 */
sealed interface ExecEvent {
    data class Stdout(val line: String) : ExecEvent
    data class Stderr(val line: String) : ExecEvent
    data class Exit(val code: Int) : ExecEvent
}

/**
 * 统一底层命令执行抽象，便于在 JVM 单元测试中替换为 Fake 实现。
 */
interface ShellEngine {
    suspend fun checkPrivilege(): PrivilegeState
    suspend fun exec(spec: CommandSpec): ShellResult
    fun stream(spec: CommandSpec): Flow<ExecEvent>
    fun closeIdleSession()
}
