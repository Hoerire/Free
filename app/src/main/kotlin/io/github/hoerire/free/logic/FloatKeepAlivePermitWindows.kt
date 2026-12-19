package io.github.hoerire.free.logic

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * 贴边挂机的可见性放行窗：记下「用户点开或摘掉贴边浮标」「自动贴边名单应用回到前台」的时刻，
 * 其后短时内的可见性请求放行。
 *
 * 展开贴边浮标与应用自己起新页面走的是同一个 `setVisibleRequested(true)`，单看请求无法区分。
 * 贴边浮标里非游戏应用的可见性请求平时一律拒绝；拒绝展开那一次会让窗口停在 always_hidden
 * 与贴边浮标坐标上，屏幕上只剩任务快照。拒绝回到前台那一次，应用已恢复到前台却只剩黑屏
 * （日志显示：自动贴边后切到别的应用再切回来时窗口黑屏）。
 *
 * 放行窗只覆盖「刚点开贴边浮标」「刚回到前台」这几秒，短剧换集引起的请求不在窗内，仍被拒绝。
 * 纯时间窗状态：时刻由调用方传入，可在 JVM 单测中直接验证。
 */
internal class FloatKeepAlivePermitWindows {

    /** 最近「用户点开贴边浮标」的任务号 → 时刻。 */
    private val unfloatAt = ConcurrentHashMap<Int, Long>()

    /** 最近一次「点开或摘掉贴边浮标」的时刻：拿不到任务号时按它整段放行。 */
    private val unfloatAllAt = AtomicLong(0)

    /** 自动贴边名单应用回到前台的时刻，按任务号记录。 */
    private val foregroundAllowAt = ConcurrentHashMap<Int, Long>()

    /** 记一次「用户点开或摘掉贴边浮标」的时刻：整段放行窗，任务号有效时另记任务级放行窗。 */
    fun markUnfloating(taskId: Int, nowMs: Long) {
        unfloatAllAt.set(nowMs)
        if (taskId > 0) unfloatAt[taskId] = nowMs
    }

    /** 记一次「应用回到前台」的时刻，只对该任务打开放行窗。 */
    fun markForeground(taskId: Int, nowMs: Long) {
        foregroundAllowAt[taskId] = nowMs
    }

    /** 这个任务是不是刚刚被用户点开或摘掉贴边浮标、或者刚刚回到前台（短时放行窗内）。 */
    fun isUnfloating(taskId: Int, nowMs: Long): Boolean {
        if (nowMs - unfloatAllAt.get() <= UNFLOAT_PERMIT_MS) return true
        if (taskId <= 0) return false
        val foregroundAt = foregroundAllowAt[taskId]
        if (foregroundAt != null) {
            if (nowMs - foregroundAt <= FOREGROUND_PERMIT_MS) return true
            foregroundAllowAt.remove(taskId, foregroundAt)
        }
        val at = unfloatAt[taskId] ?: return false
        if (nowMs - at > UNFLOAT_PERMIT_MS) {
            unfloatAt.remove(taskId)
            return false
        }
        return true
    }

    private companion object {
        /** 点开或摘掉贴边浮标后多久内，展开引起的可见性请求一律放行（毫秒）。 */
        const val UNFLOAT_PERMIT_MS = 3_000L

        /** 自动贴边名单应用经图标、任务栏或最近任务回前台后的可见性放行窗（毫秒）。 */
        const val FOREGROUND_PERMIT_MS = 5_000L
    }
}
