package io.github.hoerire.free.logic

import io.github.hoerire.free.gesture.ScreenRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.window.OutsideTapCloseBottomStrip

class OutsideTapCloseBottomStripTest {

    private val window = ScreenRect(0, 0, 1000, 2000)

    @Test
    fun `横条命中带是底部三十二dp并去掉两侧各百分之十五`() {
        // 密度 1：横条顶 1968；水平范围 [150-6, 850+6]。
        assertTrue(OutsideTapCloseBottomStrip.contains(500f, 1990f, window, 1f))
        assertTrue(OutsideTapCloseBottomStrip.contains(144f, 1990f, window, 1f))
        assertTrue(OutsideTapCloseBottomStrip.contains(856f, 1990f, window, 1f))
        assertTrue(OutsideTapCloseBottomStrip.contains(500f, 1968f, window, 1f))
        assertTrue(OutsideTapCloseBottomStrip.contains(500f, 2006f, window, 1f))
    }

    @Test
    fun `窗口下沿的左右角与横条上方不算横条`() {
        assertFalse(OutsideTapCloseBottomStrip.contains(100f, 1990f, window, 1f))
        assertFalse(OutsideTapCloseBottomStrip.contains(143.9f, 1990f, window, 1f))
        assertFalse(OutsideTapCloseBottomStrip.contains(856.1f, 1990f, window, 1f))
        assertFalse(OutsideTapCloseBottomStrip.contains(900f, 1990f, window, 1f))
        assertFalse(OutsideTapCloseBottomStrip.contains(500f, 1967.9f, window, 1f))
        assertFalse(OutsideTapCloseBottomStrip.contains(500f, 2006.1f, window, 1f))
    }

    @Test
    fun `命中带随密度缩放`() {
        // 密度 3：横条高 96、放宽 18；水平范围 [150-18, 850+18]。
        assertTrue(OutsideTapCloseBottomStrip.contains(500f, 1950f, window, 3f))
        assertTrue(OutsideTapCloseBottomStrip.contains(132f, 1950f, window, 3f))
        assertFalse(OutsideTapCloseBottomStrip.contains(131.9f, 1950f, window, 3f))
        assertFalse(OutsideTapCloseBottomStrip.contains(500f, 1903.9f, window, 3f))
        assertTrue(OutsideTapCloseBottomStrip.contains(500f, 2018f, window, 3f))
    }

    @Test
    fun `侧边留白按整数除法计算`() {
        val narrow = ScreenRect(0, 0, 999, 100)
        // 999 × 15 / 100 = 149。
        assertTrue(OutsideTapCloseBottomStrip.contains(143f, 90f, narrow, 1f))
        assertFalse(OutsideTapCloseBottomStrip.contains(142.9f, 90f, narrow, 1f))
    }

    @Test
    fun `空窗口没有横条`() {
        assertFalse(OutsideTapCloseBottomStrip.contains(500f, 1990f, ScreenRect(10, 10, 10, 20), 1f))
        assertFalse(OutsideTapCloseBottomStrip.contains(500f, 1990f, ScreenRect(0, 2000, 1000, 1000), 1f))
    }

    @Test
    fun `按在横条上且位移与时长都很短的抬手算点击`() {
        assertTrue(tap(heldMs = 400L, upX = 502f, upY = 1989f))
    }

    @Test
    fun `换了窗口或按住过久不算点击且不读取窗口`() {
        var reads = 0
        val readWindow = { reads++; window }
        assertFalse(OutsideTapCloseBottomStrip.isTap(false, 10L, 500f, 1990f, 500f, 1990f, readWindow) { 1f })
        assertFalse(OutsideTapCloseBottomStrip.isTap(true, 401L, 500f, 1990f, 500f, 1990f, readWindow) { 1f })
        assertFalse(OutsideTapCloseBottomStrip.isTap(true, Long.MAX_VALUE, 500f, 1990f, 500f, 1990f, readWindow) { 1f })
        assertEquals(0, reads)
        assertTrue(OutsideTapCloseBottomStrip.isTap(true, 400L, 500f, 1990f, 500f, 1990f, readWindow) { 1f })
        assertEquals(1, reads)
    }

    @Test
    fun `按下点或抬手点不在横条内不算点击`() {
        assertFalse(tap(downX = 100f, downY = 1990f))
        assertFalse(tap(upX = 100f, upY = 1990f))
        assertFalse(tap(downY = 1500f))
        assertFalse(tap(upY = 1500f))
    }

    @Test
    fun `向上位移超过四dp按上滑处理不算点击`() {
        assertFalse(tap(upY = 1985.9f))
        assertTrue(tap(upY = 1986f))
        assertFalse(tap(upY = 1980f))
    }

    @Test
    fun `位移超过八dp按滑动处理不算点击`() {
        assertFalse(tap(upX = 508.1f))
        assertTrue(tap(upX = 508f))
        assertFalse(tap(upX = 480f, upY = 1985f))
    }

    @Test
    fun `取不到可见边界不算点击`() {
        var reads = 0
        val result = OutsideTapCloseBottomStrip.isTap(true, 10L, 500f, 1990f, 500f, 1990f, { reads++; null }) { 1f }
        assertFalse(result)
        assertEquals(1, reads)
    }

    private fun tap(
        heldMs: Long = 10L,
        downX: Float = 500f,
        downY: Float = 1990f,
        upX: Float = 500f,
        upY: Float = 1990f,
    ): Boolean =
        OutsideTapCloseBottomStrip.isTap(
            sameWindow = true,
            heldMs = heldMs,
            downX = downX,
            downY = downY,
            upX = upX,
            upY = upY,
            window = { window },
            density = { 1f },
        )
}
