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
import android.content.res.Resources
import android.graphics.PixelFormat
import android.view.WindowManager
import android.view.WindowInsets
import io.github.hoerire.free.logic.NotificationPreviewLanding
import io.github.hoerire.free.logic.NotificationPreviewPlacement
import android.os.SystemClock
import android.view.Choreographer
import io.github.hoerire.free.config.ModulePreferences
import android.util.TypedValue
import java.util.Locale
import io.github.hoerire.free.config.KnownPackages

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
 * 紧凑的通知面板从气泡展开，也收回气泡里。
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

/**
 * 气泡通知内容卡的窗口：布局参数，以及窗口管理器的挂载、卸载、重排与可触摸开关。
 *
 * 窗口管理器的异常只在本类收口：挂载失败时记录异常并返回 false，重排失败时忽略（下一帧会再次重排）。
 * 内容卡的其余部分只改写 [params]，不直接接触窗口管理器。
 *
 * @param context 宿主的上下文；窗口管理器与屏幕密度都取自它。
 */
internal class NotificationPreviewWindow(context: Context) {
    private val windowManager: WindowManager? = context.getSystemService(WindowManager::class.java)
    private val resources: Resources = context.resources

    /** 当前窗口是否接收触摸；不可见或没有落点时关闭，避免透明的内容卡挡住下层点击。 */
    private var touchable = true

    /** 窗口已经交给窗口管理器；卸载后复位。 */
    var attached: Boolean = false
        private set

    /** 最近一次挂载失败的原因，供内容卡的 getShowError() 读取。 */
    var showError: Throwable? = null
        private set

    /**
     * 窗口布局参数。展开、收回与落点刷新都直接改写它，再经 [updateLayout] 生效。
     * 初始尺寸只用于挂载前的占位，展示时被展开的起始尺寸覆盖。
     */
    val params: WindowManager.LayoutParams = createParams()

    /** 窗口管理器可用；取不到时内容卡无法挂载。 */
    val isAvailable: Boolean get() = windowManager != null

    /**
     * 宿主当前的窗口度量；窗口管理器缺失时为 null。
     * 编译期的 SDK 不提供窗口度量类型的可引用名称，返回类型交由推断；与其它读取窗口度量的调用点写法一致。
     */
    fun currentMetrics() = windowManager?.currentWindowMetrics

    /** 挂载窗口；窗口管理器缺失时返回 false 且不记录异常，抛出异常时记录异常并返回 false。 */
    fun attach(view: View): Boolean {
        val manager = windowManager ?: return false
        return try {
            manager.addView(view, params)
            attached = true
            true
        } catch (error: Throwable) {
            showError = error
            false
        }
    }

    /** 立即卸载窗口；未挂载时不做处理。返回卸载前是否处于挂载状态。 */
    fun detach(view: View): Boolean {
        if (!attached) return false
        try {
            windowManager?.removeViewImmediate(view)
        } catch (ignored: Throwable) {
        }
        attached = false
        return true
    }

    /** 按当前的 [params] 重排窗口；失败时忽略。 */
    fun updateLayout(view: View) {
        try {
            windowManager?.updateViewLayout(view, params)
        } catch (ignored: Throwable) {
        }
    }

    /**
     * 切换窗口的可触摸状态。
     *
     * 只改 FLAG_NOT_TOUCHABLE：命中测试在 WMS 侧跳过整块窗口，触摸落到下层应用；
     * 不能用 View 的 visibility 或返回 false 代替，窗口已经拿到事件，不会再派发给下层。
     * 状态没有变化时不重排；尚未挂载时只记录状态，挂载时随 [params] 生效。
     */
    fun applyTouchable(value: Boolean, view: View) {
        if (touchable == value) return
        touchable = value
        val flag = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        params.flags = if (value) params.flags and flag.inv() else params.flags or flag
        if (attached) updateLayout(view)
    }

    private fun createParams(): WindowManager.LayoutParams {
        val startSize = dp(NotificationPreviewMetrics.WINDOW_START_SIZE_DP)
        val params = WindowManager.LayoutParams(
            startSize, startSize,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        )
        // 与气泡一样用显示坐标定位。安全内边距只在落点求解里加一次，不让 WMS 再偏移这个窗口。
        params.gravity = Gravity.TOP or Gravity.LEFT
        params.setFitInsetsTypes(0)
        params.layoutInDisplayCutoutMode =
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        params.setTitle(WINDOW_TITLE)
        return params
    }

    private fun dp(value: Float): Int =
        BubbleSurfaceGeometry.dpToPx(value, resources.displayMetrics.density)

    private companion object {
        const val WINDOW_TITLE = "Bubble notification content"
    }
}

/**
 * 气泡通知内容卡相对气泡的锚定状态，以及求落点时对宿主状态的读取。
 *
 * 落点的取舍由 logic/NotificationPreviewPlacement 决定；本类按需求值三类宿主状态并记录锚点：
 * 气泡边界为空时不读任何宿主状态；可显示区域无效时不查流体云、不量文本；其余情况三者各读一次。
 * 锚点坐标与靠边一侧供展开、收回动效插值窗口边界（见 NotificationPreviewAnimator），
 * 楔形裁剪也按这一侧选择形状。
 *
 * @param owner 内容卡的视图。流体云检测要排除内容卡自己的窗口，屏幕密度也取自它的资源。
 */
internal class NotificationPreviewAnchor(
    private val owner: View,
    private val window: NotificationPreviewWindow,
    private val content: NotificationPreviewContent,
) {
    /** 偏好位置，取值为 BubbleMetrics.CONTENT_AUTO / CONTENT_ABOVE / CONTENT_BELOW。 */
    var preferredPosition: Int = BubbleMetrics.CONTENT_AUTO

    /** 上一次同步到的气泡边界；落点刷新以它为准。 */
    val lastBubbleBounds: Rect = Rect()

    /** 锚点的横坐标与纵坐标（气泡中心），以及内容卡相对气泡靠在哪一侧。 */
    var x: Int = 0
    var y: Int = 0
    var side: Int = NotificationPreviewPlacement.SIDE_LEFT

    /** 流体云检测结果的暂存。 */
    private val fluidCloudBounds = Rect()

    /** 把锚点定在气泡中心并记住靠边一侧；展开与收回动效从这一点拉出或收回窗口边界。 */
    fun lock(bounds: Rect, side: Int) {
        this.side = side
        x = bounds.centerX()
        y = bounds.centerY()
    }

    /** 同步气泡边界，返回它与上一次相比是否变化。 */
    fun sync(bounds: Rect): Boolean {
        val changed = lastBubbleBounds != bounds
        lastBubbleBounds.set(bounds)
        return changed
    }

    /** 求内容卡相对 [bubbleBounds] 的落点；四侧都放不下时返回 null。 */
    fun resolve(bubbleBounds: Rect): NotificationPreviewLanding? =
        NotificationPreviewPlacement.resolve(
            anchor = NotificationPreviewBounds(
                bubbleBounds.left, bubbleBounds.top, bubbleBounds.right, bubbleBounds.bottom,
            ),
            preference = when (preferredPosition) {
                BubbleMetrics.CONTENT_ABOVE -> NotificationPreviewPlacement.Preference.ABOVE
                BubbleMetrics.CONTENT_BELOW -> NotificationPreviewPlacement.Preference.BELOW
                else -> NotificationPreviewPlacement.Preference.AUTO
            },
            minimumWidthPx = dp(NotificationPreviewPlacement.MIN_WIDTH_DP),
            safeArea = { currentSafeArea() },
            fluidCloud = { findFluidCloudBounds() },
            desiredWidthPx = { content.desiredPanelWidthPx() },
        )

    /** 可显示区域；窗口管理器缺失时为 null。 */
    private fun currentSafeArea(): NotificationPreviewBounds? {
        val metrics = window.currentMetrics() ?: return null
        val screen = metrics.bounds
        val insets = metrics.windowInsets
        val bars = insets.getInsetsIgnoringVisibility(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
        )
        val bottom = Math.max(bars.bottom, insets.getInsets(WindowInsets.Type.ime()).bottom)
        return NotificationPreviewPlacement.safeArea(
            screen = NotificationPreviewBounds(screen.left, screen.top, screen.right, screen.bottom),
            barLeftPx = bars.left,
            barTopPx = bars.top,
            barRightPx = bars.right,
            bottomInsetPx = bottom,
            marginPx = dp(NotificationPreviewPlacement.SCREEN_MARGIN_DP),
        )
    }

    /** 复用共享的流体云检测；排除内容卡自身的窗口，避免把自己误判成流体云。 */
    private fun findFluidCloudBounds(): NotificationPreviewBounds? {
        fluidCloudBounds.setEmpty()
        val found = FluidCloudDetector.find(owner.resources, exclude = owner) ?: return null
        fluidCloudBounds.set(found)
        return NotificationPreviewBounds(found.left, found.top, found.right, found.bottom)
    }

    private fun dp(value: Float): Int =
        BubbleSurfaceGeometry.dpToPx(value, owner.resources.displayMetrics.density)
}

/**
 * 气泡通知内容卡的正文滚动逐帧读取的视图状态与结算回调。
 *
 * 状态由视图入口在取值时提供：滚动方只在需要时读取，视图入口不向滚动方暴露可写状态。
 */
internal interface NotificationPreviewScrollGate {
    /** 窗口仍挂在窗口管理器上。 */
    val attached: Boolean

    /** 收回已经开始。 */
    val dismissing: Boolean

    /** 停留计时已经排期；此后不再推进滚动。 */
    val dwellScheduled: Boolean

    /** 内容卡当前可见；不可见时位移保持不动，重新可见后接着滚动。 */
    val contentVisible: Boolean

    /** 短正文确认无需滚动，或超宽正文已滚完一遍。 */
    fun onContentSettled()
}

/**
 * 气泡通知内容卡的正文滚动：正文比视口宽时按固定速度横向滚动，滚完一遍后结算。
 *
 * 推进由 Choreographer 逐帧回调完成：回调里按经过的时间与速度算出位移，再把位移写到正文行上。
 * 是否继续滚动、位移何时到头的判断见 logic/NotificationPreviewRules；
 * 位移的推进算法与滚动通知共用 HorizontalTickerMotion。
 *
 * @param speedPxPerSecond 滚动速度（px/s），越界时按滚动通知速度设置的取值范围收口。
 * @param gate 视图入口提供的状态与结算回调。
 */
internal class NotificationPreviewScroller(
    private val content: NotificationPreviewContent,
    speedPxPerSecond: Int,
    private val gate: NotificationPreviewScrollGate,
) {
    private var contentScrollSpeed = ModulePreferences.coerceStatusScrollSpeed(speedPxPerSecond).toFloat()
    private var contentScrolling = false
    private var contentScrollOffset = 0f
    private var contentScrollStepAt = 0L
    private val contentScrollFrame = Choreographer.FrameCallback { step() }

    /** 是否处于滚动状态；处于滚动状态时每次布局完成都会重新排期一帧。 */
    val isScrolling: Boolean get() = contentScrolling

    /** 跟随滚动通知的速度设置更新滚动速度，单位为 px/s，不另设配置。 */
    fun setSpeed(speedPxPerSecond: Int) {
        contentScrollSpeed = ModulePreferences.coerceStatusScrollSpeed(speedPxPerSecond).toFloat()
        // 步进起点重新计时：滚动中改速度时，下一帧不按新速度补算旧速度下的时间。
        contentScrollStepAt = SystemClock.uptimeMillis()
    }

    /** 展开完成后开始滚动：进入滚动状态并排期第一帧。 */
    fun begin() {
        contentScrolling = true
        schedule()
    }

    /** 停止滚动并撤掉尚未执行的帧回调。 */
    fun stop() {
        contentScrolling = false
        Choreographer.getInstance().removeFrameCallback(contentScrollFrame)
    }

    /**
     * 排期下一帧。正文不需要滚动时直接结算：位移归零、退出滚动状态并通知停留计时。
     * 帧回调先撤销再判断状态，退出滚动状态后不会残留一次推进。
     */
    fun schedule() {
        val choreographer = Choreographer.getInstance()
        choreographer.removeFrameCallback(contentScrollFrame)
        if (!canStep()) return
        val viewport = content.viewportWidthPx()
        // 首帧可能尚未完成布局；onLayout 会带着真实宽度再次进来。
        if (!content.isLaidOut || viewport <= 0) return
        val textWidth = content.textWidthPx()
        if (!HorizontalTickerMotion.shouldScroll(textWidth, viewport.toFloat())) {
            contentScrollOffset = 0f
            content.scrollHorizontallyTo(0)
            contentScrolling = false
            gate.onContentSettled()
            return
        }
        contentScrollStepAt = SystemClock.uptimeMillis()
        choreographer.postFrameCallback(contentScrollFrame)
    }

    private fun step() {
        if (!canStep()) return
        val viewport = content.viewportWidthPx()
        if (!content.isLaidOut || viewport <= 0) return
        val textWidth = content.textWidthPx()
        if (!HorizontalTickerMotion.shouldScroll(textWidth, viewport.toFloat())) {
            contentScrollOffset = 0f
            content.scrollHorizontallyTo(0)
            stop()
            gate.onContentSettled()
            return
        }
        val timestamp = SystemClock.uptimeMillis()
        val elapsed = Math.max(0L, timestamp - contentScrollStepAt)
        contentScrollStepAt = timestamp
        // TextView 的最大横向滚动量是「文本宽 - 视口宽」；滚到这里正文尾部
        // 正好贴住右沿，也就是全部内容都看过一遍。
        val scrollRange = NotificationPreviewRules.scrollRangePx(textWidth, viewport)
        contentScrollOffset =
            NotificationPreviewRules.advanceScroll(contentScrollOffset, gate.contentVisible) {
                HorizontalTickerMotion.advanceOffset(
                    contentScrollOffset, elapsed, contentScrollSpeed, scrollRange,
                )
            }
        if (NotificationPreviewRules.isScrollFinished(contentScrollOffset, scrollRange)) {
            // 整条正文已经滚完一遍：留在末尾，停 3 秒再收回。
            content.scrollHorizontallyTo(Math.round(scrollRange))
            stop()
            gate.onContentSettled()
            return
        }
        content.scrollHorizontallyTo(Math.round(-contentScrollOffset))
        Choreographer.getInstance().postFrameCallback(contentScrollFrame)
    }

    /** 当前是否允许推进一帧；状态由视图入口在此时提供。 */
    private fun canStep(): Boolean =
        NotificationPreviewRules.canScroll(
            scrolling = contentScrolling,
            attached = gate.attached,
            dismissing = gate.dismissing,
            dwellScheduled = gate.dwellScheduled,
        )
}

/**
 * 查找当前可见的 ColorOS 流体云（胶囊/实时活动）屏幕边界。
 *
 * ColorOS 的流体云实现随版本与插件而变，但它们都以可见的 SystemUI 视图存在，
 * 名字里带 capsule / fluid / seedling，因此用它们的真实屏幕边界，
 * 而不是写死一个刘海高度；隐藏或过小的辅助视图一律忽略。
 *
 * 状态栏里常驻的 `CapsulePluginContainer`（tag=status_bar_capsule_container）
 * 是铺满整条状态栏的容器，不是流体云本体；具体候选规则见 [FluidCloudRules]，
 * 容器会被跳过但继续向下遍历其子视图。
 *
 * 滚动通知（判断短消息是否被流体云盖住）与通知内容卡避让共用这一份检测。
 */
internal object FluidCloudDetector {
    private const val MAX_CAPSULE_HEIGHT_DP = 180f

    fun find(
        resources: Resources,
        exclude: View? = null,
        windowRoot: View? = null,
    ): Rect? {
        val maxHeightPx =
            TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                MAX_CAPSULE_HEIGHT_DP,
                resources.displayMetrics,
            )
        var best: Rect? = null
        val restrictRoot = windowRoot?.rootView
        try {
            val globalClass = Class.forName("android.view.WindowManagerGlobal")
            val getInstance = globalClass.getMethod("getInstance")
            val getWindowViews = globalClass.getMethod("getWindowViews")
            val global = getInstance.invoke(null)
            val roots = if (global == null) null else getWindowViews.invoke(global)
            if (roots !is List<*>) return null
            for (root in roots) {
                if (root !is View) continue
                if (restrictRoot != null && root !== restrictRoot) continue
                val found = findInView(root, exclude, maxHeightPx, root.width)
                if (found != null && (best == null ||
                        found.width() * found.height() > best.width() * best.height())
                ) {
                    best = found
                }
            }
        } catch (ignored: Throwable) {
            return null
        }
        return best?.let { Rect(it) }
    }

    private fun findInView(
        view: View?,
        exclude: View?,
        maxHeightPx: Float,
        rootWidth: Int,
    ): Rect? {
        if (view == null || view === exclude) return null
        if (!FluidCloudRules.isActuallyDisplayed(
                attachedToWindow = view.isAttachedToWindow,
                shown = view.isShown,
                windowVisible = view.windowVisibility == View.VISIBLE,
                viewVisible = view.visibility == View.VISIBLE,
                alpha = view.alpha,
                width = view.width,
                height = view.height,
            )
        ) {
            return null
        }
        var own: Rect? = null
        var identity = view.javaClass.name.lowercase(Locale.ROOT)
        try {
            val id = view.id
            if (id != View.NO_ID && id != 0) {
                val entry = view.resources.getResourceEntryName(id)
                if (entry != null) identity += " " + entry.lowercase(Locale.ROOT)
            }
        } catch (ignored: Throwable) {
        }
        val tag = view.tag
        if (tag != null) identity += " " + tag.toString().lowercase(Locale.ROOT)
        val description = view.contentDescription
        if (description != null) {
            identity += " " + description.toString().lowercase(Locale.ROOT)
        }
        if (FluidCloudRules.isCapsuleCandidate(
                identity = identity,
                width = view.width,
                height = view.height,
                maxHeightPx = maxHeightPx,
                rootWidth = rootWidth,
            )
        ) {
            // 采用实际可见区域（考虑祖先裁剪、平移/缩放/离屏），而非原始 layout 宽高；
            // 避免动画中、被裁剪或不可见的胶囊仍按逻辑尺寸参与相交判定。
            val visible = Rect()
            if (view.getGlobalVisibleRect(visible) && !visible.isEmpty) {
                own = visible
            }
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                val child = findInView(view.getChildAt(i), exclude, maxHeightPx, rootWidth)
                val best = own
                if (child != null && (best == null ||
                        child.width() * child.height() > best.width() * best.height())
                ) {
                    own = child
                }
            }
        }
        return own
    }
}

/**
 * 流体云候选视图的纯判定规则（不依赖 Android View，可在 JVM 单测里直接验证）。
 *
 * ColorOS 状态栏里除了真正显示出来的流体云胶囊，还存在常驻的布局容器，例如
 * `com.oplus.systemui.statusbar.seeding.CapsulePluginContainer`
 * （tag=`status_bar_capsule_container`，match_parent 铺满整条状态栏）。
 * 如果只按类名/资源名/标签里有没有 capsule/fluid/seedling 来判断，这些容器会被
 * 误当成流体云，盖住整个状态栏，导致所有短消息都被强制滚动。
 *
 * 因此这里把「容器类视图」和「铺满整个窗口宽度的视图」从候选中排除，只把
 * 真正紧凑的胶囊/实时活动视图当作流体云；容器本身仍会在检测器里继续向下遍历，
 * 以便找到它内部真正显示出来的胶囊子视图。
 */
internal object FluidCloudRules {
    private val CLOUD_KEYWORDS = listOf("capsule", "fluid", "seedling")

    /** 这些名字代表承载流体云的布局容器/占位，不是胶囊本体。 */
    private val CONTAINER_KEYWORDS = listOf("container", "fake", "stub")

    private const val OWN_PACKAGE = KnownPackages.MODULE

    /** 与检测器里“忽略几乎透明视图”的阈值保持一致。 */
    const val MIN_VISIBLE_ALPHA = 0.05f

    /**
     * 视图是否真的在屏幕上可显示：已挂到窗口、自身及祖先可见、所在窗口可见、
     * alpha 足够且尺寸有效。隐藏/动画外/其它不可见图层不得当成流体云。
     */
    fun isActuallyDisplayed(
        attachedToWindow: Boolean,
        shown: Boolean,
        windowVisible: Boolean,
        viewVisible: Boolean,
        alpha: Float,
        width: Int,
        height: Int,
    ): Boolean {
        if (!attachedToWindow || !shown || !windowVisible || !viewVisible) return false
        if (alpha < MIN_VISIBLE_ALPHA) return false
        return width > 0 && height > 0
    }

    /**
     * @param identity 类名、资源 id 名、tag、contentDescription 拼成的标识（大小写不敏感）。
     * @param width 视图当前宽度（像素），必须 > 0。
     * @param height 视图当前高度（像素），必须 > 0 且不超过 [maxHeightPx]。
     * @param rootWidth 所在窗口根视图宽度；候选宽度达到整窗宽度时视为铺满窗口的容器。
     */
    fun isCapsuleCandidate(
        identity: String,
        width: Int,
        height: Int,
        maxHeightPx: Float,
        rootWidth: Int = 0,
    ): Boolean {
        if (width <= 0 || height <= 0) return false
        if (height > maxHeightPx) return false
        val text = identity.lowercase(Locale.ROOT)
        if (text.isBlank()) return false
        // 模块自己的滚动通知/内容卡/预览视图永不参与流体云判定。
        if (text.contains(OWN_PACKAGE)) return false
        if (CONTAINER_KEYWORDS.any { text.contains(it) }) return false
        // 真正的胶囊是紧凑视图；在宽窗口里铺满整窗宽度的只能是容器或状态栏本身。
        // 独立的窄胶囊窗口（根视图本身就很窄）不适用这条，避免漏掉真实流体云。
        if (rootWidth > 0 && rootWidth > maxHeightPx * 2f && width >= rootWidth) return false
        return CLOUD_KEYWORDS.any { text.contains(it) }
    }
}
