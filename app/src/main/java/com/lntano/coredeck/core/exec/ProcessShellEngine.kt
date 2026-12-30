package com.lntano.coredeck.core.exec

import com.lntano.coredeck.core.log.CoreDeckLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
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
import java.util.ArrayDeque
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 双通道 Shell 执行引擎：
 * 1) 短命令通道：懒创建常驻会话，Mutex 串行 + UUID 哨兵行 + 60 秒空闲自动释放。
 * 2) 长任务流式通道：每次启动独立隔离进程，并发读取双流并在取消时强制销毁。
 * 3) 全局挂载命名空间：启动前自动探测并缓存 MOUNT_MASTER -> NSENTER -> PLAIN，绕过 AppDataIsolation。
 */
class ProcessShellEngine(
    private val idleTimeoutMs: Long = DEFAULT_IDLE_TIMEOUT_MS,
    private val logger: CoreDeckLogger? = null
) : ShellEngine {

    private enum class LaunchMode {
        MOUNT_MASTER,
        NSENTER,
        PLAIN
    }

    private data class ProbeOutcome(
        val uid: String = "",
        val selfNs: String = "",
        val initNs: String = "",
        val error: String = "",
        val ioUnavailable: Boolean = false
    ) {
        val isGlobalNamespace: Boolean
            get() = uid == "0" && (initNs.isEmpty() || selfNs == initNs)
    }

    private val probeMutex = Mutex()
    @Volatile
    private var cachedLaunchMode: LaunchMode? = null

    private val sessionMutex = Mutex()
    private val idleScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var idleJob: Job? = null
    private var session: PersistentSession? = null

    override suspend fun checkPrivilege(): PrivilegeState = withContext(Dispatchers.IO) {
        val result = exec(
            CommandSpec(
                script = "id -u",
                timeoutMs = 10_000L,
                label = "shell.check_privilege"
            )
        )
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
        val startNs = System.nanoTime()
        val mode = resolveLaunchMode()
        val tagLabel = spec.label.ifBlank { summarizeScript(spec.script) }

        val finalResult = sessionMutex.withLock {
            cancelIdleTimer()
            val active = try {
                ensureSessionLocked(mode)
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
                // stdout EOF 表示常驻子进程异常退出，立即回收避免后续复用到死会话
                if (result.exitCode == -1) {
                    destroySessionLocked()
                } else {
                    scheduleIdleClose()
                }
                result
            }
        }

        val durationMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)
        val detail = buildExecDetail(mode, spec.script, finalResult)
        val timeoutTag = if (finalResult.timedOut) " (timeout)" else ""
        logger?.shell(
            summary = "[$tagLabel] rc=${finalResult.exitCode}$timeoutTag · ${durationMs}ms",
            detail = detail,
            exitCode = finalResult.exitCode,
            durationMs = durationMs,
            isError = !finalResult.isSuccess
        )
        finalResult
    }

    override fun stream(spec: CommandSpec): Flow<ExecEvent> = channelFlow {
        val startNs = System.nanoTime()
        val tagLabel = spec.label.ifBlank { summarizeScript(spec.script) }
        val mode = resolveLaunchMode()
        val logged = AtomicBoolean(false)
        val errRing = ArrayDeque<String>(STREAM_ERR_TAIL_LINES)
        val outRing = ArrayDeque<String>(STREAM_OUT_TAIL_LINES)

        fun recordTail(ring: ArrayDeque<String>, maxLines: Int, line: String) {
            synchronized(ring) {
                if (ring.size >= maxLines) ring.removeFirst()
                ring.addLast(line)
            }
        }

        fun snapshotTail(ring: ArrayDeque<String>, maxChars: Int): String {
            val joined = synchronized(ring) { ring.joinToString("\n") }
            return if (joined.length > maxChars) joined.takeLast(maxChars) else joined
        }

        val process = try {
            startPrivilegedProcess(mode)
        } catch (e: IOException) {
            val durationMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)
            if (logged.compareAndSet(false, true)) {
                logger?.shell(
                    summary = "[$tagLabel] rc=127 (init failed) · ${durationMs}ms",
                    detail = "mode=${mode.name}\ncmd=${previewScript(spec.script)}\nerr=${e.message ?: "exec unavailable"}",
                    exitCode = 127,
                    durationMs = durationMs,
                    isError = true
                )
            }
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
                    recordTail(outRing, STREAM_OUT_TAIL_LINES, line)
                    send(ExecEvent.Stdout(line))
                    line = r.readLine()
                }
            }
        }

        val errJob = launch(Dispatchers.IO) {
            BufferedReader(InputStreamReader(process.errorStream, Charsets.UTF_8)).use { r ->
                var line = r.readLine()
                while (line != null && isActive) {
                    recordTail(errRing, STREAM_ERR_TAIL_LINES, line)
                    send(ExecEvent.Stderr(line))
                    line = r.readLine()
                }
            }
        }

        try {
            val exitCode = withContext(Dispatchers.IO) {
                val code = process.waitFor()
                writerJob.join()
                outJob.join()
                errJob.join()
                code
            }
            val durationMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)
            if (logged.compareAndSet(false, true)) {
                val detail = buildStreamDetail(
                    mode = mode,
                    script = spec.script,
                    errTail = snapshotTail(errRing, MAX_STDERR_LOG_CHARS),
                    outTail = if (exitCode != 0) snapshotTail(outRing, MAX_STDOUT_LOG_CHARS) else ""
                )
                logger?.shell(
                    summary = "[$tagLabel] stream rc=$exitCode · ${durationMs}ms",
                    detail = detail,
                    exitCode = exitCode,
                    durationMs = durationMs,
                    isError = exitCode != 0
                )
            }
            send(ExecEvent.Exit(exitCode))
        } finally {
            // 取消或正常结束均立刻回收资源；不使用 awaitClose 避免 Exit 后流永久挂起阻断 onFinished
            if (logged.compareAndSet(false, true)) {
                val durationMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)
                logger?.shell(
                    summary = "[$tagLabel] stream cancelled · ${durationMs}ms",
                    detail = buildStreamDetail(
                        mode = mode,
                        script = spec.script,
                        errTail = snapshotTail(errRing, MAX_STDERR_LOG_CHARS),
                        outTail = ""
                    ),
                    exitCode = -1,
                    durationMs = durationMs,
                    isError = false
                )
            }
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

    private suspend fun resolveLaunchMode(): LaunchMode {
        cachedLaunchMode?.let { return it }
        return probeMutex.withLock {
            cachedLaunchMode?.let { return@withLock it }

            val mmOutcome = probeMode(LaunchMode.MOUNT_MASTER)
            if (mmOutcome.ioUnavailable) {
                return@withLock LaunchMode.PLAIN
            }
            if (mmOutcome.isGlobalNamespace) {
                cachedLaunchMode = LaunchMode.MOUNT_MASTER
                logger?.info(
                    CoreDeckLogger.TAG_SHELL,
                    "Global mount namespace enabled (MOUNT_MASTER)",
                    "selfNs=${mmOutcome.selfNs} initNs=${mmOutcome.initNs}"
                )
                return@withLock LaunchMode.MOUNT_MASTER
            }

            val nsOutcome = probeMode(LaunchMode.NSENTER)
            if (nsOutcome.isGlobalNamespace) {
                cachedLaunchMode = LaunchMode.NSENTER
                logger?.info(
                    CoreDeckLogger.TAG_SHELL,
                    "Global mount namespace enabled (NSENTER)",
                    "selfNs=${nsOutcome.selfNs} initNs=${nsOutcome.initNs}"
                )
                return@withLock LaunchMode.NSENTER
            }

            val plainOutcome = if (mmOutcome.uid == "0" || nsOutcome.uid == "0") {
                mmOutcome
            } else {
                probeMode(LaunchMode.PLAIN)
            }

            if (plainOutcome.uid == "0") {
                cachedLaunchMode = LaunchMode.PLAIN
                logger?.warn(
                    CoreDeckLogger.TAG_SHELL,
                    "Fallback to inherited mount namespace (PLAIN)",
                    "mountMaster=(uid=${mmOutcome.uid}, self=${mmOutcome.selfNs}, init=${mmOutcome.initNs}, err=${mmOutcome.error}) " +
                        "nsenter=(uid=${nsOutcome.uid}, self=${nsOutcome.selfNs}, init=${nsOutcome.initNs}, err=${nsOutcome.error})"
                )
            }
            // 未授权（uid != 0）时严禁缓存，确保授权后可重新探测全局命名空间
            LaunchMode.PLAIN
        }
    }

    private suspend fun probeMode(mode: LaunchMode): ProbeOutcome = withContext(Dispatchers.IO) {
        val process = try {
            startPrivilegedProcess(mode)
        } catch (e: IOException) {
            return@withContext ProbeOutcome(
                error = e.message ?: "io unavailable",
                ioUnavailable = true
            )
        }

        val outcome = withTimeoutOrNull(PROBE_TIMEOUT_MS) {
            try {
                BufferedWriter(OutputStreamWriter(process.outputStream, Charsets.UTF_8)).use { w ->
                    w.write(
                        "printf 'UID=%s\\nSELF_NS=%s\\nINIT_NS=%s\\n' " +
                            "\"\$(id -u 2>/dev/null)\" " +
                            "\"\$(readlink /proc/self/ns/mnt 2>/dev/null)\" " +
                            "\"\$(readlink /proc/1/ns/mnt 2>/dev/null)\""
                    )
                    w.newLine()
                    w.write("exit 0")
                    w.newLine()
                    w.flush()
                }
                coroutineScope {
                    val outDeferred = async(Dispatchers.IO) {
                        BufferedReader(InputStreamReader(process.inputStream, Charsets.UTF_8)).use {
                            it.readText()
                        }
                    }
                    val errDeferred = async(Dispatchers.IO) {
                        BufferedReader(InputStreamReader(process.errorStream, Charsets.UTF_8)).use {
                            it.readText()
                        }
                    }
                    val outText = outDeferred.await()
                    val errText = errDeferred.await()
                    runCatching { process.waitFor() }
                    val kv = HashMap<String, String>()
                    outText.lineSequence().forEach { raw ->
                        val line = raw.trim()
                        val eq = line.indexOf('=')
                        if (eq > 0) {
                            kv[line.substring(0, eq)] = line.substring(eq + 1).trim()
                        }
                    }
                    ProbeOutcome(
                        uid = kv["UID"].orEmpty(),
                        selfNs = kv["SELF_NS"].orEmpty(),
                        initNs = kv["INIT_NS"].orEmpty(),
                        error = errText.trim().take(240)
                    )
                }
            } catch (e: IOException) {
                ProbeOutcome(error = e.message ?: "probe io error")
            }
        }

        runCatching { process.destroyForcibly() }
        outcome ?: ProbeOutcome(error = "probe timeout")
    }

    private fun buildProcessBuilder(mode: LaunchMode): ProcessBuilder {
        val pb = when (mode) {
            LaunchMode.MOUNT_MASTER -> ProcessBuilder(BackendTokens.elevBin, BackendTokens.argMountMaster)
            LaunchMode.NSENTER -> {
                val sh = ShellEscaper.quote(BackendTokens.shellBin)
                val bb1 = ShellEscaper.quote(BackendTokens.busyboxPath)
                val bb2 = ShellEscaper.quote(BackendTokens.ksuBusyboxPath)
                val bb3 = ShellEscaper.quote(BackendTokens.apBusyboxPath)
                val nsCmd = "if command -v nsenter >/dev/null 2>&1; then exec nsenter -t 1 -m $sh; " +
                    "elif [ -x $bb1 ]; then exec $bb1 nsenter -t 1 -m $sh; " +
                    "elif [ -x $bb2 ]; then exec $bb2 nsenter -t 1 -m $sh; " +
                    "elif [ -x $bb3 ]; then exec $bb3 nsenter -t 1 -m $sh; " +
                    "else exec $sh; fi"
                ProcessBuilder(BackendTokens.elevBin, "-c", nsCmd)
            }
            LaunchMode.PLAIN -> ProcessBuilder(BackendTokens.elevBin)
        }
        pb.redirectErrorStream(false)
        return pb
    }

    private fun startPrivilegedProcess(mode: LaunchMode): Process {
        return buildProcessBuilder(mode).start()
    }

    private fun ensureSessionLocked(mode: LaunchMode): PersistentSession {
        val current = session
        if (current != null && current.process.isAlive && current.mode == mode) {
            return current
        }
        destroySessionLocked()
        val proc = startPrivilegedProcess(mode)
        val created = PersistentSession(
            mode = mode,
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

    private fun buildExecDetail(mode: LaunchMode, script: String, result: ShellResult): String {
        return buildString {
            append("mode=").append(mode.name).append('\n')
            append("cmd=").append(previewScript(script))
            if (result.stderr.isNotBlank()) {
                append("\nstderr:\n").append(result.stderr.trim().take(MAX_STDERR_LOG_CHARS))
            }
            if (!result.isSuccess && result.stdout.isNotBlank()) {
                append("\nstdout:\n").append(result.stdout.trim().take(MAX_STDOUT_LOG_CHARS))
            }
        }
    }

    private fun buildStreamDetail(
        mode: LaunchMode,
        script: String,
        errTail: String,
        outTail: String
    ): String {
        return buildString {
            append("mode=").append(mode.name).append('\n')
            append("cmd=").append(previewScript(script))
            if (errTail.isNotBlank()) {
                append("\nstderr:\n").append(errTail)
            }
            if (outTail.isNotBlank()) {
                append("\nstdout:\n").append(outTail)
            }
        }
    }

    private fun summarizeScript(script: String): String {
        val firstLine = script.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
            .orEmpty()
        return firstLine.take(80).ifEmpty { "cmd" }
    }

    private fun previewScript(script: String): String {
        return script.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .take(3)
            .joinToString(" ; ")
            .take(240)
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
        val mode: LaunchMode,
        val process: Process,
        val writer: BufferedWriter,
        val stdout: BufferedReader,
        val stderr: BufferedReader
    )

    companion object {
        const val DEFAULT_IDLE_TIMEOUT_MS = 60_000L
        private const val PROBE_TIMEOUT_MS = 4_000L
        private const val STREAM_ERR_TAIL_LINES = 30
        private const val STREAM_OUT_TAIL_LINES = 15
        private const val MAX_STDERR_LOG_CHARS = 1800
        private const val MAX_STDOUT_LOG_CHARS = 1200
    }
}
