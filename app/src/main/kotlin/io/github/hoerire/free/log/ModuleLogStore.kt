package io.github.hoerire.free.log

import android.content.Context
import android.os.Build
import android.os.Process
import android.util.Log
import io.github.hoerire.free.BuildConfig
import io.github.hoerire.free.R
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors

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
    private const val MAX_BATCH_LINES = LogExportProtocol.MAX_BATCH_LINES + 8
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
            var written = 0
            for (entry in entries) {
                if (written >= MAX_BATCH_LINES) break
                // 清空前产生、清空后才送达的旧日志不再落盘（时间戳无效的条目按当前时间处理，保留）。
                if (
                    clearedThrough > 0L &&
                        entry.timestamp in MIN_VALID_TIMESTAMP..clearedThrough
                ) {
                    continue
                }
                val line = formatEntry(entry, now) ?: continue
                builder.append(line)
                written++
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
