package io.github.hoerire.free.logic

/**
 * 「更多」面板条目启动顺序的纯逻辑：工具通道与按 EntryBean 启动谁先，以及旧 EntryBean 布局下分身的识别。
 *
 * 每个入口是否执行成功只有执行后才知道，因此这里只决定调用次序：宿主读取与启动动作由调用方以 lambda 提供，
 * 前一个入口执行成功时，后面的入口不再执行。
 */
internal object AllAppsEntryLaunchPolicy {
    /**
     * 显示行分发的兜底顺序：工具先走工具通道，其余条目先按 EntryBean 启动。
     * 工具不在系统的应用表里，按 EntryBean 启动找不到入口；其余条目按 EntryBean 才能落到用户点的那一项。
     *
     * @param alias 条目的工具别名；为 null 或为空时不走工具通道。
     * @return 是否有入口执行成功。
     */
    fun dispatchFallback(
        alias: String?,
        isTool: Boolean,
        launchTool: (String) -> Boolean,
        launchBean: () -> Boolean,
    ): Boolean {
        val tryTool = { alias != null && alias.isNotEmpty() && launchTool(alias) }
        return if (isTool) tryTool() || launchBean() else launchBean() || tryTool()
    }

    /**
     * 直接拉起一个条目：有别名时先走工具通道，工具通道没有执行成功时输出一次诊断，再按 EntryBean 启动。
     *
     * @param onToolMissed 工具通道没有承接这次点击时的诊断；只在按 EntryBean 启动之前调用，至多一次。
     * @return 是否有入口执行成功。
     */
    fun launchEntry(
        alias: String?,
        onToolMissed: () -> Unit,
        launchTool: (String) -> Boolean,
        launchBean: () -> Boolean,
    ): Boolean {
        if (alias != null && alias.isNotEmpty() && launchTool(alias)) return true
        onToolMissed()
        return launchBean()
    }

    /** 旧 EntryBean 布局下的启动判定结果。 */
    data class LegacyDecision(
        /** 是否为分身；旧布局用布尔 isCloned 表示分身。 */
        val clone: Boolean,
        /** 是否由模块侧按 EntryBean 显式拉起；判断见 [PanelEntryLaunchPolicy.shouldLaunchSelf]。 */
        val launchSelf: Boolean,
        /** 分身保留宿主点击时是否需要输出诊断；只在旧布局且为分身时为 true。 */
        val cloneUsesHostClick: Boolean,
    )

    /**
     * 旧 EntryBean 布局下的启动判定：先识别分身，再决定是否由模块侧显式拉起。
     *
     * @param isCloned 读取 EntryBean 的 isCloned 字段；只在旧布局下调用，现代布局不读取该字段。
     * @param hasEntry 是否取到 EntryBean。
     */
    fun legacyDecision(
        legacyLayout: Boolean,
        isTool: Boolean,
        isCloned: () -> Boolean?,
        hasEntry: Boolean,
    ): LegacyDecision {
        val clone = legacyLayout && isCloned() == true
        return LegacyDecision(
            clone = clone,
            launchSelf = PanelEntryLaunchPolicy.shouldLaunchSelf(legacyLayout, isTool, clone, hasEntry),
            cloneUsesHostClick = legacyLayout && clone,
        )
    }
}
