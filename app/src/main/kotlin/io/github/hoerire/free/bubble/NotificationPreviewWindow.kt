package io.github.hoerire.free.bubble

import android.content.Context
import android.content.res.Resources
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import io.github.hoerire.free.logic.BubbleSurfaceGeometry
import io.github.hoerire.free.logic.NotificationPreviewMetrics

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
