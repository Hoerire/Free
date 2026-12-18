package io.github.hoerire.free.logic

import kotlin.math.roundToInt

/**
 * 单色通知取图里的纯像素逻辑（不引入 android.*，可直接在 JVM 单测里验证）。
 *
 * 这里集中与 Android 绘制无关的判断：
 * 1. 目标色明暗（`targetLuma >= 128` → 暗色页面/亮色 tint）；
 * 2. 被外轮廓包围的内部透明孔填实，同时保留与图像边界连通的外部透明背景；
 * 3. 从「不透明浅色底板 + 深色线稿」的前景层里提取线稿 alpha（Tiger Trade 这类图标）；
 * 4. 豆包优先使用内置用户提供 logo 的包名策略；资源不可用时回退从原应用图标提取头像细节的
 *    单色 alpha 掩码（去白底、圆形裁剪、按亮/暗页面公式）；
 * 5. 王者荣耀 / 穿越火线 / 和平精英 / 火影忍者 / QQ飞车 / 使命召唤 / 地下城与勇士 /
 *    金铲铲之战 / 英雄联盟手游统一登记在 [PROVIDED_LOGO_RESOURCES]（包名 → 内置 logo
 *    资源名），资源只提供 alpha 墨迹掩码，上色与适配由调用方按当前目标色完成。
 *
 * 形状提取（去底 / 负片反转 / 实心剪影 / 填孔 / 线稿 / 头像细节）与目标色无关：
 * 亮色与暗色模式对同一应用走同一套掩码，目标 tint 只负责最终上色。是否填内部孔由调用方
 * 按包名策略 [shouldFillEnclosedHoles] 决定：仅 QQ 亮暗页面都填并以实心剪影呈现；
 * 番茄小说、豆包与其它所有应用（含微信、DSH 等默认应用）都不填，保留原始透明细节。
 * 灰度兜底（[grayscaleValue]）只改变最终颜色映射，不改变 alpha 形状。
 */
internal object MonoIconLogic {
    /** 按包名定制的单色策略用到的包名（调用方与纯 JVM 单测共享）。 */
    const val QQ_PACKAGE = "com.tencent.mobileqq"
    const val DOUBAO_PACKAGE = "com.larus.nova"
    const val FANQIE_PACKAGE = "com.dragon.read"

    /** 美团：强制走应用图标黑白灰，不做抠图/剪影，沿用 4.2 旧灰度映射。 */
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

    /** `targetLuma` 达到该值即视为亮色目标（暗色状态栏/页面）。 */
    const val LIGHT_TARGET_LUMA = 128

    /** 与现有取图算法一致的"透明" alpha 阈值。 */
    const val TRANSPARENT_ALPHA = 8

    /** 内部孔填实后的 alpha。 */
    const val HOLE_FILL_ALPHA = 255

    /**
     * 统一图标渲染的超采样倍数：状态栏通知图标、滚动通知、AOD 等所有表面都先在
     * canvas × SUPERSAMPLE 的画布上出图，再做预乘 alpha 方框下采样回目标尺寸。
     */
    const val SUPERSAMPLE = 3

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
     * 「整块不透明底板 + 内部透明挖空图案」的负片图标判定参数：
     * - 底板包围盒必须几乎铺满画布（≥90%，区别于带边距的普通透明底图案）；
     * - 填充内部透明孔后必须够得上实心底板率；
     * - 内部透明挖空面积至少占包围盒 2%，避免把针孔噪点当图案。
     */
    const val NEGATIVE_PLATE_MIN_SPAN_PERCENT = 90
    const val NEGATIVE_PLATE_MIN_HOLE_PERCENT = 2
    private const val NEGATIVE_PLATE_EXTERIOR_ALPHA = 250

    /** 暗色页面的灰阶输出下限：保证浅色主体在深底上也不会消失。 */
    const val GRAYSCALE_DARK_FLOOR = 150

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
    private const val DOUBAO_MIN_SUBJECT_PERCENT = 3
    private const val DOUBAO_MAX_SUBJECT_PERCENT = 80
    private const val DOUBAO_DETAIL_PIVOT = 200
    private const val DOUBAO_DETAIL_SPAN = 170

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

    /** 照片式 alpha 掩码（[extractStencilMask]）的阈值。 */
    private const val STENCIL_NEAR_WHITE_DEFICIT = 28
    private const val STENCIL_MIN_KEPT_PERCENT = 3

    fun lumaOf(pixel: Int): Int =
        (((pixel shr 16) and 0xFF) * 299 +
            ((pixel shr 8) and 0xFF) * 587 +
            (pixel and 0xFF) * 114) / 1000

    fun targetLuma(color: Int): Int = lumaOf(color)

    /** 目标色是亮色（通常是暗色状态栏/暗色页面）。 */
    fun isLightTarget(color: Int): Boolean = targetLuma(color) >= LIGHT_TARGET_LUMA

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
     * - 番茄小说：恒不填，保持原有亮/暗页面表现；
     * - 豆包：不填（主路径走头像细节 [doubaoDetailMask]；回退到默认链路时也保留原始透明细节）；
     * - 其它所有应用（含微信、DSH 等默认应用）：无论亮色还是暗色页面都不填，
     *   保留图标原始 alpha 与透明镂空细节，避免暗色页面被填成实心而丢失细节。
     *
     * [targetColor] 仅为保持调用方与测试签名兼容而保留，不再影响判定。
     * [packages] 可同时传通知包名与图标视图包名；任一命中特殊包名即按特殊策略处理，
     * 番茄 / 豆包优先于 QQ，避免通知包名不一致时误命中。
     */
    @Suppress("UNUSED_PARAMETER")
    fun shouldFillEnclosedHoles(targetColor: Int, vararg packages: String?): Boolean {
        if (packages.any { it == FANQIE_PACKAGE }) return false
        if (packages.any { it == DOUBAO_PACKAGE }) return false
        return packages.any { it == QQ_PACKAGE }
    }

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

    /**
     * 灰度 / 照片式兜底的 **alpha 掩码**：亮度经 [grayscaleValue] 映射成强度，再乘源 alpha。
     *
     * 与旧灰度输出的视觉保持一致：暗色页面（亮 tint，深色背景）强度直接作 alpha；
     * 亮色页面（深 tint，浅色背景）取反后作 alpha。这样旧灰度里"灰 RGB 相对背景的可见度"
     * 变成"目标 tint 的 alpha"，所有可见像素都由调用方用统一目标色上色（不再输出灰色 RGB）。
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

    /**
     * 是否允许走「不透明多色底板 + 深色线稿」提取分支（Tiger Trade）。
     *
     * 番茄 / QQ / 豆包明确跳过，保证它们不受本轮新分支影响（豆包有自己的头像细节链路）。
     */
    fun allowsPlateInkExtraction(vararg packages: String?): Boolean =
        packages.none { it == FANQIE_PACKAGE || it == QQ_PACKAGE || it == DOUBAO_PACKAGE }

    /** 框架包（framework-res）：系统服务以该包名发通知（如 LSPosed 状态/模块更新通知）。 */
    const val ANDROID_PACKAGE = "android"

    /** Shell：常代发其它模块/工具的通知（如 BatteryRecorder）。 */
    const val SHELL_PACKAGE = "com.android.shell"

    /** SystemUI：开发者选项、截图等系统提示通知。 */
    const val SYSTEMUI_PACKAGE = "com.android.systemui"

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

    /**
     * 灰度兜底的亮度映射：返回 0..255 的**明暗强度**（由 [grayscaleAlphaMask] 转成 alpha，
     * 再由调用方统一用目标 tint 上色；不再作为灰色 RGB 直接输出）。
     *
     * - 亮色页面（深 tint，`targetLuma < 128`）：保持 4.1.22 的既有反相映射，逐像素不变；
     * - 暗色页面（亮 tint，`targetLuma >= 128`）：仍以反相保证深色主体变亮，同时把整段
     *   输出抬到 [GRAYSCALE_DARK_FLOOR]..255，避免浅色笔画在深底上直接消失。
     * - 番茄小说与美团：保持 4.2 旧映射（亮色页面反相、暗色页面原样），不受暗色抬亮
     *   新逻辑影响；美团在调用方强制走灰度，不进入抠图/剪影/填孔链路。
     */
    fun grayscaleValue(sourceLuma: Int, targetColor: Int, pkg: String? = null): Int {
        val luma = sourceLuma.coerceIn(0, 255)
        val shaped = ((luma - 128) * 1.55f + 128f).toInt().coerceIn(0, 255)
        if (pkg == FANQIE_PACKAGE || pkg == MEITUAN_PACKAGE) {
            // 番茄小说 / 美团：保持原有映射（亮色页面反相、暗色页面原样），不受暗色抬亮新逻辑影响。
            return if (isLightTarget(targetColor)) shaped else 255 - shaped
        }
        if (!isLightTarget(targetColor)) return 255 - shaped
        val inverted = 255 - shaped
        return (GRAYSCALE_DARK_FLOOR + inverted * (255 - GRAYSCALE_DARK_FLOOR) / 255)
            .coerceIn(0, 255)
    }

    /**
     * 只填充「不与图像边界连通」的内部透明连通域（4 邻接）。
     *
     * 外部透明背景一定与画布边缘连通，保持透明（不会把方形底板整块填实）；被轮廓包住的
     * 白底/白眼/肚子等细节孔在启用填孔时会被填成不透明（例如 QQ 的实心剪影策略）。
     * 该函数本身不判断是否启用；是否调用由包名策略 [shouldFillEnclosedHoles] 决定。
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
     * 豆包（com.larus.nova）原应用图标 → 保留头像细节的单色 alpha 掩码。
     *
     * 与用户确认的预览方案一致：
     * 1. 先跳过透明像素与白色/近白底色（圆角方形白底、自适应前景白底都当透明），
     *    由剩下的非白主体得到蓝圆头像区域的包围盒；
     * 2. 以主体包围盒中心为圆心、半径 = min(bboxW, bboxH) / 2 做圆形裁剪，
     *    圆外透明，去掉圆角白底残留；
     * 3. 圆内像素按亮度生成 alpha 掩码，并乘以原像素 alpha 比例：`(200 - luma) * 255 / 170`，
     *    深色头发/眼睛/围巾为高 alpha，浅色皮肤/蓝底接近透明；亮/暗页面使用同一形状掩码，
     *    只由调用方按当前 tint 上色，避免暗色模式换成亮部导致头像形状翻转。
     *    结果四舍五入并裁剪到 0..255（与预览脚本的 Math.round 一致）。
     *    [targetColor] 仅为调用签名/测试兼容保留，不再影响掩码形状。
     *
     * 返回的只是 alpha 掩码，具体颜色由调用方用当前 targetColor 上色再适配画布。
     * 找不到合适主体（纯白图、全透明图、主体过小/过大）或没有可见墨迹时返回 null，
     * 以便调用方回退到原有链路。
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

    /**
     * 从「不透明多色底板（浅色/高饱和底板 + 深色线稿）」的前景里提取线稿 alpha。
     *
     * 触发条件刻意保守（不满足返回 null，调用方继续原有链路）：
     * - 不透明覆盖率 ≥ 10%（完整 108dp 自适应前景里黄色圆盘约 16% 也能命中；
     *   兼容 66dp 安全区圆盘，同时仍拒绝稀疏的透明底剪影）；
     * - 主导底色存在且占不透明像素 ≥ 50%，底色明亮（luma ≥ 170）且**有彩度**
     *   （max-min ≥ 40）——纯白底 PNG/WebP 仍走原来的四角白底分割，不会被这里截走；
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


    /**
     * 白底/浅色底应用图标的去底掩码（美团等「浅色圆角底板 + 彩色图案」、以及中国电信这类
     * 「纯白底 + 品牌标志 + 底部彩色促销条」的老式 PNG 图标）。
     *
     * 取底色分两步，仍然保守：
     * 1. 优先沿用旧逻辑：从四角沿对角线各取第一个不透明像素，四角颜色一致（色差 ≤24）
     *    且（要求浅底时）够亮，就用它当底色；
     * 2. 四角不一致（典型：底部彩色条覆盖了下方两个角）时，只有「整个图标里占主导的
     *    低彩度近白底色（≥40% 不透明像素、平均亮度 ≥235、色度 ≤32）且外圈不透明像素里
     *    ≥50% 与底色接近」才认为是同一块白底，避免把彩色全铺图标/白标志彩色底误当白底。
     *
     * 去掉底色后，如果底部还有一条与上方图案被透明行隔开、横向几乎铺满（≥90% 宽）、
     * 高度 ≤35%、贴底且上方主体居中（宽 ≤85%、高 ≥30%）的独立横条，把它当作促销/文字
     * 横幅去掉（[dropDetachedBottomBanner]）——否则状态栏图标会多出一条带镂空字的黑条。
     * 只有 [requireLightBase]（白底链路）才做横幅裁剪；深色/彩色底的主题去底保持原语义。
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

    /**
     * 照片式兜底的 alpha 掩码：只去掉真正的近白底板（三个通道都接近 255），其余像素按
     * 「越暗越实」映射为 alpha。
     *
     * 旧实现用 `minOf(255 - r, 255 - g, 255 - b) < 28` 判断近白，只要任意一个通道
     * 接近 255 就把像素当白底丢掉：饱和亮色（蓝 B≈247、黄/青的 R/G/B≈255）会被整片清掉。
     * 中国电信白底图标里的蓝色品牌标志正因 B 通道接近 255 被删掉，只剩底部深色渐变条，
     * 缩到 70px 状态栏画布上就是一条细灰线。这里改为三个通道都需要接近纯白才算白底。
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

    fun planMonoIconSurface(
        canvasPx: Int,
        targetHeightPx: Int = 0,
        supersample: Int = SUPERSAMPLE,
    ): MonoIconSurface {
        val safeFactor = supersample.coerceAtLeast(1)
        val safeCanvas = canvasPx.coerceAtLeast(1)
        val safeTarget =
            if (targetHeightPx > 0) targetHeightPx.coerceAtMost(safeCanvas) else 0
        return MonoIconSurface(safeCanvas, safeTarget, safeFactor)
    }

    /**
     * 墨迹包围盒内的可见像素填充率（0..100）。
     *
     * 不能用整张画布的覆盖率判断实心块：fit() 会把图形缩到画布约 75%（或 78%）高度，
     * 连整块应用图标底板在画布上也只有约 55–61% 的可见像素，旧的 80% 阈值永远触发不了。
     * 这里改为相对**墨迹自身包围盒**计算，整块底板仍接近 100%（圆形约 78.5%）。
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

    /** 像素数组是否是实心形状（仅按包围盒填充率判断；拦截整块底板请用 [isBackdropPlateMask]）。 */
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
     * 旧实现只看 fit() 之后的包围盒填充率（≥ [SOLID_GLYPH_PERCENT]），会把实心盾牌、
     * 圆形徽标这类正常前景图案也当成实心块拦掉，导致后续候选（区域生长/去底）失败并
     * 落入低 alpha 的 stencil/灰度兜底，状态栏图标发灰。这里恢复正确的判定维度：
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
     * 主题/图标包常见的「负片」图标：整块不透明圆角方形/圆形底板上，把应用图案做成
     * 透明挖空（例如白圆底上挖空音符/企鹅）。直接取 alpha 会把整块底板当成前景，
     * 这里识别这种结构并返回**挖空图案**的 alpha 掩码（反转底板内 alpha）。
     *
     * 判定保守：底板包围盒几乎铺满画布（≥ [NEGATIVE_PLATE_MIN_SPAN_PERCENT]）、
     * 填孔后达到实心底板率 [SOLID_GLYPH_PERCENT]、且内部透明挖空面积足够；
     * 普通透明底剪影/带边距图案/实心块/无孔底板返回 null。
     *
     * 输入 [alphaMask] 为 0..255 的 alpha 数组（ARGB 像素请先 ushr 24）。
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

    private fun colorDistance(a: Int, b: Int): Int =
        maxOf(
            kotlin.math.abs(((a shr 16) and 0xFF) - ((b shr 16) and 0xFF)),
            kotlin.math.abs(((a shr 8) and 0xFF) - ((b shr 8) and 0xFF)),
            kotlin.math.abs((a and 0xFF) - (b and 0xFF)),
        )
}
