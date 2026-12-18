package io.github.hoerire.free.log

import android.annotation.SuppressLint
import android.app.BroadcastOptions
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import java.util.ArrayDeque

/**
 * 无 root 日志镜像发送端（运行在各 Hook 进程内）。
 *
 * Hook 进程不能直接写应用私有目录，但可以把 [ModuleLog] 已经产出的日志批量经显式广播
 * 发给模块应用，由应用写入自己的私有目录。
 * - 只有 [ModuleLog] 真正 emit 的行才会进来，且仅在诊断模式（[VerboseLog.enabled]）开启时镜像：
 *   关闭时这里直接返回，不做格式化/脱敏/入队/广播；诊断模式动态关闭时清空待发送队列并取消已排队的 flush；
 * - 逐行做去重与限速，待发送队列有上限，避免高频诊断日志拖慢系统进程；
 * - 广播只发给模块应用包，接收端再用 share identity 校验发送者；
 * - 发送失败/上下文未就绪时保留有限队列并退避重试，不抛异常、不写 ModuleLog（避免递归）。
 */
internal object LogMirror {
    private const val FLUSH_DELAY_MS = 800L
    private const val RESCHEDULE_DELAY_MS = 150L
    private const val RETRY_DELAY_MS = 1_500L
    private const val RATE_WINDOW_MS = 1_000L
    private const val MAX_LINES_PER_WINDOW = 30
    private const val DEDUPE_WINDOW_MS = 2_000L
    private const val CONTEXT_RESOLVE_INTERVAL_MS = 1_000L
    private const val MAX_BATCHES_PER_FLUSH = 2
    private const val MAX_PENDING_LINES = 240
    private const val BATCH_TRIGGER_LINES = 12

    private class Entry(val timestamp: Long, val priority: Int, val text: String)

    @Volatile
    private var enabled = false

    @Volatile
    private var processLabel = "unknown"

    @Volatile
    private var hostContext: Context? = null

    private val pid = Process.myPid()

    private val lock = Any()
    private val pending = ArrayDeque<Entry>()
    private var scheduled = false
    private var windowStart = 0L
    private var windowCount = 0
    private var suppressed = 0
    private var lastText: String? = null
    private var lastTextAt = 0L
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
            if (pending.isNotEmpty()) scheduleFlushLocked(0L)
        }
    }

    /**
     * 诊断模式切换回调（与 [VerboseLog.update] 同步触发）。
     *
     * 关闭时清空待发送队列与限速/去重窗口并取消已排队的 flush，避免旧日志继续广播；
     * 重新打开后由下一次 [record] 自然开始入队，无需重启进程。
     */
    fun onDiagnosticModeChanged(enabledNow: Boolean) {
        if (enabledNow) return
        synchronized(lock) {
            pending.clear()
            suppressed = 0
            windowStart = 0L
            windowCount = 0
            lastText = null
            lastTextAt = 0L
        }
        if (enabled) {
            runCatching { handler?.removeCallbacks(flushRunnable) }
            synchronized(lock) { scheduled = false }
        }
    }

    /** 记录一行已经通过 ModuleLog 出口的日志。任何异常均在内部捕获并丢弃。 */
    fun record(priority: Int, code: String, throwable: Throwable?) {
        // 诊断模式关闭时不镜像：连时间读取、格式化脱敏与队列操作都不做。
        if (!enabled || !LogPolicy.shouldStore(VerboseLog.enabled)) return
        val now = System.currentTimeMillis()
        val mono = SystemClock.elapsedRealtime()
        // 限速快速路径：超出窗口配额时连格式化/脱敏都不做，避免高频诊断日志拖慢宿主进程。
        if (mono - windowStart < RATE_WINDOW_MS && windowCount >= MAX_LINES_PER_WINDOW) {
            synchronized(lock) { suppressed++ }
            return
        }
        val text = formatLine(code, throwable)
        if (text.isEmpty()) return
        synchronized(lock) {
            if (!LogPolicy.shouldStore(VerboseLog.enabled)) return
            if (mono - windowStart >= RATE_WINDOW_MS) {
                windowStart = mono
                windowCount = 0
                if (suppressed > 0) {
                    val count = suppressed
                    suppressed = 0
                    enqueueLocked(Entry(now, Log.INFO, "LOG_MIRROR_SUPPRESSED_" + count))
                }
            }
            if (text == lastText && mono - lastTextAt < DEDUPE_WINDOW_MS) {
                suppressed++
                lastTextAt = mono
                return
            }
            if (windowCount >= MAX_LINES_PER_WINDOW) {
                suppressed++
                return
            }
            windowCount++
            lastText = text
            lastTextAt = mono
            enqueueLocked(Entry(now, priority, text))
            scheduleFlushLocked(if (pending.size >= BATCH_TRIGGER_LINES) 0L else FLUSH_DELAY_MS)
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

    private fun enqueueLocked(entry: Entry) {
        if (pending.size >= MAX_PENDING_LINES) {
            pending.removeFirst()
            suppressed++
        }
        pending.addLast(entry)
    }

    private fun enqueueFrontLocked(entry: Entry) {
        if (pending.size >= MAX_PENDING_LINES) {
            suppressed++
            return
        }
        pending.addFirst(entry)
    }

    private fun scheduleFlushLocked(delayMs: Long) {
        if (scheduled) return
        val h = handler ?: return
        scheduled = true
        val posted =
            if (delayMs <= 0L) h.post(flushRunnable) else h.postDelayed(flushRunnable, delayMs)
        if (!posted) scheduled = false
    }

    private fun flush() {
        synchronized(lock) {
            scheduled = false
            if (!LogPolicy.shouldStore(VerboseLog.enabled)) {
                pending.clear()
                return
            }
            if (!enabled || pending.isEmpty()) return
        }
        var batches = 0
        while (batches < MAX_BATCHES_PER_FLUSH) {
            var context: Context? = null
            var batch: List<Entry> = emptyList()
            synchronized(lock) {
                if (!LogPolicy.shouldStore(VerboseLog.enabled)) {
                    pending.clear()
                    return
                }
                if (pending.isEmpty()) return
                val resolved = resolveContextLocked()
                if (resolved == null) {
                    scheduleFlushLocked(RETRY_DELAY_MS)
                    return
                }
                context = resolved
                batch = takeBatchLocked()
            }
            if (batch.isEmpty()) return
            batches++
            val target = context ?: return
            if (!sendBatch(target, batch)) {
                synchronized(lock) {
                    if (!LogPolicy.shouldStore(VerboseLog.enabled)) {
                        pending.clear()
                        return
                    }
                    for (index in batch.indices.reversed()) {
                        enqueueFrontLocked(batch[index])
                    }
                    scheduleFlushLocked(RETRY_DELAY_MS)
                }
                return
            }
        }
        synchronized(lock) {
            if (!LogPolicy.shouldStore(VerboseLog.enabled)) {
                pending.clear()
                return
            }
            if (pending.isNotEmpty()) scheduleFlushLocked(RESCHEDULE_DELAY_MS)
        }
    }

    private fun takeBatchLocked(): List<Entry> {
        val result = ArrayList<Entry>(minOf(pending.size, LogExportProtocol.MAX_BATCH_LINES))
        var chars = 0
        while (result.size < LogExportProtocol.MAX_BATCH_LINES && pending.isNotEmpty()) {
            val next = pending.peekFirst() ?: break
            val estimate = next.text.length + 32
            if (result.isNotEmpty() && chars + estimate > LogExportProtocol.MAX_BATCH_CHARS) break
            pending.removeFirst()
            result.add(next)
            chars += estimate
        }
        return result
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

    private fun sendBatch(context: Context, batch: List<Entry>): Boolean =
        try {
            val texts = ArrayList<String>(batch.size)
            val timestamps = LongArray(batch.size)
            val priorities = IntArray(batch.size)
            batch.forEachIndexed { index, entry ->
                texts.add(entry.text)
                timestamps[index] = entry.timestamp
                priorities[index] = entry.priority
            }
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
