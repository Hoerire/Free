package io.github.hoerire.free.hook

/**
 * 面板（通知中心 / 控制中心）展开状态的纯逻辑。
 *
 * 两条通道含义不同，不能混用：
 * - fraction 是逐帧的连续值，**> 0 立刻算展开**（手指一动就停滚动条）；
 * - 收起必须由更可信的 `isFullyCollapsed` / 触摸抬手后的最终判定确认——
 *   fraction 可能停在非 0（ColorOS 上出现过），也可能在拖动起点短暂为 0。
 *
 * 可单独实例化，便于在 JVM 单测里覆盖状态翻转。
 */
internal class PanelExpansionTracker(
    private val threshold: Float = DEFAULT_THRESHOLD,
) {
    @Volatile
    var expanded: Boolean = false
        private set

    @Volatile
    var fraction: Float = 0f
        private set

    /** 逐帧比例上报；返回展开状态是否翻转。fraction 回到 0 不直接判定收起。 */
    fun onFraction(value: Float): Boolean {
        if (!value.isFinite()) return false
        fraction = value.coerceIn(0f, 1f)
        if (fraction <= threshold) return false
        return setExpanded(true)
    }

    /**
     * 最终判定上报。收起时把 fraction 一并清零：
     * 面板已经确认收起，残留的旧比例不能再把状态顶回来。
     */
    fun onExpanded(value: Boolean): Boolean {
        if (!value) fraction = 0f
        return setExpanded(value)
    }

    private fun setExpanded(value: Boolean): Boolean {
        if (expanded == value) return false
        expanded = value
        return true
    }

    companion object {
        const val DEFAULT_THRESHOLD = 0.01f
    }
}
