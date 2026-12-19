package io.github.hoerire.free.logic

import io.github.hoerire.free.gesture.CornerGestureConfig
import io.github.hoerire.free.gesture.CornerGestureEngine
import io.github.hoerire.free.gesture.GestureAction
import io.github.hoerire.free.gesture.GesturePhase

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
