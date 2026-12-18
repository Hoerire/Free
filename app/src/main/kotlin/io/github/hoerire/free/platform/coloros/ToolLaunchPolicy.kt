package io.github.hoerire.free.platform.coloros
import io.github.hoerire.free.config.KnownPackages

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
 * 因此抓取层不再按工具 alias 白名单维护，而是在统一的启动出口截下原始 Intent：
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
