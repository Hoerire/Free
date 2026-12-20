package io.github.hoerire.free.logic.icon

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.config.StatusIconOption
import io.github.hoerire.free.logic.icon.IconShiftBase
import io.github.hoerire.free.logic.icon.MonoIconCandidate
import io.github.hoerire.free.logic.icon.MonoIconCandidates
import io.github.hoerire.free.logic.icon.MonoIconGeometry
import io.github.hoerire.free.logic.icon.MonoIconGlyphMask
import io.github.hoerire.free.logic.icon.MonoIconInkExtraction
import io.github.hoerire.free.logic.icon.MonoIconLogic
import io.github.hoerire.free.logic.icon.MonoIconMaskShape
import io.github.hoerire.free.logic.icon.MonoIconPackageRules
import io.github.hoerire.free.logic.icon.MonoIconPixelMath
import io.github.hoerire.free.logic.icon.MonoIconSupersampling
import io.github.hoerire.free.logic.icon.MonoIconTintRules
import io.github.hoerire.free.logic.icon.MonoIconViewRules
import io.github.hoerire.free.logic.icon.NetSpeedRules
import io.github.hoerire.free.logic.icon.NotificationIconOverrideGlyph
import io.github.hoerire.free.logic.icon.NotificationIconOverrideGlyphData
import io.github.hoerire.free.logic.icon.NotificationIconOverrideRules
import io.github.hoerire.free.logic.icon.NotificationIconOverrideSelection
import io.github.hoerire.free.logic.icon.NotificationIconOverrideTracedData
import io.github.hoerire.free.logic.icon.NotificationIconPackages
import io.github.hoerire.free.logic.icon.NotificationIconScope
import io.github.hoerire.free.logic.icon.StatusIconPanelPolicy
import io.github.hoerire.free.logic.icon.StatusIconSelection
import io.github.hoerire.free.logic.icon.StatusIconShiftGeometry
import io.github.hoerire.free.logic.icon.StatusIconShiftGeometry.Hole
import io.github.hoerire.free.logic.icon.StatusIconSlotMatch
import io.github.hoerire.free.logic.icon.StatusIconSlotMatch.CaptureBranch
import io.github.hoerire.free.logic.icon.SystemEnhanceHiddenIcons

// ==== 来源：hook/StatusIconCaptureBranchTest.kt ====
/**
 * 隐藏图标捕获分支顺序的纯逻辑回归（不实例化 View / XposedModule）。
 *
 * 根因：WiFi 在 ColorOS 新状态栏管线里是非 Compose 的 SingleBindableStatusBarIconView
 * （或独立 ModernStatusBarWifiView），继承 ModernStatusBarView / FrameLayout，自身不是
 * StatusBarIconView，但类名含「StatusBarIconView」子串，会被 sweep 的通用 slot 分支抢先
 * 命中；真正带 slot 的是内部 dotView。必须把这类绑定包装在通用 slot 分支之前分流到
 * 「自身 slot 失败回退子树 dot」的分支，WiFi 才能随「信号」整组隐藏。
 *
 * 蜂窝 Compose 包装类名不含「StatusBarIconView」（中间隔着 Compose），仍走 Compose 分支；
 * 老 StatusBarIconView / StatIconView 自身 getSlot 可用，均不应被本判定抢走，以免破坏既有隐藏。
 */
class StatusIconCaptureBranchTest {

    @Test
    fun nonComposeWifiWrappersAreRecognized() {
        // 堆叠管线里 WiFi 的实际绘制者（本机 StatusIconContainer index18）
        assertTrue(
            StatusIconSlotMatch.isBindableStatusIconWrapper(
                "com.android.systemui.statusbar.pipeline.shared.ui.view.SingleBindableStatusBarIconView",
            ),
        )
        // 个别配置使用的独立 WiFi 视图（new_status_bar_wifi_group）
        assertTrue(
            StatusIconSlotMatch.isBindableStatusIconWrapper(
                "com.android.systemui.statusbar.pipeline.wifi.ui.view.ModernStatusBarWifiView",
            ),
        )
        assertTrue(
            StatusIconSlotMatch.isBindableStatusIconWrapper(
                "com.oplus.systemui.statusbar.phone.signal.widget.OplusModernStatusBarWifiView",
            ),
        )
        // AOSP 命名的绑定基类（ColorOS 15/16 兼容）
        assertTrue(
            StatusIconSlotMatch.isBindableStatusIconWrapper(
                "com.android.systemui.statusbar.pipeline.shared.ui.view.BindableStatusBarIconView",
            ),
        )
    }

    @Test
    fun composeCellularWrappersStayOnComposeBranch() {
        // 蜂窝 Compose 包装不能被本判定抢走，否则改变其既有 nestedSlotKey 归属路径
        assertFalse(
            StatusIconSlotMatch.isBindableStatusIconWrapper(
                "com.android.systemui.statusbar.pipeline.shared.ui.view.SingleBindableStatusBarComposeIconView",
            ),
        )
        assertFalse(
            StatusIconSlotMatch.isBindableStatusIconWrapper(
                "com.oplus.systemui.statusbar.pipeline.shared.ui.view.OplusSingleBindableStatusBarComposeIconView",
            ),
        )
    }

    @Test
    fun legacySlotAndIndependentViewsUnaffected() {
        // 老 slot 图标自身 getSlot 可用，仍走通用 slot 分支
        assertFalse(
            StatusIconSlotMatch.isBindableStatusIconWrapper(
                "com.android.systemui.statusbar.StatusBarIconView",
            ),
        )
        assertFalse(
            StatusIconSlotMatch.isBindableStatusIconWrapper(
                "com.oplus.systemui.statusbar.phone.dynamic.icon.OplusStatusBarIconView",
            ),
        )
        // StatIconView 包装走自己的分支（slotOf ?: nestedSlotKey）
        assertFalse(
            StatusIconSlotMatch.isBindableStatusIconWrapper("com.oplus.systemui.statusbar.widget.StatIconView"),
        )
        // 时钟 / 网速独立视图不受影响
        assertFalse(
            StatusIconSlotMatch.isBindableStatusIconWrapper("com.android.systemui.statusbar.phone.StatClock"),
        )
        assertFalse(
            StatusIconSlotMatch.isBindableStatusIconWrapper("com.oplus.systemui.statusbar.widget.NetworkSpeedView"),
        )
    }
}

// ==== 来源：logic/IconShiftBaseTest.kt ====
class IconShiftBaseTest {
    @Test
    fun firstSightUsesCurrentAsBase() {
        assertEquals(12f, IconShiftBase.resolve(12f, null, null), 0.001f)
    }

    @Test
    fun ourOwnShiftDoesNotBecomeTheNextBase() {
        // 上一轮基准 0、写入 86；宿主没动，读到 86 仍应把基准保持为 0。
        assertEquals(0f, IconShiftBase.resolve(86f, 86f, 0f), 0.001f)
    }

    @Test
    fun hostResetAdoptsCurrent() {
        // 宿主把 translationX 写回 0（动画收尾），基准跟着回到 0。
        assertEquals(0f, IconShiftBase.resolve(0f, 86f, 40f), 0.001f)
    }

    @Test
    fun hostOwnTranslationBecomesNewBase() {
        // 宿主自己给了 3（例如入场动画），采用它。
        assertEquals(3f, IconShiftBase.resolve(3f, 86f, 0f), 0.001f)
    }

    @Test
    fun subPixelDifferenceStaysOnStoredBase() {
        assertEquals(0f, IconShiftBase.resolve(86.3f, 86f, 0f), 0.001f)
    }
}

// ==== 来源：logic/MonoIconCandidatesTest.kt ====
/**
 * 图标候选选择顺序的纯逻辑回归：线稿候选只在允许时出现；白底分割与任意底色分割
 * 只在图标带底板（覆盖率达到 70%）时出现；负片、区域生长、亮度映射始终在列且顺序固定。
 */
class MonoIconCandidatesTest {

    private val plateInk = MonoIconCandidate.PLATE_INK
    private val negative = MonoIconCandidate.NEGATIVE_PLATE
    private val flatLight = MonoIconCandidate.FLAT_LIGHT_BASE
    private val glyph = MonoIconCandidate.GLYPH
    private val flatAny = MonoIconCandidate.FLAT_ANY_BASE
    private val stencil = MonoIconCandidate.STENCIL

    @Test
    fun fullOrderForPlateIconWithPlateInkAllowed() {
        assertEquals(
            listOf(plateInk, negative, flatLight, glyph, flatAny, stencil),
            MonoIconCandidates.defaultOrder(coveragePercent = 100, plateInkAllowed = true),
        )
    }

    @Test
    fun plateInkIsSkippedWhenNotAllowed() {
        assertEquals(
            listOf(negative, flatLight, glyph, flatAny, stencil),
            MonoIconCandidates.defaultOrder(coveragePercent = 100, plateInkAllowed = false),
        )
    }

    @Test
    fun flatCandidatesNeedGlyphCoverage() {
        // 覆盖率低于 70%：图标是透明底图案，不做底板分割
        assertEquals(
            listOf(negative, glyph, stencil),
            MonoIconCandidates.defaultOrder(coveragePercent = 69, plateInkAllowed = false),
        )
        // 覆盖率恰为 70% 即视为带底板
        assertEquals(
            listOf(negative, flatLight, glyph, flatAny, stencil),
            MonoIconCandidates.defaultOrder(coveragePercent = 70, plateInkAllowed = false),
        )
    }

    @Test
    fun negativeAndStencilKeepTheirPositions() {
        val order = MonoIconCandidates.defaultOrder(coveragePercent = 100, plateInkAllowed = true)
        // 负片必须先于两种底板分割与区域生长，否则整块底板会被当成图案
        assertTrue(order.indexOf(negative) < order.indexOf(flatLight))
        assertTrue(order.indexOf(negative) < order.indexOf(glyph))
        // 任意底色分割排在区域生长之后、亮度映射之前
        assertTrue(order.indexOf(glyph) < order.indexOf(flatAny))
        assertTrue(order.indexOf(flatAny) < order.indexOf(stencil))
    }

    @Test
    fun onlyMeituanIsForcedToGrayscale() {
        assertEquals(setOf(MonoIconLogic.MEITUAN_PACKAGE), MonoIconCandidates.FORCE_GRAYSCALE_PACKAGES)
        assertFalse(MonoIconLogic.QQ_PACKAGE in MonoIconCandidates.FORCE_GRAYSCALE_PACKAGES)
    }
}

// ==== 来源：logic/MonoIconGeometryTest.kt ====
/**
 * 通知图标尺寸与缩放计算的纯逻辑回归：
 * 1. 包围盒按各自的 alpha 口径统计，墨迹长边与可见占比的判定边界；
 * 2. 等比铺满画布：按高度对齐、宽度不超过画布、图形居中；
 * 3. 状态栏通知图标的画布与目标高度随系统绘制尺寸和缩放系数换算，并限定在合法范围；
 * 4. 息屏显示的图标尺寸与下采样方案的口径。
 */
class MonoIconGeometryTest {

    @Test
    fun boundsRespectAlphaThresholds() {
        val width = 6
        val pixels = IntArray(width * width)
        pixels[2 * width + 3] = 0xFF000000.toInt()
        pixels[4 * width + 1] = 0xFF000000.toInt()
        pixels[0] = (25 shl 24) or 0x123456
        // alpha 为 24 的像素不算墨迹，alpha 为 25 的像素算
        pixels[1] = (24 shl 24)
        val ink = MonoIconGeometry.argbBounds(pixels, width, width, MonoIconGeometry.INK_ALPHA)
        assertNotNull(ink)
        assertEquals(0, ink!!.left)
        assertEquals(0, ink.top)
        assertEquals(3, ink.right)
        assertEquals(4, ink.bottom)
        assertEquals(4, ink.width)
        assertEquals(5, ink.height)
        assertNull(MonoIconGeometry.argbBounds(IntArray(4), 2, 2, MonoIconGeometry.INK_ALPHA))

        val mask = IntArray(width * width)
        mask[8] = 1
        mask[9] = 255
        val maskBounds = MonoIconGeometry.maskBounds(mask, width, width)
        assertNotNull(maskBounds)
        assertEquals(2, maskBounds!!.left)
        assertEquals(3, maskBounds.right)
        assertEquals(1, maskBounds.top)
        assertEquals(1, maskBounds.bottom)
        assertNull(MonoIconGeometry.maskBounds(IntArray(4), 2, 2))
    }

    @Test
    fun inkAndVisiblePercentUseTheirOwnThresholds() {
        val width = 10
        // 一条 alpha 为 25 的横线：对墨迹统计可见（> 24），长边占位图宽度 100%
        val line = IntArray(width * width)
        for (x in 2 until 8) line[5 * width + x] = (25 shl 24)
        assertEquals(6, MonoIconGeometry.inkMaxDimension(line, width, width))
        assertEquals(60, MonoIconGeometry.inkPercent(6, width))
        assertEquals(0, MonoIconGeometry.inkMaxDimension(IntArray(width * width), width, width))
        // 墨迹长边不足位图宽度的 35% 判定为没有抠出主体
        assertTrue(MonoIconGeometry.inkPercent(34, 100) < MonoIconGeometry.MIN_INK_PERCENT)
        assertFalse(MonoIconGeometry.inkPercent(35, 100) < MonoIconGeometry.MIN_INK_PERCENT)

        // 100 个像素里只有 1 个 alpha 为 9 的像素：可见占比 1%，算有可见墨迹
        val sparse = IntArray(100)
        sparse[0] = (9 shl 24)
        assertEquals(1, MonoIconGeometry.visiblePercent(sparse))
        assertTrue(MonoIconGeometry.hasVisiblePixels(sparse))
        assertTrue(MonoIconGeometry.hasAnyVisiblePixel(sparse))
        // alpha 为 8 的像素不计入可见
        val faint = IntArray(100)
        faint[0] = (8 shl 24)
        assertFalse(MonoIconGeometry.hasVisiblePixels(faint))
        assertFalse(MonoIconGeometry.hasAnyVisiblePixel(faint))
        assertFalse(MonoIconGeometry.hasVisiblePixels(IntArray(0)))
        assertEquals(0, MonoIconGeometry.visiblePercent(IntArray(0)))
    }

    @Test
    fun fitAlignsSquareGlyphToHeightAndCentersIt() {
        val plan = MonoIconGeometry.planFit(boxWidth = 50, boxHeight = 50, canvas = 100, targetHeight = 0)
        // 没有目标高度：按画布的 78% 自适应
        assertEquals(78f, plan.drawWidth, 0.001f)
        assertEquals(78f, plan.drawHeight, 0.001f)
        assertEquals(11f, plan.offsetX, 0.001f)
        assertEquals(11f, plan.offsetY, 0.001f)
    }

    @Test
    fun fitLimitsWideGlyphByCanvasWidth() {
        val plan = MonoIconGeometry.planFit(boxWidth = 200, boxHeight = 50, canvas = 100, targetHeight = 0)
        // 高度方向想放大到 78%，但宽度已顶到画布 100%，按宽度等比缩小
        assertEquals(100f, plan.drawWidth, 0.001f)
        assertEquals(25f, plan.drawHeight, 0.001f)
        assertEquals(0f, plan.offsetX, 0.001f)
        assertEquals(37.5f, plan.offsetY, 0.001f)
    }

    @Test
    fun fitUsesTargetHeightWhenGiven() {
        val plan = MonoIconGeometry.planFit(boxWidth = 100, boxHeight = 100, canvas = 100, targetHeight = 50)
        assertEquals(50f, plan.drawWidth, 0.001f)
        assertEquals(50f, plan.drawHeight, 0.001f)
        assertEquals(25f, plan.offsetX, 0.001f)
        assertEquals(25f, plan.offsetY, 0.001f)
    }

    @Test
    fun viewCanvasFollowsSystemDrawingSizeAndScale() {
        // 缩放系数为 1：画布等于系统的图标绘制尺寸
        assertEquals(70, MonoIconGeometry.viewCanvasPx(70, 1f))
        // 图标缩小到一半：画布放大一倍，落屏后仍是绘制尺寸
        assertEquals(140, MonoIconGeometry.viewCanvasPx(70, 0.5f))
        // 缩放系数过小或过大时按边界值参与换算，结果限定在 24..320
        assertEquals(320, MonoIconGeometry.viewCanvasPx(70, 0f))
        assertEquals(24, MonoIconGeometry.viewCanvasPx(70, 10f))
        assertEquals(24, MonoIconGeometry.viewCanvasPx(4, 1f))
    }

    @Test
    fun viewTargetHeightIsClampedToCanvas() {
        assertEquals(60, MonoIconGeometry.viewTargetHeightPx(70, 60))
        assertEquals(70, MonoIconGeometry.viewTargetHeightPx(200, 70))
        assertEquals(8, MonoIconGeometry.viewTargetHeightPx(4, 70))
    }

    @Test
    fun invalidIconScaleFallsBackToOne() {
        assertEquals(1f, MonoIconGeometry.validIconScale(null), 0f)
        assertEquals(1f, MonoIconGeometry.validIconScale(0.005f), 0f)
        assertEquals(1f, MonoIconGeometry.validIconScale(Float.NaN), 0f)
        assertEquals(1f, MonoIconGeometry.validIconScale(Float.POSITIVE_INFINITY), 0f)
        assertEquals(0.5f, MonoIconGeometry.validIconScale(0.5f), 0f)
    }

    @Test
    fun aodIconSizePrefersValidFieldThenDensityFallback() {
        // 字段缺失：按 16dp 与屏幕密度换算
        assertEquals(40, MonoIconGeometry.aodIconSizePx(2.5f, null))
        // 字段在 8..512 内：直接使用
        assertEquals(20, MonoIconGeometry.aodIconSizePx(2.5f, 20))
        // 字段越界：退回密度换算
        assertEquals(40, MonoIconGeometry.aodIconSizePx(2.5f, 4))
        assertEquals(40, MonoIconGeometry.aodIconSizePx(2.5f, 600))
        // 低密度下换算结果过小时抬到下限
        assertEquals(8, MonoIconGeometry.aodIconSizePx(0.1f, null))
    }

    @Test
    fun downsampleFiltersOnlyExactSupersampledSize() {
        // 恰好是「目标画布 × 3」：做方框下采样
        val boxed = MonoIconGeometry.planDownsample(width = 210, height = 210, targetCanvas = 70, factor = 3)
        assertTrue(boxed.boxFilter)
        assertEquals(70, boxed.width)
        assertEquals(70, boxed.height)
        // 已经是目标尺寸、尺寸不匹配或倍数为 1：保持原尺寸
        val asIs = MonoIconGeometry.planDownsample(width = 70, height = 70, targetCanvas = 70, factor = 3)
        assertFalse(asIs.boxFilter)
        assertEquals(70, asIs.width)
        assertEquals(70, asIs.height)
        val mismatch = MonoIconGeometry.planDownsample(width = 100, height = 70, targetCanvas = 70, factor = 3)
        assertFalse(mismatch.boxFilter)
        assertEquals(100, mismatch.width)
        assertEquals(70, mismatch.height)
        val single = MonoIconGeometry.planDownsample(width = 70, height = 70, targetCanvas = 70, factor = 1)
        assertFalse(single.boxFilter)
    }
}

// ==== 来源：logic/MonoIconGlyphMaskTest.kt ====
/**
 * 区域生长去底的纯逻辑回归：
 * 1. 透明底图案直接沿用原始 alpha；
 * 2. 带底板的图标只保留被底板围住的图案：底板清透明，与底板同色的内部孔打透明，
 *    底板上的孤立杂点当碎点清掉；
 * 3. 填孔只填被图案围住的孔，已清掉的碎点不会被填回；
 * 4. 抠不出足够墨迹时返回 null，由调用方走后续候选；
 * 5. 底板调色板按覆盖 95% 取色；色差与覆盖率的口径。
 */
class MonoIconGlyphMaskTest {

    private val size = 12
    private val plate = 0xFFFF4040.toInt()
    private val ink = 0xFF2040FF.toInt()

    /** size×size 的红色底板，中间 4×4 蓝色图案；[overrides] 为「横坐标、纵坐标、颜色」。 */
    private fun plateWithGlyph(vararg overrides: Triple<Int, Int, Int>): IntArray {
        val pixels = IntArray(size * size) { plate }
        for (y in 4..7) {
            for (x in 4..7) {
                pixels[y * size + x] = ink
            }
        }
        for ((x, y, color) in overrides) {
            pixels[y * size + x] = color
        }
        return pixels
    }

    @Test
    fun transparentGlyphKeepsRawAlpha() {
        val width = 4
        val height = 4
        val pixels = IntArray(width * height)
        pixels[0] = 0xFF000000.toInt()
        pixels[5] = 0x80000000.toInt()
        pixels[15] = 0xFF112233.toInt()
        val mask = MonoIconGlyphMask.glyphMask(pixels, width, height)
        assertNotNull(mask)
        assertEquals(255, mask!![0])
        assertEquals(128, mask[5])
        assertEquals(255, mask[15])
        assertEquals(0, mask[1])
        assertEquals(0, mask[14])
    }

    @Test
    fun plateIsRemovedAndEnclosedGlyphIsKept() {
        // (5,5) 换回底板色：被图案围住的孔；(2,9) 是底板上的孤立杂点。
        val pixels = plateWithGlyph(Triple(5, 5, plate), Triple(2, 9, 0xFF20FF40.toInt()))
        val mask = MonoIconGlyphMask.glyphMask(pixels, size, size)
        assertNotNull(mask)
        var kept = 0
        for (y in 4..7) {
            for (x in 4..7) {
                val value = mask!![y * size + x]
                if (x == 5 && y == 5) {
                    // 与底板同色的内部孔：打透明
                    assertEquals(0, value)
                } else {
                    assertEquals(255, value)
                    kept++
                }
            }
        }
        assertEquals(15, kept)
        // 底板与碎点全部透明
        assertEquals(0, mask!![9 * size + 2])
        assertEquals(0, mask[0])
        assertEquals(0, mask[size * size - 1])
    }

    @Test
    fun fillHolesOnlyFillsHoleEnclosedByGlyph() {
        val pixels = plateWithGlyph(Triple(5, 5, plate), Triple(2, 9, 0xFF20FF40.toInt()))
        val mask = MonoIconGlyphMask.glyphMask(pixels, size, size, fillHoles = true)
        assertNotNull(mask)
        // 被图案围住的孔填实
        assertEquals(255, mask!![5 * size + 5])
        // 已清掉的碎点与画布边缘连通，保持透明
        assertEquals(0, mask[9 * size + 2])
        assertEquals(0, mask[0])
    }

    @Test
    fun returnsNullWhenNothingIsExtracted() {
        val plateOnly = IntArray(size * size) { plate }
        assertNull(MonoIconGlyphMask.glyphMask(plateOnly, size, size))
        assertNull(MonoIconGlyphMask.glyphMask(plateOnly, 0, size))
    }

    @Test
    fun paletteCoversBackgroundUpToNinetyFivePercent() {
        val colorA = 0xFF102030.toInt()
        val colorB = 0xFF200000.toInt()
        fun background(countA: Int, countB: Int): Pair<IntArray, BooleanArray> {
            val pixels = IntArray(countA + countB) { index -> if (index < countA) colorA else colorB }
            return pixels to BooleanArray(countA + countB) { true }
        }
        // 占 95% 的主色已经达标，不再取次要颜色
        val (enough, enoughFlags) = background(95, 5)
        assertEquals(listOf(colorA), MonoIconGlyphMask.backgroundPalette(enough, enoughFlags))
        // 主色只占 94% 时要继续取次要颜色
        val (short, shortFlags) = background(94, 6)
        assertEquals(listOf(colorA, colorB), MonoIconGlyphMask.backgroundPalette(short, shortFlags))
        // 没有背景像素时没有调色板
        assertTrue(MonoIconGlyphMask.backgroundPalette(short, BooleanArray(100)).isEmpty())
    }

    @Test
    fun colorDistanceIsLargestChannelDifference() {
        assertEquals(0, MonoIconGlyphMask.colorDistance(0xFF101010.toInt(), 0xFF101010.toInt()))
        assertEquals(255, MonoIconGlyphMask.colorDistance(0xFFFF0000.toInt(), 0xFF0000FF.toInt()))
        assertEquals(16, MonoIconGlyphMask.colorDistance(0xFF102030.toInt(), 0xFF203040.toInt()))
    }

    @Test
    fun coveragePercentCountsFullyOpaquePixelsOnly() {
        assertEquals(0, MonoIconGlyphMask.coveragePercent(IntArray(0)))
        val pixels = IntArray(10)
        for (index in 0 until 5) pixels[index] = 0xFF000000.toInt()
        for (index in 5 until 10) pixels[index] = 0xF9000000.toInt()
        assertEquals(50, MonoIconGlyphMask.coveragePercent(pixels))
    }
}

// ==== 来源：logic/MonoIconInkExtractionTest.kt ====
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

// ==== 来源：logic/MonoIconLogicEntryTest.kt ====
/**
 * 取图入口的转发回归：
 * 1. 入口的常量与各实现对象的常量取值一致；
 * 2. 入口的属性直接返回实现对象的同一个实例；
 * 3. 入口函数与实现函数的返回一致，原地修改的函数返回同一个数组；
 * 4. 入口对外的函数名集合保持不变。
 */
class MonoIconLogicEntryTest {

    private val black = 0xFF000000.toInt()
    private val white = 0xFFFFFFFF.toInt()

    @Test
    fun constantsForwardToTheirOwners() {
        assertEquals(MonoIconPixelMath.TRANSPARENT_ALPHA, MonoIconLogic.TRANSPARENT_ALPHA)
        assertEquals(MonoIconPixelMath.LIGHT_TARGET_LUMA, MonoIconLogic.LIGHT_TARGET_LUMA)
        assertEquals(MonoIconMaskShape.HOLE_FILL_ALPHA, MonoIconLogic.HOLE_FILL_ALPHA)
        assertEquals(MonoIconMaskShape.GLYPH_COVERAGE_PERCENT, MonoIconLogic.GLYPH_COVERAGE_PERCENT)
        assertEquals(MonoIconMaskShape.SOLID_GLYPH_PERCENT, MonoIconLogic.SOLID_GLYPH_PERCENT)
        assertEquals(
            MonoIconMaskShape.BACKDROP_PLATE_MIN_SPAN_PERCENT,
            MonoIconLogic.BACKDROP_PLATE_MIN_SPAN_PERCENT,
        )
        assertEquals(
            MonoIconMaskShape.NEGATIVE_PLATE_MIN_SPAN_PERCENT,
            MonoIconLogic.NEGATIVE_PLATE_MIN_SPAN_PERCENT,
        )
        assertEquals(
            MonoIconMaskShape.NEGATIVE_PLATE_MIN_HOLE_PERCENT,
            MonoIconLogic.NEGATIVE_PLATE_MIN_HOLE_PERCENT,
        )
        assertEquals(MonoIconTintRules.GRAYSCALE_DARK_FLOOR, MonoIconLogic.GRAYSCALE_DARK_FLOOR)
        assertEquals(MonoIconSupersampling.SUPERSAMPLE, MonoIconLogic.SUPERSAMPLE)
        assertEquals(MonoIconPackageRules.QQ_PACKAGE, MonoIconLogic.QQ_PACKAGE)
        assertEquals(MonoIconPackageRules.DOUBAO_PACKAGE, MonoIconLogic.DOUBAO_PACKAGE)
        assertEquals(MonoIconPackageRules.FANQIE_PACKAGE, MonoIconLogic.FANQIE_PACKAGE)
        assertEquals(MonoIconPackageRules.MEITUAN_PACKAGE, MonoIconLogic.MEITUAN_PACKAGE)
        assertEquals(MonoIconPackageRules.DOUBAO_LOGO_RESOURCE, MonoIconLogic.DOUBAO_LOGO_RESOURCE)
        assertEquals(MonoIconPackageRules.ANDROID_PACKAGE, MonoIconLogic.ANDROID_PACKAGE)
        assertEquals(MonoIconPackageRules.SHELL_PACKAGE, MonoIconLogic.SHELL_PACKAGE)
        assertEquals(MonoIconPackageRules.SYSTEMUI_PACKAGE, MonoIconLogic.SYSTEMUI_PACKAGE)
    }

    @Test
    fun packageTablesAreTheSameInstances() {
        assertSame(MonoIconPackageRules.PROVIDED_LOGO_RESOURCES, MonoIconLogic.PROVIDED_LOGO_RESOURCES)
        assertSame(MonoIconPackageRules.GAME_LOGO_PACKAGES, MonoIconLogic.GAME_LOGO_PACKAGES)
        assertSame(MonoIconPackageRules.HAND_DRAWN_PACKAGES, MonoIconLogic.HAND_DRAWN_PACKAGES)
        assertSame(MonoIconPackageRules.ADAPTED_PACKAGES, MonoIconLogic.ADAPTED_PACKAGES)
    }

    @Test
    fun functionsMatchTheirImplementations() {
        assertEquals(MonoIconPixelMath.lumaOf(white), MonoIconLogic.lumaOf(white))
        assertEquals(MonoIconPixelMath.targetLuma(black), MonoIconLogic.targetLuma(black))
        assertEquals(MonoIconPixelMath.isLightTarget(white), MonoIconLogic.isLightTarget(white))
        assertEquals(
            MonoIconTintRules.grayscaleValue(100, white),
            MonoIconLogic.grayscaleValue(100, white),
        )
        assertEquals(
            MonoIconPackageRules.shouldFillEnclosedHoles(white, MonoIconPackageRules.QQ_PACKAGE),
            MonoIconLogic.shouldFillEnclosedHoles(white, MonoIconLogic.QQ_PACKAGE),
        )
        assertTrue(MonoIconLogic.allowsPlateInkExtraction("com.example.app"))
        assertTrue(MonoIconLogic.usesNotificationIconSource("android", isSystemPackage = false))
        assertTrue(MonoIconLogic.usesProvidedGameLogo("com.tencent.lolm"))
        assertEquals("honor_of_kings_notification_logo", MonoIconLogic.gameLogoResourceName("com.tencent.tmgp.sgame"))
        // 原地修改的函数返回同一个数组
        val mask = intArrayOf(255, 255, 255, 255, 0, 255, 255, 255, 255)
        assertSame(mask, MonoIconLogic.fillEnclosedTransparent(mask, 3, 3))
        assertEquals(255, mask[4])
        assertSame(mask, MonoIconLogic.downsamplePremultiplied(mask, 3, 1, 1))
        assertArrayEquals(
            MonoIconTintRules.tintMask(mask, 0x80FF0000.toInt()),
            MonoIconLogic.tintMask(mask, 0x80FF0000.toInt()),
        )
        assertEquals(
            MonoIconSupersampling.planMonoIconSurface(70, 52),
            MonoIconLogic.planMonoIconSurface(70, 52),
        )
        // bboxFillPercent 读的是 ARGB 像素的高 8 位
        assertEquals(100, MonoIconLogic.bboxFillPercent(IntArray(4) { white }, 2, 2))
        assertTrue(MonoIconLogic.isBackdropPlatePixels(IntArray(100) { white }, 10, 10))
        assertNull(MonoIconLogic.extractStencilMask(IntArray(4), 2, 2))
        assertNull(MonoIconLogic.extractNegativePlateGlyph(IntArray(4), 2, 2))
        assertNull(MonoIconLogic.doubaoDetailMask(IntArray(4), 2, 2, white))
        assertNull(MonoIconLogic.extractPlateInkMask(IntArray(4), 2, 2))
        assertNull(MonoIconLogic.extractFlatBackgroundMask(IntArray(4), 2, 2))
        // 全透明输入属于透明底图案：返回等长的零掩码
        assertEquals(4, MonoIconLogic.transparentGlyphMask(IntArray(4), 2, 2)?.size)
    }

    @Test
    fun entryKeepsItsPublicFunctionSet() {
        val names = MonoIconLogic::class.java.declaredMethods
            .filterNot { it.isSynthetic }
            .map { it.name }
            .filterNot { it.startsWith("get") && it.length > 3 && it[3].isUpperCase() }
            .toSet()
        assertEquals(
            setOf(
                "lumaOf",
                "targetLuma",
                "isLightTarget",
                "isAlwaysSolidSilhouette",
                "usesProvidedDoubaoLogo",
                "usesProvidedGameLogo",
                "gameLogoResourceName",
                "usesOriginalAppIconSilhouette",
                "shouldFillEnclosedHoles",
                "transparentGlyphMask",
                "grayscaleAlphaMask",
                "tintMask",
                "allowsPlateInkExtraction",
                "usesNotificationIconSource",
                "grayscaleValue",
                "fillEnclosedTransparent",
                "doubaoDetailMask",
                "extractPlateInkMask",
                "extractFlatBackgroundMask",
                "extractStencilMask",
                "planMonoIconSurface",
                "bboxFillPercent",
                "isSolidGlyph",
                "isBackdropPlateMask",
                "isBackdropPlatePixels",
                "extractNegativePlateGlyph",
                "downsamplePremultiplied",
            ),
            names,
        )
    }
}

// ==== 来源：logic/MonoIconLogicTest.kt ====
/**
 * 单色通知取图的纯逻辑单测：
 * 1. 内部透明孔只填被外轮廓包住的孔、保留连通边界的外部透明背景；
 * 2. 目标色亮/暗分支（亮色页面既有灰度映射不变）；
 * 3. Tiger 类「不透明亮色底板 + 深色线稿」前景的线稿提取（含完整 108dp 前景低覆盖率）；
 * 4. 常规透明底剪影/白底图标不会被误判成多色底板；
 * 5. 按包名策略：QQ 亮/暗都填孔，番茄 / 豆包 / 其它默认应用亮暗都不填孔，保留原始透明细节；
 * 6. 豆包原应用图标头像细节掩码（去白底 + 圆形裁剪；亮/暗目标同一形状掩码，只换 tint）；
 * 7. 微信（com.tencent.mm）、DSH（app.dsh.mobile）与未知包名走默认应用图标策略，无任何特殊分支；
 * 8. 王者荣耀 / 穿越火线 / 和平精英（含旧包名）/ 火影忍者 / QQ飞车 / 使命召唤 /
 *    地下城与勇士 / 金铲铲之战 / 英雄联盟手游的 PROVIDED_LOGO_RESOURCES 包名与内置
 *    logo 资源名映射，以及 ADAPTED_PACKAGES 总表。
 */
class MonoIconLogicTest {

    private val black = 0xFF000000.toInt()
    private val white = 0xFFFFFFFF.toInt()
    private val tigerYellow = 0xFFF3D823.toInt()
    private val tigerInk = 0xFF040000.toInt()
    private val doubaoBlue = 0xFFA0D2FA.toInt()
    private val doubaoHair = 0xFF140F0A.toInt()
    private val doubaoFace = 0xFFFADCD0.toInt()
    private val doubaoScarf = 0xFF7A141E.toInt()

    @Test
    fun fillsOnlyEnclosedTransparentHoles() {
        val width = 5
        val height = 5
        val mask = intArrayOf(
            0, 0, 0, 0, 0,
            0, 255, 255, 255, 0,
            0, 255, 0, 255, 0,
            0, 255, 255, 255, 0,
            0, 0, 0, 0, 0,
        )
        MonoIconLogic.fillEnclosedTransparent(mask, width, height)
        // 被外轮廓包住的中心孔填实
        assertEquals(255, mask[2 * width + 2])
        // 四边与外部透明背景保持透明
        assertEquals(0, mask[0])
        assertEquals(0, mask[4])
        assertEquals(0, mask[4 * width + 4])
        // 原有不透明环保持不变
        assertEquals(255, mask[1 * width + 1])
        assertEquals(255, mask[3 * width + 3])
    }

    @Test
    fun doesNotFillHoleConnectedToImageBorder() {
        val width = 5
        val height = 5
        val mask = intArrayOf(
            0, 0, 0, 0, 0,
            0, 255, 255, 0, 0,
            0, 255, 0, 0, 0,
            0, 255, 255, 0, 0,
            0, 0, 0, 0, 0,
        )
        MonoIconLogic.fillEnclosedTransparent(mask, width, height)
        // 中心透明格经右侧缺口连到画布边界，不算内部孔，保持透明
        assertEquals(0, mask[2 * width + 2])
        assertEquals(0, mask[2 * width + 3])
        assertEquals(255, mask[1 * width + 1])
    }

    @Test
    fun fillsEnclosedHoleWhenNoTransparentBorderExists() {
        val mask = intArrayOf(
            255, 255, 255,
            255, 0, 255,
            255, 255, 255,
        )
        MonoIconLogic.fillEnclosedTransparent(mask, 3, 3)
        assertEquals(255, mask[4])
    }

    @Test
    fun lightTargetFollowsTargetLumaThreshold() {
        assertTrue(MonoIconLogic.isLightTarget(white))
        assertTrue(MonoIconLogic.isLightTarget(0xFF808080.toInt()))
        assertFalse(MonoIconLogic.isLightTarget(0xFF7F7F7F.toInt()))
        assertFalse(MonoIconLogic.isLightTarget(black))
        assertEquals(255, MonoIconLogic.targetLuma(white))
        assertEquals(0, MonoIconLogic.targetLuma(black))
    }

    @Test
    fun lightPageGrayscaleMappingStaysUnchanged() {
        // 亮色页面（深 tint）：沿用 4.1.22 的反相映射，逐像素不变
        assertEquals(255, MonoIconLogic.grayscaleValue(0, black))
        assertEquals(127, MonoIconLogic.grayscaleValue(128, black))
        assertEquals(0, MonoIconLogic.grayscaleValue(255, black))
    }

    @Test
    fun darkPageGrayscaleKeepsDarkAndLightSubjectsVisible() {
        // 暗色页面（亮 tint）：深色主体必须映射成亮色（旧逻辑 invert=false 会得到 0）
        assertTrue(MonoIconLogic.grayscaleValue(0, white) >= 128)
        assertEquals(255, MonoIconLogic.grayscaleValue(0, white))
        // 浅色笔画也不会被压成黑色而消失在深底上
        assertTrue(MonoIconLogic.grayscaleValue(255, white) >= 128)
        assertEquals(MonoIconLogic.GRAYSCALE_DARK_FLOOR, MonoIconLogic.grayscaleValue(255, white))
    }

    @Test
    fun extractsTigerPlateInkAndDropsYellowBase() {
        val size = 16
        val pixels = IntArray(size * size) { 0 }
        val center = size / 2
        for (y in 0 until size) {
            for (x in 0 until size) {
                val dx = x - center
                val dy = y - center
                if (dx * dx + dy * dy <= 36) pixels[y * size + x] = tigerYellow
            }
        }
        for (x in 4 until 12) pixels[center * size + x] = tigerInk
        for (y in 4 until 12) pixels[y * size + center] = tigerInk

        val detected = MonoIconLogic.extractPlateInkMask(pixels, size, size)
        assertNotNull(detected)
        val mask = detected!!
        // 黑色线稿保留为高 alpha
        assertTrue(mask[center * size + center] > 200)
        assertTrue(mask[center * size + 4] > 200)
        assertTrue(mask[4 * size + center] > 200)
        // 黄色圆盘变透明
        assertEquals(0, mask[5 * size + 5])
        // 外部透明区域保持透明
        assertEquals(0, mask[0])
    }

    @Test
    fun rejectsUniformOpaqueColourDisc() {
        val size = 16
        val pixels = IntArray(size * size) { 0 }
        val center = size / 2
        for (y in 0 until size) {
            for (x in 0 until size) {
                val dx = x - center
                val dy = y - center
                if (dx * dx + dy * dy <= 49) pixels[y * size + x] = tigerYellow
            }
        }
        assertNull(MonoIconLogic.extractPlateInkMask(pixels, size, size))
    }

    @Test
    fun rejectsWhiteBackgroundIconSoExistingLightPathIsUntouched() {
        val size = 16
        val pixels = IntArray(size * size) { white }
        for (x in 3 until 13) pixels[8 * size + x] = black
        for (y in 3 until 13) pixels[y * size + 8] = black
        // 纯白底板（无彩度）继续走 flatBackgroundMask，不进入这块独立分支
        assertNull(MonoIconLogic.extractPlateInkMask(pixels, size, size))
    }

    @Test
    fun rejectsLowCoverageAlphaSilhouette() {
        val size = 16
        val pixels = IntArray(size * size) { 0 }
        for (y in 6 until 10) {
            for (x in 2 until 14) pixels[y * size + x] = white
        }
        assertNull(MonoIconLogic.extractPlateInkMask(pixels, size, size))
    }

    @Test
    fun qqFillsEnclosedHolesOnBothLightAndDarkTargets() {
        val qq = MonoIconLogic.QQ_PACKAGE
        assertTrue(MonoIconLogic.isAlwaysSolidSilhouette(qq))
        // 亮色页面（深 tint，targetLuma < 128）也要填实内部孔
        assertTrue(MonoIconLogic.shouldFillEnclosedHoles(black, qq))
        // 暗色页面（亮 tint，targetLuma >= 128）同样填实
        assertTrue(MonoIconLogic.shouldFillEnclosedHoles(white, qq))
        // 通知包名与视图包名任一命中即可
        assertTrue(MonoIconLogic.shouldFillEnclosedHoles(black, "com.example.app", qq))
        // QQ 不走 Tiger 的多色底板线稿新分支
        assertFalse(MonoIconLogic.allowsPlateInkExtraction(qq))
    }

    @Test
    fun fanqieNeverFillsHolesAndKeepsLegacyGrayscale() {
        val fanqie = MonoIconLogic.FANQIE_PACKAGE
        assertFalse(MonoIconLogic.isAlwaysSolidSilhouette(fanqie))
        assertFalse(MonoIconLogic.usesOriginalAppIconSilhouette(fanqie))
        // 亮色与暗色页面都保持原有表现：不填内部孔
        assertFalse(MonoIconLogic.shouldFillEnclosedHoles(black, fanqie))
        assertFalse(MonoIconLogic.shouldFillEnclosedHoles(white, fanqie))
        // 任一包名是番茄都按番茄策略（优先级高于 QQ/豆包）
        assertFalse(MonoIconLogic.shouldFillEnclosedHoles(white, fanqie, MonoIconLogic.QQ_PACKAGE))
        // 跳过 Tiger 新分支
        assertFalse(MonoIconLogic.allowsPlateInkExtraction(fanqie))
        // 灰度保持 4.2 旧映射：亮色页面反相、暗色页面原样，不受暗色抬亮影响
        assertEquals(255, MonoIconLogic.grayscaleValue(0, black, fanqie))
        assertEquals(127, MonoIconLogic.grayscaleValue(128, black, fanqie))
        assertEquals(0, MonoIconLogic.grayscaleValue(0, white, fanqie))
        assertEquals(128, MonoIconLogic.grayscaleValue(128, white, fanqie))
        // 对照：默认应用在暗色页面用新映射抬亮到 >= 128
        assertEquals(255, MonoIconLogic.grayscaleValue(0, white))
    }

    @Test
    fun meituanForceGrayscaleKeepsLegacyFanqieMapping() {
        val meituan = MonoIconLogic.MEITUAN_PACKAGE
        val fanqie = MonoIconLogic.FANQIE_PACKAGE
        assertEquals("com.sankuai.meituan", meituan)
        // 美团只走强制灰度，不占用豆包/游戏/QQ 等其它按包名特殊策略
        assertFalse(MonoIconLogic.isAlwaysSolidSilhouette(meituan))
        assertFalse(MonoIconLogic.usesProvidedDoubaoLogo(meituan))
        assertFalse(MonoIconLogic.usesOriginalAppIconSilhouette(meituan))
        assertFalse(MonoIconLogic.usesProvidedGameLogo(meituan))
        assertNull(MonoIconLogic.gameLogoResourceName(meituan))
        // 默认填孔策略不适用于美团（主链路在进入通用链路前已强制灰度返回）
        assertFalse(MonoIconLogic.shouldFillEnclosedHoles(black, meituan))
        assertFalse(MonoIconLogic.shouldFillEnclosedHoles(white, meituan))
        // 灰度映射与 4.2 番茄旧映射完全一致：亮色页面反相、暗色页面原样
        assertEquals(255, MonoIconLogic.grayscaleValue(0, black, meituan))
        assertEquals(127, MonoIconLogic.grayscaleValue(128, black, meituan))
        assertEquals(0, MonoIconLogic.grayscaleValue(0, white, meituan))
        assertEquals(128, MonoIconLogic.grayscaleValue(128, white, meituan))
        for (luma in 0..255) {
            assertEquals(
                "light luma=$luma",
                MonoIconLogic.grayscaleValue(luma, black, fanqie),
                MonoIconLogic.grayscaleValue(luma, black, meituan),
            )
            assertEquals(
                "dark luma=$luma",
                MonoIconLogic.grayscaleValue(luma, white, fanqie),
                MonoIconLogic.grayscaleValue(luma, white, meituan),
            )
        }
        // 对照：默认应用在暗色页面仍走暗色抬亮新映射
        assertEquals(255, MonoIconLogic.grayscaleValue(0, white))
    }

    @Test
    fun defaultPolicyNeverFillsEnclosedHoles() {
        val other = "com.example.app"
        assertFalse(MonoIconLogic.isAlwaysSolidSilhouette(other))
        assertFalse(MonoIconLogic.usesOriginalAppIconSilhouette(other))
        // 亮色页面（深 tint）与暗色页面（亮 tint）都不填内部孔，保留原始透明细节
        assertFalse(MonoIconLogic.shouldFillEnclosedHoles(black, other))
        assertFalse(MonoIconLogic.shouldFillEnclosedHoles(white, other))
        assertTrue(MonoIconLogic.allowsPlateInkExtraction(other))
    }

    @Test
    fun wechatAndUnknownPackagesUseDefaultAppIconPolicy() {
        // 微信不做任何特殊处理：和普通应用一样走默认应用图标算法；亮/暗页面都不填孔，
        // 保留气泡眼睛等透明镂空细节
        val wechat = "com.tencent.mm"
        assertFalse(MonoIconLogic.isAlwaysSolidSilhouette(wechat))
        assertFalse(MonoIconLogic.usesOriginalAppIconSilhouette(wechat))
        assertFalse(MonoIconLogic.shouldFillEnclosedHoles(black, wechat))
        assertFalse(MonoIconLogic.shouldFillEnclosedHoles(white, wechat))
        assertTrue(MonoIconLogic.allowsPlateInkExtraction(wechat))
        // DSH 同样是默认应用：亮/暗页面都不填孔，保留 logo 镂空细节
        val dsh = "app.dsh.mobile"
        assertFalse(MonoIconLogic.isAlwaysSolidSilhouette(dsh))
        assertFalse(MonoIconLogic.usesOriginalAppIconSilhouette(dsh))
        assertFalse(MonoIconLogic.shouldFillEnclosedHoles(black, dsh))
        assertFalse(MonoIconLogic.shouldFillEnclosedHoles(white, dsh))
        assertTrue(MonoIconLogic.allowsPlateInkExtraction(dsh))
        // 灰度映射也走默认规则
        assertEquals(255, MonoIconLogic.grayscaleValue(0, black, wechat))
        assertTrue(MonoIconLogic.grayscaleValue(0, white, wechat) >= 128)
        assertTrue(MonoIconLogic.grayscaleValue(0, white, dsh) >= 128)
        // 空包名（取不到包名时由调用方兜底气泡）同样按默认判定：亮/暗都不填孔
        assertFalse(MonoIconLogic.shouldFillEnclosedHoles(black, null))
        assertFalse(MonoIconLogic.shouldFillEnclosedHoles(white, null))
        assertTrue(MonoIconLogic.allowsPlateInkExtraction(null))
        assertFalse(MonoIconLogic.isAlwaysSolidSilhouette(null))
        assertFalse(MonoIconLogic.usesOriginalAppIconSilhouette(null))
    }

    @Test
    fun doubaoUsesAvatarDetailAndSkipsLegacyPolicies() {
        val doubao = MonoIconLogic.DOUBAO_PACKAGE
        assertTrue(MonoIconLogic.usesOriginalAppIconSilhouette(doubao))
        // 豆包已改为保留头像细节的专用链路，不再登记为亮/暗都填孔的实心剪影
        assertFalse(MonoIconLogic.isAlwaysSolidSilhouette(doubao))
        // 主路径 doubaoDetailMask 不受影响；回退链路亮/暗页面都不填孔，保留原始透明细节
        assertFalse(MonoIconLogic.shouldFillEnclosedHoles(black, doubao))
        assertFalse(MonoIconLogic.shouldFillEnclosedHoles(white, doubao))
        // 包名冲突时豆包优先于 QQ，避免误填孔
        assertFalse(MonoIconLogic.shouldFillEnclosedHoles(white, doubao, MonoIconLogic.QQ_PACKAGE))
        // 不命中 Tiger 的多色底板线稿分支，避免误截走
        assertFalse(MonoIconLogic.allowsPlateInkExtraction(doubao))
    }

    @Test
    fun doubaoPrefersProvidedLogoResourceOnlyForDoubaoPackage() {
        val doubao = MonoIconLogic.DOUBAO_PACKAGE
        assertTrue(MonoIconLogic.usesProvidedDoubaoLogo(doubao))
        assertFalse(MonoIconLogic.usesProvidedDoubaoLogo(MonoIconLogic.QQ_PACKAGE))
        assertFalse(MonoIconLogic.usesProvidedDoubaoLogo(MonoIconLogic.FANQIE_PACKAGE))
        assertFalse(MonoIconLogic.usesProvidedDoubaoLogo("com.tencent.mm"))
        assertFalse(MonoIconLogic.usesProvidedDoubaoLogo(null))
        assertEquals("doubao_notification_logo", MonoIconLogic.DOUBAO_LOGO_RESOURCE)
        assertTrue(MonoIconLogic.DOUBAO_LOGO_RESOURCE.matches(Regex("[a-z][a-z0-9_]*")))
    }

    @Test
    fun gamePackagesMapToProvidedLogoResources() {
        // 唯一的游戏内置 logo 表：10 个包名（9 款游戏 + 和平精英旧包名）→ 资源名
        val expected =
            linkedMapOf(
                "com.tencent.tmgp.sgame" to "honor_of_kings_notification_logo",
                "com.tencent.tmgp.cf" to "crossfire_notification_logo",
                "com.tencent.tmgp.pubgmhd" to "game_for_peace_notification_logo",
                "com.tencent.tmgp.pubgm" to "game_for_peace_notification_logo",
                "com.tencent.KiHan" to "naruto_notification_logo",
                "com.tencent.tmgp.speedmobile" to "qq_speed_notification_logo",
                "com.tencent.tmgp.cod" to "cod_notification_logo",
                "com.tencent.tmgp.dnf" to "dnf_notification_logo",
                "com.tencent.jkchess" to "golden_spatula_notification_logo",
                "com.tencent.lolm" to "lol_mobile_notification_logo",
            )
        assertEquals(expected, MonoIconLogic.PROVIDED_LOGO_RESOURCES)
        assertEquals(10, MonoIconLogic.PROVIDED_LOGO_RESOURCES.size)
        assertEquals(expected.keys, MonoIconLogic.GAME_LOGO_PACKAGES)
        assertEquals(expected.size, MonoIconLogic.GAME_LOGO_PACKAGES.size)
        // 和平精英新旧包名共用同一张内置 logo
        assertEquals(
            "game_for_peace_notification_logo",
            MonoIconLogic.PROVIDED_LOGO_RESOURCES["com.tencent.tmgp.pubgm"],
        )
        assertEquals(
            MonoIconLogic.PROVIDED_LOGO_RESOURCES["com.tencent.tmgp.pubgmhd"],
            MonoIconLogic.PROVIDED_LOGO_RESOURCES["com.tencent.tmgp.pubgm"],
        )
        for ((pkg, resource) in expected) {
            assertTrue(pkg, MonoIconLogic.usesProvidedGameLogo(pkg))
            assertEquals(resource, MonoIconLogic.gameLogoResourceName(pkg))
            assertTrue(resource.matches(Regex("[a-z][a-z0-9_]*")))
            // 游戏包名不会误触发豆包专用分支
            assertFalse(MonoIconLogic.usesProvidedDoubaoLogo(pkg))
            // 资源不可用回退到通用应用图标链路时，不命中 QQ 填孔或豆包头像专用策略
            assertFalse(MonoIconLogic.isAlwaysSolidSilhouette(pkg))
            assertFalse(MonoIconLogic.usesOriginalAppIconSilhouette(pkg))
            assertFalse(MonoIconLogic.shouldFillEnclosedHoles(black, pkg))
            assertFalse(MonoIconLogic.shouldFillEnclosedHoles(white, pkg))
        }
        // 豆包、QQ、番茄、微信、DSH 与未知/空包名都不走游戏 logo 分支
        val others =
            listOf(
                MonoIconLogic.DOUBAO_PACKAGE,
                MonoIconLogic.QQ_PACKAGE,
                MonoIconLogic.FANQIE_PACKAGE,
                MonoIconLogic.MEITUAN_PACKAGE,
                "com.tencent.mm",
                "app.dsh.mobile",
                "com.example.app",
                "",
                null,
            )
        for (pkg in others) {
            assertFalse(MonoIconLogic.usesProvidedGameLogo(pkg))
            assertNull(MonoIconLogic.gameLogoResourceName(pkg))
        }
    }

    @Test
    fun gameLogoPackagesContainAllNineGamesWithoutNonGameCollisions() {
        val nineGames =
            listOf(
                "com.tencent.tmgp.sgame",
                "com.tencent.tmgp.cf",
                "com.tencent.tmgp.pubgmhd",
                "com.tencent.KiHan",
                "com.tencent.tmgp.speedmobile",
                "com.tencent.tmgp.cod",
                "com.tencent.tmgp.dnf",
                "com.tencent.jkchess",
                "com.tencent.lolm",
            )
        // 9 款游戏 + 和平精英旧包名 = 10 个包名，全部登记在 GAME_LOGO_PACKAGES
        assertTrue(MonoIconLogic.GAME_LOGO_PACKAGES.containsAll(nineGames))
        assertTrue(MonoIconLogic.GAME_LOGO_PACKAGES.contains("com.tencent.tmgp.pubgm"))
        assertEquals(10, MonoIconLogic.GAME_LOGO_PACKAGES.size)
        for (pkg in nineGames) {
            assertTrue(pkg, MonoIconLogic.usesProvidedGameLogo(pkg))
            val resource = MonoIconLogic.gameLogoResourceName(pkg)
            assertNotNull(pkg, resource)
            assertTrue(resource!!.matches(Regex("[a-z][a-z0-9_]*")))
        }
        // 9 款游戏各自映射到明确的内置资源，互不混用
        val expectedResources =
            mapOf(
                "com.tencent.tmgp.sgame" to "honor_of_kings_notification_logo",
                "com.tencent.tmgp.cf" to "crossfire_notification_logo",
                "com.tencent.tmgp.pubgmhd" to "game_for_peace_notification_logo",
                "com.tencent.KiHan" to "naruto_notification_logo",
                "com.tencent.tmgp.speedmobile" to "qq_speed_notification_logo",
                "com.tencent.tmgp.cod" to "cod_notification_logo",
                "com.tencent.tmgp.dnf" to "dnf_notification_logo",
                "com.tencent.jkchess" to "golden_spatula_notification_logo",
                "com.tencent.lolm" to "lol_mobile_notification_logo",
            )
        for ((pkg, resource) in expectedResources) {
            assertEquals(pkg, resource, MonoIconLogic.gameLogoResourceName(pkg))
            assertEquals(resource, MonoIconLogic.PROVIDED_LOGO_RESOURCES[pkg])
        }
        assertEquals(9, expectedResources.values.toSet().size)
        // 豆包 / QQ / 番茄 / 美团 / 微信 / DSH / 未知包名不会命中游戏 logo 分支
        val nonGame =
            listOf(
                MonoIconLogic.DOUBAO_PACKAGE,
                MonoIconLogic.QQ_PACKAGE,
                MonoIconLogic.FANQIE_PACKAGE,
                MonoIconLogic.MEITUAN_PACKAGE,
                "com.tencent.mm",
                "app.dsh.mobile",
                "com.example.unknown",
                "com.tencent.tmgp.pubg",
                "",
                null,
            )
        for (pkg in nonGame) {
            assertFalse(pkg ?: "null", MonoIconLogic.usesProvidedGameLogo(pkg))
            assertNull(MonoIconLogic.gameLogoResourceName(pkg))
        }
    }

    @Test
    fun adaptedPackagesCoverSpecialPoliciesGamesAndHandDrawnPackages() {
        // 总表 = QQ / 豆包 / 番茄 / 美团四个特殊策略包名 + 全部内置 logo 游戏包名 + 手绘/描摹/软件更新包名
        val special =
            setOf(
                "com.tencent.mobileqq",
                "com.larus.nova",
                "com.dragon.read",
                "com.sankuai.meituan",
            )
        assertEquals(
            setOf(
                MonoIconLogic.QQ_PACKAGE,
                MonoIconLogic.DOUBAO_PACKAGE,
                MonoIconLogic.FANQIE_PACKAGE,
                MonoIconLogic.MEITUAN_PACKAGE,
            ),
            special,
        )
        val handDrawn =
            setOf(
                // 短信
                "com.android.mms",
                "com.android.messaging",
                "com.google.android.apps.messaging",
                // 一加社区
                "com.oneplus.member",
                "com.oneplus.community",
                // CC 加速器
                "cn.ccspeed.hw",
                // 应用商店
                "com.heytap.market",
                "com.oppo.market",
                // 时钟
                "com.coloros.alarmclock",
                "com.oplus.alarmclock",
                "com.android.deskclock",
                "com.google.android.deskclock",
                // 淘宝
                "com.taobao.taobao",
                // 百度网盘
                "com.baidu.netdisk",
                // 相册
                "com.coloros.gallery3d",
                // 天气
                "com.coloros.weather2",
                "com.coloros.weather",
                "com.oplus.weather",
                // 安全隐私（权限管理）
                "com.oplus.securitypermission",
                "com.coloros.securitypermission",
                // 软件更新
                "com.oplus.ota",
                "com.oplus.romupdate",
                "com.oplus.cota",
                // 描摹字形
                "com.jingdong.app.mall",
                "com.sankuai.meituan.takeoutnew",
                "com.eg.android.AlipayGphone",
                "com.finshell.wallet",
                "com.ct.client",
                // 拼多多（写死包名手绘/描摹字形）
                "com.xunmeng.pinduoduo",
                // 闲鱼（「闲鱼」两个字的字形）
                "com.taobao.idlefish",
                // Nano（logo 里那个斜切口的「R」）
                "com.nanocloud",
            )
        assertEquals(31, handDrawn.size)
        assertEquals(handDrawn, MonoIconLogic.HAND_DRAWN_PACKAGES)
        val gamePackages = MonoIconLogic.PROVIDED_LOGO_RESOURCES.keys
        assertEquals(10, gamePackages.size)
        val expected = special + gamePackages + handDrawn
        assertEquals(45, expected.size)
        assertEquals(expected, MonoIconLogic.ADAPTED_PACKAGES)
        assertEquals(45, MonoIconLogic.ADAPTED_PACKAGES.size)
        // 三张子表互不重叠
        assertTrue((special intersect gamePackages).isEmpty())
        assertTrue((special intersect handDrawn).isEmpty())
        assertTrue((gamePackages intersect handDrawn).isEmpty())
        // 特殊策略包名不占用游戏内置 logo 表
        for (pkg in special) {
            assertFalse(pkg, MonoIconLogic.PROVIDED_LOGO_RESOURCES.containsKey(pkg))
            assertFalse(pkg, MonoIconLogic.GAME_LOGO_PACKAGES.contains(pkg))
        }
        // 未适配的 Scene、微信、DSH、未知包名不在总表/手绘表内
        val notAdapted =
            listOf(
                "com.omarea.vtools",
                "com.tencent.mm",
                "app.dsh.mobile",
                "com.example.app",
                "com.tencent.tmgp.pubg",
                "",
            )
        for (pkg in notAdapted) {
            assertFalse(pkg, MonoIconLogic.ADAPTED_PACKAGES.contains(pkg))
            assertFalse(pkg, MonoIconLogic.HAND_DRAWN_PACKAGES.contains(pkg))
        }
    }

    @Test
    fun extractsTigerPlateInkAtSixteenPercentAdaptiveForegroundCoverage() {
        // 模拟完整 108dp 自适应前景：黄色圆盘只占约 16% 画布（低于旧 25% 门槛）
        val size = 40
        val center = size / 2
        val pixels = IntArray(size * size) { 0 }
        var opaque = 0
        for (y in 0 until size) {
            for (x in 0 until size) {
                val dx = x - center
                val dy = y - center
                if (dx * dx + dy * dy <= 81) {
                    pixels[y * size + x] = tigerYellow
                    opaque++
                }
            }
        }
        for (x in 14..26) pixels[center * size + x] = tigerInk
        for (y in 14..26) pixels[y * size + center] = tigerInk
        val coverage = opaque * 100 / (size * size)
        assertTrue("coverage=$coverage", coverage in 10 until 25)

        val detected = MonoIconLogic.extractPlateInkMask(pixels, size, size)
        assertNotNull(detected)
        val mask = detected!!
        // 黑色线稿保留为高 alpha
        assertTrue(mask[center * size + center] > 200)
        assertTrue(mask[center * size + 14] > 200)
        assertTrue(mask[14 * size + center] > 200)
        // 黄色圆盘变透明（避开十字线稿）
        assertEquals(0, mask[15 * size + 15])
        // 外部透明区域保持透明
        assertEquals(0, mask[0])
    }

    @Test
    fun rejectsUniformYellowDiscAtSixteenPercentCoverage() {
        val size = 40
        val center = size / 2
        val pixels = IntArray(size * size) { 0 }
        for (y in 0 until size) {
            for (x in 0 until size) {
                val dx = x - center
                val dy = y - center
                if (dx * dx + dy * dy <= 81) pixels[y * size + x] = tigerYellow
            }
        }
        // 没有深色线稿 / 亮度跨度不足 -> 不命中，避免把纯黄圆盘当线稿抠掉
        assertNull(MonoIconLogic.extractPlateInkMask(pixels, size, size))
    }

    @Test
    fun rejectsWhiteBackdropWithBlackInkAtSixteenPercentCoverage() {
        val size = 40
        val center = size / 2
        val pixels = IntArray(size * size) { 0 }
        for (y in 0 until size) {
            for (x in 0 until size) {
                val dx = x - center
                val dy = y - center
                if (dx * dx + dy * dy <= 81) pixels[y * size + x] = white
            }
        }
        for (x in 14..26) pixels[center * size + x] = black
        for (y in 14..26) pixels[y * size + center] = black
        // 纯白底无彩度 -> 仍走原来的白底分割，不会被多色底板分支截走
        assertNull(MonoIconLogic.extractPlateInkMask(pixels, size, size))
    }

    /**
     * 合成豆包原图标：透明外底 + 白色圆角/方形底板 + 浅蓝圆底 + 深色头发 +
     * 浅色脸部 + 暗红围巾。size 固定 24 时，非白主体圆盘 bbox 为 3..20，半径 9。
     */
    private fun syntheticDoubaoPixels(size: Int): IntArray {
        val pixels = IntArray(size * size)
        val center = size / 2.0
        val radius = size * 0.375
        val radiusSq = radius * radius
        for (y in 0 until size) {
            for (x in 0 until size) {
                val dx = x + 0.5 - center
                val dy = y + 0.5 - center
                val index = y * size + x
                if (dx * dx + dy * dy <= radiusSq) {
                    pixels[index] =
                        when {
                            y in 5..8 && kotlin.math.abs(dx) <= 3.5 -> doubaoHair
                            y in 9..13 && kotlin.math.abs(dx) <= 3.5 -> doubaoFace
                            y in 15..17 && kotlin.math.abs(dx) <= 4.5 -> doubaoScarf
                            else -> doubaoBlue
                        }
                } else if (x in 1 until size - 1 && y in 1 until size - 1) {
                    // 白色圆角/方形底板：圆形裁剪后不应残留
                    pixels[index] = white
                } else {
                    pixels[index] = 0
                }
            }
        }
        return pixels
    }

    @Test
    fun doubaoDetailMaskLightPageKeepsDarkInkAndDropsLightAreas() {
        val size = 24
        val pixels = syntheticDoubaoPixels(size)
        val mask = MonoIconLogic.doubaoDetailMask(pixels, size, size, black)
        assertNotNull(mask)
        val out = mask!!
        // 亮色页面（深 tint）：深色头发/围巾高 alpha，浅色脸部/蓝底接近透明
        assertTrue(out[6 * size + 12] > 200)
        assertTrue(out[16 * size + 12] > 180)
        assertTrue(out[11 * size + 12] < 40)
        assertTrue(out[12 * size + 5] < 40)
        // 圆外的白色圆角底板（即使落在主体包围盒四角）与透明外底保持透明
        assertEquals(0, out[3 * size + 3])
        assertEquals(0, out[0])
    }

    @Test
    fun doubaoDetailMaskUsesSameShapeForDarkAndLightTargets() {
        val size = 24
        val pixels = syntheticDoubaoPixels(size)
        val lightMask = MonoIconLogic.doubaoDetailMask(pixels, size, size, black)
        val darkMask = MonoIconLogic.doubaoDetailMask(pixels, size, size, white)
        assertNotNull(lightMask)
        assertNotNull(darkMask)
        // 暗色目标（亮 tint）与亮色目标（深 tint）必须得到同一形状掩码，只在上色时不同
        assertTrue(lightMask!!.contentEquals(darkMask!!))
        val out = darkMask
        // 形状沿用统一公式：深色头发/围巾高 alpha，浅色脸部/蓝底接近透明
        assertTrue(out[6 * size + 12] > 200)
        assertTrue(out[16 * size + 12] > 180)
        assertTrue(out[11 * size + 12] < 40)
        assertTrue(out[12 * size + 5] < 40)
        // 圆外的白色圆角底板与透明外底保持透明
        assertEquals(0, out[3 * size + 3])
        assertEquals(0, out[0])
    }

    @Test
    fun doubaoDetailMaskPreservesSourceAlphaRatio() {
        val size = 24
        val pixels = syntheticDoubaoPixels(size)
        val index = 6 * size + 12
        pixels[index] = (0x80 shl 24) or (pixels[index] and 0x00FFFFFF)
        val mask = MonoIconLogic.doubaoDetailMask(pixels, size, size, black)
        assertNotNull(mask)
        val alpha = mask!![index]
        // 深色头发在亮色页面强度约 255，按源 alpha 128/255 缩放后约 128
        assertTrue("alpha=$alpha", alpha in 120..136)
    }

    @Test
    fun doubaoDetailMaskRejectsPureWhiteOrTransparentImages() {
        val size = 24
        assertNull(MonoIconLogic.doubaoDetailMask(IntArray(size * size) { white }, size, size, black))
        assertNull(MonoIconLogic.doubaoDetailMask(IntArray(size * size) { white }, size, size, white))
        assertNull(MonoIconLogic.doubaoDetailMask(IntArray(size * size) { 0 }, size, size, black))
        assertNull(MonoIconLogic.doubaoDetailMask(IntArray(size * size) { 0 }, size, size, white))
    }

    @Test
    fun fullCanvasAppIconBackdropsAreRejectedAsBackdropPlates() {
        // 画布 = 210（状态栏 3× 超采样），fit() 之前应用图标底板会铺满整个画布。
        val size = 210
        // 1) 方形底板（旧测试里的硬边方块）
        val square = IntArray(size * size) { white }
        assertEquals(100, MonoIconLogic.bboxFillPercent(square, size, size))
        assertTrue(MonoIconLogic.isBackdropPlatePixels(square, size, size))
        // 2) 圆角方形底板（ColorOS 自适应图标裁切形状，包围盒横纵都铺满画布）
        val rounded = IntArray(size * size)
        val corner = 30.0
        for (y in 0 until size) {
            for (x in 0 until size) {
                val dx = when {
                    x < corner -> corner - (x + 0.5)
                    x >= size - corner -> (x + 0.5) - (size - corner)
                    else -> 0.0
                }
                val dy = when {
                    y < corner -> corner - (y + 0.5)
                    y >= size - corner -> (y + 0.5) - (size - corner)
                    else -> 0.0
                }
                if (dx * dx + dy * dy <= corner * corner) rounded[y * size + x] = white
            }
        }
        val roundedFill = MonoIconLogic.bboxFillPercent(rounded, size, size)
        assertTrue("rounded bbox fill=$roundedFill", roundedFill in 90..99)
        assertTrue(MonoIconLogic.isBackdropPlatePixels(rounded, size, size))
        // 3) 圆形底板（用户把系统图标形状设成圆形时的完整应用图标）
        val circle = IntArray(size * size)
        val center = size / 2.0
        val radius = 100.0
        val r2 = radius * radius
        for (y in 0 until size) {
            for (x in 0 until size) {
                val dx = x + 0.5 - center
                val dy = y + 0.5 - center
                if (dx * dx + dy * dy <= r2) circle[y * size + x] = white
            }
        }
        val circleFill = MonoIconLogic.bboxFillPercent(circle, size, size)
        assertTrue("circle bbox fill=$circleFill", circleFill in 76..82)
        assertTrue(MonoIconLogic.isBackdropPlateMask(IntArray(size * size) { circle[it] ushr 24 }, size, size))
        assertTrue(MonoIconLogic.isBackdropPlatePixels(circle, size, size))
    }

    @Test
    fun solidShieldForegroundOnPlateIsNotRejectedAsBackdrop() {
        // 复现「白底板 + 绿色盾牌」类普通应用（手机管家/安全中心等）：去底后剩下实心盾牌，
        // 包围盒填充率可达 76%~85%，但只占画布中部，不是铺满画布的整块底板。
        val size = 210
        val mask = IntArray(size * size)
        // 上半矩形 + 下半收尖的盾牌：bbox 131×159（画布 62%×76%），填充率约 82%
        for (y in 30..135) for (x in 40..170) mask[y * size + x] = 255
        for (y in 136..188) {
            val half = (188 - y) * 65 / 52
            for (x in (105 - half)..(105 + half)) mask[y * size + x] = 255
        }
        val argb = IntArray(size * size) { index -> (mask[index] shl 24) or 0xFFFFFF }
        val fill = MonoIconLogic.bboxFillPercent(argb, size, size)
        assertTrue("shield fill=$fill", fill >= MonoIconLogic.SOLID_GLYPH_PERCENT)
        // 仅凭填充率会误杀实心盾牌……
        assertTrue(MonoIconLogic.isSolidGlyph(argb, size, size))
        // ……但盾牌没有铺满画布，不应被当成整块底板拦掉。
        assertFalse(MonoIconLogic.isBackdropPlateMask(mask, size, size))
        val pixels = IntArray(size * size) { index -> if (mask[index] > 0) white else 0 }
        assertFalse(MonoIconLogic.isBackdropPlatePixels(pixels, size, size))
    }

    @Test
    fun solidEmblemAndGlyphsWithMarginsAreNotRejectedAsBackdrop() {
        val size = 210
        // 1) 实心圆形徽标（如彩色底板上的白色圆标）：填充率 ~78.5%，但四周有边距
        val emblem = IntArray(size * size)
        val cx = size / 2.0
        val cy = size / 2.0
        val radius = 52.0
        val r2 = radius * radius
        for (y in 0 until size) {
            for (x in 0 until size) {
                val dx = x + 0.5 - cx
                val dy = y + 0.5 - cy
                if (dx * dx + dy * dy <= r2) emblem[y * size + x] = 255
            }
        }
        val emblemFill = MonoIconLogic.bboxFillPercent(
            IntArray(size * size) { index -> (emblem[index] shl 24) or 0xFFFFFF },
            size,
            size,
        )
        assertTrue("emblem fill=$emblemFill", emblemFill >= MonoIconLogic.SOLID_GLYPH_PERCENT)
        assertFalse(MonoIconLogic.isBackdropPlateMask(emblem, size, size))
        // 2) 大号实心图案贴近画布边缘但仍有边距（≤ 画布 85%）也仍是前景图案
        val large = IntArray(size * size)
        for (y in 25 until 185) for (x in 25 until 185) large[y * size + x] = 255
        assertEquals(
            100,
            MonoIconLogic.bboxFillPercent(
                IntArray(size * size) { index -> (large[index] shl 24) or 0xFFFFFF },
                size,
                size,
            ),
        )
        assertFalse(MonoIconLogic.isBackdropPlateMask(large, size, size))
        // 3) 环形/双气泡类线稿：填充率低，也不是底板
        val ring = IntArray(size * size)
        val outer = 70.0
        val inner = 54.0
        for (y in 0 until size) {
            for (x in 0 until size) {
                val dx = x + 0.5 - cx
                val dy = y + 0.5 - cy
                val d2 = dx * dx + dy * dy
                if (d2 <= outer * outer && d2 >= inner * inner) ring[y * size + x] = 255
            }
        }
        val ringFill = MonoIconLogic.bboxFillPercent(
            IntArray(size * size) { index -> (ring[index] shl 24) or 0xFFFFFF },
            size,
            size,
        )
        assertTrue("ring bbox fill=$ringFill", ringFill in 20..45)
        assertFalse(MonoIconLogic.isBackdropPlateMask(ring, size, size))
        // 4) 空画布/全透明画布
        assertEquals(0, MonoIconLogic.bboxFillPercent(IntArray(size * size), size, size))
        assertFalse(MonoIconLogic.isBackdropPlateMask(IntArray(size * size), size, size))
        assertFalse(MonoIconLogic.isBackdropPlatePixels(IntArray(size * size), size, size))
    }

    @Test
    fun paddedAppIconPlatesWithOuterMarginAreStillRejectedAsBackdrop() {
        // 有些应用图标在底板外还有约 10% 留白（圆形头像底板、白边圆角方形底板等）：
        // 去底后剩下的仍是铺满图标主体的整块底板，双轴跨度约画布 80%，填充率接近 100%。
        val size = 210
        // 1) 四周各留 21px（10%）的方形底板：bbox 168×168 = 画布 80%
        val paddedSquare = IntArray(size * size)
        for (y in 21 until 189) for (x in 21 until 189) paddedSquare[y * size + x] = 255
        assertTrue(MonoIconLogic.isBackdropPlateMask(paddedSquare, size, size))
        // 2) 四周各留 21px 的圆形底板（圆角/圆形裁切，bbox 168×168，填充率约 78.5%）
        val paddedCircle = IntArray(size * size)
        val center = size / 2.0
        val radius = 84.0
        val r2 = radius * radius
        for (y in 0 until size) {
            for (x in 0 until size) {
                val dx = x + 0.5 - center
                val dy = y + 0.5 - center
                if (dx * dx + dy * dy <= r2) paddedCircle[y * size + x] = 255
            }
        }
        val circleFill = MonoIconLogic.bboxFillPercent(
            IntArray(size * size) { index -> (paddedCircle[index] shl 24) or 0xFFFFFF },
            size,
            size,
        )
        assertTrue("padded circle fill=$circleFill", circleFill in 76..82)
        assertTrue(MonoIconLogic.isBackdropPlateMask(paddedCircle, size, size))
        // 3) 留白更大（>20%）时不再按底板拦截；这类图标通常走自适应前景/单色层
        val smallPlate = IntArray(size * size)
        for (y in 30 until 180) for (x in 30 until 180) smallPlate[y * size + x] = 255
        assertFalse(MonoIconLogic.isBackdropPlateMask(smallPlate, size, size))
    }

    @Test
    fun negativePlateCutoutIconReturnsGlyphPattern() {
        // 模拟主题/图标包的负片图标：整块不透明方块底板，中间挖空一个图案。
        val size = 40
        val alpha = IntArray(size * size) { 255 }
        // 挖空两条竖向笔画（包围盒填充率低，避免被当成实心块）
        for (y in 10 until 30) {
            for (x in 10 until 14) alpha[y * size + x] = 0
            for (x in 26 until 30) alpha[y * size + x] = 0
        }
        val glyph = MonoIconLogic.extractNegativePlateGlyph(alpha, size, size)
        assertNotNull(glyph)
        val out = glyph!!
        // 挖空区域被反转成图案高 alpha，底板本体透明
        assertEquals(255, out[20 * size + 12])
        assertEquals(255, out[20 * size + 28])
        assertEquals(0, out[20 * size + 20])
        assertEquals(0, out[0])
        // 图案尺寸保持不变，不应被填成整块
        assertTrue(
            MonoIconLogic.bboxFillPercent(
                IntArray(size * size) { index -> (out[index] shl 24) or 0xFFFFFF },
                size,
                size,
            ) < 76
        )
    }

    @Test
    fun negativePlateCutoutWorksForCircularRoundedThemeIcons() {
        // 圆形底板：包围盒占画布 95%（≥90%），内部挖空 → 应识别为负片并反转。
        val size = 40
        val alpha = IntArray(size * size)
        val center = 20.0
        val radiusSq = 19.0 * 19.0
        for (y in 0 until size) {
            for (x in 0 until size) {
                val dx = x + 0.5 - center
                val dy = y + 0.5 - center
                if (dx * dx + dy * dy <= radiusSq) alpha[y * size + x] = 255
            }
        }
        // 在圆心挖空一条音符状图案（矩形 + 圆点）
        for (y in 11 until 29) {
            for (x in 18 until 22) alpha[y * size + x] = 0
        }
        for (y in 24 until 29) {
            for (x in 14 until 19) {
                val dx = x + 0.5 - 16.5
                val dy = y + 0.5 - 26.0
                if (dx * dx + dy * dy <= 9.0) alpha[y * size + x] = 0
            }
        }
        val glyph = MonoIconLogic.extractNegativePlateGlyph(alpha, size, size)
        assertNotNull(glyph)
        val out = glyph!!
        assertEquals(255, out[18 * size + 20])
        assertEquals(0, out[0])
        assertEquals(0, out[2 * size + 2])
    }

    @Test
    fun negativePlateRejectsNormalGlyphsAndHolelessPlate() {
        val size = 40
        // 1) 带透明边距的普通图案（包围盒 span <90%）不应被反转
        val inset = IntArray(size * size)
        for (y in 10 until 30) for (x in 10 until 30) inset[y * size + x] = 255
        assertNull(MonoIconLogic.extractNegativePlateGlyph(inset, size, size))
        // 2) 无孔实心块不是负片
        val solid = IntArray(size * size) { 255 }
        assertNull(MonoIconLogic.extractNegativePlateGlyph(solid, size, size))
        // 3) 菱形（包围盒填充率约 50%，不够实心底板率）即使有孔也不能反转为底板
        val diamond = IntArray(size * size)
        for (y in 0 until size) {
            for (x in 0 until size) {
                if (kotlin.math.abs(x - 20) + kotlin.math.abs(y - 20) <= 19) {
                    diamond[y * size + x] = 255
                }
            }
        }
        for (y in 16 until 24) for (x in 16 until 24) diamond[y * size + x] = 0
        assertNull(MonoIconLogic.extractNegativePlateGlyph(diamond, size, size))
    }

    @Test
    fun unifiedSurfacePlanAppliesSameSupersampleToStatusBarScrollAndAod() {
        // 状态栏 onView：视图画布约 70px，图形高度对齐 system drawing size 52px
        val statusBar = MonoIconLogic.planMonoIconSurface(canvasPx = 70, targetHeightPx = 52)
        assertEquals(70, statusBar.canvasPx)
        assertEquals(52, statusBar.targetHeightPx)
        assertEquals(MonoIconLogic.SUPERSAMPLE, statusBar.factor)
        assertEquals(210, statusBar.renderCanvasPx)
        assertEquals(156, statusBar.renderTargetHeightPx)

        // 滚动通知：固定 72px 栅格，targetHeight=0 保持 HEIGHT_FILL 自适应比例（尺寸语义不变）
        val scroll = MonoIconLogic.planMonoIconSurface(canvasPx = 72)
        assertEquals(72, scroll.canvasPx)
        assertEquals(0, scroll.targetHeightPx)
        assertEquals(3, scroll.factor)
        assertEquals(216, scroll.renderCanvasPx)
        assertEquals(0, scroll.renderTargetHeightPx)

        // AOD：同样走统一入口，按自己的 mIconSize 栅格超采样
        val aod = MonoIconLogic.planMonoIconSurface(canvasPx = 56)
        assertEquals(56, aod.canvasPx)
        assertEquals(168, aod.renderCanvasPx)
        assertEquals(0, aod.renderTargetHeightPx)

        // 三种表面都使用同一预乘方框下采样回到各自 canvas 尺寸
        for (surface in listOf(statusBar, scroll, aod)) {
            val w = surface.renderCanvasPx
            val src = IntArray(w * w) { white }
            val out = MonoIconLogic.downsamplePremultiplied(src, w, w, surface.factor)
            assertEquals(surface.canvasPx * surface.canvasPx, out.size)
            assertEquals(255, out[0] ushr 24)
        }
    }

    @Test
    fun downsamplePremultipliedAveragesAlphaWithoutDarkFringe() {
        // 3×3 源里只有左上角一个不透明白点：下采样到 1×1 后 alpha = 255/9 ≈ 28，
        // 但 RGB 应保持白色（预乘平均），不能因为混入透明像素的黑色而变成暗灰毛边。
        val src = IntArray(9) { 0 }
        src[0] = white
        val out = MonoIconLogic.downsamplePremultiplied(src, 3, 3, 3)
        assertEquals(1, out.size)
        val alpha = out[0] ushr 24
        val r = (out[0] shr 16) and 0xFF
        val g = (out[0] shr 8) and 0xFF
        val b = out[0] and 0xFF
        assertTrue("alpha=$alpha", alpha in 27..29)
        assertEquals(255, r)
        assertEquals(255, g)
        assertEquals(255, b)
        // 2×2 全不透明红 + 透明混合：alpha 减半，RGB 仍为红色
        val red = 0xFFFF0000.toInt()
        val mixed = MonoIconLogic.downsamplePremultiplied(intArrayOf(red, 0, red, 0), 2, 2, 2)
        assertEquals(127, mixed[0] ushr 24)
        assertEquals(255, (mixed[0] shr 16) and 0xFF)
        assertEquals(0, (mixed[0] shr 8) and 0xFF)
    }

    @Test
    fun stencilMaskKeepsSaturatedBrightColorsAndDropsOnlyNearWhite() {
        // 回归：旧 stencil 用 minOf(255-r,255-g,255-b) < 28 判近白，只要任意一个通道接近
        // 255 就把像素当白底——蓝色（B≈255）、黄色（R/G≈255）等饱和亮色会被清掉，
        // 中国电信图标因此只剩底部深色条。现在要求三个通道都接近纯白才丢弃。
        val size = 10
        val blue = 0xFF1E8BFF.toInt()
        val yellow = 0xFFFFD600.toInt()
        val nearWhiteGray = 0xFFF0F0F0.toInt()
        val pixels = IntArray(size * size) { white }
        for (y in 2..6) {
            for (x in 2..4) pixels[y * size + x] = blue
            for (x in 6..8) pixels[y * size + x] = yellow
        }
        pixels[8 * size + 2] = nearWhiteGray
        val mask = MonoIconLogic.extractStencilMask(pixels, size, size)
        assertNotNull(mask)
        val out = mask!!
        assertEquals(0, out[0])
        assertTrue("饱和蓝应保留", out[4 * size + 3] > MonoIconLogic.TRANSPARENT_ALPHA)
        assertTrue("饱和黄应保留", out[4 * size + 7] > MonoIconLogic.TRANSPARENT_ALPHA)
        assertEquals(0, out[8 * size + 2])
        // 全是近白 → 没有可保留的墨迹
        assertNull(MonoIconLogic.extractStencilMask(IntArray(size * size) { white }, size, size))
    }

    @Test
    fun flatBackgroundExtractionHandlesWhiteBackdropWithColoredBottomBanner() {
        // 中国电信图标结构样例：纯白底 + 上半部居中的品牌标志 + 底部整宽彩色促销条，
        // 下方两个角被促销条占据（四角底色不一致），旧逻辑直接放弃白底分割。
        val size = 40
        val emblem = 0xFF1E8BFF.toInt()
        val banner = 0xFFE63791.toInt()
        val pixels = IntArray(size * size) { white }
        for (y in 5..21) {
            for (x in 12..27) pixels[y * size + x] = emblem
        }
        for (y in 28..39) {
            for (x in 0 until size) pixels[y * size + x] = banner
        }
        val mask = MonoIconLogic.extractFlatBackgroundMask(pixels, size, size)
        assertNotNull(mask)
        val out = mask!!
        // 白底去掉
        assertEquals(0, out[0])
        assertEquals(0, out[27 * size + 0])
        // 品牌标志保留
        assertTrue(out[10 * size + 20] > 8)
        // 与主体隔开透明行的整宽底部促销条被裁掉
        assertEquals(0, out[34 * size + 20])
        assertFalse(MonoIconLogic.isBackdropPlateMask(out, size, size))
    }

    @Test
    fun flatBackgroundExtractionKeepsDetachedBottomBandWhenNotBannerLike() {
        val size = 40
        val emblem = 0xFF1E8BFF.toInt()
        val band = 0xFFE63791.toInt()
        fun sample(bandTop: Int, bandLeft: Int, bandRight: Int): IntArray {
            val pixels = IntArray(size * size) { white }
            for (y in 3..15) {
                for (x in 12..27) pixels[y * size + x] = emblem
            }
            for (y in bandTop..39) {
                for (x in bandLeft..bandRight) pixels[y * size + x] = band
            }
            return pixels
        }
        // 底部条高度 37.5%（>35%）→ 可能是主体的一部分，不裁
        val tall = MonoIconLogic.extractFlatBackgroundMask(sample(25, 0, 39), size, size)
        assertNotNull(tall)
        assertTrue(tall!![30 * size + 20] > 8)
        // 底部条宽度 80%（<90%）→ 不是整宽横幅，不裁
        val narrow = MonoIconLogic.extractFlatBackgroundMask(sample(28, 4, 35), size, size)
        assertNotNull(narrow)
        assertTrue(narrow!![34 * size + 20] > 8)
        // 上方主体已是整宽（>85%）→ 不把底部条当独立横幅，不裁
        val wideUpper = IntArray(size * size) { white }
        for (y in 4..15) {
            for (x in 2..37) wideUpper[y * size + x] = emblem
        }
        for (y in 28..39) {
            for (x in 0 until size) wideUpper[y * size + x] = band
        }
        val wide = MonoIconLogic.extractFlatBackgroundMask(wideUpper, size, size)
        assertNotNull(wide)
        assertTrue(wide!![34 * size + 20] > 8)
    }

    @Test
    fun flatBackgroundExtractionRequiresDominantNearWhiteWhenCornersDiffer() {
        val size = 32
        // 四角各不相同且非白的彩色满铺图标：不能被误当白底
        val pixels = IntArray(size * size) { 0xFF00AA55.toInt() }
        for (y in 0 until size) {
            for (x in 0 until size) {
                if (y < size / 2 && x < size / 2) pixels[y * size + x] = 0xFFE63791.toInt()
                if (y < size / 2 && x >= size / 2) pixels[y * size + x] = 0xFF1E8BFF.toInt()
                if (y >= size / 2 && x >= size / 2) pixels[y * size + x] = 0xFFFFD600.toInt()
            }
        }
        assertNull(MonoIconLogic.extractFlatBackgroundMask(pixels, size, size))
        assertNull(
            MonoIconLogic.extractFlatBackgroundMask(
                pixels,
                size,
                size,
                requireLightBase = false,
            )
        )
        // 全部四角白底的普通白底图标仍走原四角路径
        val normal = IntArray(size * size) { white }
        for (y in 8..24) {
            for (x in 10..22) normal[y * size + x] = 0xFF1E8BFF.toInt()
        }
        val mask = MonoIconLogic.extractFlatBackgroundMask(normal, size, size)
        assertNotNull(mask)
        assertEquals(0, mask!![0])
        assertTrue(mask[16 * size + 16] > 8)
    }

    /** 合成白底企鹅图标：白底 + 黑色轮廓/头身 + 白眼 + 白肚 + 橙嘴（QQ 同类结构）。 */
    private fun syntheticQqLikePixels(size: Int): IntArray {
        val pixels = IntArray(size * size) { white }
        val blackInk = 0xFF101010.toInt()
        val beak = 0xFFFFA000.toInt()
        for (y in 4 until size - 2) {
            for (x in 5 until size - 5) {
                // 黑色头身轮廓
                val insideHead = y in 4..15 && x in 8..size - 9
                val insideBody = y in 14..size - 3 && x in 6..size - 7
                if (insideHead || insideBody) pixels[y * size + x] = blackInk
            }
        }
        // 白眼（被黑色头部包住）
        for (y in 7..10) {
            for (x in 11..13) pixels[y * size + x] = white
            for (x in size - 14 until size - 11) pixels[y * size + x] = white
        }
        // 橙色嘴
        for (y in 10..12) {
            for (x in 12 until size - 12) pixels[y * size + x] = beak
        }
        // 白肚（被黑色身体包住）
        for (y in 17..size - 5) {
            for (x in 10 until size - 10) pixels[y * size + x] = white
        }
        return pixels
    }

    @Test
    fun qqLikeWhiteBackdropIconFillsEyesAndBellyIntoSolidSilhouette() {
        val size = 32
        val pixels = syntheticQqLikePixels(size)
        val filled = MonoIconLogic.extractFlatBackgroundMask(pixels, size, size, fillHoles = true)
        val unfilled = MonoIconLogic.extractFlatBackgroundMask(pixels, size, size, fillHoles = false)
        assertNotNull(filled)
        assertNotNull(unfilled)
        // 外部白底被去掉
        assertEquals(0, filled!![0])
        // 眼睛与肚子在不填孔时是透明的，填孔后变成不透明实心
        val eye = 9 * size + 12
        val belly = 22 * size + 16
        assertEquals(0, unfilled!![eye])
        assertEquals(0, unfilled[belly])
        assertEquals(255, filled[eye])
        assertEquals(255, filled[belly])
        // 实心剪影不应被误判成整块底板
        assertFalse(MonoIconLogic.isBackdropPlateMask(filled, size, size))
    }

    @Test
    fun qqLikeIconProducesIdenticalShapeForLightAndDarkTints() {
        val size = 32
        val pixels = syntheticQqLikePixels(size)
        val lightShape = MonoIconLogic.extractFlatBackgroundMask(
            pixels,
            size,
            size,
            fillHoles = MonoIconLogic.shouldFillEnclosedHoles(black, MonoIconLogic.QQ_PACKAGE),
        )
        val darkShape = MonoIconLogic.extractFlatBackgroundMask(
            pixels,
            size,
            size,
            fillHoles = MonoIconLogic.shouldFillEnclosedHoles(white, MonoIconLogic.QQ_PACKAGE),
        )
        assertNotNull(lightShape)
        assertNotNull(darkShape)
        assertTrue(lightShape!!.contentEquals(darkShape!!))
        // 嘴（橙色）同样保留，形状与目标 tint 无关
        assertTrue(lightShape[11 * size + 16] > 8)
    }

    /** 复刻默认链路中与颜色无关的纯逻辑候选顺序，用于验证亮/暗目标形状一致。 */
    private fun extractPureShape(
        pixels: IntArray,
        size: Int,
        tint: Int,
        pkg: String?,
    ): IntArray? {
        val fillHoles = MonoIconLogic.shouldFillEnclosedHoles(tint, pkg)
        val plateInkAllowed = MonoIconLogic.allowsPlateInkExtraction(pkg)
        if (plateInkAllowed) {
            val plateInk = MonoIconLogic.extractPlateInkMask(pixels, size, size)
            if (plateInk != null && !MonoIconLogic.isBackdropPlateMask(plateInk, size, size)) {
                return plateInk
            }
        }
        val alpha = IntArray(size * size) { (pixels[it] ushr 24) and 0xFF }
        val negative = MonoIconLogic.extractNegativePlateGlyph(alpha, size, size)
        if (negative != null) {
            if (fillHoles) MonoIconLogic.fillEnclosedTransparent(negative, size, size)
            return negative
        }
        var opaque = 0
        for (pixel in pixels) if ((pixel ushr 24) >= 250) opaque++
        if (opaque * 100 / (size * size) >= 70) {
            val flat = MonoIconLogic.extractFlatBackgroundMask(pixels, size, size, fillHoles)
            if (flat != null && !MonoIconLogic.isBackdropPlateMask(flat, size, size)) return flat
        } else {
            // glyph 透明底分支：覆盖率 < 70% 直接用 alpha 当掩码
            if (fillHoles) return MonoIconLogic.fillEnclosedTransparent(alpha, size, size)
            return alpha
        }
        if (opaque * 100 / (size * size) >= 70) {
            val themeFlat =
                MonoIconLogic.extractFlatBackgroundMask(
                    pixels,
                    size,
                    size,
                    fillHoles,
                    requireLightBase = false,
                )
            if (themeFlat != null && !MonoIconLogic.isBackdropPlateMask(themeFlat, size, size)) {
                return themeFlat
            }
        }
        val stencil = MonoIconLogic.extractStencilMask(pixels, size, size)
        if (stencil != null) {
            if (fillHoles) MonoIconLogic.fillEnclosedTransparent(stencil, size, size)
            if (!MonoIconLogic.isBackdropPlateMask(stencil, size, size)) return stencil
        }
        return null
    }

    /** 自适应图标前景层：透明底 + 实心企鹅剪影（对应 ColorOS rec_night.png 这类透明底前景）。 */
    private fun adaptiveForegroundFromWhiteBackdrop(size: Int): IntArray {
        val filled = MonoIconLogic.extractFlatBackgroundMask(
            syntheticQqLikePixels(size),
            size,
            size,
            fillHoles = true,
        )!!
        val foreground = IntArray(size * size)
        for (index in foreground.indices) {
            if (filled[index] > 8) foreground[index] = 0xFF000000.toInt()
        }
        return foreground
    }

    @Test
    fun adaptiveForegroundMatchesRawQqIconSilhouetteInBothTints() {
        val size = 32
        val rawPixels = syntheticQqLikePixels(size)
        val foregroundPixels = adaptiveForegroundFromWhiteBackdrop(size)
        val rawLight = extractPureShape(rawPixels, size, black, MonoIconLogic.QQ_PACKAGE)
        val rawDark = extractPureShape(rawPixels, size, white, MonoIconLogic.QQ_PACKAGE)
        val fgLight = extractPureShape(foregroundPixels, size, black, MonoIconLogic.QQ_PACKAGE)
        val fgDark = extractPureShape(foregroundPixels, size, white, MonoIconLogic.QQ_PACKAGE)
        assertNotNull(rawLight)
        assertNotNull(rawDark)
        assertNotNull(fgLight)
        assertNotNull(fgDark)
        // 原始白底图标与自适应前景层，在亮/暗 tint 下都得到同一份实心剪影
        assertTrue(rawLight!!.contentEquals(rawDark!!))
        assertTrue(fgLight!!.contentEquals(fgDark!!))
        assertTrue(rawLight.contentEquals(fgLight))
        // 前景层是透明底，覆盖率 < 70%，走 alpha 分支后仍是实心企鹅
        val coverageAlpha = foregroundPixels.count { (it ushr 24) >= 250 } * 100 / (size * size)
        assertTrue(coverageAlpha < 70)
        assertEquals(255, fgLight[22 * size + 16])
        assertEquals(0, fgLight[0])
    }

    @Test
    fun shapeExtractionIsIdenticalForLightAndDarkTintsAcrossIconSamples() {
        val size = 32
        val samples = linkedMapOf<String, Pair<IntArray, String?>>(
            "qq-white-backdrop" to (syntheticQqLikePixels(size) to MonoIconLogic.QQ_PACKAGE),
            "generic-white-backdrop" to (syntheticQqLikePixels(size) to "com.example.app"),
        )
        // 透明底黑色剪影
        val silhouette = IntArray(size * size) { index ->
            val x = index % size
            val y = index / size
            if (x in 8..23 && y in 6..25) 0xFF000000.toInt() else 0
        }
        samples["transparent-silhouette"] = silhouette to "com.example.app"
        // 负片底板：整块不透明白底板挖空一个十字图案
        val negativePlate = IntArray(size * size) { white }
        for (y in 12..19) {
            for (x in 12..19) negativePlate[y * size + x] = 0
        }
        samples["negative-plate"] = negativePlate to "com.example.theme"
        // 深色底板 + 浅色图案（主题/图标包）
        val darkPlate = IntArray(size * size) { 0xFF202020.toInt() }
        for (y in 8..23) {
            for (x in 8..23) darkPlate[y * size + x] = white
        }
        samples["dark-plate"] = darkPlate to "com.example.theme"

        for ((name, sample) in samples) {
            val (pixels, pkg) = sample
            val light = extractPureShape(pixels, size, black, pkg)
            val dark = extractPureShape(pixels, size, white, pkg)
            assertNotNull(name, light)
            assertNotNull(name, dark)
            assertTrue(name + " shape must match between light and dark tint", light!!.contentEquals(dark!!))
        }
    }

    @Test
    fun systemAndShellNotificationsUseOwnIconPolicy() {
        // framework / Shell / SystemUI：即使调用方判不出系统包也强制使用通知自带图标
        for (pkg in listOf("android", "com.android.shell", "com.android.systemui")) {
            assertTrue(pkg, MonoIconLogic.usesNotificationIconSource(pkg, false))
            assertTrue(pkg, MonoIconLogic.usesNotificationIconSource(pkg, true))
        }
        // 其它预装系统应用（PackageManager 判定为系统包）同样使用通知自带 smallIcon
        assertTrue(MonoIconLogic.usesNotificationIconSource("com.heytap.cloud", true))
        // 普通第三方应用（含拼多多等）：坚持应用图标唯一来源，不走通知 smallIcon
        for (pkg in
            listOf(
                "com.tencent.mm",
                "app.dsh.mobile",
                "com.omarea.vtools",
                "com.gaeul.allin",
                "com.xunmeng.pinduoduo",
            )
        ) {
            assertFalse(pkg, MonoIconLogic.usesNotificationIconSource(pkg, false))
        }
        // 已登记包名适配的包即使预装在系统分区也不被系统通知分支抢走
        val adapted =
            listOf(
                MonoIconLogic.QQ_PACKAGE,
                MonoIconLogic.DOUBAO_PACKAGE,
                MonoIconLogic.FANQIE_PACKAGE,
                MonoIconLogic.MEITUAN_PACKAGE,
                "com.tencent.tmgp.sgame",
                "com.android.mms",
                "com.oplus.ota",
                "com.coloros.weather2",
                "com.coloros.gallery3d",
                "com.eg.android.AlipayGphone",
            )
        for (pkg in adapted) {
            assertTrue(pkg, pkg in MonoIconLogic.ADAPTED_PACKAGES)
            assertFalse(pkg, MonoIconLogic.usesNotificationIconSource(pkg, true))
        }
        assertFalse(MonoIconLogic.usesNotificationIconSource(null, true))
        assertFalse(MonoIconLogic.usesNotificationIconSource("", true))
    }

    @Test
    fun tintMaskKeepsTargetColorOnEveryVisiblePixel() {
        val mask = intArrayOf(0, 1, 8, 64, 128, 254, 255)
        val tints =
            listOf(
                black,
                white,
                0xFF3366CC.toInt(),
                0x80FFFFFF.toInt(),
                0xFF000000.toInt(),
            )
        for (tint in tints) {
            val out = MonoIconLogic.tintMask(mask, tint)
            val rgb = tint and 0x00FFFFFF
            val targetAlpha = (tint ushr 24) and 0xFF
            for (index in mask.indices) {
                val expectedAlpha = if (mask[index] <= 0) 0 else mask[index] * targetAlpha / 255
                assertEquals(expectedAlpha, out[index] ushr 24)
                if (mask[index] > 0 && expectedAlpha > 0) {
                    // 可见像素 RGB 只能是目标 tint 色（绝不保留灰色/原图 RGB）
                    assertEquals(rgb, out[index] and 0x00FFFFFF)
                }
            }
        }
    }

    @Test
    fun grayscaleFallbackOutputsUniformTintWithoutGrayRgb() {
        val size = 16
        val pixels =
            IntArray(size * size) { index ->
                val x = index % size
                val y = index / size
                if (x == 0 || y == 0 || x == size - 1 || y == size - 1) {
                    0
                } else {
                    val luma = ((x - 1) * 16 + (y - 1) * 8) % 256
                    (0xFF shl 24) or (luma shl 16) or (luma shl 8) or luma
                }
            }
        val cases =
            listOf(
                black to null,
                white to null,
                black to MonoIconLogic.FANQIE_PACKAGE,
                white to MonoIconLogic.FANQIE_PACKAGE,
                black to MonoIconLogic.MEITUAN_PACKAGE,
                white to MonoIconLogic.MEITUAN_PACKAGE,
            )
        for ((tint, pkg) in cases) {
            val mask = MonoIconLogic.grayscaleAlphaMask(pixels, tint, pkg)
            assertNotNull("grayscale mask must be non-null for $pkg", mask)
            val tinted = MonoIconLogic.tintMask(mask!!, tint)
            var visible = 0
            var minAlpha = 255
            var maxAlpha = 0
            for (pixel in tinted) {
                val alpha = pixel ushr 24
                if (alpha <= 0) continue
                visible++
                assertEquals(
                    "visible pixel must use target tint RGB (pkg=$pkg)",
                    tint and 0x00FFFFFF,
                    pixel and 0x00FFFFFF,
                )
                minAlpha = minOf(minAlpha, alpha)
                maxAlpha = maxOf(maxAlpha, alpha)
            }
            assertTrue("grayscale fallback must keep visible ink (pkg=$pkg)", visible > 0)
            // 照片式/渐变源保留明暗层次（alpha 不止一个值），不是一整块实心
            assertTrue("gradient must keep several alpha levels (pkg=$pkg)", maxAlpha > minAlpha)
        }
        // 全透明输入没有可见墨迹
        assertNull(MonoIconLogic.grayscaleAlphaMask(IntArray(size * size), white))
    }

    @Test
    fun notificationSmallIconGlyphKeepsAlphaAndTintsUniformly() {
        // 模拟 LSPosed 的 84x84 BITMAP smallIcon：透明底 + 白色 X/圆点图案（覆盖率远低于 70%）
        val size = 64
        val pixels = IntArray(size * size)
        fun put(x: Int, y: Int, alpha: Int = 255) {
            if (x in 0 until size && y in 0 until size) {
                pixels[y * size + x] = (alpha shl 24) or 0x00FFFFFF
            }
        }
        for (i in 12 until 52) {
            for (t in -2..2) {
                put(i, 12 + (i - 12) + t)
                put(i, 51 - (i - 12) + t)
            }
        }
        for ((cx, cy) in listOf(28 to 28, 36 to 28, 28 to 36, 36 to 36)) {
            for (dy in -2..2) for (dx in -2..2) if (dx * dx + dy * dy <= 4) put(cx + dx, cy + dy)
        }
        // 一个半透明抗锯齿像素
        put(20, 20, 120)

        val mask = MonoIconLogic.transparentGlyphMask(pixels, size, size)
        assertNotNull("transparent smallIcon must yield alpha mask", mask)
        for (index in pixels.indices) {
            assertEquals(pixels[index] ushr 24, mask!![index])
        }
        for (tint in listOf(black, white)) {
            val tinted = MonoIconLogic.tintMask(mask!!, tint)
            var visible = 0
            for (index in tinted.indices) {
                val pixel = tinted[index]
                if ((pixel ushr 24) > 0) {
                    visible++
                    assertEquals(tint and 0x00FFFFFF, pixel and 0x00FFFFFF)
                }
            }
            assertTrue(visible > 0)
        }
        // 四角透明背景保持透明
        assertEquals(0, mask!![0])
        assertEquals(0, mask[size * size - 1])
    }

    @Test
    fun opaquePlateNotificationIconExtractsGlyphAndTintsUniformly() {
        // 模拟 SystemUI stat_notification_developer 这类系统通知图标：不透明橙色底板 + 白色图案
        val size = 16
        val plate = 0xFFFFAA00.toInt()
        val pixels = IntArray(size * size) { plate }
        for (y in 3..12) {
            for (x in 6..9) pixels[y * size + x] = white
        }
        // 不透明覆盖率 100%：透明底快捷路径不命中，交给去底/区域生长链路
        assertNull(MonoIconLogic.transparentGlyphMask(pixels, size, size))
        val mask = MonoIconLogic.extractFlatBackgroundMask(pixels, size, size, false, requireLightBase = false)
        assertNotNull("colored plate + glyph icon must extract glyph mask", mask)
        for (tint in listOf(black, white)) {
            val tinted = MonoIconLogic.tintMask(mask!!, tint)
            var visible = 0
            for (pixel in tinted) {
                if ((pixel ushr 24) > 0) {
                    visible++
                    assertEquals(tint and 0x00FFFFFF, pixel and 0x00FFFFFF)
                }
            }
            assertTrue(visible > 0)
        }
        // 底板像素不进掩码（被去掉），只留白色图案
        assertEquals(0, mask!![0])
        assertTrue(mask[6 * size + 7] > 0)
    }

}

// ==== 来源：logic/MonoIconMaskShapeTest.kt ====
/**
 * alpha 掩码整形与形状判定的纯逻辑回归：
 * 1. 透明底图案直接沿用原始 alpha，不透明覆盖率达到上限时交给带底板链路；
 * 2. 填孔只填被轮廓围住的透明连通域（4 邻接），阈值与填充值可指定；
 * 3. 包围盒填充率相对墨迹自身的包围盒计算；
 * 4. 整块底板需要同时满足实心与铺满画布，带边距的实心图案不算；
 * 5. 负片提取只返回底板内部的透明挖空，外缘抗锯齿不参与。
 */
class MonoIconMaskShapeTest {

    private val opaque = 0xFF000000.toInt()
    private val clear = 0x00000000

    /** width×height 的像素数组：底色为 [background]，[ink] 位置的像素为 [inkColor]。 */
    private fun canvas(
        width: Int,
        height: Int,
        background: Int = clear,
        ink: Set<Pair<Int, Int>> = emptySet(),
        inkColor: Int = opaque,
    ): IntArray =
        IntArray(width * height) { index ->
            if (Pair(index % width, index / width) in ink) inkColor else background
        }

    /** 闭区间矩形内的全部坐标。 */
    private fun rect(x0: Int, y0: Int, x1: Int, y1: Int): Set<Pair<Int, Int>> =
        (y0..y1).flatMap { y -> (x0..x1).map { x -> x to y } }.toSet()

    private fun alphaOf(pixels: IntArray): IntArray = pixels.map { it ushr 24 }.toIntArray()

    @Test
    fun transparentGlyphKeepsRawAlpha() {
        // 5×5 的环：不透明 8 / 25，低于覆盖率上限
        val ring = rect(1, 1, 3, 3) - (2 to 2)
        val pixels = canvas(5, 5, ink = ring, inkColor = 0xFF112233.toInt())
        val mask = requireNotNull(MonoIconMaskShape.transparentGlyphMask(pixels, 5, 5))
        assertEquals(25, mask.size)
        assertEquals(255, mask[5 + 1])
        // 不填孔时中心保持透明
        assertEquals(0, mask[2 * 5 + 2])
        assertEquals(0, mask[0])
        val filled = requireNotNull(MonoIconMaskShape.transparentGlyphMask(pixels, 5, 5, fillHoles = true))
        assertEquals(255, filled[2 * 5 + 2])
        assertEquals(0, filled[0])
        // 输入不被修改
        assertEquals(0xFF112233.toInt(), pixels[5 + 1])
    }

    @Test
    fun transparentGlyphCoverageBoundaryIsSeventyPercent() {
        // 10×10：69 个不透明像素仍是透明底图案，70 个则交给带底板链路
        val sparse = (0 until 69).map { (it % 10) to (it / 10) }.toSet()
        assertNotNull(MonoIconMaskShape.transparentGlyphMask(canvas(10, 10, ink = sparse), 10, 10))
        val dense = (0 until 70).map { (it % 10) to (it / 10) }.toSet()
        assertNull(MonoIconMaskShape.transparentGlyphMask(canvas(10, 10, ink = dense), 10, 10))
        // alpha 249 不计入不透明覆盖率，但保留在掩码里
        val faint = requireNotNull(
            MonoIconMaskShape.transparentGlyphMask(canvas(10, 10, background = 0xF9FFFFFF.toInt()), 10, 10),
        )
        assertEquals(249, faint[0])
    }

    @Test
    fun transparentGlyphRejectsInvalidSizes() {
        assertNull(MonoIconMaskShape.transparentGlyphMask(IntArray(4), 0, 4))
        assertNull(MonoIconMaskShape.transparentGlyphMask(IntArray(4), 4, 0))
        assertNull(MonoIconMaskShape.transparentGlyphMask(IntArray(3), 2, 2))
        // 数组比画布大时只取前 width×height 个像素
        assertEquals(4, MonoIconMaskShape.transparentGlyphMask(IntArray(8), 2, 2)?.size)
    }

    @Test
    fun enclosedHolesAreFilledAndBorderConnectedOnesStay() {
        val sealed = intArrayOf(
            255, 255, 255,
            255, 0, 255,
            255, 255, 0,
        )
        assertSame(sealed, MonoIconMaskShape.fillEnclosedTransparent(sealed, 3, 3))
        // 中心孔的 4 个邻接都是墨迹：对角的透明像素不构成连通，照常填实
        assertEquals(255, sealed[4])
        // 位于画布边角的透明像素保持透明
        assertEquals(0, sealed[8])

        val leaking = intArrayOf(
            255, 255, 255,
            0, 0, 255,
            255, 255, 255,
        )
        MonoIconMaskShape.fillEnclosedTransparent(leaking, 3, 3)
        // 与画布边界连通的透明区域不填
        assertEquals(0, leaking[3])
        assertEquals(0, leaking[4])
        assertEquals(255, leaking[5])
    }

    @Test
    fun fillUsesGivenThresholdAndAlpha() {
        fun hole(): IntArray = intArrayOf(255, 255, 255, 255, 5, 255, 255, 255, 255)
        // 默认阈值 8：alpha 5 视为透明孔，填成 255
        assertEquals(255, MonoIconMaskShape.fillEnclosedTransparent(hole(), 3, 3)[4])
        // 阈值 4：alpha 5 算墨迹，不填
        assertEquals(5, MonoIconMaskShape.fillEnclosedTransparent(hole(), 3, 3, transparentThreshold = 4)[4])
        // 填充值可指定
        assertEquals(200, MonoIconMaskShape.fillEnclosedTransparent(hole(), 3, 3, fillAlpha = 200)[4])
    }

    @Test
    fun fillHandlesDegenerateAndUndersizedInputs() {
        val single = intArrayOf(0)
        assertSame(single, MonoIconMaskShape.fillEnclosedTransparent(single, 1, 1))
        assertEquals(0, single[0])
        // 单列的每个像素都在画布边界上：没有内部孔，透明像素保持透明
        val column = intArrayOf(255, 0, 255, 0, 255)
        assertSame(column, MonoIconMaskShape.fillEnclosedTransparent(column, 1, 5))
        assertEquals(0, column[1])
        assertEquals(0, column[3])
        // 尺寸不合法或数组不足时原样返回
        val untouched = intArrayOf(0, 0, 0)
        assertSame(untouched, MonoIconMaskShape.fillEnclosedTransparent(untouched, 0, 3))
        assertSame(untouched, MonoIconMaskShape.fillEnclosedTransparent(untouched, 2, 2))
        assertEquals(0, untouched[1])
    }

    @Test
    fun bboxFillPercentIsRelativeToInkBbox() {
        // 透明留白不计入：画布中间的 4×4 实心块填充率为 100
        val block = rect(3, 3, 6, 6)
        assertEquals(100, MonoIconMaskShape.bboxFillPercent(canvas(10, 10, ink = block), 10, 10))
        // 5×5 菱形：13 / 25
        val diamond = setOf(
            2 to 0,
            1 to 1, 2 to 1, 3 to 1,
            0 to 2, 1 to 2, 2 to 2, 3 to 2, 4 to 2,
            1 to 3, 2 to 3, 3 to 3,
            2 to 4,
        )
        assertEquals(52, MonoIconMaskShape.bboxFillPercent(canvas(5, 5, ink = diamond), 5, 5))
        assertEquals(0, MonoIconMaskShape.bboxFillPercent(canvas(5, 5), 5, 5))
        assertEquals(0, MonoIconMaskShape.bboxFillPercent(IntArray(3), 2, 2))
        assertEquals(0, MonoIconMaskShape.bboxFillPercent(IntArray(4), 0, 4))
    }

    @Test
    fun fillPercentHonoursAlphaThreshold() {
        // alpha 150 的像素：默认阈值 8 下可见，阈值 150 下不可见
        val faint = canvas(4, 4, background = 0x96FFFFFF.toInt())
        assertEquals(100, MonoIconMaskShape.bboxFillPercent(faint, 4, 4))
        assertEquals(0, MonoIconMaskShape.bboxFillPercent(faint, 4, 4, alphaThreshold = 150))
        assertEquals(100, MonoIconMaskShape.bboxFillPercent(faint, 4, 4, alphaThreshold = 149))
    }

    @Test
    fun solidGlyphDependsOnBboxFillThreshold() {
        val block = canvas(10, 10, ink = rect(3, 3, 6, 6))
        assertTrue(MonoIconMaskShape.isSolidGlyph(block, 10, 10))
        val diamond = canvas(5, 5, ink = setOf(2 to 0, 2 to 4, 0 to 2, 4 to 2, 2 to 2, 1 to 1, 3 to 1, 1 to 3, 3 to 3))
        assertEquals(36, MonoIconMaskShape.bboxFillPercent(diamond, 5, 5))
        assertFalse(MonoIconMaskShape.isSolidGlyph(diamond, 5, 5))
        assertTrue(MonoIconMaskShape.isSolidGlyph(diamond, 5, 5, thresholdPercent = 36))
        assertFalse(MonoIconMaskShape.isSolidGlyph(diamond, 5, 5, thresholdPercent = 37))
        val faint = canvas(10, 10, ink = rect(3, 3, 6, 6), inkColor = 0x96FFFFFF.toInt())
        assertTrue(MonoIconMaskShape.isSolidGlyph(faint, 10, 10))
        assertFalse(MonoIconMaskShape.isSolidGlyph(faint, 10, 10, alphaThreshold = 150))
    }

    @Test
    fun circleIsSolidAndCountsAsBackdropPlate() {
        // 20×20 的实心圆：填充率约 78.5%，高于实心阈值
        val circle = (0 until 20).flatMap { y ->
            (0 until 20).map { x -> x to y }.filter { (x, y) ->
                val dx = x + 0.5 - 10.0
                val dy = y + 0.5 - 10.0
                dx * dx + dy * dy <= 100.0
            }
        }.toSet()
        val pixels = canvas(20, 20, ink = circle)
        val fill = MonoIconMaskShape.bboxFillPercent(pixels, 20, 20)
        assertTrue("fill=" + fill, fill in 77..80)
        assertTrue(MonoIconMaskShape.isSolidGlyph(pixels, 20, 20))
        assertTrue(MonoIconMaskShape.isBackdropPlateMask(alphaOf(pixels), 20, 20))
        assertTrue(MonoIconMaskShape.isBackdropPlatePixels(pixels, 20, 20))
    }

    @Test
    fun backdropPlateNeedsBothSolidityAndCanvasSpan() {
        assertTrue(MonoIconMaskShape.isBackdropPlateMask(IntArray(100) { 255 }, 10, 10))
        // 实心但带边距：跨度 60% < 80%，是前景图案而不是底板
        val margin = canvas(10, 10, ink = rect(2, 2, 7, 7))
        assertTrue(MonoIconMaskShape.isSolidGlyph(margin, 10, 10))
        assertFalse(MonoIconMaskShape.isBackdropPlateMask(alphaOf(margin), 10, 10))
        // 跨度正好 80%：按边界值放行；阈值提高到 90% 则拦下
        val wide = canvas(10, 10, ink = rect(1, 1, 8, 8))
        assertTrue(MonoIconMaskShape.isBackdropPlateMask(alphaOf(wide), 10, 10))
        assertFalse(MonoIconMaskShape.isBackdropPlateMask(alphaOf(wide), 10, 10, minSpanPercent = 90))
        // 铺满画布但不实心（棋盘格）：不是底板
        val checker = (0 until 100).map { (it % 10) to (it / 10) }.filter { (x, y) -> (x + y) % 2 == 0 }.toSet()
        assertFalse(MonoIconMaskShape.isBackdropPlateMask(alphaOf(canvas(10, 10, ink = checker)), 10, 10))
        // 高度铺满、宽度只有 70% 的竖长图案
        val tall = canvas(10, 10, ink = rect(2, 0, 8, 9))
        assertTrue(MonoIconMaskShape.isSolidGlyph(tall, 10, 10))
        assertFalse(MonoIconMaskShape.isBackdropPlateMask(alphaOf(tall), 10, 10))
        assertFalse(MonoIconMaskShape.isBackdropPlateMask(IntArray(50), 10, 10))
        assertFalse(MonoIconMaskShape.isBackdropPlateMask(IntArray(50), 0, 5))
    }

    @Test
    fun backdropPlatePixelVersionReadsAlphaOnly() {
        // RGB 与判定无关：透明像素即使带颜色也不可见
        assertFalse(MonoIconMaskShape.isBackdropPlatePixels(IntArray(100) { 0x00FF0000 }, 10, 10))
        val faint = IntArray(100) { 0x0AFF0000 }
        assertTrue(MonoIconMaskShape.isBackdropPlatePixels(faint, 10, 10))
        assertFalse(MonoIconMaskShape.isBackdropPlatePixels(faint, 10, 10, alphaThreshold = 10))
        assertEquals(
            MonoIconMaskShape.isBackdropPlateMask(alphaOf(faint), 10, 10),
            MonoIconMaskShape.isBackdropPlatePixels(faint, 10, 10),
        )
        assertFalse(MonoIconMaskShape.isBackdropPlatePixels(IntArray(50), 10, 10))
        assertFalse(MonoIconMaskShape.isBackdropPlatePixels(IntArray(50), 0, 5))
    }

    @Test
    fun negativePlateReturnsTheCutOutGlyph() {
        // 10×10 不透明底板，中间 4×4 透明挖空
        val plate = canvas(10, 10, background = opaque, ink = rect(3, 3, 6, 6), inkColor = clear)
        val glyph = requireNotNull(MonoIconMaskShape.extractNegativePlateGlyph(alphaOf(plate), 10, 10))
        assertEquals(16, glyph.count { it != 0 })
        assertEquals(255, glyph[4 * 10 + 4])
        // 底板与挖空以外的位置都是 0
        assertEquals(0, glyph[0])
        assertEquals(0, glyph[4 * 10 + 2])
        // 输入不被修改
        assertEquals(0, plate[4 * 10 + 4])
    }

    @Test
    fun negativePlateInvertsPartialAlphaInsideThePlate() {
        val alpha = IntArray(100) { 255 }
        for (y in 3..6) for (x in 3..6) alpha[y * 10 + x] = 0
        // 挖空边缘的半透明像素：255 - 100 = 155
        alpha[4 * 10 + 4] = 100
        val glyph = requireNotNull(MonoIconMaskShape.extractNegativePlateGlyph(alpha, 10, 10))
        assertEquals(155, glyph[4 * 10 + 4])
        assertEquals(255, glyph[4 * 10 + 5])
        assertEquals(16, glyph.count { it != 0 })
    }

    @Test
    fun negativePlateIgnoresAntialiasedOuterEdge() {
        // 20×20：外圈 alpha 100 的抗锯齿边缘与画布边界连通，不会被反转成描边
        val alpha = IntArray(400) { index ->
            val x = index % 20
            val y = index / 20
            when {
                x == 0 || x == 19 || y == 0 || y == 19 -> 100
                x in 8..11 && y in 8..11 -> 0
                else -> 255
            }
        }
        val glyph = requireNotNull(MonoIconMaskShape.extractNegativePlateGlyph(alpha, 20, 20))
        assertEquals(16, glyph.count { it != 0 })
        assertEquals(255, glyph[8 * 20 + 8])
        // 外圈与底板都不输出
        assertEquals(0, glyph[0])
        assertEquals(0, glyph[20 + 1])
        assertEquals(0, glyph[3 * 20 + 3])
    }

    @Test
    fun negativePlateRejectsPlatesWithoutEnoughHoles() {
        val solid = IntArray(100) { 255 }
        assertNull(MonoIconMaskShape.extractNegativePlateGlyph(solid, 10, 10))
        // 1 个透明像素：占包围盒 1%，低于 2%
        val pin = solid.copyOf().also { it[44] = 0 }
        assertNull(MonoIconMaskShape.extractNegativePlateGlyph(pin, 10, 10))
        // 2 个透明像素：2%，达到下限
        val two = pin.copyOf().also { it[45] = 0 }
        assertEquals(2, requireNotNull(MonoIconMaskShape.extractNegativePlateGlyph(two, 10, 10)).count { it != 0 })
    }

    @Test
    fun negativePlateRejectsNarrowPlateAndWideSoftEdge() {
        // 底板只占 8 / 10 宽：跨度 80% < 90%
        val narrow = IntArray(100) { index -> if (index % 10 < 8) 255 else 0 }
        assertNull(MonoIconMaskShape.extractNegativePlateGlyph(narrow, 10, 10))
        // 不透明边框围住的透明区域按负片处理：返回的就是 6×6 的挖空部分
        val frame = IntArray(100) { index ->
            val x = index % 10
            val y = index / 10
            if (x < 2 || x > 7 || y < 2 || y > 7) 255 else 0
        }
        assertEquals(36, requireNotNull(MonoIconMaskShape.extractNegativePlateGlyph(frame, 10, 10)).count { it != 0 })
        // 3 像素宽的半透明边带与边界连通：其余内部区域只占 49%，够不上实心底板率
        val soft = IntArray(400) { index ->
            val x = index % 20
            val y = index / 20
            when {
                x < 3 || x > 16 || y < 3 || y > 16 -> 100
                x in 8..11 && y in 8..11 -> 0
                else -> 255
            }
        }
        assertNull(MonoIconMaskShape.extractNegativePlateGlyph(soft, 20, 20))
        // 全透明、数组不足、尺寸不合法
        assertNull(MonoIconMaskShape.extractNegativePlateGlyph(IntArray(100), 10, 10))
        assertNull(MonoIconMaskShape.extractNegativePlateGlyph(IntArray(50), 10, 10))
        assertNull(MonoIconMaskShape.extractNegativePlateGlyph(IntArray(50), 0, 5))
    }

    @Test
    fun maskThresholdsKeepTheirValues() {
        assertEquals(255, MonoIconMaskShape.HOLE_FILL_ALPHA)
        assertEquals(70, MonoIconMaskShape.GLYPH_COVERAGE_PERCENT)
        assertEquals(76, MonoIconMaskShape.SOLID_GLYPH_PERCENT)
        assertEquals(80, MonoIconMaskShape.BACKDROP_PLATE_MIN_SPAN_PERCENT)
        assertEquals(90, MonoIconMaskShape.NEGATIVE_PLATE_MIN_SPAN_PERCENT)
        assertEquals(2, MonoIconMaskShape.NEGATIVE_PLATE_MIN_HOLE_PERCENT)
    }
}

// ==== 来源：logic/MonoIconPackageRulesTest.kt ====
/**
 * 按包名取图策略的纯逻辑回归：
 * 1. 内置 logo 包名表与由它派生的集合；
 * 2. 特殊应用的分支判定只命中各自的包名；
 * 3. 填孔策略：QQ 在亮色与暗色页面都填，番茄 / 豆包 / 其它应用不填，番茄与豆包优先于 QQ；
 * 4. 线稿提取对番茄 / QQ / 豆包关闭；
 * 5. 单色来源：系统组件与系统包用通知自带图标，已登记适配的包名除外。
 */
class MonoIconPackageRulesTest {

    private val unknown = "com.example.app"
    private val white = 0xFFFFFFFF.toInt()
    private val black = 0xFF000000.toInt()

    @Test
    fun packageConstantsKeepTheirValues() {
        assertEquals("com.tencent.mobileqq", MonoIconPackageRules.QQ_PACKAGE)
        assertEquals("com.larus.nova", MonoIconPackageRules.DOUBAO_PACKAGE)
        assertEquals("com.dragon.read", MonoIconPackageRules.FANQIE_PACKAGE)
        assertEquals("com.sankuai.meituan", MonoIconPackageRules.MEITUAN_PACKAGE)
        assertEquals("doubao_notification_logo", MonoIconPackageRules.DOUBAO_LOGO_RESOURCE)
        assertEquals("android", MonoIconPackageRules.ANDROID_PACKAGE)
        assertEquals("com.android.shell", MonoIconPackageRules.SHELL_PACKAGE)
        assertEquals("com.android.systemui", MonoIconPackageRules.SYSTEMUI_PACKAGE)
    }

    @Test
    fun providedLogoTableCoversTenPackages() {
        val table = MonoIconPackageRules.PROVIDED_LOGO_RESOURCES
        assertEquals(10, table.size)
        assertEquals("honor_of_kings_notification_logo", table["com.tencent.tmgp.sgame"])
        assertEquals("game_for_peace_notification_logo", table["com.tencent.tmgp.pubgmhd"])
        assertEquals("game_for_peace_notification_logo", table["com.tencent.tmgp.pubgm"])
        assertEquals("lol_mobile_notification_logo", table["com.tencent.lolm"])
        // 表保持插入顺序，核对时与登记顺序一致
        assertEquals("com.tencent.tmgp.sgame", table.keys.first())
        for ((packageName, resource) in table) {
            assertTrue(resource.endsWith("_notification_logo"))
            assertFalse(packageName.isEmpty())
        }
    }

    @Test
    fun gameLogoPackagesDeriveFromLogoTable() {
        assertEquals(
            MonoIconPackageRules.PROVIDED_LOGO_RESOURCES.keys,
            MonoIconPackageRules.GAME_LOGO_PACKAGES,
        )
        for (packageName in MonoIconPackageRules.GAME_LOGO_PACKAGES) {
            assertTrue(MonoIconPackageRules.usesProvidedGameLogo(packageName))
            assertEquals(
                MonoIconPackageRules.PROVIDED_LOGO_RESOURCES[packageName],
                MonoIconPackageRules.gameLogoResourceName(packageName),
            )
        }
        assertFalse(MonoIconPackageRules.usesProvidedGameLogo(null))
        assertFalse(MonoIconPackageRules.usesProvidedGameLogo(unknown))
        assertNull(MonoIconPackageRules.gameLogoResourceName(null))
        assertNull(MonoIconPackageRules.gameLogoResourceName(unknown))
    }

    @Test
    fun appSpecificBranchesMatchOnlyTheirPackage() {
        assertTrue(MonoIconPackageRules.isAlwaysSolidSilhouette(MonoIconPackageRules.QQ_PACKAGE))
        assertFalse(MonoIconPackageRules.isAlwaysSolidSilhouette(null))
        assertFalse(MonoIconPackageRules.isAlwaysSolidSilhouette(unknown))
        assertTrue(MonoIconPackageRules.usesProvidedDoubaoLogo(MonoIconPackageRules.DOUBAO_PACKAGE))
        assertTrue(MonoIconPackageRules.usesOriginalAppIconSilhouette(MonoIconPackageRules.DOUBAO_PACKAGE))
        assertFalse(MonoIconPackageRules.usesProvidedDoubaoLogo(MonoIconPackageRules.QQ_PACKAGE))
        assertFalse(MonoIconPackageRules.usesOriginalAppIconSilhouette(MonoIconPackageRules.QQ_PACKAGE))
        // 微信与 DSH 走默认应用图标策略，没有任何特殊分支
        for (pkg in listOf("com.tencent.mm", "app.dsh.mobile")) {
            assertFalse(MonoIconPackageRules.isAlwaysSolidSilhouette(pkg))
            assertFalse(MonoIconPackageRules.usesProvidedDoubaoLogo(pkg))
            assertFalse(MonoIconPackageRules.usesProvidedGameLogo(pkg))
            assertFalse(MonoIconPackageRules.usesOriginalAppIconSilhouette(pkg))
        }
    }

    @Test
    fun onlyQqFillsEnclosedHolesOnBothPages() {
        val qq = MonoIconPackageRules.QQ_PACKAGE
        assertTrue(MonoIconPackageRules.shouldFillEnclosedHoles(white, qq))
        assertTrue(MonoIconPackageRules.shouldFillEnclosedHoles(black, qq))
        // 通知包名与图标视图包名同时传入时任一命中 QQ 即填
        assertTrue(MonoIconPackageRules.shouldFillEnclosedHoles(white, qq, null))
        assertTrue(MonoIconPackageRules.shouldFillEnclosedHoles(white, unknown, qq))
    }

    @Test
    fun fanqieDoubaoAndDefaultAppsNeverFillHoles() {
        for (color in listOf(white, black)) {
            assertFalse(MonoIconPackageRules.shouldFillEnclosedHoles(color, MonoIconPackageRules.FANQIE_PACKAGE))
            assertFalse(MonoIconPackageRules.shouldFillEnclosedHoles(color, MonoIconPackageRules.DOUBAO_PACKAGE))
            assertFalse(MonoIconPackageRules.shouldFillEnclosedHoles(color, unknown))
            assertFalse(MonoIconPackageRules.shouldFillEnclosedHoles(color, "com.tencent.mm"))
            assertFalse(MonoIconPackageRules.shouldFillEnclosedHoles(color, null as String?))
            assertFalse(MonoIconPackageRules.shouldFillEnclosedHoles(color))
        }
    }

    @Test
    fun fanqieAndDoubaoTakePrecedenceOverQq() {
        val qq = MonoIconPackageRules.QQ_PACKAGE
        assertFalse(MonoIconPackageRules.shouldFillEnclosedHoles(white, qq, MonoIconPackageRules.FANQIE_PACKAGE))
        assertFalse(MonoIconPackageRules.shouldFillEnclosedHoles(white, MonoIconPackageRules.FANQIE_PACKAGE, qq))
        assertFalse(MonoIconPackageRules.shouldFillEnclosedHoles(white, qq, MonoIconPackageRules.DOUBAO_PACKAGE))
    }

    @Test
    fun plateInkExtractionSkipsFanqieQqAndDoubao() {
        assertTrue(MonoIconPackageRules.allowsPlateInkExtraction())
        assertTrue(MonoIconPackageRules.allowsPlateInkExtraction(unknown))
        assertTrue(MonoIconPackageRules.allowsPlateInkExtraction(null))
        assertFalse(MonoIconPackageRules.allowsPlateInkExtraction(MonoIconPackageRules.FANQIE_PACKAGE))
        assertFalse(MonoIconPackageRules.allowsPlateInkExtraction(MonoIconPackageRules.QQ_PACKAGE))
        assertFalse(MonoIconPackageRules.allowsPlateInkExtraction(MonoIconPackageRules.DOUBAO_PACKAGE))
        assertFalse(MonoIconPackageRules.allowsPlateInkExtraction(unknown, MonoIconPackageRules.QQ_PACKAGE))
    }

    @Test
    fun systemComponentsUseNotificationIconEvenWithoutSystemFlag() {
        assertTrue(MonoIconPackageRules.usesNotificationIconSource("android", isSystemPackage = false))
        assertTrue(MonoIconPackageRules.usesNotificationIconSource("com.android.shell", isSystemPackage = false))
        assertTrue(MonoIconPackageRules.usesNotificationIconSource("com.android.systemui", isSystemPackage = false))
        assertTrue(MonoIconPackageRules.usesNotificationIconSource(unknown, isSystemPackage = true))
        // 第三方应用保持应用图标为唯一来源
        assertFalse(MonoIconPackageRules.usesNotificationIconSource(unknown, isSystemPackage = false))
        assertFalse(MonoIconPackageRules.usesNotificationIconSource(null, isSystemPackage = true))
        assertFalse(MonoIconPackageRules.usesNotificationIconSource("", isSystemPackage = true))
    }

    @Test
    fun adaptedPackagesKeepTheirChainEvenAsSystemApps() {
        val adapted = MonoIconPackageRules.ADAPTED_PACKAGES
        assertTrue(adapted.containsAll(MonoIconPackageRules.GAME_LOGO_PACKAGES))
        assertTrue(adapted.containsAll(MonoIconPackageRules.HAND_DRAWN_PACKAGES))
        assertFalse(adapted.contains(unknown))
        for (pkg in listOf(
            MonoIconPackageRules.QQ_PACKAGE,
            MonoIconPackageRules.DOUBAO_PACKAGE,
            MonoIconPackageRules.FANQIE_PACKAGE,
            MonoIconPackageRules.MEITUAN_PACKAGE,
        )) {
            assertTrue(adapted.contains(pkg))
        }
        // 已登记适配的包名即使被判定为系统包，也不改用通知自带图标
        for (pkg in adapted) {
            assertFalse(pkg, MonoIconPackageRules.usesNotificationIconSource(pkg, isSystemPackage = true))
        }
    }

    @Test
    fun handDrawnPackagesFollowTheSinglePackageTable() {
        assertEquals(NotificationIconPackages.HAND_DRAWN_PACKAGES, MonoIconPackageRules.HAND_DRAWN_PACKAGES)
        assertTrue(MonoIconPackageRules.HAND_DRAWN_PACKAGES.contains("com.android.mms"))
    }
}

// ==== 来源：logic/MonoIconPixelMathTest.kt ====
/**
 * 像素基础量的纯逻辑回归：
 * 1. 亮度按 299 / 587 / 114 加权，alpha 不参与；
 * 2. 目标色明暗以亮度 128 为界；
 * 3. 色差取三个通道差值的最大值，alpha 不参与；
 * 4. 透明阈值与亮色目标界的取值。
 */
class MonoIconPixelMathTest {

    private val black = 0xFF000000.toInt()
    private val white = 0xFFFFFFFF.toInt()

    @Test
    fun lumaIsWeightedByChannelAndIgnoresAlpha() {
        assertEquals(0, MonoIconPixelMath.lumaOf(black))
        assertEquals(255, MonoIconPixelMath.lumaOf(white))
        assertEquals(76, MonoIconPixelMath.lumaOf(0xFFFF0000.toInt()))
        assertEquals(149, MonoIconPixelMath.lumaOf(0xFF00FF00.toInt()))
        assertEquals(29, MonoIconPixelMath.lumaOf(0xFF0000FF.toInt()))
        assertEquals(128, MonoIconPixelMath.lumaOf(0xFF808080.toInt()))
        // alpha 不参与：同一 RGB 的透明像素与不透明像素亮度相同
        assertEquals(
            MonoIconPixelMath.lumaOf(0xFF3366CC.toInt()),
            MonoIconPixelMath.lumaOf(0x003366CC),
        )
    }

    @Test
    fun targetLumaSharesLumaFormula() {
        assertEquals(
            MonoIconPixelMath.lumaOf(0xFF123456.toInt()),
            MonoIconPixelMath.targetLuma(0xFF123456.toInt()),
        )
        assertEquals(255, MonoIconPixelMath.targetLuma(white))
    }

    @Test
    fun lightTargetStartsAtLuma128() {
        assertFalse(MonoIconPixelMath.isLightTarget(0xFF7F7F7F.toInt()))
        assertTrue(MonoIconPixelMath.isLightTarget(0xFF808080.toInt()))
        assertFalse(MonoIconPixelMath.isLightTarget(black))
        assertTrue(MonoIconPixelMath.isLightTarget(white))
    }

    @Test
    fun colorDistanceIsLargestChannelDifference() {
        assertEquals(0, MonoIconPixelMath.colorDistance(white, white))
        assertEquals(255, MonoIconPixelMath.colorDistance(0xFFFF0000.toInt(), 0xFF0000FF.toInt()))
        assertEquals(16, MonoIconPixelMath.colorDistance(0xFF102030.toInt(), 0xFF203040.toInt()))
        assertEquals(200, MonoIconPixelMath.colorDistance(black, 0xFF00C800.toInt()))
        // alpha 不参与
        assertEquals(0, MonoIconPixelMath.colorDistance(0x00123456, 0xFF123456.toInt()))
    }

    @Test
    fun thresholdsKeepTheirValues() {
        assertEquals(128, MonoIconPixelMath.LIGHT_TARGET_LUMA)
        assertEquals(8, MonoIconPixelMath.TRANSPARENT_ALPHA)
    }
}

// ==== 来源：logic/MonoIconSupersamplingTest.kt ====
/**
 * 超采样参数与预乘下采样的纯逻辑回归：
 * 1. 表面参数按画布尺寸做下限与上限约束，默认超采样 3 倍；
 * 2. 下采样按 factor×factor 方框取平均：alpha 取均值，RGB 取预乘后的均值；
 * 3. 完全透明的像素不参与 RGB 平均，避免暗边；
 * 4. 尺寸或倍数不满足时原样返回输入数组。
 */
class MonoIconSupersamplingTest {

    private val black = 0xFF000000.toInt()
    private val white = 0xFFFFFFFF.toInt()

    @Test
    fun surfacePlanUsesSupersampleByDefault() {
        assertEquals(3, MonoIconSupersampling.SUPERSAMPLE)
        val statusBar = MonoIconSupersampling.planMonoIconSurface(70, 52)
        assertEquals(MonoIconLogic.MonoIconSurface(70, 52), statusBar)
        assertEquals(210, statusBar.renderCanvasPx)
        assertEquals(156, statusBar.renderTargetHeightPx)
        val scroll = MonoIconSupersampling.planMonoIconSurface(72)
        assertEquals(0, scroll.targetHeightPx)
        assertEquals(216, scroll.renderCanvasPx)
        assertEquals(0, scroll.renderTargetHeightPx)
    }

    @Test
    fun surfacePlanClampsCanvasAndTarget() {
        assertEquals(
            MonoIconLogic.MonoIconSurface(1, 1, 3),
            MonoIconSupersampling.planMonoIconSurface(0, 100),
        )
        assertEquals(
            MonoIconLogic.MonoIconSurface(1, 0, 3),
            MonoIconSupersampling.planMonoIconSurface(-5),
        )
        assertEquals(
            MonoIconLogic.MonoIconSurface(50, 50, 3),
            MonoIconSupersampling.planMonoIconSurface(50, 80),
        )
        assertEquals(
            MonoIconLogic.MonoIconSurface(50, 0, 3),
            MonoIconSupersampling.planMonoIconSurface(50, -3),
        )
        assertEquals(
            MonoIconLogic.MonoIconSurface(50, 20, 4),
            MonoIconSupersampling.planMonoIconSurface(50, 20, supersample = 4),
        )
        assertEquals(
            MonoIconLogic.MonoIconSurface(50, 20, 1),
            MonoIconSupersampling.planMonoIconSurface(50, 20, supersample = 0),
        )
    }

    @Test
    fun downsampleReturnsInputWhenNotApplicable() {
        val pixels = IntArray(9) { red() }
        assertSame(pixels, MonoIconSupersampling.downsamplePremultiplied(pixels, 3, 3, 1))
        assertSame(pixels, MonoIconSupersampling.downsamplePremultiplied(pixels, 3, 3, 0))
        assertSame(pixels, MonoIconSupersampling.downsamplePremultiplied(pixels, 0, 3, 3))
        assertSame(pixels, MonoIconSupersampling.downsamplePremultiplied(pixels, 3, -1, 3))
        // 数组不足 4×3
        assertSame(pixels, MonoIconSupersampling.downsamplePremultiplied(pixels, 4, 3, 3))
        // 4 不能被 3 整除
        assertSame(pixels, MonoIconSupersampling.downsamplePremultiplied(pixels, 4, 2, 3))
    }

    @Test
    fun downsampleAveragesOpaqueBlocks() {
        assertArrayEquals(
            intArrayOf(red()),
            MonoIconSupersampling.downsamplePremultiplied(IntArray(9) { red() }, 3, 3, 3),
        )
        // 4 个白 + 5 个黑：RGB 均值 255 × 4 / 9 = 113
        val mixed = IntArray(9) { index -> if (index < 4) white else black }
        assertArrayEquals(
            intArrayOf(0xFF717171.toInt()),
            MonoIconSupersampling.downsamplePremultiplied(mixed, 3, 3, 3),
        )
        // 半透明红：alpha 均值 128，RGB 仍为纯红
        val half = IntArray(9) { 0x80FF0000.toInt() }
        assertArrayEquals(
            intArrayOf(0x80FF0000.toInt()),
            MonoIconSupersampling.downsamplePremultiplied(half, 3, 3, 3),
        )
    }

    @Test
    fun downsampleSkipsFullyTransparentPixels() {
        // 1 个不透明白 + 8 个透明：alpha 255 / 9 = 28，RGB 仍为白
        val single = IntArray(9).also { it[4] = white }
        assertArrayEquals(
            intArrayOf(0x1CFFFFFF),
            MonoIconSupersampling.downsamplePremultiplied(single, 3, 3, 3),
        )
        // 透明像素自带的 RGB 不参与平均，不会混入蓝色
        val dirty = IntArray(9) { 0x000000FF }.also { it[4] = red() }
        assertArrayEquals(
            intArrayOf(0x1CFF0000),
            MonoIconSupersampling.downsamplePremultiplied(dirty, 3, 3, 3),
        )
        // 1 个白 + 1 个黑 + 7 个透明：alpha 510 / 9 = 56，RGB 255 × 255 / 510 = 127
        val two = IntArray(9).also {
            it[0] = white
            it[1] = black
        }
        assertArrayEquals(
            intArrayOf(0x387F7F7F),
            MonoIconSupersampling.downsamplePremultiplied(two, 3, 3, 3),
        )
        // 整块全透明时输出 0
        assertArrayEquals(
            intArrayOf(0),
            MonoIconSupersampling.downsamplePremultiplied(IntArray(9), 3, 3, 3),
        )
    }

    @Test
    fun downsampleHandlesFactorTwo() {
        // 4×2 → 2×1：左块全白，右块全黑
        val pixels = intArrayOf(white, white, black, black, white, white, black, black)
        assertArrayEquals(
            intArrayOf(white, black),
            MonoIconSupersampling.downsamplePremultiplied(pixels, 4, 2, 2),
        )
    }

    private fun red(): Int = 0xFFFF0000.toInt()
}

// ==== 来源：logic/MonoIconTintRulesTest.kt ====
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

// ==== 来源：logic/MonoIconViewRulesTest.kt ====
/**
 * 视图级判定的纯逻辑回归：
 * 1. StatusBarIconView 系按自身与父类的类名识别；
 * 2. 锁屏 / 息屏显示按根视图类名识别，状态栏窗口根不算；
 * 3. 系统应用按系统标志或 uid 识别；
 * 4. 图标色的可用性与息屏显示图标行的容量。
 */
class MonoIconViewRulesTest {

    @Test
    fun statusBarIconViewIsRecognizedAlongHierarchy() {
        assertTrue(
            MonoIconViewRules.isStatusBarIconViewClass(
                listOf("com.android.systemui.statusbar.StatusBarIconView"),
            ),
        )
        // ColorOS 17 的 StatIconView：自身类名不含，父类含
        assertTrue(
            MonoIconViewRules.isStatusBarIconViewClass(
                listOf(
                    "com.oplus.systemui.statusbar.phone.OplusStatusBarIconView",
                    "com.android.systemui.statusbar.StatusBarIconView",
                    "android.widget.ImageView",
                ),
            ),
        )
        assertFalse(MonoIconViewRules.isStatusBarIconViewClass(listOf("android.widget.ImageView")))
        assertFalse(MonoIconViewRules.isStatusBarIconViewClass(emptyList()))
    }

    @Test
    fun keyguardRootsAreRecognizedByName() {
        assertTrue(MonoIconViewRules.isKeyguardRoot("com.android.systemui.statusbar.phone.KeyguardRootView"))
        assertTrue(MonoIconViewRules.isKeyguardRoot("com.android.keyguard.KeyguardView"))
        assertTrue(MonoIconViewRules.isKeyguardRoot("com.oplus.keyguard.KeyguardScene"))
        // 息屏显示自己的容器：类名不分大小写含 aod
        assertTrue(MonoIconViewRules.isKeyguardRoot("com.oplus.systemui.aod.AodRootView"))
        assertTrue(MonoIconViewRules.isKeyguardRoot("com.android.systemui.AODContainer"))
        // 主状态栏窗口根与通知中心根都不算
        assertFalse(MonoIconViewRules.isKeyguardRoot("com.android.systemui.statusbar.phone.StatusBarWindowView"))
        assertFalse(MonoIconViewRules.isKeyguardRoot("com.android.systemui.shade.NotificationShadeWindowView"))
    }

    @Test
    fun systemSourceAppNeedsSystemFlagOrSystemUid() {
        assertTrue(MonoIconViewRules.isSystemSourceApp(hasSystemFlag = true, uid = 10123))
        assertTrue(MonoIconViewRules.isSystemSourceApp(hasSystemFlag = false, uid = 9999))
        assertFalse(MonoIconViewRules.isSystemSourceApp(hasSystemFlag = false, uid = 10000))
        assertFalse(MonoIconViewRules.isSystemSourceApp(hasSystemFlag = false, uid = 10234))
    }

    @Test
    fun colorIsUsableOnlyWithAlpha() {
        assertFalse(MonoIconViewRules.hasAlpha(0))
        assertFalse(MonoIconViewRules.hasAlpha(0x00FFFFFF))
        assertTrue(MonoIconViewRules.hasAlpha(0x01000000))
        assertFalse(MonoIconViewRules.hasStatusBarColor(MonoIconViewRules.COLOR_UNSET))
        assertFalse(MonoIconViewRules.hasStatusBarColor(0))
        assertTrue(MonoIconViewRules.hasStatusBarColor(0xFF000000.toInt()))
    }

    @Test
    fun aodIconRowIsFullFromSixthIcon() {
        assertFalse(MonoIconViewRules.isAodIconRowFull(0))
        assertFalse(MonoIconViewRules.isAodIconRowFull(5))
        assertTrue(MonoIconViewRules.isAodIconRowFull(6))
    }

    @Test
    fun aodColorFallbackOrderIsStable() {
        assertEquals(
            listOf("mIconColor", "mDrawableColor", "mDecorColor", "mStaticDrawableColor"),
            MonoIconViewRules.COLOR_FIELDS.toList(),
        )
    }
}

// ==== 来源：logic/NetSpeedRulesTest.kt ====
/**
 * 网速刷新采样接口筛选的回归：
 * 高通（rmnet_data）与 MTK/天玑（ccmni）两族蜂窝前缀都计入，WiFi/有线计入；
 * 回环、虚拟网桥、隧道与重复统计的内部接口都不计入。
 */
class NetSpeedRulesTest {
    @Test
    fun snapdragonAndWifiInterfacesAreCounted() {
        assertTrue(NetSpeedRules.isPhysicalIface("wlan0"))
        assertTrue(NetSpeedRules.isPhysicalIface("wlan1"))
        assertTrue(NetSpeedRules.isPhysicalIface("eth0"))
        // 高通蜂窝出口
        assertTrue(NetSpeedRules.isPhysicalIface("rmnet_data0"))
        assertTrue(NetSpeedRules.isPhysicalIface("rmnet_data5"))
    }

    @Test
    fun mediatekDimensityCellularInterfacesAreCounted() {
        // MTK/天玑机型的蜂窝出口前缀：缺 ccmni 时天玑机型蜂窝流量不计
        assertTrue(NetSpeedRules.isPhysicalIface("ccmni0"))
        assertTrue(NetSpeedRules.isPhysicalIface("ccmni1"))
        assertTrue(NetSpeedRules.isPhysicalIface("ccmni2"))
        // 天玑机型 WiFi 仍走 wlan 前缀
        assertTrue(NetSpeedRules.isPhysicalIface("wlan0"))
    }

    @Test
    fun virtualTunnelAndInternalInterfacesAreRejected() {
        assertFalse(NetSpeedRules.isPhysicalIface("lo"))
        assertFalse(NetSpeedRules.isPhysicalIface("dummy0"))
        assertFalse(NetSpeedRules.isPhysicalIface("ifb0"))
        assertFalse(NetSpeedRules.isPhysicalIface("ifb1"))
        assertFalse(NetSpeedRules.isPhysicalIface("tun0"))
        assertFalse(NetSpeedRules.isPhysicalIface("tunl0"))
        assertFalse(NetSpeedRules.isPhysicalIface("p2p0"))
        assertFalse(NetSpeedRules.isPhysicalIface("wifi-aware0"))
        // 高通内部/反向接口不是物理出口，不能被当作 rmnet_data 计入
        assertFalse(NetSpeedRules.isPhysicalIface("rmnet_ipa0"))
        assertFalse(NetSpeedRules.isPhysicalIface("r_rmnet_data1"))
        assertFalse(NetSpeedRules.isPhysicalIface(""))
    }
}

// ==== 来源：logic/NotificationIconOverrideGlyphDataTest.kt ====
/** 通知图标字形数据表：描摹数据与包名表一致，手写轮廓的坐标成对且落在 24 网格内。 */
class NotificationIconOverrideGlyphDataTest {

    @Test
    fun tracedGlyphsMatchThePackageTable() {
        assertEquals(NotificationIconPackages.TRACED_PACKAGES, NotificationIconOverrideGlyphData.TRACED_GLYPHS.keys)
        for ((pkg, data) in NotificationIconOverrideGlyphData.TRACED_GLYPHS) {
            assertTrue("描摹数据为空：" + pkg, data.isNotBlank())
        }
    }

    @Test
    fun contourTablesHoldCoordinatePairsInsideTheGrid() {
        // 轮廓表按 x,y 交替存放；长度为奇数时末尾的孤立坐标不会进入 Path
        assertContours(NotificationIconOverrideGlyphData.CC_CONTOURS, expectedContours = 2)
        assertContours(NotificationIconOverrideGlyphData.TAOBAO_CONTOURS, expectedContours = 4)
    }

    private fun assertContours(contours: Array<FloatArray>, expectedContours: Int) {
        assertEquals(expectedContours, contours.size)
        for (contour in contours) {
            assertEquals("轮廓坐标应成对", 0, contour.size % 2)
            assertTrue("每条轮廓至少 3 个点", contour.size >= 6)
            var index = 0
            while (index + 1 < contour.size) {
                val x = contour[index]
                val y = contour[index + 1]
                assertTrue("x 超出 24 网格：" + x, x in 0f..24f)
                assertTrue("y 超出 24 网格：" + y, y in 0f..24f)
                index += 2
            }
        }
    }
}

// ==== 来源：logic/NotificationIconOverrideRulesTest.kt ====
/** 通知图标字形的选择规则：候选顺序、未接来电与软件更新的元数据识别、按包名匹配。 */
class NotificationIconOverrideRulesTest {

    private val rules = NotificationIconOverrideRules

    private fun handDrawnGlyph(
        pkg: String?,
        category: String? = null,
        tag: String? = null,
        channel: String? = null,
    ): NotificationIconOverrideGlyph? =
        (rules.select(pkg, category, tag, channel) as? NotificationIconOverrideSelection.HandDrawn)?.glyph

    @Test
    fun missedCallIsSelectedBeforePackageTables() {
        // 未接来电排在候选顺序最前：包名已登记手绘或描摹字形时仍然返回听筒
        assertEquals(NotificationIconOverrideGlyph.PHONE, handDrawnGlyph("com.jingdong.app.mall", "missed_call"))
        assertEquals(NotificationIconOverrideGlyph.PHONE, handDrawnGlyph("com.android.mms", category = "missed_call"))
        assertEquals(NotificationIconOverrideGlyph.PHONE, handDrawnGlyph(null, "missed_call", null, null))
        // ColorOS 的未接来电通知靠 tag 与 channel 识别，字段不分大小写
        assertEquals(
            NotificationIconOverrideGlyph.PHONE,
            handDrawnGlyph("com.android.contacts", null, "MissedCallNotifierImplExt", null),
        )
        assertEquals(
            NotificationIconOverrideGlyph.PHONE,
            handDrawnGlyph(null, null, null, "contacts_missed_call_notification_channel_id"),
        )
    }

    @Test
    fun missedCallIsNotMatchedByUnrelatedMetadata() {
        // 普通的来电类字段不含 missed call 字样，不触发听筒字形
        assertEquals(NotificationIconOverrideSelection.None, rules.select(null, "call", "CallNotifier", "call_channel"))
        assertEquals(NotificationIconOverrideSelection.None, rules.select(null, "msg", "tag", "channel"))
        assertEquals(NotificationIconOverrideSelection.None, rules.select(null, null, null, null))
    }

    @Test
    fun handDrawnGlyphsMatchByPackageNameInRegistryOrder() {
        val expected =
            listOf(
                "com.android.mms" to NotificationIconOverrideGlyph.CHAT,
                "com.google.android.apps.messaging" to NotificationIconOverrideGlyph.CHAT,
                "com.oneplus.community" to NotificationIconOverrideGlyph.ONEPLUS_COMMUNITY,
                "cn.ccspeed.hw" to NotificationIconOverrideGlyph.CC,
                "com.oppo.market" to NotificationIconOverrideGlyph.APP_STORE,
                "com.android.deskclock" to NotificationIconOverrideGlyph.CLOCK,
                "com.coloros.gallery3d" to NotificationIconOverrideGlyph.GALLERY,
                "com.taobao.taobao" to NotificationIconOverrideGlyph.TAOBAO,
                "com.baidu.netdisk" to NotificationIconOverrideGlyph.BAIDU_NETDISK,
                "com.oplus.weather" to NotificationIconOverrideGlyph.WEATHER,
                "com.coloros.securitypermission" to NotificationIconOverrideGlyph.SECURITY_PERMISSION,
            )
        for ((pkg, glyph) in expected) {
            assertEquals(pkg, glyph, handDrawnGlyph(pkg))
        }
        // 登记顺序即匹配顺序
        assertEquals(
            listOf(
                NotificationIconOverrideGlyph.CHAT,
                NotificationIconOverrideGlyph.ONEPLUS_COMMUNITY,
                NotificationIconOverrideGlyph.CC,
                NotificationIconOverrideGlyph.APP_STORE,
                NotificationIconOverrideGlyph.CLOCK,
                NotificationIconOverrideGlyph.GALLERY,
                NotificationIconOverrideGlyph.TAOBAO,
                NotificationIconOverrideGlyph.BAIDU_NETDISK,
                NotificationIconOverrideGlyph.WEATHER,
                NotificationIconOverrideGlyph.SECURITY_PERMISSION,
            ),
            NotificationIconOverrideRules.HAND_DRAWN_GLYPHS.map { it.second },
        )
    }

    @Test
    fun tracedGlyphsAreSelectedByPackageName() {
        for ((pkg, data) in NotificationIconOverrideGlyphData.TRACED_GLYPHS) {
            val selection = rules.select(pkg, null, null, null)
            assertTrue(pkg, selection is NotificationIconOverrideSelection.Traced)
            assertEquals(data, (selection as NotificationIconOverrideSelection.Traced).data)
        }
    }

    @Test
    fun softwareUpdateMatchesByPackageThenByMetadata() {
        for (pkg in listOf("com.oplus.ota", "com.oplus.romupdate", "com.oplus.cota")) {
            assertEquals(pkg, NotificationIconOverrideGlyph.SOFTWARE_UPDATE, handDrawnGlyph(pkg))
        }
        // 各机型 OTA 的 channel / tag / category 不统一，关键词不分大小写
        for (channel in listOf("software_update", "SoftwareUpdate", "OTA_UPDATE", "rom_update")) {
            assertEquals(channel, NotificationIconOverrideGlyph.SOFTWARE_UPDATE, handDrawnGlyph(null, channel = channel))
        }
        assertEquals(
            NotificationIconOverrideGlyph.SOFTWARE_UPDATE,
            handDrawnGlyph(null, category = "softwareupdate"),
        )
        assertEquals(NotificationIconOverrideGlyph.SOFTWARE_UPDATE, handDrawnGlyph(null, tag = "ROM_UPDATE"))
        // 只含 ota 或 update 的字段不算软件更新，否则 rotation 一类的字段会被误判
        assertEquals(NotificationIconOverrideSelection.None, rules.select(null, null, "rotation", null))
        assertEquals(NotificationIconOverrideSelection.None, rules.select(null, "update", null, null))
    }

    @Test
    fun packageTablesWinOverSoftwareUpdateMetadata() {
        // 手绘登记表与描摹数据表都排在软件更新的元数据识别之前
        val traced = rules.select("com.jingdong.app.mall", null, null, "ota_update")
        assertTrue(traced is NotificationIconOverrideSelection.Traced)
        assertEquals(
            NotificationIconOverrideGlyph.CC,
            handDrawnGlyph("cn.ccspeed.hw", channel = "ota_update"),
        )
    }

    @Test
    fun registryIsConsistentWithGlyphKindsAndTables() {
        val handDrawnPackages = NotificationIconOverrideRules.HAND_DRAWN_GLYPHS.flatMap { it.first }
        // 同一个包名只登记一次，重复登记时后一条永远不会命中
        assertEquals(handDrawnPackages.size, handDrawnPackages.toSet().size)
        // 未接来电与软件更新只按通知元数据识别，其余字形种类都必须在登记表里有一个构造函数
        val expectedGlyphs =
            NotificationIconOverrideGlyph.values()
                .filter { it != NotificationIconOverrideGlyph.PHONE && it != NotificationIconOverrideGlyph.SOFTWARE_UPDATE }
                .toSet()
        assertEquals(expectedGlyphs, NotificationIconOverrideRules.HAND_DRAWN_GLYPHS.map { it.second }.toSet())
        // 手绘登记表与描摹数据表的包名互不重叠，两表的先后顺序因此不影响结果
        for (pkg in NotificationIconOverrideGlyphData.TRACED_GLYPHS.keys) {
            assertFalse(pkg, pkg in handDrawnPackages)
        }
        // 按包名匹配与登记表一致：没有通知元数据时每个手绘包名都返回登记的字形
        for ((packages, glyph) in NotificationIconOverrideRules.HAND_DRAWN_GLYPHS) {
            for (pkg in packages) {
                assertEquals(pkg, glyph, handDrawnGlyph(pkg))
            }
        }
    }

    @Test
    fun packageOverrideFlagsFollowTheTables() {
        val traced = NotificationIconOverrideGlyphData.TRACED_GLYPHS.keys
        assertEquals(NotificationIconPackages.TRACED_PACKAGES, traced)
        val all = NotificationIconPackages.HAND_DRAWN_PACKAGES
        for (pkg in all) {
            assertTrue(pkg, rules.hasPackageOverride(pkg))
        }
        for (pkg in traced) {
            assertTrue(pkg, rules.isTracedGlyph(pkg))
        }
        for (pkg in all - traced) {
            assertFalse(pkg, rules.isTracedGlyph(pkg))
        }
        // 没有登记的包名（含空包名与 null）不命中任何字形表
        for (pkg in listOf(null, "", "com.sankuai.meituan", "com.larus.nova", "com.tencent.mm")) {
            assertFalse("unexpected override for " + pkg, rules.hasPackageOverride(pkg))
            assertFalse("unexpected traced glyph for " + pkg, rules.isTracedGlyph(pkg))
            assertEquals(NotificationIconOverrideSelection.None, rules.select(pkg, null, null, null))
        }
    }
}

// ==== 来源：logic/NotificationIconOverrideTracedDataTest.kt ====
/** 通知图标描摹数据串的解析：环的分隔、两种数据格式、不成环的数据丢弃。 */
class NotificationIconOverrideTracedDataTest {

    private fun loops(data: String): List<List<Pair<Float, Float>>> =
        NotificationIconOverrideTracedData.loops(data)

    @Test
    fun parsesHandWrittenPairs() {
        val loops = loops("1,2 3,4 5,6|7,8 9,10 11,12")
        assertEquals(2, loops.size)
        assertEquals(listOf(1f to 2f, 3f to 4f, 5f to 6f), loops[0])
        assertEquals(listOf(7f to 8f, 9f to 10f, 11f to 12f), loops[1])
    }

    @Test
    fun parsesTracerOutputWithMoveToSeparators() {
        // 描摹工具输出 'M x,y L x,y … Z'：环由 ' M' 分隔，解析前归一成 '|'
        val loops = loops("M1,2L3,4L5,6Z M7,8L9,10L11,12Z")
        assertEquals(2, loops.size)
        assertEquals(listOf(1f to 2f, 3f to 4f, 5f to 6f), loops[0])
        assertEquals(listOf(7f to 8f, 9f to 10f, 11f to 12f), loops[1])
    }

    @Test
    fun separatorGluedToCoordinateStillSplitsLoops() {
        // 数据里 '|' 两侧可能没有空格（如 5,6|7,8）：先按 '|' 分环，再从每环里取坐标
        val loops = loops("1,2 3,4 5,6|7,8 9,10 11,12|13,14 15,16 17,18")
        assertEquals(3, loops.size)
        assertEquals(13f to 14f, loops[2][0])
    }

    @Test
    fun dropsLoopsWithFewerThanThreePoints() {
        val loops = loops("1,2 3,4|5,6 7,8 9,10|1,1 2,2")
        assertEquals(1, loops.size)
        assertEquals(listOf(5f to 6f, 7f to 8f, 9f to 10f), loops[0])
        assertEquals(emptyList<List<Pair<Float, Float>>>(), loops(""))
        assertEquals(0, loops("1,1 2,2").size)
    }

    @Test
    fun keepsNegativeAndDecimalCoordinates() {
        val loops = loops("-1.5,2.25 3,4.5 5,-6")
        assertEquals(1, loops.size)
        assertEquals(listOf(-1.5f to 2.25f, 3f to 4.5f, 5f to -6f), loops[0])
    }

    @Test
    fun everyRegisteredGlyphFormsRings() {
        // 环数是登记数据的回归值：中国电信与 Nano 是单环，支付宝 2 环，美团外卖 3 环，
        // FinShell 钱包 7 环，闲鱼 3 环（外轮廓 + 两颗眼球）
        val expectedLoops =
            mapOf(
                NotificationIconPackages.JD_PACKAGE to 5,
                NotificationIconPackages.MEITUAN_TAKEOUT_PACKAGE to 3,
                NotificationIconPackages.ALIPAY_PACKAGE to 2,
                NotificationIconPackages.CHINA_TELECOM_PACKAGE to 1,
                NotificationIconPackages.FINSHELL_WALLET_PACKAGE to 7,
                NotificationIconPackages.PINDUODUO_PACKAGE to 33,
                NotificationIconPackages.IDLEFISH_PACKAGE to 3,
                NotificationIconPackages.NANO_PACKAGE to 1,
            )
        assertEquals(expectedLoops.keys, NotificationIconOverrideGlyphData.TRACED_GLYPHS.keys)
        for ((pkg, data) in NotificationIconOverrideGlyphData.TRACED_GLYPHS) {
            val loops = loops(data)
            assertEquals("环数：" + pkg, expectedLoops.getValue(pkg), loops.size)
            for (loop in loops) {
                assertTrue("每条闭合环至少 3 个点：" + pkg, loop.size >= 3)
                for ((x, y) in loop) {
                    assertTrue("坐标应为有限值：" + pkg + " " + x + "," + y, x.isFinite() && y.isFinite())
                }
            }
        }
    }

    @Test
    fun documentedPointCountsStayStable() {
        // 中国电信 79 点、闲鱼 95 点、Nano 109 点：点数变化说明描摹数据被改动
        assertEquals(79, loops(NotificationIconOverrideGlyphData.TRACED_GLYPHS.getValue(NotificationIconPackages.CHINA_TELECOM_PACKAGE)).single().size)
        assertEquals(95, loops(NotificationIconOverrideGlyphData.TRACED_GLYPHS.getValue(NotificationIconPackages.IDLEFISH_PACKAGE)).sumOf { it.size })
        assertEquals(109, loops(NotificationIconOverrideGlyphData.TRACED_GLYPHS.getValue(NotificationIconPackages.NANO_PACKAGE)).single().size)
    }

    @Test
    fun twentyFourGridGlyphsStayInsideTheGrid() {
        // 京东、美团外卖、支付宝按源图像素描摹，坐标不落在 24 网格内；其余字形已换算到 24 网格
        val sourcePixelGlyphs =
            setOf(
                NotificationIconPackages.JD_PACKAGE,
                NotificationIconPackages.MEITUAN_TAKEOUT_PACKAGE,
                NotificationIconPackages.ALIPAY_PACKAGE,
            )
        for ((pkg, data) in NotificationIconOverrideGlyphData.TRACED_GLYPHS) {
            if (pkg in sourcePixelGlyphs) continue
            for ((x, y) in loops(data).flatten()) {
                assertTrue("x 超出 24 网格：" + pkg + " " + x, x in 0f..24f)
                assertTrue("y 超出 24 网格：" + pkg + " " + y, y in 0f..24f)
            }
        }
    }
}

// ==== 来源：logic/NotificationIconScopeTest.kt ====
/** 单色通知图标作用域：只命中主状态栏通知区，通知中心/控制中心/通知架/系统图标都不命中。 */
class NotificationIconScopeTest {

    private val mainRoot = "com.android.systemui.statusbar.window.StatusBarWindowView"
    private val shadeRoot = "com.android.systemui.shade.NotificationShadeWindowView"

    @Test
    fun mainStatusBarNotificationIconMatches() {
        val ancestors =
            listOf(
                "com.android.systemui.statusbar.phone.PhoneStatusBarView",
                "android.widget.LinearLayout",
                "android.widget.FrameLayout",
                "com.android.systemui.statusbar.phone.NotificationIconContainer",
                "com.android.systemui.statusbar.StatusBarIconView",
            )
        val ids = listOf(null, null, "notification_icon_area", "notificationIcons", null)
        assertTrue(NotificationIconScope.isMainStatusBarRoot(mainRoot))
        assertTrue(
            NotificationIconScope.isMainStatusBarNotification(
                rootClassName = mainRoot,
                ancestorClassNames = ancestors,
                ancestorIds = ids,
                selfClassName = "com.android.systemui.statusbar.StatusBarIconView",
            )
        )
        // 只要 resource id 是 notificationIcons 或 notification_icon_area 都算主状态栏通知区
        assertTrue(
            NotificationIconScope.isMainStatusBarNotification(
                rootClassName = mainRoot,
                ancestorClassNames = listOf("com.android.systemui.statusbar.phone.NotificationIconContainer"),
                ancestorIds = listOf("notificationIcons"),
            )
        )
    }

    @Test
    fun realColorOs17MainStatusBarChainWithStartSideExceptHeadsUpLayoutMatches() {
        // 依据 ColorOS 17 SystemUI 资源 status_bar.xml：
        // PhoneStatusBarView → StartSideExceptHeadsUpLayout → LinearLayout →
        // AlphaOptimizedFrameLayout(id=notification_icon_area) →
        // NotificationIconContainer(id=notificationIcons) → StatusBarIconView。
        // StartSideExceptHeadsUpLayout 类名含 HeadsUp，但不能被当作 HeadsUp 面板排除。
        val ancestors =
            listOf(
                "com.android.systemui.statusbar.phone.PhoneStatusBarView",
                "android.widget.FrameLayout",
                "com.oplus.systemui.statusbar.widget.StartSideExceptHeadsUpLayout",
                "android.widget.LinearLayout",
                "com.android.systemui.statusbar.AlphaOptimizedFrameLayout",
                "com.android.systemui.statusbar.phone.NotificationIconContainer",
            )
        val ids = listOf(null, "status_bar_container", null, null, "notification_icon_area", "notificationIcons")
        assertFalse(
            "StartSideExceptHeadsUpLayout must not be treated as a panel",
            NotificationIconScope.isExcludedPanelClass(
                "com.oplus.systemui.statusbar.widget.StartSideExceptHeadsUpLayout",
            ),
        )
        assertTrue(
            NotificationIconScope.isMainStatusBarNotification(
                rootClassName = mainRoot,
                ancestorClassNames = ancestors,
                ancestorIds = ids,
                selfClassName = "com.android.systemui.statusbar.StatusBarIconView",
            ),
        )
    }

    @Test
    fun notificationCenterShelfIconDoesNotMatch() {
        assertFalse(NotificationIconScope.isMainStatusBarRoot(shadeRoot))
        assertFalse(
            NotificationIconScope.isMainStatusBarNotification(
                rootClassName = shadeRoot,
                ancestorClassNames =
                    listOf(
                        "com.android.systemui.shade.NotificationPanelView",
                        "com.android.systemui.statusbar.notification.stack.NotificationStackScrollLayout",
                        "com.android.systemui.statusbar.NotificationShelf",
                        "com.android.systemui.statusbar.notification.shelf.NotificationShelfIconContainer",
                    ),
                ancestorIds = listOf(null, null, null, "notificationIcons"),
                selfClassName = "com.android.systemui.statusbar.StatusBarIconView",
            )
        )
        // 即便根窗口/ID 被误判成主状态栏，通知架容器也必须被排除
        assertFalse(
            NotificationIconScope.isMainStatusBarNotification(
                rootClassName = mainRoot,
                ancestorClassNames =
                    listOf("com.android.systemui.statusbar.notification.shelf.NotificationShelfIconContainer"),
                ancestorIds = listOf("notificationIcons"),
            )
        )
        assertTrue(
            NotificationIconScope.isExcludedPanelClass(
                "com.android.systemui.statusbar.notification.shelf.NotificationShelfIconContainer"
            )
        )
    }

    @Test
    fun controlCenterAndQuickSettingsDoNotMatch() {
        assertFalse(
            NotificationIconScope.isMainStatusBarNotification(
                rootClassName = shadeRoot,
                ancestorClassNames =
                    listOf(
                        "com.android.systemui.shade.NotificationPanelView",
                        "com.android.systemui.qs.QSContainerImpl",
                        "com.android.systemui.qs.QuickSettingsContainerView",
                    ),
                ancestorIds = listOf(null, null, "notificationIcons"),
            )
        )
        assertFalse(
            NotificationIconScope.isMainStatusBarNotification(
                rootClassName = mainRoot,
                ancestorClassNames =
                    listOf(
                        "com.oplus.systemui.qs.OplusQuickStatusBarHeader",
                        "com.oplus.systemui.qs.OplusPanelViewPager",
                    ),
                ancestorIds = listOf("notificationIcons"),
            )
        )
        assertTrue(NotificationIconScope.isExcludedPanelClass("com.android.systemui.shade.NotificationShadeWindowView"))
        assertTrue(NotificationIconScope.isExcludedPanelClass("com.android.systemui.qs.QuickSettingsContainerView"))
    }

    @Test
    fun rightSideSystemIconsAndUnknownAreasDoNotMatch() {
        // 右侧信号/电池所在 StatusIconContainer 不在 notificationIcons / notification_icon_area 内
        assertFalse(
            NotificationIconScope.isMainStatusBarNotification(
                rootClassName = mainRoot,
                ancestorClassNames =
                    listOf(
                        "com.android.systemui.statusbar.phone.PhoneStatusBarView",
                        "com.android.systemui.statusbar.phone.EndSideContentLayout",
                        "com.android.systemui.statusbar.phone.StatusIconContainer",
                        "com.android.systemui.statusbar.pipeline.shared.ui.view.SingleBindableStatusBarIconView",
                    ),
                ancestorIds = listOf("status_bar", "statusIcons", null, "battery"),
                selfClassName = "com.android.systemui.statusbar.StatusBarIconView",
            )
        )
        // 主状态栏通知容器类名兜底：即使个别机型取不到资源 id 名，仍能命中真实主状态栏图标
        assertTrue(
            NotificationIconScope.isMainStatusBarNotification(
                rootClassName = mainRoot,
                ancestorClassNames = listOf("com.android.systemui.statusbar.phone.NotificationIconContainer"),
                ancestorIds = listOf(null),
            )
        )
        // 其它未知容器、且没有通知区 id 的不放行
        assertFalse(
            NotificationIconScope.isMainStatusBarNotification(
                rootClassName = mainRoot,
                ancestorClassNames = listOf("android.widget.FrameLayout"),
                ancestorIds = listOf(null),
            )
        )
        // AOD/锁屏根不是主状态栏窗口
        assertFalse(NotificationIconScope.isMainStatusBarRoot("com.android.systemui.keyguard.ui.view.KeyguardRootView"))
    }

    @Test
    fun statusBarIconViewWithBoundNotificationMatchesWithoutKnownContainerId() {
        // ColorOS 17 的通知图标视图（StatIconView 继承 StatusBarIconView）即使换了容器 id /
        // 布局类名，只要仍在主状态栏根下且已绑定通知，就必须命中（修复新版本漏覆盖）。
        val ancestors =
            listOf(
                "com.android.systemui.statusbar.phone.PhoneStatusBarView",
                "android.widget.LinearLayout",
                "com.oplus.systemui.statusbar.widget.OplusNotificationIconHost",
            )
        assertTrue(
            NotificationIconScope.isMainStatusBarNotification(
                rootClassName = mainRoot,
                ancestorClassNames = ancestors,
                ancestorIds = listOf(null, null, "new_notification_container"),
                selfClassName = "com.oplus.systemui.statusbar.widget.StatIconView",
                hasNotification = true,
                notificationIconView = true,
            )
        )
        // 没有绑定通知（系统图标 / 动态图标 / 普通 ImageView）不走这条捷径
        assertFalse(
            NotificationIconScope.isMainStatusBarNotification(
                rootClassName = mainRoot,
                ancestorClassNames = ancestors,
                ancestorIds = listOf(null, null, "new_notification_container"),
                selfClassName = "com.oplus.systemui.statusbar.widget.StatIconView",
                hasNotification = false,
                notificationIconView = true,
            )
        )
        // 即使带通知，只要在通知中心/面板/锁屏根下仍然排除（只改主状态栏）
        assertFalse(
            NotificationIconScope.isMainStatusBarNotification(
                rootClassName = shadeRoot,
                ancestorClassNames = listOf("com.android.systemui.shade.NotificationPanelView"),
                ancestorIds = listOf(null),
                selfClassName = "com.oplus.systemui.statusbar.widget.StatIconView",
                hasNotification = true,
                notificationIconView = true,
            )
        )
        assertFalse(
            NotificationIconScope.isMainStatusBarNotification(
                rootClassName = mainRoot,
                ancestorClassNames = listOf("com.android.systemui.shade.NotificationPanelView"),
                ancestorIds = listOf(null),
                selfClassName = "com.oplus.systemui.statusbar.widget.StatIconView",
                hasNotification = true,
                notificationIconView = true,
            )
        )
        assertFalse(
            NotificationIconScope.isMainStatusBarNotification(
                rootClassName = mainRoot,
                ancestorClassNames = listOf("com.android.systemui.keyguard.KeyguardRootView"),
                ancestorIds = listOf(null),
                selfClassName = "com.android.systemui.statusbar.StatusBarIconView",
                hasNotification = true,
                notificationIconView = true,
            )
        )
    }

    @Test
    fun notificationIconsIdAndContainerSubclassesMatch() {
        assertTrue(NotificationIconScope.isNotificationAreaId("notification_icons"))
        assertTrue(
            NotificationIconScope.isMainStatusBarNotification(
                rootClassName = mainRoot,
                ancestorClassNames = listOf("android.widget.FrameLayout"),
                ancestorIds = listOf("notification_icons"),
                selfClassName = "android.widget.ImageView",
            )
        )
        // 厂商子类容器（名称以 NotificationIconContainer 结尾）也命中
        assertTrue(
            NotificationIconScope.isMainStatusBarNotification(
                rootClassName = mainRoot,
                ancestorClassNames = listOf("com.oplus.systemui.statusbar.OplusNotificationIconContainer"),
                ancestorIds = listOf(null),
                selfClassName = "android.widget.ImageView",
            )
        )
        // Fake 容器 / 通知架容器不因类名后缀被误放行
        assertFalse(NotificationIconScope.isMainIconContainerClass("com.android.systemui.statusbar.FakeNotificationIconContainer"))
        assertFalse(
            NotificationIconScope.isMainStatusBarNotification(
                rootClassName = mainRoot,
                ancestorClassNames = listOf("com.android.systemui.statusbar.FakeNotificationIconContainer"),
                ancestorIds = listOf(null),
                selfClassName = "android.widget.ImageView",
            )
        )
    }

    @Test
    fun packageFromSlotParsesNotificationKeyAndPackagePrefix() {
        assertEquals(
            "com.tencent.mm",
            NotificationIconScope.packageFromSlot("0|com.tencent.mm|-746636409|null|10393"),
        )
        assertEquals("android", NotificationIconScope.packageFromSlot("0|android|2000|null|1000"))
        assertEquals(
            "com.xunmeng.pinduoduo",
            NotificationIconScope.packageFromSlot("com.xunmeng.pinduoduo|123|null|0"),
        )
        assertEquals(
            "com.tencent.mobileqq",
            NotificationIconScope.packageFromSlot("0|com.tencent.mobileqq|513|null|10395"),
        )
        // 系统图标 slot 没有包名形态，不解析（避免误当通知图标包名）
        org.junit.Assert.assertNull(NotificationIconScope.packageFromSlot("wifi"))
        org.junit.Assert.assertNull(NotificationIconScope.packageFromSlot("mobile"))
        org.junit.Assert.assertNull(NotificationIconScope.packageFromSlot(null))
        org.junit.Assert.assertNull(NotificationIconScope.packageFromSlot(""))
        org.junit.Assert.assertNull(NotificationIconScope.packageFromSlot("0|null|null|null|0"))
    }

    @Test
    fun keyguardAndAodKeepExistingRule() {
        assertTrue(NotificationIconScope.isKeyguardNotification(true, "android.widget.ImageView"))
        assertTrue(
            NotificationIconScope.isKeyguardNotification(
                false,
                "com.android.systemui.statusbar.StatusBarIconView",
            )
        )
        assertFalse(NotificationIconScope.isKeyguardNotification(false, "android.widget.ImageView"))
    }

    @Test
    fun crossRootMigrationSwitchesFromStatusBarToKeyguardOrAod() {
        // 同一个通知图标视图可能从主状态栏根迁到锁屏 / 息屏显示根（ColorOS 17 跨根迁移）：
        // 迁移后不再是主状态栏根，改由锁屏/AOD 根判定与独立开关接管。
        assertTrue(NotificationIconScope.isMainStatusBarRoot(mainRoot))
        assertFalse(MonoIconViewRules.isKeyguardRoot(mainRoot))
        for (root in listOf(
            "com.android.systemui.keyguard.ui.view.KeyguardRootView",
            "com.oplus.systemui.aod.AodRootView",
        )) {
            assertFalse(NotificationIconScope.isMainStatusBarRoot(root))
            assertTrue(MonoIconViewRules.isKeyguardRoot(root))
            // 即使旧父链仍是主状态栏的通知容器形态，锁屏/AOD 根也不走主状态栏放行
            assertFalse(
                NotificationIconScope.isMainStatusBarNotification(
                    rootClassName = root,
                    ancestorClassNames =
                        listOf("com.android.systemui.statusbar.phone.NotificationIconContainer"),
                    ancestorIds = listOf("notificationIcons"),
                    selfClassName = "com.android.systemui.statusbar.StatusBarIconView",
                    hasNotification = true,
                    notificationIconView = true,
                )
            )
        }
    }
}

// ==== 来源：logic/StatusIconPanelPolicyTest.kt ====
/**
 * 面板展开判定与显现目标的纯逻辑回归。
 *
 * 安全方向固定为「宁可显示，不可永久隐藏」：读不到面板状态时按已展开处理。
 */
class StatusIconPanelPolicyTest {

    private val threshold = StatusIconPanelPolicy.SHADE_THRESHOLD

    private fun byInteractor(
        tracking: Boolean?,
        fullyCollapsed: Boolean?,
        hasFraction: Boolean,
        fraction: Float,
    ): Boolean? =
        StatusIconPanelPolicy.panelExpandedByInteractor(
            tracking,
            fullyCollapsed,
            hasFraction,
            fraction,
            threshold,
        )

    @Test
    fun `交互对象无结论时返回 null`() {
        assertNull(byInteractor(tracking = false, fullyCollapsed = null, hasFraction = true, fraction = 0f))
        assertNull(byInteractor(tracking = null, fullyCollapsed = null, hasFraction = false, fraction = 1f))
    }

    @Test
    fun `交互对象正在拖动时一律视为展开`() {
        assertTrue(
            byInteractor(tracking = true, fullyCollapsed = true, hasFraction = false, fraction = 0f) == true,
        )
    }

    @Test
    fun `交互对象未完全收起即视为展开`() {
        assertTrue(
            byInteractor(tracking = false, fullyCollapsed = false, hasFraction = false, fraction = 0f) == true,
        )
    }

    @Test
    fun `交互对象明确收起时只有收到过比例且比例超过阈值才算展开`() {
        // 未收到过 Oplus 比例时不采信比例。
        assertFalse(
            byInteractor(tracking = false, fullyCollapsed = true, hasFraction = false, fraction = 1f) == true,
        )
        assertFalse(
            byInteractor(tracking = false, fullyCollapsed = true, hasFraction = true, fraction = threshold) == true,
        )
        assertTrue(
            byInteractor(tracking = false, fullyCollapsed = true, hasFraction = true, fraction = 0.011f) == true,
        )
    }

    @Test
    fun `收到过比例时只看比例`() {
        // 展开标记不再参与：比例归零即收起。
        assertFalse(
            StatusIconPanelPolicy.expandedWithoutInteractor(
                hasFraction = true,
                fraction = 0f,
                shadeOpen = true,
                threshold = threshold,
            ),
        )
        assertTrue(
            StatusIconPanelPolicy.expandedWithoutInteractor(
                hasFraction = true,
                fraction = 0.5f,
                shadeOpen = false,
                threshold = threshold,
            ),
        )
    }

    @Test
    fun `未收到比例时参考展开标记`() {
        // 手势下拉不一定更新 AOSP 的比例，比例与标记任一成立即展开。
        assertTrue(
            StatusIconPanelPolicy.expandedWithoutInteractor(
                hasFraction = false,
                fraction = 0f,
                shadeOpen = true,
                threshold = threshold,
            ),
        )
        assertTrue(
            StatusIconPanelPolicy.expandedWithoutInteractor(
                hasFraction = false,
                fraction = 0.02f,
                shadeOpen = false,
                threshold = threshold,
            ),
        )
        assertFalse(
            StatusIconPanelPolicy.expandedWithoutInteractor(
                hasFraction = false,
                fraction = 0f,
                shadeOpen = false,
                threshold = threshold,
            ),
        )
    }

    @Test
    fun `比例等于阈值不算展开`() {
        assertFalse(
            StatusIconPanelPolicy.expandedWithoutInteractor(
                hasFraction = false,
                fraction = threshold,
                shadeOpen = false,
                threshold = threshold,
            ),
        )
    }

    @Test
    fun `锁屏与已下拉时完全显示`() {
        assertEquals(
            1f,
            StatusIconPanelPolicy.revealTarget(
                keyguardLocked = true,
                shadeOpen = false,
                hasFraction = false,
                fraction = 0f,
            ),
            0f,
        )
        assertEquals(
            1f,
            StatusIconPanelPolicy.revealTarget(
                keyguardLocked = false,
                shadeOpen = true,
                hasFraction = true,
                fraction = 0f,
            ),
            0f,
        )
    }

    @Test
    fun `其余情况跟随比例 未收到比例则隐藏`() {
        assertEquals(
            0.4f,
            StatusIconPanelPolicy.revealTarget(
                keyguardLocked = false,
                shadeOpen = false,
                hasFraction = true,
                fraction = 0.4f,
            ),
            0f,
        )
        assertEquals(
            0f,
            StatusIconPanelPolicy.revealTarget(
                keyguardLocked = false,
                shadeOpen = false,
                hasFraction = false,
                fraction = 0.8f,
            ),
            0f,
        )
    }

    @Test
    fun `显现目标被限定在 0 到 1 之间`() {
        assertEquals(1f, StatusIconPanelPolicy.revealChange(1.5f, 0f)!!, 0f)
        assertEquals(0f, StatusIconPanelPolicy.revealChange(-0.5f, 1f)!!, 0f)
    }

    @Test
    fun `非有限值不更新显现程度`() {
        assertNull(StatusIconPanelPolicy.revealChange(Float.NaN, 0.5f))
        assertNull(StatusIconPanelPolicy.revealChange(Float.POSITIVE_INFINITY, 0f))
        assertNull(StatusIconPanelPolicy.revealChange(Float.NEGATIVE_INFINITY, 1f))
    }

    @Test
    fun `锁屏由锁定变为解锁才触发槽位重算`() {
        assertTrue(StatusIconPanelPolicy.isUnlockTransition(previousLocked = true, keyguardLocked = false))
        assertFalse(StatusIconPanelPolicy.isUnlockTransition(previousLocked = true, keyguardLocked = true))
        assertFalse(StatusIconPanelPolicy.isUnlockTransition(previousLocked = false, keyguardLocked = true))
        assertFalse(StatusIconPanelPolicy.isUnlockTransition(previousLocked = false, keyguardLocked = false))
    }

    @Test
    fun `解锁重置首次触发且同一次解锁只重置一次`() {
        // 解锁广播与采样转换可能先后到达：去重窗口内只允许第一次触发布位重置。
        assertTrue(StatusIconPanelPolicy.shouldResetAfterUnlock(lastResetUptimeMs = -1L, nowUptimeMs = 0L))
        assertFalse(StatusIconPanelPolicy.shouldResetAfterUnlock(1000L, 1100L))
        assertFalse(StatusIconPanelPolicy.shouldResetAfterUnlock(1000L, 1999L))
        assertTrue(StatusIconPanelPolicy.shouldResetAfterUnlock(1000L, 2000L))
        assertTrue(StatusIconPanelPolicy.shouldResetAfterUnlock(1000L, 3500L))
        assertEquals(1000L, StatusIconPanelPolicy.UNLOCK_RESET_WINDOW_MS)
    }

    @Test
    fun `变化不足最小变化量时不更新`() {
        // 逐帧回调里重复的目标值是常态，每次都更新会无谓地标脏重绘。
        assertNull(StatusIconPanelPolicy.revealChange(0.5f, 0.5f))
        assertNull(StatusIconPanelPolicy.revealChange(0.5005f, 0.5f))
        assertNull(StatusIconPanelPolicy.revealChange(0.4995f, 0.5f))
        assertEquals(0.5011f, StatusIconPanelPolicy.revealChange(0.5011f, 0.5f)!!, 0f)
        assertEquals(0.001f, StatusIconPanelPolicy.REVEAL_EPSILON, 0f)
    }
}

// ==== 来源：logic/StatusIconSelectionTest.kt ====
/**
 * 「隐藏图标」选中判定的纯逻辑回归：「状态栏」与「信号」两个整组选项的作用范围。
 */
class StatusIconSelectionTest {

    private fun selectedFor(key: String, vararg hidden: String): Boolean =
        StatusIconSelection.isSelected(hidden.toSet(), key)

    @Test
    fun `名单为空时没有任何选项被选中`() {
        assertFalse(selectedFor(StatusIconOption.Bluetooth.key))
    }

    @Test
    fun `直接勾选的选项被选中`() {
        assertTrue(selectedFor(StatusIconOption.Bluetooth.key, "bluetooth"))
        assertTrue(selectedFor(StatusIconOption.NetSpeed.key, "netspeed"))
        assertFalse(selectedFor(StatusIconOption.Bluetooth.key, "netspeed"))
    }

    @Test
    fun `状态栏等于全选`() {
        for (option in StatusIconOption.entries) {
            assertTrue(option.key, selectedFor(option.key, StatusIconOption.StatusBar.key))
        }
        // 不在选项列表里的 WiFi key 同样被「状态栏」带上。
        assertTrue(selectedFor(StatusIconSlotMatch.WIFI_KEY, StatusIconOption.StatusBar.key))
    }

    @Test
    fun `信号覆盖整套网络图标`() {
        val signal = StatusIconOption.Signal.key
        assertTrue(selectedFor(signal, signal))
        assertTrue(selectedFor(StatusIconSlotMatch.WIFI_KEY, signal))
        assertTrue(selectedFor(StatusIconOption.NetworkType.key, signal))
        assertTrue(selectedFor(StatusIconOption.NetworkActivity.key, signal))
    }

    @Test
    fun `信号不带动网络以外的图标`() {
        val signal = StatusIconOption.Signal.key
        assertFalse(selectedFor(StatusIconOption.Bluetooth.key, signal))
        assertFalse(selectedFor(StatusIconOption.NetSpeed.key, signal))
        assertFalse(selectedFor(StatusIconOption.Battery.key, signal))
        assertFalse(selectedFor(StatusIconOption.Clock.key, signal))
    }

    @Test
    fun `网络制式与网络指示可单独勾选且互不带动`() {
        assertFalse(selectedFor(StatusIconOption.NetworkActivity.key, StatusIconOption.NetworkType.key))
        assertFalse(selectedFor(StatusIconSlotMatch.WIFI_KEY, StatusIconOption.NetworkType.key))
        assertFalse(selectedFor(StatusIconOption.Signal.key, StatusIconOption.NetworkActivity.key))
    }

    @Test
    fun `整组按键集合与信号覆盖范围一致`() {
        assertEquals(
            setOf(
                StatusIconOption.Signal.key,
                StatusIconSlotMatch.WIFI_KEY,
                StatusIconOption.NetworkType.key,
                StatusIconOption.NetworkActivity.key,
            ),
            StatusIconSelection.SIGNAL_GROUP_KEYS,
        )
    }
}

// ==== 来源：logic/StatusIconShiftGeometryTest.kt ====
/**
 * 状态图标补位的几何回归：位于空档左侧的格子右移，位移为它右侧全部空档的宽度之和，
 * 空档右侧的格子与被隐藏的格子不动。
 */
class StatusIconShiftGeometryTest {

    private fun shift(
        base: Float,
        isSelected: Boolean = false,
        holes: List<Hole> = emptyList(),
    ): Float = StatusIconShiftGeometry.shiftFor(base, isSelected, holes)

    @Test
    fun `没有空档时不位移`() {
        assertEquals(0f, shift(120f), 0f)
    }

    @Test
    fun `空档左侧的格子补上空档宽度`() {
        // 基准 40 的网速被隐藏：基准 0 的图标右移 40，补上网速留下的空档。
        val holes = listOf(Hole(base = 40f, width = 40f))
        assertEquals(40f, shift(0f, holes = holes), 0f)
        assertEquals(40f, shift(39f, holes = holes), 0f)
    }

    @Test
    fun `空档右侧的格子不位移`() {
        val holes = listOf(Hole(base = 40f, width = 40f))
        assertEquals(0f, shift(90f, holes = holes), 0f)
    }

    @Test
    fun `与空档同一基准的格子不位移`() {
        // 比较使用严格大于：基准与空档相同的格子视为空档右侧。
        val holes = listOf(Hole(base = 90f, width = 60f))
        assertEquals(0f, shift(90f, holes = holes), 0f)
    }

    @Test
    fun `右侧多个空档的宽度累加`() {
        val holes = listOf(
            Hole(base = 40f, width = 40f),
            Hole(base = 100f, width = 60f),
        )
        assertEquals(100f, shift(0f, holes = holes), 0f)
        assertEquals(60f, shift(60f, holes = holes), 0f)
        assertEquals(0f, shift(150f, holes = holes), 0f)
    }

    @Test
    fun `被隐藏的格子自身不补位`() {
        // 该格右侧虽有空档，但它自身也在被隐藏之列，不写入位移。
        val holes = listOf(
            Hole(base = 60f, width = 50f),
            Hole(base = 110f, width = 30f),
        )
        assertEquals(0f, shift(60f, isSelected = true, holes = holes), 0f)
    }

    @Test
    fun `整排图标按各自基准补位`() {
        // 依次为 时钟(基准 0) 网速(60，隐藏) 蓝牙(110，隐藏) 电池(140)。
        val holes = listOf(
            Hole(base = 60f, width = 50f),
            Hole(base = 110f, width = 30f),
        )
        assertEquals(80f, shift(0f, holes = holes), 0f)
        assertEquals(0f, shift(140f, holes = holes), 0f)
    }
}

// ==== 来源：logic/StatusIconSlotMatchTest.kt ====
/**
 * 状态图标归属的纯逻辑回归：slot → 选项 key，以及窗口扫描的归属分支顺序。
 *
 * 两处都按关键字包含匹配，判定顺序即优先级；调整顺序会改变既有图标的归属。
 */
class StatusIconSlotMatchTest {

    private fun key(slot: String): String? = StatusIconSlotMatch.matchKey(slot)

    @Test
    fun `每个选项的关键字都归属到对应选项`() {
        assertEquals(StatusIconOption.Signal.key, key("mobile"))
        assertEquals(StatusIconOption.Signal.key, key("stacked_mobile"))
        assertEquals(StatusIconSlotMatch.WIFI_KEY, key("wifi"))
        assertEquals(StatusIconOption.Bluetooth.key, key("bluetooth"))
        assertEquals(StatusIconOption.Bluetooth.key, key("bt_tether"))
        assertEquals(StatusIconOption.Hd.key, key("hd"))
        assertEquals(StatusIconOption.Hd.key, key("volte"))
        assertEquals(StatusIconOption.Hd.key, key("ims"))
        assertEquals(StatusIconOption.Nfc.key, key("nfc"))
        assertEquals(StatusIconOption.Headset.key, key("headset"))
        assertEquals(StatusIconOption.Headset.key, key("headphone"))
        assertEquals(StatusIconOption.Alarm.key, key("alarm"))
        assertEquals(StatusIconOption.Clock.key, key("clock"))
        assertEquals(StatusIconOption.Battery.key, key("battery"))
        assertEquals(StatusIconOption.Saver.key, key("saver"))
        assertEquals(StatusIconOption.Saver.key, key("powersave"))
        assertEquals(StatusIconOption.Performance.key, key("performance"))
        assertEquals(StatusIconOption.Performance.key, key("high_perf"))
        assertEquals(StatusIconOption.Zen.key, key("zen"))
        assertEquals(StatusIconOption.Zen.key, key("dnd"))
        assertEquals(StatusIconOption.Vpn.key, key("vpn"))
        assertEquals(StatusIconOption.Location.key, key("location"))
        assertEquals(StatusIconOption.Location.key, key("gps"))
        assertEquals(StatusIconOption.Volume.key, key("volume"))
        assertEquals(StatusIconOption.Volume.key, key("mute"))
        assertEquals(StatusIconOption.Volume.key, key("speakerphone"))
    }

    @Test
    fun `WiFi 的 key 固定为 wifi 且不单独成项`() {
        // WiFi 不单独占一个选项：该 key 只用于 slot 归属，不在选项列表里。
        assertEquals("wifi", StatusIconSlotMatch.WIFI_KEY)
        assertNull(StatusIconOption.entries.firstOrNull { it.key == "wifi" })
    }

    @Test
    fun `slot 大小写不影响归属`() {
        assertEquals(StatusIconSlotMatch.WIFI_KEY, key("WIFI"))
        assertEquals(StatusIconOption.Bluetooth.key, key("Bluetooth"))
        assertEquals(StatusIconOption.Clock.key, key("CLOCK"))
    }

    @Test
    fun `vowifi 不归入 WiFi`() {
        // vowifi 是 Wi-Fi 通话，含 wifi 子串；归入 WiFi 会被「信号」整组一起隐藏。
        assertNull(key("vowifi"))
    }

    @Test
    fun `通知小图标的 slot 不参与归属`() {
        // 通知小图标的 slot 形如「包名/0x…」；包名含 mobile 时不得被误判为「信号」。
        assertNull(key("app.dsh.mobile/0x1f"))
        assertNull(key("com.tencent.mobileqq/0x7f"))
        assertNull(key("com.android.systemui/0x1"))
    }

    @Test
    fun `同时命中多个关键字时按判定顺序归属`() {
        // alarm 先于 clock，mobile 先于 wifi。
        assertEquals(StatusIconOption.Alarm.key, key("alarm_clock"))
        assertEquals(StatusIconOption.Signal.key, key("wifi_mobile"))
    }

    @Test
    fun `未知 slot 不归属任何选项`() {
        assertNull(key(""))
        assertNull(key("airplane_mode"))
        assertNull(key("secure"))
    }

    @Test
    fun `扫描分支按类名归属`() {
        fun branch(className: String) = StatusIconSlotMatch.captureBranch(className)

        assertEquals(CaptureBranch.CLOCK, branch("com.android.systemui.statusbar.phone.StatClock"))
        assertEquals(
            CaptureBranch.NETWORK_SPEED,
            branch("com.oplus.systemui.statusbar.widget.NetworkSpeedView"),
        )
        assertEquals(
            CaptureBranch.SLOT_VIEW,
            branch("com.android.systemui.statusbar.StatusBarIconView"),
        )
        assertEquals(
            CaptureBranch.SLOT_VIEW,
            branch("com.oplus.systemui.statusbar.phone.dynamic.icon.OplusStatusBarIconView"),
        )
        assertEquals(
            CaptureBranch.COMPOSE_WRAPPER,
            branch("com.android.systemui.statusbar.pipeline.shared.ui.view.ComposeIconView"),
        )
        assertEquals(
            CaptureBranch.STAT_ICON_WRAPPER,
            branch("com.oplus.systemui.statusbar.widget.StatIconView"),
        )
        assertEquals(CaptureBranch.NONE, branch("android.widget.FrameLayout"))
        assertEquals(
            CaptureBranch.NONE,
            branch("com.android.systemui.statusbar.phone.StatusIconContainer"),
        )
    }

    @Test
    fun `非 Compose 的 WiFi 绑定包装先于通用 slot 分支`() {
        // 这类包装的类名含「StatusBarIconView」子串但自身不带 slot，排在通用分支之后会被抢先命中。
        assertEquals(
            CaptureBranch.BINDABLE_WRAPPER,
            StatusIconSlotMatch.captureBranch(
                "com.android.systemui.statusbar.pipeline.shared.ui.view.SingleBindableStatusBarIconView",
            ),
        )
        assertEquals(
            CaptureBranch.BINDABLE_WRAPPER,
            StatusIconSlotMatch.captureBranch(
                "com.android.systemui.statusbar.pipeline.wifi.ui.view.ModernStatusBarWifiView",
            ),
        )
        assertEquals(
            CaptureBranch.BINDABLE_WRAPPER,
            StatusIconSlotMatch.captureBranch(
                "com.oplus.systemui.statusbar.phone.signal.widget.OplusModernStatusBarWifiView",
            ),
        )
    }

    @Test
    fun `蜂窝的 Compose 包装走 Compose 分支`() {
        assertEquals(
            CaptureBranch.COMPOSE_WRAPPER,
            StatusIconSlotMatch.captureBranch(
                "com.android.systemui.statusbar.pipeline.shared.ui.view.SingleBindableStatusBarComposeIconView",
            ),
        )
        assertEquals(
            CaptureBranch.COMPOSE_WRAPPER,
            StatusIconSlotMatch.captureBranch(
                "com.oplus.systemui.statusbar.pipeline.shared.ui.view.OplusSingleBindableStatusBarComposeIconView",
            ),
        )
    }
}

// ==== 来源：logic/SystemEnhanceHiddenIconsTest.kt ====
/**
 * 「隐藏图标」二级页联动与名单写回的回归：页内规则与 [StatusIconSelection] 的整组判定分开验证。
 */
class SystemEnhanceHiddenIconsTest {

    @Test
    fun `信号未隐藏时不连带任何图标`() {
        for (option in StatusIconOption.entries) {
            assertFalse(option.name, SystemEnhanceHiddenIcons.impliedBySignal(false, option))
        }
    }

    @Test
    fun `信号已隐藏时只连带网络制式与网络指示`() {
        // 结果与枚举顺序无关，按集合比较。
        val implied =
            StatusIconOption.entries
                .filter { SystemEnhanceHiddenIcons.impliedBySignal(true, it) }
                .toSet()

        assertEquals(
            setOf(StatusIconOption.NetworkType, StatusIconOption.NetworkActivity),
            implied,
        )
    }

    @Test
    fun `隐藏新图标时追加到名单末尾`() {
        val next = SystemEnhanceHiddenIcons.toggled(listOf("clock"), "bluetooth", hide = true)

        assertEquals(listOf("clock", "bluetooth"), next)
    }

    @Test
    fun `重复隐藏同一图标不产生重复项`() {
        val next =
            SystemEnhanceHiddenIcons.toggled(listOf("clock", "bluetooth"), "bluetooth", hide = true)

        assertEquals(listOf("clock", "bluetooth"), next)
    }

    @Test
    fun `取消隐藏只移除该图标并保持其余顺序`() {
        val next =
            SystemEnhanceHiddenIcons.toggled(
                listOf("clock", "bluetooth", "vpn"),
                "bluetooth",
                hide = false,
            )

        assertEquals(listOf("clock", "vpn"), next)
    }

    @Test
    fun `取消隐藏不在名单里的图标时名单不变`() {
        val next = SystemEnhanceHiddenIcons.toggled(listOf("clock"), "bluetooth", hide = false)

        assertEquals(listOf("clock"), next)
    }

    @Test
    fun `写回结果去掉首尾空白并按首次出现的顺序去重`() {
        val next =
            SystemEnhanceHiddenIcons.toggled(
                listOf(" clock ", "signal", "clock"),
                "signal",
                hide = true,
            )

        assertEquals(listOf("clock", "signal"), next)
    }

    @Test
    fun `名单里另有带空白的同名项时取消隐藏只移除精确匹配的一项`() {
        val next =
            SystemEnhanceHiddenIcons.toggled(
                listOf(" clock ", "clock"),
                "clock",
                hide = false,
            )

        assertEquals(listOf("clock"), next)
    }

    @Test
    fun `状态栏不等于全选这一点与整组选中判定不同`() {
        val statusBarOnly = setOf(StatusIconOption.StatusBar.key)

        assertTrue(StatusIconSelection.isSelected(statusBarOnly, StatusIconOption.Bluetooth.key))
        assertFalse(SystemEnhanceHiddenIcons.impliedBySignal(false, StatusIconOption.Bluetooth))
    }
}
