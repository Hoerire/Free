// 合并自：FloatHandleWhiteBarHook、FloatHandleWhiteBarAppearance、FloatHandleWhiteBarFade、FloatHandleWhiteBarHost、FloatHandleWhiteBarMetrics、FloatHandleWhiteBarViews

package io.github.hoerire.free.hook

import android.graphics.Point
import io.github.hoerire.free.logic.FloatHandleWhiteBarFadeRules
import io.github.hoerire.free.logic.FloatHandleWhiteBarRules
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.platform.coloros.ColorOsPlatform
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.FrameLayout
import io.github.hoerire.free.logic.FloatHandleWhiteBarAction
import io.github.hoerire.free.logic.FloatHandleWhiteBarGeometry
import io.github.hoerire.free.log.VerboseLog
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.os.Handler
import android.content.res.Resources
import io.github.hoerire.free.logic.FloatHandleBarGeometry
import java.lang.ref.WeakReference
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 「贴边白条」的挂钩入口：把贴边浮标收起态的图标外观换成一条白色胶囊竖条。
 * 本类只探测宿主方法、安装钩子并转发参数；外观切换见 [FloatHandleWhiteBarAppearance]，空闲淡出见 [FloatHandleWhiteBarFade]，
 * 宿主状态读取见 [FloatHandleWhiteBarHost]，视图登记见 [FloatHandleWhiteBarViews]，判定见 logic/FloatHandleWhiteBarRules。
 *
 * 只改外观，不改交互。参考实现（rikumi/coloros-mod）把容器宽度永久压至 4dp、隐藏图标列表并跳过展开动画，
 * 结果是点击贴边浮标没有响应，多个贴边浮标时只会逐个打开最后一个应用。模块侧的做法：
 * - 只在系统处于半隐藏态（mode 4）时把容器换成白条（4dp 宽、距边 8dp）；出现后先保持不透明
 *   [FloatHandleWhiteBarFadeRules.FADE_DELAY_MS]，再用 [FloatHandleWhiteBarFadeRules.FADE_DURATION_MS]
 *   淡到「透明程度」设置值（ModuleSettingsSnapshot.floatHandleWhiteBarRestAlpha，默认 50%，与系统半隐藏态一致）；
 * - 进入展开流程（animateToNewMode(2)）时恢复原生容器宽度、背景与图标列表；展开动画、findViewHolderByScreenLocation
 *   的命中、单个贴边浮标直接打开、多个贴边浮标点图标打开均沿用系统逻辑；
 * - 收起动画开始前再套用白条；动画本身仍由系统 spring 执行，不用 setResult(null) 替换返回值。
 *
 * 因此：
 * - 单个贴边浮标：点击白条即系统原生的「打开这个应用」；
 * - 多个贴边浮标：点击白条即系统原生的展开图标列表，再点图标打开对应应用；
 * - 长按拖动沿边缘移动时不覆盖宽度（交给系统的自由态动画），松手后重新收成白条。
 *
 * 全部依赖宿主私有实现；系统升级后按 [install] 中的逐项探测重新核对，缺少任一项只输出诊断码。
 */
internal class FloatHandleWhiteBarHook(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    private val metrics = FloatHandleWhiteBarMetrics()
    private val host = FloatHandleWhiteBarHost()
    private val views = FloatHandleWhiteBarViews()
    private val fade =
        FloatHandleWhiteBarFade(
            host = host,
            active = { whiteBarActive() },
            restAlpha = { configuration.snapshot.floatHandleWhiteBarRestAlpha },
        )
    private val appearance = FloatHandleWhiteBarAppearance(host = host, fade = fade, metrics = metrics)

    /** 贴边白条的生效条件：功能开关与 ColorOS 17 版本门禁，与设置界面的置灰条件一致。 */
    private fun whiteBarActive(): Boolean =
        FloatHandleWhiteBarRules.active(
            supported = ColorOsPlatform.isColorOs17OrNewer,
            settingOn = { configuration.snapshot.floatHandleWhiteBarActive },
        )

    fun install(classLoader: ClassLoader) {
        // 贴边白条只支持 ColorOS 17 及以上；非 ColorOS 或旧版不装钩子，已保存的开关状态也不会生效。
        if (!ColorOsPlatform.isColorOs17OrNewer) {
            ModuleLog.info("FLOAT_WHITE_BAR_SKIPPED_UNSUPPORTED_ROM")
            return
        }
        val type = OemReflection.loadOrNull(classLoader, FLOAT_HANDLE_VIEW_CLASS)
        if (type == null) {
            ModuleLog.warn("FLOAT_WHITE_BAR_NO_CLASS", null)
            return
        }
        val installed =
            hookComputeCurrentPosition(type) +
                hookSetCurrentMode(type) +
                hookAnimateToNewMode(type) +
                hookUpdateIconStyle(type) +
                hookComputeAlphaByMode(type) +
                hookLongPressDrag(type) +
                hookRefreshOption(type) +
                hookScrollDrag(type)
        if (installed == 0) {
            ModuleLog.warn("FLOAT_WHITE_BAR_NO_METHOD", null)
        } else {
            ModuleLog.install("FLOAT_WHITE_BAR_INSTALLED_" + installed + "_w" + metrics.barWidthPx + "_e" + metrics.edgePx)
        }
        // 设置热切换：关掉时把已经改过外观的贴边浮标恢复原生外观，打开时把已经收起的贴边浮标立刻换成白条。
        // 监听回调可能来自广播线程，视图处理必须回到视图自身的线程。
        runCatching {
            configuration.observe { snapshot ->
                val active =
                    FloatHandleWhiteBarRules.active(
                        supported = ColorOsPlatform.isColorOs17OrNewer,
                        settingOn = { snapshot.floatHandleWhiteBarActive },
                    )
                // 不能统一投递到主线程：每个贴边浮标视图都要回到自己的 android.ui 线程。
                views.postToEach { view -> appearance.onSettingChanged(view, active) }
            }
        }.onFailure { ModuleLog.warn("FLOAT_WHITE_BAR_OBSERVE_FAILED", it) }
    }

    /**
     * 系统计算的收起点是半隐藏位置（紧贴屏幕边缘）。白条要距边 8dp，
     * 因此只在 mode 4 改写返回 Point 的 x；y 完全沿用系统值，模块侧不计算高度。
     */
    private fun hookComputeCurrentPosition(type: Class<*>): Int {
        val method =
            OemReflection.findMethod(type, "computeCurrentPosition", Int::class.javaPrimitiveType!!)
                ?: run {
                    ModuleLog.warn("FLOAT_WHITE_BAR_NO_POSITION", null)
                    return 0
                }
        return runCatching {
            method.apply { isAccessible = true }
            module.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.system.float_white_bar.position")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    if (!whiteBarActive()) return@intercept proceeded
                    val mode = hookCall.getArg(0) as? Int ?: return@intercept proceeded
                    if (!FloatHandleWhiteBarRules.isHalfHidden(mode)) return@intercept proceeded
                    val view = hookCall.thisObject ?: return@intercept proceeded
                    val point = proceeded as? Point ?: return@intercept proceeded
                    views.remember(view)
                    val screenWidth = host.screenWidthPx(view) ?: return@intercept proceeded
                    point.x = metrics.restX(side = host.sideOf(view), screenWidthPx = screenWidth)
                    proceeded
                }
            1
        }.getOrElse {
            ModuleLog.warn("FLOAT_WHITE_BAR_POSITION_HOOK_FAILED", it)
            0
        }
    }

    /**
     * 模式变化是外观切换的入口：进入半隐藏态即换成白条，进入展开态即恢复原生外观。
     *
     * 宽度、背景、图标透明度只在当前值不同时写入，宿主高频调用不会反复触发布局。
     */
    private fun hookSetCurrentMode(type: Class<*>): Int {
        val method =
            OemReflection.findMethod(type, "setCurrentMode", Int::class.javaPrimitiveType!!)
                ?: run {
                    ModuleLog.warn("FLOAT_WHITE_BAR_NO_MODE", null)
                    return 0
                }
        return runCatching {
            method.apply { isAccessible = true }
            module.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.system.float_white_bar.mode")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    val mode = hookCall.getArg(0) as? Int ?: return@intercept proceeded
                    val view = hookCall.thisObject ?: return@intercept proceeded
                    val dragging = host.isDragging(view)
                    if (dragging) return@intercept proceeded
                    views.remember(view)
                    appearance.settle(view, active = whiteBarActive(), dragging = dragging, mode = mode)
                    proceeded
                }
            1
        }.getOrElse {
            ModuleLog.warn("FLOAT_WHITE_BAR_MODE_HOOK_FAILED", it)
            0
        }
    }

    /**
     * 展开或收起动画开始前，先把容器几何切到目标形态。
     *
     * 必须在动画开始前切换：展开动画使用容器宽度与图标列表布局；
     * 动画结束后才恢复，整个展开过程会被 4dp 宽的容器裁切，表现为点击没有响应。
     */
    private fun hookAnimateToNewMode(type: Class<*>): Int {
        val method = OemReflection.findMethodByArity(type, "animateToNewMode", 2) ?: run {
            ModuleLog.warn("FLOAT_WHITE_BAR_NO_ANIM", null)
            return 0
        }
        return runCatching {
            method.apply { isAccessible = true }
            module.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.system.float_white_bar.anim")
                .intercept { hookCall ->
                    val toMode = hookCall.getArg(0) as? Int
                    val view = hookCall.thisObject
                    if (view != null && toMode != null && whiteBarActive()) {
                        views.remember(view)
                        appearance.beforeAnimateToMode(view, toMode)
                    }
                    hookCall.proceed()
                }
            1
        }.getOrElse {
            ModuleLog.warn("FLOAT_WHITE_BAR_ANIM_HOOK_FAILED", it)
            0
        }
    }

    /** 宿主每次刷新图标都会 setBackgroundColor，这里在它之后按当前模式补一次外观。 */
    private fun hookUpdateIconStyle(type: Class<*>): Int {
        val method = OemReflection.findMethodByArity(type, "updateIconStyle", 2) ?: run {
            ModuleLog.warn("FLOAT_WHITE_BAR_NO_STYLE", null)
            return 0
        }
        return runCatching {
            method.apply { isAccessible = true }
            module.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.system.float_white_bar.style")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    val view = hookCall.thisObject ?: return@intercept proceeded
                    val dragging = host.isDragging(view)
                    if (dragging) return@intercept proceeded
                    views.remember(view)
                    // 当前模式只读取一次：同一轮处理里宿主的模式不会变化。
                    appearance.settle(
                        view,
                        active = whiteBarActive(),
                        dragging = dragging,
                        mode = host.currentMode(view),
                    )
                    proceeded
                }
            1
        }.getOrElse {
            ModuleLog.warn("FLOAT_WHITE_BAR_STYLE_HOOK_FAILED", it)
            0
        }
    }

    /**
     * 半隐藏态按不透明返回（系统为 50%）：白条要求先保持一段时间的亮度，
     * 实际透明度由 [FloatHandleWhiteBarFade.scheduleFade] 在空闲后统一淡出，两处不交替写入 alpha。
     */
    private fun hookComputeAlphaByMode(type: Class<*>): Int {
        val method =
            OemReflection.findMethod(type, "computeAlphaByMode", Int::class.javaPrimitiveType!!) ?: run {
                ModuleLog.warn("FLOAT_WHITE_BAR_NO_ALPHA", null)
                return 0
            }
        return runCatching {
            method.apply { isAccessible = true }
            module.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.system.float_white_bar.alpha")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    if (!whiteBarActive()) return@intercept proceeded
                    FloatHandleWhiteBarFadeRules.alphaByMode(hookCall.getArg(0) as? Int, proceeded)
                }
            1
        }.getOrElse {
            ModuleLog.warn("FLOAT_WHITE_BAR_ALPHA_HOOK_FAILED", it)
            0
        }
    }

    /**
     * 长按拖动开始时把原生外观（宽度、背景、图标）恢复。
     *
     * 白条态下容器只有 4dp 宽、图标 alpha = 0；直接进入自由态，拖动过程中会出现一条逐渐变宽的白色圆角块且没有图标。
     * 这里只恢复外观，松手后由 setCurrentMode(4) 再收成白条。
     * 该入口缺失不影响点击与展开，只影响拖动时的观感，因此按可选项处理。
     */
    private fun hookLongPressDrag(type: Class<*>): Int {
        val method = OemReflection.findMethodByArity(type, "handleLongPressToDragFreeState", 0)
            ?: run {
                ModuleLog.warn("FLOAT_WHITE_BAR_NO_DRAG", null)
                return 0
            }
        return runCatching {
            method.apply { isAccessible = true }
            module.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.system.float_white_bar.drag")
                .intercept { hookCall ->
                    val view = hookCall.thisObject
                    if (view != null && whiteBarActive()) {
                        views.remember(view)
                        appearance.onDragStart(view)
                    }
                    hookCall.proceed()
                }
            1
        }.getOrElse {
            ModuleLog.warn("FLOAT_WHITE_BAR_DRAG_HOOK_FAILED", it)
            0
        }
    }

    /**
     * 旋转或刷新入口 exeRefreshOption() 会在末尾把容器背景写回系统颜色，
     * 该步骤排在 updateIconStyle 之后；因此必须在它执行完之后补一次白条，否则转屏后白条变回色块。
     */
    private fun hookRefreshOption(type: Class<*>): Int {
        val method = OemReflection.findMethodByArity(type, "exeRefreshOption", 0) ?: run {
            ModuleLog.warn("FLOAT_WHITE_BAR_NO_REFRESH", null)
            return 0
        }
        return runCatching {
            method.apply { isAccessible = true }
            module.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.system.float_white_bar.refresh")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    val view = hookCall.thisObject ?: return@intercept proceeded
                    if (!whiteBarActive()) return@intercept proceeded
                    views.remember(view)
                    appearance.afterOptionRefreshed(view)
                    proceeded
                }
            1
        }.getOrElse {
            ModuleLog.warn("FLOAT_WHITE_BAR_REFRESH_HOOK_FAILED", it)
            0
        }
    }

    /**
     * 直接上下滑动贴边浮标的手势补偿。
     *
     * 厂商 doScrollHandleView 要求整段位移与竖直方向的夹角不超过约 20°（SCROLL_MIN_ANGEL = 0.363）；
     * 白条只有 4dp 宽，沿白条上下滑动时总带一点向内位移，首个 MOVE 就被判为「向内拉」，
     * mScrollState 被置 0，整段手势作废（日志：right side over min angel），表现为必须先长按才能拖动。
     *
     * 这里只在位移以竖向为主（|dy| >= |dx|）时把 mScrollState 提前置为 1，
     * 随后由厂商代码继续执行位移与边界钳位；横向内拉仍按厂商行为不响应。
     */
    private fun hookScrollDrag(type: Class<*>): Int {
        val method = OemReflection.findMethodByArity(type, "doScrollHandleView", 4) ?: run {
            ModuleLog.warn("FLOAT_WHITE_BAR_NO_SCROLL", null)
            return 0
        }
        return runCatching {
            method.apply { isAccessible = true }
            module.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.system.float_white_bar.scroll")
                .intercept { hookCall ->
                    val view = hookCall.thisObject
                    if (view != null &&
                        whiteBarActive() &&
                        !host.isDragging(view)
                    ) {
                        val dx = hookCall.getArg(2) as? Float ?: 0f
                        val dy = hookCall.getArg(3) as? Float ?: 0f
                        if (FloatHandleWhiteBarRules.isVerticalScroll(dx, dy)) {
                            val state = OemReflection.readField(view, "mScrollState") as? Int
                            if (FloatHandleWhiteBarRules.needsScrollStart(state)) {
                                OemReflection.writeField(view, "mScrollState", FloatHandleWhiteBarRules.SCROLL_STATE_SCROLLING)
                                ModuleLog.debug(ModuleLog.TAG) {
                                    "FLOAT_WHITE_BAR_SCROLL_dx" + dx.toInt() + "_dy" + dy.toInt()
                                }
                            }
                        }
                    }
                    hookCall.proceed()
                }
            1
        }.getOrElse {
            ModuleLog.warn("FLOAT_WHITE_BAR_SCROLL_HOOK_FAILED", it)
            0
        }
    }

    private companion object {
        const val FLOAT_HANDLE_VIEW_CLASS = "com.android.server.wm.floathandle.FloatHandleView"
    }
}


/**
 * 贴边白条的外观切换：套白条与恢复原生外观，包括容器宽度、背景、图标透明度与收起位置。
 *
 * 套白条只换外观，不改交互：图标列表保持原有的可见性与布局，只把 alpha 置 0，
 * 系统的图标命中、单个贴边浮标直接打开、多个贴边浮标点图标打开因此都沿用原逻辑。
 *
 * 只在贴边浮标视图自身的 UI 线程执行：宿主调用钩子的线程，或经视图 Handler 投递的设置变更。
 * 何时切换、切换到哪种外观由 logic/FloatHandleWhiteBarRules 决定；本实现读取宿主状态并写入视图。
 *
 * @param host 贴边浮标视图的宿主状态读取。
 * @param fade 空闲淡出：套白条时排期，恢复原生外观时取消。
 * @param metrics 白条在当前显示密度下的像素尺寸与收起位置。
 */
internal class FloatHandleWhiteBarAppearance(
    private val host: FloatHandleWhiteBarHost,
    private val fade: FloatHandleWhiteBarFade,
    private val metrics: FloatHandleWhiteBarMetrics,
) {
    /** 已被贴边白条改过外观的贴边浮标视图；恢复原生外观时以此判断是否需要处理。 */
    private val styled = WeakHashMap<Any, Boolean>()

    /** 首次套白条之前容器的宽度；浮标控制器读不到宽度时用它恢复。 */
    private val originalWidths = WeakHashMap<Any, Int>()

    /** 每个视图复用一个白条 drawable，避免高频重建。 */
    private val drawables = WeakHashMap<Any, GradientDrawable>()

    private val appliedLogged = AtomicBoolean(false)
    private val restoredLogged = AtomicBoolean(false)

    /**
     * 模式已经确定之后的外观：setCurrentMode 与 updateIconStyle 执行之后共用。
     *
     * @param dragging 是否正在拖动；为 true 时外观交给系统的动画。
     * @param mode 贴边浮标当前所处的系统模式。
     */
    fun settle(view: Any, active: Boolean, dragging: Boolean, mode: Int) {
        runAction(view, FloatHandleWhiteBarRules.settle(active, dragging, mode))
    }

    /** 展开或收起动画开始之前的外观；贴边白条生效时才会调用。 */
    fun beforeAnimateToMode(view: Any, toMode: Int) {
        runAction(
            view,
            FloatHandleWhiteBarRules.beforeAnimateToMode(toMode, dragging = { host.isDragging(view) }),
        )
    }

    /** 刷新入口 exeRefreshOption 执行之后的外观；贴边白条生效时才会调用。 */
    fun afterOptionRefreshed(view: Any) {
        runAction(
            view,
            FloatHandleWhiteBarRules.afterOptionRefreshed(
                dragging = { host.isDragging(view) },
                mode = { host.currentMode(view) },
            ),
        )
    }

    /** 设置变更投递到贴边浮标视图之后的外观。 */
    fun onSettingChanged(view: Any, active: Boolean) {
        runAction(
            view,
            FloatHandleWhiteBarRules.onSettingChanged(
                active,
                mode = host.currentMode(view),
                dragging = { host.isDragging(view) },
            ),
        )
    }

    /**
     * 长按拖动开始时恢复原生外观（宽度、背景、图标），随后由系统的自由态动画接管。
     *
     * 白条态下容器只有 4dp 宽、图标 alpha 为 0；直接进入自由态，拖动过程中会出现一条逐渐变宽的白色圆角块且没有图标。
     * 这里只恢复外观，松手后由 setCurrentMode(4) 再收成白条。该入口缺失不影响点击与展开，只影响拖动时的观感。
     */
    fun onDragStart(view: Any) {
        restore(view, FloatHandleWhiteBarRules.MODE_FREE, clear = false)
        // 空闲淡出后 transitionAlpha 为「透明程度」设置值（默认 0.5）；自由态动画的起止值均为 1，不会自行修正。
        // 这里写回不透明，拖动过程中才不会保持半透明。
        host.containerOf(view)?.let { container ->
            writeTransitionAlpha(container, FloatHandleWhiteBarFadeRules.ALPHA_OPAQUE)
        }
    }

    /** 执行一次外观切换的决定。 */
    private fun runAction(view: Any, action: FloatHandleWhiteBarAction) {
        when (action) {
            is FloatHandleWhiteBarAction.Apply -> applyBar(view, action.reposition)
            is FloatHandleWhiteBarAction.Restore -> restore(view, action.mode, action.clear)
            FloatHandleWhiteBarAction.None -> Unit
        }
    }

    /**
     * 套白条：4dp 宽、白色胶囊、隐藏图标；[reposition] 为 true 时同时摆到距边 8dp。
     *
     * 宽度、背景、图标透明度、位置都只在当前值不同时写入：宿主高频调用这一处理，
     * 每次都写入会反复触发布局。
     */
    fun applyBar(view: Any, reposition: Boolean) {
        runCatching {
            val container = host.containerOf(view) as? FrameLayout ?: return
            if (styled[view] != true) {
                originalWidths[view] =
                    FloatHandleWhiteBarGeometry.originalWidthPx(
                        layoutWidth = container.layoutParams?.width,
                        controllerWidth = { host.containerWidthPx(view) },
                        barWidthPx = metrics.barWidthPx,
                    )
            }
            styled[view] = true

            writeWidth(container, metrics.barWidthPx)
            val bar = barDrawable(view)
            if (container.background !== bar) container.background = bar
            // 刚出现或刚刷新时先保持不透明，空闲一段时间后由空闲淡出淡到「透明程度」设置值。
            writeTransitionAlpha(container, FloatHandleWhiteBarFadeRules.ALPHA_OPAQUE)
            // 图标列表不设为 GONE：GONE 会改变布局与命中，是参考实现无法点击的原因之一。
            // alpha = 0 只是不绘制，列表自身的展开与堆叠状态照常推进，下一帧即可直接展开。
            host.iconListOf(view)?.let { list -> if (list.alpha != 0f) list.alpha = 0f }
            fade.scheduleFade(view)
            if (reposition && !host.isDragging(view)) {
                val screenWidth = host.screenWidthPx(view)
                if (screenWidth != null) {
                    val x = metrics.restTranslationX(host.sideOf(view), screenWidth)
                    if (container.translationX != x) container.translationX = x
                }
            }
            if (appliedLogged.compareAndSet(false, true) || VerboseLog.enabled) {
                ModuleLog.info("FLOAT_WHITE_BAR_APPLIED_w" + metrics.barWidthPx + "_e" + metrics.edgePx)
            }
        }
    }

    /**
     * 恢复原生外观：容器宽度、背景色、图标可见性，以及半隐藏态的原生位置与透明度。
     *
     * 未被贴边白条改过外观的视图直接跳过：设置持续关闭时模块不修改贴边浮标。
     *
     * @param mode 贴边浮标当前所处的系统模式；半隐藏态同时回到原生的位置与透明度。
     * @param clear 是否清除「已套白条」的登记。
     */
    fun restore(view: Any, mode: Int, clear: Boolean) {
        fade.cancelFade(view)
        if (styled[view] != true) return
        runCatching {
            val container = host.containerOf(view) as? FrameLayout ?: return
            writeWidth(
                container,
                FloatHandleWhiteBarGeometry.restoreWidthPx(
                    controllerWidth = host.containerWidthPx(view),
                    rememberedWidth = originalWidths[view],
                ),
            )
            val background = host.containerBackgroundColor(view)
            if (background != null) {
                container.setBackgroundColor(background)
            } else if (container.background is GradientDrawable) {
                container.background = null
            }
            host.iconListOf(view)?.let { list -> if (list.alpha != 1f) list.alpha = 1f }
            if (mode == FloatHandleWhiteBarRules.MODE_HALF && !host.isDragging(view)) {
                // 系统的半隐藏态为 50% 透明，位置由系统自己的 computeCurrentPosition(4) 给出。
                writeTransitionAlpha(container, FloatHandleWhiteBarFadeRules.ALPHA_HALF_MODE)
                val point = host.halfHiddenPosition(view)
                if (point != null && container.translationX != point.x.toFloat()) {
                    container.translationX = point.x.toFloat()
                }
            }
            if (clear) styled.remove(view)
            if (restoredLogged.compareAndSet(false, true) || VerboseLog.enabled) {
                ModuleLog.info("FLOAT_WHITE_BAR_RESTORED")
            }
        }
    }

    /** 把容器宽度写成 [targetWidth]；目标宽度不可用、与当前宽度相同、或布局参数缺失时不写。 */
    private fun writeWidth(container: FrameLayout, targetWidth: Int?) {
        val params = container.layoutParams
        val width = FloatHandleWhiteBarGeometry.widthToWrite(currentWidth = params?.width, targetWidth = targetWidth)
        if (params != null && width != null) {
            params.width = width
            container.layoutParams = params
        }
    }

    /** 写容器的过渡 alpha；当前值相同时不写入，宿主高频调用外观处理时不重复触发。 */
    private fun writeTransitionAlpha(view: View, alpha: Float) {
        if (view.transitionAlpha != alpha) view.transitionAlpha = alpha
    }

    /** 白条的胶囊 drawable：白色、两端为半圆；每个视图复用同一个实例。 */
    private fun barDrawable(view: Any): GradientDrawable {
        drawables[view]?.let { return it }
        val drawable =
            GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = metrics.cornerRadiusPx
            }
        drawables[view] = drawable
        return drawable
    }
}


/**
 * 贴边白条的空闲淡出：白条出现后保持不透明 [FloatHandleWhiteBarFadeRules.FADE_DELAY_MS]，
 * 再用 [FloatHandleWhiteBarFadeRules.FADE_DURATION_MS] 淡到「透明程度」设置值。
 *
 * 是否淡出、淡出的起止值由 logic/FloatHandleWhiteBarFadeRules 决定；本实现只负责排期、动画与取消。
 * 任务投递到视图自身的 Handler，在贴边浮标视图所在的 system_server 的 android.ui 线程上执行；
 * 经主线程访问贴边浮标视图会终止 system_server。
 *
 * @param host 贴边浮标视图的宿主状态读取。
 * @param active 贴边白条当前是否生效；淡出执行时才读取。
 * @param restAlpha 「透明程度」设置值对应的 alpha；淡出执行时才读取。
 */
internal class FloatHandleWhiteBarFade(
    private val host: FloatHandleWhiteBarHost,
    private val active: () -> Boolean,
    private val restAlpha: () -> Float,
) {
    /** 每个视图的「空闲变淡」任务：重新收起或重新套白条时取消，并重新计时。 */
    private val fades = WeakHashMap<Any, PendingFade>()

    /** 正在执行的变淡动画：展开或拖动时要立即取消，避免与系统的透明度动画争夺同一个值。 */
    private val fadeAnimators = WeakHashMap<Any, ValueAnimator>()

    private val fadeFailedLogged = AtomicBoolean(false)

    /**
     * 排期一次空闲淡出：先取消该视图已有的任务与动画，再保持不透明
     * [FloatHandleWhiteBarFadeRules.FADE_DELAY_MS] 后开始淡出。
     *
     * 期间重新收起或重新套白条会重新计时；展开或关闭设置由 [cancelFade] 立即取消。
     * 视图取不到 Handler 时不排期。
     */
    fun scheduleFade(view: Any) {
        cancelFade(view)
        // 必须使用视图自身的 Handler：贴边浮标视图位于 android.ui 线程，主线程访问会导致 system_server 崩溃。
        val uiHandler = (view as? View)?.handler ?: return
        val runnable = Runnable {
            // 这段代码在 system_server 的 android.ui 线程上直接运行，任何异常都会终止 system_server；
            // 线程已经正确仍然捕获一层，失败只输出诊断码，不升级为崩溃。
            runCatching { fadeNow(view) }.onFailure {
                if (fadeFailedLogged.compareAndSet(false, true)) {
                    ModuleLog.warn("FLOAT_WHITE_BAR_FADE_FAILED", it)
                }
            }
        }
        fades[view] = PendingFade(uiHandler, runnable)
        runCatching { uiHandler.postDelayed(runnable, FloatHandleWhiteBarFadeRules.FADE_DELAY_MS) }
    }

    /** 立即取消该视图的空闲淡出任务与正在执行的变淡动画。 */
    fun cancelFade(view: Any) {
        fades.remove(view)?.let { it.handler.removeCallbacks(it.runnable) }
        fadeAnimators.remove(view)?.let { runCatching { it.cancel() } }
    }

    private fun fadeNow(view: Any) {
        fades.remove(view)
        val allowed = FloatHandleWhiteBarFadeRules.shouldFade(
            active = active(),
            dragging = { host.isDragging(view) },
            mode = { host.currentMode(view) },
        )
        if (!allowed) return
        val container = host.containerOf(view) as? View ?: return
        if (!container.isAttachedToWindow) return
        val range =
            FloatHandleWhiteBarFadeRules.range(from = container.transitionAlpha, restAlpha = restAlpha())
                ?: return
        val animator =
            ValueAnimator.ofFloat(range.from, range.to).apply {
                duration = FloatHandleWhiteBarFadeRules.FADE_DURATION_MS
                addUpdateListener { animation ->
                    runCatching {
                        container.transitionAlpha = animation.animatedValue as Float
                    }
                }
                addListener(
                    object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) {
                            if (fadeAnimators[view] === animation) fadeAnimators.remove(view)
                        }
                    },
                )
            }
        fadeAnimators[view] = animator
        animator.start()
    }

    /** 一次待执行的变淡任务，绑定到视图所在的线程。 */
    private class PendingFade(val handler: Handler, val runnable: Runnable)
}


/**
 * 贴边浮标视图的宿主状态读取：容器、图标列表、浮标控制器、屏幕宽度、停靠侧、系统模式与拖动状态。
 *
 * 字段与方法一律经 [OemReflection] 访问；取不到值时返回 null 或退回默认值，由调用方决定是否跳过本次处理。
 * 有多个来源的读数（屏幕宽度）由 logic/FloatHandleWhiteBarGeometry 决定取值顺序：
 * 排在后面的来源以 lambda 传入，前一来源可用时不读取。
 */
internal class FloatHandleWhiteBarHost {

    /** 承载图标与背景的容器；套白条与恢复原生外观都写这个视图。 */
    fun containerOf(view: Any): View? =
        OemReflection.readField(view, "mFloatHandleViewContainer") as? View

    /** 图标列表：白条态下只把 alpha 置 0，可见性与布局保持不变。 */
    fun iconListOf(view: Any): View? =
        OemReflection.readField(view, "mFloatIconListAnimationLayout") as? View

    /** 贴边浮标所属的浮标控制器。 */
    fun controllerOf(view: Any): Any? =
        OemReflection.readField(view, "mFloatHandleController")

    /**
     * 收起位置所用的屏幕宽度：浮标控制器给出的值优先，其次取容器所在显示的宽度。
     * 两个来源都取不到可用值时为 null，调用方不改写位置。
     */
    fun screenWidthPx(view: Any): Int? =
        FloatHandleWhiteBarGeometry.screenWidthPx(
            controllerWidth = OemReflection.callNoArg(controllerOf(view), "getScreenWidth") as? Int,
            displayWidth = { containerOf(view)?.resources?.displayMetrics?.widthPixels },
        )

    /** 浮标控制器给出的容器宽度；取不到或不为正数时为 null。 */
    fun containerWidthPx(view: Any): Int? =
        (OemReflection.callNoArg(controllerOf(view), "getHandleViewContainerWidth") as? Int)
            ?.takeIf { it > 0 }

    /** 容器在原生外观下的背景色；浮标控制器取不到时为 null。 */
    fun containerBackgroundColor(view: Any): Int? =
        OemReflection.callNoArg(controllerOf(view), "getHandleViewContainerBackgroundColor") as? Int

    /** 停靠侧：0 = 左侧，其余 = 右侧；读取不到时按右侧处理。 */
    fun sideOf(view: Any): Int =
        (OemReflection.readField(view, "mCurrentSide") as? Int) ?: 1

    /** 当前系统模式：优先调用 getCurrentMode，其次读字段；都取不到时按不可见处理。 */
    fun currentMode(view: Any): Int =
        (OemReflection.callNoArg(view, "getCurrentMode") as? Int)
            ?: (OemReflection.readField(view, "mCurrentMode") as? Int)
            ?: FloatHandleWhiteBarRules.MODE_NONE

    /** 系统为半隐藏态计算的收起位置。 */
    fun halfHiddenPosition(view: Any): Point? =
        OemReflection.call(view, "computeCurrentPosition", FloatHandleWhiteBarRules.MODE_HALF) as? Point

    /** 是否处于长按拖动或全局拖动中。 */
    fun isDragging(view: Any): Boolean =
        OemReflection.readField(view, "mInLongPressDragging") == true ||
            OemReflection.readField(view, "mInGlobalDragMoving") == true
}


/**
 * 贴边白条在当前显示密度下的像素尺寸与收起位置。
 *
 * 显示参数每次读取时现取：在安装期固化，显示大小或分辨率变更后白条宽度与距边距离会偏移。
 * 白条宽度与距边距离的 dp 值以及收起位置的计算见 [FloatHandleBarGeometry]。
 */
internal class FloatHandleWhiteBarMetrics {
    private val density: Float get() = Resources.getSystem().displayMetrics.density

    /** 白条宽度（px）。 */
    val barWidthPx: Int get() = FloatHandleBarGeometry.barWidthPx(density)

    /** 白条到屏幕边缘的距离（px）。 */
    val edgePx: Int get() = FloatHandleBarGeometry.edgePx(density)

    /** 白条胶囊的圆角半径（px）。 */
    val cornerRadiusPx: Float get() = FloatHandleWhiteBarGeometry.cornerRadiusPx(barWidthPx)

    /**
     * 收起位置的 x（px）：白条距边 8dp，不沿用系统紧贴屏幕边缘的半隐藏位置。
     *
     * @param side 停靠侧：0 = 左侧，其余 = 右侧。
     * @param screenWidthPx 收起位置所用的屏幕宽度（px）。
     */
    fun restX(side: Int, screenWidthPx: Int): Int =
        FloatHandleBarGeometry.x(side, screenWidthPx, barWidthPx, edgePx)

    /** 收起位置的 x（px），用作容器的 translationX。 */
    fun restTranslationX(side: Int, screenWidthPx: Int): Float = restX(side, screenWidthPx).toFloat()
}


/**
 * 贴边浮标视图的登记表：记下见过的视图与各自所在线程的 Handler，设置变更时据此把处理逐个投递回视图。
 *
 * 设置从关到开时，已经收起的贴边浮标要立刻换成白条，不能等到下一次交互，因此见过的视图都要留有 Handler。
 * 贴边浮标视图位于 system_server 的 android.ui 线程，而设置变更的回调来自广播线程；
 * 日志显示线程错误会直接以 CalledFromWrongThreadException 终止 system_server。
 * 本实现因此不直接触碰视图，只把处理投递到视图自身的 Handler。
 */
internal class FloatHandleWhiteBarViews {

    /** 已登记过的贴边浮标视图：每个视图只登记一次。 */
    private val seen = WeakHashMap<Any, Boolean>()

    /** 已登记的贴边浮标视图及其 Handler；设置变更的回调在广播线程上遍历，因此使用写时复制列表。 */
    private val tracked = CopyOnWriteArrayList<TrackedView>()

    /**
     * 登记视图及其所在线程的 Handler；只在视图自身的 UI 线程（钩子回调）里调用。
     *
     * 登记新视图时一并移除已回收的视图：列表只增不减会随窗口重建累积条目。
     */
    fun remember(view: Any) {
        if (seen[view] == true) return
        val uiHandler = (view as? View)?.handler ?: return
        seen[view] = true
        tracked.removeIf { it.ref.get() == null }
        tracked += TrackedView(WeakReference(view), uiHandler)
    }

    /**
     * 把 [action] 投递到每个已登记视图自身的线程，每个视图投递一次。
     * 视图已回收时移除它的登记，不再投递。
     */
    fun postToEach(action: (view: Any) -> Unit) {
        for (entry in tracked) {
            val view = entry.ref.get()
            if (view == null) {
                tracked.remove(entry)
                continue
            }
            entry.handler.post { action(view) }
        }
    }

    /** 一个贴边浮标视图与它所在线程的 Handler；跨线程回调只经这个 Handler 投递。 */
    private class TrackedView(val ref: WeakReference<Any>, val handler: Handler)
}
