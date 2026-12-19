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
