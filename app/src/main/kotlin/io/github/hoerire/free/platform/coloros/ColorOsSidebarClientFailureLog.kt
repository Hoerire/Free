package io.github.hoerire.free.platform.coloros

import android.os.SystemClock
import android.util.Log

/**
 * 侧边栏客户端的失败日志出口。
 *
 * 同一次故障会在握手、传输、解绑等多处各产生一条失败日志，高频触发时会淹没其它日志码，
 * 因此告警在 [FAILURE_LOG_INTERVAL_MS] 内只保留第一条。
 * 告警与收尾动作都在会话的 Handler 线程上执行，节流时刻不加同步。
 */
internal class ColorOsSidebarClientFailureLog(
    private val log: (Int, String, Throwable?) -> Unit,
) {
    private var lastLoggedFailureAt = -FAILURE_LOG_INTERVAL_MS

    /** 输出一条告警；与上一条告警的间隔不足 [FAILURE_LOG_INTERVAL_MS] 时丢弃。 */
    fun warnThrottled(code: String, exception: Exception? = null) {
        val timestamp = SystemClock.uptimeMillis()
        if (timestamp - lastLoggedFailureAt < FAILURE_LOG_INTERVAL_MS) return
        lastLoggedFailureAt = timestamp
        log(Log.WARN, code, exception)
    }

    /** 执行收尾动作；动作抛出 RuntimeException 时只记录日志码，收尾流程不中断。 */
    fun quietly(code: String, action: () -> Unit) {
        try {
            action()
        } catch (caught: RuntimeException) {
            warnThrottled(code, caught)
        }
    }

    private companion object {
        /** 两条失败告警之间的最小间隔。 */
        const val FAILURE_LOG_INTERVAL_MS = 5_000L
    }
}
