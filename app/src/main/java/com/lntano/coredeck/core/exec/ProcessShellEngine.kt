package com.lntano.coredeck.core.exec

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.UUID

/**
 * 双通道 Shell 执行引擎：
 * 1) 短命令通道：懒创建常驻会话，Mutex 串行 + UUID 哨兵行 + 60 秒空闲自动释放。
 * 2) 长任务流式通道：每次启动独立隔离进程，并发读取双流并在取消时强制销毁。
 */
class ProcessShellEngine(
    private val idleTimeoutMs: Long = DEFAULT_IDLE_TIMEOUT_MS
) : ShellEngine {

    private val sessionMutex = Mutex()
    private val idleScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var idleJob: Job? = null
    private var session: PersistentSession? = null

    override suspend fun checkPrivilege(): PrivilegeState = withContext(Dispatchers.IO) {
        val result = exec(CommandSpec("id -u", timeoutMs = 10_000L))
        if (result.timedOut) return@withContext PrivilegeState.DENIED
        val uid = result.stdout.trim()
        when {
            uid == "0" -> PrivilegeState.GRANTED
            result.exitCode == 127 || result.stderr.contains("Cannot run program") ->
                PrivilegeState.UNAVAILABLE
            else -> PrivilegeState.DENIED
        }
    }

    override suspend fun exec(spec: CommandSpec): ShellResult = withContext(Dispatchers.IO) {
        sessionMutex.withLock {
            cancelIdleTimer()
            val active = try {
                ensureSessionLocked()
            } catch (e: IOException) {
                return@withLock ShellResult(
                    exitCode = 127,
                    stdout = "",
                    stderr = e.message ?: "exec init failed"
                )
            }

            val token = UUID.randomUUID().toString().replace("-", "")
            val outMarker = "__CD_OUT_${token}__"
            val errMarker = "__CD_ERR_${token}__"

            val result = withTimeoutOrNull(spec.timeoutMs) {
                try {
                    active.writer.write(spec.script)
                    active.writer.newLine()
                    active.writer.write("__cd_rc=$?")
                    active.writer.newLine()
                    active.writer.write("printf '\\n%s:%d\\n' '$outMarker' \"\$__cd_rc\"")
                    active.writer.newLine()
                    active.writer.write("printf '\\n%s\\n' '$errMarker' >&2")
                    active.writer.newLine()
                    active.writer.flush()

                    coroutineScope {
                        val outDeferred = async(Dispatchers.IO) {
                            readUntilOutMarker(active.stdout, outMarker)
                        }
                        val errDeferred = async(Dispatchers.IO) {
                            readUntilErrMarker(active.stderr, errMarker)
                        }
                        val (outText, exitCode) = outDeferred.await()
                        val errText = errDeferred.await()
                        ShellResult(
                            exitCode = exitCode,
                            stdout = outText,
                            stderr = errText
                        )
                    }
                } catch (e: IOException) {
                    destroySessionLocked()
                    ShellResult(exitCode = -1, stdout = "", stderr = e.message ?: "io error")
                }
            }

            if (result == null) {
                destroySessionLocked()
                ShellResult(
                    exitCode = 124,
                    stdout = "",
                    stderr = "timeout after ${spec.timeoutMs}ms",
                    timedOut = true
                )
            } else {
                scheduleIdleClose()
                result
            }
        }
    }

    override fun stream(spec: CommandSpec): Flow<ExecEvent> = channelFlow {
        val process = try {
            startPrivilegedProcess()
        } catch (e: IOException) {
            send(ExecEvent.Stderr(e.message ?: "exec unavailable"))
            send(ExecEvent.Exit(127))
            return@channelFlow
        }

        val writerJob = launch(Dispatchers.IO) {
            try {
                BufferedWriter(OutputStreamWriter(process.outputStream, Charsets.UTF_8)).use { w ->
                    w.write(buildBootstrapPreamble())
                    w.newLine()
                    w.write(spec.script)
                    w.newLine()
                    w.write("exit $?")
                    w.newLine()
                    w.flush()
                }
            } catch (_: IOException) {
                // 子进程提前结束时忽略管道关闭异常
            }
        }

        val outJob = launch(Dispatchers.IO) {
            BufferedReader(InputStreamReader(process.inputStream, Charsets.UTF_8)).use { r ->
                var line = r.readLine()
                while (line != null && isActive) {
                    send(ExecEvent.Stdout(line))
                    line = r.readLine()
                }
            }
        }

        val errJob = launch(Dispatchers.IO) {
            BufferedReader(InputStreamReader(process.errorStream, Charsets.UTF_8)).use { r ->
                var line = r.readLine()
                while (line != null && isActive) {
                    send(ExecEvent.Stderr(line))
                    line = r.readLine()
                }
            }
        }

        val exitCode = withContext(Dispatchers.IO) {
            val code = process.waitFor()
            writerJob.join()
            outJob.join()
            errJob.join()
            code
        }
        send(ExecEvent.Exit(exitCode))

        awaitClose {
            writerJob.cancel()
            outJob.cancel()
            errJob.cancel()
            process.destroyForcibly()
        }
    }

    override fun closeIdleSession() {
        cancelIdleTimer()
        idleScope.launch {
            sessionMutex.withLock {
                destroySessionLocked()
            }
        }
    }

    private fun startPrivilegedProcess(): Process {
        val pb = ProcessBuilder(BackendTokens.elevBin)
        pb.redirectErrorStream(false)
        return pb.start()
    }

    private fun ensureSessionLocked(): PersistentSession {
        val current = session
        if (current != null && current.process.isAlive) {
            return current
        }
        destroySessionLocked()
        val proc = startPrivilegedProcess()
        val created = PersistentSession(
            process = proc,
            writer = BufferedWriter(OutputStreamWriter(proc.outputStream, Charsets.UTF_8)),
            stdout = BufferedReader(InputStreamReader(proc.inputStream, Charsets.UTF_8)),
            stderr = BufferedReader(InputStreamReader(proc.errorStream, Charsets.UTF_8))
        )
        created.writer.write(buildBootstrapPreamble())
        created.writer.newLine()
        created.writer.flush()
        session = created
        return created
    }

    private fun buildBootstrapPreamble(): String {
        return "export PATH=${ShellEscaper.quote(BackendTokens.envPathPrefix)}:\"\$PATH\"; export ASH_STANDALONE=1"
    }

    private fun readUntilOutMarker(reader: BufferedReader, marker: String): Pair<String, Int> {
        val sb = StringBuilder()
        val prefix = "$marker:"
        while (true) {
            val line = reader.readLine() ?: return Pair(sb.toString().trimEnd(), -1)
            if (line.startsWith(prefix)) {
                val rc = line.removePrefix(prefix).trim().toIntOrNull() ?: -1
                return Pair(sb.toString().trimEnd(), rc)
            }
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append(line)
        }
    }

    private fun readUntilErrMarker(reader: BufferedReader, marker: String): String {
        val sb = StringBuilder()
        while (true) {
            val line = reader.readLine() ?: return sb.toString().trimEnd()
            if (line == marker) return sb.toString().trimEnd()
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append(line)
        }
    }

    private fun scheduleIdleClose() {
        cancelIdleTimer()
        idleJob = idleScope.launch {
            delay(idleTimeoutMs)
            sessionMutex.withLock {
                destroySessionLocked()
            }
        }
    }

    private fun cancelIdleTimer() {
        idleJob?.cancel()
        idleJob = null
    }

    private fun destroySessionLocked() {
        val s = session ?: return
        session = null
        runCatching { s.writer.close() }
        runCatching { s.stdout.close() }
        runCatching { s.stderr.close() }
        runCatching { s.process.destroyForcibly() }
    }

    private class PersistentSession(
        val process: Process,
        val writer: BufferedWriter,
        val stdout: BufferedReader,
        val stderr: BufferedReader
    )

    companion object {
        const val DEFAULT_IDLE_TIMEOUT_MS = 60_000L
    }
}
