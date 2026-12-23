package com.lntano.coredeck.ui.components

import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp

/** 单个渐进模糊层的垂直满强度与羽化结束区间（像素，自屏幕物理顶端 y=0 起算） */
data class BlurBand(
    val solidEndPx: Float,
    val fadeEndPx: Float
)

/** 三层硬件高斯模糊金字塔垂直区间配置 */
data class ProgressiveBlurBands(
    val totalHeightPx: Float,
    val soft: BlurBand,
    val mid: BlurBand,
    val strong: BlurBand
)

/**
 * 渐进式模糊纯数学模型（便于 JVM 单元测试）。
 */
object ProgressiveBlurMath {
    fun intensity(yPx: Float, heightPx: Float): Float {
        if (heightPx <= 0f) return 0f
        val t = (1f - yPx / heightPx).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /**
     * 计算自物理顶端 y=0 起的三层高斯模糊羽化区间：
     * - strong 层覆盖整个状态栏保持 100% 满强度；
     * - mid 与 soft 层依次向下过渡并在 topBarPx + extendPx 处完全归零。
     */
    fun computeBands(statusBarPx: Float, topBarPx: Float, extendPx: Float): ProgressiveBlurBands {
        val safeStatus = statusBarPx.coerceAtLeast(0f)
        val safeTopBar = topBarPx.coerceAtLeast(safeStatus + 1f)
        val safeExtend = extendPx.coerceAtLeast(0f)
        val total = safeTopBar + safeExtend
        val barBody = (safeTopBar - safeStatus).coerceAtLeast(1f)

        val strongSolid = maxOf(safeStatus, safeTopBar * 0.36f).coerceAtMost(safeTopBar)
        val strongFade = (safeStatus + barBody * 0.78f).coerceIn(strongSolid + 1f, total)

        val midSolid = (safeStatus + barBody * 0.35f).coerceAtMost(safeTopBar)
        val midFade = (safeTopBar + safeExtend * 0.40f).coerceIn(midSolid + 1f, total)

        val softSolid = (safeTopBar * 0.72f).coerceAtMost(safeTopBar)
        val softFade = total.coerceAtLeast(softSolid + 1f)

        return ProgressiveBlurBands(
            totalHeightPx = total,
            soft = BlurBand(solidEndPx = softSolid, fadeEndPx = softFade),
            mid = BlurBand(solidEndPx = midSolid, fadeEndPx = midFade),
            strong = BlurBand(solidEndPx = strongSolid, fadeEndPx = strongFade)
        )
    }
}

/**
 * 顶部渐进式毛玻璃布局容器（零外部依赖）：
 * - 可滚动内容铺满全屏，穿透状态栏与顶栏下方；
 * - 模糊与渐变遮罩严格从屏幕物理顶端 y=0 开始，严禁对模糊层施加 statusBarsPadding()；
 * - API 31+：三层独立硬件 RenderEffect 高斯模糊金字塔（6dp / 14dp / 22dp + TileMode.CLAMP + 独立离屏 DstIn 蒙版）；
 * - API 29–30：平滑半透明渐变遮罩降级。
 */
@Composable
fun ProgressiveBlurScaffold(
    modifier: Modifier = Modifier,
    topBar: @Composable () -> Unit,
    content: @Composable (topContentPadding: Dp) -> Unit
) {
    val density = LocalDensity.current
    val surfaceColor = MaterialTheme.colorScheme.background
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val statusBarPx = with(density) { statusBarTop.toPx() }
    val defaultTopBarHeight = statusBarTop + 64.dp
    val minTopBarPx = with(density) { defaultTopBarHeight.toPx() }

    var measuredBarPx by remember { mutableIntStateOf(0) }
    val topContentPadding = if (measuredBarPx > 0) {
        with(density) { measuredBarPx.toDp() }
    } else {
        defaultTopBarHeight
    }

    val blurExtendPx = with(density) { 16.dp.toPx() }
    val softRadiusPx = with(density) { 6.dp.toPx() }
    val midRadiusPx = with(density) { 14.dp.toPx() }
    val strongRadiusPx = with(density) { 22.dp.toPx() }

    val contentLayer = rememberGraphicsLayer()
    val softBlurLayer = rememberGraphicsLayer()
    val softMaskLayer = rememberGraphicsLayer()
    val midBlurLayer = rememberGraphicsLayer()
    val midMaskLayer = rememberGraphicsLayer()
    val strongBlurLayer = rememberGraphicsLayer()
    val strongMaskLayer = rememberGraphicsLayer()

    // 每层独立持有 RenderEffect 缓存，避免同帧复用同一个 GraphicsLayer 导致 RenderThread 回放丢失前层
    val blurEffects = remember(softRadiusPx, midRadiusPx, strongRadiusPx) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Triple(
                RenderEffect.createBlurEffect(softRadiusPx, softRadiusPx, Shader.TileMode.CLAMP)
                    .asComposeRenderEffect(),
                RenderEffect.createBlurEffect(midRadiusPx, midRadiusPx, Shader.TileMode.CLAMP)
                    .asComposeRenderEffect(),
                RenderEffect.createBlurEffect(strongRadiusPx, strongRadiusPx, Shader.TileMode.CLAMP)
                    .asComposeRenderEffect()
            )
        } else {
            null
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        // 底层滚动内容 + 物理顶端 y=0 起算的同帧渐进式模糊层（绝不加 statusBarsPadding）
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawWithContent {
                    contentLayer.record {
                        // 先铺不透明底色，确保卡片间隙与顶缘 alpha=1，防止模糊透出清晰底层像素
                        drawRect(color = surfaceColor)
                        this@drawWithContent.drawContent()
                    }
                    drawLayer(contentLayer)

                    val baseBarPx = maxOf(measuredBarPx.toFloat(), minTopBarPx)
                    val bands = ProgressiveBlurMath.computeBands(
                        statusBarPx = statusBarPx,
                        topBarPx = baseBarPx,
                        extendPx = blurExtendPx
                    )
                    val blurHeightPx = bands.totalHeightPx.coerceAtMost(size.height)
                    if (size.width > 1f && blurHeightPx > 1f) {
                        if (blurEffects != null) {
                            val captureHeight = (blurHeightPx + strongRadiusPx)
                                .coerceAtMost(size.height)
                                .toInt()
                                .coerceAtLeast(1)
                            val maskHeight = blurHeightPx.toInt().coerceAtLeast(1)
                            val widthInt = size.width.toInt().coerceAtLeast(1)
                            val captureSize = IntSize(widthInt, captureHeight)
                            val maskSize = IntSize(widthInt, maskHeight)

                            drawBlurBand(
                                contentLayer = contentLayer,
                                blurLayer = softBlurLayer,
                                maskLayer = softMaskLayer,
                                effect = blurEffects.first,
                                band = bands.soft,
                                blurHeightPx = blurHeightPx,
                                captureSize = captureSize,
                                maskSize = maskSize
                            )
                            drawBlurBand(
                                contentLayer = contentLayer,
                                blurLayer = midBlurLayer,
                                maskLayer = midMaskLayer,
                                effect = blurEffects.second,
                                band = bands.mid,
                                blurHeightPx = blurHeightPx,
                                captureSize = captureSize,
                                maskSize = maskSize
                            )
                            drawBlurBand(
                                contentLayer = contentLayer,
                                blurLayer = strongBlurLayer,
                                maskLayer = strongMaskLayer,
                                effect = blurEffects.third,
                                band = bands.strong,
                                blurHeightPx = blurHeightPx,
                                captureSize = captureSize,
                                maskSize = maskSize
                            )
                            drawTopTintGradient(
                                surfaceColor = surfaceColor,
                                statusBarPx = statusBarPx,
                                baseBarPx = baseBarPx,
                                blurHeightPx = blurHeightPx,
                                softFallback = false
                            )
                        } else {
                            drawTopTintGradient(
                                surfaceColor = surfaceColor,
                                statusBarPx = statusBarPx,
                                baseBarPx = baseBarPx,
                                blurHeightPx = blurHeightPx,
                                softFallback = true
                            )
                        }
                    }
                }
        ) {
            content(topContentPadding)
        }

        // 悬浮透明顶栏（statusBarsPadding 仅由顶栏内部控件承担）
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .onSizeChanged { measuredBarPx = it.height }
        ) {
            topBar()
        }
    }
}

private fun DrawScope.drawBlurBand(
    contentLayer: GraphicsLayer,
    blurLayer: GraphicsLayer,
    maskLayer: GraphicsLayer,
    effect: androidx.compose.ui.graphics.RenderEffect,
    band: BlurBand,
    blurHeightPx: Float,
    captureSize: IntSize,
    maskSize: IntSize
) {
    blurLayer.clip = true
    blurLayer.renderEffect = effect
    blurLayer.record(size = captureSize) {
        drawLayer(contentLayer)
    }

    val solidStop = (band.solidEndPx / blurHeightPx).coerceIn(0f, 0.98f)
    val fadeStop = (band.fadeEndPx / blurHeightPx).coerceIn(solidStop + 0.01f, 1f)

    maskLayer.compositingStrategy = CompositingStrategy.Offscreen
    maskLayer.record(size = maskSize) {
        drawLayer(blurLayer)
        drawRect(
            brush = Brush.verticalGradient(
                0.0f to Color.Black,
                solidStop to Color.Black,
                fadeStop to Color.Transparent,
                startY = 0f,
                endY = blurHeightPx
            ),
            size = Size(size.width, blurHeightPx),
            blendMode = BlendMode.DstIn
        )
    }

    clipRect(left = 0f, top = 0f, right = size.width, bottom = blurHeightPx) {
        drawLayer(maskLayer)
    }
}

private fun DrawScope.drawTopTintGradient(
    surfaceColor: Color,
    statusBarPx: Float,
    baseBarPx: Float,
    blurHeightPx: Float,
    softFallback: Boolean
) {
    val statusStop = (statusBarPx / blurHeightPx).coerceIn(0.05f, 0.65f)
    val barBottomStop = (baseBarPx / blurHeightPx).coerceIn(statusStop + 0.05f, 0.96f)

    val brush = if (softFallback) {
        Brush.verticalGradient(
            0.0f to surfaceColor.copy(alpha = 0.94f),
            statusStop to surfaceColor.copy(alpha = 0.88f),
            barBottomStop to surfaceColor.copy(alpha = 0.42f),
            1.0f to Color.Transparent,
            startY = 0f,
            endY = blurHeightPx
        )
    } else {
        Brush.verticalGradient(
            0.0f to surfaceColor.copy(alpha = 0.68f),
            statusStop to surfaceColor.copy(alpha = 0.54f),
            barBottomStop to surfaceColor.copy(alpha = 0.20f),
            1.0f to Color.Transparent,
            startY = 0f,
            endY = blurHeightPx
        )
    }
    drawRect(
        brush = brush,
        size = Size(size.width, blurHeightPx)
    )
}
