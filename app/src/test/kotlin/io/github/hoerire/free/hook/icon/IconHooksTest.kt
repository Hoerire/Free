package io.github.hoerire.free.hook.icon

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.hook.icon.findNotificationBindMethods
import io.github.hoerire.free.hook.icon.findQsFractionMethods
import io.github.hoerire.free.hook.icon.NotificationIconMonoNotificationReader
import io.github.hoerire.free.hook.icon.NotificationIconOverrides
import io.github.hoerire.free.logic.icon.MonoIconLogic
import io.github.hoerire.free.logic.icon.StatusIconPanelPolicy

// ==== 来源：hook/NotificationIconMonoHooksTest.kt ====
/**
 * 通知绑定入口定位的回归（不实例化 ImageView / XposedModule）。
 *
 * StatusBarIconView.setNotification 只认首参为 StatusBarNotification 的重载：同名且首参是
 * 其它类型的重载不是通知绑定入口，挂上去捕获不到通知对象。
 */
class NotificationIconMonoHooksTest {

    /** ColorOS 17 的 StatusBarIconView 形态：一参与两参重载，另有同名的非通知重载。 */
    class FakeIconView {
        fun setNotification(sbn: android.service.notification.StatusBarNotification) {}

        fun setNotification(sbn: android.service.notification.StatusBarNotification, text: CharSequence?) {}

        fun setNotification(slot: String) {}

        fun updateNotification(sbn: android.service.notification.StatusBarNotification) {}
    }

    @Test
    fun findsOnlyStatusBarNotificationOverloads() {
        val methods = findNotificationBindMethods(FakeIconView::class.java)
        assertEquals(listOf(1, 2), methods.map { it.parameterTypes.size }.sorted())
        assertTrue(methods.all { it.name == "setNotification" })
        assertTrue(
            methods.all {
                it.parameterTypes[0].name == "android.service.notification.StatusBarNotification"
            },
        )
    }

    @Test
    fun missingBindMethodYieldsEmptyList() {
        class NoBind {
            fun setNotification(slot: String) {}
        }
        assertTrue(findNotificationBindMethods(NoBind::class.java).isEmpty())
    }
}

// ==== 来源：hook/NotificationIconMonoNotificationReaderTest.kt ====
/**
 * 通知对象反射读取的回归：手绘字形表识别特例只需要 category / tag / channel，
 * 任一字段缺失或为空串都应返回 null，不读取通知正文。
 */
class NotificationIconMonoNotificationReaderTest {

    /** 通知对象的形态：category 是公开字段，channelId 经方法读取。 */
    class FakeNotification(
        private val channelId: String,
        @JvmField val category: String = "missed_call",
    ) {
        fun getChannelId(): String = channelId
    }

    class FakeSbn(private val tag: String, private val inner: Any?) {
        fun getTag(): String = tag

        fun getNotification(): Any? = inner
    }

    class TagOnly(private val tag: String) {
        fun getTag(): String = tag
    }

    @Test
    fun readsCategoryTagAndChannel() {
        val meta = NotificationIconMonoNotificationReader.overrideMeta(
            FakeSbn("tag_a", FakeNotification("channel_a", "missed_call")),
        )
        assertEquals("missed_call", meta.first)
        assertEquals("tag_a", meta.second)
        assertEquals("channel_a", meta.third)
    }

    @Test
    fun nullNotificationYieldsAllNull() {
        val meta = NotificationIconMonoNotificationReader.overrideMeta(null)
        assertNull(meta.first)
        assertNull(meta.second)
        assertNull(meta.third)
    }

    @Test
    fun missingNotificationLeavesCategoryAndChannelNull() {
        val meta = NotificationIconMonoNotificationReader.overrideMeta(FakeSbn("tag_a", null))
        assertNull(meta.first)
        assertEquals("tag_a", meta.second)
        assertNull(meta.third)
    }

    @Test
    fun emptyStringsAreTreatedAsAbsent() {
        val meta = NotificationIconMonoNotificationReader.overrideMeta(
            FakeSbn("", FakeNotification("", "")),
        )
        assertNull(meta.first)
        assertNull(meta.second)
        assertNull(meta.third)
    }

    @Test
    fun stringReaderIgnoresMissingMethodsAndEmptyResults() {
        assertNull(NotificationIconMonoNotificationReader.string(null, "getTag"))
        assertNull(NotificationIconMonoNotificationReader.string(TagOnly("tag_b"), "getChannelId"))
        assertEquals("tag_b", NotificationIconMonoNotificationReader.string(TagOnly("tag_b"), "getTag"))
        assertNull(NotificationIconMonoNotificationReader.string(TagOnly(""), "getTag"))
    }
}

// ==== 来源：hook/NotificationIconOverridesTest.kt ====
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
        // 拼多多：写死包名的描摹字形，不随应用图标/通知内容图标更新变化
        assertTrue(NotificationIconOverrides.isTracedGlyph("com.xunmeng.pinduoduo"))
        // 闲鱼：单色通知图标下半部分的鱼形（吉祥物本体）
        assertTrue(NotificationIconOverrides.isTracedGlyph("com.taobao.idlefish"))
        // Nano：logo 里那个斜切口的「R」
        assertTrue(NotificationIconOverrides.isTracedGlyph("com.nanocloud"))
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
                // 拼多多（写死手绘/描摹字形）
                "com.xunmeng.pinduoduo",
                // 闲鱼（单色图标下半部分的鱼形）
                "com.taobao.idlefish",
                // Nano（logo 里那个斜切口的「R」）
                "com.nanocloud",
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

    @Test
    fun idlefishGlyphTracesTheFishMascotOnly() {
        val data = NotificationIconOverrides.tracedGlyphData("com.taobao.idlefish")
        assertNotNull(data)
        // 环分隔符 | 可能紧贴坐标（如 3.30,20.77|7.59,10.69），与 [NotificationIconOverrides.traced] 的解析口径一致。
        val loops = data!!.replace(" M", "|M").split("|")
        // 鱼形 = 1 条外轮廓 + 2 颗眼球。眼睛的白区是通到背景的开口（不是闭合孔），
        // 所以只有 3 条环；背鳍尖角之间的缝隙同理由外轮廓直接绕开。
        assertEquals("鱼形应为 1 条外轮廓 + 2 颗眼球：" + loops.size, 3, loops.size)
        val tokenPattern = Regex("-?\\d+(?:\\.\\d+)?,-?\\d+(?:\\.\\d+)?")
        val points =
            loops.map { loop ->
                loop.trim().split(Regex("\\s+")).filter { t -> t.isNotEmpty() }.map { token ->
                    assertTrue("坐标 token 畸形（相邻段粘连？）：" + token, tokenPattern.matches(token))
                    val (xs, ys) = token.split(',')
                    xs.toFloat() to ys.toFloat()
                }
            }
        for (loop in points) {
            assertTrue("每条闭合环至少 3 个点：" + loop.size, loop.size >= 3)
            for ((x, y) in loop) {
                assertTrue("x 超出 24 网格：" + x, x in 0f..24f)
                assertTrue("y 超出 24 网格：" + y, y in 0f..24f)
            }
        }
        val tokens = points.fold(0) { acc, loop -> acc + loop.size }
        assertTrue("点数应控制在 160 以内（渲染开销）：" + tokens, tokens in 60..160)
        val all = points.flatten()
        val minX = all.minOf { it.first }
        val maxX = all.maxOf { it.first }
        val minY = all.minOf { it.second }
        val maxY = all.maxOf { it.second }
        val width = maxX - minX
        val height = maxY - minY
        // 源图鱼形主体 140×136 px，接近方形；横排两字是 1.98 的扁条，形态完全不同
        assertEquals(1.03f, width / height, 0.08f)
        assertTrue("鱼形应铺满画布宽度：" + width, width in 19.8f..22.6f)
        assertTrue("鱼形应铺满画布高度：" + height, height in 19.0f..22.4f)

        fun areaOf(loop: List<Pair<Float, Float>>): Float {
            var twice = 0f
            for (i in loop.indices) {
                val (x1, y1) = loop[i]
                val (x2, y2) = loop[(i + 1) % loop.size]
                twice += x1 * y2 - x2 * y1
            }
            return abs(twice) / 2f
        }

        // 单主体：最大的环（外轮廓）自己就横跨整个图形的左右沿，不再有「两字并排」的中缝
        val outline = points.maxByOrNull { areaOf(it) }!!
        assertEquals("外轮廓应到达图形左沿：" + minX, minX, outline.minOf { it.first }, 0.01f)
        assertEquals("外轮廓应到达图形右沿：" + maxX, maxX, outline.maxOf { it.first }, 0.01f)
        val eyeAreas = points.filter { it !== outline }.map { areaOf(it) }.sorted()
        assertEquals("除轮廓外应只剩两颗眼球：" + eyeAreas.size, 2, eyeAreas.size)
        assertTrue("眼球面积应约 2~3 格²：" + eyeAreas, eyeAreas.all { it in 1.5f..4.5f })

        fun ink(
            px: Float,
            py: Float,
        ): Boolean {
            var hit = false
            for (loop in points) {
                var j = loop.size - 1
                for (i in loop.indices) {
                    val (xi, yi) = loop[i]
                    val (xj, yj) = loop[j]
                    if ((yi > py) != (yj > py) && px < (xj - xi) * (py - yi) / (yj - yi) + xi) hit = !hit
                    j = i
                }
            }
            return hit
        }

        // 鱼身、尾巴、左侧胸鳍按实心处理（都是同一 tint 的墨迹）
        assertTrue("鱼身应填实", ink(10.5f, 17.5f))
        assertTrue("鱼身应填实", ink(4.5f, 14.5f))
        assertTrue("尾巴应填实", ink(20.5f, 10.5f))
        // 眼睛：眼白留空、眼球独立可见
        assertFalse("两眼之间的眼白不能填死", ink(11.5f, 9.2f))
        assertFalse("左眼白不能填死", ink(9.5f, 8.6f))
        assertTrue("左眼球应可见", ink(7.8f, 9.3f))
        assertTrue("右眼球应可见", ink(12.2f, 10.9f))
        // 背鳍尖角之间的缝隙
        assertFalse("背鳍尖角之间的缝隙不能填死", ink(12.5f, 6.5f))
        // 四角留白
        assertFalse("左上角留白", ink(1.5f, 1.5f))
        assertFalse("右上角留白", ink(22.5f, 2.5f))
        assertFalse("左下角留白", ink(2.5f, 21.5f))
    }

    @Test
    fun pinduoduoGlyphTracesFourCharacterLogoWithoutPromoBanner() {
        val data = NotificationIconOverrides.tracedGlyphData("com.xunmeng.pinduoduo")
        assertNotNull(data)
        // 环分隔符 | 可能与相邻坐标粘在一起（如 10.5|8.94），与 [NotificationIconOverrides.traced]
        // 的解析口径一致：先按 | 拆分环，再按空白拆坐标点。
        val loops = data!!.replace(" M", "|M").split("|")
        assertTrue("应描摹出多个连通环（4 字主体 + 内部镂空）：" + loops.size, loops.size >= 20)
        val tokens = loops.flatMap { it.trim().split(Regex("\\s+")).filter { t -> t.isNotEmpty() } }
        assertTrue("字形点数过多会导致渲染变慢：" + tokens.size, tokens.size in 100..260)
        val tokenPattern = Regex("-?\\d+(?:\\.\\d+)?,-?\\d+(?:\\.\\d+)?")
        var maxX = 0f
        var maxY = 0f
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        for (token in tokens) {
            assertTrue("坐标 token 畸形（相邻段粘连？）：" + token, tokenPattern.matches(token))
            val (xs, ys) = token.split(',')
            val x = xs.toFloat()
            val y = ys.toFloat()
            assertTrue("x 超出 24 网格：" + x, x in 0f..24f)
            assertTrue("y 超出 24 网格：" + y, y in 0f..24f)
            if (x > maxX) maxX = x
            if (y > maxY) maxY = y
            if (x < minX) minX = x
            if (y < minY) minY = y
        }
        // 「拼多多」四字标志（来自 ColorOS 单色图标的 alpha 掩码）：宽高比约 1.14，横向 4 字排开
        val width = maxX - minX
        val height = maxY - minY
        assertEquals(1.14f, width / height, 0.06f)
        assertTrue("字形宽度应约 12 格：$width", width in 11f..13f)
        assertTrue("字形高度应约 10.5 格：$height", height in 9.5f..11.5f)
        // 没有任何覆盖整幅的底板/横幅：最外圈坐标远离画布边缘
        assertTrue("顶部不应有底板/横幅：$minY", minY > 4f)
        assertTrue("底部不应有底板/横幅：$maxY", maxY < 20f)
    }

    @Test
    fun nanoGlyphTracesTheRMark() {
        val data = NotificationIconOverrides.tracedGlyphData("com.nanocloud")
        assertNotNull(data)
        // 环分隔符 | 可能紧贴坐标，与 [NotificationIconOverrides.traced] 的解析口径一致。
        val loops = data!!.replace(" M", "|M").split("|")
        // logo 的斜切口从左上切穿左柱、一路通到上半圈内部那块叶形「孔」，所以「孔」不是独立闭环：
        // 整个 R 只有 1 条外轮廓，斜切口是轮廓上的深凹口（靠外轮廓本身留白）。
        assertEquals("R 只有一条外轮廓（斜切口通到内部的「孔」）：" + loops.size, 1, loops.size)
        val tokenPattern = Regex("-?\\d+(?:\\.\\d+)?,-?\\d+(?:\\.\\d+)?")
        val points =
            loops[0].trim().split(Regex("\\s+")).filter { t -> t.isNotEmpty() }.map { token ->
                assertTrue("坐标 token 畸形（相邻段粘连？）：" + token, tokenPattern.matches(token))
                val (xs, ys) = token.split(',')
                val x = xs.toFloat()
                val y = ys.toFloat()
                assertTrue("x 超出 24 网格：" + x, x in 0f..24f)
                assertTrue("y 超出 24 网格：" + y, y in 0f..24f)
                x to y
            }
        assertTrue("点数应控制在 60..200（渲染开销）：" + points.size, points.size in 60..200)
        val minX = points.minOf { it.first }
        val maxX = points.maxOf { it.first }
        val minY = points.minOf { it.second }
        val maxY = points.maxOf { it.second }
        val width = maxX - minX
        val height = maxY - minY
        // 源图里的 R 是 683×736 px（宽高比 0.93）的竖长大字，不是方块也不是宽扁字形
        val ratio = width / height
        assertEquals(0.93f, ratio, 0.06f)
        assertTrue("宽高比应在 0.75..1.05：" + ratio, ratio in 0.75f..1.05f)
        assertTrue("R 应铺满 24 网格的高度：" + height, height in 20.5f..23.2f)
        assertTrue("R 宽度应约 20 格：" + width, width in 19.0f..22.5f)
        // 墨量：笔画面积 / 包围盒 ≈ 0.69（填成实心块会接近 1）
        var twiceArea = 0f
        for (i in points.indices) {
            val (x1, y1) = points[i]
            val (x2, y2) = points[(i + 1) % points.size]
            twiceArea += x1 * y2 - x2 * y1
        }
        val fill = abs(twiceArea) / 2f / (width * height)
        assertEquals(0.69f, fill, 0.06f)

        fun ink(
            px: Float,
            py: Float,
        ): Boolean {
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

        // 笔画：顶横（两段）、左柱下端、右下腿、上圈右侧、中横
        assertTrue("顶横应填实", ink(10.74f, 2.45f))
        assertTrue("顶横左段应填实", ink(8.35f, 2.45f))
        assertTrue("左柱下端应填实", ink(4.77f, 21.88f))
        assertTrue("右下腿应填实", ink(18.22f, 20.68f))
        assertTrue("上圈右侧应填实", ink(20.61f, 7.24f))
        assertTrue("中横应填实", ink(13.73f, 11.42f))
        // 镂空：斜切口、上半圈内部的叶形「孔」、左柱与右腿之间的空当、左上角留白
        assertFalse("斜切口不能填死", ink(6.26f, 7.83f))
        assertFalse("上半圈内部的「孔」不能填死", ink(13.73f, 6.63f))
        assertFalse("左柱与右下腿之间的空当不能填死", ink(11.34f, 19.19f))
        assertFalse("左上角留白", ink(2.67f, 1.25f))
    }
}

// ==== 来源：hook/StatusIconPanelScopeTest.kt ====
/**
 * 隐藏图标作用域回归：ColorOS 17 的分离式控制中心不应被当作收起态隐藏。
 *
 * 根因：控制中心比例回调 `updateQSExpandFraction` 在 ColorOS 17 为 3 参 (F,F,Z)，
 * 旧代码按 4 参 (F,F,F,Z) getMethod 直接失败；同时 PanelExpansionInteractor 只反映
 * 通知中心，控制中心展开时 isFullyCollapsed 仍为 true。
 */
class StatusIconPanelScopeTest {

    private class FakeHost {
        // ColorOS 17：控制中心比例回调（3 参）
        fun updateQSExpandFraction(fraction: Float, other: Float, flag: Boolean) {}

        // ColorOS 15/16：旧 4 参重载
        fun updateQSExpandFraction(fraction: Float, a: Float, b: Float, flag: Boolean) {}

        // 首参不是 Float：不应被匹配（避免误挂同名非比例方法）
        fun updateQSExpandFraction(value: Int) {}

        // 名字不同：不应被匹配
        fun updateQsOtherFraction(fraction: Float) {}
    }

    @Test
    fun `ColorOS 17 的三参控制中心比例回调能被找到`() {
        val methods = findQsFractionMethods(FakeHost::class.java)
        val signatures = methods.map { it.parameterTypes.size }.sorted()
        assertEquals(listOf(3, 4), signatures)
        assertTrue(methods.all { it.name == "updateQSExpandFraction" })
    }

    @Test
    fun `控制中心展开时交互对象仍报收起也要视为展开`() {
        // 通知中心交互对象报告 isFullyCollapsed=true，但控制中心比例已到 1
        assertTrue(
            StatusIconPanelPolicy.panelExpandedByInteractor(
                tracking = false,
                fullyCollapsed = true,
                hasFraction = true,
                fraction = 1f,
                threshold = 0.01f,
            ) == true,
        )
    }

    @Test
    fun `交互对象判定优先级与兜底`() {
        // 拖动中直接视为展开
        assertTrue(StatusIconPanelPolicy.panelExpandedByInteractor(true, true, true, 0f, 0.01f) == true)
        // 交互对象明确展开
        assertTrue(StatusIconPanelPolicy.panelExpandedByInteractor(false, false, true, 0f, 0.01f) == true)
        // 交互对象明确收起且比例为 0 → 收起
        assertFalse(StatusIconPanelPolicy.panelExpandedByInteractor(false, true, true, 0f, 0.01f) == true)
        // 比例为 0 且交互对象无结论 → 交由调用方兜底
        assertNull(StatusIconPanelPolicy.panelExpandedByInteractor(false, null, true, 0f, 0.01f))
        // 阈值边界：等于阈值不算展开，大于才算
        assertFalse(StatusIconPanelPolicy.panelExpandedByInteractor(false, true, true, 0.01f, 0.01f) == true)
        assertTrue(StatusIconPanelPolicy.panelExpandedByInteractor(false, true, true, 0.011f, 0.01f) == true)
        // 尚未收到过比例时不采信 fraction
        assertFalse(StatusIconPanelPolicy.panelExpandedByInteractor(false, true, false, 1f, 0.01f) == true)
    }
}
