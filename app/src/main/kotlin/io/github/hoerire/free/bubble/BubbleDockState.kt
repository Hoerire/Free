package io.github.hoerire.free.bubble

/**
 * 气泡位置/停留状态机（纯逻辑）。
 *
 * 状态由三个正交事实组成：
 * - [edge]：0 浮动；-1 左贴边；1 右贴边。贴边时窗口左上角由
 *   [BubbleGeometry.dockWindowX] 唯一决定，窗口中心正好落在屏幕边缘，气泡露出一半。
 * - [dimmed]：是否已进入变暗留置（贴边后变暗或不可贴边时原地变暗）。
 * - [dragging]：是否正在被用户拖动。拖动期间视为浮动，不保留贴边与变暗。
 *
 * 状态转换：
 * - 展示：由持久化/运行时落点决定 Floating 或 Docked（不变量：Docked 必定 edge != 0，
 *   Dimmed 只能在没有拖动时出现）。
 * - 拖动开始：任意状态 -> Dragging（清掉贴边与变暗，拖动过程按浮动位置处理）。
 * - 拖动结束：靠近边缘且允许贴边 -> 贴边动画 -> Docked；否则 -> Floating。
 * - 到点：由 [BubbleTimeoutPolicy.steps] 决定 Dismiss / Dock / Dim：
 *   Dock 先进入 Docked，若下一步是 Dim 则在动画结束后进入 Docked+Dimmed；
 *   不可贴边且需要 Dim 时进入 Floating+Dimmed（原地变暗兜底）。
 * - 新消息/弹出：[float] 回到 Floating 并清掉变暗。
 */
internal data class BubbleDockState(
    val edge: Int = 0,
    val dimmed: Boolean = false,
    val dragging: Boolean = false,
) {
    val isDocked: Boolean get() = edge != 0

    /** 展示时按配置落点初始化：贴边优先于变暗标志。 */
    fun shown(edge: Int): BubbleDockState =
        BubbleDockState(edge = Integer.compare(edge, 0), dimmed = false, dragging = false)

    /** 方向切换等场景只改贴边方向，保留当前变暗状态。 */
    fun withEdge(edge: Int): BubbleDockState =
        copy(edge = Integer.compare(edge, 0), dragging = false)

    fun startDrag(): BubbleDockState =
        BubbleDockState(edge = 0, dimmed = false, dragging = true)

    fun stopDrag(): BubbleDockState = copy(dragging = false)

    fun float(): BubbleDockState =
        BubbleDockState(edge = 0, dimmed = false, dragging = false)

    fun dock(edge: Int): BubbleDockState =
        BubbleDockState(edge = Integer.compare(edge, 0), dimmed = false, dragging = false)

    fun dimAfterDock(edge: Int): BubbleDockState =
        BubbleDockState(edge = Integer.compare(edge, 0), dimmed = true, dragging = false)

    fun dimInPlace(): BubbleDockState =
        BubbleDockState(edge = 0, dimmed = true, dragging = false)

    fun undim(): BubbleDockState = copy(dimmed = false)
}

/**
 * 气泡是否允许吸附屏幕边缘。
 *
 * 只通知模式（窗口不接收触摸）与即时建议（临时气泡，到点按自己的时间消失）不参与贴边；
 * 普通通知允许贴边。必须在每次气泡切换通知内容时重新应用，不得沿用上一条通知的取值。
 */
internal object BubbleDockPolicy {
    fun dockingAllowed(noticeOnly: Boolean, isSuggestion: Boolean): Boolean =
        !noticeOnly && !isSuggestion
}
