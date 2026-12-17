package io.github.hoerire.free.hook

import io.github.hoerire.free.logic.MonoIconLogic
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
        assertTrue(NotificationIconOverrides.isTracedGlyph("com.ct.client"))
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
                "com.ct.client",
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

    @Test
    fun chinaTelecomGlyphTracesFullTianyiLogoWithoutBlobDistortion() {
        val data = NotificationIconOverrides.tracedGlyphData("com.ct.client")
        assertNotNull(data)
        // 天翼标志本体是单个连通部件、没有闭合孔洞（白色缺口都朝外敞开），所以只应有一条环
        assertFalse("天翼标志不应拆成多条环", data!!.contains('|'))
        val tokens = data.trim().split(Regex("\\s+"))
        assertTrue("轮廓点数应在 70..120 之间，实际 " + tokens.size, tokens.size in 70..120)
        val tokenPattern = Regex("-?\\d+(?:\\.\\d+)?,-?\\d+(?:\\.\\d+)?")
        val points =
            tokens.map { token ->
                // 旧版把相邻字符串段直接相加，坐标粘连成 "16.62,14.6616.52" 这类畸形 token
                assertTrue("坐标 token 畸形（相邻段粘连？）：" + token, tokenPattern.matches(token))
                val parts = token.split(',')
                val x = parts[0].toFloat()
                val y = parts[1].toFloat()
                assertTrue("x 超出 24 网格：" + x, x in 0f..24f)
                assertTrue("y 超出 24 网格：" + y, y in 0f..24f)
                x to y
            }
        // 源标志包围盒 86.1×83.7px（宽高比 1.03，约 14.3×13.9 格）；旧版粘连把包围盒拉成 2.58:1
        val minX = points.minOf { it.first }
        val maxX = points.maxOf { it.first }
        val minY = points.minOf { it.second }
        val maxY = points.maxOf { it.second }
        val width = maxX - minX
        val height = maxY - minY
        assertEquals(1.03f, width / height, 0.04f)
        assertTrue("标志宽度应接近源图 14.35 格：" + width, width in 13.5f..15.2f)
        assertTrue("标志高度应接近源图 13.94 格：" + height, height in 13.0f..14.8f)
        // 墨迹面积 / 包围盒面积：源标志约 0.41；被填成实心块会接近 1
        var twiceArea = 0f
        for (i in points.indices) {
            val (x1, y1) = points[i]
            val (x2, y2) = points[(i + 1) % points.size]
            twiceArea += x1 * y2 - x2 * y1
        }
        val fill = abs(twiceArea) / 2f / (width * height)
        assertEquals(0.41f, fill, 0.03f)

        fun inside(px: Float, py: Float): Boolean {
            var hit = false
            var j = points.size - 1
            for (i in points.indices) {
                val (xi, yi) = points[i]
                val (xj, yj) = points[j]
                if ((yi > py) != (yj > py) && px < (xj - xi) * (py - yi) / (yj - yi) + xi) hit = !hit
                j = i
            }
            return hit
        }

        // 实心部位：中柱、横带、左上弧、右上弧、底部、右下钩
        assertTrue("中柱应填实", inside(10.5f, 12.0f))
        assertTrue("横带/中心应填实", inside(9.5f, 8.6f))
        assertTrue("左上弧应填实", inside(5.8f, 5.8f))
        assertTrue("右上弧应填实", inside(17.2f, 4.6f))
        assertTrue("底部应填实", inside(10.3f, 14.5f))
        assertTrue("右下钩应填实", inside(14.4f, 13.0f))
        // 四处关键凹口/缺口：左上弧与中柱之间、e 环内、中柱与右下钩之间、顶部两瓣之间
        assertFalse("左上弧与中柱之间的凹口不能填死", inside(7.4f, 6.2f))
        assertFalse("e 环内白色凹口不能填死", inside(13.2f, 5.6f))
        assertFalse("中柱与右下钩之间的凹口不能填死", inside(13.0f, 11.8f))
        assertFalse("顶部两瓣之间的开口不能填死", inside(14.55f, 3.2f))
        assertFalse("右上角留白", inside(18.5f, 2.8f))
        assertFalse("左下角留白", inside(6.0f, 14.0f))
    }
}
