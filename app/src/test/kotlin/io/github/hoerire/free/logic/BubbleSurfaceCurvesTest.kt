package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.bubble.BubbleSurfaceLandingFrame
import io.github.hoerire.free.logic.bubble.BubbleSurfaceCurves

class BubbleSurfaceCurvesTest {
    @Test
    fun clampAndLerpFollowTheEndpoints() {
        assertEquals(0f, BubbleSurfaceCurves.clamp(-1f, 0f, 1f), 0f)
        assertEquals(1f, BubbleSurfaceCurves.clamp(5f, 0f, 1f), 0f)
        assertEquals(0.5f, BubbleSurfaceCurves.clamp(0.5f, 0f, 1f), 0f)
        assertEquals(1f, BubbleSurfaceCurves.lerp(1f, 0.78f, 0f), 0f)
        assertEquals(0.78f, BubbleSurfaceCurves.lerp(1f, 0.78f, 1f), 0f)
    }

    @Test
    fun smoothEasesAtBothEnds() {
        assertEquals(0f, BubbleSurfaceCurves.smooth(0f), 0f)
        assertEquals(1f, BubbleSurfaceCurves.smooth(1f), 0f)
        assertEquals(0.5f, BubbleSurfaceCurves.smooth(0.5f), 0f)
        assertEquals(0.15625f, BubbleSurfaceCurves.smooth(0.25f), 0f)
        // 超出 0–1 的进度按端点取值。
        assertEquals(0f, BubbleSurfaceCurves.smooth(-1f), 0f)
        assertEquals(1f, BubbleSurfaceCurves.smooth(2f), 0f)
    }

    @Test
    fun backCurvesOvershootInOppositeDirections() {
        assertEquals(0f, BubbleSurfaceCurves.backIn(0f), 0f)
        assertEquals(1f, BubbleSurfaceCurves.backIn(1f), 1e-6f)
        assertTrue(BubbleSurfaceCurves.backIn(0.5f) < 0f)
        assertEquals(0f, BubbleSurfaceCurves.backOut(0f), 0f)
        assertEquals(1f, BubbleSurfaceCurves.backOut(1f), 0f)
        assertTrue(BubbleSurfaceCurves.backOut(0.5f) > 1f)
    }

    @Test
    fun restingAlphaIsHalvedWhenDocked() {
        assertEquals(1f, BubbleSurfaceCurves.restingAlpha(docked = false), 0f)
        assertEquals(0.5f, BubbleSurfaceCurves.restingAlpha(docked = true), 0f)
    }

    @Test
    fun burstFadesAfterAShortDelay() {
        assertEquals(1f, BubbleSurfaceCurves.burstAlpha(0f), 0f)
        assertEquals(1f, BubbleSurfaceCurves.burstAlpha(0.18f), 1e-6f)
        assertEquals(0.5f, BubbleSurfaceCurves.burstAlpha(0.49f), 1e-6f)
        assertEquals(0f, BubbleSurfaceCurves.burstAlpha(1f), 0f)
    }

    @Test
    fun burstScaleSwellsThenSettles() {
        assertEquals(1f, BubbleSurfaceCurves.burstScale(0f), 1e-6f)
        assertEquals(1.18f, BubbleSurfaceCurves.burstScale(0.35f), 1e-6f)
        assertEquals(1f, BubbleSurfaceCurves.burstScale(1f), 1e-6f)
    }

    @Test
    fun burstFragmentsAppearLateAndFadeWhileFlying() {
        assertEquals(0f, BubbleSurfaceCurves.burstFragmentProgress(0f), 0f)
        assertEquals(0.5f, BubbleSurfaceCurves.burstFragmentProgress(0.56f), 1e-6f)
        assertEquals(1f, BubbleSurfaceCurves.burstFragmentProgress(1f), 0f)
        assertEquals(210, BubbleSurfaceCurves.burstFragmentAlpha(0f))
        assertEquals(0, BubbleSurfaceCurves.burstFragmentAlpha(1f))
    }

    @Test
    fun burstFragmentsAreSpreadEvenlyWithAStagger() {
        assertEquals(0.0, BubbleSurfaceCurves.burstFragmentAngleRadians(0), 1e-9)
        assertEquals(Math.toRadians(38.0), BubbleSurfaceCurves.burstFragmentAngleRadians(1), 1e-9)
        assertEquals(Math.toRadians(60.0), BubbleSurfaceCurves.burstFragmentAngleRadians(2), 1e-9)
        assertEquals(Math.toRadians(98.0), BubbleSurfaceCurves.burstFragmentAngleRadians(3), 1e-9)
    }

    @Test
    fun burstFragmentSizeVariesWithTheIndex() {
        assertEquals(18f, BubbleSurfaceCurves.burstFragmentDistanceDp(0f, 0), 0f)
        assertEquals(42f, BubbleSurfaceCurves.burstFragmentDistanceDp(1f, 0), 0f)
        assertEquals(22f, BubbleSurfaceCurves.burstFragmentDistanceDp(0f, 2), 0f)
        assertEquals(46f, BubbleSurfaceCurves.burstFragmentDistanceDp(1f, 5), 0f)
        assertEquals(1.8f, BubbleSurfaceCurves.burstFragmentRadiusDp(0), 0f)
        assertEquals(3.8f, BubbleSurfaceCurves.burstFragmentRadiusDp(2), 0f)
        assertEquals(2.8f, BubbleSurfaceCurves.burstFragmentRadiusDp(4), 0f)
    }

    @Test
    fun breathingScalesAroundOne() {
        assertEquals(1f, BubbleSurfaceCurves.breathingScale(0f), 0f)
        assertEquals(1.02f, BubbleSurfaceCurves.breathingScale((Math.PI / 2).toFloat()), 1e-6f)
        assertEquals(0.98f, BubbleSurfaceCurves.breathingScale((Math.PI * 1.5).toFloat()), 1e-6f)
    }

    @Test
    fun breathingProgressLoopsWithinOnePeriod() {
        assertEquals(0f, BubbleSurfaceCurves.breathingFrameProgress(0f), 0f)
        assertEquals(0.5f, BubbleSurfaceCurves.breathingFrameProgress(Math.PI.toFloat()), 1e-6f)
        assertEquals(0f, BubbleSurfaceCurves.breathingFrameProgress(BubbleSurfaceCurves.breathingPhaseRange()), 0f)
    }

    @Test
    fun dockBreathingUsesTheDimmedBaseWhenDimmed() {
        val still = BubbleSurfaceCurves.dockBreathFrame(0f, dimmed = false)
        assertEquals(0.5f, still.alpha, 0f)
        assertEquals(1f, still.scaleX, 0f)
        assertEquals(1f, still.scaleY, 0f)

        val peak = BubbleSurfaceCurves.dockBreathFrame(0.5f, dimmed = false)
        assertEquals(0.35f, peak.alpha, 1e-6f)
        assertEquals(0.945f, peak.scaleX, 1e-6f)
        assertEquals(0.963f, peak.scaleY, 1e-6f)

        assertEquals(0.2f, BubbleSurfaceCurves.dockBreathFrame(0.5f, dimmed = true).alpha, 1e-6f)
    }

    @Test
    fun landingBouncesTwiceWithASmallerEcho() {
        assertEquals(BubbleSurfaceLandingFrame.Bounce(0f, 1f), BubbleSurfaceCurves.landingFrame(0f))
        assertEquals(BubbleSurfaceLandingFrame.Bounce(0.44f / 0.45f, 1f), BubbleSurfaceCurves.landingFrame(0.44f))
        assertEquals(BubbleSurfaceLandingFrame.Rest, BubbleSurfaceCurves.landingFrame(0.45f))
        assertEquals(BubbleSurfaceLandingFrame.Bounce(0f, 0.68f), BubbleSurfaceCurves.landingFrame(0.52f))
        assertEquals(BubbleSurfaceLandingFrame.Rest, BubbleSurfaceCurves.landingFrame(0.91f))
        assertEquals(BubbleSurfaceLandingFrame.Rest, BubbleSurfaceCurves.landingFrame(1f))

        val echo = BubbleSurfaceCurves.landingFrame(0.715f) as BubbleSurfaceLandingFrame.Bounce
        assertEquals(0.5f, echo.progress, 1e-6f)
        assertEquals(0.68f, echo.amplitude, 0f)
    }

    @Test
    fun iconCrossfadeHandsOverFromOutgoingToIncoming() {
        val start = BubbleSurfaceCurves.iconCrossfade(0f)
        assertEquals(1f, start.outgoingAlpha, 0f)
        assertEquals(1f, start.outgoingScale, 0f)
        assertEquals(0f, start.incomingAlpha, 0f)
        assertEquals(0.78f, start.incomingScale, 0f)

        val end = BubbleSurfaceCurves.iconCrossfade(1f)
        assertEquals(0f, end.outgoingAlpha, 0f)
        assertEquals(0.78f, end.outgoingScale, 0f)
        assertEquals(1f, end.incomingAlpha, 0f)
        assertEquals(1f, end.incomingScale, 0f)

        val middle = BubbleSurfaceCurves.iconCrossfade(0.5f)
        assertEquals(0.5f, middle.outgoingAlpha, 1e-6f)
        assertEquals(0.5f, middle.incomingAlpha, 1e-6f)
        assertEquals(0.89f, middle.outgoingScale, 1e-6f)
        assertEquals(0.89f, middle.incomingScale, 1e-6f)
    }

    @Test
    fun stackBadgeScaleCollapsesWhenExpandedAndRestoresWhenCollapsed() {
        assertEquals(0f, BubbleSurfaceCurves.stackBadgeScale(start = 1f, expanded = true, progress = 1f), 1e-6f)
        assertEquals(1f, BubbleSurfaceCurves.stackBadgeScale(start = 1f, expanded = true, progress = 0f), 0f)
        assertEquals(1f, BubbleSurfaceCurves.stackBadgeScale(start = 0f, expanded = false, progress = 1f), 1e-6f)
        assertEquals(0f, BubbleSurfaceCurves.stackBadgeScale(start = 0f, expanded = false, progress = 0f), 0f)
    }

    @Test
    fun stackBadgeScaleIsCapped() {
        assertEquals(1.18f, BubbleSurfaceCurves.stackBadgeScale(start = 2f, expanded = true, progress = 0f), 0f)
        assertEquals(0f, BubbleSurfaceCurves.stackBadgeScale(start = -1f, expanded = true, progress = 0f), 0f)
    }
}
