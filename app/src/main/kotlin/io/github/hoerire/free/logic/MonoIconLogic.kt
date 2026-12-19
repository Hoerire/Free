package io.github.hoerire.free.logic

/**
 * 通知图标单色取图的入口：成员名与签名保持不变，实现按职责转发到 logic/ 下的各个对象。
 *
 * hook 层与单测都以本对象的成员为入口；入口稳定后，实现的拆分与调整不影响调用方。
 * 判定依据随实现写在各自的对象里：
 * 1. 按包名的取图策略（内置 logo、填孔、线稿许可、单色来源）：[MonoIconPackageRules]；
 * 2. 亮度、目标色明暗、色差与透明阈值：[MonoIconPixelMath]；
 * 3. alpha 掩码的整形、形状判定与负片提取：[MonoIconMaskShape]；
 * 4. 从应用图标像素提取墨迹（线稿 / 白底去底 / 照片式 / 豆包头像细节）：[MonoIconInkExtraction]；
 * 5. 目标色上色与灰度映射：[MonoIconTintRules]；
 * 6. 超采样参数与预乘下采样：[MonoIconSupersampling]。
 *
 * 形状提取（去底 / 负片反转 / 实心剪影 / 填孔 / 线稿 / 头像细节）与目标色无关：亮色与暗色
 * 页面对同一应用走同一套掩码，目标 tint 只负责最终上色。是否填内部孔由包名策略
 * [MonoIconPackageRules.shouldFillEnclosedHoles] 决定：仅 QQ 在亮色与暗色页面都填并以实心剪影
 * 呈现；番茄小说、豆包与其它所有应用（含微信、DSH 等默认应用）都不填，保留原始透明细节。
 * 灰度兜底（[MonoIconTintRules.grayscaleValue]）只改变最终的颜色映射，不改变 alpha 形状。
 *
 * [MonoIconSurface] 保留为本对象的嵌套类：限定名 MonoIconLogic.MonoIconSurface 是入口对外的
 * 类型名，移到其它对象会改变调用方引用到的类型。
 */
internal object MonoIconLogic {
    /** 定义见 [MonoIconPackageRules.QQ_PACKAGE]；入口名保持不变。 */
    const val QQ_PACKAGE = MonoIconPackageRules.QQ_PACKAGE
    /** 定义见 [MonoIconPackageRules.DOUBAO_PACKAGE]；入口名保持不变。 */
    const val DOUBAO_PACKAGE = MonoIconPackageRules.DOUBAO_PACKAGE
    /** 定义见 [MonoIconPackageRules.FANQIE_PACKAGE]；入口名保持不变。 */
    const val FANQIE_PACKAGE = MonoIconPackageRules.FANQIE_PACKAGE

    /** 定义见 [MonoIconPackageRules.MEITUAN_PACKAGE]；入口名保持不变。 */
    const val MEITUAN_PACKAGE = MonoIconPackageRules.MEITUAN_PACKAGE

    /** 定义见 [MonoIconPackageRules.DOUBAO_LOGO_RESOURCE]；入口名保持不变。 */
    const val DOUBAO_LOGO_RESOURCE = MonoIconPackageRules.DOUBAO_LOGO_RESOURCE

    /** 定义见 [MonoIconPackageRules.PROVIDED_LOGO_RESOURCES]；入口名保持不变。 */
    val PROVIDED_LOGO_RESOURCES: Map<String, String>
        get() = MonoIconPackageRules.PROVIDED_LOGO_RESOURCES

    /** 定义见 [MonoIconPackageRules.GAME_LOGO_PACKAGES]；入口名保持不变。 */
    val GAME_LOGO_PACKAGES: Set<String>
        get() = MonoIconPackageRules.GAME_LOGO_PACKAGES

    /** 定义见 [MonoIconPackageRules.HAND_DRAWN_PACKAGES]；入口名保持不变。 */
    val HAND_DRAWN_PACKAGES: Set<String>
        get() = MonoIconPackageRules.HAND_DRAWN_PACKAGES

    /** 定义见 [MonoIconPackageRules.ADAPTED_PACKAGES]；入口名保持不变。 */
    val ADAPTED_PACKAGES: Set<String>
        get() = MonoIconPackageRules.ADAPTED_PACKAGES

    /** 定义见 [MonoIconPixelMath.LIGHT_TARGET_LUMA]；入口名保持不变。 */
    const val LIGHT_TARGET_LUMA = MonoIconPixelMath.LIGHT_TARGET_LUMA

    /** 定义见 [MonoIconPixelMath.TRANSPARENT_ALPHA]；入口名保持不变。 */
    const val TRANSPARENT_ALPHA = MonoIconPixelMath.TRANSPARENT_ALPHA

    /** 定义见 [MonoIconMaskShape.HOLE_FILL_ALPHA]；入口名保持不变。 */
    const val HOLE_FILL_ALPHA = MonoIconMaskShape.HOLE_FILL_ALPHA

    /** 定义见 [MonoIconSupersampling.SUPERSAMPLE]；入口名保持不变。 */
    const val SUPERSAMPLE = MonoIconSupersampling.SUPERSAMPLE

    /** 定义见 [MonoIconMaskShape.SOLID_GLYPH_PERCENT]；入口名保持不变。 */
    const val SOLID_GLYPH_PERCENT = MonoIconMaskShape.SOLID_GLYPH_PERCENT

    /** 定义见 [MonoIconMaskShape.BACKDROP_PLATE_MIN_SPAN_PERCENT]；入口名保持不变。 */
    const val BACKDROP_PLATE_MIN_SPAN_PERCENT = MonoIconMaskShape.BACKDROP_PLATE_MIN_SPAN_PERCENT

    /** 定义见 [MonoIconMaskShape.NEGATIVE_PLATE_MIN_SPAN_PERCENT]；入口名保持不变。 */
    const val NEGATIVE_PLATE_MIN_SPAN_PERCENT = MonoIconMaskShape.NEGATIVE_PLATE_MIN_SPAN_PERCENT

    /** 定义见 [MonoIconMaskShape.NEGATIVE_PLATE_MIN_HOLE_PERCENT]；入口名保持不变。 */
    const val NEGATIVE_PLATE_MIN_HOLE_PERCENT = MonoIconMaskShape.NEGATIVE_PLATE_MIN_HOLE_PERCENT

    /** 定义见 [MonoIconTintRules.GRAYSCALE_DARK_FLOOR]；入口名保持不变。 */
    const val GRAYSCALE_DARK_FLOOR = MonoIconTintRules.GRAYSCALE_DARK_FLOOR

    /** 实现见 [MonoIconPixelMath.lumaOf]；入口的签名保持不变。 */
    fun lumaOf(pixel: Int): Int = MonoIconPixelMath.lumaOf(pixel)

    /** 实现见 [MonoIconPixelMath.targetLuma]；入口的签名保持不变。 */
    fun targetLuma(color: Int): Int = MonoIconPixelMath.targetLuma(color)

    /** 实现见 [MonoIconPixelMath.isLightTarget]；入口的签名保持不变。 */
    fun isLightTarget(color: Int): Boolean = MonoIconPixelMath.isLightTarget(color)

    /** 实现见 [MonoIconPackageRules.isAlwaysSolidSilhouette]；入口的签名保持不变。 */
    fun isAlwaysSolidSilhouette(pkg: String?): Boolean = MonoIconPackageRules.isAlwaysSolidSilhouette(pkg)

    /** 实现见 [MonoIconPackageRules.usesProvidedDoubaoLogo]；入口的签名保持不变。 */
    fun usesProvidedDoubaoLogo(pkg: String?): Boolean = MonoIconPackageRules.usesProvidedDoubaoLogo(pkg)

    /** 实现见 [MonoIconPackageRules.usesProvidedGameLogo]；入口的签名保持不变。 */
    fun usesProvidedGameLogo(pkg: String?): Boolean = MonoIconPackageRules.usesProvidedGameLogo(pkg)

    /** 实现见 [MonoIconPackageRules.gameLogoResourceName]；入口的签名保持不变。 */
    fun gameLogoResourceName(pkg: String?): String? = MonoIconPackageRules.gameLogoResourceName(pkg)

    /** 实现见 [MonoIconPackageRules.usesOriginalAppIconSilhouette]；入口的签名保持不变。 */
    fun usesOriginalAppIconSilhouette(pkg: String?): Boolean = MonoIconPackageRules.usesOriginalAppIconSilhouette(pkg)

    /** 实现见 [MonoIconPackageRules.shouldFillEnclosedHoles]；入口的签名保持不变。 */
    fun shouldFillEnclosedHoles(targetColor: Int, vararg packages: String?): Boolean =
        MonoIconPackageRules.shouldFillEnclosedHoles(targetColor, *packages)

    /** 定义见 [MonoIconMaskShape.GLYPH_COVERAGE_PERCENT]；入口名保持不变。 */
    const val GLYPH_COVERAGE_PERCENT = MonoIconMaskShape.GLYPH_COVERAGE_PERCENT

    /** 实现见 [MonoIconMaskShape.transparentGlyphMask]；入口的签名保持不变。 */
    fun transparentGlyphMask(
        pixels: IntArray,
        width: Int,
        height: Int,
        fillHoles: Boolean = false,
    ): IntArray? = MonoIconMaskShape.transparentGlyphMask(pixels, width, height, fillHoles)

    /** 实现见 [MonoIconTintRules.grayscaleAlphaMask]；入口的签名保持不变。 */
    fun grayscaleAlphaMask(
        pixels: IntArray,
        targetColor: Int,
        pkg: String? = null,
    ): IntArray? = MonoIconTintRules.grayscaleAlphaMask(pixels, targetColor, pkg)

    /** 实现见 [MonoIconTintRules.tintMask]；入口的签名保持不变。 */
    fun tintMask(mask: IntArray, color: Int): IntArray = MonoIconTintRules.tintMask(mask, color)

    /** 实现见 [MonoIconPackageRules.allowsPlateInkExtraction]；入口的签名保持不变。 */
    fun allowsPlateInkExtraction(vararg packages: String?): Boolean =
        MonoIconPackageRules.allowsPlateInkExtraction(*packages)

    /** 定义见 [MonoIconPackageRules.ANDROID_PACKAGE]；入口名保持不变。 */
    const val ANDROID_PACKAGE = MonoIconPackageRules.ANDROID_PACKAGE

    /** 定义见 [MonoIconPackageRules.SHELL_PACKAGE]；入口名保持不变。 */
    const val SHELL_PACKAGE = MonoIconPackageRules.SHELL_PACKAGE

    /** 定义见 [MonoIconPackageRules.SYSTEMUI_PACKAGE]；入口名保持不变。 */
    const val SYSTEMUI_PACKAGE = MonoIconPackageRules.SYSTEMUI_PACKAGE

    /** 实现见 [MonoIconPackageRules.usesNotificationIconSource]；入口的签名保持不变。 */
    fun usesNotificationIconSource(pkg: String?, isSystemPackage: Boolean): Boolean =
        MonoIconPackageRules.usesNotificationIconSource(pkg, isSystemPackage)

    /** 实现见 [MonoIconTintRules.grayscaleValue]；入口的签名保持不变。 */
    fun grayscaleValue(sourceLuma: Int, targetColor: Int, pkg: String? = null): Int =
        MonoIconTintRules.grayscaleValue(sourceLuma, targetColor, pkg)

    /** 实现见 [MonoIconMaskShape.fillEnclosedTransparent]；入口的签名保持不变。 */
    fun fillEnclosedTransparent(
        mask: IntArray,
        width: Int,
        height: Int,
        transparentThreshold: Int = TRANSPARENT_ALPHA,
        fillAlpha: Int = HOLE_FILL_ALPHA,
    ): IntArray = MonoIconMaskShape.fillEnclosedTransparent(mask, width, height, transparentThreshold, fillAlpha)

    /** 实现见 [MonoIconInkExtraction.doubaoDetailMask]；入口的签名保持不变。 */
    fun doubaoDetailMask(
        pixels: IntArray,
        width: Int,
        height: Int,
        targetColor: Int,
    ): IntArray? = MonoIconInkExtraction.doubaoDetailMask(pixels, width, height, targetColor)

    /** 实现见 [MonoIconInkExtraction.extractPlateInkMask]；入口的签名保持不变。 */
    fun extractPlateInkMask(pixels: IntArray, width: Int, height: Int): IntArray? =
        MonoIconInkExtraction.extractPlateInkMask(pixels, width, height)

    /** 实现见 [MonoIconInkExtraction.extractFlatBackgroundMask]；入口的签名保持不变。 */
    fun extractFlatBackgroundMask(
        pixels: IntArray,
        width: Int,
        height: Int,
        fillHoles: Boolean = false,
        requireLightBase: Boolean = true,
    ): IntArray? = MonoIconInkExtraction.extractFlatBackgroundMask(pixels, width, height, fillHoles, requireLightBase)

    /** 实现见 [MonoIconInkExtraction.extractStencilMask]；入口的签名保持不变。 */
    fun extractStencilMask(pixels: IntArray, width: Int, height: Int): IntArray? =
        MonoIconInkExtraction.extractStencilMask(pixels, width, height)

    /**
     * 单个表面的图标渲染几何（纯逻辑，供状态栏 / 滚动通知 / AOD 共用同一套流程）。
     *
     * - [canvasPx]：最终输出位图的边长（各表面自己的图标槽栅格尺寸）；
     * - [targetHeightPx]：最终位图里图形包围盒的目标高度；0 表示由 fit() 按
     *   HEIGHT_FILL（78%）自适应（滚动通知等固定画布表面保持原有尺寸语义）；
     * - [renderCanvasPx] / [renderTargetHeightPx]：放大 [factor] 倍后的实际渲染参数。
     */
    data class MonoIconSurface(
        val canvasPx: Int,
        val targetHeightPx: Int,
        val factor: Int = SUPERSAMPLE,
    ) {
        val renderCanvasPx: Int get() = canvasPx * factor
        val renderTargetHeightPx: Int get() = if (targetHeightPx > 0) targetHeightPx * factor else 0
    }

    /** 实现见 [MonoIconSupersampling.planMonoIconSurface]；入口的签名保持不变。 */
    fun planMonoIconSurface(
        canvasPx: Int,
        targetHeightPx: Int = 0,
        supersample: Int = SUPERSAMPLE,
    ): MonoIconSurface = MonoIconSupersampling.planMonoIconSurface(canvasPx, targetHeightPx, supersample)

    /** 实现见 [MonoIconMaskShape.bboxFillPercent]；入口的签名保持不变。 */
    fun bboxFillPercent(
        pixels: IntArray,
        width: Int,
        height: Int,
        alphaThreshold: Int = TRANSPARENT_ALPHA,
    ): Int = MonoIconMaskShape.bboxFillPercent(pixels, width, height, alphaThreshold)

    /** 实现见 [MonoIconMaskShape.isSolidGlyph]；入口的签名保持不变。 */
    fun isSolidGlyph(
        pixels: IntArray,
        width: Int,
        height: Int,
        thresholdPercent: Int = SOLID_GLYPH_PERCENT,
        alphaThreshold: Int = TRANSPARENT_ALPHA,
    ): Boolean = MonoIconMaskShape.isSolidGlyph(pixels, width, height, thresholdPercent, alphaThreshold)

    /** 实现见 [MonoIconMaskShape.isBackdropPlateMask]；入口的签名保持不变。 */
    fun isBackdropPlateMask(
        alphaMask: IntArray,
        width: Int,
        height: Int,
        thresholdPercent: Int = SOLID_GLYPH_PERCENT,
        minSpanPercent: Int = BACKDROP_PLATE_MIN_SPAN_PERCENT,
        alphaThreshold: Int = TRANSPARENT_ALPHA,
    ): Boolean =
        MonoIconMaskShape.isBackdropPlateMask(
            alphaMask,
            width,
            height,
            thresholdPercent,
            minSpanPercent,
            alphaThreshold,
        )

    /** 实现见 [MonoIconMaskShape.isBackdropPlatePixels]；入口的签名保持不变。 */
    fun isBackdropPlatePixels(
        pixels: IntArray,
        width: Int,
        height: Int,
        thresholdPercent: Int = SOLID_GLYPH_PERCENT,
        minSpanPercent: Int = BACKDROP_PLATE_MIN_SPAN_PERCENT,
        alphaThreshold: Int = TRANSPARENT_ALPHA,
    ): Boolean =
        MonoIconMaskShape.isBackdropPlatePixels(pixels, width, height, thresholdPercent, minSpanPercent, alphaThreshold)

    /** 实现见 [MonoIconMaskShape.extractNegativePlateGlyph]；入口的签名保持不变。 */
    fun extractNegativePlateGlyph(
        alphaMask: IntArray,
        width: Int,
        height: Int,
    ): IntArray? = MonoIconMaskShape.extractNegativePlateGlyph(alphaMask, width, height)

    /** 实现见 [MonoIconSupersampling.downsamplePremultiplied]；入口的签名保持不变。 */
    fun downsamplePremultiplied(
        pixels: IntArray,
        width: Int,
        height: Int,
        factor: Int,
    ): IntArray = MonoIconSupersampling.downsamplePremultiplied(pixels, width, height, factor)
}
