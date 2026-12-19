package io.github.hoerire.free.bubble

import android.content.res.Resources
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import io.github.hoerire.free.logic.StatusScrollGeometry
import io.github.hoerire.free.logic.StatusScrollTextLayout
import io.github.hoerire.free.log.ModuleLog
import kotlin.math.ceil

/** dp 换算为像素；滚动通知的各协作类共用同一套密度换算。 */
internal fun Resources.statusScrollDp(value: Float): Int =
    Math.round(value * displayMetrics.density)

/** 滚动通知在宿主内的位置与尺寸（宿主坐标）。 */
internal data class StatusScrollRowBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val width: Int,
    val height: Int,
) {
    /** 与滚动通知当前摆放的位置和尺寸完全一致。 */
    fun matches(currentLeft: Int, currentTop: Int, currentWidth: Int, currentHeight: Int): Boolean =
        left == currentLeft && top == currentTop && width == currentWidth &&
            height == currentHeight

    /** 文字的可视宽度：扣掉滚动通知视图的左内边距与图标槽。 */
    fun contentWidth(paddingLeft: Int, iconSlot: Int): Int =
        StatusScrollTextLayout.contentWidth(width, paddingLeft, iconSlot)
}

/** 滚动通知文字段在屏幕上的位置。 */
internal data class StatusScrollTextRect(
    val screenLeft: Int,
    val screenTop: Int,
    val height: Int,
    /** 文字起点相对滚动通知左沿的偏移（含滚动通知视图的左内边距与图标槽）。 */
    val textStartOffset: Int,
)

/**
 * 滚动通知这一行的几何：按时钟在宿主内的位置换算滚动通知的高度、纵向落点与右界。
 *
 * 滚动通知要和时钟同高同中心，而不是和宿主容器中心对齐。显示滚动通知时时钟会被藏起来，
 * 因此时钟的纵向几何必须在隐藏邻居之前采样并记住。
 *
 * @param host 滚动通知所在的宿主容器。
 * @param clock 当前采信的状态栏时钟。
 */
internal class StatusScrollHostGeometry(
    private val resources: Resources,
    private val host: () -> ViewGroup?,
    private val clock: () -> TextView?,
) {
    /** 时钟最后一次可见时的纵向位置（宿主坐标）；尚未采到时为 -1。 */
    private var clockTopPx = -1
    private var clockHeightPx = 0

    /** 已采到的时钟纵向位置（宿主坐标）；尚未采到时为 -1。 */
    val clockTop: Int get() = clockTopPx

    /** 已采到的时钟高度；尚未采到时为 0。 */
    val clockHeight: Int get() = clockHeightPx

    /**
     * 记住时钟的纵向位置与高度；必须在隐藏邻居之前调用。
     *
     * 只采信完全可见的时钟：隐藏期间的位移与透明度不代表静止位置，按它们算出的落点会偏。
     */
    fun captureClockGeometry() {
        val clockView = clock() ?: return
        val capturable =
            StatusScrollGeometry.isClockCapturable(
                visible = clockView.visibility == View.VISIBLE,
                translationY = clockView.translationY,
                alpha = clockView.alpha,
                height = clockView.height,
            )
        if (!capturable) return
        clockTopPx = clockOffsetInHost(vertical = true)
        clockHeightPx = clockView.height
    }

    /** 时钟相对宿主的偏移（最小为 0）；[vertical] 为 true 时取纵向。 */
    fun clockOffsetInHost(vertical: Boolean): Int {
        val clockView = clock() ?: return 0
        val currentHost = host() ?: return 0
        try {
            val clockLocation = IntArray(2)
            val parentLocation = IntArray(2)
            clockView.getLocationInWindow(clockLocation)
            currentHost.getLocationInWindow(parentLocation)
            return Math.max(
                0,
                if (vertical) {
                    clockLocation[1] - parentLocation[1]
                } else {
                    clockLocation[0] - parentLocation[0]
                },
            )
        } catch (ignored: Throwable) {
            return if (vertical) clockView.top else clockView.left
        }
    }

    /** 滚动通知这一行的高度。 */
    fun rowHeight(): Int {
        val minRow = resources.statusScrollDp(StatusScrollGeometry.MIN_ROW_HEIGHT_DP)
        // 优先用时钟高度：滚动通知要和时钟同高同中心，而不是和宿主容器中心对齐。
        if (clockHeightPx > 0) {
            return StatusScrollGeometry.rowHeightForClock(
                clockHeight = clockHeightPx,
                statusBarHeight = statusBarHeight(),
                minRow = minRow,
            )
        }
        val currentHost = host()
        var hostHeight = currentHost?.height ?: 0
        if (hostHeight <= 0 && currentHost != null) hostHeight = currentHost.measuredHeight
        val clockViewHeight = clock()?.height ?: 0
        return StatusScrollGeometry.rowHeightForHost(
            hostHeight = hostHeight,
            clockViewHeight = clockViewHeight,
            statusBarHeight = statusBarHeight(),
            minRow = minRow,
        )
    }

    /** 滚动通知这一行的纵向落点。 */
    fun centeredTop(height: Int): Int {
        // 与时钟中心对齐：top + height/2 == clockTop + clockHeight/2。
        if (clockTopPx >= 0 && clockHeightPx > 0) {
            val aligned = clockTopPx + (clockHeightPx - height) / 2
            if (aligned >= 0) return aligned
        }
        val currentHost = host()
        var hostHeight = currentHost?.height ?: 0
        if (hostHeight <= 0 && currentHost != null) hostHeight = currentHost.measuredHeight
        return StatusScrollGeometry.centeredTop(
            height = height,
            clockTop = clockTopPx,
            clockHeight = clockHeightPx,
            hostHeight = hostHeight,
            centerBias = resources.statusScrollDp(HOST_CENTER_BIAS_DP),
        )
    }

    /** 右界固定为屏幕顶部中点，再换算到完整状态栏宿主坐标。 */
    fun rightBoundary(parent: ViewGroup): Int {
        val root = parent.rootView
        val rootLocation = IntArray(2)
        val hostLocation = IntArray(2)
        root.getLocationOnScreen(rootLocation)
        parent.getLocationOnScreen(hostLocation)
        val screenWidth = root.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        return StatusTickerBounds.rightBoundary(
            screenLeft = rootLocation[0],
            screenWidth = screenWidth,
            hostLeft = hostLocation[0],
        )
    }

    /** 按当前时钟与宿主几何算出滚动通知的位置与尺寸。 */
    fun rowBounds(parent: ViewGroup): StatusScrollRowBounds {
        val left = clockOffsetInHost(vertical = false)
        val height = rowHeight()
        val top = centeredTop(height)
        val right = rightBoundary(parent)
        return StatusScrollRowBounds(left, top, right, Math.max(1, right - left), height)
    }

    /** 状态栏高度（像素）；系统没有给出该尺寸资源时按 24dp 计。 */
    fun statusBarHeight(): Int {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id == 0) {
            resources.statusScrollDp(FALLBACK_STATUS_BAR_HEIGHT_DP)
        } else {
            resources.getDimensionPixelSize(id)
        }
    }

    /**
     * 流体云（胶囊/实时活动）当前是否真的盖住短消息文字区域。
     *
     * 只看同一条状态栏窗口里的真实可见胶囊，并且只和短消息静态文字实际绘制区域
     * （左对齐的图标/文字段）比较：滚动通知视口右半延伸到屏幕中点的空白区不算，
     * 所以胶囊在视口右侧但没碰到文字时，短消息仍保持按长度自适应、不滚动。
     *
     * @param attached 滚动通知是否已挂到宿主上。
     * @param exclude 流体云检测要跳过的视图（滚动通知自身）。
     * @param textWidth 短消息文字的绘制宽度；只在确实存在流体云时读取。
     * @param textRect 文字段的屏幕位置；只在确实存在流体云且文字有宽度时读取。
     */
    fun fluidCloudCoversShortText(
        parent: ViewGroup,
        attached: Boolean,
        exclude: View,
        textWidth: () -> Float,
        textRect: () -> StatusScrollTextRect,
    ): Boolean {
        if (!attached) return false
        val cloud =
            runCatching {
                FluidCloudDetector.find(
                    resources,
                    exclude = exclude,
                    windowRoot = parent.rootView,
                )
            }.getOrNull() ?: return false
        val width = textWidth()
        if (width <= 0f) return false
        val rect = textRect()
        val covered =
            StatusTickerBounds.coversShortText(
                tickerScreenLeft = rect.screenLeft,
                tickerScreenTop = rect.screenTop,
                tickerScreenHeight = rect.height,
                textStartOffset = rect.textStartOffset,
                textWidth = width,
                cloudLeft = cloud.left,
                cloudTop = cloud.top,
                cloudRight = cloud.right,
                cloudBottom = cloud.bottom,
            )
        if (covered) {
            val textLeft = rect.screenLeft + rect.textStartOffset
            ModuleLog.debug("BubbleNotify") {
                "STATUS_TICKER_FLUID_CLOUD_OVERLAP textL=" + textLeft +
                    " textR=" + (textLeft + ceil(width.toDouble()).toInt()) +
                    " top=" + rect.screenTop +
                    " bottom=" + (rect.screenTop + rect.height) +
                    " cloud=" + cloud.left + "," + cloud.top + "," +
                    cloud.right + "," + cloud.bottom
            }
        }
        return covered
    }

    private companion object {
        /** 在宿主内居中时相对正中的下移量（dp），也是宿主完成布局前的落点。 */
        const val HOST_CENTER_BIAS_DP = 4f

        const val FALLBACK_STATUS_BAR_HEIGHT_DP = 24f
    }
}
