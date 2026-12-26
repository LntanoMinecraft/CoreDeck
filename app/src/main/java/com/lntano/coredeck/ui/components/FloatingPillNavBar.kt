package com.lntano.coredeck.ui.components

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.BackdropEffectScope
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.highlight.HighlightStyle
import com.kyant.backdrop.shadow.Shadow
import com.lntano.coredeck.R
import com.lntano.coredeck.core.prefs.GlassMaterialMode
import com.lntano.coredeck.ui.glass.CoreDeckSurface
import com.lntano.coredeck.ui.glass.GlassSurfaceVariant
import com.lntano.coredeck.ui.glass.LocalCoreDeckBackdrop
import com.lntano.coredeck.ui.glass.LocalGravityLightState
import com.lntano.coredeck.ui.glass.performDeckHaptic
import com.lntano.coredeck.ui.theme.CoreDeckMotion
import com.lntano.coredeck.ui.theme.LocalCoreDeckAppearance
import com.lntano.coredeck.ui.theme.coreDeckCapsuleShape
import com.lntano.coredeck.ui.theme.toHazeGlassShape
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazePerformanceMode
import dev.chrisbanes.haze.glass.ContinuousRoundedCornerShape
import dev.chrisbanes.haze.glass.GlassStyle
import dev.chrisbanes.haze.glass.hazeGlass
import dev.chrisbanes.haze.glass.hazeGlassContainer

enum class DeckTab(
    val route: String,
    @param:StringRes val labelRes: Int,
    val vectorIcon: ImageVector? = null,
    @param:DrawableRes val drawableIcon: Int? = null
) {
    OVERVIEW("overview", R.string.nav_overview, vectorIcon = Icons.Rounded.Home),
    ADDONS("addons", R.string.nav_addons, drawableIcon = R.drawable.ic_nav_addons),
    ACCESS("access", R.string.nav_access, drawableIcon = R.drawable.ic_nav_access),
    TOOLS("tools", R.string.nav_tools, vectorIcon = Icons.Rounded.Build)
}

/** 兼容入口：统一委托至双风格双引擎 CoreDeckBottomBar */
@Composable
fun FloatingPillNavBar(
    currentTab: DeckTab,
    onSelect: (DeckTab) -> Unit,
    modifier: Modifier = Modifier
) {
    CoreDeckBottomBar(currentTab = currentTab, onSelect = onSelect, modifier = modifier)
}

/**
 * 双风格底部悬浮导航栏：
 * - MD3E：悬浮胶囊，选中项横向弹性展开「图标 + 名称」；
 * - iOS 风格（仿原生 iOS 26 悬浮液态 Tab Bar）：宽连续胶囊底座内均匀排布 4 项「图标 + 10.5sp 标签」，
 *   PRISM 引擎使用 exportedBackdrop + rememberCombinedBackdrop 双层折射滑动胶囊，
 *   FLUID 引擎使用 hazeGlassContainer 实现底座与指示器柔雾融合。
 */
@Composable
fun CoreDeckBottomBar(
    currentTab: DeckTab,
    onSelect: (DeckTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val appearance = LocalCoreDeckAppearance.current
    Box(
        modifier = modifier
            .navigationBarsPadding()
            .padding(bottom = 12.dp, start = 16.dp, end = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        if (appearance.isIosStyle) {
            IosFloatingTabBar(currentTab = currentTab, onSelect = onSelect)
        } else {
            Md3FloatingPillBar(currentTab = currentTab, onSelect = onSelect)
        }
    }
}

@Composable
private fun Md3FloatingPillBar(
    currentTab: DeckTab,
    onSelect: (DeckTab) -> Unit
) {
    val appearance = LocalCoreDeckAppearance.current
    val view = LocalView.current
    val capsule = coreDeckCapsuleShape(false)

    CoreDeckSurface(
        shape = capsule,
        variant = GlassSurfaceVariant.REGULAR,
        solidColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 6.dp
    ) {
        Row(
            modifier = Modifier
                .padding(horizontal = 8.dp, vertical = 6.dp)
                .animateContentSize(
                    androidx.compose.animation.core.spring(dampingRatio = 0.68f, stiffness = 360f)
                ),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            DeckTab.entries.forEach { tab ->
                val selected = tab == currentTab
                val interaction = remember { MutableInteractionSource() }
                val pressed by interaction.collectIsPressedAsState()
                val scale by animateFloatAsState(
                    targetValue = when {
                        pressed -> 1.04f
                        selected -> 1.0f
                        else -> 0.94f
                    },
                    animationSpec = CoreDeckMotion.SpatialSpring,
                    label = "navScale"
                )
                val pillBg by animateColorAsState(
                    targetValue = when {
                        selected && appearance.isGlassActive -> MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
                        selected -> MaterialTheme.colorScheme.secondaryContainer
                        else -> Color.Transparent
                    },
                    animationSpec = CoreDeckMotion.EffectsColorSpring,
                    label = "navPillBg"
                )
                val contentColor by animateColorAsState(
                    targetValue = when {
                        selected && appearance.isGlassActive -> MaterialTheme.colorScheme.primary
                        selected -> MaterialTheme.colorScheme.onSecondaryContainer
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    animationSpec = CoreDeckMotion.EffectsColorSpring,
                    label = "navFg"
                )

                Row(
                    modifier = Modifier
                        .scale(scale)
                        .clip(capsule)
                        .background(pillBg)
                        .clickable(
                            interactionSource = interaction,
                            indication = null
                        ) {
                            view.performDeckHaptic(strong = false)
                            onSelect(tab)
                        }
                        .padding(horizontal = if (selected) 16.dp else 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TabIcon(tab = tab, tint = contentColor)
                    AnimatedVisibility(
                        visible = selected,
                        enter = expandHorizontally(
                            androidx.compose.animation.core.spring(dampingRatio = 0.68f, stiffness = 360f)
                        ) + fadeIn(CoreDeckMotion.EffectsSpring),
                        exit = shrinkHorizontally(
                            androidx.compose.animation.core.spring(dampingRatio = 0.68f, stiffness = 360f)
                        ) + fadeOut(CoreDeckMotion.EffectsSpring)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(tab.labelRes),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Medium,
                                color = contentColor,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun IosFloatingTabBar(
    currentTab: DeckTab,
    onSelect: (DeckTab) -> Unit
) {
    val appearance = LocalCoreDeckAppearance.current
    val backdropScope = LocalCoreDeckBackdrop.current
    val isBackTransitionActive = LocalBackTransitionActive.current
    val gravityState = LocalGravityLightState.current
    val view = LocalView.current
    val density = LocalDensity.current

    val effectiveMode = if (isBackTransitionActive || backdropScope == null) {
        GlassMaterialMode.SOLID
    } else {
        appearance.effectiveGlassMode
    }
    val capsule = coreDeckCapsuleShape(true)
    val selectedIndex = DeckTab.entries.indexOf(currentTab).coerceAtLeast(0)
    val tabCount = DeckTab.entries.size
    val barHeight = 62.dp
    val innerPad = 4.dp

    val primaryColor = MaterialTheme.colorScheme.primary
    val inactiveColor = MaterialTheme.colorScheme.onSurfaceVariant

    @Composable
    fun TabItemsOverlay(modifier: Modifier = Modifier) {
        Row(
            modifier = modifier
                .fillMaxSize()
                .padding(innerPad),
            verticalAlignment = Alignment.CenterVertically
        ) {
            DeckTab.entries.forEach { tab ->
                val selected = tab == currentTab
                val interaction = remember { MutableInteractionSource() }
                val pressed by interaction.collectIsPressedAsState()
                val scale by animateFloatAsState(
                    targetValue = if (pressed) 1.045f else 1f,
                    animationSpec = CoreDeckMotion.SpatialSpring,
                    label = "iosTabPress"
                )
                val fgColor by animateColorAsState(
                    targetValue = if (selected) primaryColor else inactiveColor,
                    animationSpec = CoreDeckMotion.EffectsColorSpring,
                    label = "iosTabFg"
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .scale(scale)
                        .clip(capsule)
                        .clickable(
                            interactionSource = interaction,
                            indication = null
                        ) {
                            view.performDeckHaptic(strong = false)
                            onSelect(tab)
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    TabIcon(tab = tab, tint = fgColor)
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = stringResource(tab.labelRes),
                        fontSize = 10.5.sp,
                        lineHeight = 12.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = fgColor,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Clip
                    )
                }
            }
        }
    }

    when (effectiveMode) {
        GlassMaterialMode.PRISM -> {
            val rootBackdrop = backdropScope?.layerBackdrop
            if (rootBackdrop == null) {
                SolidIosTabBar(currentTab, selectedIndex, tabCount, barHeight, innerPad, capsule, onSelect = {
                    view.performDeckHaptic(strong = false)
                    onSelect(it)
                })
                return
            }

            // 棱镜双层折射：底座通过 exportedBackdrop 导出背景，滑动指示器 combined 采样底座与页面
            val exportedBarBackdrop = rememberLayerBackdrop()
            val combinedBackdrop = rememberCombinedBackdrop(rootBackdrop, exportedBarBackdrop)

            val shapeProvider = remember(capsule) { { capsule } }
            val barBlurPx = with(density) { 8.dp.toPx() }
            val barRefrHeight = with(density) { 10.dp.toPx() }
            val barRefrAmount = with(density) { 16.dp.toPx() }
            val barEffects = remember(barBlurPx, barRefrHeight, barRefrAmount) {
                val block: BackdropEffectScope.() -> Unit = {
                    vibrancy()
                    blur(barBlurPx)
                    lens(refractionHeight = barRefrHeight, refractionAmount = barRefrAmount, depthEffect = true)
                }
                block
            }
            val barHighlightAlpha = if (appearance.darkTheme) 0.34f else 0.58f
            val barHighlight = remember(gravityState, barHighlightAlpha) {
                {
                    Highlight(
                        width = 0.65.dp,
                        alpha = 0.85f,
                        style = HighlightStyle.Default(
                            color = Color.White.copy(alpha = barHighlightAlpha),
                            blendMode = BlendMode.Plus,
                            angle = gravityState.value.angleDeg,
                            falloff = 1.1f
                        )
                    )
                }
            }
            val barShadow = remember(appearance.darkTheme) {
                {
                    Shadow(
                        radius = 16.dp,
                        color = Color.Black.copy(alpha = if (appearance.darkTheme) 0.36f else 0.14f)
                    )
                }
            }
            val barSurfaceDraw = remember(appearance.darkTheme) {
                val block: DrawScope.() -> Unit = {
                    drawRect(
                        if (appearance.darkTheme) Color(0xFF1C1C1E).copy(alpha = 0.58f)
                        else Color.White.copy(alpha = 0.68f)
                    )
                }
                block
            }

            val pillBlurPx = with(density) { 4.dp.toPx() }
            val pillRefrHeight = with(density) { 12.dp.toPx() }
            val pillRefrAmount = with(density) { 22.dp.toPx() }
            val pillEffects = remember(pillBlurPx, pillRefrHeight, pillRefrAmount) {
                val block: BackdropEffectScope.() -> Unit = {
                    vibrancy()
                    blur(pillBlurPx)
                    lens(
                        refractionHeight = pillRefrHeight,
                        refractionAmount = pillRefrAmount,
                        depthEffect = true,
                        chromaticAberration = true
                    )
                }
                block
            }
            val pillSurfaceDraw = remember(primaryColor, appearance.darkTheme) {
                val block: DrawScope.() -> Unit = {
                    val baseFill = if (appearance.darkTheme) {
                        Color.White.copy(alpha = 0.12f)
                    } else {
                        Color.White.copy(alpha = 0.55f)
                    }
                    drawRect(baseFill)
                    drawRect(primaryColor.copy(alpha = if (appearance.darkTheme) 0.22f else 0.14f))
                }
                block
            }

            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(barHeight)
                    .drawBackdrop(
                        backdrop = rootBackdrop,
                        shape = shapeProvider,
                        effects = barEffects,
                        highlight = barHighlight,
                        shadow = barShadow,
                        exportedBackdrop = exportedBarBackdrop,
                        onDrawSurface = barSurfaceDraw
                    )
            ) {
                val slotWidth = (maxWidth - innerPad * 2) / tabCount
                val indicatorOffset by animateDpAsState(
                    targetValue = innerPad + slotWidth * selectedIndex,
                    animationSpec = CoreDeckMotion.SpatialDpSpring,
                    label = "prismTabX"
                )
                Box(
                    modifier = Modifier
                        .offset(x = indicatorOffset, y = innerPad)
                        .size(width = slotWidth, height = barHeight - innerPad * 2)
                        .drawBackdrop(
                            backdrop = combinedBackdrop,
                            shape = shapeProvider,
                            effects = pillEffects,
                            highlight = barHighlight,
                            shadow = null,
                            onDrawSurface = pillSurfaceDraw
                        )
                )
                TabItemsOverlay()
            }
        }

        GlassMaterialMode.FLUID -> {
            val hazeState = backdropScope?.hazeState
            if (hazeState == null) {
                SolidIosTabBar(currentTab, selectedIndex, tabCount, barHeight, innerPad, capsule, onSelect = {
                    view.performDeckHaptic(strong = false)
                    onSelect(it)
                })
                return
            }

            val glassShape = remember(capsule) { toHazeGlassShape(capsule) }
            val input = remember(hazeState) { HazeInput.Sources(hazeState) }
            val barBg = if (appearance.darkTheme) Color(0xFF1C1C1E).copy(alpha = 0.52f) else Color.White.copy(alpha = 0.62f)
            val pillBg = primaryColor.copy(alpha = if (appearance.darkTheme) 0.26f else 0.16f)

            val barStyle = remember(glassShape, barBg, appearance.darkTheme, gravityState) {
                GlassStyle.regular.then {
                    if (glassShape is ContinuousRoundedCornerShape) shape(glassShape)
                    optics { copy(refractionDetailIntensity = 0f, refractionStrength = 0.58f) }
                    chromaticAberrationStrength(0f)
                    val g = gravityState.value
                    lightPosition(androidx.compose.ui.BiasAlignment(g.horizontalBias, g.verticalBias))
                    backgroundColor(barBg)
                    tint(barBg)
                    edgeOutline(Color.Transparent, 0.dp)
                }
            }
            val pillStyle = remember(glassShape, pillBg, appearance.darkTheme, gravityState) {
                GlassStyle.clear.then {
                    if (glassShape is ContinuousRoundedCornerShape) shape(glassShape)
                    optics { copy(refractionDetailIntensity = 0f, refractionStrength = 0.72f) }
                    chromaticAberrationStrength(0f)
                    val g = gravityState.value
                    lightPosition(androidx.compose.ui.BiasAlignment(g.horizontalBias, g.verticalBias))
                    backgroundColor(pillBg)
                    tint(pillBg)
                    edgeOutline(Color.Transparent, 0.dp)
                    pressed {
                        scale(1.04f)
                        lightingIntensity(1.25f)
                    }
                }
            }

            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(barHeight)
                    .hazeGlassContainer(mergeDistance = 12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .hazeGlass(
                            input = input,
                            style = barStyle,
                            performanceMode = HazePerformanceMode.Balanced
                        )
                )
                val slotWidth = (maxWidth - innerPad * 2) / tabCount
                val indicatorOffset by animateDpAsState(
                    targetValue = innerPad + slotWidth * selectedIndex,
                    animationSpec = CoreDeckMotion.SpatialDpSpring,
                    label = "fluidTabX"
                )
                Box(
                    modifier = Modifier
                        .offset(x = indicatorOffset, y = innerPad)
                        .size(width = slotWidth, height = barHeight - innerPad * 2)
                        .hazeGlass(
                            input = input,
                            style = pillStyle,
                            performanceMode = HazePerformanceMode.Balanced
                        )
                )
                TabItemsOverlay()
            }
        }

        GlassMaterialMode.SOLID -> {
            SolidIosTabBar(currentTab, selectedIndex, tabCount, barHeight, innerPad, capsule, onSelect = {
                view.performDeckHaptic(strong = false)
                onSelect(it)
            })
        }
    }
}

@Composable
private fun SolidIosTabBar(
    currentTab: DeckTab,
    selectedIndex: Int,
    tabCount: Int,
    barHeight: androidx.compose.ui.unit.Dp,
    innerPad: androidx.compose.ui.unit.Dp,
    capsule: androidx.compose.ui.graphics.Shape,
    onSelect: (DeckTab) -> Unit
) {
    val appearance = LocalCoreDeckAppearance.current
    val primaryColor = MaterialTheme.colorScheme.primary
    val barColor = if (appearance.darkTheme) {
        Color(0xFF1C1C1E).copy(alpha = 0.94f)
    } else {
        Color.White.copy(alpha = 0.94f)
    }
    val indicatorColor = primaryColor.copy(alpha = if (appearance.darkTheme) 0.20f else 0.12f)

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .height(barHeight),
        shape = capsule,
        color = barColor,
        shadowElevation = 8.dp,
        tonalElevation = 0.dp
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val slotWidth = (maxWidth - innerPad * 2) / tabCount
            val indicatorOffset by animateDpAsState(
                targetValue = innerPad + slotWidth * selectedIndex,
                animationSpec = CoreDeckMotion.SpatialDpSpring,
                label = "solidIosTabX"
            )
            Box(
                modifier = Modifier
                    .offset(x = indicatorOffset, y = innerPad)
                    .size(width = slotWidth, height = barHeight - innerPad * 2)
                    .clip(capsule)
                    .background(indicatorColor)
            )
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPad),
                verticalAlignment = Alignment.CenterVertically
            ) {
                DeckTab.entries.forEach { tab ->
                    val selected = tab == currentTab
                    val fgColor by animateColorAsState(
                        targetValue = if (selected) primaryColor else MaterialTheme.colorScheme.onSurfaceVariant,
                        animationSpec = CoreDeckMotion.EffectsColorSpring,
                        label = "solidIosTabFg"
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(capsule)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { onSelect(tab) },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        TabIcon(tab = tab, tint = fgColor)
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = stringResource(tab.labelRes),
                            fontSize = 10.5.sp,
                            lineHeight = 12.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = fgColor,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Clip
                        )
                    }
                }
            }
        }
    }
}

/** 宽屏 / 平板自适应左侧 NavigationRail */
@Composable
fun DeckNavigationRail(
    currentTab: DeckTab,
    onSelect: (DeckTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val appearance = LocalCoreDeckAppearance.current
    val view = LocalView.current
    NavigationRail(
        modifier = modifier.fillMaxHeight(),
        containerColor = if (appearance.isIosStyle) {
            MaterialTheme.colorScheme.surfaceContainerLow
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        }
    ) {
        DeckTab.entries.forEach { tab ->
            NavigationRailItem(
                selected = tab == currentTab,
                onClick = {
                    view.performDeckHaptic(strong = false)
                    onSelect(tab)
                },
                icon = {
                    TabIcon(
                        tab = tab,
                        tint = if (tab == currentTab) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                },
                label = {
                    Text(
                        text = stringResource(tab.labelRes),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1
                    )
                }
            )
        }
    }
}

@Composable
private fun TabIcon(tab: DeckTab, tint: Color) {
    if (tab.vectorIcon != null) {
        Icon(
            imageVector = tab.vectorIcon,
            contentDescription = stringResource(tab.labelRes),
            tint = tint,
            modifier = Modifier.size(22.dp)
        )
    } else if (tab.drawableIcon != null) {
        Icon(
            painter = painterResource(tab.drawableIcon),
            contentDescription = stringResource(tab.labelRes),
            tint = tint,
            modifier = Modifier.size(22.dp)
        )
    }
}
