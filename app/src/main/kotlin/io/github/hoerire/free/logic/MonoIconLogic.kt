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
 * 亮色页面（`targetLuma < 128`）下，灰度映射与旧算法逐像素一致；是否填内部孔由调用方
 * 按包名策略 [shouldFillEnclosedHoles] 决定：仅 QQ 亮暗页面都填并以实心剪影呈现；
 * 番茄小说、豆包与其它所有应用（含微信、DSH 等默认应用）都不填，保留原始透明细节，
 * 因此不会丢失图标里的镂空/透明细节，也不会改变亮色页面的既有输出。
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
     * 字形数据本身仍维护在 NotificationIconOverrides 中（GLYPHS / TRACED_GLYPHS /
     * SOFTWARE_UPDATE_PACKAGES），本表只是便于在一处查看所有按包名适配的应用；
     * 增删字形时请同步更新这里，避免漏登记。
     */
    val HAND_DRAWN_PACKAGES: Set<String> =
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
            // 天气
            "com.coloros.weather2",
            "com.coloros.weather",
            "com.oplus.weather",
            // 软件更新
            "com.oplus.ota",
            "com.oplus.romupdate",
            "com.oplus.cota",
            // 描摹字形：京东 / 美团外卖 / 支付宝
            "com.jingdong.app.mall",
            "com.sankuai.meituan.takeoutnew",
            "com.eg.android.AlipayGphone",
        )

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
    private const val DOUBAO_DETAIL_LIGHT_PIVOT = 200
    private const val DOUBAO_DETAIL_LIGHT_SPAN = 170
    private const val DOUBAO_DETAIL_DARK_PIVOT = 40
    private const val DOUBAO_DETAIL_DARK_SPAN = 190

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

    /**
     * 是否允许走「不透明多色底板 + 深色线稿」提取分支（Tiger Trade）。
     *
     * 番茄 / QQ / 豆包明确跳过，保证它们不受本轮新分支影响（豆包有自己的头像细节链路）。
     */
    fun allowsPlateInkExtraction(vararg packages: String?): Boolean =
        packages.none { it == FANQIE_PACKAGE || it == QQ_PACKAGE || it == DOUBAO_PACKAGE }

    /**
     * 灰度兜底的亮度映射。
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
     * 3. 圆内像素按亮度生成 alpha 掩码，并乘以原像素 alpha 比例：
     *    - 亮色页面（`targetLuma < 128`，深 tint）：`(200 - luma) * 255 / 170`，
     *      深色头发/眼睛/围巾为高 alpha，浅色皮肤/蓝底接近透明；
     *    - 暗色页面（`targetLuma >= 128`，亮 tint）：`(luma - 40) * 255 / 190`，
     *      浅色脸部等亮部为高 alpha，深发/暗部透出深底；
     *    结果四舍五入并裁剪到 0..255（与预览脚本的 Math.round 一致）。
     *
     * 返回的只是 alpha 掩码，具体颜色由调用方用当前 targetColor 上色再适配画布。
     * 找不到合适主体（纯白图、全透明图、主体过小/过大）或没有可见墨迹时返回 null，
     * 以便调用方回退到原有链路。
     */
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
        val lightPage = !isLightTarget(targetColor)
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
                val raw =
                    if (lightPage) {
                        (DOUBAO_DETAIL_LIGHT_PIVOT - luma) * 255.0 / DOUBAO_DETAIL_LIGHT_SPAN
                    } else {
                        (luma - DOUBAO_DETAIL_DARK_PIVOT) * 255.0 / DOUBAO_DETAIL_DARK_SPAN
                    }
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

    private fun colorDistance(a: Int, b: Int): Int =
        maxOf(
            kotlin.math.abs(((a shr 16) and 0xFF) - ((b shr 16) and 0xFF)),
            kotlin.math.abs(((a shr 8) and 0xFF) - ((b shr 8) and 0xFF)),
            kotlin.math.abs((a and 0xFF) - (b and 0xFF)),
        )
}
