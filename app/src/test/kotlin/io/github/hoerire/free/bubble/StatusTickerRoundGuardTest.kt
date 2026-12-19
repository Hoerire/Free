package io.github.hoerire.free.bubble

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 滚动轮次令牌的纯逻辑用例。
 *
 * 回归背景：浮层结束回调异步 post，stopFor 停旧轮并接续新轮后，
 * 旧轮迟到回调曾无条件抹掉新轮身份，导致 stopFor/同 key 去重/内容卡互斥失效。
 */
class StatusTickerRoundGuardTest {
    @Test
    fun staleFinishFromDismissedRoundDoesNotClearContinuation() {
        val guard = TickerRoundGuard()
        val roundA = guard.newRound()
        assertTrue(guard.isCurrent(roundA))
        // stopFor(A) 收起 A 并同步接续 B：A 的迟到回调不得再被当作本轮。
        val roundB = guard.newRound()
        assertFalse(guard.isCurrent(roundA))
        assertTrue(guard.isCurrent(roundB))
    }

    @Test
    fun naturalFinishOfCurrentRoundIsAccepted() {
        val guard = TickerRoundGuard()
        val round = guard.newRound()
        // 自然滚完：回调仍属本轮，照常消费排队。
        assertTrue(guard.isCurrent(round))
    }

    @Test
    fun invalidateRejectsCallbackWithoutStartingNewRound() {
        val guard = TickerRoundGuard()
        val round = guard.newRound()
        // root 未定位的防御分支：保留排队、作废本轮迟到回调，防止它消费 pending 后丢弃。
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
