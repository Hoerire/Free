package io.github.hoerire.free.gesture

/**
 * 普通小窗上滑 → 原生「变迷你」。
 *
 * 原厂对上滑（mode 0）的动作是关闭小窗；全屏是下拉（mode 1），迷你原本只由
 * 角部快速滑动（mode 4）触发。这里把上滑改成 4，等于用「变迷你」替换「关闭」。
 *
 * 不要求手势来自底部横条：只要是对普通小窗（state 1）的上滑，一律改成变迷你；
 * 其余模式（含下拉全屏的 1）与形态原样放行。
 */
internal object HandleSwipeUpModeRemapper {
    private const val NATIVE_SWIPE_UP_MODE = 0
    private const val NATIVE_SWITCH_TO_MINI_MODE = 4
    private const val ORDINARY_FLEXIBLE_STATE = 1

    fun remap(
        enabled: Boolean,
        originalMode: Int,
        flexibleState: Int,
    ): Int {
        if (!enabled) return originalMode
        val isRemappable =
            originalMode == NATIVE_SWIPE_UP_MODE &&
                flexibleState == ORDINARY_FLEXIBLE_STATE
        return if (isRemappable) NATIVE_SWITCH_TO_MINI_MODE else originalMode
    }
}
