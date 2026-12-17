package io.github.hoerire.free.log

import android.util.Log

/**
 * 模块日志出口。
 *
 * 不调用 LSPosed/框架的日志接口：应用进程在 [FreeApplication] 中通过 [attach] 注入
 * 「logcat + 本地落盘」出口；Hook 进程不注入，退回 android.util.Log（logcat），
 * 同时经 [LogMirror] 镜像到模块应用私有存储，供关于页直接导出，不依赖 root 或
 * LSPosed 的受保护日志文件。
 *
 * 输出受 [VerboseLog] 控制：开关关闭时不产生 debug/info 诊断日志，并且按 [LogPolicy]
 * 不镜像、不落盘任何本地日志（连 WARN/安装失败也不保留）；仅诊断模式开启时完整采集。
 * 安装阶段：成功项不逐条打印，由 [InstallReport] 汇总成一行数量。
 */
internal object ModuleLog {
    /** 模块统一的 logcat 标签。 */
    const val TAG = "Free"

    /** 仅由应用进程注入本地出口；Hook 进程不注入，日志退回 android.util.Log。 */
    @Volatile
    private var sink: ((priority: Int, code: String, throwable: Throwable?) -> Unit)? = null

    /** 已经输出过的 code 前缀，用于进程内去重。 */
    private val emitted = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    fun attach(next: (priority: Int, code: String, throwable: Throwable?) -> Unit) {
        sink = next
    }

    /**
     * 诊断日志：仅「诊断模式」开启时求值并输出。
     *
     * 消息以 lambda 形式传入，开关关闭时连字符串拼接与状态读取一并跳过，
     * 不留任何诊断开销。
     */
    fun debug(tag: String, message: () -> String) {
        if (!VerboseLog.enabled) return
        emit(Log.DEBUG, if (tag.isEmpty()) message() else tag + " " + message(), null)
    }

    /** 不带 tag 的诊断日志。 */
    fun debug(message: () -> String) = debug("", message)

    /**
     * 安装/初始化成功的一步。
     *
     * 安装阶段并入 [InstallReport] 汇总（关闭诊断模式时只累计数量），
     * 诊断模式打开时同时逐条输出；安装阶段之外的调用只在诊断模式打开时输出。
     */
    fun install(code: String) = InstallReport.mark(code)

    /** 携带异常对象的诊断日志：同样受开关控制，消息惰性求值。 */
    fun debug(tag: String, throwable: Throwable?, message: () -> String) {
        if (!VerboseLog.enabled) return
        emit(Log.DEBUG, tag + " " + message(), throwable)
    }

    /**
     * 状态日志：受「诊断模式」控制。
     *
     * 关闭诊断模式时模块应当完全静默——一次操作里会打出十几行状态点
     * （挖角、启动判定、浮层起落、手势生命周期），逐条判断哪条"重要"必然遗漏，
     * 所以统一收口：只有异常（[warn]）无条件输出。
     * 安装阶段例外：这一步按安装项计数，交给 [InstallReport] 汇总。
     */
    fun info(code: String, throwable: Throwable? = null) {
        if (InstallReport.recording) {
            InstallReport.mark(code)
            return
        }
        if (!VerboseLog.enabled) return
        // 同一个 code 在进程内只输出一次：正常路径重复触发没有信息量，
        // 真正要看的是"出现过没有"，以及出现异常时的 WARN（那条不去重）。
        if (!emitted.add(stableKey(code))) return
        emit(Log.INFO, code, throwable)
    }

    /**
     * 安装/诊断日志按级别分流的一步（INFO 算安装成功，WARN 及以上算失败并保留细节）。
     *
     * 安装器统一走这里：本地诊断日志只在「诊断模式」开启时采集，关闭时不落盘。
     */
    fun forward(priority: Int, code: String, throwable: Throwable? = null) {
        if (throwable != null || priority >= Log.WARN) {
            InstallReport.fail(code, throwable)
            return
        }
        if (priority == Log.DEBUG || priority == Log.VERBOSE) {
            if (VerboseLog.enabled) emit(priority, code, null)
            return
        }
        info(code, throwable)
    }

    /** 去掉 code 里的变量部分（数字、包名、类名后缀），让同一类事件算作同一个。 */
    private fun stableKey(code: String): String {
        var end = code.length
        for (index in code.indices) {
            val ch = code[index]
            if (ch.isDigit()) {
                end = index
                break
            }
        }
        return code.substring(0, end)
    }

    fun warn(code: String, throwable: Throwable? = null) {
        if (InstallReport.recording) {
            InstallReport.fail(code, throwable)
            return
        }
        emit(Log.WARN, code, throwable)
    }

    /**
     * 跳过诊断开关与去重的出口；[InstallReport] 汇总与一次性诊断 dump 使用。
     * 是否镜像/落盘仍由 [LogPolicy] 决定：仅诊断模式开启时记录，关闭时不落盘。
     */
    internal fun raw(priority: Int, code: String, throwable: Throwable?) = emit(priority, code, throwable)

    private fun emit(priority: Int, code: String, throwable: Throwable?) {
        val target = sink
        if (target != null) {
            target(priority, code, throwable)
        } else {
            Log.println(priority, TAG, code + (throwable?.let { " | " + it } ?: ""))
        }
        if (LogPolicy.shouldStore(VerboseLog.enabled)) {
            try {
                LogMirror.record(priority, code, throwable)
            } catch (_: Throwable) {
                // 镜像失败不能影响日志出口本身。
            }
        }
    }
}
