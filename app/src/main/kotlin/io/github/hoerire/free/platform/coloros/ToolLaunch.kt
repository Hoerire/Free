package io.github.hoerire.free.platform.coloros

import android.app.BroadcastOptions
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import io.github.hoerire.free.bubble.TranslationRelay
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.log.ModuleLog
import java.util.UUID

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

/**
 * 侧边栏「工具区」所有启动请求的统一策略（纯逻辑，方便 JVM 单测）。
 *
 * 背景（ColorOS 17 / 侧边栏 17.11.2 / 系统 APK 反编译）：
 * - 工具 handle() 只有三类出口：`Context.startForegroundService/startService`、
 *   `AppPlatformUtils.m(Intent)`（Activity）以及直接调系统服务的截图/小窗入口；
 * - 侧边栏进程处于后台时，任何工具直接 startForegroundService 都会被 AOSP 后台启动限制拒绝；
 * - 模块面板/底角菜单在 system_server 里执行工具时，调用方变成 system_server/包上下文，
 *   还会被 ColorOS 的 `OplusAppStartupManager` 当成自启动拦截（自启白名单只认原生侧边栏）；
 * - 不同 OEM 服务还有各自的冷启动契约：`colordirectservice` 要求
 *   `skip_gesture_check=true` / `StartUpType` / 来源字段；屏幕翻译要求 AI_APP 权限且需先退出旧实例。
 *
 * 因此抓取层不按工具 alias 白名单维护，而是在统一的启动出口截下原始 Intent：
 * 1. 所有工具 Intent 统一由 [ToolLaunchDispatcher] 从 system_server 代发（翻译走 SystemUI 专用中继），
 *    发送前盖上随机的工具启动 token，并给 OEM 自启动管理放行（见 ToolStartupGateHook）；
 * 2. 已知目标契约按 action/package 补全，未知工具原样转发并仅补来源字段与 token；
 * 3. 目标缺失/自引用/中继自身等无法安全处理的 Intent 返回 false，调用方回退原厂路径；
 * 4. 启动失败时可先纠正目标应用的 RUN_ANY_IN_BACKGROUND，再回退到 SystemUI 进程代发。
 */
internal object ToolLaunchPolicy {
    const val SIDEBAR_PACKAGE = KnownPackages.SIDEBAR
    const val MODULE_PACKAGE = KnownPackages.MODULE
    const val SYSTEM_UID = 1000

    const val DIRECT_SERVICE_PACKAGE = "com.coloros.colordirectservice"
    const val DIRECT_SERVICE_CLASS = "com.coloros.colordirectservice.InvokeEntranceService"
    const val ACTION_SIDEBAR_SERVICE = "oplus.intent.action.DIRECT_SIDEBAR_SERVICE"
    const val ACTION_INVOKE_ENTRANCE = "com.coloros.directui.InvokeEntranceService"
    const val ACTION_GLOBAL_TRANSLATION = "oplus.intent.action.GLOBAL_TRANSLATION"

    /**
     * 工具区统一冷启动入口（唯一共享常量）。
     *
     * 侧边栏转发、正常启动失败后的兜底、以及 SystemUI 代发都使用同一个 action；
     * 通过 [EXTRA_ROUTE] 区分落到哪个接收端：
     * - [ROUTE_SERVER]：只由 system_server 的协调器接收；
     * - [ROUTE_SYSTEM_UI]：显式发给 SystemUI 进程（权限/包上下文受限时的统一冷启动兜底）。
     */
    const val COLD_START_ACTION = "io.github.hoerire.free.action.TOOL_COLD_START"

    const val EXTRA_ROUTE = "io.github.hoerire.free.extra.TOOL_LAUNCH_ROUTE"
    const val ROUTE_SERVER = "server"
    const val ROUTE_SYSTEM_UI = "systemui"
    const val EXTRA_KIND = "io.github.hoerire.free.extra.TOOL_LAUNCH_KIND"
    const val EXTRA_INTENT = "io.github.hoerire.free.extra.TOOL_LAUNCH_INTENT"
    const val EXTRA_TOKEN = "io.github.hoerire.free.extra.TOOL_LAUNCH_TOKEN"
    const val EXTRA_LAUNCH_APP_FALLBACK = "io.github.hoerire.free.extra.TOOL_LAUNCH_APP_FALLBACK"

    const val EXTRA_ENTRANCE_FUNCTION = "extra_entrance_function"
    const val EXTRA_TRIGGERED_APP = "triggered_app"
    const val EXTRA_PACKAGE_NAME = "package_name"
    const val EXTRA_FROM_PACKAGE = "from_package"
    const val EXTRA_EXTRA_FROM_PACKAGE = "extra_from_package"
    const val EXTRA_SKIP_GESTURE_CHECK = "skip_gesture_check"
    const val EXTRA_START_UP_TYPE = "StartUpType"

    const val TRIGGERED_APP = SIDEBAR_PACKAGE
    const val START_UP_TYPE_DIRECT = 0

    enum class Kind(val wire: String) {
        ACTIVITY("activity"),
        FOREGROUND_SERVICE("fg_service"),
        SERVICE("service"),
        ;

        companion object {
            fun parse(wire: String?): Kind? = entries.firstOrNull { it.wire == wire }
        }
    }

    enum class Route {
        SYSTEM_SERVER,
        SYSTEM_UI_TRANSLATION,
    }

    /** 从 Android Intent 提取出的纯数据，供策略判断与单测使用。 */
    data class Facts(
        val kind: Kind,
        val action: String? = null,
        val targetPackage: String? = null,
        val componentPackage: String? = null,
        val componentClass: String? = null,
        val hasTriggeredApp: Boolean = false,
        val hasPackageName: Boolean = false,
        val hasFromPackage: Boolean = false,
        val hasExtraFromPackage: Boolean = false,
    ) {
        val effectiveTarget: String?
            get() = targetPackage?.takeIf { it.isNotBlank() } ?: componentPackage?.takeIf { it.isNotBlank() }
    }

    fun isToolContextPackage(packageName: String?): Boolean = packageName == SIDEBAR_PACKAGE

    /** 判断一个 Intent 是否值得交给统一启动层；无法确认的结构返回 false，走原厂回退。 */
    fun shouldCapture(facts: Facts): Boolean {
        val target = facts.effectiveTarget
        if (target == SIDEBAR_PACKAGE || target == MODULE_PACKAGE) return false
        if (facts.action == COLD_START_ACTION) return false
        return target != null || !facts.action.isNullOrBlank()
    }

    fun route(facts: Facts): Route =
        if (facts.kind != Kind.ACTIVITY && facts.action == ACTION_GLOBAL_TRANSLATION) {
            Route.SYSTEM_UI_TRANSLATION
        } else {
            Route.SYSTEM_SERVER
        }

    fun isDirectServiceAction(action: String?): Boolean =
        action == ACTION_SIDEBAR_SERVICE || action == ACTION_INVOKE_ENTRANCE

    fun isDirectServiceTarget(facts: Facts): Boolean {
        if (facts.kind == Kind.ACTIVITY) return false
        if (!isDirectServiceAction(facts.action)) return false
        if (facts.componentClass != null && facts.componentClass != DIRECT_SERVICE_CLASS) return false
        return facts.effectiveTarget == DIRECT_SERVICE_PACKAGE
    }

    private fun hasDirectServiceSource(facts: Facts): Boolean =
        facts.hasTriggeredApp || facts.hasPackageName || facts.hasFromPackage

    private fun hasAnySource(facts: Facts): Boolean =
        hasDirectServiceSource(facts) || facts.hasExtraFromPackage

    /**
     * 统一补丁：所有工具 Intent 都补齐来源字段；已知服务契约再补各自的冷启动参数。
     *
     * 只返回需要写入的键值，不覆盖工具自身已经带上的来源/参数。
     */
    fun coldPatch(facts: Facts): Map<String, Any> {
        val patch = LinkedHashMap<String, Any>()
        if (isDirectServiceTarget(facts)) {
            patch[EXTRA_SKIP_GESTURE_CHECK] = true
            patch[EXTRA_START_UP_TYPE] = START_UP_TYPE_DIRECT
            if (!hasDirectServiceSource(facts)) {
                patch[EXTRA_TRIGGERED_APP] = TRIGGERED_APP
            }
        }
        if (!hasAnySource(facts)) {
            patch[EXTRA_FROM_PACKAGE] = SIDEBAR_PACKAGE
            patch[EXTRA_EXTRA_FROM_PACKAGE] = SIDEBAR_PACKAGE
        }
        return patch
    }

    fun requiresNewTask(kind: Kind): Boolean = kind == Kind.ACTIVITY

    /** 正常启动失败后生成的统一冷启动计划；正常启动成功返回 null，不额外干扰。 */
    data class ColdStartPlan(
        val action: String,
        val route: String,
        val launchAppIfIntentFails: Boolean,
    )

    fun coldStartPlan(normalStarted: Boolean, targetPackage: String?): ColdStartPlan? {
        if (normalStarted) return null
        val target = targetPackage?.takeIf { it.isNotBlank() }
        val safeTarget = target != null && target != SIDEBAR_PACKAGE && target != MODULE_PACKAGE
        return ColdStartPlan(
            action = COLD_START_ACTION,
            route = ROUTE_SYSTEM_UI,
            launchAppIfIntentFails = safeTarget,
        )
    }

    fun isTrustedToken(token: String?, current: String?): Boolean =
        !current.isNullOrBlank() && token == current

    /** 侧边栏 → system_server 中继的发送方校验（与既有 isSidebarSender 同口径）。 */
    fun isTrustedSidebarRelaySender(sendingUid: Int, sidebarUid: Int?, moduleUid: Int?): Boolean =
        sendingUid >= 0 &&
            (sendingUid == SYSTEM_UID || sendingUid == sidebarUid || sendingUid == moduleUid)

    /** system_server → SystemUI 回退中继的发送方校验：只接受系统进程或模块自身。 */
    fun isTrustedSystemUiRelaySender(sendingUid: Int, moduleUid: Int?): Boolean =
        sendingUid == SYSTEM_UID || (moduleUid != null && sendingUid == moduleUid)
}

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
