package io.github.hoerire.free.logic

/**
 * 贴边白条的尺寸取值：恢复原生外观时用哪个宽度、收起位置用哪个屏幕宽度。
 *
 * 白条宽度、距边距离与收起位置的换算见 [FloatHandleBarGeometry]。
 * 容器宽度与屏幕宽度各有两个来源，顺序固定：布局参数或控制器给出的值优先，读不到可用值时才退回下一个来源。
 * 退回来源以 lambda 传入，前一来源可用时不读取。
 */
internal object FloatHandleWhiteBarGeometry {

    /** 白条胶囊的圆角半径：取宽度的一半，两端为半圆。 */
    fun cornerRadiusPx(barWidthPx: Int): Float = barWidthPx / 2f

    /**
     * 首次套白条之前容器的宽度，恢复原生外观时使用。
     *
     * @param layoutWidth 容器布局参数里的宽度；为正数时直接采用。
     * @param controllerWidth 浮标控制器给出的容器宽度；布局宽度不可用时才读取。
     * @param barWidthPx 前两个来源都不可用时的取值。此时原生宽度无从得知，恢复后容器保持白条宽度。
     */
    fun originalWidthPx(layoutWidth: Int?, controllerWidth: () -> Int?, barWidthPx: Int): Int =
        layoutWidth?.takeIf { it > 0 } ?: controllerWidth() ?: barWidthPx

    /**
     * 恢复原生外观时的目标宽度：浮标控制器给出的容器宽度优先，其次是首次套白条之前记下的宽度。
     *
     * 优先取控制器给出的当前值，它是宿主此刻计算的容器宽度；首次记下的宽度是控制器取不到值时的退回来源。
     * 两者都取不到时返回 null，容器宽度保持不变。
     */
    fun restoreWidthPx(controllerWidth: Int?, rememberedWidth: Int?): Int? =
        controllerWidth ?: rememberedWidth

    /**
     * 需要写回容器的宽度；目标宽度缺失、不为正数、或与当前宽度相同时返回 null。
     *
     * 宽度相同不写回：宿主高频调用外观处理，每次都提交布局参数会反复触发布局。
     *
     * @param currentWidth 容器当前布局参数里的宽度；布局参数缺失时为 null。
     */
    fun widthToWrite(currentWidth: Int?, targetWidth: Int?): Int? =
        targetWidth?.takeIf { it > 0 && it != currentWidth }

    /**
     * 收起位置所用的屏幕宽度。
     *
     * @param controllerWidth 浮标控制器给出的屏幕宽度；为正数时直接采用。
     * @param displayWidth 容器所在显示的宽度；控制器没有给出可用值时才读取，同样须为正数。
     */
    fun screenWidthPx(controllerWidth: Int?, displayWidth: () -> Int?): Int? =
        controllerWidth?.takeIf { it > 0 } ?: displayWidth()?.takeIf { it > 0 }
}
