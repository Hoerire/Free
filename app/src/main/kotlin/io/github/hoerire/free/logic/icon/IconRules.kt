package io.github.hoerire.free.logic.icon

import io.github.hoerire.free.logic.icon.MonoIconPackageRules.FANQIE_PACKAGE
import io.github.hoerire.free.logic.icon.MonoIconPackageRules.MEITUAN_PACKAGE
import io.github.hoerire.free.logic.icon.MonoIconPixelMath.TRANSPARENT_ALPHA
import io.github.hoerire.free.logic.icon.MonoIconPixelMath.isLightTarget
import io.github.hoerire.free.logic.icon.MonoIconPixelMath.lumaOf
import io.github.hoerire.free.logic.icon.MonoIconMaskShape.fillEnclosedTransparent
import io.github.hoerire.free.logic.icon.MonoIconPixelMath.colorDistance
import kotlin.math.roundToInt
import io.github.hoerire.free.config.StatusIconOption
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

// 单色图标：候选、包名规则、像素数学、着色与视图规则、总控逻辑。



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

    /** 实现见 [MonoIconInkExtraction.extractLightInkOnPlateMask]；入口的签名保持不变。 */
    fun extractLightInkOnPlateMask(pixels: IntArray, width: Int, height: Int): IntArray? =
        MonoIconInkExtraction.extractLightInkOnPlateMask(pixels, width, height)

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

// 单色图标：几何、字形遮罩、遮罩形状与超采样。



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

// 单色图标：墨迹抽取。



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

    /** 彩色底板 + 浅色图案（[extractLightInkOnPlateMask]）的阈值。 */
    private const val LIGHT_PLATE_MIN_COVERAGE_PERCENT = 70
    private const val LIGHT_INK_MIN_CHANNEL = 200
    private const val LIGHT_PLATE_MAX_CHANNEL = 120
    private const val LIGHT_INK_MIN_PERMILLE = 40
    private const val LIGHT_INK_MAX_PERCENT = 50
    private const val LIGHT_PLATE_MIN_PERCENT = 40
    private const val LIGHT_INK_AMBIGUOUS_MAX_PERCENT = 25
    private const val LIGHT_INK_ALPHA_FLOOR = 150
    private const val LIGHT_PLATE_MIN_CHROMA = 40
    private const val LIGHT_PLATE_DARK_MAX_CHANNEL = 120
    private const val LIGHT_PLATE_MIN_COHERENT_PERCENT = 45
    private const val LIGHT_PLATE_MIN_HUE_PERCENT = 80
    private const val HUE_BUCKET_COUNT = 24
    private const val HUE_WINDOW_BUCKETS = 3

    /** 色相所在区间（0..23，每格 15°）；调用方保证 [chroma] 大于 0。 */
    private fun hueBucket(
        red: Int,
        green: Int,
        blue: Int,
        maxChannel: Int,
        chroma: Int,
    ): Int {
        val hue =
            when (maxChannel) {
                red -> ((green - blue) * 60 / chroma).mod(360)
                green -> (blue - red) * 60 / chroma + 120
                else -> (red - green) * 60 / chroma + 240
            }.mod(360)
        return hue / (360 / HUE_BUCKET_COUNT)
    }

    /**
     * 从「不透明彩色底板（纯色或渐变）+ 浅色图案」里提取浅色图案的 alpha。
     *
     * 系统通知的徽标式小图标（彩色纯色或渐变底板上的浅色图案）与「浅色标志 + 彩色渐变底」
     * 的应用图标均属此类。[extractPlateInkMask] 只识别「亮底 + 深色线稿」，
     * [extractFlatBackgroundMask] 要求四角底色一致，渐变底均不命中。
     *
     * 这里不取底色，改看每个像素三通道里的最小值：白色图案的最小通道接近 255，彩色或深色
     * 底板的最小通道明显偏低，底板是什么颜色、是否渐变都不影响。
     *
     * 触发条件（不满足返回 null，调用方保留原图标或继续后续候选）：
     * - 不透明覆盖率 ≥ 70%（整块底板的图标）；
     * - 浅色像素（最小通道 ≥ 200）占不透明像素的 4%–50%；
     * - 底板像素（最小通道 ≤ 120）占不透明像素的 40% 以上；
     * - 介于两者之间的像素不超过 25%。底板偏浅或图案不是接近纯白时不做，
     *   避免把浅色底板画成半透明方块。
     * - 底板是单色系：彩色像素的色相集中在 45° 以内（渐变只改明暗），或以深色中性色为主；
     *   照片式图标的高光不算图案。
     *
     * 输出掩码：浅色图案按最小通道从 150 线性给出 alpha（乘以原 alpha），底板透明；
     * 拉满 255 的基准取浅色像素最小通道的中位数，纯白图案即 255。
     */
    fun extractLightInkOnPlateMask(pixels: IntArray, width: Int, height: Int): IntArray? {
        if (width <= 0 || height <= 0) return null
        val total = width * height
        if (pixels.size < total || total == 0) return null
        var opaque = 0L
        var ink = 0L
        var plate = 0L
        var colored = 0L
        var darkNeutral = 0L
        val inkHistogram = IntArray(256)
        val hueBuckets = IntArray(HUE_BUCKET_COUNT)
        for (index in 0 until total) {
            val pixel = pixels[index]
            if ((pixel ushr 24) < PLATE_OPAQUE_ALPHA) continue
            opaque++
            val red = (pixel shr 16) and 0xFF
            val green = (pixel shr 8) and 0xFF
            val blue = pixel and 0xFF
            val minChannel = minOf(red, green, blue)
            val maxChannel = maxOf(red, green, blue)
            if (minChannel >= LIGHT_INK_MIN_CHANNEL) {
                ink++
                inkHistogram[minChannel]++
            } else if (minChannel <= LIGHT_PLATE_MAX_CHANNEL) {
                plate++
            }
            val chroma = maxChannel - minChannel
            if (chroma >= LIGHT_PLATE_MIN_CHROMA) {
                colored++
                hueBuckets[hueBucket(red, green, blue, maxChannel, chroma)]++
            } else if (maxChannel <= LIGHT_PLATE_DARK_MAX_CHANNEL) {
                darkNeutral++
            }
        }
        if (opaque == 0L) return null
        if (opaque * 100 / total < LIGHT_PLATE_MIN_COVERAGE_PERCENT) return null
        if (ink * 1000 / opaque < LIGHT_INK_MIN_PERMILLE) return null
        if (ink * 100 / opaque > LIGHT_INK_MAX_PERCENT) return null
        if (plate * 100 / opaque < LIGHT_PLATE_MIN_PERCENT) return null
        if ((opaque - ink - plate) * 100 / opaque > LIGHT_INK_AMBIGUOUS_MAX_PERCENT) return null
        // 底板必须是单色系：彩色像素的色相集中（渐变只改变明暗，不改变色相），或以深色中性色为主。
        // 照片式图标的底色杂乱，这里的浅色像素只是高光和反光，不能当图案。
        if ((colored + darkNeutral) * 100 / opaque < LIGHT_PLATE_MIN_COHERENT_PERCENT) return null
        if (colored >= darkNeutral) {
            var bestWindow = 0L
            for (start in 0 until HUE_BUCKET_COUNT) {
                var window = 0L
                for (offset in 0 until HUE_WINDOW_BUCKETS) window += hueBuckets[(start + offset) % HUE_BUCKET_COUNT]
                if (window > bestWindow) bestWindow = window
            }
            if (bestWindow * 100 < colored * LIGHT_PLATE_MIN_HUE_PERCENT) return null
        }

        // 归一化基准取浅色像素最小通道的中位数：纯白图案是 255；略带底色的浅色图案（如 #E8F8E8）
        // 按它拉满，图案内部不会因为原图的明暗渐变而变成半透明。
        var accumulated = 0L
        var inkReference = LIGHT_INK_MIN_CHANNEL
        for (channel in LIGHT_INK_MIN_CHANNEL..255) {
            accumulated += inkHistogram[channel]
            if (accumulated * 2 >= ink) {
                inkReference = channel
                break
            }
        }
        val mask = IntArray(total)
        val span = maxOf(1, inkReference - LIGHT_INK_ALPHA_FLOOR)
        for (index in 0 until total) {
            val pixel = pixels[index]
            val alpha = pixel ushr 24
            if (alpha <= TRANSPARENT_ALPHA) continue
            val minChannel = minOf((pixel shr 16) and 0xFF, (pixel shr 8) and 0xFF, pixel and 0xFF)
            val strength = ((minChannel - LIGHT_INK_ALPHA_FLOOR) * 255 / span).coerceIn(0, 255)
            if (strength <= TRANSPARENT_ALPHA) continue
            val outAlpha = strength * alpha / 255
            if (outAlpha <= TRANSPARENT_ALPHA) continue
            mask[index] = outAlpha
        }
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

// 通知图标：覆盖字形数据与规则、描摹数据、包名与作用域规则。


/**
 * 通知图标描摹字形与手写轮廓的数据表：只含坐标数据，不含绘制对象。
 *
 * 描摹字形的轮廓数据串按包名登记（[TRACED_GLYPHS]），手写轮廓（CC 加速器、淘宝）单独成表。
 * 构造 Path 由 hook/NotificationIconOverrides 与 hook/NotificationIconOverrideGlyphPaths 完成；
 * 数据与 Android 无关，JVM 单测可以直接校验。
 */
internal object NotificationIconOverrideGlyphData {
    /**
     * 描摹字形：包名 → 轮廓数据串。
     *
     * 数据格式：每个环写作 `x,y x,y …`，环之间用 `|` 分隔；第一个环是外轮廓，其余是挖空。
     * 坐标是描摹时的源图像素或换算后的 24 网格值，绘制时按包围盒缩放到状态栏尺寸，
     * 不要求归一到 24 网格。解析规则见 [NotificationIconOverrideTracedData.loops]。
     *
     * 只登记「主体抠得干净」的图标。照片式人脸这类复杂图标不在此表逐个适配：
     * 自动链路失败后由 hook/NotificationIconMonoBitmaps 把原图标转成黑白灰。
     *
     * 多行数据串的每一段末尾保留空格。字符串直接拼接时末尾空格一旦丢失，相邻坐标会粘成一个
     * token（如 `16.62,14.6616.52`），解析出的包围盒畸形。环之间必须有 `|` 分隔，`|` 两侧有无空格均可。
     *
     * 条目的包名与 [NotificationIconPackages.TRACED_PACKAGES] 一致，增删条目时两处同步修改。
     */
    val TRACED_GLYPHS: Map<String, String> =
        mapOf(
            // 京东：各版本推送带的 smallIcon 不统一（狗头或「JD」字），统一用 Joy 狗字形。
            // 轮廓内填实，原因是细线稿在 44px 下过淡；眼睛 / 嘴巴 / 鼻子从实心剪影里挖空，
            // 放大后五官仍然清楚。
            NotificationIconPackages.JD_PACKAGE to
                "116,49 114,49 114,50 113,50 113,51 112,51 112,52 111,52 111,53 109,53 109,54 108,54 108,55 106,55 106,56 105,56 105,57 103,57 103,58 101,58 101,59 99,59 99,60 96,60 96,61 93,61 93,58 90,58 90,59 89,59 89,62 92,62 92,61 93,61 93,91 92,91 92,92 86,92 86,90 85,90 85,85 84,85 84,82 83,82 83,81 82,81 82,83 81,83 81,86 80,86 80,89 79,89 79,91 78,91 78,92 73,92 73,91 72,91 72,84 71,84 71,85 70,85 70,86 69,86 69,87 68,87 68,88 67,88 67,89 66,89 66,90 65,90 65,91 64,91 64,92 59,92 59,88 60,88 60,86 61,86 61,84 62,84 62,83 63,83 63,81 64,81 64,79 63,79 63,78 62,78 62,77 61,77 61,76 60,76 60,70 61,70 61,68 64,68 64,70 65,70 65,72 66,72 66,73 69,73 69,71 70,71 70,69 71,69 71,68 72,68 72,66 73,66 73,64 74,64 74,63 75,63 75,62 73,62 73,61 69,61 69,60 66,60 66,59 63,59 63,58 60,58 60,57 58,57 58,56 56,56 56,55 54,55 54,54 52,54 52,53 50,53 50,52 49,52 49,51 47,51 47,50 46,50 46,49 44,49 44,48 43,48 43,47 42,47 42,46 40,46 40,45 39,45 39,44 38,44 38,43 37,43 37,42 36,42 36,40 35,40 35,42 34,42 34,45 33,45 33,46 32,46 32,48 31,48 31,49 30,49 30,50 29,50 29,51 28,51 28,52 26,52 26,53 24,53 24,54 21,54 21,55 14,55 14,54 13,54 13,53 12,53 12,52 11,52 11,51 10,51 10,44 11,44 11,41 12,41 12,39 13,39 13,37 14,37 14,36 15,36 15,34 16,34 16,31 17,31 17,28 18,28 18,24 19,24 19,21 20,21 20,20 21,20 21,19 22,19 22,18 28,18 28,19 30,19 30,20 32,20 32,21 34,21 34,22 35,22 35,21 36,21 36,20 37,20 37,19 38,19 38,18 39,18 39,17 40,17 40,16 42,16 42,15 43,15 43,14 45,14 45,13 47,13 47,12 48,12 48,11 50,11 50,10 52,10 52,9 54,9 54,8 57,8 57,7 59,7 59,6 62,6 62,5 65,5 65,4 68,4 68,3 72,3 72,2 77,2 77,1 83,1 83,0 111,0 111,1 117,1 117,2 120,2 120,3 122,3 122,4 124,4 124,5 125,5 125,6 127,6 127,7 128,7 128,9 129,9 129,11 130,11 130,25 129,25 129,28 128,28 128,31 127,31 127,34 126,34 126,36 125,36 125,37 124,37 124,35 125,35 125,30 122,30 122,31 121,31 121,32 119,32 119,33 116,33 116,34 113,34 113,35 108,35 108,36 97,36 97,35 92,35 92,34 89,34 89,33 86,33 86,32 84,32 84,31 83,31 83,30 82,30 82,29 80,29 80,28 79,28 79,26 78,26 78,25 77,25 77,24 72,24 72,29 73,29 73,31 74,31 74,32 75,32 75,33 76,33 76,34 77,34 77,35 79,35 79,36 80,36 80,37 82,37 82,38 84,38 84,39 87,39 87,40 90,40 90,41 97,41 97,42 108,42 108,41 115,41 115,43 116,43 116,44 114,44 114,47 117,47 117,44 118,44 118,45 119,45 119,46 118,46 118,47 117,47 117,48 116,48 | 106,3 106,4 104,4 104,5 102,5 102,10 103,10 103,11 104,11 104,12 107,12 107,13 119,13 119,12 122,12 122,11 123,11 123,10 124,10 124,6 123,6 123,5 121,5 121,4 118,4 118,3 | 78,20 78,19 79,19 79,18 80,18 80,13 79,13 79,12 78,12 78,11 73,11 73,12 72,12 72,13 71,13 71,18 72,18 72,19 73,19 73,20 | 122,40 122,38 123,38 123,37 124,37 124,39 123,39 123,40 | 74,58 74,61 75,61 75,62 76,62 76,63 79,63 79,59 77,59 77,58",
            NotificationIconPackages.MEITUAN_TAKEOUT_PACKAGE to
                "M37.11,27.33L39.78,27.33L43.33,28.67L46.44,32.22L49.56,47.78L50.89,47.78L51.78,46.44L54.00,32.67L56.67,29.11L60.67,27.33L65.11,27.78L67.33,29.11L70.00,32.67L70.44,37.56L66.44,51.78L70.44,54.44L74.00,58.00L76.22,61.56L77.11,65.11L76.67,69.11L74.89,72.67L72.22,75.78L68.67,78.44L63.33,81.11L58.44,82.44L58.00,85.56L36.67,85.56L36.67,68.67L35.78,61.56L29.56,36.67L30.00,33.56L31.33,30.89L33.56,28.67L36.67,27.78Z M49.56,57.11L50.89,57.11L52.67,58.89L53.11,60.67L53.11,62.89L51.33,66.00L49.56,66.00L47.78,63.78L47.78,59.78L49.11,57.56Z M50.89,71.78L51.78,71.78L54.89,74.89L56.22,75.33L60.22,74.89L60.22,76.22L58.44,76.67L54.89,76.22L53.11,75.33L50.44,72.22Z",
            // 支付宝：描图标前景层里的「支」（含下方飘带），图标底部的「AI」不列入。
            NotificationIconPackages.ALIPAY_PACKAGE to
                "110,0 124,0 124,30 186,30 186,40 183,45 125,45 124,65 167,65 169,67 165,99 158,118 149,133 177,144 221,151 220,173 218,179 210,188 193,189 178,185 154,173 131,157 112,172 94,181 62,189 44,189 28,185 15,177 5,165 0,150 2,131 11,116 29,104 50,100 67,101 98,109 116,118 120,117 126,101 129,81 49,81 47,79 51,65 92,65 92,45 30,44 31,34 34,30 92,30 94,7 101,2 110,0" +
                    "|103,141 100,137 79,127 62,122 43,121 23,128 15,138 14,149 17,156 24,163 37,168 52,169 64,167 81,160 94,151 103,141",
            // 中国电信（天翼标志）：从 base.apk 144px 应用图标（R43.png）上半部的蓝色天翼标志描摹。
            // 取法：蓝墨 alpha 由红通道对白底反解（基准蓝 #2081FF），并按蓝色主色与 y<102 剔除白底、
            // 底部促销条和左下角彩色纸屑；沿 0.5 等值线做 marching squares 取单条闭合外轮廓，
            // RDP(0.4px) 抽稀成 79 点，源像素 / 6 换算到 24 网格（bbox 4.73..19.08 × 2.28..16.22，宽高比 1.03）。
            // 标志本体是单个连通部件、没有闭合孔洞：左弧与中柱、中柱与右下钩之间的白色缺口都朝外敞开，
            // 属于外轮廓的深凹口，描摹时保留，否则左弧与右下钩失去分界。
            // EVEN_ODD、单环、透明底、随 tint 上色。
            NotificationIconPackages.CHINA_TELECOM_PACKAGE to
                "4.73,7.5 4.78,7 4.98,6.5 5.28,6 6.07,5.17 7.5,4.12 8.83,3.45 9.33,3.31 9.44,3.83 8.33,4.43 " +
                    "7.67,4.92 7.11,5.5 6.8,6.17 6.94,6.83 7.33,7.22 8.17,7.56 8.84,7.67 8.99,7.5 9.47,5.33 9.95,4.17 " +
                    "10.83,2.98 11.33,2.62 11.83,2.44 12.5,2.48 13.33,2.94 14.06,3.83 14.32,4.5 13.83,4.62 13.5,4.43 13.17,4.39 " +
                    "12.66,4.67 12.32,5.17 11.94,6.17 11.73,7.33 11.83,7.45 13.33,7.06 14.5,6.55 15.62,5.83 16.4,5 16.59,4.5 " +
                    "16.55,4 16,3.41 15.09,3 14.95,2.5 15,2.28 16.33,2.45 17.83,2.98 18.54,3.5 19.05,4.33 19.08,5.17 " +
                    "18.87,5.83 18.17,6.82 17.17,7.71 15.83,8.53 14.67,9.06 11.59,10 11.94,12.5 12.44,13.67 12.83,13.95 13.17,13.92 " +
                    "13.56,13.5 13.9,12.67 14.18,11.33 15.17,11.01 15.23,11.17 14.7,13.5 14.07,14.83 13.17,15.87 12.33,16.22 11.83,16.22 " +
                    "11.05,15.83 10.5,15.29 9.97,14.5 9.27,12.67 8.91,10.17 6.67,9.7 5.67,9.2 5,8.5 4.77,8",
            // FinShell 钱包：按白底参考图（圆角外框 + 钱包主体 + 上方卡片线条 + 右侧搭扣 / 卡槽）
            // 描摹为 7 条闭合环（外轮廓与内部镂空），EVEN_ODD 填充，透明底、单色可 tint。
            NotificationIconPackages.FINSHELL_WALLET_PACKAGE to
                "6.38,4.78 17.63,4.78 18.47,5.16 18.94,5.63 19.41,6.75 19.41,17.25 19.03,18.28 18.47,18.84 17.72,19.22 6.28,19.22 5.53,18.84 5.06,18.38 4.69,17.63 4.69,6.47 5.16,5.53 5.72,5.06|6.94,4.97 6.09,5.16 5.63,5.44 5.16,6.00 4.88,6.84 4.88,17.16 5.25,18.19 5.72,18.66 6.66,19.03 17.25,19.03 18.28,18.66 18.84,18.09 19.13,17.34 19.13,6.66 18.75,5.81 18.28,5.34 17.16,4.97|16.13,6.19 16.41,6.19 16.69,6.47 17.25,8.81 17.72,8.91 18.00,9.28 18.00,11.81 18.28,11.91 18.28,13.97 18.00,14.16 18.00,16.59 17.81,16.97 17.53,17.16 6.19,17.06 6.00,16.78 6.09,8.63|15.94,6.66 7.22,8.72 7.03,8.91 9.38,8.72 15.66,7.13 16.03,7.22 16.41,8.81 16.78,8.91 16.88,8.72 16.69,8.44 16.31,6.66|14.81,7.69 10.41,8.72 10.22,8.91 16.13,8.81 15.94,8.25 15.38,8.16 15.09,7.69|6.56,9.19 6.38,9.28 6.47,9.56 17.53,9.47 17.44,9.19|13.69,11.91 12.75,12.19 12.38,12.66 12.38,13.50 12.75,13.88 13.22,14.06 17.91,14.06 17.91,13.78 13.88,13.78 13.59,13.69 13.22,13.22 13.22,12.75 13.59,12.28 17.91,12.28 17.91,11.91",
            // 拼多多：按包名固定字形，不随应用更新或图标变化。
            // 来源：ColorOS 对拼多多 8.36.0 渲染的单色 UX 图标
            // （/data/oplus/uxicons/com.xunmeng.pinduoduo/monochrome.png，240px）中「拼多多」四字标志的
            // alpha 掩码，0.5 等值线 marching squares → RDP(1.4px) 抽稀 → 源像素 / 10 换算到 24 网格
            // （bbox 5.93..17.96 × 6.65..17.18，宽高比 1.14）；37 段轮廓、EVEN_ODD 挖空，其中 4 段只有 2 个点，
            // 解析时不足 3 个点的环被丢弃，实际绘制 33 环；与源掩码 IoU ≈ 0.88。只保留品牌字样主体，不含促销横幅与底板；透明底、随 tint 上色。
            NotificationIconPackages.PINDUODUO_PACKAGE to
                "5.99,8.5 8.7,6.65 8.72,10.5|8.94,6.7 11.77,8.6 9,10.55|12.08,8.6 14.97,6.7 " +
                    "14.9,10.54|15.15,6.7 17.91,8.6 15.2,10.55|15.67,7.7 16.07,7.9|15.53,8.6 15.81,8.1 " +
                    "16.45,7.8 16.22,8 16.74,8.6 16.5,9.11 15.8,9.14|7.23,9 7.53,7.9 8,7.84 8.31,9.1 " +
                    "7.6,9.23|9.24,8.1 9.7,7.88 10.6,8.04 10.44,9.1 9.5,9.15|13.57,8.2 13.7,7.83 " +
                    "14.4,7.83 14.53,8.2 14,8.83|5.93,9 8.64,10.8 6,12.75|15.25,10.8 17.9,8.85 " +
                    "17.96,12.7|13.85,9.1 14.27,9.1|10.57,11 10.94,10.8 10.6,10.1 11.1,9.47 11.7,10.16 " +
                    "11.93,10.1 11.8,9.44 12.3,9.65 12.3,10.15 12.9,9.43 13.25,9.8 12.9,10.1 13.3,10.14 " +
                    "13.41,10.4 13.05,10.9 13.53,11.3 13.1,11.43 12.8,12.27 12.53,11.4 12.3,11.36 " +
                    "12.06,12.1 11.8,12.28 12.25,11.5 11.4,11.15 11.1,12.28 10.7,12 10.97,11.8 " +
                    "10.93,11.4 10.7,11.41|6.33,10.9 6.7,10.28 7.09,10.3 6.75,10.2 7.1,10.15 7.51,10.6 " +
                    "7.57,11.2 6.5,11.34|16.13,10.8 17,10.17 17.4,10.66 17.79,10.6 17.7,11.1 17.4,10.94 " +
                    "17,11.44|11.32,10.8 11.5,10.36 11.87,10.9 11.6,11.02|12.27,10.9 12.33,10.6 " +
                    "12.6,10.54 12.63,10.9|5.95,13 8.7,11.08 8.7,14.93|8.94,11.2 9,11.07 11.64,13 " +
                    "9,14.96|12.25,13 14.9,11.05 14.97,14.9|15.15,11.2 15.2,11.05 17.93,13 " +
                    "15.2,14.97|16.05,12.2 16.1,12.42|16.45,12.3 16.5,12.17|13.8,12.4 13.9,12.24 " +
                    "14.31,12.4|7.12,13.4 7.76,13.1 8.2,12.35 8.4,12.42 8.3,13.55 8.2,12.9 " +
                    "7.8,13.54|9.24,12.7 9.7,12.36 10.6,12.55 10.65,13.4 9.3,13.49|13.6,13 13.7,12.7 " +
                    "14.1,12.53 14.5,13 14,13.43|15.55,12.6 16.6,12.53 16.96,13.2 16.6,13.63 " +
                    "15.6,13.61|9.58,13 9.9,12.65 10.27,13 9.9,13.35|9.72,13 10,12.78 10.14,13.1 " +
                    "9.9,13.23|16.68,13 16.85,13 16.8,13.19|9.06,15.2 11.8,13.26 11.8,17.18|12.04,13.4 " +
                    "12.1,13.25 14.82,15.2 12.1,17.17|13.81,13.6 14.29,13.6 14.2,13.74|10.14,15 " +
                    "10.9,14.38 11.45,14.7 11.64,15.1 11,15.12 10.94,15.8 10.7,15.92 10.46,15.6 " +
                    "10.75,15.7 10.8,15.16|12.57,14.7 13,14.36 13.43,14.7|12.53,15 13.4,14.86 13.44,15.7 " +
                    "12.6,15.75 ",
            // 闲鱼：只描摹单色通知图标下半部分的鱼形（吉祥物本体），上方的「闲鱼」两个字不列入。
            // 源图里字（y 66..112）与鱼（y 104..239）是两个互不连通的墨迹块（y=102..103 是整条空行），
            // 按连通块只取鱼，字与鱼不会相连。
            // 来源：/data/oplus/uxicons/com.taobao.idlefish/monochrome.png（240×240 调色板 PNG）。
            // 鱼身是 40% 灰（alpha 102），背鳍 / 尾巴 / 眼球是纯黑（alpha 255）；alpha/102 归一化后
            // 取 0.5 等值线（marching squares）→ RDP(0.9 px) 抽稀 → 缩放到 24 网格
            // （bbox 1.50..22.50 × 1.80..22.20，宽高比 1.03，比横排两字的 1.98 更接近方形）。
            // 3 条闭合环、95 点，EVEN_ODD 挖空：两个眼睛是通到背景的开口，两颗眼球单独成环，
            // 背鳍的尖角缝和尾巴的缝隙靠奇偶规则留白，不会被填死。
            // 源图里吉祥物被图标底边裁切（鱼身一直画到 y=239），字形下沿因此是一条直线，属于原图形态。
            // 透明底、随 tint 上色。
            NotificationIconPackages.IDLEFISH_PACKAGE to
                    "3.08,22.15 17.06,22.20 17.21,22.15 17.23,22.12 17.51,20.88 19.11,20.77 19.31,19.53 21.87,19.49 " +
                    "22.17,19.32 22.50,14.91 22.08,14.15 21.07,13.85 21.48,12.20 20.89,11.45 21.33,10.25 20.97,9.72 " +
                    "20.32,9.34 20.84,8.44 20.83,7.84 20.52,7.50 19.35,7.09 19.79,5.89 19.16,5.27 18.09,5.13 18.17,4.23 " +
                    "17.81,3.71 16.91,3.42 15.86,3.62 15.79,3.48 15.75,3.33 15.73,3.18 15.86,3.11 17.51,3.10 18.41,2.74 " +
                    "18.64,2.43 18.41,1.91 16.31,2.20 13.90,1.80 13,1.91 12.05,2.43 12.10,2.94 12.62,3.18 11.80,3.97 " +
                    "8.34,4.82 6.88,5.74 8.19,5.66 8.92,5.89 9.69,6.57 9.99,7.34 11.20,6.59 12.25,6.37 13.30,6.43 14.43,7.09 " +
                    "15.16,8.59 15.01,10.09 14.44,11.15 13.15,12.10 12.25,12.40 11.04,12.40 9.93,11.90 9.09,10.75 7.89,11.50 " +
                    "6.99,11.66 6.23,11.50 5.03,10.76 4.43,9.33 3.98,9.96 3.38,9.46 2.78,9.28 2.17,9.46 1.66,9.94 1.50,10.55 " +
                    "1.85,11.30 3.30,12.80 3.30,20.77|7.59,10.69 8.10,10.55 8.40,9.94 8.56,8.89 8.19,8.40 7.74,8.40 " +
                    "7.25,9.04 7.07,10.25|10.67,10.70 10.89,11.04 12.55,11.77 12.87,11.60 12.92,11.45 12.92,11.30 " +
                    "12.17,10.70 13,10.29 13.21,9.94 13,9.61 12.55,9.60 11.04,10.20  ",
            // Nano：logo 里的粗体「R」，中间的斜切口原样保留。
            // 来源：Nano 应用 logo（/data/local/tmp/ln.png，1254×1254，紫渐层底 + 近白 R）。
            // 提取：软阈值判「近白」，即 green 通道亮度 × exp(-|(r-g)-0.22(b-g)|/8)。logo 的白偏蓝
            // （r-g 只有 b-g 的 0.22 倍），背景里偏粉的亮旋涡色相偏离这条白线，被这一项压掉；
            // 取 R 所在的连通块 → r=11 开运算去掉图标外发光与背景亮带被误判出的细边；R 的下半截半透明
            // （背景亮旋涡透出，白度降到 0.30..0.50），在左柱范围内（x 303..530）用 0.30 的低阈值补回
            // → 填掉半透明区的针孔 → 0.5 等值线 marching squares → RDP(1.2px) 抽稀 → 居中缩放到 24 网格
            // （bbox 1.79..22.21 × 1.00..23.00，20.42 × 22.00 格，宽高比 0.928，最长边 22 格；
            // 与源掩码 IoU ≈ 0.99）。
            // 1 条闭合环、109 点。R 的「孔」（上半圈内部的叶形区域）不是独立闭环：logo 的斜切口从左上
            // 切穿左柱、通到该叶形区域，因此它属于外轮廓上的深凹口，依靠轮廓本身留白，
            // EVEN_ODD 没有第二个环可挖。斜切口两端的尖角原样保留，补成完整字母会失去标志的识别特征。
            // 透明底、随 tint 上色。
            NotificationIconPackages.NANO_PACKAGE to
                "22.16,22.88 21.98,22.94 15.32,22.94 15.08,22.87 14.83,22.66 14.65,22.15 13.28,17.28 13.26,16.62 " +
                    "12.90,16.59 12.48,16.19 11.82,15.86 10.95,15.62 10.09,15.56 8.71,15.59 8.41,15.65 8.34,15.72 8.37,22.48 " +
                    "8.21,22.84 7.93,22.97 5.33,23.00 2.25,22.97 2.08,22.90 1.94,22.78 1.85,22.57 1.85,19.85 1.79,19.61 " +
                    "1.85,18.20 1.85,12.37 1.91,11.83 2.10,11.18 2.28,10.79 2.90,9.95 3.48,9.50 4.02,9.23 4.50,9.07 " +
                    "5.06,8.98 7.55,8.98 7.80,9.11 7.80,9.74 7.12,10.76 7.13,11.03 9.52,10.92 9.64,10.86 10.33,9.92 " +
                    "12.15,9.85 13.58,9.61 14.42,9.36 15.11,9.09 15.89,8.64 16.45,8.17 16.71,7.80 16.67,7.53 16.22,7.05 " +
                    "15.56,6.57 15.02,6.30 14.06,5.97 13.05,5.75 11.67,5.63 10.36,5.62 9.61,4.65 7.64,4.50 7.16,4.51 " +
                    "7.15,4.75 7.85,5.83 7.86,6.48 7.67,6.58 4.77,6.62 4.20,6.52 3.60,6.31 3.05,6.01 2.54,5.56 2.16,4.99 " +
                    "1.89,4.30 1.86,3.23 2.13,2.54 2.51,2.00 2.97,1.60 3.63,1.25 4.71,1.00 15.20,1.00 16.57,1.21 17.65,1.58 " +
                    "18.91,2.26 19.79,3.02 20.34,3.66 20.71,4.21 21.12,5.05 21.30,5.56 21.55,6.81 21.55,7.95 21.43,8.64 " +
                    "21.18,9.44 20.83,10.22 20.49,10.77 20.00,11.39 19.38,11.97 18.76,12.44 17.86,12.92 17.55,12.94 " +
                    "17.52,13.18 17.56,13.25 18.52,13.74 19.07,14.17 19.77,14.93 20.32,15.84 20.71,16.92 22.14,21.94 " +
                    "22.21,22.24 22.18,22.87 ",
            // 高德地图：描摹自应用图标（APK 内 v3_icon.png，192px）中的纸飞机，不含底板。
            // 蓝色主体（蓝色通道明显高于绿色通道）的外轮廓为凹六边形：机尖 (164,24)、左翼尖 (20,100)、
            // 左翼后角 (62,127)、尾鳍尖 (73,160)、尾鳍右角 (84,142)、机身下尖 (134,168)；
            // 深蓝折缝（#0050F0）为自机尖向下展宽的楔形，左缘斜率约 -1.03 px/行、右缘约 -0.79 px/行，
            // 下端接尾鳍。按包围盒 144.8×144 px 换算到 24 网格（bbox 1.00..23.00 × 1.08..22.95，宽高比 1.01）。
            // 单色字形将折缝绘制为透明缝隙：左片为左翼与尾鳍（6 点），右片为机身（3 点），共 2 环、9 点。
            // 缝隙沿折缝中线自机尖向下展宽（中段约 1 格宽），止于尾鳍右角，是夹在两片之间的闭合镂空，
            // 由 EVEN_ODD 规则镂空；描摹字形不参与填孔（填孔仅对 QQ 生效），亮色与暗色页面均保留该缝隙。
            // 缝隙宽度未沿用原图折缝的完整宽度，避免左翼过窄导致小尺寸下细节模糊。
            // 透明背景，随 tint 上色。
            NotificationIconPackages.AMAP_PACKAGE to
                "23,1.08 8.98,16.8 10.8,19.08 9.05,21.74 7.46,16.8 1,12.7" +
                    "|23,1.08 18.4,22.95 9.69,17.71"
        )

    /**
     * CC 加速器标记的两条轮廓：「左 C + 飘带」与「右 C + 尾巴」，坐标已换算到 24 网格。
     *
     * 来源为 mipmap-xxhdpi/ic_launcher.png（144px）的青色标记：1px 闭运算接上飘带渐变处的细缝 →
     * Moore 轮廓跟踪 → RDP 抽稀 → 三点平滑三轮 → 按弧长重采样，再整体除以 6 换算到 24 网格。
     * 重新描摹时用描摹脚本的输出覆盖本表，构造 Path 的代码不变。
     */
    val CC_CONTOURS: Array<FloatArray> =
        arrayOf(
            floatArrayOf(
                15.50f, 3.92f, 16.10f, 4.03f, 16.12f, 4.42f, 15.65f, 4.82f, 15.13f, 5.16f, 14.60f, 5.48f,
                14.05f, 5.77f, 13.50f, 6.05f, 12.93f, 6.30f, 12.35f, 6.53f, 11.76f, 6.71f, 11.16f, 6.83f,
                10.54f, 6.90f, 9.92f, 6.95f, 9.30f, 6.99f, 8.68f, 7.04f, 8.07f, 7.11f, 7.45f, 7.20f,
                6.85f, 7.34f, 6.28f, 7.58f, 5.77f, 7.93f, 5.35f, 8.39f, 5.02f, 8.91f, 4.82f, 9.49f,
                4.75f, 10.11f, 4.80f, 10.72f, 4.98f, 11.32f, 5.29f, 11.85f, 5.69f, 12.32f, 6.15f, 12.74f,
                6.66f, 13.09f, 7.23f, 13.34f, 7.84f, 13.43f, 8.46f, 13.37f, 9.07f, 13.28f, 9.69f, 13.29f,
                10.27f, 13.49f, 10.75f, 13.88f, 11.09f, 14.40f, 10.99f, 14.99f, 10.56f, 15.42f, 10.02f, 15.74f,
                9.44f, 15.94f, 8.83f, 16.05f, 8.21f, 16.09f, 7.59f, 16.09f, 6.97f, 16.02f, 6.37f, 15.88f,
                5.80f, 15.64f, 5.25f, 15.35f, 4.73f, 15.01f, 4.24f, 14.63f, 3.78f, 14.22f, 3.34f, 13.79f,
                2.93f, 13.32f, 2.57f, 12.81f, 2.27f, 12.27f, 2.06f, 11.69f, 1.95f, 11.08f, 1.91f, 10.46f,
                1.93f, 9.84f, 2.01f, 9.23f, 2.19f, 8.63f, 2.43f, 8.07f, 2.74f, 7.53f, 3.09f, 7.02f,
                3.49f, 6.54f, 3.92f, 6.09f, 4.37f, 5.67f, 4.86f, 5.29f, 5.38f, 4.95f, 5.94f, 4.68f,
                6.53f, 4.51f, 7.15f, 4.43f, 7.76f, 4.40f, 8.38f, 4.41f, 9.00f, 4.45f, 9.62f, 4.52f,
                10.23f, 4.62f, 10.85f, 4.70f, 11.46f, 4.75f, 12.08f, 4.74f, 12.70f, 4.65f, 12.91f, 4.24f,
                12.94f, 3.76f, 13.53f, 3.59f, 14.15f, 3.49f, 14.76f, 3.41f, 15.38f, 3.34f,
            ),
            floatArrayOf(
                16.12f, 7.79f, 16.63f, 8.12f, 16.86f, 8.68f, 16.58f, 9.21f, 16.03f, 9.49f, 15.43f, 9.61f,
                14.83f, 9.78f, 14.34f, 10.15f, 13.94f, 10.62f, 13.67f, 11.18f, 13.57f, 11.79f, 13.62f, 12.41f,
                13.85f, 12.98f, 14.27f, 13.43f, 14.81f, 13.74f, 15.40f, 13.92f, 16.02f, 13.96f, 16.63f, 13.88f,
                17.22f, 13.68f, 17.75f, 13.37f, 18.21f, 12.95f, 18.65f, 12.52f, 19.14f, 12.13f, 19.66f, 11.81f,
                20.23f, 11.55f, 20.82f, 11.37f, 21.44f, 11.31f, 21.66f, 11.70f, 21.24f, 12.16f, 20.80f, 12.60f,
                20.37f, 13.05f, 19.98f, 13.53f, 19.62f, 14.04f, 19.27f, 14.54f, 18.84f, 15.00f, 18.37f, 15.39f,
                17.84f, 15.72f, 17.27f, 15.95f, 16.65f, 16.03f, 16.04f, 16.00f, 15.42f, 15.91f, 14.82f, 15.75f,
                14.24f, 15.53f, 13.69f, 15.26f, 13.17f, 14.93f, 12.69f, 14.53f, 12.26f, 14.08f, 11.92f, 13.57f,
                11.69f, 12.99f, 11.59f, 12.38f, 11.57f, 11.76f, 11.63f, 11.14f, 11.77f, 10.54f, 12.02f, 9.97f,
                12.34f, 9.44f, 12.71f, 8.95f, 13.15f, 8.51f, 13.65f, 8.15f, 14.21f, 7.88f, 14.81f, 7.71f,
                15.42f, 7.66f,
            ),
        )

    /**
     * 淘宝「淘」字的四条轮廓，坐标已换算到 24 网格。
     *
     * 来源是原图标 144px 的白色字形与左上黄点。字形细节多，24px 下会模糊，但与原图标同形；
     * 数据由 tmpp 下的描摹脚本生成，重新描摹时覆盖本表。
     */
    val TAOBAO_CONTOURS: Array<FloatArray> =
        arrayOf(
            floatArrayOf(
                9.50f, 4.93f, 10.05f, 5.00f, 10.59f, 5.11f, 10.92f, 5.46f, 10.77f, 5.98f, 11.20f, 6.23f,
                11.74f, 6.15f, 12.26f, 5.99f, 12.80f, 5.86f, 13.33f, 5.74f, 13.87f, 5.63f, 14.42f, 5.60f,
                14.97f, 5.57f, 15.52f, 5.59f, 16.07f, 5.63f, 16.61f, 5.70f, 17.16f, 5.78f, 17.69f, 5.91f,
                18.21f, 6.10f, 18.70f, 6.34f, 19.17f, 6.62f, 19.60f, 6.97f, 19.95f, 7.39f, 20.23f, 7.86f,
                20.47f, 8.36f, 20.66f, 8.87f, 20.80f, 9.41f, 20.92f, 9.94f, 20.99f, 10.49f, 21.02f, 11.04f,
                21.03f, 11.59f, 21.04f, 12.13f, 21.03f, 12.68f, 21.02f, 13.23f, 20.99f, 13.78f, 20.93f, 14.33f,
                20.86f, 14.88f, 20.76f, 15.42f, 20.63f, 15.95f, 20.46f, 16.47f, 20.24f, 16.98f, 19.97f, 17.46f,
                19.65f, 17.90f, 19.26f, 18.28f, 18.77f, 18.54f, 18.26f, 18.74f, 17.73f, 18.89f, 17.19f, 18.99f,
                16.65f, 19.03f, 16.10f, 19.02f, 15.55f, 18.98f, 15.00f, 18.91f, 14.47f, 18.78f, 14.13f, 18.40f,
                14.46f, 17.99f, 15.00f, 17.94f, 15.55f, 17.95f, 16.10f, 17.94f, 16.62f, 17.80f, 17.13f, 17.58f,
                17.57f, 17.26f, 17.88f, 16.81f, 18.10f, 16.30f, 18.26f, 15.78f, 18.41f, 15.25f, 18.55f, 14.72f,
                18.64f, 14.17f, 18.70f, 13.63f, 18.73f, 13.08f, 18.76f, 12.53f, 18.76f, 11.98f, 18.75f, 11.43f,
                18.72f, 10.88f, 18.68f, 10.33f, 18.61f, 9.79f, 18.51f, 9.25f, 18.31f, 8.73f, 17.99f, 8.29f,
                17.61f, 7.90f, 17.18f, 7.56f, 16.68f, 7.33f, 16.13f, 7.25f, 15.59f, 7.22f, 15.04f, 7.19f,
                14.49f, 7.19f, 13.94f, 7.19f, 13.39f, 7.22f, 12.84f, 7.26f, 12.30f, 7.36f, 11.76f, 7.49f,
                11.23f, 7.61f, 10.69f, 7.74f, 10.18f, 7.94f, 9.71f, 8.22f, 9.22f, 8.48f, 8.72f, 8.71f,
                8.24f, 8.98f, 7.75f, 9.21f, 7.32f, 8.99f, 7.31f, 8.45f, 7.53f, 7.95f, 7.81f, 7.48f,
                8.03f, 6.98f, 8.24f, 6.47f, 8.42f, 5.95f, 8.59f, 5.42f, 8.88f, 4.98f,
            ),
            floatArrayOf(
                5.61f, 5.64f, 6.08f, 5.92f, 6.41f, 6.36f, 6.53f, 6.89f, 6.46f, 7.43f, 6.19f, 7.90f,
                5.76f, 8.24f, 5.24f, 8.35f, 4.70f, 8.26f, 4.22f, 8.00f, 3.89f, 7.57f, 3.74f, 7.05f,
                3.83f, 6.51f, 4.09f, 6.03f, 4.53f, 5.71f, 5.06f, 5.55f,
            ),
            floatArrayOf(
                10.91f, 8.45f, 11.42f, 8.63f, 11.74f, 9.06f, 12.26f, 9.20f, 12.81f, 9.23f, 13.36f, 9.22f,
                13.91f, 9.21f, 14.46f, 9.19f, 15.01f, 9.18f, 15.56f, 9.16f, 16.10f, 9.16f, 16.65f, 9.17f,
                17.13f, 9.35f, 16.99f, 9.86f, 16.55f, 10.17f, 16.01f, 10.29f, 15.47f, 10.34f, 14.93f, 10.43f,
                14.54f, 10.76f, 14.67f, 11.25f, 15.13f, 11.52f, 15.66f, 11.66f, 16.20f, 11.73f, 16.75f, 11.77f,
                17.29f, 11.86f, 17.61f, 12.20f, 17.23f, 12.59f, 16.73f, 12.80f, 16.22f, 13.00f, 15.72f, 13.23f,
                15.28f, 13.56f, 14.92f, 13.96f, 14.68f, 14.44f, 14.91f, 14.85f, 15.44f, 14.80f, 15.94f, 14.57f,
                16.41f, 14.29f, 16.90f, 14.27f, 17.10f, 14.78f, 17.15f, 15.32f, 17.13f, 15.87f, 16.95f, 16.38f,
                16.47f, 16.62f, 15.99f, 16.45f, 15.79f, 15.96f, 15.29f, 16.04f, 14.79f, 16.28f, 14.28f, 16.49f,
                13.77f, 16.70f, 13.26f, 16.90f, 12.74f, 17.07f, 12.21f, 17.21f, 11.67f, 17.29f, 11.12f, 17.33f,
                10.57f, 17.33f, 10.02f, 17.30f, 9.48f, 17.19f, 8.98f, 16.98f, 8.59f, 16.59f, 8.45f, 16.07f,
                8.41f, 15.52f, 8.42f, 14.97f, 8.51f, 14.43f, 8.87f, 14.10f, 9.42f, 14.13f, 9.96f, 14.24f,
                10.31f, 14.61f, 10.47f, 15.14f, 10.80f, 15.56f, 11.30f, 15.58f, 11.56f, 15.14f, 11.61f, 14.61f,
                11.52f, 14.07f, 11.22f, 13.62f, 10.83f, 13.25f, 10.32f, 13.06f, 9.79f, 12.89f, 9.27f, 12.71f,
                8.83f, 12.40f, 9.05f, 12.01f, 9.57f, 11.84f, 10.09f, 11.66f, 10.59f, 11.42f, 10.91f, 11.01f,
                10.58f, 10.66f, 10.03f, 10.63f, 9.51f, 10.79f, 8.97f, 10.84f, 8.76f, 10.42f, 8.96f, 9.91f,
                9.28f, 9.46f, 9.62f, 9.03f, 9.99f, 8.62f,
            ),
            floatArrayOf(
                5.21f, 10.01f, 5.70f, 10.27f, 6.16f, 10.58f, 6.58f, 10.92f, 6.96f, 11.32f, 7.26f, 11.78f,
                7.37f, 12.32f, 7.32f, 12.86f, 7.22f, 13.40f, 7.06f, 13.93f, 6.85f, 14.44f, 6.66f, 14.95f,
                6.47f, 15.47f, 6.27f, 15.98f, 6.07f, 16.49f, 5.85f, 17.00f, 5.62f, 17.50f, 5.39f, 18.00f,
                5.05f, 18.42f, 4.51f, 18.47f, 4.00f, 18.27f, 3.52f, 18.01f, 3.07f, 17.70f, 2.93f, 17.22f,
                3.24f, 16.77f, 3.62f, 16.37f, 3.94f, 15.92f, 4.29f, 15.49f, 4.62f, 15.06f, 4.95f, 14.62f,
                5.28f, 14.18f, 5.60f, 13.73f, 5.86f, 13.25f, 6.00f, 12.72f, 5.80f, 12.22f, 5.40f, 11.86f,
                4.92f, 11.59f, 4.43f, 11.34f, 3.96f, 11.07f, 3.83f, 10.58f, 4.11f, 10.11f, 4.55f, 9.84f,
            ),
        )
}

/** 按包名登记的手绘字形种类；每种在 hook/NotificationIconOverrideGlyphPaths 里有一个对应的 Path 构造函数。 */
internal enum class NotificationIconOverrideGlyph {
    CHAT,
    PHONE,
    ONEPLUS_COMMUNITY,
    CC,
    SOFTWARE_UPDATE,
    APP_STORE,
    CLOCK,
    GALLERY,
    TAOBAO,
    BAIDU_NETDISK,
    WEATHER,
    SECURITY_PERMISSION,
}

/** 一条通知选中的字形来源；[NotificationIconOverrideSelection.None] 表示没有命中，由自动链路取图。 */
internal sealed class NotificationIconOverrideSelection {
    /** 手绘字形。 */
    data class HandDrawn(val glyph: NotificationIconOverrideGlyph) : NotificationIconOverrideSelection()

    /** 描摹字形的轮廓数据串，格式见 [NotificationIconOverrideGlyphData.TRACED_GLYPHS]。 */
    data class Traced(val data: String) : NotificationIconOverrideSelection()

    /** 没有命中任何字形表。 */
    object None : NotificationIconOverrideSelection()
}

/**
 * 通知图标按包名替换字形的选择规则：只做字符串与集合判断，不构造绘制对象。
 *
 * 候选顺序：未接来电（按通知元数据）→ 手绘登记表（按包名）→ 描摹数据表（按包名）→
 * 软件更新（按包名与通知元数据）。前一项命中即返回，不再看后一项。
 */
internal object NotificationIconOverrideRules {
    private val SMS_PACKAGES: Set<String> = NotificationIconPackages.SMS_PACKAGES

    /** 一加社区：旧版本包名为 com.oneplus.community，一并覆盖。 */
    private val ONEPLUS_COMMUNITY_PACKAGES: Set<String> =
        NotificationIconPackages.ONEPLUS_COMMUNITY_PACKAGES

    /** CC 加速器。 */
    private val CC_PACKAGES: Set<String> = setOf(NotificationIconPackages.CC_SPEED_PACKAGE)

    /**
     * 应用商店：ColorOS 是 com.heytap.market（可可商店），老 OPPO 机型是 com.oppo.market。
     *
     * 原图标是渐变底上的购物袋，抠图后只剩一圈碎边，认不出是商店。
     */
    private val APP_STORE_PACKAGES: Set<String> = NotificationIconPackages.APP_STORE_PACKAGES

    /**
     * 时钟：ColorOS 是 com.coloros.alarmclock（Clock.apk），AOSP / 一加各留一个包名。
     *
     * 原图标是白底表盘 + 60 个刻钟 + 12/3/6/9 数字 + 蓝针；单色下只保留表圈、刻钟和指针。
     */
    private val CLOCK_PACKAGES: Set<String> = NotificationIconPackages.CLOCK_PACKAGES

    /** 天气：原图标是蓝底 + 云 + 后面的太阳。 */
    private val WEATHER_PACKAGES: Set<String> = NotificationIconPackages.WEATHER_PACKAGES

    /**
     * 安全隐私（权限管理）：原图标是蓝底 + 细线白盾牌 + 钥匙孔。
     * 自动抠图只剩 1px 细线，状态栏尺寸下几乎看不见，因此按原图标加粗重画。
     */
    private val SECURITY_PERMISSION_PACKAGES: Set<String> =
        NotificationIconPackages.SECURITY_PERMISSION_PACKAGES

    /** 相册：系统通知的图标经状态栏包装后提取失败，直接画相册相框 + 山 + 太阳。 */
    private val GALLERY_PACKAGES: Set<String> = setOf(NotificationIconPackages.GALLERY_PACKAGE)

    /** 淘宝：原图标是橙底白「淘」+ 左上黄点，通知里解析不出来，直接描字形。 */
    private val TAOBAO_PACKAGES: Set<String> = setOf(NotificationIconPackages.TAOBAO_PACKAGE)

    private val BAIDU_NETDISK_PACKAGES: Set<String> =
        setOf(NotificationIconPackages.BAIDU_NETDISK_PACKAGE)

    /**
     * 软件更新 / 系统升级：不同机型包名不同，三个均覆盖。
     * channel / tag 中带 OTA 关键词的通知另由 [isSoftwareUpdate] 识别。
     */
    private val SOFTWARE_UPDATE_PACKAGES: Set<String> =
        NotificationIconPackages.SOFTWARE_UPDATE_PACKAGES

    /**
     * 手绘字形的包名登记表：包名集合 → 字形种类，先登记的先匹配。
     *
     * 只登记自动链路认不出来的应用，不以「手绘更好看」为由登记；自动链路的多层取图见
     * hook/NotificationIconMonoViewProcessor.onView。未接来电与软件更新按通知元数据识别，
     * 不在本表，分别由 [isMissedCall] 与 [isSoftwareUpdate] 判定。
     *
     * 登记原因（自动链路认不出来的表现）：
     * - 短信：ColorOS 给的图标是「绿底板 + 两个浅色气泡」，抠掉底板只剩前一个气泡，改画标准气泡；
     * - 一加社区：原生图标是「红底 + 白色数字 1」，抠图后只剩一个数字，认不出是哪个应用，
     *   改画 OnePlus 的「1+」标记；
     * - CC 加速器：通知图标就是桌面图标（深色底 + 青色 CC 旋涡 + 发光 +「永久免费」文字），
     *   区域生长会沿发光区域覆盖主图案，仅余文字碎片，改画「CC」两个环；
     * - 应用商店、时钟、相册、淘宝、天气、安全隐私：见各自包名集合的说明。
     */
    val HAND_DRAWN_GLYPHS: List<Pair<Set<String>, NotificationIconOverrideGlyph>> =
        listOf(
            SMS_PACKAGES to NotificationIconOverrideGlyph.CHAT,
            ONEPLUS_COMMUNITY_PACKAGES to NotificationIconOverrideGlyph.ONEPLUS_COMMUNITY,
            CC_PACKAGES to NotificationIconOverrideGlyph.CC,
            APP_STORE_PACKAGES to NotificationIconOverrideGlyph.APP_STORE,
            CLOCK_PACKAGES to NotificationIconOverrideGlyph.CLOCK,
            GALLERY_PACKAGES to NotificationIconOverrideGlyph.GALLERY,
            TAOBAO_PACKAGES to NotificationIconOverrideGlyph.TAOBAO,
            BAIDU_NETDISK_PACKAGES to NotificationIconOverrideGlyph.BAIDU_NETDISK,
            WEATHER_PACKAGES to NotificationIconOverrideGlyph.WEATHER,
            SECURITY_PERMISSION_PACKAGES to NotificationIconOverrideGlyph.SECURITY_PERMISSION,
        )

    /**
     * 按通知与包名选出一个字形来源。
     *
     * 未接来电、软件更新用通知元数据识别；调用方没有通知元数据时各参数传 null，
     * 此时只按 pkg 匹配包名表。
     *
     * @param pkg      通知所属应用包名
     * @param category 通知 category（未接来电 = missed_call）
     * @param tag      通知 tag（ColorOS 是 MissedCallNotifierImplExt）
     * @param channel  通知 channel id（ColorOS 是 contacts_missed_call_notification_channel_id）
     */
    fun select(
        pkg: String?,
        category: String?,
        tag: String?,
        channel: String?,
    ): NotificationIconOverrideSelection {
        if (isMissedCall(category, tag, channel)) {
            return NotificationIconOverrideSelection.HandDrawn(NotificationIconOverrideGlyph.PHONE)
        }
        if (pkg != null) {
            HAND_DRAWN_GLYPHS.firstOrNull { pkg in it.first }?.let {
                return NotificationIconOverrideSelection.HandDrawn(it.second)
            }
            NotificationIconOverrideGlyphData.TRACED_GLYPHS[pkg]?.let {
                return NotificationIconOverrideSelection.Traced(it)
            }
        }
        if (isSoftwareUpdate(pkg, category, tag, channel)) {
            return NotificationIconOverrideSelection.HandDrawn(NotificationIconOverrideGlyph.SOFTWARE_UPDATE)
        }
        return NotificationIconOverrideSelection.None
    }

    /**
     * 通知自带图标路径的未接来电 override：只按通知元数据识别，命中返回手绘听筒，否则返回 None。
     *
     * 系统包（例如 ColorOS 把未接来电挂在 com.android.contacts 名下）的单色来源是通知自带的
     * smallIcon，不经过按包名的应用图标链路；未接来电的 smallIcon 可能是彩色应用启动图标，
     * 提取链路处理不了，因此在这里按 category / tag / channel 统一换成手绘听筒。
     * 按包名登记的字形仍只走应用图标路径，这里不查包名表。
     */
    fun missedCallOverride(
        category: String?,
        tag: String?,
        channel: String?,
    ): NotificationIconOverrideSelection =
        if (isMissedCall(category, tag, channel)) {
            NotificationIconOverrideSelection.HandDrawn(NotificationIconOverrideGlyph.PHONE)
        } else {
            NotificationIconOverrideSelection.None
        }

    /** 该包名是否在描摹数据表里（这类字形用 EVEN_ODD 挖空）。 */
    fun isTracedGlyph(pkg: String?): Boolean =
        pkg != null && pkg in NotificationIconOverrideGlyphData.TRACED_GLYPHS

    /**
     * 该包名是否在按包名登记的手绘 / 描摹 / 软件更新字形表里。
     *
     * 只查字符串集合，也不看通知的 category / tag / channel。
     */
    fun hasPackageOverride(pkg: String?): Boolean =
        pkg != null &&
            (HAND_DRAWN_GLYPHS.any { pkg in it.first } ||
                pkg in NotificationIconOverrideGlyphData.TRACED_GLYPHS ||
                pkg in SOFTWARE_UPDATE_PACKAGES)

    /**
     * 未接来电识别：category 精确匹配 missed_call，或 tag / channel 含 missedcall / missed_call。
     *
     * ColorOS 的未接来电通知沿用联系人应用图标，需要靠这些字段换成听筒。
     */
    fun isMissedCall(category: String?, tag: String?, channel: String?): Boolean {
        if (category == "missed_call") return true
        val haystack =
            ((tag ?: "") + " " + (channel ?: "")).lowercase()
        return haystack.contains("missedcall") || haystack.contains("missed_call")
    }

    /**
     * 软件更新通知的识别：包名优先，其次看 channel / tag / category 里的关键词。
     *
     * 各机型 OTA 的包名与 channel 都不一样（ColorOS 是 com.oplus.ota，
     * 升级包又可能走 romupdate / cota），只按包名匹配会漏掉其余机型。
     */
    fun isSoftwareUpdate(
        pkg: String?,
        category: String?,
        tag: String?,
        channel: String?,
    ): Boolean {
        if (pkg != null && pkg in SOFTWARE_UPDATE_PACKAGES) return true
        val haystack = ((tag ?: "") + " " + (channel ?: "") + " " + (category ?: "")).lowercase()
        return haystack.contains("software_update") ||
            haystack.contains("softwareupdate") ||
            haystack.contains("ota_update") ||
            haystack.contains("rom_update")
    }
}

/**
 * 通知图标描摹数据串的解析：把轮廓数据串拆成环，每环是一串坐标点。
 *
 * 解析只依赖字符串，不构造 Path，JVM 单测可以直接验证登记的数据是否成环。
 */
internal object NotificationIconOverrideTracedData {
    /** 单个坐标点 `x,y`：整数或小数，允许负号。 */
    private val COORDINATE: Regex = Regex("-?\\d+(?:\\.\\d+)?,-?\\d+(?:\\.\\d+)?")

    /**
     * 把数据串解析成环；不足 3 个坐标点的环丢弃。
     *
     * 环的分隔既可能是 `|`（手写数据），也可能是 ` M`（描摹工具输出），统一按 `|` 归一，
     * 否则整串会被当成一个环解析。
     */
    fun loops(data: String): List<List<Pair<Float, Float>>> {
        val loops = ArrayList<List<Pair<Float, Float>>>()
        for (loop in data.replace(" M", "|M").split('|')) {
            // 两种数据格式都支持：'x,y x,y …'（手写）和 'M x,y L x,y … Z'（描摹工具输出）。
            val points =
                COORDINATE.findAll(loop)
                    .mapNotNull { match ->
                        val (xs, ys) = match.value.split(',')
                        val x = xs.toFloatOrNull() ?: return@mapNotNull null
                        val y = ys.toFloatOrNull() ?: return@mapNotNull null
                        x to y
                    }
                    .toList()
            if (points.size < 3) continue
            loops.add(points)
        }
        return loops
    }
}

/**
 * 按包名适配单色通知图标的包名总表（纯 JVM，单一来源）。
 *
 * - 手绘 / 系统更新 / 描摹字形的包名由 logic/NotificationIconOverrideRules（登记表）
 *   使用，字形数据本身仍维护在该对象的 GLYPHS / TRACED_GLYPHS 中；
 * - [HAND_DRAWN_PACKAGES] 供 [MonoIconLogic.HAND_DRAWN_PACKAGES] 与核对/单测使用；
 * - 新增按包名适配的应用时只改这一张表，并同步在 NotificationIconOverrideRules 的登记表与 NotificationIconOverrideGlyphData 的数据表中添加字形。
 */
internal object NotificationIconPackages {
    /** 短信。 */
    val SMS_PACKAGES: Set<String> =
        setOf(
            "com.android.mms",
            "com.android.messaging",
            "com.google.android.apps.messaging",
        )

    /** 一加社区（老版本包名为 com.oneplus.community，一并涵盖）。 */
    val ONEPLUS_COMMUNITY_PACKAGES: Set<String> =
        setOf(
            "com.oneplus.member",
            "com.oneplus.community",
        )

    /** CC 加速器。 */
    const val CC_SPEED_PACKAGE = "cn.ccspeed.hw"

    /** 应用商店：ColorOS（可可商店）与老 OPPO 机型。 */
    val APP_STORE_PACKAGES: Set<String> =
        setOf(
            "com.heytap.market",
            "com.oppo.market",
        )

    /** 时钟：ColorOS / OPLUS / AOSP / Google。 */
    val CLOCK_PACKAGES: Set<String> =
        setOf(
            "com.coloros.alarmclock",
            "com.oplus.alarmclock",
            "com.android.deskclock",
            "com.google.android.deskclock",
        )

    /** 安全隐私（权限管理）：ColorOS 17 为 com.oplus.securitypermission，老版本为 com.coloros.securitypermission。 */
    val SECURITY_PERMISSION_PACKAGES: Set<String> =
        setOf(
            "com.oplus.securitypermission",
            "com.coloros.securitypermission",
        )

    /** 相册（ColorOS 相册，回收站/删除提醒等系统通知）。 */
    const val GALLERY_PACKAGE = "com.coloros.gallery3d"

    /** 淘宝。 */
    const val TAOBAO_PACKAGE = "com.taobao.taobao"

    /** 百度网盘。 */
    const val BAIDU_NETDISK_PACKAGE = "com.baidu.netdisk"

    /** 天气。 */
    val WEATHER_PACKAGES: Set<String> =
        setOf(
            "com.coloros.weather2",
            "com.coloros.weather",
            "com.oplus.weather",
        )

    /** 软件更新 / 系统升级。 */
    val SOFTWARE_UPDATE_PACKAGES: Set<String> =
        setOf(
            "com.oplus.ota",
            "com.oplus.romupdate",
            "com.oplus.cota",
        )

    /** 描摹字形：京东 / 美团外卖 / 支付宝 / FinShell 钱包 / 中国电信 / 拼多多 / 闲鱼 / Nano / 高德地图。 */
    const val JD_PACKAGE = "com.jingdong.app.mall"
    const val MEITUAN_TAKEOUT_PACKAGE = "com.sankuai.meituan.takeoutnew"
    const val ALIPAY_PACKAGE = "com.eg.android.AlipayGphone"
    const val FINSHELL_WALLET_PACKAGE = "com.finshell.wallet"
    const val CHINA_TELECOM_PACKAGE = "com.ct.client"

    /**
     * 拼多多：按包名写死手绘/描摹字形。
     *
     * 无论拼多多如何更新、图标如何变化均固定使用该字形：新版本启动图、应用图标或
     * 通知内容图标变化时，单色通知图标始终渲染这张描摹好的「拼多多」字样，
     * 不会被应用图标更新或通知自带图标覆盖。
     */
    const val PINDUODUO_PACKAGE = "com.xunmeng.pinduoduo"

    /**
     * 闲鱼：用「闲鱼」两个中文字的字形当单色通知图标。
     *
     * 原图标是黄底 + 白色「闲鱼」字样 + 鱼头，抠图在状态栏尺寸下只剩碎块、认不出是哪个应用；
     * 直接把两个字描摹成 24 网格字形（见 NotificationIconOverrideGlyphData 的 TRACED_GLYPHS），
     * 与闲鱼怎么更新、通知自带的图标怎么变化无关，始终渲染这一张。
     */
    const val IDLEFISH_PACKAGE = "com.taobao.idlefish"

    /**
     * Nano：用 logo 里那个「R」当单色通知图标。
     *
     * 只取应用 logo 中的「R」：从 1254px 的应用 logo（紫渐层底 + 白色粗体 R）中把该字母
     * 整块描摹成 24 网格字形（见 NotificationIconOverrideGlyphData 的 TRACED_GLYPHS），
     * 中间的斜切口原样保留、不补成完整字母；与 Nano 自身更新及通知自带图标变化无关。
     */
    const val NANO_PACKAGE = "com.nanocloud"

    /**
     * 高德地图：使用应用图标中的纸飞机作为单色通知图标。
     *
     * 按包名固定为描摹好的纸飞机字形（见 NotificationIconOverrideGlyphData 的 TRACED_GLYPHS），
     * 不依赖应用更新或通知自带的小图标；实心绘制并跟随系统 tint 上色。
     */
    const val AMAP_PACKAGE = "com.autonavi.minimap"

    val TRACED_PACKAGES: Set<String> =
        setOf(
            JD_PACKAGE,
            MEITUAN_TAKEOUT_PACKAGE,
            ALIPAY_PACKAGE,
            FINSHELL_WALLET_PACKAGE,
            CHINA_TELECOM_PACKAGE,
            PINDUODUO_PACKAGE,
            IDLEFISH_PACKAGE,
            NANO_PACKAGE,
            AMAP_PACKAGE,
        )

    /** 所有登记了手绘 / 描摹 / 软件更新字形 override 的包名。 */
    val HAND_DRAWN_PACKAGES: Set<String> =
        buildSet {
            addAll(SMS_PACKAGES)
            addAll(ONEPLUS_COMMUNITY_PACKAGES)
            add(CC_SPEED_PACKAGE)
            addAll(APP_STORE_PACKAGES)
            addAll(CLOCK_PACKAGES)
            add(GALLERY_PACKAGE)
            add(TAOBAO_PACKAGE)
            add(BAIDU_NETDISK_PACKAGE)
            addAll(WEATHER_PACKAGES)
            addAll(SECURITY_PERMISSION_PACKAGES)
            addAll(SOFTWARE_UPDATE_PACKAGES)
            addAll(TRACED_PACKAGES)
        }
}

/**
 * 单色通知图标的作用域判定（纯 JVM，可在单测里直接覆盖）。
 *
 * 只允许主状态栏窗口（StatusBarWindowView）里、位于 notificationIcons /
 * notification_icon_area 子树内的通知小图标；通知中心 / 控制中心的
 * NotificationShade / NotificationPanel / NotificationShelfIconContainer /
 * QuickSettings 等一律排除，右侧系统图标也不在 notification_icon_area 子树里。
 *
 * 判据只依赖类名与资源 id 名，方便在单测里复现各种窗口/容器组合。
 */
internal object NotificationIconScope {
    /** 主状态栏通知图标容器：ColorOS 17 是 com.android.systemui.statusbar.phone.NotificationIconContainer。 */
    private const val MAIN_ICON_CONTAINER = "com.android.systemui.statusbar.phone.NotificationIconContainer"

    private val PANEL_MARKERS: List<String> =
        listOf(
            "NotificationShade",
            "NotificationPanel",
            "NotificationShelf",
            "ShelfIconContainer",
            "NotificationStack",
            "QuickSettings",
            "ControlCenter",
            "QsPanel",
            "OplusPanel",
            // 不能把 "HeadsUp" 当面板标记——ColorOS 17 主状态栏通知区的祖先链里
            // 有 com.oplus.systemui.statusbar.widget.StartSideExceptHeadsUpLayout
            // （status_bar_left_side），会把整个主状态栏通知图标误排除。
            "Keyguard",
            "Aod",
        )

    /** 主状态栏窗口根：StatusBarWindowView，但排除 NotificationShadeWindowView 等。 */
    fun isMainStatusBarRoot(rootClassName: String?): Boolean {
        if (rootClassName == null) return false
        return rootClassName.contains("StatusBarWindowView") &&
            !rootClassName.contains("NotificationShade")
    }

    fun isNotificationAreaId(idName: String?): Boolean =
        idName == "notificationIcons" ||
            idName == "notification_icon_area" ||
            // ColorOS 资源里还存在 notification_icons（某些布局变体/主题包裹）；
            // 面板/锁屏里的同名容器仍由根与面板类名排除规则挡住。
            idName == "notification_icons"

    /** 主状态栏通知图标容器类（含厂商子类/包装，如 OplusNotificationIconContainer）。 */
    fun isMainIconContainerClass(className: String?): Boolean {
        if (className == null) return false
        if (className == MAIN_ICON_CONTAINER) return true
        return className.endsWith("NotificationIconContainer") &&
            !className.contains("Fake") &&
            !isExcludedPanelClass(className)
    }

    fun isExcludedPanelClass(className: String?): Boolean {
        if (className == null) return false
        return PANEL_MARKERS.any { className.contains(it) }
    }

    /**
     * 非锁屏主状态栏通知图标：
     * - 根必须是 StatusBarWindowView（通知中心/控制中心的 NotificationShadeWindowView 不算）；
     * - 父链/自身不能属于通知中心、控制中心、通知架、锁屏/AOD 等面板容器；
     * - 命中任一即可：
     *   a. 是 StatusBarIconView 系图标视图且已绑定 StatusBarNotification（ColorOS 17 的
     *      StatIconView 等；不依赖具体容器 id 名，兼容新布局/换容器/深层包装）；
     *   b. 父链出现 notificationIcons / notification_icon_area / notification_icons 等通知区 id；
     *   c. 父链出现主状态栏通知图标容器类（NotificationIconContainer 及其子类）。
     */
    fun isMainStatusBarNotification(
        rootClassName: String?,
        ancestorClassNames: List<String>,
        ancestorIds: List<String?>,
        selfClassName: String? = null,
        hasNotification: Boolean = false,
        notificationIconView: Boolean = false,
    ): Boolean {
        if (!isMainStatusBarRoot(rootClassName)) return false
        if (isExcludedPanelClass(selfClassName)) return false
        if (ancestorClassNames.any { isExcludedPanelClass(it) }) return false
        if (hasNotification && notificationIconView) return true
        // 资源 id 名是首选；若个别机型上 getResourceEntryName 取不到名字，仍可用主状态栏
        // 专属容器类名兜底（通知架的 NotificationShelfIconContainer 与面板容器都已被排除）。
        return ancestorIds.any { isNotificationAreaId(it) } ||
            ancestorClassNames.any { isMainIconContainerClass(it) }
    }

    /**
     * 从 StatusBarIconView 的 mSlot 推断通知包名（通知对象取不到时的兜底）。
     *
     * 兼容两种格式：
     * - 通知 key：`0|com.tencent.mm|-746636409|null|10393` → 取其中形如包名的段；
     * - 包名前缀：`com.tencent.mm|...` 或 `android` → 取第一段。
     * 系统图标 slot（wifi / mobile / battery 等）没有包名形态，返回 null，
     * 避免把系统图标误当通知图标解析成错误包名。
     */
    fun packageFromSlot(slot: String?): String? {
        if (slot.isNullOrEmpty()) return null
        val segments = slot.split('|')
        return segments.firstOrNull { segment ->
            segment == "android" ||
                (segment.contains('.') && !segment.startsWith("g:") && !segment.contains(':'))
        }
    }

    /**
     * 锁屏/AOD 通知图标：沿用现有判定，钥匙屏根下的通知区域或 StatusBarIconView。
     * 锁屏/AOD 不走「主状态栏」的展开面板排除规则，AOD 由独立开关控制。
     */
    fun isKeyguardNotification(inArea: Boolean, selfClassName: String?): Boolean =
        inArea || selfClassName?.contains("StatusBarIconView") == true
}

// 状态图标：面板策略、选择、槽位匹配、补位几何/基准与隐藏图标联动。



/**
 * 面板展开判定与状态图标显现目标（纯逻辑）。
 *
 * 安全方向固定为「宁可显示，不可永久隐藏」：读不到面板状态时按已展开处理。
 */
internal object StatusIconPanelPolicy {
    /** 下拉比例超过该值即视为已下拉。 */
    const val SHADE_THRESHOLD = 0.01f

    /** 显现程度的最小变化量：小于它的变化不触发动画与重绘。 */
    const val REVEAL_EPSILON = 0.001f

    /**
     * 合并面板交互对象与 Oplus 下拉比例对「已展开」的判定。
     *
     * 分离式面板下交互对象（PanelExpansionInteractor）可能只反映通知中心，
     * 控制中心展开时 isFullyCollapsed 仍返回 true；此时只要 Oplus 比例大于阈值，
     * 也应视为已展开。返回 null 表示交互对象未给出有效结论，调用方继续按比例兜底。
     */
    fun panelExpandedByInteractor(
        tracking: Boolean?,
        fullyCollapsed: Boolean?,
        hasFraction: Boolean,
        fraction: Float,
        threshold: Float,
    ): Boolean? =
        when {
            tracking == true -> true
            fullyCollapsed != null ->
                !fullyCollapsed || (hasFraction && fraction > threshold)
            else -> null
        }

    /**
     * 面板交互对象没有给出结论时的判定。
     *
     * 收到过 Oplus 比例时以比例为准。未收到时比例只来自 AOSP 的面板回调，
     * 手势下拉不一定更新它，因此还要参考触摸 / 手势得到的展开标记 [shadeOpen]。
     */
    fun expandedWithoutInteractor(
        hasFraction: Boolean,
        fraction: Float,
        shadeOpen: Boolean,
        threshold: Float,
    ): Boolean {
        if (hasFraction) return fraction > threshold
        return fraction > threshold || shadeOpen
    }

    /**
     * 显现目标：0 为完全隐藏（收起），1 为完全显示。
     *
     * 锁屏与已下拉直接完全显示；其余情况跟随下拉比例连续变化，未收到过比例则保持隐藏。
     */
    fun revealTarget(
        keyguardLocked: Boolean,
        shadeOpen: Boolean,
        hasFraction: Boolean,
        fraction: Float,
    ): Float =
        when {
            keyguardLocked -> 1f
            shadeOpen -> 1f
            hasFraction -> fraction
            else -> 0f
        }

    /**
     * 把显现目标限定到 0..1，并判断相对当前值 [current] 是否构成变化。
     *
     * 非有限值或变化不足 [REVEAL_EPSILON] 时返回 null，调用方不更新显现程度：
     * 逐帧回调里重复的目标值是常态，每次都更新会无谓地标脏重绘。
     */
    fun revealChange(target: Float, current: Float): Float? {
        if (!target.isFinite()) return null
        val bounded = target.coerceIn(0f, 1f)
        return if (kotlin.math.abs(bounded - current) < REVEAL_EPSILON) null else bounded
    }

    /** 同一次解锁的重置去重窗口：解锁广播与 200ms 采样可能先后到达。 */
    const val UNLOCK_RESET_WINDOW_MS = 1000L

    /** 锁屏由锁定变为解锁：补位基准须失效并重算一次宿主槽位。 */
    fun isUnlockTransition(previousLocked: Boolean, keyguardLocked: Boolean): Boolean =
        previousLocked && !keyguardLocked

    /**
     * 解锁后是否应重置：首次（[lastResetUptimeMs] 为负）或距上次重置已超过
     * [UNLOCK_RESET_WINDOW_MS]，把同一次解锁的广播与采样信号合并为一次重置。
     */
    fun shouldResetAfterUnlock(lastResetUptimeMs: Long, nowUptimeMs: Long): Boolean =
        lastResetUptimeMs < 0L || nowUptimeMs - lastResetUptimeMs >= UNLOCK_RESET_WINDOW_MS
}

/**
 * 「隐藏图标」的选中判定：生效名单里的哪些选项作用到某个图标。
 *
 * 有两个选项不只管一项：
 * - 「状态栏」等于把其余所有项全选；
 * - 「信号」覆盖整套网络图标：数据网络（mobile / stacked_mobile）、WiFi、网络制式、上下行指示。
 *   WiFi 不单独成项；「网络制式」「网络指示」仍可单独勾选。
 */
internal object StatusIconSelection {
    /** 「信号」一次覆盖的整套网络图标。 */
    val SIGNAL_GROUP_KEYS: Set<String> =
        setOf(
            StatusIconOption.Signal.key,
            StatusIconSlotMatch.WIFI_KEY,
            StatusIconOption.NetworkType.key,
            StatusIconOption.NetworkActivity.key,
        )

    /** [key] 是否被 [hidden] 名单选中，含被「状态栏」或「信号」整组带上的情况。 */
    fun isSelected(hidden: Set<String>, key: String): Boolean {
        if (hidden.contains(key) || hidden.contains(StatusIconOption.StatusBar.key)) return true
        return hidden.contains(StatusIconOption.Signal.key) && key in SIGNAL_GROUP_KEYS
    }
}

/**
 * 状态图标补位的几何计算（纯数值）。
 *
 * 容器采用固定槽位，图标隐藏后其槽位仍然占宽。补位把位于格子右侧的空档宽度累加到该格子的
 * 位移上，叠加在宿主给出的基准 translationX 之上；被隐藏的格子自身不补位。
 */
internal object StatusIconShiftGeometry {
    /** 一个空档：被隐藏格子的基准 translationX 与宽度。 */
    class Hole(val base: Float, val width: Float)

    /**
     * [base] 这一格应补的位移：基准位置在 [base] 右侧的空档宽度之和。
     * [isSelected] 为 true（该格自身被隐藏）时为 0。
     */
    fun shiftFor(base: Float, isSelected: Boolean, holes: List<Hole>): Float {
        if (isSelected) return 0f
        var shift = 0f
        for (hole in holes) {
            if (hole.base > base) shift += hole.width
        }
        return shift
    }
}

/**
 * 状态图标视图归属哪个「隐藏图标」选项：只依赖 slot 与类名的字符串判定，可在 JVM 单测核对。
 *
 * ColorOS 的 slot 名与包装类名因机型与系统版本而异，一律按关键字包含匹配；精确相等会漏配。
 * 归属分两步：
 * 1. [captureBranch] 按类名选出归属分支，分支顺序即优先级；
 * 2. 取 slot（自身取不到时回退子树内 dot 的 slot），由 [matchKey] 换算成选项 key。
 */
internal object StatusIconSlotMatch {
    /** WiFi 不单独占一个选项：始终随「信号」一起隐藏，此处只保留 slot 归属用的 key。 */
    const val WIFI_KEY = "wifi"

    /** 窗口扫描时视图归属到选项的分支；[captureBranch] 按声明顺序判定，靠前的优先。 */
    enum class CaptureBranch {
        /** 时钟独立视图。 */
        CLOCK,

        /** 实时网速独立视图。 */
        NETWORK_SPEED,

        /** 非 Compose 的绑定图标包装（WiFi 等单图标）：自身 slot 取不到时回退子树内 dot 的 slot。 */
        BINDABLE_WRAPPER,

        /** 自带 slot 的状态图标视图（StatusBarIconView 及其子类）。 */
        SLOT_VIEW,

        /** Compose 图标包装：自身无 slot，取子树内 dot 的 slot。 */
        COMPOSE_WRAPPER,

        /** 图标外层包装（StatIconView 等）：自身 slot 取不到时回退子树内 dot 的 slot。 */
        STAT_ICON_WRAPPER,

        /** 不属于任何选项。 */
        NONE,
    }

    /**
     * 窗口扫描时按类名选择归属分支，分支顺序即优先级。
     *
     * 非 Compose 的绑定包装必须排在通用 slot 分支之前：这类视图继承 ModernStatusBarView，
     * 自身不是 StatusBarIconView，但类名含「StatusBarIconView」子串；排在之后会被通用分支抢先命中，
     * 而真正带 slot 的是其内部 dotView，结果是 WiFi 登记不上，勾「信号」只隐藏蜂窝。
     * 蜂窝的 Compose 包装类名不含「StatusBarIconView」（中间隔着 Compose），不受该顺序影响。
     */
    fun captureBranch(className: String): CaptureBranch =
        when {
            className.contains("StatClock") -> CaptureBranch.CLOCK
            className.contains("NetworkSpeedView") -> CaptureBranch.NETWORK_SPEED
            isBindableStatusIconWrapper(className) -> CaptureBranch.BINDABLE_WRAPPER
            className.contains("StatusBarIconView") -> CaptureBranch.SLOT_VIEW
            className.contains("ComposeIconView") -> CaptureBranch.COMPOSE_WRAPPER
            className.contains("StatIconView") -> CaptureBranch.STAT_ICON_WRAPPER
            else -> CaptureBranch.NONE
        }

    /**
     * 非 Compose 的绑定图标包装（WiFi、蜂窝信号等单图标）的类名判定。
     *
     * 命中的是绑定基类 BindableStatusBarIconView、独立的 ModernStatusBarWifiView 与
     * ModernStatusBarMobileView（含 Oplus 子类 OplusModernStatusBarMobileView 与老
     * MobileStatusBarView）。蜂窝 Modern 组合视图继承 ModernStatusBarView，自身 getSlot() 返回
     * mobile（日志显示该视图 slot 为 mobile）；不命中时 sweep 归为 NONE，外层登记不上绘制键：
     * 勾「信号」只隐藏内层 dot，蜂窝信号仍绘制（日志显示该视图绘制键为「-」、补位空档只有 WiFi）。
     * Compose 变体的类名以「StatusBarComposeIconView」结尾，不含「BindableStatusBarIconView」子串，
     * 因此不会被命中，仍走 Compose 分支；老 StatusBarIconView / StatIconView 自身 getSlot 可用，
     * 同样不被命中。
     */
    fun isBindableStatusIconWrapper(className: String): Boolean =
        className.contains("BindableStatusBarIconView") ||
            className.contains("ModernStatusBarWifiView") ||
            className.contains("ModernStatusBarMobileView") ||
            className.contains("MobileStatusBarView")

    /** 通知小图标的 slot 形如「包名/0x…」，归「通知图标」功能管理，不参与状态图标归属。 */
    fun isNotificationSlot(slot: String?): Boolean = slot?.contains("/0x") == true

    /** slot → 选项 key。 */
    fun matchKey(slot: String): String? {
        // 通知小图标的 slot 形如「包名/0x…」，归「通知图标」功能管理。包名可能含 mobile
        // （app.dsh.mobile、com.tencent.mobileqq），不排除会把通知图标误判为「信号」而隐藏，
        // 表现为 DSH / QQ 的通知图标消失。
        if (isNotificationSlot(slot)) return null
        val name = slot.lowercase()
        fun any(vararg parts: String) = parts.any { name.contains(it) }
        return when {
            // mobile / stacked_mobile 都是蜂窝图标（信号格；大号制式时同一视图内绘制）。
            any("mobile") -> StatusIconOption.Signal.key
            // 实时网速：ColorOS 17 的 config_statusBarIcons 把 status_bar_network_speed
            // 作为独立 slot 下发，字符串值为 network_speed；旧路径是 NetworkSpeedView / id network_speed。
            any("network_speed", "netspeed", "net_speed") -> StatusIconOption.NetSpeed.key
            // vowifi 是 Wi-Fi 通话，不应被 WiFi 匹配误伤；它归高清通话，只在勾选「高清通话」时隐藏。
            (name == "wifi" || (name.contains("wifi") && !name.contains("vowifi"))) ->
                WIFI_KEY
            name == "bt" || any("blue", "bt_", "bt-") -> StatusIconOption.Bluetooth.key
            any("hd", "volte", "vowifi", "ims") -> StatusIconOption.Hd.key
            any("nfc") -> StatusIconOption.Nfc.key
            any("headset", "headphone", "earphone") -> StatusIconOption.Headset.key
            any("alarm") -> StatusIconOption.Alarm.key
            name == "clock" -> StatusIconOption.Clock.key
            any("battery") -> StatusIconOption.Battery.key
            any("saver", "powersave") -> StatusIconOption.Saver.key
            any("performance", "high_perf") -> StatusIconOption.Performance.key
            any("zen", "dnd") -> StatusIconOption.Zen.key
            any("vpn") -> StatusIconOption.Vpn.key
            any("location", "gps") -> StatusIconOption.Location.key
            any("volume", "mute", "silent", "speakerphone") -> StatusIconOption.Volume.key
            else -> null
        }
    }

    /**
     * 图标资源名 → 选项 key（状态栏图标视图取不到或认不出 slot 时的兜底，纯逻辑）。
     *
     * 覆盖 ColorOS 系统设置「状态栏」页图标（Settings 的 ic_status_manager_*）、
     * SystemUI 状态栏图标（stat_sys_* / stat_signal_*）与常见框架图标；未知资源名返回
     * null，宁可不隐藏也不误隐藏。调用方须先排除通知小图标（通知的 iconId 也来自资源）。
     */
    fun matchIconResourceKey(resourceName: String?): String? {
        if (resourceName.isNullOrEmpty()) return null
        val name = resourceName.lowercase()
        fun any(vararg parts: String) = parts.any { name.contains(it) }
        return when {
            any("network_speed", "netspeed", "net_speed") -> StatusIconOption.NetSpeed.key
            any("bluetooth", "ic_qs_bt") || name == "bt" || name.startsWith("bt_") ->
                StatusIconOption.Bluetooth.key
            // 高清通话：VoLTE / VoWiFi / HD 图标。先于信号判定，避免 stat_signal_volte 被网络图标抢走。
            any("volte", "vowifi", "hd_plus", "stat_signal_hd", "hdvoice", "hd_voice", "vo5g", "vonr") ->
                StatusIconOption.Hd.key
            any("nfc") -> StatusIconOption.Nfc.key
            any("headset", "headphone", "earphone") -> StatusIconOption.Headset.key
            any("alarm") -> StatusIconOption.Alarm.key
            // 先于电池判定：ic_qs_battery_saver / stat_sys_data_saver 归「流量节省」。
            any("saver") -> StatusIconOption.Saver.key
            any("performance", "high_perf") -> StatusIconOption.Performance.key
            any("zen", "dnd") -> StatusIconOption.Zen.key
            any("vpn") -> StatusIconOption.Vpn.key
            any("location", "gps") -> StatusIconOption.Location.key
            any(
                "ringer_silent",
                "ringer_vibrate",
                "status_manager_vibrate",
                "ic_lock_silent",
                "mute",
                "volume",
                "speakerphone",
                "silent",
            ) -> StatusIconOption.Volume.key
            any("battery") -> StatusIconOption.Battery.key
            any("clock") -> StatusIconOption.Clock.key
            any("wifi") -> WIFI_KEY
            any("signal", "mobile") -> StatusIconOption.Signal.key
            else -> null
        }
    }
}

/**
 * 「隐藏图标」列表行首图标的系统资源候选（纯逻辑，可单测）。
 *
 * 优先直接使用 ColorOS 系统设置「状态栏」页同款图标（Settings 的 ic_status_manager_*，
 * 与系统设置 icon_statusicon_res / icon_statusicon_res_exp 对齐），其次使用 SystemUI
 * 状态栏图标（stat_sys_* / stat_signal_*），最后回退框架图标；系统资源读取失败时界面
 * 再退回自绘清晰语义图标（FreeIcons.StatusBar / Location / Bluetooth / Battery / Headset /
 * Nfc / VolumeOff 等）。候选按顺序尝试，首个可用者生效。
 *
 * 「状态栏」「定位」两项不使用系统候选：状态栏的框架候选 ic_menu_view 实际是眼睛图形
 * （错配），定位的 ic_preference_location 实际会渲染成黑球，均改由自绘清晰图标兜底。
 */
internal object StatusIconRowIcons {
    data class Candidate(val packageName: String, val drawableName: String)

    const val ANDROID_PACKAGE = "android"
    const val SETTINGS_PACKAGE = "com.android.settings"
    const val SYSTEM_UI_PACKAGE = "com.android.systemui"

    private fun settings(name: String) = Candidate(SETTINGS_PACKAGE, name)
    private fun systemUi(name: String) = Candidate(SYSTEM_UI_PACKAGE, name)
    private fun framework(name: String) = Candidate(ANDROID_PACKAGE, name)

    /** 按尝试顺序返回该系统图标选项的图标资源候选。 */
    fun candidates(option: StatusIconOption): List<Candidate> =
        when (option) {
            // 状态栏：框架 ic_menu_view 实际是眼睛图形（错配），改走自绘状态栏图标（屏幕外框 + 顶部状态栏条）。
            StatusIconOption.StatusBar -> emptyList()
            StatusIconOption.Signal ->
                listOf(
                    systemUi("stat_signal_signal_lte_single_4"),
                    systemUi("stat_sys_signal_4"),
                    framework("ic_signal_cellular_4_5_bar"),
                )
            StatusIconOption.NetworkActivity ->
                listOf(
                    systemUi("stat_signal_activity_inout_public"),
                    systemUi("stat_signal_activity_inout_public_os17"),
                )
            StatusIconOption.NetworkType ->
                listOf(
                    systemUi("stat_signal_connected_5g"),
                    systemUi("stat_signal_connected_4g_lte_big"),
                    settings("ic_signal_strength_4g"),
                )
            StatusIconOption.NetSpeed -> listOf(settings("ic_status_manager_network_speed"))
            StatusIconOption.Battery ->
                listOf(
                    settings("ic_status_icon_battery"),
                    systemUi("stat_battery"),
                    framework("ic_battery_80_24dp"),
                )
            StatusIconOption.Clock ->
                listOf(settings("ic_clock_black_24dp"), systemUi("ic_clock_black_24dp"))
            StatusIconOption.Bluetooth ->
                listOf(
                    settings("ic_status_manager_bluetooth"),
                    systemUi("stat_sys_data_bluetooth"),
                    framework("ic_qs_bluetooth"),
                )
            StatusIconOption.Hd ->
                listOf(
                    settings("ic_status_manager_volte_hd"),
                    settings("ic_status_manager_volte"),
                    systemUi("stat_signal_volte"),
                    systemUi("stat_signal_hd_plus_newicon"),
                )
            StatusIconOption.Volume ->
                listOf(
                    settings("ic_status_manager_vibrate"),
                    systemUi("stat_sys_ringer_silent"),
                    framework("ic_lock_silent_mode"),
                )
            StatusIconOption.Nfc ->
                listOf(settings("ic_status_manager_nfc"), systemUi("stat_sys_nfc"))
            StatusIconOption.Headset ->
                listOf(
                    settings("ic_status_manager_headset"),
                    systemUi("stat_sys_headset"),
                    framework("ic_bt_headset_hfp"),
                )
            StatusIconOption.Alarm ->
                listOf(
                    settings("ic_status_manager_alarm"),
                    systemUi("stat_sys_alarm"),
                    framework("ic_lock_idle_alarm"),
                )
            StatusIconOption.Saver ->
                listOf(
                    settings("ic_status_manager_datasaver"),
                    systemUi("stat_sys_data_saver"),
                    framework("ic_qs_battery_saver"),
                )
            StatusIconOption.Performance ->
                listOf(
                    settings("ic_status_manager_high_performance"),
                    systemUi("stat_sys_high_performance"),
                )
            StatusIconOption.Zen ->
                listOf(
                    settings("ic_status_manager_zen"),
                    systemUi("stat_sys_dnd"),
                    framework("ic_qs_dnd"),
                )
            StatusIconOption.Vpn ->
                listOf(
                    settings("ic_status_manager_vpn"),
                    systemUi("stat_sys_branded_vpn"),
                    systemUi("stat_sys_vpn_ic"),
                )
            // 定位：Settings 的 ic_preference_location 实际不是定位图钉（会被绘成黑球），
            // SystemUI/framework 候选名称随版本不稳定；直接返回空表，由界面回退自绘定位图钉。
            StatusIconOption.Location -> emptyList()
        }
}

/**
 * 隐藏图标视图树诊断的重试判定（纯逻辑，可单测）。
 *
 * 进程刚启动或首次 apply 时状态栏根可能尚未附着/布局（宽 0），或遍历时还没产生任何匹配节点；
 * 此时不能把一次性标记耗掉，应重新排队重试（有上限），保证 TREE/AREA 在进程启动后也能落盘。
 */
internal object StatusIconTreeDumpRules {
    /** 单次调度周期内的最大尝试次数（每次间隔约 6 秒）。 */
    const val MAX_ATTEMPTS = 4

    /** 是否应继续重试：根未附着/未布局，或还没有遍历到任何匹配节点，且未达尝试上限。 */
    fun shouldRetry(attached: Boolean, lineCount: Int, attempts: Int): Boolean =
        attempts < MAX_ATTEMPTS && (!attached || lineCount == 0)
}

/**
 * 状态栏图标补位的基准换算（纯数值，可单测）。
 *
 * 补位是把「被隐藏图标占的宽度」加到邻居的 translationX 上。宿主自己的 onLayout
 * 不会重置 translationX，所以下一次 onLayout 读到的值里已经含了本实现上一轮写入的
 * 位移；直接拿它当基准会一轮一轮翻倍（表现为图标越补越靠右、压到电池）。
 *
 * 这里记住「上一轮本实现写入的值」：
 * - current 与它一致 → 宿主没动过，继续用存下来的基准；
 * - 不一致 → 宿主自己写了 translationX（动画/重置），采用当前值当新基准。
 */
internal object IconShiftBase {
    private const val EPSILON = 0.5f

    fun resolve(current: Float, lastWritten: Float?, storedBase: Float?): Float {
        if (lastWritten == null || storedBase == null) return current
        return if (kotlin.math.abs(current - lastWritten) <= EPSILON) storedBase else current
    }
}

/**
 * 「隐藏图标」二级页的联动与名单写回规则（纯逻辑）。
 *
 * 页内各行只反映自己保存的勾选，「信号」已隐藏时再把同组的网络图标显示为已隐藏。
 * 这里不沿用 [StatusIconSelection.isSelected]：那边「状态栏」等于全选，
 * 带入本页会让只勾选「状态栏」时其余各行一并显示为已隐藏，与页内保存的逐项勾选不一致。
 */
internal object SystemEnhanceHiddenIcons {

    /** [option] 是否因「信号」已隐藏而显示为已隐藏：「信号」自身与同组之外的图标不受连带。 */
    fun impliedBySignal(signalHidden: Boolean, option: StatusIconOption): Boolean =
        signalHidden && option != StatusIconOption.Signal && option in StatusIconOption.SIGNAL_GROUP

    /**
     * 拨动 [key] 之后的隐藏名单。
     *
     * 隐藏时名单里已有同名项则不重复追加；返回值去掉每项的首尾空白并按首次出现的顺序去重，
     * 入口摘要显示的个数即这份名单的项数。
     */
    fun toggled(hidden: List<String>, key: String, hide: Boolean): List<String> {
        val next = hidden.toMutableList()
        if (hide) {
            if (!next.contains(key)) next.add(key)
        } else {
            next.remove(key)
        }
        return next.map { it.trim() }.distinct()
    }
}

// 应用级规则：桌面图标别名显隐与网速采样接口筛选。



/**
 * 桌面图标的显示状态。
 *
 * 桌面入口由清单里的 `activity-alias`（[ALIAS]）提供，主 Activity 本身不带 LAUNCHER 过滤器：
 * 禁用别名只会让桌面和应用列表里少一个入口，主 Activity 仍然可以被系统设置里的
 * 「Free」条目用显式组件拉起。用组件状态而不是自存配置，避免出现「配置说隐藏、图标还在」。
 */
internal object LauncherIcon {
    private const val ALIAS = "io.github.hoerire.free.LauncherAlias"

    fun isHidden(context: Context): Boolean =
        runCatching {
            context.packageManager.getComponentEnabledSetting(alias(context)) ==
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }.getOrDefault(false)

    fun setHidden(context: Context, hidden: Boolean): Boolean =
        runCatching {
            context.packageManager.setComponentEnabledSetting(
                alias(context),
                if (hidden) {
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                } else {
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                },
                PackageManager.DONT_KILL_APP,
            )
            true
        }.getOrDefault(false)

    private fun alias(context: Context) = ComponentName(context.packageName, ALIAS)
}

/**
 * 网速刷新的采样接口筛选（纯逻辑）。
 *
 * SystemUI 域读不到 /sys/class/net，只能按 /proc/net/dev 的接口名前缀判断哪些是物理出口。
 * 隧道、回环、虚拟网桥都不算，否则 VPN/代理下同一份流量会被算两次。
 * 蜂窝出口有两族前缀：rmnet_data（高通）与 ccmni（MTK/天玑），缺后者则天玑机型蜂窝流量不计。
 */
internal object NetSpeedRules {
    /** 物理出口接口：WiFi / 蜂窝 / 有线。 */
    fun isPhysicalIface(name: String): Boolean =
        name.startsWith("wlan") || name.startsWith("rmnet_data") || name.startsWith("eth") ||
            name.startsWith("ccmni")
}
