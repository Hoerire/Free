package io.github.hoerire.free.logic

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.icon.MonoIconPackageRules
import io.github.hoerire.free.logic.icon.MonoIconTintRules

/**
 * 目标色上色与灰度映射的纯逻辑回归：
 * 1. 默认应用在暗色页面（亮 tint）上有强度下限，在亮色页面（深 tint）上反相；
 * 2. 番茄小说与美团使用固定映射，不参与暗色页面的抬亮；
 * 3. 灰度掩码按源 alpha 缩放强度，可见像素不足 2% 时返回 null；
 * 4. 上色只输出目标色的 RGB，alpha 按目标色的 alpha 缩放。
 */
class MonoIconTintRulesTest {

    private val black = 0xFF000000.toInt()
    private val white = 0xFFFFFFFF.toInt()

    @Test
    fun darkPageLiftsDefaultMappingAboveFloor() {
        val floor = MonoIconTintRules.GRAYSCALE_DARK_FLOOR
        assertEquals(150, floor)
        assertEquals(255, MonoIconTintRules.grayscaleValue(0, white))
        assertEquals(floor, MonoIconTintRules.grayscaleValue(255, white))
        assertEquals(202, MonoIconTintRules.grayscaleValue(128, white))
        assertEquals(243, MonoIconTintRules.grayscaleValue(64, white))
        // 主体越暗，强度越高
        assertTrue(
            MonoIconTintRules.grayscaleValue(32, white) > MonoIconTintRules.grayscaleValue(96, white),
        )
    }

    @Test
    fun lightPageInvertsDefaultMapping() {
        assertEquals(255, MonoIconTintRules.grayscaleValue(0, black))
        assertEquals(0, MonoIconTintRules.grayscaleValue(255, black))
        assertEquals(127, MonoIconTintRules.grayscaleValue(128, black))
        assertEquals(227, MonoIconTintRules.grayscaleValue(64, black))
        assertEquals(30, MonoIconTintRules.grayscaleValue(191, black))
    }

    @Test
    fun fanqieAndMeituanKeepFixedMapping() {
        for (pkg in listOf(MonoIconPackageRules.FANQIE_PACKAGE, MonoIconPackageRules.MEITUAN_PACKAGE)) {
            // 暗色页面（亮 tint）：原样输出
            assertEquals(255, MonoIconTintRules.grayscaleValue(255, white, pkg))
            assertEquals(0, MonoIconTintRules.grayscaleValue(0, white, pkg))
            assertEquals(128, MonoIconTintRules.grayscaleValue(128, white, pkg))
            // 亮色页面（深 tint）：反相，且没有暗色页面的强度下限
            assertEquals(0, MonoIconTintRules.grayscaleValue(255, black, pkg))
            assertEquals(255, MonoIconTintRules.grayscaleValue(0, black, pkg))
        }
        // 默认应用在暗色页面的下限对这两个应用不生效
        assertEquals(
            MonoIconTintRules.GRAYSCALE_DARK_FLOOR,
            MonoIconTintRules.grayscaleValue(255, white, null),
        )
        // 未登记的包名走默认映射：白色抬到下限
        assertEquals(150, MonoIconTintRules.grayscaleValue(255, white, "com.tencent.mm"))
    }

    @Test
    fun sourceLumaIsClampedToByteRange() {
        assertEquals(MonoIconTintRules.grayscaleValue(0, white), MonoIconTintRules.grayscaleValue(-5, white))
        assertEquals(MonoIconTintRules.grayscaleValue(255, white), MonoIconTintRules.grayscaleValue(300, white))
    }

    @Test
    fun grayscaleMaskScalesStrengthBySourceAlpha() {
        // 10×10：两个黑色不透明像素 + 一个半透明白色像素，暗色页面（亮 tint）
        val pixels = IntArray(100)
        pixels[0] = black
        pixels[1] = black
        pixels[2] = 0x33FFFFFF.toInt()
        val mask = requireNotNull(MonoIconTintRules.grayscaleAlphaMask(pixels, white))
        assertEquals(255, mask[0])
        assertEquals(255, mask[1])
        // 白色像素强度 150：150 × 51 / 255 = 30
        assertEquals(30, mask[2])
        assertEquals(0, mask[3])
        assertEquals(3, mask.count { it != 0 })
        assertEquals(100, mask.size)
    }

    @Test
    fun grayscaleMaskInvertsForLightPage() {
        val pixels = IntArray(100)
        pixels[0] = white
        pixels[1] = white
        pixels[2] = black
        pixels[3] = black
        val mask = requireNotNull(MonoIconTintRules.grayscaleAlphaMask(pixels, black))
        // 亮色页面（深 tint）：掩码把映射再反相一次，白色得到 255，黑色为 0 而不输出
        assertEquals(255, mask[0])
        assertEquals(0, mask[2])
        assertEquals(2, mask.count { it != 0 })
    }

    @Test
    fun grayscaleMaskDropsTransparentAndSparseOutput() {
        val pixels = IntArray(100)
        // alpha 不高于 8 的像素不输出
        pixels[0] = 0x08FFFFFF.toInt()
        assertNull(MonoIconTintRules.grayscaleAlphaMask(pixels, white))
        // 只有 1 个可见像素：1% < 2%
        pixels[1] = black
        assertNull(MonoIconTintRules.grayscaleAlphaMask(pixels, white))
        // 2 个可见像素：2%，达到下限
        pixels[2] = black
        assertNotNull(MonoIconTintRules.grayscaleAlphaMask(pixels, white))
    }

    @Test
    fun grayscaleMaskHonoursPackageMapping() {
        val pixels = IntArray(100)
        for (index in 0 until 5) pixels[index] = white
        for (index in 5 until 10) pixels[index] = black
        val fanqie = requireNotNull(
            MonoIconTintRules.grayscaleAlphaMask(pixels, white, MonoIconPackageRules.FANQIE_PACKAGE),
        )
        // 固定映射：白色保持 255，黑色为 0 而不输出
        assertEquals(255, fanqie[0])
        assertEquals(0, fanqie[5])
        assertEquals(5, fanqie.count { it != 0 })
        val fallback = requireNotNull(MonoIconTintRules.grayscaleAlphaMask(pixels, white))
        // 默认映射：白色抬到下限 150，黑色为 255
        assertEquals(150, fallback[0])
        assertEquals(255, fallback[5])
        assertEquals(10, fallback.count { it != 0 })
    }

    @Test
    fun tintUsesTargetRgbAndScalesAlpha() {
        val mask = intArrayOf(0, 8, 255, 128, -1)
        val tinted = MonoIconTintRules.tintMask(mask, 0x80FF0000.toInt())
        assertArrayEquals(
            intArrayOf(0, 0x04FF0000, 0x80FF0000.toInt(), 0x40FF0000, 0),
            tinted,
        )
        // 掩码不被修改
        assertArrayEquals(intArrayOf(0, 8, 255, 128, -1), mask)
        // 目标色 alpha 为 0 时可见像素的 alpha 也为 0，RGB 仍是目标色
        assertArrayEquals(
            intArrayOf(0, 0x00FFFFFF, 0x00FFFFFF, 0x00FFFFFF, 0),
            MonoIconTintRules.tintMask(mask, 0x00FFFFFF),
        )
        // 目标色的 RGB 覆盖掩码位置上的任何原色
        assertArrayEquals(
            intArrayOf(0, 0xFF123456.toInt()),
            MonoIconTintRules.tintMask(intArrayOf(0, 255), 0xFF123456.toInt()),
        )
    }
}
