package io.github.hoerire.free.logic

/**
 * 更多面板适配器补绑的轮询间隔。
 *
 * 适配器的创建可能晚于会话准备完成，因而错过创建通知；本实现改为按递增间隔轮询面板视图树里已挂载的适配器，
 * 直到绑定成功或间隔用尽。
 */
internal object AllAppsEndpointAdapterSchedule {
    private val FALLBACK_DELAYS_MS = longArrayOf(60L, 150L, 350L, 700L, 1300L, 2200L)

    /**
     * 第 [attempt] 次轮询之前的等待间隔（毫秒），从 0 起计。
     * 次数用尽时为 null，调用方不再安排轮询。
     */
    fun fallbackDelayMs(attempt: Int): Long? = FALLBACK_DELAYS_MS.getOrNull(attempt)
}
