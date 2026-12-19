package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import io.github.hoerire.free.logic.radial.FreeformPanelBlock
import io.github.hoerire.free.logic.radial.FreeformPanelGate

class FreeformPanelGateTest {
    private val noEnvironment = { null }

    @Test
    fun triggerGateRejectsInOrderOverlayThenBusyThenEnvironment() {
        assertEquals(
            FreeformPanelBlock.ModuleOff,
            FreeformPanelGate.triggerBlock(false, false, true, true) { FreeformPanelBlock.Environment("KEYBOARD_SHOWN") },
        )
        // 只在要求屏幕上没有浮层的路径上判定。
        assertNull(FreeformPanelGate.triggerBlock(true, false, true, false, noEnvironment))
        assertEquals(
            FreeformPanelBlock.OverlayPresent,
            FreeformPanelGate.triggerBlock(true, true, true, true) { FreeformPanelBlock.Environment("X") },
        )
        assertEquals(
            FreeformPanelBlock.PanelBusy,
            FreeformPanelGate.triggerBlock(true, true, false, true) { FreeformPanelBlock.Environment("X") },
        )
        assertEquals(
            FreeformPanelBlock.Environment("BLACKLISTED_com.example"),
            FreeformPanelGate.triggerBlock(true, true, false, false) {
                FreeformPanelBlock.Environment("BLACKLISTED_com.example")
            },
        )
        assertNull(FreeformPanelGate.triggerBlock(true, true, false, false, noEnvironment))
    }

    @Test
    fun openGateRechecksEnvironmentFirst() {
        assertEquals(FreeformPanelBlock.ModuleOff, FreeformPanelGate.openBlock(false, true, true, true) { error("not read") })
        assertEquals(
            FreeformPanelBlock.Environment("SYSTEM_PANEL_FOREGROUND"),
            FreeformPanelGate.openBlock(true, true, true, true) {
                FreeformPanelBlock.Environment("SYSTEM_PANEL_FOREGROUND")
            },
        )
        assertEquals(FreeformPanelBlock.OverlayPresent, FreeformPanelGate.openBlock(true, true, true, true, noEnvironment))
        assertEquals(FreeformPanelBlock.PanelBusy, FreeformPanelGate.openBlock(true, true, false, true, noEnvironment))
        assertNull(FreeformPanelGate.openBlock(true, true, false, false, noEnvironment))
    }

    @Test
    fun openGateIgnoresOverlayWhenNotRequired() {
        assertNull(FreeformPanelGate.openBlock(true, false, true, false, noEnvironment))
        assertEquals(
            FreeformPanelBlock.OverlayPresent,
            FreeformPanelGate.openBlock(true, true, true, false, noEnvironment),
        )
    }

    @Test
    fun reasonCodesMatchDiagnosticLogSuffixes() {
        assertEquals("MODULE_OFF", FreeformPanelBlock.ModuleOff.reasonCode)
        assertEquals("OVERLAY_PRESENT", FreeformPanelBlock.OverlayPresent.reasonCode)
        assertEquals("PANEL_BUSY", FreeformPanelBlock.PanelBusy.reasonCode)
        assertEquals("ENV_KEYBOARD_SHOWN", FreeformPanelBlock.Environment("KEYBOARD_SHOWN").reasonCode)
    }

    @Test
    fun environmentIsNotReadWhenAnEarlierConditionBlocks() {
        var reads = 0
        val environment = { reads++; FreeformPanelBlock.Environment("X") }
        FreeformPanelGate.triggerBlock(true, true, true, false, environment)
        FreeformPanelGate.openBlock(false, false, false, false, environment)
        assertEquals(0, reads)
    }
}
