package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.bubble.ClipboardClassifyRules
import io.github.hoerire.free.logic.bubble.ClipboardKinds

/** 分类的先后顺序、早退条件与去重上限保持固定，气泡通知才按既有方式逐条给出剪贴板建议。 */
class ClipboardClassifyRulesTest {
    private fun kinds(text: String?): List<Int> =
        ClipboardClassifyRules.classifyAll(text).map { it.kind }

    @Test
    fun emptyTextGivesNothing() {
        assertTrue(ClipboardClassifyRules.classifyAll(null).isEmpty())
        assertTrue(ClipboardClassifyRules.classifyAll("").isEmpty())
        assertTrue(ClipboardClassifyRules.classifyAll(" \n ").isEmpty())
    }

    @Test
    fun textLongerThanLimitIsNotClassified() {
        val prefix = "https://example.com/"
        assertEquals(listOf(ClipboardKinds.LINK), kinds(prefix + "a".repeat(4096 - prefix.length)))
        assertTrue(
            ClipboardClassifyRules.classifyAll(prefix + "a".repeat(4097 - prefix.length)).isEmpty(),
        )
    }

    @Test
    fun placeCardKeepsCategoryOrder() {
        val text = "某餐厅 https://maps.example.com/p/1\n电话：0571-88888888\n地址：浙江省杭州市西湖区文三路138号"
        val results = ClipboardClassifyRules.classifyAll(text)
        assertEquals(
            listOf(ClipboardKinds.PHONE, ClipboardKinds.LINK, ClipboardKinds.ADDRESS),
            results.map { it.kind },
        )
        assertEquals(
            listOf("057188888888", "https://maps.example.com/p/1", "浙江省杭州市西湖区文三路138号"),
            results.map { it.value },
        )
        assertEquals(text, results[0].display)
        assertEquals("maps.example.com/p/1", results[1].display)
    }

    @Test
    fun deepLinkIsSkippedWhenAnHttpLinkExists() {
        val results =
            ClipboardClassifyRules.classifyAll("看这个 https://example.com/a 还有 snssdk1128://aweme/detail/123")
        assertEquals(listOf(ClipboardKinds.LINK), results.map { it.kind })
        assertEquals(listOf("https://example.com/a"), results.map { it.value })
    }

    @Test
    fun searchIsAddedOnlyWhenNothingElseMatches() {
        assertEquals(listOf(ClipboardKinds.SEARCH), kinds("无线耳机"))
        assertEquals(listOf(ClipboardKinds.LINK), kinds("https://example.com/a"))
        assertEquals(listOf(ClipboardKinds.PHONE), kinds("13800138000"))
    }

    @Test
    fun sameValueIsKeptOnceUnderTheEarlierCategory() {
        // 11 位数字同时符合电话号码与纯数字运单号：电话在前，同值的运单号不再重复给出。
        val results = ClipboardClassifyRules.classifyAll("13800138000")
        assertEquals(1, results.size)
        assertEquals(ClipboardKinds.PHONE, results.single().kind)
    }

    @Test
    fun resultsAreCappedAtMaxResults() {
        val text = (1..(ClipboardKinds.MAX_RESULTS + 2)).joinToString("\n") { "https://example.com/" + it }
        val results = ClipboardClassifyRules.classifyAll(text)
        assertEquals(ClipboardKinds.MAX_RESULTS, results.size)
        assertEquals(
            listOf("https://example.com/1", "https://example.com/2"),
            results.take(2).map { it.value },
        )
    }

    @Test
    fun xianyuShareTextRoutesTaobaoFamilyLinkToIdlefish() {
        val xianyu = ClipboardClassifyRules.classifyAll("闲鱼 https://m.tb.cn/h.abc").single()
        assertEquals(ClipboardKinds.SHOPPING, xianyu.kind)
        assertEquals("com.taobao.idlefish", xianyu.appPackage)

        val taobao = ClipboardClassifyRules.classifyAll("https://m.tb.cn/h.abc").single()
        assertEquals(ClipboardKinds.SHOPPING, taobao.kind)
        assertEquals("com.taobao.taobao", taobao.appPackage)
    }

    @Test
    fun nonLinkDisplayIsTheTruncatedOriginalText() {
        val text = "备注" + "x".repeat(200) + " 快递 SF1234567890123"
        val express = ClipboardClassifyRules.classifyAll(text).single()
        assertEquals(ClipboardKinds.EXPRESS, express.kind)
        assertEquals("SF1234567890123", express.value)
        assertEquals(140, express.display.length)
        assertEquals(text.substring(0, 140), express.display)
    }

    @Test
    fun singleCategoryTextsAreRecognized() {
        assertEquals(listOf(ClipboardKinds.COORDINATES), kinds("116.481028,39.989643"))
        assertEquals(listOf(ClipboardKinds.ADDRESS), kinds("浙江省杭州市西湖区文三路138号"))
        assertEquals(listOf(ClipboardKinds.EXPRESS), kinds("顺丰快递 SF1234567890123"))
        assertEquals(listOf(ClipboardKinds.PHONE), kinds("店铺\n电话：13800138000"))
        assertEquals(listOf(ClipboardKinds.APP_LINK), kinds("coolapk://feed/123"))
        assertEquals(
            "com.coolapk.market",
            ClipboardClassifyRules.classifyAll("coolapk://feed/123").single().appPackage,
        )
    }
}
