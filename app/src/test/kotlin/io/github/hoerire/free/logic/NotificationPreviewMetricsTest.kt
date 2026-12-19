package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import io.github.hoerire.free.logic.bubble.NotificationPreviewMetrics

/** 内容卡布局与尺寸换算的边界：不透明度收口、文本可用宽度、缩放比例、内边距与自适应宽度。 */
class NotificationPreviewMetricsTest {
    @Test
    fun panelAlphaIsClampedToItsRange() {
        assertEquals(0.35f, NotificationPreviewMetrics.panelAlpha(10), 0f)
        assertEquals(0.35f, NotificationPreviewMetrics.panelAlpha(35), 0f)
        assertEquals(0.7f, NotificationPreviewMetrics.panelAlpha(70), 0f)
        assertEquals(1f, NotificationPreviewMetrics.panelAlpha(100), 0f)
        assertEquals(1f, NotificationPreviewMetrics.panelAlpha(150), 0f)
    }

    @Test
    fun overlayAlphaIsClampedToItsRange() {
        assertEquals(0, NotificationPreviewMetrics.overlayAlphaPercent(-5))
        assertEquals(30, NotificationPreviewMetrics.overlayAlphaPercent(30))
        assertEquals(70, NotificationPreviewMetrics.overlayAlphaPercent(70))
        assertEquals(70, NotificationPreviewMetrics.overlayAlphaPercent(90))
    }

    @Test
    fun overlayColorAlphaIsRoundedFromPercent() {
        assertEquals(0, NotificationPreviewMetrics.overlayAlpha(0))
        assertEquals(128, NotificationPreviewMetrics.overlayAlpha(50))
        assertEquals(179, NotificationPreviewMetrics.overlayAlpha(70))
    }

    @Test
    fun availableTextWidthNeverDropsBelowOne() {
        assertEquals(234, NotificationPreviewMetrics.availableTextWidthPx(300, 30, 6))
        assertEquals(1, NotificationPreviewMetrics.availableTextWidthPx(30, 30, 6))
        assertEquals(1, NotificationPreviewMetrics.availableTextWidthPx(0, 0, 0))
    }

    @Test
    fun noScaleWhenBothLinesFit() {
        assertNull(NotificationPreviewMetrics.textScaleForHeight(40, 50, 200, 5, 48, 12))
        // 刚好放得下。
        assertNull(NotificationPreviewMetrics.textScaleForHeight(40, 50, 107, 5, 48, 12))
    }

    @Test
    fun scaleShrinksWithThePanelHeight() {
        val scale = NotificationPreviewMetrics.textScaleForHeight(40, 50, 100, 5, 48, 12)!!
        assertEquals(88f / 95f, scale, 1e-6f)
    }

    @Test
    fun scaleStopsAtItsMinimum() {
        assertEquals(
            0.78f,
            NotificationPreviewMetrics.textScaleForHeight(40, 50, 80, 5, 48, 12)!!,
            1e-6f,
        )
        assertEquals(
            0.78f,
            NotificationPreviewMetrics.textScaleForHeight(40, 50, 30, 5, 48, 12)!!,
            1e-6f,
        )
    }

    @Test
    fun verticalPaddingSplitsSpareHeightWithinLimit() {
        // 剩余高度 105px，平分后超过上限 21px，取上限。
        assertEquals(21, NotificationPreviewMetrics.verticalPaddingPx(200, 40, 50, 5, 21))
        assertEquals(2, NotificationPreviewMetrics.verticalPaddingPx(100, 40, 50, 5, 21))
        assertEquals(3, NotificationPreviewMetrics.verticalPaddingPx(102, 40, 50, 5, 21))
        // 放不下时不出现负的内边距。
        assertEquals(0, NotificationPreviewMetrics.verticalPaddingPx(90, 40, 50, 5, 21))
    }

    @Test
    fun autoWidthAddsPaddingAndStaysWithinLimits() {
        assertEquals(268, NotificationPreviewMetrics.autoWidthPx(200, 30, 8, 180, 360))
        assertEquals(180, NotificationPreviewMetrics.autoWidthPx(20, 30, 8, 180, 360))
        assertEquals(360, NotificationPreviewMetrics.autoWidthPx(400, 30, 8, 180, 360))
    }
}
