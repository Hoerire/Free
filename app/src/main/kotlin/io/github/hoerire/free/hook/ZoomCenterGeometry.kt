package io.github.hoerire.free.hook

/**
 * 小窗默认落点的水平居中换算（纯数值，可单测）。
 *
 * ColorOS 的 launch bounds 取「缩放前」矩形：可见宽度为
 * `rect.width * scale`，起点仍为 rect.left。系统居中分支使用
 * `left = displayCenterX - visibleWidth / 2`、`right = left + targetWidth`，
 * 此处保持一致，仅计算水平位置。
 */
internal object ZoomCenterGeometry {
    /** 系统在明确要求靠边时使用的 flag：13/22 为左，14 为右，31 为其它靠边路径。 */
    val SIDE_FLAGS = intArrayOf(13, 14, 22, 31)

    fun isSideFlag(flag: Int): Boolean = SIDE_FLAGS.contains(flag)

    /** 居中后的左沿；与系统居中分支一致，不做额外 clamp。 */
    fun centeredLeft(displayCenterX: Int, visibleWidth: Int): Int =
        displayCenterX - visibleWidth / 2

    /** 居中后的右沿：系统按「缩放前宽度」计算 right = left + targetWidth。 */
    fun centeredRight(left: Int, targetWidth: Int): Int = left + targetWidth
}
