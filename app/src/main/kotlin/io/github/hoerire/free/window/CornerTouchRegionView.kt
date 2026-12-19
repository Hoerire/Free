package io.github.hoerire.free.window

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager

/**
 * 只用来"接住"触摸的透明窗口。
 *
 * 主窗口 [CornerRadialOverlayView] 现在是 FLAG_NOT_TOUCHABLE，只负责画；点选必须有人接，
 * 于是单独开这一个窗口：**覆盖整屏，只让出底部手势条**。菜单激活后整屏都属于模块——
 * 落在菜单上选格，落在菜单之外关闭菜单，都不会再穿透到下层应用。
 *
 * 不用 touchableRegion 裁主窗口的原因：两个成员都是 @hide，反射赋值不生效
 * （final 字段 + 系统侧不重算），所以直接用窗口尺寸来表达可触摸范围。
 *
 * 这个 View 不绘制任何东西，只把触摸坐标转成屏幕坐标回调出去。
 */
@SuppressLint("ViewConstructor")
internal class CornerTouchRegionView(
    context: Context,
    private val onTouch: (event: MotionEvent, screenOffsetY: Int) -> Unit,
    /** 收到返回键：返回 true 表示已经处理（宿主收起菜单）。 */
    private val onBackPressed: () -> Boolean = { false },
) : View(context) {
    var screenOffsetY: Int = 0

    override fun onTouchEvent(event: MotionEvent): Boolean {
        onTouch(event, screenOffsetY)
        return true
    }

    /**
     * 返回键：只有「保持挂起」时这个窗口才是可聚焦的，键盘事件也只在这种状态下才会送到这里。
     *
     * ACTION_DOWN 先吞掉，抬手时再真正处理一次，避免一次按键触发两次收起；
     * 与「更多」面板（[io.github.hoerire.free.platform.coloros.ColorOsAllAppsWindow]）同一套写法。
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_UP) return onBackPressed()
        return true
    }

    companion object {
        /** 菜单整体落在屏幕下方这一块之内；只用于几何计算，与触摸窗口大小无关。 */
        const val HEIGHT_FRACTION = 0.5f

        /**
         * 创建这个触摸窗口的布局参数：从屏幕顶部一直到手势条上沿。
         *
         * 菜单一旦激活就等于进入模态：屏幕上的触摸先由模块接住，
         *   - 落在菜单上 → 选格；
         *   - 落在菜单之外 → 关闭菜单（见 [ColorOsFreeformGestureSession.handleTouchRegionEvent]），
         *     **不再落到下层应用**（只盖下半屏时，点上半屏会把点击/tap 送给应用）。
         * 底部手势条仍然让给系统，从底部上滑回桌面/进多任务照常可用。
         */
        fun layoutParams(
            context: Context,
            type: Int,
            gestureInsetPx: Int,
            focusable: Boolean = false,
        ): WindowManager.LayoutParams {
            val metrics = context.resources.displayMetrics
            val height = (metrics.heightPixels - gestureInsetPx).coerceAtLeast(1)
            // 可聚焦的窗口才收得到按键：保持挂起时返回键必须能把菜单收起，
            // 手势进行中则保持不可聚焦——那时手指还按着，抢焦点会打断正在用的输入法。
            val focusFlags =
                if (focusable) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            return WindowManager.LayoutParams(
                metrics.widthPixels,
                height,
                type,
                focusFlags or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSPARENT,
            ).apply {
                gravity = Gravity.TOP
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                setFitInsetsTypes(0)
                title = "FreeCornerTouch"
            }
        }
    }
}
