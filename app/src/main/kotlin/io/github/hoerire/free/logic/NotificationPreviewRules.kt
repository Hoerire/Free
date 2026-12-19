package io.github.hoerire.free.logic

/**
 * 气泡通知内容卡展开、收回与正文滚动的条件。
 *
 * 只按传入的状态给出结论，不读视图与宿主：状态由视图入口在调用点取好再传入，这里因此可以在 JVM 单测中直接验证。
 * [attached] 指窗口仍挂在窗口管理器上，[dismissing] 指收回已经开始，[dwellScheduled] 指停留计时已经排期。
 */
internal object NotificationPreviewRules {
    /** 可以展开：同一张内容卡只挂载一次，且窗口管理器可用。 */
    fun canShow(attached: Boolean, windowAvailable: Boolean): Boolean =
        !attached && windowAvailable

    /** 可以接收新的气泡边界：未挂载或正在收回的内容卡不再跟随气泡。 */
    fun acceptsAnchor(attached: Boolean, dismissing: Boolean): Boolean =
        attached && !dismissing

    /** 气泡边界变化后要重算落点；展开动画进行中不重算，由动画把窗口送达最终边界。 */
    fun shouldRefreshPlacement(anchorChanged: Boolean, entranceRunning: Boolean): Boolean =
        anchorChanged && !entranceRunning

    /** 锚点轮询继续排期：收回开始后轮询自行结束，不再排期。 */
    fun shouldPollAnchor(attached: Boolean, dismissing: Boolean): Boolean =
        attached && !dismissing

    /** 可以排期停留：每张内容卡只排期一次，未挂载或正在收回时不排期。 */
    fun canScheduleDwell(dwellScheduled: Boolean, attached: Boolean, dismissing: Boolean): Boolean =
        !dwellScheduled && attached && !dismissing

    /** 停留到期是否收回：通话类内容卡常驻，等通知自己消失。 */
    fun dismissesAfterDwell(keepAlive: Boolean): Boolean = !keepAlive

    /** 可以开始收回：未挂载或已在收回中的内容卡不做处理。 */
    fun canDismiss(attached: Boolean, dismissing: Boolean): Boolean =
        attached && !dismissing

    /** 正文可以推进一帧：未在滚动、停留已排期或内容卡不可用时都不推进。 */
    fun canScroll(scrolling: Boolean, attached: Boolean, dismissing: Boolean, dwellScheduled: Boolean): Boolean =
        scrolling && attached && !dismissing && !dwellScheduled

    /** 正文的最大横向滚动量（px）：文本宽度减视口宽度，滚到这里正文尾部正好贴住右沿。 */
    fun scrollRangePx(textWidthPx: Float, viewportPx: Int): Float =
        textWidthPx - viewportPx

    /**
     * 推进一帧后的位移：内容卡可见时才经 [advance] 推进，不可见时位移保持不动。
     * [advance] 只在可见时调用，时间与速度的读取因此不会在不可见时发生。
     */
    fun advanceScroll(offset: Float, visible: Boolean, advance: () -> Float): Float =
        if (visible) advance() else offset

    /** 整条正文已经滚完一遍。 */
    fun isScrollFinished(offset: Float, scrollRangePx: Float): Boolean =
        offset <= -scrollRangePx
}
