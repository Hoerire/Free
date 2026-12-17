package io.github.hoerire.free.hook

import io.github.hoerire.free.logic.MonoIconLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 豆包已从手绘/描摹字形表移除：pathFor 不再命中 override，改由主链路从原应用图标
 * 生成保留头像细节的单色图标（doubaoDetailMask）。[pathFor] 对豆包只查包名集合与
 * 字符串表，不会实例化 android.graphics.Path，因此可以在纯 JVM 单测里直接验证。
 */
class NotificationIconOverridesTest {

    @Test
    fun doubaoNoLongerUsesTracedGlyphOverride() {
        assertFalse(NotificationIconOverrides.isTracedGlyph("com.larus.nova"))
        assertNull(NotificationIconOverrides.pathFor("com.larus.nova", null, null, null))
        assertNull(NotificationIconOverrides.pathFor("com.larus.nova", null, "tag", "channel"))
    }

    @Test
    fun otherTracedGlyphsRemainRegistered() {
        // 移除豆包时不能误删京东 / 美团外卖 / 支付宝的描摹字形
        assertTrue(NotificationIconOverrides.isTracedGlyph("com.jingdong.app.mall"))
        assertTrue(NotificationIconOverrides.isTracedGlyph("com.sankuai.meituan.takeoutnew"))
        assertTrue(NotificationIconOverrides.isTracedGlyph("com.eg.android.AlipayGphone"))
        assertTrue(NotificationIconOverrides.isTracedGlyph("com.finshell.wallet"))
        // QQ / 番茄不在 override 表里（走自动链路 + 按包策略）
        assertFalse(NotificationIconOverrides.isTracedGlyph("com.tencent.mobileqq"))
        assertFalse(NotificationIconOverrides.isTracedGlyph("com.dragon.read"))
    }

    @Test
    fun packageOverridesAreRegisteredByPackageNameOnly() {
        val registered =
            listOf(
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
                "com.finshell.wallet",
            )
        for (pkg in registered) {
            assertTrue("expected override for " + pkg, NotificationIconOverrides.hasPackageOverride(pkg))
        }
        // 与 MonoIconLogic.HAND_DRAWN_PACKAGES 集中登记表保持一致：每个手绘/描摹/软件更新包名都能命中 override
        assertEquals(registered.toSet(), MonoIconLogic.HAND_DRAWN_PACKAGES)
        for (pkg in MonoIconLogic.HAND_DRAWN_PACKAGES) {
            assertTrue("expected override for " + pkg, NotificationIconOverrides.hasPackageOverride(pkg))
        }
    }

    @Test
    fun packagesWithoutOverrideAreNotMatchedByPackageName() {
        val unmatched =
            listOf(
                // 美团主包走强制灰度，不在手绘表里（只有美团外卖在）
                "com.sankuai.meituan",
                // Scene 已移除，不再手绘「机器人脑袋 + 齿轮」
                "com.omarea.vtools",
                // 豆包已移除，继续走内置 logo / 头像细节剪影
                "com.larus.nova",
                "com.tencent.mobileqq",
                "com.dragon.read",
                "com.tencent.mm",
                "com.example.unknown.package",
                "",
            )
        for (pkg in unmatched) {
            assertFalse("unexpected override for " + pkg, NotificationIconOverrides.hasPackageOverride(pkg))
        }
        assertFalse(NotificationIconOverrides.hasPackageOverride(null))
        // 只按包名判断，不因通知 category / tag / channel 命中手绘表
        assertNull(NotificationIconOverrides.pathFor("com.sankuai.meituan", null, null, null))
        // Scene 不再命中任何手绘 / 描摹 / 软件更新 override
        assertNull(NotificationIconOverrides.pathFor("com.omarea.vtools", null, null, null))
    }

    @Test
    fun wechatHasNoOverrideEntry() {
        // 微信不做任何 override / 特殊字形：主链路直接按应用图标走默认算法
        assertFalse(NotificationIconOverrides.isTracedGlyph("com.tencent.mm"))
        assertNull(NotificationIconOverrides.pathFor("com.tencent.mm", null, null, null))
        assertNull(NotificationIconOverrides.pathFor("com.tencent.mm", "msg", "tag", "channel"))
    }
}
