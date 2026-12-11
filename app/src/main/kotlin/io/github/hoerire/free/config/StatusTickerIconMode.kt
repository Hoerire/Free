package io.github.hoerire.free.config

/**
 * 滚动通知左侧图标怎么来。
 *
 * 只有两个选项，存储值属于已发布配置格式，不要改作其他含义：
 * 1. [FollowSystem]（0）：用通知自带的小图标（默认）；
 * 2. [Monochrome]（1）：复用「系统增强 → 单色通知」那套取图，把图标压成单色字形。
 *
 * 注意：单色图标走的是同一份取图逻辑，**但不看「单色通知」的开关**——
 * 那边关掉不影响这里，滚动通知要单色就单色。
 */
internal enum class StatusTickerIconMode(val storedValue: Int) {
    /** 跟随系统：直接用通知的小图标。 */
    FollowSystem(0),

    /** 单色图标：与「单色通知」同一套取图。 */
    Monochrome(1),
    ;

    companion object {
        fun fromStoredValue(value: Int): StatusTickerIconMode =
            entries.firstOrNull { it.storedValue == value } ?: FollowSystem
    }
}
