package io.github.hoerire.free.logic

/**
 * 单色通知图标的作用域判定（纯 JVM，可在单测里直接覆盖）。
 *
 * 只允许主状态栏窗口（StatusBarWindowView）里、位于 notificationIcons /
 * notification_icon_area 子树内的通知小图标；通知中心 / 控制中心的
 * NotificationShade / NotificationPanel / NotificationShelfIconContainer /
 * QuickSettings 等一律排除，右侧系统图标也不在 notification_icon_area 子树里。
 *
 * 判据只依赖类名与资源 id 名，方便在单测里复现各种窗口/容器组合。
 */
internal object NotificationIconScope {
    /** 主状态栏通知图标容器：ColorOS 17 是 com.android.systemui.statusbar.phone.NotificationIconContainer。 */
    private const val MAIN_ICON_CONTAINER = "com.android.systemui.statusbar.phone.NotificationIconContainer"

    private val PANEL_MARKERS: List<String> =
        listOf(
            "NotificationShade",
            "NotificationPanel",
            "NotificationShelf",
            "ShelfIconContainer",
            "NotificationStack",
            "QuickSettings",
            "ControlCenter",
            "QsPanel",
            "OplusPanel",
            // 注意：不能把 "HeadsUp" 当面板标记——ColorOS 17 主状态栏通知区的祖先链里
            // 有 com.oplus.systemui.statusbar.widget.StartSideExceptHeadsUpLayout
            // （status_bar_left_side），会把整个主状态栏通知图标误排除。
            "Keyguard",
            "Aod",
        )

    /** 主状态栏窗口根：StatusBarWindowView，但排除 NotificationShadeWindowView 等。 */
    fun isMainStatusBarRoot(rootClassName: String?): Boolean {
        if (rootClassName == null) return false
        return rootClassName.contains("StatusBarWindowView") &&
            !rootClassName.contains("NotificationShade")
    }

    fun isNotificationAreaId(idName: String?): Boolean =
        idName == "notificationIcons" || idName == "notification_icon_area"

    fun isExcludedPanelClass(className: String?): Boolean {
        if (className == null) return false
        return PANEL_MARKERS.any { className.contains(it) }
    }

    /**
     * 非锁屏主状态栏通知图标：
     * - 根必须是 StatusBarWindowView（通知中心/控制中心的 NotificationShadeWindowView 不算）；
     * - 父链必须出现 notificationIcons 或 notification_icon_area（只按资源 id 名匹配）；
     * - 父链/自身不能属于通知中心、控制中心、通知架、锁屏/AOD 等面板容器。
     */
    fun isMainStatusBarNotification(
        rootClassName: String?,
        ancestorClassNames: List<String>,
        ancestorIds: List<String?>,
        selfClassName: String? = null,
    ): Boolean {
        if (!isMainStatusBarRoot(rootClassName)) return false
        if (isExcludedPanelClass(selfClassName)) return false
        if (ancestorClassNames.any { isExcludedPanelClass(it) }) return false
        // 资源 id 名是首选；若个别机型上 getResourceEntryName 取不到名字，仍可用主状态栏
        // 专属容器类名兜底（通知架的 NotificationShelfIconContainer 与面板容器都已被排除）。
        return ancestorIds.any { isNotificationAreaId(it) } ||
            ancestorClassNames.any { it == MAIN_ICON_CONTAINER }
    }

    /**
     * 锁屏/AOD 通知图标：沿用现有判定，钥匙屏根下的通知区域或 StatusBarIconView。
     * 锁屏/AOD 不走「主状态栏」的展开面板排除规则，AOD 由独立开关控制。
     */
    fun isKeyguardNotification(inArea: Boolean, selfClassName: String?): Boolean =
        inArea || selfClassName?.contains("StatusBarIconView") == true
}
