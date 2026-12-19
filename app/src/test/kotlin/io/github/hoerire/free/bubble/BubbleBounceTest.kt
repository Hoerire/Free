package io.github.hoerire.free.bubble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.bubble.surface.BubbleBounce

/** 「跳动」曲线：起止都在静止位，抬起/压扁方向正确，幅度随参数收缩。 */
class BubbleBounceTest {
    /** 1dp 对应的像素（含气泡缩放）。 */
    private val unit = 2.75f

    @Test
    fun startsAndEndsAtRest() {
        val start = BubbleBounce.frame(0f, 1f, unit)
        assertEquals(0f, start.translationY, 0.001f)
        assertEquals(1f, start.scaleX, 0.001f)
        assertEquals(1f, start.scaleY, 0.001f)

        val end = BubbleBounce.frame(1f, 1f, unit)
        assertEquals(0f, end.translationY, 0.001f)
        assertEquals(1f, end.scaleX, 0.001f)
        assertEquals(1f, end.scaleY, 0.001f)
    }

    @Test
    fun risesThenSquashes() {
        // 抬起最高点：向上、拉长、变细。
        val peak = BubbleBounce.frame(0.46f, 1f, unit)
        assertTrue(peak.translationY < 0f)
        assertTrue(peak.scaleY > 1f)
        assertTrue(peak.scaleX < 1f)

        // 落地：向下、压扁、变宽。
        val squash = BubbleBounce.frame(0.72f, 1f, unit)
        assertTrue(squash.translationY > 0f)
        assertTrue(squash.scaleY < 1f)
        assertTrue(squash.scaleX > 1f)
    }

    @Test
    fun reducedAmplitudeShrinksDeformation() {
        val full = BubbleBounce.frame(0.72f, 1f, unit)
        val echo = BubbleBounce.frame(0.72f, 0.68f, unit)
        assertTrue(echo.translationY < full.translationY)
        assertTrue(echo.scaleX < full.scaleX)
        assertTrue(echo.scaleY > full.scaleY)
    }

    @Test
    fun curveStaysContinuousAcrossPhases() {
        val boundaries = floatArrayOf(0.16f, 0.46f, 0.72f, 0.88f)
        for (boundary in boundaries) {
            val left = BubbleBounce.frame(boundary - 0.0005f, 1f, unit)
            val right = BubbleBounce.frame(boundary + 0.0005f, 1f, unit)
            assertEquals(left.translationY, right.translationY, 0.05f)
            assertEquals(left.scaleX, right.scaleX, 0.001f)
            assertEquals(left.scaleY, right.scaleY, 0.001f)
        }
    }

    @Test
    fun scalesStayPositiveForWholeCycle() {
        var progress = 0f
        while (progress <= 1f) {
            val frame = BubbleBounce.frame(progress, 1f, unit)
            assertTrue(frame.scaleX > 0f)
            assertTrue(frame.scaleY > 0f)
            progress += 0.01f
        }
    }
}
