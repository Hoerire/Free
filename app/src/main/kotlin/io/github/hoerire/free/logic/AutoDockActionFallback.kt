package io.github.hoerire.free.logic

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
