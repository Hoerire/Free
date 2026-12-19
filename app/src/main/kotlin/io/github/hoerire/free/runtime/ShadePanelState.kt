package io.github.hoerire.free.runtime

import io.github.hoerire.free.logic.PanelExpansionTracker
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 下拉面板（通知中心 / 控制中心）展开状态的进程内发布点。
 *
 * 隐藏图标与滚动通知分属不同包，两者都运行在系统界面进程内，经本对象传递面板是否展开：
 * 隐藏图标侧的面板比例钩子写入，滚动通知据此决定暂停或恢复滚动。写入来源有三条通道：
 * 1. ColorOS 的下拉比例回调：逐帧上报，手指开始下拉即通知暂停；
 * 2. 面板触摸兜底：手指越过位移阈值即通知暂停；
 * 3. 面板交互对象的周期采样：确认彻底收起后才允许恢复。
 *
 * 回调在主线程同步触发；订阅方只记录状态，不在此修改视图树，
 * 面板动画可能正处于 layout / draw 过程中。
 */
internal object ShadePanelState {
    private val tracker = PanelExpansionTracker()
    private val listeners = CopyOnWriteArrayList<(Boolean) -> Unit>()

    val isExpanded: Boolean
        get() = tracker.expanded

    val fraction: Float
        get() = tracker.fraction

    fun addListener(listener: (Boolean) -> Unit) {
        listeners.add(listener)
        // 订阅时补报一次当前状态，避免安装时面板恰好处于展开状态。
        runCatching { listener(tracker.expanded) }
    }

    fun removeListener(listener: (Boolean) -> Unit) {
        listeners.remove(listener)
    }

    fun onFraction(value: Float) {
        if (tracker.onFraction(value)) notifyListeners()
    }

    fun onExpanded(value: Boolean) {
        if (tracker.onExpanded(value)) notifyListeners()
    }

    private fun notifyListeners() {
        val expanded = tracker.expanded
        for (listener in listeners) {
            runCatching { listener(expanded) }
        }
    }
}
