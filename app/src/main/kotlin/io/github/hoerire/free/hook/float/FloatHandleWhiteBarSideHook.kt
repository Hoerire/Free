package io.github.hoerire.free.hook.float

import android.content.Context
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.logic.window.FloatHandleWhiteBarRules
import io.github.hoerire.free.logic.window.FloatHandleWhiteBarSideRules
import io.github.hoerire.free.platform.coloros.core.ColorOsPlatform
import io.github.hoerire.free.runtime.OemClasses
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.runtime.ProcessConfiguration

/**
 * 贴边白条「左右拖动换边」：贴边白条开启时，横向拖动白条即可把它换到另一侧。
 *
 * 宿主行为（ColorOS 17 的 FloatHandleView）：
 * - 半隐藏态（mode 4）下，白条容器只有 4dp 宽，竖向滚动由 doScrollHandleView 处理；
 *   横向位移被厂商的 SCROLL_MIN_ANGEL 判为「向内拉」，mScrollState 被置 0，整段手势作废；
 * - 长按拖动虽然能换边，但不是本需求要的「左右拖动」：要先长按 400ms，手感也不是跟手。
 *
 * 本钩子只在 [whiteBarActive]（ColorOS 17+ 且「贴边白条」开关打开）时生效：
 * 1. doScrollHandleView：累计横向位移达到 [FloatHandleWhiteBarSideRules.START_DISTANCE_DP]
 *    且横向为主时，由模块改写容器 translationX（跟手）；同一次移动的调用不再走厂商的竖向滚动块；
 * 2. onFling：横向拖动完成后 GestureDetector 会把快速滑动当 fling（单个浮标会直接打开应用），
 *    这里在同样的条件下放行 false，避免换边拖动误触打开应用；
 * 3. createFloatHandleInfo：新生成浮标时按持久化侧覆盖 info.side —— 跨重启仍回到上次拖到的侧；
 *    侧别在拖动跨过屏幕中线时写入 Settings.Global（沿用 KEY_PRE_SLEEP_ARMED 的先例）。
 *
 * 拖动结束后的吸附沿用宿主自己的流程：ACTION_UP 的 updateFloatHandlePosition 用
 * translationX < screenWidth/2 判侧（setCurrentSide → updateAllInfoSIde），随后
 * showFloatHandleViewWithAnim(4) → computeCurrentPosition(4) 由 WhiteBar 钩子给出距边 8dp 的
 * 白条位置，spring 动画负责吸附。侧别变了还要把图标列表的 start margin 改成新侧的值
 * （镜像系统 onLongPressUpAnimEnd 做的两行），否则多图标展开时图标位置仍按旧侧。
 */
internal class FloatHandleWhiteBarSideHook(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    private val host = FloatHandleWhiteBarHost()
    private val metrics = FloatHandleWhiteBarMetrics()

    /** 本次手势是否由本钩子做过横向拖动（ACTION_UP/CANCEL 后据此吸附回边缘并清掉）。 */
    private val dragged = java.util.WeakHashMap<Any, Boolean>()

    private val density: Float
        get() = android.content.res.Resources.getSystem().displayMetrics.density

    @Volatile
    private var cachedContext: Context? = null

    /** 与 FloatHandleWhiteBarHook.whiteBarActive 同口径：ColorOS 17+ 且贴边白条开关打开。 */
    private fun whiteBarActive(): Boolean =
        ColorOsPlatform.isColorOs17OrNewer && configuration.snapshot.floatHandleWhiteBarActive

    /** 白条态（半隐藏态）且没有进入长按拖动：只有这时才由本钩子接管横向拖动。 */
    private fun canDrag(view: Any): Boolean {
        if (host.currentMode(view) != FloatHandleWhiteBarRules.MODE_HALF || host.isDragging(view)) {
            return false
        }
        // 与厂商 doScrollHandleView 开头的守卫一致：不可见或本次点击被屏蔽时不接管。
        val alpha = OemReflection.callNoArg(view, "getAlpha") as? Float
        if (alpha != null && alpha == 0f) return false
        val skip = OemReflection.readField(view, "mSkipClickFlag") as? Int
        if (skip != null && skip != 0) return false
        return true
    }

    fun install(classLoader: ClassLoader) {
        if (!ColorOsPlatform.isColorOs17OrNewer) {
            ModuleLog.info("FLOAT_WHITE_BAR_SIDE_SKIPPED_UNSUPPORTED_ROM")
            return
        }
        val viewType = OemReflection.loadOrNull(classLoader, FLOAT_HANDLE_VIEW_CLASS)
        val controllerType = OemReflection.loadOrNull(classLoader, OemClasses.FLOAT_HANDLE_CONTROLLER)
        if (viewType == null) {
            ModuleLog.warn("FLOAT_WHITE_BAR_SIDE_NO_VIEW", null)
        }
        if (controllerType == null) {
            ModuleLog.warn("FLOAT_WHITE_BAR_SIDE_NO_CONTROLLER", null)
        }
        val installed =
            hookScrollDrag(viewType) +
                hookFling(viewType) +
                hookTouchEnd(viewType) +
                hookCreateInfo(controllerType)
        if (installed == 0) {
            ModuleLog.warn("FLOAT_WHITE_BAR_SIDE_NO_HOOK", null)
        } else {
            ModuleLog.install("FLOAT_WHITE_BAR_SIDE_INSTALLED_" + installed)
        }
    }

    /**
     * 横向拖动入口：命中时返回 true（不再调用厂商 doScrollHandleView），由 dragBy 跟手改写 x。
     * 不命中时原样 proceed，系统的竖向滚动与白条的竖向滑动逻辑完全不受影响。
     */
    private fun hookScrollDrag(type: Class<*>?): Int {
        if (type == null) return 0
        val method = OemReflection.findMethodByArity(type, "doScrollHandleView", 4) ?: run {
            ModuleLog.warn("FLOAT_WHITE_BAR_SIDE_NO_SCROLL", null)
            return 0
        }
        return runCatching {
            method.apply { isAccessible = true }
            module.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.system.float_white_bar.side.scroll")
                .intercept { hookCall ->
                    val view = hookCall.thisObject
                    if (view != null && whiteBarActive() && canDrag(view)) {
                        val dx = hookCall.getArg(2) as? Float ?: 0f
                        val dy = hookCall.getArg(3) as? Float ?: 0f
                        if (FloatHandleWhiteBarSideRules.isHorizontalDrag(dx, dy, density)) {
                            val handled = runCatching { dragBy(hookCall, view, dx) }
                                .onFailure { ModuleLog.warn("FLOAT_WHITE_BAR_SIDE_DRAG_FAILED", it) }
                                .getOrDefault(false)
                            if (handled) return@intercept true
                        }
                    }
                    hookCall.proceed()
                }
            1
        }.getOrElse {
            ModuleLog.warn("FLOAT_WHITE_BAR_SIDE_SCROLL_HOOK_FAILED", it)
            0
        }
    }

    /**
     * 跟手改 x：startX 取 ACTION_DOWN 时记下的容器位置 + 累计横向位移，夹在屏幕内。
     * 同时调宿主自己的 updateFloatHandlePosition 同步 mCurrentSide / mRememberPoint / scaleY；
     * 侧别变化时补图标列表 start margin 与持久化。
     */
    private fun dragBy(chain: XposedInterface.Chain, view: Any, dx: Float): Boolean {
        val container = host.containerOf(view) as? View ?: return false
        val screenWidth = host.screenWidthPx(view) ?: return false
        val startX = (OemReflection.readField(view, "mLastDownWindowLayoutParamsX") as? Int)?.toFloat()
            ?: return false
        val x = FloatHandleWhiteBarSideRules.dragTranslationX(startX, dx, screenWidth, metrics.barWidthPx)
        if (container.translationX != x) container.translationX = x
        val previousSide = host.sideOf(view)
        OemReflection.call(view, "updateFloatHandlePosition", x.toInt(), container.translationY.toInt())
        val newSide = host.sideOf(view)
        if (newSide != previousSide) {
            runCatching { applySideVisuals(view, newSide) }
                .onFailure { ModuleLog.warn("FLOAT_WHITE_BAR_SIDE_VISUAL_FAILED", it) }
            persistSide(newSide)
        }
        dragged[view] = true
        return true
    }

    /**
     * 手势结束（ACTION_UP/CANCEL）后把白条吸附回当前侧的 8dp 位置。
     *
     * 拖动过程中调用 updateFloatHandlePosition 已把侧别切好，但系统自己的 showFloatHandleViewWithAnim(4)
     * 在「当前就是半隐藏态」时不会重启吸附动画（checkStateBeforeNextAction 直接返回 false），
     * 所以松手时白条会停在手指松开的位置。这里主动走一次系统同一个动画入口把 x 弹回 restX。
     */
    private fun hookTouchEnd(type: Class<*>?): Int {
        if (type == null) return 0
        val method = OemReflection.findMethodByArity(type, "onTouch", 2) ?: run {
            ModuleLog.warn("FLOAT_WHITE_BAR_SIDE_NO_TOUCH", null)
            return 0
        }
        return runCatching {
            method.apply { isAccessible = true }
            module.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.system.float_white_bar.side.touch")
                .intercept { hookCall ->
                    val result = hookCall.proceed()
                    val view = hookCall.thisObject
                    val event = hookCall.getArg(1) as? MotionEvent
                    if (view != null && event != null) {
                        val action = event.actionMasked
                        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                            runCatching { finishDrag(view) }
                                .onFailure { ModuleLog.warn("FLOAT_WHITE_BAR_SIDE_FINISH_FAILED", it) }
                        }
                    }
                    result
                }
            1
        }.getOrElse {
            ModuleLog.warn("FLOAT_WHITE_BAR_SIDE_TOUCH_HOOK_FAILED", it)
            0
        }
    }

    private fun finishDrag(view: Any) {
        if (dragged.remove(view) != true) return
        if (!whiteBarActive() || host.currentMode(view) != FloatHandleWhiteBarRules.MODE_HALF) return
        val container = host.containerOf(view) as? View ?: return
        val screenWidth = host.screenWidthPx(view) ?: return
        val restX = metrics.restTranslationX(host.sideOf(view), screenWidth)
        if (container.translationX == restX) return
        // 走系统同一个 spring 动画入口：animateToNewMode(4) → computeCurrentPosition(4)
        // 由 WhiteBar 钩子给出距边 8dp 的 restX 并吸附；入口缺失时直接落到 restX 兜底。
        val animated = runCatching {
            val method = OemReflection.findMethodByArity(view.javaClass, "startSwitchModeAnimation", 3)
                ?: return@runCatching false
            method.apply { isAccessible = true }
            method.invoke(view, 4, 4, null)
            true
        }.getOrDefault(false)
        if (!animated) container.translationX = restX
    }

    /**
     * 侧别变了之后把图标列表的 start margin 换成新侧的值（镜像 onLongPressUpAnimEnd 的两行）。
     * 贴边白条态下图标 alpha 为 0、看不出来；但点开多个图标列表时用同一份布局参数，不改会偏在旧侧。
     */
    private fun applySideVisuals(view: Any, side: Int) {
        val lp =
            OemReflection.readField(view, "mIconContainerLayoutParams") as? FrameLayout.LayoutParams
                ?: return
        val margin =
            OemReflection.call(host.controllerOf(view), "getHandleViewIconMarginStart", side) as? Int
                ?: return
        lp.gravity = Gravity.START or Gravity.CENTER_VERTICAL
        lp.setMarginStart(margin)
        val list = OemReflection.readField(view, "mFloatIconListAnimationLayout") as? View ?: return
        list.layoutParams = lp
    }

    /**
     * 横向快速滑动会被 GestureDetector 判成 fling，单个浮标时直接打开应用。
     * 白条态且位移符合横向拖动规则时返回 false（不执行 fling 原逻辑）；其余照常 proceed。
     */
    private fun hookFling(type: Class<*>?): Int {
        if (type == null) return 0
        val method = OemReflection.findMethodByArity(type, "onFling", 4) ?: run {
            ModuleLog.warn("FLOAT_WHITE_BAR_SIDE_NO_FLING", null)
            return 0
        }
        return runCatching {
            method.apply { isAccessible = true }
            module.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.system.float_white_bar.side.fling")
                .intercept { hookCall ->
                    val view = hookCall.thisObject
                    if (view != null && whiteBarActive() && canDrag(view)) {
                        val down = hookCall.getArg(0) as? MotionEvent
                        val move = hookCall.getArg(1) as? MotionEvent
                        if (down != null && move != null &&
                            FloatHandleWhiteBarSideRules.isHorizontalDrag(
                                move.rawX - down.rawX,
                                move.rawY - down.rawY,
                                density,
                            )
                        ) {
                            return@intercept false
                        }
                    }
                    hookCall.proceed()
                }
            1
        }.getOrElse {
            ModuleLog.warn("FLOAT_WHITE_BAR_SIDE_FLING_HOOK_FAILED", it)
            0
        }
    }

    /**
     * 新生成贴边浮标（createFloatHandleInfo）后按持久化侧覆盖 info.side。
     * 只在白条生效时覆盖：白条关闭时保持系统默认；值缺省（未拖动过）时不干预。
     */
    private fun hookCreateInfo(type: Class<*>?): Int {
        if (type == null) return 0
        val method = OemReflection.findMethodByArity(type, "createFloatHandleInfo", 4) ?: run {
            ModuleLog.warn("FLOAT_WHITE_BAR_SIDE_NO_CREATE", null)
            return 0
        }
        return runCatching {
            method.apply { isAccessible = true }
            module.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.system.float_white_bar.side.create")
                .intercept { hookCall ->
                    val result = hookCall.proceed()
                    if (result != null && whiteBarActive()) {
                        runCatching { applyStoredSide(result) }
                            .onFailure { ModuleLog.warn("FLOAT_WHITE_BAR_SIDE_APPLY_FAILED", it) }
                    }
                    result
                }
            1
        }.getOrElse {
            ModuleLog.warn("FLOAT_WHITE_BAR_SIDE_CREATE_HOOK_FAILED", it)
            0
        }
    }

    private fun applyStoredSide(info: Any) {
        val side = readStoredSide() ?: return
        val current =
            (OemReflection.call(info, "getSide") as? Int)
                ?: (OemReflection.readField(info, "side") as? Int)
        if (current == side) return
        val written = OemReflection.writeField(info, "side", side)
        if (!written) OemReflection.call(info, "setSide", side)
        ModuleLog.infoRepeatable("FLOAT_WHITE_BAR_SIDE_APPLY_" + side)
    }

    private fun context(): Context? =
        cachedContext ?: OemReflection.systemContext()?.also { cachedContext = it }

    private fun readStoredSide(): Int? {
        val context = context() ?: return null
        val raw =
            runCatching {
                Settings.Global.getInt(
                    context.contentResolver,
                    ModulePreferences.KEY_FLOAT_HANDLE_WHITE_BAR_SIDE,
                    -1,
                )
            }.getOrNull() ?: return null
        return FloatHandleWhiteBarSideRules.parseStoredSide(raw)
    }

    private fun persistSide(side: Int) {
        val context = context() ?: return
        runCatching {
            val current =
                Settings.Global.getInt(
                    context.contentResolver,
                    ModulePreferences.KEY_FLOAT_HANDLE_WHITE_BAR_SIDE,
                    -1,
                )
            if (current != side) {
                Settings.Global.putInt(
                    context.contentResolver,
                    ModulePreferences.KEY_FLOAT_HANDLE_WHITE_BAR_SIDE,
                    side,
                )
                ModuleLog.infoRepeatable("FLOAT_WHITE_BAR_SIDE_SAVED_" + side)
            }
        }.onFailure { ModuleLog.warn("FLOAT_WHITE_BAR_SIDE_SAVE_FAILED", it) }
    }

    private companion object {
        const val FLOAT_HANDLE_VIEW_CLASS = "com.android.server.wm.floathandle.FloatHandleView"
    }
}
