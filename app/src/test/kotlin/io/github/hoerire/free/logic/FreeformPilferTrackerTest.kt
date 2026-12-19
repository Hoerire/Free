package io.github.hoerire.free.logic

import io.github.hoerire.free.gesture.CornerGestureConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.radial.FreeformPointerSample
import io.github.hoerire.free.logic.radial.FreeformPilferDecision
import io.github.hoerire.free.logic.radial.FreeformPilferTracker

class FreeformPilferTrackerTest {
    private val config =
        CornerGestureConfig(
            displayWidth = 1000f,
            displayHeight = 2800f,
            triggerRadius = 100f,
            inwardThreshold = 14f,
            upwardThreshold = 4f,
            reverseTolerance = 8f,
            leftEnabled = true,
            rightEnabled = true,
        )

    private fun sample(x: Float, y: Float) = FreeformPointerSample(0, 1, x, y)

    @Test
    fun moveWithoutABeginningHoldsWithoutReadingThePosition() {
        val tracker = FreeformPilferTracker()
        assertEquals(FreeformPilferDecision.Hold, tracker.move { error("没有进行中的判定，不应读取位置") })

        tracker.begin(0, 20f, 2750f, config)
        tracker.reset()
        assertEquals(FreeformPilferDecision.Hold, tracker.move { error("判定作废后不应读取位置") })
    }

    @Test
    fun diagonalInwardPushTakesTheStreamWithTheOriginalTouchPoint() {
        val tracker = FreeformPilferTracker()
        tracker.begin(0, 20f, 2750f, config)
        var reads = 0
        val decision = tracker.move { reads++; sample(40f, 2740f) }
        // 结论带回原始落点：重发的按下到达时用它直接激活菜单。
        decision as FreeformPilferDecision.TakeAtFirstMove
        assertTrue(decision.leftSide)
        assertEquals(22.36f, decision.movedPx, 0.01f)
        assertEquals(20f, decision.originX, 0f)
        assertEquals(2750f, decision.originY, 0f)
        assertEquals(1, reads)
    }

    @Test
    fun rightCornerReversesTheInwardDirection() {
        val tracker = FreeformPilferTracker()
        tracker.begin(0, 980f, 2750f, config)
        val outward = tracker.move { sample(1000f, 2740f) }
        assertEquals(FreeformPilferDecision.Hold, outward)
        val inward = tracker.move { sample(960f, 2740f) } as FreeformPilferDecision.TakeAtFirstMove
        assertFalse(inward.leftSide)
        assertEquals(980f, inward.originX, 0f)
    }

    @Test
    fun insufficientMovementIsHeldAndJudgedAgainOnTheNextFrame() {
        val tracker = FreeformPilferTracker()
        tracker.begin(0, 20f, 2750f, config)
        // 位移过小、偏上、过于水平都只让这一帧，不弃权整条手势。
        assertEquals(FreeformPilferDecision.Hold, tracker.move { sample(23f, 2747f) })
        assertEquals(FreeformPilferDecision.Hold, tracker.move { sample(30f, 2710f) })
        assertEquals(FreeformPilferDecision.Hold, tracker.move { sample(60f, 2750f) })
        assertTrue(tracker.move { sample(40f, 2740f) } is FreeformPilferDecision.TakeAtFirstMove)
    }

    @Test
    fun pressOutsideTheCornerFallsBackToTheEngineJudgement() {
        val tracker = FreeformPilferTracker()
        tracker.begin(0, 500f, 1400f, config)
        // 判定实例没有跟踪角区内的按下：位置照常读取，结论始终是不抢流。
        assertEquals(FreeformPilferDecision.Hold, tracker.move { sample(560f, 1340f) })
        assertEquals(FreeformPilferDecision.Hold, tracker.move { sample(660f, 1240f) })
    }

    @Test
    fun aNewPressReplacesThePreviousJudgement() {
        val tracker = FreeformPilferTracker()
        tracker.begin(0, 500f, 1400f, config)
        assertEquals(FreeformPilferDecision.Hold, tracker.move { sample(560f, 1340f) })

        tracker.begin(0, 20f, 2750f, config)
        val decision = tracker.move { sample(40f, 2740f) } as FreeformPilferDecision.TakeAtFirstMove
        assertEquals(20f, decision.originX, 0f)
        assertEquals(2750f, decision.originY, 0f)
    }
}
