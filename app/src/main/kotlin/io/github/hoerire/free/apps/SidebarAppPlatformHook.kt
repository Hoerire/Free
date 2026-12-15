package io.github.hoerire.free.apps

import android.content.Context
import android.content.Intent
import android.util.Log
import io.github.hoerire.free.settings.ModuleRuntime

/**
 * 把结构解析出的宿主平台启动通道（静态 (Intent)→void 方法）换成本进程 startActivity。
 *
 * 只在作用域进程加载（[io.github.hoerire.free.settings.HookRuntimeFlag.active]）：
 * 应用进程没有 libxposed API 类，直接加载本类会 NoClassDefFoundError。
 */
internal object SidebarAppPlatformHook {
    private const val TAG = "FreeSidebarLocal"

    @Volatile
    private var hooked = false

    fun install(packageContext: Context, loader: ClassLoader, auto: SidebarAutoMapResult?) {
        if (hooked) return
        val module = runCatching { ModuleRuntime.module }.getOrNull() ?: return
        val resolved = auto ?: return
        val platformName = resolved.appPlatformClass?.let { panelClassName(it) } ?: return
        val platformClass = runCatching { loader.loadClass(platformName) }.getOrNull() ?: return
        val launchName = resolved.appPlatformLaunch ?: return
        val method =
            runCatching {
                platformClass.getDeclaredMethod(launchName, Intent::class.java).apply {
                    isAccessible = true
                }
            }.getOrNull() ?: return
        runCatching {
            module.hook(method)
                .setId("free.sidebar.appplatform")
                .setExceptionMode(io.github.libxposed.api.XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { hookCall ->
                    val intent = hookCall.getArg(0) as? Intent
                    if (intent != null) {
                        runCatching {
                            packageContext.startActivity(
                                Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }.onFailure { Log.w(TAG, "APP_PLATFORM_START_FAILED", it) }
                    }
                    null
                }
            hooked = true
            Log.i(TAG, "APP_PLATFORM_HOOKED")
        }.onFailure { Log.w(TAG, "APP_PLATFORM_HOOK_FAILED", it) }
    }
}
