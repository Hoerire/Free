package io.github.hoerire.free.bubble

import android.graphics.Rect
import android.view.View
import android.view.WindowInsets
import io.github.hoerire.free.logic.BubbleSurfaceGeometry
import io.github.hoerire.free.logic.NotificationPreviewBounds
import io.github.hoerire.free.logic.NotificationPreviewLanding
import io.github.hoerire.free.logic.NotificationPreviewPlacement

/**
 * 气泡通知内容卡相对气泡的锚定状态，以及求落点时对宿主状态的读取。
 *
 * 落点的取舍由 logic/NotificationPreviewPlacement 决定；本类按需求值三类宿主状态并记录锚点：
 * 气泡边界为空时不读任何宿主状态；可显示区域无效时不查流体云、不量文本；其余情况三者各读一次。
 * 锚点坐标与靠边一侧供展开、收回动效插值窗口边界（见 NotificationPreviewAnimator），
 * 楔形裁剪也按这一侧选择形状。
 *
 * @param owner 内容卡的视图。流体云检测要排除内容卡自己的窗口，屏幕密度也取自它的资源。
 */
internal class NotificationPreviewAnchor(
    private val owner: View,
    private val window: NotificationPreviewWindow,
    private val content: NotificationPreviewContent,
) {
    /** 偏好位置，取值为 BubbleMetrics.CONTENT_AUTO / CONTENT_ABOVE / CONTENT_BELOW。 */
    var preferredPosition: Int = BubbleMetrics.CONTENT_AUTO

    /** 上一次同步到的气泡边界；落点刷新以它为准。 */
    val lastBubbleBounds: Rect = Rect()

    /** 锚点的横坐标与纵坐标（气泡中心），以及内容卡相对气泡靠在哪一侧。 */
    var x: Int = 0
    var y: Int = 0
    var side: Int = NotificationPreviewPlacement.SIDE_LEFT

    /** 流体云检测结果的暂存。 */
    private val fluidCloudBounds = Rect()

    /** 把锚点定在气泡中心并记住靠边一侧；展开与收回动效从这一点拉出或收回窗口边界。 */
    fun lock(bounds: Rect, side: Int) {
        this.side = side
        x = bounds.centerX()
        y = bounds.centerY()
    }

    /** 同步气泡边界，返回它与上一次相比是否变化。 */
    fun sync(bounds: Rect): Boolean {
        val changed = lastBubbleBounds != bounds
        lastBubbleBounds.set(bounds)
        return changed
    }

    /** 求内容卡相对 [bubbleBounds] 的落点；四侧都放不下时返回 null。 */
    fun resolve(bubbleBounds: Rect): NotificationPreviewLanding? =
        NotificationPreviewPlacement.resolve(
            anchor = NotificationPreviewBounds(
                bubbleBounds.left, bubbleBounds.top, bubbleBounds.right, bubbleBounds.bottom,
            ),
            preference = when (preferredPosition) {
                BubbleMetrics.CONTENT_ABOVE -> NotificationPreviewPlacement.Preference.ABOVE
                BubbleMetrics.CONTENT_BELOW -> NotificationPreviewPlacement.Preference.BELOW
                else -> NotificationPreviewPlacement.Preference.AUTO
            },
            minimumWidthPx = dp(NotificationPreviewPlacement.MIN_WIDTH_DP),
            safeArea = { currentSafeArea() },
            fluidCloud = { findFluidCloudBounds() },
            desiredWidthPx = { content.desiredPanelWidthPx() },
        )

    /** 可显示区域；窗口管理器缺失时为 null。 */
    private fun currentSafeArea(): NotificationPreviewBounds? {
        val metrics = window.currentMetrics() ?: return null
        val screen = metrics.bounds
        val insets = metrics.windowInsets
        val bars = insets.getInsetsIgnoringVisibility(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
        )
        val bottom = Math.max(bars.bottom, insets.getInsets(WindowInsets.Type.ime()).bottom)
        return NotificationPreviewPlacement.safeArea(
            screen = NotificationPreviewBounds(screen.left, screen.top, screen.right, screen.bottom),
            barLeftPx = bars.left,
            barTopPx = bars.top,
            barRightPx = bars.right,
            bottomInsetPx = bottom,
            marginPx = dp(NotificationPreviewPlacement.SCREEN_MARGIN_DP),
        )
    }

    /** 复用共享的流体云检测；排除内容卡自身的窗口，避免把自己误判成流体云。 */
    private fun findFluidCloudBounds(): NotificationPreviewBounds? {
        fluidCloudBounds.setEmpty()
        val found = FluidCloudDetector.find(owner.resources, exclude = owner) ?: return null
        fluidCloudBounds.set(found)
        return NotificationPreviewBounds(found.left, found.top, found.right, found.bottom)
    }

    private fun dp(value: Float): Int =
        BubbleSurfaceGeometry.dpToPx(value, owner.resources.displayMetrics.density)
}
