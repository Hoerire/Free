package io.github.hoerire.free.platform.coloros

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.ApplicationInfo
import io.github.hoerire.free.log.ModuleLog
import java.io.File
import java.util.zip.ZipFile

/**
 * DexKit 的 native 库加载（模块注入到桌面 / 侧边栏进程时也适用）。
 *
 * ## 为什么不能只写 System.loadLibrary
 *
 * 模块被 LSPosed 注入到**别人的进程**后，System.loadLibrary("dexkit") 走的是宿主进程的
 * native 搜索路径；我们的 so 在模块 APK 里。so 未压缩存放时这条路径能读到 zip 条目，
 * 一旦把 so 压缩存放（APK 会小 200 KB）就找不到。
 *
 * 所以这里按顺序尝试，任意一步成功即止：
 *
 * 1. System.loadLibrary：so 已经被解压到模块 lib 目录时直接命中；
 * 2. ApplicationInfo.nativeLibraryDir 里的 libdexkit.so（解压式打包就是这条路）；
 * 3. 从模块 APK 的 zip 条目解出到缓存目录再 System.load（兼容两种打包方式）。
 *
 * 全部失败才抛 UnsatisfiedLinkError，由调用方按原有逻辑降级（打诊断码、走缓存/反射回退）。
 */
internal object DexKitNative {

    private const val MODULE_PACKAGE = "io.github.hoerire.free"
    private const val LIB_ENTRY = "lib/arm64-v8a/libdexkit.so"
    private const val LIB_NAME = "libdexkit.so"

    @Volatile private var loaded = false
    private val lock = Any()

    fun ensureLoaded() {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            if (tryLoadLibrary()) return
            val context = currentApplication()
                ?: throw UnsatisfiedLinkError("dexkit: current application unavailable")
            val info = context.packageManager.getApplicationInfo(MODULE_PACKAGE, 0)
            if (tryLoadFromLibraryDir(info)) return
            if (tryLoadFromApk(context, info)) return
            throw UnsatisfiedLinkError("dexkit: no loadable entry in " + info.sourceDir)
        }
    }

    private fun tryLoadLibrary(): Boolean {
        val ok = runCatching { System.loadLibrary("dexkit") }.isSuccess
        if (ok) loaded = true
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

    @SuppressLint("PrivateApi")
    private fun currentApplication(): Context? = runCatching {
        Class.forName("android.app.ActivityThread")
            .getMethod("currentApplication")
            .invoke(null) as? Context
    }.getOrNull()
}
