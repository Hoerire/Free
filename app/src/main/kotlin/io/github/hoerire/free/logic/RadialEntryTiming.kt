package io.github.hoerire.free.logic

/** 一次入场的起播参数：从哪个进度起播、还剩多长、何时放行提交。 */
internal data class RadialEntryPlan(
    /** 首帧延迟中被扣除的部分（毫秒）。 */
    val compensatedMs: Int,
    /** 起播进度（0..1）。 */
    val startProgress: Float,
    /** 起播之后剩余的时长（毫秒），至少 1。 */
    val remainingMs: Int,
    /** 从起播到放行提交的等待时长（毫秒）。 */
    val settleDelayMs: Long,
)

/**
 * 入场动画的时间预算：首帧晚到时决定扣除延迟还是整段重播，并给出误触判定的放行时刻与收起的起播点。
 *
 * 展开的结束时刻对齐「呼出时刻 + 展开时长」，前提是首帧及时画出。浮层窗口被转场挂住时首帧会晚到，
 * 此时若按「已经过去多久」截短动画，展开会在窗口可见之前跑完，浮层出现时已经全展开。
 */
internal object RadialEntryTiming {
    /**
     * 误触判定的放行点：展开进度走到这里就允许提交。
     *
     * 入场曲线为软回弹在末段放慢，等整段播完才放行会把快速轻扫判成误触；0.6 与可提交时刻大致对齐。
     */
    const val SETTLE_FRACTION = 0.6f

    /**
     * 首帧补偿的上限（毫秒）。
     *
     * 首帧在这个时间内画出说明没有转场阻挡，这段延迟从预算里扣除后，展开结束时刻仍对齐呼出时刻；
     * 超过这个时间说明浮层被转场挂住，整段重播。
     */
    const val COMPENSATION_LIMIT_MS = 120

    /**
     * 收起起始进度：跳过入场曲线末段的平尾。
     *
     * 入场曲线在末段回弹收敛，进度线性回放到此处之前图标几乎不动，松手后会先停顿再收回；
     * 从 0.88 起收只少回缩约 3% 的半径，收起从第一帧就有位移。
     */
    const val RETRACT_START_PROGRESS = 0.88f

    /**
     * 按首帧的迟到量安排入场。
     *
     * @param lateByMs 自呼出到首帧提交经过的毫秒数，不小于 0。
     * @param totalMs 展开总时长（毫秒），不小于 1。
     */
    fun plan(lateByMs: Int, totalMs: Int): RadialEntryPlan {
        val compensated = if (lateByMs <= COMPENSATION_LIMIT_MS) lateByMs.coerceAtMost(totalMs) else 0
        val remaining = (totalMs - compensated).coerceAtLeast(1)
        return RadialEntryPlan(
            compensatedMs = compensated,
            startProgress = compensated.toFloat() / totalMs,
            remainingMs = remaining,
            settleDelayMs = (remaining * SETTLE_FRACTION).toLong(),
        )
    }

    /** 收起动画的起播进度；入场尚未走到平尾时不需要跳过，返回 null。 */
    fun retractStartProgress(entryProgress: Float): Float? =
        if (entryProgress > RETRACT_START_PROGRESS) RETRACT_START_PROGRESS else null
}
