package io.github.hoerire.free.config

/**
 * 侧滑手势的方向动作；存储值属于已发布配置格式，不得改作其他含义。
 *
 * - [ZoomUpMoreDown]（0）：上滑切「小窗 ↔ 全屏」，下滑打开「更多」；
 * - [ZoomDownMoreUp]（3）：上滑打开「更多」，下滑切「小窗 ↔ 全屏」；
 * - [OnlyUpZoom]（5）：只接管上滑（切窗口形态），下滑不动作、交给系统；
 * - [OnlyDownMore]（6）：只接管下滑（打开「更多」），上滑不动作、交给系统；
 * - [Disabled]（4）：跟随系统，不接管边缘内滑（别名沿用旧值「关闭」）。
 *
 * 列表顺序就是界面顺序：两个双向方案在前，两个单向方案跟在后面，
 * **跟随系统排在最后**。
 *
 * 历史值 1（下滑切窗）与 2（下滑更多）已删除且不得复用；新的单向方案用 5 / 6，
 * 这样旧安装里遗留的 1 / 2 仍按 [fromStoredValue] 回落到 0，不会被解读成新动作。
 */
internal enum class PredictiveBackMode(val storedValue: Int) {
    ZoomUpMoreDown(0),
    ZoomDownMoreUp(3),
    /** 仅上滑：上滑切窗口形态；下滑不做动作，交给系统。 */
    OnlyUpZoom(5),
    /** 仅下滑：下滑打开「更多」；上滑不做动作，交给系统。 */
    OnlyDownMore(6),
    /** 跟随系统：不接管侧滑，按系统原本的返回手势走。 */
    Disabled(4),
    ;

    companion object {
        fun fromStoredValue(value: Int): PredictiveBackMode =
            entries.firstOrNull { it.storedValue == value } ?: ZoomUpMoreDown
    }
}
