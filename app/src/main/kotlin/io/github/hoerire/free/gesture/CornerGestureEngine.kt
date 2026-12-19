package io.github.hoerire.free.gesture

import kotlin.math.max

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

/** 单指角落手势的状态机。刻意不持有 MotionEvent，方便在不同进程入口复用并做单测。 */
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
