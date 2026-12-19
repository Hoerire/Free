package io.github.hoerire.free.bubble

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.drawable.Drawable
import io.github.hoerire.free.logic.ImmediateSuggestionTypes

/**
 * 即时建议共用的应用解析与启动：按 Intent 找到目标应用、把 Intent 包装成建议气泡、启动 Activity。
 *
 * 「耳机音乐」「应用安装」「复制内容」「文件保存」四个场景共用。是否弹出由各场景与
 * logic/ImmediateSuggestionTriggerRules 决定；本类只读取宿主的应用信息并执行启动。
 *
 * @param host 即时建议控制器的宿主接口：展示建议、记录日志。
 * @param packageManager 与控制器共用同一个实例。
 */
internal class ImmediateSuggestionAppLaunch(
    private val context: Context,
    private val host: ImmediateSuggestionController.Host,
    private val packageManager: PackageManager,
) {
    /** 启动建议对应的应用；启动失败只记录日志，点击建议气泡不能让宿主进程崩溃。 */
    fun startActivity(intent: Intent) {
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (error: Throwable) {
            host.logSuggestion("suggestion activity launch failed: " + intent, error)
        }
    }

    /**
     * 把一条 Intent 包装成建议气泡。
     * 来源包与图标取自解析出的目标应用；解析不到目标时来源包为 [context] 的包名。
     */
    fun showIntentSuggestion(
        id: String,
        intent: Intent,
        title: String,
        body: String,
        timeoutSeconds: Int,
        iconKind: Int,
    ) {
        val target: ResolveInfo? =
            packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
        val targetInfo = target?.activityInfo
        var appIcon: Drawable? = null
        var sourcePackage = context.packageName
        if (target != null && targetInfo != null) {
            sourcePackage = targetInfo.packageName
            appIcon = target.loadIcon(packageManager)
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        host.showSuggestion(
            ImmediateSuggestionController.Suggestion(
                id, sourcePackage,
                MaterialSuggestionIcon(iconKind), appIcon,
                title, body, { startActivity(intent) }, timeoutSeconds,
            ),
        )
    }

    /** 能处理该 Intent 的第一个应用，排除指定包名；没有则返回 null。 */
    fun firstLaunchTarget(intent: Intent, excludedPackage: String?): ResolveInfo? {
        val targets = packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        for (target in targets) {
            val activityInfo = target.activityInfo ?: continue
            if (activityInfo.packageName != excludedPackage) return target
        }
        return null
    }

    /** 名单中第一个装有启动入口的应用，排除指定包名；都没有则返回 null。 */
    fun firstInstalledPackage(packages: Array<String>, excludedPackage: String?): String? {
        for (packageName in packages) {
            if (packageName == excludedPackage) continue
            try {
                if (packageManager.getLaunchIntentForPackage(packageName) != null) {
                    return packageName
                }
            } catch (ignored: Throwable) {
            }
        }
        return null
    }

    /** 应用是否已安装；空包名按未安装处理。 */
    fun isInstalled(packageName: String?): Boolean {
        val name = packageName ?: return false
        if (name.isEmpty()) return false
        return try {
            packageManager.getApplicationInfo(name, 0)
            true
        } catch (ignored: Throwable) {
            false
        }
    }
}
