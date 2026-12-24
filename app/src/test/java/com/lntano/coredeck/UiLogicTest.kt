package com.lntano.coredeck

import com.lntano.coredeck.ui.components.PredictiveBackMath
import com.lntano.coredeck.ui.components.ProgressiveBlurMath
import com.lntano.coredeck.ui.settings.AboutMeta
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * UI 纯逻辑单元测试：覆盖关于页元数据、零闪屏预测性返回几何模型及 120Hz 渐进式模糊模型。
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
    fun predictiveBackMath_dragStaysOpaqueAndCommitFadesOutWithoutRebound() {
        val rest = PredictiveBackMath.compute(
            progress = 0f,
            isCommitting = false,
            commitStartProgress = 0f,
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

        val midDrag = PredictiveBackMath.compute(
            progress = 0.5f,
            isCommitting = false,
            commitStartProgress = 0f,
            swipeEdge = PredictiveBackMath.EDGE_RIGHT,
            widthPx = 1000f,
            maxDragOffsetPx = 32f
        )
        // easeOut(0.5) = 0.75，拖动阶段 alpha 始终保持 1f
        assertEquals(0.895f, midDrag.frontScale, 0.0001f)
        assertEquals(-24f, midDrag.frontTranslationX, 0.0001f)
        assertEquals(21f, midDrag.frontCornerDp, 0.0001f)
        assertEquals(1f, midDrag.frontAlpha, 0.0001f)
        assertEquals(0.985f, midDrag.backScale, 0.0001f)
        assertEquals(0.095f, midDrag.scrimAlpha, 0.0001f)

        // 松手进入提交瞬间：缩放、位移与圆角连续不回弹，alpha 仍为 1f
        val commitStart = PredictiveBackMath.compute(
            progress = 0.5f,
            isCommitting = true,
            commitStartProgress = 0.5f,
            swipeEdge = PredictiveBackMath.EDGE_RIGHT,
            widthPx = 1000f,
            maxDragOffsetPx = 32f
        )
        assertEquals(midDrag.frontScale, commitStart.frontScale, 0.0001f)
        assertEquals(midDrag.frontTranslationX, commitStart.frontTranslationX, 0.0001f)
        assertEquals(midDrag.frontCornerDp, commitStart.frontCornerDp, 0.0001f)
        assertEquals(1f, commitStart.frontAlpha, 0.0001f)

        // 退场补完至 1f：前景淡出至 0f 且保持 0.86f 缩放不回弹，底层完全到位 1f / scrim 0f
        val commitEnd = PredictiveBackMath.compute(
            progress = 1f,
            isCommitting = true,
            commitStartProgress = 0.5f,
            swipeEdge = PredictiveBackMath.EDGE_LEFT,
            widthPx = 1000f,
            maxDragOffsetPx = 32f
        )
        assertEquals(0.86f, commitEnd.frontScale, 0.0001f)
        assertEquals(172f, commitEnd.frontTranslationX, 0.0001f) // 32f + 1000f * 0.14f
        assertEquals(28f, commitEnd.frontCornerDp, 0.0001f)
        assertEquals(0f, commitEnd.frontAlpha, 0.0001f)
        assertEquals(1f, commitEnd.backScale, 0.0001f)
        assertEquals(0f, commitEnd.scrimAlpha, 0.0001f)
    }

    @Test
    fun predictiveBackMath_clampsOutOfRangeInputs() {
        val clamped = PredictiveBackMath.compute(
            progress = 2.5f,
            isCommitting = false,
            commitStartProgress = -1f,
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
}
