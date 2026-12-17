package io.github.hoerire.free.logic

/**
 * 「更多」面板的兜底选择策略。
 *
 * 主通道（侧边栏 UI 进程内由模块接管内容窗口）失败时，只稳定落到模块内建的自绘面板：
 * - 不再调用系统侧边栏的「功能视图」事务（0x0c/0x0b/0x0d）；它们不是「全部应用」面板，
 *   会和内建自绘面板交替/叠加显示，表现为来回切换；
 * - 一次失败后在短冷却期内继续使用内建面板，避免瞬时失败导致连续触发在原生/自绘间抖动；
 * - 原生面板再次成功显示时立即解除冷却。
 *
 * 只包含纯逻辑，方便在 JVM 单测里覆盖。
 */
internal class MorePanelFallbackPolicy(
    private val cooldownMs: Long = DEFAULT_COOLDOWN_MS,
) {
    private var builtInUntil = 0L

    /** 当前是否应跳过原生通道、直接显示内建自绘面板。 */
    fun preferBuiltIn(now: Long): Boolean = now < builtInUntil

    /** 本次会话最终落到内建自绘面板：开始/续期冷却。 */
    fun onFallbackToBuiltIn(now: Long) {
        if (cooldownMs > 0L) builtInUntil = now + cooldownMs
    }

    /** 原生内容窗口成功显示：立即解除冷却，下一次正常尝试原生。 */
    fun onNativeShown() {
        builtInUntil = 0L
    }

    fun reset() {
        builtInUntil = 0L
    }

    /** 原生能力判定结果：已就绪 / 仍异步解析（等待）/ 已确定不可用（回退）。 */
    enum class TargetState { Ready, Pending, Unavailable }

    /** 同一轮重试耗尽后的去向：从未成功过原生可回退自绘；原生已确认可用则放弃本次显示。 */
    enum class ExhaustedAction { BuiltInFallback, Abandon }

    companion object {
        const val DEFAULT_COOLDOWN_MS: Long = 20_000L

        fun targetState(targetAvailable: Boolean, resolutionPending: Boolean): TargetState =
            when {
                targetAvailable -> TargetState.Ready
                resolutionPending -> TargetState.Pending
                else -> TargetState.Unavailable
            }

        /**
         * 重试耗尽后的选择。
         *
         * 原生成功显示过一次就永久视为可用（直到侧栏/系统指纹变化）：后续即使瞬时失败
         * 也只放弃本次显示，绝不回退自绘面板；从未成功过才允许自绘兜底。
         */
        fun onRetriesExhausted(nativeConfirmed: Boolean): ExhaustedAction =
            if (nativeConfirmed) ExhaustedAction.Abandon else ExhaustedAction.BuiltInFallback

        /** 冷却期内的自绘粘滞只对“从未确认原生可用”的设备生效。 */
        fun canUseStickyBuiltIn(nativeConfirmed: Boolean, cooldownActive: Boolean): Boolean =
            !nativeConfirmed && cooldownActive
    }
}
