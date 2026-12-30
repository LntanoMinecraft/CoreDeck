package com.lntano.coredeck

import com.lntano.coredeck.core.exec.CommandSpec
import com.lntano.coredeck.core.exec.ExecEvent
import com.lntano.coredeck.core.exec.PrivilegeState
import com.lntano.coredeck.core.exec.ShellEngine
import com.lntano.coredeck.core.exec.ShellResult
import com.lntano.coredeck.data.SocialCleanerEngine
import com.lntano.coredeck.domain.model.SocialAppTarget
import com.lntano.coredeck.domain.model.SocialCleanCategory
import com.lntano.coredeck.domain.model.SocialSizeFormatter
import com.lntano.coredeck.ui.tools.SocialCleanerViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class SocialFakeShellEngine(
    private val execOutput: String = "",
    private val streamEvents: List<ExecEvent> = emptyList()
) : ShellEngine {
    val recordedExec = mutableListOf<String>()
    val recordedStream = mutableListOf<String>()

    override suspend fun checkPrivilege(): PrivilegeState = PrivilegeState.GRANTED

    override suspend fun exec(spec: CommandSpec): ShellResult {
        recordedExec.add(spec.script)
        return ShellResult(exitCode = 0, stdout = execOutput, stderr = "")
    }

    override fun stream(spec: CommandSpec): Flow<ExecEvent> = flow {
        recordedStream.add(spec.script)
        streamEvents.forEach { emit(it) }
    }

    override fun closeIdleSession() {}
}

class SocialCleanerTest {

    @Test
    fun sizeFormatterHandlesZeroKbMbGb() {
        assertEquals("0 B", SocialSizeFormatter.formatBytes(0L))
        assertEquals("512 B", SocialSizeFormatter.formatBytes(512L))
        assertEquals("2.0 KB", SocialSizeFormatter.formatBytes(2048L))
        assertEquals("1.5 MB", SocialSizeFormatter.formatBytes(1536L * 1024L))
        assertEquals("2.50 GB", SocialSizeFormatter.formatBytes((2.5 * 1024 * 1024 * 1024).toLong()))
    }

    @Test
    fun parseScanOutputAndCleanSummary() {
        val rawScan = """
            MM_INST=1
            MM_ACC=2
            CAT_WECHAT_BASIC=1024
            CAT_WECHAT_ONDEMAND=2048
            CAT_WECHAT_REBUILDABLE=4096
            QQ_INST=0
            CAT_QQ_BASIC=999
            CAT_QQ_MEDIA=888
            CAT_QQ_EMOJI=777
        """.trimIndent()
        val report = SocialCleanerEngine.parseScanOutput(rawScan, nowMs = 1234L)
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
    fun scanScriptIsReadOnlyUsesPhysicalPathAndHex32() {
        val engine = SocialCleanerEngine(SocialFakeShellEngine())
        val script = engine.buildScanScript()
        assertFalse("常驻会话扫描脚本严禁提前 exit 0", script.contains("exit 0"))
        assertFalse("只读扫描严禁强停应用", script.contains("am force-stop"))
        assertTrue(script.contains("/data/media/0/"))
        assertTrue(script.contains("is_hex32"))
        assertTrue(script.contains("du -sk"))
        assertTrue(script.contains("Android/data/com.tencent.mm/MicroMsg/xlog"))
        assertTrue(script.contains("Android/data/com.tencent.mobileqq/files/tencent"))
        assertTrue(script.contains("Android/data/com.tencent.mobileqq/Tencent/MobileQQ/chatpic"))
        assertTrue(script.contains("Android/data/com.tencent.mobileqq/Tencent/MobileQQ/shortvideo"))
    }

    @Test
    fun cleanupScriptRespectsSelectiveStopBatchLsattrAndAll23Targets() {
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
        // 性能要求：外部走 /data/media/0/，目录级 lsattr -d 与单次 lsattr -R 批量检测，且仅删除子项保留父目录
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
                execOutput = """
                    MM_INST=1
                    MM_ACC=1
                    CAT_WECHAT_BASIC=100
                    CAT_WECHAT_ONDEMAND=200
                    CAT_WECHAT_REBUILDABLE=300
                    QQ_INST=0
                """.trimIndent(),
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
        } finally {
            Dispatchers.resetMain()
        }
    }
}
