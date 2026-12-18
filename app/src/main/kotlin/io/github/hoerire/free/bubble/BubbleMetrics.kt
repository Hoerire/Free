package io.github.hoerire.free.bubble

import io.github.hoerire.free.config.ModulePreferences

/**
 * 气泡的几何基准与外观读取口。
 *
 * 视觉层（气泡、展开层、内容卡）只依赖该接口，不直接读取 Settings 快照与偏好键。
 * 外观参数因此只有单一来源；hook 更换配置通道时，视觉层无需改动。
 */
internal interface BubbleVisualConfig {
    /** 横向位置（屏幕宽度百分比，0–100）。 */
    fun positionX(landscape: Boolean): Int

    /** 纵向位置（屏幕高度百分比，0–100）。 */
    fun positionY(landscape: Boolean): Int

    /** -1 左贴边，0 不贴边，1 右贴边。 */
    fun dockEdge(landscape: Boolean): Int

    /** 气泡整体缩放（60–140，100 为 92dp 原尺寸）。 */
    fun bubbleSizePercent(): Int

    /** 通知图标半径（60–150，100 为 20dp）。 */
    fun iconSizePercent(): Int

    /** 应用角标尺寸（50–180，100 为 16dp）。 */
    fun badgeSizePercent(): Int

    /** 装饰动效是否常驻（呼吸环、色散边）。关闭后只在交互时重绘。 */
    fun continuousMotion(): Boolean
}

/**
 * 展开列表的外观：直接取自当前气泡设置。
 *
 * 展开后的每个气泡与屏幕上的气泡使用同一套比例绘制：用户修改气泡大小 / 图标大小 /
 * 角标大小或动效常驻时，展开列表随之变化。
 */
internal data class BubbleStackAppearance(
    /** 气泡整体缩放（0.6–1.4）。 */
    val bubbleScale: Float,
    /** 通知图标缩放（0.6–1.5）。 */
    val iconScale: Float,
    /** 应用角标缩放（0.5–1.8）。 */
    val badgeScale: Float,
    /** 是否播放「跳动」动效（跟随「动效常驻」开关）。 */
    val animate: Boolean,
)

/** 视觉层共用的数值基准；单位一律 dp，绘制时再乘密度。 */
internal object BubbleMetrics {
    const val DEFAULT_PORTRAIT_X = 88
    const val DEFAULT_PORTRAIT_Y = 88
    const val DEFAULT_LANDSCAPE_X = 92
    const val DEFAULT_LANDSCAPE_Y = 82

    /** 尺寸比例的上下限直接取自设置定义，避免视觉层与设置页各写一套区间。 */
    const val MIN_BUBBLE_SIZE_PERCENT = ModulePreferences.MIN_BUBBLE_SIZE_PERCENT
    const val MAX_BUBBLE_SIZE_PERCENT = ModulePreferences.MAX_BUBBLE_SIZE_PERCENT

    const val MIN_ICON_SIZE_PERCENT = ModulePreferences.MIN_BUBBLE_ICON_PERCENT
    const val MAX_ICON_SIZE_PERCENT = ModulePreferences.MAX_BUBBLE_ICON_PERCENT

    const val MIN_BADGE_SIZE_PERCENT = ModulePreferences.MIN_BUBBLE_BADGE_PERCENT
    const val MAX_BADGE_SIZE_PERCENT = ModulePreferences.MAX_BUBBLE_BADGE_PERCENT

    /** 内容卡的偏好位置；实际取值仍由设置快照统一收口（见 `ModulePreferences`）。 */
    const val CONTENT_AUTO = 0
    const val CONTENT_ABOVE = 1
    const val CONTENT_BELOW = 2
}
