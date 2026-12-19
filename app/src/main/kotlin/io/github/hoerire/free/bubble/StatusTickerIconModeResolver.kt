package io.github.hoerire.free.bubble

import io.github.hoerire.free.config.StatusTickerIconMode
import io.github.hoerire.free.platform.coloros.ColorOsPlatform
import io.github.hoerire.free.platform.coloros.ColorOsSupportPolicy
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 滚动通知图标样式的生效值：单色图标只在 ColorOS 17 及以上生效。
 *
 * ColorOS 15 / 16 上即使设置为单色图标，也按「跟随系统」绘制原始通知图标，
 * 不进入单色取图、手绘与游戏资源的查找。
 * 设置值被回退时只记录一次诊断码：每条通知到达都会取一次生效值，逐次记录会重复输出同一条诊断。
 */
internal class StatusTickerIconModeResolver(
    private val logger: (code: String, throwable: Throwable?) -> Unit,
) {
    private val monoIconSkipLogged = AtomicBoolean(false)

    /** 当前系统上实际生效的图标样式。 */
    fun effective(config: BubbleSettings): StatusTickerIconMode {
        val effective =
            ColorOsSupportPolicy.effectiveTickerIconMode(
                config.notificationIconStyle,
                ColorOsPlatform.support,
            )
        if (effective != config.notificationIconStyle &&
            monoIconSkipLogged.compareAndSet(false, true)
        ) {
            logger("STATUS_TICKER_ICON_MONO_SKIPPED_UNSUPPORTED_ROM", null)
        }
        return effective
    }
}
