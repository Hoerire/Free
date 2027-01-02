package io.github.hoerire.free.runtime

import android.os.SystemClock
import java.util.concurrent.ConcurrentHashMap

/** 同一进程内，用户主动关窗在退场期间优先于贴边保活。 */
internal object TaskCloseGuard {
    private val window = TaskCloseWindow(SystemClock::uptimeMillis)

    fun begin(taskId: Int) = window.begin(taskId)

    fun active(taskId: Int): Boolean = window.active(taskId)
}

/** 写入串行，避免先读到的旧时间戳覆盖续期；保活钩子的高频查询无需争用写锁。 */
internal class TaskCloseWindow(private val uptimeMillis: () -> Long) {
    private val closing = ConcurrentHashMap<Int, Long>()
    private var nextSweepAt = 0L

    @Synchronized
    fun begin(taskId: Int) {
        if (taskId <= 0) return
        val now = uptimeMillis()
        closing[taskId] = now + WINDOW_MS
        // 一次性任务可能永远不再被查询。仅有新关窗时顺带清理，至多每个窗口扫描一次。
        if (now >= nextSweepAt) {
            for ((id, until) in closing) {
                if (until < now) closing.remove(id, until)
            }
            nextSweepAt = now + WINDOW_MS + 1L
        }
    }

    fun active(taskId: Int): Boolean {
        if (taskId <= 0) return false
        while (true) {
            val until = closing[taskId] ?: return false
            if (uptimeMillis() <= until) return true
            // 读完截止点后可能又发起关窗；条件删除失败时按最新标记重判。
            if (closing.remove(taskId, until)) return false
        }
    }

    private companion object {
        // 覆盖冷启动或高负载时超过 1.5 秒的退出动画和状态收尾，含截止点。
        const val WINDOW_MS = 3_000L
    }
}
