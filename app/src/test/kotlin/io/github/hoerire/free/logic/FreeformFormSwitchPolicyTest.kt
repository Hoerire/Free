package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FreeformFormSwitchPolicyTest {
    private val launchers = setOf("com.android.launcher")

    @Test
    fun switchGateRejectsDisabledModuleAndClosedInteraction() {
        assertEquals(FreeformFormReject.MODULE_OFF, FreeformFormSwitchPolicy.switchGateReason(false, true))
        assertEquals(
            FreeformFormReject.ZOOM_INTERACTION_OFF,
            FreeformFormSwitchPolicy.switchGateReason(true, false),
        )
        assertNull(FreeformFormSwitchPolicy.switchGateReason(true, true))
    }

    @Test
    fun rejectReasonsKeepTheirLogCodes() {
        // 前置校验的原因串与执行入口的调试日志码都由这两个取值给出。
        assertEquals("MODULE_OFF", FreeformFormReject.MODULE_OFF.blockReason)
        assertEquals("ZOOM_INTERACTION_OFF", FreeformFormReject.ZOOM_INTERACTION_OFF.blockReason)
        assertEquals("NO_TASKS", FreeformFormReject.NO_TASKS.blockReason)
        assertEquals("NO_FOCUSED_TASK", FreeformFormReject.NO_FOCUSED_TASK.blockReason)
        assertEquals("NO_PACKAGE", FreeformFormReject.NO_PACKAGE.blockReason)
        assertEquals("LAUNCHER_TARGET", FreeformFormReject.LAUNCHER.blockReason)
        assertEquals("SYSTEM_PREDICTIVE_BACK_NOOP_MODULE_OFF", FreeformFormReject.MODULE_OFF.noopCode)
        assertEquals(
            "SYSTEM_PREDICTIVE_BACK_NOOP_ZOOM_INTERACTION_OFF",
            FreeformFormReject.ZOOM_INTERACTION_OFF.noopCode,
        )
        assertEquals("SYSTEM_PREDICTIVE_BACK_NOOP_NO_TASKS", FreeformFormReject.NO_TASKS.noopCode)
        assertEquals(
            "SYSTEM_PREDICTIVE_BACK_NOOP_NO_FOCUSED_TASK",
            FreeformFormReject.NO_FOCUSED_TASK.noopCode,
        )
        assertEquals("SYSTEM_PREDICTIVE_BACK_NOOP_NO_PACKAGE", FreeformFormReject.NO_PACKAGE.noopCode)
        assertEquals("SYSTEM_PREDICTIVE_BACK_NOOP_LAUNCHER", FreeformFormReject.LAUNCHER.noopCode)
    }

    private fun target(
        pkg: String? = "com.example.app",
        fullscreen: Boolean = false,
        flexible: Boolean = false,
        zoomState: Int = FreeformZoomState.ORDINARY,
    ) = FreeformFormSwitchPolicy.target(pkg, launchers, 7, fullscreen, flexible, zoomState)

    @Test
    fun launcherAndUnknownPackageAreRejected() {
        assertEquals(FreeformFormTarget.Rejected(FreeformFormReject.NO_PACKAGE), target(pkg = null))
        assertEquals(
            FreeformFormTarget.Rejected(FreeformFormReject.LAUNCHER),
            target(pkg = "com.android.launcher"),
        )
    }

    @Test
    fun fullscreenTaskSwitchesToZoomWithItsOwnUser() {
        assertEquals(FreeformFormTarget.ToZoom("com.example.app", 7), target(fullscreen = true))
    }

    @Test
    fun flexibleTaskSwitchesToFullscreen() {
        assertEquals(FreeformFormTarget.ToFullscreen("com.example.app"), target(flexible = true))
    }

    @Test
    fun otherFormsAreUnsupportedWithTheirZoomState() {
        assertEquals(
            FreeformFormTarget.Unsupported("com.example.app", FreeformZoomState.MINI),
            target(zoomState = FreeformZoomState.MINI),
        )
    }

    @Test
    fun rejectedTargetReturnsItsReason() {
        assertEquals(
            "LAUNCHER_TARGET",
            FreeformFormSwitchPolicy.blockReason(
                FreeformFormTarget.Rejected(FreeformFormReject.LAUNCHER),
                { true }, { false }, { true }, { true },
            ),
        )
    }

    @Test
    fun zoomSwitchChecksServiceAnimationAndMethodInOrder() {
        val target = FreeformFormTarget.ToZoom("com.example.app", 0)
        assertEquals(
            "FLEXIBLE_SERVICE_MISSING",
            FreeformFormSwitchPolicy.blockReason(target, { false }, { true }, { false }, { false }),
        )
        assertEquals(
            "SWITCH_ANIMATING",
            FreeformFormSwitchPolicy.blockReason(target, { true }, { true }, { false }, { false }),
        )
        assertEquals(
            "ZOOM_METHOD_MISSING",
            FreeformFormSwitchPolicy.blockReason(target, { true }, { false }, { false }, { false }),
        )
        assertNull(
            FreeformFormSwitchPolicy.blockReason(target, { true }, { false }, { true }, { false }),
        )
    }

    @Test
    fun fullscreenSwitchChecksServiceAndMethod() {
        val target = FreeformFormTarget.ToFullscreen("com.example.app")
        assertEquals(
            "FLEXIBLE_SERVICE_MISSING",
            FreeformFormSwitchPolicy.blockReason(target, { false }, { true }, { true }, { true }),
        )
        assertEquals(
            "FULLSCREEN_METHOD_MISSING",
            FreeformFormSwitchPolicy.blockReason(target, { true }, { true }, { true }, { false }),
        )
        assertNull(FreeformFormSwitchPolicy.blockReason(target, { true }, { false }, { true }, { true }))
    }

    @Test
    fun unsupportedFormReportsItsZoomState() {
        val target = FreeformFormTarget.Unsupported("com.example.app", 3)
        assertEquals(
            "UNSUPPORTED_FORM_3",
            FreeformFormSwitchPolicy.blockReason(target, { true }, { false }, { true }, { true }),
        )
    }

    @Test
    fun hostChecksAreReadOnlyForTheChosenEntry() {
        var animatingReads = 0
        var zoomMethodReads = 0
        val animating = { animatingReads++; false }
        val zoomMethod = { zoomMethodReads++; true }

        FreeformFormSwitchPolicy.blockReason(
            FreeformFormTarget.ToFullscreen("com.example.app"),
            { true }, animating, zoomMethod, { true },
        )
        assertEquals(0, animatingReads)
        assertEquals(0, zoomMethodReads)
    }
}
