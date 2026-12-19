package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.bubble.BubbleSurfaceGeometry
import io.github.hoerire.free.logic.bubble.BubbleSurfaceSwipe
import io.github.hoerire.free.logic.bubble.BubbleSurfaceGestureRules

class BubbleSurfaceGestureRulesTest {
    /** 1dp = 3px，便于把 dp 阈值换算成整数像素。 */
    private val density = 3f

    @Test
    fun thresholdsAreExpressedInDp() {
        assertEquals(66, BubbleSurfaceGeometry.dpToPx(BubbleSurfaceGestureRules.EXPAND_SWIPE_DP, density))
        assertEquals(240, BubbleSurfaceGeometry.dpToPx(BubbleSurfaceGestureRules.FLICK_MIN_DP, density))
        assertEquals(120, BubbleSurfaceGeometry.dpToPx(BubbleSurfaceGestureRules.QUICK_DISMISS_MIN_DP, density))
        assertEquals(1350, BubbleSurfaceGeometry.dpToPx(BubbleSurfaceGestureRules.QUICK_DISMISS_MIN_VELOCITY, density))
        assertEquals(114, BubbleSurfaceGeometry.dpToPx(BubbleSurfaceGestureRules.SWIPE_THRESHOLD_DP, density))
        assertEquals(450L, BubbleSurfaceGestureRules.LONG_PRESS_DELAY_MS)
    }

    @Test
    fun dragStartsOnlyBeyondTheTouchSlop() {
        assertFalse(BubbleSurfaceGestureRules.isDragStart(3f, 4f, touchSlopPx = 5))
        assertTrue(BubbleSurfaceGestureRules.isDragStart(3.1f, 4f, touchSlopPx = 5))
    }

    @Test
    fun coreTouchIncludesTheMarginAroundTheCore() {
        assertTrue(BubbleSurfaceGestureRules.isInsideTouchRadius(3f, 4f, touchRadiusPx = 5f))
        assertFalse(BubbleSurfaceGestureRules.isInsideTouchRadius(4f, 4f, touchRadiusPx = 5f))
    }

    @Test
    fun expandSwipeNeedsALongPressAndAClearlyVerticalUpwardMovement() {
        // 22dp = 66px，位移须超过它。
        val upward = -67f
        assertTrue(
            BubbleSurfaceGestureRules.isExpandSwipe(
                longPressHandled = true, dragging = false, distanceX = 0f, distanceY = upward, density = density,
            ),
        )
        assertFalse(
            BubbleSurfaceGestureRules.isExpandSwipe(
                longPressHandled = false, dragging = false, distanceX = 0f, distanceY = upward, density = density,
            ),
        )
        assertFalse(
            BubbleSurfaceGestureRules.isExpandSwipe(
                longPressHandled = true, dragging = true, distanceX = 0f, distanceY = upward, density = density,
            ),
        )
        // 位移刚好等于阈值，或横向占比过高。
        assertFalse(
            BubbleSurfaceGestureRules.isExpandSwipe(
                longPressHandled = true, dragging = false, distanceX = 0f, distanceY = -66f, density = density,
            ),
        )
        assertFalse(
            BubbleSurfaceGestureRules.isExpandSwipe(
                longPressHandled = true, dragging = false, distanceX = 100f, distanceY = -100f, density = density,
            ),
        )
    }

    @Test
    fun flickNeedsElapsedTimeDistanceAndVerticalDirection() {
        // 80dp = 240px，位移须超过它。
        val vertical = -241f
        assertTrue(releaseSwipe(elapsedMs = 220L, distanceX = 0f, distanceY = vertical, velocityY = 0f))
        assertFalse(releaseSwipe(elapsedMs = 221L, distanceX = 0f, distanceY = vertical, velocityY = 0f))
        assertFalse(releaseSwipe(elapsedMs = 220L, distanceX = 0f, distanceY = -240f, velocityY = 0f))
        assertFalse(releaseSwipe(elapsedMs = 220L, distanceX = 200f, distanceY = vertical, velocityY = 0f))
    }

    @Test
    fun quickDownDismissesAFastShortSwipe() {
        val velocity = 1350f
        assertTrue(releaseSwipe(elapsedMs = 900L, distanceX = 200f, distanceY = 241f, velocityY = velocity))
        // 速度不足、行程不足 40dp、横向占比过高、方向向上：都不收起。
        assertFalse(releaseSwipe(elapsedMs = 900L, distanceX = 200f, distanceY = 241f, velocityY = 1349f))
        assertFalse(releaseSwipe(elapsedMs = 900L, distanceX = 200f, distanceY = 119f, velocityY = velocity))
        assertFalse(releaseSwipe(elapsedMs = 900L, distanceX = 300f, distanceY = 241f, velocityY = velocity))
        assertFalse(releaseSwipe(elapsedMs = 900L, distanceX = 200f, distanceY = -241f, velocityY = velocity))
    }

    @Test
    fun slowLongDragIsNotASwipe() {
        assertFalse(releaseSwipe(elapsedMs = 1000L, distanceX = 0f, distanceY = 600f, velocityY = 0f))
    }

    @Test
    fun swipeThresholdSeparatesTapFromSwipe() {
        assertNull(BubbleSurfaceGestureRules.swipeOf(10f, -113f, density))
        assertEquals(BubbleSurfaceSwipe.ToEdge(-1), BubbleSurfaceGestureRules.swipeOf(-200f, 50f, density))
        assertEquals(BubbleSurfaceSwipe.ToEdge(1), BubbleSurfaceGestureRules.swipeOf(115f, 0f, density))
        assertEquals(BubbleSurfaceSwipe.Vertical(up = true), BubbleSurfaceGestureRules.swipeOf(20f, -200f, density))
        assertEquals(BubbleSurfaceSwipe.Vertical(up = false), BubbleSurfaceGestureRules.swipeOf(20f, 200f, density))
    }

    private fun releaseSwipe(elapsedMs: Long, distanceX: Float, distanceY: Float, velocityY: Float): Boolean =
        BubbleSurfaceGestureRules.isReleaseSwipe(
            elapsedMs = elapsedMs,
            distanceX = distanceX,
            distanceY = distanceY,
            velocityY = velocityY,
            density = density,
        )
}
