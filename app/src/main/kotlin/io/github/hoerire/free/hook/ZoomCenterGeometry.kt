package io.github.hoerire.free.hook

/**
 * 小窗默认落点的水平居中换算（纯数值，可单测）。
 *
 * ColorOS 的 launch bounds 是"缩放前"的矩形：真正可见宽度是
 * `rect.width * scale`，起点仍是 rect.left。系统自己的居中分支用的就是
 * `left = displayCenterX - visibleWidth / 2`、`right = left + targetWidth`，
 * 这里保持一致，只算水平位置。
 */
internal object ZoomCenterGeometry {
    /** 系统在明确要求靠边时使用的 flag：13/22 左、14 右、31 其它靠边路径。 */
    val SIDE_FLAGS = intArrayOf(13, 14, 22, 31)

    fun isSideFlag(flag: Int): Boolean = SIDE_FLAGS.contains(flag)

    /** 居中后的左沿；与系统居中分支一致，不做额外 clamp。 */
    fun centeredLeft(displayCenterX: Int, visibleWidth: Int): Int =
        displayCenterX - visibleWidth / 2

    /** 居中后的右沿：系统按"缩放前宽度"写 right = left + targetWidth。 */
    fun centeredRight(left: Int, targetWidth: Int): Int = left + targetWidth
}
