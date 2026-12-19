// 单色图标：墨迹抽取。

package io.github.hoerire.free.logic

import io.github.hoerire.free.logic.MonoIconMaskShape.fillEnclosedTransparent
import io.github.hoerire.free.logic.MonoIconPixelMath.TRANSPARENT_ALPHA
import io.github.hoerire.free.logic.MonoIconPixelMath.colorDistance
import io.github.hoerire.free.logic.MonoIconPixelMath.lumaOf
import kotlin.math.roundToInt

/**
 * 从应用图标像素提取墨迹 alpha 掩码的候选算法（纯像素逻辑，不依赖 android.*，可在 JVM 单测验证）。
 *
 * 四个算法都只产出 alpha 掩码，上色由调用方完成；候选的尝试顺序见 [MonoIconCandidates]。
 * 1. 线稿（[extractPlateInkMask]）：不透明浅色底板 + 深色线稿，按与底色的对比度提取线稿；
 * 2. 白底 / 浅色底去底（[extractFlatBackgroundMask]）：取底色后去掉与底色接近的像素，
 *    并裁掉与主体隔开的底部横幅；
 * 3. 照片式（[extractStencilMask]）：去掉近白底板后按亮度映射 alpha；
 * 4. 豆包头像细节（[doubaoDetailMask]）：去白底、圆形裁剪后按亮度保留头像细节。
 * 触发条件都偏保守：条件不满足时返回 null，由调用方继续尝试后续候选；把不匹配的图标截走，
 * 会让本可由其它候选完整提取的图案丢失细节。
 */
internal object MonoIconInkExtraction {
    /** 线稿提取（[extractPlateInkMask]）的阈值。 */
    private const val PLATE_OPAQUE_ALPHA = 250
    private const val PLATE_INK_MIN_ALPHA = 64
    /** 完整 108dp 自适应前景里 Tiger 的黄色圆盘只占约 16%，门槛需低于它。 */
    private const val PLATE_MIN_OPAQUE_PERCENT = 10
    private const val PLATE_MIN_BASE_LUMA = 170
    private const val PLATE_MIN_BASE_CHROMA = 40
    private const val PLATE_MIN_BASE_SHARE_PERCENT = 50
    private const val PLATE_MIN_LUMA_RANGE = 100
    private const val PLATE_MIN_INK_DELTA = 80
    private const val PLATE_MIN_INK_PERMILLE = 5
    private const val PLATE_MAX_INK_PERCENT = 22
    private const val PLATE_MIN_COLOR_DISTANCE = 100
    private const val PLATE_INK_SOFT_FLOOR = 16
    private const val WHITE_BACKDROP_MIN_CHANNEL = 225
    private const val WHITE_BACKDROP_MAX_CHROMA = 32
    /** 豆包头像细节（[doubaoDetailMask]）的阈值。 */
    private const val DOUBAO_MIN_SUBJECT_PERCENT = 3
    private const val DOUBAO_MAX_SUBJECT_PERCENT = 80
    private const val DOUBAO_DETAIL_PIVOT = 200
    private const val DOUBAO_DETAIL_SPAN = 170

    /**
     * 从「不透明多色底板（浅色/高饱和底板 + 深色线稿）」的前景里提取线稿 alpha。
     *
     * 触发条件偏保守（不满足返回 null，调用方继续尝试后续候选）：
     * - 不透明覆盖率 ≥ 10%（完整 108dp 自适应前景里黄色圆盘约 16% 也能命中；
     *   兼容 66dp 安全区圆盘，同时仍拒绝稀疏的透明底剪影）；
     * - 主导底色存在且占不透明像素 ≥ 50%，底色明亮（luma ≥ 170）且**有彩度**
     *   （max-min ≥ 40）——纯白底 PNG/WebP 仍走四角白底分割，不会被这里截走；
     * - 存在明显深色细节（亮度跨度 ≥ 100、深色像素 0.5%–22%、最大色差 ≥ 100）。
     *
     * 输出掩码里亮色底板变透明，深色线稿按与底色的对比度给出 alpha（乘以原 alpha）；
     * 返回 null 表示不是这类图标。
     */
    fun extractPlateInkMask(pixels: IntArray, width: Int, height: Int): IntArray? {
        if (width <= 0 || height <= 0) return null
        val total = width * height
        if (pixels.size < total || total == 0) return null
        val counts = IntArray(512)
        val sumR = LongArray(512)
        val sumG = LongArray(512)
        val sumB = LongArray(512)
        var opaque = 0
        var minLuma = 255
        var maxLuma = 0
        for (index in 0 until total) {
            val pixel = pixels[index]
            if ((pixel ushr 24) < PLATE_OPAQUE_ALPHA) continue
            opaque++
            val r = (pixel shr 16) and 0xFF
            val g = (pixel shr 8) and 0xFF
            val b = pixel and 0xFF
            val luma = (r * 299 + g * 587 + b * 114) / 1000
            if (luma < minLuma) minLuma = luma
            if (luma > maxLuma) maxLuma = luma
            val key = ((r shr 5) shl 6) or ((g shr 5) shl 3) or (b shr 5)
            counts[key]++
            sumR[key] += r.toLong()
            sumG[key] += g.toLong()
            sumB[key] += b.toLong()
        }
        if (opaque == 0) return null
        if (opaque * 100 / total < PLATE_MIN_OPAQUE_PERCENT) return null
        var bestKey = -1
        var bestCount = 0
        for (key in 0 until 512) {
            if (counts[key] > bestCount) {
                bestCount = counts[key]
                bestKey = key
            }
        }
        if (bestKey < 0 || bestCount * 100 / opaque < PLATE_MIN_BASE_SHARE_PERCENT) return null
        val baseR = (sumR[bestKey] / bestCount).toInt()
        val baseG = (sumG[bestKey] / bestCount).toInt()
        val baseB = (sumB[bestKey] / bestCount).toInt()
        val baseLuma = (baseR * 299 + baseG * 587 + baseB * 114) / 1000
        if (baseLuma < PLATE_MIN_BASE_LUMA) return null
        val baseChroma = maxOf(baseR, baseG, baseB) - minOf(baseR, baseG, baseB)
        if (baseChroma < PLATE_MIN_BASE_CHROMA) return null
        if (maxLuma - minLuma < PLATE_MIN_LUMA_RANGE) return null
        val baseColor =
            (0xFF shl 24) or (baseR shl 16) or (baseG shl 8) or baseB
        var darkInk = 0
        var maxDistance = 0
        for (index in 0 until total) {
            val pixel = pixels[index]
            if ((pixel ushr 24) < PLATE_INK_MIN_ALPHA) continue
            val distance = colorDistance(pixel, baseColor)
            if (distance > maxDistance) maxDistance = distance
            if (baseLuma - lumaOf(pixel) >= PLATE_MIN_INK_DELTA) darkInk++
        }
        if (darkInk * 1000L / total < PLATE_MIN_INK_PERMILLE) return null
        if (darkInk * 100L / total > PLATE_MAX_INK_PERCENT) return null
        if (maxDistance < PLATE_MIN_COLOR_DISTANCE) return null

        val mask = IntArray(total)
        val denominator = maxOf(1, baseLuma - PLATE_INK_SOFT_FLOOR)
        var ink = 0
        for (index in 0 until total) {
            val pixel = pixels[index]
            val alpha = pixel ushr 24
            if (alpha <= TRANSPARENT_ALPHA) continue
            val delta = baseLuma - lumaOf(pixel)
            val contrast = maxOf(delta, colorDistance(pixel, baseColor) - 48)
            if (contrast <= PLATE_INK_SOFT_FLOOR) continue
            val strength =
                ((contrast - PLATE_INK_SOFT_FLOOR) * 255 / denominator).coerceIn(0, 255)
            if (strength <= TRANSPARENT_ALPHA) continue
            val outAlpha = strength * alpha / 255
            if (outAlpha <= TRANSPARENT_ALPHA) continue
            mask[index] = outAlpha
            ink++
        }
        if (ink * 1000L / total < PLATE_MIN_INK_PERMILLE) return null
        if (ink * 100L / total > PLATE_MAX_INK_PERCENT) return null
        return mask
    }

    /** 白底/浅色底去底（[extractFlatBackgroundMask]）的阈值。 */
    private const val FLAT_MIN_COVERAGE_PERCENT = 70
    private const val FLAT_CORNER_SCAN_PERCENT = 20
    private const val FLAT_CORNER_MAX_DISTANCE = 24
    private const val FLAT_LIGHT_BASE_LUMA = 235
    private const val FLAT_BASE_TOLERANCE = 26
    private const val FLAT_MIN_INK_PERCENT = 8
    private const val FLAT_DOMINANT_MIN_SHARE_PERCENT = 40
    private const val FLAT_DOMINANT_MAX_CHROMA = 32
    private const val FLAT_BORDER_MIN_ALPHA = 200
    private const val FLAT_BORDER_MIN_NEAR_PERCENT = 50
    private const val BANNER_MIN_WIDTH_PERCENT = 90
    private const val BANNER_MAX_HEIGHT_PERCENT = 35
    private const val BANNER_UPPER_MAX_WIDTH_PERCENT = 85
    private const val BANNER_UPPER_MIN_HEIGHT_PERCENT = 30
    private const val BANNER_BOTTOM_MARGIN_PX = 2

    /**
     * 白底/浅色底应用图标的去底掩码（美团等「浅色圆角底板 + 彩色图案」、以及中国电信这类
     * 「纯白底 + 品牌标志 + 底部彩色促销条」的老式 PNG 图标）。
     *
     * 取底色分两步，仍然保守：
     * 1. 优先从四角取色：从四角沿对角线各取第一个不透明像素，四角颜色一致（色差 ≤24）
     *    且（要求浅底时）够亮，就用它当底色；
     * 2. 四角不一致（典型：底部彩色条覆盖了下方两个角）时，只有「整个图标里占主导的
     *    低彩度近白底色（≥40% 不透明像素、平均亮度 ≥235、色度 ≤32）且外圈不透明像素里
     *    ≥50% 与底色接近」才认为是同一块白底，避免把彩色全铺图标/白标志彩色底误当白底。
     *
     * 去掉底色后，如果底部还有一条与上方图案被透明行隔开、横向几乎铺满（≥90% 宽）、
     * 高度 ≤35%、贴底且上方主体居中（宽 ≤85%、高 ≥30%）的独立横条，把它当作促销/文字
     * 横幅去掉（[dropDetachedBottomBanner]）——否则状态栏图标会多出一条带镂空字的黑条。
     * 只有 [requireLightBase]（白底链路）才做横幅裁剪；深色/彩色底的主题去底不做横幅裁剪。
     *
     * @return 去底后的 alpha 掩码（0..255）；底色/覆盖率/墨量不满足时返回 null，由调用方
     *   继续走 glyph / stencil 等后续链路。
     */
    fun extractFlatBackgroundMask(
        pixels: IntArray,
        width: Int,
        height: Int,
        fillHoles: Boolean = false,
        requireLightBase: Boolean = true,
    ): IntArray? {
        if (width <= 0 || height <= 0) return null
        val total = width * height
        if (pixels.size < total || total == 0) return null
        var opaque = 0
        for (index in 0 until total) {
            if ((pixels[index] ushr 24) >= 250) opaque++
        }
        if (opaque * 100 / total < FLAT_MIN_COVERAGE_PERCENT) return null
        val base = findFlatBackgroundColor(pixels, width, height, requireLightBase) ?: return null
        val mask = IntArray(total)
        var ink = 0
        for (index in 0 until total) {
            val pixel = pixels[index]
            val alpha = pixel ushr 24
            if (alpha <= TRANSPARENT_ALPHA) continue
            if (colorDistance(pixel, base) <= FLAT_BASE_TOLERANCE) continue
            mask[index] = alpha
            ink++
        }
        if (ink * 100 / total < FLAT_MIN_INK_PERCENT) return null
        if (requireLightBase) dropDetachedBottomBanner(mask, width, height)
        if (fillHoles) fillEnclosedTransparent(mask, width, height)
        return mask
    }

    /** 四角取样 + 主导近白底色兜底；要求浅底时只接受亮度 ≥235 的底色。 */
    private fun findFlatBackgroundColor(
        pixels: IntArray,
        width: Int,
        height: Int,
        requireLightBase: Boolean,
    ): Int? {
        val limit = minOf(width, height) * FLAT_CORNER_SCAN_PERCENT / 100
        val samples = IntArray(4)
        var cornersMatched = true
        for (corner in 0 until 4) {
            val stepX = if (corner == 0 || corner == 2) 1 else -1
            val stepY = if (corner == 0 || corner == 1) 1 else -1
            val originX = if (stepX > 0) 0 else width - 1
            val originY = if (stepY > 0) 0 else height - 1
            var found = 0
            var distance = 0
            while (distance <= limit) {
                val x = originX + stepX * distance
                val y = originY + stepY * distance
                val pixel = pixels[y * width + x]
                if ((pixel ushr 24) >= FLAT_BORDER_MIN_ALPHA) {
                    found = pixel
                    break
                }
                distance++
            }
            if (found == 0) {
                cornersMatched = false
                break
            }
            samples[corner] = found
        }
        if (cornersMatched) {
            val base = samples[0]
            var same = true
            for (index in 1 until samples.size) {
                if (colorDistance(samples[index], base) > FLAT_CORNER_MAX_DISTANCE) {
                    same = false
                    break
                }
            }
            if (same && (!requireLightBase || lumaOf(base) >= FLAT_LIGHT_BASE_LUMA)) return base
        }
        if (!requireLightBase) return null
        return dominantNearWhiteBackground(pixels, width, height)
    }

    /** 主导近白底色：全图占比够高 + 四边不透明像素里同样占多数，才当作背景底板。 */
    private fun dominantNearWhiteBackground(pixels: IntArray, width: Int, height: Int): Int? {
        val total = width * height
        val counts = IntArray(512)
        val sumR = LongArray(512)
        val sumG = LongArray(512)
        val sumB = LongArray(512)
        var opaque = 0
        for (index in 0 until total) {
            val pixel = pixels[index]
            if ((pixel ushr 24) < FLAT_BORDER_MIN_ALPHA) continue
            opaque++
            val r = (pixel shr 16) and 0xFF
            val g = (pixel shr 8) and 0xFF
            val b = pixel and 0xFF
            val key = ((r shr 5) shl 6) or ((g shr 5) shl 3) or (b shr 5)
            counts[key]++
            sumR[key] += r.toLong()
            sumG[key] += g.toLong()
            sumB[key] += b.toLong()
        }
        if (opaque == 0) return null
        var bestKey = -1
        var bestCount = 0
        for (key in 0 until 512) {
            if (counts[key] > bestCount) {
                bestCount = counts[key]
                bestKey = key
            }
        }
        if (bestKey < 0 || bestCount * 100 / opaque < FLAT_DOMINANT_MIN_SHARE_PERCENT) return null
        val r = (sumR[bestKey] / bestCount).toInt()
        val g = (sumG[bestKey] / bestCount).toInt()
        val b = (sumB[bestKey] / bestCount).toInt()
        val base = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        if (lumaOf(base) < FLAT_LIGHT_BASE_LUMA) return null
        if (maxOf(r, g, b) - minOf(r, g, b) > FLAT_DOMINANT_MAX_CHROMA) return null
        var borderOpaque = 0
        var borderNear = 0
        fun countBorder(pixel: Int) {
            if ((pixel ushr 24) < FLAT_BORDER_MIN_ALPHA) return
            borderOpaque++
            if (colorDistance(pixel, base) <= FLAT_BASE_TOLERANCE) borderNear++
        }
        for (x in 0 until width) {
            countBorder(pixels[x])
            if (height > 1) countBorder(pixels[(height - 1) * width + x])
        }
        for (y in 1 until height - 1) {
            countBorder(pixels[y * width])
            if (width > 1) countBorder(pixels[y * width + width - 1])
        }
        if (borderOpaque == 0) return null
        if (borderNear * 100 / borderOpaque < FLAT_BORDER_MIN_NEAR_PERCENT) return null
        return base
    }

    /**
     * 去掉与上方主体之间隔着透明行的底部独立横幅（促销条/副标题条）。
     *
     * 只在同时满足以下条件时裁剪，避免误伤正常图标：
     * - 底部横条贴住画布底边（容差 [BANNER_BOTTOM_MARGIN_PX]）；
     * - 横条宽度 ≥ 画布 90%，高度 ≤ 画布 35%；
     * - 上方墨迹包围盒宽度 ≤ 画布 85%（不是整块铺满），高度 ≥ 画布 30%（有主体）。
     * 直接清零从底部横条起始行到画布底部的内容。
     */
    private fun dropDetachedBottomBanner(mask: IntArray, width: Int, height: Int) {
        val rowInk = BooleanArray(height)
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                if (mask[row + x] > TRANSPARENT_ALPHA) {
                    rowInk[y] = true
                    break
                }
            }
        }
        val bandStarts = ArrayList<Int>()
        val bandEnds = ArrayList<Int>()
        var start = -1
        for (y in 0..height) {
            val ink = y < height && rowInk[y]
            if (ink && start < 0) start = y
            if (!ink && start >= 0) {
                bandStarts.add(start)
                bandEnds.add(y - 1)
                start = -1
            }
        }
        if (bandStarts.size < 2) return
        val lastStart = bandStarts[bandStarts.size - 1]
        val lastEnd = bandEnds[bandEnds.size - 1]
        if (lastEnd < height - 1 - BANNER_BOTTOM_MARGIN_PX) return
        var bx0 = width
        var bx1 = -1
        for (y in lastStart..lastEnd) {
            val row = y * width
            for (x in 0 until width) {
                if (mask[row + x] > TRANSPARENT_ALPHA) {
                    if (x < bx0) bx0 = x
                    if (x > bx1) bx1 = x
                }
            }
        }
        if (bx1 < bx0) return
        if ((bx1 - bx0 + 1) * 100 / width < BANNER_MIN_WIDTH_PERCENT) return
        if ((lastEnd - lastStart + 1) * 100 / height > BANNER_MAX_HEIGHT_PERCENT) return
        var ux0 = width
        var ux1 = -1
        var uy0 = height
        var uy1 = -1
        for (y in 0 until lastStart) {
            val row = y * width
            for (x in 0 until width) {
                if (mask[row + x] > TRANSPARENT_ALPHA) {
                    if (x < ux0) ux0 = x
                    if (x > ux1) ux1 = x
                    if (y < uy0) uy0 = y
                    if (y > uy1) uy1 = y
                }
            }
        }
        if (ux1 < ux0 || uy1 < uy0) return
        if ((ux1 - ux0 + 1) * 100 / width > BANNER_UPPER_MAX_WIDTH_PERCENT) return
        if ((uy1 - uy0 + 1) * 100 / height < BANNER_UPPER_MIN_HEIGHT_PERCENT) return
        for (index in lastStart * width until width * height) mask[index] = 0
    }

    /** 照片式 alpha 掩码（[extractStencilMask]）的阈值。 */
    private const val STENCIL_NEAR_WHITE_DEFICIT = 28
    private const val STENCIL_MIN_KEPT_PERCENT = 3

    /**
     * 照片式兜底的 alpha 掩码：只去掉真正的近白底板（三个通道都接近 255），其余像素按
     * 「越暗越实」映射为 alpha。
     *
     * 不能用 `minOf(255 - r, 255 - g, 255 - b) < 28` 判断近白：只要任意一个通道
     * 接近 255 就会把像素当白底丢掉，饱和亮色（蓝 B≈247、黄/青的 R/G/B≈255）会被整片清掉。
     * 中国电信白底图标里的蓝色品牌标志会因 B 通道接近 255 被删掉，只剩底部深色渐变条，
     * 缩到 70px 状态栏画布上就是一条细灰线。因此三个通道都需要接近纯白才算白底。
     *
     * @return 0..255 的 alpha 掩码（已按亮度映射）；保留像素不足 3% 时返回 null。
     */
    fun extractStencilMask(pixels: IntArray, width: Int, height: Int): IntArray? {
        if (width <= 0 || height <= 0) return null
        val total = width * height
        if (pixels.size < total || total == 0) return null
        val mask = IntArray(total)
        var kept = 0
        for (index in 0 until total) {
            val pixel = pixels[index]
            val alpha = pixel ushr 24
            if (alpha <= TRANSPARENT_ALPHA) continue
            val r = (pixel shr 16) and 0xFF
            val g = (pixel shr 8) and 0xFF
            val b = pixel and 0xFF
            if (maxOf(255 - r, 255 - g, 255 - b) < STENCIL_NEAR_WHITE_DEFICIT) continue
            val luma = (r * 299 + g * 587 + b * 114) / 1000
            val shaped = ((255 - luma) * 1.15f).toInt().coerceIn(20, 255)
            val outAlpha = shaped * alpha / 255
            if (outAlpha <= TRANSPARENT_ALPHA) continue
            mask[index] = outAlpha
            kept++
        }
        if (kept * 100 / total < STENCIL_MIN_KEPT_PERCENT) return null
        return mask
    }

    /**
     * 豆包（com.larus.nova）原应用图标 → 保留头像细节的单色 alpha 掩码。
     *
     * 处理步骤与预览方案一致：
     * 1. 先跳过透明像素与白色/近白底色（圆角方形白底、自适应前景白底都当透明），
     *    由剩下的非白主体得到蓝圆头像区域的包围盒；
     * 2. 以主体包围盒中心为圆心、半径 = min(bboxW, bboxH) / 2 做圆形裁剪，
     *    圆外透明，去掉圆角白底残留；
     * 3. 圆内像素按亮度生成 alpha 掩码，并乘以原像素 alpha 比例：`(200 - luma) * 255 / 170`，
     *    深色头发/眼睛/围巾为高 alpha，浅色皮肤/蓝底接近透明；亮/暗页面使用同一形状掩码，
     *    只由调用方按当前 tint 上色，避免暗色模式换成亮部导致头像形状翻转。
     *    结果四舍五入并裁剪到 0..255（与预览脚本的 Math.round 一致）。
     *    [targetColor] 仅为调用签名/测试兼容保留，不影响掩码形状。
     *
     * 返回的只是 alpha 掩码，具体颜色由调用方用当前 targetColor 上色再适配画布。
     * 找不到合适主体（纯白图、全透明图、主体过小/过大）或没有可见墨迹时返回 null，
     * 以便调用方改走后续候选。
     */
    @Suppress("UNUSED_PARAMETER")
    fun doubaoDetailMask(
        pixels: IntArray,
        width: Int,
        height: Int,
        targetColor: Int,
    ): IntArray? {
        if (width <= 0 || height <= 0) return null
        val total = width * height
        if (pixels.size < total || total == 0) return null
        var left = width
        var top = height
        var right = -1
        var bottom = -1
        var subject = 0
        for (y in 0 until height) {
            for (x in 0 until width) {
                val pixel = pixels[y * width + x]
                val alpha = pixel ushr 24
                if (alpha <= TRANSPARENT_ALPHA) continue
                if (isNearWhite(pixel)) continue
                if (x < left) left = x
                if (x > right) right = x
                if (y < top) top = y
                if (y > bottom) bottom = y
                subject++
            }
        }
        if (right < left || bottom < top) return null
        if (subject * 100 / total < DOUBAO_MIN_SUBJECT_PERCENT) return null
        if (subject * 100 / total > DOUBAO_MAX_SUBJECT_PERCENT) return null
        val boxWidth = right - left + 1
        val boxHeight = bottom - top + 1
        val centerX = (left + right + 1) / 2.0
        val centerY = (top + bottom + 1) / 2.0
        val radius = minOf(boxWidth, boxHeight) / 2.0
        if (radius <= 0.0) return null
        val radiusSq = radius * radius
        val mask = IntArray(total)
        var ink = 0
        for (y in top..bottom) {
            val dy = y + 0.5 - centerY
            for (x in left..right) {
                val dx = x + 0.5 - centerX
                if (dx * dx + dy * dy > radiusSq) continue
                val index = y * width + x
                val pixel = pixels[index]
                val alpha = pixel ushr 24
                if (alpha <= TRANSPARENT_ALPHA) continue
                if (isNearWhite(pixel)) continue
                val luma = lumaOf(pixel)
                val raw = (DOUBAO_DETAIL_PIVOT - luma) * 255.0 / DOUBAO_DETAIL_SPAN
                val strength = raw.roundToInt().coerceIn(0, 255)
                if (strength <= TRANSPARENT_ALPHA) continue
                val outAlpha = strength * alpha / 255
                if (outAlpha <= TRANSPARENT_ALPHA) continue
                mask[index] = outAlpha
                ink++
            }
        }
        if (ink == 0) return null
        return mask
    }

    private fun isNearWhite(pixel: Int): Boolean {
        val r = (pixel shr 16) and 0xFF
        val g = (pixel shr 8) and 0xFF
        val b = pixel and 0xFF
        val minChannel = minOf(r, g, b)
        val maxChannel = maxOf(r, g, b)
        return minChannel >= WHITE_BACKDROP_MIN_CHANNEL &&
            maxChannel - minChannel <= WHITE_BACKDROP_MAX_CHROMA
    }
}
