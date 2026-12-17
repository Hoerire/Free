package io.github.hoerire.free.platform.coloros

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import io.github.hoerire.free.logic.ScopeRestartPolicy

/**
 * 系统桌面（HOME/Launcher）重启辅助（无 root）。
 *
 * 模块更新后旧版桌面进程可能还没有新版 ScopeRestartHook（日志实测重启 SystemUI 不会自动重启桌面）。
 * 兜底路径：在 SystemUI 辅助进程（同 UID 10240，持有 MANAGE_ACTIVITY_TASKS）里调用
 * ActivityManager.stopPackageForUser 直接停止桌面包的所有进程（不设置 stopped 状态，不改组件），
 * 由系统自动重新拉起桌面进程并加载新版模块：
 * - ColorOS 17 的 AMS 中 stopAppForUser 仅要求 MANAGE_ACTIVITY_TASKS（SystemUI 已获授予）；
 * - SystemUI 自身的 LauncherProxyService 以 BIND_AUTO_CREATE 绑定桌面 TouchInteractionService，
 *   并对 onBindingDied 做 1s 退避重连，桌面进程退出后会由系统重新拉起（不切前台、不碰 system_server）。
 */
internal object LauncherRestartSupport {
    fun homePackages(context: Context): Set<String> =
        runCatching {
            val homeIntent =
                Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_HOME) }
            context.packageManager
                .queryIntentActivities(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
                .mapNotNull { it.activityInfo?.packageName }
                .toSet()
        }.getOrDefault(emptySet())

    fun isHomePackage(context: Context, packageName: String): Boolean {
        val homes = homePackages(context)
        return packageName in homes ||
            ScopeRestartPolicy.isHomeOrLauncher(packageName, homes)
    }

    /**
     * 直接停止目标包的所有进程（不标记 forced-stopped，不改组件状态），
     * 让系统/持有绑定的 SystemUI 自动重新拉起它。
     */
    fun stopPackage(context: Context, packageName: String): Result<Unit> =
        runCatching {
            val activityManager =
                context.getSystemService(ActivityManager::class.java)
                    ?: throw IllegalStateException("ActivityManager unavailable")
            // ActivityManager.stopPackageForUser(String) 是 @hide API；
            // 辅助进程运行在 SystemUI 内，具备隐藏 API 访问能力与 MANAGE_ACTIVITY_TASKS 权限。
            val method =
                activityManager.javaClass.getMethod(
                    "stopPackageForUser",
                    String::class.java,
                )
            method.invoke(activityManager, packageName)
        }
}
