package io.github.hoerire.free.logic

import io.github.hoerire.free.gesture.CornerGestureEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.radial.FreeformPilferVerdict
import io.github.hoerire.free.logic.radial.FreeformPilferGate

class FreeformPilferGateTest {
    private val width = 1000f

    @Test
    fun tinyMovementIsHeldForThisFrame() {
        assertEquals(
            FreeformPilferVerdict.HoldForMove,
            FreeformPilferGate.evaluate(20f, 2700f, 23f, 2697f, width),
        )
    }

    @Test
    fun steepUpwardSwipeIsLeftToTheSystem() {
        // inward 10、upward 40：超过 3 倍，属于回桌面或迷你窗的上滑。
        assertEquals(
            FreeformPilferVerdict.YieldVertical,
            FreeformPilferGate.evaluate(20f, 2700f, 30f, 2660f, width),
        )
    }

    @Test
    fun pureHorizontalDragIsLeftToTheApp() {
        // inward 40、upward 0：进度条与横向列表的拖动。
        assertEquals(
            FreeformPilferVerdict.YieldHorizontal,
            FreeformPilferGate.evaluate(20f, 2700f, 60f, 2700f, width),
        )
        // 低于菜单引擎的最小斜向比例同样不抢。
        assertEquals(
            FreeformPilferVerdict.YieldHorizontal,
            FreeformPilferGate.evaluate(20f, 2700f, 60f, 2691f, width),
        )
    }

    @Test
    fun diagonalInwardPushTakesTheStreamOnTheLeftSide() {
        val verdict = FreeformPilferGate.evaluate(20f, 2700f, 40f, 2690f, width)
        assertTrue(verdict is FreeformPilferVerdict.Take)
        verdict as FreeformPilferVerdict.Take
        assertTrue(verdict.leftSide)
        assertEquals(22.36f, verdict.movedPx, 0.01f)
    }

    @Test
    fun inwardDirectionIsReversedOnTheRightSide() {
        // 右下角起手：向左移动才是向内。
        assertTrue(FreeformPilferGate.evaluate(980f, 2700f, 960f, 2690f, width) is FreeformPilferVerdict.Take)
        assertFalse(FreeformPilferGate.evaluate(980f, 2700f, 1000f, 2690f, width) is FreeformPilferVerdict.Take)
    }

    @Test
    fun ratioMatchesTheGestureEngine() {
        assertEquals(CornerGestureEngine.VERTICAL_UPWARD_RATIO, FreeformPilferGate.VERTICAL_ABORT_RATIO)
    }
}
