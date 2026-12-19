package io.github.hoerire.free.logic

/**
 * 小窗数量超限时的驱逐顺序：把宿主排好的待驱逐列表重排成「最旧在尾部」。
 *
 * 宿主的超限判定把浮动窗口排成一个列表（头部是最新创建的），再从尾部往前踢，
 * 于是最新的窗口反而最先被收掉。重排只改列表顺序；踢谁、怎么踢、动画怎么播
 * 全部交回宿主，关闭与创建仍落在同一次超限处理里。
 */
internal object OutsideTapCloseEvictionOrder {

    /** 排序键不可用（缺失、未读到或仍为 0）时使用的值：与「最新」等价，不会被排到尾部。 */
    const val NEWEST = Long.MAX_VALUE

    /**
     * 最近活跃时间的排序键。
     *
     * 任务号只是创建顺序，而宿主会复用同应用已有的 task：被复用的窗口编号很旧但刚刚才被激活，
     * 按编号排会认错，因此以最近活跃时间为准。取不到或仍为 0 的按「最新」处理，
     * 刚打开的窗口自然排在最前，不会被当成最旧。
     */
    fun activeKey(lastActiveTime: Long?): Long =
        if (lastActiveTime != null && lastActiveTime > 0L) lastActiveTime else NEWEST

    /**
     * 就地重排：迷你窗永远靠前，然后按最近活跃时间降序，最后用任务号降序兜底。
     * 返回顺序是否发生变化。
     *
     * 不能用「上一次 addFlexibleTask 的记录」来保护新窗口：驱逐发生在 addFlexibleTask 之前，
     * 那时记录里还是上一个窗口，反而会把新窗口推到尾部被判驱逐。
     */
    fun <T> reorderOldestLast(
        tasks: MutableList<T>,
        isMiniWindow: (T) -> Boolean,
        activeKey: (T) -> Long,
        taskId: (T) -> Int,
    ): Boolean {
        if (tasks.size <= 1) return false
        val ordered =
            tasks.sortedWith(
                compareByDescending<T> { if (isMiniWindow(it)) 1 else 0 }
                    .thenByDescending(activeKey)
                    .thenByDescending(taskId)
            )
        val untouched = ordered.indices.all { ordered[it] === tasks[it] }
        if (untouched) return false
        ordered.forEachIndexed { index, task -> tasks[index] = task }
        return true
    }
}
