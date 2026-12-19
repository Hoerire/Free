package io.github.hoerire.free.hook

import android.os.SystemClock
import java.util.concurrent.ConcurrentHashMap

/**
 * 「自动贴边」收窗前后的短暂标记。
 *
 * 背景：名单应用回到后台时，目标应用在**被收成贴边浮标之前**即已完成切换转场的
 * 可见性收尾（pause / stop / makeInvisible）。贴边浮标须等转场结束才创建，此时
 * [FloatKeepAliveHook] 的「按贴边浮标列表保活」尚无法识别该应用，而它已经停止——
 * 这是「自动贴边收走的应用不挂机、手动拖到边缘才挂机」的根因。
 *
 * 判定收窗时预先挂上包名，保活守卫据此拦下本次转场的暂停/停止；
 * 收窗结束后清除，之后的任务状态与手动贴边一致。
 *
 * 连续切换时多个名单应用可先后回到后台并同时待收，因此标记按包名各记一份。
 */
internal object PendingAutoDock {

    /** 覆盖切换转场（日志显示回桌面约 900ms）、收尾延迟与创建贴边浮标的余量。 */
    private const val WINDOW_MS = 4_000L

    private val untilByPackage = ConcurrentHashMap<String, Long>()

    /** 标记「该包名即将被自动收窗」。 */
    fun arm(pkg: String, windowMs: Long = WINDOW_MS) {
        untilByPackage[pkg] = SystemClock.uptimeMillis() + windowMs
    }

    /** 在收窗结束或本次触发取消时清除。 */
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
