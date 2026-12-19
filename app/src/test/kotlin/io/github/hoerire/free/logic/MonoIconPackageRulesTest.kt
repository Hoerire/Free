package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.icon.MonoIconPackageRules
import io.github.hoerire.free.logic.icon.NotificationIconPackages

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
