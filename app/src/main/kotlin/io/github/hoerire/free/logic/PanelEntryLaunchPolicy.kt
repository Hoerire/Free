package io.github.hoerire.free.logic

/**
 * 「更多」面板应用条目点击的纯逻辑分流。
 *
 * ColorOS 15（侧边栏 15.5.7）的 EntryBean 用布尔 isCloned 表示分身、没有 mutiUserId；
 * 该版本的宿主点击回调进入 PageRoutUtils.startNormalApp 后会尝试厂商 zoom 入口，失败时
 * 默认回调是空实现，不会退回普通 startActivity，普通应用点了只会收起面板。
 * 因此旧布局下普通应用/快捷方式由模块按 EntryBean 字段显式拉起，工具仍走工具通道，
 * 分身保留宿主点击；现代布局（17）全部保留宿主原生点击。
 */
internal object PanelEntryLaunchPolicy {
    /** 结构判定：旧 EntryBean 有 isCloned、没有 mutiUserId（不按版本号/SDK 判断）。 */
    fun usesLegacyEntryLayout(entryFields: Map<String, String>): Boolean =
        "isCloned" in entryFields && "mutiUserId" !in entryFields

    /** 是否由模块自己显式拉起（不走宿主点击回调）。 */
    fun shouldLaunchSelf(
        legacyLayout: Boolean,
        isTool: Boolean,
        isClone: Boolean,
        hasEntry: Boolean,
    ): Boolean = legacyLayout && !isTool && !isClone && hasEntry
}
