package io.github.hoerire.free.logic

/**
 * 「更多」面板主通道的瞬时失败重试策略。
 *
 * 侧栏 UI 进程冷启动/重启时，第一次握手可能因为连接尚未就绪、进程正在重启或
 * 服务描述符暂不可用而很快失败；此时若立即落回内建自绘面板，下一次触发进程已热、
 * 又会成功，用户就会看到原生面板与自绘面板来回切换。这里在同一次触发内允许
 * 有限次数、带退避与总时限的重试，把这类瞬时失败吸收掉，只有确实不可用才回退
 * （从未成功过原生时）或放弃本次显示（原生已确认可用时不再回退自绘）。
 */
internal class MorePanelRetryPolicy(
    private val maxAttempts: Int = DEFAULT_MAX_ATTEMPTS,
    private val minRemainingMs: Long = DEFAULT_MIN_REMAINING_MS,
) {
    /** [attempt] 从 0 开始计数；返回是否还允许再发起下一次尝试。 */
    fun canRetry(attempt: Int, now: Long, overallDeadline: Long): Boolean {
        if (attempt + 1 >= maxAttempts) return false
        return overallDeadline - now >= minRemainingMs
    }

    /** 第 [attempt] 次失败后的退避时长，给侧栏冷启动留出启动/绑定时间。 */
    fun retryDelayMs(attempt: Int): Long {
        if (attempt <= 0) return 0L
        return RETRY_DELAYS_MS.getOrElse(attempt - 1) { RETRY_DELAYS_MS.last() }
    }

    companion object {
        const val DEFAULT_MAX_ATTEMPTS: Int = 3
        const val DEFAULT_MIN_REMAINING_MS: Long = 400L

        /** 第 1、2、3、4 次重试前的等待，累计不超过准备预算。 */
        val RETRY_DELAYS_MS: LongArray = longArrayOf(120L, 300L, 700L, 1200L)
    }
}
