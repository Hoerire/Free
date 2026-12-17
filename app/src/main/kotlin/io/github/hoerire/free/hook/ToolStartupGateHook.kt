package io.github.hoerire.free.hook

import android.content.Intent
import android.util.Log
import io.github.hoerire.free.platform.coloros.ToolLaunchDispatcher
import io.github.hoerire.free.platform.coloros.ToolLaunchPolicy
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule

/**
 * ColorOS 自启动管理（`com.android.server.am.OplusAppStartupManager`）的统一工具放行。
 *
 * 系统在 AMS 里挂了一层自启动/后台启动拦截，原生侧边栏在厂商白名单里所以能起工具，
 * 但模块面板从 system_server 代发、或 SystemUI 兜底代发时，调用方不在白名单内，
 * 大部分服务/应用会被当作自启动拦掉。
 *
 * 统一启动器在 Intent 里盖一个仅本次开机有效的随机 token（[ToolLaunchPolicy.EXTRA_TOKEN]）；
 * 这里只对带正确 token 的 Intent 返回放行判定，不清空全局策略、不影响其它应用的启动。
 * 屏幕翻译另外保留旧的按 action 放行（SystemUI 的 TranslationRelay 会重建 Intent）。
 */
internal class ToolStartupGateHook(
    private val module: XposedModule,
    private val logger: (Int, String, Throwable?) -> Unit,
) {
    fun install(classLoader: ClassLoader) {
        val manager = runCatching { classLoader.loadClass(MANAGER_CLASS) }.getOrNull() ?: run {
            logger(Log.WARN, "TOOL_LAUNCH_GATE_CLASS_MISSING", null)
            return
        }
        var installed = 0
        var index = 0
        for (method in manager.declaredMethods) {
            val currentIndex = index++
            val verdict =
                when (method.name) {
                    "shouldPreventStartService",
                    "shouldPreventStartActivity",
                    -> false
                    "isAllowStartFromService",
                    "isAllowStartFromStartService",
                    "isAllowStartFromBindService",
                    -> true
                    else -> continue
                }
            val intentIndex = method.parameterTypes.indexOfFirst { it == Intent::class.java }
            if (intentIndex < 0) continue
            method.apply { isAccessible = true }
            runCatching {
                module
                    .hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.tool.launch.gate." + method.name + "." + method.parameterCount + "." + currentIndex)
                    .intercept { hookCall ->
                        val intent = hookCall.getArg(intentIndex) as? Intent
                        if (intent != null && allows(intent)) {
                            verbose("TOOL_LAUNCH_GATE_ALLOW_" + method.name)
                            verdict
                        } else {
                            hookCall.proceed()
                        }
                    }
                installed++
            }.onFailure { logger(Log.WARN, "TOOL_LAUNCH_GATE_HOOK_FAILED_" + method.name, it) }
        }
        if (installed > 0) {
            verbose("TOOL_LAUNCH_GATE_INSTALLED_" + installed)
        } else {
            logger(Log.WARN, "TOOL_LAUNCH_GATE_NONE", null)
        }
    }

    private fun allows(intent: Intent): Boolean {
        if (intent.action == TRANSLATION_ACTION) return true
        val token = intent.getStringExtra(ToolLaunchPolicy.EXTRA_TOKEN)
        return ToolLaunchPolicy.isTrustedToken(token, ToolLaunchDispatcher.currentToken())
    }

    private fun verbose(code: String) {
        if (io.github.hoerire.free.log.VerboseLog.enabled) logger(Log.DEBUG, code, null)
    }

    private companion object {
        const val MANAGER_CLASS = "com.android.server.am.OplusAppStartupManager"
        const val TRANSLATION_ACTION = ToolLaunchPolicy.ACTION_GLOBAL_TRANSLATION
    }
}
