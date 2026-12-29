package io.github.hoerire.free.logic.window

/**
 * 灵动窗口与贴边白条（系统贴边浮标）的显隐判定与日志码（纯逻辑，可单测）。
 *
 * 需求：
 * - 灵动窗口显示期间（含收起动画未结束）隐藏贴边白条，避免 2314 浮标压在 2038 面板上；
 * - 面板收起完成后恢复白条（除非灵动窗口仍无内容）；
 * - 灵动窗口开启但当前没有可显示的卡片/贴边浮标列表为空时，不展示贴边白条；
 * - 灵动窗口关闭时不干预贴边白条。
 */
internal object FloatPanelBarVisibilityRules {
    const val HIDE_CODE = "FLOAT_PANEL_HIDE_EDGE_BAR"
    const val RESTORE_CODE = "FLOAT_PANEL_RESTORE_EDGE_BAR"
    const val EMPTY_KEEP_HIDDEN_CODE = "FLOAT_PANEL_EDGE_BAR_EMPTY_KEEP_HIDDEN"

    const val SIDE_LEFT = 0
    const val SIDE_RIGHT = 1

    /** 恢复失败时的兜底重试次数与间隔：浮标视图可能在转场/重建中短暂未附着。 */
    const val MAX_RESTORE_ATTEMPTS = 4
    const val RESTORE_RETRY_DELAY_MS = 120L

    /** 侧别：0 = 左侧，其余（含未知/null）= 右侧。 */
    fun normalizeSide(side: Int?): Int = if (side == SIDE_LEFT) SIDE_LEFT else SIDE_RIGHT

    /** 是否需要隐藏贴边白条：面板会话进行中，或灵动窗口开启但没有可展示内容。 */
    fun shouldHide(
        panelActive: Boolean,
        featureEnabled: Boolean,
        contentAvailable: Boolean,
    ): Boolean = panelActive || (featureEnabled && !contentAvailable)

    /** 隐藏日志后缀：面板优先记 _panel，空内容触发的隐藏记 _empty。 */
    fun hideDetail(
        panelActive: Boolean,
        featureEnabled: Boolean,
        contentAvailable: Boolean,
    ): String =
        when {
            panelActive -> "_panel"
            featureEnabled && !contentAvailable -> "_empty"
            else -> ""
        }

    /** 恢复日志后缀：有内容恢复记 _content，面板开关关闭恢复记 _feature_off。 */
    fun restoreDetail(featureEnabled: Boolean, contentAvailable: Boolean): String =
        when {
            featureEnabled && contentAvailable -> "_content"
            else -> "_feature_off"
        }

    /**
     * 系统在子模式/禅模式/贴边应用已在前台时自己会隐藏浮标；
     * 这些条件成立时恢复路径不强行显示，交给系统条件解除后的原流程。
     */
    fun canRestoreWhileSpecHidden(
        inChildMode: Boolean,
        inZenMode: Boolean,
        packageShowOnFront: Boolean,
    ): Boolean = !inChildMode && !inZenMode && !packageShowOnFront

    fun hideCode(side: Int?, detail: String = ""): String =
        HIDE_CODE + "_side" + normalizeSide(side) + detail

    fun restoreCode(side: Int?, detail: String = ""): String =
        RESTORE_CODE + "_side" + normalizeSide(side) + detail

    fun emptyKeepHiddenCode(side: Int?): String =
        EMPTY_KEEP_HIDDEN_CODE + "_side" + normalizeSide(side)
}

/** 灵动窗口状态 -> 贴边白条是否应隐藏的纯状态，供控制器与单测共用。 */
internal class FloatPanelBarVisibilityState {
    var panelActive: Boolean = false
        private set
    var featureEnabled: Boolean = false
        private set
    var contentAvailable: Boolean = false
        private set

    val hidden: Boolean
        get() =
            FloatPanelBarVisibilityRules.shouldHide(
                panelActive = panelActive,
                featureEnabled = featureEnabled,
                contentAvailable = contentAvailable,
            )

    val contentEmpty: Boolean
        get() = featureEnabled && !contentAvailable

    val hideDetail: String
        get() =
            FloatPanelBarVisibilityRules.hideDetail(
                panelActive = panelActive,
                featureEnabled = featureEnabled,
                contentAvailable = contentAvailable,
            )

    val restoreDetail: String
        get() = FloatPanelBarVisibilityRules.restoreDetail(featureEnabled, contentAvailable)

    fun setPanelActive(active: Boolean) {
        panelActive = active
    }

    fun setContent(featureEnabled: Boolean, contentAvailable: Boolean) {
        this.featureEnabled = featureEnabled
        this.contentAvailable = featureEnabled && contentAvailable
    }
}
