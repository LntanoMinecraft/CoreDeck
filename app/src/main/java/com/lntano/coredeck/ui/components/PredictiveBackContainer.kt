package com.lntano.coredeck.ui.components

import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** 供子页面模糊管线读取：返回/进场转场期间暂停逐帧模糊重算 */
val LocalBackTransitionActive = compositionLocalOf { false }

/** 预分配 0.0dp..28.0dp（步长 0.5dp）圆角表，保证 120Hz graphicsLayer 零对象分配 */
private val RoundedCornerTable = Array(57) { idx ->
    RoundedCornerShape((idx * 0.5f).dp)
}

/** 二级页导航栈控制器：在点击事件当帧同步写入转场作用域与栈状态，消除 LaunchedEffect 首帧延迟 */
@Stable
class DeckBackController<T : Any>(initialRoute: T) {
    val backStack: SnapshotStateList<T> = mutableStateListOf(initialRoute)

    internal var pushAction: ((T) -> Unit)? = null
    internal var popAction: (() -> Unit)? = null

    fun push(route: T) {
        val handler = pushAction
        if (handler != null) {
            handler(route)
        } else if (backStack.lastOrNull() != route) {
            backStack.add(route)
        }
    }

    fun pop() {
        val handler = popAction
        if (handler != null) {
            handler()
        } else if (backStack.size > 1) {
            backStack.removeAt(backStack.lastIndex)
        }
    }
}

@Composable
fun <T : Any> rememberDeckBackController(initialRoute: T): DeckBackController<T> {
    return remember { DeckBackController(initialRoute) }
}

/** 双层预测性返回几何变换结果 */
data class BackLayerTransform(
    val frontScale: Float,
    val frontTranslationX: Float,
    val frontCornerDp: Float,
    val frontAlpha: Float,
    val backScale: Float,
    val scrimAlpha: Float,
    val frontLiftAlpha: Float,
    val depthFraction: Float
)

/** 正向进入二级页双层实色滑入几何变换结果 */
data class EnterLayerTransform(
    val frontTranslationX: Float,
    val frontAlpha: Float,
    val backTranslationX: Float,
    val scrimAlpha: Float,
    val shadowFraction: Float
)

/**
 * 预测性返回与二级页进场纯函数变换模型（便于 JVM 单元测试）。
 * swipeEdge: 0 = EDGE_LEFT（左边缘右滑 -> +screenWidth）, 1 = EDGE_RIGHT（右边缘左滑 -> -screenWidth）
 */
object PredictiveBackMath {
    const val EDGE_LEFT = 0
    const val EDGE_RIGHT = 1

    fun easeOutProgress(progress: Float): Float {
        val p = progress.coerceIn(0f, 1f)
        return 1f - (1f - p) * (1f - p)
    }

    /**
     * 预测性返回双阶段计算（对齐 Android 系统设置页实色滑出，禁用中央半透明叠页）：
     * - 拖动中（isCommitting = false）：前景保持 alpha = 1f 完全不透明，缩放至 0.88f，圆角 0->28dp，
     *   横向跟手偏移 maxDragOffsetPx；底层前页从 0.94f 放大至 1.0f，暗色遮罩从 0.35f 消散至 0f。
     * - 松手退场（isCommitting = true，commitProgress 0f->1f）：前景从当前拖动位置沿手势方向整卡快速滑出至
     *   ±widthPx 屏幕边缘，前 85% 行程保持 alpha = 1f 实色不透明，仅在最后 15% 边缘出屏段轻淡出；
     *   底层同步补完放大至 1.0f，遮罩消散至 0f。
     */
    fun compute(
        dragProgress: Float,
        commitProgress: Float,
        isCommitting: Boolean,
        swipeEdge: Int,
        widthPx: Float,
        maxDragOffsetPx: Float
    ): BackLayerTransform {
        val p = dragProgress.coerceIn(0f, 1f)
        val eased = easeOutProgress(p)
        val c = if (isCommitting) commitProgress.coerceIn(0f, 1f) else 0f
        val safeWidth = widthPx.coerceAtLeast(1f)
        val direction = if (swipeEdge == EDGE_RIGHT) -1f else 1f

        val dragScale = 1f - 0.12f * eased
        val dragOffset = maxDragOffsetPx * eased
        val dragCorner = 28f * eased
        val dragBackScale = 0.94f + 0.06f * eased
        val dragScrim = 0.35f * (1f - eased)

        val frontScale = dragScale
        val frontTranslationX = if (!isCommitting) {
            dragOffset * direction
        } else {
            (dragOffset + (safeWidth - dragOffset) * c) * direction
        }
        val frontCornerDp = dragCorner
        val frontAlpha = if (!isCommitting || c <= 0.85f) {
            1f
        } else {
            1f - ((c - 0.85f) / 0.15f).coerceIn(0f, 1f)
        }
        val backScale = if (!isCommitting) {
            dragBackScale
        } else {
            dragBackScale + (1f - dragBackScale) * c
        }
        val scrimAlpha = if (!isCommitting) {
            dragScrim
        } else {
            dragScrim * (1f - c)
        }
        val frontLiftAlpha = 0.05f * eased * (1f - c)
        val depthFraction = if (isCommitting) {
            (1f - 0.5f * c).coerceIn(0f, 1f)
        } else {
            eased
        }

        return BackLayerTransform(
            frontScale = frontScale,
            frontTranslationX = frontTranslationX,
            frontCornerDp = frontCornerDp,
            frontAlpha = frontAlpha,
            backScale = backScale,
            scrimAlpha = scrimAlpha,
            frontLiftAlpha = frontLiftAlpha,
            depthFraction = depthFraction
        )
    }

    /**
     * 正向进入二级页计算：前景保持 alpha = 1f 实色不透明从 +widthPx 滑入 0f，
     * 底层前页微向左移视差（-22% 屏宽）并叠加轻暗色遮罩，杜绝中央 Crossfade 半透明重影。
     */
    fun computeEnter(
        enterProgress: Float,
        widthPx: Float
    ): EnterLayerTransform {
        val e = enterProgress.coerceIn(0f, 1f)
        val safeWidth = widthPx.coerceAtLeast(1f)
        return EnterLayerTransform(
            frontTranslationX = safeWidth * (1f - e),
            frontAlpha = 1f,
            backTranslationX = -safeWidth * 0.22f * e,
            scrimAlpha = 0.22f * e,
            shadowFraction = 1f - 0.5f * e
        )
    }
}

/**
 * 零闪屏、零重影双层预测性返回导航容器：
 * 1. activeGestureRoute 严格隔离手势变换作用域；松手滑出完成后在同一 Snapshot.withMutableSnapshot 内
 *    原子执行 backStack.removeAt(backStack.lastIndex) 与 activeGestureRoute = null，随后再异步 snapTo(0f)，
 *    新栈顶页因 route != activeGestureRoute 在出栈当帧立即以恒等无变换渲染，消除 1 帧竞态闪屏。
 * 2. 拖动、退场与正向进场全程保持前景实色不透明滑入/滑出，彻底消除屏幕中央半透明叠页鬼影。
 * 3. 单一 Box + 稳定 key(route) 双层渲染，无任何 AnimatedContent / Crossfade / NavHost 嵌套过渡。
 */
@Composable
fun <T : Any> PredictiveBackContainer(
    controller: DeckBackController<T>,
    modifier: Modifier = Modifier,
    content: @Composable (route: T) -> Unit
) {
    val backStack = controller.backStack
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val config = LocalConfiguration.current
    val maxDragOffsetPx = with(density) { 32.dp.toPx() }
    val fallbackWidthPx = with(density) { config.screenWidthDp.dp.toPx().coerceAtLeast(1f) }
    val stateHolder = rememberSaveableStateHolder()

    val dragAnim = remember { Animatable(0f) }
    val commitAnim = remember { Animatable(0f) }
    var enterProgress by remember { mutableFloatStateOf(1f) }

    var swipeEdge by remember { mutableIntStateOf(PredictiveBackMath.EDGE_LEFT) }
    var isCommitting by remember { mutableStateOf(false) }
    var activeGestureRoute by remember { mutableStateOf<T?>(null) }
    var committingRoute by remember { mutableStateOf<T?>(null) }
    var enteringRoute by remember { mutableStateOf<T?>(null) }
    var containerWidthPx by remember { mutableFloatStateOf(fallbackWidthPx) }
    var animJob by remember { mutableStateOf<Job?>(null) }

    fun finishPendingCommitNow(): T? {
        val pending = committingRoute ?: return null
        var popped: T? = null
        Snapshot.withMutableSnapshot {
            if (backStack.size > 1 && backStack.last() == pending) {
                popped = backStack.removeAt(backStack.lastIndex)
            }
            committingRoute = null
            activeGestureRoute = null
            isCommitting = false
        }
        if (popped != null && !backStack.contains(popped)) {
            stateHolder.removeState(popped.toString())
        }
        return popped
    }

    fun pushRoute(route: T) {
        animJob?.cancel()
        finishPendingCommitNow()
        if (backStack.lastOrNull() == route) return
        // 在同一 Snapshot 内原子写入 enteringRoute、enterProgress=0f 与入栈，彻底消除进场首帧满屏闪现
        Snapshot.withMutableSnapshot {
            activeGestureRoute = null
            committingRoute = null
            isCommitting = false
            enteringRoute = route
            enterProgress = 0f
            backStack.add(route)
        }
        animJob = scope.launch {
            dragAnim.snapTo(0f)
            commitAnim.snapTo(0f)
            animate(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing)
            ) { value, _ ->
                enterProgress = value
            }
            Snapshot.withMutableSnapshot {
                enterProgress = 1f
                if (enteringRoute == route) {
                    enteringRoute = null
                }
            }
        }
    }

    fun commitBack(fromButton: Boolean) {
        if (isCommitting || backStack.size <= 1) return
        animJob?.cancel()
        val targetRoute = backStack.last()
        if (fromButton) {
            animJob = scope.launch {
                // 先清零 Animatable，再原子挂载 activeGestureRoute，确保按钮退场首帧无残值
                dragAnim.snapTo(0f)
                commitAnim.snapTo(0f)
                Snapshot.withMutableSnapshot {
                    enteringRoute = null
                    enterProgress = 1f
                    swipeEdge = PredictiveBackMath.EDGE_LEFT
                    activeGestureRoute = targetRoute
                    committingRoute = targetRoute
                    isCommitting = true
                }
                commitAnim.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing)
                )
                var popped: T? = null
                Snapshot.withMutableSnapshot {
                    if (backStack.size > 1 && backStack.last() == targetRoute) {
                        popped = backStack.removeAt(backStack.lastIndex)
                    }
                    activeGestureRoute = null
                    committingRoute = null
                    isCommitting = false
                }
                if (popped != null && !backStack.contains(popped)) {
                    stateHolder.removeState(popped.toString())
                }
                dragAnim.snapTo(0f)
                commitAnim.snapTo(0f)
            }
        } else {
            Snapshot.withMutableSnapshot {
                enteringRoute = null
                enterProgress = 1f
                activeGestureRoute = targetRoute
                committingRoute = targetRoute
                isCommitting = true
            }
            animJob = scope.launch {
                commitAnim.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing)
                )
                var popped: T? = null
                // 核心原子出栈：在同一 Snapshot 内同时移除栈顶并清空 activeGestureRoute，之后再异步归零 Animatable
                Snapshot.withMutableSnapshot {
                    if (backStack.size > 1 && backStack.last() == targetRoute) {
                        popped = backStack.removeAt(backStack.lastIndex)
                    }
                    activeGestureRoute = null
                    committingRoute = null
                    isCommitting = false
                }
                if (popped != null && !backStack.contains(popped)) {
                    stateHolder.removeState(popped.toString())
                }
                dragAnim.snapTo(0f)
                commitAnim.snapTo(0f)
            }
        }
    }

    SideEffect {
        controller.pushAction = ::pushRoute
        controller.popAction = { commitBack(fromButton = true) }
    }

    val canPop = backStack.size > 1
    // 严禁把 !isCommitting 放进 enabled，避免松手提交瞬间回调被系统置 false 取消
    PredictiveBackHandler(enabled = canPop) { events ->
        animJob?.cancel()
        finishPendingCommitNow()
        if (backStack.size <= 1) return@PredictiveBackHandler

        var gestureStarted = false
        try {
            events.collect { event: BackEventCompat ->
                if (!isCommitting && backStack.size > 1) {
                    val edge = if (event.swipeEdge == BackEventCompat.EDGE_RIGHT) {
                        PredictiveBackMath.EDGE_RIGHT
                    } else {
                        PredictiveBackMath.EDGE_LEFT
                    }
                    val clamped = event.progress.coerceIn(0f, 1f)
                    if (!gestureStarted) {
                        gestureStarted = true
                        // 先复位 Animatable，再开启 activeGestureRoute，杜绝上一轮残值污染首帧
                        commitAnim.snapTo(0f)
                        dragAnim.snapTo(clamped)
                        Snapshot.withMutableSnapshot {
                            enteringRoute = null
                            enterProgress = 1f
                            swipeEdge = edge
                            activeGestureRoute = backStack.last()
                        }
                    } else {
                        swipeEdge = edge
                        dragAnim.snapTo(clamped)
                    }
                }
            }
            if (!isCommitting && backStack.size > 1) {
                if (!gestureStarted) {
                    commitAnim.snapTo(0f)
                    dragAnim.snapTo(0f)
                }
                commitBack(fromButton = false)
            }
        } catch (_: CancellationException) {
            if (!isCommitting) {
                animJob = scope.launch {
                    dragAnim.animateTo(
                        targetValue = 0f,
                        animationSpec = spring(dampingRatio = 0.78f, stiffness = 420f)
                    )
                    if (!isCommitting) {
                        activeGestureRoute = null
                    }
                }
            }
        }
    }

    val isBackTransitionActive = activeGestureRoute != null || enteringRoute != null
    val topRoute = backStack.last()
    val underRoute = if (backStack.size >= 2) backStack[backStack.lastIndex - 1] else null
    val showDualLayer = underRoute != null && isBackTransitionActive
    val visibleRoutes = if (showDualLayer) listOf(underRoute, topRoute) else listOf(topRoute)

    val pageBackground = MaterialTheme.colorScheme.background
    val liftBaseColor = MaterialTheme.colorScheme.onSurface

    CompositionLocalProvider(LocalBackTransitionActive provides isBackTransitionActive) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(pageBackground)
                .onSizeChanged {
                    if (it.width > 0) {
                        containerWidthPx = it.width.toFloat()
                    }
                }
        ) {
            visibleRoutes.forEach { route ->
                key(route) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val currentActive = activeGestureRoute
                                val currentEntering = enteringRoute
                                when {
                                    // 1. 前景返回手势/滑出退场：严格仅在 route == activeGestureRoute 时生效
                                    route == currentActive -> {
                                        val t = PredictiveBackMath.compute(
                                            dragProgress = dragAnim.value,
                                            commitProgress = commitAnim.value,
                                            isCommitting = isCommitting,
                                            swipeEdge = swipeEdge,
                                            widthPx = containerWidthPx,
                                            maxDragOffsetPx = maxDragOffsetPx
                                        )
                                        val shapeIdx = (t.frontCornerDp * 2f).roundToInt().coerceIn(0, 56)
                                        scaleX = t.frontScale
                                        scaleY = t.frontScale
                                        translationX = t.frontTranslationX
                                        alpha = t.frontAlpha
                                        shape = RoundedCornerTable[shapeIdx]
                                        clip = shapeIdx > 0
                                        shadowElevation = 18.dp.toPx() * t.depthFraction
                                    }

                                    // 2. 正向实色滑入二级页（+screenWidth -> 0f，全程 alpha = 1f）
                                    route == currentEntering -> {
                                        val et = PredictiveBackMath.computeEnter(
                                            enterProgress = enterProgress,
                                            widthPx = containerWidthPx
                                        )
                                        scaleX = 1f
                                        scaleY = 1f
                                        translationX = et.frontTranslationX
                                        alpha = et.frontAlpha
                                        clip = false
                                        shadowElevation = 16.dp.toPx() * et.shadowFraction
                                    }

                                    // 3. 预测性返回期间的底层前页：严格仅在 activeGestureRoute != null 时生效
                                    currentActive != null -> {
                                        val t = PredictiveBackMath.compute(
                                            dragProgress = dragAnim.value,
                                            commitProgress = commitAnim.value,
                                            isCommitting = isCommitting,
                                            swipeEdge = swipeEdge,
                                            widthPx = containerWidthPx,
                                            maxDragOffsetPx = maxDragOffsetPx
                                        )
                                        scaleX = t.backScale
                                        scaleY = t.backScale
                                        translationX = 0f
                                        alpha = 1f
                                        clip = false
                                        shadowElevation = 0f
                                    }

                                    // 4. 正向进场期间的底层前页：微向左移视差
                                    currentEntering != null -> {
                                        val et = PredictiveBackMath.computeEnter(
                                            enterProgress = enterProgress,
                                            widthPx = containerWidthPx
                                        )
                                        scaleX = 1f
                                        scaleY = 1f
                                        translationX = et.backTranslationX
                                        alpha = 1f
                                        clip = false
                                        shadowElevation = 0f
                                    }

                                    // 5. 常规栈顶静止态：出栈当帧立即命中此分支，scale=1/tx=0/alpha=1 零跳变
                                    else -> {
                                        scaleX = 1f
                                        scaleY = 1f
                                        translationX = 0f
                                        alpha = 1f
                                        clip = false
                                        shadowElevation = 0f
                                    }
                                }
                            }
                            .background(pageBackground)
                            .drawWithContent {
                                drawContent()
                                val currentActive = activeGestureRoute
                                val currentEntering = enteringRoute
                                when {
                                    route == currentActive -> {
                                        val t = PredictiveBackMath.compute(
                                            dragProgress = dragAnim.value,
                                            commitProgress = commitAnim.value,
                                            isCommitting = isCommitting,
                                            swipeEdge = swipeEdge,
                                            widthPx = containerWidthPx,
                                            maxDragOffsetPx = maxDragOffsetPx
                                        )
                                        if (t.frontLiftAlpha > 0.001f) {
                                            drawRect(color = liftBaseColor.copy(alpha = t.frontLiftAlpha))
                                        }
                                    }

                                    currentActive != null -> {
                                        val t = PredictiveBackMath.compute(
                                            dragProgress = dragAnim.value,
                                            commitProgress = commitAnim.value,
                                            isCommitting = isCommitting,
                                            swipeEdge = swipeEdge,
                                            widthPx = containerWidthPx,
                                            maxDragOffsetPx = maxDragOffsetPx
                                        )
                                        if (t.scrimAlpha > 0.001f) {
                                            drawRect(color = Color.Black.copy(alpha = t.scrimAlpha))
                                        }
                                    }

                                    currentEntering != null && route != currentEntering -> {
                                        val et = PredictiveBackMath.computeEnter(
                                            enterProgress = enterProgress,
                                            widthPx = containerWidthPx
                                        )
                                        if (et.scrimAlpha > 0.001f) {
                                            drawRect(color = Color.Black.copy(alpha = et.scrimAlpha))
                                        }
                                    }
                                }
                            }
                    ) {
                        stateHolder.SaveableStateProvider(route.toString()) {
                            content(route)
                        }
                    }
                }
            }
        }
    }
}
