package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.icon.MonoIconInkExtraction

/**
 * 墨迹提取候选算法的纯逻辑回归：
 * 1. 线稿提取只对「明亮的彩色底板 + 少量深色细节」生效，线稿 alpha 按与底色的对比度给出；
 * 2. 白底 / 浅色底去底：四角取底色（角透明时沿对角线取），去掉底色后保留图案；
 * 3. 底部横幅只在与主体隔开、贴底且够宽时裁掉，深色 / 彩色底链路不裁；
 * 4. 四角不一致时由主导近白底色认定白底，外圈不接近底色则不认定；
 * 5. 照片式掩码去掉近白底板，饱和亮色保留；
 * 6. 豆包头像细节：圆形裁剪、按亮度取 alpha、四舍五入，目标色不影响形状。
 */
class MonoIconInkExtractionTest {

    private val clear = 0x00000000
    private val black = 0xFF000000.toInt()
    private val white = 0xFFFFFFFF.toInt()
    private val red = 0xFFE53935.toInt()
    private val blue = 0xFF1A237E.toInt()
    private val tigerYellow = 0xFFF3D823.toInt()
    private val tigerInk = 0xFF040000.toInt()

    /** width×height 的像素数组：底色为 [background]；[rects] 的每项为「x0、y0、x1、y1（含）、颜色」。 */
    private fun canvas(width: Int, height: Int, background: Int, vararg rects: IntArray): IntArray {
        val pixels = IntArray(width * height) { background }
        for (rect in rects) {
            for (y in rect[1]..rect[3]) {
                for (x in rect[0]..rect[2]) pixels[y * width + x] = rect[4]
            }
        }
        return pixels
    }

    private fun inkCount(mask: IntArray): Int = mask.count { it != 0 }

    @Test
    fun plateInkExtractsDarkLinesFromBrightSaturatedPlate() {
        // 20×20 黄色底板 + 6×6 深色线稿 + 线稿外一圈 alpha 128 的描边
        val pixels = canvas(
            20,
            20,
            tigerYellow,
            intArrayOf(6, 6, 13, 13, 0x80040000.toInt()),
            intArrayOf(7, 7, 12, 12, tigerInk),
        )
        val mask = requireNotNull(MonoIconInkExtraction.extractPlateInkMask(pixels, 20, 20))
        // 底板透明，线稿按对比度得到 alpha 253
        assertEquals(0, mask[0])
        assertEquals(253, mask[8 * 20 + 8])
        // 描边乘以源 alpha：253 × 128 / 255 = 126
        assertEquals(126, mask[6 * 20 + 8])
        assertEquals(64, inkCount(mask))
    }

    @Test
    fun plateInkRejectsWhitePlateWithoutChroma() {
        // 纯白底 + 深色线稿：底色没有彩度，交给白底去底处理
        assertNull(MonoIconInkExtraction.extractPlateInkMask(canvas(20, 20, white, intArrayOf(7, 7, 12, 12, black)), 20, 20))
    }

    @Test
    fun plateInkRejectsTooLittleOrTooMuchInk() {
        // 1 个深色像素：0.25% < 0.5%
        val single = canvas(20, 20, tigerYellow, intArrayOf(5, 5, 5, 5, tigerInk))
        assertNull(MonoIconInkExtraction.extractPlateInkMask(single, 20, 20))
        // 深色像素占 25%：超过 22% 上限
        val heavy = canvas(20, 20, tigerYellow, intArrayOf(5, 5, 14, 14, tigerInk))
        assertNull(MonoIconInkExtraction.extractPlateInkMask(heavy, 20, 20))
    }

    @Test
    fun plateInkRejectsSparseSilhouettesAndInvalidInputs() {
        // 透明底剪影：不透明覆盖率 20 / 400 = 5%，低于 10%
        val silhouette = canvas(20, 20, clear, intArrayOf(0, 0, 4, 3, black))
        assertNull(MonoIconInkExtraction.extractPlateInkMask(silhouette, 20, 20))
        assertNull(MonoIconInkExtraction.extractPlateInkMask(IntArray(400), 20, 20))
        assertNull(MonoIconInkExtraction.extractPlateInkMask(IntArray(4), 0, 4))
        assertNull(MonoIconInkExtraction.extractPlateInkMask(IntArray(4), 4, 0))
        assertNull(MonoIconInkExtraction.extractPlateInkMask(IntArray(3), 2, 2))
    }

    @Test
    fun flatBackgroundKeepsInkAndDropsWhitePlate() {
        val mask = requireNotNull(
            MonoIconInkExtraction.extractFlatBackgroundMask(canvas(20, 20, white, intArrayOf(7, 7, 12, 12, red)), 20, 20),
        )
        assertEquals(255, mask[8 * 20 + 8])
        assertEquals(0, mask[0])
        assertEquals(36, inkCount(mask))
    }

    @Test
    fun flatBackgroundRejectsSparseInkAndLowCoverage() {
        // 2×2 的图案：4 / 400 = 1%，低于 8%
        val sparse = canvas(20, 20, white, intArrayOf(7, 7, 8, 8, red))
        assertNull(MonoIconInkExtraction.extractFlatBackgroundMask(sparse, 20, 20))
        // 底板 alpha 249：不透明覆盖率 36 / 400 = 9%，低于 70%
        val faint = canvas(20, 20, 0xF9FFFFFF.toInt(), intArrayOf(7, 7, 12, 12, red))
        assertNull(MonoIconInkExtraction.extractFlatBackgroundMask(faint, 20, 20))
        assertNull(MonoIconInkExtraction.extractFlatBackgroundMask(IntArray(3), 2, 2))
        assertNull(MonoIconInkExtraction.extractFlatBackgroundMask(IntArray(4), 0, 4))
    }

    @Test
    fun flatBackgroundSamplesDiagonalWhenCornersAreTransparent() {
        // 圆角白底：四个角像素透明，沿对角线取到白色
        val pixels = canvas(
            20,
            20,
            white,
            intArrayOf(7, 7, 12, 12, red),
            intArrayOf(0, 0, 0, 0, clear),
            intArrayOf(19, 0, 19, 0, clear),
            intArrayOf(0, 19, 0, 19, clear),
            intArrayOf(19, 19, 19, 19, clear),
        )
        val mask = requireNotNull(MonoIconInkExtraction.extractFlatBackgroundMask(pixels, 20, 20))
        assertEquals(0, mask[0])
        assertEquals(255, mask[8 * 20 + 8])
        assertEquals(36, inkCount(mask))
    }

    @Test
    fun flatBackgroundDropsDetachedBottomBanner() {
        // 白底 + 居中主体（宽 60%、高 40%）+ 透明行 + 贴底通栏横幅（高 20%）
        val pixels = canvas(20, 20, white, intArrayOf(4, 2, 15, 9, blue), intArrayOf(0, 16, 19, 19, red))
        val mask = requireNotNull(MonoIconInkExtraction.extractFlatBackgroundMask(pixels, 20, 20))
        assertEquals(255, mask[5 * 20 + 8])
        for (y in 16..19) {
            for (x in 0 until 20) assertEquals(0, mask[y * 20 + x])
        }
        assertEquals(96, inkCount(mask))
    }

    @Test
    fun flatBackgroundKeepsBannerForAnyBaseChain() {
        // 黑底 + 白色主体 + 占宽 90% 的白色贴底横幅（两侧各留 1 像素黑边，四角保持一致）
        val pixels = canvas(20, 20, black, intArrayOf(4, 2, 15, 9, white), intArrayOf(1, 16, 18, 19, white))
        // 白底链路不接受暗底色
        assertNull(MonoIconInkExtraction.extractFlatBackgroundMask(pixels, 20, 20))
        // 任意底色链路不做横幅裁剪
        val kept = requireNotNull(
            MonoIconInkExtraction.extractFlatBackgroundMask(pixels, 20, 20, requireLightBase = false),
        )
        assertEquals(255, kept[18 * 20 + 3])
        assertEquals(168, inkCount(kept))
    }

    @Test
    fun flatBackgroundKeepsBannerWhenDetachConditionsFail() {
        fun ink(vararg rects: IntArray): Int {
            val mask = requireNotNull(MonoIconInkExtraction.extractFlatBackgroundMask(canvas(20, 20, white, *rects), 20, 20))
            return inkCount(mask)
        }
        val subject = intArrayOf(4, 2, 15, 9, blue)
        // 贴底横幅占宽 90%（两侧各留 1 像素白边，四角保持一致）
        val banner = intArrayOf(1, 16, 18, 19, red)
        // 主体延伸到画布底部：只有一条墨迹带
        assertEquals(216, ink(intArrayOf(4, 2, 15, 19, blue)))
        // 横幅不贴底（底部留白 3 行）
        assertEquals(156, ink(subject, intArrayOf(0, 14, 19, 16, red)))
        // 横幅宽度只有 70%
        assertEquals(152, ink(subject, intArrayOf(3, 16, 16, 19, red)))
        // 上方主体铺满宽度：160 + 72
        assertEquals(232, ink(intArrayOf(0, 2, 19, 9, blue), banner))
        // 上方主体高度只有 20%：48 + 72
        assertEquals(120, ink(intArrayOf(4, 2, 15, 5, blue), banner))
    }

    @Test
    fun flatBackgroundFallsBackToDominantNearWhite() {
        // 底部通栏彩条盖住下方两个角：四角不一致，改由主导近白底色认定白底
        val banner = canvas(20, 20, white, intArrayOf(0, 16, 19, 19, red))
        val mask = requireNotNull(MonoIconInkExtraction.extractFlatBackgroundMask(banner, 20, 20))
        assertEquals(255, mask[17 * 20 + 4])
        // 没有上方主体时只有一条墨迹带，横幅保留
        assertEquals(80, inkCount(mask))
        // 白底占 64%，但四边全是彩色：外圈没有接近底色的像素，不认作白底
        val framed = canvas(20, 20, blue, intArrayOf(2, 2, 17, 17, white))
        assertNull(MonoIconInkExtraction.extractFlatBackgroundMask(framed, 20, 20))
    }

    @Test
    fun flatBackgroundHandlesDarkBaseOnlyWithoutLightRequirement() {
        val pixels = canvas(20, 20, black, intArrayOf(7, 7, 12, 12, white))
        assertNull(MonoIconInkExtraction.extractFlatBackgroundMask(pixels, 20, 20))
        val mask = requireNotNull(
            MonoIconInkExtraction.extractFlatBackgroundMask(pixels, 20, 20, requireLightBase = false),
        )
        assertEquals(255, mask[8 * 20 + 8])
        assertEquals(0, mask[0])
        assertEquals(36, inkCount(mask))
    }

    @Test
    fun flatBackgroundFillsEnclosedHolesOnRequest() {
        // 白底 + 12×12 的红环（内孔 10×10）
        val ring = canvas(20, 20, white, intArrayOf(4, 4, 15, 15, red), intArrayOf(5, 5, 14, 14, white))
        val open = requireNotNull(MonoIconInkExtraction.extractFlatBackgroundMask(ring, 20, 20))
        assertEquals(0, open[8 * 20 + 8])
        assertEquals(44, inkCount(open))
        val filled = requireNotNull(MonoIconInkExtraction.extractFlatBackgroundMask(ring, 20, 20, fillHoles = true))
        assertEquals(255, filled[8 * 20 + 8])
        assertEquals(144, inkCount(filled))
    }

    @Test
    fun stencilDropsNearWhiteAndKeepsSaturatedColors() {
        val colors = intArrayOf(
            black,
            0xFF808080.toInt(),
            0xFFE3FFFF.toInt(),
            0xFF0000F7.toInt(),
            0xFFFFFF00.toInt(),
            0xFFE4E4E4.toInt(),
            0xFFFAFAFA.toInt(),
            0x80000000.toInt(),
        )
        val pixels = IntArray(400)
        for (index in colors.indices) pixels[index] = colors[index]
        for (index in colors.size until 20) pixels[index] = black
        val mask = requireNotNull(MonoIconInkExtraction.extractStencilMask(pixels, 20, 20))
        // 黑色 255；灰度 128：(255 - 128) × 1.15 = 146
        assertEquals(255, mask[0])
        assertEquals(146, mask[1])
        // 饱和的亮青色 (227, 255, 255)：保留，并抬到下限 20
        assertEquals(20, mask[2])
        // 蓝 B≈247 与黄色不会被当作白底：蓝色 alpha 255，黄色亮度 225，alpha (255 - 225) × 1.15 = 34
        assertEquals(255, mask[3])
        assertEquals(34, mask[4])
        // 三个通道都与 255 相差不足 28 的近白像素被去掉
        assertEquals(0, mask[5])
        assertEquals(0, mask[6])
        // alpha 按源 alpha 缩放
        assertEquals(128, mask[7])
        assertEquals(18, inkCount(mask))
        assertEquals(0, mask[20])
    }

    @Test
    fun stencilRejectsSparseOutputAndInvalidInput() {
        val pixels = IntArray(400)
        // 11 个黑色像素：11 / 400 = 2%，低于 3%
        for (index in 0 until 11) pixels[index] = black
        assertNull(MonoIconInkExtraction.extractStencilMask(pixels, 20, 20))
        // 12 个：3%，达到下限
        pixels[11] = black
        assertEquals(12, inkCount(requireNotNull(MonoIconInkExtraction.extractStencilMask(pixels, 20, 20))))
        assertNull(MonoIconInkExtraction.extractStencilMask(IntArray(3), 2, 2))
        assertNull(MonoIconInkExtraction.extractStencilMask(IntArray(4), 0, 4))
    }

    @Test
    fun doubaoMaskKeepsDarkDetailsAndDropsLightAreas() {
        // 20×20 透明底：半径 8 的浅蓝圆，圆内有深色头发与浅色皮肤
        val pixels = IntArray(20 * 20)
        for (y in 0 until 20) {
            for (x in 0 until 20) {
                val dx = x + 0.5 - 10.0
                val dy = y + 0.5 - 10.0
                if (dx * dx + dy * dy <= 64.0) pixels[y * 20 + x] = 0xFFA0D2FA.toInt()
            }
        }
        for (y in 4..7) for (x in 7..12) pixels[y * 20 + x] = 0xFF140F0A.toInt()
        for (y in 11..13) for (x in 8..11) pixels[y * 20 + x] = 0xFFFADCD0.toInt()
        val mask = requireNotNull(MonoIconInkExtraction.doubaoDetailMask(pixels, 20, 20, white))
        // 深色头发为实心 alpha
        assertEquals(255, mask[5 * 20 + 8])
        // 浅色皮肤与浅蓝圆的强度不足，保持透明
        assertEquals(0, mask[12 * 20 + 9])
        assertEquals(0, mask[16 * 20 + 10])
        // 圆外透明
        assertEquals(0, mask[0])
        assertEquals(24, inkCount(mask))
        // 目标色不参与掩码形状
        val dark = requireNotNull(MonoIconInkExtraction.doubaoDetailMask(pixels, 20, 20, black))
        assertTrue(mask.contentEquals(dark))
    }

    @Test
    fun doubaoMaskCropsToCircleAndRoundsHalfUp() {
        // 20×4 的深色横条：包围盒 20×4，裁剪圆半径为 2，只保留中间 12 个像素
        val bar = canvas(20, 20, clear, intArrayOf(0, 8, 19, 11, black))
        bar[9 * 20 + 10] = 0xFF656565.toInt()
        bar[9 * 20 + 9] = 0xFF636363.toInt()
        bar[10 * 20 + 10] = 0x80646464.toInt()
        val mask = requireNotNull(MonoIconInkExtraction.doubaoDetailMask(bar, 20, 20, black))
        assertEquals(12, inkCount(mask))
        // (200 - 101) × 255 / 170 = 148.5 → 149；(200 - 99) × 255 / 170 = 151.5 → 152
        assertEquals(149, mask[9 * 20 + 10])
        assertEquals(152, mask[9 * 20 + 9])
        // 强度乘以源 alpha：150 × 128 / 255 = 75
        assertEquals(75, mask[10 * 20 + 10])
        // 圆外的横条两端不保留
        assertEquals(0, mask[8 * 20 + 8])
        assertEquals(0, mask[10 * 20 + 6])
        assertEquals(0, mask[9 * 20 + 12])
    }

    @Test
    fun doubaoMaskRejectsUnusableSubjects() {
        // 主体过小：2 / 400 < 3%
        val tiny = canvas(20, 20, clear, intArrayOf(5, 5, 5, 6, black))
        assertNull(MonoIconInkExtraction.doubaoDetailMask(tiny, 20, 20, white))
        // 主体过大：17 行全深色 = 340 / 400 = 85% > 80%
        val huge = canvas(20, 20, clear, intArrayOf(0, 0, 19, 16, black))
        assertNull(MonoIconInkExtraction.doubaoDetailMask(huge, 20, 20, white))
        // 近白像素不算主体
        assertNull(MonoIconInkExtraction.doubaoDetailMask(IntArray(400) { 0xFFFAFAFA.toInt() }, 20, 20, white))
        // 全透明
        assertNull(MonoIconInkExtraction.doubaoDetailMask(IntArray(400), 20, 20, white))
        // 浅色主体的强度不足，没有可见墨迹
        val light = canvas(20, 20, clear, intArrayOf(3, 3, 16, 16, 0xFFCDE1FA.toInt()))
        assertNull(MonoIconInkExtraction.doubaoDetailMask(light, 20, 20, white))
        assertNull(MonoIconInkExtraction.doubaoDetailMask(IntArray(3), 2, 2, white))
        assertNull(MonoIconInkExtraction.doubaoDetailMask(IntArray(4), 0, 4, white))
    }
}
