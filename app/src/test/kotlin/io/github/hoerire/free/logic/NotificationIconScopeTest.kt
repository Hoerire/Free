package io.github.hoerire.free.logic

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 单色通知图标作用域：只命中主状态栏通知区，通知中心/控制中心/通知架/系统图标都不命中。 */
class NotificationIconScopeTest {

    private val mainRoot = "com.android.systemui.statusbar.window.StatusBarWindowView"
    private val shadeRoot = "com.android.systemui.shade.NotificationShadeWindowView"

    @Test
    fun mainStatusBarNotificationIconMatches() {
        val ancestors =
            listOf(
                "com.android.systemui.statusbar.phone.PhoneStatusBarView",
                "android.widget.LinearLayout",
                "android.widget.FrameLayout",
                "com.android.systemui.statusbar.phone.NotificationIconContainer",
                "com.android.systemui.statusbar.StatusBarIconView",
            )
        val ids = listOf(null, null, "notification_icon_area", "notificationIcons", null)
        assertTrue(NotificationIconScope.isMainStatusBarRoot(mainRoot))
        assertTrue(
            NotificationIconScope.isMainStatusBarNotification(
                rootClassName = mainRoot,
                ancestorClassNames = ancestors,
                ancestorIds = ids,
                selfClassName = "com.android.systemui.statusbar.StatusBarIconView",
            )
        )
        // 只要 resource id 是 notificationIcons 或 notification_icon_area 都算主状态栏通知区
        assertTrue(
            NotificationIconScope.isMainStatusBarNotification(
                rootClassName = mainRoot,
                ancestorClassNames = listOf("com.android.systemui.statusbar.phone.NotificationIconContainer"),
                ancestorIds = listOf("notificationIcons"),
            )
        )
    }

    @Test
    fun realColorOs17MainStatusBarChainWithStartSideExceptHeadsUpLayoutMatches() {
        // 依据 ColorOS 17 SystemUI 资源 status_bar.xml：
        // PhoneStatusBarView → StartSideExceptHeadsUpLayout → LinearLayout →
        // AlphaOptimizedFrameLayout(id=notification_icon_area) →
        // NotificationIconContainer(id=notificationIcons) → StatusBarIconView。
        // StartSideExceptHeadsUpLayout 类名含 HeadsUp，但不能被当作 HeadsUp 面板排除。
        val ancestors =
            listOf(
                "com.android.systemui.statusbar.phone.PhoneStatusBarView",
                "android.widget.FrameLayout",
                "com.oplus.systemui.statusbar.widget.StartSideExceptHeadsUpLayout",
                "android.widget.LinearLayout",
                "com.android.systemui.statusbar.AlphaOptimizedFrameLayout",
                "com.android.systemui.statusbar.phone.NotificationIconContainer",
            )
        val ids = listOf(null, "status_bar_container", null, null, "notification_icon_area", "notificationIcons")
        assertFalse(
            "StartSideExceptHeadsUpLayout must not be treated as a panel",
            NotificationIconScope.isExcludedPanelClass(
                "com.oplus.systemui.statusbar.widget.StartSideExceptHeadsUpLayout",
            ),
        )
        assertTrue(
            NotificationIconScope.isMainStatusBarNotification(
                rootClassName = mainRoot,
                ancestorClassNames = ancestors,
                ancestorIds = ids,
                selfClassName = "com.android.systemui.statusbar.StatusBarIconView",
            ),
        )
    }

    @Test
    fun notificationCenterShelfIconDoesNotMatch() {
        assertFalse(NotificationIconScope.isMainStatusBarRoot(shadeRoot))
        assertFalse(
            NotificationIconScope.isMainStatusBarNotification(
                rootClassName = shadeRoot,
                ancestorClassNames =
                    listOf(
                        "com.android.systemui.shade.NotificationPanelView",
                        "com.android.systemui.statusbar.notification.stack.NotificationStackScrollLayout",
                        "com.android.systemui.statusbar.NotificationShelf",
                        "com.android.systemui.statusbar.notification.shelf.NotificationShelfIconContainer",
                    ),
                ancestorIds = listOf(null, null, null, "notificationIcons"),
                selfClassName = "com.android.systemui.statusbar.StatusBarIconView",
            )
        )
        // 即便根窗口/ID 被误判成主状态栏，通知架容器也必须被排除
        assertFalse(
            NotificationIconScope.isMainStatusBarNotification(
                rootClassName = mainRoot,
                ancestorClassNames =
                    listOf("com.android.systemui.statusbar.notification.shelf.NotificationShelfIconContainer"),
                ancestorIds = listOf("notificationIcons"),
            )
        )
        assertTrue(
            NotificationIconScope.isExcludedPanelClass(
                "com.android.systemui.statusbar.notification.shelf.NotificationShelfIconContainer"
            )
        )
    }

    @Test
    fun controlCenterAndQuickSettingsDoNotMatch() {
        assertFalse(
            NotificationIconScope.isMainStatusBarNotification(
                rootClassName = shadeRoot,
                ancestorClassNames =
                    listOf(
                        "com.android.systemui.shade.NotificationPanelView",
                        "com.android.systemui.qs.QSContainerImpl",
                        "com.android.systemui.qs.QuickSettingsContainerView",
                    ),
                ancestorIds = listOf(null, null, "notificationIcons"),
            )
        )
        assertFalse(
            NotificationIconScope.isMainStatusBarNotification(
                rootClassName = mainRoot,
                ancestorClassNames =
                    listOf(
                        "com.oplus.systemui.qs.OplusQuickStatusBarHeader",
                        "com.oplus.systemui.qs.OplusPanelViewPager",
                    ),
                ancestorIds = listOf("notificationIcons"),
            )
        )
        assertTrue(NotificationIconScope.isExcludedPanelClass("com.android.systemui.shade.NotificationShadeWindowView"))
        assertTrue(NotificationIconScope.isExcludedPanelClass("com.android.systemui.qs.QuickSettingsContainerView"))
    }

    @Test
    fun rightSideSystemIconsAndUnknownAreasDoNotMatch() {
        // 右侧信号/电池所在 StatusIconContainer 不在 notificationIcons / notification_icon_area 内
        assertFalse(
            NotificationIconScope.isMainStatusBarNotification(
                rootClassName = mainRoot,
                ancestorClassNames =
                    listOf(
                        "com.android.systemui.statusbar.phone.PhoneStatusBarView",
                        "com.android.systemui.statusbar.phone.EndSideContentLayout",
                        "com.android.systemui.statusbar.phone.StatusIconContainer",
                        "com.android.systemui.statusbar.pipeline.shared.ui.view.SingleBindableStatusBarIconView",
                    ),
                ancestorIds = listOf("status_bar", "statusIcons", null, "battery"),
                selfClassName = "com.android.systemui.statusbar.StatusBarIconView",
            )
        )
        // 主状态栏通知容器类名兜底：即使个别机型取不到资源 id 名，仍能命中真实主状态栏图标
        assertTrue(
            NotificationIconScope.isMainStatusBarNotification(
                rootClassName = mainRoot,
                ancestorClassNames = listOf("com.android.systemui.statusbar.phone.NotificationIconContainer"),
                ancestorIds = listOf(null),
            )
        )
        // 其它未知容器、且没有通知区 id 的不放行
        assertFalse(
            NotificationIconScope.isMainStatusBarNotification(
                rootClassName = mainRoot,
                ancestorClassNames = listOf("android.widget.FrameLayout"),
                ancestorIds = listOf(null),
            )
        )
        // AOD/锁屏根不是主状态栏窗口
        assertFalse(NotificationIconScope.isMainStatusBarRoot("com.android.systemui.keyguard.ui.view.KeyguardRootView"))
    }

    @Test
    fun keyguardAndAodKeepExistingRule() {
        assertTrue(NotificationIconScope.isKeyguardNotification(true, "android.widget.ImageView"))
        assertTrue(
            NotificationIconScope.isKeyguardNotification(
                false,
                "com.android.systemui.statusbar.StatusBarIconView",
            )
        )
        assertFalse(NotificationIconScope.isKeyguardNotification(false, "android.widget.ImageView"))
    }
}
