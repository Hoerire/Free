package io.github.hoerire.free.hook

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.res.Resources
import android.graphics.Color
import android.graphics.Point
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.view.View
import android.widget.FrameLayout
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.log.VerboseLog
import io.github.hoerire.free.logic.FloatHandleBarGeometry
import io.github.hoerire.free.platform.coloros.ColorOsPlatform
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.runtime.OemReflection

/**
 * 「贴边白条」：把贴边浮标收起来时的图标外观换成一条白色胶囊竖条。
 *
 * **仅改外观，不改交互**。这是与参考实现（rikumi/coloros-mod）最主要的差别：
 * 参考实现将容器宽度永久压至 4dp、隐藏图标列表并跳过展开动画，导致点击贴边浮标无任何响应；
 * 多个贴边浮标时还会退化为「逐个打开最后一个应用」。本实现做法如下：
 *
 * - 仅在系统处于**半隐藏态（mode 4）**时将容器换成白条（4dp 宽、距边 8dp）；
 *   出现后先保持不透明 [FADE_DELAY_MS]，再用 [FADE_DURATION_MS] 淡至「透明程度」设置
 *   （[ModuleSettingsSnapshot.floatHandleWhiteBarRestAlpha]，默认 50%，与官方半隐藏态一致）；
 * - 进入展开流程（animateToNewMode(2)）即恢复原生容器宽度、背景与图标列表，
 *   展开动画、findViewHolderByScreenLocation 的命中、单个贴边浮标直接打开、多个贴边浮标点图标打开
 *   均沿用系统原有逻辑；
 * - 收起动画开始前再套用白条；动画本身仍由系统 spring 执行，不为其设置 setResult(null)。
 *
 * 因此：
 * - 单个贴边浮标：点击白条 = 系统原生「打开这个应用」；
 * - 多个贴边浮标：点击白条 = 系统原生展开图标列表，再点图标打开对应应用；
 * - 长按拖动沿边缘移动时不做宽度覆盖（交给系统的 free 态动画），松手后重新收成白条。
 *
 * 全部依赖私有实现；系统升级后按 [install] 中的逐项探测重新核对，缺少任一项仅输出诊断码。
 */
internal class FloatHandleWhiteBarHook(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    /** 功能开关 + ColorOS 17 版本门禁：与界面置灰条件保持一致。 */
    private fun whiteBarActive(): Boolean =
        ColorOsPlatform.isColorOs17OrNewer && configuration.snapshot.floatHandleWhiteBarActive

    /** 显示参数现取：安装期固化会在显示大小/分辨率变更后漂移白条宽度与距边距离。 */
    private val density: Float get() = Resources.getSystem().displayMetrics.density
    private val barWidthPx: Int get() = FloatHandleBarGeometry.barWidthPx(density)
    private val edgePx: Int get() = FloatHandleBarGeometry.edgePx(density)

    /** 已被本功能改过外观的贴边浮标 View。只在主线程（钩子 / post 后的回调）里读写。 */
    private val styled = WeakHashMap<Any, Boolean>()

    /** 见过的贴边浮标 View：设置从关到开时，已收起的贴边浮标要立刻换外观，不能等下次交互。 */
    private val seen = WeakHashMap<Any, Boolean>()

    /**
     * 贴边浮标 View + 它所在线程的 Handler。
     *
     * 贴边浮标视图位于 system_server 的 `android.ui` 线程，而模块回调可能来自主线程/广播线程；
     * 所有视图操作必须 post 回**其自身的** Handler。日志显示线程错误会直接
     * `CalledFromWrongThreadException` 导致 system_server 崩溃。
     */
    private val tracked = CopyOnWriteArrayList<TrackedView>()

    /** 首次套白条前容器的宽度，读不到控制器时用它恢复。 */
    private val originalWidths = WeakHashMap<Any, Int>()

    /** 每个 View 复用一个白条 drawable，避免高频重建。 */
    private val drawables = WeakHashMap<Any, GradientDrawable>()

    /** 每个 View 的「空闲变淡」任务：重新收起/重新套白条时取消并按新时长重排。 */
    private val fades = WeakHashMap<Any, PendingFade>()

    /** 正在执行的变淡动画：展开或拖动时要立即取消，避免和系统的透明度动画抢值。 */
    private val fadeAnimators = WeakHashMap<Any, ValueAnimator>()

    private val appliedLogged = AtomicBoolean(false)
    private val restoredLogged = AtomicBoolean(false)
    private val fadeFailedLogged = AtomicBoolean(false)

    fun install(classLoader: ClassLoader) {
        // 贴边白条只支持 ColorOS 17 及以上；非 ColorOS 或旧版不装钩子，旧配置也不会生效。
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
            ModuleLog.install("FLOAT_WHITE_BAR_INSTALLED_" + installed + "_w" + barWidthPx + "_e" + edgePx)
        }
        // 设置热切换：关掉时把已经改过的贴边浮标恢复原生外观，打开时把已经收起的贴边浮标立刻换掉。
        // 监听回调可能来自广播线程，视图操作必须回主线程。
        runCatching {
            configuration.observe { snapshot ->
                val active = ColorOsPlatform.isColorOs17OrNewer && snapshot.floatHandleWhiteBarActive
                // 不能统一 post 到主线程：每个贴边浮标视图都要回到自己的 android.ui 线程。
                for (entry in tracked) {
                    val view = entry.ref.get()
                    if (view == null) {
                        // 视图已回收：一并移除，tracked 不累积死引用。
                        tracked.remove(entry)
                        continue
                    }
                    entry.handler.post { onSettingChanged(view, active) }
                }
            }
        }.onFailure { ModuleLog.warn("FLOAT_WHITE_BAR_OBSERVE_FAILED", it) }
    }

    /**
     * 系统计算的收起点为「半隐藏」位置（紧贴屏幕边缘）。白条需距边 8dp，
     * 因此仅在 mode 4 改写返回 Point 的 x；y 完全沿用系统，不自行计算高度。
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
                    if (mode != MODE_HALF) return@intercept proceeded
                    val view = hookCall.thisObject ?: return@intercept proceeded
                    val point = proceeded as? Point ?: return@intercept proceeded
                    remember(view)
                    val screenWidth = screenWidthPx(view) ?: return@intercept proceeded
                    point.x = FloatHandleBarGeometry.x(sideOf(view), screenWidth, barWidthPx, edgePx)
                    proceeded
                }
            1
        }.getOrElse {
            ModuleLog.warn("FLOAT_WHITE_BAR_POSITION_HOOK_FAILED", it)
            0
        }
    }

    /**
     * 模式变化是「外观切换」的唯一入口：进入半隐藏态即换白条，进入展开态即恢复原生。
     *
     * 宽度、背景、图标透明度仅在宽度/引用不同时写入，系统高频调用不会反复触发布局。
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
                    if (isDragging(view)) return@intercept proceeded
                    remember(view)
                    if (!whiteBarActive()) {
                        // 设置刚被关掉时，广播回调可能比这次模式变化晚一拍：这里顺路恢复。
                        restore(view, mode, clear = true)
                        return@intercept proceeded
                    }
                    if (mode == MODE_HALF) applyBar(view, reposition = true) else restore(view, mode, clear = false)
                    proceeded
                }
            1
        }.getOrElse {
            ModuleLog.warn("FLOAT_WHITE_BAR_MODE_HOOK_FAILED", it)
            0
        }
    }

    /**
     * 展开/收起动画开始前先把容器几何切到目标形态。
     *
     * 必须在此切换，不能等动画结束：展开动画使用容器宽度与图标列表布局；
     * 若结束后才恢复，整个展开过程会被 4dp 容器裁切，表现为「点击无响应」。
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
                        remember(view)
                        if (toMode == MODE_FULL) {
                            // 恢复原生宽度与图标，随后系统自己的 animateToExpand() 才能正常跑。
                            restore(view, MODE_FULL, clear = false)
                        } else if (toMode == MODE_HALF && !isDragging(view)) {
                            // 白条在收起动画开始时就位；位置由 spring 动画负责，这里不硬改 translationX。
                            applyBar(view, reposition = false)
                        }
                    }
                    hookCall.proceed()
                }
            1
        }.getOrElse {
            ModuleLog.warn("FLOAT_WHITE_BAR_ANIM_HOOK_FAILED", it)
            0
        }
    }

    /** 框架每次刷新图标都会 setBackgroundColor，这里在它之后按当前模式补一次外观。 */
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
                    if (isDragging(view)) return@intercept proceeded
                    remember(view)
                    if (!whiteBarActive()) {
                        restore(view, currentMode(view), clear = true)
                    } else if (currentMode(view) == MODE_HALF) {
                        applyBar(view, reposition = true)
                    } else {
                        restore(view, currentMode(view), clear = false)
                    }
                    proceeded
                }
            1
        }.getOrElse {
            ModuleLog.warn("FLOAT_WHITE_BAR_STYLE_HOOK_FAILED", it)
            0
        }
    }

    /**
     * 半隐藏态先按不透明收尾（原生为 50%）：白条要求「先亮 2 秒」，
     * 实际透明度由 [scheduleFade] 在空闲后统一淡化，两侧不争夺 alpha。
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
                    val mode = hookCall.getArg(0) as? Int
                    if (mode == MODE_HALF) ALPHA_OPAQUE else proceeded
                }
            1
        }.getOrElse {
            ModuleLog.warn("FLOAT_WHITE_BAR_ALPHA_HOOK_FAILED", it)
            0
        }
    }

    /**
     * 长按拖动开始时把原生外观（宽度、背景、图标）先还回去。
     *
     * 白条态下容器仅 4dp、图标 alpha=0；若直接进入 free 态，拖动过程中会变为一条
     * 变宽的白色圆角块且无图标。此处仅恢复外观，松手后由 setCurrentMode(4) 再收成白条。
     * 该入口缺失不影响点击/展开，仅影响拖动观感，因此按可选处理。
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
                        remember(view)
                        restore(view, MODE_FREE, clear = false)
                        // 空闲淡出后 transitionAlpha 为设定值（默认 0.5）；free 态动画的 from/to 均为 1，
                        // 不会自行修正。此处手动恢复不透明，拖动时才不会保持暗态。
                        containerOf(view)?.let { container ->
                            if (container.transitionAlpha != 1f) container.transitionAlpha = 1f
                        }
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
     * 旋转 / 刷新入口 exeRefreshOption() 会在末尾把容器背景写回系统颜色，
     * 该步骤排在 updateIconStyle 之后；因此必须在其后补一次白条，否则转屏后白条恢复为色块。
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
                    remember(view)
                    if (isDragging(view)) return@intercept proceeded
                    if (currentMode(view) == MODE_HALF) applyBar(view, reposition = true)
                    proceeded
                }
            1
        }.getOrElse {
            ModuleLog.warn("FLOAT_WHITE_BAR_REFRESH_HOOK_FAILED", it)
            0
        }
    }

    /**
     * 直接上下滑动被厂商角度闸拦住的补丁。
     *
     * 原厂 `doScrollHandleView` 要求整段位移与竖直方向夹角 ≤ 约 20°
     * （SCROLL_MIN_ANGEL = 0.363）；白条只有 4dp 宽，手指自然上下滑时总带一点向内位移，
     * 首个 MOVE 即被判为「向内拉」并将 mScrollState 置 0，整段手势作废，
     * 日志为 right side over min angel。用户体感即「必须先长按才能拖动」。
     *
     * 此处仅在**主要竖向**（|dy| >= |dx|）时将 mScrollState 提前置为 1，
     * 由原厂继续执行位移与边界钳位；横向内拉仍按原厂行为不响应。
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
                        !isDragging(view)
                    ) {
                        val dx = hookCall.getArg(2) as? Float ?: 0f
                        val dy = hookCall.getArg(3) as? Float ?: 0f
                        if (abs(dy) >= abs(dx) && abs(dy) > 0f) {
                            val state = OemReflection.readField(view, "mScrollState") as? Int
                            if (state != 1) {
                                OemReflection.writeField(view, "mScrollState", 1)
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

    // ==================== 外观切换 ====================

    /** 套白条：4dp 宽、白色胶囊、隐藏图标；[reposition] 为 true 时同时摆到距边 8dp。 */
    private fun applyBar(view: Any, reposition: Boolean) {
        runCatching {
            val container =
                OemReflection.readField(view, "mFloatHandleViewContainer") as? FrameLayout ?: return
            if (styled[view] != true) {
                val width =
                    container.layoutParams?.width?.takeIf { it > 0 }
                        ?: containerWidthPx(view)
                        ?: barWidthPx
                originalWidths[view] = width
            }
            styled[view] = true

            val params = container.layoutParams
            if (params != null && params.width != barWidthPx) {
                params.width = barWidthPx
                container.layoutParams = params
            }
            val bar = barDrawable(view)
            if (container.background !== bar) container.background = bar
            // 刚出现/刚刷新时先保持不透明，空闲一段时间后再淡到「透明程度」设置值。
            if (container.transitionAlpha != ALPHA_OPAQUE) {
                container.transitionAlpha = ALPHA_OPAQUE
            }
            // 图标列表不设为 GONE：GONE 会改变布局与命中（参考实现无法点击的原因之一）。
            // alpha = 0 仅不绘制，列表自身的展开/堆叠状态照常推进，下一拍可直接展开。
            iconListOf(view)?.let { list -> if (list.alpha != 0f) list.alpha = 0f }
            scheduleFade(view)
            if (reposition && !isDragging(view)) {
                val screenWidth = screenWidthPx(view)
                if (screenWidth != null) {
                    val x =
                        FloatHandleBarGeometry.x(sideOf(view), screenWidth, barWidthPx, edgePx)
                            .toFloat()
                    if (container.translationX != x) container.translationX = x
                }
            }
            if (appliedLogged.compareAndSet(false, true) || VerboseLog.enabled) {
                ModuleLog.info("FLOAT_WHITE_BAR_APPLIED_w" + barWidthPx + "_e" + edgePx)
            }
        }
    }

    /**
     * 恢复原生外观：容器宽度、背景色、图标可见性，以及半隐藏态的原生位置/透明度。
     * 未修改过的 View 直接跳过，保证设置持续关闭时模块不修改贴边浮标。
     */
    private fun restore(view: Any, mode: Int, clear: Boolean) {
        cancelFade(view)
        if (styled[view] != true) return
        runCatching {
            val container =
                OemReflection.readField(view, "mFloatHandleViewContainer") as? FrameLayout ?: return
            val width = containerWidthPx(view) ?: originalWidths[view]
            val params = container.layoutParams
            if (width != null && width > 0 && params != null && params.width != width) {
                params.width = width
                container.layoutParams = params
            }
            val background =
                OemReflection.callNoArg(controllerOf(view), "getHandleViewContainerBackgroundColor") as? Int
            if (background != null) {
                container.setBackgroundColor(background)
            } else if (container.background is GradientDrawable) {
                container.background = null
            }
            iconListOf(view)?.let { list -> if (list.alpha != 1f) list.alpha = 1f }
            if (mode == MODE_HALF && !isDragging(view)) {
                // 原生半隐藏态是 50% 透明，位置由系统自己的 computeCurrentPosition(4) 给出。
                if (container.transitionAlpha != HALF_MODE_ALPHA) {
                    container.transitionAlpha = HALF_MODE_ALPHA
                }
                val point = OemReflection.call(view, "computeCurrentPosition", MODE_HALF) as? Point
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

    /** 设置热切换的单个视图处理；由 [TrackedView.handler] 投递，保证在自己的 UI 线程执行。 */
    private fun onSettingChanged(view: Any, active: Boolean) {
        if (active) {
            if (currentMode(view) == MODE_HALF && !isDragging(view)) {
                applyBar(view, reposition = true)
            }
        } else {
            restore(view, currentMode(view), clear = true)
        }
    }

    /**
     * 白条空闲淡出：保持不透明 [FADE_DELAY_MS]，再用 [FADE_DURATION_MS] 淡到「透明程度」。
     *
     * 仅在 mode 4 且无拖动时执行；期间重新收起或重新套用白条即重新计时；
     * 展开（mode 2）或关闭开关由 [restore] / [cancelFade] 立即取消。
     */
    private fun scheduleFade(view: Any) {
        cancelFade(view)
        // 必须使用视图自身的 Handler：贴边浮标视图位于 android.ui 线程，主线程访问会导致 system_server 崩溃。
        val uiHandler = (view as? View)?.handler ?: return
        val runnable = Runnable {
            // 该段代码在 system_server 的 android.ui 线程上直接运行，任何异常都会终止 system_server；
            // 即使线程正确也捕获一层，失败仅输出诊断码，不升级为崩溃。
            runCatching { fadeNow(view) }.onFailure {
                if (fadeFailedLogged.compareAndSet(false, true)) {
                    ModuleLog.warn("FLOAT_WHITE_BAR_FADE_FAILED", it)
                }
            }
        }
        fades[view] = PendingFade(uiHandler, runnable)
        runCatching { uiHandler.postDelayed(runnable, FADE_DELAY_MS) }
    }

    private fun fadeNow(view: Any) {
        fades.remove(view)
        if (!whiteBarActive()) return
        if (isDragging(view) || currentMode(view) != MODE_HALF) return
        val container = containerOf(view) as? View ?: return
        if (!container.isAttachedToWindow) return
        val from = container.transitionAlpha
        // 目标就是「透明程度」：0 为不透明，100 为完全透明。
        val target = configuration.snapshot.floatHandleWhiteBarRestAlpha
        if (from <= target) return
        val animator =
            ValueAnimator.ofFloat(from, target).apply {
                duration = FADE_DURATION_MS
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

    private fun cancelFade(view: Any) {
        fades.remove(view)?.let { it.handler.removeCallbacks(it.runnable) }
        fadeAnimators.remove(view)?.let { runCatching { it.cancel() } }
    }

    // ==================== 读取系统状态 ====================

    private fun barDrawable(view: Any): GradientDrawable {
        drawables[view]?.let { return it }
        val drawable =
            GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = barWidthPx / 2f
            }
        drawables[view] = drawable
        return drawable
    }

    /** 只在视图自己的 UI 线程（钩子回调）里调用，同时记下它的 Handler。 */
    private fun remember(view: Any) {
        if (seen[view] == true) return
        val uiHandler = (view as? View)?.handler ?: return
        seen[view] = true
        // 登记新视图时顺带清理死引用：tracked 只增不减会随窗口重建缓慢累积。
        tracked.removeIf { it.ref.get() == null }
        tracked += TrackedView(WeakReference(view), uiHandler)
    }

    private fun containerOf(view: Any): View? =
        OemReflection.readField(view, "mFloatHandleViewContainer") as? View

    private fun iconListOf(view: Any): View? =
        OemReflection.readField(view, "mFloatIconListAnimationLayout") as? View

    private fun controllerOf(view: Any): Any? =
        OemReflection.readField(view, "mFloatHandleController")

    private fun screenWidthPx(view: Any): Int? =
        (OemReflection.callNoArg(controllerOf(view), "getScreenWidth") as? Int)
            ?.takeIf { it > 0 }
            ?: (containerOf(view)?.resources?.displayMetrics?.widthPixels)?.takeIf { it > 0 }

    private fun containerWidthPx(view: Any): Int? =
        (OemReflection.callNoArg(controllerOf(view), "getHandleViewContainerWidth") as? Int)
            ?.takeIf { it > 0 }

    private fun sideOf(view: Any): Int =
        (OemReflection.readField(view, "mCurrentSide") as? Int) ?: 1

    private fun currentMode(view: Any): Int =
        (OemReflection.callNoArg(view, "getCurrentMode") as? Int)
            ?: (OemReflection.readField(view, "mCurrentMode") as? Int)
            ?: MODE_NONE

    private fun isDragging(view: Any): Boolean =
        OemReflection.readField(view, "mInLongPressDragging") == true ||
            OemReflection.readField(view, "mInGlobalDragMoving") == true

    /** 一个贴边浮标视图 + 它所在线程的 Handler；跨线程回调只通过这个 Handler 投递。 */
    private class TrackedView(val ref: WeakReference<Any>, val handler: Handler)

    /** 一次待执行的变淡任务，绑定到视图线程。 */
    private class PendingFade(val handler: Handler, val runnable: Runnable)

    private companion object {
        const val FLOAT_HANDLE_VIEW_CLASS = "com.android.server.wm.floathandle.FloatHandleView"

        /** 系统模式：1/8 = 不可见，2 = 展开（图标列表），4 = 半隐藏（收起），16 = 长按拖动自由态。 */
        const val MODE_NONE = 8
        const val MODE_FULL = 2
        const val MODE_HALF = 4
        const val MODE_FREE = 16

        const val ALPHA_OPAQUE = 1.0f
        /** 原生半隐藏态的 alpha：白条关闭、恢复原生外观时用。 */
        const val HALF_MODE_ALPHA = 0.5f

        /** 白条出现后保持不透明的时长：给用户确认「刚落在这里」的反馈。 */
        const val FADE_DELAY_MS = 2000L

        /** 从全不透明淡到「透明程度」设定值的时长。 */
        const val FADE_DURATION_MS = 350L
    }
}
