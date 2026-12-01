package io.github.hoerire.free.bubble

import org.junit.Assert.assertEquals
import org.junit.Test

class StatusTickerBoundsTest {
    @Test fun portraitUsesScreenMidpoint() {
        assertEquals(636, StatusTickerBounds.rightBoundary(0, 1272, 0))
    }

    @Test fun hostOffsetIsSubtractedOnlyOnce() {
        assertEquals(568, StatusTickerBounds.rightBoundary(0, 1272, 68))
    }

    @Test fun nestedHostStillEndsAtSameScreenCoordinate() {
        val screenLeft = 28
        val hostLeft = 96
        val right = StatusTickerBounds.rightBoundary(screenLeft, 1272, hostLeft)
        assertEquals(664, hostLeft + right)
    }

    @Test fun landscapeUsesCurrentScreenWidth() {
        assertEquals(1400, StatusTickerBounds.rightBoundary(0, 2800, 0))
    }

    @Test fun hostBeyondMidpointCannotProduceNegativeWidth() {
        assertEquals(0, StatusTickerBounds.rightBoundary(0, 1272, 700))
    }

    @Test fun missingScreenWidthCannotProduceNegativeBoundary() {
        assertEquals(0, StatusTickerBounds.rightBoundary(0, 0, 68))
    }
}
