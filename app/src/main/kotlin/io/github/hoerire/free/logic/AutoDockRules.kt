package io.github.hoerire.free.logic

import io.github.hoerire.free.config.KnownPackages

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
 * 唯一的例外是流程性的临时界面（权限弹窗、分享面板、文件选择、应用锁、锁屏所在的
 * SystemUI 等）：它们只是盖在原应用上面等一个结果，原应用并没有真正退到后台，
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
     * 一次前台切换是否构成「名单里的应用回到后台」。
     *
     * 已经在小窗/迷你/贴边的任务由调用方按任务状态排除；用户主动关窗也由调用方排除。
     *
     * [sameInstance] 表示切换前后是**同一个任务实例**（包名与任务号都一致）。分身与
     * 主应用共用包名，只看包名会把「主应用 ↔ 分身」当成「没切换」——两个微信互相
     * 覆盖时自动贴边就失效了；调用方按任务号判断后把它传进来。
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
