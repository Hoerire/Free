package io.github.hoerire.free.logic

/**
 * 自动贴边收窗时写进贴边浮标信息的屏幕方向及其来源。
 *
 * 点开贴边浮标时，系统按贴边浮标信息里的 appOrientation 重算普通小窗的尺寸。
 * 方向缺失时按未指定处理，横屏应用会被算成竖屏的普通小窗，因此收窗前必须定下方向。
 *
 * 取值沿用 ActivityInfo.screenOrientation：[LANDSCAPE] 为横屏，[PORTRAIT] 为竖屏，
 * [UNSPECIFIED] 表示取不到方向，保持系统默认行为。
 */
internal object AutoDockActionOrientation {
    const val UNSPECIFIED = -2
    const val LANDSCAPE = 0
    const val PORTRAIT = 1

    /** 方向来源的标识，同时是日志码 `AUTO_DOCK_ORIENT_*` 中 `src` 后的取值。 */
    const val SOURCE_REMEMBERED = "remembered"
    const val SOURCE_DECLARED = "declared"
    const val SOURCE_CONFIGURATION = "config"
    const val SOURCE_BOUNDS = "bounds"
    const val SOURCE_NONE = "none"

    /** 前台时刻记下的方向只在这一次收窗里可信：超过该时长即不再采用。 */
    const val REMEMBERED_TTL_MS = 30_000L

    /** 选定的方向与来源。 */
    class Choice(val orientation: Int, val source: String)

    /** 宿主 configuration.orientation（1 为竖屏、2 为横屏）换成 ActivityInfo 的方向取值；其余取值视为未指定。 */
    fun ofConfiguration(configurationOrientation: Int?): Int =
        when (configurationOrientation) {
            2 -> LANDSCAPE
            1 -> PORTRAIT
            else -> UNSPECIFIED
        }

    /** 按 bounds 的横竖定方向；宽高任一不大于 0 时视为未指定。 */
    fun ofBounds(widthPx: Int, heightPx: Int): Int {
        if (widthPx <= 0 || heightPx <= 0) return UNSPECIFIED
        return if (widthPx > heightPx) LANDSCAPE else PORTRAIT
    }

    /**
     * 依次取第一个给出方向的来源：前台时刻记下的 → 声明值 → 任务配置 → bounds 横竖。
     *
     * 声明值来自 ActivityInfo.screenOrientation。游戏常用 SCREEN_ORIENTATION_UNSPECIFIED
     * （日志显示 CF 即如此），声明值因此拿不到，只能看任务当前实际是横还是竖。
     *
     * @param remembered 前台时刻记下的方向。
     * @param declared 任务顶层 Activity 声明的方向。
     * @param fromConfiguration 任务 configuration 的方向。
     * @param fromBounds 任务 bounds 的横竖。
     * @return 四个来源都取不到时方向为 [UNSPECIFIED]，来源为 [SOURCE_NONE]。
     */
    fun resolve(
        remembered: () -> Int,
        declared: () -> Int,
        fromConfiguration: () -> Int,
        fromBounds: () -> Int,
    ): Choice {
        val fromMemory = remembered()
        if (fromMemory >= 0) return Choice(fromMemory, SOURCE_REMEMBERED)
        val declaredValue = declared()
        if (declaredValue >= 0) return Choice(declaredValue, SOURCE_DECLARED)
        val configurationValue = fromConfiguration()
        if (configurationValue >= 0) return Choice(configurationValue, SOURCE_CONFIGURATION)
        val boundsValue = fromBounds()
        if (boundsValue >= 0) return Choice(boundsValue, SOURCE_BOUNDS)
        return Choice(UNSPECIFIED, SOURCE_NONE)
    }
}
