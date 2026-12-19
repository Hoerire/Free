package io.github.hoerire.free.logic

import io.github.hoerire.free.logic.radial.FreeformZoomState.FULLSCREEN
import io.github.hoerire.free.logic.radial.FreeformZoomState.MINI
import io.github.hoerire.free.logic.radial.FreeformZoomState.ORDINARY
import io.github.hoerire.free.logic.radial.FreeformZoomState.READY
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.radial.FreeformTaskForm
import io.github.hoerire.free.logic.radial.FreeformTaskFormPolicy
import io.github.hoerire.free.logic.radial.WindowForm

class FreeformTaskFormTest {
    private fun form(
        visible: Boolean = true,
        flexibleScenario: Boolean = true,
        zoomState: Int = ORDINARY,
        focused: Boolean = false,
        fillsScreen: Boolean = false,
    ) = FreeformTaskForm({ zoomState }, { visible }, { flexibleScenario }, focused, fillsScreen)

    @Test
    fun miniAndReadyAlwaysNeedSystemRestore() {
        // 迷你窗与贴边悬挂同样是可见任务：必须排在可见判定之前。
        assertTrue(form(visible = true, zoomState = MINI).needsSystemRestore)
        assertTrue(form(visible = true, zoomState = READY).needsSystemRestore)
        assertTrue(form(visible = true, zoomState = MINI).restorable)
        assertTrue(form(visible = false, zoomState = READY).restorable)
    }

    @Test
    fun invisibleFlexibleTaskNeedsRestoreButVisibleOrdinaryDoesNot() {
        assertTrue(form(visible = false, flexibleScenario = true, zoomState = ORDINARY).needsSystemRestore)
        assertFalse(form(visible = true, flexibleScenario = true, zoomState = ORDINARY).needsSystemRestore)
        assertFalse(form(visible = false, flexibleScenario = false, zoomState = FULLSCREEN).needsSystemRestore)
        // 不可见的浮动任务不是「点一下即恢复」的迷你窗或贴边悬挂。
        assertFalse(form(visible = false, flexibleScenario = true, zoomState = ORDINARY).restorable)
    }

    @Test
    fun ordinaryZoomWindowRequiresVisibleAndOrdinaryState() {
        assertTrue(form(visible = true, zoomState = ORDINARY).ordinaryZoomWindow)
        assertFalse(form(visible = false, zoomState = ORDINARY).ordinaryZoomWindow)
        assertFalse(form(visible = true, zoomState = MINI).ordinaryZoomWindow)
        assertFalse(form(visible = true, zoomState = FULLSCREEN).ordinaryZoomWindow)
    }

    @Test
    fun focusedFullscreenAcceptsPlainFullscreenOutsideFlexibleScenario() {
        assertTrue(form(visible = true, flexibleScenario = false, zoomState = FULLSCREEN, focused = true).focusedFullscreen)
    }

    @Test
    fun focusedFullscreenAcceptsMaximizedOrdinaryOnlyWhenBoundsFillScreen() {
        // 进过小窗后最大化的任务：zoom 状态仍是普通小窗，只能按 bounds 判定。
        assertTrue(form(zoomState = ORDINARY, focused = true, fillsScreen = true).focusedFullscreen)
        assertFalse(form(zoomState = ORDINARY, focused = true, fillsScreen = false).focusedFullscreen)
    }

    @Test
    fun focusedFullscreenRejectsMiniReadyUnfocusedAndInvisible() {
        assertFalse(form(zoomState = MINI, focused = true, fillsScreen = true).focusedFullscreen)
        assertFalse(form(zoomState = READY, focused = true, fillsScreen = true).focusedFullscreen)
        assertFalse(form(flexibleScenario = false, zoomState = FULLSCREEN, focused = false).focusedFullscreen)
        assertFalse(
            form(visible = false, flexibleScenario = false, zoomState = FULLSCREEN, focused = true).focusedFullscreen,
        )
        // 全屏取值但属于浮动场景的任务不是全屏任务。
        assertFalse(form(flexibleScenario = true, zoomState = FULLSCREEN, focused = true).focusedFullscreen)
    }

    @Test
    fun fullscreenFormReadsOnlyTheCheckMatchingItsZoomState() {
        var flexibleReads = 0
        var boundsReads = 0
        val flexible = { flexibleReads++; true }
        val bounds = { boundsReads++; true }

        assertFalse(FreeformTaskFormPolicy.isFullscreenForm(MINI, flexible, bounds))
        assertEquals(0, flexibleReads)
        assertEquals(0, boundsReads)

        FreeformTaskFormPolicy.isFullscreenForm(FULLSCREEN, flexible, bounds)
        assertEquals(1, flexibleReads)
        assertEquals(0, boundsReads)

        assertTrue(FreeformTaskFormPolicy.isFullscreenForm(ORDINARY, flexible, bounds))
        assertEquals(1, flexibleReads)
        assertEquals(1, boundsReads)
    }

    @Test
    fun taskFormReadsZoomStateFirstAndStopsWhenItSettlesTheCheck() {
        val reads = mutableListOf<String>()
        // 迷你窗与贴边悬挂：zoom 状态已足以认定需要恢复，可见性与浮动场景不读取。
        val mini = FreeformTaskForm({ reads.add("zoom"); MINI }, { reads.add("visible"); true }, { reads.add("flex"); true })
        assertTrue(mini.needsSystemRestore)
        assertEquals(listOf("zoom"), reads.toList())
    }

    @Test
    fun taskFormReadsVisibilityBeforeFlexibleScenario() {
        val reads = mutableListOf<String>()
        val visibleOrdinary =
            FreeformTaskForm({ reads.add("zoom"); ORDINARY }, { reads.add("visible"); true }, { reads.add("flex"); true })
        assertFalse(visibleOrdinary.needsSystemRestore)
        // 可见的任务不需要恢复：可见性已足以定论，浮动场景不读取。
        assertEquals(listOf("zoom", "visible"), reads.toList())
    }

    @Test
    fun taskFormReadsFlexibleScenarioOnlyForInvisibleTasks() {
        val reads = mutableListOf<String>()
        val hidden =
            FreeformTaskForm({ reads.add("zoom"); ORDINARY }, { reads.add("visible"); false }, { reads.add("flex"); true })
        assertTrue(hidden.needsSystemRestore)
        assertEquals(listOf("zoom", "visible", "flex"), reads.toList())
    }

    @Test
    fun taskFormReadsEachValueOncePerDecision() {
        var zoomReads = 0
        var visibleReads = 0
        val form =
            FreeformTaskForm({ zoomReads++; MINI }, { visibleReads++; true }, { true })
        assertTrue(form.needsSystemRestore)
        assertTrue(form.restorable)
        assertFalse(form.ordinaryZoomWindow)
        assertTrue(form.visible)
        // zoom 状态与可见性各读取一次，其后的判定复用已读到的值。
        assertEquals(1, zoomReads)
        assertEquals(1, visibleReads)
    }

    @Test
    fun fillsScreenRequiresBothSidesToReachTheRatio() {
        assertTrue(FreeformTaskFormPolicy.fillsScreen(1272, 2800, 1272, 2800))
        assertTrue(FreeformTaskFormPolicy.fillsScreen(1272, 2530, 1272, 2800))
        // 普通小窗约为屏高 80%：高度不足阈值。
        assertFalse(FreeformTaskFormPolicy.fillsScreen(1272, 2200, 1272, 2800))
        assertFalse(FreeformTaskFormPolicy.fillsScreen(1080, 2800, 1272, 2800))
    }

    @Test
    fun windowFormIsNoneWithoutTasksOrWithoutTasksOfThePackage() {
        assertEquals(WindowForm.None, FreeformTaskFormPolicy.windowForm(null))
        assertEquals(WindowForm.None, FreeformTaskFormPolicy.windowForm(emptyList()))
    }

    @Test
    fun windowFormOrdersRestoreBeforeVisibility() {
        // 同一包名下既有可见普通小窗又有迷你窗：形态是「需要恢复」，不是「可见窗口」。
        val forms = listOf(form(visible = true, zoomState = ORDINARY), form(visible = true, zoomState = MINI))
        assertEquals(WindowForm.FlexibleHidden, FreeformTaskFormPolicy.windowForm(forms))
    }

    @Test
    fun windowFormClassifiesVisibleFlexibleAndBackgroundTasks() {
        assertEquals(
            WindowForm.VisibleWindow,
            FreeformTaskFormPolicy.windowForm(listOf(form(visible = true, zoomState = ORDINARY))),
        )
        // 不可见的浮动任务（退出中、挂起）优先于后台任务。
        assertEquals(
            WindowForm.FlexibleHidden,
            FreeformTaskFormPolicy.windowForm(
                listOf(form(visible = false, flexibleScenario = true, zoomState = ORDINARY)),
            ),
        )
        assertEquals(
            WindowForm.BackgroundTask,
            FreeformTaskFormPolicy.windowForm(
                listOf(form(visible = false, flexibleScenario = false, zoomState = FULLSCREEN))
            ),
        )
    }

    @Test
    fun windowFormStopsAtTheFirstTaskThatSettlesTheRestoreCheck() {
        val reads = mutableListOf<String>()
        fun traced(zoom: Int, visible: Boolean, flexible: Boolean) =
            FreeformTaskForm({ reads.add("zoom"); zoom }, { reads.add("visible"); visible }, { reads.add("flex"); flexible })
        // 第一个任务是迷你窗：读完 zoom 状态即定为「需要恢复」，其后的任务不再读取。
        val forms = listOf(traced(MINI, true, true), traced(ORDINARY, true, true))
        assertEquals(WindowForm.FlexibleHidden, FreeformTaskFormPolicy.windowForm(forms))
        assertEquals(listOf("zoom"), reads.toList())
    }

    @Test
    fun windowFormReusesTheValuesReadByTheEarlierChecks() {
        val reads = mutableListOf<String>()
        // 可见的普通小窗排在不可见的后台任务之前。
        val forms =
            listOf(
                FreeformTaskForm({ reads.add("zoomA"); ORDINARY }, { reads.add("visibleA"); true }, { reads.add("flexA"); true }),
                FreeformTaskForm({ reads.add("zoomB"); FULLSCREEN }, { reads.add("visibleB"); false }, { reads.add("flexB"); false }),
            )
        assertEquals(WindowForm.VisibleWindow, FreeformTaskFormPolicy.windowForm(forms))
        // 第一轮已读到前一个任务可见，第二轮判定可见窗口时不再读取。
        assertEquals(listOf("zoomA", "visibleA", "zoomB", "visibleB", "flexB"), reads.toList())
    }
}
