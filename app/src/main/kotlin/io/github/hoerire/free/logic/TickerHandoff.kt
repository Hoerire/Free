package io.github.hoerire.free.logic

/**
 * 滚动通知的轮换规则：一轮结束时、某条通知被停止时、状态栏容器刚定位时，排队的那一条如何接续。
 *
 * 只依据通知 key 与几个状态位给出处置，不持有排队项；排队项的取出、清空与显示由 bubble/ 侧按处置执行。
 */
internal object TickerHandoff {

    /** 停止某条通知时的处置。 */
    sealed class Stop<out P> {
        /** 没有通知 key，或者正在滚动与排队的都不是这一条：不做清理。 */
        object None : Stop<Nothing>()

        /**
         * 正在滚动的就是这一条：停止当前一轮。
         * [next] 是排队项里与它不同 key 的那一条，停止后接续滚动；没有则为 null。
         */
        data class StopTicking<out P>(val next: P?) : Stop<P>()

        /** 只有排队项是这一条：清掉排队项，当前一轮照常滚完。 */
        object ClearPending : Stop<Nothing>()
    }

    /**
     * 用户已经查看或打开某条通知时，按通知 key 决定停止哪一处。
     *
     * 没有通知 key 时不做清理：调用方取不到 key 时让滚动通知自然结束，避免误停其它通知。
     * 停止当前一轮时只接续与它不同 key 的排队项：同一条通知的排队更新随当前一轮一起停止。
     *
     * @param pending 读取当前的排队项。
     * @param keyOf 取排队项的通知 key。
     */
    fun <P> onStop(
        key: String?,
        tickingKey: String?,
        pending: () -> P?,
        keyOf: (P) -> String?,
    ): Stop<P> {
        if (key == null) return Stop.None
        if (key == tickingKey) {
            val queued = pending()
            return Stop.StopTicking(next = queued?.takeIf { keyOf(it) != key })
        }
        val queued = pending()
        return if (queued != null && keyOf(queued) == key) Stop.ClearPending else Stop.None
    }

    /** 一轮滚动结束时的处置。 */
    sealed class Finished<out P> {
        /** 结束回调来自已经停止的旧一轮：不改动当前一轮的身份，也不消费排队项。 */
        object Stale : Finished<Nothing>()

        /** 通知中心 / 控制中心正在展开：排队项一并清掉，收起后也不接续。 */
        object DropQueued : Finished<Nothing>()

        /** 没有排队项：本轮结束后没有可接续的内容。 */
        object Idle : Finished<Nothing>()

        /** 接续滚动排队的那一条。 */
        data class ShowQueued<out P>(val item: P) : Finished<P>()
    }

    /**
     * 一轮滚动的结束回调到达时，决定是否接续排队项。
     *
     * 结束回调异步到达：这一轮已经被停止并且新的一轮已经开始时，旧一轮的回调不得再改动状态。
     * 面板展开期间不接续：通知可能刚在面板里被阅读过，收起后不应依据旧状态重新出现。
     *
     * @param roundIsCurrent 结束回调所属的轮次是否仍是当前轮次。
     * @param panelExpanded 通知中心 / 控制中心是否展开。
     * @param pending 读取当前的排队项。
     */
    fun <P> onRoundFinished(
        roundIsCurrent: Boolean,
        panelExpanded: () -> Boolean,
        pending: () -> P?,
    ): Finished<P> {
        if (!roundIsCurrent) return Finished.Stale
        if (panelExpanded()) return Finished.DropQueued
        val queued = pending() ?: return Finished.Idle
        return Finished.ShowQueued(queued)
    }

    /** 状态栏容器定位完成时的处置。 */
    sealed class Located<out P> {
        /** 通知中心 / 控制中心正在展开：排队项不显示。 */
        object DropQueued : Located<Nothing>()

        /** 先显示排队的那一条。 */
        data class ShowQueued<out P>(val item: P) : Located<P>()

        /** 没有排队项：只把滚动通知的浮层挂到容器上。 */
        object AttachOverlay : Located<Nothing>()
    }

    /**
     * 状态栏容器定位完成时，决定排队项是否立即显示。
     *
     * 面板展开期间不挂载也不显示；面板收起后，新到达的通知会重新进入滚动。
     */
    fun <P> onHostLocated(panelExpanded: Boolean, pending: P?): Located<P> = when {
        panelExpanded -> Located.DropQueued
        pending != null -> Located.ShowQueued(pending)
        else -> Located.AttachOverlay
    }
}
