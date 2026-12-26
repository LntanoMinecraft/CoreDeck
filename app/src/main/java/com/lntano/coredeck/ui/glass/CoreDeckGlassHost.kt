package com.lntano.coredeck.ui.glass

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.lntano.coredeck.core.prefs.GlassMaterialMode
import com.lntano.coredeck.ui.theme.LocalCoreDeckAppearance
import dev.chrisbanes.haze.HazePerformanceMode
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.LocalHazePerformanceMode
import dev.chrisbanes.haze.glass.GlassAccessibilitySettings
import dev.chrisbanes.haze.glass.LocalGlassAccessibilitySettings
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState

/** 双液态引擎互斥采样上下文（同时最多仅初始化一个引擎，绝不双源并存） */
@Stable
class CoreDeckBackdropScope(
    val layerBackdrop: LayerBackdrop? = null,
    val hazeState: HazeState? = null
) {
    fun asSourceModifier(): Modifier = when {
        layerBackdrop != null -> Modifier.layerBackdrop(layerBackdrop)
        hazeState != null -> Modifier.hazeSource(hazeState)
        else -> Modifier
    }
}

val LocalCoreDeckBackdrop = staticCompositionLocalOf<CoreDeckBackdropScope?> { null }

/**
 * 标记当前子树是否处于 backdrop 采集源内部。
 * 若为 true，控制层组件禁止反过来采样同一个 backdrop，从机制上根除 layerBackdrop 自递归崩溃。
 */
val LocalInsideBackdropSource = staticCompositionLocalOf { false }

/**
 * 同级兄弟液态玻璃背景宿主：
 * - SOLID：完全不分配任何采样器，sourceModifier 为空 Modifier（100% 零开销）；
 * - PRISM：仅创建 LayerBackdrop，由 ProgressiveBlurScaffold 仅挂在滚动内容层上（排除顶栏与底栏）；
 * - FLUID：仅创建 HazeState，3 参 hazeSource 默认 HazeInputSharing.Never（避免 +25~33 MiB 全屏共享显存），
 *   并锁定 HazePerformanceMode.Balanced（0.5x 分辨率平衡档）。
 */
@Composable
fun CoreDeckBackdropHost(
    modifier: Modifier = Modifier,
    backgroundColor: Color = MaterialTheme.colorScheme.background,
    content: @Composable BoxScope.(sourceModifier: Modifier) -> Unit
) {
    val appearance = LocalCoreDeckAppearance.current
    val effectiveMode = appearance.effectiveGlassMode
    val fallbackColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 1f)

    val a11ySettings = remember(appearance.reduceTransparency, appearance.increaseContrast, fallbackColor) {
        GlassAccessibilitySettings(
            reduceTransparency = appearance.reduceTransparency,
            increaseContrast = appearance.increaseContrast,
            showBorders = appearance.increaseContrast,
            reducedTransparencyFallbackColor = fallbackColor
        )
    }

    when (effectiveMode) {
        GlassMaterialMode.SOLID -> {
            CompositionLocalProvider(
                LocalCoreDeckBackdrop provides null,
                LocalInsideBackdropSource provides false,
                LocalHazePerformanceMode provides HazePerformanceMode.Balanced,
                LocalGlassAccessibilitySettings provides a11ySettings
            ) {
                Box(modifier = modifier.fillMaxSize()) {
                    content(Modifier)
                }
            }
        }

        GlassMaterialMode.PRISM -> {
            val onDrawBackdrop = remember(backgroundColor) {
                val block: ContentDrawScope.() -> Unit = {
                    drawRect(color = backgroundColor)
                    drawContent()
                }
                block
            }
            val layerBackdrop = rememberLayerBackdrop(onDraw = onDrawBackdrop)
            val scope = remember(layerBackdrop) {
                CoreDeckBackdropScope(layerBackdrop = layerBackdrop, hazeState = null)
            }
            val sourceModifier = remember(layerBackdrop) {
                Modifier.layerBackdrop(layerBackdrop)
            }
            CompositionLocalProvider(
                LocalCoreDeckBackdrop provides scope,
                LocalInsideBackdropSource provides false,
                LocalHazePerformanceMode provides HazePerformanceMode.Balanced,
                LocalGlassAccessibilitySettings provides a11ySettings
            ) {
                Box(modifier = modifier.fillMaxSize()) {
                    content(sourceModifier)
                }
            }
        }

        GlassMaterialMode.FLUID -> {
            val hazeState = rememberHazeState()
            val scope = remember(hazeState) {
                CoreDeckBackdropScope(layerBackdrop = null, hazeState = hazeState)
            }
            val sourceModifier = remember(hazeState) {
                Modifier.hazeSource(hazeState)
            }
            CompositionLocalProvider(
                LocalCoreDeckBackdrop provides scope,
                LocalInsideBackdropSource provides false,
                LocalHazePerformanceMode provides HazePerformanceMode.Balanced,
                LocalGlassAccessibilitySettings provides a11ySettings
            ) {
                Box(modifier = modifier.fillMaxSize()) {
                    content(sourceModifier)
                }
            }
        }
    }
}
