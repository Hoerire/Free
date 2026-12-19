package io.github.hoerire.free.bubble

/**
 * 气泡视图各协作类共用的状态：所处阶段、位置事实与停留设置。
 *
 * 绘制、动效、贴边与手势都按同一组事实决定能否播放动效、是否计时。事实集中存放在一处，
 * 一方写回之后其余各方立即读到新值，各处的判定之间不会出现不一致。本类只保存事实，不含行为。
 */
internal class BubbleSurfaceState(
    /** 「循环动效」是否开启：开启时播放落地回弹循环与贴边呼吸等装饰动效。 */
    var mainAnimationContinuous: Boolean,

    /** 宿主当前是否为深色模式。 */
    val darkMode: Boolean,
) {
    /** 窗口是否已挂出。 */
    var attached = false

    /** 是否已开始收起：退场动画期间不接收交互。 */
    var dismissing = false

    /** 是否正在色散退场。 */
    var bursting = false

    /** 挂出或更新窗口失败时的异常，供协调器读取。 */
    var shownError: Throwable? = null

    /** 气泡窗口边长（像素）：设计窗口边长乘以气泡缩放。 */
    var viewSize = 0

    /** 气泡整体缩放（60–140%）；所有几何都在设计空间绘制后统一缩放。 */
    var bubbleScale = 0f

    /** 未缩放的 92dp 设计窗口边长（像素）；绘制始终在这个坐标系里进行。 */
    var designSize = 0

    /** 位置、贴边、变暗与拖动的统一状态机；dockedEdge、timeoutDimmed、dragging 是它的派生只读视图。 */
    var dockState = BubbleDockState()
    val dockedEdge: Int get() = dockState.edge
    val timeoutDimmed: Boolean get() = dockState.dimmed
    val dragging: Boolean get() = dockState.dragging

    /** 为 false 时气泡永不吸附屏幕边缘（即时建议的临时气泡 / 只通知模式）。 */
    var dockingAllowed = true

    /** 停留时长（秒）；0 表示一直停留。 */
    var timeoutSeconds = 0

    /** 内容卡展开/滚动期间挂起气泡自身的停留计时。 */
    var timeoutSuspended = false
    var dimOnTimeout = false
    var dismissOnTimeout = false

    /**
     * 只通知：整个气泡不接收触摸。
     *
     * 做法是把窗口标成 FLAG_NOT_TOUCHABLE —— 命中测试在 WMS 侧跳过该窗口，
     * 点按与拖动落到下层应用，气泡本体收不到任何 onTouchEvent。
     * 因此不能通过拦截触摸事件实现「忽略点击」，那样下层应用仍拿不到该手势。
     */
    var noticeOnly = false

    /** 内容卡展示期间要求气泡静止：不播放落地回弹、呼吸与贴边呼吸。 */
    var landingSuppressed = false

    /** 色散进度（0–1）：由动效驱动写入，绘制时读取。 */
    var burstProgress = 0f

    /** 是否正在避让输入法；[imeRestoreY] 为避让开始时的窗口纵坐标，输入法收起后回到该位置。 */
    var imeAvoiding = false
    var imeRestoreY = 0
}
