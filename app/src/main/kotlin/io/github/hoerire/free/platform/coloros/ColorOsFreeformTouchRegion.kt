package io.github.hoerire.free.platform.coloros

import io.github.hoerire.free.logic.FreeformOverlayGeometry
import android.content.Context
import android.util.Log
import android.view.MotionEvent
import android.view.WindowManager
import io.github.hoerire.free.window.CornerRadialOverlayView
import io.github.hoerire.free.window.CornerTouchRegionView
/**
 * 触摸窗口：菜单激活后覆盖整屏（底部手势条除外）接住触摸。
 *
 * 主窗口只负责绘制且不可触摸，点选与点空白关闭都由这一层转交；
 * 「更多」面板打开期间必须摘掉它，否则面板与工具的点击会被截获。
 *
 * @param currentOverlay 当前菜单浮层；由浮层宿主持有，这里只读。
 * @param onTouch 触摸事件与窗口的屏幕坐标偏移，交给菜单做命中判定。
 * @param onBackPressed 返回键是否已由菜单处理；菜单不存在时返回 false。
 */
internal class ColorOsFreeformTouchRegion(
    private val context: Context,
    private val windowManager: WindowManager,
    private val logger: (priority: Int, code: String, throwable: Throwable?) -> Unit,
    private val trace: (String) -> Unit,
    private val currentOverlay: () -> CornerRadialOverlayView?,
    private val onTouch: (event: MotionEvent, offsetY: Int) -> Unit,
    private val onBackPressed: () -> Boolean,
) {
    /** 当前菜单浮层：与浮层宿主是同一个实例。 */
    private val overlay: CornerRadialOverlayView? get() = currentOverlay()
    /** 只负责接触摸的小窗口；主窗口 FLAG_NOT_TOUCHABLE，点选靠它。 */
    private var touchRegion: CornerTouchRegionView? = null

    /**
     * 底部手势区的高度（像素）。
     *
     * 保持挂起的浮层要把这一条让给系统，否则从底部上滑会被窗口拦截。
     * 优先读系统 navigation_bar_height（手势导航下就是那条手势区），读不到才用兜底值；
     * 再补一点余量，盖住系统实际判定的吸附边界。
     */
    internal fun bottomGestureInsetPx(metrics: android.util.DisplayMetrics): Int {
        val resources = context.resources
        val identifier = resources.getIdentifier("navigation_bar_height", "dimen", "android")
        val systemHeight =
            if (identifier > 0) {
                runCatching { resources.getDimensionPixelSize(identifier) }.getOrDefault(0)
            } else {
                0
            }
        return FreeformOverlayGeometry.bottomGestureInsetPx(systemHeight, metrics.density)
    }

    /**
     * 挂上"接住触摸"的窗口：覆盖整屏，底部让出手势条。
     *
     * 菜单激活之后屏幕上的触摸一律先由模块接住：落在菜单上选格，落在菜单之外则是
     * 「点空白关闭」。只盖下半屏会让上半屏的触摸直接落到下面的应用（点进按钮、
     * 拖动列表），表现为"划着划着划到下层应用"。
     */
    internal fun attach(type: Int, focusable: Boolean) {
        detach()
        val metrics = context.resources.displayMetrics
        val inset = bottomGestureInsetPx(metrics)
        val params =
            CornerTouchRegionView.layoutParams(
                context = context,
                type = type,
                gestureInsetPx = inset,
                focusable = focusable,
            )
        val view =
            CornerTouchRegionView(
                context = context,
                onTouch = onTouch,
                onBackPressed = onBackPressed,
            )
        // 窗口贴顶摆放，屏幕坐标偏移为 0。
        view.screenOffsetY = 0
        try {
            windowManager.addView(view, params)
            touchRegion = view
            trace("SYSTEM_TOUCH_REGION_ATTACHED_H" + params.height)
        } catch (caught: RuntimeException) {
            logger(Log.WARN, "SYSTEM_TOUCH_REGION_FAILED", caught)
        }
    }

    /** 摘掉触摸窗口；与主窗口同生共死。 */
    internal fun detach() {
        val view = touchRegion ?: return
        touchRegion = null
        try {
            windowManager.removeViewImmediate(view)
        } catch (_: IllegalArgumentException) {
            // 已被系统移除。
        } catch (caught: RuntimeException) {
            logger(Log.WARN, "SYSTEM_TOUCH_REGION_REMOVE_FAILED", caught)
        }
    }


    /** 底部手势区的高度（像素）；菜单之外的按下是否关闭菜单由它划界。 */
    internal fun gestureInsetPx(): Int = bottomGestureInsetPx(context.resources.displayMetrics)
}
