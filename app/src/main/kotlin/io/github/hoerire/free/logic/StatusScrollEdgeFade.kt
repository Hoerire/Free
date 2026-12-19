package io.github.hoerire.free.logic

import kotlin.math.abs

/**
 * 滚动通知两端渐隐的规则：何时需要渐隐、两端各取多宽、渐隐 Shader 能否复用。
 *
 * 左端随「已经滚出去一段」出现，右端随「右边还有余量」出现，因此进场第一帧左端不淡、
 * 滚到最后一段右端也不淡。
 */
internal object StatusScrollEdgeFade {
    /** 滚动通知左右两端渐隐的宽度（dp）。 */
    const val EDGE_FADE_DP = 10f

    /** 渐隐 Shader 允许的缓存滞后（像素）：过小会每帧重建，过大则边缘跟手变慢可见。 */
    const val SHADER_TOLERANCE_PX = 6f

    /** 两端渐隐宽度（像素）。 */
    data class Widths(val left: Float, val right: Float) {
        val isEmpty: Boolean get() = left <= 0f && right <= 0f
    }

    /**
     * 两端渐隐的宽度；不需要渐隐时返回 null，短通知保持原样、左对齐地整条显示。
     *
     * 渐隐只在文字真的比可视区宽（也就是要滚）时生效。宽度不随位移连续变化：
     * 只要「已经滚出一段 / 右边还有余量」就取最大值，Shader 因此只在滚动开始与结束时各重建一次。
     *
     * @param needsScroll 文字是否比可视区宽。
     * @param fullWidth 整条文本宽度；懒测量尚未量完时传 Float.MAX_VALUE，即按「后面还有字」处理，
     * 否则右端渐隐会在滚到已量前缀之外时突然消失，右缘变成硬切。
     * @param maxFade 两端渐隐的最大宽度。
     */
    fun widths(
        needsScroll: Boolean,
        fullWidth: Float,
        offsetX: Float,
        clipWidth: Float,
        maxFade: Float,
    ): Widths? {
        if (!needsScroll) return null
        val left = if (offsetX < 0f) maxFade else 0f
        val right = if (fullWidth + offsetX > clipWidth) maxFade else 0f
        val widths = Widths(left, right)
        return if (widths.isEmpty) null else widths
    }

    /** 渐隐 Shader 的重建依据：视图宽度、两端渐隐宽度与文字颜色。 */
    data class Signature(
        val viewWidth: Int,
        val left: Float,
        val right: Float,
        val color: Int,
    )

    /**
     * 缓存的 Shader 是否可以继续用。
     *
     * 严格相等会因渐隐宽度的微小差异频繁重建；按 [SHADER_TOLERANCE_PX] 比较时容差在视觉上不可感知，
     * 重建只发生在渐隐状态实际变化时。
     */
    fun canReuseShader(cached: Signature?, current: Signature): Boolean =
        cached != null &&
            cached.viewWidth == current.viewWidth &&
            abs(cached.left - current.left) < SHADER_TOLERANCE_PX &&
            abs(cached.right - current.right) < SHADER_TOLERANCE_PX &&
            cached.color == current.color
}
