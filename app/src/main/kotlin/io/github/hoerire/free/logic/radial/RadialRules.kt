package io.github.hoerire.free.logic.radial

import io.github.hoerire.free.gesture.RadialGeometry
import io.github.hoerire.free.gesture.RadialLayout
import kotlin.math.hypot
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import io.github.hoerire.free.gesture.CornerGestureConfig
import io.github.hoerire.free.gesture.CornerGestureEngine
import io.github.hoerire.free.gesture.GestureAction
import io.github.hoerire.free.gesture.GesturePhase
import kotlin.math.sqrt
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.config.PinnedTarget
import kotlin.math.PI
import kotlin.math.max
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.PredictiveBackMode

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

/**
 * 菜单遮罩的浓度曲线：三次平滑，两端平缓。
 *
 * 遮罩与展开、收回共用同一条进度，淡入铺满展开、淡出铺满收回（时长取设置里的「展开时长」与「收回时长」），
 * 不引入第三套时间轴。遮罩不能乘图标那条淡入曲线：那条曲线在进度的前 1/6 就拉满（图标飞行途中必须实心，
 * 否则叠出残影），乘上去遮罩会在几十毫秒内全暗，观感是瞬间闪屏。
 */
internal object RadialBackdropCurve {
    /**
     * 遮罩浓度的默认值：只留极淡一层。
     *
     * 压暗主要由窗口的背景模糊负责，这一层只用于把菜单和模糊后的背景拉开层次。
     */
    const val BACKDROP_ALPHA = 0.06f

    /** 三次平滑：输入钳在 0..1，输出在两端的变化率为 0。 */
    fun smoothStep(value: Float): Float {
        val t = value.coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** 某个展开进度下的遮罩浓度：设置注入的浓度乘以淡入曲线。 */
    fun concentration(setting: Float, entryProgress: Float): Float = setting * smoothStep(entryProgress)
}

/** 一次入场的起播参数：从哪个进度起播、还剩多长、何时放行提交。 */
internal data class RadialEntryPlan(
    /** 首帧延迟中被扣除的部分（毫秒）。 */
    val compensatedMs: Int,
    /** 起播进度（0..1）。 */
    val startProgress: Float,
    /** 起播之后剩余的时长（毫秒），至少 1。 */
    val remainingMs: Int,
    /** 从起播到放行提交的等待时长（毫秒）。 */
    val settleDelayMs: Long,
)

/**
 * 入场动画的时间预算：首帧晚到时决定扣除延迟还是整段重播，并给出误触判定的放行时刻与收起的起播点。
 *
 * 展开的结束时刻对齐「呼出时刻 + 展开时长」，前提是首帧及时画出。浮层窗口被转场挂住时首帧会晚到，
 * 此时若按「已经过去多久」截短动画，展开会在窗口可见之前跑完，浮层出现时已经全展开。
 */
internal object RadialEntryTiming {
    /**
     * 误触判定的放行点：展开进度走到这里就允许提交。
     *
     * 入场曲线为软回弹在末段放慢，等整段播完才放行会把快速轻扫判成误触；0.6 与可提交时刻大致对齐。
     */
    const val SETTLE_FRACTION = 0.6f

    /**
     * 首帧补偿的上限（毫秒）。
     *
     * 首帧在这个时间内画出说明没有转场阻挡，这段延迟从预算里扣除后，展开结束时刻仍对齐呼出时刻；
     * 超过这个时间说明浮层被转场挂住，整段重播。
     */
    const val COMPENSATION_LIMIT_MS = 120

    /**
     * 收起起始进度：跳过入场曲线末段的平尾。
     *
     * 入场曲线在末段回弹收敛，进度线性回放到此处之前图标几乎不动，松手后会先停顿再收回；
     * 从 0.88 起收只少回缩约 3% 的半径，收起从第一帧就有位移。
     */
    const val RETRACT_START_PROGRESS = 0.88f

    /**
     * 按首帧的迟到量安排入场。
     *
     * @param lateByMs 自呼出到首帧提交经过的毫秒数，不小于 0。
     * @param totalMs 展开总时长（毫秒），不小于 1。
     */
    fun plan(lateByMs: Int, totalMs: Int): RadialEntryPlan {
        val compensated = if (lateByMs <= COMPENSATION_LIMIT_MS) lateByMs.coerceAtMost(totalMs) else 0
        val remaining = (totalMs - compensated).coerceAtLeast(1)
        return RadialEntryPlan(
            compensatedMs = compensated,
            startProgress = compensated.toFloat() / totalMs,
            remainingMs = remaining,
            settleDelayMs = (remaining * SETTLE_FRACTION).toLong(),
        )
    }

    /** 收起动画的起播进度；入场尚未走到平尾时不需要跳过，返回 null。 */
    fun retractStartProgress(entryProgress: Float): Float? =
        if (entryProgress > RETRACT_START_PROGRESS) RETRACT_START_PROGRESS else null
}

/**
 * 一帧内整圈共用的形变参数：只取决于手指位置与展开进度，与具体是哪一格无关。
 */
internal class RadialRingDeformation(
    /** 入场过冲在水平方向上的位移（像素），可以为负。 */
    val horizontalOvershootPx: Float,
    /** 手指相对菜单原点的角度（弧度）。 */
    val fingerAngleRadians: Float,
    /** 手指贴近圆弧的程度（0..1）：落在弧线上为 1，走向圆心或滑出圆环时收敛到 0。 */
    val proximity: Float,
    /** 整圈共用的外扩比例。 */
    val globalStretch: Float,
    /** Dock 隆起的影响半径（像素）：指针正下方最高，隔一两格基本不再抬。 */
    val dockInfluencePx: Float,
    /** Dock 隆起的闸门（0..1）：展开进度不足 [RadialItemPlacement.DOCK_GATE_START_PROGRESS] 时为 0。 */
    val dockGate: Float,
    val pixelsPerBaseDp: Float,
    /** 单格外扩量的硬上限（像素）。 */
    val maxStretchPx: Float,
)

/** 一格的落位结果：圆心、画布矩阵缩放比例与缩放后的直径。 */
internal data class RadialItemPose(
    val centerX: Float,
    val centerY: Float,
    /** 画布矩阵缩放的比例。 */
    val scale: Float,
    /** 缩放后的图标直径（像素）。 */
    val diameter: Float,
)

/**
 * 菜单图标的落位：按展开进度把每一格从底角铺到扇形终态，并叠加手指带来的拉伸、Dock 隆起与选中外顶。
 *
 * 所有格共用同一条展开进度，不做错峰：错峰会拉开图标间距，视觉上连成一串残影。
 * 缩放不并入绘制尺寸而交给画布矩阵：drawImage 的目标尺寸是整数像素，尺寸逐帧变化会让图标在整数之间跳动。
 */
internal object RadialItemPlacement {
    /** Dock 隆起的影响半径（以图标直径为单位）。 */
    const val DOCK_REACH = 2.2f

    /** Dock 隆起的最大外移量（dp）：只抬指针附近，弧的两端保持不动。 */
    const val DOCK_LIFT_DP = 8f

    /** Dock 隆起开始的展开进度；展开到这里之后指针靠近才会抬起图标。 */
    const val DOCK_GATE_START_PROGRESS = 0.85f

    private const val DOCK_GATE_PROGRESS_SPAN = 0.15f

    /** 拉伸：手指贴近弧线时，整圈最多外扩的比例。 */
    const val STRETCH_GLOBAL = 0.04f

    /** 拉伸：正对手指的那一格再额外外推的比例，形成被拉起的斜向拖拽感。 */
    const val STRETCH_DIRECTIONAL = 0.06f

    /** 拉伸的生效窗口：手指到原点的距离偏离半径超过这个比例后完全不拉伸。 */
    const val STRETCH_FALLOFF = 0.75f

    /**
     * 外扩量的硬上限（dp）。
     *
     * 外扩会把图标推离手指，手指就得追着往外伸，幅度大了难以操作；单格外扩不超过这个值，
     * 保留呼吸与被拉起的观感，同时不改变手指真正要伸多远才够得着。
     */
    const val STRETCH_MAX_DP = 6f

    /**
     * 计算一帧内整圈共用的形变参数。
     *
     * @param interactive 菜单是否参与手指形变；更多面板模式与命中范围预览不参与，形变归零。
     */
    fun deform(
        anchorOnLeft: Boolean,
        originX: Float,
        originY: Float,
        radius: Float,
        iconDiameter: Float,
        pixelsPerBaseDp: Float,
        radialProgress: Float,
        horizontalOvershoot: Float,
        horizontalOvershootDp: Float,
        fingerX: Float,
        fingerY: Float,
        interactive: Boolean,
    ): RadialRingDeformation {
        val direction = if (anchorOnLeft) 1f else -1f
        val overshoot = direction * horizontalOvershootDp * pixelsPerBaseDp * horizontalOvershoot
        // 拉伸强度只看手指离圆弧有多近：手指正好落在弧线上时最大，走向圆心或滑出圆环都会平滑收敛。
        val ring = radius.coerceAtLeast(1f)
        val fingerDx = fingerX - originX
        val fingerDy = fingerY - originY
        val fingerDistance = hypot(fingerDx, fingerDy)
        val fingerAngle = atan2(fingerDy, fingerDx)
        val proximity =
            if (!interactive) {
                0f
            } else {
                (1f - abs(fingerDistance / ring - 1f) / STRETCH_FALLOFF).coerceIn(0f, 1f)
            }
        val globalStretch = 1f + STRETCH_GLOBAL * proximity
        // Dock 隆起：以手指（弹簧平滑后的位置）为圆心，越近的图标抬得越高。
        val dockInfluence = iconDiameter * DOCK_REACH
        val dockGate =
            if (!interactive) {
                0f
            } else {
                ((radialProgress - DOCK_GATE_START_PROGRESS) / DOCK_GATE_PROGRESS_SPAN).coerceIn(0f, 1f)
            }
        return RadialRingDeformation(
            horizontalOvershootPx = overshoot,
            fingerAngleRadians = fingerAngle,
            proximity = proximity,
            globalStretch = globalStretch,
            dockInfluencePx = dockInfluence,
            dockGate = dockGate,
            pixelsPerBaseDp = pixelsPerBaseDp,
            maxStretchPx = STRETCH_MAX_DP * pixelsPerBaseDp,
        )
    }

    /**
     * 计算一格的落位。
     *
     * @param ringProgress 这一格的选中进度（0..1）。
     * @param dockX Dock 圆心的横坐标（弹簧平滑后的手指位置）。
     * @param dockY Dock 圆心的纵坐标。
     */
    fun place(
        deformation: RadialRingDeformation,
        originX: Float,
        originY: Float,
        itemX: Float,
        itemY: Float,
        iconDiameter: Float,
        radialProgress: Float,
        iconScale: Float,
        contentScale: Float,
        ringProgress: Float,
        dockX: Float,
        dockY: Float,
        selectedPushPercent: Int,
        selectionScalePercent: Int,
    ): RadialItemPose {
        val localProgress = radialProgress.coerceIn(0f, 1f)
        // 拉伸：整圈按贴近程度外扩，正对手指的那一格再额外外推，
        // 观感上是手指拉起一角，而不是整块等比放大。
        val itemVectorX = itemX - originX
        val itemVectorY = itemY - originY
        val itemAngle = atan2(itemVectorY, itemVectorX)
        val facing = cos(itemAngle - deformation.fingerAngleRadians).coerceAtLeast(0f)
        val rawStretch =
            deformation.globalStretch * (1f + STRETCH_DIRECTIONAL * facing * facing * deformation.proximity)
        // 按硬上限收敛：外扩量为（外扩比例 - 1）乘以该格半径，不得超过上限。
        val itemRadius = hypot(itemVectorX, itemVectorY).coerceAtLeast(1f)
        val extra = (rawStretch - 1f) * itemRadius
        val stretch =
            if (extra > deformation.maxStretchPx) {
                1f + deformation.maxStretchPx / itemRadius
            } else {
                rawStretch
            }
        val unitX = itemVectorX / itemRadius
        val unitY = itemVectorY / itemRadius
        // Dock 隆起：只按指针距离做衰减，弧的两端保持不动。
        val dockDistance = hypot(itemX - dockX, itemY - dockY)
        val dockFalloff = (1f - dockDistance / deformation.dockInfluencePx).coerceIn(0f, 1f)
        val emphasis = maxOf(ringProgress, dockFalloff * dockFalloff)
        val dockLift = DOCK_LIFT_DP * deformation.pixelsPerBaseDp * emphasis * deformation.dockGate
        // 选中项沿半径向外顶：比例由「选中外顶」设置控制，只有选中的那一格。
        val selectedPush = ringProgress * iconDiameter * selectedPushPercent / 100f
        val radialOffset = selectedPush + dockLift
        val centerX =
            originX + itemVectorX * localProgress * stretch +
                unitX * radialOffset * localProgress + deformation.horizontalOvershootPx * localProgress
        val centerY =
            originY + itemVectorY * localProgress * stretch +
                unitY * radialOffset * localProgress
        // 选中放大：只作用于被选中的那一格，邻格不放大。
        val emphasisScale = 1f + selectionScalePercent / 100f * ringProgress
        val scale = iconScale * contentScale * emphasisScale
        return RadialItemPose(
            centerX = centerX,
            centerY = centerY,
            scale = scale,
            diameter = iconDiameter * scale,
        )
    }
}

/**
 * 「更多」圆盘的绘制比例：取同一圈应用图标可见内容占比的中位数。
 *
 * 系统图标基本满幅（占比 1），第三方主题图标常带透明内边距（占比 0.7 上下）。圆盘没有自己的图标可量，
 * 只能跟随同圈的应用图标：圆盘按外框满径画时，会比带内边距的相邻图标大一圈。中位数比平均值稳，
 * 混进个别特殊图标也不会把圆盘带偏。圆盘直径本身仍随「图标大小」缩放，与两侧图标一起变大变小。
 */
internal object RadialMorePlateScale {
    /** 圆盘缩到的下限：再小三点会挤成一团，圆盘略大于图标也比三点挤在一起好。 */
    const val MIN_SCALE = 0.55f

    /** [contentRatios] 为每一格图形占外框的比例；不大于 0 的值不参与计算。 */
    fun of(contentRatios: List<Float>): Float {
        val ratios = contentRatios.filter { it > 0f }.sorted()
        if (ratios.isEmpty()) return 1f
        return ratios[ratios.size / 2].coerceIn(MIN_SCALE, 1f)
    }
}

/** 选中流光在一格上的几何：外发光、常亮光圈、星头的位置与粗细。 */
internal data class RadialShimmerFrame(
    /** 外发光的半径与不透明度（未乘选中进度）。 */
    val glowRadius: Float,
    val glowAlpha: Float,
    /** 常亮光圈与流星尾迹所在圆的半径（像素）。 */
    val arcRadius: Float,
    /** 光带宽度（像素）；星头与尾迹的粗细都由它换算。 */
    val arcWidth: Float,
    /** 常亮光圈的不透明度：已含呼吸起伏。 */
    val ringAlpha: Float,
    /** 常亮光圈的线宽（像素）。 */
    val ringStrokeWidth: Float,
    /** 尾迹与星头的不透明度（未按尾迹位置衰减）。 */
    val arcAlpha: Float,
    /** 星头的角度（度）。 */
    val headAngleDegrees: Float,
    val headX: Float,
    val headY: Float,
    /** 五角星的外接半径（像素）。 */
    val starRadius: Float,
    /** 星头外晕的半径与不透明度。 */
    val starGlowRadius: Float,
    val starGlowAlpha: Float,
)

/**
 * 选中流光的几何：由图标尺寸、流光参数与旋转相位算出光圈、尾迹与星头的位置和粗细。
 *
 * 光圈整圈常亮并随旋转做一次呼吸（角度连续，不会跳变）：只在头尾之间画一段时，光带转过去之后这一格就空了；
 * 常亮光圈让选中态表现为持续发光，尾迹是其中跑得最快的一段。
 */
internal object RadialShimmerGeometry {
    /** 呼吸的下限与幅度：光圈亮度随旋转相位在 0.78 到 1 之间起伏。 */
    private const val BREATH_FLOOR = 0.78f
    private const val BREATH_AMPLITUDE = 0.22f

    /** 常亮光圈的亮度与粗细（相对设置里的光带宽度）。 */
    const val METEOR_RING_ALPHA = 0.32f
    const val METEOR_RING_WIDTH_SCALE = 0.62f

    /** 光带与尾迹的最小线宽（像素）。 */
    const val METEOR_MIN_WIDTH_PX = 1.2f

    /** 星头：外接半径相对光带宽度的比例，以及外晕的倍数、亮度与最小半径。 */
    const val METEOR_STAR_RADIUS_SCALE = 0.40f
    const val METEOR_MIN_STAR_RADIUS_PX = 1.4f
    const val METEOR_STAR_GLOW_SCALE = 1.5f
    const val METEOR_STAR_GLOW_ALPHA = 0.55f

    /**
     * 算出一格在这一帧的流光几何。
     *
     * @param diameter 缩放后的图标直径（像素）。
     * @param scale 画布矩阵缩放比例；光带按它同比缩放。
     * @param ringProgress 这一格的选中进度（0..1）。
     * @param shimmerAngleDegrees 选中流光的旋转相位（度）。
     */
    fun frame(
        centerX: Float,
        centerY: Float,
        diameter: Float,
        scale: Float,
        itemPadding: Float,
        ringProgress: Float,
        contentAlpha: Float,
        shimmerAngleDegrees: Float,
        glowAlphaPercent: Int,
        glowRadiusPercent: Int,
        arcAlphaPercent: Int,
        arcWidthPercent: Int,
        arcGapPercent: Int,
    ): RadialShimmerFrame {
        val glowRadius = diameter * glowRadiusPercent / 100f
        val arcRadius = diameter / 2f + itemPadding * scale * arcGapPercent / 100f
        val arcWidth = itemPadding * scale * arcWidthPercent / 100f
        val ringAlpha = ringProgress * contentAlpha
        val arcAlpha = ringAlpha * arcAlphaPercent / 100f
        val breath =
            BREATH_FLOOR + BREATH_AMPLITUDE * sin(Math.toRadians(shimmerAngleDegrees.toDouble()).toFloat())
        val headAngle = shimmerAngleDegrees + RadialMeteorTail.SWEEP_DEGREES
        val radians = Math.toRadians(headAngle.toDouble())
        val headX = centerX + arcRadius * Math.cos(radians).toFloat()
        val headY = centerY + arcRadius * Math.sin(radians).toFloat()
        val starRadius =
            (arcWidth * METEOR_STAR_RADIUS_SCALE).coerceAtLeast(METEOR_MIN_STAR_RADIUS_PX)
        return RadialShimmerFrame(
            glowRadius = glowRadius,
            glowAlpha = glowAlphaPercent / 100f,
            arcRadius = arcRadius,
            arcWidth = arcWidth,
            ringAlpha = arcAlpha * METEOR_RING_ALPHA * breath,
            ringStrokeWidth = (arcWidth * METEOR_RING_WIDTH_SCALE).coerceAtLeast(METEOR_MIN_WIDTH_PX),
            arcAlpha = arcAlpha,
            headAngleDegrees = headAngle,
            headX = headX,
            headY = headY,
            starRadius = starRadius,
            starGlowRadius = starRadius * METEOR_STAR_GLOW_SCALE,
            starGlowAlpha = arcAlpha * METEOR_STAR_GLOW_ALPHA,
        )
    }
}

/**
 * 流星尾迹：从星头身后铺开的一段圆弧，越靠尾部越粗、越淡（亮度按二次衰减）。
 *
 * 尾迹按固定分段近似宽度与亮度的渐变。各段的位置与跨度是常量，线宽与不透明度随光带宽度和不透明度换算。
 */
internal object RadialMeteorTail {
    /** 尾迹扫过的角度与分段数。 */
    const val SWEEP_DEGREES = 220f
    const val SEGMENTS = 20

    private const val TAIL_MIN_WIDTH = 0.15f
    private const val SEGMENT_OVERLAP_DEGREES = 0.6f
    private const val HIDDEN_ALPHA = 0.01f

    /** 一段在整条尾迹上的位置：[far] 为远端比例，[tail] 为亮度衰减因子。 */
    private class Span(val far: Float, val tail: Float, val widthLoad: Float, val sweepAngle: Float)

    private val spans: List<Span> =
        (0 until SEGMENTS).map { step ->
            val near = step / SEGMENTS.toFloat()
            val far = (step + 1) / SEGMENTS.toFloat()
            Span(
                far = far,
                tail = 1f - near,
                widthLoad = TAIL_MIN_WIDTH + far,
                sweepAngle = SWEEP_DEGREES * (far - near) + SEGMENT_OVERLAP_DEGREES,
            )
        }

    /** 第 [step] 段的起始角度（度），自星头身后铺开。 */
    fun startAngle(headAngleDegrees: Float, step: Int): Float =
        headAngleDegrees - SWEEP_DEGREES * spans[step].far

    fun sweepAngle(step: Int): Float = spans[step].sweepAngle

    fun width(arcWidth: Float, step: Int): Float =
        (arcWidth * spans[step].widthLoad * 0.5f).coerceAtLeast(RadialShimmerGeometry.METEOR_MIN_WIDTH_PX)

    /** 第 [step] 段的不透明度。 */
    fun alpha(arcAlpha: Float, step: Int): Float {
        val tail = spans[step].tail
        return arcAlpha * tail * tail
    }

    /** 不透明度低到不可见时不画这一段。 */
    fun isHidden(alpha: Float): Boolean = alpha <= HIDDEN_ALPHA
}

/**
 * 菜单的格数与可用区域：格数决定扇形布局，可用区域决定圆心落点。
 *
 * 「更多」入口固定占最后一格，不参与应用列表索引；隐藏「更多」入口后只剩应用格。
 */
internal object RadialSlots {
    /** 几何最多支持的格数：应用格加上「更多」入口。 */
    const val MAX_RADIAL_SLOTS = 8

    /** 含「更多」入口的格数；隐藏「更多」入口时不计入。 */
    fun count(appCount: Int, hideMore: Boolean): Int = appCount + if (hideMore) 0 else 1

    /** 是否没有任何可画的格子；只作背景层的浮层不需要格子。 */
    fun isEmpty(slotCount: Int, backdropOnly: Boolean): Boolean = slotCount <= 0 && !backdropOnly

    /**
     * 菜单浮层是否有可画的格子：没有时不得创建菜单窗口与全屏触摸层。
     *
     * 应用格为 0 且隐藏「更多」入口时为 0 格；此时若建窗，Compose 不组合内容、收场回调不会到来，
     * 透明触摸层会拦住整机输入。0 格的背景层由 [isEmpty] 单独放行。
     */
    fun hasMenuSlot(appCount: Int, hideMore: Boolean): Boolean = count(appCount, hideMore) > 0

    /**
     * 交给几何计算的格数：至少 1 格、至多 [MAX_RADIAL_SLOTS]。
     *
     * 空目录的 0 格会让 RadialIconGeometry.fit 的参数校验失败，超过上限则超出几何的支持范围。
     */
    fun fitted(slotCount: Int): Int = slotCount.coerceIn(1, MAX_RADIAL_SLOTS)

    /** 扣掉两侧让位之后的可用长度（像素）；不足 1 像素时按 1 像素计，避免后续预算除出 0。 */
    fun usableExtent(totalPx: Int, leading: Float, trailing: Float): Float =
        (totalPx - leading - trailing).coerceAtLeast(1f)
}

/** 指针事件在底角手势里的动作类别；注入侧按宿主 MotionEvent 的动作映射，本层不接触宿主事件。 */
internal enum class FreeformPointerAction {
    /** 按下。 */
    Down,

    /** 移动。 */
    Move,

    /** 最后一根手指抬起。 */
    Up,

    /** 系统取消这条指针流。 */
    Cancel,

    /** 又一根手指按下。 */
    PointerDown,

    /** 其中一根手指抬起。 */
    PointerUp,

    /** 其它动作。 */
    Other,
}

/**
 * 一帧指针事件里主手指的位置与指针号。
 *
 * 由注入侧从宿主事件读出后传入；以 lambda 传入判定时，只在判定需要这一帧的位置时才读取。
 *
 * @param pointerId 手指的指针号；菜单引擎只跟随发起手势的那一根。
 * @param pointerCount 事件里的手指数。
 * @param x 屏幕坐标 x。
 * @param y 屏幕坐标 y。
 */
internal data class FreeformPointerSample(
    val pointerId: Int,
    val pointerCount: Int,
    val x: Float,
    val y: Float,
)

/**
 * 一次底角手势会话：从按下到抬手之间由注入侧维护的状态，迁移规则集中在这里。
 *
 * 三条状态互相独立：抢流会话是否进行、本次按下是否通过手势环境校验、是否持有本次按下的手势参数。
 * 注入侧按事件依次调用这里的迁移，本层不读宿主状态，可以在 JVM 单测中直接验证。
 */
internal class FreeformGestureSessionState {
    /** 从激活（开始抢流）到抬手或取消之间为真。 */
    var pilferSessionActive: Boolean = false
        private set

    /** 本次按下已通过手势环境校验；抬手、取消或被拒绝后失效。 */
    var environmentApproved: Boolean = false
        private set

    /** 本次按下的手势参数；没有参数时后续事件不进入菜单引擎。 */
    var gestureConfig: CornerGestureConfig? = null
        private set

    /** 上一次指针事件的时刻，用来识别新的按下并复位卡住的抢流会话。 */
    var lastEventAt: Long = 0L

    /**
     * 新的按下是否属于上一轮已经结束的会话：抢流会话仍在进行，且距上一个指针事件超过 [STALE_SESSION_GAP_MS]。
     *
     * 抢流后指针流被系统截断（没有抬手或取消）时，抢流会话会一直停在进行中，
     * 之后的每一次按下都会被当成「抢流后系统重发的按下」而不激活菜单。
     * 只在新的按下时判定：手指按住不动挑选图标时，两次移动之间的间隔可以很长，
     * 按住期间不产生新的按下，停顿不代表流已断；在任意事件上判定会把仍在进行的手势复位。
     */
    fun isStaleSession(now: Long): Boolean =
        pilferSessionActive && now - lastEventAt > STALE_SESSION_GAP_MS

    /** 上一轮会话已经结束：结束它的抢流会话，新的按下按新一轮处理。 */
    fun endStaleSession() {
        pilferSessionActive = false
    }

    /** 菜单已激活：抢流会话从这一刻持续到抬手或取消。 */
    fun activate() {
        pilferSessionActive = true
    }

    /** 结束抢流会话；浮层关闭时调用，下一次按下不再被当作抢流后系统重发的按下。 */
    fun endPilferSession() {
        pilferSessionActive = false
    }

    /** 记录新的按下是否通过手势环境校验。 */
    fun setEnvironmentApproved(approved: Boolean) {
        environmentApproved = approved
    }

    /** 撤回手势环境校验的结果：之后的指针事件不再进入菜单引擎。 */
    fun revokeEnvironmentApproval() {
        environmentApproved = false
    }

    /** 本次按下使用这组手势参数。 */
    fun adoptGestureConfig(config: CornerGestureConfig) {
        gestureConfig = config
    }

    /** 释放手势参数：后续事件不再进入菜单引擎，直到新的按下重新生成。 */
    fun releaseGestureConfig() {
        gestureConfig = null
    }

    /** 抬手或取消：本次手势收场，三条状态全部复位。 */
    fun endGesture() {
        environmentApproved = false
        gestureConfig = null
        pilferSessionActive = false
    }

    /** 两次按下之间超过该间隔，即认为上一轮会话已经结束。 */
    internal companion object {
        const val STALE_SESSION_GAP_MS = 800L
    }
}

/**
 * 指针动作对底角手势会话的影响；只由动作类别决定，与宿主状态无关。
 */
internal object FreeformGestureEventPolicy {
    /** 抬手与取消结束本次手势。 */
    fun endsGesture(action: FreeformPointerAction): Boolean =
        action == FreeformPointerAction.Up || action == FreeformPointerAction.Cancel

    /**
     * 有移动、抬手或多指抬起，说明这条指针流仍在投递事件，取消观察窗随之作废。
     *
     * 重复的按下不算：抢流后系统重发的按下到达时，这条流可能已经断开。
     */
    fun wakesCancelWatch(action: FreeformPointerAction): Boolean =
        action == FreeformPointerAction.Move ||
            action == FreeformPointerAction.Up ||
            action == FreeformPointerAction.PointerUp

    /**
     * 这条指针流的后续事件是否还要继续复制给菜单引擎。
     *
     * 只在本次按下通过手势环境校验、且引擎仍处于手势之中（已按下、正在展开或正在挑选）时继续；
     * 其余情况说明主线程已经排除了底角手势，继续复制只会占用事件队列。
     * 菜单已经展开或进入挑选时必须继续：「更多」面板打开期间菜单要能被再次呼出，
     * 面板才有机会被收掉。
     */
    fun keepsPointerStream(environmentApproved: Boolean, enginePhase: GesturePhase): Boolean =
        environmentApproved &&
            when (enginePhase) {
                GesturePhase.Armed, GesturePhase.Revealing, GesturePhase.Selecting -> true
                else -> false
            }
}

/** 菜单引擎对一帧指针事件的处理结果。 */
internal sealed interface FreeformEngineFeed {
    /** 引擎已经处理这一帧并给出动作。 */
    data class Handled(val action: GestureAction) : FreeformEngineFeed

    /**
     * 抢流后系统发来的取消：引擎保持原状。
     *
     * 系统夺流时先取消旧流再重发按下，把这次取消直接交给引擎会让菜单在重发的按下到达前复位；
     * 调用方改为启动取消观察窗，观察窗内没有移动才按取消收场。
     */
    data object HoldForCancelWatch : FreeformEngineFeed
}

/**
 * 把一帧指针事件交给菜单引擎：每种动作对应一次迁移，多指与取消的处理规则也在这里。
 *
 * 宿主事件的读取经 lambda 传入，只在该动作需要时才执行：按下读取落点，移动读取主手指的位置，
 * 抬手与多指抬起读取抬起的手指。
 *
 * @param engine 菜单引擎。
 * @param config 本次按下的手势参数。
 * @param pilferSessionActive 抢流会话是否进行中；进行中收到取消时不复位引擎。
 * @param pressed 按下的落点与指针号。
 * @param moved 主手指此刻的位置与指针号。
 * @param liftedPointerId 抬起的手指的指针号。
 */
internal object FreeformGestureEnginePolicy {
    fun feed(
        engine: CornerGestureEngine,
        action: FreeformPointerAction,
        config: CornerGestureConfig,
        pilferSessionActive: Boolean,
        pressed: () -> FreeformPointerSample,
        moved: () -> FreeformPointerSample,
        liftedPointerId: () -> Int,
    ): FreeformEngineFeed =
        when (action) {
            FreeformPointerAction.Down ->
                pressed().let { FreeformEngineFeed.Handled(engine.down(it.pointerId, it.x, it.y, config)) }
            FreeformPointerAction.Move ->
                moved().let {
                    FreeformEngineFeed.Handled(engine.move(it.pointerId, it.pointerCount, it.x, it.y, config))
                }
            FreeformPointerAction.Up -> FreeformEngineFeed.Handled(engine.up(liftedPointerId()))
            FreeformPointerAction.Cancel ->
                if (pilferSessionActive) FreeformEngineFeed.HoldForCancelWatch
                else FreeformEngineFeed.Handled(engine.cancel())
            // 多指按下不取消主手势，只忽略新增的那根手指。
            FreeformPointerAction.PointerDown -> FreeformEngineFeed.Handled(GestureAction.Ignore)
            FreeformPointerAction.PointerUp ->
                liftedPointerId().let { lifted ->
                    // 抬起的是误触的另一根手指时完全忽略：交回取消会让菜单在挑选时失去跟踪。
                    if (engine.isTracking(lifted)) FreeformEngineFeed.Handled(engine.up(lifted))
                    else FreeformEngineFeed.Handled(GestureAction.Ignore)
                }
            FreeformPointerAction.Other ->
                FreeformEngineFeed.Handled(if (engine.isClaimed) engine.cancel() else GestureAction.Ignore)
        }
}

/**
 * 抢流后收到系统取消时的观察窗。
 *
 * 抢流在移动帧调用，此时这一帧指针已经分发；系统夺流时会重发按下并取消旧流，
 * 重启后的通道可能不再投递任何事件（日志显示取消之后连续 3.2 秒没有移动、菜单定格）。
 * 这时没有「是否仍在交互」的外部依据，唯一可靠的判据是「观察窗内有没有移动给这条流续命」。
 * 因此取消不立即收场：观察窗到期且期间没有任何移动或抬手时，才按取消收场。
 *
 * 令牌用来作废过期的观察窗：每次启动都换一个令牌，到期通知只在自己的令牌仍是当前令牌时有效。
 */
internal class FreeformCancelWatch {
    private var token = 0L

    private var scheduled = false

    /**
     * 请求启动观察窗。
     *
     * @return 新观察窗的令牌，调用方在窗口到期时交给 [isElapsed]；已有观察窗在等待时返回 null，
     *   不重复投递。
     */
    fun request(): Long? {
        if (scheduled) return null
        scheduled = true
        token++
        return token
    }

    /**
     * 观察窗到期时调用；该观察窗不再占用等待位。
     *
     * @return 到期的是否仍是当前观察窗：期间没有移动或抬手，也没有更晚启动的观察窗。
     */
    fun isElapsed(elapsedToken: Long): Boolean {
        scheduled = false
        return elapsedToken == token
    }

    /** 有移动或抬手到达：这条流仍在投递事件，等待中的观察窗作废。 */
    fun onActivity() {
        token++
        scheduled = false
    }
}

/**
 * 菜单浮层的几何判定：底部手势区的高度，以及按下位置是否落在菜单区域内。
 */
internal object FreeformOverlayGeometry {
    /** 在系统导航栏高度之上再留的余量（dp），用来盖住系统实际判定的吸附边界。 */
    const val GESTURE_INSET_MARGIN_DP = 4

    /** 读不到系统导航栏高度时的兜底值（dp）。 */
    const val BOTTOM_GESTURE_INSET_DP = 40f

    /**
     * 底部手势区的高度（像素）。
     *
     * 保持挂起的浮层要把这一条让给系统，否则从底部上滑会被窗口拦截。
     * 优先采用系统导航栏高度（手势导航下就是那条手势区），取不到时使用兜底值。
     *
     * @param systemNavigationBarHeightPx 系统的 navigation_bar_height；读不到时传 0。
     */
    fun bottomGestureInsetPx(systemNavigationBarHeightPx: Int, density: Float): Int =
        if (systemNavigationBarHeightPx > 0) {
            systemNavigationBarHeightPx + (GESTURE_INSET_MARGIN_DP * density).toInt()
        } else {
            (BOTTOM_GESTURE_INSET_DP * density).toInt()
        }

    /**
     * 按下位置是否落在菜单区域内。
     *
     * 菜单区域由触摸窗口处理点选与点空白关闭，监视器看到这一区域内的按下时不重复处理。
     * 底部手势区不属于菜单区域：从底部上滑是离开当前界面，挂起的菜单必须随之收起。
     *
     * @param y 按下位置的屏幕 y 坐标。
     * @param gestureInsetPx 底部手势区高度，见 [bottomGestureInsetPx]。
     * @param menuHeightFraction 菜单区域占屏幕高度的比例。
     */
    fun inMenuRegion(
        y: Float,
        displayHeightPx: Float,
        gestureInsetPx: Float,
        menuHeightFraction: Float,
    ): Boolean {
        val menuTop = displayHeightPx - gestureInsetPx - displayHeightPx * menuHeightFraction
        return y >= menuTop && y < displayHeightPx - gestureInsetPx
    }
}

/**
 * 一个可见的普通小窗，供挑选退成迷你窗的候选。
 *
 * 三项宿主读取经 lambda 按需求值：没有要排除的实例时不读包名与用户，包名不同的窗口不读用户，
 * 属于被排除实例的窗口不读任务编号；读到的值在同一轮判定内复用。
 *
 * @param readTaskId 任务编号，用来挑出最旧的一个。
 * @param readPackageName 任务所属包。
 * @param readUserId 任务所属用户；主应用与分身共用包名，只能靠它区分。
 */
internal class FreeformOrdinaryWindow(
    private val readTaskId: () -> Int,
    private val readPackageName: () -> String?,
    private val readUserId: () -> Int,
) {
    /** 任务编号。 */
    val taskId: Int by lazy(LazyThreadSafetyMode.NONE) { readTaskId() }

    /** 任务所属包。 */
    val packageName: String? by lazy(LazyThreadSafetyMode.NONE) { readPackageName() }

    /** 任务所属用户。 */
    val userId: Int by lazy(LazyThreadSafetyMode.NONE) { readUserId() }

    /**
     * 是否属于气泡所在的实例：包名与用户都相同。
     *
     * 排除的包名为空时不排除任何窗口，包名与用户都不读取；包名不同时不读取用户。
     */
    fun belongsToInstance(excludedPackage: String?, excludedUserId: Int): Boolean =
        !excludedPackage.isNullOrEmpty() && packageName == excludedPackage && userId == excludedUserId
}

/**
 * 气泡点开新小窗时的退让决策：小窗数量已满时，把最旧的一个普通小窗退成迷你窗。
 *
 * 迷你窗不占「小窗数量」额度，旧窗口因此得以保留，新窗口也能正常开成小窗。
 */
internal object FreeformDemotionPolicy {
    /** 是否需要退让：总闸开启，且可见的普通小窗数量已经达到上限。 */
    fun isQuotaFull(
        zoomInteractionActive: Boolean,
        ordinaryWindowCount: Int,
        maxWindowCount: Int,
    ): Boolean = zoomInteractionActive && ordinaryWindowCount >= maxWindowCount

    /**
     * 要退成迷你窗的窗口在候选中的下标：任务编号最小的一个。
     *
     * 气泡所属的实例自己已经有普通小窗时，这次是前置它而不是新开，不能把它缩小；
     * 主应用与分身共用包名，必须连用户一起比较，否则会缩小另一个实例的窗口。
     *
     * 候选的宿主读取按需求值：先逐个判断是否属于被排除的实例，再对留下的候选读取任务编号。
     *
     * @return 候选为空或全部属于被排除的实例时返回 null，此时不退让。
     */
    fun demotionTargetIndex(
        ordinaryWindows: List<FreeformOrdinaryWindow>,
        excludedPackage: String?,
        excludedUserId: Int,
    ): Int? =
        ordinaryWindows
            .withIndex()
            .filter { (_, window) -> !window.belongsToInstance(excludedPackage, excludedUserId) }
            .minByOrNull { (_, window) -> window.taskId }
            ?.index
}

/**
 * 目标包当前适用的系统入口；两项都在读取时才向宿主取值，读到后复用。
 *
 * 三项系统入口按固定顺序依次尝试，前一项没有执行成功时才轮到后一项：
 * - 前台全屏任务就地切为普通小窗：由调用方最先尝试。入口自身按「小窗服务 → 切换动画 → 全屏任务」
 *   的顺序校验，宿主不具备条件时不遍历任务树，因此不在这里预先读取；
 * - [switchToMini]：可见普通小窗切为迷你窗；
 * - [restoreToDefault]：迷你窗或贴边悬挂恢复为普通小窗。
 *
 * 三项都不适用或执行失败后，由调用方继续查询贴边浮标，再经启动器以小窗启动；
 * 这两步不依赖窗口形态，不属于本决策。
 *
 * @param readForm 目标包的窗口形态，见 [FreeformTaskFormPolicy.windowForm]；就地切换没有执行后才读取。
 * @param readVisibleOrdinaryZoomTask 目标包有可见的普通小窗；窗口形态为「可见窗口」时才读取。
 * @param readRestorableTaskCount 目标包里迷你窗或贴边悬挂的任务数；前两项都没有执行时才读取。
 */
internal class FreeformWindowEntries(
    private val readForm: () -> WindowForm,
    private val readVisibleOrdinaryZoomTask: () -> Boolean,
    private val readRestorableTaskCount: () -> Int,
) {
    /** 目标包的窗口形态。 */
    val form: WindowForm by lazy(LazyThreadSafetyMode.NONE) { readForm() }

    /**
     * 目标包有可见的普通小窗，可以切成迷你窗。
     *
     * 同一包名下另有迷你窗或贴边悬挂任务时形态不是「可见窗口」，此时不切迷你窗，
     * 交给恢复入口统一处理；窗口形态不是「可见窗口」时不查找可见普通小窗。
     */
    val switchToMini: Boolean by lazy(LazyThreadSafetyMode.NONE) {
        form == WindowForm.VisibleWindow && readVisibleOrdinaryZoomTask()
    }

    /** 目标包有迷你窗或贴边悬挂的任务，必须先走恢复入口：每点一次多一个任务，任务栈会持续累积。 */
    val restoreToDefault: Boolean by lazy(LazyThreadSafetyMode.NONE) { readRestorableTaskCount() > 0 }
}

/**
 * 菜单点中应用后的入口决策：按目标包当前的窗口形态，决定哪些系统入口适用。
 *
 * 宿主读取一律经 lambda 传入，在对应入口被读取时才执行，同一轮判定内各读取一次。
 */
internal object FreeformEntryPolicy {
    /**
     * @param form 目标包的窗口形态，见 [FreeformTaskFormPolicy.windowForm]。
     * @param visibleOrdinaryZoomTask 目标包有可见的普通小窗。
     * @param restorableTaskCount 目标包里迷你窗或贴边悬挂的任务数。
     */
    fun decide(
        form: () -> WindowForm,
        visibleOrdinaryZoomTask: () -> Boolean,
        restorableTaskCount: () -> Int,
    ): FreeformWindowEntries =
        FreeformWindowEntries(
            readForm = form,
            readVisibleOrdinaryZoomTask = visibleOrdinaryZoomTask,
            readRestorableTaskCount = restorableTaskCount,
        )
}

/** 返回手势切换形态时不执行的原因，同时给出两种日志用的取值。 */
internal enum class FreeformFormReject(
    /** 前置校验返回的拒绝原因。 */
    val blockReason: String,
    /** 执行入口的调试日志码。 */
    val noopCode: String,
) {
    MODULE_OFF("MODULE_OFF", "SYSTEM_PREDICTIVE_BACK_NOOP_MODULE_OFF"),
    ZOOM_INTERACTION_OFF("ZOOM_INTERACTION_OFF", "SYSTEM_PREDICTIVE_BACK_NOOP_ZOOM_INTERACTION_OFF"),
    NO_TASKS("NO_TASKS", "SYSTEM_PREDICTIVE_BACK_NOOP_NO_TASKS"),
    NO_FOCUSED_TASK("NO_FOCUSED_TASK", "SYSTEM_PREDICTIVE_BACK_NOOP_NO_FOCUSED_TASK"),
    NO_PACKAGE("NO_PACKAGE", "SYSTEM_PREDICTIVE_BACK_NOOP_NO_PACKAGE"),
    LAUNCHER("LAUNCHER_TARGET", "SYSTEM_PREDICTIVE_BACK_NOOP_LAUNCHER"),
}

/** 焦点任务要执行的形态切换。 */
internal sealed interface FreeformFormTarget {
    /** 前台全屏任务就地切为普通小窗。 */
    data class ToZoom(val packageName: String, val userId: Int) : FreeformFormTarget

    /** 浮动任务切回全屏。 */
    data class ToFullscreen(val packageName: String) : FreeformFormTarget

    /** 既不是全屏任务也不属于浮动场景（例如分屏）：不动作。 */
    data class Unsupported(val packageName: String, val zoomState: Int) : FreeformFormTarget

    /** 前置条件不满足，不动作。 */
    data class Rejected(val reason: FreeformFormReject) : FreeformFormTarget
}

/**
 * 返回手势「全屏 ↔ 小窗」切换的决策：焦点任务该走哪个系统入口，以及不能执行的原因。
 *
 * 任务形态的判断只依赖注入侧读出的事实。两个调用方共用同一份决策：命中当帧的前置校验
 * 返回原因并取消跟踪，执行入口按同一原因输出调试日志码，两处的判定不会漂移。
 */
internal object FreeformFormSwitchPolicy {
    /** 读取任务树之前的闸门；返回 null 表示可以继续解析焦点任务。 */
    fun switchGateReason(moduleEnabled: Boolean, zoomInteractionActive: Boolean): FreeformFormReject? =
        when {
            !moduleEnabled -> FreeformFormReject.MODULE_OFF
            // 「启用交互」总闸关闭后不再改写小窗行为，形态切换一并放弃。
            !zoomInteractionActive -> FreeformFormReject.ZOOM_INTERACTION_OFF
            else -> null
        }

    /**
     * 焦点任务的切换目标。
     *
     * 桌面上焦点任务往往就是启动器自身：既不是可切小窗的全屏应用，也不该被当成普通目标
     * 切成小窗，因此启动器一律拒绝。
     *
     * 包名为空或属于桌面时读完包名即拒绝，其后的宿主读取都不会发生。
     *
     * @param focusedPackage 焦点任务所属包；读不到时拒绝执行。
     * @param launcherPackages 被当作桌面的包名。
     * @param focusedUserId 焦点任务所属用户。分身与主应用包名相同，切换时按它定位到同一份实例；
     *   焦点任务满足全屏判据时才读取。
     * @param focusedFullscreenTask 焦点任务满足全屏判据，见 [FreeformTaskForm.focusedFullscreen]；
     *   包名通过校验后才读取，入参是焦点任务所属包。
     * @param focusedFlexibleScenario 宿主判定焦点任务属于浮动窗口场景；焦点任务不满足全屏判据时才读取。
     * @param focusedZoomState 焦点任务的 zoom 状态；仅在两种入口都不适用时读取，用于诊断。
     */
    fun target(
        focusedPackage: String?,
        launcherPackages: Collection<String>,
        focusedUserId: () -> Int,
        focusedFullscreenTask: (packageName: String) -> Boolean,
        focusedFlexibleScenario: () -> Boolean,
        focusedZoomState: () -> Int,
    ): FreeformFormTarget =
        when {
            focusedPackage == null -> FreeformFormTarget.Rejected(FreeformFormReject.NO_PACKAGE)
            focusedPackage in launcherPackages -> FreeformFormTarget.Rejected(FreeformFormReject.LAUNCHER)
            focusedFullscreenTask(focusedPackage) -> FreeformFormTarget.ToZoom(focusedPackage, focusedUserId())
            focusedFlexibleScenario() -> FreeformFormTarget.ToFullscreen(focusedPackage)
            else -> FreeformFormTarget.Unsupported(focusedPackage, focusedZoomState())
        }

    /**
     * 执行前的校验：宿主的小窗服务与对应的入口方法是否可用、是否正在播放切换动画。
     *
     * 四项宿主状态按需读取：只有目标对应的入口才会读取它需要的那几项。
     *
     * @param animatingSwitchToZoom 宿主正在播「切到小窗」的动画。此时插入切换会被宿主
     *   判定为状态冲突而丢弃。
     * @return 不能执行的原因；null 表示可以执行。
     */
    fun blockReason(
        target: FreeformFormTarget,
        servicePresent: () -> Boolean,
        animatingSwitchToZoom: () -> Boolean,
        zoomSwitchMethodPresent: () -> Boolean,
        fullscreenMethodPresent: () -> Boolean,
    ): String? =
        when (target) {
            is FreeformFormTarget.Rejected -> target.reason.blockReason
            is FreeformFormTarget.ToZoom ->
                when {
                    !servicePresent() -> "FLEXIBLE_SERVICE_MISSING"
                    animatingSwitchToZoom() -> "SWITCH_ANIMATING"
                    !zoomSwitchMethodPresent() -> "ZOOM_METHOD_MISSING"
                    else -> null
                }
            is FreeformFormTarget.ToFullscreen ->
                when {
                    !servicePresent() -> "FLEXIBLE_SERVICE_MISSING"
                    !fullscreenMethodPresent() -> "FULLSCREEN_METHOD_MISSING"
                    else -> null
                }
            is FreeformFormTarget.Unsupported -> "UNSUPPORTED_FORM_" + target.zoomState
        }
}

/** 「更多」面板不能打开的原因。 */
internal sealed interface FreeformPanelBlock {
    /** 模块已停用。 */
    data object ModuleOff : FreeformPanelBlock

    /** 屏幕上已有菜单或背景层；只在要求屏幕上没有浮层的路径上判定。 */
    data object OverlayPresent : FreeformPanelBlock

    /** 已有面板会话在走（原生面板还没关干净）。 */
    data object PanelBusy : FreeformPanelBlock

    /** 手势环境不允许；[reason] 是手势环境给出的具体原因。 */
    data class Environment(val reason: String) : FreeformPanelBlock

    /** 触发通道的诊断日志码里使用的原因取值。 */
    val reasonCode: String
        get() =
            when (this) {
                ModuleOff -> "MODULE_OFF"
                OverlayPresent -> "OVERLAY_PRESENT"
                PanelBusy -> "PANEL_BUSY"
                is Environment -> "ENV_" + reason
            }
}

/**
 * 打开「更多」面板的门禁。
 *
 * 已有面板会话在走时不再排队：宿主会直接拒绝打开，刚建的背景层会留成一层收不掉的空窗口。
 * 两个入口的判定内容相同、顺序不同：触发通道在指针流上同步判定，先排除屏幕上已有浮层；
 * 打开入口在动作投递到主线程之后复核，先复核手势环境。原因取值在两个入口中保持一致。
 */
internal object FreeformPanelGate {
    /**
     * 触发通道的前置校验（返回手势下拉、桌面返回手势与桌面手势）。
     *
     * @param requireNoOverlay 桌面路径要求屏幕上没有菜单或背景层：命中当帧先确认，
     *   避免执行到真正开面板时才发现被拦下（桌面手势被拦下时不抢流）。
     */
    fun triggerBlock(
        moduleEnabled: Boolean,
        requireNoOverlay: Boolean,
        overlayPresent: Boolean,
        panelBusy: Boolean,
        environmentBlock: () -> FreeformPanelBlock?,
    ): FreeformPanelBlock? {
        if (!moduleEnabled) return FreeformPanelBlock.ModuleOff
        if (requireNoOverlay && overlayPresent) return FreeformPanelBlock.OverlayPresent
        if (panelBusy) return FreeformPanelBlock.PanelBusy
        return environmentBlock()
    }

    /** 真正打开面板前的复核：先看手势环境，再看屏幕上是否已有浮层。 */
    fun openBlock(
        moduleEnabled: Boolean,
        requireNoOverlay: Boolean,
        overlayPresent: Boolean,
        panelBusy: Boolean,
        environmentBlock: () -> FreeformPanelBlock?,
    ): FreeformPanelBlock? {
        if (!moduleEnabled) return FreeformPanelBlock.ModuleOff
        environmentBlock()?.let { return it }
        if (requireNoOverlay && overlayPresent) return FreeformPanelBlock.OverlayPresent
        if (panelBusy) return FreeformPanelBlock.PanelBusy
        return null
    }
}

/** 抢流判定的结论：这一帧抢不抢指针流。 */
internal sealed interface FreeformPilferVerdict {
    /** 位移小于抖动阈值，这一帧不抢。 */
    data object HoldForMove : FreeformPilferVerdict

    /** 手势偏上（回桌面、迷你窗）：让给系统。 */
    data object YieldVertical : FreeformPilferVerdict

    /** 手势过于水平（进度条、横向列表）：让给应用。 */
    data object YieldHorizontal : FreeformPilferVerdict

    /** 可以抢流；[movedPx] 是抢流这一刻手指的累计位移，仅用于诊断。 */
    data class Take(val movedPx: Float, val leftSide: Boolean) : FreeformPilferVerdict
}

/**
 * 抢流门禁：第一个 MOVE 帧判定这次按下是不是底角手势的斜向内推。
 *
 * 抢流不可逆，只让这一帧通过，不弃权整条手势：任一判据不满足时只回答「这一帧不抢」，
 * 手指后续转成斜向时仍会正常抢流。判据与菜单引擎的激活判据保持同一组比例，
 * 比例不一致会出现「菜单已激活但指针流没有被抢」的穿透。
 */
internal object FreeformPilferGate {
    /**
     * 抢流的最小位移（像素）。
     *
     * 只用来挡手指按住时的轻微抖动；不能按 touchSlop（8dp，约 28px）来算：
     * 页面横向滚动按位移累加，应用多收到一帧 MOVE 就会先滚一段再被抢回来，
     * 那一段就是用户看到的左右横移。
     */
    const val MIN_MOVE_PX = 6f

    /**
     * upward / inward 超过这个比值即按「垂直上滑」处理，这一帧不抢流。
     *
     * 必须与 [CornerGestureEngine.VERTICAL_UPWARD_RATIO] 一致：抢流侧更严时，
     * 会出现在菜单引擎看来仍是底角手势、而抢流已经放弃的区间，
     * 落在区间里的手势全程留给应用。
     */
    const val VERTICAL_ABORT_RATIO = CornerGestureEngine.VERTICAL_UPWARD_RATIO

    /**
     * @param downX 按下位置的 x 坐标，用来判断起手侧。
     * @param displayWidthPx 屏幕宽度（像素）。
     */
    fun evaluate(
        downX: Float,
        downY: Float,
        x: Float,
        y: Float,
        displayWidthPx: Float,
    ): FreeformPilferVerdict {
        val leftSide = downX <= displayWidthPx / 2f
        val inward = if (leftSide) x - downX else downX - x
        val upward = downY - y
        val moved = sqrt(inward * inward + upward * upward)
        if (moved < MIN_MOVE_PX) return FreeformPilferVerdict.HoldForMove
        if (upward > inward * VERTICAL_ABORT_RATIO) return FreeformPilferVerdict.YieldVertical
        if (upward < inward * CornerGestureEngine.MIN_UPWARD_RATIO) {
            return FreeformPilferVerdict.YieldHorizontal
        }
        return FreeformPilferVerdict.Take(moved, leftSide)
    }
}

/** 抢流判定对一帧移动的结论。 */
internal sealed interface FreeformPilferDecision {
    /** 这一帧不抢流：没有进行中的判定，或者判据尚未满足。 */
    data object Hold : FreeformPilferDecision

    /**
     * 第一个满足位移阈值的移动帧按比例判据抢流。
     *
     * @param movedPx 抢流这一刻手指的累计位移，仅用于诊断：数值大说明应用在抢流前已收到足够的位移。
     * @param leftSide 起手侧。
     * @param originX 原始落点的 x 坐标。
     * @param originY 原始落点的 y 坐标。
     */
    data class TakeAtFirstMove(
        val movedPx: Float,
        val leftSide: Boolean,
        val originX: Float,
        val originY: Float,
    ) : FreeformPilferDecision

    /** 判定实例按累计位移确认了角区斜推；这一帧抢流，不产生诊断与待消费的激活。 */
    data object ActivatedByMovement : FreeformPilferDecision
}

/**
 * 抢流判定：回答「这一帧能不能抢流」的状态机，与菜单引擎是两个实例。
 *
 * 抢流不可逆，必须等判定确认这是底角手势的斜向内推才能抢，普通点击不能被一并抢走。
 * 判定只跟踪角区内的一次按下：按下的位置不满足条件时，后续移动不抢流；
 * 抬手、取消或被桌面手势接手后判定作废，直到下一次按下。
 *
 * 位移坐标经 lambda 传入：没有进行中的判定时不读取这一帧的位置。
 */
internal class FreeformPilferTracker {
    private val engine = CornerGestureEngine()

    private var config: CornerGestureConfig? = null

    private var originX = 0f

    private var originY = 0f

    /** 新的按下：从落点开始一次判定。 */
    fun begin(pointerId: Int, x: Float, y: Float, config: CornerGestureConfig) {
        this.config = config
        originX = x
        originY = y
        engine.down(pointerId, x, y, config)
    }

    /** 判定作废：抬手、取消，或这条指针流被其它手势接手。 */
    fun reset() {
        engine.cancel()
        config = null
    }

    /**
     * 这一帧移动的抢流结论。
     *
     * 判定实例仍停在「已按下」时按 [FreeformPilferGate] 的比例判据裁决：抢流时机压到第一个满足
     * 位移阈值的移动帧，应用在抢流前只收到极少的位移。判据尚未满足时只回答这一帧不抢，
     * 不弃权整条手势，手指后续转成斜向内推时仍会抢流。
     *
     * 判定实例已经离开「已按下」时，沿用菜单引擎的同一套位移判定。
     */
    fun move(sample: () -> FreeformPointerSample): FreeformPilferDecision {
        val config = this.config ?: return FreeformPilferDecision.Hold
        if (engine.phase != GesturePhase.Armed) {
            val position = sample()
            val activated =
                engine.move(position.pointerId, position.pointerCount, position.x, position.y, config)
            return if (activated is GestureAction.Activate) FreeformPilferDecision.ActivatedByMovement
            else FreeformPilferDecision.Hold
        }
        val position = sample()
        val verdict =
            FreeformPilferGate.evaluate(
                downX = originX,
                downY = originY,
                x = position.x,
                y = position.y,
                displayWidthPx = config.displayWidth,
            )
        if (verdict !is FreeformPilferVerdict.Take) return FreeformPilferDecision.Hold
        return FreeformPilferDecision.TakeAtFirstMove(verdict.movedPx, verdict.leftSide, originX, originY)
    }
}

/** 目标应用的 uid 尚未解析。 */
internal const val FREEFORM_SENDER_UID_UNRESOLVED = -2

/**
 * 广播发起方校验：system_server 里的入口只接受可信进程发来的动作。
 *
 * 可信发起方为系统进程、模块自身与对应的目标应用（侧边栏进程或 SystemUI）。
 * 目标应用的 uid 首次使用时解析并缓存；缓存可能取到 -1（解析失败），此时一律拒绝。
 */
internal object FreeformSenderGate {
    /**
     * @param cachedTargetUid 目标应用的 uid 缓存；尚未解析时为 [FREEFORM_SENDER_UID_UNRESOLVED]。
     * @return 是否可信；目标应用尚未解析时返回 null，由调用方解析后按解析结果判定。
     *
     * [moduleUid] 取惰性求值：查询模块自身的 uid 要访问 PackageManager，而本判定在每次广播
     * 到达时执行；发起方无效或是系统进程时不查询。
     */
    fun isTrusted(
        uid: Int,
        systemUid: Int,
        moduleUid: () -> Int,
        cachedTargetUid: Int,
    ): Boolean? =
        when {
            uid < 0 -> false
            uid == systemUid -> true
            uid == moduleUid() -> true
            cachedTargetUid != FREEFORM_SENDER_UID_UNRESOLVED -> uid == cachedTargetUid
            else -> null
        }
}

/**
 * 一次设置变更要执行的联动，由 [FreeformSettingsPlanPolicy] 按新旧设置快照算出。
 *
 * 只描述「做不做」，执行顺序与执行方式仍由协调器负责。
 */
internal data class FreeformSettingsPlan(
    /** 清掉「更多」面板的回退冷却。 */
    val resetPanelFallback: Boolean,

    /** 菜单链路按「重新开始」处理：面板触发链从关到开，或输入通道尚未注册。 */
    val resuming: Boolean,

    /** 输入监视器需要保持注册。 */
    val monitorActive: Boolean,

    /** 向侧边栏进程重新解析菜单条目（工具 / 快捷方式 / 分身）。 */
    val refreshSidebarEntries: Boolean,

    /** 重新生成应用目录。 */
    val refreshCatalog: Boolean,

    /** 生成目录时重读应用列表。 */
    val reloadCatalogApps: Boolean,

    /** 收掉菜单浮层：模块停用，或底角手势关闭且浮层没有在承载「更多」面板。 */
    val teardownMenu: Boolean,
)

/**
 * 设置变更联动的决策。
 *
 * 输入监视器不只服务底角手势：桌面手势、返回手势的桌面支持与迷你窗长按静音都挂在同一条
 * 指针流上。任一消费者需要就保持注册；底角手势关闭时不得一并拆除，
 * 否则其余消费者再也收不到事件。这里不看手势环境：环境判定分两层（角区判定与指针处理
 * 都会拒绝），按环境决定是否注销时，一次暂时的环境拒绝就会让监视器被拆掉且无人重建。
 */
internal object FreeformSettingsPlanPolicy {
    /**
     * @param pointerRegistered 输入通道当前是否已注册。
     * @param colorOs17OrNewer 宿主是否为 ColorOS 17 及以上：只有它能够单独支撑输入监视器。
     * @param catalogMatchesSettings 当前目录快照是否与新设置一致。
     * @param catalogEmpty 目录快照里两侧分组都没有应用。
     * @param hasSidebarPins 任一分组里有需要向侧边栏进程解析的条目。
     * @param hostingPanel 浮层正在承载「更多」面板。
     */
    fun decide(
        previous: ModuleSettingsSnapshot,
        settings: ModuleSettingsSnapshot,
        pointerRegistered: Boolean,
        colorOs17OrNewer: Boolean,
        catalogMatchesSettings: Boolean,
        catalogEmpty: Boolean,
        hasSidebarPins: Boolean,
        hostingPanel: Boolean,
    ): FreeformSettingsPlan {
        val selectionChanged =
            settings.pinsSaved != previous.pinsSaved ||
                settings.pinnedTargets != previous.pinnedTargets ||
                settings.alternatePinnedTargets != previous.alternatePinnedTargets
        // 面板触发链从关到开也算「重新开始」：目录可能在这期间过期，按恢复处理刷新一次。
        val panelResumed = settings.morePanelTriggerActive && !previous.morePanelTriggerActive
        val panelSettingsChanged =
            settings.panelDataSource != previous.panelDataSource ||
                settings.panelHiddenPackages != previous.panelHiddenPackages
        val resuming = panelResumed || !pointerRegistered
        val reloadCatalogApps = resuming || selectionChanged || catalogEmpty
        return FreeformSettingsPlan(
            // 数据来源或过滤变化时清掉回退冷却：切到系统原生后应立刻按新来源尝试，不残留旧回退。
            resetPanelFallback = !settings.enabled || panelResumed || panelSettingsChanged,
            resuming = resuming,
            monitorActive =
                settings.systemInputMonitorActive &&
                    (colorOs17OrNewer ||
                        settings.cornerInteractionActive ||
                        settings.desktopSwipePanelEffective ||
                        settings.longPressMuteEffective),
            refreshSidebarEntries =
                settings.morePanelTriggerActive && (resuming || selectionChanged) && hasSidebarPins,
            refreshCatalog =
                settings.morePanelTriggerActive &&
                    (reloadCatalogApps || !catalogMatchesSettings),
            reloadCatalogApps = reloadCatalogApps,
            teardownMenu = !settings.enabled || (!settings.cornerInteractionActive && !hostingPanel),
        )
    }
}

/**
 * 小窗的系统形态取值（宿主的 `getFlexibleZoomState()`）。
 *
 * 取值由宿主定义：0 为全屏任务，1 为普通小窗，2 为迷你窗，8 为贴边悬挂。
 * 判断只在数值上进行比较，注入侧读出宿主状态后以这些常量传入。
 */
internal object FreeformZoomState {
    /** 全屏任务：没有进入任何浮动形态。 */
    const val FULLSCREEN = 0

    /** 普通小窗。 */
    const val ORDINARY = 1

    /** 迷你窗。 */
    const val MINI = 2

    /** 贴边悬挂。 */
    const val READY = 8
}

/**
 * 单个任务此刻的形态判定输入。
 *
 * 三项宿主读取经 lambda 按需求值，读到后复用：判据按「zoom 状态 → 可见性 → 浮动场景」的顺序求值，
 * 排在前面的判据足以定论时，后面的读取不会发生；同一轮判定内已读到的值不再重复读取。
 * 字段全部由注入侧从宿主读出后传入，本层不读反射；形态判断集中在派生属性上，
 * 可以在 JVM 单测中直接验证。
 *
 * @param readZoomState 宿主的 [FreeformZoomState] 取值。
 * @param readVisible 任务此刻在屏幕上可见。
 * @param readFlexibleScenario 宿主判定该任务属于浮动窗口场景（普通小窗、迷你窗、贴边悬挂）。
 * @param focused 任务是焦点任务。
 * @param fillsScreen 任务的 bounds 铺满整屏。
 */
internal class FreeformTaskForm(
    private val readZoomState: () -> Int,
    private val readVisible: () -> Boolean,
    private val readFlexibleScenario: () -> Boolean,
    val focused: Boolean = false,
    val fillsScreen: Boolean = false,
) {
    /** 宿主的 [FreeformZoomState] 取值。 */
    val zoomState: Int by lazy(LazyThreadSafetyMode.NONE) { readZoomState() }

    /** 任务此刻在屏幕上可见。 */
    val visible: Boolean by lazy(LazyThreadSafetyMode.NONE) { readVisible() }

    /** 宿主判定该任务属于浮动窗口场景。 */
    val flexibleScenario: Boolean by lazy(LazyThreadSafetyMode.NONE) { readFlexibleScenario() }

    /** 必须经系统恢复入口处理的任务：迷你窗、贴边悬挂，或不可见的浮动任务。 */
    val needsSystemRestore: Boolean
        get() = FreeformTaskFormPolicy.needsSystemRestore(zoomState, { visible }, { flexibleScenario })

    /** 迷你窗或贴边悬挂：点一下即恢复为普通小窗的任务。 */
    val restorable: Boolean
        get() = FreeformTaskFormPolicy.isRestorable(zoomState)

    /** 屏幕上可见的普通小窗。 */
    val ordinaryZoomWindow: Boolean
        get() = FreeformTaskFormPolicy.isOrdinaryZoomWindow(visible, zoomState)

    /** 焦点、可见且铺满整屏，可以就地切为普通小窗的全屏任务。 */
    val focusedFullscreen: Boolean
        get() = focused && visible &&
            FreeformTaskFormPolicy.isFullscreenForm(zoomState, { flexibleScenario }, { fillsScreen })
}

/**
 * 任务形态判定：目标包的窗口形态、全屏判据与可恢复判据。
 *
 * 判据全部来自宿主自己的状态（可见性、浮动场景、zoom 状态、bounds），模块不自造状态。
 */
internal object FreeformTaskFormPolicy {
    /**
     * 判定任务「铺满整屏」的阈值。
     *
     * 普通小窗的最大尺寸约为屏宽 100%、屏高 80%，与全屏在高度上差别明显，
     * 两侧都达到该比例即足以认定为全屏。
     */
    const val FULLSCREEN_SIZE_RATIO = 0.9f

    /**
     * 该任务是否必须经系统恢复入口处理。
     *
     * 迷你窗与贴边悬挂同样处于可见状态，只按可见性前置不会改变形态，
     * 因此这两种状态优先于可见性判定；不可见的浮动任务（退出中、挂起）也一并计入。
     * 可见性与浮动场景按需求值：zoom 状态已是迷你窗或贴边悬挂时不读取，
     * 任务可见时也不读取浮动场景。
     */
    fun needsSystemRestore(
        zoomState: Int,
        visible: () -> Boolean,
        flexibleScenario: () -> Boolean,
    ): Boolean =
        isRestorable(zoomState) || (!visible() && flexibleScenario())

    /** 迷你窗或贴边悬挂：宿主点一下即恢复为普通小窗的两种状态。 */
    fun isRestorable(zoomState: Int): Boolean =
        zoomState == FreeformZoomState.MINI || zoomState == FreeformZoomState.READY

    /** 屏幕上可见的普通小窗：菜单再点它时切为迷你窗。 */
    fun isOrdinaryZoomWindow(visible: Boolean, zoomState: Int): Boolean =
        visible && zoomState == FreeformZoomState.ORDINARY

    /**
     * 全屏判据，分两种 zoom 状态。
     *
     * - 全屏取值且不属于浮动场景：没有进过小窗的普通全屏任务；
     * - 普通小窗取值但 bounds 铺满整屏：进过小窗、之后最大化或重新以全屏拉起的任务。
     *   宿主不会把该字段清回全屏取值，只按字段判定会让这类应用永远无法切换。
     *
     * 迷你窗、贴边悬挂与其它取值一律不接，交回后续入口。两个判据按需求值：
     * 只在对应的 zoom 状态下才读取宿主状态。
     */
    fun isFullscreenForm(
        zoomState: Int,
        flexibleScenario: () -> Boolean,
        fillsScreen: () -> Boolean,
    ): Boolean =
        when (zoomState) {
            FreeformZoomState.FULLSCREEN -> !flexibleScenario()
            FreeformZoomState.ORDINARY -> fillsScreen()
            else -> false
        }

    /**
     * 任务 bounds 是否铺满整屏，容许状态栏与导航条带来的少量差异。
     */
    fun fillsScreen(
        boundsWidthPx: Int,
        boundsHeightPx: Int,
        screenWidthPx: Int,
        screenHeightPx: Int,
    ): Boolean =
        boundsWidthPx >= screenWidthPx * FULLSCREEN_SIZE_RATIO &&
            boundsHeightPx >= screenHeightPx * FULLSCREEN_SIZE_RATIO

    /**
     * 目标包此刻的窗口形态，供启动判断使用。
     *
     * 判定顺序不能调整：迷你窗与贴边悬挂同样是可见任务，先判可见会把它们当成普通可见窗口，
     * 只前置而不改变形态；可见窗口优先于不可见的浮动任务；三者都不是即为后台任务。
     *
     * 每个任务的三项宿主读取按需求值：前一轮判定已读到的值直接复用，任一轮有任务满足判据即停止，
     * 其后的任务不再读取。
     *
     * @param forms 目标包名下的全部任务；任务树取不到时传 null。
     */
    fun windowForm(forms: List<FreeformTaskForm>?): WindowForm {
        if (forms.isNullOrEmpty()) return WindowForm.None
        if (forms.any { it.needsSystemRestore }) return WindowForm.FlexibleHidden
        if (forms.any { it.visible }) return WindowForm.VisibleWindow
        if (forms.any { it.flexibleScenario }) return WindowForm.FlexibleHidden
        return WindowForm.BackgroundTask
    }
}

/**
 * 目标包在屏幕上的状态，供菜单启动判断用。
 */
enum class WindowForm {
    None,

    /** 屏幕上已有可见窗口：全屏或小窗，都不该再新建。 */
    VisibleWindow,

    /**
     * 任务存在、属于浮动场景，但当前不可见（迷你窗 / 贴边挂起）。
     * 需要让系统把它切回可见的小窗，而不是重新启动一个。
     */
    FlexibleHidden,

    /** 只有后台的普通全屏任务：按正常小窗启动。 */
    BackgroundTask,
}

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

/**
 * 侧滑手势的方向约束：只认「拉出来之后竖直下拉」的那一段位移。
 *
 * 约束只用在**下拉**方向：下拉是顺着手指自然回落，方向一斜就很容易把「更多」面板
 * 误触出来；上滑要先克服手腕内旋、本来就不容易触发，不加限制。这里按「与竖直方向的夹角」判定。
 *
 * 门槛按**跟踪窗口内**的角度定，不是物理手势的角度：返回手势的 DOWN 落在边缘内滑之后，
 * 斜划时横向位移已经走掉大半，剩下的位移看着只有 ~29°（日志显示误触即按此产生）。
 * 所以整段收到 ±20°、最近一段 ±15°；正常「拉出 → 竖直下拉」的窗口角度在 10° 以内，照样触发。
 *
 * - 等价条件：|dx| <= |dy| × tan(20°)，纯数值，放进单测里钉住。
 *
 * [dx]/[dy] 传的是**锚点之后**的位移，不是整段行程：边缘内滑本身是横向的，
 * 把它算进去会让正常竖滑被判成斜滑（见 PredictiveBackSwipeHook 的注释）。
 */
internal object PredictiveBackAngle {

    /**
     * 整段位移允许的最大偏角（相对竖直方向）。
     *
     * 30° 会放过「斜划时顺势向下带」的轨迹（日志显示为 29°），收紧到 20° 才能拦住；
     * 只判整段不足：斜向起手、后段转正会抵消累计角度，因此另设
     * [MAX_RECENT_DEGREES_FROM_VERTICAL] 只看最近走向，比此值更严。
     */
    const val MAX_DEGREES_FROM_VERTICAL = 20f

    /**
     * 最近一小段走向允许的最大偏角。
     *
     * 日志显示误触的轨迹是「整段 29°、最近 17~19°」逐步逼近阈值后再触发；
     * 收紧到 15° 后这类轨迹会被挡下，正常的近竖直下拉（窗口角度 <10°）不受影响。
     */
    const val MAX_RECENT_DEGREES_FROM_VERTICAL = 15f

    private val MAX_RADIANS = MAX_DEGREES_FROM_VERTICAL * (PI.toFloat() / 180f)
    private val MAX_RECENT_RADIANS = MAX_RECENT_DEGREES_FROM_VERTICAL * (PI.toFloat() / 180f)

    /** 整段位移是否仍算「竖直方向」。dy 为 0（纯横滑）一律不算。 */
    fun isVertical(dx: Float, dy: Float): Boolean = within(dx, dy, MAX_RADIANS)

    /** 最近一小段的走向是否仍算「竖直方向」。 */
    fun isRecentVertical(dx: Float, dy: Float): Boolean = within(dx, dy, MAX_RECENT_RADIANS)

    private fun within(dx: Float, dy: Float, limit: Float): Boolean {
        if (abs(dy) <= 0f) return false
        // 取绝对值再算角度：上滑 dy 是负数，直接 atan2(dx, dy) 会落到 180° 那一侧。
        return atan2(abs(dx), abs(dy)) <= limit
    }

    /** 位移与竖直方向的夹角（度），诊断用。 */
    fun degreesFromVertical(dx: Float, dy: Float): Int {
        if (abs(dy) <= 0f && abs(dx) <= 0f) return 0
        return Math.toDegrees(atan2(abs(dx), abs(dy)).toDouble()).toInt()
    }
}

/** 桌面返回手势识别命中后交给协调器执行的动作与位置。 */
internal data class PredictiveBackDesktopTrigger(
    val action: String,
    val leftEdge: Boolean,
    val x: Float,
    val y: Float,
)

/**
 * 系统桌面（启动器前台）上的返回手势识别。
 *
 * 应用内由系统先开始返回手势，[PredictiveBackSwipeTracker] 直接收到「开始」事件；
 * 桌面（home）没有返回目标，系统不会开始返回手势，所以这里补上前半段识别：
 *
 * 1. 起手贴近左右屏幕边缘 → Pending；
 * 2. 向内滑动达到起始距离 → Tracking，把当前位置当作手势起点交给共用 tracker；
 * 3. 后续上滑/下拉超过设定距离 → [move] 当帧直接返回动作，由调用方立即做前置校验并执行，
 *    与手势内「越过阈值即触发」的时机一致（不是等到松手才执行）。
 *
 * 全程不抢流、不注入取消：SystemUI 的原生侧滑预览需要继续收到事件，由系统照常维持与收起。
 * 命中后的后续移动与抬手只清理本次流，不会再次返回动作（不重复触发）。
 */
internal class PredictiveBackDesktopTracker {
    private enum class Phase { Idle, Pending, Tracking, Triggered }

    private var phase = Phase.Idle
    private var pendingLeftEdge = true
    private var pendingDownX = 0f
    private var pendingDownY = 0f
    private var firedTrigger: PredictiveBackDesktopTrigger? = null
    private val swipe = PredictiveBackSwipeTracker()

    /** 本次指针流是否已被桌面返回手势接管（等待内滑、跟踪中或已触发）。 */
    val isActive: Boolean
        get() = phase != Phase.Idle

    /** 内滑已达到起始距离、正在跟踪竖向位移（尚未触发动作）。 */
    val isTracking: Boolean
        get() = phase == Phase.Tracking

    /** 已命中动作：动作在命中当帧由调用方执行，其后不重复触发；抬手只清理。 */
    val isTriggered: Boolean
        get() = phase == Phase.Triggered

    /**
     * 本次流已命中的动作（用于诊断与去重）；未命中、已取消或已结束时为空。
     *
     * 动作已在 [move] 返回它的当帧交给调用方执行，抬手（[end]）时不要再次执行。
     */
    val trigger: PredictiveBackDesktopTrigger?
        get() = if (phase == Phase.Triggered) firedTrigger else null

    /** 当前手势发起的边缘：true 为左边缘。 */
    val leftEdge: Boolean
        get() = pendingLeftEdge

    /** 最近一次跟踪采样的竖向位移（负数=上滑，正数=下拉），供诊断与视觉反馈使用。 */
    var lastDelta: Float = 0f
        private set

    /** 起手落在边缘区：开始等待向内滑动；后续 move 才决定是否真的成为返回手势。 */
    fun begin(x: Float, y: Float, leftEdge: Boolean) {
        reset()
        phase = Phase.Pending
        pendingLeftEdge = leftEdge
        pendingDownX = x
        pendingDownY = y
    }

    /**
     * 处理一次移动：返回非空表示此刻命中动作，调用方应在当帧做前置校验并立即执行，
     * 同时继续放行事件（不抢流、不注入取消）；已触发后的后续移动返回 null，
     * 由 [isTriggered] / [trigger] 判断当前状态，不会重复触发。
     */
    fun move(
        x: Float,
        y: Float,
        now: Long,
        snapshot: ModuleSettingsSnapshot,
        density: Float,
    ): PredictiveBackDesktopTrigger? =
        when (phase) {
            Phase.Idle, Phase.Triggered -> null
            Phase.Pending -> {
                val inward = if (pendingLeftEdge) x - pendingDownX else pendingDownX - x
                if (inward >= activationDistancePx(density)) {
                    phase = Phase.Tracking
                    swipe.start(x, y, now, pendingLeftEdge, arm = true)
                }
                null
            }
            Phase.Tracking -> {
                val threshold =
                    snapshot.predictiveBackSwipeDistanceDpEffective * density
                val step =
                    swipe.move(
                        x = x,
                        y = y,
                        now = now,
                        mode = snapshot.predictiveBackMode,
                        thresholdPx = threshold,
                        density = density,
                    )
                lastDelta = step.delta
                val action = step.action
                if (action == null) {
                    null
                } else {
                    swipe.disarm()
                    phase = Phase.Triggered
                    val trigger = PredictiveBackDesktopTrigger(action, pendingLeftEdge, x, y)
                    firedTrigger = trigger
                    trigger
                }
            }
        }

    /**
     * 抬手/取消：返回 true 表示本次流已命中过动作。
     *
     * 动作已在命中当帧执行，这里只清理状态（不再执行一遍）；调用后 [trigger] 一并清空。
     */
    fun end(): Boolean {
        val consumed = phase == Phase.Triggered
        reset()
        return consumed
    }

    /** 多指按下 / 设置关闭 / 资格失效 / 前置校验拒绝：本次不再继续；已执行的动作不回滚。 */
    fun cancel() {
        reset()
    }

    fun reset() {
        phase = Phase.Idle
        swipe.reset()
        lastDelta = 0f
        pendingDownX = 0f
        pendingDownY = 0f
        firedTrigger = null
    }

    private fun activationDistancePx(density: Float): Float =
        max(MIN_ACTIVATE_DP * density, 1f)

    companion object {
        /** 边缘区宽度（dp）：起手落点在这个范围内才算候选。 */
        const val EDGE_ZONE_DP = 28f

        /** 边缘内滑的最小距离（dp）：达到后视为系统返回手势已经开始。 */
        const val MIN_ACTIVATE_DP = 16f
    }
}

/**
 * 返回手势·侧滑的竖向判定：应用内（SystemUI 钩子）与桌面（system_server 输入监视器）共用同一套
 * 距离、方向与角度规则，避免两处手感或动作映射不一致。
 *
 * 调用方负责在「返回手势已经成立」时调用 [start]（应用内是系统开始返回手势后；桌面是边缘内滑
 * 达到起始距离后），之后每帧把坐标交给 [move]。这里不持有 Android 对象，方便单测。
 */
internal data class PredictiveBackSwipeStep(
    /** 当前采样窗口内相对锚点的竖向位移（负数=上滑，正数=下拉）。 */
    val delta: Float,
    /** 命中动作时返回 ACTION_PREDICTIVE_BACK_ZOOM / ACTION_PREDICTIVE_BACK_MORE_PANEL。 */
    val action: String?,
    /** 本次现场取的触发阈值（像素），用于诊断日志。 */
    val thresholdPx: Float,
    /** 下拉到达阈值但被角度约束拒绝（仅诊断）。 */
    val angleRejected: Boolean = false,
    val totalDegrees: Int = 0,
    val recentDegrees: Int = 0,
)

internal class PredictiveBackSwipeTracker {
    var armed: Boolean = false
        private set

    /** 这次手势发起侧：true 左边缘。 */
    var leftEdge: Boolean = true
        private set

    /** 手势开始位置（应用内=系统开始返回时；桌面=边缘内滑成立时）。 */
    var downX: Float = 0f
        private set
    var downY: Float = 0f
        private set

    /** 最近一次 move 的坐标：触发后注入取消事件时复用。 */
    var lastX: Float = 0f
        private set
    var lastY: Float = 0f
        private set

    /**
     * 竖向行程与角度的量测锚点。
     *
     * 起手前的边缘内滑、以及斜划里横向占优的那几段，都是「横向位移」：它们不该算进
     * 竖向行程，更不该把角度带斜。遇到这样的采样段就把锚点挪到当前位置，只量真正的竖滑。
     */
    private var anchorX = 0f
    private var anchorY = 0f
    private var recentDx = 0f
    private var recentDy = 0f
    private var sampleX = 0f
    private var sampleY = 0f
    private var sampleAt = 0L

    fun start(x: Float, y: Float, now: Long, leftEdge: Boolean, arm: Boolean) {
        armed = arm
        this.leftEdge = leftEdge
        downX = x
        downY = y
        lastX = x
        lastY = y
        anchorX = x
        anchorY = y
        recentDx = 0f
        recentDy = 0f
        sampleX = x
        sampleY = y
        sampleAt = now
    }

    fun disarm() {
        armed = false
    }

    fun reset() {
        armed = false
        recentDx = 0f
        recentDy = 0f
    }

    /**
     * 跟踪手指：上滑或下拉超过阈值时给出动作，其余情况返回空动作。
     *
     * 只认纵向位移 dy；上滑额外乘 [UPWARD_FACTOR]，下拉直接用传入阈值。
     * 不看时间：停住不动不会触发，滑回原位也不会；阈值每次现场取。
     */
    fun move(
        x: Float,
        y: Float,
        now: Long,
        mode: PredictiveBackMode,
        thresholdPx: Float,
        density: Float,
    ): PredictiveBackSwipeStep {
        lastX = x
        lastY = y
        if (!armed) return PredictiveBackSwipeStep(0f, null, thresholdPx)
        // 每 [SAMPLE_MS] 记一段走向，并处理横向占优的段（见锚点注释）。
        if (now - sampleAt >= SAMPLE_MS) {
            val sx = x - sampleX
            val sy = y - sampleY
            if (abs(sx) >= MIN_SAMPLE_DP * density &&
                abs(sx) > HORIZONTAL_LEAD_FACTOR * abs(sy)
            ) {
                anchorX = x
                anchorY = y
            }
            if (abs(sy) >= MIN_SAMPLE_DP * density) {
                recentDx = sx
                recentDy = sy
            }
            sampleX = x
            sampleY = y
            sampleAt = now
        }
        val delta = y - anchorY
        val up = thresholdPx * UPWARD_FACTOR
        // 方向即动作：两个双向方案互换方向，两个单向方案只接一个方向、另一方向不动作。
        val action = resolveAction(mode, delta, thresholdPx, up)
            ?: return PredictiveBackSwipeStep(delta, null, thresholdPx)
        // 角度约束只加在下拉上：两条都要过——整段位移方向与最近一小段走向。
        if (delta >= thresholdPx) {
            val totalDx = x - anchorX
            val totalDy = y - anchorY
            val totalOk = PredictiveBackAngle.isVertical(totalDx, totalDy)
            // 必须有真实走向采样才放行，避免快速斜划在第一个越阈值的 MOVE 上直接过闸。
            val recentOk =
                recentDy != 0f && PredictiveBackAngle.isRecentVertical(recentDx, recentDy)
            if (!totalOk || !recentOk) {
                return PredictiveBackSwipeStep(
                    delta = delta,
                    action = null,
                    thresholdPx = thresholdPx,
                    angleRejected = true,
                    totalDegrees = PredictiveBackAngle.degreesFromVertical(totalDx, totalDy),
                    recentDegrees = PredictiveBackAngle.degreesFromVertical(recentDx, recentDy),
                )
            }
        }
        return PredictiveBackSwipeStep(delta, action, thresholdPx)
    }

    private fun resolveAction(
        mode: PredictiveBackMode,
        delta: Float,
        thresholdPx: Float,
        up: Float,
    ): String? =
        when (mode) {
            // 「跟随系统」不接管；真走到这里也不产生动作。
            PredictiveBackMode.Disabled -> null
            PredictiveBackMode.ZoomUpMoreDown ->
                when {
                    // 上滑（y 变小）：切窗口形态。
                    delta <= -up -> ModulePreferences.ACTION_PREDICTIVE_BACK_ZOOM
                    // 下拉（y 变大）：打开「更多」面板。
                    delta >= thresholdPx -> ModulePreferences.ACTION_PREDICTIVE_BACK_MORE_PANEL
                    else -> null
                }
            PredictiveBackMode.ZoomDownMoreUp ->
                when {
                    // 上滑：打开「更多」面板。
                    delta <= -up -> ModulePreferences.ACTION_PREDICTIVE_BACK_MORE_PANEL
                    // 下拉：切窗口形态。
                    delta >= thresholdPx -> ModulePreferences.ACTION_PREDICTIVE_BACK_ZOOM
                    else -> null
                }
            // 单向方案：另一方向不动作，回到系统原本的返回手势。
            PredictiveBackMode.OnlyUpZoom ->
                if (delta <= -up) ModulePreferences.ACTION_PREDICTIVE_BACK_ZOOM else null
            PredictiveBackMode.OnlyUpMore ->
                if (delta <= -up) ModulePreferences.ACTION_PREDICTIVE_BACK_MORE_PANEL else null
            PredictiveBackMode.OnlyDownZoom ->
                if (delta >= thresholdPx) ModulePreferences.ACTION_PREDICTIVE_BACK_ZOOM else null
            PredictiveBackMode.OnlyDownMore ->
                if (delta >= thresholdPx) ModulePreferences.ACTION_PREDICTIVE_BACK_MORE_PANEL else null
        }

    private companion object {
        /** 上滑方向的阈值系数：100 dp 实际按 40 dp 触发（补偿上滑前段丢失的行程）。 */
        const val UPWARD_FACTOR = 0.4f

        /** 走向采样间隔：只看最近这一小段的方向，避免斜起手、后段转正被「洗白」。 */
        const val SAMPLE_MS = 32L

        /** 采样段的最小纵向位移（dp）：太小的抖动不参与方向判定。 */
        const val MIN_SAMPLE_DP = 6f

        /**
         * 横向占优的判据：最近一段的 |dx| 超过 |dy| 的这个倍数，就认为这一段是横滑，
         * 把量测锚点挪过去、不计入竖向行程。
         */
        const val HORIZONTAL_LEAD_FACTOR = 0.8f
    }
}
