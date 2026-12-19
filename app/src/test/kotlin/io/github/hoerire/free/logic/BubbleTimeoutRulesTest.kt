package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.bubble.BubbleTimeoutPlan
import io.github.hoerire.free.logic.bubble.BubbleTimeoutRules

class BubbleTimeoutRulesTest {
    @Test
    fun noticeOnlyAppliesToPlainNotificationsOnly() {
        assertTrue(BubbleTimeoutRules.noticeOnly(noticeOnlySetting = true, isSuggestion = false, isCall = false))
        // 即时建议点击即执行，窗口不能设为不接收触摸。
        assertFalse(BubbleTimeoutRules.noticeOnly(noticeOnlySetting = true, isSuggestion = true, isCall = false))
        // 来电必须可点、可接。
        assertFalse(BubbleTimeoutRules.noticeOnly(noticeOnlySetting = true, isSuggestion = false, isCall = true))
        assertFalse(BubbleTimeoutRules.noticeOnly(noticeOnlySetting = false, isSuggestion = false, isCall = false))
    }

    private fun plan(
        isCall: Boolean = false,
        keepsUntilDismissed: Boolean = false,
        noticeOnly: Boolean = false,
        deviceLocked: () -> Boolean = { false },
        screenInteractive: Boolean = true,
        autoDismiss: Boolean = true,
    ): BubbleTimeoutPlan =
        BubbleTimeoutRules.timeoutFor(
            isCall = isCall,
            keepsUntilDismissed = keepsUntilDismissed,
            noticeOnly = noticeOnly,
            deviceLocked = deviceLocked,
            screenInteractive = screenInteractive,
            autoDismiss = autoDismiss,
            timeoutSeconds = 5,
            dimOnTimeout = true,
            dismissOnTimeout = false,
        )

    @Test
    fun callAndPersistentSuggestionsNeverTimeOut() {
        assertEquals(BubbleTimeoutPlan(0, false), plan(isCall = true))
        assertEquals(BubbleTimeoutPlan(0, false), plan(keepsUntilDismissed = true))
    }

    @Test
    fun lockStateIsNotReadForCallAndPersistentSuggestions() {
        var reads = 0
        val lock = { reads++; false }
        plan(isCall = true, deviceLocked = lock)
        plan(keepsUntilDismissed = true, deviceLocked = lock)
        assertEquals(0, reads)
        plan(deviceLocked = lock)
        assertEquals(1, reads)
    }

    @Test
    fun lockedOrDarkScreenStopsTheTimer() {
        assertEquals(BubbleTimeoutPlan(0, false), plan(deviceLocked = { true }))
        assertEquals(BubbleTimeoutPlan(0, false), plan(screenInteractive = false))
        assertEquals(BubbleTimeoutPlan(0, false, notice = true), plan(noticeOnly = true, deviceLocked = { true }))
    }

    @Test
    fun timerStaysOffWhenAutoDismissIsDisabled() {
        assertEquals(BubbleTimeoutPlan(0, false), plan(autoDismiss = false))
    }

    @Test
    fun noticeOnlyTimesOutEvenWhenAutoDismissIsDisabled() {
        assertEquals(
            BubbleTimeoutPlan(5, false, dismiss = true, notice = true),
            plan(autoDismiss = false, noticeOnly = true),
        )
    }

    @Test
    fun plainNotificationFollowsTimeoutSettings() {
        assertEquals(BubbleTimeoutPlan(5, true, dismiss = false, notice = false), plan())
    }

    @Test
    fun autoDismissValidatorOnlyChecksScreenForNoticeOnly() {
        assertTrue(BubbleTimeoutRules.autoDismissAllowed(autoDismiss = true, headNoticeOnly = false, screenSuspended = false))
        // 只通知的气泡无法拖动也无法点击，到点必须照常收起。
        assertTrue(BubbleTimeoutRules.autoDismissAllowed(autoDismiss = false, headNoticeOnly = true, screenSuspended = false))
        assertFalse(BubbleTimeoutRules.autoDismissAllowed(autoDismiss = false, headNoticeOnly = false, screenSuspended = false))
        assertFalse(BubbleTimeoutRules.autoDismissAllowed(autoDismiss = true, headNoticeOnly = true, screenSuspended = true))
    }
}
