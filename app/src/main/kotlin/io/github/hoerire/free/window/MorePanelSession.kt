package io.github.hoerire.free.window

/**
 * 更多面板的一次握手会话。
 *
 * 只有拿到原生侧的清理确认才允许退回自绘面板；提交确认与取消交错时，
 * 必须保证不会出现第二个面板（[phase] 一旦 Finished 就拒绝一切消息）。
 */
internal class MorePanelSession(
    val id: String,
    var deadline: Long,
) {
    enum class Phase {
        Preparing,
        Opening,
        Confirming,
        Cancelling,
        Finished,
    }

    enum class Effect {
        None,
        Open,
        Confirm,
        Cancel,
        Fallback,
        Shown,
        Abandon,
    }

    var phase: Phase = Phase.Preparing
        private set

    private var fallbackPossible = true

    /** 原生侧已就绪：换成打开态，并把预算换成打开预算。 */
    fun ready(requestId: String, now: Long, openingDeadline: Long): Effect =
        when {
            !atPhase(requestId, Phase.Preparing) -> Effect.None
            now >= deadline -> seal(Effect.Fallback)
            else -> beginOpening(openingDeadline)
        }

    /** 原生面板已经可见：进入待提交态；迟迟不出现就按取消处理。 */
    fun shown(requestId: String, now: Long): Effect =
        when {
            !atPhase(requestId, Phase.Opening) -> Effect.None
            now >= deadline -> cancel(allowFallback = true)
            else -> {
                phase = Phase.Confirming
                Effect.Confirm
            }
        }

    /** 原生侧确认交接：面板归原生进程，本端不再持有。 */
    fun committed(requestId: String): Effect =
        when {
            !mine(requestId) -> Effect.None
            phase != Phase.Confirming && phase != Phase.Cancelling -> Effect.None
            else -> seal(Effect.Shown)
        }

    /** 原生侧已清理：按清理前是否仍允许回退决定结局。 */
    fun cleaned(requestId: String): Effect =
        if (liveOwner(requestId)) seal(fallbackOutcome()) else Effect.None

    /** 环境变化直接放弃，不回退自绘面板。 */
    fun abort(requestId: String): Effect =
        if (liveOwner(requestId)) seal(Effect.Abandon) else Effect.None

    fun cancel(allowFallback: Boolean): Effect {
        if (phase == Phase.Finished) return Effect.None
        // 清理途中收到的新请求只改回退资格，不重复发 Cancel。
        fallbackPossible = fallbackPossible && allowFallback
        return when (phase) {
            // 面板还没真正打开，清理确认等价于取消完成。
            Phase.Preparing -> cleaned(id)
            Phase.Cancelling -> Effect.None
            else -> {
                phase = Phase.Cancelling
                Effect.Cancel
            }
        }
    }

    fun timeout(): Effect {
        if (phase != Phase.Cancelling) return cancel(allowFallback = true)
        return abort(id)
    }

    private fun mine(requestId: String): Boolean = requestId == id

    private fun atPhase(requestId: String, expected: Phase): Boolean =
        mine(requestId) && phase == expected

    private fun liveOwner(requestId: String): Boolean =
        mine(requestId) && phase != Phase.Finished

    private fun fallbackOutcome(): Effect =
        if (fallbackPossible) Effect.Fallback else Effect.Abandon

    private fun beginOpening(nextDeadline: Long): Effect {
        deadline = nextDeadline
        phase = Phase.Opening
        return Effect.Open
    }

    private fun seal(outcome: Effect): Effect {
        phase = Phase.Finished
        return outcome
    }
}
