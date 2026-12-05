package io.github.hoerire.free.hook

import android.os.SystemClock

/**
 * 「自动贴边」收窗前后的短暂标记。
 *
 * 背景：上滑回桌面时，目标应用在**被收成浮标之前**就会先走完 home 转场的可见性收尾
 * （pause / stop / makeInvisible）。浮标要等转场结束才建，所以那一刻
 * [FloatKeepAliveHook] 的「按浮标列表保活」还认不出它，应用已经停掉——
 * 这就是「自动贴边收走的应用不挂机、手动拖到边缘才会挂机」的根因。
 *
 * 这里在判定要收窗的那一刻先把包名挂上，让保活守卫把这次转场的暂停/停止一并挡下；
 * 收窗结束后清掉，之后的任务状态与手动贴边完全一致。
 */
internal object PendingAutoDock {

    /** 覆盖 home 转场（实测约 900ms）+ 收尾延迟 + 建浮标的余量。 */
    private const val WINDOW_MS = 4_000L

    @Volatile
    private var packageName: String? = null

    @Volatile
    private var until = 0L

    /** 标记「这个包名马上要被自动收窗」。 */
    fun arm(pkg: String) {
        packageName = pkg
        until = SystemClock.uptimeMillis() + WINDOW_MS
    }

    /** 收窗结束或本次触发取消。 */
    fun clear() {
        packageName = null
        until = 0L
    }

    fun matches(pkg: String?): Boolean =
        pkg != null && pkg == packageName && SystemClock.uptimeMillis() <= until
}
