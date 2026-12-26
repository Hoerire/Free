package io.github.hoerire.free.platform.coloros.autodock

import android.os.SystemClock
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * 桌面图标的明确恢复操作；只向命中的自动贴边任务打开短时放行窗。
 * 和应用自行启动 Activity 的保活拦截分开，绝不按包名放行整个进程或其它浮标。
 */
internal object AutoDockDesktopReturn {
    const val WECHAT = "com.tencent.mm"
    private const val PERMIT_MS = 4_000L
    private data class Permit(val generation: Long, val until: Long)
    private val permitByTask = ConcurrentHashMap<Int, Permit>()
    private val generation = AtomicLong()

    fun permit(taskId: Int): Long {
        if (taskId <= 0) return 0
        val now = SystemClock.uptimeMillis()
        permitByTask.entries.removeIf { it.value.until <= now }
        val permit = Permit(generation.incrementAndGet(), now + PERMIT_MS)
        permitByTask[taskId] = permit
        return permit.generation
    }

    fun isPermitted(taskId: Int): Boolean {
        val permit = permitByTask[taskId] ?: return false
        if (SystemClock.uptimeMillis() < permit.until) return true
        permitByTask.remove(taskId, permit)
        return false
    }

    fun isCurrent(taskId: Int, permit: Long): Boolean =
        permitByTask[taskId]?.let {
            it.generation == permit && SystemClock.uptimeMillis() < it.until
        } == true

    fun clear(taskId: Int, permit: Long) {
        val current = permitByTask[taskId] ?: return
        if (current.generation == permit) permitByTask.remove(taskId, current)
    }
}
