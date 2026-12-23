package com.lntano.coredeck.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.DeviceFontFamilyName
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * 仅开启 Google Sans Flex 的圆角可变轴（ROND = 100），
 * 严禁硬编码 wght 可变轴，确保字重粗细跟随系统且避免触发中文 CJK 伪粗体发糊。
 */
@OptIn(ExperimentalTextApi::class)
private val RondOnlyVariation = FontVariation.Settings(
    FontVariation.Setting("ROND", 100f)
)

@OptIn(ExperimentalTextApi::class)
val DeckFontFamily: FontFamily = runCatching {
    FontFamily(
        Font(
            familyName = DeviceFontFamilyName("google-sans-flex"),
            weight = FontWeight.Normal,
            variationSettings = RondOnlyVariation
        ),
        Font(
            familyName = DeviceFontFamilyName("google-sans-flex"),
            weight = FontWeight.Medium,
            variationSettings = RondOnlyVariation
        ),
        Font(
            familyName = DeviceFontFamilyName("google-sans-flex"),
            weight = FontWeight.SemiBold,
            variationSettings = RondOnlyVariation
        ),
        Font(
            familyName = DeviceFontFamilyName("google-sans-flex"),
            weight = FontWeight.Bold,
            variationSettings = RondOnlyVariation
        )
    )
}.getOrElse { FontFamily.SansSerif }

/**
 * 对齐系统设置页的字重层级：
 * - 页面大标题：SemiBold
 * - 分组小标题 / 卡片主标题 / 徽章与按钮：Medium
 * - 正文 / 说明 / 副标题 / 包名 / UID：Normal
 */
val DeckTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = DeckFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 32.sp,
        lineHeight = 38.sp,
        letterSpacing = (-0.5).sp,
        fontFeatureSettings = "tnum"
    ),
    headlineMedium = TextStyle(
        fontFamily = DeckFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 26.sp,
        lineHeight = 32.sp,
        letterSpacing = (-0.5).sp
    ),
    headlineSmall = TextStyle(
        fontFamily = DeckFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.3).sp
    ),
    titleLarge = TextStyle(
        fontFamily = DeckFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        letterSpacing = (-0.3).sp
    ),
    titleMedium = TextStyle(
        fontFamily = DeckFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    titleSmall = TextStyle(
        fontFamily = DeckFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = DeckFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = DeckFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodySmall = TextStyle(
        fontFamily = DeckFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 17.sp
    ),
    labelLarge = TextStyle(
        fontFamily = DeckFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp
    ),
    labelMedium = TextStyle(
        fontFamily = DeckFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontFeatureSettings = "tnum"
    ),
    labelSmall = TextStyle(
        fontFamily = DeckFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        fontFeatureSettings = "tnum"
    )
)
