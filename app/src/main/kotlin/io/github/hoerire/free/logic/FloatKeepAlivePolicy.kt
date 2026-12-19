package io.github.hoerire.free.logic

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
