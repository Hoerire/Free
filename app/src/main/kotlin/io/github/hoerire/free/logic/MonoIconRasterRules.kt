// 单色图标：几何、字形遮罩、遮罩形状与超采样。

package io.github.hoerire.free.logic

import io.github.hoerire.free.logic.MonoIconPixelMath.TRANSPARENT_ALPHA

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

/**
 * 带底板应用图标的区域生长去底（纯像素逻辑，不依赖 android.*，可在 JVM 单测验证）。
 *
 * 透明底图案直接使用原始 alpha；带底板的图标从包围盒四边向内做区域生长，把底板、渐变、
 * 柔光阴影一并覆盖，再把与底板调色板同色的「孔」打透明、清掉贴边碎点。
 * 本对象只产出 alpha 掩码，上色与缩放由 hook 层完成。
 */
internal object MonoIconGlyphMask {
    /** 区域生长步进容差：覆盖渐变底板与柔光阴影。 */
    const val GROW_TOLERANCE = 20

    /** 区域生长可继续的最低 alpha。 */
    const val GROW_MIN_ALPHA = 100

    /** 小于包围盒这个比例的连通块当碎点扔掉。 */
    const val SPECK_FRACTION = 0.004f

    /** 与底板调色板色差小于它 → 当成「孔」打透明。 */
    const val HOLE_DISTANCE = 40

    /** 底板调色板的量化桶数：RGB 各取高 3 位（8 × 8 × 8）。 */
    private const val PALETTE_BINS = 512

    /** 底板调色板累计覆盖到这个百分比即停止取色。 */
    private const val PALETTE_COVERAGE_PERCENT = 95

    /** 区域生长后剩余墨迹占画布低于这个百分比视为抠图失败。 */
    private const val MIN_INK_PERCENT = 2

    /** 碎点判定的最小连通块像素数下限。 */
    private const val SPECK_MIN_SIZE_PX = 4

    /**
     * 取出图案的 alpha 掩码。
     *
     * 透明底 → 直接使用 alpha；带底板 → 从包围盒四边向内区域生长覆盖底板，
     * 再把与底板同色的「孔」打透明，最后清碎点。抠不出足够墨迹时返回 null。
     */
    fun glyphMask(
        pixels: IntArray,
        width: Int,
        height: Int,
        fillHoles: Boolean = false,
    ): IntArray? {
        if (width <= 0 || height <= 0) return null
        val total = width * height
        // 透明底单色图案（线稿 / 通知 smallIcon）：覆盖率低于阈值直接保留 alpha。
        MonoIconLogic.transparentGlyphMask(pixels, width, height, fillHoles)?.let { return it }
        var left = width
        var top = height
        var right = -1
        var bottom = -1
        for (y in 0 until height) {
            for (x in 0 until width) {
                if ((pixels[y * width + x] ushr 24) >= MonoIconLogic.TRANSPARENT_ALPHA) {
                    if (x < left) left = x
                    if (x > right) right = x
                    if (y < top) top = y
                    if (y > bottom) bottom = y
                }
            }
        }
        if (right < left || bottom < top) return null
        val background = BooleanArray(total)
        val queue = IntArray(total)
        var head = 0
        var tail = 0
        fun seed(x: Int, y: Int) {
            if (x < left || x > right || y < top || y > bottom) return
            val index = y * width + x
            if (background[index]) return
            if ((pixels[index] ushr 24) < GROW_MIN_ALPHA) return
            background[index] = true
            queue[tail++] = index
        }
        for (x in left..right) {
            seed(x, top)
            seed(x, bottom)
        }
        for (y in top..bottom) {
            seed(left, y)
            seed(right, y)
        }
        if (tail == 0) return null
        while (head < tail) {
            val index = queue[head++]
            val x = index % width
            val y = index / width
            val current = pixels[index]
            for (direction in 0 until 4) {
                val nx = x + if (direction == 0) -1 else if (direction == 1) 1 else 0
                val ny = y + if (direction == 2) -1 else if (direction == 3) 1 else 0
                if (nx < left || nx > right || ny < top || ny > bottom) continue
                val next = ny * width + nx
                if (background[next]) continue
                val neighbour = pixels[next]
                if ((neighbour ushr 24) < GROW_MIN_ALPHA) continue
                if (colorDistance(current, neighbour) > GROW_TOLERANCE) continue
                background[next] = true
                queue[tail++] = next
            }
        }
        val palette = backgroundPalette(pixels, background)
        val mask = IntArray(total)
        for (index in 0 until total) {
            if (background[index]) continue
            val pixel = pixels[index]
            if ((pixel ushr 24) <= MonoIconLogic.TRANSPARENT_ALPHA) continue
            var distance = Int.MAX_VALUE
            for (color in palette) {
                val d = colorDistance(pixel, color)
                if (d < distance) distance = d
            }
            if (distance <= HOLE_DISTANCE) continue
            mask[index] = pixel ushr 24
        }
        val ink = dropSpecks(mask, width, height, right - left + 1, bottom - top + 1)
        if (ink * 100 / total < MIN_INK_PERCENT) return null
        // 暗色页面：被外轮廓包住的细节孔（肚子/眼睛/白脸）要填实，外部透明背景保持透明。
        if (fillHoles) MonoIconLogic.fillEnclosedTransparent(mask, width, height)
        return mask
    }

    /**
     * 清掉贴边碎点，返回保留下来的墨迹像素数。
     *
     * 碎点阈值按包围盒面积算，不能写死像素数：2K/高 DPI 机型的画布更大，
     * 固定 24px 会把本该保留的小笔画也当碎点删掉。
     *
     * @param boxWidth 包围盒宽度。
     * @param boxHeight 包围盒高度。
     */
    private fun dropSpecks(
        mask: IntArray,
        width: Int,
        height: Int,
        boxWidth: Int,
        boxHeight: Int,
    ): Int {
        val total = width * height
        val minSize = maxOf(SPECK_MIN_SIZE_PX, (boxWidth * boxHeight * SPECK_FRACTION).toInt())
        val seen = BooleanArray(total)
        val stack = IntArray(total)
        val cells = IntArray(total)
        var ink = 0
        for (index in 0 until total) {
            if (seen[index] || mask[index] <= MonoIconLogic.TRANSPARENT_ALPHA) continue
            var count = 0
            var sp = 0
            stack[sp++] = index
            seen[index] = true
            while (sp > 0) {
                val current = stack[--sp]
                cells[count++] = current
                val x = current % width
                val y = current / width
                for (direction in 0 until 4) {
                    val nx = x + if (direction == 0) -1 else if (direction == 1) 1 else 0
                    val ny = y + if (direction == 2) -1 else if (direction == 3) 1 else 0
                    if (nx < 0 || nx >= width || ny < 0 || ny >= height) continue
                    val next = ny * width + nx
                    if (seen[next] || mask[next] <= MonoIconLogic.TRANSPARENT_ALPHA) continue
                    seen[next] = true
                    stack[sp++] = next
                }
            }
            if (count < minSize) {
                for (i in 0 until count) mask[cells[i]] = 0
            } else {
                ink += count
            }
        }
        return ink
    }

    /** 生长出来的背景区域的调色板（覆盖 95% 像素），用来判断哪些是「孔」。 */
    fun backgroundPalette(pixels: IntArray, background: BooleanArray): List<Int> {
        val counts = IntArray(PALETTE_BINS)
        val sumR = LongArray(PALETTE_BINS)
        val sumG = LongArray(PALETTE_BINS)
        val sumB = LongArray(PALETTE_BINS)
        var total = 0
        for (index in pixels.indices) {
            if (!background[index]) continue
            val pixel = pixels[index]
            val r = (pixel shr 16) and 0xFF
            val g = (pixel shr 8) and 0xFF
            val b = pixel and 0xFF
            val key = ((r shr 5) shl 6) or ((g shr 5) shl 3) or (b shr 5)
            counts[key]++
            sumR[key] += r.toLong()
            sumG[key] += g.toLong()
            sumB[key] += b.toLong()
            total++
        }
        if (total == 0) return emptyList()
        val colors = ArrayList<Int>()
        var accumulated = 0
        for (key in (0 until PALETTE_BINS).sortedByDescending { counts[it] }) {
            val count = counts[key]
            if (count == 0) break
            colors.add(
                (0xFF shl 24) or
                    ((sumR[key] / count).toInt() shl 16) or
                    ((sumG[key] / count).toInt() shl 8) or
                    (sumB[key] / count).toInt(),
            )
            accumulated += count
            if (accumulated * 100 / total >= PALETTE_COVERAGE_PERCENT) break
        }
        return colors
    }

    /** 两个 RGB 颜色的色差：三个通道差值的最大值。 */
    fun colorDistance(a: Int, b: Int): Int =
        maxOf(
            kotlin.math.abs(((a shr 16) and 0xFF) - ((b shr 16) and 0xFF)),
            kotlin.math.abs(((a shr 8) and 0xFF) - ((b shr 8) and 0xFF)),
            kotlin.math.abs((a and 0xFF) - (b and 0xFF)),
        )

    /** 不透明覆盖率（alpha ≥ 250 的像素占比，百分比）；空数组为 0。 */
    fun coveragePercent(pixels: IntArray): Int {
        if (pixels.isEmpty()) return 0
        var opaque = 0
        for (pixel in pixels) if ((pixel ushr 24) >= 250) opaque++
        return opaque * 100 / pixels.size
    }
}

/**
 * 通知图标 alpha 掩码的整形与形状判定（纯逻辑，不依赖 android.*，可在 JVM 单测验证）。
 *
 * 包含三类计算：
 * 1. 整形：透明底图案直接沿用原始 alpha（[transparentGlyphMask]），填实被轮廓包住的内部透明孔
 *    （[fillEnclosedTransparent]）；
 * 2. 形状判定：墨迹包围盒填充率（[bboxFillPercent]）、是否实心（[isSolidGlyph]）、是否为整块底板
 *    （[isBackdropPlateMask]、[isBackdropPlatePixels]）；
 * 3. 负片提取：整块底板上以透明挖空呈现的图案（[extractNegativePlateGlyph]）。
 * 是否启用填孔由包名策略 [MonoIconPackageRules.shouldFillEnclosedHoles] 决定，本对象只执行。
 */
internal object MonoIconMaskShape {
    /** 透明底单色图案（通知 smallIcon / 线稿 / 剪影）的覆盖率上限（百分比）：低于它直接用 alpha。 */
    const val GLYPH_COVERAGE_PERCENT = 70

    /**
     * 透明底单色图案（通知 smallIcon / 线稿 / 剪影）的 alpha 掩码。
     *
     * 不透明覆盖率（alpha ≥ 250 的像素占比）低于 [GLYPH_COVERAGE_PERCENT] 时说明图标本身
     * 是透明底图案（LSPosed BITMAP、系统 stat_* 资源图标等），直接保留原始 alpha；
     * 否则返回 null，交给调用方的带底板 / 区域生长链路。纯逻辑，可直接在 JVM 单测验证。
     */
    fun transparentGlyphMask(
        pixels: IntArray,
        width: Int,
        height: Int,
        fillHoles: Boolean = false,
    ): IntArray? {
        if (width <= 0 || height <= 0) return null
        val total = width * height
        if (pixels.size < total) return null
        var opaque = 0
        for (index in 0 until total) {
            if ((pixels[index] ushr 24) >= 250) opaque++
        }
        if (opaque * 100 / total >= GLYPH_COVERAGE_PERCENT) return null
        val mask = IntArray(total) { index -> pixels[index] ushr 24 }
        if (fillHoles) fillEnclosedTransparent(mask, width, height)
        return mask
    }

    /** 内部孔填实后的 alpha。 */
    const val HOLE_FILL_ALPHA = 255

    /**
     * 只填充「不与图像边界连通」的内部透明连通域（4 邻接）。
     *
     * 外部透明背景一定与画布边缘连通，保持透明（不会把方形底板整块填实）；被轮廓包住的
     * 白底/白眼/肚子等细节孔在启用填孔时会被填成不透明（例如 QQ 的实心剪影策略）。
     * 该函数本身不判断是否启用；是否调用由包名策略 [MonoIconPackageRules.shouldFillEnclosedHoles] 决定。
     * 直接修改并返回 [mask]。
     */
    fun fillEnclosedTransparent(
        mask: IntArray,
        width: Int,
        height: Int,
        transparentThreshold: Int = TRANSPARENT_ALPHA,
        fillAlpha: Int = HOLE_FILL_ALPHA,
    ): IntArray {
        if (width <= 0 || height <= 0) return mask
        val total = width * height
        if (mask.size < total) return mask
        val exterior = BooleanArray(total)
        val queue = IntArray(total)
        var head = 0
        var tail = 0
        fun seed(index: Int) {
            if (exterior[index] || mask[index] > transparentThreshold) return
            exterior[index] = true
            queue[tail++] = index
        }
        for (x in 0 until width) {
            seed(x)
            if (height > 1) seed((height - 1) * width + x)
        }
        for (y in 0 until height) {
            seed(y * width)
            if (width > 1) seed(y * width + width - 1)
        }
        while (head < tail) {
            val index = queue[head++]
            val x = index % width
            val y = index / width
            if (x > 0) seed(index - 1)
            if (x + 1 < width) seed(index + 1)
            if (y > 0) seed(index - width)
            if (y + 1 < height) seed(index + width)
        }
        for (index in 0 until total) {
            if (!exterior[index] && mask[index] <= transparentThreshold) {
                mask[index] = fillAlpha
            }
        }
        return mask
    }

    /**
     * 实心形状的包围盒填充率阈值（百分比）。
     *
     * 完整应用图标（自适应图标的底板）无论圆角方形（约 95%）还是圆形（约 78.5%）
     * 都会超过它；但仅凭填充率无法区分底板与正常实心图案——实心盾牌（约 76%~80%）、
     * 圆形徽标等也可能达到这个比例。因此生产链路拦截底板时必须配合
     * [isBackdropPlateMask] 的画布跨度条件；单独的 [isSolidGlyph] 只描述“实心形状”。
     */
    const val SOLID_GLYPH_PERCENT = 76

    /**
     * 整块底板必须同时铺满画布的比例（双轴，百分比）。
     *
     * 完整应用图标底板（含圆角方形/圆形裁切）的包围盒横纵接近画布 100%；部分图标在
     * 底板外还有约 10% 的透明/纯白留白（如圆形头像底板、带白边的圆角方形底板），
     * 包围盒仍在画布约 80% 以上。而图标内部的正常前景图案（盾牌、圆徽标、双气泡等）
     * 即使自身实心，也位于画布中部，包围盒双轴通常都在 75% 以下。
     * 与 [SOLID_GLYPH_PERCENT] 组合即可区分「未去掉的整块底板」和「实心前景图案」。
     */
    const val BACKDROP_PLATE_MIN_SPAN_PERCENT = 80

    /**
     * 墨迹包围盒内的可见像素填充率（0..100）。
     *
     * 不能用整张画布的覆盖率判断实心块：fit() 会把图形缩到画布约 75%（或 78%）高度，
     * 连整块应用图标底板在画布上也只有约 55–61% 的可见像素，80% 的阈值永远触发不了。
     * 因此相对**墨迹自身包围盒**计算，整块底板仍接近 100%（圆形约 78.5%）。
     */
    fun bboxFillPercent(
        pixels: IntArray,
        width: Int,
        height: Int,
        alphaThreshold: Int = TRANSPARENT_ALPHA,
    ): Int {
        if (width <= 0 || height <= 0) return 0
        val total = width * height
        if (pixels.size < total) return 0
        var left = width
        var top = height
        var right = -1
        var bottom = -1
        var visible = 0
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                if ((pixels[row + x] ushr 24) > alphaThreshold) {
                    if (x < left) left = x
                    if (x > right) right = x
                    if (y < top) top = y
                    if (y > bottom) bottom = y
                    visible++
                }
            }
        }
        if (right < left || bottom < top) return 0
        val boxW = right - left + 1
        val boxH = bottom - top + 1
        return visible * 100 / (boxW * boxH).coerceAtLeast(1)
    }

    /** 像素数组是否是实心形状（仅按包围盒填充率判断；拦截整块底板用 [isBackdropPlateMask]）。 */
    fun isSolidGlyph(
        pixels: IntArray,
        width: Int,
        height: Int,
        thresholdPercent: Int = SOLID_GLYPH_PERCENT,
        alphaThreshold: Int = TRANSPARENT_ALPHA,
    ): Boolean =
        bboxFillPercent(pixels, width, height, alphaThreshold) >= thresholdPercent

    /**
     * 候选 alpha 掩码是否是「未去掉/残留的整块应用图标底板」。
     *
     * 不能只看 fit() 之后的包围盒填充率（≥ [SOLID_GLYPH_PERCENT]）：会把实心盾牌、
     * 圆形徽标这类正常前景图案也当成实心块拦掉，导致后续候选（区域生长/去底）失败并
     * 落入低 alpha 的 stencil/灰度兜底，状态栏图标发灰。判定需要两个维度：
     * 只有同时满足「实心（包围盒填充率 ≥ 阈值）」且「包围盒横纵都铺满画布 ≥ 跨度阈值」
     * 才算整块底板——底板会铺满整个图标画布，而盾牌/徽标等前景图案在画布内留有边距。
     *
     * 必须在 fit() 之前、以源图标画布尺寸调用（fit() 会把任意图案统一缩放到相同高度，
     * 放大后所有图案的包围盒跨度都会趋同，无法再区分）。
     *
     * @param alphaMask 每个像素的 alpha（0..255）；非 0..255 值按原样比较阈值。
     */
    fun isBackdropPlateMask(
        alphaMask: IntArray,
        width: Int,
        height: Int,
        thresholdPercent: Int = SOLID_GLYPH_PERCENT,
        minSpanPercent: Int = BACKDROP_PLATE_MIN_SPAN_PERCENT,
        alphaThreshold: Int = TRANSPARENT_ALPHA,
    ): Boolean {
        if (width <= 0 || height <= 0) return false
        val total = width * height
        if (alphaMask.size < total) return false
        var left = width
        var top = height
        var right = -1
        var bottom = -1
        var visible = 0
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                if (alphaMask[row + x] > alphaThreshold) {
                    if (x < left) left = x
                    if (x > right) right = x
                    if (y < top) top = y
                    if (y > bottom) bottom = y
                    visible++
                }
            }
        }
        if (right < left || bottom < top) return false
        val boxW = right - left + 1
        val boxH = bottom - top + 1
        if (boxW * 100 / width < minSpanPercent) return false
        if (boxH * 100 / height < minSpanPercent) return false
        return visible * 100 / (boxW * boxH).coerceAtLeast(1) >= thresholdPercent
    }

    /** ARGB 像素版本：取高 8 位 alpha 后委托 [isBackdropPlateMask]。 */
    fun isBackdropPlatePixels(
        pixels: IntArray,
        width: Int,
        height: Int,
        thresholdPercent: Int = SOLID_GLYPH_PERCENT,
        minSpanPercent: Int = BACKDROP_PLATE_MIN_SPAN_PERCENT,
        alphaThreshold: Int = TRANSPARENT_ALPHA,
    ): Boolean {
        if (width <= 0 || height <= 0) return false
        val total = width * height
        if (pixels.size < total) return false
        val mask = IntArray(total) { index -> (pixels[index] ushr 24) and 0xFF }
        return isBackdropPlateMask(
            mask,
            width,
            height,
            thresholdPercent,
            minSpanPercent,
            alphaThreshold,
        )
    }

    /**
     * 「整块不透明底板 + 内部透明挖空图案」的负片图标判定参数：
     * - 底板包围盒必须几乎铺满画布（≥90%，区别于带边距的普通透明底图案）；
     * - 填充内部透明孔后必须够得上实心底板率；
     * - 内部透明挖空面积至少占包围盒 2%，避免把针孔噪点当图案。
     */
    const val NEGATIVE_PLATE_MIN_SPAN_PERCENT = 90
    const val NEGATIVE_PLATE_MIN_HOLE_PERCENT = 2
    private const val NEGATIVE_PLATE_EXTERIOR_ALPHA = 250

    /**
     * 主题/图标包常见的「负片」图标：整块不透明圆角方形/圆形底板上，把应用图案做成
     * 透明挖空（例如白圆底上挖空音符/企鹅）。直接取 alpha 会把整块底板当成前景，
     * 这里识别这种结构并返回**挖空图案**的 alpha 掩码（反转底板内 alpha）。
     *
     * 判定保守：底板包围盒几乎铺满画布（≥ [NEGATIVE_PLATE_MIN_SPAN_PERCENT]）、
     * 填孔后达到实心底板率 [SOLID_GLYPH_PERCENT]、且内部透明挖空面积足够；
     * 普通透明底剪影/带边距图案/实心块/无孔底板返回 null。
     *
     * 输入 [alphaMask] 为 0..255 的 alpha 数组（ARGB 像素需先 ushr 24）。
     */
    fun extractNegativePlateGlyph(
        alphaMask: IntArray,
        width: Int,
        height: Int,
    ): IntArray? {
        if (width <= 0 || height <= 0) return null
        val total = width * height
        if (alphaMask.size < total) return null
        var left = width
        var top = height
        var right = -1
        var bottom = -1
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                if (alphaMask[row + x] > TRANSPARENT_ALPHA) {
                    if (x < left) left = x
                    if (x > right) right = x
                    if (y < top) top = y
                    if (y > bottom) bottom = y
                }
            }
        }
        if (right < left || bottom < top) return null
        val boxW = right - left + 1
        val boxH = bottom - top + 1
        if (boxW * 100 / width < NEGATIVE_PLATE_MIN_SPAN_PERCENT) return null
        if (boxH * 100 / height < NEGATIVE_PLATE_MIN_SPAN_PERCENT) return null

        // 从画布边界向内泛洪「非底板」：alpha < 250 视为可穿透（透明背景、外缘抗锯齿、
        // 以及透明挖空图案）；底板主体（alpha≈255）是墙。外缘抗锯齿会与外部透明连通，
        // 因此不会被反转成一圈描边；被底板包住的透明挖空区域则成为内部区域。
        val exterior = BooleanArray(total)
        val queue = IntArray(total)
        var head = 0
        var tail = 0
        fun seed(index: Int) {
            if (exterior[index]) return
            if (alphaMask[index] >= NEGATIVE_PLATE_EXTERIOR_ALPHA) return
            exterior[index] = true
            queue[tail++] = index
        }
        for (x in 0 until width) {
            seed(x)
            if (height > 1) seed((height - 1) * width + x)
        }
        for (y in 0 until height) {
            seed(y * width)
            if (width > 1) seed(y * width + width - 1)
        }
        while (head < tail) {
            val index = queue[head++]
            val x = index % width
            val y = index / width
            if (x > 0) seed(index - 1)
            if (x + 1 < width) seed(index + 1)
            if (y > 0) seed(index - width)
            if (y + 1 < height) seed(index + width)
        }

        val boxArea = boxW * boxH
        var interior = 0
        var holes = 0
        for (index in 0 until total) {
            if (exterior[index]) continue
            interior++
            if (alphaMask[index] <= TRANSPARENT_ALPHA) holes++
        }
        if (holes == 0) return null
        if (holes * 100 / boxArea < NEGATIVE_PLATE_MIN_HOLE_PERCENT) return null
        if (interior * 100 / boxArea < SOLID_GLYPH_PERCENT) return null

        val out = IntArray(total)
        var ink = 0
        for (index in 0 until total) {
            if (exterior[index]) continue
            val alpha = alphaMask[index].coerceIn(0, 255)
            val inverted = 255 - alpha
            if (inverted > TRANSPARENT_ALPHA) {
                out[index] = inverted
                ink++
            }
        }
        if (ink * 100 / total < 1) return null
        return out
    }
}

/**
 * 通知图标各表面的超采样参数与预乘下采样（纯逻辑，不依赖 android.*，可在 JVM 单测验证）。
 *
 * 状态栏通知图标、滚动通知、息屏显示（AOD）都先在放大 [SUPERSAMPLE] 倍的画布上出图，再用
 * [downsamplePremultiplied] 缩回目标尺寸；各表面的渲染参数由 [planMonoIconSurface] 换算。
 * 位图的绘制由 hook 层完成，本对象只做数值换算与像素数组运算。
 */
internal object MonoIconSupersampling {
    /**
     * 统一图标渲染的超采样倍数：状态栏通知图标、滚动通知、AOD 等所有表面都先在
     * canvas × SUPERSAMPLE 的画布上出图，再做预乘 alpha 方框下采样回目标尺寸。
     */
    const val SUPERSAMPLE = 3

    /**
     * 按表面尺寸换算渲染参数：画布至少 1 像素，给出目标高度时限制在画布尺寸以内。
     * 返回类型沿用入口的嵌套类 [MonoIconLogic.MonoIconSurface]。
     */
    fun planMonoIconSurface(
        canvasPx: Int,
        targetHeightPx: Int = 0,
        supersample: Int = SUPERSAMPLE,
    ): MonoIconLogic.MonoIconSurface {
        val safeFactor = supersample.coerceAtLeast(1)
        val safeCanvas = canvasPx.coerceAtLeast(1)
        val safeTarget =
            if (targetHeightPx > 0) targetHeightPx.coerceAtMost(safeCanvas) else 0
        return MonoIconLogic.MonoIconSurface(safeCanvas, safeTarget, safeFactor)
    }

    /**
     * 按整数倍做 3×3（或 factor×factor）区域平均下采样，保留 alpha 抗锯齿。
     *
     * 使用预乘 alpha 求平均：否则半透明像素的 RGB 会混入透明像素的黑色，边缘出现暗边/
     * 毛边。返回新数组，宽高必须能被 [factor] 整除；不满足时原样返回。
     */
    fun downsamplePremultiplied(
        pixels: IntArray,
        width: Int,
        height: Int,
        factor: Int,
    ): IntArray {
        if (factor <= 1 || width <= 0 || height <= 0) return pixels
        if (pixels.size < width * height) return pixels
        if (width % factor != 0 || height % factor != 0) return pixels
        val outW = width / factor
        val outH = height / factor
        val out = IntArray(outW * outH)
        val count = factor * factor
        for (oy in 0 until outH) {
            for (ox in 0 until outW) {
                var sumA = 0L
                var sumR = 0L
                var sumG = 0L
                var sumB = 0L
                for (dy in 0 until factor) {
                    val row = (oy * factor + dy) * width + ox * factor
                    for (dx in 0 until factor) {
                        val pixel = pixels[row + dx]
                        val alpha = (pixel ushr 24) and 0xFF
                        if (alpha == 0) continue
                        sumA += alpha
                        sumR += ((pixel shr 16) and 0xFF).toLong() * alpha
                        sumG += ((pixel shr 8) and 0xFF).toLong() * alpha
                        sumB += (pixel and 0xFF).toLong() * alpha
                    }
                }
                if (sumA == 0L) continue
                val outA = (sumA / count).toInt().coerceIn(0, 255)
                if (outA == 0) continue
                val outR = (sumR / sumA).toInt().coerceIn(0, 255)
                val outG = (sumG / sumA).toInt().coerceIn(0, 255)
                val outB = (sumB / sumA).toInt().coerceIn(0, 255)
                out[oy * outW + ox] = (outA shl 24) or (outR shl 16) or (outG shl 8) or outB
            }
        }
        return out
    }
}
