package io.github.hoerire.free.logic

/**
 * 面板展开判定与状态图标显现目标（纯逻辑）。
 *
 * 安全方向固定为「宁可显示，不可永久隐藏」：读不到面板状态时按已展开处理。
 */
internal object StatusIconPanelPolicy {
    /** 下拉比例超过该值即视为已下拉。 */
    const val SHADE_THRESHOLD = 0.01f

    /** 显现程度的最小变化量：小于它的变化不触发动画与重绘。 */
    const val REVEAL_EPSILON = 0.001f

    /**
     * 合并面板交互对象与 Oplus 下拉比例对「已展开」的判定。
     *
     * 分离式面板下交互对象（PanelExpansionInteractor）可能只反映通知中心，
     * 控制中心展开时 isFullyCollapsed 仍返回 true；此时只要 Oplus 比例大于阈值，
     * 也应视为已展开。返回 null 表示交互对象未给出有效结论，调用方继续按比例兜底。
     */
    fun panelExpandedByInteractor(
        tracking: Boolean?,
        fullyCollapsed: Boolean?,
        hasFraction: Boolean,
        fraction: Float,
        threshold: Float,
    ): Boolean? =
        when {
            tracking == true -> true
            fullyCollapsed != null ->
                !fullyCollapsed || (hasFraction && fraction > threshold)
            else -> null
        }

    /**
     * 面板交互对象没有给出结论时的判定。
     *
     * 收到过 Oplus 比例时以比例为准。未收到时比例只来自 AOSP 的面板回调，
     * 手势下拉不一定更新它，因此还要参考触摸 / 手势得到的展开标记 [shadeOpen]。
     */
    fun expandedWithoutInteractor(
        hasFraction: Boolean,
        fraction: Float,
        shadeOpen: Boolean,
        threshold: Float,
    ): Boolean {
        if (hasFraction) return fraction > threshold
        return fraction > threshold || shadeOpen
    }

    /**
     * 显现目标：0 为完全隐藏（收起），1 为完全显示。
     *
     * 锁屏与已下拉直接完全显示；其余情况跟随下拉比例连续变化，未收到过比例则保持隐藏。
     */
    fun revealTarget(
        keyguardLocked: Boolean,
        shadeOpen: Boolean,
        hasFraction: Boolean,
        fraction: Float,
    ): Float =
        when {
            keyguardLocked -> 1f
            shadeOpen -> 1f
            hasFraction -> fraction
            else -> 0f
        }

    /**
     * 把显现目标限定到 0..1，并判断相对当前值 [current] 是否构成变化。
     *
     * 非有限值或变化不足 [REVEAL_EPSILON] 时返回 null，调用方不更新显现程度：
     * 逐帧回调里重复的目标值是常态，每次都更新会无谓地标脏重绘。
     */
    fun revealChange(target: Float, current: Float): Float? {
        if (!target.isFinite()) return null
        val bounded = target.coerceIn(0f, 1f)
        return if (kotlin.math.abs(bounded - current) < REVEAL_EPSILON) null else bounded
    }
}
