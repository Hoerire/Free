package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.bubble.ClipboardKinds
import io.github.hoerire.free.logic.bubble.ClipboardLinkApps
import io.github.hoerire.free.logic.bubble.ClipboardLinkRules

/** 链接的提取、正文与归属应用保持不变，分享链接继续落到对应应用而不是浏览器。 */
class ClipboardLinkRulesTest {
    @Test
    fun firstUrlIgnoresSurroundingShareText() {
        assertEquals(
            "https://v.douyin.com/iRNBho6/",
            ClipboardLinkRules.firstUrl("7.88 复制打开抖音 https://v.douyin.com/iRNBho6/ xyz"),
        )
        assertEquals("https://example.com/a", ClipboardLinkRules.firstUrl("看这个 https://example.com/a。还有"))
        assertEquals("https://example.com/a", ClipboardLinkRules.firstUrl("https://example.com/a."))
    }

    @Test
    fun bareHostBecomesHttpsLink() {
        assertEquals("https://example.com", ClipboardLinkRules.firstUrl("example.com"))
        assertEquals("https://example.com/path?q=1", ClipboardLinkRules.firstUrl("example.com/path?q=1"))
        assertEquals("https://example.com", ClipboardLinkRules.allUrls("example.com").single())
        assertNull(ClipboardLinkRules.firstUrl("localhost"))
        assertNull(ClipboardLinkRules.firstUrl("没有链接"))
        assertNull(ClipboardLinkRules.firstUrl(null))
        assertTrue(ClipboardLinkRules.allUrls("没有链接").isEmpty())
    }

    @Test
    fun allUrlsKeepsOrderAndDropsRepeats() {
        assertEquals(
            listOf("https://b23.tv/AbCdEf", "https://v.douyin.com/iRNBho6/"),
            ClipboardLinkRules.allUrls(
                "https://b23.tv/AbCdEf https://b23.tv/AbCdEf https://v.douyin.com/iRNBho6/",
            ),
        )
        val many =
            (1..(ClipboardKinds.MAX_RESULTS + 2)).joinToString(" ") { "https://example.com/" + it }
        assertEquals(ClipboardKinds.MAX_RESULTS, ClipboardLinkRules.allUrls(many).size)
    }

    @Test
    fun linkDisplayKeepsPathAndTruncates() {
        assertEquals("weibo.com/a1", ClipboardLinkRules.linkDisplay("https://weibo.com/a1"))
        val display = ClipboardLinkRules.linkDisplay("https://example.com/" + "a".repeat(100))
        assertEquals(64, display.length)
        assertEquals("example.com/" + "a".repeat(51) + "…", display)
    }

    @Test
    fun deepLinkRequiresNonHttpSchemeAndPayload() {
        assertEquals("coolapk://feed/123", ClipboardLinkRules.deepLink("coolapk://feed/123"))
        assertNull(ClipboardLinkRules.deepLink("https://example.com/a"))
        assertNull(ClipboardLinkRules.deepLink("ab://x"))
        assertNull(ClipboardLinkRules.deepLink("看这个 coolapk://feed/123"))
        assertNull(ClipboardLinkRules.deepLink(null))
    }

    @Test
    fun hostOfNormalizesTheHost() {
        assertEquals("example.com", ClipboardLinkRules.hostOf("https://User@Example.COM:8080/path?q=1#frag"))
        assertEquals("example.com", ClipboardLinkRules.hostOf("example.com/a"))
        assertNull(ClipboardLinkRules.hostOf("https://"))
        assertNull(ClipboardLinkRules.hostOf(null))
    }

    @Test
    fun stripUrlsLeavesTheRestOfTheText() {
        assertEquals(
            "某餐厅  \n电话：0571-88888888",
            ClipboardLinkRules.stripUrls("某餐厅 https://maps.example.com/p/1\n电话：0571-88888888"),
        )
    }

    @Test
    fun shareHostsMapToTheirApps() {
        assertEquals(
            "com.phoenix.read",
            ClipboardLinkApps.appPackageForUrl("https://applink.changdunovel.com/abc123"),
        )
        assertEquals(
            "com.ss.android.ugc.aweme",
            ClipboardLinkApps.appPackageForUrl("7.88 复制打开抖音 https://v.douyin.com/iRNBho6/ xyz"),
        )
        assertNull(ClipboardLinkApps.appPackageForUrl("https://example.invalid/abc"))
        assertNull(ClipboardLinkApps.appPackageForUrl(null))
    }

    @Test
    fun shoppingAndTaobaoFamilyHosts() {
        assertTrue(ClipboardLinkApps.isShoppingUrl("https://mobile.yangkeduo.com/goods.html?goods_id=1"))
        assertTrue(ClipboardLinkApps.isShoppingUrl("https://m.tb.cn/h.abc"))
        assertFalse(ClipboardLinkApps.isShoppingUrl("https://notjd.com"))
        assertTrue(ClipboardLinkApps.isTaobaoFamilyHost("https://m.tb.cn/h.abc"))
        assertFalse(ClipboardLinkApps.isTaobaoFamilyHost("https://www.tmall.hk/x"))
        assertFalse(ClipboardLinkApps.isTaobaoFamilyHost(null))
    }

    @Test
    fun schemesMapToTheirApps() {
        assertEquals("com.coolapk.market", ClipboardLinkApps.appPackageForScheme("coolapk://feed/123"))
        assertEquals(
            "com.taobao.taobao",
            ClipboardLinkApps.appPackageForScheme("tbopen://m.taobao.com/tbopen/index.html?a=1"),
        )
        assertNull(ClipboardLinkApps.appPackageForScheme("geo:37.4,122.1"))
        assertNull(ClipboardLinkApps.appPackageForScheme("unknown://abc"))
        assertNull(ClipboardLinkApps.appPackageForScheme(null))
    }

    @Test
    fun xianyuMarkerIsCaseInsensitive() {
        assertTrue(ClipboardLinkApps.isXianyuShare("【闲鱼】https://m.tb.cn/h.abc"))
        assertTrue(ClipboardLinkApps.isXianyuShare("Goofish share"))
        assertFalse(ClipboardLinkApps.isXianyuShare("https://m.tb.cn/h.abc"))
    }
}
