package io.github.hoerire.free.bubble.preview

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
import io.github.hoerire.free.logic.bubble.BubbleSurfaceGeometry
import io.github.hoerire.free.logic.bubble.NotificationPreviewMetrics
import io.github.hoerire.free.logic.bubble.NotificationPreviewTextFit
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.Path
import android.graphics.drawable.GradientDrawable
import io.github.hoerire.free.logic.bubble.NotificationPreviewAnchoredGeometry
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import io.github.hoerire.free.logic.bubble.NotificationPreviewBounds
import io.github.hoerire.free.logic.bubble.NotificationPreviewMotion
import io.github.hoerire.free.logic.bubble.NotificationPreviewTiming
import android.os.Build
import io.github.hoerire.free.bubble.coordinator.BubbleIdentity
import android.annotation.SuppressLint
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import io.github.hoerire.free.logic.bubble.NotificationPreviewRules
import android.graphics.PixelFormat
import android.view.WindowManager
import android.view.WindowInsets
import io.github.hoerire.free.logic.bubble.NotificationPreviewLanding
import io.github.hoerire.free.logic.bubble.NotificationPreviewPlacement
import android.os.SystemClock
import android.view.Choreographer
import io.github.hoerire.free.config.ModulePreferences
import java.util.Locale
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.bubble.coordinator.BubbleMetrics
import io.github.hoerire.free.bubble.ticker.HorizontalTickerMotion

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
            Color.argb(86, 255, 255, 255)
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
        // 中性系统表面：仅保留轻微明暗层次，不使用高饱和蓝色渐变，与挂机管理/系统设置观感一致。
        if (darkMode) {
            background.setColors(
                intArrayOf(
                    Color.rgb(43, 43, 46),
                    Color.rgb(34, 34, 37),
                    Color.rgb(28, 28, 30),
                ),
            )
        } else {
            background.setColors(
                intArrayOf(
                    Color.rgb(255, 255, 255),
                    Color.rgb(248, 249, 251),
                    Color.rgb(243, 244, 246),
                ),
            )
        }
        background.setCornerRadius(dp(NotificationPreviewMetrics.PANEL_RADIUS_DP).toFloat())
        background.setStroke(
            dp(BORDER_WIDTH_DP),
            if (darkMode) {
                Color.argb(51, 255, 255, 255)
            } else {
                Color.argb(36, 0, 0, 0)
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

/**
 * 气泡通知内容卡的动效驱动：展开与收回两段动画，把 logic/NotificationPreviewMotion 算出的每一帧
 * 写到视图、背景与窗口布局参数上。
 *
 * 窗口边界在锚点与落点之间插值（见 logic/NotificationPreviewAnchoredGeometry），每一帧重排一次窗口。
 * 两段动画都在主线程逐帧回调；结束时的后续动作经回调交给视图入口，由它按挂载与收回状态决定是否执行。
 *
 * @param owner 内容卡的视图；不透明度、缩放与子视图的不透明度写在它上面。
 * @param panelAlpha 内容卡静止时的不透明度，展开动画的不透明度以它为终点。
 * @param onEntranceEnded 展开动画结束时回调；动画被取消时同样回调，是否继续由视图入口按收回状态判断。
 * @param onCollapseEnded 收回动画结束时回调，此时窗口边界已经收拢到锚点。
 */
internal class NotificationPreviewAnimator(
    private val owner: ViewGroup,
    private val window: NotificationPreviewWindow,
    private val painter: NotificationPreviewPainter,
    private val anchor: NotificationPreviewAnchor,
    private val panelAlpha: Float,
    private val onEntranceEnded: () -> Unit,
    private val onCollapseEnded: () -> Unit,
) {
    private var entranceAnimator: ValueAnimator? = null
    private var collapseAnimator: ValueAnimator? = null

    /** 展开动画进行中；此时落点刷新不重排窗口，由动画把窗口送达最终边界。 */
    val isEntranceRunning: Boolean get() = entranceAnimator != null

    /** 展开到 [target]：窗口从锚点处边长为 [startSizePx] 的圆点长成完整面板。 */
    fun startEntrance(target: NotificationPreviewBounds, startSizePx: Int) {
        val entrance = ValueAnimator.ofFloat(0f, 1f)
        entrance.duration = NotificationPreviewTiming.ENTRANCE_DURATION_MS
        entranceAnimator = entrance
        entrance.addUpdateListener { animator ->
            val progress = animator.animatedValue as Float
            val frame = NotificationPreviewMotion.entranceFrame(
                progress,
                panelAlpha,
                startSizePx / 2f,
                dp(NotificationPreviewMetrics.PANEL_RADIUS_DP).toFloat(),
            )
            applyAnchoredRect(
                target, frame.farProgress, frame.nearProgress, frame.secondaryProgress, releasing = true,
            )
            painter.cornerRadius = frame.cornerRadiusPx
            painter.shapeProgress = frame.shapeProgress
            owner.scaleX = frame.scaleX
            owner.scaleY = frame.scaleY
            owner.alpha = frame.alpha
            window.params.alpha = 1f
            setChildrenAlpha(frame.childrenAlpha)
            window.updateLayout(owner)
        }
        entrance.addListener(
            object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    entranceAnimator = null
                    onEntranceEnded()
                }
            },
        )
        entrance.start()
    }

    /** 收回到锚点：从当前的窗口边界、圆角与不透明度开始，收拢成一个圆点。 */
    fun startCollapse() {
        val startChildrenAlpha = if (owner.childCount == 0) 1f else owner.getChildAt(0).alpha
        val startAlpha = owner.alpha
        val startBounds = NotificationPreviewBounds(
            window.params.x, window.params.y,
            window.params.x + window.params.width, window.params.y + window.params.height,
        )
        val startRadius = painter.cornerRadius

        val collapse = ValueAnimator.ofFloat(0f, 1f)
        collapse.duration = NotificationPreviewTiming.COLLAPSE_DURATION_MS
        collapseAnimator = collapse
        collapse.addUpdateListener { animator ->
            val progress = animator.animatedValue as Float
            val frame = NotificationPreviewMotion.collapseFrame(
                progress,
                startRadius,
                dp(NotificationPreviewMetrics.START_SIZE_DP) / 2f,
                startAlpha,
                startChildrenAlpha,
            )
            applyAnchoredRect(
                startBounds, frame.farSuction, frame.nearSuction, frame.secondarySuction, releasing = false,
            )
            painter.cornerRadius = frame.cornerRadiusPx
            painter.shapeProgress = frame.shapeProgress
            owner.scaleX = frame.scaleX
            owner.scaleY = frame.scaleY
            setChildrenAlpha(frame.childrenAlpha)
            owner.alpha = frame.alpha
            window.updateLayout(owner)
        }
        collapse.addListener(
            object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    owner.scaleX = 1f
                    owner.scaleY = 1f
                    onCollapseEnded()
                }
            },
        )
        collapse.start()
    }

    /** 结束展开动画。结束回调照常触发；收回开始后调用它，回调按收回状态直接返回。 */
    fun cancelEntrance() {
        entranceAnimator?.cancel()
    }

    /** 放弃两段动画且不触发结束回调；窗口随后立即卸载，不需要动画把窗口送达任何边界。 */
    fun abandon() {
        val entrance = entranceAnimator
        if (entrance != null) {
            entrance.removeAllListeners()
            entrance.cancel()
            entranceAnimator = null
        }
        val collapse = collapseAnimator
        if (collapse != null) {
            collapse.removeAllListeners()
            collapse.cancel()
            collapseAnimator = null
        }
    }

    /** 设置全部子视图（文本）的不透明度；文本比面板更晚出现，因此与视图自身的不透明度分开驱动。 */
    fun setChildrenAlpha(alpha: Float) {
        for (i in 0 until owner.childCount) {
            val child = owner.getChildAt(i)
            child.alpha = alpha
        }
    }

    /** 按锚点与目标边界之间的插值改写窗口的位置与大小。 */
    private fun applyAnchoredRect(
        target: NotificationPreviewBounds,
        farProgress: Float,
        nearProgress: Float,
        secondaryProgress: Float,
        releasing: Boolean,
    ) {
        val frame = NotificationPreviewAnchoredGeometry.windowFrame(
            anchorX = anchor.x,
            anchorY = anchor.y,
            anchorSide = anchor.side,
            target = target,
            farProgress = farProgress,
            nearProgress = nearProgress,
            secondaryProgress = secondaryProgress,
            releasing = releasing,
        )
        window.params.x = frame.x
        window.params.y = frame.y
        window.params.width = frame.width
        window.params.height = frame.height
    }

    private fun dp(value: Float): Int =
        BubbleSurfaceGeometry.dpToPx(value, owner.resources.displayMetrics.density)
}

/**
 * 通知内容卡（[NotificationPreviewView]）的背景色。
 *
 * 原实现是一整份 Material 3 调色板，卡片只用到 `surfaceContainerHigh` 一档；
 * 这里只保留这一档，色值与取色顺序保持原样：优先系统 Monet 动态色，
 * 取不到（低版本或取色失败）时回退到青绿色静态色。
 */
internal object MaterialPalette {
    fun surfaceContainerHigh(context: Context): Int {
        val dark =
            (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val monet =
                systemColor(
                    context,
                    if (dark) android.R.color.system_neutral2_700
                    else android.R.color.system_neutral2_100,
                )
            if (monet != 0) return monet
        }
        return if (dark) DARK_SURFACE_CONTAINER_HIGH else LIGHT_SURFACE_CONTAINER_HIGH
    }

    private fun systemColor(context: Context, id: Int): Int =
        runCatching { context.getColor(id) }.getOrDefault(0)

    /** 浅色：中性浅灰表面回退值，与模块浅色 surfaceInset 对齐。 */
    private const val LIGHT_SURFACE_CONTAINER_HIGH = 0xFFEEEFF2.toInt()

    /** 深色：中性深灰表面回退值，与模块深色 surfaceInset 对齐。 */
    private const val DARK_SURFACE_CONTAINER_HIGH = 0xFF2B2B2E.toInt()
}

/** 绑定实际内容卡实例，避免旧卡片的延迟关闭解除新卡片的屏蔽。 */
internal class PreviewTickerGate {
    private var owner: Any? = null
    private var identity: BubbleIdentity? = null

    fun begin(owner: Any, identity: BubbleIdentity) {
        this.owner = owner
        this.identity = identity
    }

    fun end(owner: Any) {
        if (this.owner !== owner) return
        this.owner = null
        identity = null
    }

    fun blocks(candidate: BubbleIdentity): Boolean = identity?.let {
        it.packageName == candidate.packageName && it.userId == candidate.userId
    } == true
}

/**
 * 气泡通知的内容卡视图入口：以独立窗口挂在气泡旁，把展开、停留、正文滚动与收回的事件接到各协作类上。
 *
 * 本类只持有停留与收回的状态并负责接线，按当前状态给出结论的判断见 logic/NotificationPreviewRules。
 * 各项职责的归属：
 * - 窗口的布局参数与挂载、卸载、重排：NotificationPreviewWindow；
 * - 背景与描边的绘制：NotificationPreviewPainter；
 * - 标题行与正文行：NotificationPreviewContent；
 * - 锚点与落点：NotificationPreviewAnchor；
 * - 展开与收回的动画：NotificationPreviewAnimator；
 * - 正文的横向滚动：NotificationPreviewScroller。
 *
 * 紧凑的通知面板从气泡展开，也收回气泡里。
 */
@SuppressLint("ViewConstructor")
internal class NotificationPreviewView(
    context: Context,
    appName: String?,
    title: String?,
    body: String?,
    alphaPercent: Int,
    autoWidth: Boolean,
    configuredWidthDp: Int,
    overlayAlphaPercent: Int,
    scrollSpeedPxPerSecond: Int,
) : LinearLayout(context) {
    private val handler = Handler(Looper.getMainLooper())
    private val window = NotificationPreviewWindow(context)
    private val painter = NotificationPreviewPainter(context, overlayAlphaPercent)
    private val content =
        NotificationPreviewContent(
            context, appName, title, body, painter.darkMode, autoWidth, configuredWidthDp,
        )
    private val anchor = NotificationPreviewAnchor(this, window, content)
    private val animator =
        NotificationPreviewAnimator(
            owner = this,
            window = window,
            painter = painter,
            anchor = anchor,
            panelAlpha = NotificationPreviewMetrics.panelAlpha(alphaPercent),
            onEntranceEnded = { onEntranceEnded() },
            onCollapseEnded = { removeImmediately() },
        )
    private val scrollGate =
        object : NotificationPreviewScrollGate {
            override val attached: Boolean get() = window.attached
            override val dismissing: Boolean get() = this@NotificationPreviewView.dismissing
            override val dwellScheduled: Boolean get() = this@NotificationPreviewView.dwellScheduled
            override val contentVisible: Boolean get() = visibility == View.VISIBLE
            override fun onContentSettled() = scheduleDwell()
        }
    private val scroller = NotificationPreviewScroller(content, scrollSpeedPxPerSecond, scrollGate)

    private var dismissing = false
    private var dismissedAction: (() -> Unit)? = null

    /** 展开完成后：短正文停 3 秒；超宽正文滚完一遍后再停 3 秒。 */
    private val dwellAction = Runnable { dismiss() }

    /** 通话内容卡常驻：见 [setKeepAlive]。 */
    private var keepAlive = false
    private var dwellScheduled = false
    private var contentSettledAction: (() -> Unit)? = null

    /** 流体云或输入法可能在气泡不动的情况下变化，需要定时重新求落点。 */
    private val fluidCloudPollAction = Runnable { pollFluidCloudPosition() }

    init {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val verticalPadding = dp(NotificationPreviewMetrics.VERTICAL_PADDING_DP)
        setPadding(content.horizontalPadding, verticalPadding, content.horizontalPadding, verticalPadding)
        elevation = dp(NotificationPreviewMetrics.ELEVATION_DP).toFloat()
        setClickable(true)
        setFocusable(false)
        background = painter.background
        addView(
            content.column,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f),
        )
    }

    fun show(bubbleBounds: Rect, preferredPosition: Int): Boolean {
        if (!NotificationPreviewRules.canShow(attached = window.attached, windowAvailable = window.isAvailable)) {
            return false
        }
        window.applyTouchable(true, this)
        anchor.preferredPosition = preferredPosition
        val placement = anchor.resolve(bubbleBounds) ?: return false
        val finalBounds = placement.bounds
        applyPanelMetrics(finalBounds)
        anchor.lastBubbleBounds.set(bubbleBounds)
        val startSize = dp(NotificationPreviewMetrics.START_SIZE_DP)
        anchor.lock(bubbleBounds, placement.side)
        window.params.x = anchor.x - startSize / 2
        window.params.y = anchor.y - startSize / 2
        window.params.width = startSize
        window.params.height = startSize
        painter.cornerRadius = startSize / 2f
        animator.setChildrenAlpha(0f)
        alpha = 0f
        window.params.alpha = 1f
        if (!window.attach(this)) return false

        animator.startEntrance(finalBounds, startSize)
        handler.removeCallbacks(fluidCloudPollAction)
        handler.postDelayed(fluidCloudPollAction, NotificationPreviewTiming.ANCHOR_POLL_FIRST_DELAY_MS)
        return true
    }

    /** 输入法改变纵向位置时，让面板继续锚在移动中的气泡上。 */
    fun updateAnchor(bubbleBounds: Rect?) {
        if (bubbleBounds == null || !NotificationPreviewRules.acceptsAnchor(window.attached, dismissing)) return
        val changed = anchor.sync(bubbleBounds)
        if (NotificationPreviewRules.shouldRefreshPlacement(changed, animator.isEntranceRunning)) {
            updateRestingPlacement()
        }
    }

    /** 展开动画结束：按最终落点校正窗口，随后开始正文的滚动与停留。收回已经开始时不做处理。 */
    private fun onEntranceEnded() {
        if (!window.attached || dismissing) return
        scaleX = 1f
        scaleY = 1f
        updateRestingPlacement()
        scroller.begin()
    }

    /** 按气泡的当前位置重新求落点并刷新窗口；没有落点时隐藏内容卡并排期收回。 */
    private fun updateRestingPlacement() {
        val placement = anchor.resolve(anchor.lastBubbleBounds)
        visibility = if (placement == null) View.INVISIBLE else View.VISIBLE
        // 没有落点时窗口仍挂着（等下一次锚点刷新），但透明窗口不能继续接收触摸：
        // 否则点击气泡「附近」会失效，实际是被这张不可见的卡片拦截。
        window.applyTouchable(placement != null, this)
        if (placement == null) {
            // 无可用落点时不得留下永不收回的隐形卡片。
            scheduleDwell()
            return
        }
        val bounds = placement.bounds
        anchor.lock(anchor.lastBubbleBounds, placement.side)
        val resized = window.params.width != bounds.width || window.params.height != bounds.height
        if (!resized && window.params.x == bounds.left && window.params.y == bounds.top) {
            // 入场动画已经送达最终窗口边界。
            painter.cornerRadius = painter.restingCornerRadiusPx(bounds.height)
            return
        }
        if (resized) applyPanelMetrics(bounds)
        painter.cornerRadius = painter.restingCornerRadiusPx(bounds.height)
        window.params.x = bounds.left
        window.params.y = bounds.top
        window.params.width = bounds.width
        window.params.height = bounds.height
        window.updateLayout(this)
    }

    /** 按落点定下的面板尺寸适配文本与内边距。 */
    private fun applyPanelMetrics(bounds: NotificationPreviewBounds) {
        content.applyPanelMetrics(bounds.width, bounds.height) { horizontal, vertical ->
            setPadding(horizontal, vertical, horizontal, vertical)
        }
    }

    /** 流体云或输入法可能在气泡不动的情况下变化。 */
    private fun pollFluidCloudPosition() {
        if (!NotificationPreviewRules.shouldPollAnchor(window.attached, dismissing)) return
        if (!animator.isEntranceRunning) updateRestingPlacement()
        handler.postDelayed(fluidCloudPollAction, NotificationPreviewTiming.ANCHOR_POLL_INTERVAL_MS)
    }

    /** 跟随滚动通知的速度设置，单位同样为 px/s，不另设配置。 */
    fun setScrollSpeed(speedPxPerSecond: Int) {
        scroller.setSpeed(speedPxPerSecond)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        if (scroller.isScrolling) scroller.schedule()
    }

    /**
     * 常驻内容卡：通话类通知不自动收回。
     *
     * 用户没接听、或对方没挂断时，内容卡必须一直在；等通知被移除（接听/挂断/划掉）再收。
     */
    fun setKeepAlive(value: Boolean) {
        keepAlive = value
        if (value) handler.removeCallbacks(dwellAction)
    }

    private fun scheduleDwell() {
        if (!NotificationPreviewRules.canScheduleDwell(dwellScheduled, window.attached, dismissing)) return
        dwellScheduled = true
        val settled = contentSettledAction
        contentSettledAction = null
        settled?.invoke()
        // 通话类：正文滚完也不收起，等通知自己消失。
        if (!NotificationPreviewRules.dismissesAfterDwell(keepAlive)) return
        handler.removeCallbacks(dwellAction)
        handler.postDelayed(dwellAction, NotificationPreviewTiming.DWELL_MS)
    }

    override fun onDetachedFromWindow() {
        scroller.stop()
        handler.removeCallbacks(dwellAction)
        super.onDetachedFromWindow()
    }

    fun getShowError(): Throwable? = window.showError

    fun setOnPreviewClickListener(action: (() -> Unit)?) {
        setOnClickListener {
            action?.invoke()
        }
    }

    fun setOnDismissedListener(action: (() -> Unit)?) {
        dismissedAction = action
    }

    /** 短正文确认无需滚动，或超宽正文已滚完时回调；用于恢复气泡停留计时。 */
    fun setOnContentSettledListener(action: (() -> Unit)?) {
        contentSettledAction = action
    }

    fun dismiss() {
        if (!NotificationPreviewRules.canDismiss(window.attached, dismissing)) return
        dismissing = true
        // 收起动画期间不再接受点击：否则透明/收缩中的卡片还会截走一次触摸。
        window.applyTouchable(false, this)
        contentSettledAction = null
        scroller.stop()
        handler.removeCallbacks(dwellAction)
        animator.cancelEntrance()
        animator.startCollapse()
    }

    fun removeImmediately() {
        contentSettledAction = null
        scroller.stop()
        handler.removeCallbacks(dwellAction)
        handler.removeCallbacks(fluidCloudPollAction)
        animator.abandon()
        if (!window.detach(this)) return
        scaleX = 1f
        scaleY = 1f
        val callback = dismissedAction
        dismissedAction = null
        callback?.invoke()
    }

    override fun dispatchDraw(canvas: Canvas) {
        val checkpoint = canvas.save()
        painter.clipToMorph(canvas, width, height, anchor.side)
        painter.drawOverlay(canvas, width, height)
        super.dispatchDraw(canvas)
        painter.drawGlassEdge(canvas, width, height)
        canvas.restoreToCount(checkpoint)
    }

    private fun dp(value: Float): Int =
        BubbleSurfaceGeometry.dpToPx(value, resources.displayMetrics.density)
}

/**
 * 气泡通知内容卡的窗口：布局参数，以及窗口管理器的挂载、卸载、重排与可触摸开关。
 *
 * 窗口管理器的异常只在本类收口：挂载失败时记录异常并返回 false，重排失败时忽略（下一帧会再次重排）。
 * 内容卡的其余部分只改写 [params]，不直接接触窗口管理器。
 *
 * @param context 宿主的上下文；窗口管理器与屏幕密度都取自它。
 */
internal class NotificationPreviewWindow(context: Context) {
    private val windowManager: WindowManager? = context.getSystemService(WindowManager::class.java)
    private val resources: Resources = context.resources

    /** 当前窗口是否接收触摸；不可见或没有落点时关闭，避免透明的内容卡挡住下层点击。 */
    private var touchable = true

    /** 窗口已经交给窗口管理器；卸载后复位。 */
    var attached: Boolean = false
        private set

    /** 最近一次挂载失败的原因，供内容卡的 getShowError() 读取。 */
    var showError: Throwable? = null
        private set

    /**
     * 窗口布局参数。展开、收回与落点刷新都直接改写它，再经 [updateLayout] 生效。
     * 初始尺寸只用于挂载前的占位，展示时被展开的起始尺寸覆盖。
     */
    val params: WindowManager.LayoutParams = createParams()

    /** 窗口管理器可用；取不到时内容卡无法挂载。 */
    val isAvailable: Boolean get() = windowManager != null

    /**
     * 宿主当前的窗口度量；窗口管理器缺失时为 null。
     * 编译期的 SDK 不提供窗口度量类型的可引用名称，返回类型交由推断；与其它读取窗口度量的调用点写法一致。
     */
    fun currentMetrics() = windowManager?.currentWindowMetrics

    /** 挂载窗口；窗口管理器缺失时返回 false 且不记录异常，抛出异常时记录异常并返回 false。 */
    fun attach(view: View): Boolean {
        val manager = windowManager ?: return false
        return try {
            manager.addView(view, params)
            attached = true
            true
        } catch (error: Throwable) {
            showError = error
            false
        }
    }

    /** 立即卸载窗口；未挂载时不做处理。返回卸载前是否处于挂载状态。 */
    fun detach(view: View): Boolean {
        if (!attached) return false
        try {
            windowManager?.removeViewImmediate(view)
        } catch (ignored: Throwable) {
        }
        attached = false
        return true
    }

    /** 按当前的 [params] 重排窗口；失败时忽略。 */
    fun updateLayout(view: View) {
        try {
            windowManager?.updateViewLayout(view, params)
        } catch (ignored: Throwable) {
        }
    }

    /**
     * 切换窗口的可触摸状态。
     *
     * 只改 FLAG_NOT_TOUCHABLE：命中测试在 WMS 侧跳过整块窗口，触摸落到下层应用；
     * 不能用 View 的 visibility 或返回 false 代替，窗口已经拿到事件，不会再派发给下层。
     * 状态没有变化时不重排；尚未挂载时只记录状态，挂载时随 [params] 生效。
     */
    fun applyTouchable(value: Boolean, view: View) {
        if (touchable == value) return
        touchable = value
        val flag = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        params.flags = if (value) params.flags and flag.inv() else params.flags or flag
        if (attached) updateLayout(view)
    }

    private fun createParams(): WindowManager.LayoutParams {
        val startSize = dp(NotificationPreviewMetrics.WINDOW_START_SIZE_DP)
        val params = WindowManager.LayoutParams(
            startSize, startSize,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        )
        // 与气泡一样用显示坐标定位。安全内边距只在落点求解里加一次，不让 WMS 再偏移这个窗口。
        params.gravity = Gravity.TOP or Gravity.LEFT
        params.setFitInsetsTypes(0)
        params.layoutInDisplayCutoutMode =
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        params.setTitle(WINDOW_TITLE)
        return params
    }

    private fun dp(value: Float): Int =
        BubbleSurfaceGeometry.dpToPx(value, resources.displayMetrics.density)

    private companion object {
        const val WINDOW_TITLE = "Bubble notification content"
    }
}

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

/**
 * 气泡通知内容卡的正文滚动逐帧读取的视图状态与结算回调。
 *
 * 状态由视图入口在取值时提供：滚动方只在需要时读取，视图入口不向滚动方暴露可写状态。
 */
internal interface NotificationPreviewScrollGate {
    /** 窗口仍挂在窗口管理器上。 */
    val attached: Boolean

    /** 收回已经开始。 */
    val dismissing: Boolean

    /** 停留计时已经排期；此后不再推进滚动。 */
    val dwellScheduled: Boolean

    /** 内容卡当前可见；不可见时位移保持不动，重新可见后接着滚动。 */
    val contentVisible: Boolean

    /** 短正文确认无需滚动，或超宽正文已滚完一遍。 */
    fun onContentSettled()
}

/**
 * 气泡通知内容卡的正文滚动：正文比视口宽时按固定速度横向滚动，滚完一遍后结算。
 *
 * 推进由 Choreographer 逐帧回调完成：回调里按经过的时间与速度算出位移，再把位移写到正文行上。
 * 是否继续滚动、位移何时到头的判断见 logic/NotificationPreviewRules；
 * 位移的推进算法与滚动通知共用 HorizontalTickerMotion。
 *
 * @param speedPxPerSecond 滚动速度（px/s），越界时按滚动通知速度设置的取值范围收口。
 * @param gate 视图入口提供的状态与结算回调。
 */
internal class NotificationPreviewScroller(
    private val content: NotificationPreviewContent,
    speedPxPerSecond: Int,
    private val gate: NotificationPreviewScrollGate,
) {
    private var contentScrollSpeed = ModulePreferences.coerceStatusScrollSpeed(speedPxPerSecond).toFloat()
    private var contentScrolling = false
    private var contentScrollOffset = 0f
    private var contentScrollStepAt = 0L
    private val contentScrollFrame = Choreographer.FrameCallback { step() }

    /** 是否处于滚动状态；处于滚动状态时每次布局完成都会重新排期一帧。 */
    val isScrolling: Boolean get() = contentScrolling

    /** 跟随滚动通知的速度设置更新滚动速度，单位为 px/s，不另设配置。 */
    fun setSpeed(speedPxPerSecond: Int) {
        contentScrollSpeed = ModulePreferences.coerceStatusScrollSpeed(speedPxPerSecond).toFloat()
        // 步进起点重新计时：滚动中改速度时，下一帧不按新速度补算旧速度下的时间。
        contentScrollStepAt = SystemClock.uptimeMillis()
    }

    /** 展开完成后开始滚动：进入滚动状态并排期第一帧。 */
    fun begin() {
        contentScrolling = true
        schedule()
    }

    /** 停止滚动并撤掉尚未执行的帧回调。 */
    fun stop() {
        contentScrolling = false
        Choreographer.getInstance().removeFrameCallback(contentScrollFrame)
    }

    /**
     * 排期下一帧。正文不需要滚动时直接结算：位移归零、退出滚动状态并通知停留计时。
     * 帧回调先撤销再判断状态，退出滚动状态后不会残留一次推进。
     */
    fun schedule() {
        val choreographer = Choreographer.getInstance()
        choreographer.removeFrameCallback(contentScrollFrame)
        if (!canStep()) return
        val viewport = content.viewportWidthPx()
        // 首帧可能尚未完成布局；onLayout 会带着真实宽度再次进来。
        if (!content.isLaidOut || viewport <= 0) return
        val textWidth = content.textWidthPx()
        if (!HorizontalTickerMotion.shouldScroll(textWidth, viewport.toFloat())) {
            contentScrollOffset = 0f
            content.scrollHorizontallyTo(0)
            contentScrolling = false
            gate.onContentSettled()
            return
        }
        contentScrollStepAt = SystemClock.uptimeMillis()
        choreographer.postFrameCallback(contentScrollFrame)
    }

    private fun step() {
        if (!canStep()) return
        val viewport = content.viewportWidthPx()
        if (!content.isLaidOut || viewport <= 0) return
        val textWidth = content.textWidthPx()
        if (!HorizontalTickerMotion.shouldScroll(textWidth, viewport.toFloat())) {
            contentScrollOffset = 0f
            content.scrollHorizontallyTo(0)
            stop()
            gate.onContentSettled()
            return
        }
        val timestamp = SystemClock.uptimeMillis()
        val elapsed = Math.max(0L, timestamp - contentScrollStepAt)
        contentScrollStepAt = timestamp
        // TextView 的最大横向滚动量是「文本宽 - 视口宽」；滚到这里正文尾部
        // 正好贴住右沿，也就是全部内容都看过一遍。
        val scrollRange = NotificationPreviewRules.scrollRangePx(textWidth, viewport)
        contentScrollOffset =
            NotificationPreviewRules.advanceScroll(contentScrollOffset, gate.contentVisible) {
                HorizontalTickerMotion.advanceOffset(
                    contentScrollOffset, elapsed, contentScrollSpeed, scrollRange,
                )
            }
        if (NotificationPreviewRules.isScrollFinished(contentScrollOffset, scrollRange)) {
            // 整条正文已经滚完一遍：留在末尾，停 3 秒再收回。
            content.scrollHorizontallyTo(Math.round(scrollRange))
            stop()
            gate.onContentSettled()
            return
        }
        content.scrollHorizontallyTo(Math.round(-contentScrollOffset))
        Choreographer.getInstance().postFrameCallback(contentScrollFrame)
    }

    /** 当前是否允许推进一帧；状态由视图入口在此时提供。 */
    private fun canStep(): Boolean =
        NotificationPreviewRules.canScroll(
            scrolling = contentScrolling,
            attached = gate.attached,
            dismissing = gate.dismissing,
            dwellScheduled = gate.dwellScheduled,
        )
}

/**
 * 查找当前可见的 ColorOS 流体云（胶囊/实时活动）屏幕边界。
 *
 * ColorOS 的流体云实现随版本与插件而变，但它们都以可见的 SystemUI 视图存在，
 * 名字里带 capsule / fluid / seedling，因此用它们的真实屏幕边界，
 * 而不是写死一个刘海高度；隐藏或过小的辅助视图一律忽略。
 *
 * 状态栏里常驻的 `CapsulePluginContainer`（tag=status_bar_capsule_container）
 * 是铺满整条状态栏的容器，不是流体云本体；具体候选规则见 [FluidCloudRules]，
 * 容器会被跳过但继续向下遍历其子视图。
 *
 * 滚动通知（判断短消息是否被流体云盖住）与通知内容卡避让共用这一份检测。
 */
internal object FluidCloudDetector {
    private const val MAX_CAPSULE_HEIGHT_DP = 180f

    fun find(
        resources: Resources,
        exclude: View? = null,
        windowRoot: View? = null,
    ): Rect? {
        val maxHeightPx =
            TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                MAX_CAPSULE_HEIGHT_DP,
                resources.displayMetrics,
            )
        var best: Rect? = null
        val restrictRoot = windowRoot?.rootView
        try {
            val globalClass = Class.forName("android.view.WindowManagerGlobal")
            val getInstance = globalClass.getMethod("getInstance")
            val getWindowViews = globalClass.getMethod("getWindowViews")
            val global = getInstance.invoke(null)
            val roots = if (global == null) null else getWindowViews.invoke(global)
            if (roots !is List<*>) return null
            for (root in roots) {
                if (root !is View) continue
                if (restrictRoot != null && root !== restrictRoot) continue
                val found = findInView(root, exclude, maxHeightPx, root.width)
                if (found != null && (best == null ||
                        found.width() * found.height() > best.width() * best.height())
                ) {
                    best = found
                }
            }
        } catch (ignored: Throwable) {
            return null
        }
        return best?.let { Rect(it) }
    }

    private fun findInView(
        view: View?,
        exclude: View?,
        maxHeightPx: Float,
        rootWidth: Int,
    ): Rect? {
        if (view == null || view === exclude) return null
        if (!FluidCloudRules.isActuallyDisplayed(
                attachedToWindow = view.isAttachedToWindow,
                shown = view.isShown,
                windowVisible = view.windowVisibility == View.VISIBLE,
                viewVisible = view.visibility == View.VISIBLE,
                alpha = view.alpha,
                width = view.width,
                height = view.height,
            )
        ) {
            return null
        }
        var own: Rect? = null
        var identity = view.javaClass.name.lowercase(Locale.ROOT)
        try {
            val id = view.id
            if (id != View.NO_ID && id != 0) {
                val entry = view.resources.getResourceEntryName(id)
                if (entry != null) identity += " " + entry.lowercase(Locale.ROOT)
            }
        } catch (ignored: Throwable) {
        }
        val tag = view.tag
        if (tag != null) identity += " " + tag.toString().lowercase(Locale.ROOT)
        val description = view.contentDescription
        if (description != null) {
            identity += " " + description.toString().lowercase(Locale.ROOT)
        }
        if (FluidCloudRules.isCapsuleCandidate(
                identity = identity,
                width = view.width,
                height = view.height,
                maxHeightPx = maxHeightPx,
                rootWidth = rootWidth,
            )
        ) {
            // 采用实际可见区域（考虑祖先裁剪、平移/缩放/离屏），而非原始 layout 宽高；
            // 避免动画中、被裁剪或不可见的胶囊仍按逻辑尺寸参与相交判定。
            val visible = Rect()
            if (view.getGlobalVisibleRect(visible) && !visible.isEmpty) {
                own = visible
            }
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                val child = findInView(view.getChildAt(i), exclude, maxHeightPx, rootWidth)
                val best = own
                if (child != null && (best == null ||
                        child.width() * child.height() > best.width() * best.height())
                ) {
                    own = child
                }
            }
        }
        return own
    }
}

/**
 * 流体云候选视图的纯判定规则（不依赖 Android View，可在 JVM 单测里直接验证）。
 *
 * ColorOS 状态栏里除了真正显示出来的流体云胶囊，还存在常驻的布局容器，例如
 * `com.oplus.systemui.statusbar.seeding.CapsulePluginContainer`
 * （tag=`status_bar_capsule_container`，match_parent 铺满整条状态栏）。
 * 如果只按类名/资源名/标签里有没有 capsule/fluid/seedling 来判断，这些容器会被
 * 误当成流体云，盖住整个状态栏，导致所有短消息都被强制滚动。
 *
 * 因此这里把「容器类视图」和「铺满整个窗口宽度的视图」从候选中排除，只把
 * 真正紧凑的胶囊/实时活动视图当作流体云；容器本身仍会在检测器里继续向下遍历，
 * 以便找到它内部真正显示出来的胶囊子视图。
 */
internal object FluidCloudRules {
    private val CLOUD_KEYWORDS = listOf("capsule", "fluid", "seedling")

    /** 这些名字代表承载流体云的布局容器/占位，不是胶囊本体。 */
    private val CONTAINER_KEYWORDS = listOf("container", "fake", "stub")

    private const val OWN_PACKAGE = KnownPackages.MODULE

    /** 与检测器里“忽略几乎透明视图”的阈值保持一致。 */
    const val MIN_VISIBLE_ALPHA = 0.05f

    /**
     * 视图是否真的在屏幕上可显示：已挂到窗口、自身及祖先可见、所在窗口可见、
     * alpha 足够且尺寸有效。隐藏/动画外/其它不可见图层不得当成流体云。
     */
    fun isActuallyDisplayed(
        attachedToWindow: Boolean,
        shown: Boolean,
        windowVisible: Boolean,
        viewVisible: Boolean,
        alpha: Float,
        width: Int,
        height: Int,
    ): Boolean {
        if (!attachedToWindow || !shown || !windowVisible || !viewVisible) return false
        if (alpha < MIN_VISIBLE_ALPHA) return false
        return width > 0 && height > 0
    }

    /**
     * @param identity 类名、资源 id 名、tag、contentDescription 拼成的标识（大小写不敏感）。
     * @param width 视图当前宽度（像素），必须 > 0。
     * @param height 视图当前高度（像素），必须 > 0 且不超过 [maxHeightPx]。
     * @param rootWidth 所在窗口根视图宽度；候选宽度达到整窗宽度时视为铺满窗口的容器。
     */
    fun isCapsuleCandidate(
        identity: String,
        width: Int,
        height: Int,
        maxHeightPx: Float,
        rootWidth: Int = 0,
    ): Boolean {
        if (width <= 0 || height <= 0) return false
        if (height > maxHeightPx) return false
        val text = identity.lowercase(Locale.ROOT)
        if (text.isBlank()) return false
        // 模块自己的滚动通知/内容卡/预览视图永不参与流体云判定。
        if (text.contains(OWN_PACKAGE)) return false
        if (CONTAINER_KEYWORDS.any { text.contains(it) }) return false
        // 真正的胶囊是紧凑视图；在宽窗口里铺满整窗宽度的只能是容器或状态栏本身。
        // 独立的窄胶囊窗口（根视图本身就很窄）不适用这条，避免漏掉真实流体云。
        if (rootWidth > 0 && rootWidth > maxHeightPx * 2f && width >= rootWidth) return false
        return CLOUD_KEYWORDS.any { text.contains(it) }
    }
}
