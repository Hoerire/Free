package io.github.hoerire.free.logic

import io.github.hoerire.free.gesture.CornerGestureConfig
import io.github.hoerire.free.gesture.CornerGestureEngine
import io.github.hoerire.free.gesture.GestureAction
import io.github.hoerire.free.gesture.GesturePhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.radial.FreeformPointerAction
import io.github.hoerire.free.logic.radial.FreeformPointerSample
import io.github.hoerire.free.logic.radial.FreeformGestureSessionState
import io.github.hoerire.free.logic.radial.FreeformGestureEventPolicy
import io.github.hoerire.free.logic.radial.FreeformEngineFeed
import io.github.hoerire.free.logic.radial.FreeformGestureEnginePolicy

class FreeformGestureSessionTest {
    private val config =
        CornerGestureConfig(
            displayWidth = 1000f,
            displayHeight = 2000f,
            triggerRadius = 100f,
            inwardThreshold = 14f,
            upwardThreshold = 4f,
            reverseTolerance = 8f,
            leftEnabled = true,
            rightEnabled = true,
        )

    @Test
    fun staleSessionNeedsAnActivePilferSessionAndAGapLongerThanTheThreshold() {
        val state = FreeformGestureSessionState()
        // 没有进行中的抢流会话：任何间隔都不算上一轮会话。
        assertFalse(state.isStaleSession(5_000L))

        state.activate()
        state.lastEventAt = 1_000L
        assertFalse(state.isStaleSession(1_500L))
        // 间隔等于阈值不算结束，超过才算。
        assertFalse(state.isStaleSession(1_800L))
        assertTrue(state.isStaleSession(1_801L))
    }

    @Test
    fun endingAStaleSessionOnlyEndsThePilferSession() {
        val state = FreeformGestureSessionState()
        state.setEnvironmentApproved(true)
        state.adoptGestureConfig(config)
        state.activate()

        state.endStaleSession()

        assertFalse(state.pilferSessionActive)
        assertTrue(state.environmentApproved)
        assertEquals(config, state.gestureConfig)
    }

    @Test
    fun endingTheGestureClearsEveryFlag() {
        val state = FreeformGestureSessionState()
        state.setEnvironmentApproved(true)
        state.adoptGestureConfig(config)
        state.activate()

        state.endGesture()

        assertFalse(state.environmentApproved)
        assertEquals(null, state.gestureConfig)
        assertFalse(state.pilferSessionActive)
    }

    @Test
    fun revokingApprovalAndReleasingTheConfigAreIndependent() {
        val state = FreeformGestureSessionState()
        state.setEnvironmentApproved(true)
        state.adoptGestureConfig(config)

        // 取消手势只释放手势参数，环境校验的结果保持不变。
        state.releaseGestureConfig()
        assertTrue(state.environmentApproved)
        assertEquals(null, state.gestureConfig)

        // 提交与面板接管只撤回环境校验的结果，手势参数保持不变。
        state.adoptGestureConfig(config)
        state.revokeEnvironmentApproval()
        assertFalse(state.environmentApproved)
        assertEquals(config, state.gestureConfig)
    }

    @Test
    fun endingThePilferSessionKeepsTheGestureState() {
        val state = FreeformGestureSessionState()
        state.setEnvironmentApproved(true)
        state.activate()

        state.endPilferSession()
        state.lastEventAt = 0L

        assertFalse(state.pilferSessionActive)
        assertTrue(state.environmentApproved)
        assertEquals(0L, state.lastEventAt)
    }

    @Test
    fun onlyUpAndCancelEndTheGesture() {
        val ending =
            FreeformPointerAction.entries.filter { FreeformGestureEventPolicy.endsGesture(it) }
        assertEquals(listOf(FreeformPointerAction.Up, FreeformPointerAction.Cancel), ending)
    }

    @Test
    fun onlyMoveUpAndPointerUpWakeTheCancelWatch() {
        val waking =
            FreeformPointerAction.entries.filter { FreeformGestureEventPolicy.wakesCancelWatch(it) }
        // 重复的按下与取消不算：抢流后系统重发的按下到达时，这条流可能已经断开。
        assertEquals(
            listOf(FreeformPointerAction.Move, FreeformPointerAction.Up, FreeformPointerAction.PointerUp),
            waking,
        )
    }

    @Test
    fun pointerStreamIsKeptWhileApprovedAndTheEngineIsStillInAGesture() {
        val inGesture = listOf(GesturePhase.Armed, GesturePhase.Revealing, GesturePhase.Selecting)
        for (phase in GesturePhase.entries) {
            assertEquals(phase in inGesture, FreeformGestureEventPolicy.keepsPointerStream(true, phase))
            // 本次按下没有通过环境校验：任何阶段都不再复制后续事件。
            assertFalse(FreeformGestureEventPolicy.keepsPointerStream(false, phase))
        }
    }

    private fun feed(
        engine: CornerGestureEngine,
        action: FreeformPointerAction,
        pilferSessionActive: Boolean = false,
        pressed: () -> FreeformPointerSample = { FreeformPointerSample(0, 1, 5f, 1995f) },
        moved: () -> FreeformPointerSample = { FreeformPointerSample(0, 1, 30f, 1980f) },
        liftedPointerId: () -> Int = { 0 },
    ): FreeformEngineFeed =
        FreeformGestureEnginePolicy.feed(
            engine,
            action,
            config,
            pilferSessionActive,
            pressed,
            moved,
            liftedPointerId,
        )

    /** 已经激活、正在展开的菜单引擎。 */
    private fun revealedEngine() =
        CornerGestureEngine().apply {
            down(0, 5f, 1995f, config)
            check(move(0, 1, 30f, 1980f, config) is GestureAction.Activate)
        }

    @Test
    fun eachActionReadsOnlyThePositionItNeeds() {
        var pressReads = 0
        var moveReads = 0
        var liftReads = 0
        val pressed = { pressReads++; FreeformPointerSample(0, 1, 5f, 1995f) }
        val moved = { moveReads++; FreeformPointerSample(0, 1, 30f, 1980f) }
        val lifted = { liftReads++; 0 }

        val engine = CornerGestureEngine()
        val down = feed(engine, FreeformPointerAction.Down, pressed = pressed, moved = moved, liftedPointerId = lifted)
        assertEquals(GestureAction.PassThrough, (down as FreeformEngineFeed.Handled).action)
        assertEquals(GesturePhase.Armed, engine.phase)

        val move = feed(engine, FreeformPointerAction.Move, pressed = pressed, moved = moved, liftedPointerId = lifted)
        assertTrue((move as FreeformEngineFeed.Handled).action is GestureAction.Activate)

        val up = feed(engine, FreeformPointerAction.Up, pressed = pressed, moved = moved, liftedPointerId = lifted)
        assertTrue((up as FreeformEngineFeed.Handled).action is GestureAction.Commit)

        assertEquals(1, pressReads)
        assertEquals(1, moveReads)
        assertEquals(1, liftReads)
    }

    @Test
    fun cancelDuringAPilferSessionLeavesTheEngineUntouched() {
        val engine = revealedEngine()
        val feed = feed(engine, FreeformPointerAction.Cancel, pilferSessionActive = true)
        // 抢流后系统重发按下之前到达的取消：交给观察窗，引擎仍停在展开状态。
        assertEquals(FreeformEngineFeed.HoldForCancelWatch, feed)
        assertEquals(GesturePhase.Revealing, engine.phase)
    }

    @Test
    fun cancelOutsideAPilferSessionCancelsTheEngine() {
        val engine = revealedEngine()
        val feed = feed(engine, FreeformPointerAction.Cancel, pilferSessionActive = false)
        assertEquals(GestureAction.Cancel, (feed as FreeformEngineFeed.Handled).action)
        assertEquals(GesturePhase.Cancelling, engine.phase)
    }

    @Test
    fun pointerDownIsIgnoredWithoutReadingAnyPosition() {
        val engine = revealedEngine()
        val feed =
            feed(
                engine,
                FreeformPointerAction.PointerDown,
                pressed = { error("按下不应读取落点") },
                moved = { error("多指按下不应读取位置") },
                liftedPointerId = { error("多指按下不应读取抬起的手指") },
            )
        // 多指按下不取消主手势，只忽略新增的那根手指。
        assertEquals(GestureAction.Ignore, (feed as FreeformEngineFeed.Handled).action)
        assertEquals(GesturePhase.Revealing, engine.phase)
    }

    @Test
    fun pointerUpOfTheTrackingFingerCommitsTheGesture() {
        val engine = revealedEngine()
        val feed = feed(engine, FreeformPointerAction.PointerUp, liftedPointerId = { 0 })
        assertTrue((feed as FreeformEngineFeed.Handled).action is GestureAction.Commit)
    }

    @Test
    fun pointerUpOfAnotherFingerIsIgnored() {
        val engine = revealedEngine()
        val feed = feed(engine, FreeformPointerAction.PointerUp, liftedPointerId = { 7 })
        // 误触的另一根手指抬起：完全忽略，菜单在挑选时保持跟踪。
        assertEquals(GestureAction.Ignore, (feed as FreeformEngineFeed.Handled).action)
        assertEquals(GesturePhase.Revealing, engine.phase)
    }

    @Test
    fun unhandledActionsCancelOnlyAClaimedEngine() {
        val claimed = feed(revealedEngine(), FreeformPointerAction.Other)
        assertEquals(GestureAction.Cancel, (claimed as FreeformEngineFeed.Handled).action)

        val idle = CornerGestureEngine()
        val unclaimed = feed(idle, FreeformPointerAction.Other)
        assertEquals(GestureAction.Ignore, (unclaimed as FreeformEngineFeed.Handled).action)
        assertEquals(GesturePhase.Idle, idle.phase)
    }

    @Test
    fun pressOutsideTheCornerNeverClaimsTheEngine() {
        val engine = CornerGestureEngine()
        feed(engine, FreeformPointerAction.Down, pressed = { FreeformPointerSample(0, 1, 500f, 1000f) })
        val move = feed(engine, FreeformPointerAction.Move)
        assertEquals(GestureAction.PassThrough, (move as FreeformEngineFeed.Handled).action)
        assertEquals(GesturePhase.Idle, engine.phase)
    }
}
