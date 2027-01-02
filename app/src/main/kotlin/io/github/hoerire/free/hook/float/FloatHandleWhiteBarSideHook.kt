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
import io.github.hoerire.free.logic.window.FloatHandleWhiteBarSideRules.Drag
import io.github.hoerire.free.logic.window.FloatHandleWhiteBarSideRules.Phase
import io.github.hoerire.free.platform.coloros.core.ColorOsPlatform
import io.github.hoerire.free.runtime.OemClasses
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.runtime.ProcessConfiguration
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** 只匹配可消费的实例签名。doScrollHandleView 的前两项不读，不能据此猜某个重载。 */
internal object WhiteBarSideMethods {
    private fun instance(method: Method): Boolean =
        !Modifier.isStatic(method.modifiers) && !Modifier.isAbstract(method.modifiers) && !method.isBridge

    fun scroll(type: Class<*>): Method? = runCatching {
        FloatKeepAliveReflection.declaredMethodsNamed(type, "doScrollHandleView").singleOrNull { method ->
            val args = method.parameterTypes
            instance(method) && args.size == 4 && args[2] == Float::class.javaPrimitiveType &&
                args[3] == Float::class.javaPrimitiveType &&
                (method.returnType == Void.TYPE || method.returnType == Boolean::class.javaPrimitiveType)
        }
    }.getOrNull()

    fun listener(type: Class<*>, name: String, vararg args: Class<*>): Method? = runCatching {
        OemReflection.findMethod(type, name, *args)?.takeIf {
            instance(it) && it.returnType == Boolean::class.javaPrimitiveType
        }
    }.getOrNull()

    /** void 的成功返回值也是 null；不能用吞异常的 call 判断是否接管。 */
    fun update(view: Any, x: Int, y: Int): Boolean = runCatching {
        val int = Int::class.javaPrimitiveType!!
        val method = OemReflection.findMethod(view.javaClass, "updateFloatHandlePosition", int, int)
            ?: return@runCatching false
        if (!instance(method)) return@runCatching false
        when (method.returnType) {
            Void.TYPE -> {
                method.invoke(view, x, y)
                true
            }
            Boolean::class.javaPrimitiveType -> method.invoke(view, x, y) == true
            else -> false
        }
    }.getOrDefault(false)
}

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
 *    仅在本流成功接管且仍在分发 UP 时拦截，折返不再按净位移重新判定；
 * 3. createFloatHandleInfo：独立恢复已保存侧。MOVE 仅预览，正常松手后按宿主最终侧写一次。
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

    private val gestures = FloatHandleWhiteBarSideRules.Gestures()
    @Volatile private var ready = false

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
        val scroll = hookScrollDrag(viewType)
        val touch = hookTouchEnd(viewType)
        val fling = hookFling(viewType)
        ready = FloatHandleWhiteBarSideRules.hooksReady(scroll, touch, fling)
        val installed = scroll + touch + fling + hookCreateInfo(controllerType)
        if (installed == 0) {
            ModuleLog.warn("FLOAT_WHITE_BAR_SIDE_NO_HOOK", null)
        } else {
            ModuleLog.install("FLOAT_WHITE_BAR_SIDE_INSTALLED_" + installed)
        }
    }

    /**
     * 横向拖动入口：接管时不再调用厂商 doScrollHandleView，由 dragBy 跟手改写 x。
     * 不命中时原样 proceed，系统的竖向滚动与白条的竖向滑动逻辑完全不受影响。
     */
    private fun hookScrollDrag(type: Class<*>?): Int {
        if (type == null) return 0
        val method = WhiteBarSideMethods.scroll(type) ?: run {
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
                    if (ready && view != null && whiteBarActive()) {
                        val dx = hookCall.getArg(2) as? Float
                        val dy = hookCall.getArg(3) as? Float
                        val handled = dx != null && dy != null && gestures.move(view, dx, dy, density) { drag ->
                            runCatching { dragBy(view, dx, drag) }
                                .onFailure { ModuleLog.warn("FLOAT_WHITE_BAR_SIDE_DRAG_FAILED", it) }
                                .getOrNull()
                        }
                        if (handled) return@intercept if (method.returnType == Void.TYPE) null else true
                    }
                    hookCall.proceed()
                }
            1
        }.getOrElse {
            ModuleLog.warn("FLOAT_WHITE_BAR_SIDE_SCROLL_HOOK_FAILED", it)
            0
        }
    }

    private fun side(view: Any): Int? =
        FloatHandleWhiteBarSideRules.parseStoredSide(OemReflection.readField(view, "mCurrentSide") as? Int)

    /** 起步失败不占用手势，也不留下预览位移；侧别只读宿主确认值。 */
    private fun dragBy(view: Any, dx: Float, drag: Drag?): Drag? {
        if (!canDrag(view)) return null
        val container = host.containerOf(view) ?: return null
        val width = host.screenWidthPx(view) ?: return null
        if (drag != null && drag.width != width) return null
        val startX = (OemReflection.readField(view, "mLastDownWindowLayoutParamsX") as? Int)?.toFloat()
            ?: return null
        val previousSide = side(view) ?: return null
        val previousX = container.translationX
        val x = FloatHandleWhiteBarSideRules.dragTranslationX(startX, dx, width, metrics.barWidthPx)
        if (previousX != x) container.translationX = x
        val y = container.translationY.toInt()
        val newSide = if (WhiteBarSideMethods.update(view, x.toInt(), y)) side(view) else null
        if (newSide == null) {
            container.translationX = previousX
            if (drag == null && side(view) != previousSide) {
                WhiteBarSideMethods.update(view, previousX.toInt(), y)
                updateVisuals(view, previousSide)
            }
            return null
        }
        if (newSide != previousSide) updateVisuals(view, newSide)
        return drag ?: Drag(previousSide, width)
    }

    private fun updateVisuals(view: Any, side: Int) {
        runCatching { applySideVisuals(view, side) }
            .onFailure { ModuleLog.warn("FLOAT_WHITE_BAR_SIDE_VISUAL_FAILED", it) }
    }

    /** 包住原生分发：原生 UP 内的同步 fling 返回之后，才结算并移除本流。 */
    private fun hookTouchEnd(type: Class<*>?): Int {
        if (type == null) return 0
        val method = WhiteBarSideMethods.listener(type, "onTouch", View::class.java, MotionEvent::class.java) ?: run {
            ModuleLog.warn("FLOAT_WHITE_BAR_SIDE_NO_TOUCH", null)
            return 0
        }
        return runCatching {
            method.apply { isAccessible = true }
            module.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.system.float_white_bar.side.touch")
                .intercept { hookCall ->
                    val view = hookCall.thisObject
                    val event = hookCall.getArg(1) as? MotionEvent
                    if (!ready || view == null || event == null) return@intercept hookCall.proceed()
                    if (!whiteBarActive()) {
                        gestures.discard(view)
                        return@intercept hookCall.proceed()
                    }
                    val phase = when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> Phase.DOWN
                        MotionEvent.ACTION_MOVE -> Phase.MOVE
                        MotionEvent.ACTION_UP -> Phase.UP
                        MotionEvent.ACTION_CANCEL -> Phase.CANCEL
                        else -> Phase.OTHER
                    }
                    gestures.dispatch(
                        view, event.downTime, phase,
                        finish = { drag, cancelled -> finishSafely(view, drag, cancelled) },
                    ) { hookCall.proceed() }
                }
            1
        }.getOrElse {
            ModuleLog.warn("FLOAT_WHITE_BAR_SIDE_TOUCH_HOOK_FAILED", it)
            0
        }
    }

    private fun finishSafely(view: Any, drag: Drag, cancelled: Boolean) {
        runCatching { finishDrag(view, drag, cancelled) }
            .onFailure { ModuleLog.warn("FLOAT_WHITE_BAR_SIDE_FINISH_FAILED", it) }
    }

    private fun finishDrag(view: Any, drag: Drag, cancelled: Boolean) {
        if (!whiteBarActive() || host.isDragging(view) ||
            host.currentMode(view) != FloatHandleWhiteBarRules.MODE_HALF
        ) return
        val container = host.containerOf(view) ?: return
        val screenWidth = host.screenWidthPx(view) ?: return
        val finalSide = drag.finish(side(view), screenWidth, cancelled, ::persistSide)
        if (finalSide == null) {
            // 回到初始侧，用最新屏宽和当前纵坐标同步宿主记忆点，不撤销之前的竖滑。
            val x = metrics.restX(drag.side, screenWidth)
            container.translationX = x.toFloat()
            WhiteBarSideMethods.update(view, x, container.translationY.toInt())
            updateVisuals(view, drag.side)
            return
        }
        val restX = metrics.restTranslationX(finalSide, screenWidth)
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

    /** 只拦本视图已成功接管的本次 UP；未起拖、调用失败、其它手势均放行。 */
    private fun hookFling(type: Class<*>?): Int {
        if (type == null) return 0
        val float = Float::class.javaPrimitiveType!!
        val method = WhiteBarSideMethods.listener(
            type, "onFling", MotionEvent::class.java, MotionEvent::class.java, float, float,
        ) ?: run {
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
                    val down = hookCall.getArg(0) as? MotionEvent
                    val up = hookCall.getArg(1) as? MotionEvent
                    if (ready && view != null && up != null && whiteBarActive() &&
                        (down == null || down.downTime == up.downTime) && gestures.suppressFling(view, up.downTime)
                    ) return@intercept false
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
