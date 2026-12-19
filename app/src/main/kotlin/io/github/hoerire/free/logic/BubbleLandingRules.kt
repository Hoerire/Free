package io.github.hoerire.free.logic

/**
 * 新气泡的出现位置。
 *
 * @property fromRuntime 为真时 [x]、[y] 是上一条气泡的像素坐标，否则是落点存储里 0–100 的百分比。
 * @property dock 贴边方向：0 浮动，-1 左贴边，1 右贴边。
 */
internal data class BubbleLanding(
    val x: Int,
    val y: Int,
    val dock: Int,
    val fromRuntime: Boolean,
)

/**
 * 新气泡落点的判定。
 *
 * 上一条气泡的浮动位置作为下一条气泡的落点；贴边状态不参与，贴边收起或拖到边缘不覆盖它。
 * 即时建议必须出现在自由位置：贴边表示「用户停在此处」，按设计不参与自动收起，继承上一条的贴边落点
 * 会让建议气泡一出现即贴边，长期滞留且不计入「气泡停留」。「只通知」的气泡既不能点击也不能拖动，
 * 贴边后不计时，同样无法收回，因此只通知的气泡始终浮动。
 */
internal object BubbleLandingRules {
    /**
     * @param hasRuntimePosition 已记录上一条气泡的浮动位置。
     * @param sameOrientation 运行位置记录时的屏幕方向与当前一致；方向切换后旧方向的运行位置作废。
     * @param freePositionRequired 条目必须出现在自由位置（即时建议）。
     * @param runtimeDock 上一条气泡记录的贴边方向。
     * @param persistedX 落点存储里的横向位置（百分比）；只在运行位置不可用时读取。
     * @param persistedY 落点存储里的纵向位置（百分比）；只在运行位置不可用时读取。
     * @param persistedDock 落点存储里的贴边方向；只在运行位置不可用且条目允许贴边时读取。
     */
    fun landing(
        hasRuntimePosition: Boolean,
        sameOrientation: Boolean,
        freePositionRequired: Boolean,
        noticeOnly: Boolean,
        runtimeX: Int,
        runtimeY: Int,
        runtimeDock: Int,
        persistedX: () -> Int,
        persistedY: () -> Int,
        persistedDock: () -> Int,
    ): BubbleLanding {
        val useRuntime = hasRuntimePosition && sameOrientation && !(freePositionRequired && runtimeDock != 0)
        if (useRuntime) {
            return BubbleLanding(
                x = runtimeX,
                y = runtimeY,
                dock = if (noticeOnly) 0 else runtimeDock,
                fromRuntime = true,
            )
        }
        return BubbleLanding(
            x = persistedX(),
            y = persistedY(),
            dock = if (noticeOnly || freePositionRequired) 0 else persistedDock(),
            fromRuntime = false,
        )
    }
}
