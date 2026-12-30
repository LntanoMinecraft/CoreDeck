package com.lntano.coredeck

import com.lntano.coredeck.core.exec.BackendTokens
import com.lntano.coredeck.core.log.AppLogEntry
import com.lntano.coredeck.core.log.AppLogFilter
import com.lntano.coredeck.core.log.AppLogLevel
import com.lntano.coredeck.core.log.CoreDeckLogger
import com.lntano.coredeck.ui.logs.AppLogsViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.ZoneId

class CoreDeckLoggerTest {

    @Test
    fun ringBufferCapsEntriesAndOrdersNewestFirst() {
        val logger = CoreDeckLogger(logDir = null, maxEntries = 10)
        for (i in 1..15) {
            logger.info("Test", "entry-$i")
        }
        val list = logger.entries.value
        assertEquals(10, list.size)
        assertEquals("entry-15", list.first().summary)
        assertEquals("entry-6", list.last().summary)
    }

    @Test
    fun failedShellEntryMatchesBothShellAndErrorFilters() {
        val logger = CoreDeckLogger(logDir = null)
        logger.info("Overview", "probe ok")
        logger.warn("SocialCleaner", "isolated mount")
        logger.shell("[social.scan] rc=0", durationMs = 20L, exitCode = 0, isError = false)
        logger.shell("[social.scan] rc=1", durationMs = 30L, exitCode = 1, isError = true)

        val all = logger.entries.value
        assertEquals(4, CoreDeckLogger.filterEntries(all, AppLogFilter.ALL).size)
        assertEquals(2, CoreDeckLogger.filterEntries(all, AppLogFilter.SHELL).size)
        assertEquals(1, CoreDeckLogger.filterEntries(all, AppLogFilter.WARN).size)
        assertEquals(1, CoreDeckLogger.filterEntries(all, AppLogFilter.ERROR).size)
        assertEquals(AppLogLevel.ERROR, CoreDeckLogger.filterEntries(all, AppLogFilter.ERROR).first().level)

        val counts = CoreDeckLogger.computeCounts(all)
        assertEquals(4, counts.all)
        assertEquals(2, counts.shell)
        assertEquals(1, counts.warn)
        assertEquals(1, counts.error)
    }

    @Test
    fun entryPreformatsTimestampAndMetaText() {
        val entry = AppLogEntry(
            id = 1L,
            timestampMs = 1_700_000_000_000L,
            level = AppLogLevel.SHELL,
            tag = CoreDeckLogger.TAG_SHELL,
            summary = "cmd",
            exitCode = 0,
            durationMs = 42L
        )
        assertEquals(CoreDeckLogger.formatTimestampShort(1_700_000_000_000L), entry.formattedTime)
        assertEquals("rc=0 · 42 ms", entry.metaText)

        val noMeta = entry.copy(
            exitCode = null,
            durationMs = null,
            metaText = CoreDeckLogger.buildMetaText(null, null)
        )
        assertEquals("", noMeta.metaText)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun appLogsViewModelFiltersExpandsAndClears() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val logger = CoreDeckLogger(logDir = null)
            logger.info("Overview", "ok")
            logger.warn("SocialCleaner", "warn-1")
            logger.shell("[social.scan] rc=1", exitCode = 1, durationMs = 12L, isError = true)

            val vm = AppLogsViewModel(logger, computeDispatcher = dispatcher)
            val collectJob = launch { vm.uiState.collect() }
            advanceUntilIdle()

            assertEquals(3, vm.uiState.value.counts.all)
            assertEquals(1, vm.uiState.value.counts.shell)
            assertEquals(1, vm.uiState.value.counts.warn)
            assertEquals(1, vm.uiState.value.counts.error)
            assertEquals(3, vm.uiState.value.filteredEntries.size)

            vm.selectFilter(AppLogFilter.ERROR)
            advanceUntilIdle()
            assertEquals(1, vm.uiState.value.filteredEntries.size)
            val errId = vm.uiState.value.filteredEntries.first().id

            vm.toggleExpanded(errId)
            advanceUntilIdle()
            assertTrue(errId in vm.uiState.value.expandedIds)

            vm.clearLogs()
            advanceUntilIdle()
            assertEquals(0, vm.uiState.value.counts.all)
            assertTrue(vm.uiState.value.filteredEntries.isEmpty())
            assertTrue(vm.uiState.value.expandedIds.isEmpty())

            collectJob.cancel()
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun sanitizeRedactsBackendTokensWhilePreservingDiagnostics() {
        val raw = "\u001B[1;31merr\u001B[0m path=${BackendTokens.primaryPath} " +
            "dir=/data/user/0/com.tencent.mm rc=1 SELF_NS=mnt:[111] INIT_NS=mnt:[222]"
        val clean = CoreDeckLogger.sanitize(raw)
        assertFalse(clean.contains("\u001B["))
        assertFalse(clean.contains(BackendTokens.primaryBin, ignoreCase = true))
        assertTrue(clean.contains("/data/user/0/com.tencent.mm"))
        assertTrue(clean.contains("rc=1"))
        assertTrue(clean.contains("SELF_NS=mnt:[111]"))
        assertTrue(clean.contains("INIT_NS=mnt:[222]"))
    }

    @Test
    fun diskPersistenceRotatesRestoresAndClears() = runTest {
        val tempDir = Files.createTempDirectory("coredeck_log_test").toFile()
        try {
            val logger = CoreDeckLogger(logDir = tempDir, maxEntries = 50, maxFileBytes = 400L)
            for (i in 1..12) {
                logger.info(
                    "Disk",
                    "line-$i",
                    detail = "payload-$i-" + "x".repeat(60)
                )
            }
            logger.flushForTest()

            val curFile = File(tempDir, CoreDeckLogger.CURRENT_LOG_FILE)
            val prevFile = File(tempDir, CoreDeckLogger.PREV_LOG_FILE)
            assertTrue("应生成当前日志文件", curFile.isFile)
            assertTrue("超过 maxFileBytes 后应滚动生成 prev 日志文件", prevFile.isFile)

            // 新实例应恢复历史条目（包含多行 detail）
            val restoredLogger = CoreDeckLogger(logDir = tempDir, maxEntries = 50, maxFileBytes = 400L)
            restoredLogger.flushForTest()
            assertTrue(restoredLogger.entries.value.isNotEmpty())
            assertEquals("line-12", restoredLogger.entries.value.first().summary)

            // clear 应同步清空内存和磁盘
            restoredLogger.clear()
            restoredLogger.flushForTest()
            assertTrue(restoredLogger.entries.value.isEmpty())
            assertFalse(curFile.exists())
            assertFalse(prevFile.exists())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun formatExportTextOutputsChronologicalReport() {
        val logger = CoreDeckLogger(logDir = null)
        logger.info("A", "first", "d1\nd2")
        logger.error("B", "second", exitCode = 2, durationMs = 55L)
        val text = CoreDeckLogger.formatExportText(logger.entries.value, ZoneId.of("UTC"))
        assertTrue(text.contains("CoreDeck Diagnostic Log (entries=2)"))
        val idxFirst = text.indexOf("first")
        val idxSecond = text.indexOf("second")
        assertTrue("导出文本应按时间升序排列", idxFirst in 1 until idxSecond)
        assertTrue(text.contains("rc=2 55ms"))
        assertTrue(text.contains("  d1\n  d2"))
    }
}
