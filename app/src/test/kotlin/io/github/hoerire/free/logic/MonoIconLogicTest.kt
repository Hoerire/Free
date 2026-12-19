package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.icon.MonoIconLogic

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
