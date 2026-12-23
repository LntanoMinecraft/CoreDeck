package com.lntano.coredeck.ui.components

import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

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

    fun compute(
        progress: Float,
        commitProgress: Float,
        swipeEdge: Int,
        widthPx: Float,
        maxDragOffsetPx: Float
    ): BackLayerTransform {
        val eased = easeOutProgress(progress)
        val c = commitProgress.coerceIn(0f, 1f)
        val combined = (eased + (1f - eased) * c).coerceIn(0f, 1f)
        val direction = if (swipeEdge == EDGE_RIGHT) -1f else 1f

        val frontScale = 1f - 0.14f * combined
        val frontTranslationX = (maxDragOffsetPx * eased + widthPx * 0.18f * c) * direction
        val frontCornerDp = 28f * combined
        val frontAlpha = 1f - c
        val backScale = 0.94f + 0.06f * combined
        val scrimAlpha = 0.38f * (1f - combined)
        val frontLiftAlpha = 0.06f * combined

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
 * 系统级双层预测性返回容器（对齐 Android 系统设置页手感，零松手闪屏）：
 * - PredictiveBackHandler 的 enabled 仅依赖栈深，禁止在提交阶段置 false 导致自身被取消闪回；
 * - 取消手势仅在未提交态且捕获 CancellationException 时在外部 scope 弹簧复位；
 * - 松手确认或点击顶栏返回时平滑补完 140ms 退场，完成后在同一 Snapshot 中原子出栈并清零状态。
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

    var gestureProgress by remember { mutableFloatStateOf(0f) }
    var commitProgress by remember { mutableFloatStateOf(0f) }
    var enterProgress by remember { mutableFloatStateOf(1f) }
    var swipeEdge by remember { mutableIntStateOf(PredictiveBackMath.EDGE_LEFT) }
    var isCommitting by remember { mutableStateOf(false) }
    var containerWidthPx by remember { mutableFloatStateOf(1080f) }
    var lastStackSize by remember { mutableIntStateOf(backStack.size) }
    var handledPopSignal by remember { mutableIntStateOf(popSignal) }
    var animJob by remember { mutableStateOf<Job?>(null) }

    fun commitAndPop() {
        if (isCommitting || backStack.size <= 1) return
        animJob?.cancel()
        isCommitting = true
        animJob = scope.launch {
            val startCommit = commitProgress
            animate(
                initialValue = startCommit,
                targetValue = 1f,
                animationSpec = tween(durationMillis = 140, easing = FastOutSlowInEasing)
            ) { value, _ ->
                commitProgress = value
            }
            // 在同一事务快照内原子性出栈并清零手势状态，杜绝松手闪回满屏
            Snapshot.withMutableSnapshot {
                onPopComplete()
                gestureProgress = 0f
                commitProgress = 0f
                enterProgress = 1f
                isCommitting = false
            }
        }
    }

    // 推入新页面时的平滑进场动效
    LaunchedEffect(backStack.size) {
        if (backStack.size > lastStackSize) {
            animJob?.cancel()
            Snapshot.withMutableSnapshot {
                gestureProgress = 0f
                commitProgress = 0f
                isCommitting = false
                enterProgress = 0f
            }
            animate(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)
            ) { value, _ ->
                enterProgress = value
            }
        }
        lastStackSize = backStack.size
    }

    // 响应顶栏返回按钮的平滑退场出栈
    LaunchedEffect(popSignal) {
        if (popSignal != handledPopSignal) {
            handledPopSignal = popSignal
            swipeEdge = PredictiveBackMath.EDGE_LEFT
            commitAndPop()
        }
    }

    val canPop = backStack.size > 1
    // 严禁把 !isCommitting 写入 enabled，防止松手提交时立即取消本回调并触发异常复位
    PredictiveBackHandler(enabled = canPop) { events ->
        animJob?.cancel()
        try {
            events.collect { event: BackEventCompat ->
                if (!isCommitting) {
                    swipeEdge = if (event.swipeEdge == BackEventCompat.EDGE_RIGHT) {
                        PredictiveBackMath.EDGE_RIGHT
                    } else {
                        PredictiveBackMath.EDGE_LEFT
                    }
                    gestureProgress = event.progress
                }
            }
            // 正常结束：直接从当前进度补完退场动画，绝不先归零
            commitAndPop()
        } catch (_: CancellationException) {
            if (!isCommitting) {
                val startGesture = gestureProgress
                animJob = scope.launch {
                    animate(
                        initialValue = startGesture,
                        targetValue = 0f,
                        animationSpec = spring(dampingRatio = 0.72f, stiffness = 420f)
                    ) { value, _ ->
                        gestureProgress = value
                    }
                }
            }
        }
    }

    val topRoute = backStack.last()
    val underRoute = if (backStack.size >= 2) backStack[backStack.lastIndex - 1] else null
    val showDualLayer = gestureProgress > 0.001f ||
        commitProgress > 0.001f ||
        enterProgress < 0.999f ||
        isCommitting

    val transform = PredictiveBackMath.compute(
        progress = gestureProgress,
        commitProgress = commitProgress,
        swipeEdge = swipeEdge,
        widthPx = containerWidthPx,
        maxDragOffsetPx = maxDragOffsetPx
    )
    val isGestureVisual = canPop && (gestureProgress > 0.001f || commitProgress > 0.001f || isCommitting)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .onSizeChanged { containerWidthPx = it.width.toFloat().coerceAtLeast(1f) }
    ) {
        if (showDualLayer && underRoute != null) {
            val backScale = if (enterProgress < 0.999f) {
                1f - 0.04f * enterProgress
            } else {
                transform.backScale
            }
            val scrimAlpha = if (enterProgress < 0.999f) {
                0.24f * enterProgress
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
                stateHolder.SaveableStateProvider(underRoute.toString()) {
                    content(underRoute)
                }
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
                    if (enterProgress < 0.999f) {
                        translationX = containerWidthPx * 0.14f * (1f - enterProgress)
                        alpha = 0.2f + 0.8f * enterProgress
                        scaleX = 0.96f + 0.04f * enterProgress
                        scaleY = 0.96f + 0.04f * enterProgress
                    } else if (isGestureVisual) {
                        val combined = (1f - transform.frontScale) / 0.14f
                        scaleX = transform.frontScale
                        scaleY = transform.frontScale
                        translationX = transform.frontTranslationX
                        alpha = transform.frontAlpha
                        shape = RoundedCornerShape(transform.frontCornerDp.dp)
                        clip = transform.frontCornerDp > 0.2f
                        shadowElevation = (18.dp * combined.coerceIn(0f, 1f)).toPx()
                    }
                }
                .background(MaterialTheme.colorScheme.background)
        ) {
            stateHolder.SaveableStateProvider(topRoute.toString()) {
                content(topRoute)
            }
            if (isGestureVisual && transform.frontLiftAlpha > 0.001f) {
                // 仅作前景卡片在暗色模式下的微提亮轮廓分离，无 1dp 描边
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = transform.frontLiftAlpha))
                )
            }
        }
    }
}
