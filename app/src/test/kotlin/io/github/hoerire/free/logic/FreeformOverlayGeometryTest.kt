package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.radial.FreeformOverlayGeometry

class FreeformOverlayGeometryTest {
    @Test
    fun systemNavigationBarHeightGetsAMarginOnTop() {
        // 余量单独取整后再相加：50 + (4 × 3.5 → 14)。
        assertEquals(64, FreeformOverlayGeometry.bottomGestureInsetPx(50, 3.5f))
        // 余量先截断：50 + (4 × 2.3 → 9)，不是 54 × 2.3。
        assertEquals(59, FreeformOverlayGeometry.bottomGestureInsetPx(50, 2.3f))
    }

    @Test
    fun missingSystemHeightFallsBackToFixedDp() {
        assertEquals(120, FreeformOverlayGeometry.bottomGestureInsetPx(0, 3f))
    }

    private val height = 2400f
    private val inset = 100f
    private val fraction = 0.5f

    @Test
    fun touchesInsideTheMenuRegionAreLeftToTheTouchWindow() {
        // 菜单区域：高度下限 2400 - 100 - 1200 = 1100，上限 2300。
        assertTrue(FreeformOverlayGeometry.inMenuRegion(1100f, height, inset, fraction))
        assertTrue(FreeformOverlayGeometry.inMenuRegion(2299f, height, inset, fraction))
    }

    @Test
    fun touchesAboveTheMenuAndInTheGestureStripCloseTheMenu() {
        assertFalse(FreeformOverlayGeometry.inMenuRegion(1099f, height, inset, fraction))
        // 底部手势区：从底部上滑是离开当前界面，挂起的菜单必须随之收起。
        assertFalse(FreeformOverlayGeometry.inMenuRegion(2300f, height, inset, fraction))
    }
}
