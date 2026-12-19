package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.bubble.ImmediateSuggestionTorchStep
import io.github.hoerire.free.logic.bubble.ImmediateSuggestionTorchState

/**
 * 手电筒开启状态跟踪与「打开手电」建议撤回条件的单测（无 Android 依赖）。
 *
 * 回归场景：手电筒持续开启时建议常驻；最后一个摄像头关灯才撤回；
 * 还有摄像头开着时，个别关灯不能让建议消失。
 */
class ImmediateSuggestionTorchStateTest {
    private val state = ImmediateSuggestionTorchState()

    @Test
    fun torchOnSchedulesSuggestion() {
        assertEquals(ImmediateSuggestionTorchStep.ScheduleSuggestion, state.onTorchModeChanged("0", true))
        assertEquals(setOf("0"), state.activeCameraIds)
    }

    @Test
    fun everyTorchOnReschedules() {
        state.onTorchModeChanged("0", true)
        assertEquals(ImmediateSuggestionTorchStep.ScheduleSuggestion, state.onTorchModeChanged("1", true))
        assertEquals(ImmediateSuggestionTorchStep.ScheduleSuggestion, state.onTorchModeChanged("1", true))
        assertEquals(setOf("0", "1"), state.activeCameraIds)
    }

    @Test
    fun torchOffWhileAnotherStaysOnChangesNothing() {
        state.onTorchModeChanged("0", true)
        state.onTorchModeChanged("1", true)
        assertEquals(ImmediateSuggestionTorchStep.Unchanged, state.onTorchModeChanged("0", false))
        assertEquals(setOf("1"), state.activeCameraIds)
    }

    @Test
    fun lastTorchOffDismissesSuggestion() {
        state.onTorchModeChanged("0", true)
        state.onTorchModeChanged("1", true)
        state.onTorchModeChanged("0", false)
        assertEquals(ImmediateSuggestionTorchStep.DismissSuggestion, state.onTorchModeChanged("1", false))
        assertTrue(state.activeCameraIds.isEmpty())
    }

    @Test
    fun torchOffWithoutActiveTorchStillDismisses() {
        // 开启事件早于监听注册时，注入侧没有记录到开启状态；关灯回调到达时同样撤回，建议不会残留。
        assertEquals(ImmediateSuggestionTorchStep.DismissSuggestion, state.onTorchModeChanged("0", false))
    }

    @Test
    fun torchOnAfterDismissSchedulesAgain() {
        state.onTorchModeChanged("0", true)
        state.onTorchModeChanged("0", false)
        assertEquals(ImmediateSuggestionTorchStep.ScheduleSuggestion, state.onTorchModeChanged("0", true))
    }
}
