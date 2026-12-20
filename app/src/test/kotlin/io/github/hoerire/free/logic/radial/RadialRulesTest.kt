package io.github.hoerire.free.logic.radial

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.config.PredictiveBackMode
import io.github.hoerire.free.gesture.CornerGestureConfig
import io.github.hoerire.free.gesture.CornerGestureEngine
import io.github.hoerire.free.gesture.CornerSide
import io.github.hoerire.free.gesture.GestureAction
import io.github.hoerire.free.gesture.GesturePhase
import io.github.hoerire.free.gesture.RadialGeometry
import io.github.hoerire.free.logic.radial.CloseDecision
import io.github.hoerire.free.logic.radial.ClosePolicy
import io.github.hoerire.free.logic.radial.DesktopSwipePanelPolicy
import io.github.hoerire.free.logic.radial.DesktopSwipePanelTracker
import io.github.hoerire.free.logic.radial.FanLaunchAction
import io.github.hoerire.free.logic.radial.FanLaunchPolicy
import io.github.hoerire.free.logic.radial.FREEFORM_SENDER_UID_UNRESOLVED
import io.github.hoerire.free.logic.radial.FreeformCancelWatch
import io.github.hoerire.free.logic.radial.FreeformDemotionPolicy
import io.github.hoerire.free.logic.radial.FreeformEngineFeed
import io.github.hoerire.free.logic.radial.FreeformEntryPolicy
import io.github.hoerire.free.logic.radial.FreeformFormReject
import io.github.hoerire.free.logic.radial.FreeformFormSwitchPolicy
import io.github.hoerire.free.logic.radial.FreeformFormTarget
import io.github.hoerire.free.logic.radial.FreeformGestureEnginePolicy
import io.github.hoerire.free.logic.radial.FreeformGestureEventPolicy
import io.github.hoerire.free.logic.radial.FreeformGestureSessionState
import io.github.hoerire.free.logic.radial.FreeformOrdinaryWindow
import io.github.hoerire.free.logic.radial.FreeformOverlayGeometry
import io.github.hoerire.free.logic.radial.FreeformPanelBlock
import io.github.hoerire.free.logic.radial.FreeformPanelGate
import io.github.hoerire.free.logic.radial.FreeformPilferDecision
import io.github.hoerire.free.logic.radial.FreeformPilferGate
import io.github.hoerire.free.logic.radial.FreeformPilferTracker
import io.github.hoerire.free.logic.radial.FreeformPilferVerdict
import io.github.hoerire.free.logic.radial.FreeformPointerAction
import io.github.hoerire.free.logic.radial.FreeformPointerSample
import io.github.hoerire.free.logic.radial.FreeformSenderGate
import io.github.hoerire.free.logic.radial.FreeformSettingsPlanPolicy
import io.github.hoerire.free.logic.radial.FreeformTaskForm
import io.github.hoerire.free.logic.radial.FreeformTaskFormPolicy
import io.github.hoerire.free.logic.radial.FreeformZoomState
import io.github.hoerire.free.logic.radial.FreeformZoomState.FULLSCREEN
import io.github.hoerire.free.logic.radial.FreeformZoomState.MINI
import io.github.hoerire.free.logic.radial.FreeformZoomState.ORDINARY
import io.github.hoerire.free.logic.radial.FreeformZoomState.READY
import io.github.hoerire.free.logic.radial.PinnedAppsDragOrder
import io.github.hoerire.free.logic.radial.PinnedAppsGroup
import io.github.hoerire.free.logic.radial.PinnedAppsListRules
import io.github.hoerire.free.logic.radial.PredictiveBackAngle
import io.github.hoerire.free.logic.radial.PredictiveBackDesktopTracker
import io.github.hoerire.free.logic.radial.PredictiveBackSwipeTracker
import io.github.hoerire.free.logic.radial.RadialBackdropCurve
import io.github.hoerire.free.logic.radial.RadialEntryTiming
import io.github.hoerire.free.logic.radial.RadialExitFallbackTracker
import io.github.hoerire.free.logic.radial.RadialExitMode
import io.github.hoerire.free.logic.radial.RadialExitPolicy
import io.github.hoerire.free.logic.radial.RadialHitRules
import io.github.hoerire.free.logic.radial.RadialInwardCancelTracker
import io.github.hoerire.free.logic.radial.RadialItemPlacement
import io.github.hoerire.free.logic.radial.RadialItemPose
import io.github.hoerire.free.logic.radial.RadialMeteorTail
import io.github.hoerire.free.logic.radial.RadialMorePlateScale
import io.github.hoerire.free.logic.radial.RadialReleaseTarget
import io.github.hoerire.free.logic.radial.RadialSelectionTracker
import io.github.hoerire.free.logic.radial.RadialShimmerFrame
import io.github.hoerire.free.logic.radial.RadialShimmerGeometry
import io.github.hoerire.free.logic.radial.RadialSlots
import io.github.hoerire.free.logic.radial.RadialTouchRegionAction
import io.github.hoerire.free.logic.radial.WindowForm

// ==== 来源：logic/DesktopSwipePanelTest.kt ====
class DesktopSwipePanelTest {
    private val density = 3f
    private val upPx = DesktopSwipePanelTracker.UP_DP * density
    private val downPx = DesktopSwipePanelTracker.DOWN_DP * density

    private fun trackerAt(y: Float = 1000f, now: Long = 0L): DesktopSwipePanelTracker =
        DesktopSwipePanelTracker().apply { begin(y, now) }

    private fun startBlocked(
        switchActive: Boolean = true,
        overlayPresent: Boolean = false,
        environmentBlockReason: String? = null,
        foregroundInLauncher: Boolean = true,
        fromTouchscreen: Boolean = true,
        singleFinger: Boolean = true,
        inCornerZone: Boolean = false,
    ): String? =
        DesktopSwipePanelPolicy.startBlockReason(
            switchActive = switchActive,
            overlayPresent = overlayPresent,
            environmentBlockReason = environmentBlockReason,
            foregroundInLauncher = foregroundInLauncher,
            fromTouchscreen = fromTouchscreen,
            singleFinger = singleFinger,
            inCornerZone = inCornerZone,
        )

    @Test
    fun `旧版判定参数保持 24dp 两段与 700ms 时限`() {
        assertEquals(24f, DesktopSwipePanelTracker.UP_DP)
        assertEquals(24f, DesktopSwipePanelTracker.DOWN_DP)
        assertEquals(700L, DesktopSwipePanelTracker.FAST_MS)
    }

    @Test
    fun `上滑再折返下滑当帧命中且后续移动与抬手不重复触发`() {
        val tracker = trackerAt()
        assertTrue(tracker.isTracking)
        // 上滑恰好达到 24dp：先进入等待折返，不触发。
        assertFalse(tracker.move(1000f - upPx, 100L, density))
        assertTrue(tracker.isTracking)
        assertFalse(tracker.isTriggered)
        // 从最高点折返下滑恰好 24dp：本帧命中。
        assertTrue(tracker.move(1000f, 200L, density))
        assertTrue(tracker.isTriggered)
        assertFalse(tracker.isTracking)
        // 命中后的后续移动不重复返回 true，状态保持已命中。
        assertFalse(tracker.move(1100f, 250L, density))
        assertFalse(tracker.move(800f, 260L, density))
        assertTrue(tracker.isTriggered)
        // 抬手只清理并返回「本流命中过」，不再给出第二个待执行动作。
        assertTrue(tracker.end())
        assertFalse(tracker.isTriggered)
        assertFalse(tracker.isTracking)
        assertFalse(tracker.move(1200f, 300L, density))
    }

    @Test
    fun `未先上滑或任一段行程不足不触发`() {
        // 只下滑：不算上滑再折返。
        val downwardOnly = trackerAt()
        assertFalse(downwardOnly.move(1100f, 50L, density))
        assertFalse(downwardOnly.move(1200f, 100L, density))
        assertFalse(downwardOnly.isTriggered)
        assertFalse(downwardOnly.end())

        // 上滑不足 24dp：即使下滑再多也不触发。
        val shortUp = trackerAt()
        assertFalse(shortUp.move(1000f - upPx + 1f, 50L, density))
        assertFalse(shortUp.move(1100f, 100L, density))
        assertFalse(shortUp.isTriggered)
        assertFalse(shortUp.end())

        // 上滑够、折返不足 24dp：保持在跟踪中，抬手不消费。
        val shortDown = trackerAt()
        assertFalse(shortDown.move(1000f - upPx, 50L, density))
        assertFalse(shortDown.move(1000f - upPx + downPx - 1f, 100L, density))
        assertTrue(shortDown.isTracking)
        assertFalse(shortDown.isTriggered)
        assertFalse(shortDown.end())
    }

    @Test
    fun `整段超过 700ms 放弃且边界值仍有效`() {
        val slow = trackerAt(now = 0L)
        assertFalse(slow.move(1000f - upPx, 100L, density))
        // 700ms 整段截止，超过则清零，后续折返不再触发。
        assertFalse(slow.move(1000f, 701L, density))
        assertFalse(slow.isTracking)
        assertFalse(slow.move(1000f, 710L, density))
        assertFalse(slow.isTriggered)
        assertFalse(slow.end())

        // 上滑阶段就超时：直接放弃。
        val slowUp = trackerAt(now = 0L)
        assertFalse(slowUp.move(1000f - upPx, 701L, density))
        assertFalse(slowUp.isTracking)
        assertFalse(slowUp.move(1000f, 710L, density))

        // 恰好 700ms 完成：仍算有效（旧判据是 > 700ms 才放弃）。
        val boundary = trackerAt(now = 0L)
        assertFalse(boundary.move(1000f - upPx, 100L, density))
        assertTrue(boundary.move(1000f, 700L, density))
        assertTrue(boundary.isTriggered)
    }

    @Test
    fun `最高点随继续上滑下移并据此计算折返距离`() {
        val tracker = trackerAt()
        assertFalse(tracker.move(950f, 50L, density)) // 上滑不足，最高点 950
        assertFalse(tracker.move(900f, 100L, density)) // 上滑达标，最高点 900
        assertFalse(tracker.move(880f, 150L, density)) // 继续上滑，最高点变为 880
        assertFalse(tracker.move(880f + downPx - 1f, 200L, density)) // 尚未够 24dp
        assertTrue(tracker.isTracking)
        assertTrue(tracker.move(880f + downPx, 250L, density)) // 从最高点 880 折返 24dp
        assertTrue(tracker.isTriggered)
    }

    @Test
    fun `取消与多指取消后不补触发`() {
        val tracker = trackerAt()
        assertFalse(tracker.move(1000f - upPx, 100L, density))
        tracker.cancel()
        assertFalse(tracker.isTracking)
        assertFalse(tracker.isTriggered)
        assertFalse(tracker.move(1000f, 200L, density))
        assertFalse(tracker.isTriggered)
        assertFalse(tracker.end())
    }

    @Test
    fun `起手门禁按优先级放行与拒绝`() {
        assertNull(startBlocked())
        assertEquals("SWITCH_OFF", startBlocked(switchActive = false, overlayPresent = true))
        assertEquals("OVERLAY_PRESENT", startBlocked(overlayPresent = true, environmentBlockReason = "KEYGUARD"))
        assertEquals("ENV_KEYGUARD", startBlocked(environmentBlockReason = "KEYGUARD", foregroundInLauncher = false))
        assertEquals("ENV_KEYBOARD_SHOWN", startBlocked(environmentBlockReason = "KEYBOARD_SHOWN"))
        assertEquals("NOT_LAUNCHER", startBlocked(foregroundInLauncher = false, fromTouchscreen = false))
        assertEquals("NOT_TOUCHSCREEN", startBlocked(fromTouchscreen = false, singleFinger = false))
        assertEquals("NOT_SINGLE_FINGER", startBlocked(singleFinger = false, inCornerZone = true))
        assertEquals("CORNER_ZONE", startBlocked(inCornerZone = true))
    }

    @Test
    fun `非有限密度回退为 1 仍按 dp 判定`() {
        val tracker = trackerAt()
        assertFalse(tracker.move(1000f - DesktopSwipePanelTracker.UP_DP, 100L, 0f))
        assertTrue(tracker.move(1000f, 200L, 0f))
    }
}

// ==== 来源：logic/FreeformCancelWatchTest.kt ====
class FreeformCancelWatchTest {
    @Test
    fun aSecondWatchIsNotScheduledWhileOneIsPending() {
        val watch = FreeformCancelWatch()
        val first = watch.request()
        assertNotNull(first)
        // 观察窗在等待时不重复投递。
        assertNull(watch.request())
    }

    @Test
    fun watchElapsesWithoutActivityAndFreesTheSlot() {
        val watch = FreeformCancelWatch()
        val token = watch.request() ?: error("观察窗没有启动")
        assertTrue(watch.isElapsed(token))
        // 到期后等待位空出，下一次取消可以再启动观察窗。
        assertEquals(token + 1, watch.request())
    }

    @Test
    fun activityInvalidatesThePendingWatch() {
        val watch = FreeformCancelWatch()
        val token = watch.request() ?: error("观察窗没有启动")
        // 有移动或抬手到达：这条流仍在投递事件，到期的观察窗不再有效。
        watch.onActivity()
        assertFalse(watch.isElapsed(token))
    }

    @Test
    fun activityAllowsANewWatchWithANewToken() {
        val watch = FreeformCancelWatch()
        val first = watch.request() ?: error("观察窗没有启动")
        watch.onActivity()
        val second = watch.request()
        assertNotEquals(first, second)
        // 旧观察窗的到期通知不影响新观察窗。
        assertFalse(watch.isElapsed(first))
        assertTrue(watch.isElapsed(second ?: error("观察窗没有启动")))
    }

    @Test
    fun activityWithoutAPendingWatchStillInvalidatesEarlierTokens() {
        val watch = FreeformCancelWatch()
        watch.onActivity()
        val token = watch.request()
        assertFalse(watch.isElapsed(token!! - 1))
        assertTrue(watch.isElapsed(token))
    }
}

// ==== 来源：logic/FreeformDemotionPolicyTest.kt ====
class FreeformDemotionPolicyTest {
    @Test
    fun quotaIsFullOnlyWhenInteractionIsOnAndCountReachesTheLimit() {
        assertFalse(FreeformDemotionPolicy.isQuotaFull(zoomInteractionActive = false, 3, 3))
        assertFalse(FreeformDemotionPolicy.isQuotaFull(zoomInteractionActive = true, 2, 3))
        assertTrue(FreeformDemotionPolicy.isQuotaFull(zoomInteractionActive = true, 3, 3))
        assertTrue(FreeformDemotionPolicy.isQuotaFull(zoomInteractionActive = true, 4, 3))
    }

    private fun window(taskId: Int, packageName: String, userId: Int) =
        FreeformOrdinaryWindow({ taskId }, { packageName }, { userId })

    private val windows =
        listOf(
            window(31, "com.example", 0),
            window(12, "com.example", 999),
            window(45, "com.other", 0),
        )

    @Test
    fun oldestWindowIsDemotedWhenNothingIsExcluded() {
        assertEquals(1, FreeformDemotionPolicy.demotionTargetIndex(windows, null, -1))
    }

    @Test
    fun excludedInstanceIsKeptAndTheNextOldestIsDemoted() {
        assertEquals(0, FreeformDemotionPolicy.demotionTargetIndex(windows, "com.example", 999))
    }

    @Test
    fun samePackageOfAnotherUserIsStillADemotionCandidate() {
        // 主应用与分身共用包名：只排除同一用户的实例。
        assertEquals(1, FreeformDemotionPolicy.demotionTargetIndex(windows, "com.example", 0))
    }

    @Test
    fun noCandidateMeansNoDemotion() {
        assertNull(FreeformDemotionPolicy.demotionTargetIndex(emptyList(), null, -1))
        val onlyMine = listOf(window(5, "com.example", 0))
        assertNull(FreeformDemotionPolicy.demotionTargetIndex(onlyMine, "com.example", 0))
        // 包名为空的排除条件不排除任何窗口。
        assertEquals(0, FreeformDemotionPolicy.demotionTargetIndex(onlyMine, "", 0))
    }

    @Test
    fun packageNameAndUserAreNotReadWhenNothingIsExcluded() {
        val reads = mutableListOf<String>()
        fun candidate(taskId: Int) =
            FreeformOrdinaryWindow(
                { reads.add("id$taskId"); taskId },
                { reads.add("pkg"); "com.example" },
                { reads.add("user"); 0 },
            )
        val candidates = listOf(candidate(31), candidate(12))
        assertEquals(1, FreeformDemotionPolicy.demotionTargetIndex(candidates, null, -1))
        assertEquals(1, FreeformDemotionPolicy.demotionTargetIndex(candidates, "", 0))
        // 没有要排除的实例：只读取任务编号，第二轮判定直接复用。
        assertEquals(listOf("id31", "id12"), reads.toList())
    }

    @Test
    fun userIsReadOnlyWhenThePackageMatchesTheExcludedInstance() {
        val reads = mutableListOf<String>()
        val candidates =
            listOf(
                FreeformOrdinaryWindow({ reads.add("id1"); 1 }, { reads.add("pkgOther"); "com.other" }, { reads.add("userOther"); 0 }),
                FreeformOrdinaryWindow({ reads.add("id2"); 2 }, { reads.add("pkgMine"); "com.example" }, { reads.add("userMine"); 0 }),
                FreeformOrdinaryWindow({ reads.add("id3"); 3 }, { reads.add("pkgClone"); "com.example" }, { reads.add("userClone"); 999 }),
            )
        // 气泡属于主应用实例：同包名的分身窗口仍是候选，主应用自己的窗口被排除且不读任务编号。
        assertEquals(0, FreeformDemotionPolicy.demotionTargetIndex(candidates, "com.example", 0))
        assertEquals(
            listOf("pkgOther", "pkgMine", "userMine", "pkgClone", "userClone", "id1", "id3"),
            reads,
        )
    }

    @Test
    fun excludedWindowKeepsItsTaskIdUnread() {
        var idReads = 0
        val onlyMine = listOf(FreeformOrdinaryWindow({ idReads++; 5 }, { "com.example" }, { 0 }))
        assertNull(FreeformDemotionPolicy.demotionTargetIndex(onlyMine, "com.example", 0))
        assertEquals(0, idReads)
    }
}

// ==== 来源：logic/FreeformEntryPolicyTest.kt ====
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

// ==== 来源：logic/FreeformFormSwitchPolicyTest.kt ====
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
    ) =
        FreeformFormSwitchPolicy.target(
            focusedPackage = pkg,
            launcherPackages = launchers,
            focusedUserId = { 7 },
            focusedFullscreenTask = { fullscreen },
            focusedFlexibleScenario = { flexible },
            focusedZoomState = { zoomState },
        )

    @Test
    fun rejectedPackageReadsNothingBeyondThePackageName() {
        val reads = mutableListOf<String>()
        fun rejected(pkg: String?) =
            FreeformFormSwitchPolicy.target(
                focusedPackage = pkg,
                launcherPackages = launchers,
                focusedUserId = { reads.add("user"); 7 },
                focusedFullscreenTask = { reads.add("fullscreen"); true },
                focusedFlexibleScenario = { reads.add("flex"); true },
                focusedZoomState = { reads.add("zoom"); 1 },
            )
        // 包名为空或属于桌面：读完包名即被拒绝，用户、焦点任务、浮动场景与 zoom 状态都不读取。
        rejected(null)
        rejected("com.android.launcher")
        assertEquals(emptyList<String>(), reads)
    }

    @Test
    fun fullscreenTaskReadsTheUserOnceAndSkipsTheLaterChecks() {
        var userReads = 0
        var flexibleReads = 0
        var zoomReads = 0
        val target =
            FreeformFormSwitchPolicy.target(
                focusedPackage = "com.example.app",
                launcherPackages = launchers,
                focusedUserId = { userReads++; 7 },
                focusedFullscreenTask = { true },
                focusedFlexibleScenario = { flexibleReads++; true },
                focusedZoomState = { zoomReads++; 1 },
            )
        assertEquals(FreeformFormTarget.ToZoom("com.example.app", 7), target)
        assertEquals(1, userReads)
        assertEquals(0, flexibleReads)
        assertEquals(0, zoomReads)
    }

    @Test
    fun targetChecksFullscreenTaskBeforeFlexibleScenario() {
        val reads = mutableListOf<String>()
        val target =
            FreeformFormSwitchPolicy.target(
                focusedPackage = "com.example.app",
                launcherPackages = launchers,
                focusedUserId = { 7 },
                focusedFullscreenTask = { reads.add("fullscreen"); false },
                focusedFlexibleScenario = { reads.add("flex"); false },
                focusedZoomState = { reads.add("zoom"); 3 },
            )
        assertEquals(FreeformFormTarget.Unsupported("com.example.app", 3), target)
        assertEquals(listOf("fullscreen", "flex", "zoom"), reads.toList())
    }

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

// ==== 来源：logic/FreeformGestureSessionTest.kt ====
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

// ==== 来源：logic/FreeformOverlayGeometryTest.kt ====
class FreeformOverlayGeometryTest {
    @Test
    fun systemNavigationBarHeightGetsAMarginOnTop() {
        // 余量单独取整后再相加：50 + (4 × 3.5 → 14)。
        assertEquals(64, FreeformOverlayGeometry.bottomGestureInsetPx(50, 3.5f))
        // 余量先截断：50 + (4 × 2.3 → 9)，不是 54 × 2.3。
        assertEquals(59, FreeformOverlayGeometry.bottomGestureInsetPx(50, 2.3f))
    }

    @Test
    fun missingSystemHeightFallsBackToFixedDp() {
        assertEquals(120, FreeformOverlayGeometry.bottomGestureInsetPx(0, 3f))
    }

    private val height = 2400f
    private val inset = 100f
    private val fraction = 0.5f

    @Test
    fun touchesInsideTheMenuRegionAreLeftToTheTouchWindow() {
        // 菜单区域：高度下限 2400 - 100 - 1200 = 1100，上限 2300。
        assertTrue(FreeformOverlayGeometry.inMenuRegion(1100f, height, inset, fraction))
        assertTrue(FreeformOverlayGeometry.inMenuRegion(2299f, height, inset, fraction))
    }

    @Test
    fun touchesAboveTheMenuAndInTheGestureStripCloseTheMenu() {
        assertFalse(FreeformOverlayGeometry.inMenuRegion(1099f, height, inset, fraction))
        // 底部手势区：从底部上滑是离开当前界面，挂起的菜单必须随之收起。
        assertFalse(FreeformOverlayGeometry.inMenuRegion(2300f, height, inset, fraction))
    }
}

// ==== 来源：logic/FreeformPanelGateTest.kt ====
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

// ==== 来源：logic/FreeformPilferGateTest.kt ====
class FreeformPilferGateTest {
    private val width = 1000f

    @Test
    fun tinyMovementIsHeldForThisFrame() {
        assertEquals(
            FreeformPilferVerdict.HoldForMove,
            FreeformPilferGate.evaluate(20f, 2700f, 23f, 2697f, width),
        )
    }

    @Test
    fun steepUpwardSwipeIsLeftToTheSystem() {
        // inward 10、upward 40：超过 3 倍，属于回桌面或迷你窗的上滑。
        assertEquals(
            FreeformPilferVerdict.YieldVertical,
            FreeformPilferGate.evaluate(20f, 2700f, 30f, 2660f, width),
        )
    }

    @Test
    fun pureHorizontalDragIsLeftToTheApp() {
        // inward 40、upward 0：进度条与横向列表的拖动。
        assertEquals(
            FreeformPilferVerdict.YieldHorizontal,
            FreeformPilferGate.evaluate(20f, 2700f, 60f, 2700f, width),
        )
        // 低于菜单引擎的最小斜向比例同样不抢。
        assertEquals(
            FreeformPilferVerdict.YieldHorizontal,
            FreeformPilferGate.evaluate(20f, 2700f, 60f, 2691f, width),
        )
    }

    @Test
    fun diagonalInwardPushTakesTheStreamOnTheLeftSide() {
        val verdict = FreeformPilferGate.evaluate(20f, 2700f, 40f, 2690f, width)
        assertTrue(verdict is FreeformPilferVerdict.Take)
        verdict as FreeformPilferVerdict.Take
        assertTrue(verdict.leftSide)
        assertEquals(22.36f, verdict.movedPx, 0.01f)
    }

    @Test
    fun inwardDirectionIsReversedOnTheRightSide() {
        // 右下角起手：向左移动才是向内。
        assertTrue(FreeformPilferGate.evaluate(980f, 2700f, 960f, 2690f, width) is FreeformPilferVerdict.Take)
        assertFalse(FreeformPilferGate.evaluate(980f, 2700f, 1000f, 2690f, width) is FreeformPilferVerdict.Take)
    }

    @Test
    fun ratioMatchesTheGestureEngine() {
        assertEquals(CornerGestureEngine.VERTICAL_UPWARD_RATIO, FreeformPilferGate.VERTICAL_ABORT_RATIO)
    }
}

// ==== 来源：logic/FreeformPilferTrackerTest.kt ====
class FreeformPilferTrackerTest {
    private val config =
        CornerGestureConfig(
            displayWidth = 1000f,
            displayHeight = 2800f,
            triggerRadius = 100f,
            inwardThreshold = 14f,
            upwardThreshold = 4f,
            reverseTolerance = 8f,
            leftEnabled = true,
            rightEnabled = true,
        )

    private fun sample(x: Float, y: Float) = FreeformPointerSample(0, 1, x, y)

    @Test
    fun moveWithoutABeginningHoldsWithoutReadingThePosition() {
        val tracker = FreeformPilferTracker()
        assertEquals(FreeformPilferDecision.Hold, tracker.move { error("没有进行中的判定，不应读取位置") })

        tracker.begin(0, 20f, 2750f, config)
        tracker.reset()
        assertEquals(FreeformPilferDecision.Hold, tracker.move { error("判定作废后不应读取位置") })
    }

    @Test
    fun diagonalInwardPushTakesTheStreamWithTheOriginalTouchPoint() {
        val tracker = FreeformPilferTracker()
        tracker.begin(0, 20f, 2750f, config)
        var reads = 0
        val decision = tracker.move { reads++; sample(40f, 2740f) }
        // 结论带回原始落点：重发的按下到达时用它直接激活菜单。
        decision as FreeformPilferDecision.TakeAtFirstMove
        assertTrue(decision.leftSide)
        assertEquals(22.36f, decision.movedPx, 0.01f)
        assertEquals(20f, decision.originX, 0f)
        assertEquals(2750f, decision.originY, 0f)
        assertEquals(1, reads)
    }

    @Test
    fun rightCornerReversesTheInwardDirection() {
        val tracker = FreeformPilferTracker()
        tracker.begin(0, 980f, 2750f, config)
        val outward = tracker.move { sample(1000f, 2740f) }
        assertEquals(FreeformPilferDecision.Hold, outward)
        val inward = tracker.move { sample(960f, 2740f) } as FreeformPilferDecision.TakeAtFirstMove
        assertFalse(inward.leftSide)
        assertEquals(980f, inward.originX, 0f)
    }

    @Test
    fun insufficientMovementIsHeldAndJudgedAgainOnTheNextFrame() {
        val tracker = FreeformPilferTracker()
        tracker.begin(0, 20f, 2750f, config)
        // 位移过小、偏上、过于水平都只让这一帧，不弃权整条手势。
        assertEquals(FreeformPilferDecision.Hold, tracker.move { sample(23f, 2747f) })
        assertEquals(FreeformPilferDecision.Hold, tracker.move { sample(30f, 2710f) })
        assertEquals(FreeformPilferDecision.Hold, tracker.move { sample(60f, 2750f) })
        assertTrue(tracker.move { sample(40f, 2740f) } is FreeformPilferDecision.TakeAtFirstMove)
    }

    @Test
    fun pressOutsideTheCornerFallsBackToTheEngineJudgement() {
        val tracker = FreeformPilferTracker()
        tracker.begin(0, 500f, 1400f, config)
        // 判定实例没有跟踪角区内的按下：位置照常读取，结论始终是不抢流。
        assertEquals(FreeformPilferDecision.Hold, tracker.move { sample(560f, 1340f) })
        assertEquals(FreeformPilferDecision.Hold, tracker.move { sample(660f, 1240f) })
    }

    @Test
    fun aNewPressReplacesThePreviousJudgement() {
        val tracker = FreeformPilferTracker()
        tracker.begin(0, 500f, 1400f, config)
        assertEquals(FreeformPilferDecision.Hold, tracker.move { sample(560f, 1340f) })

        tracker.begin(0, 20f, 2750f, config)
        val decision = tracker.move { sample(40f, 2740f) } as FreeformPilferDecision.TakeAtFirstMove
        assertEquals(20f, decision.originX, 0f)
        assertEquals(2750f, decision.originY, 0f)
    }
}

// ==== 来源：logic/FreeformSenderGateTest.kt ====
class FreeformSenderGateTest {
    private val systemUid = 1000
    private val moduleUid = 10500

    @Test
    fun negativeUidIsNeverTrusted() {
        assertFalse(FreeformSenderGate.isTrusted(-1, systemUid, { moduleUid }, FREEFORM_SENDER_UID_UNRESOLVED)!!)
    }

    @Test
    fun systemAndModuleAreAlwaysTrusted() {
        assertTrue(FreeformSenderGate.isTrusted(systemUid, systemUid, { moduleUid }, -1)!!)
        assertTrue(FreeformSenderGate.isTrusted(moduleUid, systemUid, { moduleUid }, -1)!!)
    }

    @Test
    fun unresolvedTargetAsksTheCallerToResolve() {
        assertNull(FreeformSenderGate.isTrusted(10530, systemUid, { moduleUid }, FREEFORM_SENDER_UID_UNRESOLVED))
    }

    @Test
    fun resolvedTargetUidDecidesAndFailedResolutionRejectsEveryone() {
        assertTrue(FreeformSenderGate.isTrusted(10530, systemUid, { moduleUid }, 10530)!!)
        assertFalse(FreeformSenderGate.isTrusted(10531, systemUid, { moduleUid }, 10530)!!)
        // 解析失败缓存为 -1：与负数 uid 的判定互不影响，这里一律拒绝。
        assertFalse(FreeformSenderGate.isTrusted(10530, systemUid, { moduleUid }, -1)!!)
    }

    @Test
    fun moduleUidIsQueriedOnlyWhenTheSenderMightBeTheModule() {
        // 查询模块自身的 uid 要访问 PackageManager，广播每次到达都会经过本判定。
        var queries = 0
        val moduleUid = { queries++; 10500 }
        assertFalse(FreeformSenderGate.isTrusted(-1, systemUid, moduleUid, FREEFORM_SENDER_UID_UNRESOLVED)!!)
        assertTrue(FreeformSenderGate.isTrusted(systemUid, systemUid, moduleUid, FREEFORM_SENDER_UID_UNRESOLVED)!!)
        assertEquals(0, queries)
        // 模块自身始终可信，即使目标应用的 uid 缓存已解析为其它值。
        assertTrue(FreeformSenderGate.isTrusted(10500, systemUid, moduleUid, 10530)!!)
        assertEquals(1, queries)
        // 其余发起方按目标应用的 uid 缓存判定。
        assertFalse(FreeformSenderGate.isTrusted(10531, systemUid, moduleUid, 10530)!!)
        assertEquals(2, queries)
    }

    @Test
    fun unresolvedSentinelIsDistinctFromFailure() {
        assertEquals(-2, FREEFORM_SENDER_UID_UNRESOLVED)
    }
}

// ==== 来源：logic/FreeformSettingsPlanTest.kt ====
class FreeformSettingsPlanTest {
    private val enabled = ModuleSettingsSnapshot(enabled = true)

    private fun decide(
        previous: ModuleSettingsSnapshot = enabled,
        settings: ModuleSettingsSnapshot = enabled,
        pointerRegistered: Boolean = true,
        colorOs17OrNewer: Boolean = true,
        catalogMatchesSettings: Boolean = true,
        catalogEmpty: Boolean = false,
        hasSidebarPins: Boolean = false,
        hostingPanel: Boolean = false,
    ) = FreeformSettingsPlanPolicy.decide(
        previous, settings, pointerRegistered, colorOs17OrNewer,
        catalogMatchesSettings, catalogEmpty, hasSidebarPins, hostingPanel,
    )

    @Test
    fun unchangedSettingsKeepEverythingAsIs() {
        val plan = decide()
        assertFalse(plan.resetPanelFallback)
        assertFalse(plan.resuming)
        assertTrue(plan.monitorActive)
        assertFalse(plan.refreshSidebarEntries)
        assertFalse(plan.refreshCatalog)
        assertFalse(plan.reloadCatalogApps)
        assertFalse(plan.teardownMenu)
    }

    @Test
    fun disabledModuleResetsFallbackAndTearsDownTheMenu() {
        val plan = decide(settings = ModuleSettingsSnapshot(enabled = false))
        assertTrue(plan.resetPanelFallback)
        assertFalse(plan.monitorActive)
        assertFalse(plan.refreshCatalog)
        assertTrue(plan.teardownMenu)
    }

    @Test
    fun unregisteredInputChannelCountsAsResuming() {
        val plan = decide(pointerRegistered = false)
        assertTrue(plan.resuming)
        assertTrue(plan.refreshCatalog)
        assertTrue(plan.reloadCatalogApps)
    }

    @Test
    fun panelResumedFromOffResetsFallbackAndReloadsCatalog() {
        val cornerOff = ModuleSettingsSnapshot(enabled = true, radialInteractionEnabled = false)
        val plan = decide(previous = cornerOff, settings = cornerOff.copy(desktopSwipePanel = true))
        assertTrue(plan.resuming)
        assertTrue(plan.resetPanelFallback)
        assertTrue(plan.refreshCatalog)
        assertTrue(plan.reloadCatalogApps)
    }

    @Test
    fun panelSourceChangeResetsFallbackWithoutResuming() {
        val plan = decide(settings = enabled.copy(panelHiddenPackages = listOf("com.example")))
        assertTrue(plan.resetPanelFallback)
        assertFalse(plan.resuming)
    }

    @Test
    fun staleCatalogIsRefreshedWithoutReloadingApps() {
        val plan = decide(catalogMatchesSettings = false)
        assertTrue(plan.refreshCatalog)
        assertFalse(plan.reloadCatalogApps)
    }

    @Test
    fun emptyCatalogIsReloaded() {
        val plan = decide(catalogEmpty = true)
        assertTrue(plan.refreshCatalog)
        assertTrue(plan.reloadCatalogApps)
    }

    @Test
    fun sidebarEntriesRefreshOnlyWithPinsAndARestart() {
        assertFalse(decide(hasSidebarPins = true).refreshSidebarEntries)
        val plan = decide(
            settings = enabled.copy(pinsSaved = true),
            hasSidebarPins = true,
        )
        assertTrue(plan.refreshSidebarEntries)
        assertTrue(plan.reloadCatalogApps)
    }

    @Test
    fun monitorStaysRegisteredForOtherConsumersWhenCornerIsOff() {
        val cornerOff = enabled.copy(radialInteractionEnabled = false)
        assertTrue(decide(settings = cornerOff.copy(desktopSwipePanel = true)).monitorActive)
        assertTrue(decide(settings = cornerOff.copy(longPressMuteEnabled = true)).monitorActive)
        // 没有任何消费者时不注册，系统版本不改变这一点。
        assertFalse(decide(settings = cornerOff, colorOs17OrNewer = true).monitorActive)
    }

    @Test
    fun desktopBackSupportRegistersTheInputMonitorOnlyOnColorOs17AndNewer() {
        // 桌面返回手势只在 ColorOS 17 及以上识别：旧版上不能只因为它注册输入监视器。
        val settings = enabled.copy(
            radialInteractionEnabled = false,
            predictiveBackMode = PredictiveBackMode.ZoomUpMoreDown,
            predictiveBackDesktop = true,
        )
        assertTrue(decide(settings = settings, colorOs17OrNewer = true).monitorActive)
        assertFalse(decide(settings = settings, colorOs17OrNewer = false).monitorActive)
    }

    @Test
    fun cornerOffTearsDownTheMenuUnlessItHostsThePanel() {
        val cornerOff = enabled.copy(radialInteractionEnabled = false)
        assertTrue(decide(settings = cornerOff).teardownMenu)
        assertFalse(decide(settings = cornerOff, hostingPanel = true).teardownMenu)
    }

    @Test
    fun predictiveBackAloneDoesNotRegisterTheInputMonitor() {
        val settings = enabled.copy(
            radialInteractionEnabled = false,
            predictiveBackMode = PredictiveBackMode.ZoomUpMoreDown,
        )
        assertFalse(decide(settings = settings).monitorActive)
    }
}

// ==== 来源：logic/FreeformTaskFormTest.kt ====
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

// ==== 来源：logic/PinnedAppsDragOrderTest.kt ====
class PinnedAppsDragOrderTest {
    private val first = PinnedTarget.App("com.a", "com.a.Main")
    private val second = PinnedTarget.App("com.b", "com.b.Main")
    private val third = PinnedTarget.App("com.c", "com.c.Main")
    private val fourth = PinnedTarget.App("com.d", "com.d.Main")
    private val outside = PinnedTarget.App("com.z", "com.z.Main")
    private val order = listOf(first, second, third, fourth)
    private val rowHeight = 100f

    /** 偏移不超过半行时不换位，行不会在两行的交界处来回跳动。 */
    @Test
    fun offsetUpToHalfRowKeepsOrder() {
        val below = PinnedAppsDragOrder.move(order, first, 49f, rowHeight)
        assertEquals(order, below.order)
        assertEquals(49f, below.offset, 0f)

        val half = PinnedAppsDragOrder.move(order, first, 50f, rowHeight)
        assertEquals(order, half.order)
        assertEquals(50f, half.offset, 0f)
    }

    @Test
    fun downwardShiftConsumesOneRowHeightPerSwap() {
        val move = PinnedAppsDragOrder.move(order, first, 51f, rowHeight)

        assertEquals(listOf(second, first, third, fourth), move.order)
        assertEquals(-49f, move.offset, 0f)
    }

    @Test
    fun oneEventMaySwapSeveralRows() {
        val move = PinnedAppsDragOrder.move(order, first, 250f, rowHeight)

        assertEquals(listOf(second, third, first, fourth), move.order)
        assertEquals(50f, move.offset, 0f)
    }

    @Test
    fun upwardShiftConsumesOneRowHeightPerSwap() {
        val oneRow = PinnedAppsDragOrder.move(order, fourth, -51f, rowHeight)
        assertEquals(listOf(first, second, fourth, third), oneRow.order)
        assertEquals(49f, oneRow.offset, 0f)

        val twoRows = PinnedAppsDragOrder.move(order, fourth, -151f, rowHeight)
        assertEquals(listOf(first, fourth, second, third), twoRows.order)
        assertEquals(49f, twoRows.offset, 0f)
    }

    /** 被拖动的条目到列表边缘后不再换位，多出的偏移原样保留。 */
    @Test
    fun draggedEntryStopsAtTheListEdge() {
        val atBottom = PinnedAppsDragOrder.move(order, fourth, 900f, rowHeight)
        assertEquals(order, atBottom.order)
        assertEquals(900f, atBottom.offset, 0f)

        val atTop = PinnedAppsDragOrder.move(order, first, -900f, rowHeight)
        assertEquals(order, atTop.order)
        assertEquals(-900f, atTop.offset, 0f)

        val middle = PinnedAppsDragOrder.move(order, second, 900f, rowHeight)
        assertEquals(listOf(first, third, fourth, second), middle.order)
        assertEquals(700f, middle.offset, 0f)
    }

    @Test
    fun entryOutsideTheOrderLeavesItUnchanged() {
        val move = PinnedAppsDragOrder.move(order, outside, 900f, rowHeight)

        assertEquals(order, move.order)
        assertEquals(900f, move.offset, 0f)
    }

    @Test
    fun inputOrderIsNotModified() {
        PinnedAppsDragOrder.move(order, first, 250f, rowHeight)

        assertEquals(listOf(first, second, third, fourth), order)
    }
}

// ==== 来源：logic/PinnedAppsListRulesTest.kt ====
/** 测试用条目：只带规则读取的字段，不依赖图标位图。 */
private data class Entry(
    val target: PinnedTarget,
    val title: String,
    val pkg: String,
)

class PinnedAppsListRulesTest {
    private val app = PinnedTarget.App("com.example.app", "com.example.app.Main")
    private val service = PinnedTarget.App("com.example.service", "")
    private val tool = PinnedTarget.Sidebar(PinnedTarget.Kind.Tool, "tool", 0)
    private val shortcut = PinnedTarget.Sidebar(PinnedTarget.Kind.Shortcut, "shortcut", 0)
    private val appEntry = PinnedTarget.Sidebar(PinnedTarget.Kind.AppEntry, "entry", 0)
    private val clone = PinnedTarget.Sidebar(PinnedTarget.Kind.CloneApp, "com.example.app#999", 999)

    private val pkg: (Entry) -> String = Entry::pkg
    private val title: (Entry) -> String = Entry::title
    private val target: (Entry) -> PinnedTarget = Entry::target

    @Test
    fun appNeedsLaunchEntryWhileSidebarEntriesAreAlwaysLaunchable() {
        assertTrue(PinnedAppsListRules.hasLaunchEntry(app))
        assertFalse(PinnedAppsListRules.hasLaunchEntry(service))
        assertTrue(PinnedAppsListRules.hasLaunchEntry(tool))
        assertTrue(PinnedAppsListRules.hasLaunchEntry(shortcut))
        assertTrue(PinnedAppsListRules.hasLaunchEntry(appEntry))
        assertTrue(PinnedAppsListRules.hasLaunchEntry(clone))
    }

    /** 空白关键字不做过滤，返回的仍是输入列表本身。 */
    @Test
    fun blankQueryReturnsTheInputListItself() {
        val entries = listOf(Entry(tool, "Tool", "tool"), Entry(app, "App", "com.example.app"))
        assertSame(entries, PinnedAppsListRules.candidates(entries, "", pkg, title))
        assertSame(entries, PinnedAppsListRules.candidates(entries, "   ", pkg, title))
    }

    @Test
    fun queryMatchesTitleOrPackageIgnoringCase() {
        val wechat = Entry(app, "WeChat", "com.tencent.mm")
        val reader = Entry(tool, "Reader", "com.example.reader")
        val entries = listOf(wechat, reader)

        assertEquals(listOf(wechat), PinnedAppsListRules.candidates(entries, "wechat", pkg, title))
        assertEquals(listOf(wechat), PinnedAppsListRules.candidates(entries, "TENCENT", pkg, title))
        assertEquals(listOf(reader), PinnedAppsListRules.candidates(entries, "example.reader", pkg, title))
        // 同时命中多条时保持原有顺序。
        assertEquals(entries, PinnedAppsListRules.candidates(entries, "e", pkg, title))
        assertEquals(emptyList<Entry>(), PinnedAppsListRules.candidates(entries, "missing", pkg, title))
    }

    /** 分组顺序固定为工具、快捷入口、分身应用、应用，没有条目的分组不出现。 */
    @Test
    fun groupsFollowFixedOrderAndSkipEmptyOnes() {
        val cloned = Entry(clone, "Clone", "com.example.app")
        val applied = Entry(app, "App", "com.example.app")
        val entries = listOf(applied, cloned, Entry(shortcut, "Shortcut", "shortcut"))

        val groups = PinnedAppsListRules.groups(entries, emptySet(), target)

        assertEquals(
            listOf(PinnedAppsGroup.Shortcuts, PinnedAppsGroup.ClonedApps, PinnedAppsGroup.Apps),
            groups.map { it.first },
        )
        assertEquals(
            listOf(listOf(entries[2]), listOf(cloned), listOf(applied)),
            groups.map { it.second },
        )
    }

    @Test
    fun shortcutsGroupHoldsBothShortcutsAndAppEntries() {
        val entries = listOf(
            Entry(appEntry, "Entry", "entry"),
            Entry(shortcut, "Shortcut", "shortcut"),
            Entry(tool, "Tool", "tool"),
        )

        val groups = PinnedAppsListRules.groups(entries, emptySet(), target)

        assertEquals(
            listOf(
                PinnedAppsGroup.Tools to listOf(entries[2]),
                PinnedAppsGroup.Shortcuts to listOf(entries[0], entries[1]),
            ),
            groups,
        )
    }

    /** 已添加的条目排在本组最前；已添加与未添加的条目各自保持原有相对顺序。 */
    @Test
    fun selectedEntriesComeFirstWithinTheirGroup() {
        val first = Entry(app, "A", "com.a")
        val second = Entry(PinnedTarget.App("com.b", "com.b.Main"), "B", "com.b")
        val third = Entry(PinnedTarget.App("com.c", "com.c.Main"), "C", "com.c")
        val fourth = Entry(PinnedTarget.App("com.d", "com.d.Main"), "D", "com.d")
        val entries = listOf(first, second, third, fourth)

        val groups = PinnedAppsListRules.groups(entries, setOf(second.target, fourth.target), target)

        assertEquals(
            listOf(PinnedAppsGroup.Apps to listOf(second, fourth, first, third)),
            groups,
        )
    }

    /** 没有启动入口的应用项在菜单中无法启动，不出现在任何分组。 */
    @Test
    fun entriesWithoutLaunchEntryBelongToNoGroup() {
        val serviceEntry = Entry(service, "Service", "com.example.service")

        assertEquals(
            emptyList<Pair<PinnedAppsGroup, List<Entry>>>(),
            PinnedAppsListRules.groups(listOf(serviceEntry), emptySet(), target),
        )
        assertEquals(
            emptyList<Pair<PinnedAppsGroup, List<Entry>>>(),
            PinnedAppsListRules.groups(listOf(serviceEntry), setOf(service), target),
        )
    }
}

// ==== 来源：logic/PolicyTest.kt ====
/**
 * 契约测试：把 ARCHITECTURE.md 契约 B 的纯逻辑部分钉住。
 * 改判据时必须同步改这里，否则 CI 失败。
 */
class FanLaunchPolicyTest {
    @Test
    fun 有可见窗口时只前置不重启() {
        assertEquals(
            FanLaunchAction.FrontExisting,
            FanLaunchPolicy.decide(WindowForm.VisibleWindow, colorOs17 = true),
        )
    }

    @Test
    fun 后台任务按正常小窗启动() {
        assertEquals(
            FanLaunchAction.LaunchAsZoom,
            FanLaunchPolicy.decide(WindowForm.BackgroundTask, colorOs17 = true),
        )
    }

    @Test
    fun 没有任务是小窗启动() {
        assertEquals(
            FanLaunchAction.LaunchAsZoom,
            FanLaunchPolicy.decide(WindowForm.None, colorOs17 = true),
        )
    }

    /** ColorOS 17：不可见的浮动窗口走启动路径重新拉起（旧接口在该版本已是空调用）。 */
    @Test
    fun 十七上隐藏浮窗改为重新启动() {
        assertEquals(
            FanLaunchAction.LaunchAsZoom,
            FanLaunchPolicy.decide(WindowForm.FlexibleHidden, colorOs17 = true),
        )
    }

    /** ColorOS 16 及更早：沿用原来的"让系统切回小窗"分支，模块不接管。 */
    @Test
    fun 十六上隐藏浮窗仍走系统切换() {
        assertEquals(
            FanLaunchAction.ToggleFlexible,
            FanLaunchPolicy.decide(WindowForm.FlexibleHidden, colorOs17 = false),
        )
    }
}

class ClosePolicyTest {
    @Test
    fun 开关关闭时保持原行为() {
        assertEquals(
            CloseDecision.KeepOriginal,
            ClosePolicy.decide(autoCloseEnabled = false, isFloatExitStrategy = true, fromSystemVerdict = true),
        )
    }

    @Test
    fun 系统裁决收浮标时改成关闭() {
        assertEquals(
            CloseDecision.ReplaceWithToBack,
            ClosePolicy.decide(autoCloseEnabled = true, isFloatExitStrategy = true, fromSystemVerdict = true),
        )
    }

    @Test
    fun 用户手势拉成浮标不干预() {
        assertEquals(
            CloseDecision.KeepOriginal,
            ClosePolicy.decide(autoCloseEnabled = true, isFloatExitStrategy = true, fromSystemVerdict = false),
        )
    }

    @Test
    fun 非浮标退出不干预() {
        assertEquals(
            CloseDecision.KeepOriginal,
            ClosePolicy.decide(autoCloseEnabled = true, isFloatExitStrategy = false, fromSystemVerdict = true),
        )
    }
}

// ==== 来源：logic/PredictiveBackAngleTest.kt ====
class PredictiveBackAngleTest {

    @Test
    fun straightUpOrDownIsAccepted() {
        assertTrue(PredictiveBackAngle.isVertical(0f, 200f))
        assertTrue(PredictiveBackAngle.isVertical(0f, -200f))
        assertTrue(PredictiveBackAngle.isRecentVertical(0f, -30f))
    }

    @Test
    fun wholeSwipeAllowsTwentyDegrees() {
        // 整段门槛 20°：19.8° 放行，30° 拒绝。
        assertTrue(PredictiveBackAngle.isVertical(36f, 100f))
        assertTrue(PredictiveBackAngle.isVertical(-36f, -100f))
        assertFalse(PredictiveBackAngle.isVertical(57.7f, 100f))
    }

    @Test
    fun recentDirectionIsStricter() {
        // 最近走向门槛 15°：14.5° 放行，19.8° 拒绝。
        assertTrue(PredictiveBackAngle.isRecentVertical(25.8f, 100f))
        assertFalse(PredictiveBackAngle.isRecentVertical(36f, 100f))
        assertFalse(PredictiveBackAngle.isRecentVertical(100f, 100f))
    }

    @Test
    fun realMisTouchTrajectoryIsRejected() {
        // 真机日志里斜划触发「更多」面板的那一帧：dx=-314 dy=550，整段 29°、最近 17~19°。
        assertFalse(PredictiveBackAngle.isVertical(-314f, 550f))
        assertEquals(29, PredictiveBackAngle.degreesFromVertical(-314f, 550f))
    }

    @Test
    fun fortyFiveDegreeDiagonalIsRejected() {
        assertFalse(PredictiveBackAngle.isVertical(100f, 100f))
        assertFalse(PredictiveBackAngle.isVertical(-100f, 100f))
        assertFalse(PredictiveBackAngle.isRecentVertical(-100f, 100f))
    }

    @Test
    fun horizontalSwipeIsRejected() {
        assertFalse(PredictiveBackAngle.isVertical(200f, 0f))
        assertFalse(PredictiveBackAngle.isRecentVertical(200f, 0f))
    }

    @Test
    fun angleReadsBackForDiagnostics() {
        assertEquals(0, PredictiveBackAngle.degreesFromVertical(0f, 100f))
        assertTrue(PredictiveBackAngle.degreesFromVertical(36.4f, 100f) in 19..20)
        assertTrue(PredictiveBackAngle.degreesFromVertical(57.7f, 100f) in 29..30)
        assertEquals(45, PredictiveBackAngle.degreesFromVertical(100f, 100f))
    }
}

// ==== 来源：logic/PredictiveBackSwipeTrackerTest.kt ====
class PredictiveBackSwipeTrackerTest {
    private val density = 3f
    private val threshold = 50f * density

    private fun trackerAt(x: Float, y: Float, mode: PredictiveBackMode): PredictiveBackSwipeTracker =
        PredictiveBackSwipeTracker().apply {
            start(x, y, now = 0L, leftEdge = true, arm = true)
        }

    @Test
    fun `上滑按更短阈值命中切窗`() {
        val tracker = trackerAt(1000f, 1000f, PredictiveBackMode.ZoomUpMoreDown)
        val step = tracker.move(
            x = 1000f,
            y = 930f,
            now = 10L,
            mode = PredictiveBackMode.ZoomUpMoreDown,
            thresholdPx = threshold,
            density = density,
        )
        assertEquals(ModulePreferences.ACTION_PREDICTIVE_BACK_ZOOM, step.action)
        assertTrue(step.delta < 0f)
    }

    @Test
    fun `下拉经过采样与角度约束后命中更多面板`() {
        val mode = PredictiveBackMode.ZoomUpMoreDown
        val tracker = trackerAt(1000f, 1000f, mode)
        val first = tracker.move(1000f, 1100f, 60L, mode, threshold, density)
        assertNull(first.action)
        val second = tracker.move(1000f, 1200f, 70L, mode, threshold, density)
        assertEquals(ModulePreferences.ACTION_PREDICTIVE_BACK_MORE_PANEL, second.action)
    }

    @Test
    fun `下拉斜滑被角度约束拒绝`() {
        val mode = PredictiveBackMode.ZoomUpMoreDown
        val tracker = trackerAt(1000f, 1000f, mode)
        // 先拉出横向位移再斜向下，整段位移明显偏离竖直。
        val first = tracker.move(1300f, 1150f, 60L, mode, threshold, density)
        assertNull(first.action)
        val second = tracker.move(1350f, 1300f, 70L, mode, threshold, density)
        assertNull(second.action)
        assertTrue(second.angleRejected)
    }

    @Test
    fun `单向方案忽略未选中的方向`() {
        val mode = PredictiveBackMode.OnlyDownMore
        val tracker = trackerAt(1000f, 1000f, mode)
        val up = tracker.move(1000f, 800f, 10L, mode, threshold, density)
        assertNull(up.action)
        val sample = tracker.move(1000f, 1100f, 60L, mode, threshold, density)
        assertNull(sample.action)
        val down = tracker.move(1000f, 1200f, 70L, mode, threshold, density)
        assertEquals(ModulePreferences.ACTION_PREDICTIVE_BACK_MORE_PANEL, down.action)
    }

    @Test
    fun `跟随系统不产生动作`() {
        val mode = PredictiveBackMode.Disabled
        val tracker = trackerAt(1000f, 1000f, mode)
        val step = tracker.move(1000f, 800f, 10L, mode, threshold, density)
        assertNull(step.action)
    }

    @Test
    fun `桌面返回手势越过阈值当帧触发且后续移动与抬手不重复触发`() {
        val settings = ModuleSettingsSnapshot(
            enabled = true,
            predictiveBackMode = PredictiveBackMode.ZoomUpMoreDown,
            predictiveBackDesktop = true,
        )
        assertTrue(settings.predictiveBackDesktopEffective)
        val tracker = PredictiveBackDesktopTracker()
        tracker.begin(10f, 1000f, leftEdge = true)
        assertTrue(tracker.isActive)
        // 还没向内滑够：不跟踪、不触发。
        assertNull(tracker.move(20f, 800f, 10L, settings, density))
        assertFalse(tracker.isTriggered)
        // 向内滑够 16dp：转为跟踪，把当前位置当作手势起点。
        assertNull(tracker.move(60f, 1000f, 20L, settings, density))
        assertTrue(tracker.isTracking)
        // 越过阈值的那一帧直接返回动作：调用方立即执行，不等抬手。
        val trigger = tracker.move(60f, 900f, 30L, settings, density)
        assertEquals(ModulePreferences.ACTION_PREDICTIVE_BACK_ZOOM, trigger?.action)
        assertEquals(true, trigger?.leftEdge)
        assertEquals(60, trigger?.x?.toInt())
        assertEquals(900, trigger?.y?.toInt())
        assertTrue(tracker.isTriggered)
        assertFalse(tracker.isTracking)
        assertEquals(trigger, tracker.trigger)
        // 触发后的移动不再产生第二个动作，状态保持已触发。
        assertNull(tracker.move(60f, 950f, 40L, settings, density))
        assertNull(tracker.move(60f, 700f, 50L, settings, density))
        assertTrue(tracker.isTriggered)
        assertEquals(trigger, tracker.trigger)
        // 抬手只清理本次流（返回 true 表示本流命中过），不会再给出第二个待执行动作。
        assertTrue(tracker.end())
        assertNull(tracker.trigger)
        assertFalse(tracker.isTriggered)
        assertFalse(tracker.isActive)
        // 已抬手后再来的移动不会触发（新一次手势要从 begin 重新开始）。
        assertNull(tracker.move(60f, 1200f, 70L, settings, density))
        assertFalse(tracker.isTriggered)
    }

    @Test
    fun `越阈前取消或多指按下不再触发`() {
        val settings = ModuleSettingsSnapshot(
            enabled = true,
            predictiveBackMode = PredictiveBackMode.ZoomUpMoreDown,
            predictiveBackDesktop = true,
        )
        val tracker = PredictiveBackDesktopTracker()
        tracker.begin(10f, 1000f, leftEdge = true)
        assertNull(tracker.move(60f, 1000f, 20L, settings, density))
        assertTrue(tracker.isTracking)
        tracker.cancel()
        assertFalse(tracker.isActive)
        assertFalse(tracker.isTriggered)
        assertNull(tracker.trigger)
        // 取消后的后续移动不会补触发。
        assertNull(tracker.move(60f, 1200f, 70L, settings, density))
        assertFalse(tracker.isTriggered)
        assertFalse(tracker.end())
    }

    @Test
    fun `越阈触发后取消只清理且不再补触发`() {
        val settings = ModuleSettingsSnapshot(
            enabled = true,
            predictiveBackMode = PredictiveBackMode.ZoomUpMoreDown,
            predictiveBackDesktop = true,
        )
        val tracker = PredictiveBackDesktopTracker()
        tracker.begin(10f, 1000f, leftEdge = true)
        assertNull(tracker.move(60f, 1000f, 20L, settings, density))
        val trigger = tracker.move(60f, 1200f, 70L, settings, density)
        assertEquals(ModulePreferences.ACTION_PREDICTIVE_BACK_MORE_PANEL, trigger?.action)
        assertEquals(trigger, tracker.trigger)
        assertTrue(tracker.isTriggered)
        // 触发后多指按下 / 系统取消：动作已在命中当帧执行，这里只清理状态。
        tracker.cancel()
        assertNull(tracker.trigger)
        assertFalse(tracker.isTriggered)
        assertFalse(tracker.isActive)
        assertFalse(tracker.end())
        // 同一流被取消后继续来的移动也不会补触发。
        assertNull(tracker.move(60f, 1400f, 80L, settings, density))
        assertFalse(tracker.isTriggered)
    }

    @Test
    fun `右边缘内滑同样当帧触发`() {
        val settings = ModuleSettingsSnapshot(
            enabled = true,
            predictiveBackMode = PredictiveBackMode.ZoomDownMoreUp,
            predictiveBackDesktop = true,
        )
        val tracker = PredictiveBackDesktopTracker()
        tracker.begin(1070f, 1000f, leftEdge = false)
        assertNull(tracker.move(1020f, 1000f, 10L, settings, density))
        val trigger = tracker.move(1020f, 900f, 20L, settings, density)
        // 上滑对应「更多」。
        assertEquals(ModulePreferences.ACTION_PREDICTIVE_BACK_MORE_PANEL, trigger?.action)
        assertEquals(false, trigger?.leftEdge)
        assertTrue(tracker.isTriggered)
        assertTrue(tracker.end())
        assertNull(tracker.trigger)
    }

    @Test
    fun `候选未命中时抬手不消费事件`() {
        val tracker = PredictiveBackDesktopTracker()
        tracker.begin(10f, 1000f, leftEdge = true)
        assertFalse(tracker.end())
        assertFalse(tracker.isActive)
        assertFalse(tracker.isTriggered)
    }
}

// ==== 来源：logic/RadialBackdropCurveTest.kt ====
class RadialBackdropCurveTest {
    @Test
    fun `曲线两端平缓且中点为一半`() {
        assertEquals(0f, RadialBackdropCurve.smoothStep(0f), 0f)
        assertEquals(0.5f, RadialBackdropCurve.smoothStep(0.5f), 0f)
        assertEquals(1f, RadialBackdropCurve.smoothStep(1f), 0f)
        assertTrue(RadialBackdropCurve.smoothStep(0.1f) < 0.1f)
        assertTrue(RadialBackdropCurve.smoothStep(0.9f) > 0.9f)
    }

    @Test
    fun `进度越界时夹到首尾`() {
        assertEquals(0f, RadialBackdropCurve.smoothStep(-1f), 0f)
        assertEquals(1f, RadialBackdropCurve.smoothStep(2f), 0f)
    }

    @Test
    fun `浓度是设置值乘以曲线`() {
        assertEquals(0f, RadialBackdropCurve.concentration(0.06f, 0f), 0f)
        assertEquals(0.06f, RadialBackdropCurve.concentration(0.06f, 1f), 0f)
        assertEquals(0.03f, RadialBackdropCurve.concentration(0.06f, 0.5f), 0.0001f)
        assertEquals(0f, RadialBackdropCurve.concentration(0f, 1f), 0f)
    }
}

// ==== 来源：logic/RadialEntryTimingTest.kt ====
/**
 * 入场时间预算只回答两件事：首帧迟到多少才放弃补偿，以及从哪个进度起播。
 * 补偿失效会让展开动画在窗口可见之前跑完。
 */
class RadialEntryTimingTest {
    @Test
    fun `首帧及时到达时扣掉迟到量`() {
        val plan = RadialEntryTiming.plan(lateByMs = 50, totalMs = 380)

        assertEquals(50, plan.compensatedMs)
        assertEquals(50f / 380f, plan.startProgress, 0f)
        assertEquals(330, plan.remainingMs)
        assertEquals(198L, plan.settleDelayMs)
    }

    @Test
    fun `迟到量不超过上限时按实际值扣除`() {
        assertEquals(120, RadialEntryTiming.plan(lateByMs = 120, totalMs = 380).compensatedMs)
    }

    @Test
    fun `迟到量超过上限时整段重播`() {
        val plan = RadialEntryTiming.plan(lateByMs = 121, totalMs = 380)

        assertEquals(0, plan.compensatedMs)
        assertEquals(0f, plan.startProgress, 0f)
        assertEquals(380, plan.remainingMs)
        assertEquals(228L, plan.settleDelayMs)
    }

    @Test
    fun `迟到量超过总时长时从终点起播且至少保留一毫秒`() {
        val plan = RadialEntryTiming.plan(lateByMs = 110, totalMs = 100)

        assertEquals(100, plan.compensatedMs)
        assertEquals(1f, plan.startProgress, 0f)
        assertEquals(1, plan.remainingMs)
        assertEquals(0L, plan.settleDelayMs)
    }

    @Test
    fun `放行等待按剩余时长的六成截断取整`() {
        assertEquals(228L, RadialEntryTiming.plan(lateByMs = 0, totalMs = 380).settleDelayMs)
        assertEquals(192L, RadialEntryTiming.plan(lateByMs = 0, totalMs = 321).settleDelayMs)
    }

    @Test
    fun `收起只在进度越过平尾时跳到起收点`() {
        assertEquals(
            RadialEntryTiming.RETRACT_START_PROGRESS,
            RadialEntryTiming.retractStartProgress(0.95f)!!,
            0f,
        )
        assertNull(RadialEntryTiming.retractStartProgress(RadialEntryTiming.RETRACT_START_PROGRESS))
        assertNull(RadialEntryTiming.retractStartProgress(0.5f))
    }
}

// ==== 来源：logic/RadialExitPolicyTest.kt ====
class RadialExitPolicyTest {
    @Test
    fun `没有可画内容或内容尚未组合时立即收场`() {
        assertEquals(
            RadialExitMode.ImmediateNoContent,
            RadialExitPolicy.exitMode(
                hasDrawableContent = false,
                contentComposed = true,
                animationsEnabled = true,
            ),
        )
        assertEquals(
            RadialExitMode.ImmediateNoContent,
            RadialExitPolicy.exitMode(
                hasDrawableContent = true,
                contentComposed = false,
                animationsEnabled = true,
            ),
        )
    }

    @Test
    fun `内容已组合时按系统动画开关决定是否播退场动画`() {
        assertEquals(
            RadialExitMode.Animated,
            RadialExitPolicy.exitMode(
                hasDrawableContent = true,
                contentComposed = true,
                animationsEnabled = true,
            ),
        )
        assertEquals(
            RadialExitMode.ImmediateNoAnimation,
            RadialExitPolicy.exitMode(
                hasDrawableContent = true,
                contentComposed = true,
                animationsEnabled = false,
            ),
        )
    }

    @Test
    fun `退场兜底等待时长按系统动画缩放换算并加余量`() {
        assertEquals(500L + RadialExitPolicy.FALLBACK_MARGIN_MS, RadialExitPolicy.fallbackDelayMs(500, 1f))
        assertEquals(250L + RadialExitPolicy.FALLBACK_MARGIN_MS, RadialExitPolicy.fallbackDelayMs(500, 0.5f))
        assertEquals(1L + RadialExitPolicy.FALLBACK_MARGIN_MS, RadialExitPolicy.fallbackDelayMs(0, 1f))
    }

    @Test
    fun `动画缩放无效时退场兜底按原始时长计算`() {
        assertEquals(500L + RadialExitPolicy.FALLBACK_MARGIN_MS, RadialExitPolicy.fallbackDelayMs(500, 0f))
        assertEquals(500L + RadialExitPolicy.FALLBACK_MARGIN_MS, RadialExitPolicy.fallbackDelayMs(500, -1f))
        assertEquals(500L + RadialExitPolicy.FALLBACK_MARGIN_MS, RadialExitPolicy.fallbackDelayMs(500, Float.NaN))
    }

    @Test
    fun `退场兜底令牌只允许当前且浮层仍在的到点回调触发一次`() {
        val tracker = RadialExitFallbackTracker()
        val first = tracker.arm()
        assertTrue(tracker.isCurrent(first, overlayStillPresent = true))
        // 同一次布置只触发一次。
        assertFalse(tracker.isCurrent(first, overlayStillPresent = true))
    }

    @Test
    fun `浮层移除或重新布置后旧退场兜底令牌失效`() {
        val tracker = RadialExitFallbackTracker()
        val first = tracker.arm()
        tracker.cancel()
        assertFalse(tracker.isCurrent(first, overlayStillPresent = true))

        val second = tracker.arm()
        val third = tracker.arm()
        assertNotEquals(second, third)
        assertFalse(tracker.isCurrent(second, overlayStillPresent = true))
        assertTrue(tracker.isCurrent(third, overlayStillPresent = true))
    }

    @Test
    fun `目标浮层已不在时退场兜底令牌不触发`() {
        val tracker = RadialExitFallbackTracker()
        val token = tracker.arm()
        assertFalse(tracker.isCurrent(token, overlayStillPresent = false))
    }
}

// ==== 来源：logic/RadialHitRulesTest.kt ====
class RadialHitRulesTest {
    @Test
    fun `抬手时未选中按是否保持挂起决定去留`() {
        assertEquals(RadialReleaseTarget.KeepOpen, RadialHitRules.releaseTarget(null, 3, keepOpen = true))
        assertEquals(RadialReleaseTarget.Dismiss, RadialHitRules.releaseTarget(null, 3, keepOpen = false))
    }

    @Test
    fun `应用格提交且最后一格打开更多面板`() {
        assertEquals(RadialReleaseTarget.Commit(0), RadialHitRules.releaseTarget(0, 3, keepOpen = true))
        assertEquals(RadialReleaseTarget.Commit(2), RadialHitRules.releaseTarget(2, 3, keepOpen = false))
        assertEquals(RadialReleaseTarget.MorePanel, RadialHitRules.releaseTarget(3, 3, keepOpen = false))
    }

    @Test
    fun `保持挂起时入场放行之前的抬手不提交扫过的格子`() {
        assertEquals(
            RadialReleaseTarget.KeepOpen,
            RadialHitRules.gestureReleaseTarget(0, 3, keepOpen = true, entrySettled = false),
        )
        assertEquals(
            RadialReleaseTarget.KeepOpen,
            RadialHitRules.gestureReleaseTarget(2, 3, keepOpen = true, entrySettled = false),
        )
        assertEquals(
            RadialReleaseTarget.KeepOpen,
            RadialHitRules.gestureReleaseTarget(3, 3, keepOpen = true, entrySettled = false),
        )
    }

    @Test
    fun `保持挂起时入场放行之后的抬手照常提交`() {
        assertEquals(
            RadialReleaseTarget.Commit(0),
            RadialHitRules.gestureReleaseTarget(0, 3, keepOpen = true, entrySettled = true),
        )
        assertEquals(
            RadialReleaseTarget.MorePanel,
            RadialHitRules.gestureReleaseTarget(3, 3, keepOpen = true, entrySettled = true),
        )
        assertEquals(
            RadialReleaseTarget.KeepOpen,
            RadialHitRules.gestureReleaseTarget(null, 3, keepOpen = true, entrySettled = true),
        )
        assertEquals(
            RadialReleaseTarget.KeepOpen,
            RadialHitRules.gestureReleaseTarget(null, 3, keepOpen = true, entrySettled = false),
        )
    }

    @Test
    fun `保持挂起关闭时入场是否放行都不改变抬手处置`() {
        for (entrySettled in listOf(false, true)) {
            assertEquals(
                RadialReleaseTarget.Commit(0),
                RadialHitRules.gestureReleaseTarget(0, 3, keepOpen = false, entrySettled = entrySettled),
            )
            assertEquals(
                RadialReleaseTarget.MorePanel,
                RadialHitRules.gestureReleaseTarget(3, 3, keepOpen = false, entrySettled = entrySettled),
            )
            assertEquals(
                RadialReleaseTarget.Dismiss,
                RadialHitRules.gestureReleaseTarget(null, 3, keepOpen = false, entrySettled = entrySettled),
            )
        }
    }

    @Test
    fun `快速滑动在入场放行之前扫过的格子不随抬手提交`() {
        val layout =
            RadialGeometry.layout(
                side = CornerSide.Right,
                width = 400f,
                height = 800f,
                radius = 100f,
                itemCount = 4,
            )
        val tracker = RadialSelectionTracker(debug = {})
        // 快速一划：菜单只展开三成，图标还挤在底角，手指从挤在一起的图标上扫过。
        val swept = layout.itemCenters[0]
        tracker.update(
            layout = layout,
            x = layout.origin.x + (swept.x - layout.origin.x) * SWEPT_PROGRESS,
            y = layout.origin.y + (swept.y - layout.origin.y) * SWEPT_PROGRESS,
            enterRadius = 50f,
            keepRadius = 0f,
            hitProgress = { SWEPT_PROGRESS },
            entrySettled = false,
            labelOf = { null },
            nowUptimeMs = { 0L },
            onInwardCancel = {},
            tick = {},
        )

        // 入场未放行时选中格照样被记下，抬手处置拿到的正是这一格。
        assertEquals(0, tracker.selectedIndex)
        assertEquals(
            RadialReleaseTarget.KeepOpen,
            RadialHitRules.gestureReleaseTarget(
                tracker.selectedIndex,
                appCount = 3,
                keepOpen = true,
                entrySettled = false,
            ),
        )
    }

    @Test
    fun `抬手日志的名称只在选中应用格时读取`() {
        var reads = 0
        val label: (Int) -> String? = {
            reads++
            if (it == 1) "日历" else null
        }

        assertEquals("NONE", RadialHitRules.releaseLabel(null, 3, label))
        assertEquals("MORE_PANEL", RadialHitRules.releaseLabel(3, 3, label))
        assertEquals(0, reads)
        assertEquals("日历", RadialHitRules.releaseLabel(1, 3, label))
        assertEquals("APP_0", RadialHitRules.releaseLabel(0, 3, label))
        assertEquals(2, reads)
    }

    @Test
    fun `面板模式与收起途中不算保持挂起`() {
        assertTrue(RadialHitRules.isKeepOpen(true, panelMode = false, dismissing = false))
        assertFalse(RadialHitRules.isKeepOpen(false, panelMode = false, dismissing = false))
        assertFalse(RadialHitRules.isKeepOpen(true, panelMode = true, dismissing = false))
        assertFalse(RadialHitRules.isKeepOpen(true, panelMode = false, dismissing = true))
    }

    @Test
    fun `呼出后 180 毫秒内的点击被忽略`() {
        assertTrue(RadialHitRules.isTapInGrace(179))
        assertFalse(RadialHitRules.isTapInGrace(180))
        assertFalse(RadialHitRules.isTapInGrace(1000))
    }

    @Test
    fun `静默窗口按事件时间相对菜单显示时刻判定`() {
        // 触摸窗口晚于菜单显示才挂上，系统补成的 tap 可能保留更早的事件时间戳，差值为负同样在窗口内。
        assertTrue(RadialHitRules.isTapInGraceAt(999, 1000))
        assertTrue(RadialHitRules.isTapInGraceAt(1000, 1000))
        assertTrue(RadialHitRules.isTapInGraceAt(1179, 1000))
        assertFalse(RadialHitRules.isTapInGraceAt(1180, 1000))
        assertFalse(RadialHitRules.isTapInGraceAt(2000, 1000))
    }

    @Test
    fun `触摸窗口入场放行前的抬手按保持挂起决定保留还是取消`() {
        for (inGrace in listOf(false, true)) {
            var reads = 0
            val selection: () -> Int? = {
                reads++
                0
            }
            assertEquals(
                RadialTouchRegionAction.KeepOpenEarly,
                RadialHitRules.touchRegionReleaseAction(
                    keepOpen = true,
                    entrySettled = false,
                    inGrace = inGrace,
                    selection = selection,
                ),
            )
            assertEquals(
                RadialTouchRegionAction.CancelEarly,
                RadialHitRules.touchRegionReleaseAction(
                    keepOpen = false,
                    entrySettled = false,
                    inGrace = inGrace,
                    selection = selection,
                ),
            )
            // 入场未放行时选中格一律不参与处置，也不应触发浮层的命中更新。
            assertEquals(0, reads)
        }
    }

    @Test
    fun `触摸窗口静默窗口内的抬手被忽略且不读取选中格`() {
        for (keepOpen in listOf(false, true)) {
            var reads = 0
            val selection: () -> Int? = {
                reads++
                2
            }
            assertEquals(
                RadialTouchRegionAction.IgnoreGrace,
                RadialHitRules.touchRegionReleaseAction(
                    keepOpen = keepOpen,
                    entrySettled = true,
                    inGrace = true,
                    selection = selection,
                ),
            )
            assertEquals(0, reads)
        }
    }

    @Test
    fun `触摸窗口放行后的点选按是否选中决定关闭空白或提交`() {
        var reads = 0
        val app: () -> Int? = {
            reads++
            0
        }
        assertEquals(
            RadialTouchRegionAction.Release,
            RadialHitRules.touchRegionReleaseAction(
                keepOpen = true,
                entrySettled = true,
                inGrace = false,
                selection = app,
            ),
        )
        assertEquals(1, reads)
        assertEquals(
            RadialTouchRegionAction.Release,
            RadialHitRules.touchRegionReleaseAction(
                keepOpen = false,
                entrySettled = true,
                inGrace = false,
                selection = { 3 },
            ),
        )
        var blankReads = 0
        val blank: () -> Int? = {
            blankReads++
            null
        }
        assertEquals(
            RadialTouchRegionAction.CloseBlank,
            RadialHitRules.touchRegionReleaseAction(
                keepOpen = true,
                entrySettled = true,
                inGrace = false,
                selection = blank,
            ),
        )
        assertEquals(
            RadialTouchRegionAction.CloseBlank,
            RadialHitRules.touchRegionReleaseAction(
                keepOpen = false,
                entrySettled = true,
                inGrace = false,
                selection = blank,
            ),
        )
        assertEquals(2, blankReads)
    }

    @Test
    fun `点选命中半径按屏幕 dp 直算`() {
        assertEquals(350f, RadialHitRules.tapEnterRadius(100, 3.5f), 0f)
    }

    @Test
    fun `逐格震动按 80 毫秒节流`() {
        assertFalse(RadialHitRules.isTickDue(1000, 1079))
        assertTrue(RadialHitRules.isTickDue(1000, 1080))
    }

    @Test
    fun `命中进度只在动画开启且未收起时读取半径曲线`() {
        var reads = 0
        val curve: () -> Float = {
            reads++
            0.42f
        }

        assertEquals(
            1f,
            RadialHitRules.hitProgress(animationsEnabled = false, exiting = false, radialProgress = curve),
            0f,
        )
        assertEquals(
            0f,
            RadialHitRules.hitProgress(animationsEnabled = true, exiting = true, radialProgress = curve),
            0f,
        )
        assertEquals(0, reads)
        assertEquals(
            0.42f,
            RadialHitRules.hitProgress(animationsEnabled = true, exiting = false, radialProgress = curve),
            0f,
        )
        assertEquals(1, reads)
    }

    /** 快速滑动测试里的展开进度：图标还挤在底角。 */
    private companion object {
        const val SWEPT_PROGRESS = 0.3f
    }
}

// ==== 来源：logic/RadialInwardCancelTrackerTest.kt ====
class RadialInwardCancelTrackerTest {
    private var now = 1_000L
    private val tracker = RadialInwardCancelTracker()
    private val radius = 100f

    private fun update(distance: Float) = tracker.update(distance, radius) { now }

    @Test
    fun `未到过外圈时退回内圈不取消`() {
        assertFalse(update(40f))
        now += 1_000
        assertFalse(update(40f))
    }

    @Test
    fun `到过外圈后在回拉区停留满 180 毫秒才取消`() {
        assertFalse(update(80f))
        assertFalse(update(44f))
        now += 179
        assertFalse(update(30f))
        now += 1
        assertTrue(update(30f))
    }

    @Test
    fun `离开回拉区后停留计时清零`() {
        assertFalse(update(80f))
        assertFalse(update(40f))
        now += 100
        assertFalse(update(50f))
        now += 100
        assertFalse(update(40f))
        now += 180
        assertTrue(update(40f))
    }

    @Test
    fun `重置后需要重新到过外圈`() {
        assertFalse(update(80f))
        tracker.reset()
        assertFalse(update(40f))
        now += 1_000
        assertFalse(update(40f))
    }

    @Test
    fun `当前时刻只在回拉区内读取`() {
        var reads = 0
        val clock: () -> Long = {
            reads++
            5L
        }

        tracker.update(80f, radius, clock)
        tracker.update(46f, radius, clock)
        assertEquals(0, reads)
        tracker.update(44f, radius, clock)
        assertEquals(1, reads)
    }
}

// ==== 来源：logic/RadialItemPlacementTest.kt ====
class RadialItemPlacementTest {
    private val originX = 400f
    private val originY = 800f
    private val radius = 242f
    private val iconDiameter = 44f
    private val pixelsPerBaseDp = 1f
    private val overshootDp = 6f
    private val layout =
        RadialGeometry.layout(
            side = CornerSide.Right,
            width = originX,
            height = originY,
            radius = radius,
            itemCount = 5,
        )

    private fun place(
        itemIndex: Int = 2,
        radialProgress: Float = 1f,
        ringProgress: Float = 0f,
        fingerX: Float = 10f,
        fingerY: Float = 10f,
        dockX: Float = 10f,
        dockY: Float = 10f,
        interactive: Boolean = true,
        selectedPushPercent: Int = 0,
        selectionScalePercent: Int = 0,
        iconScale: Float = 1f,
        contentScale: Float = 1f,
    ): RadialItemPose {
        val item = layout.itemCenters[itemIndex]
        val deformation =
            RadialItemPlacement.deform(
                anchorOnLeft = false,
                originX = originX,
                originY = originY,
                radius = radius,
                iconDiameter = iconDiameter,
                pixelsPerBaseDp = pixelsPerBaseDp,
                radialProgress = radialProgress,
                horizontalOvershoot = 0f,
                horizontalOvershootDp = overshootDp,
                fingerX = fingerX,
                fingerY = fingerY,
                interactive = interactive,
            )
        return RadialItemPlacement.place(
            deformation = deformation,
            originX = originX,
            originY = originY,
            itemX = item.x,
            itemY = item.y,
            iconDiameter = iconDiameter,
            radialProgress = radialProgress,
            iconScale = iconScale,
            contentScale = contentScale,
            ringProgress = ringProgress,
            dockX = dockX,
            dockY = dockY,
            selectedPushPercent = selectedPushPercent,
            selectionScalePercent = selectionScalePercent,
        )
    }

    /** 拆分前写在绘制循环里的算式，作为等价性对照。 */
    private fun reference(
        itemIndex: Int,
        radialProgress: Float,
        ringProgress: Float,
        fingerX: Float,
        fingerY: Float,
        dockX: Float,
        dockY: Float,
        interactive: Boolean,
        selectedPushPercent: Int,
        selectionScalePercent: Int,
        iconScale: Float,
        contentScale: Float,
    ): FloatArray {
        val item = layout.itemCenters[itemIndex]
        val ring = radius.coerceAtLeast(1f)
        val fingerDx = fingerX - originX
        val fingerDy = fingerY - originY
        val fingerAngle = atan2(fingerDy, fingerDx)
        val proximity =
            if (interactive) {
                (1f - abs(hypot(fingerDx, fingerDy) / ring - 1f) / 0.75f).coerceIn(0f, 1f)
            } else {
                0f
            }
        val globalStretch = 1f + 0.04f * proximity
        val dockGate =
            if (interactive) {
                ((radialProgress - 0.85f) / 0.15f).coerceIn(0f, 1f)
            } else {
                0f
            }
        val localProgress = radialProgress.coerceIn(0f, 1f)
        val itemVectorX = item.x - originX
        val itemVectorY = item.y - originY
        val itemAngle = atan2(itemVectorY, itemVectorX)
        val facing = cos(itemAngle - fingerAngle).coerceAtLeast(0f)
        val rawStretch = globalStretch * (1f + 0.06f * facing * facing * proximity)
        val itemRadius = hypot(itemVectorX, itemVectorY).coerceAtLeast(1f)
        val extra = (rawStretch - 1f) * itemRadius
        val stretch = if (extra > 6f) 1f + 6f / itemRadius else rawStretch
        val unitX = itemVectorX / itemRadius
        val unitY = itemVectorY / itemRadius
        val dockFalloff = (1f - hypot(item.x - dockX, item.y - dockY) / (iconDiameter * 2.2f)).coerceIn(0f, 1f)
        val emphasis = maxOf(ringProgress, dockFalloff * dockFalloff)
        val dockLift = 8f * emphasis * dockGate
        val radialOffset = ringProgress * iconDiameter * selectedPushPercent / 100f + dockLift
        val centerX =
            originX + itemVectorX * localProgress * stretch +
                unitX * radialOffset * localProgress
        val centerY =
            originY + itemVectorY * localProgress * stretch +
                unitY * radialOffset * localProgress
        val scale = iconScale * contentScale * (1f + selectionScalePercent / 100f * ringProgress)
        return floatArrayOf(centerX, centerY, scale, iconDiameter * scale)
    }

    private fun assertSamePlacement(expected: FloatArray, actual: RadialItemPose) {
        assertEquals(expected[0], actual.centerX, 0f)
        assertEquals(expected[1], actual.centerY, 0f)
        assertEquals(expected[2], actual.scale, 0f)
        assertEquals(expected[3], actual.diameter, 0f)
    }

    @Test
    fun `与拆分前的内联算式逐位一致`() {
        val progresses = listOf(0f, 0.3f, 0.85f, 0.9f, 1f)
        val rings = listOf(0f, 0.4f, 1f)
        for (item in 0 until 5) {
            for (progress in progresses) {
                for (ring in rings) {
                    // 手指与 Dock 分别取格子附近、弧线上与远处三类位置。
                    val spots =
                        listOf(
                            layout.itemCenters[item],
                            layout.itemCenters[(item + 2) % 5],
                            io.github.hoerire.free.gesture.GesturePoint(20f, 780f),
                        )
                    for (finger in spots) {
                        for (dock in spots) {
                            for (interactive in listOf(true, false)) {
                                val expected =
                                    reference(
                                        itemIndex = item,
                                        radialProgress = progress,
                                        ringProgress = ring,
                                        fingerX = finger.x,
                                        fingerY = finger.y,
                                        dockX = dock.x,
                                        dockY = dock.y,
                                        interactive = interactive,
                                        selectedPushPercent = 5,
                                        selectionScalePercent = 20,
                                        iconScale = 0.95f,
                                        contentScale = 0.97f,
                                    )
                                val actual =
                                    place(
                                        itemIndex = item,
                                        radialProgress = progress,
                                        ringProgress = ring,
                                        fingerX = finger.x,
                                        fingerY = finger.y,
                                        dockX = dock.x,
                                        dockY = dock.y,
                                        interactive = interactive,
                                        selectedPushPercent = 5,
                                        selectionScalePercent = 20,
                                        iconScale = 0.95f,
                                        contentScale = 0.97f,
                                    )
                                assertSamePlacement(expected, actual)
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `手指远离时图标落在扇形终态且不缩放`() {
        val item = layout.itemCenters[2]
        val placement = place()

        assertEquals(item.x, placement.centerX, 0f)
        assertEquals(item.y, placement.centerY, 0f)
        assertEquals(1f, placement.scale, 0f)
        assertEquals(iconDiameter, placement.diameter, 0f)
    }

    @Test
    fun `展开进度减半时图标落在原点与终点的中点`() {
        val item = layout.itemCenters[2]
        val placement = place(radialProgress = 0.5f)

        assertEquals(originX + (item.x - originX) * 0.5f, placement.centerX, 0.0001f)
        assertEquals(originY + (item.y - originY) * 0.5f, placement.centerY, 0.0001f)
    }

    @Test
    fun `手指压在弧线上时单格外扩不超过 6dp`() {
        val item = layout.itemCenters[2]
        val placement = place(fingerX = item.x, fingerY = item.y)

        val lifted = hypot(placement.centerX - originX, placement.centerY - originY)
        assertEquals(radius + RadialItemPlacement.STRETCH_MAX_DP * pixelsPerBaseDp, lifted, 0.001f)
    }

    @Test
    fun `更多面板模式与命中范围预览不参与形变`() {
        val item = layout.itemCenters[2]
        val placement =
            place(
                fingerX = item.x,
                fingerY = item.y,
                dockX = item.x,
                dockY = item.y,
                interactive = false,
            )

        assertEquals(item.x, placement.centerX, 0f)
        assertEquals(item.y, placement.centerY, 0f)
        assertEquals(1f, placement.scale, 0f)
    }

    @Test
    fun `Dock 隆起只在展开后段生效且只抬指针附近`() {
        val item = layout.itemCenters[2]
        val dockAway = place(radialProgress = 0.5f)
        val gated = place(radialProgress = 0.5f, dockX = item.x, dockY = item.y)
        val lifted = place(radialProgress = 1f, dockX = item.x, dockY = item.y)

        assertEquals(dockAway.centerX, gated.centerX, 0f)
        assertEquals(dockAway.centerY, gated.centerY, 0f)
        val unitX = (item.x - originX) / radius
        val unitY = (item.y - originY) / radius
        assertEquals(item.x + unitX * RadialItemPlacement.DOCK_LIFT_DP, lifted.centerX, 0.0001f)
        assertEquals(item.y + unitY * RadialItemPlacement.DOCK_LIFT_DP, lifted.centerY, 0.0001f)
    }

    @Test
    fun `选中格沿半径外顶并放大`() {
        val item = layout.itemCenters[2]
        val selected = place(ringProgress = 1f, selectedPushPercent = 5, selectionScalePercent = 20)

        // 展开到位后选中进度同时计入 Dock 隆起的强调量，外顶量与隆起量沿半径叠加。
        val unitX = (item.x - originX) / radius
        val unitY = (item.y - originY) / radius
        val offset = iconDiameter * 5 / 100f + RadialItemPlacement.DOCK_LIFT_DP * pixelsPerBaseDp
        assertEquals(item.x + unitX * offset, selected.centerX, 0.0001f)
        assertEquals(item.y + unitY * offset, selected.centerY, 0.0001f)
        assertEquals(1.2f, selected.scale, 0.0001f)
    }
}

// ==== 来源：logic/RadialMorePlateScaleTest.kt ====
class RadialMorePlateScaleTest {
    @Test
    fun `没有可用的占比时圆盘按满径画`() {
        assertEquals(1f, RadialMorePlateScale.of(emptyList()), 0f)
        assertEquals(1f, RadialMorePlateScale.of(listOf(0f, -1f)), 0f)
    }

    @Test
    fun `占比取中位数而不是平均值`() {
        assertEquals(0.8f, RadialMorePlateScale.of(listOf(0.2f, 0.8f, 1f)), 0f)
        assertEquals(0.8f, RadialMorePlateScale.of(listOf(0.7f, 0.8f)), 0.0001f)
    }

    @Test
    fun `占比过小时不低于下限`() {
        assertEquals(RadialMorePlateScale.MIN_SCALE, RadialMorePlateScale.of(listOf(0.3f)), 0f)
        assertEquals(1f, RadialMorePlateScale.of(listOf(1.5f)), 0f)
    }
}

// ==== 来源：logic/RadialSelectionTrackerTest.kt ====
/**
 * 选中跟踪的输出有三类：选中格、日志码、震动次数。
 * 三者都依赖读取时机，所以每一项都断言「有没有发生」而不是只看最终选中格。
 */
class RadialSelectionTrackerTest {
    private val logs = mutableListOf<String>()
    private var now = 1_000L
    private var ticks = 0
    private var cancels = 0
    private val tracker = RadialSelectionTracker(debug = { logs += it })
    private val layout =
        RadialGeometry.layout(
            side = CornerSide.Right,
            width = 400f,
            height = 800f,
            radius = 100f,
            itemCount = 3,
        )
    private val enterRadius = 50f

    private fun moveTo(x: Float, y: Float, settled: Boolean = true, progress: Float = 1f) =
        tracker.update(
            layout = layout,
            x = x,
            y = y,
            enterRadius = enterRadius,
            keepRadius = 0f,
            hitProgress = { progress },
            entrySettled = settled,
            labelOf = { if (it == 1) "日历" else null },
            nowUptimeMs = { now },
            onInwardCancel = { cancels++ },
            tick = { ticks++ },
        )

    private fun moveToCell(index: Int, settled: Boolean = true, progress: Float = 1f) {
        val center = layout.itemCenters[index]
        moveTo(center.x, center.y, settled, progress)
    }

    @Test
    fun `落在格子附近时选中并输出进入日志`() {
        moveToCell(1)

        assertEquals(1, tracker.selectedIndex)
        assertEquals(listOf("SYSTEM_HIT_ENTER_1_日历_DIST_0_ENTER_PX_50"), logs)
        assertEquals(1, ticks)
    }

    @Test
    fun `停在同一格不重复输出日志也不重复震动`() {
        moveToCell(1)
        val center = layout.itemCenters[1]
        moveTo(center.x + 1f, center.y)

        assertEquals(1, logs.size)
        assertEquals(1, ticks)
    }

    @Test
    fun `离开全部格子时清空选中并输出离开日志`() {
        moveToCell(1)
        val center = layout.itemCenters[1]
        val unitX = (center.x - layout.origin.x) / layout.radius
        val unitY = (center.y - layout.origin.y) / layout.radius
        moveTo(layout.origin.x + unitX * 160f, layout.origin.y + unitY * 160f)

        assertNull(tracker.selectedIndex)
        assertEquals("SYSTEM_HIT_LEAVE", logs.last())
        assertEquals(1, ticks)
    }

    @Test
    fun `入场未放行时换格不震动`() {
        moveToCell(0, settled = false)

        assertEquals(0, tracker.selectedIndex)
        assertEquals(0, ticks)
        assertTrue(logs.contains("SYSTEM_HIT_TICK_GATED_OPENING"))
    }

    @Test
    fun `震动按最小间隔节流`() {
        moveToCell(0)
        now += 79
        moveToCell(1)
        assertEquals(1, ticks)
        now += 1
        moveToCell(2)
        assertEquals(2, ticks)
    }

    @Test
    fun `到过外圈后回拉停留满时长则取消并清空选中`() {
        moveToCell(1)
        moveTo(390f, 790f)
        now += 180
        moveTo(390f, 790f)

        assertEquals(1, cancels)
        assertNull(tracker.selectedIndex)
        assertEquals("SYSTEM_HIT_CANCEL_INWARD", logs.last())
        assertEquals(1, ticks)
    }

    @Test
    fun `展开进度为零时命中圈收在底角不选格`() {
        moveToCell(1, progress = 0f)

        assertNull(tracker.selectedIndex)
        assertTrue(logs.isEmpty())
    }

    @Test
    fun `重置后回到未选中并重新开始回拉跟踪`() {
        moveToCell(1)
        tracker.reset()
        moveTo(390f, 790f)
        now += 1_000
        moveTo(390f, 790f)

        assertNull(tracker.selectedIndex)
        assertEquals(0, cancels)
    }

    @Test
    fun `空布局不产生任何输出`() {
        val empty =
            RadialGeometry.layout(
                side = CornerSide.Left,
                width = 400f,
                height = 800f,
                radius = 100f,
                itemCount = 0,
            )
        tracker.update(
            layout = empty,
            x = 10f,
            y = 790f,
            enterRadius = enterRadius,
            keepRadius = 0f,
            hitProgress = { 1f },
            entrySettled = true,
            labelOf = { null },
            nowUptimeMs = { now },
            onInwardCancel = { cancels++ },
            tick = { ticks++ },
        )

        assertNull(tracker.selectedIndex)
        assertTrue(logs.isEmpty())
        assertEquals(0, ticks)
    }
}

// ==== 来源：logic/RadialShimmerGeometryTest.kt ====
class RadialShimmerGeometryTest {
    private fun frame(angle: Float, ring: Float = 0.6f, alpha: Float = 0.8f) =
        RadialShimmerGeometry.frame(
            centerX = 100f,
            centerY = 200f,
            diameter = 44f,
            scale = 1.1f,
            itemPadding = 3.25f,
            ringProgress = ring,
            contentAlpha = alpha,
            shimmerAngleDegrees = angle,
            glowAlphaPercent = 18,
            glowRadiusPercent = 85,
            arcAlphaPercent = 55,
            arcWidthPercent = 90,
            arcGapPercent = 55,
        )

    /** 拆分前写在绘制循环里的算式，作为等价性对照。 */
    private fun reference(angle: Float, ring: Float, alpha: Float): FloatArray {
        val arcRadius = 44f / 2f + 3.25f * 1.1f * 55 / 100f
        val arcWidth = 3.25f * 1.1f * 90 / 100f
        val ringAlpha = ring * alpha
        val arcAlpha = ringAlpha * 55 / 100f
        val breath = 0.78f + 0.22f * sin(Math.toRadians(angle.toDouble()).toFloat())
        val headAngle = angle + 220f
        val radians = Math.toRadians(headAngle.toDouble())
        val starRadius = (arcWidth * 0.40f).coerceAtLeast(1.4f)
        return floatArrayOf(
            44f * 85 / 100f,
            18 / 100f,
            arcRadius,
            arcWidth,
            arcAlpha * 0.32f * breath,
            (arcWidth * 0.62f).coerceAtLeast(1.2f),
            arcAlpha,
            headAngle,
            100f + arcRadius * Math.cos(radians).toFloat(),
            200f + arcRadius * Math.sin(radians).toFloat(),
            starRadius,
            starRadius * 1.5f,
            arcAlpha * 0.55f,
        )
    }

    private fun assertSameFrame(expected: FloatArray, actual: RadialShimmerFrame) {
        val fields =
            listOf(
                actual.glowRadius,
                actual.glowAlpha,
                actual.arcRadius,
                actual.arcWidth,
                actual.ringAlpha,
                actual.ringStrokeWidth,
                actual.arcAlpha,
                actual.headAngleDegrees,
                actual.headX,
                actual.headY,
                actual.starRadius,
                actual.starGlowRadius,
                actual.starGlowAlpha,
            )
        fields.forEachIndexed { index, value -> assertEquals(expected[index], value, 0f) }
    }

    @Test
    fun `与拆分前的内联算式逐位一致`() {
        listOf(0f, 37.5f, 180f, 359.9f, 720f).forEach { angle ->
            listOf(0.05f, 0.5f, 1f).forEach { ring ->
                listOf(0.3f, 1f).forEach { alpha ->
                    assertSameFrame(reference(angle, ring, alpha), frame(angle, ring, alpha))
                }
            }
        }
    }

    @Test
    fun `星头位于光圈上相位加 220 度的位置`() {
        val zero = frame(0f)

        assertEquals(220f, zero.headAngleDegrees, 0f)
        assertEquals(100f + zero.arcRadius * Math.cos(Math.toRadians(220.0)).toFloat(), zero.headX, 0f)
    }

    @Test
    fun `光圈亮度随相位呼吸且始终为正`() {
        val dimmest = frame(270f).ringAlpha
        val brightest = frame(90f).ringAlpha

        assertTrue(dimmest > 0f)
        assertEquals(1f / 0.56f, brightest / dimmest, 0.0001f)
    }

    @Test
    fun `尾迹自星头身后铺开 220 度且越靠尾部越粗越淡`() {
        val head = 220f
        assertEquals(head - RadialMeteorTail.SWEEP_DEGREES, RadialMeteorTail.startAngle(head, RadialMeteorTail.SEGMENTS - 1), 0f)
        assertEquals(head + 0.6f, RadialMeteorTail.startAngle(head, 0) + RadialMeteorTail.sweepAngle(0), 0.0001f)

        val arcAlpha = 0.3f
        assertEquals(arcAlpha, RadialMeteorTail.alpha(arcAlpha, 0), 0f)
        for (step in 0 until RadialMeteorTail.SEGMENTS) {
            val next = step + 1
            if (next == RadialMeteorTail.SEGMENTS) break
            assertTrue(RadialMeteorTail.width(8f, next) >= RadialMeteorTail.width(8f, step))
            assertTrue(RadialMeteorTail.alpha(arcAlpha, next) <= RadialMeteorTail.alpha(arcAlpha, step))
        }
    }

    @Test
    fun `线宽不低于下限且不透明度过低的尾段不画`() {
        assertEquals(RadialShimmerGeometry.METEOR_MIN_WIDTH_PX, RadialMeteorTail.width(0.5f, 0), 0f)
        assertTrue(RadialMeteorTail.isHidden(0.01f))
        assertFalse(RadialMeteorTail.isHidden(0.02f))
    }
}

// ==== 来源：logic/RadialSlotsTest.kt ====
class RadialSlotsTest {
    @Test
    fun `格数含更多入口且隐藏后不计入`() {
        assertEquals(8, RadialSlots.count(7, hideMore = false))
        assertEquals(7, RadialSlots.count(7, hideMore = true))
        assertEquals(1, RadialSlots.count(0, hideMore = false))
        assertEquals(0, RadialSlots.count(0, hideMore = true))
    }

    @Test
    fun `空目录且隐藏更多入口时没有可画的格子但背景层除外`() {
        assertTrue(RadialSlots.isEmpty(0, backdropOnly = false))
        assertFalse(RadialSlots.isEmpty(0, backdropOnly = true))
        assertFalse(RadialSlots.isEmpty(1, backdropOnly = false))
    }

    @Test
    fun `空目录且隐藏更多入口时不允许呼出菜单`() {
        assertTrue(RadialSlots.hasMenuSlot(0, hideMore = false))
        assertTrue(RadialSlots.hasMenuSlot(1, hideMore = true))
        assertFalse(RadialSlots.hasMenuSlot(0, hideMore = true))
    }

    @Test
    fun `交给几何的格数夹在 1 到 8 之间`() {
        assertEquals(1, RadialSlots.fitted(0))
        assertEquals(5, RadialSlots.fitted(5))
        assertEquals(8, RadialSlots.fitted(12))
    }

    @Test
    fun `可用长度扣掉两侧让位且至少一像素`() {
        assertEquals(360f, RadialSlots.usableExtent(400, 20f, 20f), 0f)
        assertEquals(400f, RadialSlots.usableExtent(400, 0f, 0f), 0f)
        assertEquals(1f, RadialSlots.usableExtent(10, 8f, 8f), 0f)
    }
}
