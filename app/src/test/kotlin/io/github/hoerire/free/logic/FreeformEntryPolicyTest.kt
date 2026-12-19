package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FreeformEntryPolicyTest {
    @Test
    fun focusedFullscreenTaskIsSwitchedInPlace() {
        val entries = FreeformEntryPolicy.decide(WindowForm.VisibleWindow, true, false, 0)
        assertTrue(entries.switchFocusedToZoom)
        assertFalse(entries.switchToMini)
        assertFalse(entries.restoreToDefault)
        assertEquals(listOf(FreeformWindowEntry.SwitchFocusedToZoom), entries.ordered)
    }

    @Test
    fun visibleOrdinaryZoomWindowIsSwitchedToMini() {
        val entries = FreeformEntryPolicy.decide(WindowForm.VisibleWindow, false, true, 0)
        assertTrue(entries.switchToMini)
        assertEquals(listOf(FreeformWindowEntry.SwitchToMini), entries.ordered)
    }

    @Test
    fun ordinaryZoomWindowIsNotSwitchedToMiniWhenAnotherTaskNeedsRestore() {
        // 同一包名下另有迷你窗或贴边悬挂时形态不是「可见窗口」，交给恢复入口统一处理。
        val entries = FreeformEntryPolicy.decide(WindowForm.FlexibleHidden, false, true, 1)
        assertFalse(entries.switchToMini)
        assertTrue(entries.restoreToDefault)
    }

    @Test
    fun restorableTasksAreRestoredToDefault() {
        val entries = FreeformEntryPolicy.decide(WindowForm.FlexibleHidden, false, false, 2)
        assertTrue(entries.restoreToDefault)
        assertEquals(listOf(FreeformWindowEntry.RestoreToDefault), entries.ordered)
    }

    @Test
    fun backgroundTaskWithoutRestorableWindowsHasNoWindowEntry() {
        val entries = FreeformEntryPolicy.decide(WindowForm.BackgroundTask, false, false, 0)
        assertFalse(entries.switchFocusedToZoom)
        assertFalse(entries.switchToMini)
        assertFalse(entries.restoreToDefault)
        assertTrue(entries.ordered.isEmpty())
    }

    @Test
    fun entriesAreTriedInFixedOrder() {
        val entries = FreeformEntryPolicy.decide(WindowForm.VisibleWindow, true, true, 1)
        assertEquals(
            listOf(
                FreeformWindowEntry.SwitchFocusedToZoom,
                FreeformWindowEntry.SwitchToMini,
                FreeformWindowEntry.RestoreToDefault,
            ),
            entries.ordered,
        )
    }
}
