package com.lntano.coredeck

import com.lntano.coredeck.ui.components.PredictiveBackMath
import com.lntano.coredeck.ui.components.ProgressiveBlurMath
import com.lntano.coredeck.ui.settings.AboutMeta
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * UI 纯逻辑单元测试：覆盖关于页元数据、预测性返回几何模型及渐进式模糊衰减曲线。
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
    fun predictiveBackMath_computesExpectedTransforms() {
        val rest = PredictiveBackMath.compute(progress = 0f, commitProgress = 0f, swipeEdge = PredictiveBackMath.EDGE_LEFT, widthPx = 1000f)
        assertEquals(1f, rest.frontScale, 0.0001f)
        assertEquals(0f, rest.frontTranslationX, 0.0001f)
        assertEquals(0f, rest.frontCornerDp, 0.0001f)
        assertEquals(1f, rest.frontAlpha, 0.0001f)
        assertEquals(0.95f, rest.backScale, 0.0001f)
        assertEquals(0.24f, rest.scrimAlpha, 0.0001f)

        val midLeft = PredictiveBackMath.compute(progress = 0.5f, commitProgress = 0f, swipeEdge = PredictiveBackMath.EDGE_LEFT, widthPx = 1000f)
        assertEquals(0.95f, midLeft.frontScale, 0.0001f)
        assertEquals(40f, midLeft.frontTranslationX, 0.0001f)
        assertEquals(14f, midLeft.frontCornerDp, 0.0001f)
        assertEquals(0.975f, midLeft.backScale, 0.0001f)
        assertEquals(0.12f, midLeft.scrimAlpha, 0.0001f)

        val midRight = PredictiveBackMath.compute(progress = 0.5f, commitProgress = 0f, swipeEdge = PredictiveBackMath.EDGE_RIGHT, widthPx = 1000f)
        assertEquals(-40f, midRight.frontTranslationX, 0.0001f)

        val committed = PredictiveBackMath.compute(progress = 0.4f, commitProgress = 1f, swipeEdge = PredictiveBackMath.EDGE_LEFT, widthPx = 1000f)
        assertEquals(0.90f, committed.frontScale, 0.0001f)
        assertEquals(28f, committed.frontCornerDp, 0.0001f)
        assertEquals(0f, committed.frontAlpha, 0.0001f)
        assertEquals(1f, committed.backScale, 0.0001f)
        assertEquals(0f, committed.scrimAlpha, 0.0001f)
    }

    @Test
    fun predictiveBackMath_clampsOutOfRangeInputs() {
        val clamped = PredictiveBackMath.compute(progress = 2.5f, commitProgress = -1f, swipeEdge = PredictiveBackMath.EDGE_LEFT, widthPx = 1000f)
        assertEquals(0.90f, clamped.frontScale, 0.0001f)
        assertEquals(28f, clamped.frontCornerDp, 0.0001f)
        assertEquals(1f, clamped.frontAlpha, 0.0001f)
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
}
