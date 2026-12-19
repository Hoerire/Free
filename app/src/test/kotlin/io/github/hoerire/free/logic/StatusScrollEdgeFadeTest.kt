package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.ticker.StatusScrollEdgeFade

class StatusScrollEdgeFadeTest {
    private val clipWidth = 300f
    private val maxFade = 30f

    @Test
    fun shortTextNeverFades() {
        assertNull(StatusScrollEdgeFade.widths(needsScroll = false, fullWidth = 200f, offsetX = 0f, clipWidth = clipWidth, maxFade = maxFade))
    }

    @Test
    fun longTextFadesOnTheRightBeforeScrollingStarts() {
        val widths = StatusScrollEdgeFade.widths(needsScroll = true, fullWidth = 1000f, offsetX = 0f, clipWidth = clipWidth, maxFade = maxFade)
        assertNotNull(widths)
        assertEquals(0f, widths!!.left, 0f)
        assertEquals(maxFade, widths.right, 0f)
    }

    @Test
    fun leftFadeAppearsOnceTextHasScrolledOut() {
        val widths = StatusScrollEdgeFade.widths(needsScroll = true, fullWidth = 1000f, offsetX = -1f, clipWidth = clipWidth, maxFade = maxFade)
        assertEquals(maxFade, widths!!.left, 0f)
        assertEquals(maxFade, widths.right, 0f)
    }

    @Test
    fun rightFadeDisappearsWhenTheTailIsInsideTheViewport() {
        // 尾部恰好不再伸出右界时右端不渐隐；已经滚出一段，左端仍然渐隐。
        val atEdge = StatusScrollEdgeFade.widths(needsScroll = true, fullWidth = 1000f, offsetX = -700f, clipWidth = clipWidth, maxFade = maxFade)
        assertEquals(0f, atEdge!!.right, 0f)
        assertEquals(maxFade, atEdge.left, 0f)
        val beyond = StatusScrollEdgeFade.widths(needsScroll = true, fullWidth = 1000f, offsetX = -699f, clipWidth = clipWidth, maxFade = maxFade)
        assertEquals(maxFade, beyond!!.right, 0f)
    }

    @Test
    fun unmeasuredLongTextKeepsTheRightFade() {
        val widths = StatusScrollEdgeFade.widths(needsScroll = true, fullWidth = Float.MAX_VALUE, offsetX = -900f, clipWidth = clipWidth, maxFade = maxFade)
        assertEquals(maxFade, widths!!.left, 0f)
        assertEquals(maxFade, widths.right, 0f)
    }

    @Test
    fun shaderIsReusedWithinTolerance() {
        val current = StatusScrollEdgeFade.Signature(viewWidth = 300, left = 0f, right = 30f, color = -1)
        assertTrue(StatusScrollEdgeFade.canReuseShader(current, current))
        val near = StatusScrollEdgeFade.Signature(viewWidth = 300, left = 0f, right = 35.9f, color = -1)
        assertTrue(StatusScrollEdgeFade.canReuseShader(near, current))
        val far = StatusScrollEdgeFade.Signature(viewWidth = 300, left = 0f, right = 36.1f, color = -1)
        assertFalse(StatusScrollEdgeFade.canReuseShader(far, current))
        assertFalse(StatusScrollEdgeFade.canReuseShader(current.copy(color = -16777216), current))
        assertFalse(StatusScrollEdgeFade.canReuseShader(current.copy(viewWidth = 301), current))
        assertFalse(StatusScrollEdgeFade.canReuseShader(null, current))
    }
}
