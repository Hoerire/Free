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
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.Path
import android.graphics.drawable.GradientDrawable
import io.github.hoerire.free.logic.NotificationPreviewAnchoredGeometry
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import io.github.hoerire.free.logic.NotificationPreviewBounds
import io.github.hoerire.free.logic.NotificationPreviewMotion
import io.github.hoerire.free.logic.NotificationPreviewTiming
import android.os.Build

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

    /** 浅色：system_neutral2_100 的静态回退值。 */
    private const val LIGHT_SURFACE_CONTAINER_HIGH = 0xFFE1E7E6.toInt()

    /** 深色：system_neutral2_700 的静态回退值。 */
    private const val DARK_SURFACE_CONTAINER_HIGH = 0xFF202625.toInt()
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
