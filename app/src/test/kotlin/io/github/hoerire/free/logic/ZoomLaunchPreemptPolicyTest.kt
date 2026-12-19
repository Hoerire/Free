package io.github.hoerire.free.logic

import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.config.ZoomScenario
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.window.ZoomLaunchRequest
import io.github.hoerire.free.logic.window.ZoomLaunchNoticeScene
import io.github.hoerire.free.logic.window.ZoomLaunchLog
import io.github.hoerire.free.logic.window.ZoomLaunchHost
import io.github.hoerire.free.logic.window.ZoomLaunchInjectMemory
import io.github.hoerire.free.logic.window.ZoomLaunchPreempt
import io.github.hoerire.free.logic.window.ZoomLaunchPreemptPolicy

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
