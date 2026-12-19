package io.github.hoerire.free.logic

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.ticker.TickerRoundGuard

/** 滚动轮次令牌的用例：只有最新一轮的结束回调生效。 */
class TickerRoundGuardTest {
    @Test
    fun staleFinishFromDismissedRoundDoesNotClearContinuation() {
        val guard = TickerRoundGuard()
        val roundA = guard.newRound()
        assertTrue(guard.isCurrent(roundA))
        // stopFor(A) 收起 A 并同步接续 B：A 的迟到回调不得再被当作当前一轮。
        val roundB = guard.newRound()
        assertFalse(guard.isCurrent(roundA))
        assertTrue(guard.isCurrent(roundB))
    }

    @Test
    fun naturalFinishOfCurrentRoundIsAccepted() {
        val guard = TickerRoundGuard()
        val round = guard.newRound()
        // 自然滚完：回调仍属于当前一轮，照常消费排队项。
        assertTrue(guard.isCurrent(round))
    }

    @Test
    fun invalidateRejectsCallbackWithoutStartingNewRound() {
        val guard = TickerRoundGuard()
        val round = guard.newRound()
        // 状态栏容器尚未定位的分支：保留排队项、作废当前一轮的迟到回调，
        // 回调若照常生效会先消费排队项再返回，排队项随之丢失。
        guard.invalidate()
        assertFalse(guard.isCurrent(round))
    }

    @Test
    fun onlyLatestRoundIsCurrentAcrossSuccessiveStops() {
        val guard = TickerRoundGuard()
        val first = guard.newRound()
        val second = guard.newRound()
        val third = guard.newRound()
        assertFalse(guard.isCurrent(first))
        assertFalse(guard.isCurrent(second))
        assertTrue(guard.isCurrent(third))
    }
}
