package com.lntano.coredeck.core.terminal

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight

/**
 * 轻量 ANSI SGR 转义色码解析器（零外部依赖）。
 * 支持加粗(1)、弱化(2)、重置(0)、标准前景色(30-37)、亮前景色(90-97)及组合码(如 1;32)。
 */
object AnsiParser {
    private val ansiRegex = Regex("\u001B\\[([0-9;]*)m")

    // 高对比度深色终端配色（适配暗底可读性）
    private val defaultFg = Color(0xFFE3E7EE)
    private val colorRed = Color(0xFFFF6B6B)
    private val colorGreen = Color(0xFF69DB7C)
    private val colorYellow = Color(0xFFFFD43B)
    private val colorBlue = Color(0xFF74C0FC)
    private val colorMagenta = Color(0xFFD0BFFF)
    private val colorCyan = Color(0xFF66D9E8)
    private val colorGray = Color(0xFF8B95A5)
    private val colorWhite = Color(0xFFF8F9FA)

    /** 剥离所有 ANSI 控制序列（用于复制与导出纯文本日志） */
    fun stripAnsi(raw: String): String = ansiRegex.replace(raw, "")

    /** 将含 ANSI SGR 色码的单行文本转为 AnnotatedString */
    fun parseLine(raw: String, isStderr: Boolean = false): AnnotatedString {
        if (!raw.contains('\u001B')) {
            return buildAnnotatedString {
                if (isStderr) {
                    pushStyle(SpanStyle(color = colorRed))
                    append(raw)
                    pop()
                } else {
                    append(raw)
                }
            }
        }

        return buildAnnotatedString {
            var cursor = 0
            var fg: Color = if (isStderr) colorRed else defaultFg
            var bold = false
            var dim = false

            fun flush(endIndex: Int) {
                if (endIndex <= cursor) return
                val segment = raw.substring(cursor, endIndex)
                val finalColor = if (dim) fg.copy(alpha = 0.62f) else fg
                pushStyle(
                    SpanStyle(
                        color = finalColor,
                        fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal
                    )
                )
                append(segment)
                pop()
            }

            ansiRegex.findAll(raw).forEach { match ->
                flush(match.range.first)
                val codeText = match.groupValues[1]
                val codes = if (codeText.isEmpty()) {
                    listOf(0)
                } else {
                    codeText.split(';').mapNotNull { it.toIntOrNull() }
                }
                for (code in codes) {
                    when (code) {
                        0 -> {
                            fg = if (isStderr) colorRed else defaultFg
                            bold = false
                            dim = false
                        }
                        1 -> bold = true
                        2 -> dim = true
                        22 -> {
                            bold = false
                            dim = false
                        }
                        30, 90 -> fg = colorGray
                        31, 91 -> fg = colorRed
                        32, 92 -> fg = colorGreen
                        33, 93 -> fg = colorYellow
                        34, 94 -> fg = colorBlue
                        35, 95 -> fg = colorMagenta
                        36, 96 -> fg = colorCyan
                        37, 97 -> fg = colorWhite
                        39 -> fg = if (isStderr) colorRed else defaultFg
                    }
                }
                cursor = match.range.last + 1
            }
            flush(raw.length)
        }
    }
}
