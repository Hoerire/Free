package io.github.hoerire.free.bubble

/**
 * 气泡到点后的处理步骤（纯逻辑，可在 JVM 单测里直接验证顺序）。
 *
 * - 自动消失 / 只通知模式：直接收起，不贴边、不变暗。
 * - 变暗留置：先自动贴边到最近边缘，再进入变暗留置（不可贴边时退回原地变暗）。
 * - 关闭变暗留置：按原规则贴边收起；不可贴边时直接收起。
 */
internal enum class BubbleTimeoutStep {
    Dismiss,
    Dock,
    Dim,
}

internal object BubbleTimeoutPolicy {
    fun steps(
        dismissOnTimeout: Boolean,
        noticeOnly: Boolean,
        dimOnTimeout: Boolean,
        dockingAllowed: Boolean,
    ): List<BubbleTimeoutStep> = when {
        dismissOnTimeout || noticeOnly -> listOf(BubbleTimeoutStep.Dismiss)
        dimOnTimeout && dockingAllowed ->
            listOf(BubbleTimeoutStep.Dock, BubbleTimeoutStep.Dim)
        dimOnTimeout -> listOf(BubbleTimeoutStep.Dim)
        dockingAllowed -> listOf(BubbleTimeoutStep.Dock)
        else -> listOf(BubbleTimeoutStep.Dismiss)
    }
}
