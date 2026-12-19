package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.bubble.NotificationPreviewTextFit

/** 内容卡文本的截断判定：先压缩字号，仍放不下才省略。 */
class NotificationPreviewTextFitTest {
    @Test
    fun textWithinAvailableWidthFits() {
        assertTrue(NotificationPreviewTextFit.fits(100f, 100))
        assertTrue(NotificationPreviewTextFit.fits(99.5f, 100))
        assertFalse(NotificationPreviewTextFit.fits(100.5f, 100))
    }

    @Test
    fun unmeasuredTextCountsAsFitting() {
        assertTrue(NotificationPreviewTextFit.fits(0f, 0))
        assertTrue(NotificationPreviewTextFit.fits(-1f, 0))
    }

    @Test
    fun sizeShrinksInProportionToAvailableWidth() {
        assertEquals(11.7f, NotificationPreviewTextFit.fittedSizeSp(13f, 10f, 180, 200f), 1e-6f)
    }

    @Test
    fun sizeNeverDropsBelowMinimum() {
        assertEquals(10f, NotificationPreviewTextFit.fittedSizeSp(13f, 10f, 150, 200f), 1e-6f)
        assertEquals(10f, NotificationPreviewTextFit.fittedSizeSp(10f, 10f, 100, 200f), 1e-6f)
    }

    @Test
    fun ellipsisOnlyWhenStillTooWideAfterScaling() {
        assertFalse(NotificationPreviewTextFit.needsEllipsis(100f, 100))
        assertFalse(NotificationPreviewTextFit.needsEllipsis(99.9f, 100))
        assertTrue(NotificationPreviewTextFit.needsEllipsis(100.1f, 100))
    }

    @Test
    fun titleLineJoinsSenderAndApp() {
        assertEquals("张三 · 微信", NotificationPreviewTextFit.titleLine("张三", "微信"))
    }

    @Test
    fun titleLineKeepsTheSideThatExists() {
        assertEquals("微信", NotificationPreviewTextFit.titleLine(null, "微信"))
        assertEquals("微信", NotificationPreviewTextFit.titleLine("", "微信"))
        assertEquals("张三", NotificationPreviewTextFit.titleLine("张三", null))
        assertEquals("张三", NotificationPreviewTextFit.titleLine("张三", ""))
        assertEquals("", NotificationPreviewTextFit.titleLine(null, null))
        assertEquals("", NotificationPreviewTextFit.titleLine("", ""))
    }
}
