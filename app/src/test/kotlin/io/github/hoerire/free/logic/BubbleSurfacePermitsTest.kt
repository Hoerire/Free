package io.github.hoerire.free.logic

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.bubble.BubbleSurfacePermits

class BubbleSurfacePermitsTest {
    @Test
    fun timeoutIsPendingOnlyWhenNotSuspendedWithAPositiveDuration() {
        assertTrue(BubbleSurfacePermits.hasPendingTimeout(timeoutSuspended = false, timeoutSeconds = 3))
        assertFalse(BubbleSurfacePermits.hasPendingTimeout(timeoutSuspended = true, timeoutSeconds = 3))
        assertFalse(BubbleSurfacePermits.hasPendingTimeout(timeoutSuspended = false, timeoutSeconds = 0))
    }

    @Test
    fun onlyAnAttachedFloatingBubbleIsActive() {
        assertTrue(BubbleSurfacePermits.isFloatingActive(attached = true, dismissing = false, docked = false))
        assertFalse(BubbleSurfacePermits.isFloatingActive(attached = false, dismissing = false, docked = false))
        assertFalse(BubbleSurfacePermits.isFloatingActive(attached = true, dismissing = true, docked = false))
        assertFalse(BubbleSurfacePermits.isFloatingActive(attached = true, dismissing = false, docked = true))
    }

    @Test
    fun timeoutArmsOnlyForAnActiveFloatingBubbleWithAPendingDuration() {
        assertTrue(BubbleSurfacePermits.mayArmTimeout(true, false, false, false, 5))
        // 贴边气泡不计时。
        assertFalse(BubbleSurfacePermits.mayArmTimeout(true, false, true, false, 5))
        // 内容卡展示期间不计时。
        assertFalse(BubbleSurfacePermits.mayArmTimeout(true, false, false, true, 5))
        // 收起途中与未挂出时不计时。
        assertFalse(BubbleSurfacePermits.mayArmTimeout(true, true, false, false, 5))
        assertFalse(BubbleSurfacePermits.mayArmTimeout(false, false, false, false, 5))
        // 停留时长为零表示一直停留。
        assertFalse(BubbleSurfacePermits.mayArmTimeout(true, false, false, false, 0))
    }

    @Test
    fun motionStopsWhenDetachedDismissingOrSuppressedByTheContentCard() {
        assertTrue(BubbleSurfacePermits.isMotionAllowed(attached = true, dismissing = false, landingSuppressed = false))
        assertFalse(BubbleSurfacePermits.isMotionAllowed(attached = false, dismissing = false, landingSuppressed = false))
        assertFalse(BubbleSurfacePermits.isMotionAllowed(attached = true, dismissing = true, landingSuppressed = false))
        assertFalse(BubbleSurfacePermits.isMotionAllowed(attached = true, dismissing = false, landingSuppressed = true))
    }

    @Test
    fun breathingNeedsEveryQuietFloatingCondition() {
        fun breathe(
            continuousMotion: Boolean = true,
            attached: Boolean = true,
            dismissing: Boolean = false,
            landingSuppressed: Boolean = false,
            docked: Boolean = false,
            dimmed: Boolean = false,
            dragging: Boolean = false,
            bursting: Boolean = false,
        ) = BubbleSurfacePermits.mayBreathe(
            continuousMotion, attached, dismissing, landingSuppressed, docked, dimmed, dragging, bursting,
        )

        assertTrue(breathe())
        assertFalse(breathe(continuousMotion = false))
        assertFalse(breathe(attached = false))
        assertFalse(breathe(dismissing = true))
        assertFalse(breathe(landingSuppressed = true))
        assertFalse(breathe(docked = true))
        assertFalse(breathe(dimmed = true))
        assertFalse(breathe(dragging = true))
        assertFalse(breathe(bursting = true))
    }

    @Test
    fun landingRepeatsWithoutRegardToDraggingOrBursting() {
        fun repeatLanding(
            continuousMotion: Boolean = true,
            attached: Boolean = true,
            dismissing: Boolean = false,
            landingSuppressed: Boolean = false,
            docked: Boolean = false,
            dimmed: Boolean = false,
        ) = BubbleSurfacePermits.mayRepeatLanding(
            continuousMotion, attached, dismissing, landingSuppressed, docked, dimmed,
        )

        assertTrue(repeatLanding())
        assertFalse(repeatLanding(continuousMotion = false))
        assertFalse(repeatLanding(attached = false))
        assertFalse(repeatLanding(dismissing = true))
        assertFalse(repeatLanding(landingSuppressed = true))
        assertFalse(repeatLanding(docked = true))
        assertFalse(repeatLanding(dimmed = true))
    }
}
