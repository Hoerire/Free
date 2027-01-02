package io.github.hoerire.free.platform.coloros.floatpanel

/**
 * 系统桥接层可能在 Runnable 内捕获反射错误后仍返回 true，不能据此确认任务消失。
 * 本适配只描述一次调用；不持有停包能力，也不负责重试。
 */
internal class FloatPanelCloseRequest(private val removeTask: (Any, String) -> Boolean) {
    enum class Result { NOT_OBSERVED, ATTEMPTED_UNCONFIRMED, CALL_FAILED }

    fun request(task: Any?): Result {
        if (task == null) return Result.NOT_OBSERVED
        val attempted = runCatching { removeTask(task, "FreeFloatPanelClose") }.getOrDefault(false)
        return if (attempted) Result.ATTEMPTED_UNCONFIRMED else Result.CALL_FAILED
    }
}
