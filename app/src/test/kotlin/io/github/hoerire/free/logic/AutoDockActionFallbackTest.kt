package io.github.hoerire.free.logic

import io.github.hoerire.free.logic.window.AutoDockActionFallback.Entry
import io.github.hoerire.free.logic.window.AutoDockActionFallback.MAX_INVOKES
import io.github.hoerire.free.logic.window.AutoDockActionFallback.MAX_WAIT_MS
import io.github.hoerire.free.logic.window.AutoDockActionFallback.Route
import io.github.hoerire.free.logic.window.AutoDockActionFallback.Step
import io.github.hoerire.free.logic.radial.FreeformZoomState.FULLSCREEN
import io.github.hoerire.free.logic.radial.FreeformZoomState.MINI
import io.github.hoerire.free.logic.radial.FreeformZoomState.ORDINARY
import io.github.hoerire.free.logic.radial.FreeformZoomState.READY
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.window.AutoDockActionFallback

class AutoDockActionFallbackTest {

    @Test
    fun miniAndFloatHandleAreAlreadyDockedWithoutReadingTheScenario() {
        var scenarioReads = 0
        for (state in listOf(MINI, READY)) {
            assertEquals(
                Route.AlreadyDocked,
                AutoDockActionFallback.route(state) {
                    scenarioReads++
                    false
                },
            )
        }
        assertEquals(0, scenarioReads)
    }

    @Test
    fun flexibleTaskOutsideTheDockedFormsIsSkipped() {
        assertEquals(Route.SkipFloatingTask, AutoDockActionFallback.route(ORDINARY) { true })
        assertEquals(Route.SkipFloatingTask, AutoDockActionFallback.route(FULLSCREEN) { true })
    }

    @Test
    fun fullscreenTaskIsDocked() {
        assertEquals(Route.DockFullscreen, AutoDockActionFallback.route(FULLSCREEN) { false })
    }

    private fun nextStep(
        zoomState: Int = FULLSCREEN,
        waitedMs: Long = 0L,
        invokedCount: Int = 0,
        focusedAndVisible: Boolean = true,
        focusReads: IntArray = IntArray(1),
    ): Step =
        AutoDockActionFallback.nextStep(zoomState, waitedMs, invokedCount) {
            focusReads[0]++
            focusedAndVisible
        }

    private fun entryOf(step: Step): Entry = (step as Step.Invoke).entry

    @Test
    fun zoomedFormsFinishTheConversion() {
        for (state in listOf(ORDINARY, MINI, READY)) {
            assertEquals(Step.Zoomed, nextStep(zoomState = state, waitedMs = MAX_WAIT_MS, invokedCount = MAX_INVOKES))
        }
    }

    @Test
    fun conversionGivesUpWhenTheWaitRunsOut() {
        assertEquals(Step.Timeout, nextStep(waitedMs = MAX_WAIT_MS, invokedCount = 0))
    }

    @Test
    fun conversionGivesUpWhenTheInvokesRunOut() {
        assertEquals(Step.Timeout, nextStep(waitedMs = 1_140L, invokedCount = MAX_INVOKES))
    }

    @Test
    fun transitionAnimationDoesNotEndTheConversionEarly() {
        // 回桌面转场会设置动画标志：等待时长与调用次数都还有余量时继续轮询，不得放弃。
        assertEquals(Step.Wait, nextStep(waitedMs = 40L, invokedCount = 1))
    }

    @Test
    fun evenInvokesPreferTheInPlaceSwitchWhileTheTargetIsFocused() {
        assertEquals(Entry.SwitchFocused, entryOf(nextStep(waitedMs = 0L, invokedCount = 0)))
        assertEquals(Entry.SwitchFocused, entryOf(nextStep(waitedMs = 700L, invokedCount = 2)))
    }

    @Test
    fun evenInvokesFallBackToTheTaskEntryWhenTheTargetIsNotFocused() {
        assertEquals(Entry.ByTask, entryOf(nextStep(waitedMs = 0L, invokedCount = 0, focusedAndVisible = false)))
        assertEquals(Entry.ByTask, entryOf(nextStep(waitedMs = 700L, invokedCount = 2, focusedAndVisible = false)))
    }

    @Test
    fun oddInvokesAlwaysUseTheTaskEntry() {
        assertEquals(Entry.ByTask, entryOf(nextStep(waitedMs = 300L, invokedCount = 1)))
        assertEquals(Entry.ByTask, entryOf(nextStep(waitedMs = 1_100L, invokedCount = 3)))
    }

    @Test
    fun invokesWaitForTheirScheduledTime() {
        assertEquals(Step.Wait, nextStep(waitedMs = 299L, invokedCount = 1))
        assertTrue(nextStep(waitedMs = 300L, invokedCount = 1) is Step.Invoke)
        assertEquals(Step.Wait, nextStep(waitedMs = 699L, invokedCount = 2))
        assertTrue(nextStep(waitedMs = 700L, invokedCount = 2) is Step.Invoke)
        assertEquals(Step.Wait, nextStep(waitedMs = 1_099L, invokedCount = 3))
        assertTrue(nextStep(waitedMs = 1_100L, invokedCount = 3) is Step.Invoke)
        // 第 0 次调用不等切换转场：开始转换即可发起。
        assertEquals(Step.Wait, nextStep(waitedMs = 39L, invokedCount = 1))
    }

    @Test
    fun focusIsReadOnlyWhenAnInvokeIsDue() {
        val idleReads = IntArray(1)
        nextStep(zoomState = ORDINARY, focusReads = idleReads)
        nextStep(waitedMs = MAX_WAIT_MS, focusReads = idleReads)
        nextStep(waitedMs = 299L, invokedCount = 1, focusReads = idleReads)
        assertEquals(0, idleReads[0])

        val dueReads = IntArray(1)
        nextStep(waitedMs = 0L, invokedCount = 0, focusReads = dueReads)
        assertEquals(1, dueReads[0])
    }

    @Test
    fun pollingNeverInvokesMoreOftenThanTheInvokeLimit() {
        assertEquals(MAX_INVOKES, AutoDockActionFallback.INVOKE_AT.size)
        assertTrue(AutoDockActionFallback.INVOKE_AT.last() < MAX_WAIT_MS)
    }

    @Test
    fun entryLabelsMatchTheConvertLogCode() {
        // 日志码 AUTO_DOCK_CONVERT_<入口>_… 的入口字段不随枚举名变化。
        assertEquals("switch", Entry.SwitchFocused.logLabel)
        assertEquals("task", Entry.ByTask.logLabel)
    }

    @Test
    fun pollingRunsEveryFortyMilliseconds() {
        assertEquals(40L, AutoDockActionFallback.STEP_MS)
    }
}
