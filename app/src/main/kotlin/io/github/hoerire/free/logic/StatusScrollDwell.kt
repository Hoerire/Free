package io.github.hoerire.free.logic

import io.github.hoerire.free.config.ModulePreferences

/**
 * 滚动通知的停留与起滚时序：短消息的可见时长、进场后的最短可见时长、淡入时长与起滚延迟。
 *
 * 长消息滚完即收，不使用停留时长；停留只服务于不滚动的短消息。
 */
internal object StatusScrollDwell {
    /** 短消息停留时长的默认值（毫秒）。 */
    const val DEFAULT_MS = 5_000L

    /** 进场后的最短可见时长（毫秒）：这段时间内的移除请求推迟到期满。 */
    const val EARLY_REMOVE_GUARD_MS = 1_500L

    /** 滚动通知的淡入时长（毫秒）。 */
    const val FADE_IN_MS = 170L

    /**
     * 淡入结束后再起滚的延迟（毫秒），与淡入时长 [FADE_IN_MS] 相等。
     *
     * 起滚与挂载落在同一帧时，第一帧要同时完成挂载滚动通知、隐藏邻居、首帧测量与推进位移，
     * 开头一两帧会明显掉帧；淡入期间文字原地渐显，延迟到淡入结束起滚不可察觉。
     * 两个值写成同一个常量：淡入时长单独改动时，起滚会落在淡入中途或留下一段静止。
     */
    const val SCROLL_START_DELAY_MS = FADE_IN_MS

    /** 短消息停留时长（毫秒）：越界的秒数按设置定义收口。 */
    fun shortDwellMillis(dwellSeconds: Int): Long =
        ModulePreferences.coerceStatusTickerDwellSeconds(dwellSeconds) * 1000L

    /**
     * 是否推迟一次提前的移除。
     *
     * 进场不久就收到移除，多半是 SystemUI 或状态栏重建触发的公共清理，而不是这一条真的该收：
     * 立即清理会让滚动通知在首帧被清掉，因此推迟到进场满 [EARLY_REMOVE_GUARD_MS]。
     * 屏幕已不可交互时不推迟，息屏时的清理必须照常执行；时间差为负表示时间基准异常，同样不推迟。
     * [screenInteractive] 是宿主读取，只在其余条件都成立时才调用。
     */
    fun shouldDeferRemoval(
        force: Boolean,
        hasText: Boolean,
        elapsedMs: Long,
        screenInteractive: () -> Boolean,
    ): Boolean =
        !force && hasText && elapsedMs >= 0L && elapsedMs < EARLY_REMOVE_GUARD_MS &&
            screenInteractive()

    /** 推迟的时长：补足到进场满 [EARLY_REMOVE_GUARD_MS]。 */
    fun deferredDelayMs(elapsedMs: Long): Long = EARLY_REMOVE_GUARD_MS - elapsedMs
}
