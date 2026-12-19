package io.github.hoerire.free.logic

import io.github.hoerire.free.config.ModuleSettingsSnapshot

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
