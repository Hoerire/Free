package io.github.hoerire.free.logic.window

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sqrt

/** 面板拖动/回弹一帧的弹簧状态（position 为相对停靠位置的偏移像素，velocity 为像素/秒）。 */
internal data class FloatPanelDragSpringState(
    val position: Float,
    val velocity: Float,
)

/** 一次 DOWN 只允许一次收尾；交给子视图纵滚后仍保留终止权，但不再尝试接管。 */
internal class FloatPanelDragTracking {
    var pointerId = -1
        private set
    var childScrolling = false
        private set

    fun begin(id: Int) {
        pointerId = id
        childScrolling = false
    }

    fun yieldToChild() {
        childScrolling = true
    }

    /** UP/CANCEL 结束整个序列；POINTER_UP 只结束当前跟踪的手指。 */
    fun finish(liftedPointerId: Int? = null): Boolean {
        if (pointerId < 0 || (liftedPointerId != null && liftedPointerId != pointerId)) return false
        pointerId = -1
        childScrolling = false
        return true
    }
}

/**
 * 后台管理面板四向拖动回弹纯规则（对齐系统智能侧边栏面板的跟手拖动 + SpringAnimation 回弹观感）。
 *
 * 系统 SmartSideBar 的 PanelMainView 用 SpringAnimation（transX/transY 等属性）在拖动后回弹；
 * 本模块在 system_server 内用 Choreographer 逐帧驱动同一套弹簧物理，不依赖 Compose。
 * - 前 [FREE_DRAG_DP] 1:1 跟手；
 * - 继续拖动按 [DRAG_RESISTANCE] 阻尼，最大位移 [MAX_DRAG_DP]（轻微弹性反馈，不改变停靠/位置规则）；
 * - 松手后从当前偏移/速度按 [SPRING_STIFFNESS]/[SPRING_DAMPING_RATIO] 弹簧回 0（轻微过冲）；
 * - 所有非法输入（NaN/Inf/负密度）安全归零，不抛异常。
 */
internal object FloatPanelDragRules {
    /** 1:1 跟手的自由行程（dp）。 */
    const val FREE_DRAG_DP = 12f

    /** 阻尼后的最大拖动偏移（dp），保证只是轻微回弹反馈。 */
    const val MAX_DRAG_DP = 36f

    /** 超出自由行程后的阻尼系数（0..1）。 */
    const val DRAG_RESISTANCE = 0.35f

    /** 回弹弹簧刚度（与项目纵向越界回弹 Spring 参数同量级）。 */
    const val SPRING_STIFFNESS = 420f

    /** 回弹弹簧阻尼比：略低于临界阻尼，产生轻微过冲。 */
    const val SPRING_DAMPING_RATIO = 0.75f

    /** 弹簧收敛阈值：偏移（像素）与速度（像素/秒）。 */
    const val SPRING_SETTLE_DISTANCE_PX = 0.5f
    const val SPRING_SETTLE_VELOCITY_PX = 5f

    /** 单帧最大积分步长（秒），避免掉帧/后台恢复时弹簧发散。 */
    const val MAX_FRAME_SECONDS = 0.032f
    private const val SUBSTEP_SECONDS = 1f / 240f

    /**
     * 把手指累计位移换算为面板偏移：自由行程内 1:1 跟手，超出后按 [DRAG_RESISTANCE] 阻尼，
     * 二次按下保留的 [baseOffsetPx] 先叠加，再对总偏移限制 [MAX_DRAG_DP] 和屏幕边缘。
     */
    fun dragOffset(
        rawDeltaPx: Float,
        density: Float,
        minOffsetPx: Float,
        maxOffsetPx: Float,
        baseOffsetPx: Float = 0f,
    ): Float {
        if (!rawDeltaPx.isFinite() || !baseOffsetPx.isFinite()) return 0f
        val d = if (density.isFinite() && density > 0f) density else 1f
        val freePx = dpToPx(FREE_DRAG_DP, d)
        val maxPx = dpToPx(MAX_DRAG_DP, d)
        val sign = if (rawDeltaPx < 0f) -1f else 1f
        val magnitude = abs(rawDeltaPx)
        val resisted =
            if (magnitude <= freePx) {
                magnitude
            } else {
                freePx + (magnitude - freePx) * DRAG_RESISTANCE
            }
        val low = if (minOffsetPx.isFinite()) minOffsetPx else -maxPx
        val high = if (maxOffsetPx.isFinite()) maxOffsetPx else maxPx
        return (baseOffsetPx + sign * resisted)
            .coerceIn(minOf(low, high), maxOf(low, high))
            .coerceIn(-maxPx, maxPx)
    }

    /** 跟手、松手速度与回弹共用同一轴的绝对行程；边界只清除朝外的速度。 */
    class Axis(startPx: Int, sizePx: Int, screenPx: Int, private val density: Float) {
        private val cap = dpToPx(MAX_DRAG_DP, density)
        private val min = -startPx.coerceAtLeast(0).toFloat().coerceAtMost(cap)
        private val max = (screenPx - startPx - sizePx).coerceAtLeast(0).toFloat().coerceAtMost(cap)

        private fun bounded(position: Float, velocity: Float): FloatPanelDragSpringState {
            if (!position.isFinite() || !velocity.isFinite()) return FloatPanelDragSpringState(0f, 0f)
            val outward = (position <= min && velocity < 0f) || (position >= max && velocity > 0f)
            return FloatPanelDragSpringState(position.coerceIn(min, max), if (outward) 0f else velocity)
        }

        fun move(base: Float, delta: Float, position: Float, velocity: Float, dtMs: Long): FloatPanelDragSpringState {
            val target = dragOffset(delta, density, min, max, base)
            val instant = (target - position) / (dtMs.coerceAtLeast(1L) / 1000f)
            return bounded(target, (velocity * 0.6f + instant * 0.4f).coerceIn(-4000f, 4000f))
        }

        fun spring(position: Float, velocity: Float, dtSeconds: Float): FloatPanelDragSpringState {
            val next = stepSpring(position, velocity, dtSeconds)
            return bounded(next.position, next.velocity)
        }
    }

    /**
     * 推进一帧弹簧物理（半隐式欧拉 + 固定子步长）：加速度 = -k*x - 2*zeta*sqrt(k)*v。
     * 非法输入返回静止零态；非正/非法 dt 原样返回当前状态。
     */
    fun stepSpring(position: Float, velocity: Float, dtSeconds: Float): FloatPanelDragSpringState {
        if (!position.isFinite() || !velocity.isFinite()) return FloatPanelDragSpringState(0f, 0f)
        if (!dtSeconds.isFinite() || dtSeconds <= 0f) {
            return FloatPanelDragSpringState(position, velocity)
        }
        val dt = dtSeconds.coerceAtMost(MAX_FRAME_SECONDS)
        val steps = ceil(dt / SUBSTEP_SECONDS).toInt().coerceAtLeast(1)
        val h = dt / steps
        val omega = sqrt(SPRING_STIFFNESS)
        val damping = 2f * SPRING_DAMPING_RATIO * omega
        var x = position
        var v = velocity
        repeat(steps) {
            val acceleration = -SPRING_STIFFNESS * x - damping * v
            v += acceleration * h
            x += v * h
        }
        if (!x.isFinite() || !v.isFinite()) return FloatPanelDragSpringState(0f, 0f)
        return FloatPanelDragSpringState(x, v)
    }

    /** 弹簧是否已收敛到可结束动画（偏移与速度均在阈值内；非法值按已收敛处理）。 */
    fun isSettled(position: Float, velocity: Float): Boolean =
        !position.isFinite() || !velocity.isFinite() ||
            (abs(position) <= SPRING_SETTLE_DISTANCE_PX && abs(velocity) <= SPRING_SETTLE_VELOCITY_PX)

    private fun dpToPx(value: Float, density: Float): Float =
        (value * density + 0.5f).toInt().coerceAtLeast(0).toFloat()
}
