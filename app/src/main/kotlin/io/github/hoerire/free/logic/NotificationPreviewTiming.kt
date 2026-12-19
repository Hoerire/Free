package io.github.hoerire.free.logic

/**
 * 气泡通知内容卡的时长基准（毫秒）：展开与收回的动画时长、停留时长、锚点轮询的首次延迟与间隔。
 *
 * 短正文停 [DWELL_MS] 后收回；超宽正文滚完一遍后再停 [DWELL_MS]。停留从内容确定之时开始计时，
 * 展开动画的时长不计入。
 */
internal object NotificationPreviewTiming {
    /** 从气泡展开成完整面板的动画时长。 */
    const val ENTRANCE_DURATION_MS = 330L

    /** 从完整面板收回到气泡的动画时长。 */
    const val COLLAPSE_DURATION_MS = 270L

    /** 内容确定（短正文无需滚动，或超宽正文滚完一遍）之后的停留时长。 */
    const val DWELL_MS = 3_000L

    /** 展开开始后隔多久做第一次锚点轮询；展开动画在此之前结束，轮询接手落点的刷新。 */
    const val ANCHOR_POLL_FIRST_DELAY_MS = 320L

    /** 锚点轮询的间隔。 */
    const val ANCHOR_POLL_INTERVAL_MS = 360L
}
