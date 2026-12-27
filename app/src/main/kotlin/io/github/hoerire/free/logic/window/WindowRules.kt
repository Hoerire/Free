package io.github.hoerire.free.logic.window

import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.logic.radial.FreeformZoomState
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.abs
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import io.github.hoerire.free.gesture.ScreenRect
import io.github.hoerire.free.config.OutsideTapCloseMode
import kotlin.math.ceil
import kotlin.math.floor
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.config.ZoomScenario
import io.github.hoerire.free.logic.sidebar.SidebarToolUserIds

/**
 * 自动贴边的收窗路径：收窗前按任务形态选路径，回退到两步转换时按轮询节奏决定下一步。
 *
 * 主路径由系统直接建立贴边浮标，只有直建失败才回退「全屏 → 小窗 → 贴边浮标」。
 * 两条路径的先后与宿主调用顺序由注入侧保证（见 docs/ARCHITECTURE.md「回桌面时收成贴边浮标」），
 * 这里不涉及宿主调用，只给出两处判定。
 */
internal object AutoDockActionFallback {

    /** 收窗路径。 */
    enum class Route {
        /** 任务已是迷你窗或贴边浮标：无需再收。 */
        AlreadyDocked,

        /** 任务属于浮动场景但不是迷你窗或贴边浮标：不接管。 */
        SkipFloatingTask,

        /** 全屏任务：直建贴边浮标，失败后回退两步转换。 */
        DockFullscreen,
    }

    /**
     * 收窗前按任务形态选路径。
     *
     * 迷你窗与贴边浮标是用户自己收出的形态，不再接管，因此先于浮动场景判定；
     * 浮动场景按需求值，任务已是迷你窗或贴边浮标时不读取。
     *
     * @param zoomState 任务此刻的 zoom 状态，取值见 [FreeformZoomState]。
     * @param inFlexibleScenario 读宿主判定该任务是否属于浮动场景。
     */
    fun route(zoomState: Int, inFlexibleScenario: () -> Boolean): Route {
        if (zoomState == FreeformZoomState.MINI || zoomState == FreeformZoomState.READY) {
            return Route.AlreadyDocked
        }
        if (inFlexibleScenario()) return Route.SkipFloatingTask
        return Route.DockFullscreen
    }

    /**
     * 「全屏 → 小窗」的宿主入口；[logLabel] 是日志码 `AUTO_DOCK_CONVERT_*` 中标识入口的字段。
     */
    enum class Entry(val logLabel: String) {
        /** 就地切换：目标此刻仍是聚焦的全屏任务时，用系统自己的切换入口。 */
        SwitchFocused("switch"),

        /** 按任务转换：不要求焦点，目标已经回到后台时使用。 */
        ByTask("task"),
    }

    /** 两步转换每次轮询的结论。 */
    sealed class Step {
        /** 任务已是普通小窗、迷你窗或贴边浮标：转换完成，接着收成贴边浮标。 */
        object Zoomed : Step()

        /** 等待时长或调用次数用尽：放弃转换。 */
        object Timeout : Step()

        /** 发起一次「全屏 → 小窗」转换，随后继续轮询。 */
        class Invoke(val entry: Entry) : Step()

        /** 还没到下一次调用的时刻：本次只继续轮询。 */
        object Wait : Step()
    }

    /** 两步转换的轮询间隔（毫秒）。 */
    const val STEP_MS = 40L

    /** 两步转换的最长等待时长（毫秒），超过即放弃。 */
    const val MAX_WAIT_MS = 1800L

    /** 两步转换最多的调用次数，达到即放弃。 */
    const val MAX_INVOKES = 4

    /** 第 n 次转换调用最早在开始转换后多少毫秒发起：切换转场期间调用会被拒绝，要留出重试余量。 */
    val INVOKE_AT = longArrayOf(0L, 300L, 700L, 1100L)

    /**
     * 两步转换的下一步。
     *
     * 每轮先看任务的 zoom 状态：已是普通小窗、迷你窗或贴边浮标即转换完成。
     * 等待时长或调用次数用尽即放弃；回桌面转场本身会设置动画标志，不能据此放弃转换，
     * 因此放弃的条件只有这两项。
     *
     * 调用时刻由 [INVOKE_AT] 决定：切换转场期间系统会拒绝或丢弃这次转换，只调用一次会遗漏。
     * 偶数次调用优先用就地切换（要求目标仍聚焦且可见），奇数次调用用按任务转换。
     *
     * @param zoomState 任务此刻的 zoom 状态，取值见 [FreeformZoomState]。
     * @param waitedMs 自开始转换起已等待的毫秒数。
     * @param invokedCount 已发起的转换调用次数。
     * @param focusedAndVisible 读目标此刻是否聚焦且可见；只在发起调用时读取。
     */
    fun nextStep(
        zoomState: Int,
        waitedMs: Long,
        invokedCount: Int,
        focusedAndVisible: () -> Boolean,
    ): Step {
        if (zoomState == FreeformZoomState.ORDINARY ||
            zoomState == FreeformZoomState.MINI ||
            zoomState == FreeformZoomState.READY
        ) {
            return Step.Zoomed
        }
        if (waitedMs >= MAX_WAIT_MS || invokedCount >= MAX_INVOKES) return Step.Timeout
        if (invokedCount < INVOKE_AT.size && waitedMs >= INVOKE_AT[invokedCount]) {
            val focused = focusedAndVisible()
            val entry = if (focused && invokedCount % 2 == 0) Entry.SwitchFocused else Entry.ByTask
            return Step.Invoke(entry)
        }
        return Step.Wait
    }
}

/**
 * 自动贴边的收窗条件：在名单应用的任务里选定收窗目标，并排除「目标并没有真正回到后台」的情形。
 *
 * 是否回到后台由 [AutoDockPolicy] 在前台切换时判定；这里判定的是切换转场结束后任务表里的状态。
 * 只做判定：宿主状态一律经 lambda 传入并按判定顺序求值，排在前面的判据足以定论时，其后的读取不会发生。
 */
internal object AutoDockActionGate {

    /** 收窗目标的选定结果。 */
    class TargetSelection<out T>(
        /** 选定的收窗目标；该包的任务都在浮动场景里时为 null。 */
        val task: T?,
        /** 前台记录里的任务号在任务表里找不到，已退回按包名选定。 */
        val recordedTaskIdMissed: Boolean,
    )

    /**
     * 选定收窗目标：任务号精确命中优先，否则取该包里第一个不在浮动场景的任务。
     *
     * 主应用与分身包名相同，只按包名会选到另一个实例，因此有任务号时先按任务号精确匹配。
     * 任务可能被合并或重建，记录的任务号随之失效，此时退回按包名选定，并记下失效供日志码使用。
     *
     * @param recordedTaskId 前台记录里的任务号；不大于 0 时只按包名选定。
     * @param samePackageTasks 任务表里属于名单应用的任务。
     * @param taskIdOf 读任务的编号；只在有记录任务号时按列表顺序读取，命中即停。
     * @param inFlexibleScenario 读任务是否属于浮动场景；只在记录任务号没有命中时按列表顺序读取，
     * 遇到不在浮动场景的任务即停。
     */
    fun <T> selectTarget(
        recordedTaskId: Int,
        samePackageTasks: List<T>,
        taskIdOf: (T) -> Int,
        inFlexibleScenario: (T) -> Boolean,
    ): TargetSelection<T> {
        val exact =
            if (recordedTaskId > 0) {
                samePackageTasks.firstOrNull { taskIdOf(it) == recordedTaskId }
            } else {
                null
            }
        if (exact != null) return TargetSelection(exact, recordedTaskIdMissed = false)
        return TargetSelection(
            task = samePackageTasks.firstOrNull { !inFlexibleScenario(it) },
            recordedTaskIdMissed = recordedTaskId > 0,
        )
    }

    /**
     * 盖在目标上面的局部窗口前台：有则返回该前台任务，没有返回 null。
     *
     * 新前台只是普通小窗、迷你窗、分屏或画中画时，目标仍可见、没有回到后台；
     * 此时收成贴边浮标会抽走用户正在看的那块窗口。
     * 判据不能改看目标自己的可见性：贴边挂机保活会把目标的可见性留住，全屏切走时也会读到「仍可见」。
     * 焦点与目标按任务号区分：分身与主应用包名相同，包名分不出「焦点就是目标自己」与「同一包的另一份」。
     *
     * 读取按需求值：没有焦点任务时不读任务号；焦点就是目标时不读形态；焦点属于浮动场景时不读 windowing mode。
     *
     * @param focusedTask 读焦点显示上的焦点任务。
     * @param targetTaskId 读收窗目标的任务号。
     * @param isPartialWindow 读任务是否只占一部分屏幕。
     */
    fun <T> partialForegroundCovering(
        focusedTask: () -> T?,
        targetTaskId: () -> Int,
        taskIdOf: (T) -> Int,
        inFlexibleScenario: (T) -> Boolean,
        isPartialWindow: (T) -> Boolean,
    ): T? {
        val focused = focusedTask() ?: return null
        if (taskIdOf(focused) == targetTaskId()) return null
        return if (inFlexibleScenario(focused) || isPartialWindow(focused)) focused else null
    }

    /**
     * 只占一部分屏幕的 windowing mode：画中画 2、分屏 3/4、自由窗 5、多窗口 6。
     * 全屏是 1、未指定是 0，都不算局部窗口。
     */
    val PARTIAL_WINDOWING_MODES = setOf(2, 3, 4, 5, 6)

    /**
     * 任务的 windowing mode 是否只占一部分屏幕（画中画 / 分屏 / 自由窗 / 多窗口）。
     *
     * 取不到 windowing mode 时按全屏处理：保持原有收窗路径，不因反射缺失而失效。
     */
    fun isPartialWindowingMode(windowingMode: Int?): Boolean =
        windowingMode != null && windowingMode in PARTIAL_WINDOWING_MODES
}

/**
 * 同一任务的接管窗口：窗口内同一任务只接管一次，连续切换不会把同一任务收两遍。
 *
 * 不加锁，由调用方保证同一线程访问；时刻由调用方传入，本类不读时钟。
 */
internal class AutoDockTakeoverWindow(private val windowMs: Long = WINDOW_MS) {
    private var pendingTaskId = -1
    private var pendingAt = 0L

    /** 该任务是否在接管窗口内。任务号小于 0 时不在窗口内；时钟只在任务号命中时读取。 */
    fun isPending(taskId: Int, nowMs: () -> Long): Boolean {
        if (taskId < 0) return false
        return taskId == pendingTaskId && nowMs() - pendingAt < windowMs
    }

    /** 记下该任务的接管时刻，此后 [windowMs] 内同一任务不再接管。 */
    fun markPending(taskId: Int, nowMs: Long) {
        pendingTaskId = taskId
        pendingAt = nowMs
    }

    private companion object {
        /** 接管窗口时长（毫秒）。 */
        const val WINDOW_MS = 2_500L
    }
}

/**
 * 自动贴边收窗时写进贴边浮标信息的屏幕方向及其来源。
 *
 * 点开贴边浮标时，系统按贴边浮标信息里的 appOrientation 重算普通小窗的尺寸。
 * 方向缺失时按未指定处理，横屏应用会被算成竖屏的普通小窗，因此收窗前必须定下方向。
 *
 * 取值沿用 ActivityInfo.screenOrientation：[LANDSCAPE] 为横屏，[PORTRAIT] 为竖屏，
 * [UNSPECIFIED] 表示取不到方向，保持系统默认行为。
 */
internal object AutoDockActionOrientation {
    const val UNSPECIFIED = -2
    const val LANDSCAPE = 0
    const val PORTRAIT = 1

    /** 方向来源的标识，同时是日志码 `AUTO_DOCK_ORIENT_*` 中 `src` 后的取值。 */
    const val SOURCE_REMEMBERED = "remembered"
    const val SOURCE_DECLARED = "declared"
    const val SOURCE_CONFIGURATION = "config"
    const val SOURCE_BOUNDS = "bounds"
    const val SOURCE_NONE = "none"

    /** 前台时刻记下的方向只在这一次收窗里可信：超过该时长即不再采用。 */
    const val REMEMBERED_TTL_MS = 30_000L

    /** 选定的方向与来源。 */
    class Choice(val orientation: Int, val source: String)

    /** 宿主 configuration.orientation（1 为竖屏、2 为横屏）换成 ActivityInfo 的方向取值；其余取值视为未指定。 */
    fun ofConfiguration(configurationOrientation: Int?): Int =
        when (configurationOrientation) {
            2 -> LANDSCAPE
            1 -> PORTRAIT
            else -> UNSPECIFIED
        }

    /** 按 bounds 的横竖定方向；宽高任一不大于 0 时视为未指定。 */
    fun ofBounds(widthPx: Int, heightPx: Int): Int {
        if (widthPx <= 0 || heightPx <= 0) return UNSPECIFIED
        return if (widthPx > heightPx) LANDSCAPE else PORTRAIT
    }

    /**
     * 依次取第一个给出方向的来源：前台时刻记下的 → 声明值 → 任务配置 → bounds 横竖。
     *
     * 声明值来自 ActivityInfo.screenOrientation。游戏常用 SCREEN_ORIENTATION_UNSPECIFIED
     * （日志显示 CF 即如此），声明值因此拿不到，只能看任务当前实际是横还是竖。
     *
     * @param remembered 前台时刻记下的方向。
     * @param declared 任务顶层 Activity 声明的方向。
     * @param fromConfiguration 任务 configuration 的方向。
     * @param fromBounds 任务 bounds 的横竖。
     * @return 四个来源都取不到时方向为 [UNSPECIFIED]，来源为 [SOURCE_NONE]。
     */
    fun resolve(
        remembered: () -> Int,
        declared: () -> Int,
        fromConfiguration: () -> Int,
        fromBounds: () -> Int,
    ): Choice {
        val fromMemory = remembered()
        if (fromMemory >= 0) return Choice(fromMemory, SOURCE_REMEMBERED)
        val declaredValue = declared()
        if (declaredValue >= 0) return Choice(declaredValue, SOURCE_DECLARED)
        val configurationValue = fromConfiguration()
        if (configurationValue >= 0) return Choice(configurationValue, SOURCE_CONFIGURATION)
        val boundsValue = fromBounds()
        if (boundsValue >= 0) return Choice(boundsValue, SOURCE_BOUNDS)
        return Choice(UNSPECIFIED, SOURCE_NONE)
    }
}

/**
 * 自动贴边直建贴边浮标时，任务状态迁移失败后的处置。
 *
 * 贴边浮标已加入列表而任务没有迁进贴边浮标态时，窗口与贴边浮标可能同时存在。
 * 处置只看任务此刻是否仍可见，可见性只在迁移失败后读取。
 */
internal object AutoDockActionOutcome {

    /** 任务状态迁移失败后的处置。 */
    enum class FailedMigration {
        /** 撤掉刚加入的贴边浮标，回退「全屏 → 小窗 → 贴边浮标」。 */
        RemoveHandleAndFallBack,

        /** 保留贴边浮标，并按直建成功处理。 */
        KeepHandle,
    }

    /**
     * 任务仍可见说明迁移没有生效：贴边浮标与全屏窗口同时存在，撤掉贴边浮标并回退两步转换。
     * 任务已不可见说明迁移只完成了一半（surface 已隐藏）：贴边浮标是回到该应用的唯一入口，
     * 撤掉后应用无法再次进入，因此保留贴边浮标。
     */
    fun afterMigrationFailed(taskVisible: () -> Boolean): FailedMigration =
        if (taskVisible()) FailedMigration.RemoveHandleAndFallBack else FailedMigration.KeepHandle
}

/**
 * 自动贴边：选中的应用**回到后台**时自动收成贴边浮标。
 *
 * 「回到后台」按一次真实的前台切换判定：名单里的应用不再是前台，且新前台是另一个
 * 真实界面——桌面、最近任务、别的应用都算，不要求终点必须是桌面。
 *
 * 唯一的例外是流程性的临时界面（权限弹窗、分享面板、文件选择、系统截屏编辑、应用锁、
 * 锁屏所在的 SystemUI 等）：它们只是盖在原应用上面等一个结果，原应用并没有真正退到后台，
 * 这时收成贴边浮标会打断回传。临时界面结束后的去向由调用方继续观察：回到原应用则什么
 * 都不发生，去了桌面或别的应用则在那一刻按「回到后台」处理。
 */
internal object AutoDockPolicy {

    /**
     * 流程性临时界面所在的包：它们成为前台不算原应用回到后台。
     *
     * 权限、分享/选择器、文档选择、应用锁守卫与 SystemUI（锁屏、通知中心、控制中心）
     * 都是「盖上去等结果」的界面；名单与启动改写那边的跳过名单保持同一口径，
     * 另补文档选择与应用锁守卫。
     */
    val TRANSIENT_FOREGROUND_PACKAGES =
        setOf(
            "android",
            KnownPackages.SYSTEM_UI,
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "com.android.intentresolver",
            "com.google.android.intentresolver",
            "com.android.documentsui",
            "com.google.android.documentsui",
            "com.oplus.safecenter",
            "com.coloros.safecenter",
            // ColorOS 应用启动确认弹窗（日志显示它成为前台时会误触发收窗）。
            "com.oplus.securitypermission",
            "com.oplusos.securitypermission",
        )

    /** 新前台是不是流程性临时界面（不算原应用回到后台）。 */
    fun isTransientForeground(packageName: String?): Boolean =
        packageName != null && packageName in TRANSIENT_FOREGROUND_PACKAGES

    /**
     * 选图界面所在的包：系统照片选择器与 ColorOS 图库。
     *
     * 只凭包名不能豁免：用户直接切去图库看照片时，名单应用确实回到了后台，应照常贴边。
     * 这两个包只作为「同任务」判定的辅助信号，见 [isPickerForeground]，不放进
     * [TRANSIENT_FOREGROUND_PACKAGES] 一刀切名单。
     */
    val PICKER_PACKAGES =
        setOf(
            "com.android.photopicker",
            "com.google.android.photopicker",
            "com.coloros.gallery3d",
        )

    /**
     * 「盖上去等一个结果」的选图 / 选文件 / 拍摄动作。
     *
     * 以这些动作启动的 Activity 只可能由调用方拉起等回传，用户无法从桌面直接进入；
     * 它成为前台不代表调用方回到了后台。
     */
    val PICKER_ACTIONS =
        setOf(
            "android.provider.action.PICK_IMAGES",
            "android.intent.action.GET_CONTENT",
            "android.intent.action.PICK",
            "android.intent.action.OPEN_DOCUMENT",
            "android.intent.action.OPEN_DOCUMENT_TREE",
            "android.intent.action.CREATE_DOCUMENT",
            "android.media.action.IMAGE_CAPTURE",
            "android.media.action.VIDEO_CAPTURE",
        )

    /**
     * 新前台是不是原应用拉起的选图界面（不算原应用回到后台）。
     *
     * 满足任一即豁免：
     * - 启动动作是选图类动作（[PICKER_ACTIONS]）：无论选择器落在哪个任务，它都是调用方
     *   拉起等回传的流程界面；
     * - 新前台是选择器 / 图库包（[PICKER_PACKAGES]）且与原应用**同一任务**：
     *   动作读不到或厂商使用自定义动作时靠这一条兜底。
     *
     * 直接切去图库看照片时启动动作是 MAIN、任务也不同，两条都不命中，名单应用照常贴边。
     * 原应用与新前台同包时是应用内跳转，不走这里。
     */
    fun isPickerForeground(
        previousPackage: String?,
        previousTaskId: Int,
        foregroundPackage: String?,
        foregroundTaskId: Int,
        foregroundAction: String?,
    ): Boolean {
        if (previousPackage == null || foregroundPackage == null) return false
        if (previousPackage == foregroundPackage) return false
        if (foregroundAction != null && foregroundAction in PICKER_ACTIONS) return true
        val sameTask = previousTaskId > 0 && foregroundTaskId == previousTaskId
        return sameTask && foregroundPackage in PICKER_PACKAGES
    }

    /**
     * 系统截屏编辑界面（ColorOS 17：`com.oplus.screenshot/.editor.activity.EditorActivity`）的启动动作。
     *
     * 系统截屏后直接进入编辑页时以这两个动作拉起一个独立任务（不同任务号），编辑页盖在原应用
     * 上面等保存/取消，原应用仍在栈里没有回到后台；与选图动作一样属于流程性界面。
     * 截屏设置等其它页面使用 MAIN/VIEW 等动作，不会命中。
     */
    val SCREENSHOT_EDIT_ACTIONS =
        setOf(
            "com.oplus.screenshot.editor.ACTION_SHOT_EDIT",
            "com.oplus.screenshot.editor.ACTION_AREA_SHOT_EDIT",
        )

    /** 系统截屏编辑界面所在的包：动作读不到时按包名 + Activity 类名兜底。 */
    const val SCREENSHOT_EDITOR_PACKAGE = "com.oplus.screenshot"

    /** 系统截屏编辑界面（ColorOS 17 实测）：与包名一起作为动作缺失时的兜底。 */
    const val SCREENSHOT_EDITOR_ACTIVITY = "com.oplus.screenshot.editor.activity.EditorActivity"

    /**
     * 新前台是不是系统截屏编辑界面（不算原应用回到后台）。
     *
     * 满足任一即豁免：
     * - 启动动作是截屏编辑动作（[SCREENSHOT_EDIT_ACTIONS]）：编辑页由截屏流程拉起等结果，
     *   落在独立任务，不能按同任务兜底；
     * - 新前台是截屏包（[SCREENSHOT_EDITOR_PACKAGE]）且 Activity 是编辑页
     *   （[SCREENSHOT_EDITOR_ACTIVITY]）：动作读不到时兜底。
     *
     * 直接打开截屏设置或其它截屏页面不命中，名单应用照常贴边。
     */
    fun isScreenshotEditorForeground(
        foregroundPackage: String?,
        foregroundAction: String?,
        foregroundActivityClass: String? = null,
    ): Boolean {
        if (foregroundPackage == null) return false
        if (foregroundAction != null && foregroundAction in SCREENSHOT_EDIT_ACTIONS) return true
        return foregroundPackage == SCREENSHOT_EDITOR_PACKAGE &&
            foregroundActivityClass == SCREENSHOT_EDITOR_ACTIVITY
    }

    /**
     * 同一用户下，同一包的 Activity 可以落在不同 Task（例如微信主界面与视频号）。
     * Task ID 不同不代表分身；只有用户不同才是独立应用实例。
     * 用户号缺失时仍沿用旧版的任务号判据。
     */
    fun sameAppInstance(
        previousPackage: String?,
        previousTaskId: Int,
        previousUserId: Int?,
        foregroundPackage: String?,
        foregroundTaskId: Int,
        foregroundUserId: Int?,
    ): Boolean {
        if (previousPackage == null || previousPackage != foregroundPackage) return false
        if (previousUserId != null && foregroundUserId != null) {
            return previousUserId == foregroundUserId
        }
        return previousTaskId <= 0 || foregroundTaskId <= 0 || previousTaskId == foregroundTaskId
    }

    /**
     * 一次前台切换是否构成「名单里的应用回到后台」。
     *
     * 已经在小窗/迷你/贴边的任务由调用方按任务状态排除；用户主动关窗也由调用方排除。
     *
     * [sameInstance] 表示切换前后是**同一个应用实例**（包名与用户号一致）。同一实例
     * 可包含多个 Task；分身由不同用户号区分，只看包名会把「主应用 ↔ 分身」当成
     * 「没切换」，两个微信互相覆盖时自动贴边就失效了。
     */
    fun shouldDock(
        moduleEnabled: Boolean,
        packages: Collection<String>,
        previousPackage: String?,
        newForegroundPackage: String?,
        sameInstance: Boolean =
            previousPackage != null && previousPackage == newForegroundPackage,
    ): Boolean =
        moduleEnabled &&
            packages.isNotEmpty() &&
            previousPackage != null &&
            packages.contains(previousPackage) &&
            newForegroundPackage != null &&
            !sameInstance &&
            !isTransientForeground(newForegroundPackage)

    /**
     * 名单应用被暂停时，保活守卫是否在贴边浮标建好之前接管这次暂停。
     *
     * 切到别的应用时，系统先暂停旧应用、再恢复新应用；而自动贴边的判定入口是
     * 「新应用已恢复」，挂起标记因此总是晚于暂停（日志：抖音 onPause
     * 已下发约 13ms 后新应用才 resume）。回桌面时顺序不同，所以回桌面能挂机、
     * 应用间切换不能。暂停这一刻能拿到的可靠信号是 userLeaving：为 true 表示
     * 用户离开了这个应用（切走/回桌面），为 false 多为应用内跳转，不得拦截。
     */
    fun shouldKeepAliveOnPause(
        keepAliveEffective: Boolean,
        packages: Collection<String>,
        packageName: String?,
        userLeaving: Boolean,
    ): Boolean =
        keepAliveEffective &&
            userLeaving &&
            packageName != null &&
            packages.contains(packageName)
}

/**
 * 自动贴边的桌面恢复判定：从桌面图标重新打开已自动贴边的微信时，允许恢复原来的任务。
 *
 * 恢复只针对桌面图标的明确启动，且只在桌面启动成功并稳定下来后执行；不按包名任意挑一个
 * 后台任务，避免误展开分身或用户手动贴边的窗口。
 */
internal object AutoDockDesktopReturnPolicy {

    /** 桌面恢复放行窗时长（毫秒）：覆盖桌面启动、转场与旧任务恢复。 */
    const val PERMIT_MS = 4_000L

    /** 桌面启动成功后等待转场收尾再恢复旧任务的延迟（毫秒）。 */
    const val RESTORE_DELAY_MS = 1_200L

    /** ActivityStarter 启动结果：START_SUCCESS。 */
    const val START_SUCCESS = 0

    /** ActivityStarter 启动结果：START_TASK_TO_FRONT。 */
    const val START_TASK_TO_FRONT = 2

    /** ActivityStarter 启动结果：START_DELIVERED_TO_TOP。 */
    const val START_DELIVERED_TO_TOP = 3

    /** 全屏 windowing mode：恢复旧任务时按全屏展开。 */
    const val WINDOWING_MODE_FULLSCREEN = 1

    /** 桌面图标启动可来自的桌面包。 */
    val LAUNCHER_PACKAGES: Set<String> =
        KnownPackages.LAUNCHERS_OHOME + KnownPackages.LAUNCHERS_COLOROS3

    /** ActivityStarter.execute 的返回值是否表示启动已成功提交。 */
    fun startAccepted(result: Int?): Boolean =
        result == START_SUCCESS ||
            result == START_TASK_TO_FRONT ||
            result == START_DELIVERED_TO_TOP

    /**
     * 是否为指定应用的桌面图标启动。
     *
     * 只认桌面 MAIN/LAUNCHER、显式组件指向目标包、无 data、无 PendingIntent 且用户号一致的启动；
     * 通知、网页链接、应用内跳转与 PendingIntent 不命中，避免拦截其它启动来源。
     */
    fun isLauncherMainLaunch(
        callerPackage: String?,
        action: String?,
        hasLauncherCategory: Boolean,
        targetPackage: String?,
        expectedPackage: String,
        hasData: Boolean,
        hasPendingIntent: Boolean,
        requestUserId: Int?,
        cachedUserId: Int?,
    ): Boolean {
        if (callerPackage == null || callerPackage !in LAUNCHER_PACKAGES) return false
        if (action != "android.intent.action.MAIN" || !hasLauncherCategory) return false
        if (targetPackage != expectedPackage || hasData || hasPendingIntent) return false
        if (requestUserId == null || requestUserId < 0) return false
        if (cachedUserId != null && cachedUserId >= 0 && cachedUserId != requestUserId) return false
        return true
    }
}

/**
 * 桌面恢复的短时放行窗：按任务号记录代次与截止时刻。
 *
 * 放行窗只对命中的任务有效，不按包名放行其它任务或分身；代次用于确认延迟恢复仍属于
 * 同一次桌面启动，旧代次在重新放行后自动失效。时刻由调用方传入，可在 JVM 单测中直接验证。
 */
internal class AutoDockDesktopReturnPermits(
    private val permitMs: Long = AutoDockDesktopReturnPolicy.PERMIT_MS,
) {
    private data class Permit(val generation: Long, val until: Long)

    private val permitByTask = ConcurrentHashMap<Int, Permit>()
    private val generationCounter = AtomicLong()

    /** 为任务打开放行窗并返回代次；任务号无效时返回 0。 */
    fun permit(taskId: Int, nowMs: Long): Long {
        if (taskId <= 0) return 0L
        permitByTask.entries.removeIf { it.value.until <= nowMs }
        val permit = Permit(generationCounter.incrementAndGet(), nowMs + permitMs)
        permitByTask[taskId] = permit
        return permit.generation
    }

    /** 任务当前是否处于放行窗内；过期条目在读取时清除。 */
    fun isPermitted(taskId: Int, nowMs: Long): Boolean {
        if (taskId <= 0) return false
        val permit = permitByTask[taskId] ?: return false
        if (nowMs < permit.until) return true
        permitByTask.remove(taskId, permit)
        return false
    }

    /** 指定代次是否仍是该任务当前有效的放行窗。 */
    fun isCurrent(taskId: Int, generation: Long, nowMs: Long): Boolean =
        permitByTask[taskId]?.let { it.generation == generation && nowMs < it.until } == true

    /** 仅当任务仍处于指定代次时清除放行窗。 */
    fun clear(taskId: Int, generation: Long) {
        val current = permitByTask[taskId] ?: return
        if (current.generation == generation) permitByTask.remove(taskId, current)
    }
}

/**
 * 贴边白条的几何：只做纯数值换算，方便在 JVM 单测里覆盖横竖屏与左右两侧。
 *
 * 白条替代的是系统贴边浮标**收成半隐藏态**的外观。宽度与距边距离都是固定 dp：
 * 4dp 宽的胶囊、离屏幕边缘 8dp，不随图标尺寸或屏幕方向变化。
 */
object FloatHandleBarGeometry {

    /** 白条宽度（dp）：再宽就不像一条线了。 */
    const val WIDTH_DP = 4f

    /** 白条到屏幕边缘的距离（dp）。 */
    const val EDGE_DP = 8f

    /** 4dp 在指定密度下的像素宽度，至少 1px，避免低密度下被取整成 0。 */
    fun barWidthPx(density: Float): Int = max(1, (WIDTH_DP * density).roundToInt())

    /** 8dp 在指定密度下的像素距离；密度非法时退回 8px。 */
    fun edgePx(density: Float): Int =
        max(0, (EDGE_DP * (if (density > 0f) density else 1f)).roundToInt())

    /**
     * 白条容器的 translationX。
     *
     * @param side 0 = 左侧停靠，其它值 = 右侧停靠（系统只用 0/1）。
     * @param screenWidthPx 当前屏幕宽度（px）。
     */
    fun x(side: Int, screenWidthPx: Int, barWidthPx: Int, edgePx: Int): Int =
        if (side == 0) {
            edgePx
        } else {
            screenWidthPx - edgePx - barWidthPx
        }
}

/** 一次空闲淡出的起止 alpha。 */
internal data class FloatHandleWhiteBarFadeRange(val from: Float, val to: Float)

/**
 * 贴边白条的透明度判定：各模式下容器的 alpha、空闲淡出的执行条件与起止值。
 *
 * 贴边白条生效时，半隐藏态容器的 alpha 只由空闲淡出负责：刚出现时为不透明，空闲一段时间后淡到「透明程度」设置值。
 * 系统按模式算出的 alpha（半隐藏态为 50%）在这一形态被替换为不透明，否则两处会交替写入同一个值。
 */
internal object FloatHandleWhiteBarFadeRules {
    /** 不透明：白条刚出现或刚刷新时的 alpha。 */
    const val ALPHA_OPAQUE = 1.0f

    /** 系统半隐藏态的 alpha：贴边白条未生效、恢复原生外观时写入。 */
    const val ALPHA_HALF_MODE = 0.5f

    /** 白条出现后保持不透明的时长（毫秒）：用于确认贴边浮标刚落在屏幕边缘。 */
    const val FADE_DELAY_MS = 2000L

    /** 从不透明淡到「透明程度」设置值的时长（毫秒）。 */
    const val FADE_DURATION_MS = 350L

    /**
     * 系统按模式计算 alpha 的结果在贴边白条下的取值：半隐藏态为不透明，其余模式沿用系统返回值。
     *
     * @param mode 系统传入的模式；读取不到时沿用系统返回值。
     */
    fun alphaByMode(mode: Int?, systemAlpha: Any?): Any? =
        if (mode == FloatHandleWhiteBarRules.MODE_HALF) ALPHA_OPAQUE else systemAlpha

    /**
     * 空闲淡出是否执行：贴边白条生效、未在拖动、且贴边浮标处于半隐藏态。
     *
     * 三个条件依次判定，前一个不成立时后一个不读取。
     *
     * @param dragging 是否正在拖动；贴边白条生效时才读取。
     * @param mode 贴边浮标当前所处的系统模式；未在拖动时才读取。
     */
    fun shouldFade(active: Boolean, dragging: () -> Boolean, mode: () -> Int): Boolean =
        active && !dragging() && mode() == FloatHandleWhiteBarRules.MODE_HALF

    /**
     * 淡出的起止 alpha：从容器当前值淡到「透明程度」设置值。
     *
     * 当前值不高于设置值时返回 null：淡出只让白条变得更透明，当前值已经等于或低于设置值时不需要淡出。
     */
    fun range(from: Float, restAlpha: Float): FloatHandleWhiteBarFadeRange? =
        if (from <= restAlpha) null else FloatHandleWhiteBarFadeRange(from, restAlpha)
}

/**
 * 贴边白条的尺寸取值：恢复原生外观时用哪个宽度、收起位置用哪个屏幕宽度。
 *
 * 白条宽度、距边距离与收起位置的换算见 [FloatHandleBarGeometry]。
 * 容器宽度与屏幕宽度各有两个来源，顺序固定：布局参数或控制器给出的值优先，读不到可用值时才退回下一个来源。
 * 退回来源以 lambda 传入，前一来源可用时不读取。
 */
internal object FloatHandleWhiteBarGeometry {

    /** 白条胶囊的圆角半径：取宽度的一半，两端为半圆。 */
    fun cornerRadiusPx(barWidthPx: Int): Float = barWidthPx / 2f

    /**
     * 首次套白条之前容器的宽度，恢复原生外观时使用。
     *
     * @param layoutWidth 容器布局参数里的宽度；为正数时直接采用。
     * @param controllerWidth 浮标控制器给出的容器宽度；布局宽度不可用时才读取。
     * @param barWidthPx 前两个来源都不可用时的取值。此时原生宽度无从得知，恢复后容器保持白条宽度。
     */
    fun originalWidthPx(layoutWidth: Int?, controllerWidth: () -> Int?, barWidthPx: Int): Int =
        layoutWidth?.takeIf { it > 0 } ?: controllerWidth() ?: barWidthPx

    /**
     * 恢复原生外观时的目标宽度：浮标控制器给出的容器宽度优先，其次是首次套白条之前记下的宽度。
     *
     * 优先取控制器给出的当前值，它是宿主此刻计算的容器宽度；首次记下的宽度是控制器取不到值时的退回来源。
     * 两者都取不到时返回 null，容器宽度保持不变。
     */
    fun restoreWidthPx(controllerWidth: Int?, rememberedWidth: Int?): Int? =
        controllerWidth ?: rememberedWidth

    /**
     * 需要写回容器的宽度；目标宽度缺失、不为正数、或与当前宽度相同时返回 null。
     *
     * 宽度相同不写回：宿主高频调用外观处理，每次都提交布局参数会反复触发布局。
     *
     * @param currentWidth 容器当前布局参数里的宽度；布局参数缺失时为 null。
     */
    fun widthToWrite(currentWidth: Int?, targetWidth: Int?): Int? =
        targetWidth?.takeIf { it > 0 && it != currentWidth }

    /**
     * 收起位置所用的屏幕宽度。
     *
     * @param controllerWidth 浮标控制器给出的屏幕宽度；为正数时直接采用。
     * @param displayWidth 容器所在显示的宽度；控制器没有给出可用值时才读取，同样须为正数。
     */
    fun screenWidthPx(controllerWidth: Int?, displayWidth: () -> Int?): Int? =
        controllerWidth?.takeIf { it > 0 } ?: displayWidth()?.takeIf { it > 0 }
}

/**
 * 一次外观切换的动作：套白条、恢复原生外观，或不处理。
 */
internal sealed class FloatHandleWhiteBarAction {
    /** 不处理：拖动中外观交给系统自己的动画，或目标状态不需要切换外观。 */
    object None : FloatHandleWhiteBarAction()

    /**
     * 套白条。
     *
     * @property reposition 是否同时把容器摆到距边 8dp 的位置。收起动画开始时为 false：
     *   位置由系统的 spring 动画负责，不在动画开始时改写 translationX。
     */
    data class Apply(val reposition: Boolean) : FloatHandleWhiteBarAction()

    /**
     * 恢复原生外观。
     *
     * @property mode 贴边浮标所处的系统模式。半隐藏态同时回到原生的位置与透明度，其余模式只恢复宽度、背景与图标。
     * @property clear 是否清除「已套白条」的登记。清除后外观不再由贴边白条接管，后续的恢复直接跳过该贴边浮标。
     */
    data class Restore(val mode: Int, val clear: Boolean) : FloatHandleWhiteBarAction()
}

/**
 * 贴边白条的外观切换判定：宿主的各个入口执行到模块侧时，决定套白条、恢复原生外观，还是不处理。
 *
 * 贴边白条只替换贴边浮标收起态（半隐藏态）的外观，交互沿用系统逻辑，判定因此遵循三条：
 * - 只在半隐藏态套白条，其余模式恢复原生外观。展开过程使用容器宽度与图标列表布局，
 *   保持 4dp 宽的容器会让整个展开过程被裁切，表现为点击没有响应；
 * - 拖动中不处理：长按拖动的外观由系统的自由态动画负责，松手后模式回到半隐藏态时再收成白条；
 * - 贴边白条未生效时恢复原生外观并清除登记，设置持续关闭时模块不再改动贴边浮标的外观。
 *
 * 宿主状态以值或 lambda 传入；lambda 只在判定需要时求值，宿主读取因此保持按需执行。
 */
internal object FloatHandleWhiteBarRules {
    /** 系统模式：1/8 = 不可见，2 = 展开（图标列表），4 = 半隐藏（收起），16 = 长按拖动自由态。 */
    const val MODE_NONE = 8
    const val MODE_FULL = 2
    const val MODE_HALF = 4
    const val MODE_FREE = 16

    /** doScrollHandleView 的滚动状态：置为该值后由厂商代码继续执行位移与边界钳位。 */
    const val SCROLL_STATE_SCROLLING = 1

    /**
     * 贴边白条的生效条件：系统为 ColorOS 17 及以上，且「贴边白条」开关打开。
     *
     * 两个条件缺一则不生效，与设置界面的置灰条件一致：不受支持的系统版本上，已保存的开关状态不生效。
     *
     * @param settingOn 「贴边白条」开关是否打开；系统版本受支持时才读取。
     */
    fun active(supported: Boolean, settingOn: () -> Boolean): Boolean = supported && settingOn()

    /** 贴边浮标是否处于半隐藏态（收起）：白条只在这一形态接管外观与收起位置。 */
    fun isHalfHidden(mode: Int?): Boolean = mode == MODE_HALF

    /**
     * 模式已经确定之后的外观：setCurrentMode 与 updateIconStyle 执行之后共用。
     *
     * - 拖动中不处理；
     * - 贴边白条未生效时恢复原生外观并清除登记：设置变更的通知可能晚于这次模式变化，
     *   不恢复会让贴边浮标停留在白条外观；
     * - 半隐藏态套白条，并摆到距边 8dp 的位置；
     * - 其余模式恢复原生外观并保留登记。
     */
    fun settle(active: Boolean, dragging: Boolean, mode: Int): FloatHandleWhiteBarAction = when {
        dragging -> FloatHandleWhiteBarAction.None
        !active -> FloatHandleWhiteBarAction.Restore(mode, clear = true)
        isHalfHidden(mode) -> FloatHandleWhiteBarAction.Apply(reposition = true)
        else -> FloatHandleWhiteBarAction.Restore(mode, clear = false)
    }

    /**
     * 设置变更投递到贴边浮标视图之后的外观。
     *
     * 贴边白条未生效时恢复原生外观并清除登记，拖动中同样恢复：设置持续关闭时模块不得改动贴边浮标的外观。
     * 贴边白条生效时只处理已收起（半隐藏态）的贴边浮标，让它立刻换成白条，不必等到下一次交互。
     *
     * @param mode 贴边浮标当前所处的系统模式。
     * @param dragging 是否正在拖动；贴边白条生效且处于半隐藏态时才读取。
     */
    fun onSettingChanged(active: Boolean, mode: Int, dragging: () -> Boolean): FloatHandleWhiteBarAction = when {
        !active -> FloatHandleWhiteBarAction.Restore(mode, clear = true)
        isHalfHidden(mode) && !dragging() -> FloatHandleWhiteBarAction.Apply(reposition = true)
        else -> FloatHandleWhiteBarAction.None
    }

    /**
     * 展开或收起动画开始之前的外观；贴边白条生效时才会进入。
     *
     * 容器几何必须在动画开始前切到目标形态：展开动画使用容器宽度与图标列表布局，
     * 动画结束后才恢复会让整个展开过程被 4dp 宽的容器裁切。
     * 收起动画开始时只套白条，位置交给系统的 spring 动画。
     *
     * @param toMode 动画的目标模式。
     * @param dragging 是否正在拖动；目标为半隐藏态时才读取。
     */
    fun beforeAnimateToMode(toMode: Int, dragging: () -> Boolean): FloatHandleWhiteBarAction = when {
        toMode == MODE_FULL -> FloatHandleWhiteBarAction.Restore(MODE_FULL, clear = false)
        isHalfHidden(toMode) && !dragging() -> FloatHandleWhiteBarAction.Apply(reposition = false)
        else -> FloatHandleWhiteBarAction.None
    }

    /**
     * 刷新入口 exeRefreshOption 执行之后的外观；贴边白条生效时才会进入。
     *
     * 刷新入口在 updateIconStyle 之后把容器背景写回系统颜色，半隐藏态因此要补一次白条，否则转屏后白条变回色块。
     * 拖动中不处理。
     *
     * @param dragging 是否正在拖动；先读取，正在拖动时不读取模式。
     * @param mode 贴边浮标当前所处的系统模式；不在拖动时才读取。
     */
    fun afterOptionRefreshed(dragging: () -> Boolean, mode: () -> Int): FloatHandleWhiteBarAction =
        if (dragging() || !isHalfHidden(mode())) FloatHandleWhiteBarAction.None
        else FloatHandleWhiteBarAction.Apply(reposition = true)

    /**
     * 位移是否以竖向为主：|dy| >= |dx| 且 dy 不为 0。
     *
     * 厂商 doScrollHandleView 要求整段位移与竖直方向的夹角不超过约 20°（SCROLL_MIN_ANGEL = 0.363）。
     * 白条只有 4dp 宽，沿白条上下滑动时总带一点向内位移，首个 MOVE 就被判为「向内拉」，mScrollState 被置 0，
     * 整段手势作废（日志：right side over min angel），表现为必须先长按才能拖动。
     * 以竖向为主的位移由模块侧提前置为滚动状态，厂商代码随后继续执行位移与边界钳位；
     * 横向内拉不满足该条件，仍按厂商行为不响应。
     */
    fun isVerticalScroll(dx: Float, dy: Float): Boolean = abs(dy) >= abs(dx) && abs(dy) > 0f

    /**
     * 是否需要模块侧写入滚动状态：当前不是滚动状态时才写入，已是滚动状态时不重复写入、不输出日志。
     */
    fun needsScrollStart(scrollState: Int?): Boolean = scrollState != SCROLL_STATE_SCROLLING
}

/**
 * 贴边挂机期间的后台运行保障判定：让贴边浮标里的应用按「仍在前台工作」运行。
 *
 * 两部分：向保活应用代答电源、锁屏与广播查询的条件；省电白名单与 Hans 白名单的同步条件。
 * 现场状态由调用方读入后传入，本文件不读反射、不读系统状态，可在 JVM 单测中直接验证。
 */
internal object FloatKeepAliveBackgroundPolicy {

    /** 调用方是否属于正在接管的贴边浮标应用：是则由模块侧代答，否则按原样执行。 */
    fun isKeptCaller(keptTaskId: Int): Boolean = keptTaskId > 0

    /**
     * 是否需要把显示状态改报为亮屏：读到了显示信息，且当前状态不是亮屏。
     * 读不到显示信息时不改写，按宿主原结果返回。
     */
    fun needsDisplayStatePatch(hasDisplayInfo: Boolean, state: Int, screenOnState: Int): Boolean =
        hasDisplayInfo && state >= 0 && state != screenOnState

    /**
     * 宿主广播分发方法里 excludedPackages 参数的下标：第三个 String[] 参数。
     * 找不到返回 -1，调用方据此放弃这条守卫。
     */
    fun excludedPackagesIndex(parameterTypes: List<Class<*>>): Int {
        var seen = 0
        parameterTypes.forEachIndexed { index, type ->
            if (type == Array<String>::class.java) {
                seen++
                if (seen == 3) return index
            }
        }
        return -1
    }

    /** 合并宿主原有的排除名单与保活应用，保持原有顺序并去重。 */
    fun mergeExcludedPackages(existing: List<String>, kept: List<String>): Array<String> =
        (existing + kept).distinct().toTypedArray()

    /**
     * 仍然有效的保活应用包名缓存：超过有效时长或尚未建立时返回 null，由调用方重新收集。
     * 窗口可见性回调很频繁，每次都遍历任务会产生大量查询。
     */
    fun usablePackageCache(cached: Set<String>?, ageMs: Long, ttlMs: Long): Set<String>? =
        if (cached != null && ageMs < ttlMs) cached else null

    /** 需要撤销省电豁免的包：已登记豁免，但已经没有任务留在贴边浮标列表里。 */
    fun releasedPackages(exempted: Set<String>, stillFloating: Set<String>): List<String> =
        exempted.filter { it !in stillFloating }

    /** Hans 白名单方法是否接受集合参数。 */
    fun acceptsCollection(parameterType: Class<*>): Boolean =
        parameterType.isAssignableFrom(ArrayList::class.java)

    /** Hans 白名单方法是否接受 String[] 参数。 */
    fun acceptsStringArray(parameterType: Class<*>): Boolean =
        parameterType.isArray && parameterType.componentType == String::class.java
}

/**
 * 冻结调用的识别与匹配：宿主要冻结进程时，判断这是不是冻结入口、参数里有没有保活应用。
 *
 * 贴边加息屏后宿主仍可能带着应用走 `LcdOff` 场景冻结。本文件只做匹配，
 * 保活应用的 uid、pid 与包名由调用方读入后传入，可在 JVM 单测中直接验证。
 */
internal object FloatKeepAliveFreezeMatch {

    /**
     * 是否为最终执行冻结的底层入口：方法名（小写）含以下任一片段。
     * 方法名分布在 `android.os.Process` 与 `CachedAppOptimizer` 两个类里，按名字片段匹配以覆盖不同 ROM 版本。
     */
    fun isLowLevelFreezeMethod(lowerName: String): Boolean =
        lowerName.contains("freezeprocess") ||
            lowerName.contains("setprocessfrozen") ||
            lowerName.contains("freezeapp")

    /**
     * 底层入口的返回类型是否可接管：只有 void 与 boolean。
     * 返回其它类型的方法无法用「跳过」表达结果，不挂钩。
     */
    fun isGuardableReturnType(returnType: Class<*>): Boolean =
        returnType == Void.TYPE || returnType == Boolean::class.javaPrimitiveType

    /** 是否为宿主 Hans 管理器里的冻结入口：方法名（小写）含 freeze，且不是解冻。 */
    fun isHansFreezeMethod(lowerName: String): Boolean =
        lowerName.contains("freeze") && !lowerName.contains("unfreeze")

    /**
     * 是否为 Hans 的「持有 wakelock 即免冻」判定入口。
     * 返回 boolean 且至少带一个参数（第一个是 uid）的方法才可以代答。
     */
    fun isHansWakelockExemptMethod(name: String, returnsBoolean: Boolean, parameterCount: Int): Boolean =
        name.contains("isExemptFreezeImAppByWakelock") && returnsBoolean && parameterCount >= 1

    /** 底层冻结调用的参数是否命中保活应用：参数里只可能出现单个 Int 或 IntArray 的 uid、pid。 */
    fun hitsLowLevelArgument(argument: Any?, kept: Set<Int>): Boolean =
        when (argument) {
            is Int -> argument in kept
            is IntArray -> argument.any { it in kept }
            else -> false
        }

    /**
     * Hans 冻结调用的参数是否命中保活应用。
     * 参数可能是 uid、pid、它们的数组或集合，也可能是包名；数组与集合逐层展开查找。
     */
    fun hitsHansArgument(argument: Any?, kept: Set<Int>, packages: Set<String>): Boolean =
        when (argument) {
            null -> false
            is Int -> argument in kept
            is IntArray -> argument.any { it in kept }
            is Array<*> -> argument.any { hitsHansArgument(it, kept, packages) }
            is Iterable<*> -> argument.any { hitsHansArgument(it, kept, packages) }
            is String -> argument in packages
            else -> false
        }

    /** 冻结调用的参数摘要（日志用）：数组与集合只记规模或前几项，避免整表输出。 */
    fun summarize(arguments: List<Any?>): String =
        arguments.joinToString(",") { argument ->
            when (argument) {
                is Int -> argument.toString()
                is IntArray -> argument.take(6).joinToString(";")
                is Array<*> -> "array" + argument.size
                is Iterable<*> -> "list" + argument.count()
                is String -> argument
                null -> "null"
                else -> argument.javaClass.simpleName
            }
        }
}

/**
 * 游戏应用识别：按应用类别判断，不维护包名表。
 *
 * 贴边挂机对游戏应用保持窗口可见，对非游戏应用只拦暂停与停止，因此需要先分清应用类别。
 */
internal object FloatKeepAliveGamePolicy {

    /** ApplicationInfo.CATEGORY_UNDEFINED：未声明 appCategory。 */
    const val CATEGORY_UNDEFINED = -1

    /** 游戏分类：ApplicationInfo.CATEGORY_GAME。 */
    const val CATEGORY_GAME = 0

    /**
     * 是否游戏：类别声明为游戏，或 APK 自带游戏引擎库。
     *
     * 引擎库只在类别不是游戏时才检查，避免对已判定的应用再做一次目录读取。
     */
    fun isGame(category: Int, hasEngineLibrary: () -> Boolean): Boolean =
        category == CATEGORY_GAME || hasEngineLibrary()

    /**
     * 游戏引擎的 native 库。
     *
     * ColorOS 的游戏识别（云端包名表）与 appCategory 都判不出来时用它兜底：大量小游戏既不声明
     * appCategory，也不在厂商云表里，会被判成普通应用；贴边后按非游戏处理，窗口被拒绝抬成可见，
     * 画面停住。Unity（Mono / IL2CPP）、UE、Cocos 的产物必有其中之一，普通应用几乎不带。
     */
    val GAME_ENGINE_LIBS =
        setOf(
            "libunity.so",
            "libil2cpp.so",
            "libmonobdwgc-2.0.so",
            "libUE4.so",
            "libUnreal.so",
            "libcocos2djs.so",
            "libcocos2d.so",
            "libcocos.so",
        )
}

/**
 * 贴边挂机的可见性放行窗：记下「用户点开或摘掉贴边浮标」「自动贴边名单应用回到前台」的时刻，
 * 其后短时内的可见性请求放行。
 *
 * 展开贴边浮标与应用自己起新页面走的是同一个 `setVisibleRequested(true)`，单看请求无法区分。
 * 贴边浮标里非游戏应用的可见性请求平时一律拒绝；拒绝展开那一次会让窗口停在 always_hidden
 * 与贴边浮标坐标上，屏幕上只剩任务快照。拒绝回到前台那一次，应用已恢复到前台却只剩黑屏
 * （日志显示：自动贴边后切到别的应用再切回来时窗口黑屏）。
 *
 * 放行窗只覆盖「刚点开贴边浮标」「刚回到前台」这几秒，短剧换集引起的请求不在窗内，仍被拒绝。
 * 纯时间窗状态：时刻由调用方传入，可在 JVM 单测中直接验证。
 */
internal class FloatKeepAlivePermitWindows {

    /** 最近「用户点开贴边浮标」的任务号 → 时刻。 */
    private val unfloatAt = ConcurrentHashMap<Int, Long>()

    /** 最近一次「点开或摘掉贴边浮标」的时刻：拿不到任务号时按它整段放行。 */
    private val unfloatAllAt = AtomicLong(0)

    /** 自动贴边名单应用回到前台的时刻，按任务号记录。 */
    private val foregroundAllowAt = ConcurrentHashMap<Int, Long>()

    /** 记一次「用户点开或摘掉贴边浮标」的时刻：整段放行窗，任务号有效时另记任务级放行窗。 */
    fun markUnfloating(taskId: Int, nowMs: Long) {
        unfloatAllAt.set(nowMs)
        if (taskId > 0) unfloatAt[taskId] = nowMs
    }

    /** 记一次「应用回到前台」的时刻，只对该任务打开放行窗。 */
    fun markForeground(taskId: Int, nowMs: Long) {
        foregroundAllowAt[taskId] = nowMs
    }

    /** 这个任务是不是刚刚被用户点开或摘掉贴边浮标、或者刚刚回到前台（短时放行窗内）。 */
    fun isUnfloating(taskId: Int, nowMs: Long): Boolean {
        if (nowMs - unfloatAllAt.get() <= UNFLOAT_PERMIT_MS) return true
        if (taskId <= 0) return false
        val foregroundAt = foregroundAllowAt[taskId]
        if (foregroundAt != null) {
            if (nowMs - foregroundAt <= FOREGROUND_PERMIT_MS) return true
            foregroundAllowAt.remove(taskId, foregroundAt)
        }
        val at = unfloatAt[taskId] ?: return false
        if (nowMs - at > UNFLOAT_PERMIT_MS) {
            unfloatAt.remove(taskId)
            return false
        }
        return true
    }

    private companion object {
        /** 点开或摘掉贴边浮标后多久内，展开引起的可见性请求一律放行（毫秒）。 */
        const val UNFLOAT_PERMIT_MS = 3_000L

        /** 自动贴边名单应用经图标、任务栏或最近任务回前台后的可见性放行窗（毫秒）。 */
        const val FOREGROUND_PERMIT_MS = 5_000L
    }
}

/**
 * 贴边挂机的判定：宿主要暂停、停止、收起可见性或把任务移出贴边浮标时，模块侧是否接管、以何种方式接管。
 *
 * 判断所需的现场状态（开关是否生效、任务是否在贴边浮标列表、当前时刻）由调用方读入后传入，
 * 本文件不读反射、不读系统状态，可在 JVM 单测中直接验证。
 * 宿主只在特定分支才读取的状态以 lambda 传入，读取时机与宿主调用链保持一致：
 * 提前读取会给无关应用的每次调用增加反射开销，也会多产生游戏识别日志。
 */
internal object FloatKeepAlivePolicy {

    // ==================== 保活范围 ====================

    /**
     * 开关未生效时是否先重读一次配置：仅「用户离开应用」的暂停、且任务仍在贴边浮标列表里时重读。
     *
     * 设置广播可能尚未同步到 system_server 的快照，界面已开而这里仍是旧值。
     * 不依赖自动贴边名单：名单为空或手动贴边的任务同样需要这一兜底。
     *
     * [floating] 取惰性求值：查询贴边浮标列表要走反射，而本判定位于可见性守卫的调用热路径；
     * 只有 ROM 支持贴边且本次是用户离开应用时才查询。
     */
    fun shouldReloadSnapshot(
        dockingSupported: Boolean,
        userLeaving: Boolean,
        floating: () -> Boolean,
    ): Boolean =
        dockingSupported && userLeaving && floating()

    /** 任务进入贴边浮标列表之前，模块侧接管的依据。 */
    enum class DockBasis {
        /** 不接管。 */
        NONE,

        /** 自动贴边已判定收窗并挂起标记：贴边浮标要等切换转场结束才建立，应用在转场里就已被暂停或停止。 */
        PENDING_MARK,

        /** 自动贴边名单里的应用在用户离开时被暂停：收窗判定晚于暂停，在暂停这一刻直接接管。 */
        PAUSE_OF_LISTED_APP,
    }

    /**
     * 任务尚不在贴边浮标列表里时，按什么依据先行接管。
     *
     * 已挂起的自动贴边标记优先。没有标记时，只有「名单里的应用 + 用户离开」才接管：
     * 应用内跳转时 userLeaving 为 false，接管会拦下应用内打开新页面引起的暂停。
     */
    fun dockBasis(
        pendingMarked: Boolean,
        dockingSupported: Boolean,
        autoDockPackages: Collection<String>,
        packageName: String?,
        userLeaving: Boolean,
    ): DockBasis {
        if (pendingMarked) return DockBasis.PENDING_MARK
        val fromPause =
            dockingSupported &&
                AutoDockPolicy.shouldKeepAliveOnPause(
                    keepAliveEffective = true,
                    packages = autoDockPackages,
                    packageName = packageName,
                    userLeaving = userLeaving,
                )
        return if (fromPause) DockBasis.PAUSE_OF_LISTED_APP else DockBasis.NONE
    }

    /**
     * 任务是否由贴边挂机负责：仍在贴边浮标列表里，或本轮接管过。
     *
     * 宿主可能先摘掉贴边浮标再执行后续动作，只看贴边浮标列表会让这些动作漏过拦截。
     * 用户主动关窗期间不算：关闭是用户的明确意图，优先于保活。
     *
     * [floating] 取惰性求值：查询贴边浮标列表要走反射，任务号无效或处于关窗期间时不查询。
     */
    fun isKeptFloat(
        taskId: Int,
        closing: Boolean,
        floating: () -> Boolean,
        tracked: Boolean,
    ): Boolean =
        taskId > 0 && !closing && (floating() || tracked)

    /**
     * 可见性守卫是否生效：接管的任务保持可见，宿主做整屏重排时放行。
     *
     * 整屏重排（横竖屏切换、解锁过渡）时宿主按「任务是否可见」重新提交浮动窗口，
     * 仍按成可见会让贴边浮标里的窗口重新出现。暂停与停止的拦截不受重排影响。
     * 锁屏与息屏期间同样保持可见：应用在窗口不可见时会自行停止播放；
     * 窗口由宿主压在锁屏之下，用户只看到贴边浮标。
     */
    fun shouldKeepVisible(kept: Boolean, relayouting: Boolean): Boolean = kept && !relayouting

    /**
     * 已回到前台的应用是否让路：同包、同任务，且不是「用户离开前台页面」的那次暂停。
     *
     * 已回前台的应用仍可能留在贴边浮标列表里（点图标或任务栏切回不摘浮标）。这时再按保活
     * 接管会拦掉应用内跳转的暂停、拒绝新页面抬可见性。只豁免与前台同一任务内的记录：
     * - 同任务内的其它页面（旧页面）一律让路；
     * - 前台记录本身在可见性守卫（[foregroundExempt]）或已确认的应用内跳转中让路；
     * - 用户离开前台页面的那次暂停仍要接管保活。
     * 分身与本体同包名不同任务：前台是分身时，本体贴边任务仍要保活，不能按包名豁免。
     */
    fun foregroundYields(
        recordPackage: String?,
        recordTaskId: Int,
        foregroundPackage: String?,
        foregroundTaskId: Int,
        recordIsForeground: Boolean,
        userLeaving: Boolean,
        foregroundExempt: Boolean,
    ): Boolean {
        if (recordPackage == null || recordPackage != foregroundPackage) return false
        if (recordTaskId <= 0 || foregroundTaskId <= 0 || recordTaskId != foregroundTaskId) return false
        return (foregroundExempt && !userLeaving) || !recordIsForeground
    }

    /** 任务栈顶已是另一个同包 Activity 时，是应用内跳转而非离开应用。 */
    fun isInternalNavigation(
        recordPackage: String?,
        topPackage: String?,
        topIsSameRecord: Boolean,
    ): Boolean = !topIsSameRecord && recordPackage != null && recordPackage == topPackage

    // ==================== 可见性请求的处置 ====================

    /** 一次可见性请求的处置。 */
    enum class VisibilityAction {
        /** 与贴边挂机无关：按原参数执行。 */
        PROCEED,

        /** 用户刚点开贴边浮标，这次可见性是展开窗口：按原参数执行。 */
        PROCEED_UNFLOATING,

        /** 贴边浮标里的非游戏应用请求可见：改为不可见后执行。 */
        DENY_RAISE,

        /** 游戏应用请求不可见：改为可见后执行。 */
        KEEP_VISIBLE,

        /** 保活任务被放开可见：按原参数执行，调用方留一行放行记录。 */
        PROCEED_RELEASED,

        /** 保活任务被抬成可见：按原参数执行，调用方留一行记录。 */
        PROCEED_RAISED,
    }

    /**
     * `makeInvisible` 的处置：接管的贴边浮标任务属于游戏应用时跳过，否则按原样执行。
     *
     * 只对游戏应用保持可见。非游戏应用（视频、短剧）不保持可见：保持可见时换集会把窗口弹出来，
     * 这类应用只拦暂停与停止。
     */
    fun makeInvisible(keepVisible: () -> Boolean, game: () -> Boolean): VisibilityAction =
        if (keepVisible() && game()) VisibilityAction.KEEP_VISIBLE else VisibilityAction.PROCEED

    /**
     * `setVisibleRequested` 的处置。
     *
     * - 非游戏应用请求可见：只有「用户刚点开贴边浮标」的那一次放行，其余改为不可见。
     *   展开贴边浮标依赖这一次可见性请求，一并拒绝会让窗口停在 always_hidden 与贴边浮标坐标上，
     *   屏幕上只剩任务快照。
     * - 游戏应用请求不可见：改为可见，维持「可见但未置顶」。
     * - 其余请求按原样执行；涉及保活任务时由调用方留一行记录，用于确认是谁把窗口放开或顶出来。
     */
    fun visibleRequested(
        visible: Boolean?,
        keep: Boolean,
        game: Boolean,
        keepVisible: () -> Boolean,
        stillKept: () -> Boolean,
        unfloating: () -> Boolean,
    ): VisibilityAction {
        if (keep && !game && visible == true) {
            return if (unfloating()) VisibilityAction.PROCEED_UNFLOATING else VisibilityAction.DENY_RAISE
        }
        if (visible == false && keepVisible() && game) return VisibilityAction.KEEP_VISIBLE
        if (visible == false && stillKept()) return VisibilityAction.PROCEED_RELEASED
        if (visible == true && stillKept()) return VisibilityAction.PROCEED_RAISED
        return VisibilityAction.PROCEED
    }

    /**
     * `setVisibility` 的处置：解锁与应用切换流程直接写这一通道，不经过 `setVisibleRequested`。
     * 贴边浮标里的非游戏应用请求可见时同样拒绝，只有「用户刚点开贴边浮标」的那一次放行。
     */
    fun visibilitySet(
        visible: Boolean?,
        keep: Boolean,
        game: () -> Boolean,
        unfloating: () -> Boolean,
    ): VisibilityAction {
        if (visible == true && keep && !game()) {
            return if (unfloating()) VisibilityAction.PROCEED_UNFLOATING else VisibilityAction.DENY_RAISE
        }
        return VisibilityAction.PROCEED
    }

    // ==================== 状态迁移与暂停的处置 ====================

    /** 进入这些状态即视为任务已停止：贴边浮标任务不得迁移过去。 */
    val STOP_STATES: Set<String> = setOf("STOPPING", "STOPPED")

    /** `setState` 的处置。 */
    enum class StateAction {
        /** 与贴边挂机无关：按原样执行。 */
        PROCEED,

        /** 保活任务向停止态迁移：跳过这次调用。 */
        SKIP,

        /** 保活任务的其它状态迁移：按原样执行，调用方按状态留一行记录。 */
        PROCEED_KEPT,
    }

    fun stateChange(stateName: String?, kept: () -> Boolean): StateAction {
        if (stateName != null && stateName in STOP_STATES && kept()) return StateAction.SKIP
        if (stateName != null && kept()) return StateAction.PROCEED_KEPT
        return StateAction.PROCEED
    }

    /**
     * `schedulePauseActivity` 参数里的 userLeaving：取第一个 boolean 参数。
     * true 表示用户离开这个应用（切走或回桌面），false 多为应用内跳转，不得拦截。
     */
    fun userLeavingOf(args: List<Any?>): Boolean = args.firstOrNull { it is Boolean } as? Boolean ?: false

    // ==================== 移出贴边浮标 ====================

    /**
     * 是否拦下把保活任务放回全屏的调用。
     *
     * 三个条件缺一不可：
     * - 开关生效：关闭贴边挂机后不再拦截；
     * - 任务由贴边挂机负责：宿主把普通小窗放回全屏走的是同一个方法，不限定任务会拦下用户的正常操作；
     * - 满足以下任一情形：宿主处于锁屏或息屏（宿主在锁屏状态下会把小窗任务直接放回全屏，
     *   保活中的应用在锁屏期间自己启动新页面就会命中）、调用由应用自己启动新页面引起、
     *   或处于解锁后的过渡窗口内。
     */
    fun shouldSkipFullScreenReset(effective: Boolean, keptFloat: () -> Boolean, guarded: () -> Boolean): Boolean =
        effective && keptFloat() && guarded()

    /**
     * 放回全屏的守卫条件：锁屏/息屏始终拦截；应用自己起新页面或解锁过渡期间拦截，
     * 但用户明确从桌面恢复该任务（[userReturn]）时让路，避免把用户要看的旧任务重新按回贴边。
     */
    fun shouldGuardDesktopReturn(
        userReturn: Boolean,
        lockedOrOff: Boolean,
        selfStartOrUnlock: Boolean,
    ): Boolean = lockedOrOff || (!userReturn && selfStartOrUnlock)

    /**
     * 调用栈是否经过「应用自己启动新页面」的入口。
     * 用户点开贴边浮标时的调用栈不经过这些入口，据此区分「应用内跳转」与「用户操作」。
     */
    fun isAppStartOnStack(stack: Array<StackTraceElement>): Boolean =
        stack.any { frame ->
            val name = frame.methodName
            name.contains("startActivity") ||
                name.contains("moveTaskToFront") ||
                name.contains("resumeFocusedStacksTopActivities")
        }

    /**
     * 是否拦下把任务移出贴边浮标（移回前台）的调用：任务在贴边浮标列表里，
     * 且处于「应用在贴边浮标内自己起新页面」之后的短时窗口内。
     * 不拦时宿主会把任务移回前台并摘掉贴边浮标，这是短剧换集弹窗的根因。
     */
    fun shouldBlockEject(taskId: Int, floating: () -> Boolean, suppressActive: () -> Boolean): Boolean =
        taskId > 0 && floating() && suppressActive()

    /** 「应用在贴边浮标内自己起新页面」之后的拦截窗口是否仍然有效。 */
    fun isEjectSuppressed(nowMs: Long, suppressUntilMs: Long): Boolean = nowMs < suppressUntilMs

    /**
     * 是否为「贴边浮标里的应用自己起新页面」：来源任务在贴边浮标列表里，参数里出现了不止一个页面，
     * 且最后一个页面仍属于来源应用。
     *
     * 只识别、不改宿主的判定结果；命中后由调用方打开 [shouldBlockEject] 使用的拦截窗口。
     * 最后一个页面属于其它应用时不算：那是跳转到别的应用，不属于换集。
     */
    fun isFloatSelfStart(
        sourceTaskId: Int,
        sourcePackage: String?,
        pageCount: Int,
        lastPackage: String?,
    ): Boolean =
        sourceTaskId > 0 && sourcePackage != null && pageCount >= 2 && lastPackage == sourcePackage

    // ==================== 整屏重排的复查时点 ====================

    /**
     * 横竖屏切换后复查「贴边浮标里的窗口是否被重新提交」的时间点（毫秒）。
     * 宿主的旋转过渡可能持续数秒，只在一个时点复查会漏掉过渡结束后才出现的窗口。
     */
    val ROTATION_CHECK_DELAYS_MS: LongArray = longArrayOf(800L, 2000L, 4000L, 8000L)

    /** 旋转过渡结束后的余量（毫秒）：到达这一时点的复查收回守卫。 */
    const val ROTATION_SETTLE_MS = 800L

    /** 这次复查之后是否收回横竖屏切换守卫。 */
    fun dropsRotationGuard(delayMs: Long): Boolean = delayMs >= ROTATION_SETTLE_MS

    /** 解锁过渡期间复查「贴边浮标是否被顶出来」的时间点（毫秒）。 */
    val UNLOCK_CHECK_DELAYS_MS: LongArray = longArrayOf(800L, 1600L, 2600L)

    /** 这次复查之后是否收回解锁守卫：只有最后一个时点收回。 */
    fun dropsUnlockGuard(delayMs: Long): Boolean = delayMs == UNLOCK_CHECK_DELAYS_MS.last()
}

/** 底部横条命中区：高 32dp，两侧各让出 15% 再放宽 6dp。 */
private const val STRIP_HEIGHT_DP = 32f
private const val STRIP_SIDE_SLACK_DP = 6f
private const val STRIP_SIDE_MARGIN_PERCENT = 15

/** 点击判定：按住超过 400ms 算长按，位移超过 8dp 算滑动。 */
private const val TAP_HOLD_LIMIT_MS = 400L
private const val TAP_DRIFT_LIMIT_DP = 8f

/** 向上位移超过 4dp 即判为上滑（变迷你窗），不当作点击处理。 */
private const val TAP_UPWARD_GUARD_DP = 4f

/**
 * 「关闭小窗」底部横条档的点击判定：一次触摸是否算「点中小窗底部的横条」。
 *
 * 横条区域对齐宿主底部条，两侧留边避免窗口下沿的左右角被误判成横条。
 * 只把「按在横条上、无明显位移、时长较短」的那一次判为点击；长按与上滑（变迷你窗）
 * 一律判否，否则会拦截宿主自身的横条手势。
 */
internal object OutsideTapCloseBottomStrip {

    /** 点是否落在小窗底部横条的命中带内。 */
    fun contains(x: Float, y: Float, window: ScreenRect, density: Float): Boolean {
        if (window.isEmpty) return false
        val stripTop = window.bottom - (STRIP_HEIGHT_DP * density).toInt()
        val slack = (STRIP_SIDE_SLACK_DP * density).toInt()
        val margin = (window.right - window.left) * STRIP_SIDE_MARGIN_PERCENT / 100
        val insideX = x >= window.left + margin - slack && x <= window.right - margin + slack
        val insideY = y >= stripTop && y <= window.bottom + slack
        return insideX && insideY
    }

    /**
     * 按下到抬手是否构成一次横条点击。
     *
     * 上滑必须按方向单独判定：底部手柄上滑（变迷你窗）速度触发、位移极小，
     * 只靠位移容差拦不住，会被当成点击把窗口关掉。
     * [window] 与 [density] 只在轮到对应判定时读取，读取顺序即判定顺序。
     */
    fun isTap(
        sameWindow: Boolean,
        heldMs: Long,
        downX: Float,
        downY: Float,
        upX: Float,
        upY: Float,
        window: () -> ScreenRect?,
        density: () -> Float,
    ): Boolean {
        if (!sameWindow) return false
        if (heldMs > TAP_HOLD_LIMIT_MS) return false
        val bounds = window() ?: return false
        if (bounds.isEmpty) return false
        if (!contains(downX, downY, bounds, density())) return false
        if (!contains(upX, upY, bounds, density())) return false
        val metrics = density()
        if (downY - upY > TAP_UPWARD_GUARD_DP * metrics) return false
        val driftX = upX - downX
        val driftY = upY - downY
        val slop = TAP_DRIFT_LIMIT_DP * metrics
        return driftX * driftX + driftY * driftY <= slop * slop
    }
}

/**
 * 小窗数量超限时的驱逐顺序：把宿主排好的待驱逐列表重排成「最旧在尾部」。
 *
 * 宿主的超限判定把浮动窗口排成一个列表（头部是最新创建的），再从尾部往前踢，
 * 于是最新的窗口反而最先被收掉。重排只改列表顺序；踢谁、怎么踢、动画怎么播
 * 全部交回宿主，关闭与创建仍落在同一次超限处理里。
 */
internal object OutsideTapCloseEvictionOrder {

    /** 排序键不可用（缺失、未读到或仍为 0）时使用的值：与「最新」等价，不会被排到尾部。 */
    const val NEWEST = Long.MAX_VALUE

    /**
     * 最近活跃时间的排序键。
     *
     * 任务号只是创建顺序，而宿主会复用同应用已有的 task：被复用的窗口编号很旧但刚刚才被激活，
     * 按编号排会认错，因此以最近活跃时间为准。取不到或仍为 0 的按「最新」处理，
     * 刚打开的窗口自然排在最前，不会被当成最旧。
     */
    fun activeKey(lastActiveTime: Long?): Long =
        if (lastActiveTime != null && lastActiveTime > 0L) lastActiveTime else NEWEST

    /**
     * 就地重排：迷你窗永远靠前，然后按最近活跃时间降序，最后用任务号降序兜底。
     * 返回顺序是否发生变化。
     *
     * 不能用「上一次 addFlexibleTask 的记录」来保护新窗口：驱逐发生在 addFlexibleTask 之前，
     * 那时记录里还是上一个窗口，反而会把新窗口推到尾部被判驱逐。
     */
    fun <T> reorderOldestLast(
        tasks: MutableList<T>,
        isMiniWindow: (T) -> Boolean,
        activeKey: (T) -> Long,
        taskId: (T) -> Int,
    ): Boolean {
        if (tasks.size <= 1) return false
        val ordered =
            tasks.sortedWith(
                compareByDescending<T> { if (isMiniWindow(it)) 1 else 0 }
                    .thenByDescending(activeKey)
                    .thenByDescending(taskId)
            )
        val untouched = ordered.indices.all { ordered[it] === tasks[it] }
        if (untouched) return false
        ordered.forEachIndexed { index, task -> tasks[index] = task }
        return true
    }
}

/** 宿主「该谁退出」裁决入口的方法名前缀：超限路径与统一裁决路径各一组。 */
private val VERDICT_ENTRIES = arrayOf(
    "updateTaskMaxNum",
    "handleFlexibleExChange",
    "determineFlexibleTaskToExit",
    "setLastFlexibleTaskToExit",
)

/**
 * 退场请求是否来自宿主的「该谁退出」裁决。
 *
 * 判据是调用栈：宿主的超限裁决与统一裁决固定经过 [VERDICT_ENTRIES] 中的入口；
 * 用户手动把窗口拖到边缘走的是拖拽入口，不经过这些方法。
 * 只认裁决入口，「自动收窗」才不会把用户的手动拖动改成关闭。
 */
internal object OutsideTapCloseExitVerdict {

    fun fromSystem(stackTrace: Array<StackTraceElement>): Boolean =
        stackTrace.any { frame -> VERDICT_ENTRIES.any { marker -> frame.methodName.contains(marker) } }
}

/**
 * 「关闭小窗」的档位闸门：当前生效的档位、环境闸门与触摸区保护标记的去留。
 *
 * 档位只在两道闸门都放行时生效：小窗手势总闸（模块总开关 ×「启用交互」）与环境闸门。
 * 总闸关闭时整组小窗能力都不介入宿主；锁屏、息屏或前台应用在排除列表内时没有需要
 * 关闭的小窗，触摸还可能穿透到下层界面，因此同样按「关闭小窗」未启用处理。
 * 横屏与游戏模式不属于环境闸门：「关闭小窗」只处理已打开的小窗，不涉及呼出手势。
 */
internal object OutsideTapCloseModePolicy {

    /** 环境闸门：宿主侧模块状态允许响应，且前台应用不在排除列表内。 */
    fun environmentAllowed(moduleActive: Boolean, foregroundExcluded: Boolean): Boolean =
        moduleActive && !foregroundExcluded

    /**
     * 当前生效的档位；任一闸门关闭时为 [OutsideTapCloseMode.Disabled]。
     *
     * [environmentActive] 取惰性求值：环境闸门要读取模块状态、前台应用与锁屏状态，而本判定
     * 位于指针事件与触摸区刷新的调用热路径；小窗手势总闸关闭时不读取。
     */
    fun activeMode(
        zoomInteractionActive: Boolean,
        environmentActive: () -> Boolean,
        configured: OutsideTapCloseMode,
    ): OutsideTapCloseMode =
        if (zoomInteractionActive && environmentActive()) {
            configured
        } else {
            OutsideTapCloseMode.Disabled
        }

    /**
     * 配置变化后是否保留触摸区保护标记。
     *
     * 保护标记表示「该任务的触摸区已并入窗外区域」，刷新触摸区时会跳过带标记的任务。
     * 档位不再生效时触摸区不再并入窗外区域，标记随之清除；保留会让刷新补算误以为
     * 该任务仍受保护而跳过。
     */
    fun protectionWanted(
        environmentActive: Boolean,
        zoomInteractionActive: Boolean,
        configured: OutsideTapCloseMode,
    ): Boolean =
        environmentActive &&
            zoomInteractionActive &&
            configured != OutsideTapCloseMode.Disabled
}

/** caption 与窗口可见边界之间的缩放比容许误差。 */
private const val CAPTION_SCALE_TOLERANCE = 0.02f

/**
 * 触摸区改写的放行闸门与坐标几何。
 *
 * 改写触摸区是为了把「窗口之外、显示区之内」并进标题输入层，使窗外点击先送到模块判定。
 * 改写只在窗口是普通小窗、菜单未展开、宿主未声明忽略扩展区，且 caption 尺寸与窗口
 * 可见边界的比例可用于坐标换算时进行；底部横条档不改写，该档只认「点小窗底部横条」。
 * 每道闸门对应一个诊断原因码，排障时可以从诊断模式直接看出是哪道闸门挡下的。
 */
internal object OutsideTapCloseRegionPolicy {

    /** 放弃改写的原因码；名称即诊断日志 REGION_FAIL_ 的后缀，不得改动。 */
    enum class Reason {
        NO_TASK,
        NO_CONTROLLER,
        MODE_OFF,
        BOTTOM_TAP_NO_GUARD,
        NOT_ZOOM,
        MENU_SHOWING,
        NO_DISPLAY,
        IGNORE_REGION,
        NOT_VIEW,
        NO_BOUNDS,
        NO_DISPLAY_BOUNDS,
        CAPTION_ZERO,
        BOUNDS_EMPTY,
        SCALE_INVALID,
        SCALE_MISMATCH,
        OUTSIDE_EMPTY,
        LOCAL_OUTSIDE_EMPTY,
    }

    /** caption 的布局尺寸。 */
    data class CaptionSize(val width: Int, val height: Int)

    /**
     * 宿主状态的读取口。每个函数只在轮到对应闸门时调用一次，调用顺序即闸门顺序；
     * 未轮到的读取不会发生，宿主方法可能抛异常，多读一次就多一个失败点。
     * 读取所依赖的宿主对象由前序读取给出并作为参数传入，读取口不必自行保存状态。
     */
    class Reads(
        val task: () -> Any?,
        val controller: () -> Any?,
        val isOrdinaryZoom: (task: Any, controller: Any) -> Boolean,
        val menuShowing: (controller: Any) -> Boolean,
        val displayContent: (task: Any) -> Any?,
        val ignoreExpandRegion: (controller: Any, displayContent: Any) -> Boolean,
        val captionSize: () -> CaptionSize?,
        val visibleBounds: (controller: Any, task: Any) -> ScreenRect?,
        val displayBounds: (displayContent: Any) -> ScreenRect?,
    )

    /** 放行后计算窗外区域所需的宿主对象与缩放比。 */
    data class Window(
        val task: Any,
        val controller: Any,
        val displayContent: Any,
        val visible: ScreenRect,
        val display: ScreenRect,
        val scaleX: Float,
        val scaleY: Float,
    )

    sealed interface Verdict {
        /** 可以改写触摸区。 */
        data class Expand(val window: Window) : Verdict

        /** 不改写触摸区；[detail] 是随原因码输出的附加信息。 */
        data class Skip(val reason: Reason, val detail: String = "") : Verdict
    }

    /**
     * 逐道闸门判定是否改写本次触摸区，依据如下：
     * - 档位：底部横条档不做防穿透，不改写触摸区。
     * - 窗口形态：只有普通小窗参与「关闭小窗」，其余形态由宿主管理。
     * - 菜单与扩展区：宿主报告菜单正在显示，或声明忽略触摸区扩展时，不改写。
     * - 缩放比：caption 尺寸与窗口可见边界的比例是坐标换算的依据，两轴比例不一致时换算结果
     *   不可信，放弃改写；这项校验不能放宽，输入法高度变化时同样适用。
     */
    fun evaluate(mode: OutsideTapCloseMode, reads: Reads): Verdict {
        val task = reads.task() ?: return Verdict.Skip(Reason.NO_TASK)
        val controller = reads.controller() ?: return Verdict.Skip(Reason.NO_CONTROLLER)
        if (mode == OutsideTapCloseMode.Disabled) return Verdict.Skip(Reason.MODE_OFF)
        // 底部横条档不做防穿透：触摸区保持窗口原样，窗外点击照常落到下层应用。
        if (mode == OutsideTapCloseMode.BottomTap) return Verdict.Skip(Reason.BOTTOM_TAP_NO_GUARD)
        if (!reads.isOrdinaryZoom(task, controller)) return Verdict.Skip(Reason.NOT_ZOOM)
        if (reads.menuShowing(controller)) return Verdict.Skip(Reason.MENU_SHOWING)
        val displayContent = reads.displayContent(task) ?: return Verdict.Skip(Reason.NO_DISPLAY)
        if (reads.ignoreExpandRegion(controller, displayContent)) return Verdict.Skip(Reason.IGNORE_REGION)
        val caption = reads.captionSize() ?: return Verdict.Skip(Reason.NOT_VIEW)
        val visible = reads.visibleBounds(controller, task) ?: return Verdict.Skip(Reason.NO_BOUNDS)
        val display = reads.displayBounds(displayContent) ?: return Verdict.Skip(Reason.NO_DISPLAY_BOUNDS)
        if (caption.width <= 0 || caption.height <= 0) return Verdict.Skip(Reason.CAPTION_ZERO)
        if (visible.isEmpty || display.isEmpty) return Verdict.Skip(Reason.BOUNDS_EMPTY)
        val scaleX = (visible.right - visible.left).toFloat() / caption.width
        val scaleY = (visible.bottom - visible.top).toFloat() / caption.height
        if (!scaleUsable(scaleX, scaleY)) return Verdict.Skip(Reason.SCALE_INVALID)
        if (abs(scaleX - scaleY) > CAPTION_SCALE_TOLERANCE) {
            return Verdict.Skip(Reason.SCALE_MISMATCH, detail = scaleX.toString() + "_" + scaleY)
        }
        return Verdict.Expand(Window(task, controller, displayContent, visible, display, scaleX, scaleY))
    }

    /**
     * 窗口的可见边界：输入法避让后的边界非空时优先采用，否则取普通可见边界。
     *
     * 输入法避让会平移、裁短小窗，普通可见边界不能代表避让状态；
     * 避让边界为空说明输入法未介入该窗口，[ordinary] 只在这种情况下读取。
     */
    fun visibleBounds(imeAdjusted: ScreenRect?, ordinary: () -> ScreenRect?): ScreenRect? =
        if (imeAdjusted != null && !imeAdjusted.isEmpty) imeAdjusted else ordinary()

    /** 状态栏排除区：显示区顶部起 [barHeight] 高的一条；高度不大于 0 时无需排除，返回 null。 */
    fun statusBarExclusion(display: ScreenRect, barHeight: Int): ScreenRect? =
        if (barHeight <= 0) {
            null
        } else {
            ScreenRect(display.left, display.top, display.right, display.top + barHeight)
        }

    /**
     * 把屏幕坐标下的一个矩形单元映射回 caption 坐标系。
     *
     * 左上角向下取整、右下角向上取整：宁可多覆盖一点也不能漏掉像素。
     * 映射结果为空时返回 null。
     */
    fun toCaptionSpace(
        cell: ScreenRect,
        visible: ScreenRect,
        scaleX: Float,
        scaleY: Float,
    ): ScreenRect? {
        val left = floor((cell.left - visible.left) / scaleX).toInt()
        val top = floor((cell.top - visible.top) / scaleY).toInt()
        val right = ceil((cell.right - visible.left) / scaleX).toInt()
        val bottom = ceil((cell.bottom - visible.top) / scaleY).toInt()
        val local = ScreenRect(left, top, right, bottom)
        return local.takeUnless { it.isEmpty }
    }

    private fun scaleUsable(scaleX: Float, scaleY: Float): Boolean =
        scaleX.isFinite() && scaleY.isFinite() && scaleX > 0f && scaleY > 0f
}

/**
 * 窗外点击的放行条件：按下能否开始跟踪，以及落点是否属于「窗外」。
 *
 * 落点属于「窗外」须同时成立：在状态栏以下的显示区内；宿主未声明忽略扩展区、菜单未展开；
 * 不被输入法覆盖或处于输入法过渡期；不在宿主排除区与其它小窗的可点区域内；
 * 不在本窗口的可见边界内。任一条件不成立即判否，按下与抬手各核对一次。
 */
internal object OutsideTapCloseReleasePolicy {

    /**
     * 按下能否开始跟踪：档位生效、宿主可响应事件、单指、触摸屏手指。
     * 多指与其它输入源的事件不属于点击窗外，不跟踪。
     */
    fun pressTrackable(
        mode: OutsideTapCloseMode,
        canRespondEvent: () -> Boolean,
        singleFinger: () -> Boolean,
        fromTouchscreen: () -> Boolean,
    ): Boolean =
        mode != OutsideTapCloseMode.Disabled &&
            canRespondEvent() &&
            singleFinger() &&
            fromTouchscreen()

    /**
     * 宿主状态的读取口。每个函数只在轮到对应条件时调用，调用顺序即条件顺序；
     * 输入法读取会更新过渡闸门，条件未轮到时不得读取。
     * 显示内容对象由 [displayContent] 读出后原样回传给后续依赖它的读取，读取口不必自行保存。
     */
    interface Reads {
        /** 状态栏高度；宿主上下文不可用时为 null。 */
        fun statusBarHeight(): Int?

        fun displayContent(): Any?

        fun ignoreExpandRegion(displayContent: Any): Boolean

        fun menuShowing(): Boolean

        fun imeBlocks(displayContent: Any): Boolean

        fun insideTapExcluded(displayContent: Any): Boolean

        fun insideOtherTouchableRegion(): Boolean

        fun visibleBounds(): ScreenRect?
    }

    /** 落点 ([x], [y]) 是否属于「窗外」。 */
    fun pointOutside(x: Int, y: Int, reads: Reads): Boolean {
        val barHeight = reads.statusBarHeight() ?: return false
        if (y < barHeight) return false
        val displayContent = reads.displayContent() ?: return false
        if (reads.ignoreExpandRegion(displayContent)) return false
        if (reads.menuShowing()) return false
        if (reads.imeBlocks(displayContent)) return false
        if (reads.insideTapExcluded(displayContent)) return false
        if (reads.insideOtherTouchableRegion()) return false
        val visible = reads.visibleBounds() ?: return false
        return !visible.isEmpty && !visible.contains(x, y)
    }
}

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

/**
 * 上一次补参数注入的目标、时刻，以及这次注入是否经中转页启动。
 *
 * 目标应用用中转页二次发起同一目标时，Intent 是隐式的（component 为 null），届时取不到类名；
 * 因此「是否经中转页」必须在注入时记录，供其后的抢占判定沿用。
 *
 * [uptimeMillis] 为单调时钟来源，由注入侧提供，判定与单测不依赖系统时钟。
 */
internal class ZoomLaunchInjectMemory(private val uptimeMillis: () -> Long) {
    /** 上一次注入的目标包名。 */
    @Volatile
    var lastInjectTarget: String? = null
        private set

    @Volatile
    var lastInjectAt: Long = 0L
        private set

    /** 上一次注入的目标组件类名含 Trampoline。 */
    @Volatile
    var lastInjectTrampoline: Boolean = false
        private set

    /** 记录一次注入；[trampoline] 表示这次注入的目标组件类名含 Trampoline。 */
    fun record(target: String?, trampoline: Boolean) {
        lastInjectTarget = target
        lastInjectAt = uptimeMillis()
        lastInjectTrampoline = trampoline
    }

    /**
     * 是否为「目标应用自己的中转页二次发起同一目标」。
     *
     * 判据保持最窄，避免误伤授权与回传链路：发起方就是目标、action 为 VIEW、
     * 目标与上一次注入相同、距上一次注入不足 [ZoomLaunchRules.TRAMPOLINE_WINDOW_MS]，
     * 且上一次注入经中转页启动。
     */
    fun isTrampolineRelay(callingPackage: String?, action: String?, target: String): Boolean {
        if (callingPackage != target) return false
        if (action != ZoomLaunchRules.ACTION_VIEW) return false
        if (lastInjectTarget != target) return false
        if (uptimeMillis() - lastInjectAt >= ZoomLaunchRules.TRAMPOLINE_WINDOW_MS) return false
        return lastInjectTrampoline
    }

    /** 距上一次注入的毫秒数；诊断日志用。 */
    fun millisSinceLastInject(): Long = uptimeMillis() - lastInjectAt
}

/**
 * 「轻量打开」的补参数路径判定：在原启动的 ActivityOptions 中补小窗参数时命中的场景。
 *
 * 抢占未命中的启动进入本路径。判定只读 [ZoomLaunchRequest] 与配置快照，宿主状态经
 * [ZoomLaunchHost] 按需查询。日志不在这里输出，而是以 [ZoomLaunchLog] 交给注入侧：
 * 每个分支都有一条可检索的日志码。
 */
internal object ZoomLaunchInjectPolicy {
    /**
     * 补小窗参数时命中的场景；不满足条件时返回 null，启动交由系统处理。
     *
     * 判定按以下顺序进行，先命中先返回：
     * 1. 「启用交互」开关、已注入标记、保持全屏标记、通话界面；分身与主应用走同一套判定，
     *    执行层对分身改走系统 zoom 入口（补参数只对主用户成立）；
     * 2. 全局搜索；
     * 3. 「启用交互」开关（与全局开关并列）、锁屏、前台应用的排除列表与禁用浮窗；
     * 4. 分享流程；
     * 5. 统一目标解析与目标 / 发起方的禁用浮窗名单；
     * 6. 控制中心（磁贴、快捷入口，统一按解析后的目标判场景排除与系统目标）；
     * 7. 应用锁放行、跨应用跳转的原路返回；
     * 8. 通知点击（发起方为系统界面且携带 PendingIntent）；
     * 9. 文件选择与 SDK 回传页，不改写；
     * 10. 应用跳转（双方均为第三方的跨包启动；VIEW 的链接跳转即使携带 resultTo
     *     也由模块接管，其余携带 resultTo 的跨包启动仍让给官方）；
     * 11. 系统界面自身发起的其余启动，按通知中心 / 通知横幅区分；控制中心内点击应用图标。
     *
     * 顺序不可调整：
     * - 通知点击与文件选择都携带 resultTo，排在其后会先被应用跳转分支命中；
     * - 控制中心分支必须先于通知判定（磁贴长按同样携带 PendingIntent），
     *   且晚于目标解析与名单门禁，与抢占路径同口径。
     *
     * system_server 以 MAIN 启动的落点（系统通知、模块管理工具）不单列场景：
     * 由系统按全屏处理，模块不参与改写。
     * 未命中任何分支的来源落到末尾的「无规则」出口，原样放行。
     *
     * [request] 在「启用交互」开关通过后才读取，关闭时原样交给系统。
     */
    fun reason(
        request: () -> ZoomLaunchRequest,
        host: ZoomLaunchHost,
        log: (ZoomLaunchLog) -> Unit,
    ): ZoomLaunchReason? {
        // 注入小窗参数属于小窗链路：「启用交互」关闭后原样交给系统。
        if (!host.settings.zoomInteractionActive) return null
        val facts = request()
        if (entryClosed(facts, host, log)) return null
        // 诊断：记录进入场景判定的发起方与目标，排障时据此核对后续分支的输入。
        log(
            ZoomLaunchLog.debug {
                val label = facts.componentPackage ?: facts.intentPackage
                "ZOOM_ENTRY_c" + facts.callingUid +
                    "_r" + facts.realCallingUid +
                    "_rr" + facts.requestRealUid +
                    "_pi" + (if (facts.hasPendingIntent) 1 else 0) +
                    "_" + label +
                    "_" + facts.action +
                    "_cc" + (if (host.isFromControlCenter(label ?: "")) 1 else 0)
            },
        )
        val reason = sceneReason(facts, host, log)
        if (reason == null) logShadeLeftToNative(facts, host, log)
        return reason
    }

    /**
     * 诊断：通过入口门禁、却没有命中任何场景的通知中心 / 通知横幅启动，记录关键状态，
     * 用于区分「放行后系统原生打开」与「此处已写入参数」。
     *
     * 入口门禁拦下的启动不记录：这类启动在门禁处已有对应的原因码。
     */
    private fun logShadeLeftToNative(
        facts: ZoomLaunchRequest,
        host: ZoomLaunchHost,
        log: (ZoomLaunchLog) -> Unit,
    ) {
        if (!facts.hasPendingIntent && facts.callingPackage != KnownPackages.SYSTEM_UI) return
        log(
            ZoomLaunchLog.debug {
                val alreadyZoom = host.launchOptionsAlreadyZoom()
                "ZOOM_SHADE_DIAG_cp" + facts.callingPackage +
                    "_pi" + (if (facts.hasPendingIntent) 1 else 0) +
                    "_az" + (if (alreadyZoom) 1 else 0) +
                    "_ex" + facts.appliedMark +
                    "_ac" + facts.action.orEmpty() +
                    "_tg" + (facts.componentPackage ?: facts.intentPackage).orEmpty()
            },
        )
    }

    /**
     * 入口门禁，命中即不改写。
     *
     * 分身与主应用使用同一套门禁和场景判定；小窗启动参数只对主用户成立，
     * 分身改走系统 zoom 入口由执行层按目标用户代发（见 `ActivityStarterZoomInjector`）。
     */
    private fun entryClosed(
        facts: ZoomLaunchRequest,
        host: ZoomLaunchHost,
        log: (ZoomLaunchLog) -> Unit,
    ): Boolean {
        if (!facts.hasIntent) {
            log(ZoomLaunchLog.debug { "ZOOM_SKIP_NO_INTENT" })
            return true
        }
        // 模块侧已标记「保持全屏」的启动（分身气泡通知、来电通知）不补小窗参数；
        // 只在抢占路径检查会让通知场景的补参数仍把它改成小窗。
        if (facts.markedFullscreen) {
            log(ZoomLaunchLog.debug { "ZOOM_SKIP_MARKED_FULLSCREEN_INJECT" })
            return true
        }
        // 通话界面不补小窗参数：来电与去电都保持系统默认的全屏通话界面。
        if (facts.callActivity) {
            log(ZoomLaunchLog.debug { "ZOOM_SKIP_CALL_ACTIVITY_INJECT" })
            return true
        }
        if (facts.appliedMark == 1) {
            val label = facts.componentPackage ?: facts.intentPackage
            if (host.launchOptionsAlreadyZoom()) {
                log(ZoomLaunchLog.debug { "ZOOM_SKIP_ALREADY_APPLIED_$label" })
                return true
            }
            // 标记还在、小窗参数却没了：这次启动被其他模块重新派发过（日志显示
            // com.alphi.activitystartmanager 这类「跳转拦截器」会先拦下询问，再拿原始
            // Intent 重发一次，ActivityOptions 在这一步丢失）。按标记跳过等于永远全屏，
            // 必须重新注入。正常的两段回调里参数跟着 starter 走，不会出现参数丢失。
            log(ZoomLaunchLog.debug { "ZOOM_REAPPLY_OPTIONS_LOST_$label" })
        }
        val currentUserId = host.currentUserId()
        val targetUser = ZoomLaunchRules.zoomLaunchUser(facts, currentUserId)
        if (targetUser != currentUserId) {
            log(ZoomLaunchLog.debug { "ZOOM_CLONE_TARGET_INJECT_u$targetUser" })
        }
        return false
    }

    /**
     * 场景判定前半段：全局搜索、前台名单门禁、目标解析与控制中心。
     * 后续分支见 [afterGuardReason]。
     */
    private fun sceneReason(
        facts: ZoomLaunchRequest,
        host: ZoomLaunchHost,
        log: (ZoomLaunchLog) -> Unit,
    ): ZoomLaunchReason? {
        // 全局搜索（桌面下拉）必须最先短路：桌面以 startActivityForResult 拉起搜索页，
        // 携带 resultTo 且 action 不是 MAIN，交给后面的「应用跳转」分支就会被改成小窗。
        if (facts.action == ZoomLaunchRules.ACTION_GLOBAL_SEARCH) {
            log(ZoomLaunchLog.info { "ZOOM_SKIP_GLOBAL_SEARCH" })
            return null
        }
        // 「轻量打开」是启动入口的改写开关：关闭时全部回到系统默认的全屏行为。
        if (!host.settings.zoomInteractionActive) {
            log(ZoomLaunchLog.info { "ZOOM_SCENES_ALL_OFF" })
            return null
        }
        // 锁屏与息屏状态下不改写任何启动：此时系统正在显示锁屏界面或恢复桌面，
        // 注入的参数会让窗口创建在锁屏之下，或表现为「小窗悬浮在全屏之上」。
        // 抢占路径有同一条判定；补参数路径也必须拦截，否则即使系统界面侧拒绝改写，
        // 锁屏下从通知中心点开的通知仍会被补成小窗。
        if (!host.isDeviceUnlocked()) {
            log(ZoomLaunchLog.debug { "ZOOM_SKIP_KEYGUARD" })
            return null
        }
        // 排除列表：该应用在前台时停用模块全部功能，判定点与全局开关并列，
        // 因此通知点击、磁贴、中转页抢占、应用跳转全部一并失效。
        if (host.isForegroundExcluded()) {
            log(ZoomLaunchLog.info { "ZOOM_SKIP_BLACKLIST_FOREGROUND" })
            return null
        }
        // 禁用浮窗：该列表内的应用在前台时，任何启动都不改写。
        // 与排除列表分开判定、分开打日志，排障时能看出是哪一层拦下的。
        if (host.isForegroundZoomExcluded()) {
            log(ZoomLaunchLog.debug { "ZOOM_SKIP_ZOOM_EXCLUDED" })
            return null
        }
        // 分享流程（SEND / SEND_MULTIPLE / SENDTO / CHOOSER）一律不改写，与抢占路径同口径：
        // 目标通常是应用的中转页（如 QQ 的 JumpActivity），分享流程依赖它的生命周期；
        // 开成小窗后，退场时要么被系统收成贴边浮标，要么被收窗关掉，都会导致分享跳转失败。
        // 与文件选择、授权页同一口径，统一在入口处放行。
        if (facts.action in ZoomLaunchRules.SHARE_FLOW_ACTIONS) {
            log(ZoomLaunchLog.debug { "ZOOM_SKIP_SHARE_FLOW_ac" + facts.action })
            return null
        }
        // 通知点击经 PendingIntent 下发，发起方为系统界面。
        //
        // 常规通知由系统界面的通知启动入口改写参数，此处若再次写入会覆盖系统已设定的
        // 值；但系统通知（如电池、下载完成）走的是另一条路径，系统界面并不改写。
        // 因此不在这里放弃，改为交由下方判定处理：已被改写的启动会在 alreadyZoom
        // 处原样放行，未改写的才补写参数。
        val systemUiPending = facts.hasPendingIntent && facts.callingPackage == KnownPackages.SYSTEM_UI

        // 大量跳转以 action 隐式启动，没有显式组件；按目标用户解析出目标包后才能参与判定。
        val target =
            ZoomLaunchRules.launchTarget(facts) {
                host.resolveImplicitTarget(
                    ZoomLaunchRules.zoomLaunchUser(facts, host.currentUserId()),
                )
            } ?: run {
                log(ZoomLaunchLog.debug { "ZOOM_SKIP_NO_TARGET_ac" + facts.action.orEmpty() })
                return null
            }
        if (targetClosed(facts, host, target, log)) return null

        // 控制中心（磁贴、快捷入口）：统一目标解析与名单门禁之后判定，与抢占路径同口径；
        // 必须先于通知分支：磁贴长按等入口同样携带 PendingIntent，
        // 若先按 PendingIntent 判，这次启动就会落到「通知中心」开关下，两个开关互相串。
        if (ZoomLaunchRules.isControlCenterLaunch(facts)) {
            if (!host.settings.zoomLaunchControlCenterEffective) {
                log(ZoomLaunchLog.debug { "ZOOM_SKIP_CC_OFF" })
                return null
            }
            if (target in ZoomLaunchRules.SKIP_TARGETS_FOR_TILES) {
                log(ZoomLaunchLog.debug { "ZOOM_SKIP_CC_TARGET_tg" + target })
                return null
            }
            if (host.settings.isZoomSceneExcluded(ZoomScenario.ControlCenter, target)) {
                log(ZoomLaunchLog.debug { "ZOOM_SKIP_CC_SCENE_tg" + target })
                return null
            }
            return ZoomLaunchReason.ControlCenter
        }
        // 应用锁放行：系统在 ActivityStarter 之前就拦掉了用户那次启动，解锁成功后由安全
        // 中心拿被拦截的原意图（MAIN + resultTo）把目标重新拉起。它不属于应用跳转，而是
        // 「用户点进来的那次启动」被守卫接手后继续执行，形态必须跟原入口一致——密码页本身
        // 不改写，此处再开成小窗会让同一流程前后形态不一致（表现为解锁后直接进了小窗）。
        val callingPackage = facts.callingPackage
        if (callingPackage != null && callingPackage in ZoomLaunchRules.GUARD_CALLERS) {
            log(ZoomLaunchLog.debug { "ZOOM_SKIP_GUARD_LAUNCH_cp" + callingPackage + "_tg" + target })
            return null
        }
        return afterGuardReason(facts, host, systemUiPending, target, log)
    }

    /**
     * 与目标相关的门禁：system_server 代发的启动、目标与发起方的禁用浮窗名单。
     *
     * 返回 true 表示不改写，启动交由系统处理。
     */
    private fun targetClosed(
        facts: ZoomLaunchRequest,
        host: ZoomLaunchHost,
        target: String,
        log: (ZoomLaunchLog) -> Unit,
    ): Boolean {
        // 系统/服务代发启动：没有启动入口的应用（如设备互联 com.oplus.linker）靠服务
        // 在后台代为发起，前台往往还是别的应用，只有「目标包」这一维度能判准。
        // 这里只针对「排除列表 / 禁用浮窗」里的目标包回退成全屏（透明 Activity 在小窗里
        // 会露出一块深色面板），其余系统代发不受影响。
        if (facts.callingPackage == ZoomLaunchRules.SYSTEM_SERVER_PACKAGE &&
            facts.action == ZoomLaunchRules.ACTION_MAIN &&
            (host.isZoomExcluded(target) || host.isExcluded(target))
        ) {
            log(ZoomLaunchLog.info { "ZOOM_SKIP_SYSTEM_LAUNCH_EXCLUDED_tg" + target })
            return true
        }
        // 禁用浮窗（目标维度）：命中「禁用浮窗」的应用，不以任何形式的小窗打开。
        if (host.isZoomExcluded(target)) {
            log(ZoomLaunchLog.debug { "ZOOM_SKIP_EXCLUDED_TARGET_$target" })
            return true
        }
        // 禁用浮窗（发起方维度）：禁用浮窗内的应用代发的启动同样全屏。
        // 设备互联这类应用常在后台代发（前台仍是别的应用），只按目标包名拦不住。
        if (host.isZoomExcluded(facts.callingPackage)) {
            log(ZoomLaunchLog.debug { "ZOOM_SKIP_EXCLUDED_CALLER_" + facts.callingPackage })
            return true
        }
        return false
    }

    /**
     * 场景判定中段：跨应用跳转的原路返回、通知点击、不改写的流程页、应用跳转。
     * 前置分支见 [sceneReason]，后续分支见 [fallbackReason]。
     *
     * [systemUiPending] 表示发起方为系统界面且携带 PendingIntent；[target] 为解析出的目标包名。
     */
    private fun afterGuardReason(
        facts: ZoomLaunchRequest,
        host: ZoomLaunchHost,
        systemUiPending: Boolean,
        target: String,
        log: (ZoomLaunchLog) -> Unit,
    ): ZoomLaunchReason? {
        // 目标应用完成操作后重新唤起发起方，特征与主动跳转相同（跨包、携带 resultTo），
        // 但这次启动用于回到原应用，不参与小窗改写。关闭小窗交由系统的返回入口处理。
        if (host.consumeInterAppReturn(facts.callingPackage, target)) {
            log(ZoomLaunchLog.debug { "ZOOM_INTER_APP_RETURN" })
            return null
        }

        // 通知点击：目标非系统组件时按小窗启动。
        if (systemUiPending) {
            if (target !in ZoomLaunchRules.SKIP_TARGETS) {
                if (!ZoomLaunchRules.notificationAllowed(host.settings, target, host)) {
                    log(ZoomLaunchLog.debug { "ZOOM_SKIP_NOTICE_OFF_tg" + target })
                    return null
                }
                return ZoomLaunchReason.Notification
            }
            log(ZoomLaunchLog.debug { "ZOOM_SKIP_NOTIFICATION_SYSTEM_TARGET_$target" })
            return null
        }

        // 文件选择类界面不改写：这类页面依赖完整的列表与预览布局，
        // 在小窗内可用性差，且调用频繁。该判定先于其余分支，避免被结果回传条件命中。
        if (facts.action in ZoomLaunchRules.PICKER_ACTIONS) {
            log(ZoomLaunchLog.debug { "ZOOM_SKIPPED_PICKER" })
            return null
        }

        // SDK 回传页：应用之间的「结果回传 / 登录回调」拉起的是对方包里的 Entry/Auth
        // Activity，Intent 不带 action（例如 QQ → B站 com.tencent.tauth.AuthActivity、
        // QQ → 微信 com.tencent.mm.plugin.base.stub.WXEntryActivity）。这类页面存活极短，
        // 开成小窗会表现为分享结束后再次弹出小窗，按流程界面与分享面板同一口径处理。
        //
        // 判据只能用 action：注入发生在 execute 阶段，此时 component 还没解析出来
        // （日志里 cn=-，要到 executeRequest 才是 AuthActivity），按组件名排除拿不到依据。
        // 无 action 的跨应用启动必然是「跳到对方某个具体页面」，不是用户主动打开另一个应用。
        //
        // 判据必须同时满足「目标是用户上一个所在的应用」：微信/QQ 的分享入口
        // （WXEntryActivity 等）同样为空 action；仅按 action 判断会将主动分享一并误判。
        val callingPackage = facts.callingPackage
        if (callingPackage != null &&
            facts.action.isNullOrEmpty() &&
            target == host.previousForeground() &&
            host.isThirdPartyApplication(callingPackage) &&
            host.isThirdPartyApplication(target)
        ) {
            log(ZoomLaunchLog.debug { "ZOOM_SKIP_SDK_CALLBACK_cp" + callingPackage + "_tg" + target })
            return null
        }

        // 带 resultTo 的跨应用启动（登录、授权、选图、分享回传）默认交给官方处理：
        // 官方自己就会把这类流程放进小窗，模块再补参数或另起一次启动都会打断回传链路。
        // 桌面同样以 startActivityForResult 启动应用，但这批启动已在前置条件里排除。
        //
        // 例外是链接跳转（见 [ZoomLaunchRules.isLinkJump]）：官方对它的小窗能力依赖
        // 「源任务本身是小窗 + 源包在 acrossTaskJump 白名单」，全屏源与普通应用两条都不满足，
        // 放行即等于必然全屏（日志显示目标新起全屏任务、全程没有 AcrossTaskJump 判定）。
        // 因此链接跳转由模块接管，继续走下方「应用跳转」分支注入小窗参数。
        if (facts.hasResultTo && !ZoomLaunchRules.isLinkJump(facts, host.settings, host, target)) {
            log(ZoomLaunchLog.debug { "ZOOM_SKIP_RESULT_TO_SYSTEM_cp" + facts.callingPackage + "_tg" + target })
            return null
        }

        // 跨应用启动：发起方与目标均为第三方应用且不同包（判据见 [ZoomLaunchRules.isInterAppLaunch]）。
        if (ZoomLaunchRules.isInterAppLaunch(facts, host, target)) {
            if (!host.settings.zoomLaunchInterAppEffective) {
                log(ZoomLaunchLog.debug { "ZOOM_SKIP_INTER_APP_OFF_tg" + target })
                return null
            }
            if (host.settings.isZoomSceneExcluded(ZoomScenario.InterApp, target)) {
                log(ZoomLaunchLog.debug { "ZOOM_SKIP_INTER_APP_SCENE_tg" + target })
                return null
            }
            return ZoomLaunchReason.InterApp
        }
        return fallbackReason(facts, host, target, log)
    }

    /**
     * 场景判定末段：系统目标、系统界面发起的启动、控制中心内点击应用图标、无规则出口。
     * 前置分支见 [afterGuardReason]。
     */
    private fun fallbackReason(
        facts: ZoomLaunchRequest,
        host: ZoomLaunchHost,
        target: String,
        log: (ZoomLaunchLog) -> Unit,
    ): ZoomLaunchReason? {
        if (target in ZoomLaunchRules.SKIP_TARGETS) {
            log(ZoomLaunchLog.debug { "ZOOM_SKIP_SYSTEM_TARGET_$target" })
            return null
        }
        // 来自系统界面的启动：控制中心已按专用标记在前面处理完，
        // 这里剩下的就是通知中心 / 通知横幅点击。
        val fromSystemUi = ZoomLaunchRules.isFromSystemUi(facts, host.systemUiUid())
        if (fromSystemUi) {
            // 通知中心 / 通知横幅点击：系统界面未注入时不会写入小窗参数，此处兜底补注入。
            // 已带小窗参数的那次由调用方按 alreadyZoom 原样放行，不会重复写。
            if (facts.hasPendingIntent &&
                ZoomLaunchRules.notificationAllowed(host.settings, target, host) &&
                target !in ZoomLaunchRules.SKIP_TARGETS
            ) {
                return ZoomLaunchReason.Notification
            }
            log(ZoomLaunchLog.debug { "ZOOM_LEFT_SHADE_TO_NATIVE" })
            return null
        }
        // 控制中心内点击应用图标时，ColorOS 转由桌面代理启动，发起 uid 为桌面。
        // 系统在 OplusListManagerImpl 中记录该包来自控制中心，据此判定。
        //
        // 排除通知点击：记录按包名保留，该应用从控制中心启动过一次后，
        // 点它的通知同样会命中，通知中心点击被算成控制中心启动、跟着另一个开关走。
        if (!facts.hasPendingIntent && host.isFromControlCenter(target)) {
            // 与控制中心磁贴共用同一开关：从用户视角二者均为「在控制中心打开应用」。
            if (!host.settings.zoomLaunchControlCenterEffective) {
                log(ZoomLaunchLog.debug { "ZOOM_SKIP_CC_APP_OFF_tg" + target })
                return null
            }
            if (host.settings.isZoomSceneExcluded(ZoomScenario.ControlCenter, target)) {
                log(ZoomLaunchLog.debug { "ZOOM_SKIP_CC_SCENE_tg" + target })
                return null
            }
            return ZoomLaunchReason.ControlCenterLauncher
        }
        // 桌面图标点击不记录跳过原因，避免掩盖真正的异常。
        if (!ZoomLaunchRules.isLauncherIconLaunch(facts, host.launcherUids())) {
            log(
                ZoomLaunchLog.debug {
                    "ZOOM_SKIP_NO_RULE_cp" + facts.callingPackage +
                        "_tg" + target +
                        "_ac" + facts.action.orEmpty() +
                        "_rt" + (if (facts.hasResultTo) 1 else 0) +
                        "_su" + (if (fromSystemUi) 1 else 0)
                },
            )
        }
        return null
    }
}

/** 抢占判定的结论：是否改走系统 zoom 入口代发，以及代发时使用的目标包名。 */
internal class ZoomLaunchPreempt(val eligible: Boolean, val target: String?) {
    companion object {
        /** 被门禁拦下：不改写，原启动照常执行，此时没有可用的目标包名。 */
        internal val BLOCKED = ZoomLaunchPreempt(eligible = false, target = null)
    }
}

/**
 * 「轻量打开」的抢占路径判定：是否改走系统 zoom 入口代发这次启动。
 *
 * 下列情形无法在原启动上补参数，只能由系统 zoom 入口重新发起：后台代发的启动（复制链接）、
 * 目标应用经中转页的二次启动（应用跳转）、需要系统过渡动画的通知点击与控制中心入口。
 * 分身与主应用按同一套场景与开关判定；分身启动的目标用户、显式组件解析与代发在注入侧完成。
 *
 * 判定只读 [ZoomLaunchRequest] 与配置快照，宿主状态经 [ZoomLaunchHost] 按需查询。
 * 日志不在这里输出，而是以 [ZoomLaunchLog] 交给注入侧：每个分支都有一条可检索的日志码。
 */
internal object ZoomLaunchPreemptPolicy {
    /**
     * 是否改走系统 zoom 入口代发这次启动。
     *
     * 返回 [ZoomLaunchPreempt.BLOCKED] 或 [ZoomLaunchPreempt.eligible] 为 false 时，
     * 原启动照常执行。
     *
     * [request] 在前置门禁通过后才读取：开关关闭或前台应用命中名单时不读取启动事实，
     * 与「关闭后该分支不做任何改动」的口径一致。
     * [settings] 为进入本次判定时的配置快照，整条路径沿用同一份，保证同一次启动内开关取值一致。
     * [stage] 为挂钩点名称（execute / executeRequest），只用于在日志码中区分两次回调。
     */
    fun eligible(
        stage: String,
        settings: ModuleSettingsSnapshot,
        request: () -> ZoomLaunchRequest,
        host: ZoomLaunchHost,
        memory: ZoomLaunchInjectMemory,
        log: (ZoomLaunchLog) -> Unit,
    ): ZoomLaunchPreempt {
        if (entryClosed(stage, settings, request, host, log)) return ZoomLaunchPreempt.BLOCKED
        val facts = request()
        val fromSystemUi = ZoomLaunchRules.isFromSystemUi(facts, host.systemUiUid())
        val target =
            ZoomLaunchRules.preemptTarget(facts)
                ?: run {
                    log(ZoomLaunchLog.debug { "ZOOM_SKIP_PREEMPT_NO_TARGET_$stage" })
                    return ZoomLaunchPreempt.BLOCKED
                }
        if (targetClosed(stage, facts, host, target, log)) return ZoomLaunchPreempt.BLOCKED
        // 带 resultTo 的跨应用启动（登录、授权、选图、分享回传）一律不做改写：
        // 官方自己就会把这类流程放进小窗，模块另起一次启动反而会打断回传链路，
        // 表现为授权窗不关闭、登录页白屏。
        //
        // 例外只有一个：目标应用自己的「中转页」二次发起同一目标（Via 用
        // mark.via/.Trampoline 接链接）。它的结果只给自己用，放行就等于必然退化成
        // 全屏；判据限定得很窄：Activity 名含 Trampoline、由目标自己发起、action 为
        // VIEW、距上次注入 3 秒内。
        val trampolineRelay =
            facts.hasResultTo && memory.isTrampolineRelay(facts.callingPackage, facts.action, target)
        if (facts.hasResultTo && !trampolineRelay) {
            // 桌面图标点击不记录跳过原因，避免掩盖真正的异常。
            if (ZoomLaunchRules.isLauncherIconLaunch(facts, host.launcherUids())) {
                return ZoomLaunchPreempt.BLOCKED
            }
            log(
                ZoomLaunchLog.debug {
                    "ZOOM_SKIP_RESULT_TO_cp" + facts.callingPackage +
                        "_tg" + target +
                        "_ac" + facts.action.orEmpty() +
                        "_li" + (memory.lastInjectTarget ?: "-") +
                        "_tp" + (if (memory.lastInjectTrampoline) 1 else 0) +
                        "_ag" + memory.millisSinceLastInject()
                },
            )
            return ZoomLaunchPreempt.BLOCKED
        }
        val sceneEligible = sceneEligible(facts, settings, host, fromSystemUi, target, trampolineRelay)
        log(
            ZoomLaunchLog.debug {
                "ZOOM_DECISION_" + stage +
                    "_ok" + sceneEligible +
                    "_pi" + (if (facts.hasPendingIntent) 1 else 0) +
                    "_su" + (if (fromSystemUi) 1 else 0) +
                    "_cp" + facts.callingPackage +
                    "_tg" + target
            },
        )
        return ZoomLaunchPreempt(eligible = sceneEligible, target = target)
    }

    /**
     * 与目标无关的前置门禁，命中即拦下。
     *
     * 返回 true 表示不改写，原启动照常执行。
     */
    private fun entryClosed(
        stage: String,
        settings: ModuleSettingsSnapshot,
        request: () -> ZoomLaunchRequest,
        host: ZoomLaunchHost,
        log: (ZoomLaunchLog) -> Unit,
    ): Boolean {
        // 抢占开小窗属于小窗链路：「启用交互」关闭后不再改写任何启动。
        if (!settings.zoomInteractionActive) {
            log(ZoomLaunchLog.debug { "ZOOM_SKIP_DISABLED_$stage" })
            return true
        }
        // 排除列表内的应用在前台时停用模块全部功能，抢占这条快捷通道一并失效。
        if (host.isForegroundExcluded()) {
            log(ZoomLaunchLog.debug { "ZOOM_SKIP_BLACKLIST_PREEMPT_$stage" })
            return true
        }
        // 禁用浮窗内的应用在前台时，抢占同样不做。
        if (host.isForegroundZoomExcluded() && settings.zoomInteractionActive) {
            log(ZoomLaunchLog.debug { "ZOOM_SKIP_ZOOM_EXCLUDED_PREEMPT_$stage" })
            return true
        }
        val facts = request()
        if (!facts.hasIntent) {
            log(ZoomLaunchLog.debug { "ZOOM_SKIP_PREEMPT_NO_INTENT_$stage" })
            return true
        }
        // 通话界面保持全屏：来电接听不能落进小窗。
        if (facts.callActivity) {
            log(ZoomLaunchLog.debug { "ZOOM_SKIP_CALL_ACTIVITY_$stage" })
            return true
        }
        // 模块侧代发的启动（更多面板里的快捷方式）显式要求保持全屏：按组件推测会误伤
        // 真正该开小窗的应用启动，只有发起方自己知道这次是不是快捷方式。
        if (facts.markedFullscreen) {
            log(ZoomLaunchLog.debug { "ZOOM_SKIP_MARKED_FULLSCREEN_$stage" })
            return true
        }
        // 分身与主应用走同一套场景判定；这里只记录实际目标用户，代发时按该用户走系统 zoom 入口。
        val currentUserId = host.currentUserId()
        val targetUser = ZoomLaunchRules.zoomLaunchUser(facts, currentUserId)
        if (targetUser != currentUserId) {
            log(ZoomLaunchLog.debug { "ZOOM_CLONE_TARGET_" + stage + "_u" + targetUser })
        }
        return false
    }

    /**
     * 与目标相关的门禁：分享流程、目标与发起方的禁用浮窗名单。
     *
     * 返回 true 表示不改写，原启动照常执行。
     */
    private fun targetClosed(
        stage: String,
        facts: ZoomLaunchRequest,
        host: ZoomLaunchHost,
        target: String,
        log: (ZoomLaunchLog) -> Unit,
    ): Boolean {
        // 分享流程（SEND / SEND_MULTIPLE / SENDTO / CHOOSER）一律不抢占：官方会把
        // 分享页放进小窗，模块另起一次系统级启动会丢掉 content:// 的读授权，
        // 目标应用读不到文件，分享直接失败。
        if (facts.action in ZoomLaunchRules.SHARE_FLOW_ACTIONS) {
            log(ZoomLaunchLog.debug { "ZOOM_SKIP_SHARE_FLOW_PREEMPT_$stage" })
            return true
        }
        // 目标在禁用浮窗内，抢占不做。
        if (host.isZoomExcluded(target)) {
            log(ZoomLaunchLog.debug { "ZOOM_SKIP_EXCLUDED_TARGET_PREEMPT_$target" })
            return true
        }
        // 发起方在禁用浮窗内，其代发的启动同样不抢占。
        if (host.isZoomExcluded(facts.callingPackage)) {
            log(ZoomLaunchLog.debug { "ZOOM_SKIP_EXCLUDED_CALLER_PREEMPT_" + facts.callingPackage })
            return true
        }
        return false
    }

    /**
     * 场景判定，先命中先返回：
     * 1. 锁屏与息屏状态下不接管任何启动；
     * 2. 复制链接：系统分发服务代发的第三方启动；
     * 3. 应用跳转：目标应用的中转页二次发起同一目标；
     * 4. 控制中心的磁贴与快捷入口；
     * 5. 通知中心与通知横幅点击；
     * 6. 系统界面发起的其余启动，归入控制中心。
     *
     * 控制中心必须先于通知点击判定：磁贴长按等入口同样携带 PendingIntent，
     * 先按 PendingIntent 归类会把这次启动算到通知中心开关下，两个开关互相串。
     */
    private fun sceneEligible(
        facts: ZoomLaunchRequest,
        settings: ModuleSettingsSnapshot,
        host: ZoomLaunchHost,
        fromSystemUi: Boolean,
        target: String,
        trampolineRelay: Boolean,
    ): Boolean =
        when {
            // 锁屏与息屏状态下不接管任何启动：此时系统正在显示锁屏界面或恢复桌面，
            // 抢占会使窗口创建在锁屏之下，解锁前不可见，表现为点击无响应。
            !host.isDeviceUnlocked() -> false

            // 第三方应用把 Intent 交给系统分发服务代发（酷安点链接 → 浏览器就属这类）：
            // 该启动由后台发起，往 options 里注入小窗参数会被柔性任务控制器拒绝
            // （adjustOptionsForFlexibleTask reason:9），窗口创建不出来，表现为点击无反应。
            // 只能改走系统 zoom 入口重发；重发失败时原启动照常进行，退化为全屏。
            host.pendingDispatchOwner() != null &&
                settings.zoomLaunchClipboardEffective &&
                !settings.isZoomSceneExcluded(ZoomScenario.Clipboard, target) &&
                target !in ZoomLaunchRules.SKIP_TARGETS -> true

            // 目标应用自己用中转页（Via 的 .Trampoline 就属这类）二次发起同一目标的 VIEW：
            // 第一次注入的 options 会在第二次启动时被 adjustOptionsForFlexibleTask 以 reason:9 拒绝，
            // 结果退化成全屏。判据是「目标自己发起 + 目标与前一次注入相同 + 3 秒内」。
            settings.zoomLaunchInterAppEffective &&
                !settings.isZoomSceneExcluded(ZoomScenario.InterApp, target) &&
                target !in ZoomLaunchRules.SKIP_TARGETS &&
                trampolineRelay -> true

            // 控制中心必须先于「通知」判定：磁贴长按等入口同样携带 PendingIntent，
            // 若先按 PendingIntent 判，这次启动就会落到「通知中心」开关下，两个开关互相串。
            ZoomLaunchRules.isControlCenterLaunch(facts) ->
                settings.zoomLaunchControlCenterEffective &&
                    !settings.isZoomSceneExcluded(ZoomScenario.ControlCenter, target) &&
                    target !in ZoomLaunchRules.SKIP_TARGETS_FOR_TILES

            // 通知中心与通知横幅：系统界面正常注入时，通知入队那一刻就把小窗参数写进
            // PendingIntent。但 execute 阶段还读不到那份 options（az 恒为假），
            // 这里先按系统 zoom 入口代发；代发失败再走补参数路径兜底。
            facts.hasPendingIntent ->
                fromSystemUi &&
                    ZoomLaunchRules.notificationAllowed(settings, target, host) &&
                    target !in ZoomLaunchRules.SKIP_TARGETS &&
                    !host.launchOptionsAlreadyZoom()

            // 控制中心磁贴的长按入口与通知点击一样，需要系统 zoom 启动才带过渡动画；
            // 该路径允许打开系统设置页，仅排除系统界面自身。
            fromSystemUi ->
                settings.zoomLaunchControlCenterEffective &&
                    !settings.isZoomSceneExcluded(ZoomScenario.ControlCenter, target) &&
                    target !in ZoomLaunchRules.SKIP_TARGETS_FOR_TILES

            else -> false
        }
}
