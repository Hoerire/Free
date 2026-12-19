package io.github.hoerire.free.logic

/**
 * 气泡在当前状态下允许执行的动作：是否启动停留计时，是否播放常驻动效。
 *
 * 判定只依赖传入的状态事实，不读取视图与窗口；调用方按判定结果启动或停止动效，
 * 收起途中或内容卡展示期间的动效才不会改写视图的透明度与缩放。
 */
internal object BubbleSurfacePermits {
    /** 停留计时是否有效：未被内容卡挂起，且停留时长大于零。 */
    fun hasPendingTimeout(timeoutSuspended: Boolean, timeoutSeconds: Int): Boolean =
        !timeoutSuspended && timeoutSeconds > 0

    /** 气泡是否处于可计时的浮动状态：已挂出、未在收起且未贴边。贴边气泡不计时。 */
    fun isFloatingActive(attached: Boolean, dismissing: Boolean, docked: Boolean): Boolean =
        attached && !dismissing && !docked

    /** 是否启动停留计时：处于可计时的浮动状态，且停留计时有效。 */
    fun mayArmTimeout(
        attached: Boolean,
        dismissing: Boolean,
        docked: Boolean,
        timeoutSuspended: Boolean,
        timeoutSeconds: Int,
    ): Boolean =
        isFloatingActive(attached, dismissing, docked) &&
            hasPendingTimeout(timeoutSuspended, timeoutSeconds)

    /** 视图是否允许播放动效：已挂出、未在收起、未被内容卡要求静止。 */
    fun isMotionAllowed(attached: Boolean, dismissing: Boolean, landingSuppressed: Boolean): Boolean =
        attached && !dismissing && !landingSuppressed

    /** 原地呼吸能否播放：「循环动效」开启，且处于未贴边、未变暗、未拖动、未色散的浮动状态。 */
    fun mayBreathe(
        continuousMotion: Boolean,
        attached: Boolean,
        dismissing: Boolean,
        landingSuppressed: Boolean,
        docked: Boolean,
        dimmed: Boolean,
        dragging: Boolean,
        bursting: Boolean,
    ): Boolean =
        continuousMotion &&
            isMotionAllowed(attached, dismissing, landingSuppressed) &&
            !docked && !dimmed && !dragging && !bursting

    /** 落地回弹结束后是否接着安排下一轮：条件与原地呼吸相同，但不看拖动与色散。 */
    fun mayRepeatLanding(
        continuousMotion: Boolean,
        attached: Boolean,
        dismissing: Boolean,
        landingSuppressed: Boolean,
        docked: Boolean,
        dimmed: Boolean,
    ): Boolean =
        continuousMotion &&
            isMotionAllowed(attached, dismissing, landingSuppressed) &&
            !docked && !dimmed
}
