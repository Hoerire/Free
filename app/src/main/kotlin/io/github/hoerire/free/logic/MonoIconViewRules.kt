package io.github.hoerire.free.logic

/**
 * 通知图标单色化的视图级判定（纯逻辑，不依赖 android.*，可在 JVM 单测验证）。
 *
 * 视图树、资源 id 与通知 key 的规则在 [NotificationIconScope]；本对象补充三类只依赖
 * 类名、标志位与颜色值的判定：视图类是否属于 StatusBarIconView 系、根视图是否属于
 * 锁屏 / 息屏显示、通知来源是否为系统应用，以及图标色是否可用。
 */
internal object MonoIconViewRules {
    /** 息屏显示图标行最多可转换的图标个数：第 6 个起系统画的是「…」。 */
    const val AOD_ICON_ROW_LIMIT = 6

    /** 系统 uid 上界（不含）：uid 低于它的应用视为系统应用。 */
    const val SYSTEM_UID_LIMIT = 10000

    /** 状态栏图标色尚未下发时的哨兵值。 */
    const val COLOR_UNSET = Int.MIN_VALUE

    /**
     * 息屏显示的图标颜色兜底顺序：息屏显示的图标颜色只落在这些字段上。
     *
     * mIconColor 是系统最后一次给图标设的 tint，最接近实际绘制颜色；
     * 其余三个分别是静态底板色、装饰色、底板色，按这个顺序退。
     */
    val COLOR_FIELDS: Array<String> =
        arrayOf("mIconColor", "mDrawableColor", "mDecorColor", "mStaticDrawableColor")

    /**
     * 视图类是否属于 StatusBarIconView 系。
     *
     * [classNames] 为视图自身及其各级父类的类名（到 View / ImageView 之前为止）；
     * StatIconView 等子类的类名里都带有 StatusBarIconView，任一级命中即算。
     */
    fun isStatusBarIconViewClass(classNames: List<String>): Boolean =
        classNames.any { it.contains("StatusBarIconView") }

    /**
     * 根视图是否属于锁屏 / 息屏显示。
     *
     * 息屏显示没有状态栏窗口，图标树挂在 KeyguardRootView 下；厂商也可能换成
     * 息屏显示自己的容器，所以按名字同时认这几类根。
     */
    fun isKeyguardRoot(rootClassName: String): Boolean =
        rootClassName.contains("KeyguardRootView") ||
            rootClassName.contains("KeyguardView") ||
            rootClassName.contains("KeyguardScene") ||
            rootClassName.lowercase().contains("aod")

    /**
     * 通知来源是否为系统应用：带有系统应用标志，或 uid 低于 [SYSTEM_UID_LIMIT]。
     * 两者都不满足按第三方应用处理。
     */
    fun isSystemSourceApp(hasSystemFlag: Boolean, uid: Int): Boolean =
        hasSystemFlag || uid < SYSTEM_UID_LIMIT

    /** 颜色的 alpha 通道非 0，可以作为图标色使用。 */
    fun hasAlpha(color: Int): Boolean = (color ushr 24) != 0

    /** 状态栏图标色已下发（不是 [COLOR_UNSET]）且 alpha 非 0。 */
    fun hasStatusBarColor(color: Int): Boolean = color != COLOR_UNSET && hasAlpha(color)

    /** 息屏显示图标行已画满：已显示的图标数达到 [AOD_ICON_ROW_LIMIT]。 */
    fun isAodIconRowFull(shownCount: Int): Boolean = shownCount >= AOD_ICON_ROW_LIMIT
}
