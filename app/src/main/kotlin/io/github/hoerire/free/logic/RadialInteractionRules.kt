package io.github.hoerire.free.logic

import io.github.hoerire.free.gesture.RadialGeometry
import io.github.hoerire.free.gesture.RadialLayout
import kotlin.math.hypot

/** 浮层收起时采用的收场方式。 */
internal enum class RadialExitMode {
    /** 由 Compose 退场动画收回，结束后通知宿主移除。 */
    Animated,

    /** 没有可画内容或内容尚未组合：组合层不会回调收场，必须直接通知宿主移除。 */
    ImmediateNoContent,

    /** 系统动画关闭：跳过退场动画，直接通知宿主移除。 */
    ImmediateNoAnimation,
}

/**
 * 浮层收起与退场兜底规则。
 *
 * 退场完成回调由 window/CornerRadialOverlayContent 的 Compose 组合驱动；组合没有内容或协程未跑完时
 * 回调不会到来，窗口与全屏触摸层会永久保留。因此收场方式与兜底等待时长在这里判定，视图与宿主只执行并记录日志。
 */
internal object RadialExitPolicy {
    /** 退场兜底在正常收回时长之外多等的余量（毫秒）：覆盖主线程卡顿与动画首帧延迟，正常动画仍按原时长收场。 */
    const val FALLBACK_MARGIN_MS = 400L

    /**
     * 本次收起走哪条收场路径。
     *
     * 没有可画格子（metrics 为空）或内容尚未组合时不能等待 Compose 回调：空浮层没有可播的收起动画，
     * 等待只会让窗口与触摸层永久残留。系统关闭动画时同样直接收场。
     */
    fun exitMode(
        hasDrawableContent: Boolean,
        contentComposed: Boolean,
        animationsEnabled: Boolean,
    ): RadialExitMode =
        when {
            !hasDrawableContent || !contentComposed -> RadialExitMode.ImmediateNoContent
            !animationsEnabled -> RadialExitMode.ImmediateNoAnimation
            else -> RadialExitMode.Animated
        }

    /**
     * 退场兜底的等待时长：与收回动画同口径换算系统动画缩放，再加 [FALLBACK_MARGIN_MS]。
     *
     * 缩放非有限或非正时按 1 处理；收回动画到期前兜底不触发，正常动画路径的收场时长不变。
     */
    fun fallbackDelayMs(retractDurationMs: Int, durationScale: Float): Long {
        val duration = retractDurationMs.coerceAtLeast(0).toLong()
        val scale = if (durationScale.isFinite() && durationScale > 0f) durationScale else 1f
        val scaled = (duration * scale).toLong().coerceAtLeast(1L)
        return scaled + FALLBACK_MARGIN_MS
    }
}

/**
 * 浮层退场兜底的令牌：每次布置兜底换一个令牌，移除或重新布置都会作废旧回调。
 *
 * 令牌失效或目标浮层已被替换时，到点的兜底不得再操作当前窗口。
 */
internal class RadialExitFallbackTracker {
    private var token = 0L
    private var pending: Long? = null

    /** 布置一次兜底并返回令牌；重复布置使旧令牌失效。 */
    fun arm(): Long {
        token++
        pending = token
        return token
    }

    /** 浮层已正常移除或重新呼出：作废待触发的兜底。 */
    fun cancel() {
        pending = null
        token++
    }

    /**
     * 到点回调是否仍然有效：令牌匹配且目标浮层仍在。
     *
     * 有效时消费掉待触发记录，同一次布置只允许触发一次兜底。
     */
    fun isCurrent(armedToken: Long, overlayStillPresent: Boolean): Boolean {
        if (!overlayStillPresent || pending != armedToken) return false
        pending = null
        return true
    }
}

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

/**
 * 往内角回拉取消的跟踪：手指到过外圈之后退回内圈并停留一小段时间，才认定为取消手势。
 *
 * 底角是系统手势区，模块接到触摸流之后这条流可能被系统取消且不再收到抬手事件，菜单会定格在屏幕上，
 * 所以需要一条不依赖抬手事件的退出路径。不能一退进内圈就收：挑图标时手指会沿圆弧回带、拇指也会下压，
 * 瞬时越界很常见，立即收起会是「划着划着突然没了」的主要来源。
 */
internal class RadialInwardCancelTracker {
    private var reachedOutward = false

    /** 手指开始停在内圈的时刻；0 表示当前不在内圈。 */
    private var inwardSinceMs = 0L

    fun reset() {
        reachedOutward = false
        inwardSinceMs = 0L
    }

    /**
     * 用手指的当前位置更新跟踪结果。
     *
     * @param inwardDistance 手指到菜单原点的距离（像素）。
     * @param radius 菜单半径（像素）。
     * @param nowUptimeMs 当前时刻；只在手指位于回拉区内才会读取。
     * @return 是否满足回拉取消的条件。
     */
    fun update(inwardDistance: Float, radius: Float, nowUptimeMs: () -> Long): Boolean {
        if (inwardDistance >= radius * REACHED_OUTWARD_RATIO) reachedOutward = true
        if (reachedOutward && inwardDistance < radius * CANCEL_INWARD_RATIO) {
            val timestamp = nowUptimeMs()
            if (inwardSinceMs == 0L) inwardSinceMs = timestamp
            return timestamp - inwardSinceMs >= CANCEL_INWARD_HOLD_MS
        }
        inwardSinceMs = 0L
        return false
    }

    companion object {
        /**
         * 回拉区的半径比例：手指退回这个比例以内、并持续 [CANCEL_INWARD_HOLD_MS] 才收起。
         *
         * 取 0.45 而不是 0.55：内圈要退得更深才算明确回拉，挑图标时的回带不会触发。
         */
        const val CANCEL_INWARD_RATIO = 0.45f

        /** 判定「到过外圈」的半径比例。 */
        const val REACHED_OUTWARD_RATIO = 0.55f

        /** 手指停在回拉区多久才认定为取消手势（毫秒）。 */
        const val CANCEL_INWARD_HOLD_MS = 180L
    }
}

/**
 * 选中格的跟踪：把手指的最新位置换算成选中格，并处理回拉取消与逐格震动。
 *
 * 换格与震动只在入场动画放行之后发生：展开期间的命中是起手那一划扫过格子，不是挑定了一格，
 * 那时协调器会判 SYSTEM_GESTURE_COMMIT_TOO_EARLY；并且呼出时的起始震动与这里的换格震动会叠成两声
 * （日志显示两者相隔约 130ms）。
 */
internal class RadialSelectionTracker(
    private val debug: (String) -> Unit,
) {
    var selectedIndex: Int? = null
        private set

    private val inwardCancel = RadialInwardCancelTracker()

    /** 上一次逐格震动的时刻；节流计时跨呼出保留，不随 [reset] 清零。 */
    private var lastTickUptimeMs = 0L

    /** 新的一次呼出：清空选中格并重置回拉跟踪。 */
    fun reset() {
        selectedIndex = null
        inwardCancel.reset()
    }

    /** 清空选中格（离开全部格子、进入预览）。 */
    fun clearSelection() {
        selectedIndex = null
    }

    /**
     * 用手指的最新位置更新选中格。
     *
     * @param hitProgress 当前可用于命中的展开进度；只在需要换算命中时读取。
     * @param entrySettled 入场动画是否已经放行。
     * @param labelOf 取某一格的应用名称；只在输出进入日志时读取。
     * @param nowUptimeMs 当前时刻；只在回拉区内或换格震动时读取。
     * @param onInwardCancel 回拉取消成立时执行；执行之前选中格已清空。
     * @param tick 逐格震动。
     */
    fun update(
        layout: RadialLayout,
        x: Float,
        y: Float,
        enterRadius: Float,
        keepRadius: Float,
        hitProgress: () -> Float,
        entrySettled: Boolean,
        labelOf: (Int) -> String?,
        nowUptimeMs: () -> Long,
        onInwardCancel: () -> Unit,
        tick: () -> Unit,
    ) {
        if (layout.itemCenters.isEmpty()) return
        val next =
            RadialGeometry.selection(
                layout = layout,
                x = x,
                y = y,
                previous = selectedIndex,
                enterRadius = enterRadius,
                keepRadius = keepRadius,
                // 命中圈跟着图标的实际位置走：展开途中图标还挤在底角，
                // 按满半径判命中会让快速轻扫直接选中挤在一起的那一格。
                progress = hitProgress(),
            )
        val inwardDistance = hypot(x - layout.origin.x, y - layout.origin.y)
        if (inwardCancel.update(inwardDistance, layout.radius, nowUptimeMs)) {
            debug("SYSTEM_HIT_CANCEL_INWARD")
            selectedIndex = null
            onInwardCancel()
            return
        }
        if (next == selectedIndex) return
        if (next == null) {
            debug("SYSTEM_HIT_LEAVE")
        } else {
            // 命中日志：进了哪一格、离格心多远、当前生效的进入半径。
            debug(
                "SYSTEM_HIT_ENTER_" + next + "_" + (labelOf(next) ?: "?") +
                    "_DIST_" + hypot(x - layout.itemCenters[next].x, y - layout.itemCenters[next].y).toInt() +
                    "_ENTER_PX_" + enterRadius.toInt(),
            )
        }
        selectedIndex = next
        if (next == null) return
        if (!entrySettled) {
            debug("SYSTEM_HIT_TICK_GATED_OPENING")
            return
        }
        val timestamp = nowUptimeMs()
        if (RadialHitRules.isTickDue(lastTickUptimeMs, timestamp)) {
            tick()
            lastTickUptimeMs = timestamp
        }
    }
}
