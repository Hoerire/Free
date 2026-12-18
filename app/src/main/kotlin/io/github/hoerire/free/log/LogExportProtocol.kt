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

    /** 单条广播最多携带的日志行数：控制 Binder 载荷，避免单次占满广播队列。 */
    const val MAX_BATCH_LINES = 24

    /** 单行日志最大字符数；超长截断，防止异常对象把日志文件迅速撑满。 */
    const val MAX_LINE_CHARS = 600

    /** 单条广播日志文本的粗略字符预算（约 8 KB UTF-8）。 */
    const val MAX_BATCH_CHARS = 8 * 1024

    /**
     * 静态兜底的允许转发日志进程包名：模块已知作用域（系统、各桌面包、侧边栏与自由浮窗设置）。
     * 接收端结合框架探测到的已授权作用域校验广播发送者身份（share identity），
     * 防止任意应用伪造日志；用户后加进 LSPosed 作用域的任意应用由动态作用域覆盖。
     */
    val TRUSTED_SENDER_PACKAGES = setOf(
        KnownPackages.ANDROID,
        KnownPackages.SYSTEM_UI,
        KnownPackages.LAUNCHER,
        KnownPackages.LAUNCHER3,
        KnownPackages.OPLUS_LAUNCHER,
        KnownPackages.OPLUS_OHOME,
        KnownPackages.SIDEBAR,
        KnownPackages.ZOOM_SETTINGS,
        KnownPackages.MEDIA_PROVIDER,
        KnownPackages.MEDIA_PROVIDER_LEGACY,
    )

    /** 合并静态兜底与框架已授权作用域包名；伪作用域条目不是真实包名，直接忽略。 */
    fun trustedSenderPackages(scopePackages: Set<String>): Set<String> {
        if (scopePackages.isEmpty()) return TRUSTED_SENDER_PACKAGES
        val dynamic =
            scopePackages.filterTo(linkedSetOf()) { pkg ->
                pkg.isNotBlank() &&
                    pkg != KnownPackages.SYSTEM &&
                    pkg != KnownPackages.SYSTEM_SERVER
            }
        return if (dynamic.isEmpty()) TRUSTED_SENDER_PACKAGES else TRUSTED_SENDER_PACKAGES + dynamic
    }

    fun sanitizeProcess(name: String?): String {
        val raw = name?.trim().orEmpty().ifEmpty { "unknown" }
        val single = raw.replace('\n', ' ').replace('\r', ' ').replace('\t', ' ')
        return if (single.length <= 64) single else single.take(64)
    }
}
