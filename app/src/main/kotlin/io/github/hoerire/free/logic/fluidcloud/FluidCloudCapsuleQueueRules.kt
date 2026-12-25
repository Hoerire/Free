package io.github.hoerire.free.logic.fluidcloud

// 流体云通知：一条通知到达时，正在显示的胶囊怎么处理（纯规则）。

/**
 * 灵动通知胶囊的排队规则：新消息优先。
 *
 * 正在显示一条胶囊时到达的其它通知立即挤下它；同一条通知的文字变了就立即换成新文字，文字没变则不打断。
 * 不依赖 android.*，可在 JVM 单测中直接验证。
 */
internal object FluidCloudCapsuleQueueRules {
    /** 一条通知到达时，对正在显示的胶囊做的事。 */
    enum class Action {
        /** 没有在显示的胶囊：显示这一条。 */
        SHOW,

        /** 同一条通知的更新，文字没有变：只换上最新的通知，正在显示的不打断。 */
        KEEP,

        /** 同一条通知的更新，文字变了：换成新的文字，停留时长或滚动从头开始。 */
        RESTART,

        /** 另一条通知：立即撤下正在显示的那一条，显示这一条。 */
        PREEMPT,
    }

    /**
     * 一条通知到达时，对正在显示的胶囊做什么。
     *
     * @param showingKey 正在显示的胶囊的通知 key；没有在显示的胶囊时为 null。
     * @param key 到达的通知 key。
     * @param textChanged 同一条通知的更新有没有带来新的文字。
     */
    fun onArrival(showingKey: String?, key: String, textChanged: Boolean): Action =
        when {
            showingKey == null -> Action.SHOW
            showingKey != key -> Action.PREEMPT
            textChanged -> Action.RESTART
            else -> Action.KEEP
        }

    /**
     * 退场等待结束后，挂起的「等旧胶囊退场再显示」接续是否仍应执行（纯规则）。
     *
     * 等待期间可能发生：新通知到达并立即开始新一轮、待显示通知被移除、面板展开、功能关闭、
     * 锁屏/免打扰/内容卡等门禁拒绝、旧胶囊 detach 的 key 不是等待中的旧胶囊等。这些情况下
     * 旧接续都必须作废，不能覆盖较新的通知或重新计时。
     *
     * @param expectedGeneration 挂起接续排程时的代号。
     * @param liveGeneration 当前代号：新到达/取消/重新排程都会递增。
     * @param currentKey 此刻正在展示的通知 key；没有展示条目时为 null。
     * @param pendingFromKey 挂起时收起、正在等待退场的旧胶囊 key。
     * @param goneKey 触发本次执行的旧胶囊 detach key；超时回调传 null。
     * @param gateBlocked 当前门禁/内容卡是否拒绝该条目继续展示。
     */
    fun shouldRunPending(
        expectedGeneration: Long,
        liveGeneration: Long,
        currentKey: String?,
        pendingFromKey: String?,
        goneKey: String?,
        gateBlocked: Boolean,
    ): Boolean =
        expectedGeneration == liveGeneration &&
            currentKey == null &&
            (goneKey == null || goneKey == pendingFromKey) &&
            !gateBlocked

    /** 被移除的通知 key 是否就是挂起等待展示的条目。 */
    fun removalCancelsPending(pendingKey: String?, removedKey: String?): Boolean =
        pendingKey != null && pendingKey == removedKey
}
