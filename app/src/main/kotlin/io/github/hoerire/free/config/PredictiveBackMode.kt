package io.github.hoerire.free.config

/**
 * 侧滑手势的方向动作；存储值属于已发布配置格式，不得改作其他含义。
 *
 * 界面顺序（= [entries] 顺序）：
 * 1. [Disabled]（4）：跟随系统，不接管、不改写任何事件（默认）；
 * 2. 上滑：[OnlyUpZoom]（5）切窗 / [OnlyUpMore]（6）更多；
 * 3. 下滑：[OnlyDownZoom]（7）切窗 / [OnlyDownMore]（8）更多；
 * 4. 合并：[ZoomUpMoreDown]（0）上滑切窗 + 下滑更多 / [ZoomDownMoreUp]（3）上滑更多 + 下滑切窗。
 *
 * 单向方案只对选中的方向动作，另一个方向不注入取消，按系统原本的返回手势走。
 *
 * 历史值 1（下滑切窗）与 2（下滑更多）已删除且不得复用；新的单向方案用 5～8，
 * 旧安装里遗留的 1 / 2 仍按 [fromStoredValue] 回落到 0，不会被解读成新动作。
 */
internal enum class PredictiveBackMode(val storedValue: Int) {
    /** 跟随系统：不接管侧滑，完全不改写事件。默认。 */
    Disabled(4),
    /** 仅上滑：上滑切窗口形态；下滑交给系统。 */
    OnlyUpZoom(5),
    /** 仅上滑：上滑打开「更多」；下滑交给系统。 */
    OnlyUpMore(6),
    /** 仅下滑：下滑切窗口形态；上滑交给系统。 */
    OnlyDownZoom(7),
    /** 仅下滑：下滑打开「更多」；上滑交给系统。 */
    OnlyDownMore(8),
    /** 双向：上滑切窗，下滑更多。 */
    ZoomUpMoreDown(0),
    /** 双向：上滑更多，下滑切窗。 */
    ZoomDownMoreUp(3),
    ;

    companion object {
        fun fromStoredValue(value: Int): PredictiveBackMode =
            entries.firstOrNull { it.storedValue == value } ?: ZoomUpMoreDown
    }
}
