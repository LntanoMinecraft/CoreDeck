package com.lntano.coredeck.ui.components

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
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
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp

/**
 * 渐进式模糊衰减曲线纯函数（顶部 1f，底部平滑归零至 0f）。
 */
object ProgressiveBlurMath {
    fun intensity(yPx: Float, heightPx: Float): Float {
        if (heightPx <= 0f) return 0f
        val t = (1f - yPx / heightPx).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}

private const val PROGRESSIVE_BLUR_AGSL = """
uniform shader inputShader;
uniform float2 uDir;
uniform float uBlurHeight;
uniform float uMaxRadius;

half4 main(float2 fragCoord) {
    float t = clamp(1.0 - fragCoord.y / max(uBlurHeight, 1.0), 0.0, 1.0);
    float w = t * t * (3.0 - 2.0 * t);
    float radius = uMaxRadius * w;
    if (radius < 0.45) {
        return inputShader.eval(fragCoord);
    }
    float step = radius / 3.0;
    half4 sum = inputShader.eval(fragCoord) * 0.16;
    sum += inputShader.eval(fragCoord + uDir * (step * 1.0)) * 0.14;
    sum += inputShader.eval(fragCoord - uDir * (step * 1.0)) * 0.14;
    sum += inputShader.eval(fragCoord + uDir * (step * 2.0)) * 0.11;
    sum += inputShader.eval(fragCoord - uDir * (step * 2.0)) * 0.11;
    sum += inputShader.eval(fragCoord + uDir * (step * 3.0)) * 0.08;
    sum += inputShader.eval(fragCoord - uDir * (step * 3.0)) * 0.08;
    sum += inputShader.eval(fragCoord + uDir * (step * 4.0)) * 0.05;
    sum += inputShader.eval(fragCoord - uDir * (step * 4.0)) * 0.05;
    sum += inputShader.eval(fragCoord + uDir * (step * 5.0)) * 0.04;
    sum += inputShader.eval(fragCoord - uDir * (step * 5.0)) * 0.04;
    return sum;
}
"""

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class AgslProgressiveBlurHolder {
    private var lastHeight = -1f
    private var lastRadius = -1f
    private var cached: androidx.compose.ui.graphics.RenderEffect? = null

    fun obtain(blurHeightPx: Float, maxRadiusPx: Float): androidx.compose.ui.graphics.RenderEffect? {
        if (blurHeightPx == lastHeight && maxRadiusPx == lastRadius && cached != null) {
            return cached
        }
        val built = runCatching {
            val hShader = RuntimeShader(PROGRESSIVE_BLUR_AGSL).apply {
                setFloatUniform("uDir", 1f, 0f)
                setFloatUniform("uBlurHeight", blurHeightPx)
                setFloatUniform("uMaxRadius", maxRadiusPx)
            }
            val vShader = RuntimeShader(PROGRESSIVE_BLUR_AGSL).apply {
                setFloatUniform("uDir", 0f, 1f)
                setFloatUniform("uBlurHeight", blurHeightPx)
                setFloatUniform("uMaxRadius", maxRadiusPx)
            }
            val hEffect = RenderEffect.createRuntimeShaderEffect(hShader, "inputShader")
            val vEffect = RenderEffect.createRuntimeShaderEffect(vShader, "inputShader")
            RenderEffect.createChainEffect(vEffect, hEffect).asComposeRenderEffect()
        }.getOrNull()
        lastHeight = blurHeightPx
        lastRadius = maxRadiusPx
        cached = built
        return built
    }
}

/**
 * 顶部渐进式毛玻璃布局容器（零外部依赖）：
 * - 可滚动列表铺满全屏，穿透状态栏与顶栏下方；
 * - API 33+：AGSL RuntimeShader 双通道真渐进模糊（上强下弱归零）；
 * - API 31–32：RenderEffect 模糊配合垂直渐变 DstIn 蒙版实现渐进消散；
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
    val defaultTopBarHeight = statusBarTop + 64.dp

    var measuredBarPx by remember { mutableIntStateOf(0) }
    val topContentPadding = if (measuredBarPx > 0) {
        with(density) { measuredBarPx.toDp() }
    } else {
        defaultTopBarHeight
    }

    val blurExtendPx = with(density) { 18.dp.toPx() }
    val maxBlurRadiusPx = with(density) { 14.dp.toPx() }

    val contentLayer = rememberGraphicsLayer()
    val blurLayer = rememberGraphicsLayer()
    val maskLayer = rememberGraphicsLayer().apply {
        compositingStrategy = CompositingStrategy.Offscreen
    }
    val agslHolder = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) AgslProgressiveBlurHolder() else null
    }

    Box(modifier = modifier.fillMaxSize()) {
        // 底层滚动内容与顶部同帧渐进式模糊层
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawWithContent {
                    contentLayer.record {
                        this@drawWithContent.drawContent()
                    }
                    drawLayer(contentLayer)

                    val baseBarPx = if (measuredBarPx > 0) {
                        measuredBarPx.toFloat()
                    } else {
                        with(density) { defaultTopBarHeight.toPx() }
                    }
                    val blurHeightPx = (baseBarPx + blurExtendPx).coerceAtMost(size.height)
                    if (size.width > 1f && blurHeightPx > 1f) {
                        val regionSize = IntSize(size.width.toInt(), blurHeightPx.toInt())
                        when {
                            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
                                val effect = agslHolder?.obtain(blurHeightPx, maxBlurRadiusPx)
                                if (effect != null) {
                                    blurLayer.renderEffect = effect
                                    blurLayer.record(size = regionSize) {
                                        drawLayer(contentLayer)
                                    }
                                    clipRect(
                                        left = 0f,
                                        top = 0f,
                                        right = size.width,
                                        bottom = blurHeightPx
                                    ) {
                                        drawLayer(blurLayer)
                                    }
                                }
                                drawTopTintGradient(surfaceColor, blurHeightPx, softFallback = false)
                            }

                            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                                blurLayer.renderEffect = RenderEffect.createBlurEffect(
                                    maxBlurRadiusPx,
                                    maxBlurRadiusPx,
                                    Shader.TileMode.CLAMP
                                ).asComposeRenderEffect()
                                blurLayer.record(size = regionSize) {
                                    drawLayer(contentLayer)
                                }
                                maskLayer.record(size = regionSize) {
                                    drawLayer(blurLayer)
                                    drawRect(
                                        brush = Brush.verticalGradient(
                                            0.0f to Color.Black,
                                            0.62f to Color.Black,
                                            0.88f to Color.Black.copy(alpha = 0.35f),
                                            1.0f to Color.Transparent,
                                            startY = 0f,
                                            endY = blurHeightPx
                                        ),
                                        size = Size(size.width, blurHeightPx),
                                        blendMode = BlendMode.DstIn
                                    )
                                }
                                drawLayer(maskLayer)
                                drawTopTintGradient(surfaceColor, blurHeightPx, softFallback = false)
                            }

                            else -> {
                                drawTopTintGradient(surfaceColor, blurHeightPx, softFallback = true)
                            }
                        }
                    }
                }
        ) {
            content(topContentPadding)
        }

        // 悬浮透明顶栏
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

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawTopTintGradient(
    surfaceColor: Color,
    blurHeightPx: Float,
    softFallback: Boolean
) {
    val brush = if (softFallback) {
        Brush.verticalGradient(
            0.0f to surfaceColor.copy(alpha = 0.94f),
            0.55f to surfaceColor.copy(alpha = 0.80f),
            0.84f to surfaceColor.copy(alpha = 0.36f),
            1.0f to Color.Transparent,
            startY = 0f,
            endY = blurHeightPx
        )
    } else {
        Brush.verticalGradient(
            0.0f to surfaceColor.copy(alpha = 0.62f),
            0.58f to surfaceColor.copy(alpha = 0.42f),
            0.86f to surfaceColor.copy(alpha = 0.14f),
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
