package com.lntano.coredeck

import com.lntano.coredeck.core.prefs.GlassMaterialMode
import com.lntano.coredeck.ui.components.PredictiveBackMath
import com.lntano.coredeck.ui.components.ProgressiveBlurMath
import com.lntano.coredeck.ui.glass.GravityLightMath
import com.lntano.coredeck.ui.glass.GravityLightState
import com.lntano.coredeck.ui.settings.AboutMeta
import com.lntano.coredeck.ui.theme.AppearanceMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * UI 纯逻辑单元测试：覆盖关于页元数据、零闪屏实色滑出预测性返回几何模型及 120Hz 渐进式模糊模型。
 */
class UiLogicTest {

    @Test
    fun aboutMeta_formatsVersionBadgeAndUrls() {
        assertEquals("v1.0.0 (1)", AboutMeta.formatVersionBadge("1.0.0", 1))
        assertEquals("v1.2.3 (42)", AboutMeta.formatVersionBadge("1.2.3", 42))
        assertEquals("https://github.com/LntanoMinecraft/CoreDeck", AboutMeta.GITHUB_URL)
        assertEquals("https://www.coolapk.com/u/34054336", AboutMeta.COOLAPK_URL)
    }

    @Test
    fun predictiveBackMath_dragStaysOpaqueAndCommitSlidesOffscreenOpaquely() {
        val rest = PredictiveBackMath.compute(
            dragProgress = 0f,
            commitProgress = 0f,
            isCommitting = false,
            swipeEdge = PredictiveBackMath.EDGE_LEFT,
            widthPx = 1000f,
            maxDragOffsetPx = 32f
        )
        assertEquals(1f, rest.frontScale, 0.0001f)
        assertEquals(0f, rest.frontTranslationX, 0.0001f)
        assertEquals(0f, rest.frontCornerDp, 0.0001f)
        assertEquals(1f, rest.frontAlpha, 0.0001f)
        assertEquals(0.94f, rest.backScale, 0.0001f)
        assertEquals(0.35f, rest.scrimAlpha, 0.0001f)

        val midDrag = PredictiveBackMath.compute(
            dragProgress = 0.5f,
            commitProgress = 0f,
            isCommitting = false,
            swipeEdge = PredictiveBackMath.EDGE_RIGHT,
            widthPx = 1000f,
            maxDragOffsetPx = 32f
        )
        // easeOut(0.5) = 0.75，拖动阶段 alpha 始终为 1f，满拉缩放至 0.88f
        assertEquals(0.91f, midDrag.frontScale, 0.0001f)
        assertEquals(-24f, midDrag.frontTranslationX, 0.0001f)
        assertEquals(21f, midDrag.frontCornerDp, 0.0001f)
        assertEquals(1f, midDrag.frontAlpha, 0.0001f)
        assertEquals(0.985f, midDrag.backScale, 0.0001f)
        assertEquals(0.0875f, midDrag.scrimAlpha, 0.0001f)

        // 松手进入提交瞬间（commitProgress = 0f）：所有几何量与拖动位置严格连续零跳变
        val commitStart = PredictiveBackMath.compute(
            dragProgress = 0.5f,
            commitProgress = 0f,
            isCommitting = true,
            swipeEdge = PredictiveBackMath.EDGE_RIGHT,
            widthPx = 1000f,
            maxDragOffsetPx = 32f
        )
        assertEquals(midDrag.frontScale, commitStart.frontScale, 0.0001f)
        assertEquals(midDrag.frontTranslationX, commitStart.frontTranslationX, 0.0001f)
        assertEquals(midDrag.frontCornerDp, commitStart.frontCornerDp, 0.0001f)
        assertEquals(1f, commitStart.frontAlpha, 0.0001f)
        assertEquals(midDrag.backScale, commitStart.backScale, 0.0001f)
        assertEquals(midDrag.scrimAlpha, commitStart.scrimAlpha, 0.0001f)

        // 即使手势已拉满 dragProgress = 1f，松手后仍完整执行 0 -> 1 整卡滑出屏幕边缘，前 85% 保持 alpha = 1f
        val commitMid = PredictiveBackMath.compute(
            dragProgress = 1f,
            commitProgress = 0.85f,
            isCommitting = true,
            swipeEdge = PredictiveBackMath.EDGE_LEFT,
            widthPx = 1000f,
            maxDragOffsetPx = 32f
        )
        assertEquals(0.88f, commitMid.frontScale, 0.0001f)
        assertEquals(1f, commitMid.frontAlpha, 0.0001f)
        assertTrue(commitMid.frontTranslationX > 850f)

        // 滑出终点 commitProgress = 1f：左边缘右滑冲达 +widthPx，右边缘左滑冲达 -widthPx，底层到位 1f / scrim 0f
        val commitEndLeft = PredictiveBackMath.compute(
            dragProgress = 1f,
            commitProgress = 1f,
            isCommitting = true,
            swipeEdge = PredictiveBackMath.EDGE_LEFT,
            widthPx = 1000f,
            maxDragOffsetPx = 32f
        )
        assertEquals(1000f, commitEndLeft.frontTranslationX, 0.0001f)
        assertEquals(0f, commitEndLeft.frontAlpha, 0.0001f)
        assertEquals(1f, commitEndLeft.backScale, 0.0001f)
        assertEquals(0f, commitEndLeft.scrimAlpha, 0.0001f)

        val commitEndRight = PredictiveBackMath.compute(
            dragProgress = 0.5f,
            commitProgress = 1f,
            isCommitting = true,
            swipeEdge = PredictiveBackMath.EDGE_RIGHT,
            widthPx = 1000f,
            maxDragOffsetPx = 32f
        )
        assertEquals(-1000f, commitEndRight.frontTranslationX, 0.0001f)
        assertEquals(1f, commitEndRight.backScale, 0.0001f)
        assertEquals(0f, commitEndRight.scrimAlpha, 0.0001f)
    }

    @Test
    fun predictiveBackMath_enterSlidesInOpaquelyFromRightEdge() {
        val enterStart = PredictiveBackMath.computeEnter(enterProgress = 0f, widthPx = 1080f)
        assertEquals(1080f, enterStart.frontTranslationX, 0.0001f)
        assertEquals(1f, enterStart.frontAlpha, 0.0001f)
        assertEquals(0f, enterStart.backTranslationX, 0.0001f)
        assertEquals(0f, enterStart.scrimAlpha, 0.0001f)

        val enterMid = PredictiveBackMath.computeEnter(enterProgress = 0.5f, widthPx = 1080f)
        assertEquals(540f, enterMid.frontTranslationX, 0.0001f)
        assertEquals(1f, enterMid.frontAlpha, 0.0001f)
        assertTrue(enterMid.backTranslationX < 0f)

        val enterEnd = PredictiveBackMath.computeEnter(enterProgress = 1f, widthPx = 1080f)
        assertEquals(0f, enterEnd.frontTranslationX, 0.0001f)
        assertEquals(1f, enterEnd.frontAlpha, 0.0001f)
        assertEquals(-237.6f, enterEnd.backTranslationX, 0.01f)
        assertEquals(0.22f, enterEnd.scrimAlpha, 0.0001f)
    }

    @Test
    fun predictiveBackMath_clampsOutOfRangeInputs() {
        val clamped = PredictiveBackMath.compute(
            dragProgress = 2.5f,
            commitProgress = -1f,
            isCommitting = false,
            swipeEdge = PredictiveBackMath.EDGE_LEFT,
            widthPx = 1000f,
            maxDragOffsetPx = 32f
        )
        assertEquals(0.88f, clamped.frontScale, 0.0001f)
        assertEquals(28f, clamped.frontCornerDp, 0.0001f)
        assertEquals(1f, clamped.frontAlpha, 0.0001f)
        assertEquals(32f, clamped.frontTranslationX, 0.0001f)
    }

    @Test
    fun progressiveBlurMath_decaysSmoothlyAndClamps() {
        assertEquals(1f, ProgressiveBlurMath.intensity(yPx = 0f, heightPx = 200f), 0.0001f)
        assertEquals(0f, ProgressiveBlurMath.intensity(yPx = 200f, heightPx = 200f), 0.0001f)
        assertEquals(1f, ProgressiveBlurMath.intensity(yPx = -50f, heightPx = 200f), 0.0001f)
        assertEquals(0f, ProgressiveBlurMath.intensity(yPx = 300f, heightPx = 200f), 0.0001f)
        assertEquals(0f, ProgressiveBlurMath.intensity(yPx = 10f, heightPx = 0f), 0.0001f)

        val mid = ProgressiveBlurMath.intensity(yPx = 100f, heightPx = 200f)
        assertEquals(0.5f, mid, 0.0001f)
        assertTrue(ProgressiveBlurMath.intensity(40f, 200f) > mid)
        assertTrue(ProgressiveBlurMath.intensity(160f, 200f) < mid)
    }

    @Test
    fun progressiveBlurMath_computeBandsCoversStatusBarAndOrdersMonotonically() {
        val bands = ProgressiveBlurMath.computeBands(statusBarPx = 110f, topBarPx = 280f, extendPx = 48f)
        assertEquals(328f, bands.totalHeightPx, 0.0001f)
        assertTrue(bands.strong.solidEndPx >= 110f)
        assertTrue(bands.strong.fadeEndPx > bands.strong.solidEndPx)
        assertTrue(bands.mid.fadeEndPx > bands.mid.solidEndPx)
        assertTrue(bands.soft.fadeEndPx > bands.soft.solidEndPx)
        assertTrue(bands.strong.fadeEndPx < bands.mid.fadeEndPx)
        assertTrue(bands.mid.fadeEndPx < bands.soft.fadeEndPx)
        assertEquals(bands.totalHeightPx, bands.soft.fadeEndPx, 0.0001f)
    }

    @Test
    fun progressiveBlurMath_captureHeightAndDownsamplingStayBounded() {
        assertEquals(364f, ProgressiveBlurMath.captureHeightPx(baseBarPx = 280f, safeMarginPx = 84f, maxHeightPx = 2400f), 0.0001f)
        assertEquals(200f, ProgressiveBlurMath.captureHeightPx(baseBarPx = 280f, safeMarginPx = 84f, maxHeightPx = 200f), 0.0001f)
        assertEquals(0f, ProgressiveBlurMath.captureHeightPx(baseBarPx = 280f, safeMarginPx = 84f, maxHeightPx = 0f), 0.0001f)

        val (hw, hh) = ProgressiveBlurMath.computeDownsampledSize(widthPx = 1080f, heightPx = 365f)
        assertEquals(540, hw)
        assertEquals(183, hh)

        val (mw, mh) = ProgressiveBlurMath.computeDownsampledSize(widthPx = 0f, heightPx = 0f)
        assertEquals(1, mw)
        assertEquals(1, mh)
    }

    @Test
    fun gravityLightMath_lowPassConvergesAndBiasClamps() {
        var current = 0f
        repeat(20) {
            current = GravityLightMath.lowPass(current, 10f, alpha = 0.25f)
        }
        assertTrue(current > 9.9f && current <= 10f)

        val flat = GravityLightMath.mapGravityToLight(gx = 0.05f, gy = 0.05f)
        assertEquals(45f, flat.angleDeg, 0.0001f)

        val tilted = GravityLightMath.mapGravityToLight(gx = 9.8f, gy = 0f)
        assertEquals(-GravityLightMath.MAX_BIAS, tilted.horizontalBias, 0.0001f)
        assertEquals(0f, tilted.verticalBias, 0.0001f)
        assertTrue(tilted.angleDeg in -180f..180f)
    }

    @Test
    fun gravityLightMath_deadbandSuppressesMicroJitter() {
        val base = GravityLightState(angleDeg = 45f, horizontalBias = -0.50f, verticalBias = -0.50f)
        val tiny = GravityLightState(angleDeg = 45.8f, horizontalBias = -0.51f, verticalBias = -0.51f)
        val wrapTiny = GravityLightState(angleDeg = 179.5f, horizontalBias = 0.50f, verticalBias = 0.0f)
        val wrapNear = GravityLightState(angleDeg = -179.8f, horizontalBias = 0.50f, verticalBias = 0.0f)
        val large = GravityLightState(angleDeg = 49.0f, horizontalBias = -0.50f, verticalBias = -0.50f)

        assertFalse(GravityLightMath.exceedsDeadband(base, tiny))
        assertFalse(GravityLightMath.exceedsDeadband(wrapTiny, wrapNear))
        assertTrue(GravityLightMath.exceedsDeadband(base, large))
    }

    @Test
    fun appearanceMath_fallsBackToSolidOnOldApiOrReduceTransparency() {
        assertEquals(
            GlassMaterialMode.SOLID,
            AppearanceMath.resolveEffectiveGlassMode(GlassMaterialMode.PRISM, apiLevel = 30, reduceTransparency = false)
        )
        assertEquals(
            GlassMaterialMode.SOLID,
            AppearanceMath.resolveEffectiveGlassMode(GlassMaterialMode.FLUID, apiLevel = 29, reduceTransparency = false)
        )
        assertEquals(
            GlassMaterialMode.SOLID,
            AppearanceMath.resolveEffectiveGlassMode(GlassMaterialMode.PRISM, apiLevel = 35, reduceTransparency = true)
        )
        assertEquals(
            GlassMaterialMode.PRISM,
            AppearanceMath.resolveEffectiveGlassMode(GlassMaterialMode.PRISM, apiLevel = 31, reduceTransparency = false)
        )
        assertEquals(
            GlassMaterialMode.FLUID,
            AppearanceMath.resolveEffectiveGlassMode(GlassMaterialMode.FLUID, apiLevel = 35, reduceTransparency = false)
        )
    }
}
