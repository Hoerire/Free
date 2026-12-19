package io.github.hoerire.free.bubble

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Handler
import io.github.hoerire.free.logic.ImmediateSuggestionTriggerRules
import io.github.hoerire.free.logic.ImmediateSuggestionTypes

/**
 * 「应用安装」场景：应用新安装完成后，建议打开新装的应用。
 *
 * 触发条件在 logic/ImmediateSuggestionTriggerRules.installedAppSuggestionAllowed；本类只注册安装广播、
 * 延时后解析应用的启动入口并展示建议。
 *
 * @param host 即时建议控制器的宿主接口：读开关与前台应用、展示建议、记录日志。
 * @param handler 主线程 Handler：建议的弹出经它延时投递。
 * @param packageManager 与控制器共用同一个实例。
 * @param apps 新装应用的启动入口。
 */
internal class ImmediateSuggestionAppInstall(
    private val context: Context,
    private val host: ImmediateSuggestionController.Host,
    private val handler: Handler,
    private val packageManager: PackageManager,
    private val apps: ImmediateSuggestionAppLaunch,
) {
    val packageReceiver: BroadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(receiverContext: Context, intent: Intent) {
            if (Intent.ACTION_PACKAGE_ADDED != intent.action) return
            if (intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return
            val data = intent.data ?: return
            val packageName = data.schemeSpecificPart
            if (packageName != null && packageName.isNotEmpty()) {
                val installedPackage: String = packageName
                // 新装应用多在 1.5 秒内被切至前台，延时后再读前台应用会判为「已在前台」而不弹；
                // 因此记下收到广播时刻的前台应用。
                val foregroundAtReceive = host.getForegroundPackage()
                handler.postDelayed(
                    { suggestInstalledApp(installedPackage, foregroundAtReceive) },
                    INSTALLED_APP_SUGGESTION_DELAY_MS,
                )
            }
        }
    }

    /** 注册应用安装广播；注册失败只记录日志，不影响其它场景的注册。 */
    fun register() {
        try {
            val packageFilter = IntentFilter(Intent.ACTION_PACKAGE_ADDED)
            packageFilter.addDataScheme("package")
            context.registerReceiver(packageReceiver, packageFilter, Context.RECEIVER_EXPORTED)
        } catch (error: Throwable) {
            host.logSuggestion("package receiver registration failed", error)
        }
    }

    private fun suggestInstalledApp(packageName: String, foregroundAtReceive: String?) {
        val allowed =
            ImmediateSuggestionTriggerRules.installedAppSuggestionAllowed(
                isEnabled = { host.isSuggestionEnabled(ImmediateSuggestionTypes.APP_INSTALL) },
                packageName = packageName,
                foregroundAtReceive = foregroundAtReceive,
            )
        if (!allowed) return
        val launch = packageManager.getLaunchIntentForPackage(packageName) ?: return
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            val label = packageManager.getApplicationLabel(
                packageManager.getApplicationInfo(packageName, 0),
            )
            val icon = packageManager.getApplicationIcon(packageName)
            host.showSuggestion(
                ImmediateSuggestionController.Suggestion(
                    ImmediateSuggestionTypes.APP_INSTALL, packageName,
                    MaterialSuggestionIcon(MaterialSuggestionIcon.INSTALL), icon,
                    "打开新应用", "“" + label + "”已安装完成",
                    { apps.startActivity(launch) }, ImmediateSuggestionTypes.FIXED_TIMEOUT_SECONDS,
                ),
            )
        } catch (error: Throwable) {
            host.logSuggestion("installed app suggestion failed for " + packageName, error)
        }
    }

    private companion object {
        /** 收到安装广播到弹出建议的延时（毫秒）。 */
        const val INSTALLED_APP_SUGGESTION_DELAY_MS = 1_500L
    }
}
