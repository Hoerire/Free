package io.github.hoerire.free.window

internal data class RadialExitVisuals(
    val contentAlpha: Float,
    val scrimAlpha: Float,
    val contentScale: Float,
)

/**
 * 菜单退场：条目留在原地不动，内容与遮罩按各自的时间线淡出。
 *
 * 时长不归这里管（取消与选中收起共用「收回时长」设置），本对象只回答
 * 「进度走到某一点时，每一层画成什么样」。
 */
internal object RadialExitMotion {
    private const val CONTENT_WINDOW = 0.72f
    private const val CONTENT_SCALE_FLOOR = 0.94f

    fun sample(linearProgress: Float): RadialExitVisuals {
        val progress = linearProgress.coerceIn(0f, 1f)
        val content = ease(progress / CONTENT_WINDOW)
        return RadialExitVisuals(
            contentAlpha = 1f - content,
            scrimAlpha = 1f - ease(progress),
            contentScale = CONTENT_SCALE_FLOOR + (1f - CONTENT_SCALE_FLOOR) * (1f - content),
        )
    }

    /** 内容比遮罩早收尾，所以缩放的起点只按内容进度算，用 S 曲线避免两端生硬。 */
    private fun ease(value: Float): Float {
        val t = value.coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}
