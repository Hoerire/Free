package io.github.hoerire.free.gesture

import kotlin.math.max
import io.github.hoerire.free.config.ModulePreferences
import kotlin.math.hypot
import io.github.hoerire.free.config.OutsideTapCloseMode
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

internal enum class CornerSide { Left, Right }

internal enum class GesturePhase { Idle, Armed, Revealing, Selecting, Committing, Cancelling }

internal sealed interface GestureAction {
    data object Ignore : GestureAction
    data object PassThrough : GestureAction
    data object Cancel : GestureAction

    data class Commit(val selectedIndex: Int?) : GestureAction
    data class Update(val side: CornerSide, val x: Float, val y: Float) : GestureAction
    data class Activate(
        val side: CornerSide, val originX: Float, val originY: Float, val x: Float, val y: Float,
    ) : GestureAction
}

internal data class CornerGestureConfig(
    val displayWidth: Float, val displayHeight: Float, val triggerRadius: Float,
    val inwardThreshold: Float, val upwardThreshold: Float, val reverseTolerance: Float,
    val leftEnabled: Boolean, val rightEnabled: Boolean,
)

internal object AdaptiveCornerGestureConfig {
    // 阈值取「系统 touchSlop 的倍数」与「固定 dp」两者较大值：高灵敏度设备 touchSlop 很小，
    // 只看倍数会在轻触时误判；只看 dp 又会让粗糙的屏幕过早触发。
    private const val INWARD_SLOP_FACTOR = 1.75f
    private const val UPWARD_SLOP_FACTOR = 0.50f
    private const val INWARD_FLOOR_DP = 14f
    private const val UPWARD_FLOOR_DP = 4f
    private const val REVERSE_FLOOR_DP = 8f

    fun create(
        displayWidth: Float,
        displayHeight: Float,
        touchSlop: Float,
        density: Float,
        triggerRangeDp: Int,
        leftEnabled: Boolean,
        rightEnabled: Boolean,
    ): CornerGestureConfig {
        val unit = density.takeIf { it.isFinite() && it > 0f } ?: 1f
        val inward = max(touchSlop * INWARD_SLOP_FACTOR, unit * INWARD_FLOOR_DP)
        val upward = max(touchSlop * UPWARD_SLOP_FACTOR, unit * UPWARD_FLOOR_DP)
        val tolerance = max(touchSlop, unit * REVERSE_FLOOR_DP)
        return CornerGestureConfig(
            displayWidth = displayWidth,
            displayHeight = displayHeight,
            triggerRadius = CornerTriggerRegion.radiusPx(triggerRangeDp, unit),
            inwardThreshold = inward,
            upwardThreshold = upward,
            reverseTolerance = tolerance,
            leftEnabled = leftEnabled,
            rightEnabled = rightEnabled,
        )
    }
}

/** 单指底角手势的状态机。刻意不持有 MotionEvent，方便在不同进程入口复用并做单测。 */
internal class CornerGestureEngine {
    var phase = GesturePhase.Idle
        private set

    var selectedIndex: Int? = null
        private set

    private var grabbed: Grabbed? = null

    /** 角区内按下：只记住起点与角侧，还不算接管输入。 */
    fun down(pointerId: Int, x: Float, y: Float, config: CornerGestureConfig): GestureAction {
        reset()
        val hit =
            CornerTriggerRegion.detectSide(
                x = x,
                y = y,
                displayWidth = config.displayWidth,
                displayHeight = config.displayHeight,
                radius = config.triggerRadius,
                leftEnabled = config.leftEnabled,
                rightEnabled = config.rightEnabled,
            ) ?: return GestureAction.PassThrough
        grabbed = Grabbed(pointerId, hit, x, y)
        phase = GesturePhase.Armed
        return GestureAction.PassThrough
    }

    fun move(
        pointerId: Int,
        pointerCount: Int,
        x: Float,
        y: Float,
        config: CornerGestureConfig,
    ): GestureAction {
        val tracked = grabbed ?: return GestureAction.PassThrough
        // 只跟随发起手势的那根手指：滑到图标附近时拇指侧面、手掌常常会多报一根手指。
        // 非跟踪手指的事件一律忽略，不能取消主手势——否则表现为「划着划着菜单自己没了」。
        if (pointerId != tracked.pointer) return GestureAction.Ignore

        val inward = if (tracked.side == CornerSide.Left) x - tracked.x else tracked.x - x
        val upward = tracked.y - y
        if (!isClaimed) {
            // 滑动期间不因反向移动取消：只有抬手或系统取消触摸才结束手势，
            // 否则滑到图标附近时手指轻微回退，就会出现"划着划着菜单自己没了"。
            val slack = config.reverseTolerance * BACKTRACK_FACTOR
            if (inward < -slack || upward < -slack) return cancel()
            if (!looksLikeCornerPull(inward, upward, config)) return GestureAction.PassThrough
            phase = GesturePhase.Revealing
            return GestureAction.Activate(tracked.side, tracked.x, tracked.y, x, y)
        }

        phase = GesturePhase.Selecting
        return GestureAction.Update(tracked.side, x, y)
    }

    fun up(pointerId: Int): GestureAction {
        // 非跟踪手指抬起（多指误触的那根）不结束主手势。
        if (pointerId != trackedPointer) return GestureAction.Ignore
        if (!isClaimed) {
            reset()
            return GestureAction.PassThrough
        }
        val picked = selectedIndex
        endTracking(GesturePhase.Committing)
        return GestureAction.Commit(picked)
    }

    fun cancel(): GestureAction {
        val hadClaim = isClaimed
        endTracking(if (hadClaim) GesturePhase.Cancelling else GesturePhase.Idle)
        return if (hadClaim) GestureAction.Cancel else GestureAction.PassThrough
    }

    fun setSelection(index: Int?) {
        if (isClaimed) selectedIndex = index
    }

    val isClaimed: Boolean
        get() = phase == GesturePhase.Revealing ||
            phase == GesturePhase.Selecting

    /** 这个指针是不是当前跟踪的那根手指。 */
    fun isTracking(pointerId: Int): Boolean = isClaimed && pointerId == trackedPointer

    private val trackedPointer: Int
        get() = grabbed?.pointer ?: NO_POINTER

    /**
     * 只有"斜向"滑出才算角区手势。
     *
     * 纯垂直上滑是系统的「回桌面 / 最近任务」，几乎水平的内向拖动则多半是视频进度条
     * 或横向列表压在触发范围里：两种情况都不能接管，否则会抢走系统手势或拖不动进度条。
     */
    private fun looksLikeCornerPull(
        inward: Float,
        upward: Float,
        config: CornerGestureConfig,
    ): Boolean {
        if (inward < config.inwardThreshold) return false
        if (upward < config.upwardThreshold) return false
        if (upward > inward * VERTICAL_UPWARD_RATIO) return false
        if (upward < inward * MIN_UPWARD_RATIO) return false
        return true
    }

    private fun reset() = endTracking(GesturePhase.Idle)

    private fun endTracking(nextPhase: GesturePhase) {
        phase = nextPhase
        selectedIndex = null
        grabbed = null
    }

    /** 一次角区手势的起点：发起手指、角侧与按下坐标。 */
    private class Grabbed(val pointer: Int, val side: CornerSide, val x: Float, val y: Float)

    internal companion object {
        /** 手势判定期间允许的反向余量倍数。 */
        private const val BACKTRACK_FACTOR = 3f

        /** 没有跟踪手指时的占位 id。 */
        private const val NO_POINTER = -1

        /**
         * upward / inward 超过这个比值就按「垂直上滑」处理，不接管。
         *
         * 角区手势是斜着滑出来的（两者量级相近），系统上滑回桌面几乎是纯垂直。
         * 3 倍留足余量：手指抖一点、稍微斜一点的正常呼出都不会被误判成上滑。
         */
        const val VERTICAL_UPWARD_RATIO = 3f

        /**
         * 角区手势必须是「斜向」的：upward 至少达到 inward 的这个比例（约 14°）。
         *
         * 挡的是"几乎水平"的内向拖动 —— 视频进度条、横向列表就在触发范围内，
         * 拖动时 upward≈0，若当成斜推去抢流，表现为进度条拖不动。
         *
         * 抢流判定（`logic/FreeformPilferGate`，经 `FreeformPilferTracker` 调用；
         * `CornerInputPilferMonitor`）用的是**同一个常量**：两处必须一致，
         * 否则会出现「菜单激活了但流没被抢」的穿透。
         */
        const val MIN_UPWARD_RATIO = 0.25f
    }
}

/** 左右下角共享的四分之一圆起点区域。 */
internal object CornerTriggerRegion {
    fun radiusPx(rangeDp: Int, density: Float): Float {
        val safeDensity = density.takeIf { it.isFinite() && it > 0f } ?: 1f
        return ModulePreferences.coerceCornerTriggerRangeDp(rangeDp) * safeDensity
    }

    fun detectSide(
        x: Float,
        y: Float,
        displayWidth: Float,
        displayHeight: Float,
        radius: Float,
        leftEnabled: Boolean,
        rightEnabled: Boolean,
    ): CornerSide? {
        val fromBottom = displayHeight - y
        if (fromBottom < 0f || fromBottom > radius) return null
        if (leftEnabled && x >= 0f && hypot(x, fromBottom) <= radius) {
            return CornerSide.Left
        }
        val fromRight = displayWidth - x
        if (rightEnabled && fromRight >= 0f && hypot(fromRight, fromBottom) <= radius) {
            return CornerSide.Right
        }
        return null
    }
}

/**
 * 普通小窗上滑 → 原生「变迷你」。
 *
 * 原厂对上滑（mode 0）的动作是关闭小窗；全屏是下拉（mode 1），迷你窗只由
 * 角部快速滑动（mode 4）触发。这里把上滑改成 4，等于用「变迷你」替换「关闭」。
 *
 * 不要求手势来自底部横条：只要是对普通小窗（state 1）的上滑，一律改成变迷你；
 * 其余模式（含下拉全屏的 1）与形态原样放行。
 */
internal object HandleSwipeUpModeRemapper {
    private const val NATIVE_SWIPE_UP_MODE = 0
    private const val NATIVE_SWITCH_TO_MINI_MODE = 4
    private const val ORDINARY_FLEXIBLE_STATE = 1

    fun remap(
        enabled: Boolean,
        originalMode: Int,
        flexibleState: Int,
    ): Int {
        if (!enabled) return originalMode
        val isRemappable =
            originalMode == NATIVE_SWIPE_UP_MODE &&
                flexibleState == ORDINARY_FLEXIBLE_STATE
        return if (isRemappable) NATIVE_SWITCH_TO_MINI_MODE else originalMode
    }
}

/** 屏幕坐标的整数矩形；纯逻辑类型，不依赖 Android，便于单测。 */
internal data class ScreenRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val isEmpty: Boolean
        get() = left >= right || top >= bottom

    fun contains(x: Int, y: Int): Boolean =
        !isEmpty && x >= left && x < right && y >= top && y < bottom

    fun union(other: ScreenRect): ScreenRect =
        when {
            isEmpty -> other
            other.isEmpty -> this
            else -> ScreenRect(
                minOf(left, other.left),
                minOf(top, other.top),
                maxOf(right, other.right),
                maxOf(bottom, other.bottom),
            )
        }

    fun sameGeometry(other: ScreenRect): Boolean =
        left == other.left && top == other.top && right == other.right && bottom == other.bottom
}

/**
 * 输入法过渡期的防误判闸门。
 *
 * 输入法弹出、收起、切换输入法或高度变化时，输入法窗口的可见性、触摸区和任务避让
 * 边界并不同步更新：某个瞬间窗口可能暂时不可见，或触摸区还是空/旧尺寸。窗外点击
 * 关闭如果只看这一瞬间的输入法状态，就会把键盘上的点按当成窗外点击，偶发地关掉小窗。
 *
 * 这里按事件流记住最近一次已知的输入法区域，并在输入法出现、几何变化或拿不到区域时
 * 保守拒绝关闭；输入法彻底退出（窗口不可见且小窗不再避让）时保守窗口立即结束。
 * 键盘区域不再从标题层触摸区挖除，输入法收起后窗外点击即可关闭窗口。
 *
 * 纯状态机，不依赖 Android，便于单测。
 */
internal class ImeTransitionGuard(
    private val transitionHoldMs: Long = DEFAULT_TRANSITION_HOLD_MS,
    private val regionMemoryMs: Long = DEFAULT_REGION_MEMORY_MS,
) {
    private var visible = false
    private var taskImeActive = false
    private var region: ScreenRect? = null
    private var regionAt = Long.MIN_VALUE
    private var holdUntil = Long.MIN_VALUE

    /**
     * 更新一次输入法状态。
     *
     * @param visible 输入法窗口或输入法 Insets 源当前报告可见。
     * @param region 当前已知的输入法触摸区/边界；为空表示这一帧拿不到。
     * @param taskImeActive 小窗任务仍处于输入法避让状态（窗口信息缺失时的补充信号）。
     */
    @Synchronized
    fun observe(
        now: Long,
        visible: Boolean,
        region: ScreenRect?,
        taskImeActive: Boolean = false,
    ) {
        val current = region?.takeUnless { it.isEmpty }
        val activeNow = visible || taskImeActive
        val activeBefore = this.visible || this.taskImeActive
        // 输入法彻底退出（窗口不可见且小窗不再避让）时保守窗口立即结束：
        // 键盘区域不再从标题层触摸区挖除，输入法收起后的首次窗外点击即可关闭窗口。
        if (visible != this.visible || activeNow != activeBefore) {
            if (activeNow) {
                holdUntil = maxOf(holdUntil, now + transitionHoldMs)
            } else {
                // 保守窗口在本次观察立即到期：键盘区域不再挖除，窗外点击不再被闸门拦截。
                holdUntil = now - 1
            }
        }
        if (activeNow) {
            if (current != null) {
                val previous = this.region
                if (previous != null && !previous.sameGeometry(current)) {
                    // 输入法高度/位置变化（弹出动画、表情面板、切换输入法）：过渡期内不开火。
                    holdUntil = maxOf(holdUntil, now + transitionHoldMs)
                }
                this.region = current
                regionAt = now
            } else {
                // 输入法显示中却拿不到触摸区：只要还拿不到，就持续保持保守。
                holdUntil = maxOf(holdUntil, now + transitionHoldMs)
            }
        } else {
            // 输入法已收起（窗口不可见且小窗不再避让）：清除旧键盘区域记录。
            // 触摸区始终不挖除键盘区域，这里仅影响落点判定；收起后的过渡期由 holdUntil 保守拦截。
            this.region = null
        }
        this.visible = visible
        this.taskImeActive = taskImeActive
    }

    /** 当前这一下是否应保守地不当作窗外点击。 */
    @Synchronized
    fun blocks(x: Int, y: Int, now: Long): Boolean {
        if (now <= holdUntil) return true
        val remembered = rememberedRegion(now) ?: return false
        return remembered.contains(x, y)
    }

    /** 输入法仍介入时最近一次已知的输入法区域；用于判断落点是否在输入法上。收起后为 null。 */
    @Synchronized
    fun rememberedRegion(now: Long): ScreenRect? {
        val current = region ?: return null
        return if (now - regionAt <= regionMemoryMs) current else null
    }

    companion object {
        /** 输入法出现/消失/几何变化后的保守拒绝窗口。 */
        const val DEFAULT_TRANSITION_HOLD_MS = 500L

        /** 输入法短暂不可见或触摸区为空时，最近区域仍视为输入法区域的时间。 */
        const val DEFAULT_REGION_MEMORY_MS = 1000L
    }
}

/**
 * 窗外短点击分类器：不引用 Android / Hook 类型，纯状态机，便于单测。
 *
 * 事件流只回答两个问题——这一下算不算「按下后没动、时间够短」的点击；
 * 当前模式要求几下点击才关窗。多指、移出 touchSlop、长按、上滑一律判否，
 * 且判否时必须清掉上一次点击的配对记录，否则会白送一次双击。
 */
internal class OutsideTapGestureEngine {
    private var mode = OutsideTapCloseMode.Disabled

    /** 已按下、尚未抬手的那一下。 */
    private var down: Tap? = null

    /** 双击模式下等待配对的上一拍；只由 DoubleTap 分支写入。 */
    private var last: Tap? = null

    val isTracking: Boolean
        get() = down != null

    fun updateMode(nextMode: OutsideTapCloseMode) {
        if (mode == nextMode) return
        mode = nextMode
        clear()
    }

    fun begin(
        task: Any,
        pointerId: Int,
        x: Float,
        y: Float,
        eventTime: Long,
        captured: Boolean,
    ) {
        down = null
        // 交互关闭或事件被别处吞掉时，这一下不属于窗外点击序列，配对也不能跨过去。
        if (mode == OutsideTapCloseMode.Disabled || !captured) {
            last = null
            return
        }
        // 换了窗口：上一拍的点击不能再算作同一个双击对。
        if (last?.task !== task) last = null
        down = Tap(task, pointerId, x, y, eventTime)
    }

    fun move(
        task: Any,
        pointerId: Int,
        pointers: Int,
        x: Float,
        y: Float,
        slop: Float,
    ) {
        val current = down ?: return
        val sameSequence = current.task === task && current.pointerId == pointerId && pointers == 1
        if (!sameSequence || isBeyondSlop(x - current.x, y - current.y, slop)) {
            interrupt()
        }
    }

    fun finish(
        task: Any,
        pointerId: Int,
        x: Float,
        y: Float,
        eventTime: Long,
        longPressMs: Long,
        slop: Float,
        doubleTapTimeout: Long,
        doubleTapSlop: Float,
    ): Boolean {
        val current = down
        down = null
        if (current == null) {
            last = null
            return false
        }
        val elapsed = eventTime - current.eventTime
        if (current.task !== task || current.pointerId != pointerId || elapsed < 0 || elapsed > longPressMs) {
            last = null
            return false
        }
        // 向上位移超阈值即按上滑处理：底部手柄上滑变迷你窗是速度触发、位移极小，
        // 单靠 touchSlop 拦不住，否则这一下会被当成"点窗外"把窗口关掉。
        if (isBeyondSlop(x - current.x, y - current.y, slop) ||
            current.y - y > slop * UPWARD_GUARD_RATIO
        ) {
            last = null
            return false
        }
        return when (mode) {
            OutsideTapCloseMode.DoubleTap ->
                confirmDoubleTap(current.task, pointerId, x, y, eventTime, doubleTapTimeout, doubleTapSlop)
            // 单击关闭与贴边浮标都只认窗外单击：按下后抬手无位移即确认动作。
            OutsideTapCloseMode.SingleTap, OutsideTapCloseMode.Dock -> {
                last = null
                true
            }
            // 底部关闭只认小窗自己的横条，窗外点击一律不关。
            OutsideTapCloseMode.BottomTap -> {
                last = null
                false
            }
            OutsideTapCloseMode.Disabled -> false
        }
    }

    fun interrupt() {
        clear()
    }

    fun reset() {
        clear()
    }

    private fun clear() {
        down = null
        last = null
    }

    private fun confirmDoubleTap(
        task: Any,
        pointerId: Int,
        x: Float,
        y: Float,
        eventTime: Long,
        doubleTapTimeout: Long,
        doubleTapSlop: Float,
    ): Boolean {
        val previous = last
        if (previous != null && pairsWith(previous, task, x, y, eventTime, doubleTapTimeout, doubleTapSlop)) {
            last = null
            return true
        }
        last = Tap(task, pointerId, x, y, eventTime)
        return false
    }

    /** 第二拍必须同窗、不早于第一拍、在超时与容差之内。 */
    private fun pairsWith(
        previous: Tap,
        task: Any,
        x: Float,
        y: Float,
        eventTime: Long,
        doubleTapTimeout: Long,
        doubleTapSlop: Float,
    ): Boolean {
        if (previous.task !== task || eventTime < previous.eventTime) return false
        if (eventTime - previous.eventTime > doubleTapTimeout) return false
        val dx = previous.x - x
        val dy = previous.y - y
        return dx * dx + dy * dy <= doubleTapSlop * doubleTapSlop
    }

    private fun isBeyondSlop(dx: Float, dy: Float, touchSlop: Float): Boolean =
        dx * dx + dy * dy > touchSlop * touchSlop

    /** 一次按下记录；[last] 复用同一结构，配对只看坐标与时间。 */
    private class Tap(
        val task: Any,
        val pointerId: Int,
        val x: Float,
        val y: Float,
        val eventTime: Long,
    )

    private companion object {
        /** 上滑保护系数：向上超过 touchSlop 的这个比例即判为上滑。 */
        const val UPWARD_GUARD_RATIO = 0.5f
    }
}

/** 输入回调只转发仍可能属于底角手势的流；主线程判断后可忽略其余事件。 */
internal class PointerStreamGate {
    private val currentStream = AtomicLong()
    @Volatile private var ignored = 0L

    fun begin(): Long = currentStream.incrementAndGet()

    fun current(): Long = currentStream.get()

    fun shouldForward(stream: Long): Boolean = stream != ignored

    fun ignore(stream: Long) {
        if (currentStream.get() == stream) ignored = stream
    }

    fun reset() {
        ignored = currentStream.incrementAndGet()
    }
}

internal data class GesturePoint(
    val x: Float,
    val y: Float,
)

internal data class RadialLayout(
    val side: CornerSide, val origin: GesturePoint,
    val radius: Float, val itemCenters: List<GesturePoint>,
)

internal object RadialGeometry {
    /** 菜单张开的总角度。图标半径的间距也按它反推（见 `RadialIconGeometry`）。 */
    internal const val SPAN_DEGREES = 84f

    /** 圆弧两端各让出的角度（布局用）。 */
    internal const val SAFE_DEGREES = 3f

    fun layout(
        side: CornerSide,
        width: Float,
        height: Float,
        radius: Float,
        itemCount: Int,
        offsetX: Float = 0f,
        offsetY: Float = 0f,
    ): RadialLayout {
        val pivot =
            GesturePoint(
                x = offsetX + if (side == CornerSide.Left) 0f else width,
                y = offsetY + height,
            )
        if (itemCount <= 0) return RadialLayout(side, pivot, radius, emptyList())
        val sector = SPAN_DEGREES / itemCount
        val centers =
            (0 until itemCount).map { index ->
                // 离角落最近的 0 号槽留给“更多”；应用则按列表顺序由外向内排，
                // 因此列表第一个应用使用最外侧的槽位，避免设置页与菜单视觉顺序相反。
                val slot = itemCount - 1 - index
                val degrees = slotDegrees(side, slot + 0.5f, sector)
                val radians = degrees * PI.toFloat() / 180f
                GesturePoint(
                    x = pivot.x + cos(radians) * radius,
                    y = pivot.y + sin(radians) * radius,
                )
            }
        return RadialLayout(side, pivot, radius, centers)
    }

    /**
     * 命中判定。
     *
     * [progress] 是展开进度（0..1）：图标按它从角落铺开，命中圈必须跟着同比例缩，
     * 否则展开途中图标还挤在底角、命中圈却已经是满半径，快速轻扫会在"一坨"上误选。
     * 传 1 表示已经展开完毕（保持挂起后的点选就走这条）。
     */
    fun selection(
        layout: RadialLayout,
        x: Float,
        y: Float,
        previous: Int?,
        enterRadius: Float, keepRadius: Float,
        progress: Float = 1f,
    ): Int? {
        val ring = layout.radius
        if (ring <= 0f) return null
        // 整条几何（半径、进入半径、保持半径）按同一比例缩放：手指相对圆心的位置不变，
        // 命中圈始终贴在画出来的图标上。
        val grow = progress.coerceIn(0f, 1f)
        if (grow <= 0f) return null
        val centers = drawnCenters(layout, grow)
        if (keepsPrevious(centers, previous, keepRadius, grow, x, y)) return previous
        // 命中范围以「屏幕直角（菜单原点）」为基准：离原点的距离落在圆弧半径 ±enter 的环带内
        // 就算命中，再按角度取最近的那一格。不能按图标圆心判距离，那样手指必须先精确滑到
        // 某个图标附近才响应，圈看起来很大、实际却要越过圈才选中。
        val offRing = hypot(x - layout.origin.x, y - layout.origin.y) - ring * grow
        if (abs(offRing) > enterRadius * grow) return null
        return nearestCell(centers, x, y)
    }

    private fun slotDegrees(side: CornerSide, position: Float, sector: Float): Float =
        if (side == CornerSide.Left) {
            -SAFE_DEGREES - position * sector
        } else {
            -180f + SAFE_DEGREES + position * sector
        }

    /** 展开途中图标还在往角落收：坐标按同一比例从原点缩放出来。 */
    private fun drawnCenters(layout: RadialLayout, grow: Float): List<GesturePoint> {
        if (grow >= 1f) return layout.itemCenters
        val pivot = layout.origin
        return layout.itemCenters.map { cell ->
            GesturePoint(
                x = pivot.x + (cell.x - pivot.x) * grow,
                y = pivot.y + (cell.y - pivot.y) * grow,
            )
        }
    }

    /** 保持圈内不换格：keepRadius <= 0 表示没有保持圈，立刻按最近距离判定。 */
    private fun keepsPrevious(
        centers: List<GesturePoint>,
        previous: Int?,
        keepRadius: Float,
        grow: Float,
        x: Float,
        y: Float,
    ): Boolean {
        if (previous == null || keepRadius <= 0f) return false
        if (previous !in centers.indices) return false
        val cell = centers[previous]
        return hypot(x - cell.x, y - cell.y) <= keepRadius * grow
    }

    private fun nearestCell(centers: List<GesturePoint>, x: Float, y: Float): Int? =
        centers.indices.minByOrNull { index ->
            val cell = centers[index]
            hypot(x - cell.x, y - cell.y)
        }
}
