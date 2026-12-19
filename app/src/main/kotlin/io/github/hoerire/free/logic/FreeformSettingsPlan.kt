package io.github.hoerire.free.logic

import io.github.hoerire.free.config.ModuleSettingsSnapshot

/**
 * 一次设置变更要执行的联动，由 [FreeformSettingsPlanPolicy] 按新旧设置快照算出。
 *
 * 只描述「做不做」，执行顺序与执行方式仍由协调器负责。
 */
internal data class FreeformSettingsPlan(
    /** 清掉「更多」面板的回退冷却。 */
    val resetPanelFallback: Boolean,

    /** 菜单链路按「重新开始」处理：面板触发链从关到开，或输入通道尚未注册。 */
    val resuming: Boolean,

    /** 输入监视器需要保持注册。 */
    val monitorActive: Boolean,

    /** 向侧边栏进程重新解析菜单条目（工具 / 快捷方式 / 分身）。 */
    val refreshSidebarEntries: Boolean,

    /** 重新生成应用目录。 */
    val refreshCatalog: Boolean,

    /** 生成目录时重读应用列表。 */
    val reloadCatalogApps: Boolean,

    /** 收掉菜单浮层：模块停用，或底角手势关闭且浮层没有在承载「更多」面板。 */
    val teardownMenu: Boolean,
)

/**
 * 设置变更联动的决策。
 *
 * 输入监视器不只服务底角手势：桌面手势、返回手势的桌面支持与迷你窗长按静音都挂在同一条
 * 指针流上。任一消费者需要就保持注册；底角手势关闭时不得一并拆除，
 * 否则其余消费者再也收不到事件。这里不看手势环境：环境判定分两层（角区判定与指针处理
 * 都会拒绝），按环境决定是否注销时，一次暂时的环境拒绝就会让监视器被拆掉且无人重建。
 */
internal object FreeformSettingsPlanPolicy {
    /**
     * @param pointerRegistered 输入通道当前是否已注册。
     * @param colorOs17OrNewer 宿主是否为 ColorOS 17 及以上：只有它能够单独支撑输入监视器。
     * @param catalogMatchesSettings 当前目录快照是否与新设置一致。
     * @param catalogEmpty 目录快照里两侧分组都没有应用。
     * @param hasSidebarPins 任一分组里有需要向侧边栏进程解析的条目。
     * @param hostingPanel 浮层正在承载「更多」面板。
     */
    fun decide(
        previous: ModuleSettingsSnapshot,
        settings: ModuleSettingsSnapshot,
        pointerRegistered: Boolean,
        colorOs17OrNewer: Boolean,
        catalogMatchesSettings: Boolean,
        catalogEmpty: Boolean,
        hasSidebarPins: Boolean,
        hostingPanel: Boolean,
    ): FreeformSettingsPlan {
        val selectionChanged =
            settings.pinsSaved != previous.pinsSaved ||
                settings.pinnedTargets != previous.pinnedTargets ||
                settings.alternatePinnedTargets != previous.alternatePinnedTargets
        // 面板触发链从关到开也算「重新开始」：目录可能在这期间过期，按恢复处理刷新一次。
        val panelResumed = settings.morePanelTriggerActive && !previous.morePanelTriggerActive
        val panelSettingsChanged =
            settings.panelDataSource != previous.panelDataSource ||
                settings.panelHiddenPackages != previous.panelHiddenPackages
        val resuming = panelResumed || !pointerRegistered
        val reloadCatalogApps = resuming || selectionChanged || catalogEmpty
        return FreeformSettingsPlan(
            // 数据来源或过滤变化时清掉回退冷却：切到系统原生后应立刻按新来源尝试，不残留旧回退。
            resetPanelFallback = !settings.enabled || panelResumed || panelSettingsChanged,
            resuming = resuming,
            monitorActive =
                settings.systemInputMonitorActive &&
                    (colorOs17OrNewer ||
                        settings.cornerInteractionActive ||
                        settings.desktopSwipePanelEffective ||
                        settings.longPressMuteEffective),
            refreshSidebarEntries =
                settings.morePanelTriggerActive && (resuming || selectionChanged) && hasSidebarPins,
            refreshCatalog =
                settings.morePanelTriggerActive &&
                    (reloadCatalogApps || !catalogMatchesSettings),
            reloadCatalogApps = reloadCatalogApps,
            teardownMenu = !settings.enabled || (!settings.cornerInteractionActive && !hostingPanel),
        )
    }
}
