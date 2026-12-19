package io.github.hoerire.free.bubble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.bubble.coordinator.BubblePayload
import io.github.hoerire.free.bubble.coordinator.BubbleItem
import io.github.hoerire.free.bubble.coordinator.BubbleIdentity
import io.github.hoerire.free.bubble.coordinator.BubbleTimeoutStep
import io.github.hoerire.free.bubble.coordinator.BubbleTimeoutPolicy
import io.github.hoerire.free.bubble.suggestion.ImmediateSuggestionController

class BubbleTimeoutPolicyTest {
    @Test
    fun dimOnTimeoutDocksToEdgeThenDims() {
        // 变暗留置：必须先自动贴边，贴边完成后再变暗留置，不能原地直接变暗。
        assertEquals(
            listOf(BubbleTimeoutStep.Dock, BubbleTimeoutStep.Dim),
            BubbleTimeoutPolicy.steps(
                dismissOnTimeout = false,
                noticeOnly = false,
                dimOnTimeout = true,
                dockingAllowed = true,
            ),
        )
    }

    @Test
    fun dimOffStillDocksOnly() {
        assertEquals(
            listOf(BubbleTimeoutStep.Dock),
            BubbleTimeoutPolicy.steps(
                dismissOnTimeout = false,
                noticeOnly = false,
                dimOnTimeout = false,
                dockingAllowed = true,
            ),
        )
    }

    @Test
    fun dismissOnTimeoutStillDismissesWithoutDockOrDim() {
        assertEquals(
            listOf(BubbleTimeoutStep.Dismiss),
            BubbleTimeoutPolicy.steps(
                dismissOnTimeout = true,
                noticeOnly = false,
                dimOnTimeout = true,
                dockingAllowed = true,
            ),
        )
    }

    @Test
    fun noticeOnlyStillDismisses() {
        assertEquals(
            listOf(BubbleTimeoutStep.Dismiss),
            BubbleTimeoutPolicy.steps(
                dismissOnTimeout = false,
                noticeOnly = true,
                dimOnTimeout = true,
                dockingAllowed = true,
            ),
        )
    }

    @Test
    fun dimWithoutDockingFallsBackToDimInPlace() {
        assertEquals(
            listOf(BubbleTimeoutStep.Dim),
            BubbleTimeoutPolicy.steps(
                dismissOnTimeout = false,
                noticeOnly = false,
                dimOnTimeout = true,
                dockingAllowed = false,
            ),
        )
        assertEquals(
            listOf(BubbleTimeoutStep.Dismiss),
            BubbleTimeoutPolicy.steps(
                dismissOnTimeout = false,
                noticeOnly = false,
                dimOnTimeout = false,
                dockingAllowed = false,
            ),
        )
    }

    @Test
    fun flashlightOverrideKeepsBubbleUntilDismissed() {
        // -1（仅手电筒建议）常驻不计时：到点收起会让「关闭手电筒」入口在手电仍亮时消失。
        assertTrue(item(timeoutOverride = ImmediateSuggestionController.KEEP_UNTIL_DISMISSED).keepsUntilDismissed)
        // null/0 跟随「气泡停留」；正数覆盖值同样参与计时判定，不是常驻。
        assertFalse(item(timeoutOverride = null).keepsUntilDismissed)
        assertFalse(item(timeoutOverride = ImmediateSuggestionController.USE_BUBBLE_TIMEOUT).keepsUntilDismissed)
        assertFalse(item(timeoutOverride = 10).keepsUntilDismissed)
    }

    private fun item(timeoutOverride: Int?): BubbleItem =
        BubbleItem(
            identity = BubbleIdentity("com.example", 0, "k1"),
            payload = BubblePayload(null, null, "com.example", "title", "body"),
            contentIntent = null,
            timeoutOverride = timeoutOverride,
        )
}
