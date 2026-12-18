package io.github.hoerire.free.platform.coloros

import android.os.SystemClock

/**
 * 气泡启动刚刚把旧窗口退成迷你窗的那一小段时间。
 *
 * 退成迷你窗要先播一段动画，系统的数量裁决可能仍按「旧窗口还是普通小窗」算一次，
 * 于是把刚出现的新窗口当成超限对象踢掉。这里留一个短时间标记：
 * 标记有效期内，只放行系统裁决针对这次启动相关窗口发起的浮动退场。
 */
internal object BubbleDemotionGuard {
    /** 只覆盖「退迷你 → 新窗口创建 → 超限裁决」这一小段。 */
    private const val WINDOW_MS = 2_000L

    /** 数量上限的宽限窗口：覆盖从 cut 成迷你到新窗口创建完成这一段。 */
    private const val GRACE_MS = 1_200L

    @Volatile
    private var armedAt = 0L

    /** 刚被退成迷你窗的旧任务号；退场目标是它时也算本次气泡启动引发的裁决。 */
    @Volatile
    private var demotedTaskId = -1

    /** 气泡目标应用包名；新开的窗口与它同包，超限裁决误踢新窗时据此识别。 */
    @Volatile
    private var bubblePackage: String? = null

    @Synchronized
    fun arm(demotedTaskId: Int, bubblePackage: String?) {
        this.demotedTaskId = demotedTaskId
        this.bubblePackage = bubblePackage
        armedAt = SystemClock.elapsedRealtime()
    }

    /** 窗口切换还没结算完：一小段时间内数量上限临时多放一个，等迷你窗状态生效。 */
    fun recent(): Boolean {
        val at = armedAt
        if (at <= 0L) return false
        return SystemClock.elapsedRealtime() - at in 0L..GRACE_MS
    }

    /** 退场宽限是否仍然有效（尚未消费且未超时）。 */
    fun windowActive(): Boolean {
        val at = armedAt
        if (at <= 0L) return false
        return SystemClock.elapsedRealtime() - at in 0L..WINDOW_MS
    }

    /**
     * 仅消费与本次气泡启动相关的那一次退场。
     *
     * 退场目标须是刚降级的旧任务，或气泡目标应用的新窗口（同包名）；
     * 其它任务（用户关窗、其它超限裁决）不匹配时保留标记，不提前消耗。
     */
    @Synchronized
    fun consumeFor(taskId: Int, packageName: String?): Boolean {
        val at = armedAt
        if (at <= 0L) return false
        val elapsed = SystemClock.elapsedRealtime() - at
        if (elapsed !in 0L..WINDOW_MS) {
            armedAt = 0L
            return false
        }
        val related =
            (demotedTaskId > 0 && taskId == demotedTaskId) ||
                (!bubblePackage.isNullOrEmpty() && packageName == bubblePackage)
        if (!related) return false
        armedAt = 0L
        return true
    }
}
