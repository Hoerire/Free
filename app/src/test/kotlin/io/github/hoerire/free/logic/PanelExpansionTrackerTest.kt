package io.github.hoerire.free.logic

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.ticker.PanelExpansionTracker

class PanelExpansionTrackerTest {
    @Test
    fun `下拉比例一大于零就视为展开`() {
        val tracker = PanelExpansionTracker()
        assertTrue(tracker.onFraction(0.02f))
        assertTrue(tracker.expanded)
        // 同一帧重复上报不再翻转
        assertFalse(tracker.onFraction(0.4f))
    }

    @Test
    fun `fraction 回到零不直接判定收起`() {
        val tracker = PanelExpansionTracker()
        tracker.onFraction(1f)
        // 手指在拖动起点可能短暂读到 0，不能因此放滚动条出来。
        assertFalse(tracker.onFraction(0f))
        assertTrue(tracker.expanded)
        assertTrue(tracker.onExpanded(false))
        assertFalse(tracker.expanded)
    }

    @Test
    fun `收起时清掉残留比例`() {
        val tracker = PanelExpansionTracker()
        tracker.onFraction(1f)
        // 只清状态不清比例，下一次 onExpanded(true) 前的旧值会误导后续判断。
        tracker.onExpanded(false)
        assertFalse(tracker.expanded)
        assertTrue(tracker.onFraction(0.2f))
        assertTrue(tracker.expanded)
    }

    @Test
    fun `非法比例不会翻转状态`() {
        val tracker = PanelExpansionTracker()
        assertFalse(tracker.onFraction(Float.NaN))
        assertFalse(tracker.onFraction(Float.NEGATIVE_INFINITY))
        assertFalse(tracker.onFraction(-3f))
        assertFalse(tracker.expanded)
    }

    @Test
    fun `收起判定可以重复上报`() {
        val tracker = PanelExpansionTracker()
        assertTrue(tracker.onExpanded(true))
        assertFalse(tracker.onExpanded(true))
        assertTrue(tracker.onExpanded(false))
        assertFalse(tracker.onExpanded(false))
    }
}
