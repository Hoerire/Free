package io.github.hoerire.free.logic

import io.github.hoerire.free.config.StatusIconOption

/**
 * 「隐藏图标」二级页的联动与名单写回规则（纯逻辑）。
 *
 * 页内各行只反映自己保存的勾选，「信号」已隐藏时再把同组的网络图标显示为已隐藏。
 * 这里不沿用 [StatusIconSelection.isSelected]：那边「状态栏」等于全选，
 * 带入本页会让只勾选「状态栏」时其余各行一并显示为已隐藏，与页内保存的逐项勾选不一致。
 */
internal object SystemEnhanceHiddenIcons {

    /** [option] 是否因「信号」已隐藏而显示为已隐藏：「信号」自身与同组之外的图标不受连带。 */
    fun impliedBySignal(signalHidden: Boolean, option: StatusIconOption): Boolean =
        signalHidden && option != StatusIconOption.Signal && option in StatusIconOption.SIGNAL_GROUP

    /**
     * 拨动 [key] 之后的隐藏名单。
     *
     * 隐藏时名单里已有同名项则不重复追加；返回值去掉每项的首尾空白并按首次出现的顺序去重，
     * 入口摘要显示的个数即这份名单的项数。
     */
    fun toggled(hidden: List<String>, key: String, hide: Boolean): List<String> {
        val next = hidden.toMutableList()
        if (hide) {
            if (!next.contains(key)) next.add(key)
        } else {
            next.remove(key)
        }
        return next.map { it.trim() }.distinct()
    }
}
