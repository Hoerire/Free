package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Test
import io.github.hoerire.free.logic.window.FloatHandleBarGeometry

class FloatHandleBarGeometryTest {

    private val density = 3.5f  // 本机 1272x2800 / density 3.5

    @Test
    fun barIsFourDpWide() {
        assertEquals(14, FloatHandleBarGeometry.barWidthPx(density))
    }

    @Test
    fun edgeIsEightDp() {
        assertEquals(28, FloatHandleBarGeometry.edgePx(density))
    }

    @Test
    fun lowDensityBarKeepsAtLeastOnePixel() {
        assertEquals(1, FloatHandleBarGeometry.barWidthPx(0.1f))
    }

    @Test
    fun leftBarSitsAtEdgeGap() {
        assertEquals(28, FloatHandleBarGeometry.x(0, 1272, 14, 28))
    }

    @Test
    fun rightBarSitsAtEdgeGap() {
        // 1272 - 28 - 14 = 1230；容器右沿正好离屏幕右侧 28px(8dp)。
        assertEquals(1230, FloatHandleBarGeometry.x(1, 1272, 14, 28))
    }

    @Test
    fun landscapeRightBarUsesCurrentScreenWidth() {
        assertEquals(2758, FloatHandleBarGeometry.x(1, 2800, 14, 28))
    }

    @Test
    fun unknownSideFallsBackToRight() {
        assertEquals(1230, FloatHandleBarGeometry.x(7, 1272, 14, 28))
    }
}
