package io.github.hoerire.free.bubble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.bubble.suggestion.PreSleepKeepAwakeController

/**
 * 常亮建议冷却/划掉复位的纯逻辑单测（无 Android 依赖）。
 *
 * 回归场景：用户划掉常亮建议后，下一轮变暗必须能再弹；
 * 同一轮变暗内不重弹，未划掉（视频抖动）时冷却照旧。
 */
class PreSleepKeepAwakeCooldownTest {
    @Test
    fun swipePendingResetsCooldownAtEpisodeStart() {
        assertEquals(0L, PreSleepKeepAwakeController.cooldownAtEpisodeStart(123_456L, true))
    }

    @Test
    fun withoutSwipeCooldownSurvivesEpisodeStart() {
        // 视频播放的瞬时 DIMMED 抖动没有划掉：不能每轮误弹。
        assertEquals(123_456L, PreSleepKeepAwakeController.cooldownAtEpisodeStart(123_456L, false))
    }

    @Test
    fun cooldownBlocksUntilIntervalElapses() {
        val t0 = 1_000_000L
        val cooldown = PreSleepKeepAwakeController.SUGGESTION_COOLDOWN_MS
        assertFalse(PreSleepKeepAwakeController.suggestionAllowed(false, t0, t0 + cooldown - 1))
        assertTrue(PreSleepKeepAwakeController.suggestionAllowed(false, t0, t0 + cooldown))
    }

    @Test
    fun consumedBlocksEvenWithoutCooldown() {
        // 点中之后「本轮已使用」优先于冷却。
        assertFalse(PreSleepKeepAwakeController.suggestionAllowed(true, 0L, 10_000_000L))
    }

    @Test
    fun swipeThenNextEpisodeSuggestsAgainWithinCooldown() {
        // 完整序列：首弹 → 划掉 → 同轮不重弹 → 新轮起点解除冷却 → 冷却期内再弹。
        val cooldown = PreSleepKeepAwakeController.SUGGESTION_COOLDOWN_MS
        var lastSuggestionAt = 0L
        var resetPending = false
        val t0 = 1_000_000L
        // 首轮变暗：冷却为空，弹出并记录时刻。
        assertTrue(PreSleepKeepAwakeController.suggestionAllowed(false, lastSuggestionAt, t0))
        lastSuggestionAt = t0
        // 用户划掉：置一次性复位旗标。
        resetPending = true
        // 同一轮变暗仍在继续（15 秒后）：冷却照旧拦截。
        assertFalse(PreSleepKeepAwakeController.suggestionAllowed(false, lastSuggestionAt, t0 + 15_000L))
        // 划掉触摸回亮、变暗结束；下一轮变暗起点（20 秒后，仍在冷却窗内）。
        lastSuggestionAt = PreSleepKeepAwakeController.cooldownAtEpisodeStart(lastSuggestionAt, resetPending)
        resetPending = false
        val t1 = t0 + 20_000L
        assertTrue(t1 - t0 < cooldown)
        assertTrue(PreSleepKeepAwakeController.suggestionAllowed(false, lastSuggestionAt, t1))
        lastSuggestionAt = t1
        // 再一轮变暗但没有划掉：冷却保留，不弹（防抖）。
        lastSuggestionAt = PreSleepKeepAwakeController.cooldownAtEpisodeStart(lastSuggestionAt, resetPending)
        assertEquals(t1, lastSuggestionAt)
        assertFalse(PreSleepKeepAwakeController.suggestionAllowed(false, lastSuggestionAt, t1 + 30_000L))
    }

    @Test
    fun resetIsOneShot() {
        // 复位旗标在轮起点即被消费：没有再次划掉，后续轮起点不再清零冷却。
        var last = 5_000_000L
        var pending = true
        last = PreSleepKeepAwakeController.cooldownAtEpisodeStart(last, pending)
        pending = false
        assertEquals(0L, last)
        last = 7_000_000L // 假设再次弹出
        last = PreSleepKeepAwakeController.cooldownAtEpisodeStart(last, pending)
        assertEquals(7_000_000L, last)
    }

    @Test
    fun screenOffResetAllowsSuggestionImmediatelyOnNextEpisode() {
        // SCREEN_OFF 处理器复位 consumedThisProcess / lastSuggestionAt / armedSince /
        // resetCooldownOnNextEpisode：灭屏后再点亮、下一轮变暗应立刻允许弹建议，
        // 不受上一轮 10 分钟冷却或「已使用」标记影响。
        val now = 10_000_000L
        val justSuggested = now - 1_000L
        assertFalse(PreSleepKeepAwakeController.suggestionAllowed(false, justSuggested, now))
        assertFalse(PreSleepKeepAwakeController.suggestionAllowed(true, 0L, now))
        // 灭屏复位后的纯判定状态：lastSuggestionAt=0、consumed=false、resetPending=false
        val afterScreenOff = PreSleepKeepAwakeController.cooldownAtEpisodeStart(0L, false)
        assertEquals(0L, afterScreenOff)
        assertTrue(PreSleepKeepAwakeController.suggestionAllowed(false, afterScreenOff, now))
    }
}
