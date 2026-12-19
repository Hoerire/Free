package io.github.hoerire.free.window

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import io.github.hoerire.free.platform.coloros.RadialEntry

/**
 * 菜单一格的绘制用位图：圆形图标、角标，以及这一格图形占外框的比例。
 *
 * 图标在绘制侧再裁一次圆：目录那份可能来自缓存或旧的塑形结果，这里保证交给 Canvas 的位图一定是圆的。
 */
internal class CornerRadialImage(entry: RadialEntry) {
    /**
     * 图标位图可能为空或全透明：裁圆与量内容占比都可能触发库内的参数校验失败。
     * 目录尚未就绪时不能让整个浮层随之失效，因此失败时回落到原始位图。
     */
    val icon: ImageBitmap =
        (runCatching { IconContentMetrics.circular(entry.icon) }.getOrNull() ?: entry.icon).asImageBitmap()
    val badge: ImageBitmap? = runCatching { entry.badge?.asImageBitmap() }.getOrNull()
    val badgeLeftOffsetFraction: Float = entry.badgeLeftOffsetFraction

    /** 这一格的图形占外框多大：「更多」圆盘据此对齐到同一视觉直径。 */
    val contentRatio: Float =
        if (entry.iconContentRatio > 0f) {
            entry.iconContentRatio
        } else {
            runCatching { IconContentMetrics.contentDiameterRatio(entry.icon) }.getOrDefault(1f)
        }
}
