package io.github.hoerire.free.logic.fluidcloud

/**
 * 灵动通知胶囊外观的纯判断：本模块发布的胶囊统一使用透明无边框外观，系统原生胶囊保持原样。
 *
 * 胶囊视图（插件 CapsuleView）的底板与前景描边分别是它的 background / foreground drawable；
 * 系统原生流体云胶囊同样使用这个类，所以「只作用于本模块发布的胶囊」必须由调用方先给出
 * [moduleCapsule] 事实。这里不碰 Android 视图，也不读设置，平台细节由调用方（hook/）转发。
 */
internal object FluidCloudCapsuleAppearance {
    /** 是否应使用透明无边框外观：只在本模块发布的胶囊（灵动通知）上成立，系统胶囊不受影响。 */
    fun shouldUseTransparentBackground(moduleCapsule: Boolean): Boolean = moduleCapsule

    /**
     * 胶囊背景的目标透明度（0 全透明，255 原不透明）。
     *
     * 本模块胶囊为 0，完全隐去底板；不是本模块发布的胶囊保持调用方给出的原始透明度。
     */
    fun backgroundAlpha(moduleCapsule: Boolean, originalAlpha: Int): Int =
        if (shouldUseTransparentBackground(moduleCapsule)) 0 else restoredAlpha(originalAlpha)

    /** 恢复背景或边框时使用的原透明度：钳到 0–255，原值异常时按不透明处理。 */
    fun restoredAlpha(savedAlpha: Int): Int = savedAlpha.coerceIn(0, 255)

    /** 胶囊前景描边（边框）的目标透明度：本模块胶囊为 0 去掉边框，系统胶囊保持原值。 */
    fun borderAlpha(moduleCapsule: Boolean, originalAlpha: Int): Int =
        if (shouldUseTransparentBackground(moduleCapsule)) 0 else restoredAlpha(originalAlpha)

    /**
     * 是否把前景（文字、图标）改成状态栏前景色：只在本模块胶囊上成立。
     *
     * 与滚动通知同一条规则：亮色页面状态栏前景是黑色，深色页面是白色。
     */
    fun shouldAdaptForeground(moduleCapsule: Boolean): Boolean =
        shouldUseTransparentBackground(moduleCapsule)

    /**
     * 是否给胶囊左侧图标套状态栏前景色滤镜（SRC_IN）。
     *
     * 只在本模块发布、且图标确由模块生成的单色字形（透明底 + 单色字形）时成立：
     * 只有这种字形经 SRC_IN 才会正确变成前景色；跟随系统时交给插件的是原色图标
     * （应用图标/备用图），SRC_IN 会把整块不透明区域涂成单一颜色，变成实心圆点。
     * 系统原生胶囊不改，永远不套。
     */
    fun shouldTintIcon(moduleCapsule: Boolean, monochromeGlyph: Boolean): Boolean =
        shouldUseTransparentBackground(moduleCapsule) && monochromeGlyph
}
