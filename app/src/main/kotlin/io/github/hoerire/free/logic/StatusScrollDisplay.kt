package io.github.hoerire.free.logic

/**
 * 滚动通知的显示条件：面板期间是否禁止显示与起帧、是否起滚、隐藏的邻居何时恢复。
 */
internal object StatusScrollDisplay {
    /** 是否起滚的裁决结果。 */
    enum class Start {
        /** 按当前位移继续逐帧推进。 */
        RUN,

        /** 停止逐帧推进。 */
        STOP,

        /** 停止逐帧推进并回到起点：短消息只停留、不滚动。 */
        STOP_WITH_DWELL,
    }

    /** 面板（通知中心/控制中心）展开或滚动被暂停期间为 true：此时一律不画、不起帧。 */
    fun isPanelBlocked(suspended: Boolean, panelExpanded: Boolean): Boolean =
        suspended || panelExpanded

    /**
     * 是否开始或继续逐帧滚动。
     *
     * 没有文字或面板期间一律停止：逐帧 invalidate 正是面板动画掉帧的来源。
     * [textNeedsScroll] 可能要读取流体云等宿主状态，因此以 lambda 传入：
     * 没有文字或被面板挡住时不调用它。
     */
    fun startVerdict(
        hasText: Boolean,
        textEmpty: Boolean,
        panelBlocked: Boolean,
        textNeedsScroll: () -> Boolean,
    ): Start = when {
        !hasText || textEmpty -> Start.STOP
        panelBlocked -> Start.STOP
        !textNeedsScroll() -> Start.STOP_WITH_DWELL
        else -> Start.RUN
    }

    /**
     * 起滚时刻滚动却没能开始（可视宽度在淡入期间变了）时是否需要补一次短消息停留。
     *
     * 不补时这一条会一直驻留状态栏。
     */
    fun needsShortDwellAfterStart(scrollActive: Boolean, hasText: Boolean): Boolean =
        !scrollActive && hasText

    /**
     * 滚动通知没在显示时，被隐藏的时钟与通知图标组是否应当立即恢复。
     *
     * 不恢复就是「状态栏空白」。面板暂停期间例外：收起时统一恢复。
     */
    fun shouldRestoreHiddenPeers(
        hasText: Boolean,
        panelSuspended: Boolean,
        panelExpanded: Boolean,
        hasHiddenPeers: Boolean,
    ): Boolean = !hasText && !panelSuspended && !panelExpanded && hasHiddenPeers
}
