package com.lntano.coredeck.core.prefs

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class ThemeMode { SYSTEM, LIGHT, DARK }
enum class AppLanguage { SYSTEM, ZH, EN }
enum class UiDesignStyle { MD3_EXPRESSIVE, IOS_STYLE }
enum class GlassMaterialMode { SOLID, PRISM, FLUID }

@Immutable
data class DeckSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
    val accentPaletteIndex: Int = 0,
    val language: AppLanguage = AppLanguage.SYSTEM,
    val designStyle: UiDesignStyle = UiDesignStyle.MD3_EXPRESSIVE,
    val glassMode: GlassMaterialMode = GlassMaterialMode.SOLID,
    val gravityHighlight: Boolean = true,
    val defaultCleanDryRun: Boolean = true,
    val terminalFontSp: Int = 12,
    val otaGuardIds: Set<String> = emptySet(),
    val otaSuspendedIds: Set<String> = emptySet()
)

private val Context.deckDataStore: DataStore<Preferences> by preferencesDataStore(name = "deck_prefs")

/**
 * 本地偏好存储（主题、色盘、风格材质、双语、终端字号、OTA 护航清单与临时禁用快照）。
 */
class DeckPreferences(private val context: Context) {
    private val keyTheme = intPreferencesKey("theme_mode")
    private val keyDynamic = booleanPreferencesKey("dynamic_color")
    private val keyPalette = intPreferencesKey("accent_palette")
    private val keyLang = intPreferencesKey("app_language")
    private val keyDesignStyle = intPreferencesKey("design_style")
    private val keyGlassMode = intPreferencesKey("glass_mode")
    private val keyGravityHighlight = booleanPreferencesKey("gravity_highlight")
    private val keyDefaultDryRun = booleanPreferencesKey("default_dry_run")
    private val keyTerminalFont = intPreferencesKey("terminal_font_sp")
    private val keyGuardIds = stringSetPreferencesKey("ota_guard_ids")
    private val keySuspendedIds = stringSetPreferencesKey("ota_suspended_ids")

    val settings: Flow<DeckSettings> = context.deckDataStore.data.map { prefs ->
        DeckSettings(
            themeMode = ThemeMode.entries.getOrElse(prefs[keyTheme] ?: 0) { ThemeMode.SYSTEM },
            dynamicColor = prefs[keyDynamic] ?: true,
            accentPaletteIndex = (prefs[keyPalette] ?: 0).coerceIn(0, 6),
            language = AppLanguage.entries.getOrElse(prefs[keyLang] ?: 0) { AppLanguage.SYSTEM },
            designStyle = UiDesignStyle.entries.getOrElse(prefs[keyDesignStyle] ?: 0) { UiDesignStyle.MD3_EXPRESSIVE },
            glassMode = GlassMaterialMode.entries.getOrElse(prefs[keyGlassMode] ?: 0) { GlassMaterialMode.SOLID },
            gravityHighlight = prefs[keyGravityHighlight] ?: true,
            defaultCleanDryRun = prefs[keyDefaultDryRun] ?: true,
            terminalFontSp = (prefs[keyTerminalFont] ?: 12).coerceIn(10, 16),
            otaGuardIds = prefs[keyGuardIds] ?: emptySet(),
            otaSuspendedIds = prefs[keySuspendedIds] ?: emptySet()
        )
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.deckDataStore.edit { it[keyTheme] = mode.ordinal }
    }

    suspend fun setDynamicColor(enabled: Boolean) {
        context.deckDataStore.edit { it[keyDynamic] = enabled }
    }

    suspend fun setAccentPalette(index: Int) {
        context.deckDataStore.edit { it[keyPalette] = index.coerceIn(0, 6) }
    }

    suspend fun setLanguage(language: AppLanguage) {
        context.deckDataStore.edit { it[keyLang] = language.ordinal }
    }

    suspend fun setDesignStyle(style: UiDesignStyle) {
        context.deckDataStore.edit { it[keyDesignStyle] = style.ordinal }
    }

    suspend fun setGlassMode(mode: GlassMaterialMode) {
        context.deckDataStore.edit { it[keyGlassMode] = mode.ordinal }
    }

    suspend fun setGravityHighlight(enabled: Boolean) {
        context.deckDataStore.edit { it[keyGravityHighlight] = enabled }
    }

    suspend fun setDefaultCleanDryRun(enabled: Boolean) {
        context.deckDataStore.edit { it[keyDefaultDryRun] = enabled }
    }

    suspend fun setTerminalFontSp(sizeSp: Int) {
        context.deckDataStore.edit { it[keyTerminalFont] = sizeSp.coerceIn(10, 16) }
    }

    suspend fun setOtaGuardIds(ids: Set<String>) {
        context.deckDataStore.edit { it[keyGuardIds] = ids }
    }

    suspend fun setOtaSuspendedIds(ids: Set<String>) {
        context.deckDataStore.edit { it[keySuspendedIds] = ids }
    }
}
