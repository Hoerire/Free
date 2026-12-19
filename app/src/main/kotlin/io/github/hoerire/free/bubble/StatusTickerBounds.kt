package io.github.hoerire.free.bubble

/** 屏幕中点到状态栏宿主的坐标换算，不依赖摄像头挖孔或左侧图标组宽度。 */
internal object StatusTickerBounds {
    fun rightBoundary(screenLeft: Int, screenWidth: Int, hostLeft: Int): Int =
        Math.max(0, screenLeft + Math.max(0, screenWidth) / 2 - hostLeft)

    /** 两个屏幕坐标矩形是否相交（无效矩形一律视为不相交）。 */
    fun overlaps(
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        otherLeft: Int,
        otherTop: Int,
        otherRight: Int,
        otherBottom: Int,
    ): Boolean {
        if (right <= left || bottom <= top || otherRight <= otherLeft || otherBottom <= otherTop) {
            return false
        }
        return left < otherRight && otherLeft < right && top < otherBottom && otherTop < bottom
    }

    /**
     * 流体云是否真的盖住短消息「文字实际绘制区域」。
     *
     * 滚动通知视口一直延伸到屏幕中点（用于长消息滚动），但短消息是左对齐静态显示的：
     * 文字只占 [tickerScreenLeft + textStartOffset, + textWidth] 这一小段。
     * 流体云胶囊即使落在视口右侧空白区、没有碰到任何文字，也不该强制短消息滚动。
     *
     * @param tickerScreenLeft 滚动通知（overlay）屏幕左坐标
     * @param tickerScreenTop 滚动通知屏幕顶坐标
     * @param tickerScreenHeight 滚动通知行高
     * @param textStartOffset 文字起点相对滚动通知左沿的偏移（含 ticker 左内边距与图标槽）
     * @param textWidth 文字绘制宽度（paint measureText 的结果，不含内边距）
     */
    fun coversShortText(
        tickerScreenLeft: Int,
        tickerScreenTop: Int,
        tickerScreenHeight: Int,
        textStartOffset: Int,
        textWidth: Float,
        cloudLeft: Int,
        cloudTop: Int,
        cloudRight: Int,
        cloudBottom: Int,
    ): Boolean {
        if (textWidth <= 0f || tickerScreenHeight <= 0) return false
        val left = tickerScreenLeft + textStartOffset
        val right = left + kotlin.math.ceil(textWidth.toDouble()).toInt()
        return overlaps(
            left,
            tickerScreenTop,
            right,
            tickerScreenTop + tickerScreenHeight,
            cloudLeft,
            cloudTop,
            cloudRight,
            cloudBottom,
        )
    }
}
