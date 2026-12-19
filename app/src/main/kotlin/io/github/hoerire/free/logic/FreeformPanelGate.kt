package io.github.hoerire.free.logic

/** 「更多」面板不能打开的原因。 */
internal sealed interface FreeformPanelBlock {
    /** 模块已停用。 */
    data object ModuleOff : FreeformPanelBlock

    /** 屏幕上已有菜单或背景层；只在要求屏幕上没有浮层的路径上判定。 */
    data object OverlayPresent : FreeformPanelBlock

    /** 已有面板会话在走（原生面板还没关干净）。 */
    data object PanelBusy : FreeformPanelBlock

    /** 手势环境不允许；[reason] 是手势环境给出的具体原因。 */
    data class Environment(val reason: String) : FreeformPanelBlock

    /** 触发通道的诊断日志码里使用的原因取值。 */
    val reasonCode: String
        get() =
            when (this) {
                ModuleOff -> "MODULE_OFF"
                OverlayPresent -> "OVERLAY_PRESENT"
                PanelBusy -> "PANEL_BUSY"
                is Environment -> "ENV_" + reason
            }
}

/**
 * 打开「更多」面板的门禁。
 *
 * 已有面板会话在走时不再排队：宿主会直接拒绝打开，刚建的背景层会留成一层收不掉的空窗口。
 * 两个入口的判定内容相同、顺序不同：触发通道在指针流上同步判定，先排除屏幕上已有浮层；
 * 打开入口在动作投递到主线程之后复核，先复核手势环境。原因取值在两个入口中保持一致。
 */
internal object FreeformPanelGate {
    /**
     * 触发通道的前置校验（返回手势下拉、桌面返回手势与桌面手势）。
     *
     * @param requireNoOverlay 桌面路径要求屏幕上没有菜单或背景层：命中当帧先确认，
     *   避免执行到真正开面板时才发现被拦下（桌面手势被拦下时不抢流）。
     */
    fun triggerBlock(
        moduleEnabled: Boolean,
        requireNoOverlay: Boolean,
        overlayPresent: Boolean,
        panelBusy: Boolean,
        environmentBlock: () -> FreeformPanelBlock?,
    ): FreeformPanelBlock? {
        if (!moduleEnabled) return FreeformPanelBlock.ModuleOff
        if (requireNoOverlay && overlayPresent) return FreeformPanelBlock.OverlayPresent
        if (panelBusy) return FreeformPanelBlock.PanelBusy
        return environmentBlock()
    }

    /** 真正打开面板前的复核：先看手势环境，再看屏幕上是否已有浮层。 */
    fun openBlock(
        moduleEnabled: Boolean,
        requireNoOverlay: Boolean,
        overlayPresent: Boolean,
        panelBusy: Boolean,
        environmentBlock: () -> FreeformPanelBlock?,
    ): FreeformPanelBlock? {
        if (!moduleEnabled) return FreeformPanelBlock.ModuleOff
        environmentBlock()?.let { return it }
        if (requireNoOverlay && overlayPresent) return FreeformPanelBlock.OverlayPresent
        if (panelBusy) return FreeformPanelBlock.PanelBusy
        return null
    }
}
