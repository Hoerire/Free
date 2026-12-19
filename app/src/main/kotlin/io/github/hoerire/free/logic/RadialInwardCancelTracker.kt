package io.github.hoerire.free.logic

/**
 * 往内角回拉取消的跟踪：手指到过外圈之后退回内圈并停留一小段时间，才认定为取消手势。
 *
 * 底角是系统手势区，模块接到触摸流之后这条流可能被系统取消且不再收到抬手事件，菜单会定格在屏幕上，
 * 所以需要一条不依赖抬手事件的退出路径。不能一退进内圈就收：挑图标时手指会沿圆弧回带、拇指也会下压，
 * 瞬时越界很常见，立即收起会是「划着划着突然没了」的主要来源。
 */
internal class RadialInwardCancelTracker {
    private var reachedOutward = false

    /** 手指开始停在内圈的时刻；0 表示当前不在内圈。 */
    private var inwardSinceMs = 0L

    fun reset() {
        reachedOutward = false
        inwardSinceMs = 0L
    }

    /**
     * 用手指的当前位置更新跟踪结果。
     *
     * @param inwardDistance 手指到菜单原点的距离（像素）。
     * @param radius 菜单半径（像素）。
     * @param nowUptimeMs 当前时刻；只在手指位于回拉区内才会读取。
     * @return 是否满足回拉取消的条件。
     */
    fun update(inwardDistance: Float, radius: Float, nowUptimeMs: () -> Long): Boolean {
        if (inwardDistance >= radius * REACHED_OUTWARD_RATIO) reachedOutward = true
        if (reachedOutward && inwardDistance < radius * CANCEL_INWARD_RATIO) {
            val timestamp = nowUptimeMs()
            if (inwardSinceMs == 0L) inwardSinceMs = timestamp
            return timestamp - inwardSinceMs >= CANCEL_INWARD_HOLD_MS
        }
        inwardSinceMs = 0L
        return false
    }

    companion object {
        /**
         * 回拉区的半径比例：手指退回这个比例以内、并持续 [CANCEL_INWARD_HOLD_MS] 才收起。
         *
         * 取 0.45 而不是 0.55：内圈要退得更深才算明确回拉，挑图标时的回带不会触发。
         */
        const val CANCEL_INWARD_RATIO = 0.45f

        /** 判定「到过外圈」的半径比例。 */
        const val REACHED_OUTWARD_RATIO = 0.55f

        /** 手指停在回拉区多久才认定为取消手势（毫秒）。 */
        const val CANCEL_INWARD_HOLD_MS = 180L
    }
}
