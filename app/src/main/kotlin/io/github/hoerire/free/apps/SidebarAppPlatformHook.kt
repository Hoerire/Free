package io.github.hoerire.free.apps

import android.content.Context
import android.content.Intent
import android.util.Log
import io.github.hoerire.free.platform.coloros.ToolLaunchDispatcher
import io.github.hoerire.free.platform.coloros.ToolLaunchPolicy
import io.github.hoerire.free.settings.ModuleRuntime

/**
 * 把结构解析出的宿主平台启动通道（静态 (Intent)→void 方法）接入统一工具启动层。
 *
 * 只在作用域进程加载（[io.github.hoerire.free.settings.HookRuntimeFlag.active]）：
 * 应用进程没有 libxposed API 类，直接加载本类会 NoClassDefFoundError。
 *
 * system_server 里优先交给 [ToolLaunchDispatcher]（补冷启动契约、盖自启动 token、失败回退）；
 * 启动器尚未就绪或明确不接管（例如侧边栏自己的设置页）时，退回旧的 packageContext.startActivity，
 * 保证不破坏既有工具。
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
            module
                .hook(method)
                .setId("free.sidebar.appplatform")
                .setExceptionMode(io.github.libxposed.api.XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { hookCall ->
                    val intent = hookCall.getArg(0) as? Intent
                    if (intent != null) {
                        val handled =
                            runCatching {
                                ToolLaunchDispatcher.isReady() &&
                                    ToolLaunchDispatcher.dispatch(ToolLaunchPolicy.Kind.ACTIVITY, intent)
                            }.getOrDefault(false)
                        if (!handled) {
                            logFallback(packageContext, intent)
                        }
                    }
                    null
                }
            hooked = true
            Log.i(TAG, "APP_PLATFORM_HOOKED")
        }.onFailure { Log.w(TAG, "APP_PLATFORM_HOOK_FAILED", it) }
    }

    private fun logFallback(packageContext: Context, intent: Intent) {
        runCatching {
            packageContext.startActivity(Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { Log.w(TAG, "APP_PLATFORM_START_FAILED", it) }
    }
}
