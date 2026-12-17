package io.github.hoerire.free.platform.coloros

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import io.github.hoerire.free.log.ModuleLog

/**
 * SystemUI 进程里的工具启动兜底中继（只在 system_server 主路径失败时被调用）。
 *
 * SystemUI 持有全部 OEM safe 权限（AI_APP / PROTECT / ASSISTANT 等），权限不足的目标服务
 * 由它代发；Intent 里保留 system_server 盖的工具启动 token，OplusAppStartupManager 放行。
 */
internal class ToolLaunchSystemUiRelay(private val context: Context) {
    private val appContext: Context = context.applicationContext ?: context
    private val mainHandler = Handler(Looper.getMainLooper())
    private val moduleUid: Int? =
        runCatching {
            appContext.packageManager
                .getApplicationInfo(
                    ToolLaunchPolicy.MODULE_PACKAGE,
                    PackageManager.ApplicationInfoFlags.of(0),
                )
                .uid
        }.getOrNull()

    fun start() {
        runCatching {
            appContext.registerReceiver(
                receiver,
                IntentFilter(ToolLaunchPolicy.COLD_START_ACTION),
                Context.RECEIVER_EXPORTED,
            )
        }.onSuccess {
            ModuleLog.debug(ModuleLog.TAG) { "SYSTEMUI_TOOL_LAUNCH_RELAY_REGISTERED" }
        }.onFailure {
            ModuleLog.warn("SYSTEMUI_TOOL_LAUNCH_RELAY_REGISTER_FAILED", it)
        }
    }

    private val receiver =
        object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                if (intent?.action != ToolLaunchPolicy.COLD_START_ACTION) return
                if (intent.getStringExtra(ToolLaunchPolicy.EXTRA_ROUTE) !=
                    ToolLaunchPolicy.ROUTE_SYSTEM_UI
                ) {
                    return
                }
                if (!ToolLaunchPolicy.isTrustedSystemUiRelaySender(sentFromUid, moduleUid)) {
                    ModuleLog.warn("SYSTEMUI_TOOL_LAUNCH_FOREIGN_SENDER_" + sentFromUid, null)
                    return
                }
                val kind =
                    ToolLaunchPolicy.Kind.parse(
                        intent.getStringExtra(ToolLaunchPolicy.EXTRA_KIND),
                    ) ?: return
                val nested =
                    intent.getParcelableExtra(
                        ToolLaunchPolicy.EXTRA_INTENT,
                        Intent::class.java,
                    ) ?: return
                val facts = ToolLaunchRelay.facts(nested, kind)
                if (!ToolLaunchPolicy.shouldCapture(facts)) return
                val launchAppFallback =
                    intent.getBooleanExtra(ToolLaunchPolicy.EXTRA_LAUNCH_APP_FALLBACK, false)
                val target = (receiverContext ?: appContext).applicationContext ?: appContext
                mainHandler.post {
                    val started = execute(target, kind, nested, facts)
                    if (!started && launchAppFallback) {
                        launchAppFallback(target, nested, facts)
                    }
                }
            }
        }

    private fun execute(
        context: Context,
        kind: ToolLaunchPolicy.Kind,
        intent: Intent,
        facts: ToolLaunchPolicy.Facts,
    ): Boolean {
        val code =
            (facts.effectiveTarget ?: "implicit") + "_" + (facts.action?.substringAfterLast('.') ?: "-")
        return runCatching {
            when (kind) {
                ToolLaunchPolicy.Kind.ACTIVITY -> {
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(intent)
                }
                ToolLaunchPolicy.Kind.FOREGROUND_SERVICE -> context.startForegroundService(intent)
                ToolLaunchPolicy.Kind.SERVICE -> context.startService(intent)
            }
            ModuleLog.debug(ModuleLog.TAG) { "SYSTEMUI_TOOL_LAUNCH_OK_" + code }
            true
        }.getOrElse {
            ModuleLog.warn("SYSTEMUI_TOOL_LAUNCH_FAILED_" + code, it)
            false
        }
    }

    /**
     * 统一冷启动常量的最后一层兜底：工具功能 Intent 起不来时，按目标应用的主入口启动。
     * 复用原 Intent 里的随机工具 token，保证厂商自启动管理同样放行。
     */
    private fun launchAppFallback(
        context: Context,
        source: Intent,
        facts: ToolLaunchPolicy.Facts,
    ) {
        val pkg =
            facts.effectiveTarget?.takeIf {
                it != ToolLaunchPolicy.SIDEBAR_PACKAGE &&
                    it != ToolLaunchPolicy.MODULE_PACKAGE &&
                    it != context.packageName
            } ?: return
        val launch =
            runCatching { context.packageManager.getLaunchIntentForPackage(pkg) }.getOrNull() ?: run {
                ModuleLog.warn("SYSTEMUI_TOOL_LAUNCH_APP_FALLBACK_NONE_" + pkg, null)
                return
            }
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        source.getStringExtra(ToolLaunchPolicy.EXTRA_TOKEN)?.let {
            launch.putExtra(ToolLaunchPolicy.EXTRA_TOKEN, it)
        }
        val started =
            runCatching { context.startActivity(launch) }
                .onSuccess {
                    ModuleLog.debug(ModuleLog.TAG) {
                        "SYSTEMUI_TOOL_LAUNCH_APP_FALLBACK_OK_" + pkg + "_" +
                            ToolLaunchPolicy.COLD_START_ACTION
                    }
                }
                .onFailure {
                    ModuleLog.warn("SYSTEMUI_TOOL_LAUNCH_APP_FALLBACK_FAILED_" + pkg, it)
                }
                .isSuccess
        if (!started) {
            ModuleLog.warn("SYSTEMUI_TOOL_LAUNCH_FAILED_FINAL_" + pkg, null)
        }
    }
}
