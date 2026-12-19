package io.github.hoerire.free.logic

/**
 * 「更多」圆盘的绘制比例：取同一圈应用图标可见内容占比的中位数。
 *
 * 系统图标基本满幅（占比 1），第三方主题图标常带透明内边距（占比 0.7 上下）。圆盘没有自己的图标可量，
 * 只能跟随同圈的应用图标：圆盘按外框满径画时，会比带内边距的相邻图标大一圈。中位数比平均值稳，
 * 混进个别特殊图标也不会把圆盘带偏。圆盘直径本身仍随「图标大小」缩放，与两侧图标一起变大变小。
 */
internal object RadialMorePlateScale {
    /** 圆盘缩到的下限：再小三点会挤成一团，圆盘略大于图标也比三点挤在一起好。 */
    const val MIN_SCALE = 0.55f

    /** [contentRatios] 为每一格图形占外框的比例；不大于 0 的值不参与计算。 */
    fun of(contentRatios: List<Float>): Float {
        val ratios = contentRatios.filter { it > 0f }.sorted()
        if (ratios.isEmpty()) return 1f
        return ratios[ratios.size / 2].coerceIn(MIN_SCALE, 1f)
    }
}
