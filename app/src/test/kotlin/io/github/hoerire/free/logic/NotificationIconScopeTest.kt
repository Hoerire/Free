package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.icon.MonoIconViewRules
import io.github.hoerire.free.logic.icon.NotificationIconScope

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
    fun statusBarIconViewWithBoundNotificationMatchesWithoutKnownContainerId() {
        // ColorOS 17 的通知图标视图（StatIconView 继承 StatusBarIconView）即使换了容器 id /
        // 布局类名，只要仍在主状态栏根下且已绑定通知，就必须命中（修复新版本漏覆盖）。
        val ancestors =
            listOf(
                "com.android.systemui.statusbar.phone.PhoneStatusBarView",
                "android.widget.LinearLayout",
                "com.oplus.systemui.statusbar.widget.OplusNotificationIconHost",
            )
        assertTrue(
            NotificationIconScope.isMainStatusBarNotification(
                rootClassName = mainRoot,
                ancestorClassNames = ancestors,
                ancestorIds = listOf(null, null, "new_notification_container"),
                selfClassName = "com.oplus.systemui.statusbar.widget.StatIconView",
                hasNotification = true,
                notificationIconView = true,
            )
        )
        // 没有绑定通知（系统图标 / 动态图标 / 普通 ImageView）不走这条捷径
        assertFalse(
            NotificationIconScope.isMainStatusBarNotification(
                rootClassName = mainRoot,
                ancestorClassNames = ancestors,
                ancestorIds = listOf(null, null, "new_notification_container"),
                selfClassName = "com.oplus.systemui.statusbar.widget.StatIconView",
                hasNotification = false,
                notificationIconView = true,
            )
        )
        // 即使带通知，只要在通知中心/面板/锁屏根下仍然排除（只改主状态栏）
        assertFalse(
            NotificationIconScope.isMainStatusBarNotification(
                rootClassName = shadeRoot,
                ancestorClassNames = listOf("com.android.systemui.shade.NotificationPanelView"),
                ancestorIds = listOf(null),
                selfClassName = "com.oplus.systemui.statusbar.widget.StatIconView",
                hasNotification = true,
                notificationIconView = true,
            )
        )
        assertFalse(
            NotificationIconScope.isMainStatusBarNotification(
                rootClassName = mainRoot,
                ancestorClassNames = listOf("com.android.systemui.shade.NotificationPanelView"),
                ancestorIds = listOf(null),
                selfClassName = "com.oplus.systemui.statusbar.widget.StatIconView",
                hasNotification = true,
                notificationIconView = true,
            )
        )
        assertFalse(
            NotificationIconScope.isMainStatusBarNotification(
                rootClassName = mainRoot,
                ancestorClassNames = listOf("com.android.systemui.keyguard.KeyguardRootView"),
                ancestorIds = listOf(null),
                selfClassName = "com.android.systemui.statusbar.StatusBarIconView",
                hasNotification = true,
                notificationIconView = true,
            )
        )
    }

    @Test
    fun notificationIconsIdAndContainerSubclassesMatch() {
        assertTrue(NotificationIconScope.isNotificationAreaId("notification_icons"))
        assertTrue(
            NotificationIconScope.isMainStatusBarNotification(
                rootClassName = mainRoot,
                ancestorClassNames = listOf("android.widget.FrameLayout"),
                ancestorIds = listOf("notification_icons"),
                selfClassName = "android.widget.ImageView",
            )
        )
        // 厂商子类容器（名称以 NotificationIconContainer 结尾）也命中
        assertTrue(
            NotificationIconScope.isMainStatusBarNotification(
                rootClassName = mainRoot,
                ancestorClassNames = listOf("com.oplus.systemui.statusbar.OplusNotificationIconContainer"),
                ancestorIds = listOf(null),
                selfClassName = "android.widget.ImageView",
            )
        )
        // Fake 容器 / 通知架容器不因类名后缀被误放行
        assertFalse(NotificationIconScope.isMainIconContainerClass("com.android.systemui.statusbar.FakeNotificationIconContainer"))
        assertFalse(
            NotificationIconScope.isMainStatusBarNotification(
                rootClassName = mainRoot,
                ancestorClassNames = listOf("com.android.systemui.statusbar.FakeNotificationIconContainer"),
                ancestorIds = listOf(null),
                selfClassName = "android.widget.ImageView",
            )
        )
    }

    @Test
    fun packageFromSlotParsesNotificationKeyAndPackagePrefix() {
        assertEquals(
            "com.tencent.mm",
            NotificationIconScope.packageFromSlot("0|com.tencent.mm|-746636409|null|10393"),
        )
        assertEquals("android", NotificationIconScope.packageFromSlot("0|android|2000|null|1000"))
        assertEquals(
            "com.xunmeng.pinduoduo",
            NotificationIconScope.packageFromSlot("com.xunmeng.pinduoduo|123|null|0"),
        )
        assertEquals(
            "com.tencent.mobileqq",
            NotificationIconScope.packageFromSlot("0|com.tencent.mobileqq|513|null|10395"),
        )
        // 系统图标 slot 没有包名形态，不解析（避免误当通知图标包名）
        org.junit.Assert.assertNull(NotificationIconScope.packageFromSlot("wifi"))
        org.junit.Assert.assertNull(NotificationIconScope.packageFromSlot("mobile"))
        org.junit.Assert.assertNull(NotificationIconScope.packageFromSlot(null))
        org.junit.Assert.assertNull(NotificationIconScope.packageFromSlot(""))
        org.junit.Assert.assertNull(NotificationIconScope.packageFromSlot("0|null|null|null|0"))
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

    @Test
    fun crossRootMigrationSwitchesFromStatusBarToKeyguardOrAod() {
        // 同一个通知图标视图可能从主状态栏根迁到锁屏 / 息屏显示根（ColorOS 17 跨根迁移）：
        // 迁移后不再是主状态栏根，改由锁屏/AOD 根判定与独立开关接管。
        assertTrue(NotificationIconScope.isMainStatusBarRoot(mainRoot))
        assertFalse(MonoIconViewRules.isKeyguardRoot(mainRoot))
        for (root in listOf(
            "com.android.systemui.keyguard.ui.view.KeyguardRootView",
            "com.oplus.systemui.aod.AodRootView",
        )) {
            assertFalse(NotificationIconScope.isMainStatusBarRoot(root))
            assertTrue(MonoIconViewRules.isKeyguardRoot(root))
            // 即使旧父链仍是主状态栏的通知容器形态，锁屏/AOD 根也不走主状态栏放行
            assertFalse(
                NotificationIconScope.isMainStatusBarNotification(
                    rootClassName = root,
                    ancestorClassNames =
                        listOf("com.android.systemui.statusbar.phone.NotificationIconContainer"),
                    ancestorIds = listOf("notificationIcons"),
                    selfClassName = "com.android.systemui.statusbar.StatusBarIconView",
                    hasNotification = true,
                    notificationIconView = true,
                )
            )
        }
    }
}
