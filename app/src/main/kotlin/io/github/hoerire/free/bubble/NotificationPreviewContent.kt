package io.github.hoerire.free.bubble

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import io.github.hoerire.free.logic.BubbleSurfaceGeometry
import io.github.hoerire.free.logic.NotificationPreviewMetrics
import io.github.hoerire.free.logic.NotificationPreviewTextFit

/**
 * 气泡通知内容卡的文本：标题行与正文行的构建、按面板尺寸的适配，以及自适应宽度所需的文本测量。
 *
 * 标题行保持单行：放不下时压缩字号，压缩到最小字号仍放不下才省略。
 * 正文行不截断，溢出部分由 NotificationPreviewScroller 横向滚动显示。
 * 字号与内边距的换算见 logic/NotificationPreviewMetrics，截断判定见 logic/NotificationPreviewTextFit。
 *
 * @param autoWidth 为 true 时按文本宽度自适应内容卡宽度，否则使用 [configuredWidthDp]。
 * @param configuredWidthDp 固定宽度（dp），仅在 [autoWidth] 为 false 时生效。
 */
internal class NotificationPreviewContent(
    context: Context,
    appName: String?,
    title: String?,
    body: String?,
    darkMode: Boolean,
    private val autoWidth: Boolean,
    private val configuredWidthDp: Int,
) {
    private val context: Context = context
    private val appView: TextView
    private val contentView: TextView
    private val textColumn: LinearLayout

    /** 内容卡左右内边距（px）。 */
    val horizontalPadding: Int = dp(NotificationPreviewMetrics.HORIZONTAL_PADDING_DP)

    /** 标题行在上、正文行在下的文本列；加入内容卡后占满剩余宽度。 */
    val column: View get() = textColumn

    init {
        textColumn = LinearLayout(context)
        textColumn.orientation = LinearLayout.VERTICAL
        textColumn.gravity = Gravity.CENTER_VERTICAL
        appView = text(
            NotificationPreviewTextFit.titleLine(title, appName),
            NotificationPreviewMetrics.APP_TEXT_SP,
            if (darkMode) Color.rgb(183, 198, 210) else Color.rgb(80, 88, 96),
            medium = true,
        )
        contentView = text(
            body ?: "",
            NotificationPreviewMetrics.BODY_TEXT_SP,
            if (darkMode) Color.rgb(241, 245, 248) else Color.rgb(24, 28, 32),
            medium = true,
        )
        val appParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        textColumn.addView(appView, appParams)
        val contentParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        contentParams.topMargin = dp(NotificationPreviewMetrics.TEXT_GAP_DP)
        textColumn.addView(contentView, contentParams)
    }

    /**
     * 按落点求解定下的面板尺寸适配文本，再把内边距经 [applyPadding] 写回内容卡。
     * 只调整字号与内边距，不改变面板高度：面板高度与落点由落点求解决定。
     */
    fun applyPanelMetrics(
        panelWidthPx: Int,
        panelHeightPx: Int,
        applyPadding: (horizontalPx: Int, verticalPx: Int) -> Unit,
    ) {
        val available =
            NotificationPreviewMetrics.availableTextWidthPx(
                panelWidthPx, horizontalPadding, dp(NotificationPreviewMetrics.TEXT_WIDTH_RESERVE_DP),
            )
        var appHeight = configureText(
            appView, appView.text.toString(),
            NotificationPreviewMetrics.APP_TEXT_SP, NotificationPreviewMetrics.APP_TEXT_SP, available,
        )
        // 正文保持完整单行，溢出位移复用滚动通知的像素/秒推进与速度设置。
        // 不按正文长度缩字号或加省略号：那样超长正文会被截断，滚不到的内容无法看到。
        contentView.setTextSize(TypedValue.COMPLEX_UNIT_SP, NotificationPreviewMetrics.BODY_TEXT_SP)
        contentView.textScaleX = 1f
        contentView.textDirection = View.TEXT_DIRECTION_LTR
        contentView.setSingleLine(true)
        contentView.ellipsize = null
        var contentHeight = contentView.lineHeight
        // 仅在面板高度不足时按比例缩小，保持气泡尺寸与落点不变。
        val scale = NotificationPreviewMetrics.textScaleForHeight(
            appHeight, contentHeight, panelHeightPx,
            dp(NotificationPreviewMetrics.TEXT_GAP_DP),
            dp(NotificationPreviewMetrics.MIN_INNER_HEIGHT_DP),
            dp(NotificationPreviewMetrics.INNER_HEIGHT_INSET_DP),
        )
        if (scale != null) {
            appView.setTextSize(
                TypedValue.COMPLEX_UNIT_SP, NotificationPreviewMetrics.APP_TEXT_SP * scale,
            )
            contentView.setTextSize(
                TypedValue.COMPLEX_UNIT_SP, NotificationPreviewMetrics.BODY_TEXT_SP * scale,
            )
            appView.setSingleLine(true)
            contentView.setSingleLine(true)
            contentView.maxLines = 1
            contentView.ellipsize = null
            appHeight = appView.lineHeight
            contentHeight = contentView.lineHeight
        }
        val verticalPadding = NotificationPreviewMetrics.verticalPaddingPx(
            panelHeightPx, appHeight, contentHeight,
            dp(NotificationPreviewMetrics.TEXT_GAP_DP), dp(NotificationPreviewMetrics.VERTICAL_PADDING_DP),
        )
        applyPadding(horizontalPadding, verticalPadding)
    }

    /**
     * 内容卡期望的宽度（px）：自适应时取两行文本中较宽的一行加上内边距，固定宽度时直接换算设置值。
     * 自适应宽度有上下限，避免一条长标题把内容卡拉到占满整屏，或一个短名称把内容卡压得放不下文字。
     */
    fun desiredPanelWidthPx(): Int {
        if (!autoWidth) return dp(configuredWidthDp.toFloat())
        // 按原始字号测量，不受上一次适配布局影响：适配后字号可能已经被压缩。
        val textPaint = Paint(appView.paint)
        textPaint.setTextSize(
            TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP,
                NotificationPreviewMetrics.APP_TEXT_SP, context.resources.displayMetrics,
            ),
        )
        val appWidth = textPaint.measureText(appView.text.toString())
        textPaint.set(contentView.paint)
        textPaint.setTextSize(
            TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP,
                NotificationPreviewMetrics.BODY_TEXT_SP, context.resources.displayMetrics,
            ),
        )
        val bodyWidth = textPaint.measureText(contentView.text.toString())
        return NotificationPreviewMetrics.autoWidthPx(
            Math.round(Math.max(appWidth, bodyWidth)),
            horizontalPadding,
            dp(NotificationPreviewMetrics.AUTO_WIDTH_EXTRA_DP),
            dp(NotificationPreviewMetrics.MIN_AUTO_WIDTH_DP),
            dp(NotificationPreviewMetrics.MAX_AUTO_WIDTH_DP),
        )
    }

    /** 正文是否已经完成布局；首帧时可能尚未布局。 */
    val isLaidOut: Boolean get() = contentView.layout != null

    /** 正文的视口宽度（px）：扣掉 TextView 自身的内边距。 */
    fun viewportWidthPx(): Int =
        contentView.width - contentView.compoundPaddingLeft - contentView.compoundPaddingRight

    /** 正文首行的宽度（px）；尚未布局时为 0。 */
    fun textWidthPx(): Float = contentView.layout?.getLineWidth(0) ?: 0f

    /** 把正文横向滚动到 [x]（px）。 */
    fun scrollHorizontallyTo(x: Int) {
        contentView.scrollTo(x, 0)
    }

    /**
     * 标题行保持单行，超长时省略；返回实际需要的行高（px）。
     * 正文的溢出滚动不在这里处理。
     */
    private fun configureText(
        view: TextView,
        text: String,
        preferredSp: Float,
        minimumSp: Float,
        availableWidth: Int,
    ): Int {
        view.text = text
        view.textScaleX = 1f
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, preferredSp)
        view.setSingleLine(true)
        view.maxLines = 1
        view.ellipsize = null

        var measured = view.paint.measureText(text)
        val oneLineHeight = view.lineHeight

        if (NotificationPreviewTextFit.fits(measured, availableWidth)) {
            return oneLineHeight
        }

        // 仅按最小字号压缩，仍超长则省略
        view.setTextSize(
            TypedValue.COMPLEX_UNIT_SP,
            NotificationPreviewTextFit.fittedSizeSp(preferredSp, minimumSp, availableWidth, measured),
        )
        measured = view.paint.measureText(text)
        if (NotificationPreviewTextFit.needsEllipsis(measured, availableWidth)) {
            view.ellipsize = TextUtils.TruncateAt.END
        }
        return view.lineHeight
    }

    private fun text(value: String?, size: Float, color: Int, medium: Boolean): TextView {
        val view = TextView(context)
        view.text = value ?: ""
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        view.setTextColor(color)
        view.typeface = Typeface.create(
            if (medium) "sans-serif-medium" else "sans-serif", Typeface.NORMAL,
        )
        view.gravity = Gravity.CENTER_VERTICAL or Gravity.START
        view.setSingleLine(true)
        view.includeFontPadding = false
        return view
    }

    private fun dp(value: Float): Int =
        BubbleSurfaceGeometry.dpToPx(value, context.resources.displayMetrics.density)
}
