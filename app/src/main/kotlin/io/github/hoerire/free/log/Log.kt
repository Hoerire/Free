package io.github.hoerire.free.log

import android.util.Log
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import io.github.hoerire.free.config.KnownPackages
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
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
import java.util.concurrent.Executors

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
        if (VerboseLog.enabled) return
        if (count == 0 && failed.isEmpty()) return
        val builder = StringBuilder("HOOKS_")
        builder.append(process).append("_ok").append(count)
        if (failed.isNotEmpty()) {
            builder.append("_fail").append(failed.size)
            for (entry in failed) {
                builder.append('_').append(entry.name)
            }
        }
        ModuleLog.raw(if (failed.isEmpty()) Log.INFO else Log.WARN, builder.toString(), null)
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
        if (intent?.action != LogExportProtocol.ACTION_LOG_BATCH) return
        if (!LogPolicy.shouldStore(VerboseLog.enabled)) return
        // 以 UID 为准校验（共享身份由系统背书），避免伪造包名绕过。
        val senderUid = runCatching { sentFromUid }.getOrNull() ?: -1
        if (!isTrustedUid(context, senderUid)) return
        val extras = intent.extras ?: return
        val pending = goAsync()
        ingest(context, extras) { runCatching { pending.finish() } }
    }

    internal companion object {
        /** 把一批日志交给应用侧落盘；[onComplete] 在提交完成（或拒绝）时回调。 */
        fun ingest(context: Context, extras: Bundle, onComplete: () -> Unit = {}) {
            if (!LogPolicy.shouldStore(VerboseLog.enabled)) {
                onComplete()
                return
            }
            val texts = extras.getStringArrayList(LogExportProtocol.EXTRA_TEXTS) ?: run { onComplete(); return }
            val priorities = extras.getIntArray(LogExportProtocol.EXTRA_PRIORITIES) ?: run { onComplete(); return }
            val timestamps = extras.getLongArray(LogExportProtocol.EXTRA_TIMESTAMPS) ?: run { onComplete(); return }
            val count = minOf(texts.size, priorities.size, timestamps.size)
            if (count <= 0) {
                onComplete()
                return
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
                return
            }
            try {
                ModuleLogStore.submitRemoteBatch(context.applicationContext ?: context, entries, onComplete)
            } catch (_: Throwable) {
                onComplete()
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

/** 日志镜像待发送队列（纯逻辑，不依赖 Android）：诊断模式下只入队、按批取出，不丢弃。 */
internal class LogMirrorQueue {
    class Entry(val timestamp: Long, val priority: Int, val text: String)

    private val pending = ArrayDeque<Entry>()

    val size: Int
        get() = pending.size

    fun isEmpty(): Boolean = pending.isEmpty()

    fun clear() = pending.clear()

    fun add(entry: Entry) {
        pending.addLast(entry)
    }

    /** 发送失败时把整批按原顺序放回队首。 */
    fun requeueFront(batch: List<Entry>) {
        for (index in batch.indices.reversed()) {
            pending.addFirst(batch[index])
        }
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
}

/**
 * 无 root 日志镜像发送端（运行在各 Hook 进程内）。
 *
 * Hook 进程不能直接写应用私有目录，但可以把 [ModuleLog] 已经产出的日志批量经显式广播
 * 发给模块应用，由应用写入自己的私有目录。
 * - 只有 [ModuleLog] 真正 emit 的行才会进来，且仅在诊断模式（[VerboseLog.enabled]）开启时镜像：
 *   关闭时这里直接返回，不做格式化/脱敏/入队/广播；诊断模式动态关闭时清空待发送队列并取消已排队的 flush；
 * - 诊断模式开启时不限速、不去重、不设待发送队列上限，所有日志按产生顺序完整入队；
 * - 单条广播仍受 Binder 载荷上限约束而分批发送；每轮 flush 限发送批次数，剩余队列立即续发，
 *   不丢行也不长时间占用宿主主线程；
 * - 广播只发给模块应用包，接收端再用 share identity 校验发送者；
 * - 发送失败/上下文未就绪时保留全部待发送日志并退避重试，不抛异常、不写 ModuleLog（避免递归）。
 */
internal object LogMirror {
    private const val FLUSH_DELAY_MS = 800L
    private const val RETRY_DELAY_MS = 1_500L
    private const val CONTEXT_RESOLVE_INTERVAL_MS = 1_000L
    /** 每轮 flush 最多发送的批次数：不丢行，剩余批次立即续发，避免独占主线程。 */
    private const val MAX_BATCHES_PER_FLUSH = 16
    private const val BATCH_TRIGGER_LINES = 12

    @Volatile
    private var enabled = false

    @Volatile
    private var processLabel = "unknown"

    @Volatile
    private var hostContext: Context? = null

    private val pid: Int by lazy { Process.myPid() }

    private val lock = Any()
    private val queue = LogMirrorQueue()
    private var scheduled = false
    private var lastResolveAt = 0L

    private val handler: Handler? by lazy {
        runCatching { Handler(Looper.getMainLooper()) }.getOrNull()
    }
    private val flushRunnable = Runnable { flush() }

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
     * 关闭时清空待发送队列并取消已排队的 flush，避免旧日志继续广播；
     * 重新打开后由下一次 [record] 自然开始入队，无需重启进程。
     */
    fun onDiagnosticModeChanged(enabledNow: Boolean) {
        if (enabledNow) return
        synchronized(lock) {
            queue.clear()
        }
        if (enabled) {
            runCatching { handler?.removeCallbacks(flushRunnable) }
            synchronized(lock) { scheduled = false }
        }
    }

    /** 记录一行已经通过 ModuleLog 出口的日志。任何异常均在内部捕获并丢弃。 */
    fun record(priority: Int, code: String, throwable: Throwable?) {
        // 诊断模式关闭时不镜像：连格式化脱敏与队列操作都不做。
        if (!enabled || !LogPolicy.shouldStore(VerboseLog.enabled)) return
        val now = System.currentTimeMillis()
        val text = formatLine(code, throwable)
        if (text.isEmpty()) return
        synchronized(lock) {
            if (!LogPolicy.shouldStore(VerboseLog.enabled)) return
            queue.add(LogMirrorQueue.Entry(now, priority, text))
            scheduleFlushLocked(if (queue.size >= BATCH_TRIGGER_LINES) 0L else FLUSH_DELAY_MS)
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
        val redacted = LogRedactor.redact(single)
        return if (redacted.length <= LogExportProtocol.MAX_LINE_CHARS) {
            redacted
        } else {
            redacted.take(LogExportProtocol.MAX_LINE_CHARS - 1) + "…"
        }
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

    private fun flush() {
        synchronized(lock) {
            scheduled = false
            if (!LogPolicy.shouldStore(VerboseLog.enabled)) {
                queue.clear()
                return
            }
            if (!enabled || queue.isEmpty()) return
        }
        var batches = 0
        while (batches < MAX_BATCHES_PER_FLUSH) {
            var context: Context? = null
            var batch: List<LogMirrorQueue.Entry> = emptyList()
            synchronized(lock) {
                if (!LogPolicy.shouldStore(VerboseLog.enabled)) {
                    queue.clear()
                    return
                }
                if (queue.isEmpty()) return
                val resolved = resolveContextLocked()
                if (resolved == null) {
                    scheduleFlushLocked(RETRY_DELAY_MS)
                    return
                }
                context = resolved
                batch =
                    queue.takeBatch(
                        LogExportProtocol.MAX_BATCH_LINES,
                        LogExportProtocol.MAX_BATCH_CHARS,
                    )
            }
            if (batch.isEmpty()) return
            batches++
            val target = context ?: return
            if (!sendBatch(target, batch)) {
                synchronized(lock) {
                    if (!LogPolicy.shouldStore(VerboseLog.enabled)) {
                        queue.clear()
                        return
                    }
                    queue.requeueFront(batch)
                    scheduleFlushLocked(RETRY_DELAY_MS)
                }
                return
            }
        }
        synchronized(lock) {
            if (!LogPolicy.shouldStore(VerboseLog.enabled)) {
                queue.clear()
                return
            }
            if (!queue.isEmpty()) scheduleFlushLocked(0L)
        }
    }

    private fun resolveContextLocked(): Context? {
        val cached = hostContext
        if (cached != null) return cached
        val mono = SystemClock.elapsedRealtime()
        if (mono - lastResolveAt < CONTEXT_RESOLVE_INTERVAL_MS) return null
        lastResolveAt = mono
        val resolved = resolveContext()
        if (resolved != null) hostContext = resolved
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

    private fun sendBatch(context: Context, batch: List<LogMirrorQueue.Entry>): Boolean {
        val texts = ArrayList<String>(batch.size)
        val timestamps = LongArray(batch.size)
        val priorities = IntArray(batch.size)
        batch.forEachIndexed { index, entry ->
            texts.add(entry.text)
            timestamps[index] = entry.timestamp
            priorities[index] = entry.priority
        }
        // 优先 ContentProvider：应用退到后台后系统会延迟投递广播，binder 调用不受此限制。
        if (sendViaProvider(context, texts, timestamps, priorities)) return true
        return sendViaBroadcast(context, texts, timestamps, priorities)
    }

    private fun sendViaProvider(
        context: Context,
        texts: ArrayList<String>,
        timestamps: LongArray,
        priorities: IntArray,
    ): Boolean =
        try {
            val extras = Bundle()
            extras.putStringArrayList(LogExportProtocol.EXTRA_TEXTS, texts)
            extras.putLongArray(LogExportProtocol.EXTRA_TIMESTAMPS, timestamps)
            extras.putIntArray(LogExportProtocol.EXTRA_PRIORITIES, priorities)
            extras.putString(LogExportProtocol.EXTRA_PROCESS, processLabel)
            extras.putInt(LogExportProtocol.EXTRA_PID, pid)
            val result =
                context.contentResolver.call(
                    Uri.parse("content://" + LogExportProtocol.LOG_AUTHORITY),
                    LogExportProtocol.METHOD_LOG_BATCH,
                    null,
                    extras,
                )
            result?.getBoolean(LogExportProtocol.KEY_ACCEPTED) == true
        } catch (_: Throwable) {
            false
        }

    private fun sendViaBroadcast(
        context: Context,
        texts: ArrayList<String>,
        timestamps: LongArray,
        priorities: IntArray,
    ): Boolean =
        try {
            val intent =
                Intent(LogExportProtocol.ACTION_LOG_BATCH)
                    .setPackage(LogExportProtocol.RECEIVER_PACKAGE)
                    .setClassName(
                        LogExportProtocol.RECEIVER_PACKAGE,
                        LogExportProtocol.RECEIVER_CLASS,
                    )
                    .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                    .putExtra(LogExportProtocol.EXTRA_PROCESS, processLabel)
                    .putExtra(LogExportProtocol.EXTRA_PID, pid)
                    .putExtra(LogExportProtocol.EXTRA_TIMESTAMPS, timestamps)
                    .putExtra(LogExportProtocol.EXTRA_PRIORITIES, priorities)
                    .putStringArrayListExtra(LogExportProtocol.EXTRA_TEXTS, texts)
            val options =
                BroadcastOptions.makeBasic()
                    .setShareIdentityEnabled(true)
                    .toBundle()
            context.sendBroadcast(intent, null, options)
            true
        } catch (_: Throwable) {
            false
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
    private const val MAX_LINE_CHARS = LogExportProtocol.MAX_LINE_CHARS
    private const val MIN_VALID_TIMESTAMP = 946_684_800_000L
    private const val FUTURE_TOLERANCE_MS = 5 * 60 * 1000L
    private const val TIME_PATTERN = "yyyy-MM-dd HH:mm:ss.SSS"
    private const val FILE_TIME_PATTERN = "yyyyMMdd-HHmmss"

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
     * 应用进程自己的日志：仅诊断模式开启时格式化、脱敏后异步落盘；
     * 关闭时在入口直接返回，不做格式化/脱敏，也不向执行器投递任务。
     */
    fun submitLocal(context: Context, priority: Int, code: String, throwable: Throwable?) {
        if (!LogPolicy.shouldStore(VerboseLog.enabled)) return
        val text = formatLocalText(code, throwable)
        if (text.isEmpty()) return
        val appContext = context.applicationContext ?: context
        val entry = Entry(System.currentTimeMillis(), priority, "app", Process.myPid(), text)
        try {
            executor.execute {
                if (!LogPolicy.shouldStore(VerboseLog.enabled)) return@execute
                runCatching { appendBatchLocked(appContext, listOf(entry)) }
            }
        } catch (_: Throwable) {
        }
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
            return logFiles(appContext).any { file -> file.isFile && file.length() > 0L }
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
        synchronized(lock) {
            if (cutoff > clearedThroughMs) clearedThroughMs = cutoff
            for (file in logFiles(appContext)) {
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
        val dir = File(appContext.cacheDir, EXPORT_CACHE_DIR)
        runCatching {
            dir.listFiles()?.forEach { stale ->
                if (stale.isFile) stale.delete() else stale.deleteRecursively()
            }
        }
    }

    /** 生成导出文本（带版本/设备/诊断模式头）；没有日志时返回 null。 */
    fun buildExportText(context: Context, verboseEnabled: Boolean): String? {
        val appContext = context.applicationContext ?: context
        val body: String
        synchronized(lock) {
            val builder = StringBuilder()
            for (file in logFiles(appContext)) {
                if (!file.isFile) continue
                val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: continue
                if (text.isNotEmpty()) builder.append(text)
            }
            body = builder.toString()
        }
        if (body.isBlank()) return null
        return buildString {
            append(buildHeader(appContext, verboseEnabled))
            append('\n')
            append(appContext.getString(R.string.log_export_log_begin))
            append('\n')
            append(body)
            if (!body.endsWith("\n")) append('\n')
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
            }
            if (builder.isEmpty()) return
            val current = File(dir, ACTIVE_FILE)
            val bytes = builder.toString().toByteArray(Charsets.UTF_8)
            if (current.exists() && current.length() + bytes.size > MAX_FILE_BYTES) {
                rotateLocked(dir)
            }
            FileOutputStream(current, true).use { stream -> stream.write(bytes) }
        }
    }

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

    private fun capLine(text: String): String {
        val clean =
            text.replace('\n', ' ').replace('\r', ' ').replace('\t', ' ').trim()
        return if (clean.length <= MAX_LINE_CHARS) {
            clean
        } else {
            clean.take(MAX_LINE_CHARS - 1) + "…"
        }
    }

    private fun rotateLocked(dir: File) {
        val oldest = File(dir, BACKUP_PREFIX + MAX_BACKUP_FILES + ".log")
        if (oldest.exists()) oldest.delete()
        for (index in MAX_BACKUP_FILES - 1 downTo 1) {
            val from = File(dir, BACKUP_PREFIX + index + ".log")
            if (from.exists()) move(from, File(dir, BACKUP_PREFIX + (index + 1) + ".log"))
        }
        val active = File(dir, ACTIVE_FILE)
        if (active.exists()) move(active, File(dir, BACKUP_PREFIX + "1.log"))
    }

    private fun move(from: File, to: File) {
        if (from.renameTo(to)) return
        runCatching {
            from.copyTo(to, overwrite = true)
            from.delete()
        }
    }

    private fun logFiles(context: Context): List<File> {
        val dir = File(context.filesDir, LOG_DIR)
        val files = ArrayList<File>(MAX_BACKUP_FILES + 1)
        for (index in MAX_BACKUP_FILES downTo 1) {
            files += File(dir, BACKUP_PREFIX + index + ".log")
        }
        files += File(dir, ACTIVE_FILE)
        return files
    }

    private fun buildHeader(context: Context, verboseEnabled: Boolean): String {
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
            append(context.getString(R.string.log_export_header_note))
            append('\n')
        }
    }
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
