package io.github.hoerire.free.logic

/**
 * 带底板应用图标的区域生长去底（纯像素逻辑，不依赖 android.*，可在 JVM 单测验证）。
 *
 * 透明底图案直接沿用原始 alpha；带底板的图标从包围盒四边向内做区域生长，把底板、渐变、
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
