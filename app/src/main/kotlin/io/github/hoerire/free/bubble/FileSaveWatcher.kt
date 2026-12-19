package io.github.hoerire.free.bubble

import android.app.BroadcastOptions
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Environment
import android.os.FileObserver
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.logic.ImmediateSuggestionFileSaveDedupe
import io.github.hoerire.free.logic.ImmediateSuggestionTriggerRules
import io.github.hoerire.free.logic.ImmediateSuggestionTypes
import io.github.hoerire.free.runtime.FileUriLaunch
import java.io.File
import java.util.Locale

/**
 * 监听用户手动保存/下载可能落盘的位置。
 *
 * 只在媒体存储进程（com.android.providers.media.module）里启动：该进程拥有 Android/data
 * 访问权限，由调用方传入各用户公共保存目录与私有下载目录（Download、Documents、
 * QQ/微信手动保存、QQ 文件接收目录等）；SystemUI 不启动本监听，只接收广播渲染气泡。
 * 不递归整个根目录，也不监听 DCIM、Pictures 下的各类应用缓存目录；过滤隐藏文件、临时文件
 * 后缀和常见缓存子目录，并把短时间内的多次文件写入合并为一条气泡。
 */
internal class FileSaveWatcher(
    private val isEnabled: () -> Boolean,
    private val onFileSaved: (File) -> Unit,
    private val watchRoots: () -> List<Pair<String, Int>>,
) {
    private val handler = Handler(Looper.getMainLooper())
    private val observers = ArrayList<FileObserver>()
    private val watchedPaths = HashSet<String>()
    private var pendingFile: File? = null
    private var pendingLength = -1L
    private var pendingModified = -1L
    private var pendingAttempts = 0
    private var started = false
    private var startRetryAttempts = 0
    private var retryScheduled = false

    private val retryStart: Runnable =
        object : Runnable {
            override fun run() {
                retryScheduled = false
                if (started || !isEnabled()) return
                start()
            }
        }

    /**
     * 写完校验：刚收到 CLOSE_WRITE/MOVED_TO 时文件可能只是占位（随后才真正写内容），
     * 或某些下载器边写边关句柄；连续两次看到大小和修改时间都不变才认为写完。
     */
    private val pendingNotify: Runnable =
        object : Runnable {
            override fun run() {
                val file = pendingFile ?: return
                if (!isEnabled() || !file.isFile) {
                    clearPending()
                    return
                }
                val length = file.length()
                val modified = file.lastModified()
                if (length <= 0L) {
                    if (pendingAttempts < MAX_PENDING_ATTEMPTS) {
                        pendingAttempts++
                        handler.postDelayed(this, STABILITY_INTERVAL_MS)
                    } else {
                        clearPending()
                    }
                    return
                }
                if (length != pendingLength || modified != pendingModified) {
                    pendingLength = length
                    pendingModified = modified
                    pendingAttempts = 0
                    handler.postDelayed(this, STABILITY_INTERVAL_MS)
                    return
                }
                pendingFile = null
                pendingAttempts = 0
                ModuleLog.info("FILE_SAVE_NOTIFY_" + file.name)
                onFileSaved(file)
            }
        }

    private fun clearPending() {
        pendingFile = null
        pendingLength = -1L
        pendingModified = -1L
        pendingAttempts = 0
        handler.removeCallbacks(pendingNotify)
    }

    private fun markPending(file: File) {
        pendingFile = file
        // 事件到达时先记下当前大小/修改时间：写完的文件 700ms 后一次判定就能稳定，
        // 不多等一轮：最短等待为 0.7 秒。
        pendingLength = file.length()
        pendingModified = file.lastModified()
        pendingAttempts = 0
        handler.removeCallbacks(pendingNotify)
        handler.postDelayed(pendingNotify, QUIET_DELAY_MS)
    }

    /** 媒体库（MediaStore）发现的新文件：与 inotify 事件共用同一套静默/稳定校验。 */
    fun report(file: File) {
        if (!isCandidateName(file.name)) return
        if (isIgnoredPath(file.absolutePath)) return
        markPending(file)
    }

    fun start() {
        if (started) return
        val root = runCatching { Environment.getExternalStorageDirectory() }.getOrNull()
        if (root == null || !root.isDirectory) {
            scheduleStartRetry()
            return
        }
        val roots = runCatching { watchRoots() }.getOrNull().orEmpty()
        if (roots.isEmpty()) {
            scheduleStartRetry()
            return
        }
        // 当前监听整个存储根目录：FUSE 刚重启时可能出现「根目录存在、子目录无法列出」，
        // 此时只会挂上根目录一个 observer 并误判 READY，后续目录全部遗漏。按能否列出
        // 子项判定是否真正就绪。
        if (runCatching { root.listFiles() }.getOrNull().isNullOrEmpty()) {
            started = false
            ModuleLog.warn("FILE_SAVE_WATCHER_RETRY_" + (startRetryAttempts + 1), null)
            scheduleStartRetry()
            return
        }
        started = true
        for ((path, depth) in roots) {
            val dir = if (path.startsWith("/")) File(path) else File(root, path)
            if (dir.isDirectory) watchTree(dir, depth)
        }
        if (observers.isEmpty()) {
            // 重启作用域时媒体存储进程同时重启，FUSE 存储短暂不可用会让目录检查全部失败；
            // 不能把这次空启动当成已完成，稍后重试并重新扫描目录。
            started = false
            ModuleLog.warn("FILE_SAVE_WATCHER_RETRY_" + (startRetryAttempts + 1), null)
            scheduleStartRetry()
            return
        }
        startRetryAttempts = 0
        ModuleLog.info("FILE_SAVE_WATCHER_READY_roots" + roots.size + "_obs" + observers.size)
    }

    private fun scheduleStartRetry() {
        if (startRetryAttempts >= MAX_START_RETRIES) return
        startRetryAttempts++
        if (retryScheduled) return
        retryScheduled = true
        handler.postDelayed(retryStart, START_RETRY_MS)
    }

    fun stop() {
        if (!started) return
        started = false
        observers.forEach { observer -> runCatching { observer.stopWatching() } }
        observers.clear()
        watchedPaths.clear()
        retryScheduled = false
        startRetryAttempts = 0
        clearPending()
        handler.removeCallbacksAndMessages(null)
    }

    private fun watchTree(dir: File, depth: Int) {
        if (!dir.isDirectory) return
        if (!isDirectoryNameAllowed(dir.name)) return
        if (observers.size >= MAX_WATCHED_DIRS) return
        val path = dir.absolutePath
        if (!watchedPaths.add(path)) return
        val observer =
            object : FileObserver(path, WATCH_MASK) {
                override fun onEvent(event: Int, relativePath: String?) {
                    if (relativePath.isNullOrEmpty()) return
                    handler.post { handleEvent(dir, relativePath, event, depth) }
                }
            }
        try {
            observer.startWatching()
            observers.add(observer)
        } catch (error: Throwable) {
            watchedPaths.remove(path)
            ModuleLog.warn("FILE_SAVE_WATCH_FAILED_" + dir.name, error)
            return
        }
        if (depth <= 0) return
        val children = runCatching { dir.listFiles() }.getOrNull() ?: return
        for (child in children) {
            if (child.isDirectory) watchTree(child, depth - 1)
        }
    }

    private fun handleEvent(dir: File, relativePath: String, event: Int, depth: Int) {
        val child = File(dir, relativePath)
        if (child.isDirectory) {
            if (event and (FileObserver.CREATE or FileObserver.MOVED_TO) != 0) {
                watchTree(child, (depth - 1).coerceAtLeast(0))
            }
            return
        }
        if (event and (FileObserver.CLOSE_WRITE or FileObserver.MOVED_TO or FileObserver.MODIFY) == 0) {
            return
        }
        if (!isCandidateName(child.name)) return
        if (isIgnoredPath(child.absolutePath)) return
        if (event and (FileObserver.CLOSE_WRITE or FileObserver.MOVED_TO) != 0) {
            ModuleLog.info("FILE_SAVE_EVENT_" + event + "_" + child.name)
            // 一次操作写入多个文件（例如批量导出）时只弹最新一条，避免连续弹出。
            markPending(child)
        } else if (pendingFile?.absolutePath == child.absolutePath) {
            // 文件仍在写入：重置静默计时，待写入完成并稳定后再弹出。
            markPending(child)
        }
    }

    private fun isDirectoryNameAllowed(name: String): Boolean {
        if (name.startsWith(".")) return false
        return name.lowercase(Locale.ROOT) !in IGNORED_DIR_NAMES
    }

    /** 截图、录屏、相机照片、缩略图不属于「保存文件」，不弹出气泡。 */
    private fun isIgnoredPath(path: String): Boolean {
        val lower = path.lowercase(Locale.ROOT)
        return IGNORED_PATHS.any { lower.contains(it) }
    }

    private fun isCandidateName(name: String): Boolean {
        if (name.isEmpty() || name.startsWith(".")) return false
        val lower = name.lowercase(Locale.ROOT)
        // 截图/录屏的系统命名（ColorOS 录屏叫 Record_2026-12-18-13-36-14_<hash>.mp4，
        // 截图叫 Screenshot_...、部分机型直接叫 截图/屏幕录制），这些不是用户保存的文件。
        if (IGNORED_NAME_PREFIXES.any { lower.startsWith(it) }) return false
        return TEMP_SUFFIXES.none { lower.endsWith(it) }
    }

    private companion object {
        const val MAX_WATCHED_DIRS = 512
        const val QUIET_DELAY_MS = 700L
        const val STABILITY_INTERVAL_MS = 700L
        const val MAX_PENDING_ATTEMPTS = 20
        const val START_RETRY_MS = 1500L
        const val MAX_START_RETRIES = 40

        const val WATCH_MASK =
            FileObserver.CREATE or FileObserver.CLOSE_WRITE or FileObserver.MOVED_TO or
                FileObserver.MODIFY

        val IGNORED_DIR_NAMES =
            setOf(
                "cache",
                "caches",
                "temp",
                "tmp",
                "thumbs",
                "thumbnails",
                "logs",
                "log",
                // 截图/录屏/相机：系统自己写出来的产物，不是用户保存的文件。
                "dcim",
                "screenshot",
                "screenshots",
                "screenrecord",
                "screenrecords",
            )

        /** 路径级兜底：目录名规则没覆盖到的情况（例如直接写进 Pictures/ 下的截图）。 */
        val IGNORED_PATHS =
            listOf(
                "/dcim/",
                "/pictures/screenshots/",
                "/pictures/screenrecords/",
                "/movies/screenrecords/",
                "/.thumbnails/",
                "/notifpreview/",
            )

        /** 截图/录屏的系统命名前缀（小写比较）。 */
        val IGNORED_NAME_PREFIXES =
            listOf(
                "screenshot",
                "screenrecord",
                "record_",
                "截图",
                "录屏",
                "屏幕录制",
            )

        val TEMP_SUFFIXES =
            arrayOf(
                ".tmp",
                ".temp",
                ".part",
                ".partial",
                ".crdownload",
                ".download",
                ".aria2",
                ".filepart",
            )
    }
}

/**
 * 「文件保存」场景：文件保存后建议用 MT管理器打开。
 *
 * 路径条件在 logic/ImmediateSuggestionTriggerRules.savedFilePathAccepted，重复判定在
 * logic/ImmediateSuggestionFileSaveDedupe；本类只查找 MT管理器、把路径写入剪贴板、展示建议并执行打开。
 *
 * @param host 即时建议控制器的宿主接口：读开关、展示建议、记录日志。
 * @param clipboardManager 宿主的剪贴板服务；取不到时路径不写入剪贴板。
 * @param clipboardMonitor 「复制内容」场景：路径写入剪贴板后由它记下同一文本，本进程的监听不再分类该文本。
 */
internal class ImmediateSuggestionFileSave(
    private val context: Context,
    private val host: ImmediateSuggestionController.Host,
    private val packageManager: PackageManager,
    clipboardManager: ClipboardManager?,
    private val clipboardMonitor: ImmediateSuggestionClipboard,
) {
    private val clipboardService: ClipboardManager? = clipboardManager
    private val dedupe = ImmediateSuggestionFileSaveDedupe(SystemClock::elapsedRealtime)

    /** 媒体存储进程（唯一文件保存监听来源）广播过来的「文件保存」建议入口。 */
    fun showSavedFileSuggestion(path: String) {
        if (!ImmediateSuggestionTriggerRules.savedFilePathAccepted(path)) return
        if (!host.isSuggestionEnabled(ImmediateSuggestionTypes.FILE_SAVE)) return
        // 通过去重的路径先被记录，之后才判断 MT管理器是否安装：没有安装时的到达同样占用去重窗口。
        if (!dedupe.accepts(path)) return
        val packageName = installedMtPackage() ?: return
        copyFilePath(path)
        val appIcon = runCatching { packageManager.getApplicationIcon(packageName) }.getOrNull()
        val file = File(path)
        host.showSuggestion(
            ImmediateSuggestionController.Suggestion(
                ImmediateSuggestionTypes.FILE_SAVE, packageName,
                MaterialSuggestionIcon(MaterialSuggestionIcon.FILE), appIcon,
                "用 MT管理器打开", path,
                { openWithMtManager(file) }, ImmediateSuggestionTypes.FIXED_TIMEOUT_SECONDS,
            ),
        )
    }

    /**
     * 气泡弹出时把文件路径写进剪贴板，方便用户直接粘贴。
     *
     * 纯路径文本会被 [ClipboardClassifier.isFileOrUriPayload] 判成文件载荷，system_server
     * 钩子和本进程监听两条来路都会直接跳过，因此不会与「复制内容」建议竞争气泡；
     * 路径同时被记为上一次的剪贴板文本，本进程的监听不会进入分类流程。
     */
    private fun copyFilePath(path: String) {
        val clipboard = clipboardService ?: return
        clipboardMonitor.rememberClipboardText(path)
        runCatching {
            clipboard.setPrimaryClip(ClipData.newPlainText("文件路径", path))
        }.onFailure { host.logSuggestion("file save path copy failed: " + path, it) }
    }

    /** 已安装的 MT管理器：正式版优先，其次共存版（bin.mt.plus.canary）。 */
    private fun installedMtPackage(): String? {
        for (packageName in MT_PACKAGES) {
            val info =
                runCatching { packageManager.getApplicationInfo(packageName, 0) }.getOrNull()
                    ?: continue
            if (!info.enabled) continue
            return packageName
        }
        return null
    }

    private fun openWithMtManager(file: File) {
        val packageName = installedMtPackage() ?: return
        // 首选 SystemUI 自己发 file://（绕开 StrictMode 后即可），MT 会定位并高亮选中文件。
        if (launchFileDirectly(packageName, file)) return
        // 直接发送被拦下时，交给 system_server 的 MtPathLaunchRelay 代发。
        try {
            val relay =
                Intent(ModulePreferences.ACTION_MT_OPEN_PATH)
                    .putExtra(ModulePreferences.EXTRA_MT_PACKAGE, packageName)
                    .putExtra(ModulePreferences.EXTRA_MT_FILE_PATH, file.absolutePath)
            val options = BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle()
            context.sendBroadcast(relay, null, options)
        } catch (error: Throwable) {
            host.logSuggestion("MT path relay failed: " + file.absolutePath, error)
        }
    }

    /** SystemUI 持有 START_ACTIVITIES_FROM_BACKGROUND，可以直接拉起 MT；失败返回 false。 */
    private fun launchFileDirectly(packageName: String, file: File): Boolean {
        val intent =
            Intent(Intent.ACTION_VIEW).apply {
                setClassName(packageName, MT_MAIN_ACTIVITY)
                setData(Uri.fromFile(file))
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        return try {
            FileUriLaunch.start(context, intent)
            true
        } catch (error: Throwable) {
            host.logSuggestion("MT direct file launch failed: " + file.absolutePath, error)
            false
        }
    }

    private companion object {
        /** MT管理器的包名，按优先级排列。 */
        val MT_PACKAGES = arrayOf("bin.mt.plus", "bin.mt.plus.canary")

        /** MT 正式版与共存版的类名一致，只有包名不同。 */
        const val MT_MAIN_ACTIVITY = "bin.mt.plus.Main"
    }
}
