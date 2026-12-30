package com.lntano.coredeck.core.terminal

import com.lntano.coredeck.core.exec.ExecEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

data class TerminalLine(
    val id: Long,
    val raw: String,
    val isStderr: Boolean
)

enum class TerminalStatus {
    IDLE,
    RUNNING,
    SUCCEEDED,
    FAILED,
    CANCELLED
}

data class TerminalUiState(
    val visible: Boolean = false,
    val expanded: Boolean = false,
    val title: String = "",
    val status: TerminalStatus = TerminalStatus.IDLE,
    val exitCode: Int? = null,
    val offerReboot: Boolean = false,
    val lines: List<TerminalLine> = emptyList()
)

/**
 * 全局共享的底部流式终端控制器（行缓冲上限保护，防 OOM）。
 */
class TerminalController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val idCounter = AtomicLong(0L)
    private val lock = Any()
    @Volatile
    private var activeJob: Job? = null

    private val _state = MutableStateFlow(TerminalUiState())
    val state: StateFlow<TerminalUiState> = _state.asStateFlow()

    fun runStream(
        title: String,
        flow: Flow<ExecEvent>,
        offerRebootOnSuccess: Boolean = false,
        onFinished: ((exitCode: Int) -> Unit)? = null
    ) {
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val currentJob = coroutineContext[Job]
            var lastCode = -1
            try {
                flow.collect { event ->
                    if (activeJob !== currentJob) return@collect
                    when (event) {
                        is ExecEvent.Stdout -> appendLine(currentJob, event.line, isStderr = false)
                        is ExecEvent.Stderr -> appendLine(currentJob, event.line, isStderr = true)
                        is ExecEvent.Exit -> {
                            lastCode = event.code
                            if (activeJob === currentJob) {
                                _state.update {
                                    if (activeJob !== currentJob) {
                                        it
                                    } else {
                                        it.copy(
                                            status = if (event.code == 0) TerminalStatus.SUCCEEDED else TerminalStatus.FAILED,
                                            exitCode = event.code,
                                            offerReboot = offerRebootOnSuccess && event.code == 0
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                if (activeJob === currentJob) {
                    _state.update {
                        if (activeJob !== currentJob || it.status != TerminalStatus.RUNNING) {
                            it
                        } else {
                            it.copy(
                                status = if (lastCode == 0) TerminalStatus.SUCCEEDED else TerminalStatus.FAILED,
                                exitCode = lastCode
                            )
                        }
                    }
                    synchronized(lock) {
                        if (activeJob === currentJob) {
                            activeJob = null
                        }
                    }
                    onFinished?.invoke(lastCode)
                }
            } catch (_: CancellationException) {
                // 仅当取消的是当前活跃任务时才回写 CANCELLED，防止旧任务异步取消覆写新任务
                if (activeJob === currentJob) {
                    _state.update {
                        if (activeJob !== currentJob) it else it.copy(status = TerminalStatus.CANCELLED)
                    }
                }
            } finally {
                synchronized(lock) {
                    if (activeJob === currentJob) {
                        activeJob = null
                    }
                }
            }
        }

        val previous = synchronized(lock) {
            val prev = activeJob
            activeJob = job
            idCounter.set(0L)
            _state.value = TerminalUiState(
                visible = true,
                expanded = false,
                title = title,
                status = TerminalStatus.RUNNING,
                offerReboot = false,
                lines = emptyList()
            )
            prev
        }
        previous?.cancel()
        job.start()
    }

    fun showNotice(title: String, lines: List<Pair<String, Boolean>>, success: Boolean = false) {
        val previous = synchronized(lock) {
            val prev = activeJob
            activeJob = null
            idCounter.set(0L)
            _state.value = TerminalUiState(
                visible = true,
                expanded = false,
                title = title,
                status = if (success) TerminalStatus.SUCCEEDED else TerminalStatus.FAILED,
                exitCode = if (success) 0 else 1,
                lines = lines.map { (text, isErr) -> TerminalLine(idCounter.incrementAndGet(), text, isErr) }
            )
            prev
        }
        previous?.cancel()
    }

    fun cancelActive() {
        val previous = synchronized(lock) {
            val prev = activeJob
            activeJob = null
            _state.update {
                if (it.status == TerminalStatus.RUNNING) it.copy(status = TerminalStatus.CANCELLED) else it
            }
            prev
        }
        previous?.cancel()
    }

    fun toggleExpanded() {
        _state.update { it.copy(expanded = !it.expanded) }
    }

    fun dismiss() {
        if (_state.value.status == TerminalStatus.RUNNING) return
        _state.update { it.copy(visible = false) }
    }

    fun plainTextLog(): String {
        return _state.value.lines.joinToString("\n") { AnsiParser.stripAnsi(it.raw) }
    }

    private fun appendLine(ownerJob: Job?, raw: String, isStderr: Boolean) {
        if (activeJob !== ownerJob) return
        val next = TerminalLine(idCounter.incrementAndGet(), raw, isStderr)
        _state.update { current ->
            if (activeJob !== ownerJob) {
                current
            } else {
                val updated = if (current.lines.size >= MAX_LINES) {
                    current.lines.subList(current.lines.size - MAX_LINES + 1, current.lines.size) + next
                } else {
                    current.lines + next
                }
                current.copy(lines = updated)
            }
        }
    }

    companion object {
        private const val MAX_LINES = 2500
    }
}
