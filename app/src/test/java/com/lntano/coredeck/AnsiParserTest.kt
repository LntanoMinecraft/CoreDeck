package com.lntano.coredeck

import com.lntano.coredeck.core.terminal.AnsiParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AnsiParserTest {
    @Test
    fun stripAnsiRemovesColorAndStyleCodes() {
        val raw = "\u001B[1;32m[OK]\u001B[0m Done \u001B[90m(123ms)\u001B[0m"
        assertEquals("[OK] Done (123ms)", AnsiParser.stripAnsi(raw))
    }

    @Test
    fun parseLinePreservesTextAndCreatesSpans() {
        val raw = "\u001B[1;31mERR\u001B[0m normal \u001B[36mINFO\u001B[0m"
        val parsed = AnsiParser.parseLine(raw)
        assertEquals("ERR normal INFO", parsed.text)
        assertTrue(parsed.spanStyles.size >= 3)
    }

    @Test
    fun parsePlainStderrStylesWholeLine() {
        val parsed = AnsiParser.parseLine("boom", isStderr = true)
        assertEquals("boom", parsed.text)
        assertEquals(1, parsed.spanStyles.size)
    }
}
