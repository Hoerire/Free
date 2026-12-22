package io.github.hoerire.free.logic.fluidcloud

import kotlin.math.max
import kotlin.math.min

// 流体云通知：胶囊宽度与左边界——宽度随内容自适应，右对齐到右边界，正常情况下左边界不越过时钟。

/**
 * 流体云胶囊的几何规则：宽度随内容自适应，右对齐到胶囊右边界，向左伸展以时钟右边缘加间距为上限。
 *
 * ColorOS 17 状态栏从左到右是「时钟、通知图标、胶囊、网速」。胶囊变宽时向左伸展，
 * 盖住通知图标是可以接受的（胶囊出现期间通知图标本来就让位给胶囊），
 * 但正常情况下不盖住时钟：可用宽度上限 = 右边界 − (时钟右边缘 + 间距)。
 * 只做整数算术，输入一律是状态栏坐标系里的像素值，由视图层换算，可在 JVM 单测中直接验证。
 */
internal object FluidCloudCapsuleSizing {
    /**
     * 胶囊几何。
     *
     * @property capsuleWidth 胶囊宽度（像素）。
     * @property capsuleLeft 胶囊左边界 x（像素），不小于 0。
     */
    data class Decision(val capsuleWidth: Int, val capsuleLeft: Int)

    /**
     * 求胶囊的宽度与左边界。
     *
     * 可用上限 = [capsuleRight] − ([clockRight] + [margin])；
     * 宽度 = min(内容所需宽度, 上限)，且不小于 [minWidth]；左边界 = [capsuleRight] − 宽度。
     *
     * 上限不大于 0（右边界落在时钟右侧间距之内或更左）时没有可用空间：宽度退回 [minWidth]，
     * 仍按右边界对齐，左边界最小取 0。此时胶囊可能压到时钟或间距，由钩子层按日志决定是否改用更紧凑的模板。
     * 负的内容宽度、最小宽度与间距按 0 处理。
     *
     * 内容是否显示不全可由调用方比较 `capsuleWidth < contentWidth` 得出。
     *
     * @param contentWidth 内容所需宽度；放不下时取到可用上限为止。
     * @param clockRight 时钟右边缘 x。
     * @param capsuleRight 胶囊右边界 x（例如网速视图左侧，或屏幕中点）。
     * @param minWidth 胶囊最小宽度。
     * @param margin 胶囊与时钟之间的间距。
     */
    fun resolve(
        contentWidth: Int,
        clockRight: Int,
        capsuleRight: Int,
        minWidth: Int,
        margin: Int,
    ): Decision {
        val content = contentWidth.coerceAtLeast(0)
        val minimum = minWidth.coerceAtLeast(0)
        val available = capsuleRight - (clockRight + margin.coerceAtLeast(0))
        // 上限不大于 0 时 min(content, available) 也不大于 0，宽度自然退回到最小宽度。
        val width = max(min(content, available), minimum)
        val left = (capsuleRight - width).coerceAtLeast(0)
        return Decision(capsuleWidth = width, capsuleLeft = left)
    }
}
