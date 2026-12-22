package io.github.hoerire.free.logic.fluidcloud

import kotlin.math.ceil

// 灵动通知：胶囊文字滚动的纯数值逻辑——是否需要滚动、要滚多远、任意时刻滚到哪里。

/**
 * 胶囊文字滚动的运动规则：只向左，从开头滚到末尾。
 *
 * 灵动通知只滚一遍：文字从开头滚到末尾，滚完就收起胶囊。「滚动速度」照通知中心页上的原含义使用：
 * 文字每秒移动的像素数。起滚前在开头停留片刻（胶囊进场期间文字保持不动，开头看得清）；
 * 滚到末尾后只再停留极短的时间，保证停在末尾的那一帧画得出来，随即结束。
 * [rounds] 大于 1 时滚到末尾后停留片刻、回到开头再滚，轮数用完即结束（灵动通知不使用，固定传 1）。
 * 位置只由时间决定，与帧率、掉帧无关；不依赖 android.*，可在 JVM 单测中直接验证。
 */
internal object FluidCloudMarqueeMotion {
    /** 起滚前在开头的停留（毫秒）：胶囊进场期间文字保持不动，开头看得清。 */
    const val START_HOLD_MS = 200L

    /** 不是最后一轮时，滚到末尾后、回到开头前的停留（毫秒）。 */
    const val END_HOLD_MS = 300L

    /** 最后一轮滚到末尾后的停留（毫秒）：只保证末尾这一帧画得出来，随后立即结束。 */
    const val FINAL_HOLD_MS = 50L

    /** 某一时刻的滚动状态。 */
    data class State(
        /** 文字已向左移动的距离（像素）。 */
        val offsetPx: Float,
        /** 已经完整滚完的轮数。 */
        val completedRounds: Int,
        /** 轮数是否已用完。 */
        val finished: Boolean,
    )

    /**
     * 超出可用宽度的部分（像素），再加上右缘渐隐的宽度：大于 0 表示这一行需要滚动。
     *
     * 文字不超过可用宽度、或宽度无效时为 0，表示不需要滚动。整行滚出左侧边界的滚动距离见 [exitDistancePx]。
     *
     * @param textWidthPx 文字整行的实测宽度。
     * @param viewWidthPx 文字视图的可用宽度（不含左右内边距）。
     * @param fadeWidthPx 文字视图右缘渐隐的宽度；没有渐隐时传 0。
     */
    fun distancePx(textWidthPx: Float, viewWidthPx: Float, fadeWidthPx: Float): Float {
        if (viewWidthPx <= 0f || textWidthPx <= 0f) return 0f
        val overflow = textWidthPx - viewWidthPx
        if (overflow <= 0f) return 0f
        return overflow + fadeWidthPx.coerceAtLeast(0f)
    }

    /**
     * 把整行文字完全滚出左侧裁剪边界所需的滚动距离（像素）：文字整行宽度 + 行首到裁剪左缘的距离。
     *
     * 滚动完成的条件是最后一个字完整越过左侧边界（而不是末尾刚到右缘）：偏移达到这个距离时，
     * 最后一行文字的右缘已经到达裁剪左缘，整行都不再可见。文字宽度无效时为 0。
     *
     * @param lineWidthPx 文字整行的实测宽度。
     * @param startInsetPx 行首到裁剪左缘的距离（文字视图的 compoundPaddingLeft）。
     */
    fun exitDistancePx(lineWidthPx: Float, startInsetPx: Float): Float {
        if (lineWidthPx <= 0f) return 0f
        return lineWidthPx + startInsetPx.coerceAtLeast(0f)
    }

    /**
     * 从开始滚动起经过 [elapsedMs] 时的状态。
     *
     * 每一轮先在开头停留 [START_HOLD_MS]，再匀速滚到末尾。最后一轮滚到末尾后只停留 [FINAL_HOLD_MS] 就结束；
     * 前面各轮滚到末尾后停留 [END_HOLD_MS]，然后回到开头进入下一轮。
     * 轮数、距离、速度任一无效时视为不需要滚动，直接处于结束状态。
     *
     * @param elapsedMs 自开始滚动起经过的时间（毫秒），负值按 0 处理。
     * @param distancePx 一轮滚动的距离，见 [distancePx]。
     * @param pxPerSecond 滚动速度（像素/秒）。
     * @param rounds 滚动轮数。
     */
    fun stateAt(elapsedMs: Long, distancePx: Float, pxPerSecond: Float, rounds: Int): State {
        val distance = if (distancePx.isNaN()) 0f else distancePx
        val travel = travelMillis(distance, pxPerSecond)
        if (rounds <= 0 || travel <= 0L) {
            return State(offsetPx = 0f, completedRounds = rounds.coerceAtLeast(0), finished = true)
        }
        val elapsed = elapsedMs.coerceAtLeast(0L)
        // 前面各轮每一轮的时长；最后一轮没有回到开头前的停留。
        val cycle = START_HOLD_MS + travel + END_HOLD_MS
        val round = (elapsed / cycle).toInt()
        if (round >= rounds) return State(offsetPx = distance, completedRounds = rounds, finished = true)
        val local = elapsed - round * cycle
        val reachedEnd = START_HOLD_MS + travel
        val last = round == rounds - 1
        val holdAfterEnd = if (last) FINAL_HOLD_MS else END_HOLD_MS
        if (local >= reachedEnd + holdAfterEnd) {
            // 只有最后一轮才可能在这里结束（其余各轮的停留计入 cycle，local 走不到这么远）。
            return State(offsetPx = distance, completedRounds = rounds, finished = true)
        }
        val offset =
            when {
                local < START_HOLD_MS -> 0f
                local < reachedEnd -> minOf(distance, (local - START_HOLD_MS) * pxPerSecond / 1000f)
                else -> distance
            }
        return State(offsetPx = offset, completedRounds = round, finished = false)
    }

    /** 滚动一段距离所需的时间（毫秒），向上取整，保证最后一帧停在末尾而不是差一点；不需要滚动时为 0。 */
    private fun travelMillis(distancePx: Float, pxPerSecond: Float): Long {
        if (distancePx <= 0f || pxPerSecond <= 0f) return 0L
        return ceil(distancePx / pxPerSecond * 1000f.toDouble()).toLong()
    }
}
