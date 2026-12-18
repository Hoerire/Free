package io.github.hoerire.free.log
import io.github.hoerire.free.config.KnownPackages

/**
 * 模块日志从各作用域进程镜像到模块应用本地存储所用的协议常量。
 *
 * 通道是显式广播（包名 + 接收器类名），载荷只带进程名、PID 与一小批日志行；
 * 应用侧接收器校验发送者身份，只接受模块作用域内的进程。
 */
internal object LogExportProtocol {
    const val ACTION_LOG_BATCH = "io.github.hoerire.free.action.LOG_BATCH"
    const val RECEIVER_PACKAGE = KnownPackages.MODULE
    const val RECEIVER_CLASS = "io.github.hoerire.free.log.LogIngestReceiver"

    const val EXTRA_PROCESS = "log_process"
    const val EXTRA_PID = "log_pid"
    const val EXTRA_TIMESTAMPS = "log_timestamps"
    const val EXTRA_PRIORITIES = "log_priorities"
    const val EXTRA_TEXTS = "log_texts"

    /** 单条广播最多携带的日志行数：控制 Binder 载荷，避免一次性塞满广播队列。 */
    const val MAX_BATCH_LINES = 24

    /** 单行日志最大字符数；超长截断，防止异常对象把日志文件迅速撑满。 */
    const val MAX_LINE_CHARS = 600

    /** 单条广播日志文本的粗略字符预算（约 8 KB UTF-8）。 */
    const val MAX_BATCH_CHARS = 8 * 1024

    /**
     * 允许转发日志的进程包名：模块作用域内的系统、桌面、侧边栏与自由浮窗设置进程。
     * 接收端据此校验广播发送者身份（share identity），防止任意应用伪造日志。
     */
    val TRUSTED_SENDER_PACKAGES = setOf(
        KnownPackages.ANDROID,
        KnownPackages.SYSTEM_UI,
        KnownPackages.LAUNCHER,
        KnownPackages.SIDEBAR,
        KnownPackages.ZOOM_SETTINGS,
        KnownPackages.MEDIA_PROVIDER,
        KnownPackages.MEDIA_PROVIDER_LEGACY,
    )

    fun sanitizeProcess(name: String?): String {
        val raw = name?.trim().orEmpty().ifEmpty { "unknown" }
        val single = raw.replace('\n', ' ').replace('\r', ' ').replace('\t', ' ')
        return if (single.length <= 64) single else single.take(64)
    }
}
