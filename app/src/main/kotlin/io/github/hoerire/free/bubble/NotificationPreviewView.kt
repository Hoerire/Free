package io.github.hoerire.free.bubble

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import io.github.hoerire.free.logic.BubbleSurfaceGeometry
import io.github.hoerire.free.logic.NotificationPreviewBounds
import io.github.hoerire.free.logic.NotificationPreviewMetrics
import io.github.hoerire.free.logic.NotificationPreviewRules
import io.github.hoerire.free.logic.NotificationPreviewTiming

/**
 * 气泡通知的内容卡视图入口：以独立窗口挂在气泡旁，把展开、停留、正文滚动与收回的事件接到各协作类上。
 *
 * 本类只持有停留与收回的状态并负责接线，按当前状态给出结论的判断见 logic/NotificationPreviewRules。
 * 各项职责的归属：
 * - 窗口的布局参数与挂载、卸载、重排：NotificationPreviewWindow；
 * - 背景与描边的绘制：NotificationPreviewPainter；
 * - 标题行与正文行：NotificationPreviewContent；
 * - 锚点与落点：NotificationPreviewAnchor；
 * - 展开与收回的动画：NotificationPreviewAnimator；
 * - 正文的横向滚动：NotificationPreviewScroller。
 *
 * 紧凑的通知面板从气泡展开，也收回气泡里；一张内容卡从展示到收回只使用一次。
 */
@SuppressLint("ViewConstructor")
internal class NotificationPreviewView(
    context: Context,
    appName: String?,
    title: String?,
    body: String?,
    alphaPercent: Int,
    autoWidth: Boolean,
    configuredWidthDp: Int,
    overlayAlphaPercent: Int,
    scrollSpeedPxPerSecond: Int,
) : LinearLayout(context) {
    private val handler = Handler(Looper.getMainLooper())
    private val window = NotificationPreviewWindow(context)
    private val painter = NotificationPreviewPainter(context, overlayAlphaPercent)
    private val content =
        NotificationPreviewContent(
            context, appName, title, body, painter.darkMode, autoWidth, configuredWidthDp,
        )
    private val anchor = NotificationPreviewAnchor(this, window, content)
    private val animator =
        NotificationPreviewAnimator(
            owner = this,
            window = window,
            painter = painter,
            anchor = anchor,
            panelAlpha = NotificationPreviewMetrics.panelAlpha(alphaPercent),
            onEntranceEnded = { onEntranceEnded() },
            onCollapseEnded = { removeImmediately() },
        )
    private val scrollGate =
        object : NotificationPreviewScrollGate {
            override val attached: Boolean get() = window.attached
            override val dismissing: Boolean get() = this@NotificationPreviewView.dismissing
            override val dwellScheduled: Boolean get() = this@NotificationPreviewView.dwellScheduled
            override val contentVisible: Boolean get() = visibility == View.VISIBLE
            override fun onContentSettled() = scheduleDwell()
        }
    private val scroller = NotificationPreviewScroller(content, scrollSpeedPxPerSecond, scrollGate)

    private var dismissing = false
    private var dismissedAction: (() -> Unit)? = null

    /** 展开完成后：短正文停 3 秒；超宽正文滚完一遍后再停 3 秒。 */
    private val dwellAction = Runnable { dismiss() }

    /** 通话内容卡常驻：见 [setKeepAlive]。 */
    private var keepAlive = false
    private var dwellScheduled = false
    private var contentSettledAction: (() -> Unit)? = null

    /** 流体云或输入法可能在气泡不动的情况下变化，需要定时重新求落点。 */
    private val fluidCloudPollAction = Runnable { pollFluidCloudPosition() }

    init {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val verticalPadding = dp(NotificationPreviewMetrics.VERTICAL_PADDING_DP)
        setPadding(content.horizontalPadding, verticalPadding, content.horizontalPadding, verticalPadding)
        elevation = dp(NotificationPreviewMetrics.ELEVATION_DP).toFloat()
        setClickable(true)
        setFocusable(false)
        background = painter.background
        addView(
            content.column,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f),
        )
    }

    fun show(bubbleBounds: Rect, preferredPosition: Int): Boolean {
        if (!NotificationPreviewRules.canShow(attached = window.attached, windowAvailable = window.isAvailable)) {
            return false
        }
        window.applyTouchable(true, this)
        anchor.preferredPosition = preferredPosition
        val placement = anchor.resolve(bubbleBounds) ?: return false
        val finalBounds = placement.bounds
        applyPanelMetrics(finalBounds)
        anchor.lastBubbleBounds.set(bubbleBounds)
        val startSize = dp(NotificationPreviewMetrics.START_SIZE_DP)
        anchor.lock(bubbleBounds, placement.side)
        window.params.x = anchor.x - startSize / 2
        window.params.y = anchor.y - startSize / 2
        window.params.width = startSize
        window.params.height = startSize
        painter.cornerRadius = startSize / 2f
        animator.setChildrenAlpha(0f)
        alpha = 0f
        window.params.alpha = 1f
        if (!window.attach(this)) return false

        animator.startEntrance(finalBounds, startSize)
        handler.removeCallbacks(fluidCloudPollAction)
        handler.postDelayed(fluidCloudPollAction, NotificationPreviewTiming.ANCHOR_POLL_FIRST_DELAY_MS)
        return true
    }

    /** 输入法改变纵向位置时，让面板继续锚在移动中的气泡上。 */
    fun updateAnchor(bubbleBounds: Rect?) {
        if (bubbleBounds == null || !NotificationPreviewRules.acceptsAnchor(window.attached, dismissing)) return
        val changed = anchor.sync(bubbleBounds)
        if (NotificationPreviewRules.shouldRefreshPlacement(changed, animator.isEntranceRunning)) {
            updateRestingPlacement()
        }
    }

    /** 展开动画结束：按最终落点校正窗口，随后开始正文的滚动与停留。收回已经开始时不做处理。 */
    private fun onEntranceEnded() {
        if (!window.attached || dismissing) return
        scaleX = 1f
        scaleY = 1f
        updateRestingPlacement()
        scroller.begin()
    }

    /** 按气泡的当前位置重新求落点并刷新窗口；没有落点时隐藏内容卡并排期收回。 */
    private fun updateRestingPlacement() {
        val placement = anchor.resolve(anchor.lastBubbleBounds)
        visibility = if (placement == null) View.INVISIBLE else View.VISIBLE
        // 没有落点时窗口仍挂着（等下一次锚点刷新），但透明窗口不能继续接收触摸：
        // 否则点击气泡「附近」会失效，实际是被这张不可见的卡片拦截。
        window.applyTouchable(placement != null, this)
        if (placement == null) {
            // 无可用落点时不得留下永不收回的隐形卡片。
            scheduleDwell()
            return
        }
        val bounds = placement.bounds
        anchor.lock(anchor.lastBubbleBounds, placement.side)
        val resized = window.params.width != bounds.width || window.params.height != bounds.height
        if (!resized && window.params.x == bounds.left && window.params.y == bounds.top) {
            // 入场动画已经送达最终窗口边界。
            painter.cornerRadius = painter.restingCornerRadiusPx(bounds.height)
            return
        }
        if (resized) applyPanelMetrics(bounds)
        painter.cornerRadius = painter.restingCornerRadiusPx(bounds.height)
        window.params.x = bounds.left
        window.params.y = bounds.top
        window.params.width = bounds.width
        window.params.height = bounds.height
        window.updateLayout(this)
    }

    /** 按落点定下的面板尺寸适配文本与内边距。 */
    private fun applyPanelMetrics(bounds: NotificationPreviewBounds) {
        content.applyPanelMetrics(bounds.width, bounds.height) { horizontal, vertical ->
            setPadding(horizontal, vertical, horizontal, vertical)
        }
    }

    /** 流体云或输入法可能在气泡不动的情况下变化。 */
    private fun pollFluidCloudPosition() {
        if (!NotificationPreviewRules.shouldPollAnchor(window.attached, dismissing)) return
        if (!animator.isEntranceRunning) updateRestingPlacement()
        handler.postDelayed(fluidCloudPollAction, NotificationPreviewTiming.ANCHOR_POLL_INTERVAL_MS)
    }

    /** 跟随滚动通知的速度设置，单位同样为 px/s，不另设配置。 */
    fun setScrollSpeed(speedPxPerSecond: Int) {
        scroller.setSpeed(speedPxPerSecond)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        if (scroller.isScrolling) scroller.schedule()
    }

    /**
     * 常驻内容卡：通话类通知不自动收回。
     *
     * 用户没接听、或对方没挂断时，内容卡必须一直在；等通知被移除（接听/挂断/划掉）再收。
     */
    fun setKeepAlive(value: Boolean) {
        keepAlive = value
        if (value) handler.removeCallbacks(dwellAction)
    }

    private fun scheduleDwell() {
        if (!NotificationPreviewRules.canScheduleDwell(dwellScheduled, window.attached, dismissing)) return
        dwellScheduled = true
        val settled = contentSettledAction
        contentSettledAction = null
        settled?.invoke()
        // 通话类：正文滚完也不收起，等通知自己消失。
        if (!NotificationPreviewRules.dismissesAfterDwell(keepAlive)) return
        handler.removeCallbacks(dwellAction)
        handler.postDelayed(dwellAction, NotificationPreviewTiming.DWELL_MS)
    }

    override fun onDetachedFromWindow() {
        scroller.stop()
        handler.removeCallbacks(dwellAction)
        super.onDetachedFromWindow()
    }

    fun getShowError(): Throwable? = window.showError

    fun setOnPreviewClickListener(action: (() -> Unit)?) {
        setOnClickListener {
            action?.invoke()
        }
    }

    fun setOnDismissedListener(action: (() -> Unit)?) {
        dismissedAction = action
    }

    /** 短正文确认无需滚动，或超宽正文已滚完时回调；用于恢复气泡停留计时。 */
    fun setOnContentSettledListener(action: (() -> Unit)?) {
        contentSettledAction = action
    }

    fun dismiss() {
        if (!NotificationPreviewRules.canDismiss(window.attached, dismissing)) return
        dismissing = true
        // 收起动画期间不再接受点击：否则透明/收缩中的卡片还会截走一次触摸。
        window.applyTouchable(false, this)
        contentSettledAction = null
        scroller.stop()
        handler.removeCallbacks(dwellAction)
        animator.cancelEntrance()
        animator.startCollapse()
    }

    fun removeImmediately() {
        contentSettledAction = null
        scroller.stop()
        handler.removeCallbacks(dwellAction)
        handler.removeCallbacks(fluidCloudPollAction)
        animator.abandon()
        if (!window.detach(this)) return
        scaleX = 1f
        scaleY = 1f
        val callback = dismissedAction
        dismissedAction = null
        callback?.invoke()
    }

    override fun dispatchDraw(canvas: Canvas) {
        val checkpoint = canvas.save()
        painter.clipToMorph(canvas, width, height, anchor.side)
        painter.drawOverlay(canvas, width, height)
        super.dispatchDraw(canvas)
        painter.drawGlassEdge(canvas, width, height)
        canvas.restoreToCount(checkpoint)
    }

    private fun dp(value: Float): Int =
        BubbleSurfaceGeometry.dpToPx(value, resources.displayMetrics.density)
}
