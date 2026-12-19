package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Test
import io.github.hoerire.free.logic.bubble.BubbleInstallRetryRules

class BubbleInstallRetryRulesTest {
    @Test
    fun firstFailureSchedulesFirstRetry() {
        assertEquals(
            BubbleInstallRetryRules.Step(
                action = BubbleInstallRetryRules.Action.RETRY,
                retries = 1,
                delayMs = BubbleInstallRetryRules.RETRY_DELAY_MS,
            ),
            BubbleInstallRetryRules.next(hookCount = 0, retries = 0),
        )
        assertEquals(800L, BubbleInstallRetryRules.RETRY_DELAY_MS)
    }

    @Test
    fun fiveRetriesAreAllowedThenGiveUp() {
        // 初次失败 + 5 次重试：retries 0..4 安排重试，retries=5 时放弃
        for (retries in 0 until BubbleInstallRetryRules.MAX_RETRIES) {
            val step = BubbleInstallRetryRules.next(hookCount = 0, retries = retries)
            assertEquals(BubbleInstallRetryRules.Action.RETRY, step.action)
            assertEquals(retries + 1, step.retries)
            assertEquals(800L, step.delayMs)
        }
        assertEquals(
            BubbleInstallRetryRules.Step(
                action = BubbleInstallRetryRules.Action.GIVE_UP,
                retries = BubbleInstallRetryRules.MAX_RETRIES,
                delayMs = 0L,
            ),
            BubbleInstallRetryRules.next(hookCount = 0, retries = BubbleInstallRetryRules.MAX_RETRIES),
        )
        assertEquals(5, BubbleInstallRetryRules.MAX_RETRIES)
    }

    @Test
    fun partialOrFullSuccessNeverRetries() {
        // 任一方法挂上（命中数 > 0，含部分成功）即安装成功，不重试也不改计数
        for (count in listOf(1, 2, 5)) {
            val step = BubbleInstallRetryRules.next(hookCount = count, retries = 0)
            assertEquals(BubbleInstallRetryRules.Action.INSTALLED, step.action)
            assertEquals(0, step.retries)
            assertEquals(0L, step.delayMs)
        }
        // 即使此前已经失败过几次，本次成功也不重试
        val step = BubbleInstallRetryRules.next(hookCount = 1, retries = 3)
        assertEquals(BubbleInstallRetryRules.Action.INSTALLED, step.action)
        assertEquals(3, step.retries)
    }
}
