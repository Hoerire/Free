package io.github.hoerire.free.bubble

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.GradientDrawable
import io.github.hoerire.free.logic.BubbleSurfaceGeometry
import io.github.hoerire.free.logic.NotificationPreviewAnchoredGeometry
import io.github.hoerire.free.logic.NotificationPreviewMetrics

/**
 * 气泡通知内容卡的外观：背景、叠加层、玻璃边缘与楔形裁剪的绘制，以及随动效变化的圆角与形状进度。
 *
 * 本类只负责画：圆角与形状进度由 NotificationPreviewAnimator 在动画的每一帧写入，绘制时按当前值出图。
 * 背景色取自 MaterialPalette；深色模式下背景、描边与文字颜色成组切换，文字颜色由 NotificationPreviewContent 读取 [darkMode]。
 *
 * @param overlayAlphaPercent 叠加层的不透明度（百分比），越界时收口到 0–70。
 */
internal class NotificationPreviewPainter(context: Context, overlayAlphaPercent: Int) {
    private val resources: Resources = context.resources
    private val overlayBaseColor: Int = MaterialPalette.surfaceContainerHigh(context)
    private val overlayAlphaPercent: Int =
        NotificationPreviewMetrics.overlayAlphaPercent(overlayAlphaPercent)
    /** 深色模式：背景、描边与文字颜色按它成组切换。必须先于背景初始化：背景渐变与描边在构造时按它取色。 */
    val darkMode: Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    private val panelDrawable: GradientDrawable = panelBackground()

    /** 高光画笔：颜色随深色模式切换。绘制只用玻璃边缘反光表达高光（见 [drawGlassEdge]），不叠加独立的高光层。 */
    private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glassEdgePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val overlayPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shapeClip = Path()
    private var currentCornerRadius = 0f

    /** 形状过渡的进度：0 为靠气泡一侧的尖楔形，1 为完整面板。 */
    var shapeProgress = 1f

    /** 当前面板的圆角半径（px）；写入时同步到背景。 */
    var cornerRadius: Float
        get() = currentCornerRadius
        set(value) {
            currentCornerRadius = value
            panelDrawable.setCornerRadius(value)
        }

    /** 内容卡的背景渐变，作为视图的 background 使用。 */
    val background: GradientDrawable get() = panelDrawable

    init {
        highlightPaint.color = if (darkMode) {
            Color.argb(34, 255, 255, 255)
        } else {
            Color.argb(62, 255, 255, 255)
        }
        glassEdgePaint.style = Paint.Style.STROKE
        glassEdgePaint.strokeWidth = dp(GLASS_EDGE_WIDTH_DP).toFloat()
        glassEdgePaint.color = if (darkMode) {
            Color.argb(86, 205, 231, 242)
        } else {
            Color.argb(108, 255, 255, 255)
        }
    }

    /** 内容卡静止时的圆角半径（px）：面板高度不足时取面板高度的一半，圆角不会超过面板自身。 */
    fun restingCornerRadiusPx(panelHeightPx: Int): Float =
        Math.min(dp(NotificationPreviewMetrics.PANEL_RADIUS_DP).toFloat(), panelHeightPx / 2f)

    /** 按形状进度把靠气泡一侧裁成楔形；形状过渡完成后或尺寸不可用时不裁剪。 */
    fun clipToMorph(canvas: Canvas, width: Int, height: Int, anchorSide: Int) {
        val triangle =
            NotificationPreviewAnchoredGeometry.morphTriangle(width, height, shapeProgress, anchorSide) ?: return
        shapeClip.reset()
        shapeClip.moveTo(triangle.x1, triangle.y1)
        shapeClip.lineTo(triangle.x2, triangle.y2)
        shapeClip.lineTo(triangle.x3, triangle.y3)
        shapeClip.close()
        canvas.clipPath(shapeClip)
    }

    /** 叠加层：在背景之上铺一层半透明的表面色，提高文字与背景的对比；不透明度为 0 或尺寸不可用时不画。 */
    fun drawOverlay(canvas: Canvas, width: Int, height: Int) {
        if (overlayAlphaPercent > 0 && width > 1 && height > 1) {
            overlayPaint.style = Paint.Style.FILL
            val color = overlayBaseColor
            overlayPaint.color = Color.argb(
                NotificationPreviewMetrics.overlayAlpha(overlayAlphaPercent),
                Color.red(color), Color.green(color), Color.blue(color),
            )
            val inset = dp(OVERLAY_INSET_DP).toFloat()
            val radius = Math.max(1f, currentCornerRadius - inset)
            canvas.drawRoundRect(
                inset, inset, width - inset,
                height - inset, radius, radius, overlayPaint,
            )
        }
    }

    /** 玻璃边缘反光：内缩一条细边描出面板轮廓；面板太小时不画，细边会挤占内容。 */
    fun drawGlassEdge(canvas: Canvas, width: Int, height: Int) {
        if (width > dp(GLASS_EDGE_MIN_WIDTH_DP) && height > dp(GLASS_EDGE_MIN_HEIGHT_DP)) {
            val inset = dp(GLASS_EDGE_WIDTH_DP).toFloat()
            val radius = Math.max(1f, currentCornerRadius - inset)
            // 高光只用一条玻璃边缘反光表达：再叠加分离的红/青描边或白色高光，渐变背景上会出现多重边缘。
            canvas.drawRoundRect(
                inset, inset, width - inset,
                height - inset, radius, radius, glassEdgePaint,
            )
        }
    }

    private fun panelBackground(): GradientDrawable {
        val background = GradientDrawable()
        background.orientation = GradientDrawable.Orientation.TOP_BOTTOM
        if (darkMode) {
            background.setColors(
                intArrayOf(
                    Color.rgb(57, 72, 84),
                    Color.rgb(38, 52, 64),
                    Color.rgb(27, 39, 49),
                ),
            )
        } else {
            background.setColors(
                intArrayOf(
                    Color.rgb(255, 255, 255),
                    Color.rgb(235, 247, 252),
                    Color.rgb(196, 222, 240),
                ),
            )
        }
        background.setCornerRadius(dp(NotificationPreviewMetrics.PANEL_RADIUS_DP).toFloat())
        background.setStroke(
            dp(BORDER_WIDTH_DP),
            if (darkMode) {
                Color.argb(200, 104, 133, 151)
            } else {
                Color.argb(210, 205, 225, 235)
            },
        )
        return background
    }

    private fun dp(value: Float): Int =
        BubbleSurfaceGeometry.dpToPx(value, resources.displayMetrics.density)

    private companion object {
        /** 背景描边的宽度（dp）。 */
        const val BORDER_WIDTH_DP = 1f

        /** 玻璃边缘细边的宽度与内缩量（dp）。 */
        const val GLASS_EDGE_WIDTH_DP = 1.05f

        /** 画出玻璃边缘所需的最小宽高（dp）。 */
        const val GLASS_EDGE_MIN_WIDTH_DP = 24f
        const val GLASS_EDGE_MIN_HEIGHT_DP = 20f

        /** 叠加层相对面板边缘的内缩量（dp）。 */
        const val OVERLAY_INSET_DP = 1.2f
    }
}
