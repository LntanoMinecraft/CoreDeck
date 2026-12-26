package com.lntano.coredeck.ui.glass

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.BackdropEffectScope
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.highlight.HighlightStyle
import com.kyant.backdrop.shadow.Shadow
import com.lntano.coredeck.R
import com.lntano.coredeck.core.prefs.GlassMaterialMode
import com.lntano.coredeck.ui.components.LocalBackTransitionActive
import com.lntano.coredeck.ui.theme.CoreDeckMotion
import com.lntano.coredeck.ui.theme.LocalCoreDeckAppearance
import com.lntano.coredeck.ui.theme.coreDeckCapsuleShape
import com.lntano.coredeck.ui.theme.coreDeckShape
import com.lntano.coredeck.ui.theme.toHazeGlassShape
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazePerformanceMode
import dev.chrisbanes.haze.glass.ContinuousRoundedCornerShape
import dev.chrisbanes.haze.glass.GlassStyle
import dev.chrisbanes.haze.glass.hazeGlass
import dev.chrisbanes.haze.glass.hazeGlassContainer
import kotlin.math.roundToInt

/** 液态玻璃材质变体：Regular 可读优先，Clear 高透优先（亮底自动叠 35% 暗层防字迹模糊） */
enum class GlassSurfaceVariant { REGULAR, CLEAR }

/**
 * 控制层专用液态玻璃表面（严禁用于长列表内容卡片）：
 * - SOLID、无宿主、或预测返回动画冻结期自动回退实体轻量表面；
 * - PRISM 对全部 lambda 进行 remember 稳态化，规避 DrawBackdropElement 缓存击穿；
 * - FLUID 显式关闭二次细节 Pass、色散与默认黑描边，并按应用内 darkTheme 调参。
 */
@Composable
fun CoreDeckSurface(
    modifier: Modifier = Modifier,
    shape: Shape? = null,
    variant: GlassSurfaceVariant = GlassSurfaceVariant.REGULAR,
    tintColor: Color = Color.Unspecified,
    solidColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    shadowElevation: Dp = 4.dp,
    interactiveBoost: Boolean = false,
    content: @Composable BoxScope.() -> Unit
) {
    val appearance = LocalCoreDeckAppearance.current
    val backdropScope = LocalCoreDeckBackdrop.current
    val insideSource = LocalInsideBackdropSource.current
    val isBackTransitionActive = LocalBackTransitionActive.current
    val gravityState = LocalGravityLightState.current
    val density = LocalDensity.current

    val resolvedShape = shape ?: coreDeckShape(20.dp, appearance.isIosStyle)
    val effectiveMode = if (isBackTransitionActive || backdropScope == null || insideSource) {
        GlassMaterialMode.SOLID
    } else {
        appearance.effectiveGlassMode
    }

    when (effectiveMode) {
        GlassMaterialMode.SOLID -> {
            val resolvedColor = if (tintColor != Color.Unspecified) tintColor else solidColor
            Surface(
                modifier = modifier,
                shape = resolvedShape,
                color = resolvedColor,
                contentColor = contentColor,
                shadowElevation = shadowElevation,
                tonalElevation = 0.dp
            ) {
                Box(content = content)
            }
        }

        GlassMaterialMode.PRISM -> {
            val rootBackdrop = backdropScope?.layerBackdrop
            if (rootBackdrop == null) {
                Surface(
                    modifier = modifier,
                    shape = resolvedShape,
                    color = if (tintColor != Color.Unspecified) tintColor else solidColor,
                    contentColor = contentColor,
                    shadowElevation = shadowElevation,
                    tonalElevation = 0.dp
                ) {
                    Box(content = content)
                }
                return
            }

            val shapeProvider = remember(resolvedShape) { { resolvedShape } }
            val blurPx = with(density) {
                when {
                    variant == GlassSurfaceVariant.CLEAR -> 4.dp.toPx()
                    interactiveBoost -> 5.dp.toPx()
                    else -> 7.dp.toPx()
                }
            }
            val refractionHeightPx = with(density) { (if (interactiveBoost) 12.dp else 9.dp).toPx() }
            val refractionAmountPx = with(density) { (if (interactiveBoost) 20.dp else 14.dp).toPx() }
            val enableDispersion = interactiveBoost
            val effectsBlock = remember(blurPx, refractionHeightPx, refractionAmountPx, enableDispersion) {
                val block: BackdropEffectScope.() -> Unit = {
                    vibrancy()
                    blur(blurPx)
                    lens(
                        refractionHeight = refractionHeightPx,
                        refractionAmount = refractionAmountPx,
                        depthEffect = true,
                        chromaticAberration = enableDispersion
                    )
                }
                block
            }
            val highlightBaseAlpha = if (appearance.darkTheme) 0.36f else 0.62f
            val highlightProvider = remember(gravityState, highlightBaseAlpha, appearance.increaseContrast) {
                {
                    val g = gravityState.value
                    Highlight(
                        width = if (appearance.increaseContrast) 1.dp else 0.65.dp,
                        alpha = if (appearance.increaseContrast) 0.9f else 0.85f,
                        style = HighlightStyle.Default(
                            color = Color.White.copy(alpha = highlightBaseAlpha),
                            blendMode = BlendMode.Plus,
                            angle = g.angleDeg,
                            falloff = 1.1f
                        )
                    )
                }
            }
            val shadowProvider = remember(shadowElevation, appearance.darkTheme) {
                {
                    if (shadowElevation <= 0.dp) null
                    else Shadow(
                        radius = shadowElevation * 2f,
                        color = Color.Black.copy(alpha = if (appearance.darkTheme) 0.28f else 0.12f)
                    )
                }
            }
            val isLightBg = !appearance.darkTheme
            val drawSurfaceBlock = remember(tintColor, variant, isLightBg, appearance.darkTheme) {
                val block: DrawScope.() -> Unit = {
                    // Clear 变体在浅色亮底上方自动叠 35% 暗层保护对比度
                    if (variant == GlassSurfaceVariant.CLEAR && isLightBg) {
                        drawRect(Color.Black.copy(alpha = 0.35f))
                    } else if (variant == GlassSurfaceVariant.REGULAR) {
                        val baseScrim = if (appearance.darkTheme) {
                            Color(0xFF1C1C1E).copy(alpha = 0.56f)
                        } else {
                            Color.White.copy(alpha = 0.66f)
                        }
                        drawRect(baseScrim)
                    }
                    if (tintColor != Color.Unspecified) {
                        drawRect(tintColor)
                    }
                }
                block
            }

            Box(
                modifier = modifier.drawBackdrop(
                    backdrop = rootBackdrop,
                    shape = shapeProvider,
                    effects = effectsBlock,
                    highlight = highlightProvider,
                    shadow = shadowProvider,
                    onDrawSurface = drawSurfaceBlock
                )
            ) {
                CompositionLocalProvider(LocalContentColor provides contentColor) {
                    content()
                }
            }
        }

        GlassMaterialMode.FLUID -> {
            val hazeState = backdropScope?.hazeState
            if (hazeState == null) {
                Surface(
                    modifier = modifier,
                    shape = resolvedShape,
                    color = if (tintColor != Color.Unspecified) tintColor else solidColor,
                    contentColor = contentColor,
                    shadowElevation = shadowElevation,
                    tonalElevation = 0.dp
                ) {
                    Box(content = content)
                }
                return
            }

            val glassShape = remember(resolvedShape) { toHazeGlassShape(resolvedShape) }
            val input = remember(hazeState) { HazeInput.Sources(hazeState) }
            val contrastOutlineColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.24f)
            val baseBgColor = remember(appearance.darkTheme, variant, tintColor) {
                when {
                    tintColor != Color.Unspecified -> tintColor
                    variant == GlassSurfaceVariant.CLEAR && !appearance.darkTheme -> Color.Black.copy(alpha = 0.35f)
                    appearance.darkTheme -> Color(0xFF1C1C1E).copy(alpha = 0.50f)
                    else -> Color.White.copy(alpha = 0.60f)
                }
            }
            val style = remember(
                glassShape,
                variant,
                appearance.darkTheme,
                appearance.increaseContrast,
                baseBgColor,
                contrastOutlineColor,
                interactiveBoost,
                gravityState
            ) {
                val base = if (variant == GlassSurfaceVariant.CLEAR) GlassStyle.clear else GlassStyle.regular
                base.then {
                    when (glassShape) {
                        is ContinuousRoundedCornerShape -> shape(glassShape)
                        is RoundedCornerShape -> shape(glassShape)
                        else -> Unit
                    }
                    // 显式关闭二次细节 Pass 与默认黑描边，兼顾 120Hz 性能与无描边规范
                    optics {
                        copy(
                            refractionDetailIntensity = 0f,
                            refractionStrength = if (interactiveBoost) 0.8f else 0.55f
                        )
                    }
                    chromaticAberrationStrength(0f)
                    val g = gravityState.value
                    lightPosition(BiasAlignment(g.horizontalBias, g.verticalBias))
                    backgroundColor(baseBgColor)
                    tint(baseBgColor)
                    specularIntensity(if (appearance.darkTheme) 0.36f else 0.52f)
                    if (appearance.increaseContrast) {
                        edgeOutline(contrastOutlineColor, 0.9.dp, topAndBottomStrength = 0.9f)
                    } else {
                        edgeOutline(Color.Transparent, 0.dp)
                    }
                    pressed {
                        scale(1.035f)
                        lightingIntensity(1.25f)
                        refractionMultiplier(1.2f)
                    }
                }
            }

            Box(
                modifier = modifier.hazeGlass(
                    input = input,
                    style = style,
                    performanceMode = HazePerformanceMode.Balanced
                )
            ) {
                CompositionLocalProvider(LocalContentColor provides contentColor) {
                    content()
                }
            }
        }
    }
}

/**
 * 相邻快捷操作按钮融合容器：
 * - FLUID 启用 hazeGlassContainer 实现按钮靠近液态融合；
 * - PRISM 复用单个外层 CoreDeckSurface，避免多按钮重复全屏采样；
 * - SOLID 为轻量透明 Row。
 */
@Composable
fun CoreDeckGlassActionCluster(
    modifier: Modifier = Modifier,
    mergeDistance: Dp = 12.dp,
    content: @Composable RowScope.() -> Unit
) {
    val appearance = LocalCoreDeckAppearance.current
    val isBackTransitionActive = LocalBackTransitionActive.current
    val insideSource = LocalInsideBackdropSource.current
    val backdropScope = LocalCoreDeckBackdrop.current
    val effectiveMode = if (isBackTransitionActive || backdropScope == null || insideSource) {
        GlassMaterialMode.SOLID
    } else {
        appearance.effectiveGlassMode
    }

    when (effectiveMode) {
        GlassMaterialMode.FLUID -> {
            val hazeState = backdropScope?.hazeState
            val clusterShape = coreDeckCapsuleShape(true)
            Row(
                modifier = modifier
                    .hazeGlassContainer(mergeDistance = mergeDistance)
                    .padding(horizontal = 2.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (hazeState != null) {
                    val glassShape = remember(clusterShape) { toHazeGlassShape(clusterShape) }
                    val itemBg = if (appearance.darkTheme) {
                        Color(0xFF2C2C2E).copy(alpha = 0.42f)
                    } else {
                        Color.White.copy(alpha = 0.56f)
                    }
                    val clusterStyle = remember(glassShape, itemBg, appearance.darkTheme, appearance.increaseContrast) {
                        GlassStyle.regular.then {
                            if (glassShape is ContinuousRoundedCornerShape) shape(glassShape)
                            optics { copy(refractionDetailIntensity = 0f) }
                            chromaticAberrationStrength(0f)
                            backgroundColor(itemBg)
                            tint(itemBg)
                            edgeOutline(Color.Transparent, 0.dp)
                            pressed { scale(1.05f) }
                        }
                    }
                    Box(
                        modifier = Modifier.hazeGlass(
                            input = HazeInput.Sources(hazeState),
                            style = clusterStyle,
                            performanceMode = HazePerformanceMode.Balanced
                        )
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(0.dp),
                            content = content
                        )
                    }
                } else {
                    content()
                }
            }
        }

        GlassMaterialMode.PRISM -> {
            CoreDeckSurface(
                modifier = modifier,
                shape = coreDeckCapsuleShape(true),
                variant = GlassSurfaceVariant.REGULAR,
                shadowElevation = 2.dp
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 2.dp, vertical = 1.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(0.dp),
                    content = content
                )
            }
        }

        GlassMaterialMode.SOLID -> {
            if (appearance.isIosStyle) {
                Surface(
                    modifier = modifier,
                    shape = coreDeckCapsuleShape(true),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.72f),
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    tonalElevation = 0.dp
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 2.dp, vertical = 1.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        content = content
                    )
                }
            } else {
                Row(
                    modifier = modifier,
                    verticalAlignment = Alignment.CenterVertically,
                    content = content
                )
            }
        }
    }
}

/**
 * 核心操作按钮（仅对 Primary CTA 背景材质层施加动态主题色染色，按压微胀 1.035f + 原生触感）。
 */
@Composable
fun CoreDeckButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isPrimary: Boolean = true,
    shape: Shape? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
    content: @Composable RowScope.() -> Unit
) {
    val appearance = LocalCoreDeckAppearance.current
    val view = LocalView.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 1.035f else 1f,
        animationSpec = CoreDeckMotion.SpatialSpring,
        label = "deckBtnScale"
    )
    val resolvedShape = shape ?: if (appearance.isIosStyle) {
        coreDeckShape(16.dp, continuous = true)
    } else {
        RoundedCornerShape(18.dp)
    }

    val isGlass = appearance.isGlassActive &&
        LocalCoreDeckBackdrop.current != null &&
        !LocalInsideBackdropSource.current &&
        !LocalBackTransitionActive.current
    if (!isGlass) {
        val bgColor = if (isPrimary) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.secondaryContainer
        }
        val fgColor = if (isPrimary) {
            MaterialTheme.colorScheme.onPrimary
        } else {
            MaterialTheme.colorScheme.onSecondaryContainer
        }
        Button(
            onClick = {
                view.performDeckHaptic(strong = isPrimary)
                onClick()
            },
            enabled = enabled,
            shape = resolvedShape,
            interactionSource = interactionSource,
            colors = ButtonDefaults.buttonColors(
                containerColor = bgColor,
                contentColor = fgColor
            ),
            contentPadding = contentPadding,
            modifier = modifier.scale(scale)
        ) {
            content()
        }
    } else {
        val tintColor = when {
            !enabled -> MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.5f)
            isPrimary -> MaterialTheme.colorScheme.primary.copy(alpha = 0.80f)
            else -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
        }
        val fgColor = when {
            !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
            isPrimary -> MaterialTheme.colorScheme.onPrimary
            else -> MaterialTheme.colorScheme.onSecondaryContainer
        }
        CoreDeckSurface(
            modifier = modifier
                .scale(scale)
                .alpha(if (enabled) 1f else 0.6f)
                .clip(resolvedShape)
                .clickable(
                    enabled = enabled,
                    interactionSource = interactionSource,
                    indication = null
                ) {
                    view.performDeckHaptic(strong = isPrimary)
                    onClick()
                },
            shape = resolvedShape,
            variant = GlassSurfaceVariant.REGULAR,
            tintColor = tintColor,
            contentColor = fgColor,
            shadowElevation = if (isPrimary) 4.dp else 2.dp,
            interactiveBoost = pressed && enabled
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .padding(contentPadding),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
                content = content
            )
        }
    }
}

/**
 * 双风格低负载开关：
 * - MD3E + SOLID：直接走原生 M3 Switch；
 * - IOS_STYLE 或液态玻璃：仿原生 iOS 51×31dp Toggle，静息态渲染纯白实体拇指（零 Shader 负载），
 *   仅在按压或横向拖拽瞬间触发微胀拉伸与高光折射果冻回弹。
 */
@Composable
fun CoreDeckSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val appearance = LocalCoreDeckAppearance.current
    val view = LocalView.current

    if (!appearance.isIosStyle && !appearance.isGlassActive) {
        Switch(
            checked = checked,
            onCheckedChange = { next ->
                view.performDeckHaptic(strong = false)
                onCheckedChange(next)
            },
            enabled = enabled,
            modifier = modifier
        )
        return
    }

    var isPressed by remember { mutableStateOf(false) }
    var dragOffsetPx by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current

    val trackWidth = 51.dp
    val trackHeight = 31.dp
    val thumbBaseSize = 27.dp
    val thumbWidth by animateDpAsState(
        targetValue = if (isPressed && enabled) 33.dp else thumbBaseSize,
        animationSpec = CoreDeckMotion.SpatialDpSpring,
        label = "iosThumbW"
    )
    val thumbScale by animateFloatAsState(
        targetValue = if (isPressed && enabled && appearance.isGlassActive) 1.08f else 1f,
        animationSpec = CoreDeckMotion.SpatialSpring,
        label = "iosThumbS"
    )
    val maxTravelPx = with(density) { (trackWidth - thumbBaseSize - 4.dp).toPx() }
    val baseThumbOffset = if (checked) trackWidth - thumbWidth - 2.dp else 2.dp
    val targetOffset by animateDpAsState(
        targetValue = baseThumbOffset,
        animationSpec = CoreDeckMotion.SpatialDpSpring,
        label = "iosThumbX"
    )
    val trackColor by animateColorAsState(
        targetValue = when {
            !enabled && checked -> MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
            !enabled -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
            checked -> MaterialTheme.colorScheme.primary
            appearance.darkTheme -> Color(0xFF39393D)
            else -> Color(0xFFE5E5EA)
        },
        animationSpec = CoreDeckMotion.EffectsColorSpring,
        label = "iosTrackColor"
    )

    val capsule = coreDeckCapsuleShape(true)
    Box(
        modifier = modifier
            .size(width = trackWidth, height = trackHeight)
            .clip(capsule)
            .background(trackColor)
            .pointerInput(enabled, checked) {
                if (!enabled) return@pointerInput
                detectTapGestures(
                    onPress = {
                        isPressed = true
                        val released = tryAwaitRelease()
                        isPressed = false
                        if (released) {
                            view.performDeckHaptic(strong = false)
                            onCheckedChange(!checked)
                        }
                    }
                )
            }
            .pointerInput(enabled, checked) {
                if (!enabled) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = {
                        isPressed = true
                        dragOffsetPx = if (checked) maxTravelPx else 0f
                    },
                    onHorizontalDrag = { _, delta ->
                        dragOffsetPx = (dragOffsetPx + delta).coerceIn(0f, maxTravelPx)
                    },
                    onDragEnd = {
                        isPressed = false
                        val next = dragOffsetPx >= maxTravelPx * 0.5f
                        if (next != checked) {
                            view.performDeckHaptic(strong = false)
                            onCheckedChange(next)
                        }
                    },
                    onDragCancel = { isPressed = false }
                )
            },
        contentAlignment = Alignment.CenterStart
    ) {
        val thumbColor = if (isPressed && appearance.isGlassActive) {
            Color.White.copy(alpha = 0.92f)
        } else {
            Color.White
        }
        Surface(
            shape = capsule,
            color = thumbColor,
            shadowElevation = if (isPressed) 5.dp else 2.5.dp,
            tonalElevation = 0.dp,
            modifier = Modifier
                .offset(x = targetOffset)
                .size(width = thumbWidth, height = thumbBaseSize)
                .graphicsLayer {
                    scaleX = thumbScale
                    scaleY = thumbScale
                }
        ) {}
    }
}

/**
 * 双风格低负载滑块：
 * - MD3E + SOLID：采用 Material 3 1.5 非弃用 Slider(state = SliderState) 重载（零警告）；
 * - IOS_STYLE 或液态玻璃：仿原生 iOS 4dp 细轨与浮起白色拇指，拖拽瞬间呈现微胀与液态水滴效果。
 */
@Composable
fun CoreDeckSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
    steps: Int = 0,
    enabled: Boolean = true
) {
    val appearance = LocalCoreDeckAppearance.current
    val view = LocalView.current

    if (!appearance.isIosStyle && !appearance.isGlassActive) {
        val sliderState = remember(valueRange, steps) {
            SliderState(value = value, steps = steps, trackRange = valueRange)
        }
        LaunchedEffect(value) {
            if (!sliderState.isDragging && sliderState.value != value) {
                sliderState.value = value
            }
        }
        Slider(
            state = sliderState,
            onValueChange = { next ->
                sliderState.value = next
                onValueChange(next)
            },
            enabled = enabled,
            modifier = modifier
        )
        return
    }

    var trackWidthPx by remember { mutableFloatStateOf(1f) }
    var isDragging by remember { mutableStateOf(false) }
    var lastStepInt by remember { mutableStateOf(value.roundToInt()) }
    val density = LocalDensity.current

    val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(0.001f)
    val fraction = ((value - valueRange.start) / span).coerceIn(0f, 1f)
    val thumbScale by animateFloatAsState(
        targetValue = if (isDragging && enabled) 1.15f else 1f,
        animationSpec = CoreDeckMotion.SpatialSpring,
        label = "iosSliderScale"
    )
    val thumbWidthDp = if (isDragging && enabled && appearance.isGlassActive) 34.dp else 26.dp
    val thumbHeightDp = 24.dp

    fun mapXToValue(xPx: Float): Float {
        val rawFrac = (xPx / trackWidthPx.coerceAtLeast(1f)).coerceIn(0f, 1f)
        val rawValue = valueRange.start + span * rawFrac
        return if (steps > 0) {
            val stepCount = steps + 1
            val snapped = (rawFrac * stepCount).roundToInt() / stepCount.toFloat()
            valueRange.start + span * snapped
        } else {
            rawValue
        }
    }

    val capsule = coreDeckCapsuleShape(true)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(36.dp)
            .onSizeChanged { trackWidthPx = it.width.toFloat().coerceAtLeast(1f) }
            .pointerInput(enabled, valueRange, steps) {
                if (!enabled) return@pointerInput
                detectTapGestures { offset ->
                    val next = mapXToValue(offset.x)
                    view.performDeckHaptic(strong = false)
                    onValueChange(next)
                }
            }
            .pointerInput(enabled, valueRange, steps) {
                if (!enabled) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        isDragging = true
                        val next = mapXToValue(offset.x)
                        lastStepInt = next.roundToInt()
                        onValueChange(next)
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        val next = mapXToValue(change.position.x)
                        if (steps > 0 && next.roundToInt() != lastStepInt) {
                            lastStepInt = next.roundToInt()
                            view.performDeckHaptic(strong = false)
                        }
                        onValueChange(next)
                    },
                    onDragEnd = { isDragging = false },
                    onDragCancel = { isDragging = false }
                )
            },
        contentAlignment = Alignment.CenterStart
    ) {
        val inactiveTrack = if (appearance.darkTheme) Color(0xFF3A3A3C) else Color(0xFFE5E5EA)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(capsule)
                .background(inactiveTrack)
        )
        Box(
            modifier = Modifier
                .fillMaxWidth(fraction)
                .height(4.dp)
                .clip(capsule)
                .background(
                    if (enabled) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
                )
        )
        val thumbOffsetX = with(density) {
            ((trackWidthPx - thumbWidthDp.toPx()).coerceAtLeast(0f) * fraction).toDp()
        }
        Surface(
            shape = capsule,
            color = if (isDragging && appearance.isGlassActive) Color.White.copy(alpha = 0.90f) else Color.White,
            shadowElevation = if (isDragging) 6.dp else 3.dp,
            tonalElevation = 0.dp,
            modifier = Modifier
                .offset(x = thumbOffsetX)
                .size(width = thumbWidthDp, height = thumbHeightDp)
                .graphicsLayer {
                    scaleX = thumbScale
                    scaleY = thumbScale
                }
        ) {}
    }
}

/**
 * 双风格统一顶栏：
 * - MD3E：透明 TopAppBar，左侧标题、右侧操作区；
 * - iOS 风格：一级页大标题（滚动折叠后平滑收敛为居中标题）+ 右上角玻璃操作簇；
 *   二级页（isSecondary = true）为居中标题 + 左侧原生 Chevron `< 返回`。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CoreDeckTopBar(
    title: String,
    isSecondary: Boolean = false,
    isCollapsed: Boolean = false,
    onBack: (() -> Unit)? = null,
    titleBadge: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {}
) {
    val appearance = LocalCoreDeckAppearance.current
    val view = LocalView.current

    if (!appearance.isIosStyle) {
        TopAppBar(
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = title,
                        style = if (isSecondary) {
                            MaterialTheme.typography.titleLarge
                        } else {
                            MaterialTheme.typography.headlineSmall
                        },
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (titleBadge != null) {
                        Spacer(modifier = Modifier.width(8.dp))
                        titleBadge()
                    }
                }
            },
            navigationIcon = {
                if (onBack != null) {
                    IconButton(
                        onClick = {
                            view.performDeckHaptic(strong = false)
                            onBack()
                        }
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.action_back),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            },
            actions = {
                if (appearance.isGlassActive) {
                    Box(modifier = Modifier.padding(end = 8.dp)) {
                        CoreDeckGlassActionCluster(content = actions)
                    }
                } else {
                    actions()
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = Color.Transparent,
                scrolledContainerColor = Color.Transparent
            )
        )
        return
    }

    // 原生 iOS 风格导航栏：二级页居中标题 + < 返回；一级页大标题随滚动平滑收敛居中
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 12.dp)
    ) {
        val compactAlpha by animateFloatAsState(
            targetValue = if (isSecondary || isCollapsed) 1f else 0f,
            animationSpec = CoreDeckMotion.EffectsSpring,
            label = "iosBarCompactTitle"
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
        ) {
            if (onBack != null) {
                Row(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .clip(coreDeckCapsuleShape(true))
                        .clickable {
                            view.performDeckHaptic(strong = false)
                            onBack()
                        }
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                        contentDescription = stringResource(R.string.action_back),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(26.dp)
                    )
                    Text(
                        text = stringResource(R.string.action_back),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Normal,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1
                    )
                }
            }

            Row(
                modifier = Modifier
                    .align(Alignment.Center)
                    .alpha(compactAlpha)
                    .padding(horizontal = 84.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Box(modifier = Modifier.align(Alignment.CenterEnd)) {
                CoreDeckGlassActionCluster(content = actions)
            }
        }

        if (!isSecondary && !isCollapsed) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 6.dp, end = 6.dp, top = 2.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    fontSize = 30.sp,
                    lineHeight = 36.sp,
                    letterSpacing = (-0.6).sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (titleBadge != null) {
                    Spacer(modifier = Modifier.width(10.dp))
                    titleBadge()
                }
            }
        }
    }
}

/** 分组小标题：MD3E 使用强调色 labelLarge；iOS 使用左缩进次级灰分组页眉 */
@Composable
fun CoreDeckSectionHeader(
    text: String,
    modifier: Modifier = Modifier
) {
    val appearance = LocalCoreDeckAppearance.current
    Text(
        text = text,
        style = if (appearance.isIosStyle) {
            MaterialTheme.typography.labelMedium
        } else {
            MaterialTheme.typography.labelLarge
        },
        fontWeight = FontWeight.Medium,
        color = if (appearance.isIosStyle) {
            MaterialTheme.colorScheme.onSurfaceVariant
        } else {
            MaterialTheme.colorScheme.primary
        },
        modifier = modifier.padding(
            start = if (appearance.isIosStyle) 16.dp else 4.dp,
            end = 16.dp,
            top = 4.dp,
            bottom = 6.dp
        )
    )
}

/** 内容层分组卡片：严格保持纯实体阶梯材质（绝不套用液态玻璃，保 120Hz） */
@Composable
fun CoreDeckSectionCard(
    modifier: Modifier = Modifier,
    emphasized: Boolean = false,
    largeCorner: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    val appearance = LocalCoreDeckAppearance.current
    val shape = when {
        appearance.isIosStyle -> coreDeckShape(20.dp, continuous = true)
        largeCorner -> RoundedCornerShape(28.dp)
        else -> RoundedCornerShape(24.dp)
    }
    val containerColor = when {
        appearance.isIosStyle -> MaterialTheme.colorScheme.surfaceContainerLow
        emphasized -> MaterialTheme.colorScheme.surfaceContainer
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = containerColor,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 0.dp
    ) {
        Column(content = content)
    }
}

/** iOS 分组列表内原生 0.5dp 左缩进细分隔线（MD3E 风格下自动留空保持无分割线设计） */
@Composable
fun CoreDeckHairlineDivider(
    startIndent: Dp = 16.dp,
    modifier: Modifier = Modifier
) {
    val appearance = LocalCoreDeckAppearance.current
    if (!appearance.isIosStyle) return
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = startIndent)
            .height(0.5.dp)
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = if (appearance.darkTheme) 0.14f else 0.08f))
    )
}
