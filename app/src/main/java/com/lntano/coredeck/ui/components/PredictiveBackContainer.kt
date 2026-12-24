package com.lntano.coredeck.ui.components

import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** 供子页面模糊管线读取：返回/进场动画进行期间暂停逐帧模糊重算 */
val LocalBackTransitionActive = compositionLocalOf { false }

/** 双层预测性返回几何变换结果 */
data class BackLayerTransform(
    val frontScale: Float,
    val frontTranslationX: Float,
    val frontCornerDp: Float,
    val frontAlpha: Float,
    val backScale: Float,
    val scrimAlpha: Float,
    val frontLiftAlpha: Float
)

/**
 * 预测性返回纯函数变换模型（便于 JVM 单元测试）。
 * swipeEdge: 0 = EDGE_LEFT（从左向右滑）, 1 = EDGE_RIGHT（从右向左滑）
 */
object PredictiveBackMath {
    const val EDGE_LEFT = 0
    const val EDGE_RIGHT = 1

    fun easeOutProgress(progress: Float): Float {
        val p = progress.coerceIn(0f, 1f)
        return 1f - (1f - p) * (1f - p)
    }

    /**
     * 基于单一 progress (0f..1f) 计算前景与底层变换：
     * - 拖动阶段（isCommitting = false）：前景保持 alpha=1f，缩放至 0.86f、位移至 maxDragOffsetPx、圆角 0->28dp；
     * - 提交退场阶段（isCommitting = true）：前景保持同向缩放/圆角/位移绝不回弹，并平滑淡出至 alpha=0f；
     *   底层同步放大至 1.0f，暗色遮罩消散至 0f。
     */
    fun compute(
        progress: Float,
        isCommitting: Boolean,
        commitStartProgress: Float,
        swipeEdge: Int,
        widthPx: Float,
        maxDragOffsetPx: Float
    ): BackLayerTransform {
        val p = progress.coerceIn(0f, 1f)
        val eased = easeOutProgress(p)
        val safeStart = commitStartProgress.coerceIn(0f, 0.99f)
        val commitFraction = if (!isCommitting) {
            0f
        } else {
            ((p - safeStart) / (1f - safeStart).coerceAtLeast(0.01f)).coerceIn(0f, 1f)
        }
        val direction = if (swipeEdge == EDGE_RIGHT) -1f else 1f

        val frontScale = 1f - 0.14f * eased
        val frontTranslationX = (maxDragOffsetPx * eased + widthPx * 0.14f * commitFraction) * direction
        val frontCornerDp = 28f * eased
        val frontAlpha = 1f - commitFraction
        val backScale = 0.94f + 0.06f * eased
        val scrimAlpha = 0.38f * (1f - eased)
        val frontLiftAlpha = 0.06f * eased

        return BackLayerTransform(
            frontScale = frontScale,
            frontTranslationX = frontTranslationX,
            frontCornerDp = frontCornerDp,
            frontAlpha = frontAlpha,
            backScale = backScale,
            scrimAlpha = scrimAlpha,
            frontLiftAlpha = frontLiftAlpha
        )
    }
}

/**
 * 确定性双层预测性返回容器（零闪屏）：
 * - 单一 Box + 稳定 key(route) 渲染底层与前景两层，禁用 AnimatedContent / Crossfade / NavHost 淡入淡出；
 * - 统一使用单一 Animatable(0f) 驱动 backProgress；
 * - 严格锁定「先保持缩放/位移/圆角淡出至 alpha=0f，底层达 scale=1f、scrim=0f -> 再在同一 Snapshot 原子出栈」。
 */
@Composable
fun <T : Any> PredictiveBackContainer(
    backStack: List<T>,
    popSignal: Int,
    onPopComplete: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (route: T) -> Unit
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val maxDragOffsetPx = with(density) { 32.dp.toPx() }
    val stateHolder = rememberSaveableStateHolder()

    val backProgress = remember { Animatable(0f) }
    val enterProgress = remember { Animatable(1f) }
    var swipeEdge by remember { mutableIntStateOf(PredictiveBackMath.EDGE_LEFT) }
    var isCommitting by remember { mutableStateOf(false) }
    var commitStartProgress by remember { mutableFloatStateOf(0f) }
    var activeGestureRoute by remember { mutableStateOf<T?>(null) }
    var containerWidthPx by remember { mutableFloatStateOf(1080f) }
    var lastStackSize by remember { mutableIntStateOf(backStack.size) }
    var handledPopSignal by remember { mutableIntStateOf(popSignal) }
    var animJob by remember { mutableStateOf<Job?>(null) }

    fun commitBack() {
        if (isCommitting || backStack.size <= 1) return
        animJob?.cancel()
        val startVal = backProgress.value.coerceIn(0f, 0.99f)
        val targetRoute = backStack.last()
        Snapshot.withMutableSnapshot {
            activeGestureRoute = targetRoute
            commitStartProgress = startVal
            isCommitting = true
        }
        animJob = scope.launch {
            backProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 150, easing = FastOutLinearInEasing)
            )
            // 前景已淡出至 alpha=0f、底层已完整到位 scale=1f/scrim=0f 后，原子出栈并解除活动态
            Snapshot.withMutableSnapshot {
                onPopComplete()
                isCommitting = false
                commitStartProgress = 0f
                activeGestureRoute = null
            }
            backProgress.snapTo(0f)
        }
    }

    // 推入新页面时的平滑进场动效
    LaunchedEffect(backStack.size) {
        if (backStack.size > lastStackSize) {
            animJob?.cancel()
            Snapshot.withMutableSnapshot {
                isCommitting = false
                commitStartProgress = 0f
                activeGestureRoute = null
            }
            backProgress.snapTo(0f)
            enterProgress.snapTo(0f)
            enterProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)
            )
        }
        lastStackSize = backStack.size
    }

    // 点击 TopAppBar 返回箭头直接复用同一套无闪屏退场逻辑
    LaunchedEffect(popSignal) {
        if (popSignal != handledPopSignal) {
            handledPopSignal = popSignal
            swipeEdge = PredictiveBackMath.EDGE_LEFT
            commitBack()
        }
    }

    val canPop = backStack.size > 1
    // 严禁将 !isCommitting 写入 enabled，避免松手瞬间回调被自身取消并触发异常复位
    PredictiveBackHandler(enabled = canPop) { events ->
        animJob?.cancel()
        try {
            events.collect { event: BackEventCompat ->
                if (!isCommitting) {
                    activeGestureRoute = backStack.last()
                    swipeEdge = if (event.swipeEdge == BackEventCompat.EDGE_RIGHT) {
                        PredictiveBackMath.EDGE_RIGHT
                    } else {
                        PredictiveBackMath.EDGE_LEFT
                    }
                    backProgress.snapTo(event.progress.coerceIn(0f, 1f))
                }
            }
            // collect 正常结束（松手确认）：严禁先重置进度或先修改 backStack
            commitBack()
        } catch (_: CancellationException) {
            // 仅在用户取消手势且未进入提交态时弹簧复位
            if (!isCommitting) {
                animJob = scope.launch {
                    backProgress.animateTo(
                        targetValue = 0f,
                        animationSpec = spring(dampingRatio = 0.72f, stiffness = 420f)
                    )
                    if (!isCommitting) {
                        activeGestureRoute = null
                    }
                }
            }
        }
    }

    val isBackTransitionActive by remember {
        derivedStateOf {
            activeGestureRoute != null ||
                isCommitting ||
                backProgress.value > 0.001f ||
                enterProgress.value < 0.999f
        }
    }

    val topRoute = backStack.last()
    val underRoute = if (backStack.size >= 2) backStack[backStack.lastIndex - 1] else null
    val isEntering = enterProgress.value < 0.999f
    val showDualLayer = underRoute != null && (
        isEntering ||
            (activeGestureRoute != null && (backProgress.value > 0.001f || isCommitting))
        )
    val visibleRoutes = if (showDualLayer) listOf(underRoute, topRoute) else listOf(topRoute)

    CompositionLocalProvider(LocalBackTransitionActive provides isBackTransitionActive) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .onSizeChanged { containerWidthPx = it.width.toFloat().coerceAtLeast(1f) }
        ) {
            visibleRoutes.forEach { route ->
                key(route) {
                    val isUnderLayer = showDualLayer && route != topRoute
                    val isAnimatingFront = route == activeGestureRoute && (
                        isCommitting || backProgress.value > 0.001f
                        )
                    val isEnteringTop = isEntering && route == topRoute

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                // 动画期间按需开启离屏硬件层缓存，静止时恢复 Auto 零额外显存
                                compositingStrategy = if (isBackTransitionActive) {
                                    CompositingStrategy.Offscreen
                                } else {
                                    CompositingStrategy.Auto
                                }

                                if (isUnderLayer) {
                                    val backScale = if (isEntering) {
                                        1f - 0.04f * enterProgress.value
                                    } else {
                                        val t = PredictiveBackMath.compute(
                                            progress = backProgress.value,
                                            isCommitting = isCommitting,
                                            commitStartProgress = commitStartProgress,
                                            swipeEdge = swipeEdge,
                                            widthPx = containerWidthPx,
                                            maxDragOffsetPx = maxDragOffsetPx
                                        )
                                        t.backScale
                                    }
                                    scaleX = backScale
                                    scaleY = backScale
                                } else if (isEnteringTop) {
                                    val e = enterProgress.value
                                    translationX = containerWidthPx * 0.14f * (1f - e)
                                    alpha = 0.2f + 0.8f * e
                                    scaleX = 0.96f + 0.04f * e
                                    scaleY = 0.96f + 0.04f * e
                                } else if (isAnimatingFront) {
                                    val t = PredictiveBackMath.compute(
                                        progress = backProgress.value,
                                        isCommitting = isCommitting,
                                        commitStartProgress = commitStartProgress,
                                        swipeEdge = swipeEdge,
                                        widthPx = containerWidthPx,
                                        maxDragOffsetPx = maxDragOffsetPx
                                    )
                                    val depthFraction = ((1f - t.frontScale) / 0.14f).coerceIn(0f, 1f)
                                    scaleX = t.frontScale
                                    scaleY = t.frontScale
                                    translationX = t.frontTranslationX
                                    alpha = t.frontAlpha
                                    shape = RoundedCornerShape(t.frontCornerDp.dp)
                                    clip = t.frontCornerDp > 0.2f
                                    shadowElevation = (18.dp * depthFraction).toPx()
                                }
                            }
                            .background(MaterialTheme.colorScheme.background)
                    ) {
                        stateHolder.SaveableStateProvider(route.toString()) {
                            content(route)
                        }

                        if (isUnderLayer) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer {
                                        alpha = if (isEntering) {
                                            0.24f * enterProgress.value
                                        } else {
                                            val t = PredictiveBackMath.compute(
                                                progress = backProgress.value,
                                                isCommitting = isCommitting,
                                                commitStartProgress = commitStartProgress,
                                                swipeEdge = swipeEdge,
                                                widthPx = containerWidthPx,
                                                maxDragOffsetPx = maxDragOffsetPx
                                            )
                                            t.scrimAlpha
                                        }
                                    }
                                    .background(Color.Black)
                            )
                        }

                        if (isAnimatingFront) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer {
                                        val t = PredictiveBackMath.compute(
                                            progress = backProgress.value,
                                            isCommitting = isCommitting,
                                            commitStartProgress = commitStartProgress,
                                            swipeEdge = swipeEdge,
                                            widthPx = containerWidthPx,
                                            maxDragOffsetPx = maxDragOffsetPx
                                        )
                                        alpha = t.frontLiftAlpha
                                    }
                                    .background(MaterialTheme.colorScheme.onSurface)
                            )
                        }
                    }
                }
            }
        }
    }
}
