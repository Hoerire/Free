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
        idName == "notificationIcons" ||
            idName == "notification_icon_area" ||
            // ColorOS 资源里还存在 notification_icons（某些布局变体/主题包裹）；
            // 面板/锁屏里的同名容器仍由根与面板类名排除规则挡住。
            idName == "notification_icons"

    /** 主状态栏通知图标容器类（含厂商子类/包装，如 OplusNotificationIconContainer）。 */
    fun isMainIconContainerClass(className: String?): Boolean {
        if (className == null) return false
        if (className == MAIN_ICON_CONTAINER) return true
        return className.endsWith("NotificationIconContainer") &&
            !className.contains("Fake") &&
            !isExcludedPanelClass(className)
    }

    fun isExcludedPanelClass(className: String?): Boolean {
        if (className == null) return false
        return PANEL_MARKERS.any { className.contains(it) }
    }

    /**
     * 非锁屏主状态栏通知图标：
     * - 根必须是 StatusBarWindowView（通知中心/控制中心的 NotificationShadeWindowView 不算）；
     * - 父链/自身不能属于通知中心、控制中心、通知架、锁屏/AOD 等面板容器；
     * - 命中任一即可：
     *   a. 是 StatusBarIconView 系图标视图且已绑定 StatusBarNotification（ColorOS 17 的
     *      StatIconView 等；不再依赖具体容器 id 名，兼容新布局/换容器/深层包装）；
     *   b. 父链出现 notificationIcons / notification_icon_area / notification_icons 等通知区 id；
     *   c. 父链出现主状态栏通知图标容器类（NotificationIconContainer 及其子类）。
     */
    fun isMainStatusBarNotification(
        rootClassName: String?,
        ancestorClassNames: List<String>,
        ancestorIds: List<String?>,
        selfClassName: String? = null,
        hasNotification: Boolean = false,
        notificationIconView: Boolean = false,
    ): Boolean {
        if (!isMainStatusBarRoot(rootClassName)) return false
        if (isExcludedPanelClass(selfClassName)) return false
        if (ancestorClassNames.any { isExcludedPanelClass(it) }) return false
        if (hasNotification && notificationIconView) return true
        // 资源 id 名是首选；若个别机型上 getResourceEntryName 取不到名字，仍可用主状态栏
        // 专属容器类名兜底（通知架的 NotificationShelfIconContainer 与面板容器都已被排除）。
        return ancestorIds.any { isNotificationAreaId(it) } ||
            ancestorClassNames.any { isMainIconContainerClass(it) }
    }

    /**
     * 从 StatusBarIconView 的 mSlot 推断通知包名（通知对象取不到时的兜底）。
     *
     * 兼容两种格式：
     * - 通知 key：`0|com.tencent.mm|-746636409|null|10393` → 取其中形如包名的段；
     * - 包名前缀：`com.tencent.mm|...` 或 `android` → 取第一段。
     * 系统图标 slot（wifi / mobile / battery 等）没有包名形态，返回 null，
     * 避免把系统图标误当通知图标解析成错误包名。
     */
    fun packageFromSlot(slot: String?): String? {
        if (slot.isNullOrEmpty()) return null
        val segments = slot.split('|')
        return segments.firstOrNull { segment ->
            segment == "android" ||
                (segment.contains('.') && !segment.startsWith("g:") && !segment.contains(':'))
        }
    }

    /**
     * 锁屏/AOD 通知图标：沿用现有判定，钥匙屏根下的通知区域或 StatusBarIconView。
     * 锁屏/AOD 不走「主状态栏」的展开面板排除规则，AOD 由独立开关控制。
     */
    fun isKeyguardNotification(inArea: Boolean, selfClassName: String?): Boolean =
        inArea || selfClassName?.contains("StatusBarIconView") == true
}
