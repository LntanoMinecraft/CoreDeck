package com.lntano.coredeck.ui.components

import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** 双层预测性返回几何变换结果 */
data class BackLayerTransform(
    val frontScale: Float,
    val frontTranslationX: Float,
    val frontCornerDp: Float,
    val frontAlpha: Float,
    val backScale: Float,
    val scrimAlpha: Float
)

/**
 * 预测性返回纯函数变换模型（便于 JVM 单元测试）。
 * swipeEdge: 0 = EDGE_LEFT（向左往右滑）, 1 = EDGE_RIGHT（从右往左滑）
 */
object PredictiveBackMath {
    const val EDGE_LEFT = 0
    const val EDGE_RIGHT = 1

    fun compute(
        progress: Float,
        commitProgress: Float,
        swipeEdge: Int,
        widthPx: Float
    ): BackLayerTransform {
        val p = progress.coerceIn(0f, 1f)
        val c = commitProgress.coerceIn(0f, 1f)
        val combined = (p + (1f - p) * c).coerceIn(0f, 1f)
        val direction = if (swipeEdge == EDGE_RIGHT) -1f else 1f

        val frontScale = 1f - 0.10f * combined
        val frontTranslationX = widthPx * (0.08f * p + 0.22f * c) * direction
        val frontCornerDp = 28f * combined
        val frontAlpha = 1f - c
        val backScale = 0.95f + 0.05f * combined
        val scrimAlpha = 0.24f * (1f - combined)

        return BackLayerTransform(
            frontScale = frontScale,
            frontTranslationX = frontTranslationX,
            frontCornerDp = frontCornerDp,
            frontAlpha = frontAlpha,
            backScale = backScale,
            scrimAlpha = scrimAlpha
        )
    }
}

/**
 * 系统级双层预测性返回容器：
 * - 侧滑期间同时渲染底层前页与前景当前页；
 * - 前景实时缩放至 ~0.90f、动态圆角 0dp -> 28dp 并随 swipeEdge 位移；
 * - 底层前页从 ~0.95f 放大至 1.0f，暗色遮罩同步消散；
 * - 取消手势弹簧复位，松手确认平滑退场并出栈。
 */
@Composable
fun <T> PredictiveBackContainer(
    backStack: List<T>,
    popSignal: Int,
    onPopComplete: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (route: T) -> Unit
) {
    val scope = rememberCoroutineScope()
    val gestureProgress = remember { Animatable(0f) }
    val commitProgress = remember { Animatable(0f) }
    val enterProgress = remember { Animatable(1f) }

    var swipeEdge by remember { mutableIntStateOf(PredictiveBackMath.EDGE_LEFT) }
    var isTransitioningOut by remember { mutableStateOf(false) }
    var containerWidthPx by remember { mutableStateOf(1080f) }
    var lastStackSize by remember { mutableIntStateOf(backStack.size) }
    var handledPopSignal by remember { mutableIntStateOf(popSignal) }

    fun finishPopOut() {
        if (isTransitioningOut || backStack.size <= 1) return
        scope.launch {
            isTransitioningOut = true
            commitProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)
            )
            onPopComplete()
            gestureProgress.snapTo(0f)
            commitProgress.snapTo(0f)
            isTransitioningOut = false
        }
    }

    // 推入新页面时的平滑进场动效
    LaunchedEffect(backStack.size) {
        if (backStack.size > lastStackSize) {
            gestureProgress.snapTo(0f)
            commitProgress.snapTo(0f)
            enterProgress.snapTo(0f)
            enterProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)
            )
        }
        lastStackSize = backStack.size
    }

    // 响应顶栏返回按钮的平滑退场出栈
    LaunchedEffect(popSignal) {
        if (popSignal != handledPopSignal) {
            handledPopSignal = popSignal
            swipeEdge = PredictiveBackMath.EDGE_LEFT
            finishPopOut()
        }
    }

    val canPop = backStack.size > 1
    PredictiveBackHandler(enabled = canPop && !isTransitioningOut) { events ->
        try {
            events.collect { event: BackEventCompat ->
                swipeEdge = if (event.swipeEdge == BackEventCompat.EDGE_RIGHT) {
                    PredictiveBackMath.EDGE_RIGHT
                } else {
                    PredictiveBackMath.EDGE_LEFT
                }
                gestureProgress.snapTo(event.progress)
            }
            // 手势松手确认：同步退场并出栈
            isTransitioningOut = true
            commitProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing)
            )
            onPopComplete()
            gestureProgress.snapTo(0f)
            commitProgress.snapTo(0f)
            isTransitioningOut = false
        } catch (_: CancellationException) {
            // 取消手势：弹簧复位
            coroutineScope {
                launch {
                    gestureProgress.animateTo(
                        targetValue = 0f,
                        animationSpec = spring(dampingRatio = 0.72f, stiffness = 420f)
                    )
                }
                launch {
                    commitProgress.snapTo(0f)
                }
            }
        }
    }

    val topRoute = backStack.last()
    val underRoute = if (backStack.size >= 2) backStack[backStack.lastIndex - 1] else null
    val enterT = enterProgress.value
    val showDualLayer = gestureProgress.value > 0.001f ||
        commitProgress.value > 0.001f ||
        enterT < 0.999f ||
        isTransitioningOut

    val transform = PredictiveBackMath.compute(
        progress = gestureProgress.value,
        commitProgress = commitProgress.value,
        swipeEdge = swipeEdge,
        widthPx = containerWidthPx
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .onSizeChanged { containerWidthPx = it.width.toFloat().coerceAtLeast(1f) }
    ) {
        if (showDualLayer && underRoute != null) {
            val backScale = if (enterT < 0.999f) {
                1f - 0.04f * enterT
            } else {
                transform.backScale
            }
            val scrimAlpha = if (enterT < 0.999f) {
                0.18f * enterT
            } else {
                transform.scrimAlpha
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = backScale
                        scaleY = backScale
                    }
            ) {
                content(underRoute)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = scrimAlpha))
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    if (enterT < 0.999f) {
                        translationX = containerWidthPx * 0.14f * (1f - enterT)
                        alpha = 0.2f + 0.8f * enterT
                        scaleX = 0.96f + 0.04f * enterT
                        scaleY = 0.96f + 0.04f * enterT
                    } else if (canPop) {
                        scaleX = transform.frontScale
                        scaleY = transform.frontScale
                        translationX = transform.frontTranslationX
                        alpha = transform.frontAlpha
                        shape = RoundedCornerShape(transform.frontCornerDp.dp)
                        clip = transform.frontCornerDp > 0.2f
                        shadowElevation = if (transform.frontCornerDp > 0.5f) 10.dp.toPx() else 0f
                    }
                }
                .background(MaterialTheme.colorScheme.background)
        ) {
            content(topRoute)
        }
    }
}
