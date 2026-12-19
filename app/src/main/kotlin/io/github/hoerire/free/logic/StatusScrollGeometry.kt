package io.github.hoerire.free.logic

import kotlin.math.abs

/**
 * 滚动通知的几何规则：行高与纵向落点、宿主尺寸变化阈值、时钟采样条件、字号夹取与图标位图的等比铺放。
 *
 * 输入一律是已经换算好的像素值（dp 由视图层换算），这里不做单位换算，可在 JVM 单测中直接验证。
 */
internal object StatusScrollGeometry {
    /** 滚动通知的最小行高（dp）。 */
    const val MIN_ROW_HEIGHT_DP = 18f

    /** 宿主宽度变化超过该值（dp）才视为旋转或分辨率变化。 */
    const val HOST_WIDTH_CHANGE_DP = 24f

    /** 宿主高度变化超过该值（dp）才视为旋转或分辨率变化。 */
    const val HOST_HEIGHT_CHANGE_DP = 8f

    /** 时钟字号同步到滚动通知的下限（dp）。 */
    const val MIN_CLOCK_TEXT_SIZE_DP = 9f

    /** 时钟字号同步到滚动通知的上限（dp）。 */
    const val MAX_CLOCK_TEXT_SIZE_DP = 12f

    /** 时钟被采样时的最小透明度：只采信完全可见的时钟。 */
    const val CLOCK_MIN_ALPHA = 0.99f

    /** 邻居被判为可见的最小透明度。 */
    const val PEER_MIN_ALPHA = 0.01f

    /** 应用图标在滚动通知里的圆角比例（相对图标边长，接近自适应图标的 22%）。 */
    const val ICON_CORNER_RATIO = 0.22f

    /** 已采到时钟高度时的行高：与时钟同高，不低于 [minRow]、不超过状态栏高度。 */
    fun rowHeightForClock(clockHeight: Int, statusBarHeight: Int, minRow: Int): Int =
        Math.max(minRow, Math.min(statusBarHeight, clockHeight))

    /** 没有时钟高度时的行高：依次退到宿主高度、时钟视图高度、状态栏高度。 */
    fun rowHeightForHost(
        hostHeight: Int,
        clockViewHeight: Int,
        statusBarHeight: Int,
        minRow: Int,
    ): Int {
        val base =
            if (hostHeight > 0) {
                hostHeight
            } else {
                if (clockViewHeight > 0) clockViewHeight else statusBarHeight
            }
        return Math.max(minRow, Math.min(statusBarHeight, base))
    }

    /**
     * 滚动通知这一行的纵向落点：与时钟中心对齐（top + height/2 == clockTop + clockHeight/2），
     * 而不是和宿主容器中心对齐。
     *
     * 时钟几何不可用或对齐后越出宿主时，在宿主内居中并下移 [centerBias]；
     * 宿主还没有高度时取 [centerBias]，等宿主有了高度再由延后的一次布局居中。
     */
    fun centeredTop(
        height: Int,
        clockTop: Int,
        clockHeight: Int,
        hostHeight: Int,
        centerBias: Int,
    ): Int {
        if (clockTop >= 0 && clockHeight > 0) {
            val aligned = clockTop + (clockHeight - height) / 2
            if (aligned >= 0) return aligned
        }
        if (hostHeight > 0) return Math.max(0, (hostHeight - height) / 2 + centerBias)
        return centerBias
    }

    /**
     * 宿主宽高的变化是否达到重开滚动通知的阈值。
     *
     * 阈值之内的抖动不重开：每次重开都要收起再显示，频繁触发会让滚动通知闪烁。
     */
    fun hostGeometryChanged(
        width: Int,
        height: Int,
        lastWidth: Int,
        lastHeight: Int,
        minWidthChange: Int,
        minHeightChange: Int,
    ): Boolean =
        abs(width - lastWidth) >= minWidthChange || abs(height - lastHeight) >= minHeightChange

    /**
     * 时钟的纵向几何是否可以采样：只采信完全可见的时钟。
     *
     * 隐藏期间的位移与透明度不代表静止位置，按它们算出的落点会偏；高度为 0 表示尚未完成布局。
     */
    fun isClockCapturable(visible: Boolean, translationY: Float, alpha: Float, height: Int): Boolean {
        if (!visible) return false
        if (translationY != 0f || alpha < CLOCK_MIN_ALPHA) return false
        return height > 0
    }

    /** 邻居（时钟、通知图标组）当前是否画得出来：可见且透明度足够。 */
    fun isPeerVisible(visible: Boolean, alpha: Float): Boolean =
        visible && alpha > PEER_MIN_ALPHA

    /** 时钟字号同步到滚动通知时夹在 [minSize] 与 [maxSize] 之间。 */
    fun clampTextSize(size: Float, minSize: Float, maxSize: Float): Float =
        Math.max(minSize, Math.min(maxSize, size))

    /** 图标在位图内的等比铺放结果（相对位图左上角）。 */
    data class IconFit(
        val width: Int,
        val height: Int,
        val left: Int,
        val top: Int,
        val cornerRadius: Float,
    )

    /** 图标按最长边等比铺满 [size] 见方的位图并居中；没有固有尺寸时按整幅计。 */
    fun fitIcon(intrinsicWidth: Int, intrinsicHeight: Int, size: Int): IconFit {
        val sourceWidth = intrinsicWidth.takeIf { it > 0 } ?: size
        val sourceHeight = intrinsicHeight.takeIf { it > 0 } ?: size
        val scale = size.toFloat() / maxOf(sourceWidth, sourceHeight)
        val width = (sourceWidth * scale).toInt().coerceIn(1, size)
        val height = (sourceHeight * scale).toInt().coerceIn(1, size)
        val left = (size - width) / 2
        val top = (size - height) / 2
        return IconFit(width, height, left, top, minOf(width, height) * ICON_CORNER_RATIO)
    }
}
