package io.github.hoerire.free.bubble

import org.junit.Assert.assertEquals
import org.junit.Test
import io.github.hoerire.free.bubble.ticker.StatusTickerBounds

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

    @Test fun fluidCloudOverlapRequiresRealIntersection() {
        // 流体云与状态栏滚动区域相交
        assert(StatusTickerBounds.overlaps(0, 28, 700, 132, 500, 20, 900, 120))
        // 只接触边界不算相交
        assert(!StatusTickerBounds.overlaps(0, 28, 700, 132, 700, 20, 900, 120))
        assert(!StatusTickerBounds.overlaps(0, 28, 700, 132, 500, 132, 900, 240))
        // 无效矩形不相交
        assert(!StatusTickerBounds.overlaps(0, 28, 700, 132, 800, 20, 800, 120))
        assert(!StatusTickerBounds.overlaps(0, 28, 0, 132, 500, 20, 900, 120))
        assert(!StatusTickerBounds.overlaps(0, 28, 700, 132, 500, 120, 900, 120))
    }

    @Test
    fun `shortTextCoverageUsesActualTextRectNotWholeTickerViewport`() {
        // 滚动条屏幕矩形 68..637，但短消息文字只画 131..481。
        // 胶囊落在视口右侧空白区（520..820）：与视口相交，但没盖住文字。
        assert(
            StatusTickerBounds.overlaps(68, 30, 637, 134, 520, 24, 820, 120),
        )
        assert(
            !StatusTickerBounds.coversShortText(
                tickerScreenLeft = 68,
                tickerScreenTop = 30,
                tickerScreenHeight = 104,
                textStartOffset = 63,
                textWidth = 350f,
                cloudLeft = 520,
                cloudTop = 24,
                cloudRight = 820,
                cloudBottom = 120,
            ),
        )
        // 胶囊压到文字尾部：覆盖。
        assert(
            StatusTickerBounds.coversShortText(
                tickerScreenLeft = 68,
                tickerScreenTop = 30,
                tickerScreenHeight = 104,
                textStartOffset = 63,
                textWidth = 350f,
                cloudLeft = 480,
                cloudTop = 24,
                cloudRight = 700,
                cloudBottom = 120,
            ),
        )
        // 只接触文字右边界/上下边界不算覆盖。
        assert(
            !StatusTickerBounds.coversShortText(
                tickerScreenLeft = 68,
                tickerScreenTop = 30,
                tickerScreenHeight = 104,
                textStartOffset = 63,
                textWidth = 350f,
                cloudLeft = 481,
                cloudTop = 24,
                cloudRight = 700,
                cloudBottom = 120,
            ),
        )
        assert(
            !StatusTickerBounds.coversShortText(
                tickerScreenLeft = 68,
                tickerScreenTop = 30,
                tickerScreenHeight = 104,
                textStartOffset = 63,
                textWidth = 350f,
                cloudLeft = 200,
                cloudTop = 134,
                cloudRight = 500,
                cloudBottom = 200,
            ),
        )
        // 无效文字宽度或无效胶囊矩形不触发。
        assert(
            !StatusTickerBounds.coversShortText(
                tickerScreenLeft = 68,
                tickerScreenTop = 30,
                tickerScreenHeight = 104,
                textStartOffset = 63,
                textWidth = 0f,
                cloudLeft = 200,
                cloudTop = 24,
                cloudRight = 500,
                cloudBottom = 120,
            ),
        )
        assert(
            !StatusTickerBounds.coversShortText(
                tickerScreenLeft = 68,
                tickerScreenTop = 30,
                tickerScreenHeight = 104,
                textStartOffset = 63,
                textWidth = 350f,
                cloudLeft = 500,
                cloudTop = 24,
                cloudRight = 500,
                cloudBottom = 120,
            ),
        )
    }
}
