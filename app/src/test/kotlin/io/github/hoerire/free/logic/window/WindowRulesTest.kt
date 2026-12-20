package io.github.hoerire.free.logic.window

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.config.OutsideTapCloseMode
import io.github.hoerire.free.config.ZoomScenario
import io.github.hoerire.free.gesture.ScreenRect
import io.github.hoerire.free.hook.launch.ZoomLaunchHostQueries
import io.github.hoerire.free.hook.launch.ZoomLaunchSpec
import io.github.hoerire.free.logic.radial.FreeformZoomState.FULLSCREEN
import io.github.hoerire.free.logic.radial.FreeformZoomState.MINI
import io.github.hoerire.free.logic.radial.FreeformZoomState.ORDINARY
import io.github.hoerire.free.logic.radial.FreeformZoomState.READY
import io.github.hoerire.free.logic.window.AutoDockActionFallback
import io.github.hoerire.free.logic.window.AutoDockActionFallback.Entry
import io.github.hoerire.free.logic.window.AutoDockActionFallback.MAX_INVOKES
import io.github.hoerire.free.logic.window.AutoDockActionFallback.MAX_WAIT_MS
import io.github.hoerire.free.logic.window.AutoDockActionFallback.Route
import io.github.hoerire.free.logic.window.AutoDockActionFallback.Step
import io.github.hoerire.free.logic.window.AutoDockActionGate
import io.github.hoerire.free.logic.window.AutoDockActionOrientation
import io.github.hoerire.free.logic.window.AutoDockActionOrientation.LANDSCAPE
import io.github.hoerire.free.logic.window.AutoDockActionOrientation.PORTRAIT
import io.github.hoerire.free.logic.window.AutoDockActionOrientation.SOURCE_BOUNDS
import io.github.hoerire.free.logic.window.AutoDockActionOrientation.SOURCE_CONFIGURATION
import io.github.hoerire.free.logic.window.AutoDockActionOrientation.SOURCE_DECLARED
import io.github.hoerire.free.logic.window.AutoDockActionOrientation.SOURCE_NONE
import io.github.hoerire.free.logic.window.AutoDockActionOrientation.SOURCE_REMEMBERED
import io.github.hoerire.free.logic.window.AutoDockActionOrientation.UNSPECIFIED
import io.github.hoerire.free.logic.window.AutoDockActionOutcome
import io.github.hoerire.free.logic.window.AutoDockActionOutcome.FailedMigration
import io.github.hoerire.free.logic.window.AutoDockPolicy
import io.github.hoerire.free.logic.window.AutoDockTakeoverWindow
import io.github.hoerire.free.logic.window.FloatHandleBarGeometry
import io.github.hoerire.free.logic.window.FloatHandleWhiteBarAction.Apply
import io.github.hoerire.free.logic.window.FloatHandleWhiteBarAction.None
import io.github.hoerire.free.logic.window.FloatHandleWhiteBarAction.Restore
import io.github.hoerire.free.logic.window.FloatHandleWhiteBarFadeRange
import io.github.hoerire.free.logic.window.FloatHandleWhiteBarFadeRules
import io.github.hoerire.free.logic.window.FloatHandleWhiteBarGeometry
import io.github.hoerire.free.logic.window.FloatHandleWhiteBarRules
import io.github.hoerire.free.logic.window.FloatHandleWhiteBarRules.MODE_FREE
import io.github.hoerire.free.logic.window.FloatHandleWhiteBarRules.MODE_FULL
import io.github.hoerire.free.logic.window.FloatHandleWhiteBarRules.MODE_HALF
import io.github.hoerire.free.logic.window.FloatHandleWhiteBarRules.MODE_NONE
import io.github.hoerire.free.logic.window.FloatKeepAliveBackgroundPolicy
import io.github.hoerire.free.logic.window.FloatKeepAliveFreezeMatch
import io.github.hoerire.free.logic.window.FloatKeepAliveGamePolicy
import io.github.hoerire.free.logic.window.FloatKeepAlivePermitWindows
import io.github.hoerire.free.logic.window.FloatKeepAlivePolicy
import io.github.hoerire.free.logic.window.FloatKeepAlivePolicy.DockBasis
import io.github.hoerire.free.logic.window.FloatKeepAlivePolicy.StateAction
import io.github.hoerire.free.logic.window.FloatKeepAlivePolicy.VisibilityAction
import io.github.hoerire.free.logic.window.OutsideTapCloseBottomStrip
import io.github.hoerire.free.logic.window.OutsideTapCloseEvictionOrder
import io.github.hoerire.free.logic.window.OutsideTapCloseExitVerdict
import io.github.hoerire.free.logic.window.OutsideTapCloseModePolicy
import io.github.hoerire.free.logic.window.OutsideTapCloseRegionPolicy
import io.github.hoerire.free.logic.window.OutsideTapCloseReleasePolicy
import io.github.hoerire.free.logic.window.ZoomLaunchHost
import io.github.hoerire.free.logic.window.ZoomLaunchInjectMemory
import io.github.hoerire.free.logic.window.ZoomLaunchInjectPolicy
import io.github.hoerire.free.logic.window.ZoomLaunchLog
import io.github.hoerire.free.logic.window.ZoomLaunchNoticeScene
import io.github.hoerire.free.logic.window.ZoomLaunchNoticeSteps
import io.github.hoerire.free.logic.window.ZoomLaunchPreempt
import io.github.hoerire.free.logic.window.ZoomLaunchPreemptPolicy
import io.github.hoerire.free.logic.window.ZoomLaunchReason
import io.github.hoerire.free.logic.window.ZoomLaunchRequest
import io.github.hoerire.free.logic.window.ZoomLaunchRules

// ==== 来源：hook/launch/ZoomLaunchNoticeSceneTest.kt ====
/** 系统界面发布的场景值与判定层场景的换算；只引用常量，不触碰 Android 类。 */
class ZoomLaunchNoticeSceneTest {
    @Test
    fun `通知横幅与通知中心的场景值各自换算，其余按未知`() {
        assertEquals(ZoomLaunchNoticeScene.HeadsUp, ZoomLaunchHostQueries.noticeSceneOf(ZoomLaunchSpec.SCENE_HEADS_UP))
        assertEquals(ZoomLaunchNoticeScene.Notice, ZoomLaunchHostQueries.noticeSceneOf(ZoomLaunchSpec.SCENE_NOTICE))
        assertEquals(ZoomLaunchNoticeScene.Unknown, ZoomLaunchHostQueries.noticeSceneOf(0))
        assertEquals(ZoomLaunchNoticeScene.Unknown, ZoomLaunchHostQueries.noticeSceneOf(3))
        assertEquals(ZoomLaunchNoticeScene.Unknown, ZoomLaunchHostQueries.noticeSceneOf(-1))
    }
}

// ==== 来源：logic/AutoDockActionFallbackTest.kt ====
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

// ==== 来源：logic/AutoDockActionGateTest.kt ====
class AutoDockActionGateTest {

    private class FakeTask(val id: Int, val flexible: Boolean)

    private fun select(
        recordedTaskId: Int,
        tasks: List<FakeTask>,
        reads: MutableList<String> = mutableListOf(),
    ): AutoDockActionGate.TargetSelection<FakeTask> =
        AutoDockActionGate.selectTarget(
            recordedTaskId = recordedTaskId,
            samePackageTasks = tasks,
            taskIdOf = {
                reads += "id" + it.id
                it.id
            },
            inFlexibleScenario = {
                reads += "flex" + it.id
                it.flexible
            },
        )

    private fun covering(
        focused: FakeTask?,
        targetId: Int = 20,
        focusedPartialWindow: Boolean = false,
        reads: MutableList<String> = mutableListOf(),
    ): FakeTask? =
        AutoDockActionGate.partialForegroundCovering(
            focusedTask = {
                reads += "focus"
                focused
            },
            targetTaskId = {
                reads += "targetId"
                targetId
            },
            taskIdOf = {
                reads += "id" + it.id
                it.id
            },
            inFlexibleScenario = {
                reads += "flex" + it.id
                it.flexible
            },
            isPartialWindow = {
                reads += "partial" + it.id
                focusedPartialWindow
            },
        )

    @Test
    fun recordedTaskIdSelectsThatTaskWithoutReadingForms() {
        val fullscreen = FakeTask(9, flexible = false)
        val reads = mutableListOf<String>()
        val selection = select(9, listOf(FakeTask(5, true), fullscreen), reads)

        assertSame(fullscreen, selection.task)
        assertFalse(selection.recordedTaskIdMissed)
        assertEquals(listOf("id5", "id9"), reads)
    }

    @Test
    fun recordedTaskIdStopsReadingAtTheMatch() {
        val target = FakeTask(7, flexible = true)
        val reads = mutableListOf<String>()
        val selection = select(7, listOf(FakeTask(5, false), target, FakeTask(8, false)), reads)

        // 任务号命中即选定，不再读形态；选定之后是否接管由收窗路径判定。
        assertSame(target, selection.task)
        assertEquals(listOf("id5", "id7"), reads)
    }

    @Test
    fun missedRecordedTaskIdFallsBackToFirstTaskOutsideFlexibleScenario() {
        val fullscreen = FakeTask(8, flexible = false)
        val reads = mutableListOf<String>()
        val selection = select(99, listOf(FakeTask(5, true), fullscreen, FakeTask(6, true)), reads)

        assertSame(fullscreen, selection.task)
        assertTrue(selection.recordedTaskIdMissed)
        // 任务号没有命中后按包名找：形态读取到第一个不在浮动场景的任务为止。
        assertEquals(listOf("id5", "id8", "id6", "flex5", "flex8"), reads)
    }

    @Test
    fun missingRecordedTaskIdSelectsByPackageOnly() {
        val reads = mutableListOf<String>()
        val selection = select(0, listOf(FakeTask(5, true), FakeTask(6, false)), reads)

        assertEquals(6, selection.task?.id)
        assertFalse(selection.recordedTaskIdMissed)
        assertEquals(listOf("flex5", "flex6"), reads)
    }

    @Test
    fun tasksAllInFlexibleScenarioSelectNothing() {
        val missed = select(99, listOf(FakeTask(5, true)))
        assertNull(missed.task)
        assertTrue(missed.recordedTaskIdMissed)

        val byPackage = select(0, listOf(FakeTask(5, true)))
        assertNull(byPackage.task)
        assertFalse(byPackage.recordedTaskIdMissed)
    }

    @Test
    fun noForegroundDoesNotCoverTheTarget() {
        val reads = mutableListOf<String>()
        assertNull(covering(focused = null, reads = reads))
        // 没有焦点任务时不读任务号，也不读形态。
        assertEquals(listOf("focus"), reads)
    }

    @Test
    fun foregroundIsTheTargetItself() {
        val reads = mutableListOf<String>()
        assertNull(covering(focused = FakeTask(20, flexible = false), reads = reads))
        assertEquals(listOf("focus", "id20", "targetId"), reads)
    }

    @Test
    fun flexibleForegroundCoversTheTargetWithoutReadingTheWindowingMode() {
        val reads = mutableListOf<String>()
        val foreground = FakeTask(21, flexible = true)
        assertSame(foreground, covering(focused = foreground, reads = reads))
        // 焦点属于浮动场景即可定论，不再读 windowing mode。
        assertEquals(listOf("focus", "id21", "targetId", "flex21"), reads)
    }

    @Test
    fun splitScreenForegroundCoversTheTarget() {
        val reads = mutableListOf<String>()
        val foreground = FakeTask(21, flexible = false)
        assertSame(foreground, covering(focused = foreground, focusedPartialWindow = true, reads = reads))
        assertEquals(listOf("focus", "id21", "targetId", "flex21", "partial21"), reads)
    }

    @Test
    fun fullscreenForegroundDoesNotCoverTheTarget() {
        assertNull(covering(focused = FakeTask(21, flexible = false)))
    }

    @Test
    fun cloneOfTheTargetCountsAsAnotherForeground() {
        // 分身与目标包名相同、任务号不同：它是盖在目标上面的另一份实例。
        val clone = FakeTask(22, flexible = false)
        assertSame(clone, covering(focused = clone, targetId = 20, focusedPartialWindow = true))
    }

    @Test
    fun partialWindowingModesAreRecognized() {
        for (mode in AutoDockActionGate.PARTIAL_WINDOWING_MODES) {
            assertTrue("mode " + mode, AutoDockActionGate.isPartialWindowingMode(mode))
        }
        assertFalse(AutoDockActionGate.isPartialWindowingMode(0))
        assertFalse(AutoDockActionGate.isPartialWindowingMode(1))
        assertFalse(AutoDockActionGate.isPartialWindowingMode(7))
    }

    @Test
    fun missingWindowingModeCountsAsFullscreen() {
        // 取不到 windowing mode 时按全屏处理，不因反射缺失而放弃收窗。
        assertFalse(AutoDockActionGate.isPartialWindowingMode(null))
    }

    @Test
    fun takeoverWindowBlocksTheSameTaskUntilItExpires() {
        var now = 1_000L
        val window = AutoDockTakeoverWindow(windowMs = 2_500L)
        assertFalse(window.isPending(7, nowMs = { now }))

        window.markPending(7, now)
        now += 2_499L
        assertTrue(window.isPending(7, nowMs = { now }))

        now += 1L
        assertFalse(window.isPending(7, nowMs = { now }))
    }

    @Test
    fun takeoverWindowDoesNotBlockOtherOrUnknownTasks() {
        val window = AutoDockTakeoverWindow(windowMs = 2_500L)
        window.markPending(7, 1_000L)

        assertFalse(window.isPending(8, nowMs = { 1_000L }))
        assertFalse(window.isPending(-1, nowMs = { 1_000L }))
    }

    @Test
    fun remarkingRefreshesTheWindow() {
        var now = 1_000L
        val window = AutoDockTakeoverWindow(windowMs = 2_500L)
        window.markPending(7, now)
        now += 2_000L
        window.markPending(7, now)
        now += 2_000L

        assertTrue(window.isPending(7, nowMs = { now }))
    }

    @Test
    fun takeoverWindowReadsTheClockOnlyForTheMarkedTask() {
        var clockReads = 0
        val now = {
            clockReads++
            1_000L
        }
        val window = AutoDockTakeoverWindow(windowMs = 2_500L)

        window.isPending(7, nowMs = now)
        assertEquals(0, clockReads)

        window.markPending(7, 1_000L)
        window.isPending(8, nowMs = now)
        window.isPending(-1, nowMs = now)
        assertEquals(0, clockReads)

        window.isPending(7, nowMs = now)
        assertEquals(1, clockReads)
    }
}

// ==== 来源：logic/AutoDockActionOrientationTest.kt ====
class AutoDockActionOrientationTest {

    private fun resolve(
        remembered: Int = UNSPECIFIED,
        declared: Int = UNSPECIFIED,
        fromConfiguration: Int = UNSPECIFIED,
        fromBounds: Int = UNSPECIFIED,
        reads: MutableList<String> = mutableListOf(),
    ): AutoDockActionOrientation.Choice =
        AutoDockActionOrientation.resolve(
            remembered = {
                reads += "remembered"
                remembered
            },
            declared = {
                reads += "declared"
                declared
            },
            fromConfiguration = {
                reads += "config"
                fromConfiguration
            },
            fromBounds = {
                reads += "bounds"
                fromBounds
            },
        )

    @Test
    fun orientationRecordedInTheForegroundComesFirst() {
        val reads = mutableListOf<String>()
        val choice = resolve(remembered = PORTRAIT, declared = LANDSCAPE, reads = reads)

        assertEquals(PORTRAIT, choice.orientation)
        assertEquals(SOURCE_REMEMBERED, choice.source)
        // 前台时刻记下的方向足以定论，其余来源不读取。
        assertEquals(listOf("remembered"), reads)
    }

    @Test
    fun declaredOrientationIsNext() {
        val reads = mutableListOf<String>()
        val choice = resolve(declared = LANDSCAPE, fromConfiguration = PORTRAIT, reads = reads)

        assertEquals(LANDSCAPE, choice.orientation)
        assertEquals(SOURCE_DECLARED, choice.source)
        assertEquals(listOf("remembered", "declared"), reads)
    }

    @Test
    fun configurationOrientationIsThird() {
        val reads = mutableListOf<String>()
        val choice = resolve(fromConfiguration = PORTRAIT, fromBounds = LANDSCAPE, reads = reads)

        assertEquals(PORTRAIT, choice.orientation)
        assertEquals(SOURCE_CONFIGURATION, choice.source)
        assertEquals(listOf("remembered", "declared", "config"), reads)
    }

    @Test
    fun boundsAreTheLastSource() {
        val reads = mutableListOf<String>()
        val choice = resolve(fromBounds = LANDSCAPE, reads = reads)

        assertEquals(LANDSCAPE, choice.orientation)
        assertEquals(SOURCE_BOUNDS, choice.source)
        assertEquals(listOf("remembered", "declared", "config", "bounds"), reads)
    }

    @Test
    fun noSourceLeavesTheOrientationUnspecified() {
        val choice = resolve()
        assertEquals(UNSPECIFIED, choice.orientation)
        assertEquals(SOURCE_NONE, choice.source)
    }

    @Test
    fun outOfRangeValuesFromEarlierSourcesAreSkipped() {
        // 未指定（-2）及其它负值不算方向，继续看下一个来源。
        assertEquals(SOURCE_DECLARED, resolve(remembered = -2, declared = PORTRAIT).source)
        assertEquals(SOURCE_DECLARED, resolve(remembered = -1, declared = PORTRAIT).source)
        assertEquals(SOURCE_BOUNDS, resolve(declared = -2, fromConfiguration = -1, fromBounds = PORTRAIT).source)
    }

    @Test
    fun boundsDecideByWidthAgainstHeight() {
        assertEquals(LANDSCAPE, AutoDockActionOrientation.ofBounds(2400, 1080))
        assertEquals(PORTRAIT, AutoDockActionOrientation.ofBounds(1080, 2400))
        assertEquals(PORTRAIT, AutoDockActionOrientation.ofBounds(1080, 1080))
    }

    @Test
    fun emptyBoundsDecideNothing() {
        assertEquals(UNSPECIFIED, AutoDockActionOrientation.ofBounds(0, 2400))
        assertEquals(UNSPECIFIED, AutoDockActionOrientation.ofBounds(1080, 0))
        assertEquals(UNSPECIFIED, AutoDockActionOrientation.ofBounds(-5, 2400))
    }

    @Test
    fun configurationValuesMapToActivityOrientations() {
        assertEquals(PORTRAIT, AutoDockActionOrientation.ofConfiguration(1))
        assertEquals(LANDSCAPE, AutoDockActionOrientation.ofConfiguration(2))
        assertEquals(UNSPECIFIED, AutoDockActionOrientation.ofConfiguration(0))
        assertEquals(UNSPECIFIED, AutoDockActionOrientation.ofConfiguration(3))
        assertEquals(UNSPECIFIED, AutoDockActionOrientation.ofConfiguration(null))
    }

    @Test
    fun sourceLabelsMatchTheOrientationLogCode() {
        // 日志码 AUTO_DOCK_ORIENT_*_src<来源> 的来源字段不随常量名变化。
        assertEquals("remembered", SOURCE_REMEMBERED)
        assertEquals("declared", SOURCE_DECLARED)
        assertEquals("config", SOURCE_CONFIGURATION)
        assertEquals("bounds", SOURCE_BOUNDS)
        assertEquals("none", SOURCE_NONE)
    }

    @Test
    fun orientationValuesFollowActivityInfo() {
        assertEquals(-2, UNSPECIFIED)
        assertEquals(0, LANDSCAPE)
        assertEquals(1, PORTRAIT)
    }
}

// ==== 来源：logic/AutoDockActionOutcomeTest.kt ====
class AutoDockActionOutcomeTest {

    @Test
    fun visibleTaskLosesItsFloatHandleAndFallsBack() {
        // 窗口仍可见：贴边浮标与全屏窗口同时存在，撤掉贴边浮标并回退两步转换。
        assertEquals(
            FailedMigration.RemoveHandleAndFallBack,
            AutoDockActionOutcome.afterMigrationFailed { true },
        )
    }

    @Test
    fun hiddenTaskKeepsItsFloatHandle() {
        // 迁移只完成了一半：贴边浮标是回到该应用的唯一入口，不能撤。
        assertEquals(
            FailedMigration.KeepHandle,
            AutoDockActionOutcome.afterMigrationFailed { false },
        )
    }

    @Test
    fun visibilityIsReadExactlyOnce() {
        var reads = 0
        AutoDockActionOutcome.afterMigrationFailed {
            reads++
            false
        }
        assertEquals(1, reads)
    }
}

// ==== 来源：logic/AutoDockPolicyTest.kt ====
class AutoDockPolicyTest {

    private val selected = listOf("com.tencent.mm", "com.miHoYo.Yuanshen")

    @Test
    fun transientForegroundsAreRecognized() {
        assertTrue(AutoDockPolicy.isTransientForeground("com.android.systemui"))
        assertTrue(AutoDockPolicy.isTransientForeground("com.android.permissioncontroller"))
        assertTrue(AutoDockPolicy.isTransientForeground("com.android.intentresolver"))
        assertTrue(AutoDockPolicy.isTransientForeground("com.android.documentsui"))
        assertTrue(AutoDockPolicy.isTransientForeground("com.oplus.securitypermission"))
        assertFalse(AutoDockPolicy.isTransientForeground("com.tencent.mm"))
        assertFalse(AutoDockPolicy.isTransientForeground("com.android.launcher"))
        assertFalse(AutoDockPolicy.isTransientForeground(null))
    }

    @Test
    fun listedAppDocksWhenReturningHome() {
        assertTrue(
            AutoDockPolicy.shouldDock(true, selected, "com.tencent.mm", "com.android.launcher"),
        )
    }

    @Test
    fun listedAppDocksWhenSwitchingToAnotherApp() {
        assertTrue(
            AutoDockPolicy.shouldDock(true, selected, "com.tencent.mm", "com.tencent.mobileqq"),
        )
    }

    @Test
    fun listedAppDocksWhenSwitchingToAnotherListedApp() {
        assertTrue(
            AutoDockPolicy.shouldDock(true, selected, "com.tencent.mm", "com.miHoYo.Yuanshen"),
        )
    }

    @Test
    fun stayingInSameAppDocksNothing() {
        assertFalse(
            AutoDockPolicy.shouldDock(true, selected, "com.tencent.mm", "com.tencent.mm"),
        )
    }

    @Test
    fun transientForegroundDocksNothing() {
        // 权限弹窗 / 分享面板 / 锁屏只是盖在原应用上面，不算回到后台。
        assertFalse(
            AutoDockPolicy.shouldDock(
                true,
                selected,
                "com.tencent.mm",
                "com.android.permissioncontroller",
            ),
        )
        assertFalse(
            AutoDockPolicy.shouldDock(true, selected, "com.tencent.mm", "com.android.systemui"),
        )
    }

    @Test
    fun unlistedAppIsNotDocked() {
        assertFalse(
            AutoDockPolicy.shouldDock(true, selected, "com.tencent.mobileqq", "com.android.launcher"),
        )
    }

    @Test
    fun moduleDisabledDocksNothing() {
        assertFalse(
            AutoDockPolicy.shouldDock(false, selected, "com.tencent.mm", "com.tencent.mobileqq"),
        )
    }

    @Test
    fun emptyListDocksNothing() {
        assertFalse(
            AutoDockPolicy.shouldDock(true, emptyList(), "com.tencent.mm", "com.tencent.mobileqq"),
        )
    }

    @Test
    fun listedAppPauseIsKeptAliveWhenUserLeaves() {
        // 应用间切换：暂停比收窗判定更早，保活要在暂停这一刻接管。
        assertTrue(
            AutoDockPolicy.shouldKeepAliveOnPause(true, selected, "com.tencent.mm", true),
        )
    }

    @Test
    fun inAppPauseIsNotKeptAlive() {
        // 应用内跳转 userLeaving=false，不能拦暂停。
        assertFalse(
            AutoDockPolicy.shouldKeepAliveOnPause(true, selected, "com.tencent.mm", false),
        )
    }

    @Test
    fun pauseKeepAliveNeedsSwitchAndListing() {
        assertFalse(
            AutoDockPolicy.shouldKeepAliveOnPause(false, selected, "com.tencent.mm", true),
        )
        assertFalse(
            AutoDockPolicy.shouldKeepAliveOnPause(true, selected, "com.tencent.mobileqq", true),
        )
        assertFalse(
            AutoDockPolicy.shouldKeepAliveOnPause(true, selected, null, true),
        )
    }

    @Test
    fun cloneSwitchIsARealSwitch() {
        // 两个微信（主应用 + 分身）互相覆盖：包名相同、任务号不同，仍是一次真实切换。
        assertTrue(
            AutoDockPolicy.shouldDock(
                moduleEnabled = true,
                packages = selected,
                previousPackage = "com.tencent.mm",
                newForegroundPackage = "com.tencent.mm",
                sameInstance = false,
            ),
        )
        // 同一个任务重新 resume：不是切换。
        assertFalse(
            AutoDockPolicy.shouldDock(
                moduleEnabled = true,
                packages = selected,
                previousPackage = "com.tencent.mm",
                newForegroundPackage = "com.tencent.mm",
                sameInstance = true,
            ),
        )
    }

    @Test
    fun missingForegroundDocksNothing() {
        assertFalse(AutoDockPolicy.shouldDock(true, selected, null, "com.tencent.mobileqq"))
        assertFalse(AutoDockPolicy.shouldDock(true, selected, "com.tencent.mm", null))
    }
}

// ==== 来源：logic/FloatHandleBarGeometryTest.kt ====
class FloatHandleBarGeometryTest {

    private val density = 3.5f  // 本机 1272x2800 / density 3.5

    @Test
    fun barIsFourDpWide() {
        assertEquals(14, FloatHandleBarGeometry.barWidthPx(density))
    }

    @Test
    fun edgeIsEightDp() {
        assertEquals(28, FloatHandleBarGeometry.edgePx(density))
    }

    @Test
    fun lowDensityBarKeepsAtLeastOnePixel() {
        assertEquals(1, FloatHandleBarGeometry.barWidthPx(0.1f))
    }

    @Test
    fun leftBarSitsAtEdgeGap() {
        assertEquals(28, FloatHandleBarGeometry.x(0, 1272, 14, 28))
    }

    @Test
    fun rightBarSitsAtEdgeGap() {
        // 1272 - 28 - 14 = 1230；容器右沿正好离屏幕右侧 28px(8dp)。
        assertEquals(1230, FloatHandleBarGeometry.x(1, 1272, 14, 28))
    }

    @Test
    fun landscapeRightBarUsesCurrentScreenWidth() {
        assertEquals(2758, FloatHandleBarGeometry.x(1, 2800, 14, 28))
    }

    @Test
    fun unknownSideFallsBackToRight() {
        assertEquals(1230, FloatHandleBarGeometry.x(7, 1272, 14, 28))
    }
}

// ==== 来源：logic/FloatHandleWhiteBarFadeRulesTest.kt ====
class FloatHandleWhiteBarFadeRulesTest {

    @Test
    fun alphaTimingAndModeValuesStayFixed() {
        assertEquals(1.0f, FloatHandleWhiteBarFadeRules.ALPHA_OPAQUE)
        assertEquals(0.5f, FloatHandleWhiteBarFadeRules.ALPHA_HALF_MODE)
        assertEquals(2000L, FloatHandleWhiteBarFadeRules.FADE_DELAY_MS)
        assertEquals(350L, FloatHandleWhiteBarFadeRules.FADE_DURATION_MS)
    }

    @Test
    fun halfHiddenModeIsReportedOpaque() {
        assertEquals(FloatHandleWhiteBarFadeRules.ALPHA_OPAQUE, FloatHandleWhiteBarFadeRules.alphaByMode(MODE_HALF, 0.5f))
    }

    @Test
    fun otherModesKeepSystemAlpha() {
        val systemAlpha = Any()
        assertSame(systemAlpha, FloatHandleWhiteBarFadeRules.alphaByMode(MODE_FULL, systemAlpha))
        assertSame(systemAlpha, FloatHandleWhiteBarFadeRules.alphaByMode(MODE_FREE, systemAlpha))
        assertSame(systemAlpha, FloatHandleWhiteBarFadeRules.alphaByMode(null, systemAlpha))
    }

    @Test
    fun fadeRunsForIdleCollapsedViewWhileActive() {
        assertTrue(FloatHandleWhiteBarFadeRules.shouldFade(active = true, dragging = { false }, mode = { MODE_HALF }))
    }

    @Test
    fun inactiveSettingSkipsFadeWithoutReadingHost() {
        var reads = 0
        val fade = FloatHandleWhiteBarFadeRules.shouldFade(active = false, dragging = { reads++; false }, mode = { reads++; MODE_HALF })
        assertFalse(fade)
        assertEquals(0, reads)
    }

    @Test
    fun draggingSkipsFadeWithoutReadingMode() {
        var modeReads = 0
        val fade = FloatHandleWhiteBarFadeRules.shouldFade(active = true, dragging = { true }, mode = { modeReads++; MODE_HALF })
        assertFalse(fade)
        assertEquals(0, modeReads)
    }

    @Test
    fun viewOutsideHalfHiddenModeDoesNotFade() {
        assertFalse(FloatHandleWhiteBarFadeRules.shouldFade(active = true, dragging = { false }, mode = { MODE_FULL }))
    }

    @Test
    fun fadeGoesFromCurrentAlphaToRestAlpha() {
        assertEquals(FloatHandleWhiteBarFadeRange(from = 1.0f, to = 0.5f), FloatHandleWhiteBarFadeRules.range(from = 1.0f, restAlpha = 0.5f))
        assertEquals(FloatHandleWhiteBarFadeRange(from = 0.8f, to = 0f), FloatHandleWhiteBarFadeRules.range(from = 0.8f, restAlpha = 0f))
    }

    @Test
    fun noFadeWhenCurrentAlphaIsNotAboveRestAlpha() {
        assertNull(FloatHandleWhiteBarFadeRules.range(from = 0.5f, restAlpha = 0.5f))
        assertNull(FloatHandleWhiteBarFadeRules.range(from = 0.2f, restAlpha = 0.5f))
    }
}

// ==== 来源：logic/FloatHandleWhiteBarGeometryTest.kt ====
class FloatHandleWhiteBarGeometryTest {

    @Test
    fun capsuleRadiusIsHalfTheBarWidth() {
        assertEquals(7f, FloatHandleWhiteBarGeometry.cornerRadiusPx(14), 0f)
        assertEquals(6.5f, FloatHandleWhiteBarGeometry.cornerRadiusPx(13), 0f)
        assertEquals(0.5f, FloatHandleWhiteBarGeometry.cornerRadiusPx(1), 0f)
    }

    @Test
    fun originalWidthPrefersPositiveLayoutWidth() {
        assertEquals(132, FloatHandleWhiteBarGeometry.originalWidthPx(132, { error("控制器宽度不应读取") }, 14))
    }

    @Test
    fun originalWidthFallsBackToControllerThenBarWidth() {
        assertEquals(120, FloatHandleWhiteBarGeometry.originalWidthPx(0, { 120 }, 14))
        assertEquals(120, FloatHandleWhiteBarGeometry.originalWidthPx(null, { 120 }, 14))
        assertEquals(14, FloatHandleWhiteBarGeometry.originalWidthPx(null, { null }, 14))
        assertEquals(14, FloatHandleWhiteBarGeometry.originalWidthPx(-4, { null }, 14))
    }

    @Test
    fun restoreWidthPrefersControllerOverRememberedWidth() {
        assertEquals(120, FloatHandleWhiteBarGeometry.restoreWidthPx(120, 132))
        assertEquals(132, FloatHandleWhiteBarGeometry.restoreWidthPx(null, 132))
        assertNull(FloatHandleWhiteBarGeometry.restoreWidthPx(null, null))
    }

    @Test
    fun widthIsWrittenOnlyWhenTargetIsPositiveAndDifferent() {
        assertEquals(14, FloatHandleWhiteBarGeometry.widthToWrite(132, 14))
        assertEquals(132, FloatHandleWhiteBarGeometry.widthToWrite(null, 132))
        assertNull(FloatHandleWhiteBarGeometry.widthToWrite(132, 132))
        assertNull(FloatHandleWhiteBarGeometry.widthToWrite(132, 0))
        assertNull(FloatHandleWhiteBarGeometry.widthToWrite(132, -4))
        assertNull(FloatHandleWhiteBarGeometry.widthToWrite(132, null))
    }

    @Test
    fun screenWidthPrefersPositiveControllerValue() {
        assertEquals(1272, FloatHandleWhiteBarGeometry.screenWidthPx(1272, { error("显示宽度不应读取") }))
    }

    @Test
    fun screenWidthFallsBackToPositiveDisplayWidth() {
        assertEquals(1272, FloatHandleWhiteBarGeometry.screenWidthPx(0, { 1272 }))
        assertEquals(1272, FloatHandleWhiteBarGeometry.screenWidthPx(null, { 1272 }))
        assertNull(FloatHandleWhiteBarGeometry.screenWidthPx(null, { 0 }))
        assertNull(FloatHandleWhiteBarGeometry.screenWidthPx(null, { null }))
    }
}

// ==== 来源：logic/FloatHandleWhiteBarRulesTest.kt ====
class FloatHandleWhiteBarRulesTest {

    @Test
    fun activeNeedsSupportedRomAndSwitchOn() {
        assertTrue(FloatHandleWhiteBarRules.active(supported = true, settingOn = { true }))
        assertFalse(FloatHandleWhiteBarRules.active(supported = true, settingOn = { false }))
        assertFalse(FloatHandleWhiteBarRules.active(supported = false, settingOn = { true }))
    }

    @Test
    fun unsupportedRomSkipsSettingRead() {
        var reads = 0
        assertFalse(FloatHandleWhiteBarRules.active(supported = false, settingOn = { reads++; true }))
        assertEquals(0, reads)
    }

    @Test
    fun systemModeValuesMatchHost() {
        assertEquals(8, MODE_NONE)
        assertEquals(2, MODE_FULL)
        assertEquals(4, MODE_HALF)
        assertEquals(16, MODE_FREE)
    }

    @Test
    fun onlyHalfHiddenModeIsCollapsed() {
        assertTrue(FloatHandleWhiteBarRules.isHalfHidden(MODE_HALF))
        assertFalse(FloatHandleWhiteBarRules.isHalfHidden(MODE_FULL))
        assertFalse(FloatHandleWhiteBarRules.isHalfHidden(MODE_FREE))
        assertFalse(FloatHandleWhiteBarRules.isHalfHidden(null))
    }

    @Test
    fun settleLeavesDraggingViewToSystem() {
        assertEquals(None, FloatHandleWhiteBarRules.settle(active = true, dragging = true, mode = MODE_HALF))
        assertEquals(None, FloatHandleWhiteBarRules.settle(active = false, dragging = true, mode = MODE_FULL))
    }

    @Test
    fun settleRestoresAndForgetsWhenInactive() {
        assertEquals(
            Restore(MODE_HALF, clear = true),
            FloatHandleWhiteBarRules.settle(active = false, dragging = false, mode = MODE_HALF),
        )
        assertEquals(
            Restore(MODE_FULL, clear = true),
            FloatHandleWhiteBarRules.settle(active = false, dragging = false, mode = MODE_FULL),
        )
    }

    @Test
    fun settleAppliesBarAndRepositionsWhenCollapsed() {
        assertEquals(Apply(reposition = true), FloatHandleWhiteBarRules.settle(active = true, dragging = false, mode = MODE_HALF))
    }

    @Test
    fun settleRestoresNativeLookInOtherModes() {
        for (mode in listOf(MODE_FULL, MODE_FREE, MODE_NONE)) {
            assertEquals(Restore(mode, clear = false), FloatHandleWhiteBarRules.settle(active = true, dragging = false, mode = mode))
        }
    }

    @Test
    fun expandingRestoresNativeLookBeforeAnimation() {
        val decision = FloatHandleWhiteBarRules.beforeAnimateToMode(toMode = MODE_FULL, dragging = { error("拖动状态不应读取") })
        assertEquals(Restore(MODE_FULL, clear = false), decision)
    }

    @Test
    fun collapsingAppliesBarWithoutReposition() {
        assertEquals(Apply(reposition = false), FloatHandleWhiteBarRules.beforeAnimateToMode(toMode = MODE_HALF, dragging = { false }))
    }

    @Test
    fun collapsingWhileDraggingIsLeftToSystem() {
        assertEquals(None, FloatHandleWhiteBarRules.beforeAnimateToMode(toMode = MODE_HALF, dragging = { true }))
    }

    @Test
    fun animatingToOtherModesDoesNothing() {
        assertEquals(None, FloatHandleWhiteBarRules.beforeAnimateToMode(toMode = MODE_FREE, dragging = { error("拖动状态不应读取") }))
        assertEquals(None, FloatHandleWhiteBarRules.beforeAnimateToMode(toMode = MODE_NONE, dragging = { error("拖动状态不应读取") }))
    }

    @Test
    fun optionRefreshAppliesBarWhenCollapsedAndIdle() {
        assertEquals(Apply(reposition = true), FloatHandleWhiteBarRules.afterOptionRefreshed(dragging = { false }, mode = { MODE_HALF }))
    }

    @Test
    fun optionRefreshSkipsDraggingViewWithoutReadingMode() {
        var modeReads = 0
        val decision = FloatHandleWhiteBarRules.afterOptionRefreshed(dragging = { true }, mode = { modeReads++; MODE_HALF })
        assertEquals(None, decision)
        assertEquals(0, modeReads)
    }

    @Test
    fun optionRefreshSkipsViewThatIsNotCollapsed() {
        assertEquals(None, FloatHandleWhiteBarRules.afterOptionRefreshed(dragging = { false }, mode = { MODE_FULL }))
    }

    @Test
    fun switchingOffRestoresEvenWhileDragging() {
        var dragReads = 0
        val decision =
            FloatHandleWhiteBarRules.onSettingChanged(active = false, mode = MODE_HALF, dragging = { dragReads++; true })
        assertEquals(Restore(MODE_HALF, clear = true), decision)
        assertEquals(0, dragReads)
    }

    @Test
    fun switchingOnAppliesBarToCollapsedView() {
        assertEquals(
            Apply(reposition = true),
            FloatHandleWhiteBarRules.onSettingChanged(active = true, mode = MODE_HALF, dragging = { false }),
        )
    }

    @Test
    fun switchingOnSkipsDraggingOrExpandedView() {
        assertEquals(None, FloatHandleWhiteBarRules.onSettingChanged(active = true, mode = MODE_HALF, dragging = { true }))
        var dragReads = 0
        assertEquals(None, FloatHandleWhiteBarRules.onSettingChanged(active = true, mode = MODE_FULL, dragging = { dragReads++; false }))
        assertEquals(0, dragReads)
    }

    @Test
    fun verticalScrollNeedsNonZeroDyAtLeastAsLargeAsDx() {
        assertTrue(FloatHandleWhiteBarRules.isVerticalScroll(dx = 0f, dy = 10f))
        assertTrue(FloatHandleWhiteBarRules.isVerticalScroll(dx = 10f, dy = 10f))
        assertTrue(FloatHandleWhiteBarRules.isVerticalScroll(dx = -3f, dy = -10f))
        assertFalse(FloatHandleWhiteBarRules.isVerticalScroll(dx = 10f, dy = 0f))
        assertFalse(FloatHandleWhiteBarRules.isVerticalScroll(dx = 0f, dy = 0f))
        assertFalse(FloatHandleWhiteBarRules.isVerticalScroll(dx = 5f, dy = -3f))
    }

    @Test
    fun scrollStartIsWrittenOnlyWhenNotAlreadyScrolling() {
        assertTrue(FloatHandleWhiteBarRules.needsScrollStart(null))
        assertTrue(FloatHandleWhiteBarRules.needsScrollStart(0))
        assertFalse(FloatHandleWhiteBarRules.needsScrollStart(1))
        assertTrue(FloatHandleWhiteBarRules.needsScrollStart(2))
    }
}

// ==== 来源：logic/FloatKeepAliveBackgroundPolicyTest.kt ====
/** 贴边挂机后台运行保障判定的回归用例。 */
class FloatKeepAliveBackgroundPolicyTest {

    @Test
    fun callerIsKeptOnlyWithResolvedTask() {
        assertTrue(FloatKeepAliveBackgroundPolicy.isKeptCaller(7))
        assertFalse(FloatKeepAliveBackgroundPolicy.isKeptCaller(0))
        assertFalse(FloatKeepAliveBackgroundPolicy.isKeptCaller(-1))
    }

    @Test
    fun displayStateIsPatchedOnlyForRealNonScreenOnState() {
        // STATE_OFF = 1、STATE_DOZE = 3 都改报为 STATE_ON = 2。
        assertTrue(FloatKeepAliveBackgroundPolicy.needsDisplayStatePatch(true, 1, 2))
        assertTrue(FloatKeepAliveBackgroundPolicy.needsDisplayStatePatch(true, 3, 2))
        // 已是亮屏、读不到状态或读不到显示信息：不改写。
        assertFalse(FloatKeepAliveBackgroundPolicy.needsDisplayStatePatch(true, 2, 2))
        assertFalse(FloatKeepAliveBackgroundPolicy.needsDisplayStatePatch(true, -1, 2))
        assertFalse(FloatKeepAliveBackgroundPolicy.needsDisplayStatePatch(false, 1, 2))
    }

    @Test
    fun excludedPackagesIsTheThirdStringArray() {
        val types =
            listOf<Class<*>>(
                String::class.java,
                Array<String>::class.java,
                Int::class.javaPrimitiveType!!,
                Array<String>::class.java,
                IntArray::class.java,
                Array<String>::class.java,
            )
        assertEquals(5, FloatKeepAliveBackgroundPolicy.excludedPackagesIndex(types))
        assertEquals(-1, FloatKeepAliveBackgroundPolicy.excludedPackagesIndex(types.take(5)))
    }

    @Test
    fun mergedExclusionsKeepOrderAndDropDuplicates() {
        val merged =
            FloatKeepAliveBackgroundPolicy.mergeExcludedPackages(
                listOf("android", "com.a"),
                listOf("com.b", "android"),
            )
        assertEquals(listOf("android", "com.a", "com.b"), merged.toList())
    }

    @Test
    fun packageCacheIsReusedWithinTtl() {
        val cached = setOf("com.a")
        assertEquals(cached, FloatKeepAliveBackgroundPolicy.usablePackageCache(cached, 999L, 1_000L))
        assertNull(FloatKeepAliveBackgroundPolicy.usablePackageCache(cached, 1_000L, 1_000L))
        assertNull(FloatKeepAliveBackgroundPolicy.usablePackageCache(null, 0L, 1_000L))
    }

    @Test
    fun exemptionIsReleasedOnceNoTaskStaysFloating() {
        val exempted = setOf("com.a", "com.b", "com.c")
        val released = FloatKeepAliveBackgroundPolicy.releasedPackages(exempted, setOf("com.b"))
        assertEquals(listOf("com.a", "com.c"), released)
        // 开关关闭时贴边浮标列表不计入：全部撤销。
        assertEquals(exempted.toList(), FloatKeepAliveBackgroundPolicy.releasedPackages(exempted, emptySet()))
    }

    @Test
    fun hansWhitelistAcceptsCollectionAndStringArray() {
        assertTrue(FloatKeepAliveBackgroundPolicy.acceptsCollection(List::class.java))
        assertTrue(FloatKeepAliveBackgroundPolicy.acceptsCollection(ArrayList::class.java))
        assertFalse(FloatKeepAliveBackgroundPolicy.acceptsCollection(Array<String>::class.java))
        assertTrue(FloatKeepAliveBackgroundPolicy.acceptsStringArray(Array<String>::class.java))
        assertFalse(FloatKeepAliveBackgroundPolicy.acceptsStringArray(ArrayList::class.java))
        assertFalse(FloatKeepAliveBackgroundPolicy.acceptsStringArray(IntArray::class.java))
    }
}

// ==== 来源：logic/FloatKeepAliveFreezeMatchTest.kt ====
/** 冻结入口识别与参数匹配的回归用例。 */
class FloatKeepAliveFreezeMatchTest {

    private val kept = setOf(10123, 4567)
    private val packages = setOf("com.short.drama")

    @Test
    fun lowLevelFreezeEntriesAreMatchedByNameFragment() {
        assertTrue(FloatKeepAliveFreezeMatch.isLowLevelFreezeMethod("freezeprocess"))
        assertTrue(FloatKeepAliveFreezeMatch.isLowLevelFreezeMethod("setprocessfrozen"))
        assertTrue(FloatKeepAliveFreezeMatch.isLowLevelFreezeMethod("freezeapp"))
        // 只按名字片段匹配：与冻结无关的方法名不命中。
        assertFalse(FloatKeepAliveFreezeMatch.isLowLevelFreezeMethod("isfreezermanuallydisabled"))
        assertFalse(FloatKeepAliveFreezeMatch.isLowLevelFreezeMethod("setprocesslimit"))
    }

    @Test
    fun onlyVoidOrBooleanEntriesCanBeGuarded() {
        assertTrue(FloatKeepAliveFreezeMatch.isGuardableReturnType(Void.TYPE))
        assertTrue(FloatKeepAliveFreezeMatch.isGuardableReturnType(Boolean::class.javaPrimitiveType!!))
        assertFalse(FloatKeepAliveFreezeMatch.isGuardableReturnType(Int::class.javaPrimitiveType!!))
        assertFalse(FloatKeepAliveFreezeMatch.isGuardableReturnType(Boolean::class.javaObjectType))
    }

    @Test
    fun hansFreezeEntriesExcludeUnfreeze() {
        assertTrue(FloatKeepAliveFreezeMatch.isHansFreezeMethod("freeze"))
        assertTrue(FloatKeepAliveFreezeMatch.isHansFreezeMethod("freezeapppid"))
        assertFalse(FloatKeepAliveFreezeMatch.isHansFreezeMethod("unfreezeapp"))
        assertFalse(FloatKeepAliveFreezeMatch.isHansFreezeMethod("unfreezepkg"))
        assertFalse(FloatKeepAliveFreezeMatch.isHansFreezeMethod("hfcand"))
    }

    @Test
    fun wakelockExemptEntryNeedsBooleanResultAndUidArgument() {
        assertTrue(FloatKeepAliveFreezeMatch.isHansWakelockExemptMethod("isExemptFreezeImAppByWakelock", true, 1))
        assertFalse(FloatKeepAliveFreezeMatch.isHansWakelockExemptMethod("isExemptFreezeImAppByWakelock", false, 1))
        assertFalse(FloatKeepAliveFreezeMatch.isHansWakelockExemptMethod("isExemptFreezeImAppByWakelock", true, 0))
        assertFalse(FloatKeepAliveFreezeMatch.isHansWakelockExemptMethod("isFrozen", true, 1))
    }

    @Test
    fun lowLevelArgumentsHitOnIntOrIntArray() {
        assertTrue(FloatKeepAliveFreezeMatch.hitsLowLevelArgument(10123, kept))
        assertTrue(FloatKeepAliveFreezeMatch.hitsLowLevelArgument(intArrayOf(2, 4567), kept))
        assertFalse(FloatKeepAliveFreezeMatch.hitsLowLevelArgument(9999, kept))
        assertFalse(FloatKeepAliveFreezeMatch.hitsLowLevelArgument(intArrayOf(1, 2), kept))
        // 底层入口的参数不按包名匹配。
        assertFalse(FloatKeepAliveFreezeMatch.hitsLowLevelArgument("com.short.drama", kept))
        assertFalse(FloatKeepAliveFreezeMatch.hitsLowLevelArgument(null, kept))
    }

    @Test
    fun hansArgumentsAreSearchedRecursively() {
        assertTrue(FloatKeepAliveFreezeMatch.hitsHansArgument(10123, kept, packages))
        assertTrue(FloatKeepAliveFreezeMatch.hitsHansArgument(intArrayOf(1, 4567), kept, packages))
        assertTrue(FloatKeepAliveFreezeMatch.hitsHansArgument(arrayOf(1, listOf(2, 10123)), kept, packages))
        assertTrue(FloatKeepAliveFreezeMatch.hitsHansArgument("com.short.drama", kept, packages))
        assertTrue(FloatKeepAliveFreezeMatch.hitsHansArgument(setOf("com.other", 4567), kept, packages))
        assertFalse(FloatKeepAliveFreezeMatch.hitsHansArgument(arrayOf(1, listOf(2, 3)), kept, packages))
        assertFalse(FloatKeepAliveFreezeMatch.hitsHansArgument("com.other.app", kept, packages))
        assertFalse(FloatKeepAliveFreezeMatch.hitsHansArgument(null, kept, packages))
        assertFalse(FloatKeepAliveFreezeMatch.hitsHansArgument(3.5, kept, packages))
    }

    @Test
    fun summaryKeepsArgumentsCompact() {
        val summary =
            FloatKeepAliveFreezeMatch.summarize(
                listOf(10123, intArrayOf(1, 2, 3, 4, 5, 6, 7), arrayOf(1, 2), listOf("a", "b"), "pkg", null, 3.5),
            )
        assertEquals("10123,1;2;3;4;5;6,array2,list2,pkg,null,Double", summary)
    }
}

// ==== 来源：logic/FloatKeepAliveGamePolicyTest.kt ====
/** 游戏应用识别的回归用例。 */
class FloatKeepAliveGamePolicyTest {

    @Test
    fun gameCategoryDecidesWithoutEngineLookup() {
        var lookedUp = false
        assertTrue(FloatKeepAliveGamePolicy.isGame(FloatKeepAliveGamePolicy.CATEGORY_GAME) { lookedUp = true; false })
        assertFalse(lookedUp)
    }

    @Test
    fun undeclaredCategoryFallsBackToEngineLibrary() {
        assertTrue(FloatKeepAliveGamePolicy.isGame(FloatKeepAliveGamePolicy.CATEGORY_UNDEFINED) { true })
        assertFalse(FloatKeepAliveGamePolicy.isGame(FloatKeepAliveGamePolicy.CATEGORY_UNDEFINED) { false })
    }

    @Test
    fun engineLibrariesCoverUnityUnrealAndCocos() {
        val libraries = FloatKeepAliveGamePolicy.GAME_ENGINE_LIBS
        assertTrue("libunity.so" in libraries)
        assertTrue("libil2cpp.so" in libraries)
        assertTrue("libUE4.so" in libraries)
        assertTrue("libcocos2djs.so" in libraries)
        assertFalse("libc++_shared.so" in libraries)
    }

    @Test
    fun categoryConstantsMatchApplicationInfo() {
        assertEquals(-1, FloatKeepAliveGamePolicy.CATEGORY_UNDEFINED)
        assertEquals(0, FloatKeepAliveGamePolicy.CATEGORY_GAME)
    }
}

// ==== 来源：logic/FloatKeepAlivePermitWindowsTest.kt ====
/** 贴边挂机可见性放行窗的回归用例：时刻由用例直接给出。 */
class FloatKeepAlivePermitWindowsTest {

    @Test
    fun windowLastsThreeSecondsFromTheMomentFloatOpened() {
        val windows = FloatKeepAlivePermitWindows()
        windows.markUnfloating(12, 1_000L)
        assertTrue(windows.isUnfloating(12, 3_999L))
        // 截止时刻本身仍在窗内；拿不到任务号（-1）时按整段放行窗判断。
        assertTrue(windows.isUnfloating(-1, 4_000L))
        assertFalse(windows.isUnfloating(-1, 4_001L))
        assertFalse(windows.isUnfloating(12, 4_001L))
    }

    @Test
    fun openingOneFloatPermitsEveryTaskForTheSameWindow() {
        val windows = FloatKeepAlivePermitWindows()
        windows.markUnfloating(12, 10_000L)
        assertTrue(windows.isUnfloating(13, 11_000L))
        assertTrue(windows.isUnfloating(-1, 11_000L))
    }

    @Test
    fun taskOutsideGlobalWindowNeedsItsOwnForegroundPermit() {
        val windows = FloatKeepAlivePermitWindows()
        windows.markUnfloating(12, 10_000L)
        assertTrue(windows.isUnfloating(12, 13_000L))
        assertFalse(windows.isUnfloating(13, 13_001L))
    }

    @Test
    fun expiredTaskPermitIsDropped() {
        val windows = FloatKeepAlivePermitWindows()
        windows.markUnfloating(12, 10_000L)
        assertTrue(windows.isUnfloating(12, 12_999L))
        assertFalse(windows.isUnfloating(12, 13_001L))
        assertFalse(windows.isUnfloating(12, 13_002L))
    }

    @Test
    fun foregroundPermitLastsFiveSecondsAndIsScopedToTheTask() {
        val windows = FloatKeepAlivePermitWindows()
        windows.markForeground(7, 10_000L)
        assertTrue(windows.isUnfloating(7, 14_999L))
        assertTrue(windows.isUnfloating(7, 15_000L))
        assertFalse(windows.isUnfloating(7, 15_001L))
        assertFalse(windows.isUnfloating(8, 10_001L))
    }

    @Test
    fun expiredForegroundPermitIsDropped() {
        val windows = FloatKeepAlivePermitWindows()
        windows.markForeground(7, 10_000L)
        windows.markForeground(7, 15_000L)
        // 第二次回到前台发生在第一次的放行窗内：按新时刻重新计时。
        assertTrue(windows.isUnfloating(7, 19_000L))
        assertFalse(windows.isUnfloating(7, 20_001L))
        assertFalse(windows.isUnfloating(7, 20_002L))
    }

    @Test
    fun taskWithoutAnyPermitIsNotPermitted() {
        val windows = FloatKeepAlivePermitWindows()
        assertFalse(windows.isUnfloating(3, 100_000L))
        assertFalse(windows.isUnfloating(0, 100_000L))
    }
}

// ==== 来源：logic/FloatKeepAlivePolicyTest.kt ====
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

// ==== 来源：logic/OutsideTapCloseBottomStripTest.kt ====
class OutsideTapCloseBottomStripTest {

    private val window = ScreenRect(0, 0, 1000, 2000)

    @Test
    fun `横条命中带是底部三十二dp并去掉两侧各百分之十五`() {
        // 密度 1：横条顶 1968；水平范围 [150-6, 850+6]。
        assertTrue(OutsideTapCloseBottomStrip.contains(500f, 1990f, window, 1f))
        assertTrue(OutsideTapCloseBottomStrip.contains(144f, 1990f, window, 1f))
        assertTrue(OutsideTapCloseBottomStrip.contains(856f, 1990f, window, 1f))
        assertTrue(OutsideTapCloseBottomStrip.contains(500f, 1968f, window, 1f))
        assertTrue(OutsideTapCloseBottomStrip.contains(500f, 2006f, window, 1f))
    }

    @Test
    fun `窗口下沿的左右角与横条上方不算横条`() {
        assertFalse(OutsideTapCloseBottomStrip.contains(100f, 1990f, window, 1f))
        assertFalse(OutsideTapCloseBottomStrip.contains(143.9f, 1990f, window, 1f))
        assertFalse(OutsideTapCloseBottomStrip.contains(856.1f, 1990f, window, 1f))
        assertFalse(OutsideTapCloseBottomStrip.contains(900f, 1990f, window, 1f))
        assertFalse(OutsideTapCloseBottomStrip.contains(500f, 1967.9f, window, 1f))
        assertFalse(OutsideTapCloseBottomStrip.contains(500f, 2006.1f, window, 1f))
    }

    @Test
    fun `命中带随密度缩放`() {
        // 密度 3：横条高 96、放宽 18；水平范围 [150-18, 850+18]。
        assertTrue(OutsideTapCloseBottomStrip.contains(500f, 1950f, window, 3f))
        assertTrue(OutsideTapCloseBottomStrip.contains(132f, 1950f, window, 3f))
        assertFalse(OutsideTapCloseBottomStrip.contains(131.9f, 1950f, window, 3f))
        assertFalse(OutsideTapCloseBottomStrip.contains(500f, 1903.9f, window, 3f))
        assertTrue(OutsideTapCloseBottomStrip.contains(500f, 2018f, window, 3f))
    }

    @Test
    fun `侧边留白按整数除法计算`() {
        val narrow = ScreenRect(0, 0, 999, 100)
        // 999 × 15 / 100 = 149。
        assertTrue(OutsideTapCloseBottomStrip.contains(143f, 90f, narrow, 1f))
        assertFalse(OutsideTapCloseBottomStrip.contains(142.9f, 90f, narrow, 1f))
    }

    @Test
    fun `空窗口没有横条`() {
        assertFalse(OutsideTapCloseBottomStrip.contains(500f, 1990f, ScreenRect(10, 10, 10, 20), 1f))
        assertFalse(OutsideTapCloseBottomStrip.contains(500f, 1990f, ScreenRect(0, 2000, 1000, 1000), 1f))
    }

    @Test
    fun `按在横条上且位移与时长都很短的抬手算点击`() {
        assertTrue(tap(heldMs = 400L, upX = 502f, upY = 1989f))
    }

    @Test
    fun `换了窗口或按住过久不算点击且不读取窗口`() {
        var reads = 0
        val readWindow = { reads++; window }
        assertFalse(OutsideTapCloseBottomStrip.isTap(false, 10L, 500f, 1990f, 500f, 1990f, readWindow) { 1f })
        assertFalse(OutsideTapCloseBottomStrip.isTap(true, 401L, 500f, 1990f, 500f, 1990f, readWindow) { 1f })
        assertFalse(OutsideTapCloseBottomStrip.isTap(true, Long.MAX_VALUE, 500f, 1990f, 500f, 1990f, readWindow) { 1f })
        assertEquals(0, reads)
        assertTrue(OutsideTapCloseBottomStrip.isTap(true, 400L, 500f, 1990f, 500f, 1990f, readWindow) { 1f })
        assertEquals(1, reads)
    }

    @Test
    fun `按下点或抬手点不在横条内不算点击`() {
        assertFalse(tap(downX = 100f, downY = 1990f))
        assertFalse(tap(upX = 100f, upY = 1990f))
        assertFalse(tap(downY = 1500f))
        assertFalse(tap(upY = 1500f))
    }

    @Test
    fun `向上位移超过四dp按上滑处理不算点击`() {
        assertFalse(tap(upY = 1985.9f))
        assertTrue(tap(upY = 1986f))
        assertFalse(tap(upY = 1980f))
    }

    @Test
    fun `位移超过八dp按滑动处理不算点击`() {
        assertFalse(tap(upX = 508.1f))
        assertTrue(tap(upX = 508f))
        assertFalse(tap(upX = 480f, upY = 1985f))
    }

    @Test
    fun `取不到可见边界不算点击`() {
        var reads = 0
        val result = OutsideTapCloseBottomStrip.isTap(true, 10L, 500f, 1990f, 500f, 1990f, { reads++; null }) { 1f }
        assertFalse(result)
        assertEquals(1, reads)
    }

    private fun tap(
        heldMs: Long = 10L,
        downX: Float = 500f,
        downY: Float = 1990f,
        upX: Float = 500f,
        upY: Float = 1990f,
    ): Boolean =
        OutsideTapCloseBottomStrip.isTap(
            sameWindow = true,
            heldMs = heldMs,
            downX = downX,
            downY = downY,
            upX = upX,
            upY = upY,
            window = { window },
            density = { 1f },
        )
}

// ==== 来源：logic/OutsideTapCloseEvictionOrderTest.kt ====
class OutsideTapCloseEvictionOrderTest {

    private class Item(val id: Int, val active: Long?, val mini: Boolean = false)

    private fun reorder(tasks: MutableList<Item>): Boolean =
        OutsideTapCloseEvictionOrder.reorderOldestLast(
            tasks,
            isMiniWindow = { it.mini },
            activeKey = { OutsideTapCloseEvictionOrder.activeKey(it.active) },
            taskId = { it.id },
        )

    private fun ids(tasks: List<Item>) = tasks.map { it.id }

    @Test
    fun `最近活跃时间越早越靠后`() {
        val oldest = Item(1, 100L)
        val newest = Item(2, 500L)
        val middle = Item(3, 300L)
        val tasks = mutableListOf(oldest, middle, newest)

        assertTrue(reorder(tasks))
        assertEquals(listOf(2, 3, 1), ids(tasks))
        assertSame(newest, tasks[0])
        assertSame(oldest, tasks[tasks.size - 1])
    }

    @Test
    fun `顺序已符合时不改动列表`() {
        val newest = Item(2, 500L)
        val oldest = Item(1, 100L)
        val tasks = mutableListOf(newest, oldest)
        assertFalse(reorder(tasks))
        assertSame(newest, tasks[0])
        assertSame(oldest, tasks[1])
    }

    @Test
    fun `迷你窗永远靠前`() {
        val mini = Item(1, 10L, mini = true)
        val normal = Item(2, 900L)
        val tasks = mutableListOf(normal, mini)
        assertTrue(reorder(tasks))
        assertEquals(listOf(mini, normal), tasks)
        assertFalse(reorder(tasks))
    }

    @Test
    fun `最近活跃时间取不到或为零按最新处理`() {
        for (missing in listOf(null, 0L, -5L)) {
            val fresh = Item(1, missing)
            val older = Item(2, 900L)
            val tasks = mutableListOf(older, fresh)
            assertTrue(reorder(tasks))
            assertEquals(listOf(fresh, older), tasks)
            assertFalse(reorder(tasks))
        }
    }

    @Test
    fun `最近活跃时间相同时按任务号降序`() {
        val tasks = mutableListOf(Item(1, 5L), Item(3, 5L), Item(2, 5L))
        assertTrue(reorder(tasks))
        assertEquals(listOf(3, 2, 1), ids(tasks))
    }

    @Test
    fun `不足两个任务时无需重排`() {
        assertFalse(reorder(mutableListOf()))
        val single = mutableListOf(Item(1, 1L))
        assertFalse(reorder(single))
        assertEquals(1, single.size)
    }

    @Test
    fun `最近活跃时间键只认正数`() {
        assertEquals(7L, OutsideTapCloseEvictionOrder.activeKey(7L))
        assertEquals(OutsideTapCloseEvictionOrder.NEWEST, OutsideTapCloseEvictionOrder.activeKey(null))
        assertEquals(OutsideTapCloseEvictionOrder.NEWEST, OutsideTapCloseEvictionOrder.activeKey(0L))
        assertEquals(OutsideTapCloseEvictionOrder.NEWEST, OutsideTapCloseEvictionOrder.activeKey(Long.MIN_VALUE))
        assertEquals(OutsideTapCloseEvictionOrder.NEWEST, OutsideTapCloseEvictionOrder.activeKey(Long.MAX_VALUE))
        assertEquals(Long.MAX_VALUE, OutsideTapCloseEvictionOrder.NEWEST)
    }
}

// ==== 来源：logic/OutsideTapCloseExitVerdictTest.kt ====
class OutsideTapCloseExitVerdictTest {

    private fun frame(method: String) =
        StackTraceElement("com.android.server.wm.FlexibleTaskController", method, "FlexibleTaskController.java", 1)

    @Test
    fun `调用栈出现宿主裁决入口即判定为宿主裁决`() {
        val verdictEntries =
            listOf(
                "updateTaskMaxNum",
                "handleFlexibleExChange",
                "determineFlexibleTaskToExit",
                "setLastFlexibleTaskToExit",
            )
        for (entry in verdictEntries) {
            val fromVerdict =
                OutsideTapCloseExitVerdict.fromSystem(
                    arrayOf(frame("onPointerEvent"), frame(entry), frame("exitFlexibleTaskWindowInnerLocked"))
                )
            assertTrue(fromVerdict)
        }
    }

    @Test
    fun `裁决入口按方法名包含匹配`() {
        assertTrue(OutsideTapCloseExitVerdict.fromSystem(arrayOf(frame("updateTaskMaxNumLocked"))))
        assertTrue(OutsideTapCloseExitVerdict.fromSystem(arrayOf(frame("lambda\$handleFlexibleExChange\$1"))))
    }

    @Test
    fun `用户拖动等非裁决入口不算宿主裁决`() {
        val dragExit =
            arrayOf(
                frame("onTouchEvent"),
                frame("exitFlexibleTaskWindowInnerLocked"),
                frame("handleCloseEventForLightOpenIfNeed"),
            )
        assertFalse(OutsideTapCloseExitVerdict.fromSystem(dragExit))
        assertFalse(OutsideTapCloseExitVerdict.fromSystem(emptyArray()))
    }
}

// ==== 来源：logic/OutsideTapCloseModePolicyTest.kt ====
class OutsideTapCloseModePolicyTest {

    @Test
    fun `档位只在总闸与环境闸门都放行时生效`() {
        assertEquals(
            OutsideTapCloseMode.SingleTap,
            OutsideTapCloseModePolicy.activeMode(true, { true }, OutsideTapCloseMode.SingleTap),
        )
        assertEquals(
            OutsideTapCloseMode.DoubleTap,
            OutsideTapCloseModePolicy.activeMode(true, { true }, OutsideTapCloseMode.DoubleTap),
        )
        assertEquals(
            OutsideTapCloseMode.BottomTap,
            OutsideTapCloseModePolicy.activeMode(true, { true }, OutsideTapCloseMode.BottomTap),
        )
    }

    @Test
    fun `任一闸门关闭时档位为未启用`() {
        assertEquals(
            OutsideTapCloseMode.Disabled,
            OutsideTapCloseModePolicy.activeMode(false, { true }, OutsideTapCloseMode.SingleTap),
        )
        assertEquals(
            OutsideTapCloseMode.Disabled,
            OutsideTapCloseModePolicy.activeMode(true, { false }, OutsideTapCloseMode.DoubleTap),
        )
        assertEquals(
            OutsideTapCloseMode.Disabled,
            OutsideTapCloseModePolicy.activeMode(false, { false }, OutsideTapCloseMode.BottomTap),
        )
        assertEquals(
            OutsideTapCloseMode.Disabled,
            OutsideTapCloseModePolicy.activeMode(true, { true }, OutsideTapCloseMode.Disabled),
        )
    }

    @Test
    fun `总闸关闭时不读取环境闸门`() {
        // 环境闸门要读模块状态、前台应用与锁屏，位于指针事件与触摸区刷新的调用热路径：
        // 总闸关闭时不得读取。
        var reads = 0
        val environmentActive = { reads++; true }
        assertEquals(
            OutsideTapCloseMode.Disabled,
            OutsideTapCloseModePolicy.activeMode(false, environmentActive, OutsideTapCloseMode.SingleTap),
        )
        assertEquals(0, reads)
        assertEquals(
            OutsideTapCloseMode.SingleTap,
            OutsideTapCloseModePolicy.activeMode(true, environmentActive, OutsideTapCloseMode.SingleTap),
        )
        assertEquals(1, reads)
    }

    @Test
    fun `环境闸门要求模块可用且前台应用不在排除列表内`() {
        assertTrue(OutsideTapCloseModePolicy.environmentAllowed(moduleActive = true, foregroundExcluded = false))
        assertFalse(OutsideTapCloseModePolicy.environmentAllowed(moduleActive = false, foregroundExcluded = false))
        assertFalse(OutsideTapCloseModePolicy.environmentAllowed(moduleActive = true, foregroundExcluded = true))
    }

    @Test
    fun `保护标记只在档位生效时保留`() {
        assertTrue(OutsideTapCloseModePolicy.protectionWanted(true, true, OutsideTapCloseMode.SingleTap))
        assertTrue(OutsideTapCloseModePolicy.protectionWanted(true, true, OutsideTapCloseMode.BottomTap))
        assertFalse(OutsideTapCloseModePolicy.protectionWanted(false, true, OutsideTapCloseMode.SingleTap))
        assertFalse(OutsideTapCloseModePolicy.protectionWanted(true, false, OutsideTapCloseMode.SingleTap))
        assertFalse(OutsideTapCloseModePolicy.protectionWanted(true, true, OutsideTapCloseMode.Disabled))
    }

    @Test
    fun `保护标记的去留与档位是否生效一致`() {
        for (zoom in listOf(true, false)) {
            for (environment in listOf(true, false)) {
                for (mode in OutsideTapCloseMode.entries) {
                    val active =
                        OutsideTapCloseModePolicy.activeMode(zoom, { environment }, mode) != OutsideTapCloseMode.Disabled
                    assertEquals(active, OutsideTapCloseModePolicy.protectionWanted(environment, zoom, mode))
                }
            }
        }
    }
}

// ==== 来源：logic/OutsideTapCloseRegionPolicyTest.kt ====
class OutsideTapCloseRegionPolicyTest {

    private val visible = ScreenRect(100, 300, 700, 1100)
    private val display = ScreenRect(0, 0, 1080, 2400)

    /** 可逐项改写的读取口，并记录每个读取的发生次数。 */
    private class Probe(
        var taskValue: Any? = Any(),
        var controllerValue: Any? = Any(),
        var ordinary: Boolean = true,
        var menu: Boolean = false,
        var displayContentValue: Any? = Any(),
        var ignoreRegion: Boolean = false,
        var captionValue: OutsideTapCloseRegionPolicy.CaptionSize? = OutsideTapCloseRegionPolicy.CaptionSize(600, 800),
        var visibleValue: ScreenRect? = ScreenRect(100, 300, 700, 1100),
        var displayValue: ScreenRect? = ScreenRect(0, 0, 1080, 2400),
    ) {
        val calls = mutableListOf<String>()
        var receivedDisplayContent: Any? = null

        val reads =
            OutsideTapCloseRegionPolicy.Reads(
                task = { calls += "task"; taskValue },
                controller = { calls += "controller"; controllerValue },
                isOrdinaryZoom = { _, _ -> calls += "ordinary"; ordinary },
                menuShowing = { _ -> calls += "menu"; menu },
                displayContent = { _ -> calls += "displayContent"; displayContentValue },
                ignoreExpandRegion = { _, content ->
                    calls += "ignore"
                    receivedDisplayContent = content
                    ignoreRegion
                },
                captionSize = { calls += "caption"; captionValue },
                visibleBounds = { _, _ -> calls += "visible"; visibleValue },
                displayBounds = { _ -> calls += "display"; displayValue },
            )
    }

    @Test
    fun `单击与双击档在窗口为普通小窗时放行改写`() {
        for (mode in listOf(OutsideTapCloseMode.SingleTap, OutsideTapCloseMode.DoubleTap)) {
            val probe = Probe()
            val verdict = OutsideTapCloseRegionPolicy.evaluate(mode, probe.reads)
            val window = (verdict as OutsideTapCloseRegionPolicy.Verdict.Expand).window
            assertSame(probe.taskValue, window.task)
            assertSame(probe.controllerValue, window.controller)
            assertSame(probe.displayContentValue, window.displayContent)
            // 后续依赖显示内容的读取拿到的是同一次读出的对象。
            assertSame(probe.displayContentValue, probe.receivedDisplayContent)
            assertEquals(visible, window.visible)
            assertEquals(display, window.display)
            // caption 600×800 对应可见边界 600×800：缩放比为 1。
            assertEquals(1f, window.scaleX, 0f)
            assertEquals(1f, window.scaleY, 0f)
        }
    }

    @Test
    fun `缩放比按可见边界与 caption 尺寸之比计算`() {
        val probe = Probe(captionValue = OutsideTapCloseRegionPolicy.CaptionSize(300, 400))
        val verdict = OutsideTapCloseRegionPolicy.evaluate(OutsideTapCloseMode.SingleTap, probe.reads)
        val window = (verdict as OutsideTapCloseRegionPolicy.Verdict.Expand).window
        assertEquals(2f, window.scaleX, 0f)
        assertEquals(2f, window.scaleY, 0f)
    }

    @Test
    fun `读取顺序即闸门顺序`() {
        val probe = Probe()
        OutsideTapCloseRegionPolicy.evaluate(OutsideTapCloseMode.SingleTap, probe.reads)
        assertEquals(
            listOf(
                "task", "controller", "ordinary", "menu", "displayContent", "ignore", "caption", "visible", "display",
            ),
            probe.calls,
        )
    }

    @Test
    fun `每道闸门挡下后不再发生后继读取`() {
        fun skipReason(probe: Probe): OutsideTapCloseRegionPolicy.Reason {
            val verdict =
                OutsideTapCloseRegionPolicy.evaluate(OutsideTapCloseMode.SingleTap, probe.reads)
            return (verdict as OutsideTapCloseRegionPolicy.Verdict.Skip).reason
        }

        val noTask = Probe(taskValue = null)
        assertEquals(OutsideTapCloseRegionPolicy.Reason.NO_TASK, skipReason(noTask))
        assertEquals(listOf("task"), noTask.calls)

        val noController = Probe(controllerValue = null)
        assertEquals(OutsideTapCloseRegionPolicy.Reason.NO_CONTROLLER, skipReason(noController))
        assertEquals(listOf("task", "controller"), noController.calls)

        val noDisplay = Probe(displayContentValue = null)
        assertEquals(OutsideTapCloseRegionPolicy.Reason.NO_DISPLAY, skipReason(noDisplay))
        assertEquals(listOf("task", "controller", "ordinary", "menu", "displayContent"), noDisplay.calls)

        val noBounds = Probe(visibleValue = null)
        assertEquals(OutsideTapCloseRegionPolicy.Reason.NO_BOUNDS, skipReason(noBounds))
        assertFalse(noBounds.calls.contains("display"))

        val noDisplayBounds = Probe(displayValue = null)
        assertEquals(OutsideTapCloseRegionPolicy.Reason.NO_DISPLAY_BOUNDS, skipReason(noDisplayBounds))
        assertEquals(9, noDisplayBounds.calls.size)
    }

    @Test
    fun `按窗口形态与宿主状态放行`() {
        fun skipReason(probe: Probe): OutsideTapCloseRegionPolicy.Reason {
            val verdict = OutsideTapCloseRegionPolicy.evaluate(OutsideTapCloseMode.SingleTap, probe.reads)
            return (verdict as OutsideTapCloseRegionPolicy.Verdict.Skip).reason
        }

        assertEquals(OutsideTapCloseRegionPolicy.Reason.NOT_ZOOM, skipReason(Probe(ordinary = false)))
        assertEquals(OutsideTapCloseRegionPolicy.Reason.MENU_SHOWING, skipReason(Probe(menu = true)))
        assertEquals(OutsideTapCloseRegionPolicy.Reason.IGNORE_REGION, skipReason(Probe(ignoreRegion = true)))
        assertEquals(OutsideTapCloseRegionPolicy.Reason.NOT_VIEW, skipReason(Probe(captionValue = null)))
        assertEquals(
            OutsideTapCloseRegionPolicy.Reason.CAPTION_ZERO,
            skipReason(Probe(captionValue = OutsideTapCloseRegionPolicy.CaptionSize(0, 800))),
        )
        assertEquals(
            OutsideTapCloseRegionPolicy.Reason.CAPTION_ZERO,
            skipReason(Probe(captionValue = OutsideTapCloseRegionPolicy.CaptionSize(600, -1))),
        )
        assertEquals(
            OutsideTapCloseRegionPolicy.Reason.BOUNDS_EMPTY,
            skipReason(Probe(visibleValue = ScreenRect(700, 300, 100, 1100))),
        )
        assertEquals(
            OutsideTapCloseRegionPolicy.Reason.BOUNDS_EMPTY,
            skipReason(Probe(displayValue = ScreenRect(0, 0, 0, 2400))),
        )
    }

    @Test
    fun `档位未启用或为底部横条时不改写且不读取宿主状态`() {
        val disabled = Probe()
        val disabledVerdict = OutsideTapCloseRegionPolicy.evaluate(OutsideTapCloseMode.Disabled, disabled.reads)
        assertEquals(
            OutsideTapCloseRegionPolicy.Reason.MODE_OFF,
            (disabledVerdict as OutsideTapCloseRegionPolicy.Verdict.Skip).reason,
        )
        assertEquals(listOf("task", "controller"), disabled.calls)

        val bottom = Probe()
        val bottomVerdict = OutsideTapCloseRegionPolicy.evaluate(OutsideTapCloseMode.BottomTap, bottom.reads)
        assertEquals(
            OutsideTapCloseRegionPolicy.Reason.BOTTOM_TAP_NO_GUARD,
            (bottomVerdict as OutsideTapCloseRegionPolicy.Verdict.Skip).reason,
        )
        assertEquals(listOf("task", "controller"), bottom.calls)
    }

    @Test
    fun `缩放比横纵不一致时放弃换算并带上比例`() {
        val probe = Probe(captionValue = OutsideTapCloseRegionPolicy.CaptionSize(500, 800))
        val verdict =
            OutsideTapCloseRegionPolicy.evaluate(OutsideTapCloseMode.SingleTap, probe.reads)
                as OutsideTapCloseRegionPolicy.Verdict.Skip
        assertEquals(OutsideTapCloseRegionPolicy.Reason.SCALE_MISMATCH, verdict.reason)
        assertEquals("1.2_1.0", verdict.detail)
    }

    @Test
    fun `缩放比误差在容许范围内照常改写`() {
        // 横向 1.01、纵向 1.0：差 0.01，未超过 0.02 的容许误差。
        val probe = Probe(captionValue = OutsideTapCloseRegionPolicy.CaptionSize(594, 800))
        val verdict = OutsideTapCloseRegionPolicy.evaluate(OutsideTapCloseMode.SingleTap, probe.reads)
        assertTrue(verdict is OutsideTapCloseRegionPolicy.Verdict.Expand)
    }

    @Test
    fun `原因码的名称即诊断日志后缀`() {
        assertEquals(
            listOf(
                "NO_TASK", "NO_CONTROLLER", "MODE_OFF", "BOTTOM_TAP_NO_GUARD", "NOT_ZOOM",
                "MENU_SHOWING", "NO_DISPLAY", "IGNORE_REGION", "NOT_VIEW", "NO_BOUNDS",
                "NO_DISPLAY_BOUNDS", "CAPTION_ZERO", "BOUNDS_EMPTY", "SCALE_INVALID",
                "SCALE_MISMATCH", "OUTSIDE_EMPTY", "LOCAL_OUTSIDE_EMPTY",
            ),
            OutsideTapCloseRegionPolicy.Reason.entries.map { it.name },
        )
    }

    @Test
    fun `可见边界优先取输入法避让后的边界`() {
        val adjusted = ScreenRect(100, 200, 700, 900)
        var ordinaryReads = 0
        val ordinary = { ordinaryReads++; visible }
        assertEquals(adjusted, OutsideTapCloseRegionPolicy.visibleBounds(adjusted, ordinary))
        assertEquals(0, ordinaryReads)
        assertEquals(visible, OutsideTapCloseRegionPolicy.visibleBounds(null, ordinary))
        assertEquals(visible, OutsideTapCloseRegionPolicy.visibleBounds(ScreenRect(0, 0, 0, 0), ordinary))
        assertEquals(2, ordinaryReads)
        assertNull(OutsideTapCloseRegionPolicy.visibleBounds(null) { null })
    }

    @Test
    fun `状态栏排除区是显示区顶部的一条`() {
        assertEquals(
            ScreenRect(0, 0, 1080, 120),
            OutsideTapCloseRegionPolicy.statusBarExclusion(display, 120),
        )
        assertNull(OutsideTapCloseRegionPolicy.statusBarExclusion(display, 0))
        assertNull(OutsideTapCloseRegionPolicy.statusBarExclusion(display, -1))
    }

    @Test
    fun `输入法排除区取当前区域与记住区域的并集`() {
        val current = ScreenRect(0, 1500, 1080, 2400)
        val remembered = ScreenRect(0, 1300, 1080, 2000)
        assertEquals(ScreenRect(0, 1300, 1080, 2400), OutsideTapCloseRegionPolicy.imeExclusion(current, remembered))
        assertEquals(current, OutsideTapCloseRegionPolicy.imeExclusion(current, null))
        assertEquals(remembered, OutsideTapCloseRegionPolicy.imeExclusion(null, remembered))
        assertNull(OutsideTapCloseRegionPolicy.imeExclusion(null, null))
        assertNull(OutsideTapCloseRegionPolicy.imeExclusion(ScreenRect(0, 0, 0, 0), null))
        assertEquals(remembered, OutsideTapCloseRegionPolicy.imeExclusion(ScreenRect(0, 0, 0, 0), remembered))
    }

    @Test
    fun `映射到 caption 坐标系时向外取整`() {
        val frame = ScreenRect(100, 200, 500, 600)
        // 缩放比 2：左上向下取整、右下向上取整。
        assertEquals(
            ScreenRect(35, 99, 151, 251),
            OutsideTapCloseRegionPolicy.toCaptionSpace(ScreenRect(170, 398, 401, 701), frame, 2f, 2f),
        )
        assertNotNull(OutsideTapCloseRegionPolicy.toCaptionSpace(ScreenRect(100, 200, 101, 201), frame, 2f, 2f))
        assertNull(OutsideTapCloseRegionPolicy.toCaptionSpace(ScreenRect(170, 398, 170, 500), frame, 2f, 2f))
        assertNull(OutsideTapCloseRegionPolicy.toCaptionSpace(ScreenRect(170, 398, 400, 398), frame, 2f, 2f))
    }
}

// ==== 来源：logic/OutsideTapCloseReleasePolicyTest.kt ====
class OutsideTapCloseReleasePolicyTest {

    /** 可逐项改写的读取口，并记录每个读取的发生顺序。 */
    private class Probe(
        var barHeight: Int? = 100,
        var displayContentValue: Any? = Any(),
        var ignore: Boolean = false,
        var menu: Boolean = false,
        var ime: Boolean = false,
        var excluded: Boolean = false,
        var touchable: Boolean = false,
        var visibleValue: ScreenRect? = ScreenRect(100, 300, 700, 1100),
    ) : OutsideTapCloseReleasePolicy.Reads {
        val calls = mutableListOf<String>()

        override fun statusBarHeight(): Int? = run { calls += "bar"; barHeight }

        override fun displayContent(): Any? = run { calls += "displayContent"; displayContentValue }

        override fun ignoreExpandRegion(displayContent: Any): Boolean = run { calls += "ignore"; ignore }

        override fun menuShowing(): Boolean = run { calls += "menu"; menu }

        override fun imeBlocks(displayContent: Any): Boolean = run { calls += "ime"; ime }

        override fun insideTapExcluded(displayContent: Any): Boolean = run { calls += "excluded"; excluded }

        override fun insideOtherTouchableRegion(): Boolean = run { calls += "touchable"; touchable }

        override fun visibleBounds(): ScreenRect? = run { calls += "visible"; visibleValue }
    }

    @Test
    fun `窗口可见边界之外的落点属于窗外`() {
        val probe = Probe()
        assertTrue(OutsideTapCloseReleasePolicy.pointOutside(50, 1200, probe))
        assertEquals(
            listOf("bar", "displayContent", "ignore", "menu", "ime", "excluded", "touchable", "visible"),
            probe.calls,
        )
    }

    @Test
    fun `窗口可见边界之内与边界线上的落点不属于窗外`() {
        assertFalse(OutsideTapCloseReleasePolicy.pointOutside(400, 700, Probe()))
        assertFalse(OutsideTapCloseReleasePolicy.pointOutside(100, 300, Probe()))
        assertFalse(OutsideTapCloseReleasePolicy.pointOutside(699, 1099, Probe()))
        assertTrue(OutsideTapCloseReleasePolicy.pointOutside(700, 700, Probe()))
        assertTrue(OutsideTapCloseReleasePolicy.pointOutside(400, 1100, Probe()))
    }

    @Test
    fun `状态栏区域与宿主上下文不可用时判否`() {
        val inBar = Probe()
        assertFalse(OutsideTapCloseReleasePolicy.pointOutside(400, 99, inBar))
        assertEquals(listOf("bar"), inBar.calls)
        assertTrue(OutsideTapCloseReleasePolicy.pointOutside(400, 100, Probe()))

        val noContext = Probe(barHeight = null)
        assertFalse(OutsideTapCloseReleasePolicy.pointOutside(400, 1200, noContext))
        assertEquals(listOf("bar"), noContext.calls)

        // 状态栏资源缺失时高度为 0，整个显示区都可以是窗外。
        assertTrue(OutsideTapCloseReleasePolicy.pointOutside(400, 0, Probe(barHeight = 0)))
    }

    @Test
    fun `宿主状态不满足时任一条件判否且不再发生后继读取`() {
        val noDisplay = Probe(displayContentValue = null)
        assertFalse(OutsideTapCloseReleasePolicy.pointOutside(400, 1200, noDisplay))
        assertEquals(listOf("bar", "displayContent"), noDisplay.calls)

        val ignoring = Probe(ignore = true)
        assertFalse(OutsideTapCloseReleasePolicy.pointOutside(400, 1200, ignoring))
        assertEquals(listOf("bar", "displayContent", "ignore"), ignoring.calls)

        val menuOpen = Probe(menu = true)
        assertFalse(OutsideTapCloseReleasePolicy.pointOutside(400, 1200, menuOpen))
        assertFalse(menuOpen.calls.contains("ime"))

        val imeShown = Probe(ime = true)
        assertFalse(OutsideTapCloseReleasePolicy.pointOutside(400, 1200, imeShown))
        assertFalse(imeShown.calls.contains("excluded"))

        val excludedPoint = Probe(excluded = true)
        assertFalse(OutsideTapCloseReleasePolicy.pointOutside(400, 1200, excludedPoint))
        assertFalse(excludedPoint.calls.contains("touchable"))

        val otherWindow = Probe(touchable = true)
        assertFalse(OutsideTapCloseReleasePolicy.pointOutside(400, 1200, otherWindow))
        assertFalse(otherWindow.calls.contains("visible"))
    }

    @Test
    fun `取不到可见边界或可见边界为空时判否`() {
        assertFalse(OutsideTapCloseReleasePolicy.pointOutside(400, 1200, Probe(visibleValue = null)))
        assertFalse(OutsideTapCloseReleasePolicy.pointOutside(400, 1200, Probe(visibleValue = ScreenRect(0, 0, 0, 0))))
    }

    @Test
    fun `档位生效宿主可响应的单指触摸屏事件可以开始跟踪`() {
        val calls = mutableListOf<String>()
        val trackable =
            OutsideTapCloseReleasePolicy.pressTrackable(
                OutsideTapCloseMode.SingleTap,
                canRespondEvent = { calls += "respond"; true },
                singleFinger = { calls += "finger"; true },
                fromTouchscreen = { calls += "source"; true },
            )
        assertTrue(trackable)
        assertEquals(listOf("respond", "finger", "source"), calls)
    }

    @Test
    fun `档位未启用时不读取事件与宿主状态`() {
        val calls = mutableListOf<String>()
        val trackable =
            OutsideTapCloseReleasePolicy.pressTrackable(
                OutsideTapCloseMode.Disabled,
                canRespondEvent = { calls += "respond"; true },
                singleFinger = { calls += "finger"; true },
                fromTouchscreen = { calls += "source"; true },
            )
        assertFalse(trackable)
        assertEquals(emptyList<String>(), calls)
    }

    @Test
    fun `宿主不能响应多指或非触摸屏事件不开始跟踪`() {
        fun trackable(respond: Boolean = true, finger: Boolean = true, source: Boolean = true) =
            OutsideTapCloseReleasePolicy.pressTrackable(
                OutsideTapCloseMode.DoubleTap,
                canRespondEvent = { respond },
                singleFinger = { finger },
                fromTouchscreen = { source },
            )

        assertFalse(trackable(respond = false))
        assertFalse(trackable(finger = false))
        assertFalse(trackable(source = false))
        assertTrue(trackable())
    }
}

// ==== 来源：logic/ZoomLaunchInjectMemoryTest.kt ====
/** 上一次注入的记录与「中转页二次发起同一目标」的时间窗判定。 */
class ZoomLaunchInjectMemoryTest {
    private var uptime = 1_000L
    private val memory = ZoomLaunchInjectMemory { uptime }
    private val view = "android.intent.action.VIEW"

    @Test
    fun `尚未注入过时不成立`() {
        assertFalse(memory.isTrampolineRelay("mark.via", view, "mark.via"))
        assertEquals(0L, memory.lastInjectAt)
    }

    @Test
    fun `记录后距上一次注入的毫秒数随时钟递增`() {
        memory.record(target = "mark.via", trampoline = true)
        assertEquals(0L, memory.millisSinceLastInject())

        uptime += 1_500L
        assertEquals(1_500L, memory.millisSinceLastInject())
        assertEquals("mark.via", memory.lastInjectTarget)
        assertTrue(memory.lastInjectTrampoline)
    }

    @Test
    fun `中转页二次发起同一目标：发起方、action、目标、中转页四项同时成立`() {
        memory.record(target = "mark.via", trampoline = true)
        assertTrue(memory.isTrampolineRelay("mark.via", view, "mark.via"))

        // 发起方不是目标自己：属于授权或回传链路。
        assertFalse(memory.isTrampolineRelay("com.example.other", view, "mark.via"))
        assertFalse(memory.isTrampolineRelay(null, view, "mark.via"))
        // action 不是 VIEW。
        assertFalse(memory.isTrampolineRelay("mark.via", "android.intent.action.MAIN", "mark.via"))
        // 目标与上一次注入不同。
        assertFalse(memory.isTrampolineRelay("com.example.other", view, "com.example.other"))
        // 上一次注入不是经中转页启动。
        memory.record(target = "com.example.app", trampoline = false)
        assertFalse(memory.isTrampolineRelay("com.example.app", view, "com.example.app"))
    }

    @Test
    fun `距上一次注入达到时间窗后不再视为同一次点击的后续启动`() {
        memory.record(target = "mark.via", trampoline = true)

        uptime = 1_000L + ZoomLaunchRules.TRAMPOLINE_WINDOW_MS - 1L
        assertTrue(memory.isTrampolineRelay("mark.via", view, "mark.via"))

        uptime = 1_000L + ZoomLaunchRules.TRAMPOLINE_WINDOW_MS
        assertFalse(memory.isTrampolineRelay("mark.via", view, "mark.via"))
    }
}

// ==== 来源：logic/ZoomLaunchInjectPolicyTest.kt ====
/** 补参数路径的判定顺序、门禁、场景识别与日志码；宿主状态由可记录调用顺序的替身提供。 */
class ZoomLaunchInjectPolicyTest {

    private class FakeHost : ZoomLaunchHost {
        var settingsSequence: MutableList<ModuleSettingsSnapshot> = mutableListOf(activeSettings())
        override var settings: ModuleSettingsSnapshot
            get() = if (settingsSequence.size > 1) settingsSequence.removeAt(0) else settingsSequence.first()
            set(value) {
                settingsSequence = mutableListOf(value)
            }

        val calls = mutableListOf<String>()
        var unlocked = true
        var foregroundExcluded = false
        var foregroundZoomExcluded = false
        val zoomExcluded = mutableSetOf<String>()
        val excluded = mutableSetOf<String>()
        var previousForegroundPackage: String? = null
        val thirdParty = mutableSetOf<String>()
        var implicitTarget: String? = null
        var implicitTargetUser: Int? = null
        val fromControlCenterPackages = mutableSetOf<String>()
        var noticeSceneValue = ZoomLaunchNoticeScene.Unknown
        var optionsAlreadyZoom = false
        var interAppReturn = false

        /** 记录查询顺序后返回设定值，用于断言带副作用的查询只在对应分支发生。 */
        private fun <T> queried(name: String, value: () -> T): T {
            calls += name
            return value()
        }

        override fun currentUserId(): Int = queried("currentUserId") { 0 }
        override fun systemUiUid(): Int = queried("systemUiUid") { SYSTEM_UI_UID }
        override fun isDeviceUnlocked(): Boolean = queried("deviceUnlocked") { unlocked }
        override fun isForegroundExcluded(): Boolean = queried("foregroundExcluded") { foregroundExcluded }
        override fun isForegroundZoomExcluded(): Boolean = queried("foregroundZoomExcluded") { foregroundZoomExcluded }
        override fun isZoomExcluded(packageName: String?): Boolean = queried("zoomExcluded") { packageName in zoomExcluded }
        override fun isExcluded(packageName: String?): Boolean = queried("excluded") { packageName in excluded }
        override fun previousForeground(): String? = queried("previousForeground") { previousForegroundPackage }
        override fun isThirdPartyApplication(packageName: String): Boolean = queried("thirdParty") { packageName in thirdParty }
        override fun resolveImplicitTarget(userId: Int): String? =
            queried("resolveImplicitTarget") {
                implicitTargetUser = userId
                implicitTarget
            }
        override fun launcherUids(): Set<Int> = queried("launcherUids") { emptySet() }
        override fun pendingDispatchOwner(): String? = null
        override fun isFromControlCenter(packageName: String): Boolean =
            queried("fromControlCenter") { packageName in fromControlCenterPackages }
        override fun notificationScene(): ZoomLaunchNoticeScene = queried("notificationScene") { noticeSceneValue }
        override fun launchOptionsAlreadyZoom(): Boolean = queried("launchOptionsAlreadyZoom") { optionsAlreadyZoom }
        override fun consumeInterAppReturn(callingPackage: String?, target: String): Boolean =
            queried("consumeInterAppReturn") { interAppReturn }
    }

    private class Run {
        val host = FakeHost()
        val logs = mutableListOf<ZoomLaunchLog>()

        fun codes(): List<String> = logs.map { it.message() }

        fun infoCodes(): List<String> = logs.filter { it.info }.map { it.message() }

        /** 除入口诊断 ZOOM_ENTRY 以外的日志，即各分支的日志码。 */
        fun branchCodes(): List<String> = codes().filterNot { it.startsWith("ZOOM_ENTRY_") }

        fun reason(facts: ZoomLaunchRequest): ZoomLaunchReason? =
            ZoomLaunchInjectPolicy.reason({ facts }, host) { logs += it }
    }

    private fun thirdPartyApp(host: FakeHost, vararg packages: String) {
        host.thirdParty += packages
    }

    @Test
    fun `启用交互关闭时不读取启动事实，也不记录日志`() {
        val run = Run()
        run.host.settings = activeSettings(interaction = false)
        var read = false

        val reason = ZoomLaunchInjectPolicy.reason({ read = true; ZoomLaunchRequest() }, run.host) { run.logs += it }

        assertNull(reason)
        assertFalse(read)
        assertTrue(run.codes().isEmpty())
    }

    @Test
    fun `入口门禁依次拦下无 Intent、保持全屏标记与通话界面，分身进入场景判定`() {
        val noIntent = Run()
        assertNull(noIntent.reason(ZoomLaunchRequest(hasIntent = false)))
        assertEquals(listOf("ZOOM_SKIP_NO_INTENT"), noIntent.branchCodes())

        val marked = Run()
        assertNull(marked.reason(ZoomLaunchRequest(componentPackage = "com.tencent.mm", markedFullscreen = true)))
        assertEquals(listOf("ZOOM_SKIP_MARKED_FULLSCREEN_INJECT"), marked.branchCodes())

        val call = Run()
        assertNull(call.reason(ZoomLaunchRequest(componentPackage = "com.example.voip", callActivity = true)))
        assertEquals(listOf("ZOOM_SKIP_CALL_ACTIVITY_INJECT"), call.branchCodes())

        // 分身不再在入口被跳过，按与主应用相同的场景判定命中应用跳转。
        val clone = Run()
        thirdPartyApp(clone.host, "com.example.caller", "com.tencent.mm")
        val reason =
            clone.reason(
                ZoomLaunchRequest(
                    componentPackage = "com.tencent.mm",
                    callingPackage = "com.example.caller",
                    launchUser = 998,
                ),
            )
        assertEquals(ZoomLaunchReason.InterApp, reason)
        assertTrue("ZOOM_CLONE_TARGET_INJECT_u998" in clone.branchCodes())
        assertFalse(clone.branchCodes().any { it.startsWith("ZOOM_SKIP_OTHER_USER") })
    }

    @Test
    fun `已注入标记：小窗参数仍在则跳过，参数丢失则继续判定`() {
        val applied = ZoomLaunchRequest(componentPackage = "com.example.app", action = VIEW, appliedMark = 1)

        val intact = Run()
        intact.host.optionsAlreadyZoom = true
        assertNull(intact.reason(applied))
        assertEquals(listOf("ZOOM_SKIP_ALREADY_APPLIED_com.example.app"), intact.branchCodes())
        assertFalse("deviceUnlocked" in intact.host.calls)

        val lost = Run()
        assertNull(lost.reason(applied))
        assertEquals("ZOOM_REAPPLY_OPTIONS_LOST_com.example.app", lost.branchCodes().first())
        assertEquals(3, lost.codes().size)
    }

    @Test
    fun `入口诊断日志记录发起方 uid、PendingIntent 与目标是否来自控制中心`() {
        val run = Run()
        run.host.fromControlCenterPackages += "com.example.app"

        run.reason(
            ZoomLaunchRequest(
                componentPackage = "com.example.app",
                action = VIEW,
                callingUid = 5,
                realCallingUid = 6,
                requestRealUid = 7,
                hasPendingIntent = true,
            ),
        )

        assertEquals(
            "ZOOM_ENTRY_c5_r6_rr7_pi1_com.example.app_android.intent.action.VIEW_cc1",
            run.codes().first(),
        )
    }

    @Test
    fun `全局搜索与开关关闭按状态日志放行`() {
        val search = Run()
        assertNull(search.reason(ZoomLaunchRequest(action = "android.search.action.GLOBAL_SEARCH", hasResultTo = true)))
        assertEquals(listOf("ZOOM_SKIP_GLOBAL_SEARCH"), search.infoCodes())

        // 入口处开关仍为开，进入场景判定时已被关闭。
        val switchedOff = Run()
        switchedOff.host.settingsSequence = mutableListOf(activeSettings(), activeSettings(interaction = false))
        assertNull(switchedOff.reason(ZoomLaunchRequest(componentPackage = "com.example.app")))
        assertEquals(listOf("ZOOM_SCENES_ALL_OFF"), switchedOff.infoCodes())
    }

    @Test
    fun `锁屏、排除列表与禁用浮窗在前台时拦下`() {
        val app = ZoomLaunchRequest(componentPackage = "com.example.app")

        val locked = Run()
        locked.host.unlocked = false
        assertNull(locked.reason(app))
        assertEquals(listOf("ZOOM_SKIP_KEYGUARD"), locked.branchCodes())
        assertFalse("consumeInterAppReturn" in locked.host.calls)

        val excluded = Run()
        excluded.host.foregroundExcluded = true
        assertNull(excluded.reason(app))
        assertEquals(listOf("ZOOM_SKIP_BLACKLIST_FOREGROUND"), excluded.infoCodes())

        val zoomExcluded = Run()
        zoomExcluded.host.foregroundZoomExcluded = true
        assertNull(zoomExcluded.reason(app))
        assertEquals(listOf("ZOOM_SKIP_ZOOM_EXCLUDED"), zoomExcluded.branchCodes())
    }

    @Test
    fun `分享流程统一在入口处放行`() {
        val run = Run()
        thirdPartyApp(run.host, "com.example.caller", "com.example.app")

        val reason =
            run.reason(ZoomLaunchRequest(componentPackage = "com.example.app", callingPackage = "com.example.caller", action = SEND))

        assertNull(reason)
        assertEquals(listOf("ZOOM_SKIP_SHARE_FLOW_acandroid.intent.action.SEND"), run.branchCodes())
    }

    @Test
    fun `隐式启动解析出目标后才参与判定，解析不到则放行`() {
        val implicit =
            ZoomLaunchRequest(action = VIEW, hasData = true, callingPackage = "com.example.reader", hasResultTo = true)

        val resolved = Run()
        thirdPartyApp(resolved.host, "com.example.reader", "com.example.browser")
        resolved.host.implicitTarget = "com.example.browser"
        assertEquals(ZoomLaunchReason.InterApp, resolved.reason(implicit))
        assertEquals(1, resolved.host.calls.count { it == "resolveImplicitTarget" })

        val unresolved = Run()
        assertNull(unresolved.reason(implicit))
        assertEquals(listOf("ZOOM_SKIP_NO_TARGET_acandroid.intent.action.VIEW"), unresolved.branchCodes())

        // 已有显式组件时不向系统解析。
        val explicit = Run()
        explicit.reason(implicit.copy(componentPackage = "com.example.browser"))
        assertFalse("resolveImplicitTarget" in explicit.host.calls)
    }

    @Test
    fun `system_server 以 MAIN 代发时，名单内的目标回退全屏`() {
        val facts = ZoomLaunchRequest(componentPackage = "com.example.app", callingPackage = "android", action = MAIN)

        val listed = Run()
        listed.host.excluded += "com.example.app"
        assertNull(listed.reason(facts))
        assertEquals(listOf("ZOOM_SKIP_SYSTEM_LAUNCH_EXCLUDED_tgcom.example.app"), listed.infoCodes())

        val zoomExcluded = Run()
        zoomExcluded.host.zoomExcluded += "com.example.app"
        assertNull(zoomExcluded.reason(facts))
        assertEquals(listOf("ZOOM_SKIP_SYSTEM_LAUNCH_EXCLUDED_tgcom.example.app"), zoomExcluded.infoCodes())
    }

    @Test
    fun `目标或发起方在禁用浮窗内时不改写`() {
        val facts =
            ZoomLaunchRequest(componentPackage = "com.example.app", callingPackage = "com.example.caller", action = VIEW)

        val target = Run()
        target.host.zoomExcluded += "com.example.app"
        assertNull(target.reason(facts))
        assertEquals(listOf("ZOOM_SKIP_EXCLUDED_TARGET_com.example.app"), target.branchCodes())

        val caller = Run()
        caller.host.zoomExcluded += "com.example.caller"
        assertNull(caller.reason(facts))
        assertEquals(listOf("ZOOM_SKIP_EXCLUDED_CALLER_com.example.caller"), caller.branchCodes())
    }

    @Test
    fun `分身应用跳转按与主应用相同的开关与场景排除判定`() {
        val clone =
            ZoomLaunchRequest(
                componentPackage = "com.example.target",
                callingPackage = "com.example.caller",
                launchUser = 999,
            )

        val allowed = Run()
        thirdPartyApp(allowed.host, "com.example.caller", "com.example.target")
        assertEquals(ZoomLaunchReason.InterApp, allowed.reason(clone))
        assertTrue("ZOOM_CLONE_TARGET_INJECT_u999" in allowed.branchCodes())

        val switchOff = Run()
        thirdPartyApp(switchOff.host, "com.example.caller", "com.example.target")
        switchOff.host.settings = activeSettings(interApp = false)
        assertNull(switchOff.reason(clone))
        assertTrue("ZOOM_SKIP_INTER_APP_OFF_tgcom.example.target" in switchOff.branchCodes())

        val sceneExcluded = Run()
        thirdPartyApp(sceneExcluded.host, "com.example.caller", "com.example.target")
        sceneExcluded.host.settings =
            activeSettings().copy(zoomSceneExcluded = mapOf(ZoomScenario.InterApp to listOf("com.example.target")))
        assertNull(sceneExcluded.reason(clone))
        assertTrue("ZOOM_SKIP_INTER_APP_SCENE_tgcom.example.target" in sceneExcluded.branchCodes())
    }

    @Test
    fun `分身控制中心只受控制中心开关与场景排除约束，不算到通知`() {
        val tile =
            ZoomLaunchRequest(
                componentPackage = "com.example.app",
                controlCenterMarked = true,
                hasPendingIntent = true,
                callingPackage = SYSTEM_UI,
                launchUser = 999,
            )

        val allowed = Run()
        allowed.host.settings = activeSettings(controlCenter = true, notice = false)
        assertEquals(ZoomLaunchReason.ControlCenter, allowed.reason(tile))
        assertFalse("notificationScene" in allowed.host.calls)
        assertTrue("ZOOM_CLONE_TARGET_INJECT_u999" in allowed.branchCodes())

        val switchOff = Run()
        switchOff.host.settings = activeSettings(controlCenter = false, notice = true)
        switchOff.host.noticeSceneValue = ZoomLaunchNoticeScene.Notice
        assertNull(switchOff.reason(tile))
        assertFalse("notificationScene" in switchOff.host.calls)
        assertTrue("ZOOM_SKIP_CC_OFF" in switchOff.branchCodes())

        val sceneExcluded = Run()
        sceneExcluded.host.settings =
            activeSettings(controlCenter = true, notice = false).copy(
                zoomSceneExcluded = mapOf(ZoomScenario.ControlCenter to listOf("com.example.app")),
            )
        assertNull(sceneExcluded.reason(tile))
        assertFalse("notificationScene" in sceneExcluded.host.calls)
        assertTrue("ZOOM_SKIP_CC_SCENE_tgcom.example.app" in sceneExcluded.branchCodes())
    }

    @Test
    fun `分身隐式启动按分身用户解析目标包，钉住标记优先于请求用户`() {
        val implicit =
            ZoomLaunchRequest(
                action = VIEW,
                hasData = true,
                callingPackage = "com.example.caller",
                launchUser = 0,
                cachedUserId = 999,
            )

        val pinned = Run()
        thirdPartyApp(pinned.host, "com.example.caller", "com.example.browser")
        pinned.host.implicitTarget = "com.example.browser"
        assertEquals(ZoomLaunchReason.InterApp, pinned.reason(implicit))
        assertEquals(999, pinned.host.implicitTargetUser)
        assertTrue("ZOOM_CLONE_TARGET_INJECT_u999" in pinned.branchCodes())

        val byRequestUser = Run()
        thirdPartyApp(byRequestUser.host, "com.example.caller", "com.example.browser")
        byRequestUser.host.implicitTarget = "com.example.browser"
        assertEquals(
            ZoomLaunchReason.InterApp,
            byRequestUser.reason(implicit.copy(launchUser = 998, cachedUserId = 0)),
        )
        assertEquals(998, byRequestUser.host.implicitTargetUser)

        val main = Run()
        thirdPartyApp(main.host, "com.example.caller", "com.example.browser")
        main.host.implicitTarget = "com.example.browser"
        assertEquals(
            ZoomLaunchReason.InterApp,
            main.reason(implicit.copy(launchUser = 0, cachedUserId = 0)),
        )
        assertEquals(0, main.host.implicitTargetUser)
    }

    @Test
    fun `控制中心：开关、系统目标与场景排除分别拦下，并先于通知点击`() {
        val tile =
            ZoomLaunchRequest(
                componentPackage = "com.example.app",
                controlCenterMarked = true,
                hasPendingIntent = true,
                callingPackage = SYSTEM_UI,
            )

        val allowed = Run()
        allowed.host.noticeSceneValue = ZoomLaunchNoticeScene.Notice
        assertEquals(ZoomLaunchReason.ControlCenter, allowed.reason(tile))
        assertFalse("consumeInterAppReturn" in allowed.host.calls)
        assertFalse("notificationScene" in allowed.host.calls)

        val switchOff = Run()
        switchOff.host.settings = activeSettings(controlCenter = false)
        assertNull(switchOff.reason(tile))
        // 通过入口门禁后未命中场景：带 PendingIntent 的启动记录放行诊断。
        assertEquals(
            listOf("ZOOM_SKIP_CC_OFF", "ZOOM_SHADE_DIAG_cpcom.android.systemui_pi1_az0_ex0_ac_tgcom.example.app"),
            switchOff.branchCodes(),
        )

        // 磁贴长按场景允许打开系统设置页，只排除系统界面自身等系统目标。
        val systemTarget = Run()
        assertNull(systemTarget.reason(tile.copy(componentPackage = "android")))
        assertEquals(
            listOf("ZOOM_SKIP_CC_TARGET_tgandroid", "ZOOM_SHADE_DIAG_cpcom.android.systemui_pi1_az0_ex0_ac_tgandroid"),
            systemTarget.branchCodes(),
        )

        val sceneExcluded = Run()
        sceneExcluded.host.settings =
            activeSettings().copy(zoomSceneExcluded = mapOf(ZoomScenario.ControlCenter to listOf("com.example.app")))
        assertNull(sceneExcluded.reason(tile))
        assertEquals(
            listOf("ZOOM_SKIP_CC_SCENE_tgcom.example.app", "ZOOM_SHADE_DIAG_cpcom.android.systemui_pi1_az0_ex0_ac_tgcom.example.app"),
            sceneExcluded.branchCodes(),
        )
    }

    @Test
    fun `应用锁放行的启动不改写`() {
        val run = Run()

        val reason =
            run.reason(
                ZoomLaunchRequest(
                    componentPackage = "com.example.app",
                    callingPackage = "com.oplus.safecenter",
                    action = MAIN,
                    hasResultTo = true,
                ),
            )

        assertNull(reason)
        assertEquals(listOf("ZOOM_SKIP_GUARD_LAUNCH_cpcom.oplus.safecenter_tgcom.example.app"), run.branchCodes())
    }

    @Test
    fun `跨应用跳转的原路返回不改写，且只在门禁通过后消费跳转记录`() {
        val facts =
            ZoomLaunchRequest(
                componentPackage = "com.example.caller",
                callingPackage = "com.example.target",
                action = MAIN,
                hasResultTo = true,
            )

        val returning = Run()
        returning.host.interAppReturn = true
        assertNull(returning.reason(facts))
        assertEquals(listOf("ZOOM_INTER_APP_RETURN"), returning.branchCodes())

        val share = Run()
        share.host.interAppReturn = true
        assertNull(share.reason(facts.copy(action = SEND)))
        assertFalse("consumeInterAppReturn" in share.host.calls)
    }

    @Test
    fun `通知点击：系统目标放行，场景开关关闭放行，否则命中通知`() {
        val click = ZoomLaunchRequest(componentPackage = "com.example.chat", hasPendingIntent = true, callingPackage = SYSTEM_UI)

        val notice = Run()
        notice.host.noticeSceneValue = ZoomLaunchNoticeScene.Notice
        assertEquals(ZoomLaunchReason.Notification, notice.reason(click))
        assertEquals(1, notice.host.calls.count { it == "notificationScene" })

        val headsUp = Run()
        headsUp.host.noticeSceneValue = ZoomLaunchNoticeScene.HeadsUp
        headsUp.host.settings = activeSettings(notice = false, headsUp = true)
        assertEquals(ZoomLaunchReason.Notification, headsUp.reason(click))

        // 场景为通知中心而通知中心开关关闭：通知横幅开关不代为放行。
        val switchOff = Run()
        switchOff.host.noticeSceneValue = ZoomLaunchNoticeScene.Notice
        switchOff.host.settings = activeSettings(notice = false, headsUp = true)
        assertNull(switchOff.reason(click))
        // 通过入口门禁后未命中场景：带 PendingIntent 的启动记录放行诊断。
        assertEquals(
            listOf("ZOOM_SKIP_NOTICE_OFF_tgcom.example.chat", "ZOOM_SHADE_DIAG_cpcom.android.systemui_pi1_az0_ex0_ac_tgcom.example.chat"),
            switchOff.branchCodes(),
        )

        val systemTarget = Run()
        assertNull(systemTarget.reason(click.copy(componentPackage = "com.android.settings")))
        assertEquals(
            listOf("ZOOM_SKIP_NOTIFICATION_SYSTEM_TARGET_com.android.settings", "ZOOM_SHADE_DIAG_cpcom.android.systemui_pi1_az0_ex0_ac_tgcom.android.settings"),
            systemTarget.branchCodes(),
        )
    }

    @Test
    fun `文件选择类界面不改写`() {
        val run = Run()
        thirdPartyApp(run.host, "com.example.caller", "com.example.picker")

        val reason =
            run.reason(
                ZoomLaunchRequest(
                    componentPackage = "com.example.picker",
                    callingPackage = "com.example.caller",
                    action = "android.intent.action.GET_CONTENT",
                    hasResultTo = true,
                ),
            )

        assertNull(reason)
        assertEquals(listOf("ZOOM_SKIPPED_PICKER"), run.branchCodes())
    }

    @Test
    fun `SDK 回传页：无 action 且目标是用户上一个所在的应用时不改写`() {
        val callback =
            ZoomLaunchRequest(componentPackage = "com.example.auth", callingPackage = "com.tencent.qq", hasResultTo = true)

        val returning = Run()
        thirdPartyApp(returning.host, "com.tencent.qq", "com.example.auth")
        returning.host.previousForegroundPackage = "com.example.auth"
        assertNull(returning.reason(callback))
        assertEquals(listOf("ZOOM_SKIP_SDK_CALLBACK_cpcom.tencent.qq_tgcom.example.auth"), returning.branchCodes())

        // 目标不是用户刚离开的应用：不按回传页处理，落到结果回传的放行。
        val elsewhere = Run()
        thirdPartyApp(elsewhere.host, "com.tencent.qq", "com.example.auth")
        assertNull(elsewhere.reason(callback))
        assertEquals(listOf("ZOOM_SKIP_RESULT_TO_SYSTEM_cpcom.tencent.qq_tgcom.example.auth"), elsewhere.branchCodes())
    }

    @Test
    fun `带 resultTo 的跨包启动放行，链接跳转由模块接管`() {
        val auth =
            ZoomLaunchRequest(
                componentPackage = "com.example.target",
                callingPackage = "com.example.caller",
                action = "com.example.AUTH",
                hasResultTo = true,
            )

        val delegated = Run()
        thirdPartyApp(delegated.host, "com.example.caller", "com.example.target")
        assertNull(delegated.reason(auth))
        assertEquals(listOf("ZOOM_SKIP_RESULT_TO_SYSTEM_cpcom.example.caller_tgcom.example.target"), delegated.branchCodes())

        val link = Run()
        thirdPartyApp(link.host, "com.example.caller", "com.example.target")
        assertEquals(ZoomLaunchReason.InterApp, link.reason(auth.copy(action = VIEW, hasData = true)))
    }

    @Test
    fun `链接跳转在应用跳转开关关闭时同样交给官方`() {
        val link =
            ZoomLaunchRequest(
                componentPackage = "com.example.target",
                callingPackage = "com.example.caller",
                action = VIEW,
                hasData = true,
                hasResultTo = true,
            )

        val run = Run()
        thirdPartyApp(run.host, "com.example.caller", "com.example.target")
        run.host.settings = activeSettings(interApp = false)

        assertNull(run.reason(link))
        assertEquals(listOf("ZOOM_SKIP_RESULT_TO_SYSTEM_cpcom.example.caller_tgcom.example.target"), run.branchCodes())
    }

    @Test
    fun `应用跳转按开关与场景排除拦下`() {
        val jump =
            ZoomLaunchRequest(componentPackage = "com.example.target", callingPackage = "com.example.caller", action = VIEW)

        val switchOff = Run()
        thirdPartyApp(switchOff.host, "com.example.caller", "com.example.target")
        switchOff.host.settings = activeSettings(interApp = false)
        assertNull(switchOff.reason(jump))
        assertEquals(listOf("ZOOM_SKIP_INTER_APP_OFF_tgcom.example.target"), switchOff.branchCodes())

        val sceneExcluded = Run()
        thirdPartyApp(sceneExcluded.host, "com.example.caller", "com.example.target")
        sceneExcluded.host.settings =
            activeSettings().copy(zoomSceneExcluded = mapOf(ZoomScenario.InterApp to listOf("com.example.target")))
        assertNull(sceneExcluded.reason(jump))
        assertEquals(listOf("ZOOM_SKIP_INTER_APP_SCENE_tgcom.example.target"), sceneExcluded.branchCodes())

        val allowed = Run()
        thirdPartyApp(allowed.host, "com.example.caller", "com.example.target")
        assertEquals(ZoomLaunchReason.InterApp, allowed.reason(jump))
    }

    @Test
    fun `系统目标不改写`() {
        val run = Run()
        thirdPartyApp(run.host, "com.example.caller")

        val reason =
            run.reason(
                ZoomLaunchRequest(
                    componentPackage = "com.android.settings",
                    callingPackage = "com.example.caller",
                    action = VIEW,
                    hasData = true,
                ),
            )

        assertNull(reason)
        assertEquals(listOf("ZOOM_SKIP_SYSTEM_TARGET_com.android.settings"), run.branchCodes())
    }

    @Test
    fun `系统界面发起的其余启动：带 PendingIntent 按通知处理，否则交还系统`() {
        val fromSystemUi =
            ZoomLaunchRequest(componentPackage = "com.example.chat", callingPackage = "com.android.shell", callingUid = SYSTEM_UI_UID)

        val notification = Run()
        notification.host.noticeSceneValue = ZoomLaunchNoticeScene.Notice
        assertEquals(ZoomLaunchReason.Notification, notification.reason(fromSystemUi.copy(hasPendingIntent = true)))

        val native = Run()
        assertNull(native.reason(fromSystemUi))
        assertEquals(listOf("ZOOM_LEFT_SHADE_TO_NATIVE"), native.branchCodes())
    }

    @Test
    fun `控制中心内点击应用图标：与磁贴共用开关，通知点击不走这条分支`() {
        val icon =
            ZoomLaunchRequest(componentPackage = "com.example.app", callingPackage = "com.android.launcher", action = VIEW)

        val allowed = Run()
        allowed.host.fromControlCenterPackages += "com.example.app"
        assertEquals(ZoomLaunchReason.ControlCenterLauncher, allowed.reason(icon))

        val switchOff = Run()
        switchOff.host.fromControlCenterPackages += "com.example.app"
        switchOff.host.settings = activeSettings(controlCenter = false)
        assertNull(switchOff.reason(icon))
        assertEquals(listOf("ZOOM_SKIP_CC_APP_OFF_tgcom.example.app"), switchOff.branchCodes())

        val sceneExcluded = Run()
        sceneExcluded.host.fromControlCenterPackages += "com.example.app"
        sceneExcluded.host.settings =
            activeSettings().copy(zoomSceneExcluded = mapOf(ZoomScenario.ControlCenter to listOf("com.example.app")))
        assertNull(sceneExcluded.reason(icon))
        assertEquals(listOf("ZOOM_SKIP_CC_SCENE_tgcom.example.app"), sceneExcluded.branchCodes())

        val notification = Run()
        notification.host.fromControlCenterPackages += "com.example.app"
        assertNull(notification.reason(icon.copy(hasPendingIntent = true)))
        assertFalse("fromControlCenter" in notification.host.calls)
    }

    @Test
    fun `未命中任何分支的来源记录无规则后放行`() {
        val run = Run()

        val reason = run.reason(ZoomLaunchRequest(componentPackage = "com.example.app", action = VIEW))

        assertNull(reason)
        assertEquals(listOf("ZOOM_SKIP_NO_RULE_cpnull_tgcom.example.app_acandroid.intent.action.VIEW_rt0_su0"), run.branchCodes())
    }

    @Test
    fun `放行诊断只记录通过入口门禁却未命中场景的通知中心与通知横幅启动`() {
        // 通过入口门禁、未命中场景，且带 PendingIntent：记录放行诊断，用于区分系统原生打开与已写入参数。
        val pending = Run()
        assertNull(
            pending.reason(
                ZoomLaunchRequest(componentPackage = "com.example.app", action = VIEW, hasPendingIntent = true),
            ),
        )
        assertTrue(
            pending.branchCodes().any { it.startsWith("ZOOM_SHADE_DIAG_cp") && it.contains("_pi1_az0_ex0") },
        )

        // 未命中场景，但既不带 PendingIntent、发起方也不是系统界面：不记录。
        val plain = Run()
        assertNull(plain.reason(ZoomLaunchRequest(componentPackage = "com.example.app", action = VIEW)))
        assertFalse(plain.branchCodes().any { it.startsWith("ZOOM_SHADE_DIAG_") })

        // 入口门禁拦下的启动不记录，门禁处已有对应的原因码。
        val gated = Run()
        assertNull(
            gated.reason(
                ZoomLaunchRequest(componentPackage = "com.example.app", hasPendingIntent = true, markedFullscreen = true),
            ),
        )
        assertEquals(listOf("ZOOM_SKIP_MARKED_FULLSCREEN_INJECT"), gated.branchCodes())
    }

    private companion object {
        const val SYSTEM_UI_UID = 10_123
        const val MAIN = "android.intent.action.MAIN"
        const val VIEW = "android.intent.action.VIEW"
        const val SEND = "android.intent.action.SEND"
        const val SYSTEM_UI = "com.android.systemui"

        fun activeSettings(
            interaction: Boolean = true,
            notice: Boolean = true,
            headsUp: Boolean = true,
            controlCenter: Boolean = true,
            interApp: Boolean = true,
        ): ModuleSettingsSnapshot =
            ModuleSettingsSnapshot(
                enabled = true,
                zoomInteractionEnabled = interaction,
                zoomLaunchNotice = notice,
                zoomLaunchHeadsUp = headsUp,
                zoomLaunchControlCenter = controlCenter,
                zoomLaunchInterApp = interApp,
            )
    }
}

// ==== 来源：logic/ZoomLaunchPreemptPolicyTest.kt ====
/** 抢占路径的判定顺序、门禁与日志码；宿主状态由可记录调用顺序的替身提供。 */
class ZoomLaunchPreemptPolicyTest {
    private class FakeHost : ZoomLaunchHost {
        override var settings: ModuleSettingsSnapshot = activeSettings()
        val calls = mutableListOf<String>()
        var unlocked = true
        var foregroundExcluded = false
        var foregroundZoomExcluded = false
        val zoomExcluded = mutableSetOf<String>()
        var userId = 0
        var dispatchOwner: String? = null
        var noticeSceneValue = ZoomLaunchNoticeScene.Unknown
        var optionsAlreadyZoom = false

        override fun currentUserId(): Int {
            calls += "currentUserId"
            return userId
        }

        override fun systemUiUid(): Int {
            calls += "systemUiUid"
            return SYSTEM_UI_UID
        }

        override fun isDeviceUnlocked(): Boolean {
            calls += "deviceUnlocked"
            return unlocked
        }

        override fun isForegroundExcluded(): Boolean {
            calls += "foregroundExcluded"
            return foregroundExcluded
        }

        override fun isForegroundZoomExcluded(): Boolean {
            calls += "foregroundZoomExcluded"
            return foregroundZoomExcluded
        }

        override fun isZoomExcluded(packageName: String?): Boolean {
            calls += "zoomExcluded"
            return packageName in zoomExcluded
        }

        override fun isExcluded(packageName: String?): Boolean = false

        override fun previousForeground(): String? = null

        override fun isThirdPartyApplication(packageName: String): Boolean = true

        override fun resolveImplicitTarget(userId: Int): String? = null

        override fun launcherUids(): Set<Int> = setOf(LAUNCHER_UID)

        override fun pendingDispatchOwner(): String? {
            calls += "pendingDispatchOwner"
            return dispatchOwner
        }

        override fun isFromControlCenter(packageName: String): Boolean = false

        override fun notificationScene(): ZoomLaunchNoticeScene {
            calls += "notificationScene"
            return noticeSceneValue
        }

        override fun launchOptionsAlreadyZoom(): Boolean {
            calls += "launchOptionsAlreadyZoom"
            return optionsAlreadyZoom
        }

        override fun consumeInterAppReturn(callingPackage: String?, target: String): Boolean = false
    }

    private class Run {
        val host = FakeHost()
        val logs = mutableListOf<ZoomLaunchLog>()
        val memory = ZoomLaunchInjectMemory { UPTIME }

        fun codes(): List<String> = logs.map { it.message() }

        fun preempt(facts: ZoomLaunchRequest, stage: String = "execute"): ZoomLaunchPreempt =
            ZoomLaunchPreemptPolicy.eligible(stage, host.settings, { facts }, host, memory) { logs += it }
    }

    @Test
    fun `启用交互关闭时不读取启动事实`() {
        val run = Run()
        run.host.settings = activeSettings(interaction = false)
        var read = false

        val result =
            ZoomLaunchPreemptPolicy.eligible("execute", run.host.settings, { read = true; ZoomLaunchRequest() }, run.host, run.memory) {
                run.logs += it
            }

        assertFalse(result.eligible)
        assertNull(result.target)
        assertFalse(read)
        assertEquals(listOf("ZOOM_SKIP_DISABLED_execute"), run.codes())
    }

    @Test
    fun `排除列表与禁用浮窗内的应用在前台时分别拦下`() {
        val excluded = Run()
        excluded.host.foregroundExcluded = true
        assertFalse(excluded.preempt(ZoomLaunchRequest()).eligible)
        assertEquals(listOf("ZOOM_SKIP_BLACKLIST_PREEMPT_execute"), excluded.codes())

        val zoomExcluded = Run()
        zoomExcluded.host.foregroundZoomExcluded = true
        assertFalse(zoomExcluded.preempt(ZoomLaunchRequest()).eligible)
        assertEquals(listOf("ZOOM_SKIP_ZOOM_EXCLUDED_PREEMPT_execute"), zoomExcluded.codes())
    }

    @Test
    fun `入口门禁依次拦下无 Intent、通话界面与保持全屏，分身进入场景判定`() {
        val noIntent = Run()
        assertFalse(noIntent.preempt(ZoomLaunchRequest(hasIntent = false)).eligible)
        assertEquals(listOf("ZOOM_SKIP_PREEMPT_NO_INTENT_execute"), noIntent.codes())

        // 通话界面先于保持全屏标记判定。
        val call = Run()
        assertFalse(call.preempt(ZoomLaunchRequest(callActivity = true, markedFullscreen = true)).eligible)
        assertEquals(listOf("ZOOM_SKIP_CALL_ACTIVITY_execute"), call.codes())

        val marked = Run()
        assertFalse(marked.preempt(ZoomLaunchRequest(markedFullscreen = true, launchUser = 998)).eligible)
        assertEquals(listOf("ZOOM_SKIP_MARKED_FULLSCREEN_execute"), marked.codes())

        // 分身不再在入口拦下，记录实际目标用户后进入同样的场景判定。
        val clone = Run()
        assertFalse(clone.preempt(ZoomLaunchRequest(componentPackage = "com.tencent.mm", launchUser = 998)).eligible)
        assertEquals(
            listOf(
                "ZOOM_CLONE_TARGET_execute_u998",
                "ZOOM_DECISION_execute_okfalse_pi0_su0_cpnull_tgcom.tencent.mm",
            ),
            clone.codes(),
        )
        // 进入场景判定后，兜底分支与主应用一样查询系统界面 uid。
        assertTrue("systemUiUid" in clone.host.calls)
    }

    @Test
    fun `启动发往当前用户时不算分身`() {
        val run = Run()
        run.host.userId = 998

        val result = run.preempt(ZoomLaunchRequest(componentPackage = "com.tencent.mm", launchUser = 998))

        assertFalse(result.eligible)
        assertTrue(run.codes().single().startsWith("ZOOM_DECISION_execute_okfalse_pi0_su0_cpnull_tgcom.tencent.mm"))
    }

    @Test
    fun `分身应用的通知点击按通知场景抢占`() {
        val click =
            ZoomLaunchRequest(
                componentPackage = "com.tencent.mm",
                launchUser = 999,
                hasPendingIntent = true,
                callingUid = SYSTEM_UI_UID,
            )

        val allowed = Run()
        allowed.host.noticeSceneValue = ZoomLaunchNoticeScene.Notice
        val result = allowed.preempt(click)

        assertTrue(result.eligible)
        assertEquals("com.tencent.mm", result.target)
        assertEquals(
            listOf(
                "ZOOM_CLONE_TARGET_execute_u999",
                "ZOOM_DECISION_execute_oktrue_pi1_su1_cpnull_tgcom.tencent.mm",
            ),
            allowed.codes(),
        )
        // 场景标记照常消费；系统已带小窗参数时同样让位。
        assertTrue("notificationScene" in allowed.host.calls)
        assertTrue("launchOptionsAlreadyZoom" in allowed.host.calls)

        // 通知中心与通知横幅开关都关闭时不接管：控制中心、应用跳转、复制链接的开关不代为接管。
        val switchesOff = Run()
        switchesOff.host.settings = activeSettings(notice = false, headsUp = false)
        assertFalse(switchesOff.preempt(click).eligible)
        assertEquals(
            "ZOOM_DECISION_execute_okfalse_pi1_su1_cpnull_tgcom.tencent.mm",
            switchesOff.codes().last(),
        )

        // 锁屏时不接管，通知场景标记不被消费。
        val locked = Run()
        locked.host.unlocked = false
        assertFalse(locked.preempt(click).eligible)
        assertFalse("notificationScene" in locked.host.calls)

        // 已带小窗参数的启动不再代发。
        val alreadyZoom = Run()
        alreadyZoom.host.optionsAlreadyZoom = true
        assertFalse(alreadyZoom.preempt(click).eligible)
    }

    @Test
    fun `分身应用的通知横幅与通知中心点击各受自身开关与场景排除约束`() {
        val cloneClick =
            ZoomLaunchRequest(
                componentPackage = "com.tencent.mm",
                launchUser = 999,
                hasPendingIntent = true,
                callingUid = SYSTEM_UI_UID,
            )

        // 通知横幅点击：只认通知横幅开关与其场景排除列表，通知中心开关不代为接管。
        val headsUpOff = Run()
        headsUpOff.host.noticeSceneValue = ZoomLaunchNoticeScene.HeadsUp
        headsUpOff.host.settings = activeSettings(notice = true, headsUp = false)
        assertFalse(headsUpOff.preempt(cloneClick).eligible)
        assertTrue("notificationScene" in headsUpOff.host.calls)

        val headsUpExcluded = Run()
        headsUpExcluded.host.noticeSceneValue = ZoomLaunchNoticeScene.HeadsUp
        headsUpExcluded.host.settings =
            activeSettings().copy(zoomSceneExcluded = mapOf(ZoomScenario.HeadsUp to listOf("com.tencent.mm")))
        assertFalse(headsUpExcluded.preempt(cloneClick).eligible)

        // 通知中心点击：只认通知中心开关与其场景排除列表。
        val noticeOff = Run()
        noticeOff.host.noticeSceneValue = ZoomLaunchNoticeScene.Notice
        noticeOff.host.settings = activeSettings(notice = false, headsUp = true)
        assertFalse(noticeOff.preempt(cloneClick).eligible)

        val noticeExcluded = Run()
        noticeExcluded.host.noticeSceneValue = ZoomLaunchNoticeScene.Notice
        noticeExcluded.host.settings =
            activeSettings().copy(zoomSceneExcluded = mapOf(ZoomScenario.Notice to listOf("com.tencent.mm")))
        assertFalse(noticeExcluded.preempt(cloneClick).eligible)

        // 通知横幅的场景排除不连坐通知中心。
        val headsUpExcludedOnly = Run()
        headsUpExcludedOnly.host.noticeSceneValue = ZoomLaunchNoticeScene.Notice
        headsUpExcludedOnly.host.settings =
            activeSettings().copy(zoomSceneExcluded = mapOf(ZoomScenario.HeadsUp to listOf("com.tencent.mm")))
        assertTrue(headsUpExcludedOnly.preempt(cloneClick).eligible)

        // 取不到场景标记的点击（不经系统界面的启动组装入口）退回任一开关开启即接管。
        val unknownScene = Run()
        unknownScene.host.settings = activeSettings(notice = false, headsUp = true)
        assertTrue(unknownScene.preempt(cloneClick).eligible)
    }

    @Test
    fun `分身的复制链接按复制链接开关与场景排除抢占`() {
        val dispatched =
            ZoomLaunchRequest(
                componentPackage = "com.example.browser",
                callingPackage = "android.ext.services",
                realCallingUid = 10_345,
                launchUser = 999,
            )

        val allowed = Run()
        allowed.host.dispatchOwner = "com.coolapk"
        val result = allowed.preempt(dispatched)
        assertTrue(result.eligible)
        assertEquals("com.example.browser", result.target)
        assertTrue("ZOOM_CLONE_TARGET_execute_u999" in allowed.codes())

        val switchOff = Run()
        switchOff.host.dispatchOwner = "com.coolapk"
        switchOff.host.settings = activeSettings(clipboard = false)
        assertFalse(switchOff.preempt(dispatched).eligible)

        val sceneExcluded = Run()
        sceneExcluded.host.dispatchOwner = "com.coolapk"
        sceneExcluded.host.settings =
            activeSettings().copy(zoomSceneExcluded = mapOf(ZoomScenario.Clipboard to listOf("com.example.browser")))
        assertFalse(sceneExcluded.preempt(dispatched).eligible)
    }

    @Test
    fun `分身的控制中心入口只受控制中心开关约束，不落到通知开关`() {
        val tile =
            ZoomLaunchRequest(
                intentPackage = "com.example.app",
                controlCenterMarked = true,
                hasPendingIntent = true,
                callingUid = SYSTEM_UI_UID,
                launchUser = 999,
            )

        val allowed = Run()
        allowed.host.settings = activeSettings(controlCenter = true, notice = false)
        val result = allowed.preempt(tile)
        assertTrue(result.eligible)
        assertEquals("com.example.app", result.target)
        assertFalse("notificationScene" in allowed.host.calls)
        assertTrue("ZOOM_CLONE_TARGET_execute_u999" in allowed.codes())

        val switchOff = Run()
        switchOff.host.settings = activeSettings(controlCenter = false, notice = true)
        switchOff.host.noticeSceneValue = ZoomLaunchNoticeScene.Notice
        assertFalse(switchOff.preempt(tile).eligible)
        assertFalse("notificationScene" in switchOff.host.calls)
        assertTrue(switchOff.codes().last().startsWith("ZOOM_DECISION_execute_okfalse"))

        val sceneExcluded = Run()
        sceneExcluded.host.settings =
            activeSettings(controlCenter = true, notice = false).copy(
                zoomSceneExcluded = mapOf(ZoomScenario.ControlCenter to listOf("com.example.app")),
            )
        assertFalse(sceneExcluded.preempt(tile).eligible)
        assertFalse("notificationScene" in sceneExcluded.host.calls)
    }

    @Test
    fun `分身的应用跳转（中转页）按应用跳转开关与场景排除抢占`() {
        val relay =
            ZoomLaunchRequest(
                componentPackage = "mark.via",
                callingPackage = "mark.via",
                action = "android.intent.action.VIEW",
                hasResultTo = true,
                launchUser = 999,
            )

        val allowed = Run()
        allowed.memory.record(target = "mark.via", trampoline = true)
        val result = allowed.preempt(relay)
        assertTrue(result.eligible)
        assertEquals("mark.via", result.target)
        assertTrue("ZOOM_CLONE_TARGET_execute_u999" in allowed.codes())

        val switchOff = Run()
        switchOff.host.settings = activeSettings(interApp = false)
        switchOff.memory.record(target = "mark.via", trampoline = true)
        assertFalse(switchOff.preempt(relay).eligible)

        val sceneExcluded = Run()
        sceneExcluded.host.settings =
            activeSettings().copy(zoomSceneExcluded = mapOf(ZoomScenario.InterApp to listOf("mark.via")))
        sceneExcluded.memory.record(target = "mark.via", trampoline = true)
        assertFalse(sceneExcluded.preempt(relay).eligible)
    }

    @Test
    fun `分身通知不带显式组件同样进入抢占，非系统界面仍不按通知处理`() {
        val click =
            ZoomLaunchRequest(
                intentPackage = "com.tencent.mm",
                launchUser = 999,
                hasPendingIntent = true,
                callingUid = SYSTEM_UI_UID,
            )

        val allowed = Run()
        allowed.host.noticeSceneValue = ZoomLaunchNoticeScene.Notice
        val result = allowed.preempt(click)
        assertTrue(result.eligible)
        assertEquals("com.tencent.mm", result.target)
        assertTrue("ZOOM_CLONE_TARGET_execute_u999" in allowed.codes())

        // 发起方不是系统界面：与主应用一样不按通知点击处理，但不再命中旧的分身跳过日志。
        val notFromSystemUi = Run()
        assertFalse(notFromSystemUi.preempt(click.copy(callingUid = 10_400)).eligible)
        assertTrue("ZOOM_CLONE_TARGET_execute_u999" in notFromSystemUi.codes())
        assertFalse(notFromSystemUi.codes().any { it.startsWith("ZOOM_SKIP_OTHER_USER") })
        assertFalse("notificationScene" in notFromSystemUi.host.calls)
    }

    @Test
    fun `分身用户经 cachedUserId 钉住时按该用户进入场景判定`() {
        val click =
            ZoomLaunchRequest(
                componentPackage = "com.tencent.mm",
                launchUser = 0,
                cachedUserId = 999,
                hasPendingIntent = true,
                callingUid = SYSTEM_UI_UID,
            )

        val allowed = Run()
        allowed.host.noticeSceneValue = ZoomLaunchNoticeScene.Notice
        assertTrue(allowed.preempt(click).eligible)
        assertTrue("ZOOM_CLONE_TARGET_execute_u999" in allowed.codes())
    }

    @Test
    fun `目标为空、分享流程、目标或发起方在禁用浮窗内时不抢占`() {
        val noTarget = Run()
        assertFalse(noTarget.preempt(ZoomLaunchRequest(action = "android.intent.action.VIEW")).eligible)
        assertEquals(listOf("ZOOM_SKIP_PREEMPT_NO_TARGET_execute"), noTarget.codes())

        val share = Run()
        assertFalse(share.preempt(ZoomLaunchRequest(componentPackage = "com.example.app", action = "android.intent.action.SEND")).eligible)
        assertEquals(listOf("ZOOM_SKIP_SHARE_FLOW_PREEMPT_execute"), share.codes())

        val targetExcluded = Run()
        targetExcluded.host.zoomExcluded += "com.example.app"
        assertFalse(targetExcluded.preempt(ZoomLaunchRequest(componentPackage = "com.example.app")).eligible)
        assertEquals(listOf("ZOOM_SKIP_EXCLUDED_TARGET_PREEMPT_com.example.app"), targetExcluded.codes())

        val callerExcluded = Run()
        callerExcluded.host.zoomExcluded += "com.example.caller"
        assertFalse(
            callerExcluded.preempt(ZoomLaunchRequest(componentPackage = "com.example.app", callingPackage = "com.example.caller")).eligible,
        )
        assertEquals(listOf("ZOOM_SKIP_EXCLUDED_CALLER_PREEMPT_com.example.caller"), callerExcluded.codes())
    }

    @Test
    fun `带 resultTo 的跨应用启动不抢占，并记录上一次注入的状态`() {
        val run = Run()

        val result =
            run.preempt(
                ZoomLaunchRequest(
                    componentPackage = "com.example.target",
                    callingPackage = "com.example.caller",
                    action = "com.example.AUTH",
                    hasResultTo = true,
                ),
            )

        assertFalse(result.eligible)
        assertEquals(
            "ZOOM_SKIP_RESULT_TO_cpcom.example.caller_tgcom.example.target_accom.example.AUTH_li-_tp0_ag1000",
            run.codes().single(),
        )
        assertFalse("deviceUnlocked" in run.host.calls)
    }

    @Test
    fun `桌面图标点击静默放行，不记录跳过原因`() {
        val run = Run()

        val result =
            run.preempt(
                ZoomLaunchRequest(
                    componentPackage = "com.example.app",
                    callingPackage = "com.android.launcher",
                    action = "android.intent.action.MAIN",
                    hasResultTo = true,
                ),
            )

        assertFalse(result.eligible)
        assertTrue(run.codes().isEmpty())
    }

    @Test
    fun `目标应用的中转页二次发起同一目标时按应用跳转抢占`() {
        val run = Run()
        run.memory.record(target = "mark.via", trampoline = true)
        val relay =
            ZoomLaunchRequest(
                componentPackage = "mark.via",
                callingPackage = "mark.via",
                action = "android.intent.action.VIEW",
                hasResultTo = true,
            )

        val result = run.preempt(relay)

        assertTrue(result.eligible)
        assertEquals("mark.via", result.target)
        assertEquals(listOf("ZOOM_DECISION_execute_oktrue_pi0_su0_cpmark.via_tgmark.via"), run.codes())
    }

    @Test
    fun `中转页的二次启动只在应用跳转开关开启且未被场景排除时抢占`() {
        val relay =
            ZoomLaunchRequest(
                componentPackage = "mark.via",
                callingPackage = "mark.via",
                action = "android.intent.action.VIEW",
                hasResultTo = true,
            )

        val switchOff = Run()
        switchOff.host.settings = activeSettings(interApp = false)
        switchOff.memory.record(target = "mark.via", trampoline = true)
        assertFalse(switchOff.preempt(relay).eligible)
        assertTrue(switchOff.codes().single().startsWith("ZOOM_DECISION_execute_okfalse"))

        val sceneExcluded = Run()
        sceneExcluded.host.settings =
            activeSettings().copy(zoomSceneExcluded = mapOf(ZoomScenario.InterApp to listOf("mark.via")))
        sceneExcluded.memory.record(target = "mark.via", trampoline = true)
        assertFalse(sceneExcluded.preempt(relay).eligible)

        // 上一次注入的不是经中转页启动的目标：仍按带 resultTo 的跨应用启动放行。
        val otherTarget = Run()
        otherTarget.memory.record(target = "com.example.other", trampoline = true)
        assertFalse(otherTarget.preempt(relay).eligible)
        assertTrue(otherTarget.codes().single().startsWith("ZOOM_SKIP_RESULT_TO_cp"))
    }

    @Test
    fun `复制链接：系统分发服务代发的启动按复制链接开关与场景排除抢占`() {
        val dispatched =
            ZoomLaunchRequest(
                componentPackage = "com.example.browser",
                callingPackage = "android.ext.services",
                realCallingUid = 10_345,
            )

        val allowed = Run()
        allowed.host.dispatchOwner = "com.coolapk"
        val result = allowed.preempt(dispatched)
        assertTrue(result.eligible)
        assertEquals("com.example.browser", result.target)

        val switchOff = Run()
        switchOff.host.dispatchOwner = "com.coolapk"
        switchOff.host.settings = activeSettings(clipboard = false)
        assertFalse(switchOff.preempt(dispatched).eligible)
        assertTrue(switchOff.codes().single().startsWith("ZOOM_DECISION_execute_okfalse"))

        val sceneExcluded = Run()
        sceneExcluded.host.dispatchOwner = "com.coolapk"
        sceneExcluded.host.settings =
            activeSettings().copy(zoomSceneExcluded = mapOf(ZoomScenario.Clipboard to listOf("com.example.browser")))
        assertFalse(sceneExcluded.preempt(dispatched).eligible)
    }

    @Test
    fun `锁屏或息屏时不接管，也不查询后续场景`() {
        val run = Run()
        run.host.unlocked = false
        run.host.dispatchOwner = "com.coolapk"

        val result = run.preempt(ZoomLaunchRequest(componentPackage = "com.example.browser"))

        assertFalse(result.eligible)
        assertTrue(run.codes().single().startsWith("ZOOM_DECISION_execute_okfalse"))
        assertFalse("pendingDispatchOwner" in run.host.calls)
        assertFalse("notificationScene" in run.host.calls)
    }

    @Test
    fun `控制中心先于通知点击判定，开关关闭时不落到通知分支`() {
        val tile =
            ZoomLaunchRequest(
                componentPackage = "com.example.app",
                controlCenterMarked = true,
                hasPendingIntent = true,
                callingUid = SYSTEM_UI_UID,
            )

        val tileOn = Run()
        tileOn.host.settings = activeSettings(controlCenter = true, notice = false)
        assertTrue(tileOn.preempt(tile).eligible)
        assertFalse("notificationScene" in tileOn.host.calls)

        val tileOff = Run()
        tileOff.host.settings = activeSettings(controlCenter = false, notice = true)
        tileOff.host.noticeSceneValue = ZoomLaunchNoticeScene.Notice
        assertFalse(tileOff.preempt(tile).eligible)
        assertFalse("notificationScene" in tileOff.host.calls)
    }

    @Test
    fun `通知点击按场景开关抢占，已有小窗参数或发起方不是系统界面时不代发`() {
        val click =
            ZoomLaunchRequest(
                componentPackage = "com.example.chat",
                hasPendingIntent = true,
                callingUid = SYSTEM_UI_UID,
            )

        val allowed = Run()
        allowed.host.noticeSceneValue = ZoomLaunchNoticeScene.Notice
        allowed.host.settings = activeSettings(controlCenter = false)
        assertTrue(allowed.preempt(click).eligible)
        assertEquals(listOf("ZOOM_DECISION_execute_oktrue_pi1_su1_cpnull_tgcom.example.chat"), allowed.codes())

        val alreadyZoom = Run()
        alreadyZoom.host.noticeSceneValue = ZoomLaunchNoticeScene.Notice
        alreadyZoom.host.optionsAlreadyZoom = true
        assertFalse(alreadyZoom.preempt(click).eligible)

        val headsUpOnly = Run()
        headsUpOnly.host.noticeSceneValue = ZoomLaunchNoticeScene.HeadsUp
        headsUpOnly.host.settings = activeSettings(notice = false, headsUp = true, controlCenter = false)
        assertTrue(headsUpOnly.preempt(click).eligible)

        val notFromSystemUi = Run()
        assertFalse(notFromSystemUi.preempt(click.copy(callingUid = 10_400)).eligible)
        assertFalse("notificationScene" in notFromSystemUi.host.calls)
    }

    @Test
    fun `系统界面发起的其余启动归入控制中心`() {
        val fromSystemUi = ZoomLaunchRequest(componentPackage = "com.example.app", callingUid = SYSTEM_UI_UID)

        val controlCenterOn = Run()
        assertTrue(controlCenterOn.preempt(fromSystemUi).eligible)

        val controlCenterOff = Run()
        controlCenterOff.host.settings = activeSettings(controlCenter = false)
        assertFalse(controlCenterOff.preempt(fromSystemUi).eligible)
    }

    @Test
    fun `阶段名进入日志码，用于区分两次回调`() {
        val run = Run()
        run.host.unlocked = false

        run.preempt(ZoomLaunchRequest(componentPackage = "com.example.app"), stage = "executeRequest")

        assertTrue(run.codes().single().startsWith("ZOOM_DECISION_executeRequest_okfalse_pi0_su0_cpnull_tgcom.example.app"))
    }

    private companion object {
        const val SYSTEM_UI_UID = 10_123
        const val LAUNCHER_UID = 10_012
        const val UPTIME = 1_000L

        fun activeSettings(
            interaction: Boolean = true,
            notice: Boolean = true,
            headsUp: Boolean = true,
            controlCenter: Boolean = true,
            interApp: Boolean = true,
            clipboard: Boolean = true,
        ): ModuleSettingsSnapshot =
            ModuleSettingsSnapshot(
                enabled = true,
                zoomInteractionEnabled = interaction,
                zoomLaunchNotice = notice,
                zoomLaunchHeadsUp = headsUp,
                zoomLaunchControlCenter = controlCenter,
                zoomLaunchInterApp = interApp,
                zoomLaunchClipboard = clipboard,
            )
    }
}

// ==== 来源：logic/ZoomLaunchRulesTest.kt ====
/** 纯判定规则：场景识别、名单与门禁、目标包名解析；不触碰 Android 类。 */
class ZoomLaunchRulesTest {
    private val systemUiUid = 10_123

    private fun settings(notice: Boolean = false, headsUp: Boolean = false): ModuleSettingsSnapshot =
        ModuleSettingsSnapshot(
            enabled = true,
            zoomInteractionEnabled = true,
            zoomLaunchNotice = notice,
            zoomLaunchHeadsUp = headsUp,
        )

    @Test
    fun `控制中心启动：专用标记或 action 含 quicksettings 与 QS_TILE 都算`() {
        assertTrue(ZoomLaunchRules.isControlCenterLaunch(ZoomLaunchRequest(controlCenterMarked = true)))
        assertTrue(
            ZoomLaunchRules.isControlCenterLaunch(ZoomLaunchRequest(action = "android.intent.action.quicksettings.TILE")),
        )
        assertTrue(
            ZoomLaunchRules.isControlCenterLaunch(ZoomLaunchRequest(action = "oplus.intent.action.qs_tile.longclick")),
        )
        assertFalse(ZoomLaunchRules.isControlCenterLaunch(ZoomLaunchRequest(action = "android.intent.action.VIEW")))
        assertFalse(ZoomLaunchRules.isControlCenterLaunch(ZoomLaunchRequest()))
    }

    @Test
    fun `来自系统界面：三个 uid 任一命中即算，uid 未知时一律不算`() {
        val base = ZoomLaunchRequest()
        assertTrue(ZoomLaunchRules.isFromSystemUi(base.copy(callingUid = systemUiUid), systemUiUid))
        assertTrue(ZoomLaunchRules.isFromSystemUi(base.copy(realCallingUid = systemUiUid), systemUiUid))
        assertTrue(ZoomLaunchRules.isFromSystemUi(base.copy(requestRealUid = systemUiUid), systemUiUid))
        assertFalse(ZoomLaunchRules.isFromSystemUi(base, systemUiUid))
        assertFalse(ZoomLaunchRules.isFromSystemUi(base.copy(callingUid = systemUiUid), 0))
    }

    @Test
    fun `发往分身：目标用户既不是主用户也不是当前用户`() {
        assertFalse(ZoomLaunchRules.isForOtherUser(launchUser = 0, currentUserId = 0))
        assertFalse(ZoomLaunchRules.isForOtherUser(launchUser = 998, currentUserId = 998))
        assertTrue(ZoomLaunchRules.isForOtherUser(launchUser = 998, currentUserId = 0))
    }

    @Test
    fun `代发用的用户：发往分身时沿用启动请求里的用户，其余取当前用户`() {
        assertEquals(999, ZoomLaunchRules.zoomLaunchUser(launchUser = 999, currentUserId = 0))
        assertEquals(998, ZoomLaunchRules.zoomLaunchUser(launchUser = 998, currentUserId = 10))
        // 主用户与当前用户的启动仍按当前用户代发。
        assertEquals(0, ZoomLaunchRules.zoomLaunchUser(launchUser = 0, currentUserId = 0))
        assertEquals(998, ZoomLaunchRules.zoomLaunchUser(launchUser = 998, currentUserId = 998))
    }

    @Test
    fun `分身实例钉住标记优先于请求用户，非法值退回请求用户与当前用户`() {
        // 系统界面经 PendingIntent 跨用户启动时，请求用户可能仍是发送用户，分身实例由 cachedUserId 指明。
        assertEquals(
            999,
            ZoomLaunchRules.zoomLaunchUser(
                ZoomLaunchRequest(launchUser = 0, cachedUserId = 999),
                currentUserId = 0,
            ),
        )
        assertEquals(
            999,
            ZoomLaunchRules.zoomLaunchUser(
                ZoomLaunchRequest(launchUser = 998, cachedUserId = 999),
                currentUserId = 0,
            ),
        )
        assertEquals(
            998,
            ZoomLaunchRules.zoomLaunchUser(
                ZoomLaunchRequest(launchUser = 998, cachedUserId = 0),
                currentUserId = 0,
            ),
        )
        assertEquals(
            10,
            ZoomLaunchRules.zoomLaunchUser(
                ZoomLaunchRequest(launchUser = 0, cachedUserId = -1),
                currentUserId = 10,
            ),
        )
        assertEquals(
            0,
            ZoomLaunchRules.zoomLaunchUser(
                ZoomLaunchRequest(launchUser = 0, cachedUserId = 30_000),
                currentUserId = 0,
            ),
        )
        assertTrue(
            ZoomLaunchRules.isForOtherUser(
                ZoomLaunchRequest(launchUser = 0, cachedUserId = 999),
                currentUserId = 0,
            ),
        )
        assertFalse(
            ZoomLaunchRules.isForOtherUser(
                ZoomLaunchRequest(launchUser = 0, cachedUserId = 0),
                currentUserId = 0,
            ),
        )
    }

    @Test
    fun `分身目标的隐式组件必须显式解析，主用户或已有组件不需要`() {
        assertTrue(ZoomLaunchRules.needsExplicitComponent(hasComponent = false, targetUser = 999, currentUserId = 0))
        assertFalse(ZoomLaunchRules.needsExplicitComponent(hasComponent = true, targetUser = 999, currentUserId = 0))
        assertFalse(ZoomLaunchRules.needsExplicitComponent(hasComponent = false, targetUser = 0, currentUserId = 0))
        assertTrue(ZoomLaunchRules.needsExplicitComponent(hasComponent = false, targetUser = 0, currentUserId = 999))
        assertFalse(ZoomLaunchRules.needsExplicitComponent(hasComponent = true, targetUser = 999, currentUserId = 999))
    }

    @Test
    fun `补参数目标解析只在缺显式组件与包名时求值隐式解析`() {
        var reads = 0
        val implicit: () -> String? = {
            reads++
            "com.implicit"
        }
        assertEquals(
            "com.explicit",
            ZoomLaunchRules.launchTarget(
                ZoomLaunchRequest(componentPackage = "com.explicit", intentPackage = "com.pkg"),
                implicit,
            ),
        )
        assertEquals(0, reads)
        assertEquals(
            "com.pkg",
            ZoomLaunchRules.launchTarget(ZoomLaunchRequest(intentPackage = "com.pkg"), implicit),
        )
        assertEquals(0, reads)
        assertEquals("com.implicit", ZoomLaunchRules.launchTarget(ZoomLaunchRequest(), implicit))
        assertEquals(1, reads)
        assertNull(ZoomLaunchRules.launchTarget(ZoomLaunchRequest()) { null })
    }

    @Test
    fun `抢占目标依次取显式组件、系统解析结果、Intent 包名`() {
        assertEquals(
            "com.a",
            ZoomLaunchRules.preemptTarget(
                ZoomLaunchRequest(componentPackage = "com.a", resolvedPackage = "com.b", intentPackage = "com.c"),
            ),
        )
        assertEquals(
            "com.b",
            ZoomLaunchRules.preemptTarget(ZoomLaunchRequest(resolvedPackage = "com.b", intentPackage = "com.c")),
        )
        assertEquals("com.c", ZoomLaunchRules.preemptTarget(ZoomLaunchRequest(intentPackage = "com.c")))
        assertNull(ZoomLaunchRules.preemptTarget(ZoomLaunchRequest()))
    }

    @Test
    fun `桌面图标点击需要 resultTo，桌面包名加 MAIN 或桌面 uid 命中才算`() {
        val icon =
            ZoomLaunchRequest(
                callingPackage = "com.android.launcher",
                action = "android.intent.action.MAIN",
                hasResultTo = true,
            )
        assertTrue(ZoomLaunchRules.isLauncherIconLaunch(icon, emptySet()))
        assertTrue(
            ZoomLaunchRules.isLauncherIconLaunch(icon.copy(callingPackage = "com.oplus.ohome"), emptySet()),
        )
        assertFalse(ZoomLaunchRules.isLauncherIconLaunch(icon.copy(hasResultTo = false), emptySet()))
        assertFalse(
            ZoomLaunchRules.isLauncherIconLaunch(icon.copy(action = "android.intent.action.VIEW"), emptySet()),
        )
        assertFalse(
            ZoomLaunchRules.isLauncherIconLaunch(icon.copy(callingPackage = "com.example.app"), emptySet()),
        )
    }

    @Test
    fun `图标点开的是中转页时按真实发起方的桌面 uid 识别`() {
        val relay =
            ZoomLaunchRequest(callingPackage = "com.example.app", realCallingUid = 10_012, hasResultTo = true)

        assertTrue(ZoomLaunchRules.isLauncherIconLaunch(relay, setOf(10_012)))
        assertTrue(
            ZoomLaunchRules.isLauncherIconLaunch(
                relay.copy(realCallingUid = 0, requestRealUid = 10_012),
                setOf(10_012),
            ),
        )
        assertFalse(ZoomLaunchRules.isLauncherIconLaunch(relay, emptySet()))
    }

    @Test
    fun `通知点击的处置步骤只有写入小窗启动参数按通知所属用户区分`() {
        // 主应用：通知横幅点击移除通知横幅，通知中心点击收起通知中心，两种场景都写入小窗启动参数。
        val primaryHeadsUp = ZoomLaunchRules.noticeSteps(headsUp = true, notificationUser = 0)
        assertEquals(
            ZoomLaunchNoticeSteps(removeHeadsUp = true, writeZoomParams = true, collapseShade = false),
            primaryHeadsUp,
        )
        val primaryNotice = ZoomLaunchRules.noticeSteps(headsUp = false, notificationUser = 0)
        assertEquals(
            ZoomLaunchNoticeSteps(removeHeadsUp = false, writeZoomParams = true, collapseShade = true),
            primaryNotice,
        )

        // 分身应用：同样移除通知横幅、收起通知中心，只是不写入小窗启动参数。
        for (cloneUser in listOf(998, 999)) {
            assertEquals(
                primaryHeadsUp.copy(writeZoomParams = false),
                ZoomLaunchRules.noticeSteps(headsUp = true, notificationUser = cloneUser),
            )
            assertEquals(
                primaryNotice.copy(writeZoomParams = false),
                ZoomLaunchRules.noticeSteps(headsUp = false, notificationUser = cloneUser),
            )
        }
    }

    @Test
    fun `通知横幅只认通知横幅开关与其场景排除列表`() {
        val headsUpOnly = settings(headsUp = true)

        assertTrue(ZoomLaunchRules.notificationAllowed(headsUpOnly, "com.example.chat", ZoomLaunchNoticeScene.HeadsUp))
        // 只开通知横幅时，通知中心点击不接管。
        assertFalse(ZoomLaunchRules.notificationAllowed(headsUpOnly, "com.example.chat", ZoomLaunchNoticeScene.Notice))

        val excluded =
            headsUpOnly.copy(zoomSceneExcluded = mapOf(ZoomScenario.HeadsUp to listOf("com.example.chat")))
        assertFalse(ZoomLaunchRules.notificationAllowed(excluded, "com.example.chat", ZoomLaunchNoticeScene.HeadsUp))
        // 通知中心的排除列表不连坐通知横幅。
        val noticeExcluded =
            headsUpOnly.copy(zoomSceneExcluded = mapOf(ZoomScenario.Notice to listOf("com.example.chat")))
        assertTrue(
            ZoomLaunchRules.notificationAllowed(noticeExcluded, "com.example.chat", ZoomLaunchNoticeScene.HeadsUp),
        )
    }

    @Test
    fun `通知中心只认通知中心开关与其场景排除列表`() {
        val noticeOnly = settings(notice = true)

        assertTrue(ZoomLaunchRules.notificationAllowed(noticeOnly, "com.example.chat", ZoomLaunchNoticeScene.Notice))
        // 只开通知中心时，通知横幅点击不接管。
        assertFalse(ZoomLaunchRules.notificationAllowed(noticeOnly, "com.example.chat", ZoomLaunchNoticeScene.HeadsUp))

        val excluded = noticeOnly.copy(zoomSceneExcluded = mapOf(ZoomScenario.Notice to listOf("com.example.chat")))
        assertFalse(ZoomLaunchRules.notificationAllowed(excluded, "com.example.chat", ZoomLaunchNoticeScene.Notice))
        assertTrue(ZoomLaunchRules.notificationAllowed(excluded, "com.example.mail", ZoomLaunchNoticeScene.Notice))
        // 通知横幅的排除列表不连坐通知中心。
        val headsUpExcluded =
            noticeOnly.copy(zoomSceneExcluded = mapOf(ZoomScenario.HeadsUp to listOf("com.example.chat")))
        assertTrue(
            ZoomLaunchRules.notificationAllowed(headsUpExcluded, "com.example.chat", ZoomLaunchNoticeScene.Notice),
        )
    }

    @Test
    fun `取不到场景时任一开关开启且未被其自身排除列表命中即接管`() {
        val bothOn =
            settings(notice = true, headsUp = true).copy(
                zoomSceneExcluded =
                    mapOf(
                        ZoomScenario.Notice to listOf("com.example.chat", "com.example.both"),
                        ZoomScenario.HeadsUp to listOf("com.example.mail", "com.example.both"),
                    ),
            )
        val unknown = ZoomLaunchNoticeScene.Unknown

        assertTrue(ZoomLaunchRules.notificationAllowed(bothOn, "com.example.chat", unknown))
        assertTrue(ZoomLaunchRules.notificationAllowed(bothOn, "com.example.mail", unknown))
        assertTrue(ZoomLaunchRules.notificationAllowed(bothOn, "com.example.other", unknown))
        assertFalse(ZoomLaunchRules.notificationAllowed(bothOn, "com.example.both", unknown))

        val bothOff = settings()
        assertFalse(ZoomLaunchRules.notificationAllowed(bothOff, "com.example.other", unknown))
    }

    @Test
    fun `气泡通知点开的时间窗：时间戳非正、时间倒退或超时都按过期`() {
        val window = ZoomLaunchRules.BUBBLE_OPEN_WINDOW_MS

        assertFalse(ZoomLaunchRules.isBubbleOpenPending(openAt = 0L, elapsedRealtime = 1_000L))
        assertFalse(ZoomLaunchRules.isBubbleOpenPending(openAt = -5L, elapsedRealtime = 1_000L))
        assertTrue(ZoomLaunchRules.isBubbleOpenPending(openAt = 1_000L, elapsedRealtime = 1_000L))
        assertTrue(ZoomLaunchRules.isBubbleOpenPending(openAt = 1_000L, elapsedRealtime = 1_000L + window))
        assertFalse(ZoomLaunchRules.isBubbleOpenPending(openAt = 1_000L, elapsedRealtime = 999L))
        assertFalse(ZoomLaunchRules.isBubbleOpenPending(openAt = 1_000L, elapsedRealtime = 1_001L + window))
    }
}
