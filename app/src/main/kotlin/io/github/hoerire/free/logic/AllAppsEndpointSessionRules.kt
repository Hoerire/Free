package io.github.hoerire.free.logic

/**
 * 更多面板会话的接纳与终结规则：新请求何时取代现有会话，会话结束时回复哪一种终结结果。
 */
internal object AllAppsEndpointSessionRules {
    /** 日志里表示主面板状态取不到的占位。 */
    private const val UNSET_STATE = "UNSET"

    /** 日志里表示结构解析没有给出期望状态的占位。 */
    private const val NO_EXPECTATION = "-"

    /**
     * 现有会话是否已被新的 PREPARE 取代：仍在 Loading，或已超过自己的期限。
     *
     * 同一时间只允许一个会话。被取代的会话先回复「已清理」，新请求才被接受；
     * 否则上一轮没有等到内容就绪的会话会把下一次触发直接拒成「已中止」。
     */
    fun isStale(existingPhase: AllAppsEndpointPhase, now: Long, existingDeadline: Long): Boolean =
        existingPhase == AllAppsEndpointPhase.Loading || now >= existingDeadline

    /**
     * 面板窗口关闭后是否按「已中止」回复：会话已提交，或已向调用方回复过「退场开始」。
     *
     * 已回复「退场开始」的会话不能再回复「已清理」，否则调用方会以为面板从未显示。
     */
    fun closesAsAborted(live: Boolean, exitStarted: Boolean): Boolean = live || exitStarted

    /**
     * 清理结束后是否沿用请求的终结结果。
     *
     * 清理过程中出现异常时结果不可信，改为「已中止」；已回复「退场开始」之后不能再回复「已清理」，
     * 否则调用方会以为面板从未显示。
     *
     * @param requestedCleaned 请求的终结结果是否为「已清理」。
     */
    fun keepsResult(clean: Boolean, exitStarted: Boolean, requestedCleaned: Boolean): Boolean =
        clean && !(exitStarted && requestedCleaned)

    /**
     * 会话推进时原生侧栏尚未收起的日志码；主面板状态每变化一次输出一条。
     *
     * @param mainState 宿主主面板当前的状态名；取不到时记为 UNSET。
     * @param expected 结构解析给出的全部应用面板状态名；没有时记为 -。
     */
    fun sidebarPendingCode(mainState: String?, expected: String?): String =
        "ALL_APPS_PROMOTE_STATE_" + (mainState ?: UNSET_STATE) +
            "_EXPECT_" + (expected ?: NO_EXPECTATION)
}
