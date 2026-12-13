package io.github.hoerire.free.hook

import android.os.SystemClock
import java.util.concurrent.ConcurrentHashMap

/**
 * 「自动贴边」收窗前后的短暂标记。
 *
 * 背景：名单应用回到后台时，目标应用在**被收成浮标之前**就会先走完切换转场的
 * 可见性收尾（pause / stop / makeInvisible）。浮标要等转场结束才建，所以那一刻
 * [FloatKeepAliveHook] 的「按浮标列表保活」还认不出它，应用已经停掉——
 * 这就是「自动贴边收走的应用不挂机、手动拖到边缘才会挂机」的根因。
 *
 * 这里在判定要收窗的那一刻先把包名挂上，让保活守卫把这次转场的暂停/停止一并挡下；
 * 收窗结束后清掉，之后的任务状态与手动贴边完全一致。
 *
 * 连续切换时几个名单应用可以先后回到后台、同时待收，所以标记按包名各记一份。
 */
internal object PendingAutoDock {

    /** 覆盖切换转场（回桌面实测约 900ms）+ 收尾延迟 + 建浮标的余量。 */
    private const val WINDOW_MS = 4_000L

    private val untilByPackage = ConcurrentHashMap<String, Long>()

    /** 标记「这个包名马上要被自动收窗」。 */
    fun arm(pkg: String, windowMs: Long = WINDOW_MS) {
        untilByPackage[pkg] = SystemClock.uptimeMillis() + windowMs
    }

    /** 收窗结束或本次触发取消。 */
    fun clear(pkg: String) {
        untilByPackage.remove(pkg)
    }

    fun matches(pkg: String?): Boolean {
        if (pkg == null) return false
        val until = untilByPackage[pkg] ?: return false
        if (SystemClock.uptimeMillis() <= until) return true
        untilByPackage.remove(pkg, until)
        return false
    }
}
