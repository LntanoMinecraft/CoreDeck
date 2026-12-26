package com.lntano.coredeck.ui.theme

import android.content.Context
import android.os.Build
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import com.lntano.coredeck.core.prefs.GlassMaterialMode
import com.lntano.coredeck.core.prefs.ThemeMode
import com.lntano.coredeck.core.prefs.UiDesignStyle

@Composable
fun CoreDeckTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    dynamicColor: Boolean = true,
    accentPaletteIndex: Int = 0,
    designStyle: UiDesignStyle = UiDesignStyle.MD3_EXPRESSIVE,
    glassMode: GlassMaterialMode = GlassMaterialMode.SOLID,
    gravityHighlight: Boolean = true,
    content: @Composable () -> Unit
) {
    val darkTheme = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    val context = LocalContext.current
    val palette = BuiltInPalettes[accentPaletteIndex.coerceIn(0, BuiltInPalettes.lastIndex)]
    val baseScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> palette.dark
        else -> palette.light
    }

    // iOS 风格保留动态取色或 7 色主次强调色，仅将中性画布与分组卡片映射为原生 Inset Grouped 色阶
    val finalScheme = remember(baseScheme, designStyle, darkTheme) {
        if (designStyle == UiDesignStyle.IOS_STYLE) {
            baseScheme.toIosGroupedScheme(darkTheme)
        } else {
            baseScheme
        }
    }

    val a11yFlags = remember(context) { readSystemVisualFlags(context) }
    val appearance = remember(designStyle, glassMode, darkTheme, gravityHighlight, a11yFlags) {
        CoreDeckAppearance(
            designStyle = designStyle,
            glassMode = glassMode,
            darkTheme = darkTheme,
            gravityHighlightEnabled = gravityHighlight,
            reduceTransparency = a11yFlags.reduceTransparency,
            increaseContrast = a11yFlags.increaseContrast,
            reducedMotion = a11yFlags.reducedMotion,
            apiLevel = Build.VERSION.SDK_INT
        )
    }

    CompositionLocalProvider(LocalCoreDeckAppearance provides appearance) {
        MaterialTheme(
            colorScheme = finalScheme,
            typography = DeckTypography,
            content = content
        )
    }
}

private fun ColorScheme.toIosGroupedScheme(darkTheme: Boolean): ColorScheme {
    return if (darkTheme) {
        copy(
            background = Color(0xFF000000),
            surface = Color(0xFF000000),
            surfaceVariant = Color(0xFF38383A),
            surfaceContainerLowest = Color(0xFF000000),
            surfaceContainerLow = Color(0xFF1C1C1E),
            surfaceContainer = Color(0xFF1C1C1E),
            surfaceContainerHigh = Color(0xFF2C2C2E),
            surfaceContainerHighest = Color(0xFF3A3A3C)
        )
    } else {
        // 浅色画布柔和融入 2% 当前动态/自定义主色，维持 iOS Inset Grouped 清爽层次
        val groupedBg = lerp(Color(0xFFF2F2F7), primary, 0.02f)
        copy(
            background = groupedBg,
            surface = groupedBg,
            surfaceVariant = Color(0xFFE5E5EA),
            surfaceContainerLowest = Color(0xFFFFFFFF),
            surfaceContainerLow = Color(0xFFFFFFFF),
            surfaceContainer = Color(0xFFFFFFFF),
            surfaceContainerHigh = Color(0xFFE9E9EE),
            surfaceContainerHighest = Color(0xFFDCDCE2)
        )
    }
}

private data class SystemVisualFlags(
    val reduceTransparency: Boolean,
    val increaseContrast: Boolean,
    val reducedMotion: Boolean
)

private fun readSystemVisualFlags(context: Context): SystemVisualFlags {
    val resolver = context.contentResolver
    val reducedMotion = runCatching {
        Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }.getOrDefault(false)

    val reduceTransparency = runCatching {
        Settings.Global.getInt(resolver, "disable_window_blurs", 0) != 0 ||
            Settings.Secure.getInt(resolver, "accessibility_reduce_transparency", 0) != 0
    }.getOrDefault(false)

    val increaseContrast = runCatching {
        val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
        val highTextContrast = Settings.Secure.getInt(resolver, "high_text_contrast_enabled", 0) != 0
        val highContrastA11y = am?.isEnabled == true && highTextContrast
        highTextContrast || highContrastA11y
    }.getOrDefault(false)

    return SystemVisualFlags(
        reduceTransparency = reduceTransparency,
        increaseContrast = increaseContrast,
        reducedMotion = reducedMotion
    )
}
