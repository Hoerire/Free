package io.github.hoerire.free.logic

import io.github.hoerire.free.config.OutsideTapCloseMode
import io.github.hoerire.free.gesture.ScreenRect

/**
 * 窗外点击的放行条件：按下能否开始跟踪，以及落点是否属于「窗外」。
 *
 * 落点属于「窗外」须同时成立：在状态栏以下的显示区内；宿主未声明忽略扩展区、菜单未展开；
 * 不被输入法覆盖或处于输入法过渡期；不在宿主排除区与其它小窗的可点区域内；
 * 不在本窗口的可见边界内。任一条件不成立即判否，按下与抬手各核对一次。
 */
internal object OutsideTapCloseReleasePolicy {

    /**
     * 按下能否开始跟踪：档位生效、宿主可响应事件、单指、触摸屏手指。
     *
     * 多指与鼠标、触控笔事件不属于点击窗外，跟踪它们会在抬手时误关窗口。
     */
    fun pressTrackable(
        mode: OutsideTapCloseMode,
        canRespondEvent: () -> Boolean,
        singleFinger: () -> Boolean,
        fromTouchscreen: () -> Boolean,
    ): Boolean =
        mode != OutsideTapCloseMode.Disabled &&
            canRespondEvent() &&
            singleFinger() &&
            fromTouchscreen()

    /**
     * 宿主状态的读取口。每个函数只在轮到对应条件时调用，调用顺序即条件顺序；
     * 输入法读取会更新过渡闸门，条件未轮到时不得读取。
     * 显示内容对象由 [displayContent] 读出后原样回传给后续依赖它的读取，读取口不必自行保存。
     */
    interface Reads {
        /** 状态栏高度；宿主上下文不可用时为 null。 */
        fun statusBarHeight(): Int?

        fun displayContent(): Any?

        fun ignoreExpandRegion(displayContent: Any): Boolean

        fun menuShowing(): Boolean

        fun imeBlocks(displayContent: Any): Boolean

        fun insideTapExcluded(displayContent: Any): Boolean

        fun insideOtherTouchableRegion(): Boolean

        fun visibleBounds(): ScreenRect?
    }

    /** 落点 ([x], [y]) 是否属于「窗外」。 */
    fun pointOutside(x: Int, y: Int, reads: Reads): Boolean {
        val barHeight = reads.statusBarHeight() ?: return false
        if (y < barHeight) return false
        val displayContent = reads.displayContent() ?: return false
        if (reads.ignoreExpandRegion(displayContent)) return false
        if (reads.menuShowing()) return false
        if (reads.imeBlocks(displayContent)) return false
        if (reads.insideTapExcluded(displayContent)) return false
        if (reads.insideOtherTouchableRegion()) return false
        val visible = reads.visibleBounds() ?: return false
        return !visible.isEmpty && !visible.contains(x, y)
    }
}
