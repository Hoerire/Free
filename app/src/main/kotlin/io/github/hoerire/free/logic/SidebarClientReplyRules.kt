package io.github.hoerire.free.logic

/**
 * 侧边栏回复消息的处理规则。
 *
 * 回复分两类：
 * - 退场开始、隐藏背景、已提交面板的清理与中止直接触发回调或收尾，不经过会话；
 * - 就绪、已显示、已提交、清理、中止交给会话折算成 Effect。
 *
 * 两类都只处理请求 id 与当前尝试一致的消息：不一致的消息既不触发回调，也不改变会话。
 */
internal object SidebarClientReplyRules {
    /** 回复的种类；交易码到种类的对应由调用方按消息协议换算。 */
    enum class Kind {
        Ready,
        Shown,
        Committed,
        Cleaned,
        Aborted,
        ExitStarted,
        HideBackdrop,

        /** 其余交易码（含背景已隐藏）：不改变会话，也不触发回调。 */
        Other,
    }

    /** 回复的处理方式。 */
    enum class Route {
        /** 交给会话折算成 Effect。 */
        Fold,

        /** 面板开始退场：通知一次退场开始。 */
        ExitStarted,

        /** 面板要求隐藏背景；只有面板已提交后才会出现，未提交时仍交给会话折算。 */
        HideBackdrop,

        /** 已提交的面板已被清理或中止：直接按放弃收尾。 */
        CloseAbandoned,
    }

    /**
     * 回复的处理方式。
     *
     * @param ownsRequest 回复的请求 id 与当前尝试一致。
     * @param committed 面板已交给侧边栏进程显示。
     */
    fun route(kind: Kind, ownsRequest: Boolean, committed: Boolean): Route =
        when (kind) {
            Kind.ExitStarted -> if (ownsRequest) Route.ExitStarted else Route.Fold
            Kind.HideBackdrop -> if (ownsRequest && committed) Route.HideBackdrop else Route.Fold
            Kind.Cleaned, Kind.Aborted ->
                if (ownsRequest && committed) Route.CloseAbandoned else Route.Fold
            else -> Route.Fold
        }
}
