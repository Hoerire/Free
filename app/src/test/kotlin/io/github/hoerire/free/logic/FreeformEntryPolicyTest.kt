package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.radial.FreeformEntryPolicy
import io.github.hoerire.free.logic.radial.WindowForm

class FreeformEntryPolicyTest {
    @Test
    fun visibleOrdinaryZoomWindowIsSwitchedToMini() {
        val entries =
            FreeformEntryPolicy.decide(
                form = { WindowForm.VisibleWindow },
                visibleOrdinaryZoomTask = { true },
                restorableTaskCount = { 0 },
            )
        assertTrue(entries.switchToMini)
        assertFalse(entries.restoreToDefault)
    }

    @Test
    fun ordinaryZoomWindowIsNotSwitchedToMiniWhenAnotherTaskNeedsRestore() {
        // 同一包名下另有迷你窗或贴边悬挂时形态不是「可见窗口」，交给恢复入口统一处理。
        val entries =
            FreeformEntryPolicy.decide(
                form = { WindowForm.FlexibleHidden },
                visibleOrdinaryZoomTask = { true },
                restorableTaskCount = { 1 },
            )
        assertFalse(entries.switchToMini)
        assertTrue(entries.restoreToDefault)
    }

    @Test
    fun restorableTasksAreRestoredToDefault() {
        val entries =
            FreeformEntryPolicy.decide(
                form = { WindowForm.FlexibleHidden },
                visibleOrdinaryZoomTask = { false },
                restorableTaskCount = { 2 },
            )
        assertTrue(entries.restoreToDefault)
    }

    @Test
    fun backgroundTaskWithoutRestorableWindowsHasNoWindowEntry() {
        val entries =
            FreeformEntryPolicy.decide(
                form = { WindowForm.BackgroundTask },
                visibleOrdinaryZoomTask = { false },
                restorableTaskCount = { 0 },
            )
        assertFalse(entries.switchToMini)
        assertFalse(entries.restoreToDefault)
    }

    @Test
    fun nothingIsReadOnlyWhenTheDecisionIsBuilt() {
        var reads = 0
        val entries =
            FreeformEntryPolicy.decide(
                form = { reads++; WindowForm.VisibleWindow },
                visibleOrdinaryZoomTask = { reads++; true },
                restorableTaskCount = { reads++; 1 },
            )
        assertEquals(0, reads)
        assertTrue(entries.switchToMini)
        assertTrue(entries.restoreToDefault)
        assertEquals(3, reads)
    }

    @Test
    fun visibleOrdinaryZoomTaskIsReadOnlyForVisibleWindows() {
        var ordinaryZoomReads = 0
        val entries =
            FreeformEntryPolicy.decide(
                form = { WindowForm.BackgroundTask },
                visibleOrdinaryZoomTask = { ordinaryZoomReads++; true },
                restorableTaskCount = { 0 },
            )
        assertFalse(entries.switchToMini)
        // 窗口形态不是「可见窗口」：可见普通小窗不参与判定，不读取。
        assertEquals(0, ordinaryZoomReads)
    }

    @Test
    fun switchToMiniReadsTheWindowFormBeforeTheOrdinaryZoomTask() {
        val reads = mutableListOf<String>()
        val entries =
            FreeformEntryPolicy.decide(
                form = { reads.add("form"); WindowForm.VisibleWindow },
                visibleOrdinaryZoomTask = { reads.add("ordinaryZoom"); true },
                restorableTaskCount = { reads.add("restorable"); 0 },
            )
        assertTrue(entries.switchToMini)
        assertEquals(listOf("form", "ordinaryZoom"), reads.toList())
    }

    @Test
    fun eachHostReadHappensOnlyOncePerDecision() {
        var formReads = 0
        var ordinaryZoomReads = 0
        var restorableReads = 0
        val entries =
            FreeformEntryPolicy.decide(
                form = { formReads++; WindowForm.VisibleWindow },
                visibleOrdinaryZoomTask = { ordinaryZoomReads++; true },
                restorableTaskCount = { restorableReads++; 1 },
            )
        assertTrue(entries.switchToMini)
        assertTrue(entries.restoreToDefault)
        assertEquals(WindowForm.VisibleWindow, entries.form)
        assertEquals(WindowForm.VisibleWindow, entries.form)
        assertTrue(entries.switchToMini)
        assertEquals(1, formReads)
        assertEquals(1, ordinaryZoomReads)
        assertEquals(1, restorableReads)
    }
}
