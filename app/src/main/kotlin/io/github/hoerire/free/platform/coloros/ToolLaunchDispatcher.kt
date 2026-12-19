package io.github.hoerire.free.platform.coloros

import android.app.BroadcastOptions
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import io.github.hoerire.free.bubble.TranslationRelay
import io.github.hoerire.free.log.ModuleLog
import java.util.UUID
import io.github.hoerire.free.config.KnownPackages

/**
 * 工具区统一启动器（system_server 进程）。
 *
 * 所有入口（原生更多面板、模块面板、自绘兜底、底角菜单，以及侧边栏进程转发来的请求）
 * 最终都汇到这里：先按 [ToolLaunchPolicy] 补丁、盖启动 token，再从 system_server 发起；
 * 失败时依次尝试纠正目标应用的 RUN_ANY_IN_BACKGROUND 与交给 SystemUI 代发。
 *
 * 调用方在收到 false 时继续走原厂逻辑（安全回退）。
 */
internal object ToolLaunchDispatcher {
    private const val TAG = ModuleLog.TAG
    private const val SYSTEM_UI_PACKAGE = KnownPackages.SYSTEM_UI

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var sidebarPackageContext: Context? = null

    @Volatile
    private var launchToken: String = ""

    private val dispatching = ThreadLocal.withInitial { false }

    fun start(context: Context) {
        appContext = context
        // 只借包名/归属启动 Activity，不加载侧边栏代码（避免二次类加载器复制静态单例）。
        sidebarPackageContext = runCatching {
            context.createPackageContext(ToolLaunchPolicy.SIDEBAR_PACKAGE, 0)
        }.getOrNull()
        launchToken = UUID.randomUUID().toString()
        ModuleLog.debug(TAG) {
            "TOOL_LAUNCH_DISPATCHER_READY_pkgCtx=" + (sidebarPackageContext != null)
        }
    }

    fun isReady(): Boolean = appContext != null

    fun currentToken(): String = launchToken

    fun isDispatching(): Boolean = dispatching.get() == true

    /** 供 system_server 里的平台小窗入口给 Intent 盖 token / 补来源用。 */
    fun stampIntent(kind: ToolLaunchPolicy.Kind, intent: Intent): Boolean {
        if (!isReady()) return false
        val facts = ToolLaunchRelay.facts(intent, kind)
        if (!ToolLaunchPolicy.shouldCapture(facts)) return false
        val patch = ToolLaunchPolicy.coldPatch(facts).toMutableMap()
        if (launchToken.isNotEmpty()) patch[ToolLaunchPolicy.EXTRA_TOKEN] = launchToken
        ToolLaunchRelay.applyPatch(intent, patch)
        return true
    }

    fun dispatch(kind: ToolLaunchPolicy.Kind, source: Intent): Boolean {
        val context = appContext ?: return false
        val facts = ToolLaunchRelay.facts(source, kind)
        if (!ToolLaunchPolicy.shouldCapture(facts)) {
            ModuleLog.debug(TAG) {
                "TOOL_LAUNCH_SKIP_" + kind.wire + "_" + label(facts)
            }
            return false
        }
        val code = label(facts)
        val patched = Intent(source)
        val patch = ToolLaunchPolicy.coldPatch(facts).toMutableMap()
        if (launchToken.isNotEmpty()) patch[ToolLaunchPolicy.EXTRA_TOKEN] = launchToken
        ToolLaunchRelay.applyPatch(patched, patch)
        if (ToolLaunchPolicy.requiresNewTask(kind)) {
            patched.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return when (ToolLaunchPolicy.route(facts)) {
            ToolLaunchPolicy.Route.SYSTEM_UI_TRANSLATION -> launchTranslation(context, code)
            ToolLaunchPolicy.Route.SYSTEM_SERVER ->
                launchSystemServer(context, kind, patched, facts, code)
        }
    }

    private fun launchSystemServer(
        context: Context,
        kind: ToolLaunchPolicy.Kind,
        intent: Intent,
        facts: ToolLaunchPolicy.Facts,
        code: String,
    ): Boolean =
        guarded {
            when (kind) {
                ToolLaunchPolicy.Kind.ACTIVITY -> launchActivity(context, intent, facts, code)
                ToolLaunchPolicy.Kind.FOREGROUND_SERVICE,
                ToolLaunchPolicy.Kind.SERVICE -> launchServiceWithFallback(context, kind, intent, facts, code)
            }
        }

    private fun launchTranslation(context: Context, code: String): Boolean =
        try {
            val intent =
                Intent(TranslationRelay.ACTION_REQUEST)
                    .setPackage(SYSTEM_UI_PACKAGE)
                    .putExtra(TranslationRelay.EXTRA_REQUESTER, TranslationRelay.REQUESTER_PACKAGE)
            // 公开发送方 UID：SystemUI 的 TranslationRelay 据此只接受 system_server 的翻译代启。
            val options = BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle()
            context.sendBroadcast(intent, null, options)
            ModuleLog.debug(TAG) { "TOOL_LAUNCH_TRANSLATION_RELAY_" + code }
            true
        } catch (t: Throwable) {
            ModuleLog.warn("TOOL_LAUNCH_TRANSLATION_RELAY_FAILED_" + t.javaClass.simpleName, t)
            false
        }

    private fun launchActivity(
        context: Context,
        intent: Intent,
        facts: ToolLaunchPolicy.Facts,
        code: String,
    ): Boolean {
        val primary = sidebarPackageContext ?: context
        if (tryStartActivity(primary, intent, code)) return true
        if (primary !== context && tryStartActivity(context, intent, code)) return true
        val plan = ToolLaunchPolicy.coldStartPlan(false, facts.effectiveTarget)
        if (plan != null &&
            ToolLaunchRelay.fallbackToSystemUi(
                context,
                ToolLaunchPolicy.Kind.ACTIVITY,
                intent,
                code,
                plan.launchAppIfIntentFails,
            )
        ) {
            ModuleLog.debug(TAG) { "TOOL_LAUNCH_COLD_START_" + plan.action + "_" + plan.route + "_" + code }
            return true
        }
        ModuleLog.warn("TOOL_LAUNCH_ACTIVITY_FAILED_" + code, null)
        return false
    }

    private fun tryStartActivity(context: Context, intent: Intent, code: String): Boolean =
        try {
            context.startActivity(intent)
            ModuleLog.debug(TAG) { "TOOL_LAUNCH_ACTIVITY_OK_" + code }
            true
        } catch (t: Throwable) {
            ModuleLog.debug(TAG) {
                "TOOL_LAUNCH_ACTIVITY_ERR_" + code + "_" + t.javaClass.simpleName + "_" + (t.message ?: "-")
            }
            false
        }

    private fun launchServiceWithFallback(
        context: Context,
        kind: ToolLaunchPolicy.Kind,
        intent: Intent,
        facts: ToolLaunchPolicy.Facts,
        code: String,
    ): Boolean {
        if (tryStartService(context, intent, kind, code)) return true
        val target = resolveTargetPackage(context, intent, facts, kind)
        if (target != null && ScreenIdentifyAppOps.ensureAllowed(context, target, "TOOL_LAUNCH")) {
            ModuleLog.debug(TAG) { "TOOL_LAUNCH_APPOPS_RETRY_" + code + "_" + target }
            if (tryStartService(context, intent, kind, code)) return true
        }
        val plan = ToolLaunchPolicy.coldStartPlan(false, facts.effectiveTarget ?: target)
        if (plan != null &&
            ToolLaunchRelay.fallbackToSystemUi(
                context,
                kind,
                intent,
                code,
                plan.launchAppIfIntentFails,
            )
        ) {
            ModuleLog.debug(TAG) { "TOOL_LAUNCH_COLD_START_" + plan.action + "_" + plan.route + "_" + code }
            return true
        }
        ModuleLog.warn("TOOL_LAUNCH_SERVICE_FAILED_" + code, null)
        return false
    }

    /**
     * 工具 handle() 本身异常/未产出 Intent 时的最终兜底：按目标应用启动入口走统一冷启动。
     * 仍复用同一个 [ToolLaunchPolicy.COLD_START_ACTION] 流程（含 token 与 SystemUI 回退）。
     */
    fun coldStartApp(packageName: String?, reason: String): Boolean {
        val context = appContext ?: return false
        val pkg = packageName?.takeIf { it.isNotBlank() } ?: return false
        if (pkg == ToolLaunchPolicy.SIDEBAR_PACKAGE || pkg == ToolLaunchPolicy.MODULE_PACKAGE) return false
        val launch =
            runCatching { context.packageManager.getLaunchIntentForPackage(pkg) }.getOrNull()
                ?: run {
                    ModuleLog.debug(TAG) { "TOOL_LAUNCH_COLD_START_APP_NONE_" + pkg + "_" + reason }
                    return false
                }
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ModuleLog.debug(TAG) {
            "TOOL_LAUNCH_COLD_START_APP_" + pkg + "_" + reason + "_" + ToolLaunchPolicy.COLD_START_ACTION
        }
        return dispatch(ToolLaunchPolicy.Kind.ACTIVITY, launch)
    }

    private fun tryStartService(
        context: Context,
        intent: Intent,
        kind: ToolLaunchPolicy.Kind,
        code: String,
    ): Boolean {
        return try {
            val started: ComponentName? =
                if (kind == ToolLaunchPolicy.Kind.FOREGROUND_SERVICE) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            if (started != null) {
                ModuleLog.debug(TAG) { "TOOL_LAUNCH_SERVICE_OK_" + kind.wire + "_" + code }
                true
            } else {
                ModuleLog.debug(TAG) { "TOOL_LAUNCH_SERVICE_NULL_" + kind.wire + "_" + code }
                false
            }
        } catch (t: Throwable) {
            ModuleLog.debug(TAG) {
                "TOOL_LAUNCH_SERVICE_ERR_" + kind.wire + "_" + code + "_" +
                    t.javaClass.simpleName + "_" + (t.message ?: "-")
            }
            false
        }
    }

    private fun resolveTargetPackage(
        context: Context,
        intent: Intent,
        facts: ToolLaunchPolicy.Facts,
        kind: ToolLaunchPolicy.Kind,
    ): String? {
        facts.effectiveTarget?.let { return it }
        return runCatching {
            val flags = PackageManager.ResolveInfoFlags.of(0)
            if (kind == ToolLaunchPolicy.Kind.ACTIVITY) {
                context.packageManager.resolveActivity(intent, flags)?.activityInfo?.packageName
            } else {
                context.packageManager.resolveService(intent, flags)?.serviceInfo?.packageName
            }
        }.getOrNull()
    }

    private fun label(facts: ToolLaunchPolicy.Facts): String {
        val target = facts.effectiveTarget ?: "implicit"
        val action = facts.action?.substringAfterLast('.') ?: "-"
        return target + "_" + action
    }

    private inline fun <T> guarded(block: () -> T): T {
        val previous = dispatching.get()
        dispatching.set(true)
        try {
            return block()
        } finally {
            dispatching.set(previous)
        }
    }
}
