package io.github.hoerire.free.hook

import android.graphics.Point
import android.view.View
import io.github.hoerire.free.logic.FloatHandleWhiteBarGeometry
import io.github.hoerire.free.logic.FloatHandleWhiteBarRules
import io.github.hoerire.free.runtime.OemReflection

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
