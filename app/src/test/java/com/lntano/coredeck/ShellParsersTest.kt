package com.lntano.coredeck

import com.lntano.coredeck.core.exec.ShellParsers
import com.lntano.coredeck.domain.model.SnapshotPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

class ShellParsersTest {
    @Test
    fun parseModulePropHandlesEqualsInValues() {
        val raw = """
            # comment
            id=demo_mod
            name=Equal=Sign Module
            version=v1=rc2
            description=a=b=c
        """.trimIndent()
        val parsed = ShellParsers.parseModuleProp(raw)
        assertEquals("demo_mod", parsed["id"])
        assertEquals("Equal=Sign Module", parsed["name"])
        assertEquals("v1=rc2", parsed["version"])
        assertEquals("a=b=c", parsed["description"])
    }

    @Test
    fun parsePackageLinesHandlesBase64DoubleEqualsAndMultiUid() {
        val output = """
            package:/data/app/~~AbCdEf==/com.example.one-XyZ123==/base.apk=com.example.one uid:10234
            package:/system/app/SysTool/SysTool.apk=com.android.systool uid:1000,101000
        """.trimIndent()
        val parsed = ShellParsers.parsePackageLines(output, setOf("com.example.one"))
        assertEquals(2, parsed.size)
        assertEquals("com.example.one", parsed[0].packageName)
        assertEquals("/data/app/~~AbCdEf==/com.example.one-XyZ123==/base.apk", parsed[0].apkPath)
        assertEquals(10234, parsed[0].uid)
        assertTrue(parsed[0].isUserApp)

        assertEquals("com.android.systool", parsed[1].packageName)
        assertEquals(1000, parsed[1].uid)
        assertEquals(false, parsed[1].isUserApp)
    }

    @Test
    fun parseDumpsysInstallTimesUsesLatest() {
        val output = """
            com.a|2025-10-01 08:00:00|2025-12-01 09:30:00
            com.b|2026-01-02 10:00:00|
        """.trimIndent()
        val map = ShellParsers.parseDumpsysInstallTimes(output, ZoneOffset.UTC)
        assertTrue((map["com.a"] ?: 0L) > 0L)
        assertTrue((map["com.b"] ?: 0L) > (map["com.a"] ?: 0L))
    }

    @Test
    fun parsePolicyAndExclusionGroups() {
        val policies = ShellParsers.parsePolicyRows("uid=2000|policy=2\nuid=bad|policy=2\nuid=10200|policy=1")
        assertEquals(listOf(2000 to 2, 10200 to 1), policies)

        val groups = ShellParsers.parseExclusionLines(
            "com.bank.app|com.bank.app\ncom.bank.app|com.bank.app:push\ncom.game.test|com.game.test"
        )
        assertEquals(2, groups.size)
        assertEquals(2, groups[0].count)
        assertEquals("~:push", ShellParsers.shortProcessName("com.bank.app", "com.bank.app:push"))
    }

    @Test
    fun parseDfAndSnapshotAndCleanSummary() {
        val dfOut = """
            Filesystem     1K-blocks    Used Available Use% Mounted on
            /dev/block/dm-0 112345678 50000000  62345678  45% /data
        """.trimIndent()
        assertEquals(62345678L, ShellParsers.parseDfAvailableKb(dfOut))

        val merging = ShellParsers.parseSnapshotState("INFO: state Merging 67.5%\n", "update_engine.1")
        assertNotNull(merging)
        assertEquals(SnapshotPhase.MERGING, merging!!.phase)
        assertEquals(67, merging.progressPercent)

        val done = ShellParsers.parseSnapshotState("INFO: Merging 50%\nINFO: MergeCompleted\n", "update_engine.2")
        assertEquals(SnapshotPhase.COMPLETED, done?.phase)

        val sum = ShellParsers.parseCleanSummary("${ShellParsers.CLEAN_SUMMARY_PREFIX}0|1000|2024|1024|5|20|3|2|0")
        assertNotNull(sum)
        assertEquals(false, sum!!.dryRun)
        assertEquals(1024L, sum.freedKb)
        assertEquals(5, sum.cacheDirs)
        assertEquals(2, sum.skippedLocked)
    }
}
