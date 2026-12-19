package io.github.hoerire.free.platform.coloros

import android.content.Context
import android.graphics.PixelFormat
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.runtime.OemReflection
/**
 * 菜单浮层的窗口参数：主窗口与内建「更多」面板窗口的 LayoutParams，以及背景模糊的反射入口。
 *
 * 只生成参数并调用 LayoutParams 的隐藏接口，不持有窗口；
 * 窗口的创建、更新与移除在 [ColorOsFreeformOverlayHost]。
 *
 * @param isInputMethodVisible 输入法此刻是否可见；决定浮层挂在哪一层。
 */
internal class ColorOsFreeformOverlayWindow(
    private val context: Context,
    private val logger: (priority: Int, code: String, throwable: Throwable?) -> Unit,
    private val currentSettings: () -> ModuleSettingsSnapshot,
    private val isInputMethodVisible: () -> Boolean,
) {
    /** 设置快照与协调器共用：每次读取都取最新值。 */
    private val lastSettings: ModuleSettingsSnapshot get() = currentSettings()
    /** 模糊接口取不到只记一次：每次呼出都记会把日志刷满。 */
    private var blurUnavailableLogged = false

    /**
     * 内建「更多」面板的窗口参数。
     *
     * 与菜单主窗口的唯一区别是**可触摸**。回退到内建面板时系统侧边栏未接收输入事件，
     * 如果窗口还带 FLAG_NOT_TOUCHABLE、触摸层又被摘掉，面板就收不到任何点击，
     * 下一次按下会被 monitor 当成"点空白"直接把它关掉
     * 同时去掉 FLAG_NOT_FOCUSABLE，让返回键能关闭面板。
     */
    internal fun createPanelParams(type: Int): WindowManager.LayoutParams {
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            type,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.FILL
            // 主动申请高刷：菜单展开/收起、选中与流光都是逐帧动画，
            // 不声明时 WMS 会按内容省电策略压低到 120 甚至 60。
            preferredRefreshRate = PREFERRED_REFRESH_RATE
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            setFitInsetsTypes(0)
            windowAnimations = 0
            title = "FreeCornerOverlay"
        }
    }

    /**
     * 菜单主窗口的参数：只负责「画」，一律不接收触摸。
     *
     * 触摸由另建的 [CornerTouchRegionView] 接住——它覆盖整屏（底部手势条除外），
     * 所以菜单打开期间点击/滑动不会落到下层应用；菜单之外按下即关闭。
     * 主窗口自身带 FLAG_NOT_TOUCHABLE，因此不消耗系统的窗口内触摸判据。
     */
    internal fun createOverlayParams(
        type: Int,
        blurRadiusPx: Int = NO_OVERLAY_BLUR,
    ): WindowManager.LayoutParams {
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            type,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.FILL
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            setFitInsetsTypes(0)
            windowAnimations = 0
            title = "FreeCornerOverlay"
            // 压暗由 Compose 那一层绘制（遮罩浓度可调），窗口本身不参与调暗。
            // 模糊是另一档开关：只有开启「系统模糊」才把半径交给系统合成；关闭时窗口表面完全透明。
            // 允许以 0 半径挂上标记：模糊随菜单淡入，窗口创建时先不给半径，
            // 由 [ColorOsFreeformOverlayHost.rampOverlayBlur] 逐帧拉开。
            if (blurRadiusPx >= 0) applyBlurBehind(blurRadiusPx)
        }
    }

    /**
     * 给浮层窗口挂上系统的背景模糊。
     *
     * 走窗口自带的那一档（[FLAG_BLUR_BEHIND] + LayoutParams#setBlurBehindRadius）：
     * WindowManagerService 把半径写进窗口表面的 SurfaceControl，由 SurfaceFlinger 合成时
     * 模糊窗口下方的内容，和系统面板同一套实现，模块不自己画近似磨砂。
     */
    internal fun WindowManager.LayoutParams.applyBlurBehind(radiusPx: Int) {
        if (!applyBlurRadius(radiusPx)) return
        flags = flags or FLAG_BLUR_BEHIND
    }

    /**
     * 反射设置窗口的模糊半径；接口缺失时只提示一次并返回 false。
     *
     * `setBlurBehindRadius` 是隐藏 API，两处调用（创建窗口、逐帧渐变）共用这一份查找，
     * 避免同一接口在两处写法不一致。
     */
    internal fun WindowManager.LayoutParams.applyBlurRadius(radiusPx: Int): Boolean {
        val setter = OemReflection.findMethod(javaClass, "setBlurBehindRadius", Integer.TYPE)
        if (setter == null) {
            if (!blurUnavailableLogged) {
                blurUnavailableLogged = true
                logger(Log.WARN, "SYSTEM_OVERLAY_BLUR_UNAVAILABLE", null)
            }
            return false
        }
        return runCatching { setter.invoke(this, radiusPx) }.isSuccess
    }

    /** 模糊半径按 dp 折算：与系统面板的模糊在同一量级，不同密度下观感一致。 */
    internal fun overlayBlurRadiusPx(level: Int): Int =
        (ModulePreferences.backdropBlurDp(level) * context.resources.displayMetrics.density).toInt()

    /**
     * 浮层该挂哪一层。
     *
     * 输入法真的在屏上时用输入法对话框层（压在键盘之上，否则键盘会盖住菜单）；
     * 其余时候一律用普通悬浮层——输入法层会随键盘退场一起被隐藏/动画，
     * 键盘刚收起的那几百毫秒里浮层即使已经画出来也看不见。
     */
    internal fun overlayTypeForCurrentIme(): Int =
        if (runCatching { isInputMethodVisible() }.getOrDefault(false)) {
            OVERLAY_WINDOW_TYPE
        } else {
            FALLBACK_OVERLAY_TYPE
        }


    /** 给窗口参数设置模糊半径；接口缺失时只提示一次并返回 false。 */
    internal fun setBlurRadius(params: WindowManager.LayoutParams, radiusPx: Int): Boolean =
        params.applyBlurRadius(radiusPx)
    

    companion object {
        // 窗口层级取值：APPLICATION_OVERLAY=111000，INPUT_METHOD=131000。
        // 用 APPLICATION_OVERLAY 时键盘一弹出就盖住菜单，故选输入法对话框层（141000），
        // 只压在键盘之上，仍低于状态栏等更高层系统窗口。被系统拒绝时回落到 APPLICATION_OVERLAY。
        /**
         * 输入法对话框层的窗口类型：压在其它窗口与键盘之上。
         *
         * 只在输入法真的可见时使用（见 [overlayTypeForCurrentIme]）：键盘退场期间这一层
         * 会随之隐藏，浮层出现「已绘制但不可见」的空窗期。
         *
         * 呼出时"画面向屏幕内滑一下又滑回去"是窗口自身的进入动画，不是 IME 区域变化，
         * 由 [createOverlayParams] 里的 windowAnimations = 0 关闭，与这个类型无关。
         */
        const val OVERLAY_WINDOW_TYPE = WindowManager.LayoutParams.TYPE_INPUT_METHOD_DIALOG
        const val FALLBACK_OVERLAY_TYPE = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        /** `WindowManager.LayoutParams.FLAG_BLUR_BEHIND`；隐藏常量，值为 0x4。 */
        const val FLAG_BLUR_BEHIND = 0x00000004
        /** [createOverlayParams] 的「不挂模糊」取值：>= 0 表示要挂，0 表示先挂标记但不给半径。 */
        const val NO_OVERLAY_BLUR = -1
        /** 浮层窗口申请的刷新率：165Hz 屏上直接跑满，其它屏由系统取最接近的一档。 */
        const val PREFERRED_REFRESH_RATE = 165f
    }
}
