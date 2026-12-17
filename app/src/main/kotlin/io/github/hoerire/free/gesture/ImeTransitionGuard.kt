package io.github.hoerire.free.gesture

/** 屏幕坐标的整数矩形；纯逻辑类型，不依赖 Android，便于单测。 */
internal data class ScreenRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val isEmpty: Boolean
        get() = left >= right || top >= bottom

    fun contains(x: Int, y: Int): Boolean =
        !isEmpty && x >= left && x < right && y >= top && y < bottom

    fun union(other: ScreenRect): ScreenRect =
        when {
            isEmpty -> other
            other.isEmpty -> this
            else -> ScreenRect(
                minOf(left, other.left),
                minOf(top, other.top),
                maxOf(right, other.right),
                maxOf(bottom, other.bottom),
            )
        }

    fun sameGeometry(other: ScreenRect): Boolean =
        left == other.left && top == other.top && right == other.right && bottom == other.bottom
}

/**
 * 输入法过渡期的防误判闸门。
 *
 * 输入法弹出、收起、切换输入法或高度变化时，输入法窗口的可见性、触摸区和任务避让
 * 边界并不同步更新：某个瞬间窗口可能暂时不可见，或触摸区还是空/旧尺寸。窗外点击
 * 关闭如果只看这一瞬间的输入法状态，就会把键盘上的点按当成窗外点击，偶发地关掉小窗。
 *
 * 这里按事件流记住最近一次已知的输入法区域，并在输入法出现、消失、几何变化或拿不到
 * 区域窗口期内一律保守拒绝关闭；输入法稳定后，区域之外的真实窗外点击照常放行。
 *
 * 纯状态机，不依赖 Android，便于单测。
 */
internal class ImeTransitionGuard(
    private val transitionHoldMs: Long = DEFAULT_TRANSITION_HOLD_MS,
    private val regionMemoryMs: Long = DEFAULT_REGION_MEMORY_MS,
) {
    private var visible = false
    private var taskImeActive = false
    private var region: ScreenRect? = null
    private var regionAt = Long.MIN_VALUE
    private var holdUntil = Long.MIN_VALUE

    /**
     * 更新一次输入法状态。
     *
     * @param visible 输入法窗口或输入法 Insets 源当前报告可见。
     * @param region 当前已知的输入法触摸区/边界；为空表示这一帧拿不到。
     * @param taskImeActive 小窗任务仍处于输入法避让状态（窗口信息缺失时的补充信号）。
     */
    @Synchronized
    fun observe(
        now: Long,
        visible: Boolean,
        region: ScreenRect?,
        taskImeActive: Boolean = false,
    ) {
        val current = region?.takeUnless { it.isEmpty }
        val activeNow = visible || taskImeActive
        val activeBefore = this.visible || this.taskImeActive
        if (activeNow != activeBefore || visible != this.visible) {
            holdUntil = maxOf(holdUntil, now + transitionHoldMs)
        }
        if (activeNow) {
            if (current != null) {
                val previous = this.region
                if (previous != null && !previous.sameGeometry(current)) {
                    // 输入法高度/位置变化（弹出动画、表情面板、切换输入法）：过渡期内不开火。
                    holdUntil = maxOf(holdUntil, now + transitionHoldMs)
                }
                this.region = current
                regionAt = now
            } else {
                // 输入法显示中却拿不到触摸区：只要还拿不到，就持续保持保守。
                holdUntil = maxOf(holdUntil, now + transitionHoldMs)
            }
        }
        this.visible = visible
        this.taskImeActive = taskImeActive
    }

    /** 当前这一下是否应保守地不当作窗外点击。 */
    @Synchronized
    fun blocks(x: Int, y: Int, now: Long): Boolean {
        if (now <= holdUntil) return true
        val remembered = rememberedRegion(now) ?: return false
        return remembered.contains(x, y)
    }

    /** 仍然可信的最近输入法区域；规划触摸区时用它继续把输入法区域挖掉。 */
    @Synchronized
    fun rememberedRegion(now: Long): ScreenRect? {
        val current = region ?: return null
        return if (now - regionAt <= regionMemoryMs) current else null
    }

    companion object {
        /** 输入法出现/消失/几何变化后的保守拒绝窗口。 */
        const val DEFAULT_TRANSITION_HOLD_MS = 500L

        /** 输入法短暂不可见或触摸区为空时，最近区域仍视为输入法区域的时间。 */
        const val DEFAULT_REGION_MEMORY_MS = 1000L
    }
}
