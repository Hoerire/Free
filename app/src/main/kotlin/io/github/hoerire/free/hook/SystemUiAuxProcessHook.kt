package io.github.hoerire.free.hook

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import io.github.hoerire.free.config.ScopeRestartProtocol
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.platform.coloros.LauncherRestartSupport
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.hoerire.free.runtime.ProcessConfiguration

/**
 * SystemUI 辅助进程的兜底重启桥。
 *
 * 模块更新后，SystemUI / 桌面主进程可能仍运行旧版模块（无 ScopeRestartHook）。
 * 模块应用启动 SystemUI 导出的辅助 Activity（运行在 SystemUI 独立子进程）会拉起新进程，
 * LSPosed 在其中加载当前安装的新版模块；本 hook 在 onCreate 识别模块应用发来的辅助 Intent：
 * - SystemUI 模式：以同 UID 向 SystemUI 自带的 SysuiRestartReceiver 发广播，结束 SystemUI 主进程；
 * - 桌面模式：以同 UID 的 MANAGE_ACTIVITY_TASKS 权限调用 ActivityManager.stopPackageForUser
 *   直接停止桌面进程，由系统/SystemUI 绑定自动拉起新桌面进程并注入新版模块。
 * 仅接受模块应用（Activity.getLaunchedFromPackage）触发；不涉及系统框架（system_server）。
 */
internal class SystemUiAuxProcessHook(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var exitDueUptime = 0L
    private val exitRunnable = Runnable { Process.killProcess(Process.myPid()) }

    fun install(classLoader: ClassLoader) {
        try {
            val activityClass = classLoader.loadClass("android.app.Activity")
            val onCreate = activityClass.getDeclaredMethod("onCreate", Bundle::class.java)
            onCreate.isAccessible = true
            module
                .hook(onCreate)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.systemui.aux_restart_bridge")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    val activity = hookCall.thisObject as? Activity
                    val intent = activity?.intent
                    if (activity != null && intent != null) {
                        handleIntent(activity, intent)
                    }
                    proceeded
                }
            ModuleLog.info("SYSTEMUI_AUX_RESTART_HOOK_INSTALLED")
        } catch (caught: ReflectiveOperationException) {
            ModuleLog.warn("SYSTEMUI_AUX_RESTART_HOOK_UNAVAILABLE", caught)
        } catch (caught: LinkageError) {
            ModuleLog.warn("SYSTEMUI_AUX_RESTART_HOOK_LINKAGE_FAILED", caught)
        }
    }

    private fun handleIntent(activity: Activity, intent: Intent) {
        val targetPackage = intent.getStringExtra(ScopeRestartProtocol.EXTRA_HELPER_TARGET_PACKAGE)
        val systemUiRequested =
            intent.getBooleanExtra(ScopeRestartProtocol.EXTRA_SYSTEM_UI_HELPER, false)
        if (targetPackage.isNullOrBlank() && !systemUiRequested) return
        val launchedFrom = runCatching { activity.launchedFromPackage }.getOrNull()
        if (launchedFrom != ScopeRestartProtocol.MODULE_PACKAGE) {
            ModuleLog.warn("SYSTEMUI_AUX_HELPER_REJECTED_SENDER_" + launchedFrom, null)
            return
        }
        ModuleLog.info(
            "SYSTEMUI_AUX_HELPER_TARGET_" +
                (targetPackage?.takeIf { it.isNotBlank() }
                    ?: ScopeRestartProtocol.SYSTEM_UI_PACKAGE),
        )
        if (!configuration.snapshot.enabled) {
            ModuleLog.info("SYSTEMUI_RESTART_HELPER_REFUSED_DISABLED")
            runCatching { activity.finish() }
            return
        }
        if (!targetPackage.isNullOrBlank()) {
            val restarted = restartLauncher(activity, targetPackage)
            // 无论成功与否均结束辅助 Activity，避免辅助页面暴露给用户。
            runCatching { activity.finish() }
            scheduleExit(if (restarted) LAUNCHER_HELPER_EXIT_MS else HELPER_FAIL_EXIT_MS)
            return
        }
        val restarted = restartSystemUi(activity)
        runCatching { activity.finish() }
        scheduleExit(if (restarted) SYSTEMUI_HELPER_EXIT_MS else HELPER_FAIL_EXIT_MS)
    }

    private fun restartSystemUi(activity: Activity): Boolean =
        runCatching {
            val restart =
                Intent(ScopeRestartProtocol.ACTION_SYSTEM_UI_RESTART)
                    .setComponent(
                        ComponentName(
                            ScopeRestartProtocol.SYSTEM_UI_PACKAGE,
                            ScopeRestartProtocol.SYSTEM_UI_RESTART_RECEIVER,
                        ),
                    )
                    .setData(Uri.parse(ScopeRestartProtocol.SYSTEM_UI_RESTART_DATA))
                    .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            activity.sendBroadcast(restart)
            ModuleLog.info("SYSTEMUI_RESTART_HELPER_SENT")
            true
        }.getOrElse {
            ModuleLog.warn("SYSTEMUI_RESTART_HELPER_FAILED", it)
            false
        }

    private fun restartLauncher(activity: Activity, targetPackage: String): Boolean {
        if (!LauncherRestartSupport.isHomePackage(activity, targetPackage)) {
            ModuleLog.warn("LAUNCHER_RESTART_HELPER_NOT_HOME_" + targetPackage, null)
            return false
        }
        return LauncherRestartSupport.stopPackage(activity, targetPackage)
            .onSuccess { ModuleLog.info("LAUNCHER_RESTART_HELPER_KILL_REQUESTED") }
            .onFailure { ModuleLog.warn("LAUNCHER_RESTART_HELPER_KILL_FAILED", it) }
            .isSuccess
    }

    /** 延长辅助进程存活时间（不缩短已有计划），等日志镜像刷出后再退出。 */
    private fun scheduleExit(delayMs: Long) {
        val due = SystemClock.uptimeMillis() + delayMs
        if (exitDueUptime != 0L && due <= exitDueUptime) return
        exitDueUptime = due
        mainHandler.removeCallbacks(exitRunnable)
        mainHandler.postDelayed(exitRunnable, delayMs)
    }

    private companion object {
        const val SYSTEMUI_HELPER_EXIT_MS = 800L
        const val HELPER_FAIL_EXIT_MS = 300L
        const val LAUNCHER_HELPER_EXIT_MS = 1_800L
    }
}
