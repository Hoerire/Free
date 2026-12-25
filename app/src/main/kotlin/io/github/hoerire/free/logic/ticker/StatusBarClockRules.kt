package io.github.hoerire.free.logic.ticker

// 状态栏时钟定位的纯规则：资源 id 顺序与类名/资源名判定，供四处时钟查找共用。

/**
 * 状态栏时钟定位规则（纯逻辑，不依赖 android.*，可在 JVM 单测验证）。
 *
 * 原四处实现（FluidCloudCapsuleLayoutHook、FluidCloudCapsuleSizingHook、FluidCloudCapsulePlaceholderHook、
 * StatusTicker）的资源 id 查找顺序有两处差异，合并后仍按调用方保留：
 * - [Priority.ANDROID_STATUS_BAR_CLOCK_FIRST]：原布局/尺寸/滚动通知的顺序
 *   （android status_bar_clock → systemui clock → systemui status_bar_clock → android elapsed）；
 * - [Priority.SYSTEM_UI_CLOCK_FIRST]：原占位避让钩子的顺序
 *   （systemui clock → systemui status_bar_clock → android status_bar_clock → android elapsed），
 *   它需要优先拿到 StatClock（app:id/clock）来读分钟区几何。
 *
 * 类名兜底统一为原尺寸/滚动通知的规则（类名以 Clock 结尾或含 .ClockController），
 * StatClock/Clock 都命中；资源名兜底沿用原滚动通知对 TextView 的 entryName 含 clock 判断。
 */
internal object StatusBarClockRules {
    enum class Priority {
        ANDROID_STATUS_BAR_CLOCK_FIRST,
        SYSTEM_UI_CLOCK_FIRST,
    }

    /** android status_bar_clock 优先（布局、尺寸、滚动通知原顺序）。 */
    val ANDROID_STATUS_BAR_CLOCK_FIRST_IDS: List<Pair<String, String>> =
        listOf(
            "status_bar_clock" to "android",
            "clock" to "com.android.systemui",
            "status_bar_clock" to "com.android.systemui",
            "status_bar_elapsed_time" to "android",
        )

    /** 系统界面 app:id/clock（StatClock）优先（占位避让钩子原顺序）。 */
    val SYSTEM_UI_CLOCK_FIRST_IDS: List<Pair<String, String>> =
        listOf(
            "clock" to "com.android.systemui",
            "status_bar_clock" to "com.android.systemui",
            "status_bar_clock" to "android",
            "status_bar_elapsed_time" to "android",
        )

    fun ids(priority: Priority): List<Pair<String, String>> =
        when (priority) {
            Priority.ANDROID_STATUS_BAR_CLOCK_FIRST -> ANDROID_STATUS_BAR_CLOCK_FIRST_IDS
            Priority.SYSTEM_UI_CLOCK_FIRST -> SYSTEM_UI_CLOCK_FIRST_IDS
        }

    /** 类名兜底：Clock 结尾或 ClockController 控制器。 */
    fun clockClassMatches(className: String): Boolean =
        className.endsWith("Clock") || className.contains(".ClockController")

    /** 资源名兜底：TextView 的资源条目名（忽略大小写）包含 clock。 */
    fun clockResourceNameMatches(entryName: String?): Boolean =
        entryName != null && entryName.lowercase().contains("clock")
}
