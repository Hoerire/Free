package io.github.hoerire.free.platform.coloros

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Process
import io.github.hoerire.free.log.ModuleLog
import java.io.File
import java.util.zip.ZipFile

/**
 * DexKit 的 native 库加载（模块注入到桌面 / 侧边栏进程时也适用）。
 *
 * ## 为什么不能只写 System.loadLibrary
 *
 * 模块被 LSPosed 注入到**别人的进程**后，System.loadLibrary("dexkit") 走的是宿主进程的
 * native 搜索路径；我们的 so 在模块 APK 里，压缩存放时这条路读不到。所以按顺序尝试：
 *
 * 1. System.loadLibrary：so 已在模块自身的 native 路径上时直接命中；
 * 2. 模块的 ApplicationInfo.nativeLibraryDir 里的 libdexkit.so（`extractNativeLibs=true`
 *    的解压式打包就是这条路）；
 * 3. 从模块 APK 的 zip 条目解出到缓存目录再 System.load（需要 Context，最后兜底）。
 *
 * ## 不能依赖 Context
 *
 * 桌面进程里这个函数在**应用还没创建**时就被调用（LSPosed 在 Application 之前装钩子），
 * 那一刻 ActivityThread.currentApplication() 是 null。4.1.7 的第一版就是因为只认 Context，
 * 在桌面进程直接抛 UnsatisfiedLinkError，角区抢流装不上、扇形呼出不灵敏（用户实测日志：
 * `LAUNCHER_CORNER_INPUT_TARGET_LINKAGE_FAILED_UnsatisfiedLinkError_dexkit: current application unavailable`）。
 *
 * 所以这里先用 [applicationInfo] 拿模块自己的 ApplicationInfo——它走 AppGlobals 的
 * IPackageManager，不需要任何 Context。Context 只在最后一步解压 APK 时才会用到。
 */
internal object DexKitNative {

    private const val MODULE_PACKAGE = "io.github.hoerire.free"
    private const val LIB_ENTRY = "lib/arm64-v8a/libdexkit.so"
    private const val LIB_NAME = "libdexkit.so"

    @Volatile private var loaded = false
    private val lock = Any()
    private var cachedInfo: ApplicationInfo? = null

    fun ensureLoaded() {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            if (tryLoadLibrary()) return
            val info = applicationInfo()
            if (info != null && tryLoadFromLibraryDir(info)) return
            val context = currentApplication()
            if (context != null && info != null && tryLoadFromApk(context, info)) return
            throw UnsatisfiedLinkError(
                "dexkit: nativeLibraryDir=" + (info?.nativeLibraryDir ?: "null") +
                    " context=" + (context != null),
            )
        }
    }

    private fun tryLoadLibrary(): Boolean {
        val ok = runCatching { System.loadLibrary("dexkit") }.isSuccess
        if (ok) {
            loaded = true
            ModuleLog.debug { "DEXKIT_LIB_LIBRARY" }
        }
        return ok
    }

    private fun tryLoadFromLibraryDir(info: ApplicationInfo): Boolean {
        val dir = info.nativeLibraryDir ?: return false
        val file = File(dir, LIB_NAME)
        if (!file.isFile || file.length() <= 0L) return false
        val ok = runCatching { System.load(file.path) }.isSuccess
        if (ok) {
            loaded = true
            ModuleLog.debug { "DEXKIT_LIB_DIR" }
        }
        return ok
    }

    private fun tryLoadFromApk(context: Context, info: ApplicationInfo): Boolean {
        val ok = runCatching {
            val dir = File(context.codeCacheDir, "free-native")
            if (!dir.isDirectory) dir.mkdirs()
            val target = File(dir, LIB_NAME)
            if (!target.isFile || target.length() <= 0L) {
                val temp = File(dir, LIB_NAME + ".tmp")
                val zip = ZipFile(info.sourceDir)
                try {
                    val entry = zip.getEntry(LIB_ENTRY) ?: return false
                    zip.getInputStream(entry).use { input ->
                        temp.outputStream().use { output -> input.copyTo(output) }
                    }
                } finally {
                    zip.close()
                }
                if (!temp.renameTo(target)) {
                    temp.copyTo(target, overwrite = true)
                    temp.delete()
                }
            }
            System.load(target.path)
            true
        }.getOrDefault(false)
        if (ok) {
            loaded = true
            ModuleLog.debug { "DEXKIT_LIB_APK" }
        }
        return ok
    }

    /**
     * 模块自己的 ApplicationInfo；优先用当前 Application，做不到就直接问 PackageManager。
     *
     * 桌面/侧边栏进程里调用时机早于 Application，只能走 AppGlobals 那条路。
     */
    @SuppressLint("PrivateApi")
    private fun applicationInfo(): ApplicationInfo? {
        cachedInfo?.let { return it }
        currentApplication()?.let { context ->
            runCatching { context.packageManager.getApplicationInfo(MODULE_PACKAGE, 0) }
                .getOrNull()
                ?.let { cachedInfo = it; return it }
        }
        val fromGlobals = runCatching {
            val pm = Class.forName("android.app.AppGlobals")
                .getMethod("getPackageManager")
                .invoke(null) ?: return null
            val userId = currentUserId()
            // 不同版本签名是 (String,long,int) 或 (String,int)，按参数个数各试一次。
            firstNotNull(
                runCatching {
                    pm.javaClass.getMethod(
                        "getApplicationInfo",
                        String::class.java,
                        Long::class.javaPrimitiveType,
                        Int::class.javaPrimitiveType,
                    ).invoke(pm, MODULE_PACKAGE, 0L, userId) as? ApplicationInfo
                }.getOrNull(),
                runCatching {
                    pm.javaClass.getMethod(
                        "getApplicationInfo",
                        String::class.java,
                        Int::class.javaPrimitiveType,
                    ).invoke(pm, MODULE_PACKAGE, 0) as? ApplicationInfo
                }.getOrNull(),
            )
        }.getOrNull()
        if (fromGlobals != null) {
            cachedInfo = fromGlobals
            ModuleLog.debug { "DEXKIT_APPINFO_GLOBALS" }
        }
        return fromGlobals
    }

    private fun <T> firstNotNull(vararg values: T?): T? = values.firstOrNull { it != null }

    /** 当前进程所在的用户 id；多用户/分身上要按这个 id 查模块自己的 ApplicationInfo。 */
    @SuppressLint("PrivateApi")
    private fun currentUserId(): Int = runCatching {
        Class.forName("android.os.UserHandle")
            .getMethod("getUserId", Int::class.javaPrimitiveType)
            .invoke(null, Process.myUid()) as Int
    }.getOrDefault(0)

    @SuppressLint("PrivateApi")
    private fun currentApplication(): Context? = runCatching {
        Class.forName("android.app.ActivityThread")
            .getMethod("currentApplication")
            .invoke(null) as? Context
    }.getOrNull()
}
