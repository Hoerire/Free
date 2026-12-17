package io.github.hoerire.free.bubble

import org.junit.Assert.assertEquals
import org.junit.Test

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
}
