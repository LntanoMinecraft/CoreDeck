package com.lntano.coredeck.ui.settings

import android.app.LocaleManager
import android.os.Build
import android.os.LocaleList
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.os.LocaleListCompat
import com.lntano.coredeck.BuildConfig
import com.lntano.coredeck.R
import com.lntano.coredeck.core.prefs.AppLanguage
import com.lntano.coredeck.core.prefs.DeckPreferences
import com.lntano.coredeck.core.prefs.DeckSettings
import com.lntano.coredeck.core.prefs.GlassMaterialMode
import com.lntano.coredeck.core.prefs.ThemeMode
import com.lntano.coredeck.core.prefs.UiDesignStyle
import com.lntano.coredeck.ui.components.DeckSegmentedPill
import com.lntano.coredeck.ui.components.ProgressiveBlurScaffold
import com.lntano.coredeck.ui.glass.CoreDeckHairlineDivider
import com.lntano.coredeck.ui.glass.CoreDeckSectionCard
import com.lntano.coredeck.ui.glass.CoreDeckSectionHeader
import com.lntano.coredeck.ui.glass.CoreDeckSlider
import com.lntano.coredeck.ui.glass.CoreDeckSwitch
import com.lntano.coredeck.ui.glass.CoreDeckTopBar
import com.lntano.coredeck.ui.theme.BuiltInPalettes
import com.lntano.coredeck.ui.theme.LocalCoreDeckAppearance
import com.lntano.coredeck.ui.theme.coreDeckShape
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    settings: DeckSettings,
    preferences: DeckPreferences,
    onBack: () -> Unit,
    onOpenAbout: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val appearance = LocalCoreDeckAppearance.current

    fun applyLocale(lang: AppLanguage) {
        val tag = when (lang) {
            AppLanguage.SYSTEM -> ""
            AppLanguage.ZH -> "zh-CN"
            AppLanguage.EN -> "en"
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val lm = context.getSystemService(LocaleManager::class.java)
            lm?.applicationLocales = if (tag.isEmpty()) {
                LocaleList.getEmptyLocaleList()
            } else {
                LocaleList.forLanguageTags(tag)
            }
        } else {
            AppCompatDelegate.setApplicationLocales(
                if (tag.isEmpty()) LocaleListCompat.getEmptyLocaleList()
                else LocaleListCompat.forLanguageTags(tag)
            )
        }
    }

    ProgressiveBlurScaffold(
        listState = listState,
        topBar = {
            CoreDeckTopBar(
                title = stringResource(R.string.settings_title),
                isSecondary = true,
                onBack = onBack
            )
        }
    ) { topContentPadding ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = topContentPadding + 8.dp,
                bottom = 28.dp
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. 行为偏好
            item(key = "settings_behavior", contentType = "settings_card") {
                CoreDeckSectionHeader(stringResource(R.string.settings_section_behavior))
                CoreDeckSectionCard {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.settings_default_dry_run),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = stringResource(R.string.settings_default_dry_run_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            CoreDeckSwitch(
                                checked = settings.defaultCleanDryRun,
                                onCheckedChange = { enabled ->
                                    scope.launch { preferences.setDefaultCleanDryRun(enabled) }
                                }
                            )
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                        CoreDeckHairlineDivider(startIndent = 0.dp)
                        Spacer(modifier = Modifier.height(14.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = stringResource(R.string.settings_terminal_font),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "${settings.terminalFontSp} sp",
                                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        CoreDeckSlider(
                            value = settings.terminalFontSp.toFloat(),
                            onValueChange = { v ->
                                scope.launch { preferences.setTerminalFontSp(v.roundToInt()) }
                            },
                            valueRange = 10f..16f,
                            steps = 5
                        )
                    }
                }
            }

            // 2. 外观（三轴正交：风格 × 控制层材质 × 动态取色/色盘）
            item(key = "settings_appearance", contentType = "appearance_card") {
                CoreDeckSectionHeader(stringResource(R.string.settings_section_appearance))
                CoreDeckSectionCard {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Column {
                            Text(
                                text = stringResource(R.string.settings_design_style),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            DeckSegmentedPill(
                                options = listOf(
                                    stringResource(R.string.settings_style_md3),
                                    stringResource(R.string.settings_style_ios)
                                ),
                                selectedIndex = settings.designStyle.ordinal,
                                onSelect = { idx ->
                                    scope.launch { preferences.setDesignStyle(UiDesignStyle.entries[idx]) }
                                }
                            )
                        }

                        CoreDeckHairlineDivider(startIndent = 0.dp)

                        Column {
                            Text(
                                text = stringResource(R.string.settings_glass_mode),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = stringResource(R.string.settings_glass_mode_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            DeckSegmentedPill(
                                options = listOf(
                                    stringResource(R.string.settings_glass_solid),
                                    stringResource(R.string.settings_glass_prism),
                                    stringResource(R.string.settings_glass_fluid)
                                ),
                                selectedIndex = settings.glassMode.ordinal,
                                onSelect = { idx ->
                                    scope.launch { preferences.setGlassMode(GlassMaterialMode.entries[idx]) }
                                }
                            )
                        }

                        AnimatedVisibility(visible = settings.glassMode != GlassMaterialMode.SOLID) {
                            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                CoreDeckHairlineDivider(startIndent = 0.dp)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = stringResource(R.string.settings_gravity_highlight),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Medium
                                        )
                                        Text(
                                            text = stringResource(R.string.settings_gravity_highlight_desc),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    CoreDeckSwitch(
                                        checked = settings.gravityHighlight,
                                        onCheckedChange = { enabled ->
                                            scope.launch { preferences.setGravityHighlight(enabled) }
                                        }
                                    )
                                }
                            }
                        }

                        CoreDeckHairlineDivider(startIndent = 0.dp)

                        Column {
                            Text(
                                text = stringResource(R.string.settings_theme_mode),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            DeckSegmentedPill(
                                options = listOf(
                                    stringResource(R.string.settings_theme_system),
                                    stringResource(R.string.settings_theme_light),
                                    stringResource(R.string.settings_theme_dark)
                                ),
                                selectedIndex = settings.themeMode.ordinal,
                                onSelect = { idx ->
                                    scope.launch { preferences.setThemeMode(ThemeMode.entries[idx]) }
                                }
                            )
                        }

                        CoreDeckHairlineDivider(startIndent = 0.dp)

                        Column {
                            Text(
                                text = stringResource(R.string.settings_language),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            DeckSegmentedPill(
                                options = listOf(
                                    stringResource(R.string.settings_lang_system),
                                    stringResource(R.string.settings_lang_zh),
                                    stringResource(R.string.settings_lang_en)
                                ),
                                selectedIndex = settings.language.ordinal,
                                onSelect = { idx ->
                                    val chosen = AppLanguage.entries[idx]
                                    scope.launch {
                                        preferences.setLanguage(chosen)
                                        applyLocale(chosen)
                                    }
                                }
                            )
                        }

                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            CoreDeckHairlineDivider(startIndent = 0.dp)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.settings_dynamic_color),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        text = stringResource(R.string.settings_dynamic_color_desc),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                CoreDeckSwitch(
                                    checked = settings.dynamicColor,
                                    onCheckedChange = { enabled ->
                                        scope.launch { preferences.setDynamicColor(enabled) }
                                    }
                                )
                            }
                        }

                        CoreDeckHairlineDivider(startIndent = 0.dp)

                        Column {
                            Text(
                                text = stringResource(R.string.settings_palette),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                BuiltInPalettes.forEachIndexed { idx, palette ->
                                    val selected = settings.accentPaletteIndex == idx
                                    Box(
                                        modifier = Modifier
                                            .size(44.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (selected) palette.swatch.copy(alpha = 0.25f)
                                                else Color.Transparent
                                            )
                                            .clickable {
                                                scope.launch {
                                                    preferences.setAccentPalette(idx)
                                                    if (settings.dynamicColor) {
                                                        preferences.setDynamicColor(false)
                                                    }
                                                }
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(34.dp)
                                                .clip(CircleShape)
                                                .background(palette.swatch),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            androidx.compose.animation.AnimatedVisibility(
                                                visible = selected,
                                                enter = scaleIn(spring(0.55f, 420f)),
                                                exit = scaleOut()
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Check,
                                                    contentDescription = null,
                                                    tint = Color.White,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 3. 底部关于入口
            item(key = "settings_about", contentType = "about_entry") {
                CoreDeckSectionCard(
                    emphasized = true,
                    modifier = Modifier
                        .clip(coreDeckShape(if (appearance.isIosStyle) 20.dp else 24.dp, appearance.isIosStyle))
                        .clickable(onClick = onOpenAbout)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Info,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = stringResource(R.string.settings_about_entry),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "v${BuildConfig.VERSION_NAME}",
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
