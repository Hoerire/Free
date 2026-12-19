package io.github.hoerire.free.logic

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.window.FloatKeepAlivePermitWindows

/** 贴边挂机可见性放行窗的回归用例：时刻由用例直接给出。 */
class FloatKeepAlivePermitWindowsTest {

    @Test
    fun windowLastsThreeSecondsFromTheMomentFloatOpened() {
        val windows = FloatKeepAlivePermitWindows()
        windows.markUnfloating(12, 1_000L)
        assertTrue(windows.isUnfloating(12, 3_999L))
        // 截止时刻本身仍在窗内；拿不到任务号（-1）时按整段放行窗判断。
        assertTrue(windows.isUnfloating(-1, 4_000L))
        assertFalse(windows.isUnfloating(-1, 4_001L))
        assertFalse(windows.isUnfloating(12, 4_001L))
    }

    @Test
    fun openingOneFloatPermitsEveryTaskForTheSameWindow() {
        val windows = FloatKeepAlivePermitWindows()
        windows.markUnfloating(12, 10_000L)
        assertTrue(windows.isUnfloating(13, 11_000L))
        assertTrue(windows.isUnfloating(-1, 11_000L))
    }

    @Test
    fun taskOutsideGlobalWindowNeedsItsOwnForegroundPermit() {
        val windows = FloatKeepAlivePermitWindows()
        windows.markUnfloating(12, 10_000L)
        assertTrue(windows.isUnfloating(12, 13_000L))
        assertFalse(windows.isUnfloating(13, 13_001L))
    }

    @Test
    fun expiredTaskPermitIsDropped() {
        val windows = FloatKeepAlivePermitWindows()
        windows.markUnfloating(12, 10_000L)
        assertTrue(windows.isUnfloating(12, 12_999L))
        assertFalse(windows.isUnfloating(12, 13_001L))
        assertFalse(windows.isUnfloating(12, 13_002L))
    }

    @Test
    fun foregroundPermitLastsFiveSecondsAndIsScopedToTheTask() {
        val windows = FloatKeepAlivePermitWindows()
        windows.markForeground(7, 10_000L)
        assertTrue(windows.isUnfloating(7, 14_999L))
        assertTrue(windows.isUnfloating(7, 15_000L))
        assertFalse(windows.isUnfloating(7, 15_001L))
        assertFalse(windows.isUnfloating(8, 10_001L))
    }

    @Test
    fun expiredForegroundPermitIsDropped() {
        val windows = FloatKeepAlivePermitWindows()
        windows.markForeground(7, 10_000L)
        windows.markForeground(7, 15_000L)
        // 第二次回到前台发生在第一次的放行窗内：按新时刻重新计时。
        assertTrue(windows.isUnfloating(7, 19_000L))
        assertFalse(windows.isUnfloating(7, 20_001L))
        assertFalse(windows.isUnfloating(7, 20_002L))
    }

    @Test
    fun taskWithoutAnyPermitIsNotPermitted() {
        val windows = FloatKeepAlivePermitWindows()
        assertFalse(windows.isUnfloating(3, 100_000L))
        assertFalse(windows.isUnfloating(0, 100_000L))
    }
}
