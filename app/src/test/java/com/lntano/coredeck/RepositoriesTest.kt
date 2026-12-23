package com.lntano.coredeck

import com.lntano.coredeck.core.exec.CommandSpec
import com.lntano.coredeck.core.exec.ExecEvent
import com.lntano.coredeck.core.exec.PrivilegeState
import com.lntano.coredeck.core.exec.ShellEngine
import com.lntano.coredeck.core.exec.ShellResult
import com.lntano.coredeck.data.AccessRepository
import com.lntano.coredeck.data.AddonRepository
import com.lntano.coredeck.data.OverviewRepository
import com.lntano.coredeck.domain.model.BackendKind
import com.lntano.coredeck.domain.model.LinkagePolicy
import com.lntano.coredeck.domain.model.SnapshotPhase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeShellEngine(
    private val execHandler: (CommandSpec) -> ShellResult = { ShellResult(0, "", "") }
) : ShellEngine {
    val recordedExec = mutableListOf<String>()
    val recordedStream = mutableListOf<String>()

    override suspend fun checkPrivilege(): PrivilegeState = PrivilegeState.GRANTED

    override suspend fun exec(spec: CommandSpec): ShellResult {
        recordedExec.add(spec.script)
        return execHandler(spec)
    }

    override fun stream(spec: CommandSpec): Flow<ExecEvent> = flow {
        recordedStream.add(spec.script)
        emit(ExecEvent.Stdout("ok"))
        emit(ExecEvent.Exit(0))
    }

    override fun closeIdleSession() {}
}

class RepositoriesTest {
    @Test
    fun accessRepositoryNeverTouchesRequesterAndSkipsForceStopForShell() = runTest {
        val fake = FakeShellEngine()
        val repo = AccessRepository(fake)

        assertTrue(repo.setPolicy(uid = 2000, packageName = "com.android.shell", grant = true))
        assertTrue(fake.recordedExec.none { it.contains("requester") })
        assertTrue(fake.recordedExec.none { it.contains("am force-stop") })
        assertTrue(fake.recordedExec.first().contains("PRAGMA table_info"))

        fake.recordedExec.clear()
        assertTrue(repo.setPolicy(uid = 10250, packageName = "com.demo.tool", grant = true))
        assertTrue(fake.recordedExec.any { it.contains("am force-stop 'com.demo.tool'") })
    }

    @Test
    fun addonRepositoryParsesFlagsAndInjectsModpath() = runTest {
        val fake = FakeShellEngine {
            ShellResult(
                exitCode = 0,
                stdout = """
                    __CD_MOD_BEGIN__:demo_mod
                    __F_DIS=1
                    __F_REM=0
                    __F_UPD=0
                    __F_ACT=1
                    __CD_PROP_BEGIN__
                    name=Demo=Box
                    version=1.2
                    author=Lntano
                    description=Test
                    __CD_PROP_END__
                    __CD_MOD_END__
                """.trimIndent(),
                stderr = ""
            )
        }
        val repo = AddonRepository(fake)
        val items = repo.listAddons()
        assertEquals(1, items.size)
        assertEquals("Demo=Box", items[0].name)
        assertTrue(items[0].disabled)
        assertTrue(items[0].hasAction)
        assertFalse(items[0].pendingRemove)

        val events = repo.streamAction("demo_mod").toList()
        assertEquals(ExecEvent.Exit(0), events.last())
        assertTrue(fake.recordedStream.single().contains("export MODPATH"))
    }

    @Test
    fun overviewRepositoryParsesConditionalCards() = runTest {
        val fake = FakeShellEngine {
            ShellResult(
                exitCode = 0,
                stdout = """
                    UID=0
                    IMPL=primary
                    VER=31.1 (31100)
                    SLOT=_b
                    SELINUX=Enforcing
                    USER=0
                    IMG_TOOL=1
                    ZN_AVAIL=1
                    ZN_POLICY=whitelist
                    SNAP_AVAIL=1
                    SNAP_FILE=update_engine.2026
                    __CD_SNAP_BEGIN__
                    Merge finished with state MergeCompleted.
                    __CD_SNAP_END__
                """.trimIndent(),
                stderr = ""
            )
        }
        val env = OverviewRepository(fake).loadEnvironment()
        assertTrue(env.privilegeGranted)
        assertEquals(BackendKind.PRIMARY, env.backendKind)
        assertEquals("31.1 (31100)", env.backendVersion)
        assertEquals("_b", env.slotSuffix)
        assertTrue(env.linkageAvailable)
        assertEquals(LinkagePolicy.WHITELIST, env.linkagePolicy)
        assertTrue(env.snapshotAvailable)
        assertEquals(SnapshotPhase.COMPLETED, env.snapshotStatus?.phase)
        assertTrue(env.imageToolAvailable)
    }
}
