package io.github.hoerire.free.logic

/**
 * 通知图标单色化的尺寸与缩放计算（纯逻辑，不依赖 android.*，可在 JVM 单测验证）。
 *
 * 包含三类计算：像素 / 掩码的包围盒与墨迹占比、图形铺进固定画布的缩放与居中、
 * 各表面（状态栏通知图标 / 滚动通知 / 息屏显示）的画布与目标高度。
 * 位图的读取与绘制由 hook 层完成，这里只接收像素数组与数值参数。
 */
internal object MonoIconGeometry {
    /**
     * 高度上限的兜底值：状态栏通知图标直接量系统图标绘制尺寸来对齐，
     * 没有给出目标高度（滚动通知 / 息屏显示）时按画布的这个比例自适应。
     */
    const val HEIGHT_FILL = 0.78f

    /** 可见像素的 alpha 下限：alpha 大于它的像素才计入可见墨迹。 */
    const val VISIBLE_ALPHA = 8

    /** 可见像素占整张位图达到这个百分比才算有可见墨迹。 */
    const val MIN_VISIBLE_PERCENT = 1

    /** 统计墨迹包围盒时的 alpha 下限：alpha 大于它的像素才算墨迹。 */
    const val INK_ALPHA = 24

    /** 墨迹包围盒长边不足位图宽度的这个百分比时，判定为没有抠出主体。 */
    const val MIN_INK_PERCENT = 35

    /** 状态栏通知图标画布边长的合法范围（像素）。 */
    const val MIN_VIEW_CANVAS_PX = 24
    const val MAX_VIEW_CANVAS_PX = 320

    /** 状态栏图标缩放系数的有效范围；超出范围按边界值参与画布换算。 */
    const val MIN_VIEW_ICON_SCALE = 0.05f
    const val MAX_VIEW_ICON_SCALE = 4f

    /** 图标缩放字段低于这个值或不是有限数时视为无效，按 1 处理。 */
    const val MIN_VALID_ICON_SCALE = 0.01f

    /** 量不到系统的状态栏图标绘制尺寸时的兜底值（像素）。 */
    const val DEFAULT_DRAWING_SIZE_PX = 48

    /** 图形目标高度的下限（像素）。 */
    const val MIN_TARGET_HEIGHT_PX = 8

    /** 息屏显示图标尺寸：字段无效时按这个 dp 值换算，合法范围一并限定。 */
    const val AOD_ICON_SIZE_DP = 16
    const val MIN_AOD_ICON_PX = 8
    const val MAX_AOD_ICON_PX = 512

    /** 像素包围盒（两端均包含）；[width] / [height] 为包围盒尺寸。 */
    class Bounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width: Int get() = right - left + 1
        val height: Int get() = bottom - top + 1
    }

    /** ARGB 像素中 alpha 大于 [alpha] 的像素包围盒；没有命中像素返回 null。 */
    fun argbBounds(pixels: IntArray, width: Int, height: Int, alpha: Int): Bounds? {
        if (width <= 0 || height <= 0) return null
        var left = width
        var top = height
        var right = -1
        var bottom = -1
        for (y in 0 until height) {
            for (x in 0 until width) {
                if ((pixels[y * width + x] ushr 24) > alpha) {
                    if (x < left) left = x
                    if (x > right) right = x
                    if (y < top) top = y
                    if (y > bottom) bottom = y
                }
            }
        }
        if (right < left || bottom < top) return null
        return Bounds(left, top, right, bottom)
    }

    /** alpha 掩码中值大于 [alpha] 的像素包围盒；没有命中像素返回 null。 */
    fun maskBounds(mask: IntArray, width: Int, height: Int, alpha: Int = 0): Bounds? {
        if (width <= 0 || height <= 0) return null
        var left = width
        var top = height
        var right = -1
        var bottom = -1
        for (y in 0 until height) {
            for (x in 0 until width) {
                if (mask[y * width + x] > alpha) {
                    if (x < left) left = x
                    if (x > right) right = x
                    if (y < top) top = y
                    if (y > bottom) bottom = y
                }
            }
        }
        if (right < left || bottom < top) return null
        return Bounds(left, top, right, bottom)
    }

    /** 墨迹包围盒的长边（alpha 大于 [INK_ALPHA] 才算）；没有墨迹返回 0。 */
    fun inkMaxDimension(pixels: IntArray, width: Int, height: Int): Int {
        val bounds = argbBounds(pixels, width, height, INK_ALPHA) ?: return 0
        return maxOf(bounds.width, bounds.height)
    }

    /** 墨迹包围盒长边占位图宽度的百分比。 */
    fun inkPercent(inkMaxDimension: Int, bitmapWidth: Int): Int = inkMaxDimension * 100 / bitmapWidth

    /** 可见像素（alpha 大于 [VISIBLE_ALPHA]）占整张位图的百分比；空数组为 0。 */
    fun visiblePercent(pixels: IntArray): Int {
        if (pixels.isEmpty()) return 0
        var visible = 0
        for (pixel in pixels) if ((pixel ushr 24) > VISIBLE_ALPHA) visible++
        return visible * 100 / pixels.size
    }

    /** 可见像素占比达到 [MIN_VISIBLE_PERCENT]，位图上才看得到图形。 */
    fun hasVisiblePixels(pixels: IntArray): Boolean = visiblePercent(pixels) >= MIN_VISIBLE_PERCENT

    /** 是否存在可见像素（alpha 大于 [VISIBLE_ALPHA]）。 */
    fun hasAnyVisiblePixel(pixels: IntArray): Boolean = pixels.any { (it ushr 24) > VISIBLE_ALPHA }

    /** 图形铺进固定画布的缩放与居中结果（单位：画布像素，保留浮点避免取整偏移）。 */
    class FitPlan(
        /** 图形在画布上的绘制宽度。 */
        val drawWidth: Float,
        /** 图形在画布上的绘制高度。 */
        val drawHeight: Float,
        /** 图形左上角在画布上的横坐标。 */
        val offsetX: Float,
        /** 图形左上角在画布上的纵坐标。 */
        val offsetY: Float,
    )

    /**
     * 等比铺满固定画布的缩放方案：所有图标落屏大小一致。
     *
     * 统一按高度对齐；宽度放到画布 100%，宽图形也能尽量顶到同一高度。
     * [targetHeight] 不大于 0 时按画布的 [HEIGHT_FILL] 自适应。
     */
    fun planFit(boxWidth: Int, boxHeight: Int, canvas: Int, targetHeight: Int): FitPlan {
        val target = if (targetHeight > 0) targetHeight.toFloat() else canvas * HEIGHT_FILL
        val scale = minOf(target / boxHeight, canvas.toFloat() / boxWidth)
        val drawWidth = (boxWidth * scale).coerceIn(1f, canvas.toFloat())
        val drawHeight = (boxHeight * scale).coerceIn(1f, canvas.toFloat())
        return FitPlan(
            drawWidth = drawWidth,
            drawHeight = drawHeight,
            offsetX = (canvas - drawWidth) / 2f,
            offsetY = (canvas - drawHeight) / 2f,
        )
    }

    /** 下采样方案：[width] / [height] 为输出位图尺寸；[boxFilter] 为 true 表示按整数倍做方框下采样。 */
    class DownsamplePlan(val width: Int, val height: Int, val boxFilter: Boolean)

    /**
     * 超采样结果回到目标画布的方案。
     *
     * 只有尺寸恰好等于「目标画布 × 倍数」时才做方框下采样；已经是目标尺寸或尺寸不匹配时
     * 保持原尺寸，尺寸不匹配的情况下强行缩放会改变图形的落屏大小。
     */
    fun planDownsample(width: Int, height: Int, targetCanvas: Int, factor: Int): DownsamplePlan {
        if (factor >= 2 && width == targetCanvas * factor && height == targetCanvas * factor) {
            return DownsamplePlan(targetCanvas, targetCanvas, boxFilter = true)
        }
        return DownsamplePlan(width, height, boxFilter = false)
    }

    /** 状态栏通知图标的画布边长：绘制尺寸除以图标缩放系数，并限定在合法范围内。 */
    fun viewCanvasPx(drawingSizePx: Int, iconScale: Float): Int =
        (drawingSizePx / iconScale.coerceIn(MIN_VIEW_ICON_SCALE, MAX_VIEW_ICON_SCALE))
            .toInt()
            .coerceIn(MIN_VIEW_CANVAS_PX, MAX_VIEW_CANVAS_PX)

    /** 状态栏通知图标里图形的目标高度：对齐系统的图标绘制尺寸，且不超出画布。 */
    fun viewTargetHeightPx(drawingSizePx: Int, canvas: Int): Int =
        drawingSizePx.coerceIn(MIN_TARGET_HEIGHT_PX, canvas)

    /** 图标缩放字段的有效值；无效（不大于 [MIN_VALID_ICON_SCALE] 或不是有限数）时按 1 处理。 */
    fun validIconScale(value: Float?): Float =
        value?.takeIf { it > MIN_VALID_ICON_SCALE && it.isFinite() } ?: 1f

    /** 息屏显示的图标尺寸（像素）：字段值在合法范围内优先，否则按 [AOD_ICON_SIZE_DP] 与屏幕密度换算。 */
    fun aodIconSizePx(density: Float, fieldSize: Int?): Int {
        val fallbackSize = (AOD_ICON_SIZE_DP.toFloat() * density).toInt().coerceIn(MIN_AOD_ICON_PX, MAX_AOD_ICON_PX)
        return fieldSize?.takeIf { it in MIN_AOD_ICON_PX..MAX_AOD_ICON_PX } ?: fallbackSize
    }
}
