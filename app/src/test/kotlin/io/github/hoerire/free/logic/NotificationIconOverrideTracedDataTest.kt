package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.icon.NotificationIconOverrideGlyphData
import io.github.hoerire.free.logic.icon.NotificationIconOverrideTracedData
import io.github.hoerire.free.logic.icon.NotificationIconPackages

/** 通知图标描摹数据串的解析：环的分隔、两种数据格式、不成环的数据丢弃。 */
class NotificationIconOverrideTracedDataTest {

    private fun loops(data: String): List<List<Pair<Float, Float>>> =
        NotificationIconOverrideTracedData.loops(data)

    @Test
    fun parsesHandWrittenPairs() {
        val loops = loops("1,2 3,4 5,6|7,8 9,10 11,12")
        assertEquals(2, loops.size)
        assertEquals(listOf(1f to 2f, 3f to 4f, 5f to 6f), loops[0])
        assertEquals(listOf(7f to 8f, 9f to 10f, 11f to 12f), loops[1])
    }

    @Test
    fun parsesTracerOutputWithMoveToSeparators() {
        // 描摹工具输出 'M x,y L x,y … Z'：环由 ' M' 分隔，解析前归一成 '|'
        val loops = loops("M1,2L3,4L5,6Z M7,8L9,10L11,12Z")
        assertEquals(2, loops.size)
        assertEquals(listOf(1f to 2f, 3f to 4f, 5f to 6f), loops[0])
        assertEquals(listOf(7f to 8f, 9f to 10f, 11f to 12f), loops[1])
    }

    @Test
    fun separatorGluedToCoordinateStillSplitsLoops() {
        // 数据里 '|' 两侧可能没有空格（如 5,6|7,8）：先按 '|' 分环，再从每环里取坐标
        val loops = loops("1,2 3,4 5,6|7,8 9,10 11,12|13,14 15,16 17,18")
        assertEquals(3, loops.size)
        assertEquals(13f to 14f, loops[2][0])
    }

    @Test
    fun dropsLoopsWithFewerThanThreePoints() {
        val loops = loops("1,2 3,4|5,6 7,8 9,10|1,1 2,2")
        assertEquals(1, loops.size)
        assertEquals(listOf(5f to 6f, 7f to 8f, 9f to 10f), loops[0])
        assertEquals(emptyList<List<Pair<Float, Float>>>(), loops(""))
        assertEquals(0, loops("1,1 2,2").size)
    }

    @Test
    fun keepsNegativeAndDecimalCoordinates() {
        val loops = loops("-1.5,2.25 3,4.5 5,-6")
        assertEquals(1, loops.size)
        assertEquals(listOf(-1.5f to 2.25f, 3f to 4.5f, 5f to -6f), loops[0])
    }

    @Test
    fun everyRegisteredGlyphFormsRings() {
        // 环数是登记数据的回归值：中国电信与 Nano 是单环，支付宝 2 环，美团外卖 3 环，
        // FinShell 钱包 7 环，闲鱼 3 环（外轮廓 + 两颗眼球）
        val expectedLoops =
            mapOf(
                NotificationIconPackages.JD_PACKAGE to 5,
                NotificationIconPackages.MEITUAN_TAKEOUT_PACKAGE to 3,
                NotificationIconPackages.ALIPAY_PACKAGE to 2,
                NotificationIconPackages.CHINA_TELECOM_PACKAGE to 1,
                NotificationIconPackages.FINSHELL_WALLET_PACKAGE to 7,
                NotificationIconPackages.PINDUODUO_PACKAGE to 33,
                NotificationIconPackages.IDLEFISH_PACKAGE to 3,
                NotificationIconPackages.NANO_PACKAGE to 1,
            )
        assertEquals(expectedLoops.keys, NotificationIconOverrideGlyphData.TRACED_GLYPHS.keys)
        for ((pkg, data) in NotificationIconOverrideGlyphData.TRACED_GLYPHS) {
            val loops = loops(data)
            assertEquals("环数：" + pkg, expectedLoops.getValue(pkg), loops.size)
            for (loop in loops) {
                assertTrue("每条闭合环至少 3 个点：" + pkg, loop.size >= 3)
                for ((x, y) in loop) {
                    assertTrue("坐标应为有限值：" + pkg + " " + x + "," + y, x.isFinite() && y.isFinite())
                }
            }
        }
    }

    @Test
    fun documentedPointCountsStayStable() {
        // 中国电信 79 点、闲鱼 95 点、Nano 109 点：点数变化说明描摹数据被改动
        assertEquals(79, loops(NotificationIconOverrideGlyphData.TRACED_GLYPHS.getValue(NotificationIconPackages.CHINA_TELECOM_PACKAGE)).single().size)
        assertEquals(95, loops(NotificationIconOverrideGlyphData.TRACED_GLYPHS.getValue(NotificationIconPackages.IDLEFISH_PACKAGE)).sumOf { it.size })
        assertEquals(109, loops(NotificationIconOverrideGlyphData.TRACED_GLYPHS.getValue(NotificationIconPackages.NANO_PACKAGE)).single().size)
    }

    @Test
    fun twentyFourGridGlyphsStayInsideTheGrid() {
        // 京东、美团外卖、支付宝按源图像素描摹，坐标不落在 24 网格内；其余字形已换算到 24 网格
        val sourcePixelGlyphs =
            setOf(
                NotificationIconPackages.JD_PACKAGE,
                NotificationIconPackages.MEITUAN_TAKEOUT_PACKAGE,
                NotificationIconPackages.ALIPAY_PACKAGE,
            )
        for ((pkg, data) in NotificationIconOverrideGlyphData.TRACED_GLYPHS) {
            if (pkg in sourcePixelGlyphs) continue
            for ((x, y) in loops(data).flatten()) {
                assertTrue("x 超出 24 网格：" + pkg + " " + x, x in 0f..24f)
                assertTrue("y 超出 24 网格：" + pkg + " " + y, y in 0f..24f)
            }
        }
    }
}
