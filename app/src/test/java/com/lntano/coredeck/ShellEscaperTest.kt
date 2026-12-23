package com.lntano.coredeck

import com.lntano.coredeck.core.exec.ShellEscaper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellEscaperTest {
    @Test
    fun quoteEscapesSingleQuotesSafely() {
        assertEquals("'hello'", ShellEscaper.quote("hello"))
        assertEquals("'it'\"'\"'s safe'", ShellEscaper.quote("it's safe"))
        assertEquals("'\$(rm -rf /)'", ShellEscaper.quote("\$(rm -rf /)"))
    }

    @Test
    fun validatorsRejectInjections() {
        assertEquals(10234, ShellEscaper.requireValidUid(10234))
        assertEquals("com.example.app", ShellEscaper.requireValidPackageName("com.example.app"))
        assertEquals("com.example.app:remote", ShellEscaper.requireValidProcessName("com.example.app:remote"))
        assertEquals("my_mod-1.0", ShellEscaper.requireValidModuleId("my_mod-1.0"))

        assertThrowsIllegal { ShellEscaper.requireValidUid(-1) }
        assertThrowsIllegal { ShellEscaper.requireValidPackageName("com.a;reboot") }
        assertThrowsIllegal { ShellEscaper.requireValidModuleId("../etc") }
        assertThrowsIllegal { ShellEscaper.requireValidModuleId("a/b") }
    }

    @Test
    fun protectedPathGuardBlocksSensitiveDirs() {
        assertTrue(ShellEscaper.isProtectedPath("/sdcard/DCIM"))
        assertTrue(ShellEscaper.isProtectedPath("/sdcard/Download/foo"))
        assertTrue(ShellEscaper.isProtectedPath("/sdcard/Android/obb/com.game"))
        assertTrue(ShellEscaper.isProtectedPath("/sdcard/Android/media/com.chat"))
        assertTrue(ShellEscaper.isProtectedPath("/data/user/0/com.app/files/cache"))
        assertTrue(ShellEscaper.isProtectedPath("/data/user/0/com.app/databases"))
        assertTrue(ShellEscaper.isProtectedPath("/data/user/0/com.app/shared_prefs"))
        assertTrue(ShellEscaper.isProtectedPath("/data/user/0/com.app/code_cache"))
        assertTrue(ShellEscaper.isProtectedPath("/data/user/0/com.app/app_webview/cache"))
        assertTrue(ShellEscaper.isProtectedPath("/data/user/0/com.app/../other/cache"))

        assertFalse(ShellEscaper.isProtectedPath("/data/user/0/com.app/cache"))
        assertFalse(ShellEscaper.isProtectedPath("/sdcard/Android/data/com.app/cache"))
        assertEquals(
            "/data/user/0/com.app/cache",
            ShellEscaper.requireSafeCacheDir("/data/user/0/com.app/cache/")
        )
        assertThrowsIllegal { ShellEscaper.requireSafeCacheDir("/data/user/0/com.app/files") }
    }

    @Test
    fun physicalPathMapsFuseToDataMedia() {
        assertEquals(
            "/data/media/0/Android/data/com.app/cache",
            ShellEscaper.toPhysicalPath("/sdcard/Android/data/com.app/cache")
        )
        assertEquals(
            "/data/media/0/Android/data/com.app/cache",
            ShellEscaper.toPhysicalPath("/storage/emulated/0/Android/data/com.app/cache")
        )
        assertEquals(
            "/data/user/0/com.app/cache",
            ShellEscaper.toPhysicalPath("/data/user/0/com.app/cache")
        )
    }

    private fun assertThrowsIllegal(block: () -> Unit) {
        try {
            block()
            throw AssertionError("Expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
            // ok
        }
    }
}
