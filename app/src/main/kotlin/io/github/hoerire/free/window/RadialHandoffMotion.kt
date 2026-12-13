package io.github.hoerire.free.window

internal data class RadialHandoffVisuals(
    val revealProgress: Float,
    val contentAlpha: Float,
    val contentScale: Float,
    val scrimProgress: Float,
)

/**
 * 松手到面板接管之间没有新的几何，只有「冻结」和「交接」两件事：
 * 展开进度停在抬手那一刻，淡出沿用菜单退场曲线；遮罩取冻结展开与面板展开
 * 的较大者，面板已经压暗背景时不能让遮罩退回菜单的旧浓度。
 */
internal object RadialHandoffMotion {
    const val DURATION_MILLIS = 160L

    fun sample(frozenRevealProgress: Float, handoffProgress: Float, panelProgress: Float): RadialHandoffVisuals {
        val fade = RadialExitMotion.sample(handoffProgress)
        val freeze = frozenRevealProgress.coerceIn(0f, 1f)
        val panel = panelProgress.coerceIn(0f, 1f)
        return RadialHandoffVisuals(
            revealProgress = freeze,
            contentAlpha = fade.contentAlpha,
            contentScale = fade.contentScale,
            scrimProgress = maxOf(freeze, panel),
        )
    }
}
