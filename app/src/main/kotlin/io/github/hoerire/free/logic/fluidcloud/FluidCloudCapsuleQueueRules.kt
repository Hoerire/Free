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
}
