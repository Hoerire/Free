package io.github.hoerire.free.bubble

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.PixelFormat
import android.graphics.Rect
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import io.github.hoerire.free.logic.BubbleSurfaceGeometry
import io.github.hoerire.free.logic.BubbleSurfaceWindowRange
import io.github.hoerire.free.log.ModuleLog

/**
 * 气泡窗口的参数、屏幕可取范围与位置读写。
 *
 * 窗口边长、贴边横坐标与可拖动范围只在这里读写。各协作类通过 [params] 调整位置，
 * 再经 [updateLayout] 提交；提交失败的异常在本地收口，不会外抛到宿主。
 * 落点与范围的换算见 logic/BubbleSurfaceGeometry。
 *
 * @param density 像素密度读取口；换算 dp 尺寸时按需读取。
 */
internal class BubbleSurfaceWindow(
    context: Context,
    private val state: BubbleSurfaceState,
    private val density: () -> Float,
) {
    private val resources: Resources = context.resources

    /** 宿主的窗口服务；取不到时窗口无法挂出，输入法避让也随之跳过。 */
    val windowManager: WindowManager? = context.getSystemService(WindowManager::class.java)

    /** 窗口布局参数。位置字段由各协作类按需读写，改动后须经 [updateLayout] 提交。 */
    val params: WindowManager.LayoutParams = WindowManager.LayoutParams(
        state.viewSize,
        state.viewSize,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
        PixelFormat.TRANSLUCENT,
    )

    /** 屏幕宽度（像素）。 */
    var screenWidth = 0
        private set

    /** 最近一次浮动位置；贴边是临时状态，弹回时用它。 */
    var floatingX = 0
        private set
    var floatingY = 0
        private set

    /** 窗口左上角的可取范围（像素）：横向为 visibleLeft 至 visibleRight，纵向为 safeTop 至 safeBottom。 */
    var visibleLeft = 0
        private set
    var visibleRight = 0
        private set
    var safeTop = 0
        private set
    var safeBottom = 0
        private set

    /** 当前是否为横屏。 */
    var landscape = false
        private set

    private var positionListener: BubbleSurfaceView.PositionListener? = null

    init {
        params.gravity = Gravity.TOP or Gravity.LEFT
        params.setFitInsetsTypes(0)
        params.layoutInDisplayCutoutMode =
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        applyTitle()
    }

    /** 窗口标题带气泡缩放：system_server 的触摸区钩子据此把窗口裁剪成可见圆形。 */
    private fun applyTitle() {
        params.setTitle("Bubble notification#" + state.bubbleScale)
    }

    /** 按当前窗口尺寸重算可拖动范围，不移动气泡。 */
    fun refreshSafeBounds() {
        val bounds = windowManager!!.currentWindowMetrics.bounds
        val insets = windowManager!!.currentWindowMetrics.windowInsets
        val bars = insets.getInsetsIgnoringVisibility(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
        )
        val range = BubbleSurfaceGeometry.windowRange(
            displayWidth = bounds.width(),
            displayHeight = bounds.height(),
            insetLeft = bars.left,
            insetRight = bars.right,
            insetTop = bars.top,
            insetBottom = bars.bottom,
            windowSize = state.viewSize,
            density = density(),
        )
        screenWidth = bounds.width()
        visibleLeft = range.visibleLeft
        visibleRight = range.visibleRight
        safeTop = range.safeTop
        safeBottom = range.safeBottom
    }

    /** 当前可取范围。 */
    fun range(): BubbleSurfaceWindowRange =
        BubbleSurfaceWindowRange(visibleLeft, visibleRight, safeTop, safeBottom)

    /** 按设置的落点解析窗口位置；贴边的落点改用贴边横坐标。 */
    fun resolvePosition(config: BubbleVisualConfig) {
        refreshSafeBounds()

        landscape = resources.configuration.orientation ==
            Configuration.ORIENTATION_LANDSCAPE
        val horizontalRange = BubbleSurfaceGeometry.rangeLength(visibleLeft, visibleRight)
        val verticalRange = BubbleSurfaceGeometry.rangeLength(safeTop, safeBottom)
        params.x = BubbleSurfaceGeometry.percentOrigin(
            visibleLeft, horizontalRange, config.positionX(landscape),
        )
        params.y = BubbleSurfaceGeometry.percentOrigin(
            safeTop, verticalRange, config.positionY(landscape),
        )
        state.dockState = state.dockState.shown(config.dockEdge(landscape))
        if (state.dockedEdge != 0) dockHorizontally()
        rememberFloatingPosition()
    }

    /** 贴边的横坐标只由贴边方向决定，直接按方向重算。 */
    fun dockHorizontally() {
        params.x = BubbleGeometry.dockWindowX(state.dockedEdge, state.viewSize, screenWidth)
    }

    /** 在浮层挂出之前应用运行时记录的落点（像素）。 */
    fun applyRuntimePosition(x: Int, y: Int, edge: Int) {
        params.x = x
        params.y = y
        state.dockState = state.dockState.shown(edge)
        rememberFloatingPosition()
    }

    /** 在浮层挂出之前应用已保存的落点。 */
    fun applyPersistedPosition(xPercent: Int, yPercent: Int, edge: Int) {
        val horizontalRange = BubbleSurfaceGeometry.rangeLength(visibleLeft, visibleRight)
        val verticalRange = BubbleSurfaceGeometry.rangeLength(safeTop, safeBottom)
        state.dockState = state.dockState.shown(edge)
        params.x = BubbleSurfaceGeometry.clampedPercentOrigin(
            visibleLeft, horizontalRange, xPercent,
        )
        params.y = BubbleSurfaceGeometry.clampedPercentOrigin(safeTop, verticalRange, yPercent)
        if (state.dockedEdge != 0) dockHorizontally()
        rememberFloatingPosition()
    }

    /** 浮动时把当前位置记为最近一次浮动位置；贴边位置不记录。 */
    fun rememberFloatingPosition() {
        if (state.dockedEdge == 0) {
            floatingX = params.x
            floatingY = params.y
        }
    }

    /**
     * 把视图挂到窗口上。
     *
     * @param noticeOnly 是否只通知：决定窗口是否接收触摸。
     * @param onAttached 挂出成功后立即执行的动作。
     * @return 是否挂出成功；失败原因保存在 [BubbleSurfaceState.shownError]。
     */
    fun attach(view: View, noticeOnly: Boolean, onAttached: Runnable): Boolean {
        val wm = windowManager
        if (state.attached || wm == null) return false
        state.noticeOnly = noticeOnly
        applyNoticeOnlyFlag(view)
        try {
            wm.addView(view, params)
            state.attached = true
            onAttached.run()
        } catch (error: Throwable) {
            state.shownError = error
            return false
        }
        return true
    }

    /** 立即摘下窗口；未挂出时不做任何事。 */
    fun detach(view: View) {
        if (!state.attached) return
        try {
            windowManager!!.removeViewImmediate(view)
        } catch (ignored: Throwable) {
        }
        state.attached = false
    }

    /** 提交当前的 [params]；宿主拒绝这次布局时保持原位置。 */
    fun updateLayout(view: View) {
        try {
            windowManager!!.updateViewLayout(view, params)
        } catch (ignored: Throwable) {
        }
    }

    /**
     * 按 [BubbleSurfaceState.noticeOnly] 同步窗口的触摸标志。
     *
     * FLAG_NOT_TOUCHABLE 让 WMS 在命中测试里直接跳过这块窗口，事件落到下层应用；
     * 只加不减会留下「开着只通知、关掉后气泡点不动」的残留，所以两种状态都要显式写一遍。
     * 未挂出时只改字段，addView 时一次生效，避免对未 attach 的窗口调 updateViewLayout。
     */
    fun applyNoticeOnlyFlag(view: View) {
        val wanted = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        params.flags = if (state.noticeOnly) {
            params.flags or wanted
        } else {
            params.flags and wanted.inv()
        }
        if (!state.attached || state.dismissing) return
        try {
            windowManager!!.updateViewLayout(view, params)
        } catch (error: Throwable) {
            state.shownError = error
            ModuleLog.warn("BUBBLE_NOTICE_ONLY_FLAG_FAILED", error)
        }
    }

    /**
     * 以中心为锚缩放窗口。
     *
     * 绘制坐标系是固定的设计空间，缩放只体现在窗口边长上；位置不动会使气泡视觉上向右下角扩张，
     * 因此窗口原点随边长变化量的一半偏移。
     */
    fun resize(view: View, nextScale: Float) {
        if (nextScale == state.bubbleScale) return
        val previousSize = state.viewSize
        state.bubbleScale = nextScale
        state.viewSize = BubbleGeometry.windowSizePx(state.designSize, state.bubbleScale)
        val delta = BubbleSurfaceGeometry.centeredResizeOffset(previousSize, state.viewSize)
        params.x += delta
        params.y += delta
        params.width = state.viewSize
        params.height = state.viewSize
        applyTitle()
        if (state.attached && !state.dismissing) {
            try {
                windowManager!!.updateViewLayout(view, params)
            } catch (error: Throwable) {
                ModuleLog.warn("BUBBLE_RESIZE_FAILED", error)
            }
        }
        view.requestLayout()
        view.invalidate()
    }

    /** 取消贴边后把窗口横坐标收口到屏幕内并提交；宿主拒绝时记录异常。 */
    fun releaseToScreen(view: View) {
        params.x = BubbleSurfaceGeometry.clampToInt(
            params.x, 0, Math.max(0, screenWidth - state.viewSize),
        )
        if (!state.attached || state.dismissing) return
        try {
            windowManager!!.updateViewLayout(view, params)
        } catch (error: Throwable) {
            state.shownError = error
        }
    }

    fun setOnPositionChangedListener(listener: BubbleSurfaceView.PositionListener?) {
        positionListener = listener
    }

    /** 向协调器上报当前位置的百分比；只有浮动位置才更新最近一次浮动坐标。 */
    fun notifyPositionChanged() {
        val percent = BubbleSurfaceGeometry.positionPercent(params.x, params.y, range())
        rememberFloatingPosition()
        positionListener?.onPositionChanged(landscape, percent.x, percent.y, state.dockedEdge)
    }

    /** 气泡窗口的逻辑边界：避让输入法期间报告避让前的位置。 */
    fun getWindowBounds(): Rect {
        val logicalY = if (state.imeAvoiding) state.imeRestoreY else params.y
        return Rect(
            params.x, logicalY,
            params.x + state.viewSize, logicalY + state.viewSize,
        )
    }

    /** 可见主体气泡的边界（不含浮层的透明内边距）。 */
    fun getCoreBounds(): Rect {
        val radius = Math.round(dp(BubbleGeometry.CORE_RADIUS_DP) * state.bubbleScale)
        val centerX = params.x + state.viewSize / 2
        val centerY = params.y + state.viewSize / 2
        return Rect(
            centerX - radius, centerY - radius,
            centerX + radius, centerY + radius,
        )
    }

    private fun dp(value: Float): Int = BubbleSurfaceGeometry.dpToPx(value, density())
}
