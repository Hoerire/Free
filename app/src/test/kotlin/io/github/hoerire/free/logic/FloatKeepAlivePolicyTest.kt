package io.github.hoerire.free.logic

import io.github.hoerire.free.logic.window.FloatKeepAlivePolicy.DockBasis
import io.github.hoerire.free.logic.window.FloatKeepAlivePolicy.StateAction
import io.github.hoerire.free.logic.window.FloatKeepAlivePolicy.VisibilityAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.window.FloatKeepAlivePolicy

/** 贴边挂机判定的回归用例：每个分支对应一条宿主调用链。 */
class FloatKeepAlivePolicyTest {

    private val listed = listOf("com.tencent.mm")

    private fun dockBasis(
        pendingMarked: Boolean,
        dockingSupported: Boolean,
        packageName: String?,
        userLeaving: Boolean,
    ): DockBasis =
        FloatKeepAlivePolicy.dockBasis(pendingMarked, dockingSupported, listed, packageName, userLeaving)

    // ==================== 保活范围 ====================

    @Test
    fun snapshotReloadNeedsUserLeavingAndFloatingTask() {
        assertTrue(FloatKeepAlivePolicy.shouldReloadSnapshot(true, true) { true })
        // 应用内跳转、任务已不在贴边浮标列表、ROM 不支持贴边：都不重读配置。
        assertFalse(FloatKeepAlivePolicy.shouldReloadSnapshot(true, false) { true })
        assertFalse(FloatKeepAlivePolicy.shouldReloadSnapshot(true, true) { false })
        assertFalse(FloatKeepAlivePolicy.shouldReloadSnapshot(false, true) { true })
    }

    @Test
    fun snapshotReloadQueriesFloatListOnlyWhenNeeded() {
        // 贴边浮标列表的查询走反射，位于可见性守卫的调用热路径：前置条件不满足时不得查询。
        var queries = 0
        val floating = { queries++; true }
        FloatKeepAlivePolicy.shouldReloadSnapshot(false, true, floating)
        FloatKeepAlivePolicy.shouldReloadSnapshot(true, false, floating)
        assertEquals(0, queries)
        assertTrue(FloatKeepAlivePolicy.shouldReloadSnapshot(true, true, floating))
        assertEquals(1, queries)
    }

    @Test
    fun pendingMarkKeepsTaskBeforeFloatExists() {
        // 自动贴边已挂起标记：即使 ROM 判定不支持、也不是用户离开，仍然接管。
        assertEquals(DockBasis.PENDING_MARK, dockBasis(true, false, "com.other.app", false))
    }

    @Test
    fun listedAppPauseKeepsTaskBeforeFloatExists() {
        assertEquals(DockBasis.PAUSE_OF_LISTED_APP, dockBasis(false, true, "com.tencent.mm", true))
    }

    @Test
    fun inAppPauseOfListedAppIsNotKeptBeforeFloatExists() {
        // 应用内跳转（userLeaving=false）不得拦截，否则应用内打开新页面也会被当成切走。
        assertEquals(DockBasis.NONE, dockBasis(false, true, "com.tencent.mm", false))
    }

    @Test
    fun unlistedAppOrUnsupportedRomIsNotKeptBeforeFloatExists() {
        assertEquals(DockBasis.NONE, dockBasis(false, true, "com.other.app", true))
        assertEquals(DockBasis.NONE, dockBasis(false, true, null, true))
        assertEquals(DockBasis.NONE, dockBasis(false, false, "com.tencent.mm", true))
    }

    @Test
    fun keptFloatNeedsValidTaskNotClosingAndFloatingOrTracked() {
        assertTrue(FloatKeepAlivePolicy.isKeptFloat(7, closing = false, floating = { true }, tracked = false))
        // 贴边浮标已被宿主先摘掉：本轮接管过的任务仍算数。
        assertTrue(FloatKeepAlivePolicy.isKeptFloat(7, closing = false, floating = { false }, tracked = true))
        assertFalse(FloatKeepAlivePolicy.isKeptFloat(7, closing = false, floating = { false }, tracked = false))
        // 用户主动关窗期间不算。
        assertFalse(FloatKeepAlivePolicy.isKeptFloat(7, closing = true, floating = { true }, tracked = true))
        assertFalse(FloatKeepAlivePolicy.isKeptFloat(0, closing = false, floating = { true }, tracked = true))
        assertFalse(FloatKeepAlivePolicy.isKeptFloat(-1, closing = false, floating = { true }, tracked = true))
    }

    @Test
    fun keptFloatQueriesFloatListOnlyForValidTaskOutsideClosing() {
        // 任务号无效或处于关窗期间时不查询贴边浮标列表。
        var queries = 0
        val floating = { queries++; true }
        FloatKeepAlivePolicy.isKeptFloat(0, closing = false, floating = floating, tracked = true)
        FloatKeepAlivePolicy.isKeptFloat(7, closing = true, floating = floating, tracked = true)
        assertEquals(0, queries)
        assertTrue(FloatKeepAlivePolicy.isKeptFloat(7, closing = false, floating = floating, tracked = false))
        assertEquals(1, queries)
    }

    @Test
    fun visibilityIsKeptOnlyOutsideRelayout() {
        assertTrue(FloatKeepAlivePolicy.shouldKeepVisible(kept = true, relayouting = false))
        assertFalse(FloatKeepAlivePolicy.shouldKeepVisible(kept = true, relayouting = true))
        assertFalse(FloatKeepAlivePolicy.shouldKeepVisible(kept = false, relayouting = false))
    }

    // ==================== 可见性请求 ====================

    @Test
    fun makeInvisibleIsSkippedOnlyForKeptGame() {
        assertEquals(VisibilityAction.KEEP_VISIBLE, FloatKeepAlivePolicy.makeInvisible({ true }, { true }))
        assertEquals(VisibilityAction.PROCEED, FloatKeepAlivePolicy.makeInvisible({ true }, { false }))
        assertEquals(VisibilityAction.PROCEED, FloatKeepAlivePolicy.makeInvisible({ false }, { true }))
    }

    @Test
    fun gameIsNotLookedUpWhenTaskIsNotKeptVisible() {
        var lookedUp = false
        val action = FloatKeepAlivePolicy.makeInvisible({ false }, { lookedUp = true; false })
        assertEquals(VisibilityAction.PROCEED, action)
        // 提前查询会给每个应用的 makeInvisible 增加游戏识别日志。
        assertFalse(lookedUp)
    }

    @Test
    fun nonGameRaiseIsDenied() {
        val action =
            FloatKeepAlivePolicy.visibleRequested(
                visible = true,
                keep = true,
                game = false,
                keepVisible = { false },
                stillKept = { true },
                unfloating = { false },
            )
        assertEquals(VisibilityAction.DENY_RAISE, action)
    }

    @Test
    fun nonGameRaiseIsAllowedRightAfterFloatOpened() {
        val action =
            FloatKeepAlivePolicy.visibleRequested(
                visible = true,
                keep = true,
                game = false,
                keepVisible = { false },
                stillKept = { true },
                unfloating = { true },
            )
        assertEquals(VisibilityAction.PROCEED_UNFLOATING, action)
    }

    @Test
    fun gameHideRequestIsRewrittenToVisible() {
        val action =
            FloatKeepAlivePolicy.visibleRequested(
                visible = false,
                keep = true,
                game = true,
                keepVisible = { true },
                stillKept = { true },
                unfloating = { false },
            )
        assertEquals(VisibilityAction.KEEP_VISIBLE, action)
    }

    @Test
    fun hideRequestIsNotRewrittenDuringRelayout() {
        val action =
            FloatKeepAlivePolicy.visibleRequested(
                visible = false,
                keep = true,
                game = true,
                keepVisible = { false },
                stillKept = { true },
                unfloating = { false },
            )
        assertEquals(VisibilityAction.PROCEED_RELEASED, action)
    }

    @Test
    fun releaseAndRaiseOfKeptTasksAreReported() {
        val released =
            FloatKeepAlivePolicy.visibleRequested(
                visible = false,
                keep = true,
                game = false,
                keepVisible = { false },
                stillKept = { true },
                unfloating = { false },
            )
        val raised =
            FloatKeepAlivePolicy.visibleRequested(
                visible = true,
                keep = false,
                game = false,
                keepVisible = { false },
                stillKept = { true },
                unfloating = { false },
            )
        assertEquals(VisibilityAction.PROCEED_RELEASED, released)
        assertEquals(VisibilityAction.PROCEED_RAISED, raised)
    }

    @Test
    fun unrelatedRequestsProceedWithoutReadingPermits() {
        var permitLookups = 0
        var stateLookups = 0
        val action =
            FloatKeepAlivePolicy.visibleRequested(
                visible = true,
                keep = false,
                game = false,
                keepVisible = { stateLookups++; false },
                stillKept = { stateLookups++; false },
                unfloating = { permitLookups++; false },
            )
        assertEquals(VisibilityAction.PROCEED, action)
        assertEquals(0, permitLookups)
        // 可见性守卫只在「请求不可见」时读取。
        assertEquals(1, stateLookups)
        assertEquals(
            VisibilityAction.PROCEED,
            FloatKeepAlivePolicy.visibleRequested(null, false, false, { false }, { false }, { false }),
        )
    }

    @Test
    fun setVisibilityDeniesNonGameRaiseUnlessFloatJustOpened() {
        assertEquals(
            VisibilityAction.DENY_RAISE,
            FloatKeepAlivePolicy.visibilitySet(true, true, { false }, { false }),
        )
        assertEquals(
            VisibilityAction.PROCEED_UNFLOATING,
            FloatKeepAlivePolicy.visibilitySet(true, true, { false }, { true }),
        )
    }

    @Test
    fun setVisibilityIgnoresHideRequestsAndUnkeptTasks() {
        var lookedUp = false
        assertEquals(
            VisibilityAction.PROCEED,
            FloatKeepAlivePolicy.visibilitySet(false, true, { lookedUp = true; false }, { false }),
        )
        assertEquals(
            VisibilityAction.PROCEED,
            FloatKeepAlivePolicy.visibilitySet(true, false, { lookedUp = true; false }, { false }),
        )
        // 游戏应用的可见性请求照常放行。
        assertEquals(VisibilityAction.PROCEED, FloatKeepAlivePolicy.visibilitySet(true, true, { true }, { false }))
        assertFalse(lookedUp)
    }

    // ==================== 状态迁移与暂停 ====================

    @Test
    fun stopStatesOfKeptTasksAreSkipped() {
        for (state in FloatKeepAlivePolicy.STOP_STATES) {
            assertEquals(StateAction.SKIP, FloatKeepAlivePolicy.stateChange(state) { true })
        }
    }

    @Test
    fun otherStatesOfKeptTasksProceedWithTrace() {
        assertEquals(StateAction.PROCEED_KEPT, FloatKeepAlivePolicy.stateChange("RESUMED") { true })
    }

    @Test
    fun unrelatedStatesProceedWithMinimalStateReads() {
        var lookups = 0
        // 停止态先判断是否跳过，再判断是否留痕：未接管的任务读取两次。
        assertEquals(StateAction.PROCEED, FloatKeepAlivePolicy.stateChange("STOPPING") { lookups++; false })
        assertEquals(2, lookups)
        // 非停止态只判断是否留痕：读取一次。
        assertEquals(StateAction.PROCEED, FloatKeepAlivePolicy.stateChange("PAUSING") { lookups++; false })
        assertEquals(3, lookups)
        // 状态名为空时不涉及任何任务。
        assertEquals(StateAction.PROCEED, FloatKeepAlivePolicy.stateChange(null) { lookups++; true })
        assertEquals(3, lookups)
    }

    @Test
    fun userLeavingIsTheFirstBooleanArgument() {
        assertTrue(FloatKeepAlivePolicy.userLeavingOf(listOf("token", true, false)))
        assertFalse(FloatKeepAlivePolicy.userLeavingOf(listOf("token", false, true)))
        assertFalse(FloatKeepAlivePolicy.userLeavingOf(emptyList()))
    }

    // ==================== 移出贴边浮标 ====================

    @Test
    fun fullScreenResetNeedsSwitchKeptTaskAndGuardedMoment() {
        assertTrue(FloatKeepAlivePolicy.shouldSkipFullScreenReset(true, { true }, { true }))
        assertFalse(FloatKeepAlivePolicy.shouldSkipFullScreenReset(false, { true }, { true }))
        assertFalse(FloatKeepAlivePolicy.shouldSkipFullScreenReset(true, { false }, { true }))
        assertFalse(FloatKeepAlivePolicy.shouldSkipFullScreenReset(true, { true }, { false }))
    }

    @Test
    fun appStartIsDetectedFromStackEntryNames() {
        val appStart =
            arrayOf(
                StackTraceElement("com.android.server.wm.Task", "startActivityLocked", "Task.java", 1),
                StackTraceElement("com.android.server.wm.ActivityTaskSupervisor", "realStartActivity", "A.java", 1),
            )
        val userAction =
            arrayOf(StackTraceElement("com.android.server.wm.Task", "moveTaskToFront", "Task.java", 1))
        val plain = arrayOf(StackTraceElement("com.android.server.wm.Task", "resize", "Task.java", 1))
        assertTrue(FloatKeepAlivePolicy.isAppStartOnStack(appStart))
        assertTrue(FloatKeepAlivePolicy.isAppStartOnStack(userAction))
        assertFalse(FloatKeepAlivePolicy.isAppStartOnStack(plain))
        assertFalse(FloatKeepAlivePolicy.isAppStartOnStack(emptyArray()))
    }

    @Test
    fun ejectIsBlockedOnlyForFloatingTaskInsideSuppressWindow() {
        assertTrue(FloatKeepAlivePolicy.shouldBlockEject(7, { true }, { true }))
        assertFalse(FloatKeepAlivePolicy.shouldBlockEject(0, { true }, { true }))
        assertFalse(FloatKeepAlivePolicy.shouldBlockEject(7, { false }, { true }))
        assertFalse(FloatKeepAlivePolicy.shouldBlockEject(7, { true }, { false }))
    }

    @Test
    fun ejectIsNotQueriedForUnknownTask() {
        var lookups = 0
        assertFalse(FloatKeepAlivePolicy.shouldBlockEject(-1, { lookups++; true }, { lookups++; true }))
        assertEquals(0, lookups)
    }

    @Test
    fun suppressWindowEndsAtItsDeadline() {
        assertTrue(FloatKeepAlivePolicy.isEjectSuppressed(nowMs = 2_499L, suppressUntilMs = 2_500L))
        assertFalse(FloatKeepAlivePolicy.isEjectSuppressed(nowMs = 2_500L, suppressUntilMs = 2_500L))
    }

    @Test
    fun floatSelfStartNeedsFloatingSourceAndNewPageOfSameApp() {
        assertTrue(FloatKeepAlivePolicy.isFloatSelfStart(7, "com.short.drama", 2, "com.short.drama"))
        // 只有一个页面：不是起新页面。
        assertFalse(FloatKeepAlivePolicy.isFloatSelfStart(7, "com.short.drama", 1, "com.short.drama"))
        // 最后一个页面属于其它应用：是跳转到别的应用。
        assertFalse(FloatKeepAlivePolicy.isFloatSelfStart(7, "com.short.drama", 2, "com.other.app"))
        // 来源任务不在贴边浮标列表里，或取不到来源应用。
        assertFalse(FloatKeepAlivePolicy.isFloatSelfStart(-1, "com.short.drama", 2, "com.short.drama"))
        assertFalse(FloatKeepAlivePolicy.isFloatSelfStart(7, null, 2, null))
    }

    // ==================== 整屏重排的复查时点 ====================

    @Test
    fun rotationGuardIsDroppedAtEveryCheck() {
        // 第一个复查时点即等于过渡余量：首次复查压回窗口后守卫即收回。
        assertFalse(FloatKeepAlivePolicy.dropsRotationGuard(FloatKeepAlivePolicy.ROTATION_SETTLE_MS - 1))
        for (delay in FloatKeepAlivePolicy.ROTATION_CHECK_DELAYS_MS) {
            assertTrue(FloatKeepAlivePolicy.dropsRotationGuard(delay))
        }
    }

    @Test
    fun unlockGuardIsDroppedOnlyAtLastCheck() {
        val checks = FloatKeepAlivePolicy.UNLOCK_CHECK_DELAYS_MS
        for (delay in checks.dropLast(1)) {
            assertFalse(FloatKeepAlivePolicy.dropsUnlockGuard(delay))
        }
        assertTrue(FloatKeepAlivePolicy.dropsUnlockGuard(checks.last()))
    }
}
