package io.github.hoerire.free.logic

import io.github.hoerire.free.config.PinnedTarget

/** 一次拖动后的结果：[order] 为换位后的顺序，[offset] 为扣除已换位行数后的剩余偏移（像素）。 */
internal data class PinnedAppsDragMove(val order: List<PinnedTarget>, val offset: Float)

/**
 * 「底角应用」页「已添加」列表的拖动换位规则：按累计偏移与行高决定被拖动的条目越过几项。
 *
 * 每越过一项，偏移回退一个行高：被拖动的行停留在它让出的位置附近，不会随手指一路漂移到列表之外。
 * 偏移超过半行才换位：换位后偏移落在正负半行之内，行不会在两行的交界处来回跳动。
 * 调用方须在行高大于零时才调用：行高尚未测得时按偏移换位，会把被拖动的条目直接推到列表末端。
 */
internal object PinnedAppsDragOrder {
    /**
     * @param order 换位前的顺序，不会被修改
     * @param target 被拖动的条目；不在顺序中时原样返回
     * @param offset 被拖动的行相对其原位置的累计偏移，向下为正
     * @param rowHeightPx 行高
     */
    fun move(
        order: List<PinnedTarget>,
        target: PinnedTarget,
        offset: Float,
        rowHeightPx: Float,
    ): PinnedAppsDragMove {
        val moved = order.toMutableList()
        var current = moved.indexOf(target)
        var rest = offset
        while (current >= 0 && rest > rowHeightPx / 2 && current < moved.size - 1) {
            moved.add(current + 1, moved.removeAt(current))
            rest -= rowHeightPx
            current++
        }
        while (current >= 0 && rest < -rowHeightPx / 2 && current > 0) {
            moved.add(current - 1, moved.removeAt(current))
            rest += rowHeightPx
            current--
        }
        return PinnedAppsDragMove(moved, rest)
    }
}
