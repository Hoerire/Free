package io.github.hoerire.free.window

/**
 * 全部面板里的一次选择只允许执行一次。
 *
 * 取屏类工具必须等面板彻底不可见后才能动手；用户中途取消的，迟到的动作一律不执行。
 * 用一个显式状态机表达，避免「已选中 / 已取消 / 等隐藏」三个布尔互相打架。
 */
internal class AllAppsActionHandoff {
    enum class Action { Ignore, ExecuteNow, ExecuteWhenHidden }

    private enum class State { Idle, WaitingToHide, Done, Cancelled }

    private var state = State.Idle

    fun select(tool: Boolean): Action {
        // 只有 Idle 能发起选择：等待隐藏、已执行、已取消都视为重复消息。
        if (state != State.Idle) return Action.Ignore
        state = if (tool) State.WaitingToHide else State.Done
        return if (tool) Action.ExecuteWhenHidden else Action.ExecuteNow
    }

    fun hidden(): Boolean {
        if (state != State.WaitingToHide) return false
        state = State.Done
        return true
    }

    fun cancel() {
        state = State.Cancelled
    }
}
