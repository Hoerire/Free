package io.github.hoerire.free.hook

import android.os.SystemClock
import java.util.concurrent.ConcurrentHashMap

/**
 * 「正在主动关窗」的短标记。
 *
 * 贴边挂机守卫按贴边浮标列表生效：贴边浮标展开成小窗后，任务通常仍留在浮动列表；
 * 用户关闭时系统走 ExitFlexibleTaskToBackStrategy → 任务回后台并停止；
 * 保活会一并拦下这次停止，结果窗口只暂停、不消失。
 *
 * 关闭是用户的明确意图，优先于保活：closeTask 开始时按任务号挂标记，
 * [FloatKeepAliveHook] 在该时段内不再接管此任务的暂停/停止。
 */
internal object TaskCloseGuard {

    /**
     * 覆盖退出动画与状态收尾；关闭失败时亦会较快自然过期。
     *
     * 冷启动应用/高负载下退场事务可能超过 1.5s；时间过短会使保活在收尾阶段重新接管，
     * 窗口停留在最上层（「关闭后未消失」）。因此取 3s：关闭失败时仅多等一会儿。
     */
    private const val WINDOW_MS = 3_000L

    private val closing = ConcurrentHashMap<Int, Long>()

    fun begin(taskId: Int) {
        if (taskId <= 0) return
        closing[taskId] = SystemClock.uptimeMillis() + WINDOW_MS
    }

    fun active(taskId: Int): Boolean {
        if (taskId <= 0) return false
        val until = closing[taskId] ?: return false
        if (SystemClock.uptimeMillis() <= until) return true
        closing.remove(taskId)
        return false
    }

    /**
     * 「该包刚被用户关闭」的包名级短标记。
     *
     * 关闭由贴边浮标打开的小窗后，应用退回后台、桌面成为前台；自动贴边会把这次切换
     * 误判为「上滑返回桌面」，0.6 秒后重新挂一个贴边浮标，桌面上因此多出残留的贴边浮标。
     * 标记有效期内自动贴边直接跳过。
     */
    private val closingPackages = ConcurrentHashMap<String, Long>()
    private const val PACKAGE_WINDOW_MS = 2_500L

    fun markClosingPackage(packageName: String?) {
        if (packageName.isNullOrEmpty()) return
        closingPackages[packageName] = SystemClock.uptimeMillis() + PACKAGE_WINDOW_MS
    }

    fun closingPackage(packageName: String?): Boolean {
        if (packageName.isNullOrEmpty()) return false
        val until = closingPackages[packageName] ?: return false
        if (SystemClock.uptimeMillis() <= until) return true
        closingPackages.remove(packageName)
        return false
    }
}
