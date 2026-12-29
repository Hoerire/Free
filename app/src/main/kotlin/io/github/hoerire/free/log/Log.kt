package io.github.hoerire.free.log

import android.util.Log
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import io.github.hoerire.free.config.KnownPackages
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.ContentProviderClient
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.ProviderInfo
import android.net.Uri
import android.os.Bundle
import android.os.Process
import io.github.hoerire.free.FreeApplication
import android.annotation.SuppressLint
import android.app.BroadcastOptions
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.ArrayDeque
import android.os.Build
import io.github.hoerire.free.BuildConfig
import io.github.hoerire.free.R
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Hook 安装汇总。
 *
 * 「诊断模式」打开时每装一项都逐条记录，方便定位是哪个目标没挂上；
 * 关闭时安装阶段只累加计数，由 [flush] 统一打一行：
 * 全部成功只给数量（`HOOKS_<进程>_ok<数量>`），
 * 有失败时在汇总里点出项目名（`_fail<数量>_<项目>_<项目>`），
 * 每一项失败本身仍带异常与堆栈单独输出。
 *
 * 汇总只统计安装阶段：之后运行期的零散日志不并入，避免把「后来发生的次数」算进安装数量。
 */
internal object InstallReport {
    /** 失败行上限：异常信息可能很长，日志里只留能看清的那一段。 */
    private const val MAX_FAILURE_CHARS = 240

    private class Failure(val name: String)

    private val installed = AtomicInteger()
    private val failures = CopyOnWriteArrayList<Failure>()

    @Volatile
    private var process = "unknown"

    /** 是否处于安装阶段：只有这一阶段才累计并汇总。 */
    @Volatile
    var recording: Boolean = false
        private set

    fun begin(processName: String?) {
        process = (processName ?: "unknown").replace(':', '_').replace('.', '_')
        installed.set(0)
        failures.clear()
        recording = true
    }

    /** 安装阶段结束：之后的日志按单条输出，不再并入汇总。 */
    fun end() {
        recording = false
    }

    /**
     * 记下一次成功。
     *
     * 安装阶段累加计数；诊断模式打开时同时逐条输出。
     * 安装阶段之外的调用（例如运行期才会触发的状态标记）不受汇总影响，
     * 只在诊断模式打开时输出。
     */
    fun mark(name: String) {
        if (recording) installed.incrementAndGet()
        // 无论诊断模式是否开启都记入启动摘要：开启前装好的项不会在导出日志里消失。
        ModuleLog.digest("INSTALL " + name)
        if (VerboseLog.enabled) ModuleLog.raw(Log.INFO, name, null)
    }

    /**
     * 记下一次失败：失败不受「诊断模式」开关影响，始终输出。
     *
     * 本地日志导出只展示单行文本，所以这里把异常类型与信息直接拼进这一行，
     * 便于直接定位失败项与原因。
     */
    fun fail(name: String, error: Throwable?) {
        if (recording) failures += Failure(name)
        val line =
            if (error == null) {
                name
            } else {
                name + "_" + error.javaClass.simpleName + "_" + (error.message ?: "无消息")
            }
        ModuleLog.digest("FAIL " + line.replace('\n', ' ').take(MAX_FAILURE_CHARS))
        ModuleLog.raw(Log.WARN, line.replace('\n', ' ').take(MAX_FAILURE_CHARS), error)
    }

    /**
     * 输出自上次汇总以来的安装结果。
     *
     * 诊断模式打开时成功项已经逐条打过，这里只清空计数，不重复刷屏。
     * 失败项的异常已在 [fail] 里单独输出，汇总行只补项目名，便于整体查看。
     */
    fun flush() {
        val count = installed.getAndSet(0)
        val failed = ArrayList<Failure>(failures)
        failures.clear()
        if (count == 0 && failed.isEmpty()) return
        val builder = StringBuilder("HOOKS_")
        builder.append(process).append("_ok").append(count)
        if (failed.isNotEmpty()) {
            builder.append("_fail").append(failed.size)
            for (entry in failed) {
                builder.append('_').append(entry.name)
            }
        }
        val summary = builder.toString()
        // 汇总行始终进入启动摘要：诊断关闭时只进摘要（不落盘），诊断开启时逐项已输出，不重复刷详细流。
        ModuleLog.digest("HOOKS " + summary)
        if (VerboseLog.enabled) return
        ModuleLog.raw(if (failed.isEmpty()) Log.INFO else Log.WARN, summary, null)
    }
}

/**
 * 模块日志从各作用域进程镜像到模块应用本地存储所用的协议常量。
 *
 * 通道是显式广播（包名 + 接收器类名），载荷只带进程名、PID 与一小批日志行；
 * 应用侧接收器校验发送者身份，只接受模块作用域内的进程。
 */
internal object LogExportProtocol {
    const val ACTION_LOG_BATCH = "io.github.hoerire.free.action.LOG_BATCH"

    /** 仅用于显式唤醒模块应用进程（不带日志载荷）：provider 不可用时由系统侧进程发出。 */
    const val ACTION_LOG_WAKE = "io.github.hoerire.free.action.LOG_WAKE"
    const val RECEIVER_PACKAGE = KnownPackages.MODULE
    const val RECEIVER_CLASS = "io.github.hoerire.free.log.LogIngestReceiver"

    /** ContentProvider 入口：应用退到后台后广播会被系统延迟投递，binder 调用不受此限制。 */
    const val LOG_AUTHORITY = "io.github.hoerire.free.logingest"
    const val METHOD_LOG_BATCH = "log_batch"
    const val KEY_ACCEPTED = "log_accepted"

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

/**
 * 单行日志的清洗与截断（纯逻辑，可单测）。
 *
 * 超长行截断到 [maxChars] 以内，并在末尾标注被截掉的原文字符数（`…[+N]`）：
 * 读者能直接看出这行被截过、原文有多长，而不是只看到一个省略号。
 */
internal object LogLineCap {
    fun clean(text: String): String =
        text.replace('\n', ' ').replace('\r', ' ').replace('\t', ' ').trim()

    fun cap(text: String, maxChars: Int = LogExportProtocol.MAX_LINE_CHARS): String {
        val clean = clean(text)
        if (clean.length <= maxChars) return clean
        // 截断标记含被截掉的字符数：先按估算预留，再按实际位数重算一次。
        var suffix = "…[+" + (clean.length - maxChars) + "]"
        var keep = maxChars - suffix.length
        if (keep <= 0) return clean.take(maxChars)
        suffix = "…[+" + (clean.length - keep) + "]"
        keep = maxChars - suffix.length
        if (keep <= 0) return clean.take(maxChars)
        return clean.take(keep) + suffix
    }
}

/**
 * 诊断启动摘要的纯内存环形缓冲（不依赖 Android，便于单测）。
 *
 * 诊断模式关闭期间关键事件仍写入这里（安装项、失败、配置摘要、插件/图标状态等），
 * 诊断模式开启时一次性冲刷进本地日志，避免「开启前发生的事」在导出里消失。
 * 完全相同的行只保留一份；超过容量时丢弃最旧的条目。
 */
internal class LogBootDigest(private val capacity: Int = DEFAULT_CAPACITY) {
    private val entries = ArrayDeque<String>()
    private val known = HashSet<String>()

    val size: Int
        get() = entries.size

    fun add(line: String): Boolean {
        val clean = LogLineCap.clean(line)
        if (clean.isEmpty()) return false
        if (!known.add(clean)) return false
        entries.addLast(clean)
        while (entries.size > capacity) {
            known.remove(entries.removeFirst())
        }
        return true
    }

    fun snapshot(): List<String> = entries.toList()

    fun clear() {
        entries.clear()
        known.clear()
    }

    companion object {
        const val DEFAULT_CAPACITY = 160
    }
}

/**
 * 关键事件判定：哪些日志行除了详细流之外还要写入独立的 key.log。
 *
 * 关键事件 = 所有 WARN 及以上 + 明确列出的关键前缀（插件/胶囊/隐藏图标/模块状态/诊断管线）；
 * 树、可见性、补位明细等大 dump 不算关键事件，只留在详细流里。
 * 纯字符串判定，可在 JVM 单测直接验证。
 */
internal object LogKeyEvents {
    private val KEY_PREFIXES =
        listOf(
            "FLUID_CLOUD_",
            "FLUID_CAPSULE_LAYOUT_FALLBACK_",
            "FLUID_CAPSULE_LAYOUT_CENTERED",
            "FLUID_CAPSULE_LAYOUT_PAGE_HOOK",
            "FLUID_CAPSULE_LAYOUT_SPLIT_HOOK",
            "FLUID_CAPSULE_PLACEHOLDER_INSTALLED",
            "FLUID_CAPSULE_PLACEHOLDER_CAPPED",
            "FLUID_CAPSULE_PLACEHOLDER_RESTORED",
            "FLUID_CAPSULE_PLACEHOLDER_CLOCK_MISSING",
            "FLUID_CAPSULE_PLACEHOLDER_HOOK",
            "FLUID_CAPSULE_PREEMPT_",
            "FLUID_CAPSULE_READONLY_INSTALLED",
            "FLUID_CAPSULE_READONLY_FAILED_",
            "FLUID_CAPSULE_SIZE_HOOK",
            "FLUID_CAPSULE_SIZE_CLAMP_FAILED",
            "FLUID_CAPSULE_MARQUEE_HOOK",
            "FLUID_CAPSULE_MARQUEE_ABORT",
            "FLUID_CAPSULE_MARQUEE_BIND_FAILED",
            "HIDE_ICON_",
            "MODULE_",
            "HOOKS_",
            "DIAG_",
            "LOG_STORE_",
            "LOG_MIRROR_",
            "LOG_EXPORT_",
            "ZOOM_LIMIT_",
            "SYSTEMUI_HOOK_INSTALLED",
            "SYSTEMUI_FALLBACK_ENTRY_INSTALLED",
            "INSTALL ",
            "FAIL ",
            "HOOKS ",
        )

    /** 详细流专属的大 dump 前缀：即使以关键前缀开头也不进 key.log。 */
    private val DETAIL_PREFIXES =
        listOf(
            "HIDE_ICON_TREE_",
            "HIDE_ICON_VISIBLE_",
            "HIDE_ICON_AREA_",
            "HIDE_ICON_SHIFT_CHILD_",
            "HIDE_ICON_SHIFT_PARENT_",
            "HIDE_ICON_SHIFT_BATTERY_",
            "HIDE_ICON_PARENT_",
            "HIDE_ICON_OFFSET_",
            "HIDE_ICON_LAYOUT_C_",
        )

    fun isKey(priority: Int, text: String): Boolean {
        if (priority >= Log.WARN) return true
        if (DETAIL_PREFIXES.any { text.startsWith(it) }) return false
        // FLUID_CAPSULE_SIZE_<宽>x<左缘> 是每次测量的尺寸明细，不是关键事件；
        // 带 HOOK / CLAMP_FAILED 的安装与失败码仍算关键事件。
        if (
            text.startsWith("FLUID_CAPSULE_SIZE_") &&
                !text.startsWith("FLUID_CAPSULE_SIZE_HOOK") &&
                !text.startsWith("FLUID_CAPSULE_SIZE_CLAMP_FAILED")
        ) {
            return false
        }
        return KEY_PREFIXES.any { text.startsWith(it) }
    }
}

/**
 * 高频诊断码的聚合节流（纯逻辑，可单测）。
 *
 * 同一个 key 在 [windowMs] 内只放行一次；放行时返回需要追加的后缀：无被合并项时为 `""`，
 * 有被合并项时为 `_x<次数>`（含本次）。只用于高频噪声码，关键事件一律 force 放行。
 */
internal class LogThrottle {
    private class State(var lastAt: Long, var suppressed: Int)

    private val states = HashMap<String, State>()

    fun take(key: String, nowMs: Long, windowMs: Long, force: Boolean = false): String? {
        synchronized(this) {
            val state = states[key]
            if (force) {
                val suppressed = state?.suppressed ?: 0
                states[key] = State(nowMs, 0)
                return if (suppressed > 0) "_x" + (suppressed + 1) else ""
            }
            if (state == null) {
                states[key] = State(nowMs, 0)
                return ""
            }
            if (nowMs - state.lastAt < windowMs) {
                state.suppressed++
                return null
            }
            val suppressed = state.suppressed
            state.lastAt = nowMs
            state.suppressed = 0
            return if (suppressed > 0) "_x" + (suppressed + 1) else ""
        }
    }

    fun reset() {
        synchronized(this) { states.clear() }
    }
}

/** 导出头环境信息的输入（纯数据，便于单测）。 */
internal data class LogEnvFacts(
    val screenWidth: Int,
    val screenHeight: Int,
    val densityDpi: Int,
    val density: Float,
    val fontScale: Float,
    val cutout: String,
    val oplusRom: String,
    val oplusRomDisplay: String,
    val systemUiVersion: String,
    val systemUiPath: String,
    val pluginVersion: String,
    val pluginPath: String,
    val scopes: List<String>,
    val loadedProcesses: List<String>,
    val settings: String,
)

/** 导出头日志覆盖信息的输入（纯数据，便于单测）。 */
internal data class LogCoverageFacts(
    val moduleFiles: Int,
    val moduleLines: Int,
    val moduleFirst: String,
    val moduleLast: String,
    val keyFiles: Int,
    val keyLines: Int,
    val keyFirst: String,
    val keyLast: String,
    val sessionStart: String,
    val truncatedLines: Int,
)

/**
 * 导出头的环境与覆盖信息格式化（纯逻辑，可单测）。
 *
 * 屏幕/密度/挖孔、ColorOS 版本、SystemUI 与 SystemUIPlugin 版本路径、作用域与已加载进程、
 * 当前设置摘要、日志覆盖时间与诊断开启时间，全部逐行输出，便于脱离设备复核。
 */
internal object LogHeaderRules {
    private fun number(value: Float): String =
        String.format(java.util.Locale.US, "%.2f", value)

    fun envLines(facts: LogEnvFacts): List<String> =
        listOf(
            "屏幕：" + facts.screenWidth + "x" + facts.screenHeight + " · " + facts.densityDpi +
                "dpi（density " + number(facts.density) + "，fontScale " + number(facts.fontScale) +
                "）· 挖孔 " + facts.cutout.ifBlank { "-" },
            "系统版本：ColorOS " + facts.oplusRom.ifBlank { "-" } + " / " +
                facts.oplusRomDisplay.ifBlank { "-" },
            "SystemUI：" + facts.systemUiVersion.ifBlank { "-" } + " · " +
                facts.systemUiPath.ifBlank { "-" },
            "SystemUIPlugin：" + facts.pluginVersion.ifBlank { "-" } + " · " +
                facts.pluginPath.ifBlank { "-" },
            "作用域：" + facts.scopes.joinToString(",").ifEmpty { "-" },
            "已加载进程：" + facts.loadedProcesses.joinToString(",").ifEmpty { "-" },
            "设置：" + facts.settings.ifBlank { "-" },
        )

    fun coverageLines(facts: LogCoverageFacts): List<String> =
        listOf(
            "详细日志：files=" + facts.moduleFiles + " lines=" + facts.moduleLines +
                " range=" + facts.moduleFirst.ifBlank { "-" } + ".." + facts.moduleLast.ifBlank { "-" },
            "关键事件：files=" + facts.keyFiles + " lines=" + facts.keyLines +
                " range=" + facts.keyFirst.ifBlank { "-" } + ".." + facts.keyLast.ifBlank { "-" },
            "诊断开启时间：" + facts.sessionStart.ifBlank { "-" } + " · 截断行=" + facts.truncatedLines,
        )
}

/**
 * 模块日志接收器：各 Hook 进程把 [ModuleLog] 日志经显式广播发到这里，
 * 由应用写入自己的私有目录，无需 root 也不需要读取 LSPosed 的受保护日志。
 *
 * 接收器在清单里导出，但只接受「共享身份」校验通过的模块作用域进程：
 * 发送端通过 BroadcastOptions.setShareIdentityEnabled(true) 公开自己的 UID，
 * 接收端按 UID 对应的包名校验（系统进程或模块作用域包）；
 * 其它应用发来的广播直接丢弃（且不计入日志，避免被灌满）。
 *
 * 诊断模式关闭时直接丢弃批次：即使切换瞬间还有在途广播，
 * 也不会继续构建条目、投递落盘任务或产生文件写入。
 */
class LogIngestReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action
        // 仅唤醒进程的显式广播：无日志载荷，直接返回（进程已被系统拉起，后续广播/探测可送达）。
        if (action == LogExportProtocol.ACTION_LOG_WAKE) return
        if (action != LogExportProtocol.ACTION_LOG_BATCH) return
        if (!LogPolicy.shouldStore(VerboseLog.enabled)) return
        // 以 UID 为准校验（共享身份由系统背书），避免伪造包名绕过。
        val senderUid = runCatching { sentFromUid }.getOrNull() ?: -1
        if (!isTrustedUid(context, senderUid)) return
        val extras = intent.extras ?: return
        val pending = goAsync()
        ingest(context, extras) { runCatching { pending.finish() } }
    }

    internal companion object {
        /**
         * 把一批日志交给应用侧落盘；[onComplete] 在提交完成（或拒绝）时回调。
         *
         * @return true 表示这一批已被接收（会写入本地日志）；false 表示当前不能接收
         *   （诊断模式尚未在应用进程生效/配置未就绪/参数不完整），发送方应保留队列稍后重试。
         *   应用进程刚启动时 ContentProvider 早于 Application.onCreate 可用，此时 VerboseLog 还没
         *   按设置置位——返回 false 而不是「先答应再丢弃」，避免发送方把首批日志当已送达而丢失。
         */
        fun ingest(context: Context, extras: Bundle, onComplete: () -> Unit = {}): Boolean {
            if (!LogPolicy.shouldStore(VerboseLog.enabled)) {
                onComplete()
                return false
            }
            val texts = extras.getStringArrayList(LogExportProtocol.EXTRA_TEXTS) ?: run { onComplete(); return false }
            val priorities = extras.getIntArray(LogExportProtocol.EXTRA_PRIORITIES) ?: run { onComplete(); return false }
            val timestamps = extras.getLongArray(LogExportProtocol.EXTRA_TIMESTAMPS) ?: run { onComplete(); return false }
            val count = minOf(texts.size, priorities.size, timestamps.size)
            if (count <= 0) {
                onComplete()
                return false
            }
            val process = LogExportProtocol.sanitizeProcess(extras.getString(LogExportProtocol.EXTRA_PROCESS))
            val pid = extras.getInt(LogExportProtocol.EXTRA_PID, 0)
            val entries = ArrayList<ModuleLogStore.Entry>(count)
            for (index in 0 until count) {
                val text = texts[index] ?: continue
                if (text.isEmpty()) continue
                entries +=
                    ModuleLogStore.Entry(
                        timestamps[index],
                        priorities[index],
                        process,
                        pid,
                        text,
                    )
            }
            if (entries.isEmpty()) {
                onComplete()
                return false
            }
            try {
                ModuleLogStore.submitRemoteBatch(context.applicationContext ?: context, entries, onComplete)
                return true
            } catch (_: Throwable) {
                onComplete()
                return false
            }
        }

        /** 调用方 UID 是否为可信的模块作用域进程（系统进程或模块作用域包）。 */
        fun isTrustedUid(context: Context, senderUid: Int): Boolean {
            if (senderUid < 0) return false
            if (senderUid == Process.SYSTEM_UID) return true
            val packages =
                runCatching { context.packageManager.getPackagesForUid(senderUid) }.getOrNull()
                    ?: return false
            val trusted = LogExportProtocol.trustedSenderPackages(scopePackages(context))
            return packages.any { it in trusted }
        }

        /** 框架探测到的已授权作用域包名（含当前已加载模块的运行作用域）；未绑定为空，由静态兜底覆盖已知作用域。 */
        private fun scopePackages(context: Context): Set<String> {
            val app = context.applicationContext as? FreeApplication ?: return emptySet()
            return runCatching {
                    val state = app.frameworkConnectionRepository.state.value
                    state.moduleScopes + state.runningScopePackages
                }
                .getOrDefault(emptySet())
        }
    }
}

/**
 * 日志镜像待发送队列（纯逻辑，不依赖 Android）：按批取出，发送失败整批放回队首。
 *
 * 队列默认容量 [DEFAULT_CAPACITY] 行：应用进程长时间不可用（如框架重启期间 provider 持续失败）
 * 时不会无限占用宿主进程内存；超出容量丢弃最旧的行并累计 [droppedCount]，由发送端限频打日志。
 */
internal class LogMirrorQueue(private val capacity: Int = DEFAULT_CAPACITY) {
    class Entry(val timestamp: Long, val priority: Int, val text: String)

    private val pending = ArrayDeque<Entry>()

    val size: Int
        get() = pending.size

    /** 累计因超出容量而丢弃的行数。 */
    var droppedCount: Int = 0
        private set

    fun isEmpty(): Boolean = pending.isEmpty()

    fun clear() = pending.clear()

    /** 入队；超出容量时丢弃最旧的行。返回本次丢弃的行数（0 或 1）。 */
    fun add(entry: Entry): Int {
        pending.addLast(entry)
        var drops = 0
        while (pending.size > capacity) {
            pending.removeFirst()
            droppedCount++
            drops++
        }
        return drops
    }

    /** 发送失败时把整批按原顺序放回队首；若因此超出容量则丢弃最旧的行。返回本次丢弃的行数。 */
    fun requeueFront(batch: List<Entry>): Int {
        for (index in batch.indices.reversed()) {
            pending.addFirst(batch[index])
        }
        var drops = 0
        while (pending.size > capacity) {
            pending.removeLast()
            droppedCount++
            drops++
        }
        return drops
    }

    /** 按行数与字符预算取一批；队列非空时至少取一条，保证超大单行也能前进。 */
    fun takeBatch(maxLines: Int, maxChars: Int): List<Entry> {
        val result = ArrayList<Entry>(minOf(pending.size, maxLines))
        var chars = 0
        while (result.size < maxLines && pending.isNotEmpty()) {
            val next = pending.peekFirst() ?: break
            val estimate = next.text.length + 32
            if (result.isNotEmpty() && chars + estimate > maxChars) break
            pending.removeFirst()
            result.add(next)
            chars += estimate
        }
        return result
    }

    companion object {
        /** 默认容量：约 2 万行（正常 1~2 秒即可送达；仅应用进程长期不可用时才会触顶丢最旧行）。 */
        const val DEFAULT_CAPACITY = 20_000
    }
}

/**
 * 日志镜像发送路径的纯逻辑判定（可单测）。
 *
 * 优先走 ContentProvider（应用进程存活时是直接 binder 调用，不受后台广播延迟影响）；
 * 但 provider 解析失败（未声明/禁用）或所属应用被 force-stop/pm clear（[ApplicationInfo.FLAG_STOPPED]）时
 * 绝不调用 provider，避免 AMS 返回 null 让 ActivityThread 反复打印
 * `Failed to find provider info`。provider 调用失败后按指数退避探测，连续失败
 * [BROADCAST_FALLBACK_AFTER] 次后立即切换显式广播兜底（带 FLAG_INCLUDE_STOPPED_PACKAGES，
 * 可唤醒被停止/未启动的应用进程），后续批次继续走广播，直到下一次探测成功再回到 provider。
 */
internal object LogMirrorDeliveryRules {
    /** provider 连续不可用多少次后启用广播兜底（尽快兜底，不再每 1.5 秒重试刷屏）。 */
    const val BROADCAST_FALLBACK_AFTER = 2

    /** provider 不可用（进程未启动/AMS 返回 null/调用异常）的指数退避：2 秒起，封顶 5 分钟。 */
    const val PROVIDER_RETRY_BASE_MS = 2_000L
    const val PROVIDER_RETRY_MAX_MS = 300_000L

    /** provider 可达但应用侧尚未就绪（accepted=false）的指数退避：1 秒起，封顶 30 秒。 */
    const val NOT_READY_RETRY_BASE_MS = 1_000L
    const val NOT_READY_RETRY_MAX_MS = 30_000L

    /** 广播发送失败（显式接收器不可用/抛异常）的指数退避：2 秒起，封顶 60 秒。 */
    const val BROADCAST_RETRY_BASE_MS = 2_000L
    const val BROADCAST_RETRY_MAX_MS = 60_000L

    /** 是否降级广播兜底：未声明 provider 时立即广播；已声明确认失败达到阈值即切换。 */
    fun shouldFallbackToBroadcast(providerFailures: Int, providerDeclared: Boolean): Boolean =
        !providerDeclared || providerFailures >= BROADCAST_FALLBACK_AFTER

    /**
     * provider 当前是否可尝试：声明且启用、所属应用启用且不处于 stopped。
     * stopped 状态（force-stop/pm clear 后）AMS 不会启动 provider，直接调用只会让
     * ActivityThread 打 `Failed to find provider info`，应直接走显式广播唤醒与兜底。
     */
    fun canUseProvider(
        providerDeclared: Boolean,
        providerEnabled: Boolean,
        applicationEnabled: Boolean,
        applicationStopped: Boolean,
    ): Boolean =
        providerDeclared && providerEnabled && applicationEnabled && !applicationStopped

    /** 失败退避中的 provider 是否已到下一次探测时间；未失败过（failures<=0）立即探测。 */
    fun providerRetryDue(failures: Int, nowMs: Long, nextAttemptAtMs: Long): Boolean =
        failures <= 0 || nextAttemptAtMs <= 0L || nowMs >= nextAttemptAtMs

    fun providerRetryDelayMs(failures: Int): Long =
        exponentialBackoff(failures, PROVIDER_RETRY_BASE_MS, PROVIDER_RETRY_MAX_MS)

    fun notReadyRetryDelayMs(failures: Int): Long =
        exponentialBackoff(failures, NOT_READY_RETRY_BASE_MS, NOT_READY_RETRY_MAX_MS)

    fun broadcastRetryDelayMs(failures: Int): Long =
        exponentialBackoff(failures, BROADCAST_RETRY_BASE_MS, BROADCAST_RETRY_MAX_MS)

    private fun exponentialBackoff(failures: Int, baseMs: Long, maxMs: Long): Long {
        if (failures <= 0) return 0L
        var value = baseMs
        repeat(minOf(failures - 1, 20)) {
            if (value >= maxMs) return maxMs
            value = if (value > maxMs / 2) maxMs else value * 2
        }
        return value.coerceAtMost(maxMs)
    }
}

/**
 * 日志镜像发送端的采样/聚合（纯逻辑，可单测）。
 *
 * 高频非关键日志在窗口内按前缀聚合：同一前缀每个窗口只镜像第一条，后续重复丢弃并计数，
 * 下一窗口首条带 `_x<次数>` 标注被合并次数；同时限制每窗口非关键条数上限，防止突发刷屏。
 * WARN+ 与关键前缀（[LogKeyEvents.isKey]）始终放行，保证关键日志完整可用。
 */
internal class LogMirrorSampler(
    private val windowMs: Long = DEFAULT_WINDOW_MS,
    private val maxNonKeyPerWindow: Int = DEFAULT_MAX_NON_KEY_PER_WINDOW,
    private val maxPrefixes: Int = DEFAULT_MAX_PREFIXES,
) {
    class Decision(val keep: Boolean, val annotation: String? = null)

    private class PrefixState(var windowStart: Long, var suppressed: Int)

    private val prefixes = HashMap<String, PrefixState>()
    private var windowStart = Long.MIN_VALUE
    private var windowCount = 0
    private var pendingSuppressed = 0L

    /** 累计被采样丢弃的非关键行数。 */
    var suppressedTotal: Long = 0L
        private set

    /** 尚未汇总上报的被采样行数；由发送端按限频消费。 */
    val pendingSuppressedCount: Long
        get() = synchronized(this) { pendingSuppressed }

    fun accept(nowMs: Long, priority: Int, text: String): Decision {
        if (LogKeyEvents.isKey(priority, text)) return Decision(true)
        synchronized(this) {
            if (windowStart == Long.MIN_VALUE || nowMs - windowStart >= windowMs) {
                windowStart = nowMs
                windowCount = 0
            }
            val key = prefixKey(text)
            val state = prefixes[key]
            if (state != null && nowMs - state.windowStart < windowMs) {
                state.suppressed++
                pendingSuppressed++
                suppressedTotal++
                return Decision(false)
            }
            if (windowCount >= maxNonKeyPerWindow) {
                val st =
                    state
                        ?: PrefixState(nowMs, 0).also {
                            if (prefixes.size >= maxPrefixes) prefixes.clear()
                            prefixes[key] = it
                        }
                st.suppressed++
                pendingSuppressed++
                suppressedTotal++
                return Decision(false)
            }
            windowCount++
            val annotation =
                if (state != null && state.suppressed > 0) "_x" + (state.suppressed + 1) else null
            if (state == null) {
                if (prefixes.size >= maxPrefixes) prefixes.clear()
                prefixes[key] = PrefixState(nowMs, 0)
            } else {
                state.windowStart = nowMs
                state.suppressed = 0
            }
            return Decision(true, annotation)
        }
    }

    fun consumePendingSuppressed(): Long =
        synchronized(this) {
            val value = pendingSuppressed
            pendingSuppressed = 0L
            value
        }

    fun reset() =
        synchronized(this) {
            prefixes.clear()
            windowStart = Long.MIN_VALUE
            windowCount = 0
            pendingSuppressed = 0L
            suppressedTotal = 0L
        }

    private fun prefixKey(text: String): String {
        val end = text.indexOfFirst { it.isDigit() }
        val prefix = if (end > 0) text.substring(0, end) else text
        return prefix.take(64)
    }

    companion object {
        const val DEFAULT_WINDOW_MS = 1_000L
        const val DEFAULT_MAX_NON_KEY_PER_WINDOW = 24
        const val DEFAULT_MAX_PREFIXES = 256
    }
}

/**
 * 无 root 日志镜像发送端（运行在各 Hook 进程内）。
 *
 * Hook 进程不能直接写应用私有目录，但可以把 [ModuleLog] 已经产出的日志批量经 provider / 显式广播
 * 发给模块应用，由应用写入自己的私有目录。
 * - 只有 [ModuleLog] 真正 emit 的行才会进来，且仅在诊断模式（[VerboseLog.enabled]）开启时镜像；
 *   关闭时这里直接返回，不做格式化/脱敏/入队/采样；动态关闭时清空待发送队列、复位退避状态；
 * - 诊断模式开启时按 [LogMirrorSampler] 采样聚合：高频非关键日志按前缀限窗合并、每窗口有条数上限，
 *   放行行带 _x<次数>；WARN+ 与关键前缀始终保留；队列容量 [LogMirrorQueue.DEFAULT_CAPACITY]，
 *   仅在应用进程长期不可用时丢弃最旧行并限频记 LOG_MIRROR_DROP_*；
 * - 发送全部在独立后台线程完成（[senderExecutor]），system_server / SystemUI 主线程只做调度，
 *   不做 ContentResolver/Broadcast/PackageManager 同步调用；
 * - 优先经 ContentProvider（按解析出的显式 ComponentName 校验，应用 stopped/禁用时不调用，避免
 *   AMS 返回 null 导致 ActivityThread 反复打印 Failed to find provider info）；
 * - provider 不可用时先发显式唤醒广播，再按指数退避探测；连续失败到阈值后立即切换显式 ComponentName
 *   广播兜底（FLAG_INCLUDE_STOPPED_PACKAGES + FLAG_RECEIVER_FOREGROUND）；应用进程未就绪
 *   （accepted=false）则按单独指数退避重试并保留队列；恢复后自动回到 provider 路径；
 * - 单批受 Binder 载荷上限约束而分批发送；每轮 flush 限发送批次数，剩余队列稍后续发；
 * - 发送失败/上下文未就绪时不丢行、不抛异常、不写 ModuleLog（避免递归）。
 */
internal object LogMirror {
    private const val FLUSH_DELAY_MS = 1_000L
    private const val RETRY_DELAY_MS = 2_000L
    private const val CONTEXT_RESOLVE_INTERVAL_MS = 1_000L
    /** 每轮 flush 最多发送的批次数：不丢行，剩余批次稍后续发，避免长时间占用工作线程。 */
    private const val MAX_BATCHES_PER_FLUSH = 8
    private const val BATCH_TRIGGER_LINES = 24
    /** 队列未空时下一轮 flush 的最小间隔，避免突发日志把 CPU 占满。 */
    private const val MIN_FLUSH_INTERVAL_MS = 250L
    private const val SEND_FAIL_REPORT_INTERVAL_MS = 30_000L
    private const val DROP_REPORT_INTERVAL_MS = 30_000L
    private const val SAMPLE_REPORT_INTERVAL_MS = 30_000L

    @Volatile
    private var enabled = false

    @Volatile
    private var processLabel = "unknown"

    @Volatile
    private var hostContext: Context? = null

    private val pid: Int by lazy { Process.myPid() }

    /** 积压告警阈值（行数）：队列越过各阈值时各补一行 LOG_MIRROR_QUEUE_HIGH_<n>。 */
    private val highWaterMarks = intArrayOf(500, 2000, 5000, 10000, 50000)
    private var highWaterIndex = 0
    private var sendFailCount = 0

    /** 连续 provider 失败次数（未就绪 + 不可用）：用于日志标记。 */
    private var providerFailCount = 0

    /** 连续 provider 不可用次数（进程未启动/AMS 返回 null/调用异常）：达到阈值后广播兜底。 */
    private var providerUnavailableCount = 0

    /** 连续 provider 未就绪次数（应用进程已起但诊断模式尚未生效，accepted=false）。 */
    private var providerNotReadyCount = 0

    /** 连续广播发送失败次数。 */
    private var broadcastFailCount = 0

    /** 下次允许探测 provider 的单调节点（elapsedRealtime）。 */
    private var nextProviderAttemptAt = 0L

    /** 下次允许重发广播的单调节点（elapsedRealtime）。 */
    private var nextBroadcastAttemptAt = 0L

    /** 模块应用是否声明了日志接收 provider（4.3.3+ 均有）；首次发送时解析并缓存。 */
    @Volatile
    private var providerDeclared: Boolean? = null

    /** 显式解析出的 provider 组件（用于校验与诊断；provider 调用按 authority 走 binder）。 */
    private var providerComponent: ComponentName? = null
    private var providerPackageName: String = LogExportProtocol.RECEIVER_PACKAGE
    private var receiverResolved: Boolean? = null
    private var lastSendFailReportAt = 0L
    private var lastDropReportAt = 0L
    private var lastSampleReportAt = 0L

    private val sampler = LogMirrorSampler()
    private val lock = Any()
    private val queue = LogMirrorQueue()
    private var scheduled = false
    private var lastResolveAt = 0L

    /** 当前镜像发送端的进程标签；未启用（应用进程）时为 null。 */
    internal fun processLabelOrNull(): String? = if (enabled) processLabel else null

    private val handler: Handler? by lazy {
        runCatching { Handler(Looper.getMainLooper()) }.getOrNull()
    }

    /**
     * 实际发送在独立后台线程完成：system_server / SystemUI 主线程只负责调度，
     * 避免在关键路径上同步等待 ContentResolver/Broadcast/PackageManager。
     */
    private val senderExecutor: ExecutorService by lazy {
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "Free-LogMirror").apply { isDaemon = true }
        }
    }
    private val flushWorkQueued = AtomicBoolean(false)
    private val flushRunnable = Runnable { dispatchFlush() }

    private enum class ProviderOutcome {
        ACCEPTED,
        NOT_READY,
        UNAVAILABLE,
    }

    /** 由 ModuleMain 在每个作用域进程加载时调用一次。 */
    fun enable(name: String?) {
        if (enabled) return
        processLabel = LogExportProtocol.sanitizeProcess(name ?: "pid" + pid)
        enabled = true
    }

    /** 作用域进程拿到 Context 后尽早注入，避免安装阶段的日志只能等到反射可解析时才发出。 */
    fun attachHostContext(context: Context) {
        val app = context.applicationContext ?: context
        hostContext = app
        if (!enabled || !VerboseLog.enabled) return
        synchronized(lock) {
            if (!queue.isEmpty()) scheduleFlushLocked(0L)
        }
    }

    /**
     * 诊断模式切换回调（与 [VerboseLog.update] 同步触发）。
     *
     * 关闭时清空待发送队列、复位退避状态并取消已排队的 flush，避免旧日志继续广播；
     * 重新打开后由下一次 [record] 自然开始入队与探测，无需重启进程。
     */
    fun onDiagnosticModeChanged(enabledNow: Boolean) {
        if (enabledNow) return
        synchronized(lock) {
            queue.clear()
            sendFailCount = 0
            providerFailCount = 0
            providerUnavailableCount = 0
            providerNotReadyCount = 0
            broadcastFailCount = 0
            nextProviderAttemptAt = 0L
            nextBroadcastAttemptAt = 0L
            providerDeclared = null
            providerComponent = null
            providerPackageName = LogExportProtocol.RECEIVER_PACKAGE
            receiverResolved = null
            lastSendFailReportAt = 0L
            lastDropReportAt = 0L
            lastSampleReportAt = 0L
            sampler.reset()
        }
        ModuleLogStore.clearPendingLocal()
        if (enabled) {
            runCatching { handler?.removeCallbacks(flushRunnable) }
            synchronized(lock) { scheduled = false }
        }
    }

    /** 记录一行已经通过 ModuleLog 出口的日志。任何异常均在内部捕获并丢弃。 */
    fun record(priority: Int, code: String, throwable: Throwable?) {
        // 诊断模式关闭时不镜像：连格式化脱敏、采样与队列操作都不做。
        if (!enabled || !LogPolicy.shouldStore(VerboseLog.enabled)) return
        val now = System.currentTimeMillis()
        val decision = sampler.accept(now, priority, code)
        if (!decision.keep) {
            synchronized(lock) {
                if (!LogPolicy.shouldStore(VerboseLog.enabled)) return
                reportSampleDropLocked(now)
            }
            return
        }
        var text = formatLine(code, throwable)
        if (text.isEmpty()) return
        if (decision.annotation != null) {
            text = LogLineCap.cap(text + decision.annotation)
        }
        synchronized(lock) {
            if (!LogPolicy.shouldStore(VerboseLog.enabled)) return
            val drops = queue.add(LogMirrorQueue.Entry(now, priority, text))
            if (drops > 0) reportDropLocked(now)
            if (highWaterIndex < highWaterMarks.size && queue.size >= highWaterMarks[highWaterIndex]) {
                reportQueueHighLocked(now)
            }
            scheduleFlushLocked(if (queue.size >= BATCH_TRIGGER_LINES) 0L else FLUSH_DELAY_MS)
        }
    }

    /** 采样丢弃限频汇总：LOG_MIRROR_SAMPLE_DROP_n<累计>_w<本次窗口丢弃数>。 */
    private fun reportSampleDropLocked(now: Long) {
        val pending = sampler.pendingSuppressedCount
        if (pending <= 0L) return
        if (lastSampleReportAt != 0L && now - lastSampleReportAt < SAMPLE_REPORT_INTERVAL_MS) return
        val consumed = sampler.consumePendingSuppressed()
        if (consumed <= 0L) return
        lastSampleReportAt = now
        val text =
            formatLine(
                "LOG_MIRROR_SAMPLE_DROP_n" + sampler.suppressedTotal + "_w" + consumed,
                null,
            )
        if (text.isEmpty()) return
        queue.add(LogMirrorQueue.Entry(now, Log.INFO, text))
        scheduleFlushLocked(FLUSH_DELAY_MS)
    }

    /** 队列越过下一个阈值：补一行 LOG_MIRROR_QUEUE_HIGH_<当前行数>（直接入队，避免递归进 record）。 */
    private fun reportQueueHighLocked(now: Long) {
        while (highWaterIndex < highWaterMarks.size && queue.size >= highWaterMarks[highWaterIndex]) {
            highWaterIndex++
        }
        val text = formatLine("LOG_MIRROR_QUEUE_HIGH_n" + queue.size, null)
        if (text.isNotEmpty()) {
            queue.add(LogMirrorQueue.Entry(now, Log.INFO, text))
        }
    }

    /** 队列超容丢弃最旧行：限频补一行 LOG_MIRROR_DROP_n<累计丢行>_cap<上限>（直接入队，避免递归）。 */
    private fun reportDropLocked(now: Long) {
        if (lastDropReportAt != 0L && now - lastDropReportAt < DROP_REPORT_INTERVAL_MS) return
        lastDropReportAt = now
        val text =
            formatLine(
                "LOG_MIRROR_DROP_n" + queue.droppedCount +
                    "_cap" + LogMirrorQueue.DEFAULT_CAPACITY,
                null,
            )
        if (text.isNotEmpty()) {
            queue.add(LogMirrorQueue.Entry(now, Log.INFO, text))
        }
    }

    /** 发送失败汇总：首条立即上报，其后按 [SEND_FAIL_REPORT_INTERVAL_MS] 限频。 */
    private fun reportSendFailLocked(now: Long) {
        if (sendFailCount != 1 &&
            lastSendFailReportAt != 0L &&
            now - lastSendFailReportAt < SEND_FAIL_REPORT_INTERVAL_MS
        ) {
            return
        }
        lastSendFailReportAt = now
        val text =
            formatLine(
                "LOG_MIRROR_SEND_FAIL_n" + sendFailCount + "_p" + providerFailCount,
                null,
            )
        if (text.isNotEmpty()) {
            queue.add(LogMirrorQueue.Entry(now, Log.INFO, text))
        }
    }

    /** 直接补一行镜像管线状态（不经采样/递归进 record），用于兜底切换与恢复留痕。 */
    private fun enqueueInternalLocked(now: Long, code: String) {
        val text = formatLine(code, null)
        if (text.isNotEmpty()) {
            queue.add(LogMirrorQueue.Entry(now, Log.INFO, text))
        }
    }

    private fun formatLine(code: String, throwable: Throwable?): String {
        val raw = if (throwable == null) {
            code
        } else {
            code +
                " | " + throwable.javaClass.simpleName +
                (throwable.message?.takeIf { it.isNotEmpty() }?.let { ": " + it } ?: "")
        }
        val single = raw.replace('\n', ' ').replace('\r', ' ').trim()
        if (single.isEmpty()) return ""
        return LogLineCap.cap(LogRedactor.redact(single))
    }

    private fun scheduleFlushLocked(delayMs: Long) {
        if (scheduled) return
        val h = handler ?: return
        scheduled = true
        val posted =
            runCatching {
                    if (delayMs <= 0L) {
                        h.post(flushRunnable)
                    } else {
                        h.postDelayed(flushRunnable, delayMs)
                    }
                }
                .getOrDefault(false)
        if (!posted) scheduled = false
    }

    /** 主线程只负责触发；真正的解析/发送在后台线程执行，避免阻塞 system_server/SystemUI 关键路径。 */
    private fun dispatchFlush() {
        synchronized(lock) { scheduled = false }
        if (!flushWorkQueued.compareAndSet(false, true)) return
        val executor =
            runCatching { senderExecutor }.getOrNull()
                ?: run {
                    flushWorkQueued.set(false)
                    return
                }
        val submitted =
            runCatching {
                    executor.execute {
                        try {
                            runCatching {
                                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                            }
                            flush()
                        } finally {
                            flushWorkQueued.set(false)
                            synchronized(lock) {
                                if (
                                    enabled &&
                                        LogPolicy.shouldStore(VerboseLog.enabled) &&
                                        !queue.isEmpty() &&
                                        !scheduled
                                ) {
                                    scheduleFlushLocked(MIN_FLUSH_INTERVAL_MS)
                                }
                            }
                        }
                    }
                }
                .isSuccess
        if (!submitted) {
            flushWorkQueued.set(false)
            synchronized(lock) { scheduleFlushLocked(RETRY_DELAY_MS) }
        }
    }

    private fun flush() {
        val context = hostContext ?: resolveContextForFlush()
        if (context == null) {
            synchronized(lock) {
                if (!LogPolicy.shouldStore(VerboseLog.enabled)) {
                    queue.clear()
                    return
                }
                scheduleFlushLocked(RETRY_DELAY_MS)
            }
            return
        }

        // 显式解析 provider/接收器与所属应用状态；每轮 flush 只查询一次（后台线程执行），
        // 避免按批反复走 PackageManager binder。
        val providerDeclared = resolveProviderDeclared(context)
        val appEnabled =
            if (providerDeclared) isApplicationEnabled(context, providerPackageName) else false
        val appStopped =
            if (providerDeclared) isApplicationStopped(context, providerPackageName) else false
        val receiverOk = resolveReceiverEnabled(context)

        var batches = 0
        while (batches < MAX_BATCHES_PER_FLUSH) {
            val nowElapsed = SystemClock.elapsedRealtime()

            var batch: List<LogMirrorQueue.Entry> = emptyList()
            var attemptProvider = false
            synchronized(lock) {
                if (!LogPolicy.shouldStore(VerboseLog.enabled)) {
                    queue.clear()
                    return
                }
                if (!enabled || queue.isEmpty()) return
                val providerUsable =
                    LogMirrorDeliveryRules.canUseProvider(
                        providerDeclared,
                        providerDeclared,
                        appEnabled,
                        appStopped,
                    )
                val fallbackActive =
                    !providerUsable ||
                        LogMirrorDeliveryRules.shouldFallbackToBroadcast(
                            providerUnavailableCount,
                            providerDeclared,
                        )
                val providerDue =
                    providerUsable &&
                        LogMirrorDeliveryRules.providerRetryDue(
                            providerFailCount,
                            nowElapsed,
                            nextProviderAttemptAt,
                        )
                if (providerDue) {
                    attemptProvider = true
                } else if (fallbackActive) {
                    if (nextBroadcastAttemptAt > 0L && nowElapsed < nextBroadcastAttemptAt) {
                        scheduleFlushLocked(
                            (nextBroadcastAttemptAt - nowElapsed).coerceAtLeast(1L)
                        )
                        return
                    }
                } else {
                    val wait =
                        if (nextProviderAttemptAt > 0L) {
                            (nextProviderAttemptAt - nowElapsed).coerceAtLeast(1_000L)
                        } else {
                            RETRY_DELAY_MS
                        }
                    scheduleFlushLocked(wait)
                    return
                }
                batch =
                    queue.takeBatch(
                        LogExportProtocol.MAX_BATCH_LINES,
                        LogExportProtocol.MAX_BATCH_CHARS,
                    )
            }
            if (batch.isEmpty()) return
            batches++

            if (attemptProvider) {
                when (sendViaProvider(context, batch)) {
                    ProviderOutcome.ACCEPTED -> {
                        val nowWall = System.currentTimeMillis()
                        synchronized(lock) {
                            val recovered = providerFailCount
                            providerFailCount = 0
                            providerUnavailableCount = 0
                            providerNotReadyCount = 0
                            nextProviderAttemptAt = 0L
                            sendFailCount = 0
                            broadcastFailCount = 0
                            nextBroadcastAttemptAt = 0L
                            if (recovered > 0) {
                                enqueueInternalLocked(
                                    nowWall,
                                    "LOG_MIRROR_PROVIDER_RECOVERED_p" + recovered,
                                )
                            }
                        }
                        continue
                    }

                    ProviderOutcome.NOT_READY -> {
                        val nowWall = System.currentTimeMillis()
                        synchronized(lock) {
                            sendFailCount++
                            providerFailCount++
                            providerNotReadyCount++
                            providerUnavailableCount = 0
                            val delay =
                                LogMirrorDeliveryRules.notReadyRetryDelayMs(providerNotReadyCount)
                            nextProviderAttemptAt = nowElapsed + delay
                            reportSendFailLocked(nowWall)
                            val drops = queue.requeueFront(batch)
                            if (drops > 0) reportDropLocked(nowWall)
                            scheduleFlushLocked(delay)
                        }
                        return
                    }

                    ProviderOutcome.UNAVAILABLE -> {
                        val nowWall = System.currentTimeMillis()
                        var fallbackNow = false
                        var transition = false
                        synchronized(lock) {
                            sendFailCount++
                            providerFailCount++
                            providerUnavailableCount++
                            providerNotReadyCount = 0
                            val delay =
                                LogMirrorDeliveryRules.providerRetryDelayMs(
                                    providerUnavailableCount
                                )
                            nextProviderAttemptAt = nowElapsed + delay
                            fallbackNow =
                                LogMirrorDeliveryRules.shouldFallbackToBroadcast(
                                    providerUnavailableCount,
                                    providerDeclared = true,
                                )
                            transition =
                                fallbackNow &&
                                    providerUnavailableCount ==
                                        LogMirrorDeliveryRules.BROADCAST_FALLBACK_AFTER
                            reportSendFailLocked(nowWall)
                            if (transition) {
                                enqueueInternalLocked(
                                    nowWall,
                                    "LOG_MIRROR_FALLBACK_BROADCAST_p" +
                                        providerFailCount +
                                        "_next" + delay,
                                )
                            }
                            if (!fallbackNow) {
                                val drops = queue.requeueFront(batch)
                                if (drops > 0) reportDropLocked(nowWall)
                                scheduleFlushLocked(delay)
                            }
                        }
                        if (!fallbackNow) {
                            // 首次失败立即用显式 ComponentName 发唤醒广播，尝试拉起应用进程。
                            sendWakeBroadcast(context)
                            return
                        }
                        if (!receiverOk) {
                            synchronized(lock) {
                                broadcastFailCount++
                                nextBroadcastAttemptAt =
                                    nowElapsed +
                                        LogMirrorDeliveryRules.broadcastRetryDelayMs(
                                            broadcastFailCount
                                        )
                                val drops = queue.requeueFront(batch)
                                if (drops > 0) reportDropLocked(nowWall)
                                scheduleFlushLocked(MIN_FLUSH_INTERVAL_MS)
                            }
                            return
                        }
                        val sent = sendViaBroadcast(context, batch)
                        if (sent) {
                            synchronized(lock) {
                                sendFailCount = 0
                                broadcastFailCount = 0
                                nextBroadcastAttemptAt = 0L
                            }
                            continue
                        }
                        synchronized(lock) {
                            sendFailCount++
                            broadcastFailCount++
                            val delay =
                                LogMirrorDeliveryRules.broadcastRetryDelayMs(broadcastFailCount)
                            nextBroadcastAttemptAt = nowElapsed + delay
                            reportSendFailLocked(nowWall)
                            val drops = queue.requeueFront(batch)
                            if (drops > 0) reportDropLocked(nowWall)
                            scheduleFlushLocked(delay)
                        }
                        return
                    }
                }
            } else {
                // 广播兜底：provider 未声明/被停止/退避期，或旧版应用。
                if (!receiverOk) {
                    val nowWall = System.currentTimeMillis()
                    synchronized(lock) {
                        sendFailCount++
                        broadcastFailCount++
                        val delay =
                            LogMirrorDeliveryRules.broadcastRetryDelayMs(broadcastFailCount)
                        nextBroadcastAttemptAt = nowElapsed + delay
                        reportSendFailLocked(nowWall)
                        val drops = queue.requeueFront(batch)
                        if (drops > 0) reportDropLocked(nowWall)
                        scheduleFlushLocked(delay)
                    }
                    return
                }
                val sent = sendViaBroadcast(context, batch)
                if (sent) {
                    synchronized(lock) {
                        sendFailCount = 0
                        broadcastFailCount = 0
                        nextBroadcastAttemptAt = 0L
                    }
                } else {
                    val nowWall = System.currentTimeMillis()
                    synchronized(lock) {
                        sendFailCount++
                        broadcastFailCount++
                        val delay =
                            LogMirrorDeliveryRules.broadcastRetryDelayMs(broadcastFailCount)
                        nextBroadcastAttemptAt = nowElapsed + delay
                        reportSendFailLocked(nowWall)
                        val drops = queue.requeueFront(batch)
                        if (drops > 0) reportDropLocked(nowWall)
                        scheduleFlushLocked(delay)
                    }
                    return
                }
            }
        }
        synchronized(lock) {
            if (!LogPolicy.shouldStore(VerboseLog.enabled)) {
                queue.clear()
                return
            }
            if (!queue.isEmpty()) scheduleFlushLocked(MIN_FLUSH_INTERVAL_MS)
        }
    }

    /** 后台线程解析 Context（反射兜底），失败时限频重试。 */
    private fun resolveContextForFlush(): Context? {
        val now = SystemClock.elapsedRealtime()
        synchronized(lock) {
            if (now - lastResolveAt < CONTEXT_RESOLVE_INTERVAL_MS) return null
            lastResolveAt = now
        }
        val resolved = resolveContext() ?: return null
        hostContext = resolved
        return resolved
    }

    @SuppressLint("PrivateApi")
    private fun resolveContext(): Context? =
        runCatching {
            val activityThread = Class.forName("android.app.ActivityThread")
            val application =
                activityThread.getMethod("currentApplication").invoke(null) as? Context
            if (application != null) {
                return@runCatching application.applicationContext ?: application
            }
            val thread =
                activityThread.getMethod("currentActivityThread").invoke(null)
                    ?: return@runCatching null
            val fromThread =
                runCatching {
                    activityThread.getMethod("getApplication").invoke(thread) as? Context
                }.getOrNull()
            if (fromThread != null) {
                return@runCatching fromThread.applicationContext ?: fromThread
            }
            runCatching {
                activityThread.getMethod("getSystemContext").invoke(thread) as? Context
            }.getOrNull()
        }.getOrNull()

    /** 显式解析 provider：返回是否声明且启用；解析出 ComponentName/包名缓存供状态检查。 */
    private fun resolveProviderDeclared(context: Context): Boolean {
        providerDeclared?.let { return it }
        val info: ProviderInfo? =
            runCatching {
                    context.packageManager.resolveContentProvider(
                        LogExportProtocol.LOG_AUTHORITY,
                        0,
                    )
                }
                .getOrNull()
        val declared = info != null && info.enabled && info.exported
        if (info != null) {
            runCatching {
                    providerComponent = ComponentName(info.packageName, info.name)
                    providerPackageName =
                        info.packageName?.takeIf { it.isNotBlank() }
                            ?: LogExportProtocol.RECEIVER_PACKAGE
                }
                .onFailure {
                    providerComponent = null
                    providerPackageName = LogExportProtocol.RECEIVER_PACKAGE
                }
        }
        providerDeclared = declared
        return declared
    }

    private fun isApplicationEnabled(context: Context, packageName: String): Boolean =
        runCatching {
                context.packageManager
                    .getApplicationInfo(packageName, 0)
                    .enabled
            }
            .getOrDefault(true)

    /** 应用是否被 force-stop/pm clear 置为 stopped：此时 provider 不可启动，直接走广播唤醒。 */
    private fun isApplicationStopped(context: Context, packageName: String): Boolean =
        runCatching {
                val info = context.packageManager.getApplicationInfo(packageName, 0)
                (info.flags and ApplicationInfo.FLAG_STOPPED) != 0
            }
            .getOrDefault(false)

    /** 显式解析广播接收器 ComponentName；查询失败时仍按显式组件尝试发送（避免可见性误判）。 */
    private fun resolveReceiverEnabled(context: Context): Boolean {
        receiverResolved?.let { return it }
        val component =
            ComponentName(LogExportProtocol.RECEIVER_PACKAGE, LogExportProtocol.RECEIVER_CLASS)
        val enabled =
            runCatching {
                    context.packageManager.getReceiverInfo(component, 0).enabled
                }
                .getOrDefault(true)
        receiverResolved = enabled
        return enabled
    }

    /** 发送一批日志：后台线程调用 provider，区分未就绪/不可用，供退避与广播兜底决策。 */
    private fun sendViaProvider(
        context: Context,
        batch: List<LogMirrorQueue.Entry>,
    ): ProviderOutcome {
        val extras = buildExtras(batch)
        val uri = Uri.parse("content://" + LogExportProtocol.LOG_AUTHORITY)
        val client: ContentProviderClient? =
            try {
                context.contentResolver.acquireUnstableContentProviderClient(uri)
            } catch (_: Throwable) {
                null
            }
        if (client == null) return ProviderOutcome.UNAVAILABLE
        return try {
            val result = client.call(LogExportProtocol.METHOD_LOG_BATCH, null, extras)
            if (result == null) {
                ProviderOutcome.NOT_READY
            } else if (result.getBoolean(LogExportProtocol.KEY_ACCEPTED)) {
                ProviderOutcome.ACCEPTED
            } else {
                ProviderOutcome.NOT_READY
            }
        } catch (_: Throwable) {
            ProviderOutcome.UNAVAILABLE
        } finally {
            runCatching { client.close() }
        }
    }

    private fun buildExtras(batch: List<LogMirrorQueue.Entry>): Bundle {
        val texts = ArrayList<String>(batch.size)
        val timestamps = LongArray(batch.size)
        val priorities = IntArray(batch.size)
        batch.forEachIndexed { index, entry ->
            texts.add(entry.text)
            timestamps[index] = entry.timestamp
            priorities[index] = entry.priority
        }
        return Bundle().apply {
            putStringArrayList(LogExportProtocol.EXTRA_TEXTS, texts)
            putLongArray(LogExportProtocol.EXTRA_TIMESTAMPS, timestamps)
            putIntArray(LogExportProtocol.EXTRA_PRIORITIES, priorities)
            putString(LogExportProtocol.EXTRA_PROCESS, processLabel)
            putInt(LogExportProtocol.EXTRA_PID, pid)
        }
    }

    private fun shareIdentityOptions(): Bundle =
        BroadcastOptions.makeBasic()
            .setShareIdentityEnabled(true)
            .toBundle()

    /**
     * 显式 ComponentName 广播兜底：FLAG_INCLUDE_STOPPED_PACKAGES 允许唤醒 force-stop/pm clear 后的
     * 应用进程；FLAG_RECEIVER_FOREGROUND 降低后台广播被延迟投递的概率。
     */
    private fun sendViaBroadcast(
        context: Context,
        batch: List<LogMirrorQueue.Entry>,
    ): Boolean =
        try {
            val intent =
                Intent(LogExportProtocol.ACTION_LOG_BATCH)
                    .setPackage(LogExportProtocol.RECEIVER_PACKAGE)
                    .setClassName(
                        LogExportProtocol.RECEIVER_PACKAGE,
                        LogExportProtocol.RECEIVER_CLASS,
                    )
                    .addFlags(
                        Intent.FLAG_RECEIVER_FOREGROUND or
                            Intent.FLAG_INCLUDE_STOPPED_PACKAGES
                    )
            intent.putExtras(buildExtras(batch))
            context.sendBroadcast(intent, null, shareIdentityOptions())
            true
        } catch (_: Throwable) {
            false
        }

    /** 显式唤醒广播：不带日志，只用于 provider 不可用时拉起应用进程，不产生业务副作用。 */
    private fun sendWakeBroadcast(context: Context) {
        try {
            val intent =
                Intent(LogExportProtocol.ACTION_LOG_WAKE)
                    .setPackage(LogExportProtocol.RECEIVER_PACKAGE)
                    .setClassName(
                        LogExportProtocol.RECEIVER_PACKAGE,
                        LogExportProtocol.RECEIVER_CLASS,
                    )
                    .addFlags(
                        Intent.FLAG_RECEIVER_FOREGROUND or
                            Intent.FLAG_INCLUDE_STOPPED_PACKAGES
                    )
            context.sendBroadcast(intent, null, shareIdentityOptions())
        } catch (_: Throwable) {
            // 唤醒失败不影响队列退避与后续广播兜底。
        }
    }
}
/**
 * 本地日志采集的纯逻辑闸门（不依赖 Android，便于单测）。
 *
 * 只有诊断模式开启时才采集、镜像并落盘日志；关闭时任何级别（包括 WARN/ERROR）
 * 都不进本地日志，因为关闭状态下应用内也看不到日志。
 */
internal object LogPolicy {
    /** 当前诊断模式是否应把日志写入本地诊断日志。 */
    fun shouldStore(verboseEnabled: Boolean): Boolean = verboseEnabled

    /**
     * 是否应在设置变更时清空历史日志：只在诊断模式从开启切到关闭这一刻清空。
     * 关闭状态下再次保存/启动不清空（此时本就不会产生本地日志）。
     */
    fun shouldClearHistory(verboseBefore: Boolean, verboseAfter: Boolean): Boolean =
        verboseBefore && !verboseAfter
}

/**
 * 日志脱敏：日志会落盘并可能被用户分享，常见凭据字段统一替换为 ***。
 *
 * 只在发送端与落盘端各做一次轻量正则替换，不改变正常诊断码的可读性。
 */
internal object LogRedactor {
    private val SECRET_PAIR_EN = Regex(
        "(?i)\\b(password|passwd|pwd|secret|token|access_token|refresh_token|api_key|api-key|apikey|authorization|cookie|credential|private_key|private-key)\\b(\\s*[:=]\\s*)(\"[^\"]*\"|'[^']*'|[^\\s,;]+)",
    )
    private val SECRET_PAIR_ZH = Regex(
        "(密码|口令|密钥|令牌)(\\s*[:=：]\\s*)(\"[^\"]*\"|'[^']*'|[^\\s,;，；]+)",
    )
    private val BEARER = Regex("(?i)\\bBearer\\s+[A-Za-z0-9._~+/=-]{8,}")
    private val URL_CREDENTIALS = Regex("(?i)(https?://)[^\\s/@]+:[^\\s/@]+@")

    fun redact(input: String): String {
        if (input.isEmpty()) return input
        var out = SECRET_PAIR_EN.replace(input) { match ->
            match.groupValues[1] + match.groupValues[2] + "***"
        }
        out = SECRET_PAIR_ZH.replace(out) { match ->
            match.groupValues[1] + match.groupValues[2] + "***"
        }
        out = BEARER.replace(out, "Bearer ***")
        out = URL_CREDENTIALS.replace(out) { match -> match.groupValues[1] + "***@" }
        return out
    }
}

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

    /** 启动摘要环形缓冲：诊断模式关闭期间也保留关键事件，开启时一次性冲刷。 */
    private val bootDigest = LogBootDigest()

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
     *
     * 语义分三类（API 拆分，避免「一次性」与「可重复」混用）：
     * - [infoOnce]（旧名 [info]）：同一个 code 前缀（到第一个数字为止）在进程内只输出一次；
     * - [infoRepeatable]：不去重，每次调用都输出（用于连接/断开/状态变化等可重复事件）；
     * - [raw]：绕过诊断开关与去重（安装汇总与一次性 dump 使用，落盘仍受诊断开关约束）。
     * 三类 INFO 与 [warn] 都会进入启动摘要（相同行只留一份），诊断开启时一次性冲刷。
     */
    fun info(code: String, throwable: Throwable? = null) = infoOnce(code, throwable)

    /** 进程内只输出一次的状态日志（按到第一个数字为止的前缀去重）。 */
    fun infoOnce(code: String, throwable: Throwable? = null) {
        if (InstallReport.recording) {
            InstallReport.mark(code)
            return
        }
        // 同一个 code 在进程内只输出一次：正常路径重复触发没有信息量，
        // 真正要看的是"出现过没有"，以及出现异常时的 WARN（那条不去重）。
        if (!emitted.add(stableKey(code))) return
        bootDigest.add(briefLine("I", code, throwable))
        if (!VerboseLog.enabled) return
        emit(Log.INFO, code, throwable)
    }

    /**
     * 可重复的状态日志：不去重，只受诊断模式控制（连接/断开/状态变化等事件使用）。
     *
     * 不并入安装汇总：安装阶段内发生的运行期事件（如插件连接）仍按原样输出与进入启动摘要，
     * 不会被 InstallReport 收走而只剩计数。
     */
    fun infoRepeatable(code: String, throwable: Throwable? = null) {
        bootDigest.add(briefLine("I", code, throwable))
        if (!VerboseLog.enabled) return
        emit(Log.INFO, code, throwable)
    }

    /** 只写入启动摘要、不输出到日志流：诊断关闭期间也要留痕的关键状态。 */
    fun brief(code: String, throwable: Throwable? = null) {
        bootDigest.add(briefLine("I", code, throwable))
    }

    /** 原样写入启动摘要的一行（安装项/失败/汇总等已自带级别前缀的内容使用）。 */
    internal fun digest(line: String) {
        bootDigest.add(line)
    }

    private fun briefLine(level: String, code: String, throwable: Throwable?): String {
        val text =
            if (throwable == null) {
                code
            } else {
                code +
                    " | " + throwable.javaClass.simpleName +
                    (throwable.message?.takeIf { it.isNotEmpty() }?.let { ": " + it } ?: "")
            }
        return level + " " + text
    }

    /**
     * 诊断模式开启：冲刷启动摘要并清空一次性集合，让可重复状态重新输出。
     *
     * 先输出 `DIAG_MODE_ON_<进程>` 与 `DIAG_BOOT_DIGEST_BEGIN/END` 包裹的摘要行，
     * 摘要里是诊断开启前发生的关键事件（安装项、失败、配置摘要、插件/图标状态）。
     * 仅在 Hook 进程调用（[LogMirror] 已启用并带进程标签时输出 `DIAG_MODE_ON`）。
     */
    internal fun onDiagnosticEnabled(processLabel: String?) {
        emitted.clear()
        val lines = bootDigest.snapshot()
        bootDigest.clear()
        if (processLabel != null) emit(Log.INFO, "DIAG_MODE_ON_" + processLabel, null)
        emit(Log.INFO, "DIAG_BOOT_DIGEST_BEGIN_n" + lines.size, null)
        for (line in lines) emit(Log.INFO, line, null)
        emit(Log.INFO, "DIAG_BOOT_DIGEST_END_n" + lines.size, null)
    }

    /** 诊断模式关闭：清空启动摘要（历史日志由应用侧一并清空）。 */
    internal fun onDiagnosticDisabled() {
        bootDigest.clear()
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
        bootDigest.add(briefLine("W", code, throwable))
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
            // logcat 不可用（如单元测试的 android.jar 桩）不能影响后续镜像与摘要出口。
            runCatching { Log.println(priority, TAG, code + (throwable?.let { " | " + it } ?: "")) }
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

/**
 * 模块日志的应用侧存储与导出（无需 root）。
 *
 * 日志来源有两路：
 * - Hook 进程把 ModuleLog 日志批量广播过来（[LogIngestReceiver]），落盘到这里；
 * - 应用进程自己的 ModuleLog 出口直接写进来（[submitLocal]）。
 *
 * 存储全部在 filesDir/logs 下：当前文件 module.log 与最多 2 个轮转备份
 * （module.1.log、module.2.log），单文件 256 KB，总上限约 768 KB；
 * 单行 600 字符，超大日志自动轮转淘汰最旧文件，避免无限增长。
 * 写入统一在单线程执行器里完成，导出读取用同一把锁，不会读到半行。
 * 只有诊断模式开启时接收并落盘日志；关闭时不接收、不落盘任何日志（见 [LogPolicy]）。
 */
internal object ModuleLogStore {
    private const val LOG_DIR = "logs"
    internal const val EXPORT_CACHE_DIR = "log_export"
    private const val ACTIVE_FILE = "module.log"
    private const val BACKUP_PREFIX = "module."
    private const val MAX_BACKUP_FILES = 2
    private const val MAX_FILE_BYTES = 256 * 1024

    /** 关键事件独立文件：只收 WARN+ 与关键前缀，轮转容量比详细流小、保留更久。 */
    private const val KEY_FILE = "key.log"
    private const val KEY_BACKUP_PREFIX = "key."
    private const val KEY_MAX_BACKUP_FILES = 1
    private const val KEY_MAX_FILE_BYTES = 128 * 1024

    private const val MAX_LINE_CHARS = LogExportProtocol.MAX_LINE_CHARS
    private const val MIN_VALID_TIMESTAMP = 946_684_800_000L
    private const val FUTURE_TOLERANCE_MS = 5 * 60 * 1000L
    private const val TIME_PATTERN = "yyyy-MM-dd HH:mm:ss.SSS"
    private const val FILE_TIME_PATTERN = "yyyyMMdd-HHmmss"
    private const val SESSION_PREFS = "diag_session"
    private const val SESSION_KEY = "started_ms"
    private val PROCESS_PATTERN = Regex("^\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}\\.\\d{3} [A-Z]/([^\\[]+)\\[")

    class Entry(
        val timestamp: Long,
        val priority: Int,
        val process: String,
        val pid: Int,
        val text: String,
    )

    private val executor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "Free-LogStore").apply { isDaemon = true }
    }
    private val lock = Any()

    /** 应用进程本地日志的待落盘队列：同批合并写入，减少高频逐行打开文件/投递任务。 */
    private const val LOCAL_PENDING_CAPACITY = 4_096
    private const val LOCAL_BATCH_MAX = 64
    private val localLock = Any()
    private val localPending = ArrayDeque<Entry>()
    private var localDrainQueued = false

    /**
     * 最近一次导出后清空日志的时间戳（毫秒）。
     *
     * 清空与写入共用 [lock]：已经排入执行器或在途广播的旧日志即使晚到，
     * 只要其原始时间戳不晚于该值，就会在落盘前被丢弃，不会在清空后重新出现。
     * 0 表示尚未清空过。
     */
    @Volatile
    private var clearedThroughMs = 0L
    private val formatter =
        DateTimeFormatter.ofPattern(TIME_PATTERN).withZone(ZoneId.systemDefault())
    private val fileNameFormatter =
        DateTimeFormatter.ofPattern(FILE_TIME_PATTERN).withZone(ZoneId.systemDefault())

    /**
     * 应用进程自己的日志：仅诊断模式开启时格式化、脱敏后批量异步落盘；
     * 关闭时在入口直接返回，不做格式化/脱敏，也不向执行器投递任务。
     *
     * 高频日志先进入 [localPending]，执行器一次任务按批（最多 [LOCAL_BATCH_MAX] 行）落盘，
     * 避免每行一次任务/一次文件打开；队列有上限，极端突发时丢最旧行防止内存膨胀。
     */
    fun submitLocal(context: Context, priority: Int, code: String, throwable: Throwable?) {
        if (!LogPolicy.shouldStore(VerboseLog.enabled)) return
        val text = formatLocalText(code, throwable)
        if (text.isEmpty()) return
        val appContext = context.applicationContext ?: context
        val entry = Entry(System.currentTimeMillis(), priority, "app", Process.myPid(), text)
        synchronized(localLock) {
            while (localPending.size >= LOCAL_PENDING_CAPACITY) localPending.removeFirst()
            localPending.addLast(entry)
        }
        scheduleLocalDrain(appContext)
    }

    /** 仅排空 [localPending]，不引入新日志；已有任务在跑时不重复投递。 */
    private fun scheduleLocalDrain(appContext: Context) {
        synchronized(localLock) {
            if (localDrainQueued || localPending.isEmpty()) return
            localDrainQueued = true
        }
        try {
            executor.execute {
                try {
                    while (true) {
                        val batch: List<Entry>? =
                            synchronized(localLock) {
                                if (localPending.isEmpty()) {
                                    localDrainQueued = false
                                    null
                                } else {
                                    val out =
                                        ArrayList<Entry>(
                                            minOf(localPending.size, LOCAL_BATCH_MAX)
                                        )
                                    while (out.size < LOCAL_BATCH_MAX && localPending.isNotEmpty()) {
                                        out += localPending.removeFirst()
                                    }
                                    if (localPending.isEmpty()) localDrainQueued = false
                                    out
                                }
                            }
                        if (batch == null) return@execute
                        if (!LogPolicy.shouldStore(VerboseLog.enabled)) {
                            synchronized(localLock) { localPending.clear() }
                            continue
                        }
                        runCatching { appendBatchLocked(appContext, batch) }
                    }
                } finally {
                    val more: Boolean
                    synchronized(localLock) {
                        localDrainQueued = false
                        more = localPending.isNotEmpty()
                    }
                    if (more) scheduleLocalDrain(appContext)
                }
            }
        } catch (_: Throwable) {
            synchronized(localLock) { localDrainQueued = false }
        }
    }

    /** 诊断模式关闭/清空时丢弃尚未落盘的本地待写日志。 */
    internal fun clearPendingLocal() {
        synchronized(localLock) { localPending.clear() }
    }

    /** 接收 Hook 进程广播的日志批次；仅诊断模式开启时落盘，关闭时丢弃并回调 [onComplete]。 */
    fun submitRemoteBatch(context: Context, entries: List<Entry>, onComplete: () -> Unit) {
        if (entries.isEmpty()) {
            runCatching { onComplete() }
            return
        }
        if (!LogPolicy.shouldStore(VerboseLog.enabled)) {
            runCatching { onComplete() }
            return
        }
        val appContext = context.applicationContext ?: context
        try {
            executor.execute {
                try {
                    if (LogPolicy.shouldStore(VerboseLog.enabled)) {
                        runCatching { appendBatchLocked(appContext, entries) }
                    }
                } finally {
                    runCatching { onComplete() }
                }
            }
        } catch (_: Throwable) {
            runCatching { onComplete() }
        }
    }

    fun hasLogs(context: Context): Boolean {
        val appContext = context.applicationContext ?: context
        synchronized(lock) {
            return (logFiles(appContext) + keyFiles(appContext)).any { file ->
                file.isFile && file.length() > 0L
            }
        }
    }

    /**
     * 导出成功后清空历史日志：删除当前文件与全部轮转备份，并记录清空时间点，
     * 使清空之前产生但仍在执行器/广播队列里的日志不会再被写入。
     *
     * 与写入使用同一把 [lock]（写入任务在单线程执行器里也持有该锁），
     * 因此不会与落盘/导出读取并发而读到半行或删掉新日志文件。
     * 只清理 filesDir/logs 下的历史日志；cacheDir/log_export 中刚交给分享目标的
     * 导出文件保持不动，待下次导出时按原有逻辑清理过期副本。
     * 清空后不主动写入任何日志，下一次导出只会包含此后新产生的日志（加导出头）。
     */
    fun clearLogs(context: Context) {
        val appContext = context.applicationContext ?: context
        val cutoff = System.currentTimeMillis()
        clearPendingLocal()
        synchronized(lock) {
            if (cutoff > clearedThroughMs) clearedThroughMs = cutoff
            for (file in logFiles(appContext) + keyFiles(appContext)) {
                runCatching {
                    if (file.exists()) file.delete()
                }
            }
        }
    }

    /**
     * 关闭诊断模式时清理全部历史日志：
     * - filesDir/logs 下当前文件与轮转备份（并记录清空时间点，拒绝清空前的旧广播）；
     * - cacheDir/log_export 下已生成的导出副本，避免旧详细日志继续被读取。
     *
     * 与导出后调用的 [clearLogs] 区分：后者必须保留刚交给分享目标的缓存文件，
     * 这里只用于「开启 → 关闭」诊断模式时的历史清理。
     */
    fun clearHistory(context: Context) {
        val appContext = context.applicationContext ?: context
        clearLogs(appContext)
        clearDiagnosticSessionStart(appContext)
        val dir = File(appContext.cacheDir, EXPORT_CACHE_DIR)
        runCatching {
            dir.listFiles()?.forEach { stale ->
                if (stale.isFile) stale.delete() else stale.deleteRecursively()
            }
        }
    }

    /** 记录诊断模式本次开启的时刻（跨应用进程重启保留），导出头展示用。 */
    fun markDiagnosticSessionStart(context: Context) {
        val appContext = context.applicationContext ?: context
        val now = System.currentTimeMillis()
        runCatching {
            appContext
                .getSharedPreferences(SESSION_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putLong(SESSION_KEY, now)
                .apply()
        }
    }

    private fun clearDiagnosticSessionStart(context: Context) {
        runCatching {
            context
                .getSharedPreferences(SESSION_PREFS, Context.MODE_PRIVATE)
                .edit()
                .remove(SESSION_KEY)
                .apply()
        }
    }

    private fun formatSessionStart(context: Context): String {
        val ms =
            runCatching {
                context.getSharedPreferences(SESSION_PREFS, Context.MODE_PRIVATE).getLong(SESSION_KEY, 0L)
            }.getOrDefault(0L)
        return if (ms <= 0L) "-" else formatter.format(Instant.ofEpochMilli(ms))
    }

    /** 导出时扫描一批日志文件得到的覆盖信息。 */
    private class FileScan(
        val files: Int,
        val lines: Int,
        val first: String,
        val last: String,
        val truncated: Int,
    )

    /** 逐文件拼接并按行统计行数、起止时间、截断行数与出现过的进程。 */
    private fun scanFiles(
        files: List<File>,
        out: StringBuilder,
        processes: MutableSet<String>,
    ): FileScan {
        var count = 0
        var lines = 0
        var first = ""
        var last = ""
        var truncated = 0
        for (file in files) {
            if (!file.isFile) continue
            val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: continue
            if (text.isEmpty()) continue
            count++
            out.append(text)
            if (!text.endsWith("\n")) out.append('\n')
            for (line in text.lineSequence()) {
                if (line.isEmpty()) continue
                lines++
                val stamp = line.take(23)
                if (first.isEmpty()) first = stamp
                last = stamp
                if (line.contains("…[+")) truncated++
                val match = PROCESS_PATTERN.find(line)
                if (match != null) processes += match.groupValues[1]
            }
        }
        return FileScan(count, lines, first, last, truncated)
    }

    /** 生成导出文本（带版本/设备/环境/覆盖头 + 关键事件段 + 详细日志段）；没有日志时返回 null。 */
    fun buildExportText(context: Context, verboseEnabled: Boolean): String? {
        val appContext = context.applicationContext ?: context
        val detail = StringBuilder()
        val keys = StringBuilder()
        val processes = LinkedHashSet<String>()
        val coverage: LogCoverageFacts
        synchronized(lock) {
            val detailScan = scanFiles(logFiles(appContext), detail, processes)
            val keyScan = scanFiles(keyFiles(appContext), keys, processes)
            coverage =
                LogCoverageFacts(
                    moduleFiles = detailScan.files,
                    moduleLines = detailScan.lines,
                    moduleFirst = detailScan.first,
                    moduleLast = detailScan.last,
                    keyFiles = keyScan.files,
                    keyLines = keyScan.lines,
                    keyFirst = keyScan.first,
                    keyLast = keyScan.last,
                    sessionStart = formatSessionStart(appContext),
                    truncatedLines = detailScan.truncated + keyScan.truncated,
                )
        }
        val detailBody = detail.toString()
        val keyBody = keys.toString()
        if (detailBody.isBlank() && keyBody.isBlank()) return null
        return buildString {
            append(buildHeader(appContext, verboseEnabled, coverage, processes.toList()))
            append('\n')
            if (keyBody.isNotBlank()) {
                append(appContext.getString(R.string.log_export_key_begin))
                append('\n')
                append(keyBody)
                if (!keyBody.endsWith("\n")) append('\n')
                append(appContext.getString(R.string.log_export_key_end))
                append('\n')
            }
            append(appContext.getString(R.string.log_export_log_begin))
            append('\n')
            append(detailBody)
            if (!detailBody.endsWith("\n")) append('\n')
            append(appContext.getString(R.string.log_export_log_end))
            append('\n')
        }
    }

    fun suggestedFileName(): String {
        val stamp = fileNameFormatter.format(Instant.now())
        return "Free-logs-" + stamp + ".txt"
    }

    private fun formatLocalText(code: String, throwable: Throwable?): String {
        val raw = if (throwable == null) {
            code
        } else {
            code +
                " | " + throwable.javaClass.simpleName +
                (throwable.message?.takeIf { it.isNotEmpty() }?.let { ": " + it } ?: "")
        }
        val single = raw.replace('\n', ' ').replace('\r', ' ').trim()
        if (single.isEmpty()) return ""
        return capLine(LogRedactor.redact(single))
    }

    private fun appendBatchLocked(context: Context, entries: List<Entry>) {
        val dir = File(context.filesDir, LOG_DIR)
        if (!dir.exists() && !dir.mkdirs()) return
        // 过滤与写入都在同一把锁内完成，避免读取清空时间点后、真正写入前发生 clearLogs。
        synchronized(lock) {
            val now = System.currentTimeMillis()
            val clearedThrough = clearedThroughMs
            val builder = StringBuilder()
            val keyBuilder = StringBuilder()
            for (entry in entries) {
                // 清空前产生、清空后才送达的旧日志不再落盘（时间戳无效的条目按当前时间处理，保留）。
                if (
                    clearedThrough > 0L &&
                        entry.timestamp in MIN_VALID_TIMESTAMP..clearedThrough
                ) {
                    continue
                }
                val line = formatEntry(entry, now) ?: continue
                builder.append(line)
                // 关键事件同时写入 key.log：短日志里即便详细流被噪声轮转掉，关键链条仍在。
                if (LogKeyEvents.isKey(entry.priority, entry.text)) {
                    keyBuilder.append(line)
                }
            }
            if (builder.isEmpty()) return
            appendRotatingLocked(
                dir,
                ACTIVE_FILE,
                BACKUP_PREFIX,
                MAX_BACKUP_FILES,
                MAX_FILE_BYTES,
                builder.toString(),
                now,
            )
            if (keyBuilder.isNotEmpty()) {
                appendRotatingLocked(
                    dir,
                    KEY_FILE,
                    KEY_BACKUP_PREFIX,
                    KEY_MAX_BACKUP_FILES,
                    KEY_MAX_FILE_BYTES,
                    keyBuilder.toString(),
                    now,
                )
            }
        }
    }

    /** 追加到当前文件；超过容量先轮转，并在新文件开头写一行轮转标记。 */
    private fun appendRotatingLocked(
        dir: File,
        activeName: String,
        backupPrefix: String,
        maxBackups: Int,
        maxBytes: Int,
        text: String,
        now: Long,
    ) {
        val current = File(dir, activeName)
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (current.exists() && current.length() + bytes.size > maxBytes) {
            val previousSize = current.length()
            rotateLocked(dir, activeName, backupPrefix, maxBackups)
            val marker =
                formatMarker(now, "LOG_STORE_ROTATE_" + activeName + "_bytes" + previousSize)
            FileOutputStream(current, true).use { stream ->
                stream.write(marker.toByteArray(Charsets.UTF_8))
            }
        }
        FileOutputStream(current, true).use { stream -> stream.write(bytes) }
    }

    private fun formatMarker(now: Long, text: String): String =
        formatter.format(Instant.ofEpochMilli(now)) +
            " I/app[" + Process.myPid() + "]: " + text + "\n"

    private fun formatEntry(entry: Entry, now: Long): String? {
        val text = capLine(LogRedactor.redact(entry.text))
        if (text.isEmpty()) return null
        val timestamp =
            if (entry.timestamp in MIN_VALID_TIMESTAMP..(now + FUTURE_TOLERANCE_MS)) {
                entry.timestamp
            } else {
                now
            }
        val level = when (entry.priority) {
            Log.VERBOSE -> 'V'
            Log.DEBUG -> 'D'
            Log.INFO -> 'I'
            Log.WARN -> 'W'
            Log.ERROR -> 'E'
            Log.ASSERT -> 'A'
            else -> 'I'
        }
        val process = LogExportProtocol.sanitizeProcess(entry.process)
        val pid = entry.pid.coerceAtLeast(0)
        val time = formatter.format(Instant.ofEpochMilli(timestamp))
        return time + " " + level + "/" + process + "[" + pid + "]: " + text + "\n"
    }

    private fun capLine(text: String): String = LogLineCap.cap(text, MAX_LINE_CHARS)

    private fun rotateLocked(dir: File, activeName: String, backupPrefix: String, maxBackups: Int) {
        val oldest = File(dir, backupPrefix + maxBackups + ".log")
        if (oldest.exists()) oldest.delete()
        for (index in maxBackups - 1 downTo 1) {
            val from = File(dir, backupPrefix + index + ".log")
            if (from.exists()) move(from, File(dir, backupPrefix + (index + 1) + ".log"))
        }
        val active = File(dir, activeName)
        if (active.exists()) move(active, File(dir, backupPrefix + "1.log"))
    }

    private fun move(from: File, to: File) {
        if (from.renameTo(to)) return
        runCatching {
            from.copyTo(to, overwrite = true)
            from.delete()
        }
    }

    private fun logFiles(context: Context): List<File> =
        backupFiles(context, ACTIVE_FILE, BACKUP_PREFIX, MAX_BACKUP_FILES)

    private fun keyFiles(context: Context): List<File> =
        backupFiles(context, KEY_FILE, KEY_BACKUP_PREFIX, KEY_MAX_BACKUP_FILES)

    private fun backupFiles(
        context: Context,
        activeName: String,
        backupPrefix: String,
        maxBackups: Int,
    ): List<File> {
        val dir = File(context.filesDir, LOG_DIR)
        val files = ArrayList<File>(maxBackups + 1)
        for (index in maxBackups downTo 1) {
            files += File(dir, backupPrefix + index + ".log")
        }
        files += File(dir, activeName)
        return files
    }

    private fun buildHeader(
        context: Context,
        verboseEnabled: Boolean,
        coverage: LogCoverageFacts,
        processes: List<String>,
    ): String {
        val packageInfo =
            runCatching {
                context.packageManager.getPackageInfo(context.packageName, 0)
            }.getOrNull()
        val versionName = packageInfo?.versionName ?: BuildConfig.VERSION_NAME
        val versionCode = packageInfo?.longVersionCode ?: 0L
        val manufacturer = Build.MANUFACTURER?.takeIf { it.isNotBlank() } ?: "unknown"
        val model = Build.MODEL?.takeIf { it.isNotBlank() } ?: "unknown"
        val release = Build.VERSION.RELEASE?.takeIf { it.isNotBlank() } ?: "unknown"
        val display = Build.DISPLAY?.takeIf { it.isNotBlank() } ?: "-"
        val now = formatter.format(Instant.now())
        val verbose =
            context.getString(
                if (verboseEnabled) {
                    R.string.log_export_header_verbose_on
                } else {
                    R.string.log_export_header_verbose_off
                },
            )
        val env = envFacts(context, processes)
        return buildString {
            append(context.getString(R.string.log_export_header_title))
            append('\n')
            append(context.getString(R.string.log_export_header_time, now))
            append('\n')
            append(context.getString(R.string.log_export_header_version, versionName, versionCode))
            append('\n')
            append(
                context.getString(
                    R.string.log_export_header_device,
                    manufacturer,
                    model,
                    release,
                    Build.VERSION.SDK_INT,
                    display,
                ),
            )
            append('\n')
            append(context.getString(R.string.log_export_header_verbose, verbose))
            append('\n')
            append(context.getString(R.string.log_export_header_detail))
            append('\n')
            for (line in LogHeaderRules.envLines(env)) {
                append(line)
                append('\n')
            }
            for (line in LogHeaderRules.coverageLines(coverage)) {
                append(line)
                append('\n')
            }
            append(context.getString(R.string.log_export_header_note))
            append('\n')
        }
    }

    /** 采集导出头环境信息：屏幕/密度/挖孔、ColorOS、SystemUI、SystemUIPlugin、作用域、设置摘要。 */
    private fun envFacts(context: Context, processes: List<String>): LogEnvFacts {
        val dm = context.resources.displayMetrics
        var width = dm.widthPixels
        var height = dm.heightPixels
        var cutout = "无"
        runCatching {
            val wm = context.getSystemService(android.view.WindowManager::class.java)
            val metrics = wm.maximumWindowMetrics
            val bounds = metrics.bounds
            if (bounds.width() > 0 && bounds.height() > 0) {
                width = bounds.width()
                height = bounds.height()
            }
            val rects = metrics.windowInsets.displayCutout?.boundingRects?.filter { !it.isEmpty }
            cutout =
                if (rects.isNullOrEmpty()) {
                    "无"
                } else {
                    rects.joinToString(";") {
                        it.left.toString() + "," + it.top + "-" + it.right + "," + it.bottom
                    }
                }
        }
        val pm = context.packageManager
        val sysUi = runCatching { pm.getPackageInfo("com.android.systemui", 0) }.getOrNull()
        val plugin = runCatching { pm.getPackageInfo("com.oplus.systemui.plugins", 0) }.getOrNull()
        val state =
            runCatching {
                    (context.applicationContext as? FreeApplication)
                        ?.frameworkConnectionRepository
                        ?.state
                        ?.value
                }
                .getOrNull()
        val scopes =
            (state?.let { it.moduleScopes + it.runningScopePackages } ?: emptySet())
                .filter { it.isNotBlank() && it != "android" && it != "system" }
                .sorted()
        val settings =
            state?.settings?.let { s ->
                "enabled=" + s.enabled +
                    " rev=" + s.revision +
                    " hiddenIcons=" + s.hiddenStatusIcons.joinToString(",").ifEmpty { "-" } +
                    " fluidCloud=" + s.fluidCloudActive +
                    " netSpeed=" + s.netSpeedRefreshEffective +
                    " vlog=" + s.verboseLogEnabled
            } ?: "-"
        return LogEnvFacts(
            screenWidth = width,
            screenHeight = height,
            densityDpi = dm.densityDpi,
            density = dm.density,
            fontScale = context.resources.configuration.fontScale,
            cutout = cutout,
            oplusRom = readSystemProperty("ro.build.version.oplusrom") ?: readPropFile("ro.build.version.oplusrom") ?: "-",
            oplusRomDisplay =
                readSystemProperty("ro.build.version.oplusrom.display") ?:
                    readPropFile("ro.build.version.oplusrom.display") ?: "-",
            systemUiVersion =
                sysUi?.let { it.versionName + " (" + it.longVersionCode + ")" } ?: "-",
            systemUiPath = sysUi?.applicationInfo?.sourceDir ?: "-",
            pluginVersion =
                plugin?.let { it.versionName + " (" + it.longVersionCode + ")" } ?: "-",
            pluginPath = plugin?.applicationInfo?.sourceDir ?: "-",
            scopes = scopes,
            loadedProcesses = processes,
            settings = settings,
        )
    }

    /** 读系统属性（反射 SystemProperties）；受限环境下返回 null，由调用方回退读属性文件。 */
    private fun readSystemProperty(key: String): String? =
        runCatching {
                val cls = Class.forName("android.os.SystemProperties")
                val method = cls.getMethod("get", String::class.java, String::class.java)
                (method.invoke(null, key, "") as? String)?.takeIf { it.isNotBlank() }
            }
            .getOrNull()

    /** 回退：从可读的 build.prop 里读同名属性（/my_product/build.prop 通常对应用可读）。 */
    private fun readPropFile(key: String): String? =
        runCatching {
                val candidates =
                    listOf(
                        "/my_product/build.prop",
                        "/system_ext/etc/build.prop",
                        "/system/build.prop",
                    )
                for (path in candidates) {
                    val file = File(path)
                    if (!file.isFile) continue
                    val line = file.readLines().firstOrNull { it.startsWith(key + "=") } ?: continue
                    return@runCatching line.substringAfter('=').trim().takeIf { it.isNotBlank() }
                }
                null
            }
            .getOrNull()
}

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

    private val listeners = java.util.concurrent.CopyOnWriteArrayList<(Boolean) -> Unit>()

    /**
     * 诊断模式切换监听（各功能注册一次）。
     *
     * 回调在设置状态锁内触发，监听方不得在回调里同步读取配置或阻塞：
     * 只应投递到自己的主线程 Handler 后再打状态快照、重置一次性 dump 标记。
     */
    fun addListener(listener: (Boolean) -> Unit) {
        if (!listeners.contains(listener)) listeners += listener
    }

    fun update(next: Boolean) {
        if (enabled == next) return
        enabled = next
        try {
            LogMirror.onDiagnosticModeChanged(next)
        } catch (_: Throwable) {
            // 闸门回调失败不能影响诊断开关本身。
        }
        try {
            if (next) {
                // 冲刷启动摘要并清空一次性集合；应用进程没有 LogMirror 进程标签，只冲刷摘要。
                ModuleLog.onDiagnosticEnabled(LogMirror.processLabelOrNull())
            } else {
                ModuleLog.onDiagnosticDisabled()
            }
        } catch (_: Throwable) {
            // 摘要冲刷失败不能影响诊断开关本身。
        }
        for (listener in listeners) {
            try {
                listener(next)
            } catch (_: Throwable) {
                // 单个监听失败不影响其它监听与开关本身。
            }
        }
    }
}
