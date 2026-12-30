package com.lntano.coredeck

import com.lntano.coredeck.core.exec.CommandSpec
import com.lntano.coredeck.core.exec.ExecEvent
import com.lntano.coredeck.core.exec.PrivilegeState
import com.lntano.coredeck.core.exec.ShellEngine
import com.lntano.coredeck.core.exec.ShellResult
import com.lntano.coredeck.core.log.AppLogLevel
import com.lntano.coredeck.core.log.CoreDeckLogger
import com.lntano.coredeck.core.terminal.TerminalController
import com.lntano.coredeck.core.terminal.TerminalStatus
import com.lntano.coredeck.data.SocialCleanerEngine
import com.lntano.coredeck.domain.model.SocialAppTarget
import com.lntano.coredeck.domain.model.SocialCleanCategory
import com.lntano.coredeck.domain.model.SocialScanOutcome
import com.lntano.coredeck.domain.model.SocialSizeFormatter
import com.lntano.coredeck.ui.tools.SocialCleanerViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class SocialFakeShellEngine(
    private val execResult: ShellResult = ShellResult(exitCode = 0, stdout = "", stderr = ""),
    private val streamEvents: List<ExecEvent> = emptyList()
) : ShellEngine {
    val recordedExec = mutableListOf<CommandSpec>()
    val recordedStream = mutableListOf<CommandSpec>()

    override suspend fun checkPrivilege(): PrivilegeState = PrivilegeState.GRANTED

    override suspend fun exec(spec: CommandSpec): ShellResult {
        recordedExec.add(spec)
        return execResult
    }

    override fun stream(spec: CommandSpec): Flow<ExecEvent> = flow {
        recordedStream.add(spec)
        streamEvents.forEach { emit(it) }
    }

    override fun closeIdleSession() {}
}

class SocialCleanerTest {

    private fun wrapScan(body: String): String = buildString {
        appendLine(SocialCleanerEngine.SCAN_BEGIN_MARKER)
        appendLine(body.trim())
        appendLine(SocialCleanerEngine.SCAN_END_MARKER)
    }

    @Test
    fun sizeFormatterHandlesZeroKbMbGb() {
        assertEquals("0 B", SocialSizeFormatter.formatBytes(0L))
        assertEquals("512 B", SocialSizeFormatter.formatBytes(512L))
        assertEquals("2.0 KB", SocialSizeFormatter.formatBytes(2048L))
        assertEquals("1.5 MB", SocialSizeFormatter.formatBytes(1536L * 1024L))
        assertEquals("2.50 GB", SocialSizeFormatter.formatBytes((2.5 * 1024 * 1024 * 1024).toLong()))
    }

    @Test
    fun parseScanOutputHandlesNoiseAndCleanSummary() {
        val rawScan = """
            mksh: warning: dummy preamble
            du: /data/user/0/com.tencent.mm/cache: Permission denied
            ${SocialCleanerEngine.SCAN_BEGIN_MARKER}
            SCAN_UID=0
            SELF_NS=mnt:[4026531840]
            INIT_NS=mnt:[4026531840]
            MNT_ISOLATED=0
            MM_INST=1
            MM_BASE=/data/user/0/com.tencent.mm
            MM_ACC=2
            CAT_WECHAT_BASIC=1024
            CAT_WECHAT_ONDEMAND=2048
            CAT_WECHAT_REBUILDABLE=4096
            QQ_INST=0
            QQ_BASE=
            CAT_QQ_BASIC=999
            CAT_QQ_MEDIA=888
            CAT_QQ_EMOJI=777
            ${SocialCleanerEngine.SCAN_END_MARKER}
            MM_INST=0
        """.trimIndent()
        val payload = SocialCleanerEngine.parseScanOutputStrict(rawScan, nowMs = 1234L)
        assertNotNull(payload)
        val report = payload!!.report
        assertEquals("0", payload.scanUid)
        assertFalse(payload.mountIsolated)
        assertEquals("/data/user/0/com.tencent.mm", payload.mmBase)
        assertTrue(report.wechat.installed)
        assertEquals(2, report.wechat.accountCount)
        assertEquals(1024L * 1024L, report.bytesFor(SocialCleanCategory.WECHAT_BASIC))
        assertEquals(2048L * 1024L, report.bytesFor(SocialCleanCategory.WECHAT_ONDEMAND))
        assertEquals(4096L * 1024L, report.bytesFor(SocialCleanCategory.WECHAT_REBUILDABLE))
        assertFalse(report.qq.installed)
        assertEquals(0L, report.bytesFor(SocialCleanCategory.QQ_BASIC))
        // 未安装应用的选项不计入预计释放
        assertEquals(
            3072L * 1024L,
            report.selectedBytes(SocialCleanCategory.defaultSelection)
        )

        val sum = SocialCleanerEngine.parseCleanSummary(
            "${SocialCleanerEngine.SOCIAL_SUMMARY_PREFIX}1000|3048|2048|42|3|0|com.tencent.mm,com.tencent.mobileqq"
        )
        assertNotNull(sum)
        assertEquals(2048L, sum!!.freedKb)
        assertEquals(42, sum.cleanedItems)
        assertEquals(3, sum.skippedLocked)
        assertEquals(0, sum.failedCount)
        assertEquals(listOf("com.tencent.mm", "com.tencent.mobileqq"), sum.stoppedApps)
    }

    @Test
    fun parseScanOutputRejectsMissingOrIncompleteSentinels() {
        assertNull(SocialCleanerEngine.parseScanOutputStrict("MM_INST=1\nQQ_INST=1"))
        assertNull(
            SocialCleanerEngine.parseScanOutputStrict(
                "${SocialCleanerEngine.SCAN_BEGIN_MARKER}\nMM_INST=1\nQQ_INST=1"
            )
        )
        assertNull(
            SocialCleanerEngine.parseScanOutputStrict(
                "${SocialCleanerEngine.SCAN_END_MARKER}\n${SocialCleanerEngine.SCAN_BEGIN_MARKER}\nMM_INST=1\nQQ_INST=1"
            )
        )
        assertNull(SocialCleanerEngine.parseScanOutput(wrapScan("MM_INST=1")))
        assertNull(SocialCleanerEngine.parseScanOutput(wrapScan("MM_INST=bad\nQQ_INST=0")))
        assertNull(
            "应拒绝残留 DIR| 前缀的畸形 MM_BASE",
            SocialCleanerEngine.parseScanOutputStrict(
                wrapScan("SCAN_UID=0\nMM_INST=1\nMM_BASE=DIR|/data/user/0/com.tencent.mm\nQQ_INST=0")
            )
        )
        assertNull(
            "应拒绝非绝对路径的畸形 QQ_BASE",
            SocialCleanerEngine.parseScanOutputStrict(
                wrapScan("SCAN_UID=0\nMM_INST=0\nQQ_INST=1\nQQ_BASE=relative/path")
            )
        )
    }

    @Test
    fun scanScriptIsReadOnlyPurePosixMultiPathAndHex32() {
        val engine = SocialCleanerEngine(SocialFakeShellEngine())
        val script = engine.buildScanScript()
        assertFalse("常驻会话扫描脚本严禁提前 exit 0", script.contains("exit 0"))
        assertFalse("只读扫描严禁强停应用", script.contains("am force-stop"))
        assertFalse("扫描脚本严禁使用在 mksh 中失效的 #DIR| 剥离", script.contains("#DIR|"))
        assertTrue(script.contains("DIR:/data/user/0/"))
        assertTrue(script.contains("MM_BASE=\"\${MM_DETECT#DIR:}\""))
        assertTrue(script.contains("QQ_BASE=\"\${QQ_DETECT#DIR:}\""))
        assertFalse(
            "扫描脚本不应依赖 awk",
            script.lineSequence().filterNot { it.trimStart().startsWith("#") }.any { it.contains("awk ") }
        )
        assertFalse("扫描脚本不应使用嵌套命令算术展开", script.contains("\$((") && script.contains("\$((MM_BASIC_KB + \$("))
        assertTrue(script.contains(SocialCleanerEngine.SCAN_BEGIN_MARKER))
        assertTrue(script.contains(SocialCleanerEngine.SCAN_END_MARKER))
        assertTrue(script.contains("/data/user/0/"))
        assertTrue(script.contains("/data/data/"))
        assertTrue(script.contains("pm path"))
        assertTrue(script.contains("MNT_ISOLATED"))
        assertTrue(script.contains("/data/media/0/"))
        assertTrue(script.contains("is_hex32"))
        assertTrue(script.contains("du -sk"))
        assertTrue(script.contains("Android/data/com.tencent.mm/MicroMsg/xlog"))
        assertTrue(script.contains("Android/data/com.tencent.mobileqq/files/tencent"))
        assertTrue(script.contains("Android/data/com.tencent.mobileqq/Tencent/MobileQQ/chatpic"))
        assertTrue(script.contains("Android/data/com.tencent.mobileqq/Tencent/MobileQQ/shortvideo"))
    }

    @Test
    fun cleanupScriptRespectsSelectiveStopBatchLsattrPurePosixAndAll23Targets() {
        val engine = SocialCleanerEngine(SocialFakeShellEngine())

        val wechatOnly = engine.buildCleanupScript(setOf(SocialCleanCategory.WECHAT_BASIC))
        assertTrue(wechatOnly.contains("NEED_STOP_MM=1"))
        assertTrue(wechatOnly.contains("NEED_STOP_QQ=0"))
        assertTrue(wechatOnly.contains("SEL_MM_BASIC=1"))
        assertTrue(wechatOnly.contains("SEL_MM_ONDEMAND=0"))
        assertTrue(wechatOnly.contains("SEL_MM_REBUILD=0"))

        val qqOnly = engine.buildCleanupScript(setOf(SocialCleanCategory.QQ_MEDIA))
        assertTrue(qqOnly.contains("NEED_STOP_MM=0"))
        assertTrue(qqOnly.contains("NEED_STOP_QQ=1"))
        assertTrue(qqOnly.contains("SEL_QQ_BASIC=0"))
        assertTrue(qqOnly.contains("SEL_QQ_MEDIA=1"))
        assertTrue(qqOnly.contains("SEL_QQ_EMOJI=0"))

        val all = engine.buildCleanupScript(SocialCleanCategory.entries.toSet())
        assertFalse("清理脚本严禁使用在 mksh 中失效的 #DIR| 剥离", all.contains("#DIR|"))
        assertTrue(all.contains("DIR:/data/user/0/"))
        assertTrue(all.contains("MM_BASE=\"\${MM_DETECT#DIR:}\""))
        assertTrue(all.contains("QQ_BASE=\"\${QQ_DETECT#DIR:}\""))
        assertTrue(all.contains("\"PM:\""))
        assertFalse(
            "清理脚本不应依赖 awk",
            all.lineSequence().filterNot { it.trimStart().startsWith("#") }.any { it.contains("awk ") }
        )
        assertTrue(all.contains("/data/user/0/"))
        assertTrue(all.contains("detect_app_base"))
        assertTrue(all.contains("filter_lsattr_locked"))
        assertTrue(all.contains("/data/media/0/"))
        assertTrue(all.contains("lsattr -d"))
        assertTrue(all.contains("lsattr -R"))
        assertTrue(all.contains("find \"\${dir}\" -mindepth 1 -maxdepth 1 -exec rm -rf -- {} +".replace("\${dir}", "\$dir")))

        // 核对 23 条精确路径关键字
        val requiredSnippets = listOf(
            "/files/xlog",
            "/cdn",
            "/c2c_temp",
            "/avatar",
            "MM_BASE/cache",
            "MM_BASE/code_cache",
            "Android/data/com.tencent.mm/MicroMsg/xlog",
            "/files/public/xlab",
            "/files/public/websearch",
            "/files/public/box",
            "FTS5IndexMicroMsg_encrypt.db*",
            "/emoji",
            "MM_BASE/MicroMsg/emoji",
            "QQ_BASE/cache",
            "beacon_db_*",
            "argus_db_release_v6*",
            "bugly_db_*",
            "/files/ZRes",
            "/files/files/vas_material_folder",
            "Android/data/com.tencent.mobileqq/files/tencent",
            "Android/data/com.tencent.mobileqq/Tencent/MobileQQ/chatpic",
            "Android/data/com.tencent.mobileqq/Tencent/MobileQQ/shortvideo",
            "QQ_BASE/files/emoji"
        )
        requiredSnippets.forEach { snippet ->
            assertTrue("缺少清理路径片段: $snippet", all.contains(snippet))
        }

        // 禁删白名单保护检查
        val protectedSnippets = listOf(
            "/data/user/0/com.tencent.mm",
            "/data/user/0/com.tencent.mobileqq",
            "EnMicroMsg.db*",
            "shared_prefs",
            "MicroMsg/systemInfo.cfg",
            "MicroMsg/CompatibleInfo.cfg",
            "files/mmkv",
            "app_xweb_data",
            "no_backup",
            "files/wekit*",
            "message/media",
            "image2",
            "voice2",
            "video",
            "record",
            "databases/nt_db",
            "databases/[0-9]*.db*",
            "app_xwalk_*",
            "app_libs",
            "files/qqso"
        )
        protectedSnippets.forEach { snippet ->
            assertTrue("缺少禁删白名单保护: $snippet", all.contains(snippet))
        }
    }

    @Test
    fun scanReturnsExplicitErrorsAndLogsOnFailureTimeoutMissingSentinelAndNonRoot() = runTest {
        val logger = CoreDeckLogger()

        // 1) 非零退出且无哨兵
        val failOutcome = SocialCleanerEngine(
            SocialFakeShellEngine(ShellResult(exitCode = 127, stdout = "", stderr = "command failed")),
            logger
        ).scan()
        assertTrue(failOutcome is SocialScanOutcome.Error)
        assertEquals(127, (failOutcome as SocialScanOutcome.Error).exitCode)

        // 2) 超时
        val timeoutOutcome = SocialCleanerEngine(
            SocialFakeShellEngine(ShellResult(exitCode = 124, stdout = "", stderr = "timeout", timedOut = true)),
            logger
        ).scan()
        assertTrue(timeoutOutcome is SocialScanOutcome.Error)
        assertTrue((timeoutOutcome as SocialScanOutcome.Error).timedOut)

        // 3) 退出码为 0 但缺少哨兵
        val missingSentinel = SocialCleanerEngine(
            SocialFakeShellEngine(ShellResult(exitCode = 0, stdout = "MM_INST=1\nQQ_INST=1", stderr = "")),
            logger
        ).scan()
        assertTrue(missingSentinel is SocialScanOutcome.Error)

        // 4) 非特权 UID
        val nonRoot = SocialCleanerEngine(
            SocialFakeShellEngine(
                ShellResult(
                    exitCode = 0,
                    stdout = wrapScan("SCAN_UID=10234\nMM_INST=0\nQQ_INST=0"),
                    stderr = ""
                )
            ),
            logger
        ).scan()
        assertTrue(nonRoot is SocialScanOutcome.Error)
        assertTrue((nonRoot as SocialScanOutcome.Error).reason.contains("10234"))

        val errors = logger.entries.value.filter { it.level == AppLogLevel.ERROR }
        assertEquals(4, errors.size)
    }

    @Test
    fun scanReportsMountIsolatedWarningWhenPmPathMatches() = runTest {
        val logger = CoreDeckLogger()
        val fake = SocialFakeShellEngine(
            ShellResult(
                exitCode = 0,
                stdout = wrapScan(
                    """
                    SCAN_UID=0
                    SELF_NS=mnt:[111]
                    INIT_NS=mnt:[222]
                    MNT_ISOLATED=1
                    MM_INST=1
                    MM_BASE=
                    MM_ACC=0
                    QQ_INST=1
                    QQ_BASE=
                    """.trimIndent()
                ),
                stderr = ""
            )
        )
        val outcome = SocialCleanerEngine(fake, logger).scan()
        assertTrue(outcome is SocialScanOutcome.Success)
        val ok = outcome as SocialScanOutcome.Success
        assertTrue(ok.mountIsolated)
        assertTrue(ok.report.wechat.installed)
        assertTrue(ok.report.qq.installed)
        assertEquals(0L, ok.report.wechat.totalBytes)
        assertTrue(logger.entries.value.any { it.level == AppLogLevel.WARN })
    }

    @Test
    fun defaultSelectionMatchesSpec() {
        val defaults = SocialCleanCategory.defaultSelection
        assertEquals(
            setOf(
                SocialCleanCategory.WECHAT_BASIC,
                SocialCleanCategory.WECHAT_ONDEMAND,
                SocialCleanCategory.QQ_BASIC
            ),
            defaults
        )
        assertFalse(SocialCleanCategory.WECHAT_REBUILDABLE in defaults)
        assertFalse(SocialCleanCategory.QQ_MEDIA in defaults)
        assertFalse(SocialCleanCategory.QQ_EMOJI in defaults)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun viewModelScansFiltersUninstalledAndRescansAfterCleanup() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val fake = SocialFakeShellEngine(
                execResult = ShellResult(
                    exitCode = 0,
                    stdout = wrapScan(
                        """
                        SCAN_UID=0
                        MM_INST=1
                        MM_ACC=1
                        CAT_WECHAT_BASIC=100
                        CAT_WECHAT_ONDEMAND=200
                        CAT_WECHAT_REBUILDABLE=300
                        QQ_INST=0
                        """.trimIndent()
                    ),
                    stderr = ""
                ),
                streamEvents = listOf(
                    ExecEvent.Stdout("cleaning"),
                    ExecEvent.Stdout("${SocialCleanerEngine.SOCIAL_SUMMARY_PREFIX}100|400|300|5|1|0|com.tencent.mm"),
                    ExecEvent.Exit(0)
                )
            )
            val vm = SocialCleanerViewModel(SocialCleanerEngine(fake), dispatcher)
            vm.scan()
            advanceUntilIdle()

            val afterScan = vm.uiState.value
            assertFalse(afterScan.scanFailed)
            assertNull(afterScan.scanErrorReason)
            assertEquals(300L * 1024L, afterScan.selectedEstimatedBytes)
            assertEquals(listOf(SocialAppTarget.WECHAT), afterScan.selectedAppsToStop)
            assertFalse(afterScan.hasCautionSelection)

            // 未安装 QQ 切换无效
            vm.toggleCategory(SocialCleanCategory.QQ_MEDIA)
            assertFalse(SocialCleanCategory.QQ_MEDIA in vm.uiState.value.selectedCategories)

            // 勾选微信进阶可重建项
            vm.toggleCategory(SocialCleanCategory.WECHAT_REBUILDABLE)
            assertEquals(600L * 1024L, vm.uiState.value.selectedEstimatedBytes)
            assertTrue(vm.uiState.value.hasCautionSelection)

            // 清理流应拦截哨兵行并回填汇总
            val emitted = vm.buildCleanFlow().toList()
            assertEquals(2, emitted.size)
            assertEquals(ExecEvent.Stdout("cleaning"), emitted[0])
            assertEquals(ExecEvent.Exit(0), emitted[1])
            assertEquals(300L, vm.uiState.value.lastSummary?.freedKb)

            // 完成后自动复扫
            vm.onCleanFinished()
            advanceUntilIdle()
            assertEquals(2, fake.recordedExec.size)
            assertEquals("social.scan", fake.recordedExec.first().label)
            assertEquals("social.cleanup", fake.recordedStream.first().label)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun viewModelExposesErrorStateWithoutFakingUninstalledReport() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val fake = SocialFakeShellEngine(
                execResult = ShellResult(exitCode = 1, stdout = "", stderr = "broken pipe")
            )
            val logger = CoreDeckLogger()
            val vm = SocialCleanerViewModel(SocialCleanerEngine(fake, logger), dispatcher, logger)
            vm.scan()
            advanceUntilIdle()

            val state = vm.uiState.value
            assertTrue(state.scanFailed)
            assertNotNull(state.scanErrorReason)
            assertNull("扫描失败时绝不能生成伪造的未安装报告", state.scanReport)
            assertFalse(state.hasEffectiveSelection)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun terminalRunStreamTriggersRescanAndRefreshesUiToZero() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            var scanCount = 0
            var sawCleaningTrueDuringStream = false
            lateinit var vm: SocialCleanerViewModel

            val sequentialShell = object : ShellEngine {
                override suspend fun checkPrivilege(): PrivilegeState = PrivilegeState.GRANTED

                override suspend fun exec(spec: CommandSpec): ShellResult {
                    scanCount++
                    val basicKb = if (scanCount == 1) 25_026L else 0L
                    return ShellResult(
                        exitCode = 0,
                        stdout = wrapScan(
                            """
                            SCAN_UID=0
                            MM_INST=1
                            MM_BASE=/data/user/0/com.tencent.mm
                            MM_ACC=1
                            CAT_WECHAT_BASIC=$basicKb
                            QQ_INST=1
                            QQ_BASE=/data/user/0/com.tencent.mobileqq
                            CAT_QQ_BASIC=0
                            """.trimIndent()
                        ),
                        stderr = ""
                    )
                }

                override fun stream(spec: CommandSpec): Flow<ExecEvent> = channelFlow {
                    sawCleaningTrueDuringStream = vm.uiState.value.isCleaning
                    send(ExecEvent.Stdout("cleaning internal cache"))
                    send(ExecEvent.Stdout("${SocialCleanerEngine.SOCIAL_SUMMARY_PREFIX}1000|26026|25026|12|0|0|com.tencent.mm"))
                    send(ExecEvent.Exit(0))
                    // 模拟修复后的 ProcessShellEngine.stream：Exit 后不使用 awaitClose 阻塞，立刻结束流
                }

                override fun closeIdleSession() {}
            }

            vm = SocialCleanerViewModel(SocialCleanerEngine(sequentialShell), dispatcher)
            vm.scan()
            advanceUntilIdle()
            assertEquals(25_026L * 1024L, vm.uiState.value.selectedEstimatedBytes)
            assertEquals(1, scanCount)

            val terminal = TerminalController()
            var finishedCode: Int? = null
            terminal.runStream(
                title = "social",
                flow = vm.buildCleanFlow(),
                onFinished = { code ->
                    finishedCode = code
                    vm.onCleanFinished()
                }
            )

            // TerminalController 在 Dispatchers.IO 执行收集，轮询等待其触发回调
            withTimeout(3_000L) {
                while (finishedCode == null || terminal.state.value.status == TerminalStatus.RUNNING) {
                    delay(10L)
                }
            }
            advanceUntilIdle()

            assertTrue("清理期间 isCleaning 应置为 true", sawCleaningTrueDuringStream)
            assertEquals(0, finishedCode)
            assertEquals(TerminalStatus.SUCCEEDED, terminal.state.value.status)
            assertFalse("清理结束后必须释放 isCleaning", vm.uiState.value.isCleaning)
            assertEquals("清理结束后必须自动触发第二次扫描", 2, scanCount)
            assertEquals(0L, vm.uiState.value.selectedEstimatedBytes)
            assertEquals(25_026L, vm.uiState.value.lastSummary?.freedKb)
        } finally {
            Dispatchers.resetMain()
        }
    }
}
