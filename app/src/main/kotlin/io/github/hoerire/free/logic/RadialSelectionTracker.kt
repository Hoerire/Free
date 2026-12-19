package io.github.hoerire.free.logic

import io.github.hoerire.free.gesture.RadialGeometry
import io.github.hoerire.free.gesture.RadialLayout
import kotlin.math.hypot

/**
 * 选中格的跟踪：把手指的最新位置换算成选中格，并处理回拉取消与逐格震动。
 *
 * 换格与震动只在入场动画放行之后发生：展开期间的命中是起手那一划扫过格子，不是挑定了一格，
 * 那时协调器会判 SYSTEM_GESTURE_COMMIT_TOO_EARLY；并且呼出时的起始震动与这里的换格震动会叠成两声
 * （日志显示两者相隔约 130ms）。
 */
internal class RadialSelectionTracker(
    private val debug: (String) -> Unit,
) {
    var selectedIndex: Int? = null
        private set

    private val inwardCancel = RadialInwardCancelTracker()

    /** 上一次逐格震动的时刻；节流计时跨呼出保留，不随 [reset] 清零。 */
    private var lastTickUptimeMs = 0L

    /** 新的一次呼出：清空选中格并重置回拉跟踪。 */
    fun reset() {
        selectedIndex = null
        inwardCancel.reset()
    }

    /** 清空选中格（离开全部格子、进入预览）。 */
    fun clearSelection() {
        selectedIndex = null
    }

    /**
     * 用手指的最新位置更新选中格。
     *
     * @param hitProgress 当前可用于命中的展开进度；只在需要换算命中时读取。
     * @param entrySettled 入场动画是否已经放行。
     * @param labelOf 取某一格的应用名称；只在输出进入日志时读取。
     * @param nowUptimeMs 当前时刻；只在回拉区内或换格震动时读取。
     * @param onInwardCancel 回拉取消成立时执行；执行之前选中格已清空。
     * @param tick 逐格震动。
     */
    fun update(
        layout: RadialLayout,
        x: Float,
        y: Float,
        enterRadius: Float,
        keepRadius: Float,
        hitProgress: () -> Float,
        entrySettled: Boolean,
        labelOf: (Int) -> String?,
        nowUptimeMs: () -> Long,
        onInwardCancel: () -> Unit,
        tick: () -> Unit,
    ) {
        if (layout.itemCenters.isEmpty()) return
        val next =
            RadialGeometry.selection(
                layout = layout,
                x = x,
                y = y,
                previous = selectedIndex,
                enterRadius = enterRadius,
                keepRadius = keepRadius,
                // 命中圈跟着图标的实际位置走：展开途中图标还挤在底角，
                // 按满半径判命中会让快速轻扫直接选中挤在一起的那一格。
                progress = hitProgress(),
            )
        val inwardDistance = hypot(x - layout.origin.x, y - layout.origin.y)
        if (inwardCancel.update(inwardDistance, layout.radius, nowUptimeMs)) {
            debug("SYSTEM_HIT_CANCEL_INWARD")
            selectedIndex = null
            onInwardCancel()
            return
        }
        if (next == selectedIndex) return
        if (next == null) {
            debug("SYSTEM_HIT_LEAVE")
        } else {
            // 命中日志：进了哪一格、离格心多远、当前生效的进入半径。
            debug(
                "SYSTEM_HIT_ENTER_" + next + "_" + (labelOf(next) ?: "?") +
                    "_DIST_" + hypot(x - layout.itemCenters[next].x, y - layout.itemCenters[next].y).toInt() +
                    "_ENTER_PX_" + enterRadius.toInt(),
            )
        }
        selectedIndex = next
        if (next == null) return
        if (!entrySettled) {
            debug("SYSTEM_HIT_TICK_GATED_OPENING")
            return
        }
        val timestamp = nowUptimeMs()
        if (RadialHitRules.isTickDue(lastTickUptimeMs, timestamp)) {
            tick()
            lastTickUptimeMs = timestamp
        }
    }
}
