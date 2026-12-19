package io.github.hoerire.free.logic

import io.github.hoerire.free.config.PinnedTarget

/** 对系统发起的窗口退出请求，模块要做什么。 */
enum class CloseDecision {
    /** 不干预，保持系统原行为。 */
    KeepOriginal,

    /** 把“收成贴边浮标”换成“退出到后台”（关闭），并隐藏该任务 surface。 */
    ReplaceWithToBack,
}

/**
 * 开启「自动收窗」时，系统裁决要收成贴边浮标的退出都改成关闭。
 *
 * 不看触发入口：菜单、面板、桌面、通知、应用内跳转都会触发，逐个识别一定会漏。
 * 用户拖到边缘走拖拽入口，不属于系统裁决，保持原样。
 */
object ClosePolicy {
    fun decide(
        autoCloseEnabled: Boolean,
        isFloatExitStrategy: Boolean,
        fromSystemVerdict: Boolean,
    ): CloseDecision =
        if (autoCloseEnabled && isFloatExitStrategy && fromSystemVerdict) {
            CloseDecision.ReplaceWithToBack
        } else {
            CloseDecision.KeepOriginal
        }
}

/**
 * 桌面手势起手门禁：返回 null 表示可以开始跟踪，否则返回可读的拒绝原因。
 *
 * 纯逻辑：环境原因（锁屏/横屏/游戏模式/输入法/排除列表/系统面板等）由调用方先算好再传入，
 * 方便单测覆盖优先级。顺序为：总开关 → 浮层/面板 → 环境门禁 → 桌面在前台 →
 * 触摸屏单指 → 底角热区（整条流让给底角手势）。
 */
internal object DesktopSwipePanelPolicy {
    fun startBlockReason(
        switchActive: Boolean,
        overlayPresent: Boolean,
        environmentBlockReason: String?,
        foregroundInLauncher: Boolean,
        fromTouchscreen: Boolean,
        singleFinger: Boolean,
        inCornerZone: Boolean,
    ): String? =
        when {
            !switchActive -> "SWITCH_OFF"
            overlayPresent -> "OVERLAY_PRESENT"
            environmentBlockReason != null -> "ENV_" + environmentBlockReason
            !foregroundInLauncher -> "NOT_LAUNCHER"
            !fromTouchscreen -> "NOT_TOUCHSCREEN"
            !singleFinger -> "NOT_SINGLE_FINGER"
            inCornerZone -> "CORNER_ZONE"
            else -> null
        }
}

/**
 * 桌面「上下滑动」打开「更多」面板的手势识别。
 *
 * 语义：单指在桌面上先快速上滑一段，再折返下滑一段，整段在
 * [FAST_MS] 内完成即命中；命中后由调用方在当帧执行动作并抢流，后续移动与抬手
 * 不再重复触发（[isTriggered] 保持到 [end]）。
 *
 * 纯状态机，不依赖 Android 的 MotionEvent，方便单测；坐标使用 rawY（屏幕坐标）。
 */
internal class DesktopSwipePanelTracker {
    private enum class Phase { Idle, WaitingUp, WaitingDown, Triggered }

    private var phase = Phase.Idle
    private var downY = 0f
    private var peakY = 0f
    private var startedAt = 0L

    /** 正在跟踪一段上滑/折返手势（尚未命中）。 */
    val isTracking: Boolean
        get() = phase == Phase.WaitingUp || phase == Phase.WaitingDown

    /** 本次流已命中：调用方应保持抢流直到抬手/取消，但不再重复执行动作。 */
    val isTriggered: Boolean
        get() = phase == Phase.Triggered

    /** 按下：从 [y] 开始跟踪，[now] 为本次手势起点时间。 */
    fun begin(y: Float, now: Long) {
        reset()
        phase = Phase.WaitingUp
        downY = y
        peakY = y
        startedAt = now
    }

    /**
     * 处理一次移动。
     *
     * 返回 true 表示本帧命中（上滑已满足且自最高点折返下滑够长），调用方应在当帧
     * 校验门禁并执行动作；命中后的后续移动返回 false，由 [isTriggered] 判断状态。
     * 超时（超过 [FAST_MS]）会放弃本次跟踪并回到 Idle。
     */
    fun move(y: Float, now: Long, density: Float): Boolean {
        if (phase != Phase.WaitingUp && phase != Phase.WaitingDown) return false
        if (now - startedAt > FAST_MS) {
            reset()
            return false
        }
        val unit = density.takeIf { it.isFinite() && it > 0f } ?: 1f
        if (y < peakY) peakY = y
        return when (phase) {
            Phase.WaitingUp -> {
                if (downY - y >= UP_DP * unit) phase = Phase.WaitingDown
                false
            }
            Phase.WaitingDown -> {
                if (y - peakY >= DOWN_DP * unit) {
                    phase = Phase.Triggered
                    true
                } else {
                    false
                }
            }
            else -> false
        }
    }

    /** 抬手/取消：返回 true 表示本次流已命中过动作；调用后状态清空（不重复触发）。 */
    fun end(): Boolean {
        val consumed = phase == Phase.Triggered
        reset()
        return consumed
    }

    /** 多指按下 / 门禁拒绝 / 设置关闭：放弃本次流，已执行的动作不回滚。 */
    fun cancel() {
        reset()
    }

    fun reset() {
        phase = Phase.Idle
        downY = 0f
        peakY = 0f
        startedAt = 0L
    }

    companion object {
        /** 上滑段最小行程（dp）。 */
        const val UP_DP = 24f

        /** 折返下滑段最小行程（dp）。 */
        const val DOWN_DP = 24f

        /** 整段手势必须在这个时间内完成（毫秒）。 */
        const val FAST_MS = 700L
    }
}

/** 菜单松手后对目标要执行的动作。 */
enum class FanLaunchAction {
    FrontExisting,
    ToggleFlexible,
    LaunchAsZoom,
}

/**
 * 已有窗口分三种处理：
 *   可见窗口（全屏 / 小窗）        → 前置，不新建
 *   浮动场景但不可见（迷你 / 贴边 / 退出中） → 重新以小窗启动
 *   其余后台任务                   → 正常小窗启动
 *
 * 系统的 toggleFlexibleWindow(包名) 是空调用，不能用于恢复窗口：
 * OplusFlexibleAnimationRunner.toggleFlexibleWindow(String) 的参数是
 * "type_toggle_to_flexible_task" 这类**类型串**，不是包名；传包名只会落入
 * "unknown type" 分支，不产生任何动作（表现为点击无响应）。
 * 因此走启动路径：与手动点击图标一致，系统复用逻辑会拉起该不可见任务。
 *
 * 可见窗口仍不能直接重启：已有任务时系统会命中 getReusableOptionsForFreeForm，
 * 原地改写参数且没有动画。
 */
object FanLaunchPolicy {
    /**
     * @param colorOs17 ColorOS 17 及以上：不可见的浮动窗口改用启动路径重新拉起；
     *   16 及更早走"让系统切回小窗"分支，不做接管。
     */
    fun decide(form: WindowForm, colorOs17: Boolean): FanLaunchAction =
        when (form) {
            WindowForm.VisibleWindow -> FanLaunchAction.FrontExisting
            WindowForm.FlexibleHidden ->
                if (colorOs17) FanLaunchAction.LaunchAsZoom else FanLaunchAction.ToggleFlexible
            WindowForm.BackgroundTask, WindowForm.None -> FanLaunchAction.LaunchAsZoom
        }
}

/** 一次拖动后的结果：[order] 为换位后的顺序，[offset] 为扣除已换位行数后的剩余偏移（像素）。 */
internal data class PinnedAppsDragMove(val order: List<PinnedTarget>, val offset: Float)

/**
 * 「底角应用」页「已添加」列表的拖动换位规则：按累计偏移与行高决定被拖动的条目越过几项。
 *
 * 每越过一项，偏移回退一个行高：被拖动的行停留在它让出的位置附近，不会随手指一路漂移到列表之外。
 * 偏移超过半行才换位：换位后偏移落在正负半行之内，行不会在两行的交界处来回跳动。
 * 调用方须在行高大于零时才调用：行高尚未测得时按偏移换位，会把被拖动的条目直接推到列表末端。
 */
internal object PinnedAppsDragOrder {
    /**
     * @param order 换位前的顺序，不会被修改
     * @param target 被拖动的条目；不在顺序中时原样返回
     * @param offset 被拖动的行相对其原位置的累计偏移，向下为正
     * @param rowHeightPx 行高
     */
    fun move(
        order: List<PinnedTarget>,
        target: PinnedTarget,
        offset: Float,
        rowHeightPx: Float,
    ): PinnedAppsDragMove {
        val moved = order.toMutableList()
        var current = moved.indexOf(target)
        var rest = offset
        while (current >= 0 && rest > rowHeightPx / 2 && current < moved.size - 1) {
            moved.add(current + 1, moved.removeAt(current))
            rest -= rowHeightPx
            current++
        }
        while (current >= 0 && rest < -rowHeightPx / 2 && current > 0) {
            moved.add(current - 1, moved.removeAt(current))
            rest += rowHeightPx
            current--
        }
        return PinnedAppsDragMove(moved, rest)
    }
}

/** 「添加应用」弹层里的分组，顺序即界面上的顺序。 */
internal enum class PinnedAppsGroup { Tools, Shortcuts, ClonedApps, Apps }

/**
 * 「底角应用」页的列表规则：候选条目的筛选、搜索过滤与分组排序。
 *
 * 规则只接收字段取值函数，不接收应用条目类型：条目类型带有图标位图，属于功能实现层，
 * logic/ 引用它会使依赖方向反转。
 */
internal object PinnedAppsListRules {
    /**
     * 条目能否进入菜单。应用项必须带启动入口，侧边栏的工具、快捷入口与分身应用始终可以。
     *
     * 应用列表包含全部已安装应用（「排除列表」要按包名选到没有图标的组件），其中一部分没有启动入口
     * （例如系统服务），菜单无法启动它们；不拦截会出现点击后没有反应的菜单项。
     */
    fun hasLaunchEntry(target: PinnedTarget): Boolean =
        target !is PinnedTarget.App || target.className.isNotEmpty()

    /**
     * 「添加应用」弹层的候选：关键字为空白时原样返回输入列表，
     * 否则只保留名称或包名忽略大小写包含关键字的条目，顺序不变。
     */
    fun <T> candidates(
        entries: List<T>,
        query: String,
        pkg: (T) -> String,
        title: (T) -> String,
    ): List<T> =
        if (query.isBlank()) {
            entries
        } else {
            entries.filter {
                title(it).contains(query, ignoreCase = true) ||
                    pkg(it).contains(query, ignoreCase = true)
            }
        }

    /**
     * 候选分组：顺序固定为工具、快捷入口、分身应用、应用，空分组不出现。
     *
     * 每组内已添加的条目排在最前，已添加与未添加的条目各自保持原有相对顺序：
     * 弹层打开即可看到已添加的条目，不必向下翻找。
     * 不属于任何分组的条目（没有启动入口的应用项）不出现。
     *
     * @param selected 当前分组已添加的条目
     * @param target 取条目对应的固定项
     */
    fun <T> groups(
        candidates: List<T>,
        selected: Set<PinnedTarget>,
        target: (T) -> PinnedTarget,
    ): List<Pair<PinnedAppsGroup, List<T>>> =
        PinnedAppsGroup.entries
            .map { group ->
                group to
                    candidates
                        .filter { groupOf(target(it)) == group }
                        .sortedBy { target(it) !in selected }
            }
            .filter { it.second.isNotEmpty() }

    /** 固定项所属的分组；没有启动入口的应用项不属于任何分组。 */
    private fun groupOf(target: PinnedTarget): PinnedAppsGroup? =
        when (target) {
            is PinnedTarget.App ->
                if (target.className.isNotEmpty()) PinnedAppsGroup.Apps else null
            is PinnedTarget.Sidebar ->
                when (target.kind) {
                    PinnedTarget.Kind.Tool -> PinnedAppsGroup.Tools
                    PinnedTarget.Kind.Shortcut, PinnedTarget.Kind.AppEntry -> PinnedAppsGroup.Shortcuts
                    PinnedTarget.Kind.CloneApp -> PinnedAppsGroup.ClonedApps
                }
        }
}
