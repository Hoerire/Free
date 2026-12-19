package io.github.hoerire.free.logic

import kotlin.math.abs

/**
 * 一次外观切换的决定：套白条、恢复原生外观，或不处理。
 */
internal sealed class FloatHandleWhiteBarAppearance {
    /** 不处理：拖动中外观交给系统自己的动画，或目标状态不需要切换外观。 */
    object None : FloatHandleWhiteBarAppearance()

    /**
     * 套白条。
     *
     * @property reposition 是否同时把容器摆到距边 8dp 的位置。收起动画开始时为 false：
     *   位置由系统的 spring 动画负责，不在动画开始时改写 translationX。
     */
    data class Apply(val reposition: Boolean) : FloatHandleWhiteBarAppearance()

    /**
     * 恢复原生外观。
     *
     * @property mode 贴边浮标所处的系统模式。半隐藏态同时回到原生的位置与透明度，其余模式只恢复宽度、背景与图标。
     * @property clear 是否清除「已套白条」的登记。清除后外观不再由贴边白条接管，后续的恢复直接跳过该贴边浮标。
     */
    data class Restore(val mode: Int, val clear: Boolean) : FloatHandleWhiteBarAppearance()
}

/**
 * 贴边白条的外观切换判定：宿主的各个入口执行到模块侧时，决定套白条、恢复原生外观，还是不处理。
 *
 * 贴边白条只替换贴边浮标收起态（半隐藏态）的外观，交互沿用系统逻辑，判定因此遵循三条：
 * - 只在半隐藏态套白条，其余模式恢复原生外观。展开过程使用容器宽度与图标列表布局，
 *   保持 4dp 宽的容器会让整个展开过程被裁切，表现为点击没有响应；
 * - 拖动中不处理：长按拖动的外观由系统的自由态动画负责，松手后模式回到半隐藏态时再收成白条；
 * - 贴边白条未生效时恢复原生外观并清除登记，设置持续关闭时模块不再改动贴边浮标的外观。
 *
 * 宿主状态以值或 lambda 传入；lambda 只在判定需要时求值，宿主读取因此保持按需执行。
 */
internal object FloatHandleWhiteBarRules {
    /** 系统模式：1/8 = 不可见，2 = 展开（图标列表），4 = 半隐藏（收起），16 = 长按拖动自由态。 */
    const val MODE_NONE = 8
    const val MODE_FULL = 2
    const val MODE_HALF = 4
    const val MODE_FREE = 16

    /** doScrollHandleView 的滚动状态：置为该值后由厂商代码继续执行位移与边界钳位。 */
    const val SCROLL_STATE_SCROLLING = 1

    /**
     * 贴边白条的生效条件：系统为 ColorOS 17 及以上，且「贴边白条」开关打开。
     *
     * 两个条件缺一则不生效，与设置界面的置灰条件一致：不受支持的系统版本上，已保存的开关状态不生效。
     *
     * @param settingOn 「贴边白条」开关是否打开；系统版本受支持时才读取。
     */
    fun active(supported: Boolean, settingOn: () -> Boolean): Boolean = supported && settingOn()

    /** 贴边浮标是否处于半隐藏态（收起）：白条只在这一形态接管外观与收起位置。 */
    fun isHalfHidden(mode: Int?): Boolean = mode == MODE_HALF

    /**
     * 模式已经确定之后的外观：setCurrentMode 与 updateIconStyle 执行之后共用。
     *
     * - 拖动中不处理；
     * - 贴边白条未生效时恢复原生外观并清除登记：设置变更的通知可能晚于这次模式变化，
     *   不恢复会让贴边浮标停留在白条外观；
     * - 半隐藏态套白条，并摆到距边 8dp 的位置；
     * - 其余模式恢复原生外观并保留登记。
     */
    fun settle(active: Boolean, dragging: Boolean, mode: Int): FloatHandleWhiteBarAppearance = when {
        dragging -> FloatHandleWhiteBarAppearance.None
        !active -> FloatHandleWhiteBarAppearance.Restore(mode, clear = true)
        isHalfHidden(mode) -> FloatHandleWhiteBarAppearance.Apply(reposition = true)
        else -> FloatHandleWhiteBarAppearance.Restore(mode, clear = false)
    }

    /**
     * 设置变更投递到贴边浮标视图之后的外观。
     *
     * 贴边白条未生效时恢复原生外观并清除登记，拖动中同样恢复：设置持续关闭时模块不得改动贴边浮标的外观。
     * 贴边白条生效时只处理已收起（半隐藏态）的贴边浮标，让它立刻换成白条，不必等到下一次交互。
     *
     * @param mode 贴边浮标当前所处的系统模式。
     * @param dragging 是否正在拖动；贴边白条生效且处于半隐藏态时才读取。
     */
    fun onSettingChanged(active: Boolean, mode: Int, dragging: () -> Boolean): FloatHandleWhiteBarAppearance = when {
        !active -> FloatHandleWhiteBarAppearance.Restore(mode, clear = true)
        isHalfHidden(mode) && !dragging() -> FloatHandleWhiteBarAppearance.Apply(reposition = true)
        else -> FloatHandleWhiteBarAppearance.None
    }

    /**
     * 展开或收起动画开始之前的外观；贴边白条生效时才会进入。
     *
     * 容器几何必须在动画开始前切到目标形态：展开动画使用容器宽度与图标列表布局，
     * 动画结束后才恢复会让整个展开过程被 4dp 宽的容器裁切。
     * 收起动画开始时只套白条，位置交给系统的 spring 动画。
     *
     * @param toMode 动画的目标模式。
     * @param dragging 是否正在拖动；目标为半隐藏态时才读取。
     */
    fun beforeAnimateToMode(toMode: Int, dragging: () -> Boolean): FloatHandleWhiteBarAppearance = when {
        toMode == MODE_FULL -> FloatHandleWhiteBarAppearance.Restore(MODE_FULL, clear = false)
        isHalfHidden(toMode) && !dragging() -> FloatHandleWhiteBarAppearance.Apply(reposition = false)
        else -> FloatHandleWhiteBarAppearance.None
    }

    /**
     * 刷新入口 exeRefreshOption 执行之后的外观；贴边白条生效时才会进入。
     *
     * 刷新入口在 updateIconStyle 之后把容器背景写回系统颜色，半隐藏态因此要补一次白条，否则转屏后白条变回色块。
     * 拖动中不处理。
     *
     * @param dragging 是否正在拖动；先读取，正在拖动时不读取模式。
     * @param mode 贴边浮标当前所处的系统模式；不在拖动时才读取。
     */
    fun afterOptionRefreshed(dragging: () -> Boolean, mode: () -> Int): FloatHandleWhiteBarAppearance =
        if (dragging() || !isHalfHidden(mode())) FloatHandleWhiteBarAppearance.None
        else FloatHandleWhiteBarAppearance.Apply(reposition = true)

    /**
     * 位移是否以竖向为主：|dy| >= |dx| 且 dy 不为 0。
     *
     * 厂商 doScrollHandleView 要求整段位移与竖直方向的夹角不超过约 20°（SCROLL_MIN_ANGEL = 0.363）。
     * 白条只有 4dp 宽，沿白条上下滑动时总带一点向内位移，首个 MOVE 就被判为「向内拉」，mScrollState 被置 0，
     * 整段手势作废（日志：right side over min angel），表现为必须先长按才能拖动。
     * 以竖向为主的位移由模块侧提前置为滚动状态，厂商代码随后继续执行位移与边界钳位；
     * 横向内拉不满足该条件，仍按厂商行为不响应。
     */
    fun isVerticalScroll(dx: Float, dy: Float): Boolean = abs(dy) >= abs(dx) && abs(dy) > 0f

    /**
     * 是否需要模块侧写入滚动状态：当前不是滚动状态时才写入，已是滚动状态时不重复写入、不输出日志。
     */
    fun needsScrollStart(scrollState: Int?): Boolean = scrollState != SCROLL_STATE_SCROLLING
}
