package io.github.hoerire.free.hook

import android.os.SystemClock
import java.util.concurrent.ConcurrentHashMap

/**
 * 「正在主动关窗」的短标记。
 *
 * 贴边挂机的守卫按浮标列表生效：浮标展开成小窗后，任务通常仍留在浮动列表里，
 * 用户点关闭时系统走 ExitFlexibleTaskToBackStrategy → 任务回后台并停止；
 * 保活会把这次停止一并挡下，于是窗口只暂停、不消失。
 *
 * 关闭是用户的明确意图，必须优先于保活：closeTask 开始时按任务号挂上标记，
 * [FloatKeepAliveHook] 在这段时间内不再接管该任务的暂停/停止。
 */
internal object TaskCloseGuard {

    /**
     * 覆盖退出动画 + 状态收尾；关闭失败时也会很快自然过期。
     *
     * 冷启动应用/高负载下退场事务可能超过 1.5s，过短会让保活在收尾阶段重新接管，
     * 窗口就留在最上层（「关了没消失」）。给足 3s，关闭失败时也只是多等一会儿。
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
     * 「这个包刚被用户关掉」的包名级短标记。
     *
     * 关掉从浮标打开的小窗后，应用退到后台、桌面成为前台，自动贴边会把这次切换
     * 误判成「上滑返回桌面」，0.6 秒后给它重新挂一个浮标 —— 桌面上就多出一个残留浮标。
     * 自动贴边在标记有效期内直接跳过。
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
