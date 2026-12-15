package io.github.hoerire.free.hook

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
        // QQ / 番茄不在 override 表里（走自动链路 + 按包策略）
        assertFalse(NotificationIconOverrides.isTracedGlyph("com.tencent.mobileqq"))
        assertFalse(NotificationIconOverrides.isTracedGlyph("com.dragon.read"))
    }

    @Test
    fun wechatHasNoOverrideEntry() {
        // 微信不做任何 override / 特殊字形：主链路直接按应用图标走默认算法
        assertFalse(NotificationIconOverrides.isTracedGlyph("com.tencent.mm"))
        assertNull(NotificationIconOverrides.pathFor("com.tencent.mm", null, null, null))
        assertNull(NotificationIconOverrides.pathFor("com.tencent.mm", "msg", "tag", "channel"))
    }
}
