package com.lntano.coredeck.ui.glass

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.PowerManager
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.lntano.coredeck.ui.components.LocalBackTransitionActive
import com.lntano.coredeck.ui.theme.LocalCoreDeckAppearance
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

/** 高光方向状态（角度供棱镜引擎消费，偏置供融光引擎 BiasAlignment 消费） */
@Immutable
data class GravityLightState(
    val angleDeg: Float = 45f,
    val horizontalBias: Float = -0.58f,
    val verticalBias: Float = -0.58f
)

/** 重力高光纯数学计算模型（便于 JVM 单元测试） */
object GravityLightMath {
    const val DEFAULT_ALPHA = 0.16f
    const val MAX_BIAS = 0.85f
    const val ANGLE_DEADBAND_DEG = 1.5f
    const val BIAS_DEADBAND = 0.025f

    fun lowPass(previous: Float, target: Float, alpha: Float = DEFAULT_ALPHA): Float {
        val a = alpha.coerceIn(0.01f, 1f)
        return previous + (target - previous) * a
    }

    /** 将设备平面重力分量 (gx, gy) 映射为边缘高光入射角与归一化偏置 */
    fun mapGravityToLight(gx: Float, gy: Float): GravityLightState {
        val mag = sqrt(gx * gx + gy * gy)
        if (mag < 0.35f) {
            return GravityLightState()
        }
        val nx = (gx / mag).coerceIn(-1f, 1f)
        val ny = (gy / mag).coerceIn(-1f, 1f)
        val angleRad = atan2(-ny, -nx)
        val angleDeg = Math.toDegrees(angleRad.toDouble()).toFloat()
        val hBias = (-nx * MAX_BIAS).coerceIn(-MAX_BIAS, MAX_BIAS)
        val vBias = (ny * MAX_BIAS).coerceIn(-MAX_BIAS, MAX_BIAS)
        return GravityLightState(
            angleDeg = angleDeg,
            horizontalBias = hBias,
            verticalBias = vBias
        )
    }

    /** 死区量化判断：防止传感器微噪触发静止设备的无效 GPU 重绘 */
    fun exceedsDeadband(
        previous: GravityLightState,
        next: GravityLightState,
        angleThresholdDeg: Float = ANGLE_DEADBAND_DEG,
        biasThreshold: Float = BIAS_DEADBAND
    ): Boolean {
        val rawDiff = abs(next.angleDeg - previous.angleDeg)
        val angleDiff = minOf(rawDiff, 360f - rawDiff)
        return angleDiff >= angleThresholdDeg ||
            abs(next.horizontalBias - previous.horizontalBias) >= biasThreshold ||
            abs(next.verticalBias - previous.verticalBias) >= biasThreshold
    }
}

private val DefaultGravityState: State<GravityLightState> = mutableStateOf(GravityLightState())

/**
 * 全局重力高光状态容器：强制传递 State<GravityLightState> 而非裸值，
 * 消费端仅在绘制回调（highlight / GlassStyle）内读取 .value，实现传感器更新零 Composable 重组。
 */
val LocalGravityLightState = staticCompositionLocalOf<State<GravityLightState>> { DefaultGravityState }

/**
 * 生命周期与低功耗安全的动态重力高光追踪器：
 * - 免权限使用 Sensor.TYPE_GRAVITY（缺失则回退 TYPE_ACCELEROMETER）；
 * - 采样率限制为 SENSOR_DELAY_UI（约 16Hz），叠加低通滤波与死区阈值抑制静止抖动；
 * - 仅在 ON_RESUME 且开启玻璃、开启开关、非省电、未关闭动画、非预测返回转场时注册，退后台立即注销。
 */
@Composable
fun rememberGravityLightState(enabled: Boolean): State<GravityLightState> {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val appearance = LocalCoreDeckAppearance.current
    val isBackTransitionActive = LocalBackTransitionActive.current

    val stateHolder = remember { mutableStateOf(GravityLightState()) }
    val shouldTrack = enabled &&
        !appearance.reducedMotion &&
        !isBackTransitionActive

    DisposableEffect(context, lifecycleOwner, shouldTrack) {
        if (!shouldTrack) {
            stateHolder.value = GravityLightState()
            return@DisposableEffect onDispose {}
        }

        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        if (powerManager?.isPowerSaveMode == true) {
            stateHolder.value = GravityLightState()
            return@DisposableEffect onDispose {}
        }

        val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val sensor = sensorManager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

        if (sensorManager == null || sensor == null) {
            stateHolder.value = GravityLightState()
            return@DisposableEffect onDispose {}
        }

        var filteredX = 0f
        var filteredY = 0f
        var initialized = false
        var registered = false

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val rawX = event.values.getOrNull(0) ?: return
                val rawY = event.values.getOrNull(1) ?: return
                if (!initialized) {
                    filteredX = rawX
                    filteredY = rawY
                    initialized = true
                } else {
                    filteredX = GravityLightMath.lowPass(filteredX, rawX)
                    filteredY = GravityLightMath.lowPass(filteredY, rawY)
                }
                val candidate = GravityLightMath.mapGravityToLight(filteredX, filteredY)
                if (GravityLightMath.exceedsDeadband(stateHolder.value, candidate)) {
                    stateHolder.value = candidate
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }

        fun registerIfNeeded() {
            if (!registered && powerManager?.isPowerSaveMode != true) {
                registered = sensorManager.registerListener(
                    listener,
                    sensor,
                    SensorManager.SENSOR_DELAY_UI
                )
            }
        }

        fun unregisterIfNeeded() {
            if (registered) {
                sensorManager.unregisterListener(listener)
                registered = false
            }
        }

        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> registerIfNeeded()
                Lifecycle.Event.ON_PAUSE -> unregisterIfNeeded()
                else -> Unit
            }
        }

        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            registerIfNeeded()
        }

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            unregisterIfNeeded()
        }
    }

    return stateHolder
}

/** 原生无权限触感反馈（统一走 View.performHapticFeedback，严禁申请 VIBRATE 权限） */
fun View.performDeckHaptic(strong: Boolean = false) {
    val feedback = when {
        strong && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> HapticFeedbackConstants.CONFIRM
        strong -> HapticFeedbackConstants.CONTEXT_CLICK
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> HapticFeedbackConstants.CLOCK_TICK
        else -> HapticFeedbackConstants.KEYBOARD_TAP
    }
    performHapticFeedback(feedback)
}
