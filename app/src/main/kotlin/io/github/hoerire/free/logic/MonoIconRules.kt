// 单色图标：候选、包名规则、像素数学、着色与视图规则、总控逻辑。

package io.github.hoerire.free.logic

import io.github.hoerire.free.logic.MonoIconPackageRules.FANQIE_PACKAGE
import io.github.hoerire.free.logic.MonoIconPackageRules.MEITUAN_PACKAGE
import io.github.hoerire.free.logic.MonoIconPixelMath.TRANSPARENT_ALPHA
import io.github.hoerire.free.logic.MonoIconPixelMath.isLightTarget
import io.github.hoerire.free.logic.MonoIconPixelMath.lumaOf

/**
 * 通知图标单色化的图标候选选择（纯逻辑，不依赖 android.*，可在 JVM 单测验证）。
 *
 * 只决定「按什么顺序尝试哪些候选」和「哪些包名走指定候选」，不产生像素；
 * 每个候选的提取、上色与适配画布由 hook 层完成。
 */
internal object MonoIconCandidates {
    /**
     * 强制走黑白灰的应用：这些图标的主体抠不干净，抠出来会丢细节（美团的袋鼠就是
     * 典型），所以不做抠图/重绘，直接用原应用图标做黑白灰。
     */
    val FORCE_GRAYSCALE_PACKAGES: Set<String> = setOf(MonoIconLogic.MEITUAN_PACKAGE)

    /**
     * 默认应用图标的候选提取顺序。
     *
     * 顺序的依据：
     * - 线稿（不透明浅色底板 + 深色线稿）最先：这类图标只有该候选能保留线稿；
     * - 负片（整块底板 + 透明挖空图案）必须排在白底分割与区域生长之前，
     *   否则整块底板会被当成图案，或由亮度映射产出反相图形；
     * - 白底 / 浅色底分割只在图标带底板（覆盖率达标）时尝试；
     * - 任意底色的底板分割排在区域生长之后：黑底白图案在这里被抽成白色图案，
     *   而不会变成「白色底板挖掉图案」；
     * - 亮度映射（照片式图标）最后兜底。
     *
     * @param coveragePercent 不透明覆盖率（百分比）。
     * @param plateInkAllowed 是否允许尝试线稿候选。
     */
    fun defaultOrder(coveragePercent: Int, plateInkAllowed: Boolean): List<MonoIconCandidate> {
        val order = ArrayList<MonoIconCandidate>(6)
        if (plateInkAllowed) order.add(MonoIconCandidate.PLATE_INK)
        order.add(MonoIconCandidate.NEGATIVE_PLATE)
        if (coveragePercent >= MonoIconLogic.GLYPH_COVERAGE_PERCENT) {
            order.add(MonoIconCandidate.FLAT_LIGHT_BASE)
        }
        order.add(MonoIconCandidate.GLYPH)
        if (coveragePercent >= MonoIconLogic.GLYPH_COVERAGE_PERCENT) {
            order.add(MonoIconCandidate.FLAT_ANY_BASE)
        }
        order.add(MonoIconCandidate.STENCIL)
        return order
    }
}

/** 通知图标可尝试的形状提取候选；每个候选都产出一张单色位图，失败时不产出。 */
internal enum class MonoIconCandidate {
    /** 不透明浅色底板 + 深色线稿，按与底色的对比度提取线稿。 */
    PLATE_INK,

    /** 主题 / 图标包的负片图标：整块不透明底板 + 透明挖空图案，取挖空部分。 */
    NEGATIVE_PLATE,

    /** 白底 / 浅色底去底：四角取底色，去掉与底色接近的像素。 */
    FLAT_LIGHT_BASE,

    /** 区域生长去底：从包围盒四边向内覆盖底板，保留被底板围住的图案。 */
    GLYPH,

    /** 任意底色的整块底板去底：与白底分割同一套取色逻辑，不限制底色亮度。 */
    FLAT_ANY_BASE,

    /** 照片式：去掉近白底板后按亮度映射 alpha。 */
    STENCIL,
}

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

/**
 * 通知图标按包名的取图策略（纯逻辑，不依赖 android.*，可在 JVM 单测验证）。
 *
 * 只回答「这个包名走哪条取图链路」：是否使用内置 logo、是否填内部透明孔、是否允许线稿提取、
 * 单色来源取应用图标还是通知自带图标。本对象不产生像素；提取、上色与适配画布由其它对象与
 * hook 层完成。
 */
internal object MonoIconPackageRules {
    /** 按包名定制的单色策略用到的包名（调用方与纯 JVM 单测共享）。 */
    const val QQ_PACKAGE = "com.tencent.mobileqq"
    const val DOUBAO_PACKAGE = "com.larus.nova"
    const val FANQIE_PACKAGE = "com.dragon.read"

    /** 美团：强制走应用图标黑白灰，不做抠图/剪影；灰度映射固定为亮色页面反相、暗色页面原样（见 [MonoIconTintRules.grayscaleValue]）。 */
    const val MEITUAN_PACKAGE = "com.sankuai.meituan"

    /** 豆包通知图标优先使用的内置用户提供 logo 资源名（res/drawable-nodpi/<name>.webp）。 */
    const val DOUBAO_LOGO_RESOURCE = "doubao_notification_logo"

    /**
     * 内置用户提供 logo 的唯一包名表：包名 → 资源名（res/drawable-nodpi/<资源名>.webp）。
     *
     * 覆盖 9 款游戏（含和平精英旧包名共 10 个包名），只提供 alpha 墨迹掩码，由调用方按当前
     * 目标色上色。新增游戏/内置 logo 时只需：
     * 1. 在下面加一行「包名 to 资源名」（行尾注释应用名）；
     * 2. 把对应的 <资源名>.webp 放进 app/src/main/res/drawable-nodpi/；
     * 3. 新增内置 logo 时还需把资源名加入 res/raw/keep.xml 的 tools:keep，避免 R8 资源收缩删除动态引用资源。
     * 调用方通过 resources.getIdentifier 按资源名解析，不需要再改 when / R.drawable 映射。
     */
    val PROVIDED_LOGO_RESOURCES: Map<String, String> =
        linkedMapOf(
            "com.tencent.tmgp.sgame" to "honor_of_kings_notification_logo", // 王者荣耀
            "com.tencent.tmgp.cf" to "crossfire_notification_logo", // 穿越火线
            "com.tencent.tmgp.pubgmhd" to "game_for_peace_notification_logo", // 和平精英
            "com.tencent.tmgp.pubgm" to "game_for_peace_notification_logo", // 和平精英（旧版/渠道包名）
            "com.tencent.KiHan" to "naruto_notification_logo", // 火影忍者
            "com.tencent.tmgp.speedmobile" to "qq_speed_notification_logo", // QQ飞车
            "com.tencent.tmgp.cod" to "cod_notification_logo", // 使命召唤手游
            "com.tencent.tmgp.dnf" to "dnf_notification_logo", // 地下城与勇士手游
            "com.tencent.jkchess" to "golden_spatula_notification_logo", // 金铲铲之战
            "com.tencent.lolm" to "lol_mobile_notification_logo", // 英雄联盟手游
        )

    /** 所有使用内置游戏 logo 的包名集合（9 款游戏，含和平精英旧包名共 10 个），派生自 [PROVIDED_LOGO_RESOURCES]。 */
    val GAME_LOGO_PACKAGES: Set<String> = PROVIDED_LOGO_RESOURCES.keys

    /**
     * 手绘 / 描摹字形 / 软件更新字形使用的包名（仅用于集中登记与核对）。
     *
     * 包名唯一来源是 [NotificationIconPackages.HAND_DRAWN_PACKAGES]；字形数据本身仍维护在
     * NotificationIconOverrides 中（GLYPHS / TRACED_GLYPHS / SOFTWARE_UPDATE_PACKAGES），
     * 增删字形时只改包名表与 NotificationIconOverrides，本表自动跟随。
     */
    val HAND_DRAWN_PACKAGES: Set<String> = NotificationIconPackages.HAND_DRAWN_PACKAGES

    /**
     * 所有按包名适配的应用包名总表（供核对/排查/单测使用，不参与运行时判断）。
     *
     * 汇总所有按包名适配的应用：
     * - QQ / 豆包 / 番茄 / 美团：各有独立的特殊策略常量与函数，见本对象上方常量；
     * - 内置 logo 游戏：全部派生自 [PROVIDED_LOGO_RESOURCES] 的 keys，新增时只改这张表；
     * - 手绘 / 描摹 / 软件更新字形：派生自 [HAND_DRAWN_PACKAGES]，字形自身数据仍在
     *   NotificationIconOverrides 中维护。
     */
    val ADAPTED_PACKAGES: Set<String> =
        buildSet {
            add(QQ_PACKAGE)
            add(DOUBAO_PACKAGE)
            add(FANQIE_PACKAGE)
            add(MEITUAN_PACKAGE)
            addAll(PROVIDED_LOGO_RESOURCES.keys)
            addAll(HAND_DRAWN_PACKAGES)
        }

    /** 框架包（framework-res）：系统服务以该包名发通知（如 LSPosed 状态/模块更新通知）。 */
    const val ANDROID_PACKAGE = "android"

    /** Shell：常代发其它模块/工具的通知（如 BatteryRecorder）。 */
    const val SHELL_PACKAGE = "com.android.shell"

    /** SystemUI：开发者选项、截图等系统提示通知。 */
    const val SYSTEMUI_PACKAGE = "com.android.systemui"

    /** QQ：亮色页面与暗色页面都统一成实心剪影（唯一启用内部孔填充的应用）。 */
    fun isAlwaysSolidSilhouette(pkg: String?): Boolean = pkg == QQ_PACKAGE

    /** 豆包：优先直接展示内置的用户提供 logo（原样保留白底/脸部/黑发/围巾与透明背景）。 */
    fun usesProvidedDoubaoLogo(pkg: String?): Boolean = pkg == DOUBAO_PACKAGE

    /**
     * 王者荣耀 / 穿越火线 / 和平精英 / 火影忍者 / QQ飞车 / 使命召唤 / 地下城与勇士 /
     * 金铲铲之战 / 英雄联盟手游：优先使用内置的用户提供 logo。
     *
     * 与豆包不同，游戏 logo 是透明底黑色墨迹，只取 alpha 作为掩码，由调用方按当前 tint 上色。
     */
    fun usesProvidedGameLogo(pkg: String?): Boolean =
        pkg != null && PROVIDED_LOGO_RESOURCES.containsKey(pkg)

    /** 游戏包名对应的内置 logo 资源名（res/drawable-nodpi/<name>.webp）；非游戏返回 null。 */
    fun gameLogoResourceName(pkg: String?): String? =
        if (pkg == null) null else PROVIDED_LOGO_RESOURCES[pkg]

    /** 豆包：logo 资源不可用时的回退，从原应用图标生成保留头像细节的单色掩码。 */
    fun usesOriginalAppIconSilhouette(pkg: String?): Boolean = pkg == DOUBAO_PACKAGE

    /**
     * 是否填充被外轮廓包住的内部透明孔。
     *
     * - QQ：亮色页面（深 tint）与暗色页面（亮 tint）都填，统一为实心企鹅剪影；
     * - 番茄小说：恒不填，亮色与暗色页面都保留原始透明细节；
     * - 豆包：不填（主路径走头像细节 [MonoIconInkExtraction.doubaoDetailMask]；回退到默认链路时也保留原始透明细节）；
     * - 其它所有应用（含微信、DSH 等默认应用）：无论亮色还是暗色页面都不填，
     *   保留图标原始 alpha 与透明镂空细节，避免暗色页面被填成实心而丢失细节。
     *
     * [targetColor] 仅为保持调用方与测试签名兼容而保留，不影响判定。
     * [packages] 可同时传通知包名与图标视图包名；任一命中特殊包名即按特殊策略处理，
     * 番茄 / 豆包优先于 QQ，避免通知包名不一致时误命中。
     */
    @Suppress("UNUSED_PARAMETER")
    fun shouldFillEnclosedHoles(targetColor: Int, vararg packages: String?): Boolean {
        if (packages.any { it == FANQIE_PACKAGE }) return false
        if (packages.any { it == DOUBAO_PACKAGE }) return false
        return packages.any { it == QQ_PACKAGE }
    }

    /**
     * 是否允许走「不透明多色底板 + 深色线稿」提取分支（Tiger Trade）。
     *
     * 番茄 / QQ / 豆包不走线稿提取：三者各有固定的取图链路（豆包走头像细节链路），线稿提取会改变它们的输出。
     */
    fun allowsPlateInkExtraction(vararg packages: String?): Boolean =
        packages.none { it == FANQIE_PACKAGE || it == QQ_PACKAGE || it == DOUBAO_PACKAGE }

    /**
     * 系统 / Shell / 框架通知是否改用「通知自带的 smallIcon」作为单色来源。
     *
     * 普通第三方应用仍保持「应用图标唯一来源」；但系统组件（framework pkg=android、
     * Shell、SystemUI，以及 PackageManager 判定为系统包/系统 uid 的预装系统应用）发出的
     * 通知，其 PackageManager 应用图标往往只是通用系统图标（framework 的
     * android.R.mipmap.ic_launcher_android、Shell 无自带图标时的默认图标等），并不代表
     * 通知身份；真正身份在通知自己的 smallIcon 里（LSPosed 的 BITMAP 图标、Shell 代发
     * 的 BatteryRecorder 资源图标、SystemUI 的 stat_* 图标等）。这类通知改用通知自带图标，
     * 保留其 alpha / 图案做统一单色 tint，不套用 PackageManager 应用图标。
     *
     * 已登记包名适配的包（[ADAPTED_PACKAGES]：QQ/豆包/番茄/美团/游戏/手绘/描摹/软件更新等）
     * 即使预装在系统分区也仍走各自既有链路，避免系统包判定覆盖既有适配。
     *
     * @param isSystemPackage 调用方按 PackageManager 判定的系统包（FLAG_SYSTEM /
     *   FLAG_UPDATED_SYSTEM_APP 或系统 uid）；纯逻辑单测直接传入。
     */
    fun usesNotificationIconSource(pkg: String?, isSystemPackage: Boolean): Boolean {
        if (pkg.isNullOrEmpty()) return false
        if (pkg in ADAPTED_PACKAGES) return false
        return isSystemPackage ||
            pkg == ANDROID_PACKAGE ||
            pkg == SHELL_PACKAGE ||
            pkg == SYSTEMUI_PACKAGE
    }
}

/**
 * 通知图标像素的基础量（纯逻辑，不依赖 android.*，可在 JVM 单测验证）。
 *
 * 各取图算法共用的亮度、目标色明暗、色差与透明阈值集中在本对象，供掩码整形、墨迹提取与
 * 上色引用，同一个阈值只定义一次。
 */
internal object MonoIconPixelMath {
    /** `targetLuma` 达到该值即视为亮色目标（暗色状态栏/页面）。 */
    const val LIGHT_TARGET_LUMA = 128

    /** 与现有取图算法一致的"透明" alpha 阈值。 */
    const val TRANSPARENT_ALPHA = 8

    /** ARGB 像素的亮度（0..255）：RGB 按 299 / 587 / 114 加权，alpha 不参与。 */
    fun lumaOf(pixel: Int): Int =
        (((pixel shr 16) and 0xFF) * 299 +
            ((pixel shr 8) and 0xFF) * 587 +
            (pixel and 0xFF) * 114) / 1000

    /** 目标色的亮度，口径与 [lumaOf] 相同。 */
    fun targetLuma(color: Int): Int = lumaOf(color)

    /** 目标色是亮色（通常是暗色状态栏/暗色页面）。 */
    fun isLightTarget(color: Int): Boolean = targetLuma(color) >= LIGHT_TARGET_LUMA

    /** 两个 RGB 颜色的色差：三个通道差值的最大值；alpha 不参与比较。 */
    fun colorDistance(a: Int, b: Int): Int =
        maxOf(
            kotlin.math.abs(((a shr 16) and 0xFF) - ((b shr 16) and 0xFF)),
            kotlin.math.abs(((a shr 8) and 0xFF) - ((b shr 8) and 0xFF)),
            kotlin.math.abs((a and 0xFF) - (b and 0xFF)),
        )
}

/**
 * 通知图标的目标色上色与灰度映射（纯逻辑，不依赖 android.*，可在 JVM 单测验证）。
 *
 * 掩码只描述形状，颜色一律取自当前目标色：可见像素的 RGB 恒等于目标色的 RGB，不保留原图或
 * 灰度的 RGB，否则状态栏会出现灰色图标。灰度兜底只改变亮度到 alpha 的映射，不改变掩码形状。
 */
internal object MonoIconTintRules {
    /** 暗色页面的灰阶输出下限：保证浅色主体在深底上也不会消失。 */
    const val GRAYSCALE_DARK_FLOOR = 150

    /**
     * 灰度兜底的亮度映射：返回 0..255 的**明暗强度**（由 [grayscaleAlphaMask] 转成 alpha，
     * 再由调用方统一用目标 tint 上色；不作为灰色 RGB 直接输出）。
     *
     * - 亮色页面（深 tint，`targetLuma < 128`）：反相映射；
     * - 暗色页面（亮 tint，`targetLuma >= 128`）：仍以反相保证深色主体变亮，同时把整段
     *   输出抬到 [GRAYSCALE_DARK_FLOOR]..255，避免浅色笔画在深底上直接消失。
     * - 番茄小说与美团：固定映射（亮色页面反相、暗色页面原样），不参与暗色页面的抬亮；
     *   依据是这两个应用的灰度表现以已发布版本的输出为准。美团在调用方强制走灰度，
     *   不进入抠图/剪影/填孔链路。
     */
    fun grayscaleValue(sourceLuma: Int, targetColor: Int, pkg: String? = null): Int {
        val luma = sourceLuma.coerceIn(0, 255)
        val shaped = ((luma - 128) * 1.55f + 128f).toInt().coerceIn(0, 255)
        if (pkg == FANQIE_PACKAGE || pkg == MEITUAN_PACKAGE) {
            // 番茄小说 / 美团：保持固定映射（亮色页面反相、暗色页面原样），不受暗色抬亮影响。
            return if (isLightTarget(targetColor)) shaped else 255 - shaped
        }
        if (!isLightTarget(targetColor)) return 255 - shaped
        val inverted = 255 - shaped
        return (GRAYSCALE_DARK_FLOOR + inverted * (255 - GRAYSCALE_DARK_FLOOR) / 255)
            .coerceIn(0, 255)
    }

    /**
     * 灰度 / 照片式兜底的 **alpha 掩码**：亮度经 [grayscaleValue] 映射成强度，再乘源 alpha。
     *
     * 明暗表现与灰度输出一致：暗色页面（亮 tint，深色背景）强度直接作 alpha；
     * 亮色页面（深 tint，浅色背景）取反后作 alpha。灰度里"灰 RGB 相对背景的可见度"
     * 在这里即"目标 tint 的 alpha"，所有可见像素都由调用方用统一目标色上色（不输出灰色 RGB）。
     *
     * 可见像素不足 2% 返回 null；完全透明或纯色无对比的输入由调用方决定是否兜底。
     */
    fun grayscaleAlphaMask(
        pixels: IntArray,
        targetColor: Int,
        pkg: String? = null,
    ): IntArray? {
        val out = IntArray(pixels.size)
        var visible = 0
        val lightTarget = isLightTarget(targetColor)
        for (index in pixels.indices) {
            val pixel = pixels[index]
            val alpha = pixel ushr 24
            if (alpha <= TRANSPARENT_ALPHA) continue
            val value = grayscaleValue(lumaOf(pixel), targetColor, pkg)
            val strength = if (lightTarget) value else 255 - value
            val outAlpha = strength * alpha / 255
            if (outAlpha <= TRANSPARENT_ALPHA) continue
            out[index] = outAlpha
            visible++
        }
        if (visible * 100 / pixels.size.coerceAtLeast(1) < 2) return null
        return out
    }

    /**
     * 用统一目标色给 alpha 掩码上色：可见像素的 RGB 恒等于 `targetColor` 的 RGB，
     * 绝不保留原图 / 灰度的 RGB（避免状态栏出现灰蒙蒙的灰色图标）。
     */
    fun tintMask(mask: IntArray, color: Int): IntArray {
        val out = IntArray(mask.size)
        val targetAlpha = (color ushr 24) and 0xFF
        val rgb = color and 0x00FFFFFF
        for (index in mask.indices) {
            val alpha = mask[index]
            if (alpha <= 0) continue
            out[index] = ((alpha * targetAlpha / 255) shl 24) or rgb
        }
        return out
    }
}

/**
 * 通知图标单色化的视图级判定（纯逻辑，不依赖 android.*，可在 JVM 单测验证）。
 *
 * 视图树、资源 id 与通知 key 的规则在 [NotificationIconScope]；本对象补充三类只依赖
 * 类名、标志位与颜色值的判定：视图类是否属于 StatusBarIconView 系、根视图是否属于
 * 锁屏 / 息屏显示、通知来源是否为系统应用，以及图标色是否可用。
 */
internal object MonoIconViewRules {
    /** 息屏显示图标行最多可转换的图标个数：第 6 个起系统画的是「…」。 */
    const val AOD_ICON_ROW_LIMIT = 6

    /** 系统 uid 上界（不含）：uid 低于它的应用视为系统应用。 */
    const val SYSTEM_UID_LIMIT = 10000

    /** 状态栏图标色尚未下发时的哨兵值。 */
    const val COLOR_UNSET = Int.MIN_VALUE

    /**
     * 息屏显示的图标颜色兜底顺序：息屏显示的图标颜色只落在这些字段上。
     *
     * mIconColor 是系统最后一次给图标设的 tint，最接近实际绘制颜色；
     * 其余三个分别是静态底板色、装饰色、底板色，按这个顺序退。
     */
    val COLOR_FIELDS: Array<String> =
        arrayOf("mIconColor", "mDrawableColor", "mDecorColor", "mStaticDrawableColor")

    /**
     * 视图类是否属于 StatusBarIconView 系。
     *
     * [classNames] 为视图自身及其各级父类的类名（到 View / ImageView 之前为止）；
     * StatIconView 等子类的类名里都带有 StatusBarIconView，任一级命中即算。
     */
    fun isStatusBarIconViewClass(classNames: List<String>): Boolean =
        classNames.any { it.contains("StatusBarIconView") }

    /**
     * 根视图是否属于锁屏 / 息屏显示。
     *
     * 息屏显示没有状态栏窗口，图标树挂在 KeyguardRootView 下；厂商也可能换成
     * 息屏显示自己的容器，所以按名字同时认这几类根。
     */
    fun isKeyguardRoot(rootClassName: String): Boolean =
        rootClassName.contains("KeyguardRootView") ||
            rootClassName.contains("KeyguardView") ||
            rootClassName.contains("KeyguardScene") ||
            rootClassName.lowercase().contains("aod")

    /**
     * 通知来源是否为系统应用：带有系统应用标志，或 uid 低于 [SYSTEM_UID_LIMIT]。
     * 两者都不满足按第三方应用处理。
     */
    fun isSystemSourceApp(hasSystemFlag: Boolean, uid: Int): Boolean =
        hasSystemFlag || uid < SYSTEM_UID_LIMIT

    /** 颜色的 alpha 通道非 0，可以作为图标色使用。 */
    fun hasAlpha(color: Int): Boolean = (color ushr 24) != 0

    /** 状态栏图标色已下发（不是 [COLOR_UNSET]）且 alpha 非 0。 */
    fun hasStatusBarColor(color: Int): Boolean = color != COLOR_UNSET && hasAlpha(color)

    /** 息屏显示图标行已画满：已显示的图标数达到 [AOD_ICON_ROW_LIMIT]。 */
    fun isAodIconRowFull(shownCount: Int): Boolean = shownCount >= AOD_ICON_ROW_LIMIT
}
