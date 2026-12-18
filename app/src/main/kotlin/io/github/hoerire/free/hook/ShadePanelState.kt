package io.github.hoerire.free.hook

import java.util.concurrent.CopyOnWriteArrayList

/**
 * 下拉面板（通知中心 / 控制中心）的展开状态广播。
 *
 * 由 [StatusIconHider] 在已有三条通道上更新，状态栏滚动条订阅：
 * 1. ColorOS 的 Oplus fraction 回调（逐帧，负责「下拉即暂停」）；
 * 2. 面板触摸兜底（手指越过阈值即暂停）；
 * 3. PanelExpansionInteractor 的周期采样（负责「彻底收起后才允许恢复」）。
 *
 * 回调在主线程同步触发；订阅方只记录状态，不得在此修改视图树，
 * 面板动画可能正处于 layout/draw 过程中。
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
