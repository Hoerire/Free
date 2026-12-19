package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.bubble.BubbleSurfaceDragLanding
import io.github.hoerire.free.logic.bubble.BubbleSurfacePixelBounds
import io.github.hoerire.free.logic.bubble.BubbleSurfaceGeometry

class BubbleSurfaceGeometryTest {
    /** 1dp = 3px，便于把 dp 阈值换算成整数像素。 */
    private val density = 3f

    /** 1080×2400 的屏幕，上下各有一条系统栏，气泡窗口边长 276px。 */
    private fun range() = BubbleSurfaceGeometry.windowRange(
        displayWidth = 1080,
        displayHeight = 2400,
        insetLeft = 0,
        insetRight = 0,
        insetTop = 80,
        insetBottom = 60,
        windowSize = 276,
        density = density,
    )

    @Test
    fun dpRoundsHalfUp() {
        assertEquals(24, BubbleSurfaceGeometry.dpToPx(8f, density))
        assertEquals(36, BubbleSurfaceGeometry.dpToPx(12f, density))
        assertEquals(3, BubbleSurfaceGeometry.dpToPx(2.5f, 1f))
    }

    @Test
    fun windowRangeKeepsMarginsInsideTheSystemBars() {
        val range = range()
        // 左右与上侧各留 8dp（24px）。
        assertEquals(24, range.visibleLeft)
        assertEquals(1080 - 276 - 24, range.visibleRight)
        assertEquals(80 + 24, range.safeTop)
        // 下侧留 12dp（36px）。
        assertEquals(2400 - 60 - 276 - 36, range.safeBottom)
    }

    @Test
    fun windowRangeRemovesSideInsetsToo() {
        val range = BubbleSurfaceGeometry.windowRange(1080, 2400, 30, 40, 80, 60, 276, density)
        assertEquals(30 + 24, range.visibleLeft)
        assertEquals(1080 - 40 - 276 - 24, range.visibleRight)
    }

    @Test
    fun rangeLengthNeverGoesNegative() {
        assertEquals(756, BubbleSurfaceGeometry.rangeLength(24, 780))
        assertEquals(0, BubbleSurfaceGeometry.rangeLength(780, 24))
    }

    @Test
    fun percentOriginStartsFromTheRangeStart() {
        // 756 × 88% = 665.28，四舍五入为 665。
        assertEquals(24 + 665, BubbleSurfaceGeometry.percentOrigin(24, 756, 88))
    }

    @Test
    fun configuredPercentIsNotClamped() {
        assertEquals(24 + 1134, BubbleSurfaceGeometry.percentOrigin(24, 756, 150))
    }

    @Test
    fun persistedPercentIsClampedToTheRange() {
        assertEquals(24, BubbleSurfaceGeometry.clampedPercentOrigin(24, 756, -5))
        assertEquals(24 + 665, BubbleSurfaceGeometry.clampedPercentOrigin(24, 756, 88))
        assertEquals(780, BubbleSurfaceGeometry.clampedPercentOrigin(24, 756, 150))
    }

    @Test
    fun positionPercentClampsOnlyTheHorizontalAxis() {
        val range = range()
        val inside = BubbleSurfaceGeometry.positionPercent(689, 2000, range)
        assertEquals(88, inside.x)
        assertEquals(99, inside.y)

        val outside = BubbleSurfaceGeometry.positionPercent(5000, 5000, range)
        assertEquals(100, outside.x)
        assertEquals(254, outside.y)
    }

    @Test
    fun clampToIntKeepsTheWindowInsideTheRange() {
        assertEquals(780, BubbleSurfaceGeometry.clampToInt(5000, 24, 780))
        assertEquals(24, BubbleSurfaceGeometry.clampToInt(-10, 24, 780))
        assertEquals(300, BubbleSurfaceGeometry.clampToInt(300, 24, 780))
    }

    @Test
    fun dragXAllowsHalfAWindowOffScreen() {
        assertEquals(150, BubbleSurfaceGeometry.dragX(100, 50f, 276, 1080))
        assertEquals(-138, BubbleSurfaceGeometry.dragX(100, -500f, 276, 1080))
        assertEquals(1080 - 138, BubbleSurfaceGeometry.dragX(100, 2000f, 276, 1080))
    }

    @Test
    fun dragYStaysInsideTheSafeRange() {
        assertEquals(600, BubbleSurfaceGeometry.dragY(500, 100f, 104, 2028))
        assertEquals(104, BubbleSurfaceGeometry.dragY(500, -1000f, 104, 2028))
        assertEquals(2028, BubbleSurfaceGeometry.dragY(500, 5000f, 104, 2028))
    }

    @Test
    fun centeredResizeOffsetIsHalfOfTheSizeChange() {
        assertEquals(46, BubbleSurfaceGeometry.centeredResizeOffset(276, 368))
        assertEquals(-46, BubbleSurfaceGeometry.centeredResizeOffset(368, 276))
        assertEquals(0, BubbleSurfaceGeometry.centeredResizeOffset(276, 276))
    }

    @Test
    fun bottomDismissBandStarts52DpAboveTheSafeBottom() {
        assertEquals(2028 - 156, BubbleSurfaceGeometry.bottomDismissLimit(2028, density))
    }

    @Test
    fun landingDocksOnlyWhenAnEdgeIsWithinReachAndDockingIsAllowed() {
        val limit = 1872
        assertEquals(
            BubbleSurfaceDragLanding.Dock(1),
            BubbleSurfaceGeometry.dragLanding(windowY = 1000, releaseEdge = 1, dockingAllowed = true, bottomDismissLimit = limit),
        )
        assertEquals(
            BubbleSurfaceDragLanding.StayFloating,
            BubbleSurfaceGeometry.dragLanding(windowY = 1000, releaseEdge = 1, dockingAllowed = false, bottomDismissLimit = limit),
        )
        assertEquals(
            BubbleSurfaceDragLanding.StayFloating,
            BubbleSurfaceGeometry.dragLanding(windowY = 1000, releaseEdge = null, dockingAllowed = true, bottomDismissLimit = limit),
        )
    }

    @Test
    fun bottomDismissBandTakesPrecedenceOverDocking() {
        val limit = 1872
        assertEquals(
            BubbleSurfaceDragLanding.DismissToBottom,
            BubbleSurfaceGeometry.dragLanding(windowY = limit, releaseEdge = -1, dockingAllowed = true, bottomDismissLimit = limit),
        )
        assertEquals(
            BubbleSurfaceDragLanding.Dock(-1),
            BubbleSurfaceGeometry.dragLanding(windowY = limit - 1, releaseEdge = -1, dockingAllowed = true, bottomDismissLimit = limit),
        )
    }

    @Test
    fun imeCountsAsVisibleOnlyWhenItIsTallEnough() {
        assertTrue(BubbleSurfaceGeometry.isImeVisible(reportedVisible = true, imeInsetBottom = 150, density = density))
        assertFalse(BubbleSurfaceGeometry.isImeVisible(reportedVisible = true, imeInsetBottom = 144, density = density))
        assertFalse(BubbleSurfaceGeometry.isImeVisible(reportedVisible = false, imeInsetBottom = 900, density = density))
    }

    @Test
    fun imeAvoidanceLiftsTheWindowAboveTheKeyboardButNotAboveTheSafeTop() {
        // 已经在面板之上：保持不动。
        assertEquals(500, BubbleSurfaceGeometry.imeAvoidY(500, 1500, 276, 104, density))
        // 上移到面板上沿之上并留出 12dp。
        assertEquals(1500 - 276 - 36, BubbleSurfaceGeometry.imeAvoidY(1500, 1500, 276, 104, density))
        // 面板上沿以上放不下整个窗口：只抬到可取范围的上界。
        assertEquals(104, BubbleSurfaceGeometry.imeAvoidY(1500, 400, 276, 104, density))
    }

    @Test
    fun badgeDirectionIsAUnitVectorAlongTheOffset() {
        val direction = BubbleSurfaceGeometry.badgeDirection(13.5f, 14.5f)
        assertEquals(1f, Math.hypot(direction.x.toDouble(), direction.y.toDouble()).toFloat(), 1e-6f)
        assertEquals(13.5f / 14.5f, direction.x / direction.y, 1e-6f)
        assertTrue(direction.x > 0f && direction.y > 0f)
    }

    @Test
    fun mirroredOffsetFlipsWhenDockedToTheRight() {
        assertEquals(112f, BubbleSurfaceGeometry.mirroredOffset(46f, 66f, dockedRight = false), 0f)
        assertEquals(-20f, BubbleSurfaceGeometry.mirroredOffset(46f, 66f, dockedRight = true), 0f)
    }

    @Test
    fun fittedBoundsKeepsTheAspectRatioInsideTheBox() {
        // 宽图以宽度为准，上下居中。
        assertEquals(
            BubbleSurfacePixelBounds(0, 5, 20, 15),
            BubbleSurfaceGeometry.fittedBounds(100, 50, 0f, 0f, 20f, 20f),
        )
        // 高图以高度为准，左右居中。
        assertEquals(
            BubbleSurfacePixelBounds(5, 0, 15, 20),
            BubbleSurfaceGeometry.fittedBounds(50, 100, 0f, 0f, 20f, 20f),
        )
    }

    @Test
    fun fittedBoundsFillsTheBoxWhenTheDrawableHasNoIntrinsicSize() {
        val expected = BubbleSurfacePixelBounds(3, 4, 13, 14)
        assertEquals(expected, BubbleSurfaceGeometry.fittedBounds(0, 0, 2.5f, 3.5f, 12.5f, 13.5f))
        assertEquals(expected, BubbleSurfaceGeometry.fittedBounds(-1, 10, 2.5f, 3.5f, 12.5f, 13.5f))
    }
}
