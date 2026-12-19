package io.github.hoerire.free.logic

import io.github.hoerire.free.gesture.CornerGestureEngine
import kotlin.math.sqrt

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
