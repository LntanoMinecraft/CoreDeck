package com.lntano.coredeck.ui.theme

import android.os.Build
import androidx.compose.animation.core.spring
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import com.kyant.shapes.Capsule
import com.kyant.shapes.RoundedCornerStyle
import com.kyant.shapes.RoundedRectangle
import com.lntano.coredeck.core.prefs.GlassMaterialMode
import com.lntano.coredeck.core.prefs.UiDesignStyle
import dev.chrisbanes.haze.glass.ContinuousRoundedCornerShape
import dev.chrisbanes.haze.glass.GlassDefaults

/** 纯逻辑计算：按系统 API 级别与无障碍设置决定实际生效的控制层材质模式 */
object AppearanceMath {
    fun resolveEffectiveGlassMode(
        requested: GlassMaterialMode,
        apiLevel: Int,
        reduceTransparency: Boolean
    ): GlassMaterialMode {
        if (apiLevel < Build.VERSION_CODES.S || reduceTransparency) {
            return GlassMaterialMode.SOLID
        }
        return requested
    }
}

/**
 * 全局外观上下文：三轴正交（风格 × 材质引擎 × 动态取色）与无障碍降级状态。
 */
@Immutable
data class CoreDeckAppearance(
    val designStyle: UiDesignStyle = UiDesignStyle.MD3_EXPRESSIVE,
    val glassMode: GlassMaterialMode = GlassMaterialMode.SOLID,
    val darkTheme: Boolean = false,
    val gravityHighlightEnabled: Boolean = true,
    val reduceTransparency: Boolean = false,
    val increaseContrast: Boolean = false,
    val reducedMotion: Boolean = false,
    val apiLevel: Int = Build.VERSION.SDK_INT
) {
    val isIosStyle: Boolean get() = designStyle == UiDesignStyle.IOS_STYLE

    val effectiveGlassMode: GlassMaterialMode
        get() = AppearanceMath.resolveEffectiveGlassMode(glassMode, apiLevel, reduceTransparency)

    val isGlassActive: Boolean
        get() = effectiveGlassMode != GlassMaterialMode.SOLID
}

val LocalCoreDeckAppearance = staticCompositionLocalOf { CoreDeckAppearance() }

/** 物理弹簧双体系：Spatial（自然弹性位移/展开）与 Effects（零过冲颜色/透明度） */
object CoreDeckMotion {
    val SpatialSpring = spring<Float>(dampingRatio = 0.68f, stiffness = 360f)
    val SpatialIntOffsetSpring = spring<IntOffset>(dampingRatio = 0.72f, stiffness = 380f)
    val SpatialDpSpring = spring<Dp>(dampingRatio = 0.68f, stiffness = 360f)
    val EffectsSpring = spring<Float>(dampingRatio = 1.0f, stiffness = 500f)
    val EffectsColorSpring = spring<Color>(dampingRatio = 1.0f, stiffness = 500f)
}

/** 统一圆角工厂：iOS 风格使用 G2 连续曲率平滑圆角 */
fun coreDeckShape(radius: Dp, continuous: Boolean): Shape =
    if (continuous) RoundedRectangle(radius, RoundedCornerStyle.Continuous)
    else RoundedCornerShape(radius)

/** 统一胶囊工厂：iOS 风格使用 G2 连续曲率胶囊 */
fun coreDeckCapsuleShape(continuous: Boolean): Shape =
    if (continuous) Capsule(RoundedCornerStyle.Continuous)
    else CircleShape

/**
 * 将通用 Shape 安全映射为双引擎均可接受的 CornerBasedShape，
 * 满足融光引擎 GlassStyleScope.shape(...) 仅接收 RoundedCornerShape / ContinuousRoundedCornerShape 的签名约束。
 */
fun toHazeGlassShape(shape: Shape): CornerBasedShape = when (shape) {
    is ContinuousRoundedCornerShape -> shape
    is RoundedCornerShape -> shape
    is Capsule -> ContinuousRoundedCornerShape(50)
    is RoundedRectangle -> ContinuousRoundedCornerShape(shape.cornerRadius)
    else -> GlassDefaults.continuousShape
}
