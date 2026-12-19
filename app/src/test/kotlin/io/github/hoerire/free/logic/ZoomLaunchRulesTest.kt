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
import io.github.hoerire.free.logic.window.ZoomLaunchNoticeSteps
import io.github.hoerire.free.logic.window.ZoomLaunchRules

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
