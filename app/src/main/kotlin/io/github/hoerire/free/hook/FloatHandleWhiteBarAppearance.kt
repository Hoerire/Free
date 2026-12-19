package io.github.hoerire.free.hook

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.FrameLayout
import io.github.hoerire.free.logic.FloatHandleWhiteBarAction
import io.github.hoerire.free.logic.FloatHandleWhiteBarFadeRules
import io.github.hoerire.free.logic.FloatHandleWhiteBarGeometry
import io.github.hoerire.free.logic.FloatHandleWhiteBarRules
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.log.VerboseLog
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean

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
