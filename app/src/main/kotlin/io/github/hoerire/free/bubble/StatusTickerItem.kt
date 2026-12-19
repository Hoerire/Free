package io.github.hoerire.free.bubble

import android.graphics.drawable.Drawable
import android.service.notification.StatusBarNotification
import io.github.hoerire.free.config.StatusTickerIconMode

/**
 * 一条等待滚动或正在滚动的通知：身份、文案、图标与显示参数。
 *
 * 排队期间各项原样保留，接续显示时与到达时一致；设置变更时只替换图标样式这一项。
 */
internal data class StatusTickerItem(
    val identity: BubbleIdentity,
    val text: String,
    val icon: Drawable?,
    val rounds: Int,
    val speed: Int,
    val iconMode: StatusTickerIconMode,
    val dwellSeconds: Int,
    val notification: StatusBarNotification?,
) {
    val key: String? get() = identity.notificationKey
}
