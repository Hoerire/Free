package io.github.hoerire.free.platform.coloros

import android.app.BroadcastOptions
import android.content.Context
import android.content.Intent
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.config.KnownPackages

/** Android Intent 与 [ToolLaunchPolicy] 之间的适配层，以及两条广播中继的发送端。 */
internal object ToolLaunchRelay {
    private const val TAG = ModuleLog.TAG

    fun facts(intent: Intent, kind: ToolLaunchPolicy.Kind): ToolLaunchPolicy.Facts {
        val component = intent.component
        return ToolLaunchPolicy.Facts(
            kind = kind,
            action = intent.action,
            targetPackage = intent.`package`,
            componentPackage = component?.packageName,
            componentClass = component?.className,
            hasTriggeredApp = !intent.getStringExtra(ToolLaunchPolicy.EXTRA_TRIGGERED_APP).isNullOrBlank(),
            hasPackageName = !intent.getStringExtra(ToolLaunchPolicy.EXTRA_PACKAGE_NAME).isNullOrBlank(),
            hasFromPackage = !intent.getStringExtra(ToolLaunchPolicy.EXTRA_FROM_PACKAGE).isNullOrBlank(),
            hasExtraFromPackage =
                !intent.getStringExtra(ToolLaunchPolicy.EXTRA_EXTRA_FROM_PACKAGE).isNullOrBlank(),
        )
    }

    fun applyPatch(intent: Intent, patch: Map<String, Any>) {
        patch.forEach { (key, value) ->
            when (value) {
                is Boolean -> intent.putExtra(key, value)
                is Int -> intent.putExtra(key, value)
                is String -> intent.putExtra(key, value)
            }
        }
    }

    /**
     * 侧边栏进程把工具原始 Intent 交给 system_server。
     *
     * 不指定包名：这是只给 system_server 里动态注册接收器收的自定义 action；
     * 写死 package="android" 在部分版本会被包过滤丢掉（与返回手势广播同一经验）。
     * setShareIdentityEnabled 让接收端校验发起方 UID。
     */
    fun relayFromSidebar(
        context: Context,
        kind: ToolLaunchPolicy.Kind,
        source: Intent,
        code: String,
    ): Boolean =
        try {
            val message =
                Intent(ToolLaunchPolicy.COLD_START_ACTION)
                    .putExtra(ToolLaunchPolicy.EXTRA_ROUTE, ToolLaunchPolicy.ROUTE_SERVER)
                    .putExtra(ToolLaunchPolicy.EXTRA_KIND, kind.wire)
                    .putExtra(ToolLaunchPolicy.EXTRA_INTENT, Intent(source))
            context.sendBroadcast(message, null, shareIdentityOptions())
            ModuleLog.debug(TAG) { "SIDEBAR_TOOL_LAUNCH_RELAYED_" + code }
            true
        } catch (t: Throwable) {
            ModuleLog.debug(TAG) {
                "SIDEBAR_TOOL_LAUNCH_RELAY_FAILED_" + code + "_" +
                    t.javaClass.simpleName + "_" + (t.message ?: "-")
            }
            false
        }

    /** system_server 主路径失败后，把同一个（已打补丁/带 token 的）Intent 交给 SystemUI 代发。 */
    fun fallbackToSystemUi(
        context: Context,
        kind: ToolLaunchPolicy.Kind,
        source: Intent,
        code: String,
        launchAppIfIntentFails: Boolean,
    ): Boolean =
        try {
            val message =
                Intent(ToolLaunchPolicy.COLD_START_ACTION)
                    .setPackage(KnownPackages.SYSTEM_UI)
                    .putExtra(ToolLaunchPolicy.EXTRA_ROUTE, ToolLaunchPolicy.ROUTE_SYSTEM_UI)
                    .putExtra(ToolLaunchPolicy.EXTRA_KIND, kind.wire)
                    .putExtra(ToolLaunchPolicy.EXTRA_LAUNCH_APP_FALLBACK, launchAppIfIntentFails)
                    .putExtra(ToolLaunchPolicy.EXTRA_INTENT, Intent(source))
            context.sendBroadcast(message, null, shareIdentityOptions())
            ModuleLog.debug(TAG) { "TOOL_LAUNCH_FALLBACK_SENT_" + code }
            true
        } catch (t: Throwable) {
            ModuleLog.debug(TAG) {
                "TOOL_LAUNCH_FALLBACK_FAILED_" + code + "_" +
                    t.javaClass.simpleName + "_" + (t.message ?: "-")
            }
            false
        }

    private fun shareIdentityOptions(): android.os.Bundle =
        BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle()
}
