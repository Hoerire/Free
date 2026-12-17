package io.github.hoerire.free.log

/**
 * 诊断模式开关的运行时状态。设置项一变，各 hook 进程通过 ProcessConfiguration 同步，
 * 未打开时所有诊断日志都不产生输出，只保留 hook 安装与异常。
 *
 * 同时作为日志镜像/落盘的唯一闸门：关闭时停用 [LogMirror] 并清空其待发送队列，
 * 本地不接收、不落盘任何级别日志（含 WARN）；应用进程侧由设置状态同步更新，
 * 供本地落盘与接收器判断。
 */
internal object VerboseLog {
    @Volatile
    var enabled: Boolean = false
        private set

    fun update(next: Boolean) {
        if (enabled == next) return
        enabled = next
        try {
            LogMirror.onDiagnosticModeChanged(next)
        } catch (_: Throwable) {
            // 闸门回调失败不能影响诊断开关本身。
        }
    }
}
