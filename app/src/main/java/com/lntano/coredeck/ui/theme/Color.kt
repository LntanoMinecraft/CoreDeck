package com.lntano.coredeck.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

data class AccentPalette(
    val id: String,
    val swatch: Color,
    val light: ColorScheme,
    val dark: ColorScheme
)

private fun buildLight(
    primary: Color,
    onPrimary: Color,
    primaryContainer: Color,
    onPrimaryContainer: Color,
    secondary: Color,
    secondaryContainer: Color,
    onSecondaryContainer: Color
): ColorScheme = lightColorScheme(
    primary = primary,
    onPrimary = onPrimary,
    primaryContainer = primaryContainer,
    onPrimaryContainer = onPrimaryContainer,
    secondary = secondary,
    onSecondary = Color.White,
    secondaryContainer = secondaryContainer,
    onSecondaryContainer = onSecondaryContainer,
    background = Color(0xFFF6F7FB),
    onBackground = Color(0xFF191C20),
    surface = Color(0xFFF6F7FB),
    onSurface = Color(0xFF191C20),
    surfaceVariant = Color(0xFFE1E6EF),
    onSurfaceVariant = Color(0xFF434852),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFAFBFD),
    surfaceContainer = Color(0xFFF0F3F8),
    surfaceContainerHigh = Color(0xFFE8ECF4),
    surfaceContainerHighest = Color(0xFFDFE4EE),
    error = Color(0xFFBA1A1A),
    onError = Color.White,
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002)
)

private fun buildDark(
    primary: Color,
    onPrimary: Color,
    primaryContainer: Color,
    onPrimaryContainer: Color,
    secondary: Color,
    secondaryContainer: Color,
    onSecondaryContainer: Color
): ColorScheme = darkColorScheme(
    primary = primary,
    onPrimary = onPrimary,
    primaryContainer = primaryContainer,
    onPrimaryContainer = onPrimaryContainer,
    secondary = secondary,
    onSecondary = Color(0xFF111318),
    secondaryContainer = secondaryContainer,
    onSecondaryContainer = onSecondaryContainer,
    background = Color(0xFF101318),
    onBackground = Color(0xFFE3E7EE),
    surface = Color(0xFF101318),
    onSurface = Color(0xFFE3E7EE),
    surfaceVariant = Color(0xFF282E38),
    onSurfaceVariant = Color(0xFFC3C9D4),
    surfaceContainerLowest = Color(0xFF0C0F14),
    surfaceContainerLow = Color(0xFF151920),
    surfaceContainer = Color(0xFF1A1F27),
    surfaceContainerHigh = Color(0xFF222832),
    surfaceContainerHighest = Color(0xFF2B323E),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6)
)

/** 7 套 M3 Expressive 内置圆形色盘 */
val BuiltInPalettes: List<AccentPalette> = listOf(
    AccentPalette(
        id = "azure",
        swatch = Color(0xFF4285F4),
        light = buildLight(
            Color(0xFF1F62D6), Color.White, Color(0xFFD9E6FF), Color(0xFF062559),
            Color(0xFF4F5E78), Color(0xFFDCE5F5), Color(0xFF182438)
        ),
        dark = buildDark(
            Color(0xFF9FC2FF), Color(0xFF002E6E), Color(0xFF12469E), Color(0xFFD9E6FF),
            Color(0xFFB7C6E2), Color(0xFF334157), Color(0xFFDCE5F5)
        )
    ),
    AccentPalette(
        id = "teal",
        swatch = Color(0xFF00897B),
        light = buildLight(
            Color(0xFF006B60), Color.White, Color(0xFFBDECE5), Color(0xFF00201C),
            Color(0xFF4A6360), Color(0xFFCCE8E3), Color(0xFF05201C)
        ),
        dark = buildDark(
            Color(0xFF81D8CD), Color(0xFF003731), Color(0xFF005048), Color(0xFFBDECE5),
            Color(0xFFB0CCC8), Color(0xFF324B48), Color(0xFFCCE8E3)
        )
    ),
    AccentPalette(
        id = "emerald",
        swatch = Color(0xFF2E7D32),
        light = buildLight(
            Color(0xFF216C2E), Color.White, Color(0xFFC5EFC4), Color(0xFF002107),
            Color(0xFF52634F), Color(0xFFD5E8CF), Color(0xFF101F10)
        ),
        dark = buildDark(
            Color(0xFF97D69A), Color(0xFF003910), Color(0xFF00531A), Color(0xFFC5EFC4),
            Color(0xFFB9CCB4), Color(0xFF3B4B38), Color(0xFFD5E8CF)
        )
    ),
    AccentPalette(
        id = "amber",
        swatch = Color(0xFFEF8E19),
        light = buildLight(
            Color(0xFF8F4E00), Color.White, Color(0xFFFFDCC0), Color(0xFF2E1500),
            Color(0xFF735942), Color(0xFFFFDEC2), Color(0xFF291808)
        ),
        dark = buildDark(
            Color(0xFFFFB778), Color(0xFF4C2700), Color(0xFF6D3A00), Color(0xFFFFDCC0),
            Color(0xFFE3C1A3), Color(0xFF59422D), Color(0xFFFFDEC2)
        )
    ),
    AccentPalette(
        id = "rose",
        swatch = Color(0xFFD8436A),
        light = buildLight(
            Color(0xFFAE2851), Color.White, Color(0xFFFFD9E1), Color(0xFF3F0016),
            Color(0xFF75565E), Color(0xFFFFD9E1), Color(0xFF2B151B)
        ),
        dark = buildDark(
            Color(0xFFFFB1C4), Color(0xFF660027), Color(0xFF8E0F3A), Color(0xFFFFD9E1),
            Color(0xFFE4BDC6), Color(0xFF5B3F46), Color(0xFFFFD9E1)
        )
    ),
    AccentPalette(
        id = "indigo",
        swatch = Color(0xFF6C5CE7),
        light = buildLight(
            Color(0xFF5243C7), Color.White, Color(0xFFE2DFFF), Color(0xFF140066),
            Color(0xFF5D5C72), Color(0xFFE2E0F9), Color(0xFF1A1A2C)
        ),
        dark = buildDark(
            Color(0xFFC3C0FF), Color(0xFF240F99), Color(0xFF3A29B0), Color(0xFFE2DFFF),
            Color(0xFFC6C4DD), Color(0xFF454559), Color(0xFFE2E0F9)
        )
    ),
    AccentPalette(
        id = "slate",
        swatch = Color(0xFF546E7A),
        light = buildLight(
            Color(0xFF3E5A67), Color.White, Color(0xFFC5E1EE), Color(0xFF001F29),
            Color(0xFF4E616A), Color(0xFFD1E5EF), Color(0xFF0A1D25)
        ),
        dark = buildDark(
            Color(0xFFA7C6D4), Color(0xFF0D2D39), Color(0xFF274450), Color(0xFFC5E1EE),
            Color(0xFFB5C9D3), Color(0xFF374952), Color(0xFFD1E5EF)
        )
    )
)
