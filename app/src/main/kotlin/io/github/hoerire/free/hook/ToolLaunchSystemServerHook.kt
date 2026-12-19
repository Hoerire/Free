package io.github.hoerire.free.hook

import android.content.Context
import android.content.Intent
import android.util.Log
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.platform.coloros.OplusZoomWindow
import io.github.hoerire.free.platform.coloros.ToolLaunchDispatcher
import io.github.hoerire.free.platform.coloros.ToolLaunchPolicy
import io.github.hoerire.free.platform.coloros.ToolLaunchRelay
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.hoerire.free.runtime.ProcessConfiguration

/**
 * system_server 内的统一工具启动抓取层。
 *
 * 模块面板 / 自绘兜底 / 底角菜单在 system_server 里以侧边栏的 packageContext 执行工具 handle()，
 * 工具最终都会走 ContextImpl 的 startForegroundService / startService / startActivity 或
 * 平台小窗入口。这里只抓包名为侧边栏的 Context（不碰 system_server 自己的启动），
 * 统一交给 [ToolLaunchDispatcher]；无法处理或模块关闭时 proceed 原厂路径。
 */
internal class ToolLaunchSystemServerHook(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    fun install(classLoader: ClassLoader) {
        val contextImpl =
            runCatching { classLoader.loadClass("android.app.ContextImpl") }
                .recoverCatching { Class.forName("android.app.ContextImpl") }
                .getOrNull()
        if (contextImpl == null) {
            ModuleLog.warn("TOOL_LAUNCH_SYS_CONTEXT_IMPL_UNAVAILABLE", null)
        } else {
            hookContext(contextImpl, "startForegroundService", ToolLaunchPolicy.Kind.FOREGROUND_SERVICE)
            hookContext(contextImpl, "startService", ToolLaunchPolicy.Kind.SERVICE)
            hookContext(contextImpl, "startActivity", ToolLaunchPolicy.Kind.ACTIVITY)
            hookContext(contextImpl, "startActivity", ToolLaunchPolicy.Kind.ACTIVITY, android.os.Bundle::class.java)
        }
        hookZoomManager(classLoader)
    }

    private fun hookContext(
        contextImpl: Class<*>,
        methodName: String,
        kind: ToolLaunchPolicy.Kind,
        vararg extraParams: Class<*>,
    ) {
        val params = arrayOf<Class<*>>(Intent::class.java) + extraParams
        val method =
            runCatching { contextImpl.getDeclaredMethod(methodName, *params) }.getOrNull() ?: run {
                ModuleLog.warn("TOOL_LAUNCH_SYS_METHOD_MISSING_" + methodName + "_" + params.size, null)
                return
            }
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.tool.launch.server." + methodName + "." + params.size)
            .intercept { hookCall ->
                if (!configuration.snapshot.morePanelBridgeActive ||
                    ToolLaunchDispatcher.isDispatching()
                ) {
                    return@intercept hookCall.proceed()
                }
                val context = hookCall.thisObject as? Context
                val intent = hookCall.getArg(0) as? Intent
                if (context == null ||
                    intent == null ||
                    !ToolLaunchPolicy.isToolContextPackage(context.packageName)
                ) {
                    return@intercept hookCall.proceed()
                }
                val facts = ToolLaunchRelay.facts(intent, kind)
                if (!ToolLaunchPolicy.shouldCapture(facts)) {
                    return@intercept hookCall.proceed()
                }
                val handled = runCatching {
                    ToolLaunchDispatcher.dispatch(kind, intent)
                }.getOrDefault(false)
                if (handled) {
                    null
                } else {
                    hookCall.proceed()
                }
            }
    }

    /**
     * 小窗入口（BreenoAssistant / 清理 / 便签）不走 Context：直接调平台
     * OplusZoomWindowManager.startZoomWindow(Intent, Bundle, userId, pkg)。
     * 为 Intent 附加同一个 token/来源补丁，避免其在 AMS 中被厂商自启动管理拦截；
     * 取不到类或方法时只是少一层保护，工具失败后仍会回退到 AppPlatformUtils 的统一通道。
     */
    private fun hookZoomManager(classLoader: ClassLoader) {
        val zoom =
            runCatching { classLoader.loadClass(ZOOM_MANAGER_CLASS) }
                .recoverCatching { Class.forName(ZOOM_MANAGER_CLASS) }
                .getOrNull() ?: return
        val method =
            zoom.declaredMethods.firstOrNull { m ->
                m.name == "startZoomWindow" &&
                    m.parameterCount == 4 &&
                    m.parameterTypes[0] == Intent::class.java
            } ?: return
        val intentIndex = method.parameterTypes.indexOfFirst { it == Intent::class.java }
        method.apply { isAccessible = true }
        runCatching {
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.tool.launch.server.zoom")
                .intercept { hookCall ->
                    if (configuration.snapshot.morePanelBridgeActive &&
                        !ToolLaunchDispatcher.isDispatching()
                    ) {
                        val intent = hookCall.getArg(intentIndex) as? Intent
                        if (intent != null) {
                            runCatching {
                                ToolLaunchDispatcher.stampIntent(ToolLaunchPolicy.Kind.ACTIVITY, intent)
                            }
                        }
                    }
                    hookCall.proceed()
                }
            ModuleLog.debug(ModuleLog.TAG) { "TOOL_LAUNCH_SYS_ZOOM_HOOKED" }
        }.onFailure {
            ModuleLog.warn("TOOL_LAUNCH_SYS_ZOOM_HOOK_FAILED", it)
        }
    }

    private companion object {
        const val ZOOM_MANAGER_CLASS = OplusZoomWindow.MANAGER_CLASS
    }
}
