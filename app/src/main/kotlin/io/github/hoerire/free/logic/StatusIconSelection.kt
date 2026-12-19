package io.github.hoerire.free.logic

import io.github.hoerire.free.config.StatusIconOption

/**
 * 「隐藏图标」的选中判定：生效名单里的哪些选项作用到某个图标。
 *
 * 有两个选项不只管一项：
 * - 「状态栏」等于把其余所有项全选；
 * - 「信号」覆盖整套网络图标：数据网络（mobile / stacked_mobile）、WiFi、网络制式、上下行指示。
 *   WiFi 不单独成项；「网络制式」「网络指示」仍可单独勾选。
 */
internal object StatusIconSelection {
    /** 「信号」一次覆盖的整套网络图标。 */
    val SIGNAL_GROUP_KEYS: Set<String> =
        setOf(
            StatusIconOption.Signal.key,
            StatusIconSlotMatch.WIFI_KEY,
            StatusIconOption.NetworkType.key,
            StatusIconOption.NetworkActivity.key,
        )

    /** [key] 是否被 [hidden] 名单选中，含被「状态栏」或「信号」整组带上的情况。 */
    fun isSelected(hidden: Set<String>, key: String): Boolean {
        if (hidden.contains(key) || hidden.contains(StatusIconOption.StatusBar.key)) return true
        return hidden.contains(StatusIconOption.Signal.key) && key in SIGNAL_GROUP_KEYS
    }
}
