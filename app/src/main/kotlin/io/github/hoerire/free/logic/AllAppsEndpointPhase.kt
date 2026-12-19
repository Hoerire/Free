package io.github.hoerire.free.logic

/**
 * 更多面板一次会话的推进阶段，声明顺序即推进顺序。
 *
 * 只有 Loaded 能开窗，只有 OnScreen 能提交，其余阶段收到对应的交易码一律忽略：
 * binder 重试会让同一条消息重复到达，不按阶段过滤就会重复开窗或重复回复。
 *
 * 阶段名会写进日志码（`_PHASE_` 之后），取值不得改动。
 */
internal enum class AllAppsEndpointPhase {
    /** 等待视觉目标与内容页就绪，尚未回复 READY。 */
    Loading,

    /** 内容页已就绪并已回复 READY，可以开窗。 */
    Loaded,

    /** 窗口正在入场，尚未回复 SHOWN。 */
    Revealing,

    /** 入场动画已结束并已回复 SHOWN，可以提交。 */
    OnScreen,

    /** 已回复 COMMITTED，之后的关闭与清理由面板自己完成。 */
    Live,
}
