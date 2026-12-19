package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.ticker.StatusScrollDwell

class StatusScrollDwellTest {
    @Test
    fun shortDwellFollowsTheSettingRange() {
        assertEquals(5_000L, StatusScrollDwell.shortDwellMillis(5))
        assertEquals(1_000L, StatusScrollDwell.shortDwellMillis(0))
        assertEquals(15_000L, StatusScrollDwell.shortDwellMillis(99))
    }

    @Test
    fun scrollingStartsWhenTheFadeInEnds() {
        // 起滚落在淡入中途会与挂载、隐藏邻居挤在同一帧；淡入结束后再留一段静止则像掉帧。
        assertEquals(StatusScrollDwell.FADE_IN_MS, StatusScrollDwell.SCROLL_START_DELAY_MS)
    }

    @Test
    fun earlyRemovalIsDeferredWhileTheScreenIsInteractive() {
        assertTrue(StatusScrollDwell.shouldDeferRemoval(force = false, hasText = true, elapsedMs = 0L, screenInteractive = { true }))
        assertTrue(StatusScrollDwell.shouldDeferRemoval(force = false, hasText = true, elapsedMs = 1_499L, screenInteractive = { true }))
        assertEquals(1_000L, StatusScrollDwell.deferredDelayMs(500L))
    }

    @Test
    fun screenStateIsReadOnlyWhenTheOtherConditionsHold() {
        var screenReads = 0
        val probe = { screenReads++; false }
        // 强制移除、没有文字、已过守护时长：都不需要读取屏幕状态。
        StatusScrollDwell.shouldDeferRemoval(force = true, hasText = true, elapsedMs = 0L, screenInteractive = probe)
        StatusScrollDwell.shouldDeferRemoval(force = false, hasText = false, elapsedMs = 0L, screenInteractive = probe)
        StatusScrollDwell.shouldDeferRemoval(force = false, hasText = true, elapsedMs = 1_500L, screenInteractive = probe)
        assertEquals(0, screenReads)
        StatusScrollDwell.shouldDeferRemoval(force = false, hasText = true, elapsedMs = 0L, screenInteractive = probe)
        assertEquals(1, screenReads)
    }

    @Test
    fun removalIsNotDeferredWhenGuardDoesNotApply() {
        assertFalse(StatusScrollDwell.shouldDeferRemoval(force = true, hasText = true, elapsedMs = 0L, screenInteractive = { true }))
        assertFalse(StatusScrollDwell.shouldDeferRemoval(force = false, hasText = false, elapsedMs = 0L, screenInteractive = { true }))
        assertFalse(StatusScrollDwell.shouldDeferRemoval(force = false, hasText = true, elapsedMs = 1_500L, screenInteractive = { true }))
        assertFalse(StatusScrollDwell.shouldDeferRemoval(force = false, hasText = true, elapsedMs = -1L, screenInteractive = { true }))
        // 息屏时的清理必须照常执行。
        assertFalse(StatusScrollDwell.shouldDeferRemoval(force = false, hasText = true, elapsedMs = 0L, screenInteractive = { false }))
    }
}
