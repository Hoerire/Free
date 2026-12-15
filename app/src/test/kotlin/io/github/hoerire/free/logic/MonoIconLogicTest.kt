package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 单色通知取图的纯逻辑单测：
 * 1. 内部透明孔只填被外轮廓包住的孔、保留连通边界的外部透明背景；
 * 2. 目标色亮/暗分支（亮色页面既有灰度映射不变）；
 * 3. Tiger 类「不透明亮色底板 + 深色线稿」前景的线稿提取（含完整 108dp 前景低覆盖率）；
 * 4. 常规透明底剪影/白底图标不会被误判成多色底板；
 * 5. 按包名策略：QQ 亮/暗都填孔，番茄 / 豆包 / 其它默认应用亮暗都不填孔，保留原始透明细节；
 * 6. 豆包原应用图标头像细节掩码（去白底 + 圆形裁剪 + 亮/暗页面明暗公式）；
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
                // 天气
                "com.coloros.weather2",
                "com.coloros.weather",
                "com.oplus.weather",
                // 软件更新
                "com.oplus.ota",
                "com.oplus.romupdate",
                "com.oplus.cota",
                // 描摹字形
                "com.jingdong.app.mall",
                "com.sankuai.meituan.takeoutnew",
                "com.eg.android.AlipayGphone",
            )
        assertEquals(22, handDrawn.size)
        assertEquals(handDrawn, MonoIconLogic.HAND_DRAWN_PACKAGES)
        val gamePackages = MonoIconLogic.PROVIDED_LOGO_RESOURCES.keys
        assertEquals(10, gamePackages.size)
        val expected = special + gamePackages + handDrawn
        assertEquals(36, expected.size)
        assertEquals(expected, MonoIconLogic.ADAPTED_PACKAGES)
        assertEquals(36, MonoIconLogic.ADAPTED_PACKAGES.size)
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
    fun doubaoDetailMaskDarkPageKeepsLightInkAndDropsDarkAreas() {
        val size = 24
        val pixels = syntheticDoubaoPixels(size)
        val mask = MonoIconLogic.doubaoDetailMask(pixels, size, size, white)
        assertNotNull(mask)
        val out = mask!!
        // 暗色页面（亮 tint）：浅色脸部/浅蓝底高 alpha，深色头发/围巾低或透明
        assertTrue(out[11 * size + 12] > 200)
        assertTrue(out[12 * size + 5] > 150)
        assertTrue(out[6 * size + 12] < 40)
        assertTrue(out[16 * size + 12] < 80)
        // 圆外的白色圆角底板与透明外底保持透明（白底不会在暗色页面变成亮块）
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
}
