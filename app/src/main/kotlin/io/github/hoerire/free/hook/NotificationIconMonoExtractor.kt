package io.github.hoerire.free.hook

import android.graphics.Bitmap
import io.github.hoerire.free.logic.MonoIconCandidate
import io.github.hoerire.free.logic.MonoIconCandidates
import io.github.hoerire.free.logic.MonoIconGlyphMask
import io.github.hoerire.free.logic.MonoIconLogic

/**
 * 按默认候选顺序从像素里提取单色位图。
 *
 * 顺序由 [MonoIconCandidates.defaultOrder] 决定（线稿 → 负片 → 白底分割 → 区域生长 →
 * 任意底色分割 → 亮度映射）；每个候选都做「不是整块底板」校验，防止整块应用图标被当成
 * 单色图案返回。全部候选都没有产出时返回 null，由调用方决定兜底。
 */
internal class NotificationIconMonoExtractor(
    private val state: NotificationIconMonoState,
    private val bitmaps: NotificationIconMonoBitmaps,
) {
    fun extractDefaultMono(
        pixels: IntArray,
        canvas: Int,
        color: Int,
        fillHoles: Boolean,
        plateInkAllowed: Boolean,
        targetHeight: Int,
    ): Bitmap? {
        if (canvas <= 0) return null
        val coverage = MonoIconGlyphMask.coveragePercent(pixels)
        for (candidate in MonoIconCandidates.defaultOrder(coverage, plateInkAllowed)) {
            val bitmap = render(candidate, pixels, canvas, color, fillHoles, targetHeight) ?: continue
            return bitmap
        }
        return null
    }

    /** 渲染单个候选；该候选不命中（不是这类图标、整块底板或没有可见墨迹）时返回 null。 */
    private fun render(
        candidate: MonoIconCandidate,
        pixels: IntArray,
        canvas: Int,
        color: Int,
        fillHoles: Boolean,
        targetHeight: Int,
    ): Bitmap? =
        when (candidate) {
            MonoIconCandidate.PLATE_INK ->
                runCatching {
                    bitmaps.plateInkBitmap(pixels, canvas, canvas, color, canvas, targetHeight)
                }.getOrNull()?.takeIf { bitmaps.hasVisiblePixels(it) }
            MonoIconCandidate.NEGATIVE_PLATE ->
                negativePlateBitmap(pixels, canvas, color, fillHoles, targetHeight)
            MonoIconCandidate.FLAT_LIGHT_BASE ->
                flatBackgroundBitmap(pixels, canvas, color, fillHoles, targetHeight, requireLightBase = true)
            MonoIconCandidate.GLYPH ->
                runCatching {
                    bitmaps.glyph(pixels, canvas, canvas, color, canvas, fillHoles, targetHeight)
                }.getOrNull()?.takeIf { bitmaps.hasVisiblePixels(it) }
            MonoIconCandidate.FLAT_ANY_BASE ->
                flatBackgroundBitmap(pixels, canvas, color, fillHoles, targetHeight, requireLightBase = false)
                    ?.also { state.report("MONO_ICON_THEME_FLAT") }
            MonoIconCandidate.STENCIL ->
                runCatching {
                    bitmaps.stencil(pixels, canvas, canvas, color, canvas, fillHoles, targetHeight)
                }.getOrNull()?.takeIf { bitmaps.hasVisiblePixels(it) }
                    ?.also { state.report("MONO_ICON_STENCIL") }
        }

    /**
     * 主题 / 图标包的负片图标：整块不透明底板 + 透明挖空图案（白底镂空音符 / 企鹅等）。
     * 取挖空图案的 alpha，按需填孔后上色；不是这类图标或没有可见墨迹时返回 null。
     */
    private fun negativePlateBitmap(
        pixels: IntArray,
        canvas: Int,
        color: Int,
        fillHoles: Boolean,
        targetHeight: Int,
    ): Bitmap? {
        val negativePlateGround =
            runCatching {
                MonoIconLogic.extractNegativePlateGlyph(
                    IntArray(canvas * canvas) { index -> (pixels[index] ushr 24) and 0xFF },
                    canvas,
                    canvas,
                )
            }.getOrNull()
                ?: return null
        val negativeMask =
            if (fillHoles) {
                MonoIconLogic.fillEnclosedTransparent(
                    negativePlateGround,
                    canvas,
                    canvas,
                )
            } else {
                negativePlateGround
            }
        val painted =
            runCatching {
                bitmaps.paint(negativeMask, canvas, canvas, color, canvas, targetHeight)
            }.getOrNull()
        if (painted != null && bitmaps.hasVisiblePixels(painted)) {
            state.report("MONO_ICON_THEME_NEGATIVE")
            return painted
        }
        return null
    }

    /**
     * 整块底板去底：与白底分割同一套「四角取底色 → 去底」逻辑。
     *
     * @param requireLightBase 为 true 时只接受白底 / 浅色底；为 false 时允许任意底色，
     *   黑底白图案在这里被抽成白色图案。
     */
    private fun flatBackgroundBitmap(
        pixels: IntArray,
        canvas: Int,
        color: Int,
        fillHoles: Boolean,
        targetHeight: Int,
        requireLightBase: Boolean,
    ): Bitmap? {
        val flatMask =
            runCatching {
                MonoIconLogic.extractFlatBackgroundMask(
                    pixels,
                    canvas,
                    canvas,
                    fillHoles,
                    requireLightBase = requireLightBase,
                )
            }.getOrNull()
                ?: return null
        if (MonoIconLogic.isBackdropPlateMask(flatMask, canvas, canvas)) return null
        return runCatching {
            bitmaps.paint(flatMask, canvas, canvas, color, canvas, targetHeight)
        }.getOrNull()?.takeIf { bitmaps.hasVisiblePixels(it) }
    }
}
