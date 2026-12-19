package io.github.hoerire.free.logic

/**
 * 气泡窗口的停留参数。
 *
 * @property seconds 停留秒数；[BubbleTimeoutRules.NO_TIMEOUT_SECONDS] 表示不计时。
 * @property dim 到点后是否变暗留置。
 * @property dismiss 到点后是否直接收起（否则贴边收起）。
 * @property notice 只通知：窗口不接收触摸，到点直接消失。
 */
internal data class BubbleTimeoutPlan(
    val seconds: Int,
    val dim: Boolean,
    val dismiss: Boolean = false,
    val notice: Boolean = false,
)

/**
 * 气泡的停留与到点收起判定。
 *
 * 气泡通知与即时建议使用「气泡停留」里的设置；通话类通知与常驻建议的生命周期由自身决定，不参与停留计时。
 */
internal object BubbleTimeoutRules {
    /** 不计时：气泡不会到点。 */
    const val NO_TIMEOUT_SECONDS = 0

    /**
     * 「只通知」是否作用于该条目。
     *
     * 「只通知」只作用于真正的气泡通知。即时建议的作用在于点击即执行（常亮、复制、打开手电筒），
     * 窗口设为不接收触摸等于使其失效；通话气泡必须可点、可接。两者都不受「只通知」影响。
     */
    fun noticeOnly(noticeOnlySetting: Boolean, isSuggestion: Boolean, isCall: Boolean): Boolean =
        noticeOnlySetting && !isSuggestion && !isCall

    /**
     * 条目的停留参数。
     *
     * - 通话类通知与常驻建议（-1，仅手电筒）不计时：通话在接听、挂断或移除时收走；常驻建议只在关灯
     *   （torchCallback 触发 dismissSuggestion）或用户划掉时收回，到点收起会让关灯入口在手电仍亮时消失。
     * - 锁屏或息屏时不计时：气泡留在原位，屏幕点亮后重新按设置计时。
     * - 「只通知」下即使「到点自动收起」关闭也照常计时并到点消失：该气泡既不接收触摸也无法拖动，
     *   没有到点处理将永久残留。
     * - 其余情况按「气泡停留」的设置计时，到点后贴边收起或变暗留置。
     *
     * @param deviceLocked 设备是否锁屏；来电与常驻建议提前返回，轮到锁屏判定时才读取。
     */
    fun timeoutFor(
        isCall: Boolean,
        keepsUntilDismissed: Boolean,
        noticeOnly: Boolean,
        deviceLocked: () -> Boolean,
        screenInteractive: Boolean,
        autoDismiss: Boolean,
        timeoutSeconds: Int,
        dimOnTimeout: Boolean,
        dismissOnTimeout: Boolean,
    ): BubbleTimeoutPlan {
        if (isCall) return BubbleTimeoutPlan(NO_TIMEOUT_SECONDS, false)
        if (keepsUntilDismissed) return BubbleTimeoutPlan(NO_TIMEOUT_SECONDS, false)
        if (deviceLocked() || !screenInteractive) {
            return BubbleTimeoutPlan(NO_TIMEOUT_SECONDS, false, notice = noticeOnly)
        }
        if (!autoDismiss && !noticeOnly) return BubbleTimeoutPlan(NO_TIMEOUT_SECONDS, false)
        return BubbleTimeoutPlan(
            timeoutSeconds,
            dimOnTimeout && !noticeOnly,
            dismissOnTimeout || noticeOnly,
            noticeOnly,
        )
    }

    /**
     * 视图到点时是否允许自发收起。
     *
     * 屏幕暂停时不允许收起。「只通知」的气泡既不接收触摸也无法拖动，一旦错过到点就再也无法收回，
     * 因此即使「到点自动收起」关闭，只通知的队首到点也照常收起；[headNoticeOnly] 按队首实时求值，
     * 设置中途切换也能跟上。
     */
    fun autoDismissAllowed(autoDismiss: Boolean, headNoticeOnly: Boolean, screenSuspended: Boolean): Boolean =
        (autoDismiss || headNoticeOnly) && !screenSuspended
}
