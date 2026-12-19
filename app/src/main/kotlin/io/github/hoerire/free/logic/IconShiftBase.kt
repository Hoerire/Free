package io.github.hoerire.free.logic

/**
 * 状态栏图标补位的基准换算（纯数值，可单测）。
 *
 * 补位是把「被隐藏图标占的宽度」加到邻居的 translationX 上。宿主自己的 onLayout
 * 不会重置 translationX，所以下一次 onLayout 读到的值里已经含了本实现上一轮写入的
 * 位移；直接拿它当基准会一轮一轮翻倍（表现为图标越补越靠右、压到电池）。
 *
 * 这里记住「上一轮本实现写入的值」：
 * - current 与它一致 → 宿主没动过，继续用存下来的基准；
 * - 不一致 → 宿主自己写了 translationX（动画/重置），采用当前值当新基准。
 */
internal object IconShiftBase {
    private const val EPSILON = 0.5f

    fun resolve(current: Float, lastWritten: Float?, storedBase: Float?): Float {
        if (lastWritten == null || storedBase == null) return current
        return if (kotlin.math.abs(current - lastWritten) <= EPSILON) storedBase else current
    }
}
