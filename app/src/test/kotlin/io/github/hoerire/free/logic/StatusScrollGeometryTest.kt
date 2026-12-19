package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.ticker.StatusScrollGeometry

class StatusScrollGeometryTest {
    @Test
    fun rowHeightMatchesTheClockWhenKnown() {
        assertEquals(30, StatusScrollGeometry.rowHeightForClock(clockHeight = 30, statusBarHeight = 40, minRow = 18))
        // 不超过状态栏高度，也不低于最小行高。
        assertEquals(40, StatusScrollGeometry.rowHeightForClock(clockHeight = 60, statusBarHeight = 40, minRow = 18))
        assertEquals(18, StatusScrollGeometry.rowHeightForClock(clockHeight = 5, statusBarHeight = 40, minRow = 18))
    }

    @Test
    fun rowHeightFallsBackToHostThenClockThenStatusBar() {
        assertEquals(36, StatusScrollGeometry.rowHeightForHost(hostHeight = 36, clockViewHeight = 28, statusBarHeight = 40, minRow = 18))
        assertEquals(28, StatusScrollGeometry.rowHeightForHost(hostHeight = 0, clockViewHeight = 28, statusBarHeight = 40, minRow = 18))
        assertEquals(40, StatusScrollGeometry.rowHeightForHost(hostHeight = 0, clockViewHeight = 0, statusBarHeight = 40, minRow = 18))
        assertEquals(40, StatusScrollGeometry.rowHeightForHost(hostHeight = 100, clockViewHeight = 28, statusBarHeight = 40, minRow = 18))
    }

    @Test
    fun rowTopAlignsWithTheClockCenter() {
        assertEquals(15, StatusScrollGeometry.centeredTop(height = 20, clockTop = 10, clockHeight = 30, hostHeight = 60, centerBias = 4))
        // 对齐后越出宿主时退到宿主内居中。
        assertEquals(24, StatusScrollGeometry.centeredTop(height = 20, clockTop = 0, clockHeight = 10, hostHeight = 60, centerBias = 4))
        // 没有时钟几何：宿主内居中；宿主还没有高度时取固定落点。
        assertEquals(24, StatusScrollGeometry.centeredTop(height = 20, clockTop = -1, clockHeight = 0, hostHeight = 60, centerBias = 4))
        assertEquals(4, StatusScrollGeometry.centeredTop(height = 20, clockTop = -1, clockHeight = 0, hostHeight = 0, centerBias = 4))
    }

    @Test
    fun hostGeometryNeedsItsOwnThresholdPerAxis() {
        assertTrue(StatusScrollGeometry.hostGeometryChanged(width = 524, height = 100, lastWidth = 500, lastHeight = 100, minWidthChange = 24, minHeightChange = 8))
        assertFalse(StatusScrollGeometry.hostGeometryChanged(width = 523, height = 100, lastWidth = 500, lastHeight = 100, minWidthChange = 24, minHeightChange = 8))
        assertTrue(StatusScrollGeometry.hostGeometryChanged(width = 500, height = 108, lastWidth = 500, lastHeight = 100, minWidthChange = 24, minHeightChange = 8))
        assertFalse(StatusScrollGeometry.hostGeometryChanged(width = 500, height = 107, lastWidth = 500, lastHeight = 100, minWidthChange = 24, minHeightChange = 8))
    }

    @Test
    fun onlyAFullyVisibleClockIsCapturable() {
        assertTrue(StatusScrollGeometry.isClockCapturable(visible = true, translationY = 0f, alpha = 1f, height = 30))
        assertFalse(StatusScrollGeometry.isClockCapturable(visible = false, translationY = 0f, alpha = 1f, height = 30))
        assertFalse(StatusScrollGeometry.isClockCapturable(visible = true, translationY = -4f, alpha = 1f, height = 30))
        assertFalse(StatusScrollGeometry.isClockCapturable(visible = true, translationY = 0f, alpha = 0.98f, height = 30))
        assertFalse(StatusScrollGeometry.isClockCapturable(visible = true, translationY = 0f, alpha = 1f, height = 0))
    }

    @Test
    fun clockTextSizeIsClampedForTheTicker() {
        assertEquals(12f, StatusScrollGeometry.clampTextSize(20f, 9f, 12f), 0f)
        assertEquals(9f, StatusScrollGeometry.clampTextSize(6f, 9f, 12f), 0f)
        assertEquals(10.5f, StatusScrollGeometry.clampTextSize(10.5f, 9f, 12f), 0f)
    }

    @Test
    fun peerIsVisibleOnlyWithEnoughAlpha() {
        assertTrue(StatusScrollGeometry.isPeerVisible(visible = true, alpha = 0.02f))
        assertFalse(StatusScrollGeometry.isPeerVisible(visible = true, alpha = 0.01f))
        assertFalse(StatusScrollGeometry.isPeerVisible(visible = false, alpha = 1f))
    }

    @Test
    fun iconFillsTheLongestEdgeAndStaysCentered() {
        val wide = StatusScrollGeometry.fitIcon(intrinsicWidth = 144, intrinsicHeight = 72, size = 72)
        assertEquals(72, wide.width)
        assertEquals(36, wide.height)
        assertEquals(0, wide.left)
        assertEquals(18, wide.top)
        assertEquals(36 * StatusScrollGeometry.ICON_CORNER_RATIO, wide.cornerRadius, 0.0001f)

        val tall = StatusScrollGeometry.fitIcon(intrinsicWidth = 50, intrinsicHeight = 100, size = 72)
        assertEquals(36, tall.width)
        assertEquals(72, tall.height)
        assertEquals(18, tall.left)
        assertEquals(0, tall.top)

        val noSize = StatusScrollGeometry.fitIcon(intrinsicWidth = 0, intrinsicHeight = -1, size = 72)
        assertEquals(72, noSize.width)
        assertEquals(72, noSize.height)
        assertEquals(0, noSize.left)
    }
}
