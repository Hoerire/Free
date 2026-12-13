package io.github.hoerire.free.window

/**
 * 面板入场：形状从触发角向外长开，内容本身不缩放。
 *
 * 只在「可见范围」上做插值，所以底部与左右锚点都能用同一套计算，
 * 偏移量由调用方给出容器尺寸后直接取差值即可。
 */
internal object PanelRevealMotion {
    /** 把尺寸从种子值插值到容器的完整值；进度越界时按两端截断。 */
    fun extent(containerExtent: Float, seedExtent: Float, progress: Float): Float {
        val room = containerExtent.coerceAtLeast(0f)
        val start = seedExtent.coerceIn(0f, room)
        return start + (room - start) * clamp(progress)
    }

    /** 左锚点贴左；右锚点则把展开后的宽度顶到容器右侧。 */
    fun horizontalOffset(containerWidth: Float, revealWidth: Float, anchorOnLeft: Boolean): Float =
        if (anchorOnLeft) 0f else gap(containerWidth, revealWidth)

    /** 面板始终贴底，上方空出来的高度就是纵向偏移。 */
    fun verticalOffset(containerHeight: Float, revealHeight: Float): Float =
        gap(containerHeight, revealHeight)

    private fun clamp(progress: Float): Float = progress.coerceIn(0f, 1f)

    private fun gap(total: Float, covered: Float): Float = (total - covered).coerceAtLeast(0f)
}
