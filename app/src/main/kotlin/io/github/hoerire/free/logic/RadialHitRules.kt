package io.github.hoerire.free.logic

/** 抬手或点选之后浮层要执行的动作。 */
internal sealed interface RadialReleaseTarget {
    /**
     * 保持挂起：松手后菜单留在屏幕上等用户点选，只停掉手势超时。
     * 入场放行之前松手时扫过的格子不算挑定，由执行方清掉选中格（判定见 [RadialHitRules.gestureReleaseTarget]）。
     */
    data object KeepOpen : RadialReleaseTarget

    /** 没有选中任何一格：收起菜单。 */
    data object Dismiss : RadialReleaseTarget

    /** 选中了应用格：提交该格。 */
    data class Commit(val index: Int) : RadialReleaseTarget

    /** 选中了「更多」入口：打开更多面板。 */
    data object MorePanel : RadialReleaseTarget
}

/** 触摸窗口抬手之后的动作。 */
internal sealed interface RadialTouchRegionAction {
    /** 静默窗口内：这次抬手是呼出手势残留，不提交也不关闭，保持菜单原状。 */
    data object IgnoreGrace : RadialTouchRegionAction

    /** 保持挂起且入场未放行：只保留菜单并清掉选中格，不提交。 */
    data object KeepOpenEarly : RadialTouchRegionAction

    /** 保持挂起关闭且入场未放行：按误触取消菜单，与指针路径的 COMMIT_TOO_EARLY 同一收场。 */
    data object CancelEarly : RadialTouchRegionAction

    /** 点在菜单之外：点空白关闭。 */
    data object CloseBlank : RadialTouchRegionAction

    /** 正常点选：交给浮层按选中格提交、打开更多面板或收起。 */
    data object Release : RadialTouchRegionAction
}

/**
 * 选中与保持挂起的判定：选中之后做什么、点选是否生效、逐格震动的节流、命中所用的展开进度，
 * 以及触摸窗口的点选处置与呼出后的静默窗口。
 *
 * 选中哪一格由几何判定（gesture/RadialGeometry）；这里不涉及坐标几何，只回答动作与时机。
 */
internal object RadialHitRules {
    /** 没有选中格时选中状态的取值。 */
    const val NO_SELECTION = -1

    /** 呼出后的静默窗口（毫秒）：呼出手势的抬手会被系统补成一次点击，落点在底角附近，必须忽略。 */
    const val OPEN_GRACE_MS = 180L

    /** 逐格震动的最小间隔（毫秒）。 */
    const val TICK_INTERVAL_MS = 80L

    /**
     * 选中之后的动作。
     *
     * 最后一格固定是「更多」入口，不参与应用列表索引。
     *
     * @param keepOpen 为 true 且没有选中格时保留菜单（保持挂起）；点选路径传 false，点空白处即收起。
     */
    fun releaseTarget(selection: Int?, appCount: Int, keepOpen: Boolean): RadialReleaseTarget =
        when {
            selection == null && keepOpen -> RadialReleaseTarget.KeepOpen
            selection == null -> RadialReleaseTarget.Dismiss
            selection < appCount -> RadialReleaseTarget.Commit(selection)
            else -> RadialReleaseTarget.MorePanel
        }

    /**
     * 抬手的处置：保持挂起时，入场放行之前的抬手一律保持挂起，不提交任何格子。
     *
     * 入场放行之前命中圈跟着还挤在底角的图标走，快速一划扫过的格子不是挑定的一格，但选中格跟踪仍会记下它；
     * 此时照常提交，菜单还没展开完就会打开应用。保持挂起要让菜单留在屏幕上等用户点选，
     * 所以这一段内的抬手只保留菜单，选中格由执行方清掉。
     * 未保持挂起时入场状态不参与判断，结果与 [releaseTarget] 相同。
     *
     * @param entrySettled 入场动画是否已经放行提交；只在保持挂起时参与判断。
     */
    fun gestureReleaseTarget(
        selection: Int?,
        appCount: Int,
        keepOpen: Boolean,
        entrySettled: Boolean,
    ): RadialReleaseTarget =
        if (keepOpen && !entrySettled) {
            RadialReleaseTarget.KeepOpen
        } else {
            releaseTarget(selection, appCount, keepOpen)
        }

    /** 抬手日志里的选中格名称；[label] 只在选中应用格时读取。 */
    fun releaseLabel(selection: Int?, appCount: Int, label: (Int) -> String?): String =
        when {
            selection == null -> "NONE"
            selection < appCount -> label(selection) ?: "APP_" + selection
            else -> "MORE_PANEL"
        }

    /** 菜单是否停在屏幕上等待点选：面板模式与收起途中都不算保持挂起。 */
    fun isKeepOpen(keepOpen: Boolean, panelMode: Boolean, dismissing: Boolean): Boolean =
        keepOpen && !panelMode && !dismissing

    /** 保持挂起期间的点选是否落在静默窗口内；窗口内的点击一律忽略。 */
    fun isTapInGrace(elapsedSinceShownMs: Long): Boolean = elapsedSinceShownMs < OPEN_GRACE_MS

    /**
     * 按事件自身的时间戳判断点选是否落在呼出后的静默窗口内。
     *
     * 窗口从菜单显示时刻起算（[shownAtUptimeMs]），按事件发生时刻比较：触摸窗口晚于菜单显示才挂上，
     * 系统把呼出手势抬手补成的 tap 可能保留着更早的时间戳，差值为负同样算在窗口内；
     * 按处理时刻比较会把主线程排队延迟误算成已经离开窗口。
     */
    fun isTapInGraceAt(eventTimeMs: Long, shownAtUptimeMs: Long): Boolean =
        isTapInGrace(eventTimeMs - shownAtUptimeMs)

    /**
     * 触摸窗口抬手的处置。
     *
     * 入场放行之前，保持挂起时只保留菜单并清掉选中格（[RadialTouchRegionAction.KeepOpenEarly]）；
     * 未保持挂起时按误触取消菜单（[RadialTouchRegionAction.CancelEarly]），与指针路径的 COMMIT_TOO_EARLY 一致。
     * 入场放行之后，静默窗口内的抬手一律忽略（[RadialTouchRegionAction.IgnoreGrace]），
     * 避免把呼出手势残留的 tap 当成点选；其余情况才读取 [selection] 判断空白关闭还是正常提交。
     *
     * @param keepOpen 菜单是否停在屏幕上等待点选（见 [isKeepOpen]）。
     * @param entrySettled 入场动画是否已经放行提交。
     * @param inGrace 这次抬起是否落在呼出后的静默窗口内。
     * @param selection 读取当前选中格；只在入场已放行且不在静默窗口时才求值。
     */
    fun touchRegionReleaseAction(
        keepOpen: Boolean,
        entrySettled: Boolean,
        inGrace: Boolean,
        selection: () -> Int?,
    ): RadialTouchRegionAction =
        when {
            !entrySettled && keepOpen -> RadialTouchRegionAction.KeepOpenEarly
            !entrySettled -> RadialTouchRegionAction.CancelEarly
            inGrace -> RadialTouchRegionAction.IgnoreGrace
            selection() == null -> RadialTouchRegionAction.CloseBlank
            else -> RadialTouchRegionAction.Release
        }

    /**
     * 保持挂起时点选的进入半径（像素）。
     *
     * 命中半径按屏幕 dp 直算、不跟随布局缩放，与手势选择同一口径；跟随布局缩放时大屏上的命中圈会明显小于设置值。
     */
    fun tapEnterRadius(hitRangeDp: Int, density: Float): Float = hitRangeDp * density

    /** 逐格震动是否到期。 */
    fun isTickDue(lastTickUptimeMs: Long, nowUptimeMs: Long): Boolean =
        nowUptimeMs - lastTickUptimeMs >= TICK_INTERVAL_MS

    /**
     * 当前可用于命中判定的展开进度（0..1），与绘制共用同一条半径曲线：绘制画到哪里，命中就判到哪里。
     *
     * 系统关闭动画时图标直接落在终态，命中按满半径；收起途中不再接受新的命中并返回 0，
     * 否则正在缩回的格子仍能被点中。[radialProgress] 只在这两种情况都不成立时读取。
     */
    fun hitProgress(animationsEnabled: Boolean, exiting: Boolean, radialProgress: () -> Float): Float {
        if (!animationsEnabled) return 1f
        if (exiting) return 0f
        return radialProgress()
    }
}
