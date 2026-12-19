package io.github.hoerire.free.window

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.exp
import android.animation.ValueAnimator

internal data class OverlaySafeInsets(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 0f,
    val bottom: Float = 0f,
)

internal data class OverlayBounds(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float
        get() = right - left

    val height: Float
        get() = bottom - top
}

internal data class RadialVisualMetrics(
    val radius: Float,
    val plateDiameter: Float,
    val iconDiameter: Float,
    val selectionEnterRadius: Float,
    val selectionKeepRadius: Float,
    val itemPadding: Float,
    val pixelsPerBaseDp: Float,
)

internal data class PanelVisualMetrics(
    val bounds: OverlayBounds,
    val columns: Int,
    val cellHeight: Float,
    val iconDiameter: Float,
    val labelTextSize: Float,
    val labelTopOffset: Float,
    val contentHorizontalPadding: Float,
    val horizontalTextPadding: Float,
    val topPadding: Float,
    val cornerRadius: Float,
    val maxScroll: Float,
)

internal data class AdaptiveOverlayMetrics(
    val radial: RadialVisualMetrics,
    val panel: PanelVisualMetrics,
)

/**
 * 一次布局要同时喂饱两套完全不同的尺寸规则：
 * 扇形按屏幕比例缩放，面板则跟随系统图标尺度和文字的排版预算。
 * 两者只共享「短边」与底角锚点，所以这里把计算拆成扇、板和公共预算三段。
 */
internal object AdaptiveOverlayGeometry {
    fun calculate(
        width: Float,
        height: Float,
        safeInsets: OverlaySafeInsets,
        systemIconSize: Float,
        density: Float,
        radialItemCount: Int,
        radialHitRangeDp: Float? = null,
        radialIconSizeDp: Float? = null,
        radialRadiusPercent: Int? = null,
        radialInsets: OverlaySafeInsets = safeInsets,
        fontScale: Float,
        panelItemCount: Int,
        anchorOnLeft: Boolean,
    ): AdaptiveOverlayMetrics {
        require(width > 0f && height > 0f)

        val content = contentBox(width, height, safeInsets)
        val shortEdge = min(width, height)
        val plate = plateDiameter(shortEdge, systemIconSize)
        val referenceRadius = panelReferenceRadius(shortEdge, content.height, plate)
        val iconDp = radialIconSizeDp ?: RadialIconGeometry.BASE_ICON_DIAMETER_DP
        val radial =
            RadialIconGeometry.fit(
                width = width,
                height = height,
                density = density,
                safeInsets = radialInsets,
                itemCount = radialItemCount,
                hitRadiusDp = radialHitRangeDp,
                iconSizeDp = iconDp,
                radiusPercent = (radialRadiusPercent ?: 100).toFloat(),
            )
        return AdaptiveOverlayMetrics(
            radial = radial,
            panel =
                panelMetrics(
                    windowWidth = width,
                    windowHeight = height,
                    insets = safeInsets,
                    content = content,
                    plate = plate,
                    referenceRadius = referenceRadius,
                    iconSizeDp = iconDp,
                    fontScale = fontScale,
                    itemCount = panelItemCount,
                    anchorOnLeft = anchorOnLeft,
                ),
        )
    }

    /** 扣掉安全区后的可用区域；窗口比安全区还小时仍留 1px，避免后续预算除出 0。 */
    private data class ContentBox(val width: Float, val height: Float)

    private fun contentBox(width: Float, height: Float, insets: OverlaySafeInsets): ContentBox =
        ContentBox(
            width = max(width - insets.left - insets.right, 1f),
            height = max(height - insets.top - insets.bottom, 1f),
        )

    /** 底角圆的直径：先取系统图标，再夹到短边的一个很窄的区间里，保证大屏上不会夸张。 */
    private fun plateDiameter(shortEdge: Float, systemIconSize: Float): Float {
        val seed = systemIconSize.takeIf { it > 0f } ?: (shortEdge * FALLBACK_ICON_RATIO)
        return (seed * PLATE_TO_ICON_RATIO)
            .coerceIn(shortEdge * PLATE_MIN_SHORT_RATIO, shortEdge * PLATE_MAX_SHORT_RATIO)
    }

    /** 面板宽高的参考半径；至少离底角圆留出「一屏能放下」的距离。 */
    private fun panelReferenceRadius(shortEdge: Float, safeHeight: Float, plate: Float): Float {
        val byWidth = shortEdge * REFERENCE_WIDTH_RATIO
        val byHeight = safeHeight * REFERENCE_HEIGHT_RATIO
        return max(min(byWidth, byHeight), plate * MIN_PLATE_DISTANCE)
    }

    private fun panelMetrics(
        windowWidth: Float,
        windowHeight: Float,
        insets: OverlaySafeInsets,
        content: ContentBox,
        plate: Float,
        referenceRadius: Float,
        iconSizeDp: Float,
        fontScale: Float,
        itemCount: Int,
        anchorOnLeft: Boolean,
    ): PanelVisualMetrics {
        val margin = plate * OUTER_MARGIN_RATIO
        val requestedPadding = plate * CONTENT_PADDING_RATIO
        val labelSize = plate * LABEL_RATIO * fontScale.coerceAtLeast(0.1f)
        val textPadding = labelSize * LABEL_SIDE_PADDING_RATIO
        // 面板图标跟随「图标大小」同比缩放：扇内扇外共用一套尺寸，避免两处图标对不上。
        val iconScale = (iconSizeDp / RadialIconGeometry.BASE_ICON_DIAMETER_DP).coerceIn(0.7f, 1.4f)
        val iconDiameter = plate * PANEL_ICON_RATIO * iconScale
        val cellWidth = max(iconDiameter * ICON_CELL_RATIO, labelSize * LABEL_CELL_RATIO)

        // 宽度预算：屏宽与参考半径谁更紧就用谁，但不能窄到连一格都放不下。
        val availableWidth = max(content.width - margin * 2f, 1f)
        val widthBudget = min(availableWidth, max(cellWidth, referenceRadius * PANEL_WIDTH_RATIO))
        val contentPadding = min(requestedPadding, widthBudget * MAX_CONTENT_PADDING_RATIO)
        val fittingColumns =
            floor((widthBudget - contentPadding * 2f) / cellWidth).toInt().coerceAtLeast(1)
        val columns = min(itemCount.coerceAtLeast(1), fittingColumns)
        // 条目装得下一行时按自然宽度收边，装不下时铺满预算宽度。
        val naturalWidth = cellWidth * columns + contentPadding * 2f
        val panelWidth = if (itemCount > columns) widthBudget else min(widthBudget, naturalWidth)

        val labelGap = labelSize * LABEL_GAP_RATIO
        val labelLine = labelSize * LABEL_LINE_HEIGHT_RATIO
        val rowHeight = max(iconDiameter * ICON_ROW_RATIO, iconDiameter + labelLine + labelGap)
        val verticalPadding = rowHeight * VERTICAL_PADDING_RATIO
        val rows = ceil(itemCount / columns.toFloat()).toInt().coerceAtLeast(1)
        val naturalHeight = rows * rowHeight + verticalPadding * 2f
        val availableHeight = max(content.height - margin * 2f, 1f)
        // 高度预算至少保证一整行可见，剩余部分才交给参考半径。
        val minimumHeight = min(availableHeight, rowHeight + verticalPadding * 2f)
        val heightBudget =
            max(minimumHeight, min(availableHeight, referenceRadius * PANEL_HEIGHT_RATIO))
        val panelHeight = min(naturalHeight, heightBudget)

        val left =
            if (anchorOnLeft) {
                insets.left + margin
            } else {
                windowWidth - insets.right - margin - panelWidth
            }
        val bottom = windowHeight - insets.bottom - margin
        val box = OverlayBounds(left, bottom - panelHeight, left + panelWidth, bottom)
        val corner = min(plate * CORNER_RATIO, min(panelWidth, panelHeight) / 2f)
        return PanelVisualMetrics(
            bounds = box,
            columns = columns,
            cellHeight = rowHeight,
            iconDiameter = iconDiameter,
            labelTextSize = labelSize,
            labelTopOffset = iconDiameter / 2f + labelGap,
            contentHorizontalPadding = contentPadding,
            horizontalTextPadding = textPadding,
            topPadding = verticalPadding,
            cornerRadius = corner,
            maxScroll = (naturalHeight - panelHeight).coerceAtLeast(0f),
        )
    }

    private const val FALLBACK_ICON_RATIO = 0.13f
    private const val PLATE_TO_ICON_RATIO = 0.66f
    private const val PLATE_MIN_SHORT_RATIO = 0.07f
    private const val PLATE_MAX_SHORT_RATIO = 0.10f
    private const val REFERENCE_WIDTH_RATIO = 0.60f
    private const val REFERENCE_HEIGHT_RATIO = 0.34f
    private const val MIN_PLATE_DISTANCE = 4.8f
    private const val OUTER_MARGIN_RATIO = 0.55f
    private const val CONTENT_PADDING_RATIO = 0.40f
    private const val MAX_CONTENT_PADDING_RATIO = 0.16f
    private const val LABEL_RATIO = 0.34f
    private const val PANEL_ICON_RATIO = 1.07f
    private const val ICON_CELL_RATIO = 1.55f
    private const val LABEL_CELL_RATIO = 5.6f
    private const val PANEL_WIDTH_RATIO = 1.75f
    private const val LABEL_SIDE_PADDING_RATIO = 0.20f
    private const val LABEL_GAP_RATIO = 0.42f
    private const val LABEL_LINE_HEIGHT_RATIO = 1.15f
    private const val ICON_ROW_RATIO = 1.78f
    private const val VERTICAL_PADDING_RATIO = 0.18f
    private const val PANEL_HEIGHT_RATIO = 1.82f
    private const val CORNER_RATIO = 0.80f
}

/**
 * 图标位图处理。
 *
 * 只保留两件事：把位图「压成圆」，以及量出**可见内容**占外框多大一块。
 * 绘制期用 clipPath 或 PorterDuff 蒙版都不稳定（满底位图不裁、硬件位图会吞掉
 * Xfermode），因此在生成目录时直接把像素做成圆，绘制层只负责缩放绘制。
 */
internal object IconContentMetrics {
    /**
     * 判定「这里有内容」的 alpha 下限。
     *
     * 压得太低会把图标四周的柔和投影也算成内容，量出来永远是满框；
     * 32/255（约 12%）刚好把投影滤掉、留下真正看得见的图形。
     */
    private const val VISIBLE_ALPHA = 32

    /** 内容占比的下限：再小就不是"图标偏小"而是图本身有问题，别把圆盘缩成一个点。 */
    private const val MIN_RATIO = 0.2f

    /** 裁圆结果缓存：同一位图只裁一次，避免每次呼出菜单都重做合成。 */
    private val circleCache = java.util.WeakHashMap<Bitmap, Bitmap>()

    /** 内容占比缓存：目录重建时会重复问同一批位图。 */
    private val ratioCache = java.util.WeakHashMap<Bitmap, Float>()

    /**
     * 把图标压成圆。
     *
     * 关键是**先取内容再裁圆**，不能只做圆形裁剪：主题图标常常是"带透明内边距的圆角方块"，
     * 图形比裁剪圈小一圈，只裁圆的话图形原样留着，看上去还是方的（第三主题下即如此）。
     * 这里先把有像素的那块裁成正方形、铺满整张，再裁圆——圆角方块的四个角正好被切掉，
     * 得到的是真正的圆形图标；系统那种满幅图标则与原图完全一致（内容本来就占满外框）。
     */
    fun circular(bitmap: Bitmap): Bitmap {
        if (bitmap.width <= 0 || bitmap.height <= 0) return bitmap
        circleCache[bitmap]?.let { return it }
        val size = maxOf(bitmap.width, bitmap.height)
        val output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val content = contentRectOf(bitmap)
        // 取内容里最大的居中正方形，保住长宽比不被拉变形；正方形铺满整张后多余部分由圆裁掉。
        val side = maxOf(1f, minOf(content.width(), content.height()))
        val source =
            RectF(
                content.centerX() - side / 2f,
                content.centerY() - side / 2f,
                content.centerX() + side / 2f,
                content.centerY() + side / 2f,
            )
        val shader =
            BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setLocalMatrix(
                    Matrix().apply {
                        setRectToRect(
                            source,
                            RectF(0f, 0f, size.toFloat(), size.toFloat()),
                            Matrix.ScaleToFit.FILL,
                        )
                    },
                )
            }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            this.shader = shader
        }
        Canvas(output).drawCircle(size / 2f, size / 2f, size / 2f, paint)
        circleCache[bitmap] = output
        return output
    }

    /** 可见内容的包围盒（像素坐标）；整张全透明时回落到整张位图。 */
    fun contentRectOf(bitmap: Bitmap): RectF {
        if (bitmap.width <= 0 || bitmap.height <= 0) return RectF()
        val bounds = boundsOf(bitmap.width, bitmap.height, pixelsOf(bitmap))
        return if (bounds == null) {
            RectF(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat())
        } else {
            RectF(
                bounds[0].toFloat(),
                bounds[1].toFloat(),
                bounds[2] + 1f,
                bounds[3] + 1f,
            )
        }
    }

    private fun pixelsOf(bitmap: Bitmap): IntArray {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return pixels
    }

    /**
     * 可见内容直径占外框的比例（0.2..1）。
     *
     * 「更多」圆盘没有自己的图标可量，只能跟着同圈图标的可见大小走；这里给出量化的依据。
     */
    fun contentDiameterRatio(bitmap: Bitmap): Float {
        if (bitmap.width <= 0 || bitmap.height <= 0) return 1f
        ratioCache[bitmap]?.let { return it }
        val ratio = contentRatioOf(bitmap.width, bitmap.height, pixelsOf(bitmap))
        ratioCache[bitmap] = ratio
        return ratio
    }

    /** [contentDiameterRatio] 的纯计算版本：给一组 ARGB 像素求内容边长占比，便于单测。 */
    fun contentRatioOf(width: Int, height: Int, argb: IntArray): Float {
        require(width > 0 && height > 0) { "bitmap must not be empty" }
        require(argb.size >= width * height) { "pixel buffer is smaller than the bitmap" }
        // 整张全透明：没有内容可量，按满幅处理，别让圆盘凭空缩一圈。
        val bounds = boundsOf(width, height, argb) ?: return 1f
        val content = maxOf(bounds[2] - bounds[0] + 1, bounds[3] - bounds[1] + 1).toFloat()
        return (content / maxOf(width, height)).coerceIn(MIN_RATIO, 1f)
    }

    /** 返回 `[minX, minY, maxX, maxY]`；没有任何可见像素时返回 null。 */
    private fun boundsOf(width: Int, height: Int, argb: IntArray): IntArray? {
        var minX = width
        var maxX = -1
        var minY = height
        var maxY = -1
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                if (argb[row + x] ushr 24 <= VISIBLE_ALPHA) continue
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
            }
        }
        return if (maxX < minX || maxY < minY) null else intArrayOf(minX, minY, maxX, maxY)
    }
}

internal data class RadialEntryVisuals(
    val contentAlpha: Float,
    val radialProgress: Float,
    /** 水平向内过冲距离的倍数；可以为负。 */
    val horizontalOvershoot: Float,
    val rotationDegrees: Float,
    val iconScale: Float,
)

/** 菜单进场：半径从角落铺开到满值，图标一路放大并轻微回弹。 */
internal object RadialEntryMotion {
    // 进场时长不在这里：它由设置项「展开时长」决定（ModulePreferences.DEFAULT_RADIAL_EXPAND_DURATION_MS
    // 是默认值），浮层按「抬手时刻 + 该时长」倒推首帧起点，见 logic/RadialEntryTiming。
    const val SELECTION_DURATION_MILLIS = 200L
    const val HORIZONTAL_OVERSHOOT_DP = 6f

    /** 淡入曲线：Material 3 emphasized decelerate。 */
    private val fade =
        CubicMotionCurve(
            SystemMotion.EMPHASIZED_DECELERATE_X1,
            SystemMotion.EMPHASIZED_DECELERATE_Y1,
            SystemMotion.EMPHASIZED_DECELERATE_X2,
            SystemMotion.EMPHASIZED_DECELERATE_Y2,
        )

    /**
     * 缩放回弹曲线：中间控制点 1.32，采样值轻微超过 1 再回落。
     *
     * CubicMotionCurve 只钳制输入，输出允许越界，这才有"冲过头再收回来"的手感。
     */
    private val springEase = CubicMotionCurve(0.25f, 1.32f, 0.5f, 1f)

    /**
     * 展开曲线：像一根被拉开的软带 —— 起步轻、中段加速、越过终点后回弹收敛。
     *
     * 旧曲线（0.2/0/0/1）把大部分半径压在开头 40%：八个图标从底角同一点出发、
     * 在极短时间里散开，观感是"弹射 + 一串虚影"。现在起点更柔和，
     * 末段 y 越过 1（约 7%）再落回 1，展开完成时有一次明显的软回弹。
     */
    private val expandEase = CubicMotionCurve(0.30f, 0.05f, 0.62f, 1.40f)

    /**
     * 选中曲线：两端都缓（0.32, 0 → 0.22, 1）。
     *
     * 依据：起步段过陡（如 0.2/0/0/1）时，图标在头两帧就完成大半放大，
     * 读起来是「突然变大」而不是「放大」。
     */
    private val selection = CubicMotionCurve(0.32f, 0f, 0.22f, 1f)

    fun sample(linearProgress: Float): RadialEntryVisuals {
        val progress = linearProgress.coerceIn(0f, 1f)
        val spring = springEase.sample(progress)
        // 透明度提前到位：飞行途中图标必须是实心的，半透明叠加高速位移将产生残影。
        val alphaRamp = fade.sample((progress * 1.6f).coerceIn(0f, 1f))
        return RadialEntryVisuals(
            contentAlpha = alphaRamp,
            // 半径从 0 长到 100%：图标从角落飞出来，而不是直接出现在终点。
            radialProgress = expandEase.sample(progress),
            horizontalOvershoot = 0f,
            rotationDegrees = 0f,
            // 起步 0.9：图标几乎原大飞行，放大只发生在末端回弹那一小段。
            iconScale = 0.9f + 0.1f * spring,
        )
    }

    /**
     * 选中进度：同时驱动光圈粗细、外发光、图标放大与新增的投影/细边高光，
     * 全部按同一条曲线，避免几种效果各走各的节奏。
     */
    fun selectionProgress(linearProgress: Float): Float = selection.sample(linearProgress)
}

/** 时间三次曲线的求值器：输入钳在 0..1，输出按设计允许越过 1。 */
internal class CubicMotionCurve(
    private val firstControlX: Float,
    private val firstControlY: Float,
    private val secondControlX: Float,
    private val secondControlY: Float,
) {
    fun sample(linearProgress: Float): Float {
        val target = linearProgress.coerceIn(0f, 1f)
        when (target) {
            0f -> return 0f
            1f -> return 1f
        }
        // 二分反解 t：x(t) 单调，20 次后的误差远小于一个像素。
        var lower = 0f
        var upper = 1f
        repeat(20) {
            val middle = (lower + upper) / 2f
            lower = if (xAt(middle) < target) middle else lower
            upper = if (xAt(middle) < target) upper else middle
        }
        val solved = (lower + upper) / 2f
        return yAt(solved)
    }

    private fun xAt(t: Float): Float = cubic(t, firstControlX, secondControlX)

    private fun yAt(t: Float): Float = cubic(t, firstControlY, secondControlY)

    private fun cubic(t: Float, c1: Float, c2: Float): Float {
        val u = 1f - t
        return t * t * t + 3f * u * t * t * c2 + 3f * u * u * t * c1
    }
}

internal data class RadialExitVisuals(
    val contentAlpha: Float,
    val scrimAlpha: Float,
    val contentScale: Float,
)

/**
 * 菜单退场：条目留在原地不动，内容与遮罩按各自的时间线淡出。
 *
 * 时长不归这里管（取消与选中收起共用「收回时长」设置），本对象只回答
 * 「进度走到某一点时，每一层画成什么样」。
 */
internal object RadialExitMotion {
    private const val CONTENT_WINDOW = 0.72f
    private const val CONTENT_SCALE_FLOOR = 0.94f

    fun sample(linearProgress: Float): RadialExitVisuals {
        val progress = linearProgress.coerceIn(0f, 1f)
        val content = ease(progress / CONTENT_WINDOW)
        return RadialExitVisuals(
            contentAlpha = 1f - content,
            scrimAlpha = 1f - ease(progress),
            contentScale = CONTENT_SCALE_FLOOR + (1f - CONTENT_SCALE_FLOOR) * (1f - content),
        )
    }

    /** 内容比遮罩早收尾，所以缩放的起点只按内容进度算，用 S 曲线避免两端生硬。 */
    private fun ease(value: Float): Float {
        val t = value.coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}

internal data class RadialHandoffVisuals(
    val revealProgress: Float,
    val contentAlpha: Float,
    val contentScale: Float,
    val scrimProgress: Float,
)

/**
 * 松手到面板接管之间没有新的几何，只有「冻结」和「交接」两件事：
 * 展开进度停在抬手那一刻，淡出沿用菜单退场曲线；遮罩取冻结展开与面板展开
 * 的较大者，面板已经压暗背景时不能让遮罩退回菜单的旧浓度。
 */
internal object RadialHandoffMotion {
    const val DURATION_MILLIS = 160L

    fun sample(frozenRevealProgress: Float, handoffProgress: Float, panelProgress: Float): RadialHandoffVisuals {
        val fade = RadialExitMotion.sample(handoffProgress)
        val freeze = frozenRevealProgress.coerceIn(0f, 1f)
        val panel = panelProgress.coerceIn(0f, 1f)
        return RadialHandoffVisuals(
            revealProgress = freeze,
            contentAlpha = fade.contentAlpha,
            contentScale = fade.contentScale,
            scrimProgress = maxOf(freeze, panel),
        )
    }
}

/**
 * 面板入场：形状从触发角向外长开，内容本身不缩放。
 *
 * 只在「可见范围」上做插值，所以底部与左右锚点都能用同一套计算，
 * 偏移量由调用方给出容器尺寸后直接取差值即可。
 */
internal object PanelRevealMotion {
    /** 把尺寸从种子值插值到容器的完整值；进度越界时按两端截断。 */
    fun extent(containerExtent: Float, seedExtent: Float, progress: Float): Float {
        val room = containerExtent.coerceAtLeast(0f)
        val start = seedExtent.coerceIn(0f, room)
        return start + (room - start) * clamp(progress)
    }

    /** 左锚点贴左；右锚点则把展开后的宽度顶到容器右侧。 */
    fun horizontalOffset(containerWidth: Float, revealWidth: Float, anchorOnLeft: Boolean): Float =
        if (anchorOnLeft) 0f else gap(containerWidth, revealWidth)

    /** 面板始终贴底，上方空出来的高度就是纵向偏移。 */
    fun verticalOffset(containerHeight: Float, revealHeight: Float): Float =
        gap(containerHeight, revealHeight)

    private fun clamp(progress: Float): Float = progress.coerceIn(0f, 1f)

    private fun gap(total: Float, covered: Float): Float = (total - covered).coerceAtLeast(0f)
}

/**
 * 面板动画参数。
 *
 * 入场跟随系统启动动画：归一化时长 0.7 s（受系统"动画时长缩放"影响，由调用方的
 * elapsed/durationScale 体现），曲线用系统的 fast_out_slow_in（cubic-bezier(0.4, 0, 0.2, 1)）。
 *
 * 入场只有一组数值 a：底板与内容一起淡入（alpha 从 0 跟随 a），同时从 90% 轻微撑开到 100%。
 * 底板和内容共用透明度进度，避免背景先于内容出现；缩放范围限制为 90%–100%，避免窄条形入场。
 * 退场仍保留临界阻尼弹簧（与 ColorOS 原生面板退场一致）。
 */
internal object AllAppsPanelMotion {
    data class Frame(
        val alpha: Float,
        val scale: Float,
    )

    /** 入场归一化时长（秒）：进度 = 已过秒数 / 它。 */
    private const val ENTER_DURATION_SECONDS = 0.7f

    /** 入场结束阈值（毫秒）：必须与上面同口径，否则会在 450ms 处提前判定结束。 */
    const val ENTER_DURATION_MS = 700L

    /** 退场透明度周期（秒）。 */
    private const val EXIT_ALPHA_PERIOD = 0.3f

    /** 退场缩放周期（秒）与终点缩放比。 */
    private const val EXIT_SCALE_PERIOD = 0.4f
    private const val EXIT_SCALE_FLOOR = 0.3f
    private const val EXIT_SCALE_SPAN = 0.7f

    /** 入场缩放的起点与幅度：0.9 → 1.0。 */
    private const val ENTER_SCALE_FLOOR = 0.9f
    private const val ENTER_SCALE_SPAN = 0.1f

    /** 贝塞尔反解的迭代次数；8 次已足够让 1/256 的量化误差落入同一档。 */
    private const val BISECTION_PASSES = 8

    fun exit(seconds: Float): Frame {
        val fade = damped(seconds, EXIT_ALPHA_PERIOD)
        val shrink = EXIT_SCALE_FLOOR + EXIT_SCALE_SPAN * damped(seconds, EXIT_SCALE_PERIOD)
        return Frame(fade, shrink)
    }

    fun enter(seconds: Float): Frame {
        val progress = (seconds / ENTER_DURATION_SECONDS).coerceIn(0f, 1f)
        val weight = enterEase(progress)
        // 小幅缩放与透明度同步，避免背景在内容出现前形成窄条。
        return Frame(weight, ENTER_SCALE_FLOOR + ENTER_SCALE_SPAN * weight)
    }

    // cubic-bezier(0.4, 0, 0.2, 1) 自己算，不引 android.view.animation：
    // 那个类在单测环境里是桩，会直接抛异常，等于把这条曲线挡在测试之外。
    private fun enterEase(progress: Float): Float {
        var lower = 0f
        var upper = 1f
        var probe = progress
        repeat(BISECTION_PASSES) {
            if (axis(0.4f, 0.2f, probe) < progress) lower = probe else upper = probe
            probe = (lower + upper) / 2f
        }
        // 取上界而不是中点：中点会在曲线顶部留下 1/256 的抖动（alpha 会出现 4e-5 的倒退），
        // 上界随 progress 单调不减，完成判定不会再被判成"往回走"。
        return axis(0f, 1f, upper)
    }

    private fun axis(first: Float, second: Float, at: Float): Float {
        val rest = 1f - at
        return 3f * rest * rest * at * first +
            3f * rest * at * at * second +
            at * at * at
    }

    private fun damped(elapsed: Float, period: Float): Float {
        val time = elapsed.coerceAtLeast(0f)
        val wave = 2.0 * PI * time / period
        val envelope = (1.0 + wave) * exp(-wave)
        return envelope.toFloat().coerceIn(0f, 1f)
    }

    // 这里的阈值对齐原生实现里 alpha 的最小可见变化与对应位移。
    const val EXIT_ALPHA_THRESHOLD = 0.00390625f * 0.75f
    const val MAX_DURATION_MS = 1_000L
}

/**
 * 跟随系统动效设置。
 *
 * 系统设置里的「动画时长缩放」对所有系统动画生效，模块的菜单也应该一致：
 * - scale = 0（关闭动画）：直接跳到终态，不做任何过渡；
 * - scale > 1：按同一比例拉长，与系统窗口动画同步，不会出现"模块动画先走完、系统还在动"。
 *
 * 曲线取 Material 3 的 emphasized 系列，这也是 ColorOS 窗口动画的基准：
 * 进场用 decelerate（先快后慢，快速铺开再稳稳停住），退场用 accelerate（先蓄势再快速收回）。
 */
internal object SystemMotion {
    /** Material 3 强调型减速曲线。 */
    const val EMPHASIZED_DECELERATE_X1 = 0.05f
    const val EMPHASIZED_DECELERATE_Y1 = 0.7f
    const val EMPHASIZED_DECELERATE_X2 = 0.1f
    const val EMPHASIZED_DECELERATE_Y2 = 1f

    /** 当前系统动画时长缩放；读不到时按 1 处理。 */
    fun durationScale(): Float =
        try {
            ValueAnimator.getDurationScale()
        } catch (_: Throwable) {
            1f
        }

    /** 按系统缩放换算后的时长（毫秒）；调用方应先用 [animationsRunning] 判断是否该直接跳到终态。 */
    fun scaledMillis(baseMillis: Long, scale: Float): Int =
        (baseMillis * scale).toInt().coerceAtLeast(1)

    /** 系统是否允许播放动画：开关为关、或缩放被设为 0 时都返回 false。 */
    fun animationsRunning(scale: Float): Boolean =
        scale > 0f && runCatching { ValueAnimator.areAnimatorsEnabled() }.getOrDefault(true)
}
