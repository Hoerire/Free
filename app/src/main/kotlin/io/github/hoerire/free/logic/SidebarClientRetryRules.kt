package io.github.hoerire.free.logic

/**
 * 更多面板主通道失败后的重试安排。
 *
 * 重试沿用同一次触发的总时限：截止时刻取「本次准备时限」与「总时限」中较早的一个，
 * 一次触发的总等待因此不超过首次尝试的准备时限。
 */
internal object SidebarClientRetryRules {
    /** 一次重试的参数。 */
    data class Retry(
        /** 重试序号，首次重试为 1。 */
        val attempt: Int,
        /** 本次重试的准备截止时刻（uptime 毫秒）。 */
        val deadline: Long,
        /** 发起本次重试之前的等待时长（毫秒）；为 0 表示立即发起。 */
        val delayMs: Long,
    )

    /**
     * 下一次重试的安排；重试次数或总时限耗尽时返回 null，由调用方决定回退内建自绘面板还是放弃本次显示。
     *
     * @param retries 已经失败的重试次数，首次尝试为 0。
     * @param prepareTimeoutMs 单次尝试的准备时限（毫秒）。
     * @param policy 重试策略；原生更多面板已确认可用与从未成功显示时使用不同的次数上限。
     */
    fun next(
        retries: Int,
        now: Long,
        overallDeadline: Long,
        prepareTimeoutMs: Long,
        policy: MorePanelRetryPolicy,
    ): Retry? {
        if (!policy.canRetry(retries, now, overallDeadline)) return null
        val attempt = retries + 1
        return Retry(
            attempt = attempt,
            deadline = minOf(now + prepareTimeoutMs, overallDeadline),
            delayMs = policy.retryDelayMs(attempt),
        )
    }

    /** 重试的诊断日志码。 */
    fun retryCode(retry: Retry): String =
        "SIDEBAR_FALLBACK_RETRY_" + retry.attempt + "_" + retry.delayMs + "ms"
}
