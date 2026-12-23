package com.lntano.coredeck

import com.lntano.coredeck.ui.components.PredictiveBackMath
import com.lntano.coredeck.ui.components.ProgressiveBlurMath
import com.lntano.coredeck.ui.settings.AboutMeta
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * UI 纯逻辑单元测试：覆盖关于页元数据、预测性返回几何模型及渐进式模糊金字塔区间。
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
    fun predictiveBackMath_computesStrongerTransformsAndScrim() {
        val rest = PredictiveBackMath.compute(
            progress = 0f,
            commitProgress = 0f,
            swipeEdge = PredictiveBackMath.EDGE_LEFT,
            widthPx = 1000f,
            maxDragOffsetPx = 32f
        )
        assertEquals(1f, rest.frontScale, 0.0001f)
        assertEquals(0f, rest.frontTranslationX, 0.0001f)
        assertEquals(0f, rest.frontCornerDp, 0.0001f)
        assertEquals(1f, rest.frontAlpha, 0.0001f)
        assertEquals(0.94f, rest.backScale, 0.0001f)
        assertEquals(0.38f, rest.scrimAlpha, 0.0001f)
        assertEquals(0f, rest.frontLiftAlpha, 0.0001f)

        val fullDrag = PredictiveBackMath.compute(
            progress = 1f,
            commitProgress = 0f,
            swipeEdge = PredictiveBackMath.EDGE_LEFT,
            widthPx = 1000f,
            maxDragOffsetPx = 32f
        )
        assertEquals(0.86f, fullDrag.frontScale, 0.0001f)
        assertEquals(32f, fullDrag.frontTranslationX, 0.0001f)
        assertEquals(28f, fullDrag.frontCornerDp, 0.0001f)
        assertEquals(1f, fullDrag.frontAlpha, 0.0001f)
        assertEquals(1f, fullDrag.backScale, 0.0001f)
        assertEquals(0f, fullDrag.scrimAlpha, 0.0001f)
        assertEquals(0.06f, fullDrag.frontLiftAlpha, 0.0001f)

        val midRight = PredictiveBackMath.compute(
            progress = 0.5f,
            commitProgress = 0f,
            swipeEdge = PredictiveBackMath.EDGE_RIGHT,
            widthPx = 1000f,
            maxDragOffsetPx = 32f
        )
        // easeOut(0.5) = 0.75
        assertEquals(0.895f, midRight.frontScale, 0.0001f)
        assertEquals(-24f, midRight.frontTranslationX, 0.0001f)
        assertEquals(21f, midRight.frontCornerDp, 0.0001f)
        assertEquals(0.985f, midRight.backScale, 0.0001f)
        assertEquals(0.095f, midRight.scrimAlpha, 0.0001f)

        val committed = PredictiveBackMath.compute(
            progress = 0.4f,
            commitProgress = 1f,
            swipeEdge = PredictiveBackMath.EDGE_LEFT,
            widthPx = 1000f,
            maxDragOffsetPx = 32f
        )
        assertEquals(0.86f, committed.frontScale, 0.0001f)
        assertEquals(28f, committed.frontCornerDp, 0.0001f)
        assertEquals(0f, committed.frontAlpha, 0.0001f)
        assertEquals(1f, committed.backScale, 0.0001f)
        assertEquals(0f, committed.scrimAlpha, 0.0001f)
    }

    @Test
    fun predictiveBackMath_clampsOutOfRangeInputs() {
        val clamped = PredictiveBackMath.compute(
            progress = 2.5f,
            commitProgress = -1f,
            swipeEdge = PredictiveBackMath.EDGE_LEFT,
            widthPx = 1000f,
            maxDragOffsetPx = 32f
        )
        assertEquals(0.86f, clamped.frontScale, 0.0001f)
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
        // strong 层从 y=0 起必须完整覆盖状态栏保持满强度
        assertTrue(bands.strong.solidEndPx >= 110f)
        assertTrue(bands.strong.fadeEndPx > bands.strong.solidEndPx)
        assertTrue(bands.mid.fadeEndPx > bands.mid.solidEndPx)
        assertTrue(bands.soft.fadeEndPx > bands.soft.solidEndPx)
        // 三层羽化终点单调递增并收敛至 totalHeightPx
        assertTrue(bands.strong.fadeEndPx < bands.mid.fadeEndPx)
        assertTrue(bands.mid.fadeEndPx < bands.soft.fadeEndPx)
        assertEquals(bands.totalHeightPx, bands.soft.fadeEndPx, 0.0001f)
    }
}
