package io.github.hoerire.free.bubble

import android.os.Handler

/**
 * 前台应用轮询：应用一到前台就收回它的通知气泡。
 *
 * 只在队列里存在通知气泡时运行。即时建议与前台无关，不触发轮询。
 *
 * @param access 协调器提供的共享状态与动作入口。
 */
internal class BubbleCoordinatorForegroundWatch(private val access: BubbleCoordinatorAccess) {
    private var polling = false
    private var lastForeground: BubbleEnvironmentGate.ForegroundApp? = null

    private val handler: Handler get() = access.handler

    private val pollAction: Runnable =
        Runnable {
            runCatching {
                val current = access.environment.foreground()
                if (current.packageName != null && current != lastForeground) {
                    lastForeground = current
                    dropBubblesFor(current)
                }
            }
            if (polling) handler.postDelayed(pollAction, FOREGROUND_POLL_MS)
        }

    /** 按队列里是否有通知气泡启动或停止轮询。 */
    fun syncForegroundPolling(): Unit {
        val needed = access.queue.snapshot().any { item -> item.suggestionId == null }
        if (needed && !polling) {
            polling = true
            // 先记下当前前台：开始轮询这一刻不应该把它当成「刚打开」。
            lastForeground = access.environment.foreground()
            handler.post(pollAction)
        } else if (!needed && polling) {
            polling = false
            handler.removeCallbacks(pollAction)
            lastForeground = null
        }
    }

    /** 该条目是否是 [foreground] 的普通通知气泡：排除即时建议与来电，按包名与用户精确匹配。 */
    private fun isForegroundTarget(
        item: BubbleItem,
        foreground: BubbleEnvironmentGate.ForegroundApp,
    ): Boolean =
        item.suggestionId == null &&
            !item.isCall &&
            BubbleEnvironmentGate.matchesForeground(foreground, item.packageName, item.userId)

    /**
     * 收回某个前台应用（包名与用户）的通知气泡。
     *
     * 应用已经到前台，气泡没有继续占位的意义；同一用户的同应用多条一起收。
     * 只收通知气泡：即时建议（手电筒、保持常亮等）与前台无关，响铃中的来电通知气泡
     * 不能被一并清除，主应用与分身同包名不同用户也互不误伤。
     */
    private fun dropBubblesFor(foreground: BubbleEnvironmentGate.ForegroundApp): Unit {
        val packageName = foreground.packageName ?: return
        val queue = access.queue
        val targets = queue.snapshot().filter { isForegroundTarget(it, foreground) }
        if (targets.isEmpty()) return
        val headBefore = queue.head
        targets.forEach { item ->
            access.statusTicker?.stopFor(item.notificationKey)
            queue.remove(item.notificationKey)
            syncForegroundPolling()
        }
        access.log("BUBBLE_APP_OPENED_" + packageName, null)
        if (headBefore?.let { isForegroundTarget(it, foreground) } != true) {
            access.updateChildren()
            syncForegroundPolling()
            return
        }
        access.showNextHead()
        syncForegroundPolling()
    }

    private companion object {
        /** 前台轮询间隔：只在有通知气泡时运行。 */
        const val FOREGROUND_POLL_MS = 700L
    }
}
