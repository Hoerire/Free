package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.bubble.NotificationPreviewBounds

/** 内容卡的整数像素边界：宽度、中心与包含、相交的判定与 android.graphics.Rect 保持一致。 */
class NotificationPreviewBoundsTest {
    private val bounds = NotificationPreviewBounds(10, 20, 110, 70)

    @Test
    fun widthHeightAndCenterFollowTheEdges() {
        assertEquals(100, bounds.width)
        assertEquals(50, bounds.height)
        assertEquals(60, bounds.centerX)
        // 宽度为奇数时中心向下取整，与 Rect.centerX() 相同。
        assertEquals(60, NotificationPreviewBounds(10, 0, 111, 0).centerX)
    }

    @Test
    fun emptyBoundsHaveNoArea() {
        assertFalse(bounds.isEmpty)
        assertTrue(NotificationPreviewBounds(10, 20, 10, 70).isEmpty)
        assertTrue(NotificationPreviewBounds(10, 70, 110, 20).isEmpty)
        assertTrue(NotificationPreviewBounds(10, 20, 5, 70).isEmpty)
    }

    @Test
    fun containsRequiresEveryEdgeInside() {
        assertTrue(bounds.contains(NotificationPreviewBounds(20, 30, 100, 60)))
        assertTrue(bounds.contains(bounds))
        assertFalse(bounds.contains(NotificationPreviewBounds(0, 30, 100, 60)))
        assertFalse(bounds.contains(NotificationPreviewBounds(20, 30, 120, 60)))
        assertFalse(bounds.contains(NotificationPreviewBounds(20, 0, 100, 60)))
        assertFalse(bounds.contains(NotificationPreviewBounds(20, 30, 100, 80)))
    }

    @Test
    fun intersectsNeedsOverlapOnBothAxes() {
        assertTrue(bounds.intersects(NotificationPreviewBounds(100, 60, 130, 90)))
        // 只在横轴或纵轴上重叠不算相交；恰好贴边也不算。
        assertFalse(bounds.intersects(NotificationPreviewBounds(110, 20, 200, 70)))
        assertFalse(bounds.intersects(NotificationPreviewBounds(10, 70, 110, 90)))
        assertFalse(bounds.intersects(NotificationPreviewBounds(130, 20, 200, 70)))
    }
}
