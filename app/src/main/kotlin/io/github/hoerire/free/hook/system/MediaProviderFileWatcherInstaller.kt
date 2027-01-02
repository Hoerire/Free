package io.github.hoerire.free.hook.system

import android.app.BroadcastOptions
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.database.ContentObserver
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import io.github.hoerire.free.bubble.suggestion.FileSaveThumbnailDecoder
import io.github.hoerire.free.bubble.suggestion.FileSaveWatcher
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.logic.bubble.ImmediateSuggestionFileSaveThumbnail
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 媒体存储进程里的私有目录文件保存监听。
 *
 * SystemUI 没有 Android/data 的读取权限；com.android.providers.media.module
 * 进程属于 ext_data_rw 组，可读取各 App 的私有下载目录。此处作为文件保存监听的
 * 唯一来源，覆盖各用户公共保存目录与私有下载目录；捕获保存完成后通过广播将路径
 * 交给 SystemUI，后者仅负责接收并渲染场景提示气泡。
 *
 * 需要在 LSPosed 中额外给本模块勾选「媒体存储」作用域才会注入。
 */
internal class MediaProviderFileWatcherInstaller(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    private val handler = Handler(Looper.getMainLooper())
    private val started = AtomicBoolean(false)
    private val contextHookInstalled = AtomicBoolean(false)

    /** 文件缩略图的解码线程：视频取帧可达数百毫秒，不占媒体存储进程的主线程；进程内只建一条。 */
    private val thumbnailExecutor =
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "FreeFileSaveThumb").apply { isDaemon = true }
        }

    fun install(classLoader: ClassLoader) {
        ModuleLog.info("MEDIA_PROVIDER_INSTALL")
        installContextHook()
        handler.post { pollCurrentApplication(0) }
    }

    private fun installContextHook() {
        if (!contextHookInstalled.compareAndSet(false, true)) return
        val method =
            runCatching {
                android.content.ContextWrapper::class.java.getDeclaredMethod(
                    "attachBaseContext",
                    Context::class.java,
                )
            }.getOrNull()
        if (method == null) {
            ModuleLog.warn("MEDIA_PROVIDER_CONTEXT_METHOD_MISSING", null)
            return
        }
        runCatching {
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.media_provider.file_watcher.context")
                .intercept { call ->
                    val proceeded = call.proceed()
                    runCatching {
                        val context = call.thisObject as? Context
                        if (context != null) startWithContext(context)
                    }
                    proceeded
                }
        }.onFailure { ModuleLog.warn("MEDIA_PROVIDER_CONTEXT_HOOK_FAILED", it) }
    }

    private fun pollCurrentApplication(attempt: Int) {
        if (started.get()) return
        val context = currentApplication()
        if (context != null) {
            startWithContext(context)
            return
        }
        if (attempt < MAX_POLL_ATTEMPTS) {
            handler.postDelayed({ pollCurrentApplication(attempt + 1) }, POLL_INTERVAL_MS)
        }
    }

    private fun currentApplication(): Context? =
        runCatching {
            val activityThread = Class.forName("android.app.ActivityThread")
            val application =
                activityThread.getMethod("currentApplication").invoke(null) as? Context
            application?.applicationContext ?: application
        }.getOrNull()

    private fun startWithContext(rawContext: Context) {
        if (started.get()) return
        val context = runCatching { rawContext.applicationContext ?: rawContext }.getOrNull() ?: return
        val packageName = runCatching { context.packageName }.getOrNull()
        if (packageName != KnownPackages.MEDIA_PROVIDER &&
            packageName != KnownPackages.MEDIA_PROVIDER_LEGACY
        ) {
            return
        }
        if (!started.compareAndSet(false, true)) return
        ModuleLog.info("MEDIA_PROVIDER_WATCHER_INIT_" + packageName)
        installStep("MEDIA_PROVIDER_SETTINGS_OBSERVER_INSTALL_FAILED") {
            installSettingsObserver(context)
        }
        try {
            val watcher =
                FileSaveWatcher(
                    isEnabled = {
                        configuration.snapshot.suggestionsActive &&
                            configuration.snapshot.suggestionFileSave
                    },
                    onFileSaved = { file -> sendSuggestion(context, file) },
                    watchRoots = { watchRoots(context) },
                )
            configuration.observe { snapshot ->
                handler.post {
                    if (snapshot.suggestionsActive && snapshot.suggestionFileSave) {
                        watcher.start()
                    } else {
                        watcher.stop()
                    }
                }
            }
            ModuleLog.info("MEDIA_PROVIDER_FILE_WATCHER_READY")
            installMediaStoreObserver(context, watcher)
        } catch (error: Throwable) {
            ModuleLog.warn("MEDIA_PROVIDER_WATCHER_INIT_FAILED", error)
        }
    }

    /**
     * 媒体库事件兜底：任何被 MediaStore 索引到的新文件均会进入此路径，与目录深度无关。
     *
     * inotify 只能监视有限层目录（百度网盘会将文件存入
     * Download/BaiduNetdisk/我的资源/…/xxx.txt 这种五六层深的位置）；此处用媒体库
     * 补充该类情况，两者共用同一套静默/稳定校验与气泡去重。
     */
    private fun installMediaStoreObserver(context: Context, watcher: FileSaveWatcher) {
        if (!MEDIA_OBSERVER_ENABLED) return
        val resolver = runCatching { context.contentResolver }.getOrNull() ?: return
        val scan =
            Runnable {
                if (!configuration.snapshot.suggestionsActive ||
                    !configuration.snapshot.suggestionFileSave
                ) {
                    return@Runnable
                }
                reportRecentMedia(context, watcher)
            }
        val observer =
            object : ContentObserver(handler) {
                override fun onChange(selfChange: Boolean, uri: Uri?) {
                    handler.removeCallbacks(scan)
                    handler.postDelayed(scan, MEDIA_OBSERVER_DEBOUNCE_MS)
                }
            }
        runCatching {
            resolver.registerContentObserver(
                MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL),
                true,
                observer,
            )
            ModuleLog.info("MEDIA_PROVIDER_MEDIASTORE_OBSERVER_READY")
        }.onFailure { ModuleLog.warn("MEDIA_PROVIDER_MEDIASTORE_OBSERVER_FAILED", it) }
    }

    private fun reportRecentMedia(context: Context, watcher: FileSaveWatcher) {
        val since = (System.currentTimeMillis() / 1000L - MEDIA_OBSERVER_WINDOW_S).toString()
        val projection = arrayOf(MediaStore.Files.FileColumns.DATA)
        val selection = MediaStore.Files.FileColumns.DATE_ADDED + ">=?"
        val sort = MediaStore.Files.FileColumns.DATE_ADDED + " DESC"
        runCatching {
            context.contentResolver
                .query(
                    MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL),
                    projection,
                    selection,
                    arrayOf(since),
                    sort,
                )
                ?.use { cursor ->
                    var seen = 0
                    while (cursor.moveToNext() && seen < MEDIA_OBSERVER_MAX_ROWS) {
                        val path = cursor.getString(0) ?: continue
                        seen++
                        if (!isMediaStoreCandidate(path)) continue
                        watcher.report(File(path))
                    }
                }
        }.onFailure { ModuleLog.warn("MEDIA_PROVIDER_MEDIASTORE_QUERY_FAILED", it) }
    }

    /** 媒体库里的照片、录屏、缩略图和 Android/data 不算「保存文件」。 */
    private fun isMediaStoreCandidate(path: String): Boolean {
        if (!path.startsWith("/storage/") && !path.startsWith("/data/user/")) return false
        val lower = path.lowercase(Locale.ROOT)
        if (lower.contains("/android/")) return false
        return MEDIA_NOISE_DIRS.none { lower.contains(it) }
    }

    private fun installSettingsObserver(context: Context) {
        // 统一入口：幂等 + 校验发送方 UID + 注册后补读一次磁盘。
        SettingsPushRegistrar.install(context, configuration, "MEDIA_PROVIDER")
        retrySettingsObserver(context, 0)
    }

    /**
     * 设置接收器注册失败后的重试：与 system_server 那边同节奏（60 × 500ms）。
     *
     * 只注册一次不够：进程早期 `registerReceiver` 抛异常后若不重试，
     * 保存文件建议开关会停留在进程启动时的值，直至进程重启。
     * 注册成功后立即停止；若本进程已由别处（如侧边栏作用域）注册，
     * [SettingsPushRegistrar.isRegistered] 为真，此处不执行任何操作。
     */
    private fun retrySettingsObserver(context: Context, attempt: Int) {
        if (SettingsPushRegistrar.isRegistered) return
        if (attempt >= SETTINGS_PUSH_RETRY_TRIES) {
            ModuleLog.warn("MEDIA_PROVIDER_SETTINGS_OBSERVER_FAILED", null)
            return
        }
        handler.postDelayed(
            {
                if (!SettingsPushRegistrar.isRegistered) {
                    SettingsPushRegistrar.install(context, configuration, "MEDIA_PROVIDER")
                    retrySettingsObserver(context, attempt + 1)
                }
            },
            SETTINGS_PUSH_RETRY_INTERVAL_MS,
        )
    }

    private fun sendSuggestion(context: Context, file: File) {
        if (!fileSaveSuggestionEnabled()) return
        // 只有图片与视频带缩略图：媒体存储进程读得到应用私有目录，SystemUI 读不到，
        // 缩略图只能在这里解好随广播带过去。其它类型直接广播，气泡显示文件字形。
        if (!ImmediateSuggestionFileSaveThumbnail.isCandidate(file.name)) {
            broadcastSuggestion(context, file, null)
            return
        }
        thumbnailExecutor.execute {
            if (!fileSaveSuggestionEnabled()) return@execute
            val thumbnail = decodeThumbnail(context, file)
            broadcastSuggestion(context, file, thumbnail)
        }
    }

    private fun fileSaveSuggestionEnabled(): Boolean =
        configuration.snapshot.suggestionsActive && configuration.snapshot.suggestionFileSave

    /** 解码文件缩略图；不支持、文件损坏或解码失败时记一条日志并返回 null。 */
    private fun decodeThumbnail(context: Context, file: File): Bitmap? {
        val targetPx =
            ImmediateSuggestionFileSaveThumbnail.targetPx(context.resources.displayMetrics.density)
        val thumbnail = FileSaveThumbnailDecoder(targetPx).decode(context, file.absolutePath)
        if (thumbnail == null) {
            ModuleLog.warn("FILE_SAVE_THUMB_NONE_" + file.name, null)
        } else {
            ModuleLog.debug("FILE_SAVE") {
                "FILE_SAVE_THUMB_" + thumbnail.width + "x" + thumbnail.height + "_" + file.name
            }
        }
        return thumbnail
    }

    private fun broadcastSuggestion(context: Context, file: File, thumbnail: Bitmap?) {
        if (!fileSaveSuggestionEnabled()) return
        try {
            val intent =
                Intent(ModulePreferences.ACTION_FILE_SAVE_SUGGESTION)
                    .setPackage(KnownPackages.SYSTEM_UI)
                    .putExtra(ModulePreferences.EXTRA_FILE_SAVE_PATH, file.absolutePath)
                    .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            if (thumbnail != null) {
                intent.putExtra(ModulePreferences.EXTRA_FILE_SAVE_THUMBNAIL, thumbnail)
            }
            // 公开发送方 UID：SystemUI 接收端据此只接受媒体存储/系统进程的保存文件建议。
            val options = BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle()
            context.sendBroadcast(intent, null, options)
        } catch (error: Throwable) {
            ModuleLog.warn("MEDIA_PROVIDER_FILE_SAVE_BROADCAST_FAILED", error)
        }
    }

    private fun join(base: String, relative: String): String =
        if (relative.isEmpty()) base else base + "/" + relative

    /**
     * 每个系统用户（主用户 0、分身/多用户 998/999 等）分别监听：
     * - 用户公共存储根目录（递归两层，不硬编码任何 App 目录，BaiduNetdisk、Browser、
     *   MyFiles 这类新落点均可覆盖）；
     * - 所有用户的 Android/data 下常见下载目录（动态扫描，不硬编码 App 包名）。
     *
     * SystemUI 不自行监听文件。
     */
    private fun watchRoots(context: Context): List<Pair<String, Int>> {
        val roots = LinkedHashMap<String, Int>()
        val emulated = File("/storage/emulated")
        val userDirs =
            runCatching { emulated.listFiles() }.getOrNull()
                ?.filter { it.isDirectory && it.name.all(Char::isDigit) }
                .orEmpty()
        if (userDirs.isNotEmpty()) {
            for (userDir in userDirs) {
                for ((relative, depth) in PRIVATE_DATA_ROOTS) {
                    roots[userDir.absolutePath + "/" + relative] = depth
                }
                for ((relative, depth) in PUBLIC_ROOTS) {
                    roots[join(userDir.absolutePath, relative)] = depth
                }
                discoverDownloadDirs(
                    context,
                    File(userDir, "Android/data"),
                    roots,
                )
            }
            return roots.map { (path, depth) -> path to depth }
        }
        val root = runCatching { Environment.getExternalStorageDirectory() }.getOrNull()
            ?.absolutePath ?: "/storage/emulated/0"
        for ((relative, depth) in PRIVATE_DATA_ROOTS) {
            roots[root + "/" + relative] = depth
        }
        for ((relative, depth) in PUBLIC_ROOTS) {
            roots[join(root, relative)] = depth
        }
        discoverDownloadDirs(context, File(root, "Android/data"), roots)
        return roots.map { (path, depth) -> path to depth }
    }

    /**
     * 扫描 Android/data/<pkg>/... 下名字像下载目录的子目录。
     *
     * 仅扫描非系统应用；跳过 cache/temp/log/ad/sdk 等自动资源目录，避免将
     * App 后台资源下载误判为用户手动保存。目录名匹配 download(s) / ThunderDownload /
     * QQfile_recv 等常见下载落点。
     */
    private fun discoverDownloadDirs(
        context: Context,
        dataRoot: File,
        out: MutableMap<String, Int>,
    ) {
        if (!dataRoot.isDirectory) return
        if (out.size >= MAX_WATCH_ROOTS) return
        val packages = runCatching { dataRoot.listFiles() }.getOrNull() ?: return
        for (packageDir in packages) {
            if (out.size >= MAX_WATCH_ROOTS) return
            if (!packageDir.isDirectory) continue
            val packageName = packageDir.name
            if (packageName.startsWith(".")) continue
            if (!isEligiblePackage(context, packageName)) continue
            walkAppDirectory(packageDir, 0, out)
        }
    }

    private fun isEligiblePackage(context: Context, packageName: String): Boolean {
        val info =
            runCatching {
                context.packageManager.getApplicationInfo(packageName, 0)
            }.getOrNull() ?: return false
        // 系统应用（除浏览器外）多数把资源包写进 files/download，不当作手动保存。
        if (info.flags and ApplicationInfo.FLAG_SYSTEM == 0) return true
        return packageName.contains("browser", ignoreCase = true)
    }

    private fun walkAppDirectory(dir: File, depth: Int, out: MutableMap<String, Int>) {
        if (depth > MAX_SCAN_DEPTH || out.size >= MAX_WATCH_ROOTS) return
        val children = runCatching { dir.listFiles() }.getOrNull() ?: return
        for (child in children) {
            if (out.size >= MAX_WATCH_ROOTS) return
            if (!child.isDirectory) continue
            val lower = child.name.lowercase(Locale.ROOT)
            if (lower.startsWith(".") || lower in IGNORED_SCAN_DIRS) continue
            if (isDownloadDirName(lower)) {
                out[child.absolutePath] = 1
                continue
            }
            walkAppDirectory(child, depth + 1, out)
        }
    }

    private fun isDownloadDirName(lower: String): Boolean =
        lower == "download" ||
            lower == "downloads" ||
            lower == "thunderdownload" ||
            lower == "qqfile_recv" ||
            lower.endsWith("file_recv")

    private companion object {
        const val MAX_POLL_ATTEMPTS = 100
        const val POLL_INTERVAL_MS = 200L
        const val SETTINGS_PUSH_RETRY_TRIES = 60
        const val SETTINGS_PUSH_RETRY_INTERVAL_MS = 500L
        const val MEDIA_OBSERVER_ENABLED = true
        const val MEDIA_OBSERVER_DEBOUNCE_MS = 300L
        const val MEDIA_OBSERVER_WINDOW_S = 20L
        const val MEDIA_OBSERVER_MAX_ROWS = 12
        const val MAX_SCAN_DEPTH = 4
        const val MAX_WATCH_ROOTS = 220

        val PRIVATE_DATA_ROOTS: List<Pair<String, Int>> =
            listOf(
                "Android/data/com.tencent.mobileqq/Tencent/QQfile_recv" to 1,
                "Android/data/com.tencent.tim/Tencent/QQfile_recv" to 1,
                "Android/data/com.tencent.mm/MicroMsg/Download" to 1,
            )

        /** 空路径 = 用户存储根目录本身，递归两层：任何 App 的公共保存目录都覆盖。 */
        val PUBLIC_ROOTS: List<Pair<String, Int>> = listOf("" to 2)

        val MEDIA_NOISE_DIRS: List<String> =
            listOf(
                "/dcim/",
                "/pictures/screenshots/",
                "/pictures/screenrecords/",
                "/.thumbnails/",
                "/notifpreview/",
                "/pictures/.",
            )

        val IGNORED_SCAN_DIRS: Set<String> =
            setOf(
                "cache",
                "caches",
                "code_cache",
                "temp",
                "tmp",
                "logs",
                "log",
                "thumbs",
                "thumbnails",
                "ad",
                "ads",
                "advert",
                "sdk",
                "nebula",
                "cloud",
                "cloudkit",
                "opex",
                "skin",
                "theme",
                "resource",
                "resources",
                "snapshot",
                "snapshots",
                "backup",
                "offline",
            )
    }
}
