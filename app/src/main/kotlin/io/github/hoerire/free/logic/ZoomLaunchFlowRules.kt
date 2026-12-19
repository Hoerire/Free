package io.github.hoerire.free.logic

import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.config.ZoomScenario

/**
 * 一次启动请求的事实快照。
 *
 * 注入侧在判定需要时从 Intent 与 ActivityStarter 读取；判定只读这些值，不接触 Intent、
 * 反射与宿主对象，因此可以在 JVM 单测中直接构造。
 */
internal data class ZoomLaunchRequest(
    /** ActivityStarter 上取不到 Intent 时为 false，此时其余字段保持默认值。 */
    val hasIntent: Boolean = true,
    /** Intent 的 action。 */
    val action: String? = null,
    /** 显式组件的包名。 */
    val componentPackage: String? = null,
    /** Intent 自带的包名。 */
    val intentPackage: String? = null,
    /** Intent 是否携带 URI 数据。 */
    val hasData: Boolean = false,
    /** request.resolveInfo 解析出的包名；系统尚未解析或读取失败为 null。 */
    val resolvedPackage: String? = null,
    /** request.callingPackage。 */
    val callingPackage: String? = null,
    /** 发起方 uid：取 ActivityStarter.mCallingUid，为 0 时取 request.callingUid。 */
    val callingUid: Int = 0,
    /** ActivityStarter.mRealCallingUid。 */
    val realCallingUid: Int = 0,
    /** request.realCallingUid；字段缺失为 -1。 */
    val requestRealUid: Int = -1,
    /** request.userId；字段缺失按主用户 0。跨用户 PendingIntent 启动可能仍是发送用户，分身实例以 [cachedUserId] 为准。 */
    val launchUser: Int = 0,
    /** Intent 携带的 ColorOS 多应用实例用户（`oplus.intent.extra.cached_userId`）；未携带或无效为 0。 */
    val cachedUserId: Int = 0,
    /** request.originatingPendingIntent 是否存在。 */
    val hasPendingIntent: Boolean = false,
    /** request.resultTo 是否存在。 */
    val hasResultTo: Boolean = false,
    /** 模块侧已标记这次启动保持全屏（更多面板里的快捷方式、分身气泡通知、来电通知）。 */
    val markedFullscreen: Boolean = false,
    /** 目标是通话界面（voip / incall 类 Activity）。 */
    val callActivity: Boolean = false,
    /** Intent 携带控制中心的启动标记 start_from_systemui_qs。 */
    val controlCenterMarked: Boolean = false,
    /** Intent 上模块「已注入」标记的取值；未标记为 0。 */
    val appliedMark: Int = 0,
)

/**
 * 通知点击所属的小窗打开场景。
 *
 * 系统界面在通知入队时已知本次点击属于通知中心还是通知横幅，并经系统设置发布一次性标记；
 * 取不到标记（系统界面侧的挂钩未安装或标记已过期）时为 [Unknown]。
 */
internal enum class ZoomLaunchNoticeScene { HeadsUp, Notice, Unknown }

/**
 * 通知点击在系统界面的启动组装入口要执行的步骤。
 *
 * 三项彼此独立：通知横幅场景下通知中心未展开，不执行收起；分身应用的通知不写入小窗启动参数。
 * 取值规则见 [ZoomLaunchRules.noticeSteps]。
 */
internal data class ZoomLaunchNoticeSteps(
    /** 条目正以通知横幅显示：启动前移除通知横幅，否则灵动小窗打开后横幅仍留在屏幕上。 */
    val removeHeadsUp: Boolean,
    /** 向启动参数写入小窗启动参数；仅主用户的通知为 true。 */
    val writeZoomParams: Boolean,
    /** 条目在通知中心内：启动前收起通知中心。 */
    val collapseShade: Boolean,
)

/**
 * 补小窗参数时命中的场景标识。
 *
 * [id] 是日志码 ZOOM_INJECTED_ 与 ZOOM_NATIVE_CHANNEL_ 的后缀，取值不可更改。
 */
internal enum class ZoomLaunchReason(val id: String) {
    /** 通知中心或通知横幅点击。 */
    Notification("notification"),

    /** 应用跳转。 */
    InterApp("inter_app"),

    /** 控制中心的磁贴与快捷入口。 */
    ControlCenter("control_center"),

    /** 控制中心内点击应用图标：宿主转由桌面代理启动。 */
    ControlCenterLauncher("control_center_launcher"),
}

/**
 * 判定分支对应的日志。
 *
 * 判定层不直接输出日志，只给出级别与消息：消息在诊断模式开启时才拼接，
 * 关闭时不产生字符串拼接开销。
 */
internal class ZoomLaunchLog private constructor(
    /** true 为状态日志（同一日志码在进程内只输出一次），false 为诊断日志。 */
    val info: Boolean,
    val message: () -> String,
) {
    companion object {
        fun debug(message: () -> String): ZoomLaunchLog = ZoomLaunchLog(info = false, message = message)

        fun info(message: () -> String): ZoomLaunchLog = ZoomLaunchLog(info = true, message = message)
    }
}

/**
 * 判定所需的宿主侧事实来源。
 *
 * 成员一律按需求值。刷新锁屏状态、消费通知场景标记、消费跨应用跳转记录都带有一次性副作用，
 * 只能在判定走到对应分支时查询：提前读取会让被前面门禁拦下的启动也消耗这些状态。
 *
 * 环境状态不可用时，各布尔查询按「未命中」处理；只有 [isDeviceUnlocked] 按「未解锁」处理，
 * 原因是锁屏状态下不改写任何启动，取不到环境状态同样不能改写。
 */
internal interface ZoomLaunchHost {
    /** 当前配置快照；每次读取都取最新值。 */
    val settings: ModuleSettingsSnapshot

    /** 当前用户 id；取不到按 0。 */
    fun currentUserId(): Int

    /** 系统界面的 uid；取不到为 0，此时任何启动都不算来自系统界面。 */
    fun systemUiUid(): Int

    /** 设备是否亮屏且已解锁；查询会先刷新一次锁屏状态。 */
    fun isDeviceUnlocked(): Boolean

    /** 当前前台应用是否在排除列表内。 */
    fun isForegroundExcluded(): Boolean

    /** 当前前台应用是否在禁用浮窗内。 */
    fun isForegroundZoomExcluded(): Boolean

    /** 指定包是否在禁用浮窗内。 */
    fun isZoomExcluded(packageName: String?): Boolean

    /** 指定包是否在排除列表内。 */
    fun isExcluded(packageName: String?): Boolean

    /** 用户上一个所在的应用包名。 */
    fun previousForeground(): String?

    /** 是否为非系统应用；无法判定时按系统应用处理。 */
    fun isThirdPartyApplication(packageName: String): Boolean

    /** 隐式意图在指定用户下解析出的目标包名；解析失败返回 null。 */
    fun resolveImplicitTarget(userId: Int): String?

    /** 桌面的 uid 集合。 */
    fun launcherUids(): Set<Int>

    /** 经系统分发服务转交的启动的真实发起者；不属于该情形时返回 null。 */
    fun pendingDispatchOwner(): String?

    /** 系统是否记录了该包「来自控制中心」启动。 */
    fun isFromControlCenter(packageName: String): Boolean

    /** 本次通知点击所属的小窗打开场景；查询会消费系统界面发布的标记。 */
    fun notificationScene(): ZoomLaunchNoticeScene

    /** 本次启动的 ActivityOptions 是否已带小窗参数。 */
    fun launchOptionsAlreadyZoom(): Boolean

    /** 本次启动是否为上一次跨应用跳转的原路返回；查询会消费跳转记录。 */
    fun consumeInterAppReturn(callingPackage: String?, target: String): Boolean
}

/**
 * 「轻量打开」的纯判定：场景识别、名单与门禁、目标包名解析。
 *
 * 只依赖 [ZoomLaunchRequest] 与配置快照；需要宿主状态的事实（第三方应用判定、
 * 上一个前台应用）经 [ZoomLaunchHost] 在调用点按需查询。
 */
internal object ZoomLaunchRules {
    /** Intent 动作：桌面图标点击。 */
    const val ACTION_MAIN = "android.intent.action.MAIN"

    /** Intent 动作：打开链接。 */
    const val ACTION_VIEW = "android.intent.action.VIEW"

    /** 系统全局搜索：桌面下滑呼出的搜索页，始终全屏。 */
    const val ACTION_GLOBAL_SEARCH = "android.search.action.GLOBAL_SEARCH"

    /** system_server 代发启动时的发起包名。 */
    const val SYSTEM_SERVER_PACKAGE = "android"

    /** 桌面进程：其发起的启动属于图标点击，不计入应用跳转。 */
    const val LAUNCHER_PACKAGE = KnownPackages.LAUNCHER

    /** 桌面可能使用的包名；ColorOS 17 上桌面还可能是 ohome，图标点击的判定两套包名都要认。 */
    val LAUNCHER_PACKAGES: Set<String> = KnownPackages.LAUNCHERS_OHOME

    /** 分享流程相关动作：不参与小窗改写（含文件分享与选择器）。 */
    val SHARE_FLOW_ACTIONS: Set<String> =
        setOf(
            "android.intent.action.SEND",
            "android.intent.action.SEND_MULTIPLE",
            "android.intent.action.SENDTO",
            "android.intent.action.CHOOSER",
        )

    /** 文件选择与文档选取类动作：始终全屏。 */
    val PICKER_ACTIONS: Set<String> =
        setOf(
            "android.intent.action.GET_CONTENT",
            "android.intent.action.OPEN_DOCUMENT",
            "android.intent.action.OPEN_DOCUMENT_TREE",
            "android.intent.action.CREATE_DOCUMENT",
            "android.intent.action.PICK",
        )

    /** 代表其它应用转交启动的系统服务。 */
    val PENDING_DISPATCH_PACKAGES: Set<String> = setOf("android.ext.services")

    /**
     * 守卫类进程：应用锁（安全中心）代发的启动不参与改写。
     *
     * ColorOS 的应用锁在 ActivityStarter 之前拦掉用户那次启动，解锁成功后由安全中心
     * 用被拦截的原意图（MAIN + resultTo）重新拉起目标；若按「携带 resultTo 的应用跳转」
     * 处理，解锁完成的应用会变成小窗。安全中心只在守卫流程里代发应用启动，
     * 因此按发起方整包排除。新旧两代包名一并登记，覆盖 ColorOS 16 及更早系统。
     */
    val GUARD_CALLERS: Set<String> = setOf("com.oplus.safecenter", "com.coloros.safecenter")

    /** 中转页二次启动的时间窗（毫秒）：超过后不再视为同一次点击的后续启动。 */
    const val TRAMPOLINE_WINDOW_MS = 3000L

    /** 气泡通知点击到系统真正开始启动之间的最大间隔（毫秒）。 */
    const val BUBBLE_OPEN_WINDOW_MS = 2_500L

    /** 磁贴长按场景允许小窗化系统设置页，仅排除系统界面自身。 */
    val SKIP_TARGETS_FOR_TILES: Set<String> =
        setOf(
            KnownPackages.SYSTEM_UI,
            "android",
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
        )

    /** 不参与启动改写的目标包。 */
    val SKIP_TARGETS: Set<String> =
        setOf(
            KnownPackages.SYSTEM_UI,
            "com.android.settings",
            "com.coloros.settings",
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "android",
        )

    /** 主用户的 id；小窗启动参数只对主用户成立。 */
    private const val PRIMARY_USER_ID = 0

    /** 启动是否发往分身用户：目标用户既不是主用户，也不是当前用户。 */
    fun isForOtherUser(launchUser: Int, currentUserId: Int): Boolean =
        launchUser != PRIMARY_USER_ID && launchUser != currentUserId

    /**
     * 改走系统 zoom 入口代发时使用的用户。
     *
     * 发往分身用户的启动沿用启动请求里的用户：代发时取当前用户会打开主用户里的同包名应用，
     * 分身因此落到主应用上。其余启动取当前用户。
     */
    fun zoomLaunchUser(launchUser: Int, currentUserId: Int): Int =
        if (isForOtherUser(launchUser, currentUserId)) launchUser else currentUserId

    /**
     * 一次启动实际落在哪个用户：分身/主应用必须按目标实例区分。
     *
     * Intent 上的 ColorOS 多应用实例标记（[ZoomLaunchRequest.cachedUserId]）优先于启动请求的用户：
     * 系统界面经 PendingIntent 发起的跨用户启动里，request.userId 可能仍是发送用户，
     * 只有这个标记指明分身实例。标记缺失或不是有效用户时再按请求用户/当前用户取。
     */
    fun zoomLaunchUser(request: ZoomLaunchRequest, currentUserId: Int): Int {
        val pinned = request.cachedUserId
        if (SidebarToolUserIds.isCloneUserId(pinned)) return pinned
        return zoomLaunchUser(request.launchUser, currentUserId)
    }

    /** 本次启动是否发往当前用户之外（分身或其他用户）。 */
    fun isForOtherUser(request: ZoomLaunchRequest, currentUserId: Int): Boolean =
        zoomLaunchUser(request, currentUserId) != currentUserId

    /**
     * 改走系统 zoom 入口代发前是否必须解析显式组件。
     *
     * 分身/跨用户启动带隐式 Intent 时，ColorOS 多应用服务会把启动改写回主用户；
     * 目标不是当前用户且 Intent 没有显式组件时，执行层必须先按目标用户解析出组件再代发。
     * 主用户沿用系统解析，不额外改写 Intent。
     */
    fun needsExplicitComponent(hasComponent: Boolean, targetUser: Int, currentUserId: Int): Boolean =
        targetUser != currentUserId && !hasComponent

    /**
     * 补参数路径使用的目标包名：显式组件优先，其次 Intent 自带的包名，最后按目标用户解析隐式意图。
     *
     * [resolveImplicit] 只在需要解析隐式目标时求值，避免已有目标时多查一次包管理。
     */
    fun launchTarget(request: ZoomLaunchRequest, resolveImplicit: () -> String?): String? =
        request.componentPackage ?: request.intentPackage ?: resolveImplicit()

    /** 发起方是否为系统界面：三个 uid 任一命中即算；系统界面 uid 未知（0）时一律不算。 */
    fun isFromSystemUi(request: ZoomLaunchRequest, systemUiUid: Int): Boolean =
        systemUiUid > 0 &&
            (request.callingUid == systemUiUid || request.realCallingUid == systemUiUid ||
                request.requestRealUid == systemUiUid)

    /**
     * 是否为控制中心发起的启动（磁贴、快捷入口）。
     *
     * 系统给这类启动带 start_from_systemui_qs；个别入口只带 quicksettings / QS_TILE 形态的
     * action（系统字段原文），因此两者都认。
     */
    fun isControlCenterLaunch(request: ZoomLaunchRequest): Boolean {
        if (request.controlCenterMarked) return true
        val action = request.action.orEmpty()
        return action.contains("quicksettings", ignoreCase = true) ||
            action.contains("QS_TILE", ignoreCase = true)
    }

    /** 抢占路径的目标包名：显式组件优先，其次系统的解析结果，最后才是 Intent 自带的包名。 */
    fun preemptTarget(request: ZoomLaunchRequest): String? =
        request.componentPackage ?: request.resolvedPackage ?: request.intentPackage

    /**
     * 桌面图标点击：桌面以 startActivityForResult + MAIN 打开应用。
     *
     * 这一类不参与启动改写；逐条记录「跳过原因」只会掩盖真正的异常，因此对它不记录日志。
     * 只看包名不够：图标点开的是中转页（如手机管家的 lite 版）时，第二跳的发起方已不是桌面，
     * 但真实发起方仍是桌面，uid 命中同样算图标点击，否则同一个图标点开会变成小窗。
     */
    fun isLauncherIconLaunch(request: ZoomLaunchRequest, launcherUids: Set<Int>): Boolean {
        if (!request.hasResultTo) return false
        if (request.callingPackage in LAUNCHER_PACKAGES && request.action == ACTION_MAIN) return true
        return request.realCallingUid in launcherUids || request.requestRealUid in launcherUids
    }

    /**
     * 链接跳转：第三方应用以 VIEW + URI 打开另一个第三方应用（浏览器点 App Link、应用内点深链）。
     *
     * 这类启动必须由模块接管：官方的跨任务小窗要求「源任务本身是小窗」且「源包在
     * acrossTaskJump 白名单（sys_wms_split_app.xml，默认 80 个包）」，全屏源与普通应用两条都不满足，
     * 交给官方等于无人接手，目标会新起一个全屏任务（日志显示目标新起全屏任务、全程没有
     * AcrossTaskJump 判定）。
     *
     * 判据保持最窄：VIEW + 带 URI + 双方第三方 + 不同包 + 目标不是用户刚离开的应用。
     * 回传方向（目标应用反拉起发起方）在更早的跨应用跳转记录处已被排除；
     * 桌面图标、文件选择、分享中转、无 action 的 SDK 回传各有更早的拦截点，不受本判据影响。
     */
    fun isLinkJump(
        request: ZoomLaunchRequest,
        settings: ModuleSettingsSnapshot,
        host: ZoomLaunchHost,
        target: String,
    ): Boolean {
        if (!settings.zoomLaunchInterAppEffective) return false
        if (request.action != ACTION_VIEW) return false
        if (!request.hasData) return false
        val callingPackage = request.callingPackage
        if (callingPackage == null || callingPackage == target) return false
        if (callingPackage in LAUNCHER_PACKAGES) return false
        if (target in SKIP_TARGETS) return false
        if (!host.isThirdPartyApplication(callingPackage) || !host.isThirdPartyApplication(target)) return false
        if (target == host.previousForeground()) return false
        return true
    }

    /**
     * 应用跳转：发起方与目标均为第三方应用且不同包，且不是桌面图标点击（MAIN）。
     *
     * 登录、分享、深链等场景的递交方式各不相同：有的携带 resultTo，有的经 PendingIntent，
     * 有的两者皆无，仅凭这些标志无法覆盖全部入口。本判据以「双方都是用户安装的应用」为准，
     * 覆盖其余分支未命中的情形；系统组件与桌面图标点击在到达本判据之前已被排除。
     */
    fun isInterAppLaunch(request: ZoomLaunchRequest, host: ZoomLaunchHost, target: String): Boolean {
        val callingPackage = request.callingPackage ?: return false
        return callingPackage != target &&
            callingPackage != LAUNCHER_PACKAGE &&
            request.action != ACTION_MAIN &&
            host.isThirdPartyApplication(callingPackage) &&
            host.isThirdPartyApplication(target)
    }

    /**
     * 通知点击在系统界面的启动组装入口要执行的步骤；只有写入小窗启动参数按通知所属用户区分。
     *
     * 移除通知横幅与收起通知中心对主应用与分身应用相同，两类通知走同一段处理。分身应用的灵动小窗
     * 由 system_server 侧的抢占路径按分身用户经系统小窗入口代发（见 `ZoomLaunchPreemptPolicy`），
     * 那里只收起通知中心；启动组装入口若不同样移除通知横幅，灵动小窗打开后横幅仍留在屏幕上。
     *
     * 小窗启动参数只对主用户成立，写进分身启动会让窗口建不出来，分身应用的通知因此不写入参数。
     *
     * [headsUp] 为 true 表示条目正以通知横幅显示，此时通知中心未展开，不执行收起。
     * [notificationUser] 为通知所属用户。
     */
    fun noticeSteps(headsUp: Boolean, notificationUser: Int): ZoomLaunchNoticeSteps =
        ZoomLaunchNoticeSteps(
            removeHeadsUp = headsUp,
            writeZoomParams = notificationUser == PRIMARY_USER_ID,
            collapseShade = !headsUp,
        )

    /**
     * 通知中心、通知横幅的启动是否改为小窗。
     *
     * 两个场景是独立开关，各有独立的场景排除列表，必须分别按自身的开关与排除列表判定：
     * 合并判定会让「只开通知横幅」完全不生效，把一个应用加入其中一张排除列表也会连坐另一条路径。
     *
     * 取不到场景时退回「任一开关开启且未被其自身排除列表命中即接管」，两条路径互不连坐。
     */
    fun notificationAllowed(
        settings: ModuleSettingsSnapshot,
        target: String,
        scene: ZoomLaunchNoticeScene,
    ): Boolean =
        when (scene) {
            // 系统界面明确告知是通知横幅：只认通知横幅开关与其排除列表。
            ZoomLaunchNoticeScene.HeadsUp ->
                settings.zoomLaunchHeadsUpEffective &&
                    !settings.isZoomSceneExcluded(ZoomScenario.HeadsUp, target)

            // 明确是通知中心：只认通知中心开关与其排除列表。
            ZoomLaunchNoticeScene.Notice ->
                settings.zoomLaunchNoticeEffective &&
                    !settings.isZoomSceneExcluded(ZoomScenario.Notice, target)

            ZoomLaunchNoticeScene.Unknown -> {
                val notice = settings.zoomLaunchNoticeEffective
                val headsUp = settings.zoomLaunchHeadsUpEffective
                (notice && !settings.isZoomSceneExcluded(ZoomScenario.Notice, target)) ||
                    (headsUp && !settings.isZoomSceneExcluded(ZoomScenario.HeadsUp, target))
            }
        }

    /**
     * 通知中心、通知横幅的启动是否改为小窗，场景取自系统界面发布的标记。
     *
     * 场景标记在进入本判定时即消费，先于开关判定，与开关状态无关。
     */
    fun notificationAllowed(
        settings: ModuleSettingsSnapshot,
        target: String,
        host: ZoomLaunchHost,
    ): Boolean = notificationAllowed(settings, target, host.notificationScene())

    /**
     * 气泡通知点开的时间戳是否仍然有效。
     *
     * 时间戳不为正表示没有待处理的点开；时间倒退（差值为负）或超出时间窗同样视为过期，
     * 避免一次点开被之后的无关启动消费。
     */
    fun isBubbleOpenPending(openAt: Long, elapsedRealtime: Long): Boolean {
        if (openAt <= 0L) return false
        val elapsed = elapsedRealtime - openAt
        return elapsed >= 0L && elapsed <= BUBBLE_OPEN_WINDOW_MS
    }
}
