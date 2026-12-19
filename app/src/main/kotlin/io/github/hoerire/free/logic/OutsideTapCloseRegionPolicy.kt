package io.github.hoerire.free.logic

import io.github.hoerire.free.config.OutsideTapCloseMode
import io.github.hoerire.free.gesture.ScreenRect
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

/** caption 与窗口可见边界之间的缩放比容许误差。 */
private const val CAPTION_SCALE_TOLERANCE = 0.02f

/**
 * 触摸区改写的放行闸门与坐标几何。
 *
 * 改写触摸区是为了把「窗口之外、显示区之内」并进标题输入层，使窗外点击先送到模块判定。
 * 改写只在窗口是普通小窗、菜单未展开、宿主未声明忽略扩展区，且 caption 尺寸与窗口
 * 可见边界的比例可用于坐标换算时进行；底部横条档不改写，该档只认「点小窗底部横条」。
 * 每道闸门对应一个诊断原因码，排障时可以从诊断模式直接看出是哪道闸门挡下的。
 */
internal object OutsideTapCloseRegionPolicy {

    /** 放弃改写的原因码；名称即诊断日志 REGION_FAIL_ 的后缀，不得改动。 */
    enum class Reason {
        NO_TASK,
        NO_CONTROLLER,
        MODE_OFF,
        BOTTOM_TAP_NO_GUARD,
        NOT_ZOOM,
        MENU_SHOWING,
        NO_DISPLAY,
        IGNORE_REGION,
        NOT_VIEW,
        NO_BOUNDS,
        NO_DISPLAY_BOUNDS,
        CAPTION_ZERO,
        BOUNDS_EMPTY,
        SCALE_INVALID,
        SCALE_MISMATCH,
        OUTSIDE_EMPTY,
        LOCAL_OUTSIDE_EMPTY,
    }

    /** caption 的布局尺寸。 */
    data class CaptionSize(val width: Int, val height: Int)

    /**
     * 宿主状态的读取口。每个函数只在轮到对应闸门时调用一次，调用顺序即闸门顺序；
     * 未轮到的读取不会发生，宿主方法可能抛异常，多读一次就多一个失败点。
     * 读取所依赖的宿主对象由前序读取给出并作为参数传入，读取口不必自行保存状态。
     */
    class Reads(
        val task: () -> Any?,
        val controller: () -> Any?,
        val isOrdinaryZoom: (task: Any, controller: Any) -> Boolean,
        val menuShowing: (controller: Any) -> Boolean,
        val displayContent: (task: Any) -> Any?,
        val ignoreExpandRegion: (controller: Any, displayContent: Any) -> Boolean,
        val captionSize: () -> CaptionSize?,
        val visibleBounds: (controller: Any, task: Any) -> ScreenRect?,
        val displayBounds: (displayContent: Any) -> ScreenRect?,
    )

    /** 放行后计算窗外区域所需的宿主对象与缩放比。 */
    data class Window(
        val task: Any,
        val controller: Any,
        val displayContent: Any,
        val visible: ScreenRect,
        val display: ScreenRect,
        val scaleX: Float,
        val scaleY: Float,
    )

    sealed interface Verdict {
        /** 可以改写触摸区。 */
        data class Expand(val window: Window) : Verdict

        /** 不改写触摸区；[detail] 是随原因码输出的附加信息。 */
        data class Skip(val reason: Reason, val detail: String = "") : Verdict
    }

    /**
     * 逐道闸门判定是否改写本次触摸区，依据如下：
     * - 档位：底部横条档不做防穿透，不改写触摸区。
     * - 窗口形态：只有普通小窗参与「关闭小窗」，其余形态由宿主管理。
     * - 菜单与扩展区：宿主报告菜单正在显示，或声明忽略触摸区扩展时，不改写。
     * - 缩放比：caption 尺寸与窗口可见边界的比例是坐标换算的依据，两轴比例不一致时换算结果
     *   不可信，放弃改写；这项校验不能放宽，输入法高度变化时同样适用。
     */
    fun evaluate(mode: OutsideTapCloseMode, reads: Reads): Verdict {
        val task = reads.task() ?: return Verdict.Skip(Reason.NO_TASK)
        val controller = reads.controller() ?: return Verdict.Skip(Reason.NO_CONTROLLER)
        if (mode == OutsideTapCloseMode.Disabled) return Verdict.Skip(Reason.MODE_OFF)
        // 底部横条档不做防穿透：触摸区保持窗口原样，窗外点击照常落到下层应用。
        if (mode == OutsideTapCloseMode.BottomTap) return Verdict.Skip(Reason.BOTTOM_TAP_NO_GUARD)
        if (!reads.isOrdinaryZoom(task, controller)) return Verdict.Skip(Reason.NOT_ZOOM)
        if (reads.menuShowing(controller)) return Verdict.Skip(Reason.MENU_SHOWING)
        val displayContent = reads.displayContent(task) ?: return Verdict.Skip(Reason.NO_DISPLAY)
        if (reads.ignoreExpandRegion(controller, displayContent)) return Verdict.Skip(Reason.IGNORE_REGION)
        val caption = reads.captionSize() ?: return Verdict.Skip(Reason.NOT_VIEW)
        val visible = reads.visibleBounds(controller, task) ?: return Verdict.Skip(Reason.NO_BOUNDS)
        val display = reads.displayBounds(displayContent) ?: return Verdict.Skip(Reason.NO_DISPLAY_BOUNDS)
        if (caption.width <= 0 || caption.height <= 0) return Verdict.Skip(Reason.CAPTION_ZERO)
        if (visible.isEmpty || display.isEmpty) return Verdict.Skip(Reason.BOUNDS_EMPTY)
        val scaleX = (visible.right - visible.left).toFloat() / caption.width
        val scaleY = (visible.bottom - visible.top).toFloat() / caption.height
        if (!scaleUsable(scaleX, scaleY)) return Verdict.Skip(Reason.SCALE_INVALID)
        if (abs(scaleX - scaleY) > CAPTION_SCALE_TOLERANCE) {
            return Verdict.Skip(Reason.SCALE_MISMATCH, detail = scaleX.toString() + "_" + scaleY)
        }
        return Verdict.Expand(Window(task, controller, displayContent, visible, display, scaleX, scaleY))
    }

    /**
     * 窗口的可见边界：输入法避让后的边界非空时优先采用，否则取普通可见边界。
     *
     * 输入法避让会平移、裁短小窗，普通可见边界不能代表避让状态；
     * 避让边界为空说明输入法未介入该窗口，[ordinary] 只在这种情况下读取。
     */
    fun visibleBounds(imeAdjusted: ScreenRect?, ordinary: () -> ScreenRect?): ScreenRect? =
        if (imeAdjusted != null && !imeAdjusted.isEmpty) imeAdjusted else ordinary()

    /** 状态栏排除区：显示区顶部起 [barHeight] 高的一条；高度不大于 0 时无需排除，返回 null。 */
    fun statusBarExclusion(display: ScreenRect, barHeight: Int): ScreenRect? =
        if (barHeight <= 0) {
            null
        } else {
            ScreenRect(display.left, display.top, display.right, display.top + barHeight)
        }

    /**
     * 输入法排除区：当前输入法区域与过渡闸门记住的最近区域取并集，两者都没有时返回 null。
     * 输入法短暂不可见时触摸区可能为空或仍是旧尺寸，只减当前区域会把键盘位置留给窗外点击。
     */
    fun imeExclusion(current: ScreenRect?, remembered: ScreenRect?): ScreenRect? {
        val merged =
            when {
                remembered == null -> current
                current == null -> remembered
                else -> current.union(remembered)
            }
        return merged?.takeUnless { it.isEmpty }
    }

    /**
     * 把屏幕坐标下的一个矩形单元映射回 caption 坐标系。
     *
     * 左上角向下取整、右下角向上取整：宁可多覆盖一点也不能漏掉像素。
     * 映射结果为空时返回 null。
     */
    fun toCaptionSpace(
        cell: ScreenRect,
        visible: ScreenRect,
        scaleX: Float,
        scaleY: Float,
    ): ScreenRect? {
        val left = floor((cell.left - visible.left) / scaleX).toInt()
        val top = floor((cell.top - visible.top) / scaleY).toInt()
        val right = ceil((cell.right - visible.left) / scaleX).toInt()
        val bottom = ceil((cell.bottom - visible.top) / scaleY).toInt()
        val local = ScreenRect(left, top, right, bottom)
        return local.takeUnless { it.isEmpty }
    }

    private fun scaleUsable(scaleX: Float, scaleY: Float): Boolean =
        scaleX.isFinite() && scaleY.isFinite() && scaleX > 0f && scaleY > 0f
}
