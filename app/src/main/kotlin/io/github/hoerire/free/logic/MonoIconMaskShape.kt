package io.github.hoerire.free.logic

import io.github.hoerire.free.logic.MonoIconPixelMath.TRANSPARENT_ALPHA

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
