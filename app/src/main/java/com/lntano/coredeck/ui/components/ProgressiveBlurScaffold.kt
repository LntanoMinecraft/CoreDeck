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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.ceil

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

/** 缓存的模糊快照元数据（非 Compose State，避免 draw 阶段触发重组） */
private class BlurSnapshotFlag {
    var ready: Boolean = false
    var lastWidth: Int = -1
    var lastMaskHeight: Int = -1
}

/**
 * 渐进式模糊纯数学模型（便于 JVM 单元测试）。
 */
object ProgressiveBlurMath {
    const val DOWNSAMPLE_SCALE = 0.5f

    fun intensity(yPx: Float, heightPx: Float): Float {
        if (heightPx <= 0f) return 0f
        val t = (1f - yPx / heightPx).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /**
     * 计算严格裁剪后的模糊采样窄带高度（topBarHeight + 安全边距，绝不录制整屏）。
     */
    fun captureHeightPx(baseBarPx: Float, safeMarginPx: Float, maxHeightPx: Float): Float {
        if (maxHeightPx <= 0f) return 0f
        return (baseBarPx.coerceAtLeast(0f) + safeMarginPx.coerceAtLeast(0f))
            .coerceAtMost(maxHeightPx)
            .coerceAtLeast(0f)
    }

    /**
     * 计算 0.5x 双线性降采样尺寸，至少 1x1。
     */
    fun computeDownsampledSize(
        widthPx: Float,
        heightPx: Float,
        scale: Float = DOWNSAMPLE_SCALE
    ): Pair<Int, Int> {
        val safeScale = scale.coerceIn(0.1f, 1f)
        val w = ceil((widthPx.coerceAtLeast(1f) * safeScale).toDouble()).toInt().coerceAtLeast(1)
        val h = ceil((heightPx.coerceAtLeast(1f) * safeScale).toDouble()).toInt().coerceAtLeast(1)
        return w to h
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
 * 顶部渐进式毛玻璃布局容器（120Hz 高性能、零外部依赖）：
 * - 模糊采样域严格裁剪至 topBarHeight + 28dp 安全边距窄带，禁止全屏模糊；
 * - 源图层按 0.5x 双线性降采样后运行三层硬件 RenderEffect 高斯金字塔（等效 6/14/22dp），填充率降至 1/4；
 * - 所有 Brush / RenderEffect / Bands 均按尺寸与主题 remember 缓存，drawWithContent 零对象分配；
 * - listState 处于最顶部且无内容穿透时自动短路跳过模糊 Pass；
 * - 预测性返回动画期间（LocalBackTransitionActive）冻结重算，直接复用缓存模糊快照。
 */
@Composable
fun ProgressiveBlurScaffold(
    modifier: Modifier = Modifier,
    listState: LazyListState? = null,
    topBar: @Composable () -> Unit,
    content: @Composable (topContentPadding: Dp) -> Unit
) {
    val density = LocalDensity.current
    val surfaceColor = MaterialTheme.colorScheme.background
    val isBackTransitionActive = LocalBackTransitionActive.current
    val isIosStyle = com.lntano.coredeck.ui.theme.LocalCoreDeckAppearance.current.isIosStyle

    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val statusBarPx = with(density) { statusBarTop.toPx() }
    val defaultTopBarHeight = statusBarTop + 64.dp
    val minTopBarPx = with(density) { defaultTopBarHeight.toPx() }

    var measuredBarPx by remember { mutableIntStateOf(0) }
    val baseBarPx = maxOf(measuredBarPx.toFloat(), minTopBarPx)
    val topContentPadding = if (measuredBarPx > 0) {
        with(density) { measuredBarPx.toDp() }
    } else {
        defaultTopBarHeight
    }

    // 列表静止在最顶部且无内容穿透顶栏时短路跳过 GPU 模糊 Pass
    val isScrolledUnderBar by remember(listState) {
        derivedStateOf {
            listState == null ||
                listState.firstVisibleItemIndex > 0 ||
                listState.firstVisibleItemScrollOffset > 0
        }
    }

    val blurExtendPx = with(density) { 16.dp.toPx() }
    val safeMarginPx = with(density) { 28.dp.toPx() }
    // 0.5x 降采样空间半径（折算回屏幕空间等效 6dp / 14dp / 22dp）
    val softHalfRadiusPx = with(density) { 3.dp.toPx() }
    val midHalfRadiusPx = with(density) { 7.dp.toPx() }
    val strongHalfRadiusPx = with(density) { 11.dp.toPx() }

    val bands = remember(statusBarPx, baseBarPx, blurExtendPx) {
        ProgressiveBlurMath.computeBands(
            statusBarPx = statusBarPx,
            topBarPx = baseBarPx,
            extendPx = blurExtendPx
        )
    }
    val blurHeightPx = bands.totalHeightPx
    val halfMaskHeightPx = (blurHeightPx * ProgressiveBlurMath.DOWNSAMPLE_SCALE).coerceAtLeast(1f)

    // 预缓存全部渐变 Brush，确保 drawWithContent 零每帧对象分配
    val softMaskBrush = remember(bands, halfMaskHeightPx) {
        buildMaskBrush(bands.soft, blurHeightPx, halfMaskHeightPx)
    }
    val midMaskBrush = remember(bands, halfMaskHeightPx) {
        buildMaskBrush(bands.mid, blurHeightPx, halfMaskHeightPx)
    }
    val strongMaskBrush = remember(bands, halfMaskHeightPx) {
        buildMaskBrush(bands.strong, blurHeightPx, halfMaskHeightPx)
    }
    val tintBrush = remember(surfaceColor, statusBarPx, baseBarPx, blurHeightPx, isIosStyle) {
        buildTintBrush(surfaceColor, statusBarPx, baseBarPx, blurHeightPx, softFallback = false, isIos = isIosStyle)
    }
    val fallbackTintBrush = remember(surfaceColor, statusBarPx, baseBarPx, blurHeightPx, isIosStyle) {
        buildTintBrush(surfaceColor, statusBarPx, baseBarPx, blurHeightPx, softFallback = true, isIos = isIosStyle)
    }

    val blurEffects = remember(softHalfRadiusPx, midHalfRadiusPx, strongHalfRadiusPx) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Triple(
                RenderEffect.createBlurEffect(softHalfRadiusPx, softHalfRadiusPx, Shader.TileMode.CLAMP)
                    .asComposeRenderEffect(),
                RenderEffect.createBlurEffect(midHalfRadiusPx, midHalfRadiusPx, Shader.TileMode.CLAMP)
                    .asComposeRenderEffect(),
                RenderEffect.createBlurEffect(strongHalfRadiusPx, strongHalfRadiusPx, Shader.TileMode.CLAMP)
                    .asComposeRenderEffect()
            )
        } else {
            null
        }
    }

    val stripLayer = rememberGraphicsLayer()
    val softBlurLayer = rememberGraphicsLayer()
    val softMaskLayer = rememberGraphicsLayer()
    val midBlurLayer = rememberGraphicsLayer()
    val midMaskLayer = rememberGraphicsLayer()
    val strongBlurLayer = rememberGraphicsLayer()
    val strongMaskLayer = rememberGraphicsLayer()
    val snapshotFlag = remember { BlurSnapshotFlag() }

    val backdropScope = com.lntano.coredeck.ui.glass.LocalCoreDeckBackdrop.current
    val contentSourceModifier = remember(backdropScope) {
        backdropScope?.asSourceModifier() ?: Modifier
    }

    Box(modifier = modifier.fillMaxSize()) {
        // 底层滚动内容 + 窄带 0.5x 降采样渐进式模糊层（物理顶端 y=0 起算，绝不加 statusBarsPadding）
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(contentSourceModifier)
                .drawWithContent {
                    // 主画布直接绘制内容，不再创建全屏离屏 FBO
                    this@drawWithContent.drawContent()

                    if (!isScrolledUnderBar) {
                        snapshotFlag.ready = false
                        return@drawWithContent
                    }

                    val activeBlurHeight = blurHeightPx.coerceAtMost(size.height)
                    if (size.width <= 1f || activeBlurHeight <= 1f) {
                        return@drawWithContent
                    }

                    if (blurEffects == null) {
                        drawRect(brush = fallbackTintBrush, size = Size(size.width, activeBlurHeight))
                        return@drawWithContent
                    }

                    val captureHeight = ProgressiveBlurMath.captureHeightPx(
                        baseBarPx = baseBarPx,
                        safeMarginPx = safeMarginPx,
                        maxHeightPx = size.height
                    )
                    val (halfW, halfCaptureH) = ProgressiveBlurMath.computeDownsampledSize(
                        widthPx = size.width,
                        heightPx = captureHeight
                    )
                    val (_, halfMaskH) = ProgressiveBlurMath.computeDownsampledSize(
                        widthPx = size.width,
                        heightPx = activeBlurHeight
                    )
                    val captureSize = IntSize(halfW, halfCaptureH)
                    val maskSize = IntSize(halfW, halfMaskH)

                    val sizeChanged = snapshotFlag.lastWidth != halfW || snapshotFlag.lastMaskHeight != halfMaskH
                    val shouldRerender = !isBackTransitionActive || !snapshotFlag.ready || sizeChanged

                    if (shouldRerender) {
                        // 仅对顶部窄带做 0.5x 降采样录制，先铺不透明底色防卡片间隙穿透
                        stripLayer.clip = true
                        stripLayer.record(size = captureSize) {
                            drawRect(color = surfaceColor, size = Size(halfW.toFloat(), halfCaptureH.toFloat()))
                            scale(
                                scaleX = ProgressiveBlurMath.DOWNSAMPLE_SCALE,
                                scaleY = ProgressiveBlurMath.DOWNSAMPLE_SCALE,
                                pivot = Offset.Zero
                            ) {
                                this@drawWithContent.drawContent()
                            }
                        }

                        recordBlurBand(
                            stripLayer = stripLayer,
                            blurLayer = softBlurLayer,
                            maskLayer = softMaskLayer,
                            effect = blurEffects.first,
                            maskBrush = softMaskBrush,
                            captureSize = captureSize,
                            maskSize = maskSize
                        )
                        recordBlurBand(
                            stripLayer = stripLayer,
                            blurLayer = midBlurLayer,
                            maskLayer = midMaskLayer,
                            effect = blurEffects.second,
                            maskBrush = midMaskBrush,
                            captureSize = captureSize,
                            maskSize = maskSize
                        )
                        recordBlurBand(
                            stripLayer = stripLayer,
                            blurLayer = strongBlurLayer,
                            maskLayer = strongMaskLayer,
                            effect = blurEffects.third,
                            maskBrush = strongMaskBrush,
                            captureSize = captureSize,
                            maskSize = maskSize
                        )

                        snapshotFlag.ready = true
                        snapshotFlag.lastWidth = halfW
                        snapshotFlag.lastMaskHeight = halfMaskH
                    }

                    val scaleBackX = size.width / halfW.toFloat()
                    val scaleBackY = activeBlurHeight / halfMaskH.toFloat()
                    clipRect(left = 0f, top = 0f, right = size.width, bottom = activeBlurHeight) {
                        scale(scaleX = scaleBackX, scaleY = scaleBackY, pivot = Offset.Zero) {
                            drawLayer(softMaskLayer)
                            drawLayer(midMaskLayer)
                            drawLayer(strongMaskLayer)
                        }
                    }
                    drawRect(brush = tintBrush, size = Size(size.width, activeBlurHeight))
                }
        ) {
            androidx.compose.runtime.CompositionLocalProvider(
                com.lntano.coredeck.ui.glass.LocalInsideBackdropSource provides true
            ) {
                content(topContentPadding)
            }
        }

        // 悬浮透明顶栏（与滚动内容严格为同级兄弟，statusBarsPadding 仅由顶栏内部控件承担）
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

private fun DrawScope.recordBlurBand(
    stripLayer: GraphicsLayer,
    blurLayer: GraphicsLayer,
    maskLayer: GraphicsLayer,
    effect: androidx.compose.ui.graphics.RenderEffect,
    maskBrush: Brush,
    captureSize: IntSize,
    maskSize: IntSize
) {
    blurLayer.clip = true
    blurLayer.renderEffect = effect
    blurLayer.record(size = captureSize) {
        drawLayer(stripLayer)
    }

    val maskDrawSize = Size(maskSize.width.toFloat(), maskSize.height.toFloat())
    maskLayer.compositingStrategy = CompositingStrategy.Offscreen
    maskLayer.record(size = maskSize) {
        drawLayer(blurLayer)
        drawRect(
            brush = maskBrush,
            size = maskDrawSize,
            blendMode = BlendMode.DstIn
        )
    }
}

private fun buildMaskBrush(band: BlurBand, blurHeightPx: Float, halfMaskHeightPx: Float): Brush {
    val solidStop = (band.solidEndPx / blurHeightPx).coerceIn(0f, 0.98f)
    val fadeStop = (band.fadeEndPx / blurHeightPx).coerceIn(solidStop + 0.01f, 1f)
    return Brush.verticalGradient(
        0.0f to Color.Black,
        solidStop to Color.Black,
        fadeStop to Color.Transparent,
        startY = 0f,
        endY = halfMaskHeightPx
    )
}

private fun buildTintBrush(
    surfaceColor: Color,
    statusBarPx: Float,
    baseBarPx: Float,
    blurHeightPx: Float,
    softFallback: Boolean,
    isIos: Boolean = false
): Brush {
    val safeHeight = blurHeightPx.coerceAtLeast(1f)
    val statusStop = (statusBarPx / safeHeight).coerceIn(0.05f, 0.65f)
    val barBottomStop = (baseBarPx / safeHeight).coerceIn(statusStop + 0.05f, 0.96f)
    return if (softFallback) {
        Brush.verticalGradient(
            0.0f to surfaceColor.copy(alpha = if (isIos) 0.90f else 0.94f),
            statusStop to surfaceColor.copy(alpha = if (isIos) 0.82f else 0.88f),
            barBottomStop to surfaceColor.copy(alpha = if (isIos) 0.36f else 0.42f),
            1.0f to Color.Transparent,
            startY = 0f,
            endY = safeHeight
        )
    } else {
        Brush.verticalGradient(
            0.0f to surfaceColor.copy(alpha = if (isIos) 0.56f else 0.68f),
            statusStop to surfaceColor.copy(alpha = if (isIos) 0.44f else 0.54f),
            barBottomStop to surfaceColor.copy(alpha = if (isIos) 0.14f else 0.20f),
            1.0f to Color.Transparent,
            startY = 0f,
            endY = safeHeight
        )
    }
}
