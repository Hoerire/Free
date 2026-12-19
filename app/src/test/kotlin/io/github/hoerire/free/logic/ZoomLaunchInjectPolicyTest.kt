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
import io.github.hoerire.free.logic.window.ZoomLaunchReason
import io.github.hoerire.free.logic.window.ZoomLaunchLog
import io.github.hoerire.free.logic.window.ZoomLaunchHost
import io.github.hoerire.free.logic.window.ZoomLaunchInjectPolicy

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
