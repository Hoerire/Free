package io.github.hoerire.free.logic

/**
 * 滚动通知的逐帧推进规则：帧间隔的诊断阈值、帧统计与轮数结算。
 *
 * 位移的推进与夹取见 bubble/HorizontalTickerMotion；这里只处理「一帧记什么」与
 * 「滚完一整遍之后轮数怎么变」，不依赖 android.*，可在 JVM 单测中直接验证。
 */
internal object StatusScrollMotion {
    /** 帧间隔超过该值才记录一条卡顿诊断：60/120Hz 的正常间隔不会逐条输出。 */
    const val STALL_LOG_MS = 80L

    /** 帧间隔达到该值记为一次明显的停顿：与别的周期任务对时间戳即可定位来源。 */
    const val SLOW_FRAME_LOG_MS = 30L

    /** 帧间隔超过该值时计入统计里的 over20。 */
    const val OVER_BUDGET_FRAME_MS = 20L

    fun isSlowFrame(elapsedMs: Long): Boolean = elapsedMs >= SLOW_FRAME_LOG_MS

    fun isStall(elapsedMs: Long): Boolean = elapsedMs > STALL_LOG_MS

    /** 一帧推进后的轮数结算。 */
    data class Settlement(
        val offset: Float,
        val completedRounds: Int,
        /** 已完成轮数达到显示轮数：文本已经全部滚出可视区，应当收场。 */
        val finished: Boolean,
    )

    /**
     * 按推进后的位移结算轮数。
     *
     * [totalWidth] 为 null 表示懒测量的长通知整条宽度还没量完：已量的前缀不能当终点
     * （会把长通知提前判成滚完），此时不结算。
     */
    fun settle(
        advancedOffset: Float,
        totalWidth: Float?,
        completedRounds: Int,
        displayRounds: Int,
    ): Settlement {
        if (totalWidth == null || advancedOffset > -totalWidth) {
            return Settlement(advancedOffset, completedRounds, finished = false)
        }
        val rounds = completedRounds + 1
        if (rounds >= displayRounds) return Settlement(advancedOffset, rounds, finished = true)
        return Settlement(0f, rounds, finished = false)
    }

    /** 排队的下一条到达时把显示轮数收到「当前这一轮」：滚完这一轮就收场。 */
    fun limitToCurrentRound(displayRounds: Int, completedRounds: Int): Int =
        Math.min(displayRounds, completedRounds + 1)
}

/**
 * 本轮滚动的帧间隔统计：用来区分「滚动通知自己画得慢」和「宿主主线程被别处占住」。
 *
 * 平均值与最大值都接近 vsync 间隔时，卡顿不在滚动链路里。
 */
internal class StatusScrollFrameStats {
    var count = 0
        private set

    private var sumMs = 0L
    private var maxMs = 0L
    private var overBudget = 0

    /** 记入一帧；[elapsedMs] 是本帧与上一帧的时间差。 */
    fun record(elapsedMs: Long) {
        count++
        sumMs += elapsedMs
        if (elapsedMs > maxMs) maxMs = elapsedMs
        if (elapsedMs > StatusScrollMotion.OVER_BUDGET_FRAME_MS) overBudget++
    }

    /** 平均帧间隔（毫秒，整除）。 */
    fun averageMs(): Long = sumMs / count

    /** 本轮最大帧间隔（毫秒）。 */
    val maxFrameMs: Long get() = maxMs

    /** 帧间隔超过 [StatusScrollMotion.OVER_BUDGET_FRAME_MS] 的帧数。 */
    val overBudgetFrames: Int get() = overBudget

    fun reset() {
        count = 0
        sumMs = 0L
        maxMs = 0L
        overBudget = 0
    }
}
