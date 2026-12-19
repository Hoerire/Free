package io.github.hoerire.free.apps

import android.content.Context
import android.content.pm.PackageManager
import dalvik.system.DexClassLoader
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.settings.HookRuntimeFlag

/**
 * 宿主代码的加载环境：侧边栏包的 Context 与能加载其代码的 ClassLoader，以及侧边栏 APK 的结构解析结果。
 *
 * @param context 当前进程的 Context，用来创建侧边栏包的 Context。
 * @param reportError 环境建立失败时接收原因（NO_CONTEXT / NO_PACKAGE / NO_LOADER），由调用方记入日志码。
 */
internal class SidebarLocalToolEnvironment(
    private val context: Context,
    private val reportError: (String) -> Unit,
) {
    @Volatile
    private var cached: Pair<Context, ClassLoader>? = null

    /** 侧边栏 APK 的结构解析结果；解析失败时返回 null。 */
    fun autoMap(): SidebarAutoMapResult? =
        runCatching { SidebarAutoMap.resolve(context) }.getOrNull()

    /** 侧边栏包的 Context + 能加载到它代码的类加载器；两条路都失败返回 null。 */
    fun contextAndLoader(): Pair<Context, ClassLoader>? {
        // 必须复用同一个 ClassLoader：宿主的工具表是静态单例，第二次调用如果拿到新的
        // ClassLoader（DexClassLoader 每次 new 都是新的一份类），静态单例会重新变成 null。
        cached?.let { return it }
        // 后台线程首次加载时触发一次 dex 自动解析；失败只留一行诊断。
        runCatching { SidebarAutoMap.resolve(context) }
        val helperName = autoMap()?.helperClass?.let { panelClassName(it) } ?: return null
        val built = buildContextAndLoader(helperName) ?: return null
        cached = built
        if (HookRuntimeFlag.active) {
            SidebarAppPlatformHook.install(built.first, built.second, autoMap())
        }
        return built
    }

    private fun buildContextAndLoader(helperName: String): Pair<Context, ClassLoader>? {
        // 首选已安装包的 ClassLoader：多 dex 与 AOT 由系统处理。DexClassLoader 直接打开 APK 时通常只认
        // classes.dex，而目录用到的三张表都在 classes2 里。
        val withCode = runCatching {
            context.createPackageContext(KnownPackages.SIDEBAR, Context.CONTEXT_INCLUDE_CODE)
        }.getOrNull()
        if (withCode?.classLoader != null &&
            runCatching { withCode.classLoader.loadClass(helperName) }.isSuccess
        ) {
            return withCode to withCode.classLoader
        }
        // 兜底：自行打开 APK。父加载器用 boot，避免宿主的 kotlin/androidx 被模块侧同名类遮蔽。
        val plain = runCatching {
            context.createPackageContext(KnownPackages.SIDEBAR, 0)
        }.getOrNull() ?: run {
            reportError("NO_CONTEXT")
            return null
        }
        val apk = runCatching {
            context.packageManager
                .getApplicationInfo(KnownPackages.SIDEBAR, PackageManager.ApplicationInfoFlags.of(0))
                .sourceDir
        }.getOrNull() ?: run {
            reportError("NO_PACKAGE")
            return null
        }
        val loader = runCatching {
            DexClassLoader(apk, null, null, ClassLoader.getSystemClassLoader())
        }.getOrNull() ?: run {
            reportError("NO_LOADER")
            return null
        }
        return plain to loader
    }
}
