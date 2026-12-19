package io.github.hoerire.free.bubble

import io.github.hoerire.free.logic.bubble.ClipboardKinds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.bubble.suggestion.ClipboardClassifier

/** 分享链接要能认到具体应用，而不是一律落到浏览器。 */
class ClipboardClassifierTest {
    private fun link(text: String): ClipboardClassifier.Result =
        ClipboardClassifier.classifyAll(text).first { it.kind == ClipboardClassifier.KIND_LINK }

    private fun shopping(text: String): ClipboardClassifier.Result =
        ClipboardClassifier.classifyAll(text).first { it.kind == ClipboardClassifier.KIND_SHOPPING }

    @Test
    fun shortDramaShareLinkMapsToHongguo() {
        // 红果短剧的分享短链：系统 App Link 没通过验证，只能靠域名表兜住。
        assertEquals(
            "com.phoenix.read",
            link("https://applink.changdunovel.com/abc123").appPackage,
        )
        assertEquals(
            "com.phoenix.read",
            link("https://novel8662.ugurl.cn/z/abc").appPackage,
        )
    }

    @Test
    fun realHongguoShareLinkWithQueryMapsToApp() {
        val url = "https://novelquickapp.com/hongguo/ug/pages/video-animation-share" +
            "?encrypt_did=MDIEDLbvm2c0Ybgdl1spiAQQjN%2FG9nhE4kvuT9yMvwj%2FbwQQb6v8vNh4ehc%2F" +
            "Cd7Xqytojg%3D%3D&video_id=7703520775487097880&vid=7703522365166062617&share_type=4"
        val result = ClipboardClassifier.classifyAll(url).first { it.kind == ClipboardClassifier.KIND_LINK }
        assertEquals("com.phoenix.read", result.appPackage)
    }

    @Test
    fun commonShareLinksMapToTheirApps() {
        assertEquals(
            "com.ss.android.ugc.aweme",
            link("7.88 复制打开抖音 https://v.douyin.com/iRNBho6/ xyz").appPackage,
        )
        assertEquals(
            "tv.danmaku.bili",
            link("https://b23.tv/AbCdEf").appPackage,
        )
        assertEquals(
            "com.smile.gifmaker",
            link("https://v.kuaishou.com/abc").appPackage,
        )
        assertEquals(
            "com.ss.android.ugc.aweme",
            link("https://www.iesdouyin.com/share/video/1").appPackage,
        )
    }

    @Test
    fun shoppingLinkKeepsKindAndApp() {
        val result = shopping("https://m.tb.cn/h.abc")
        assertEquals("com.taobao.taobao", result.appPackage)
        assertEquals(
            "com.xunmeng.pinduoduo",
            shopping("https://mobile.yangkeduo.com/goods.html?goods_id=1").appPackage,
        )
    }

    @Test
    fun unknownHostStaysGeneric() {
        assertNull(link("https://example.invalid/abc").appPackage)
    }

    @Test
    fun plainWordBecomesBrowserSearch() {
        val result = ClipboardClassifier.classifyAll("无线耳机").single()
        assertEquals(ClipboardClassifier.KIND_SEARCH, result.kind)
        assertEquals("无线耳机", result.value)
    }

    @Test
    fun shortPassageIsCollapsedForSearch() {
        val result = ClipboardClassifier.classifyAll("  明天   下午三点 开会\n记得带电脑 ").single()
        assertEquals(ClipboardClassifier.KIND_SEARCH, result.kind)
        assertEquals("明天 下午三点 开会 记得带电脑", result.value)
    }

    @Test
    fun actionableContentDoesNotAddSearch() {
        assertFalse(
            ClipboardClassifier.classifyAll("https://example.com/a")
                .any { it.kind == ClipboardClassifier.KIND_SEARCH },
        )
        assertFalse(
            ClipboardClassifier.classifyAll("13800138000")
                .any { it.kind == ClipboardClassifier.KIND_SEARCH },
        )
    }

    @Test
    fun meaninglessTextDoesNotBecomeSearch() {
        assertTrue(ClipboardClassifier.classifyAll("！！！").isEmpty())
        assertTrue(ClipboardClassifier.classifyAll("123456").isEmpty())
        assertTrue(ClipboardClassifier.classifyAll("😀😀").isEmpty())
    }

    @Test
    fun overlongTextIsNotSearch() {
        assertTrue(ClipboardClassifier.classifyAll("测".repeat(121)).isEmpty())
    }

    @Test
    fun multipleLinksBecomeSeparateSuggestions() {
        // 一次复制两三条链接，每条都要各自成为一条建议（用户实测的诉求）。
        val results = ClipboardClassifier.classifyAll(
            "看看这几个 https://b23.tv/AbCdEf 和 https://v.douyin.com/iRNBho6/ 还有 https://m.tb.cn/h.abc",
        )
        assertEquals(3, results.size)
        assertEquals(
            listOf(
                ClipboardClassifier.KIND_LINK,
                ClipboardClassifier.KIND_LINK,
                ClipboardClassifier.KIND_SHOPPING,
            ),
            results.map { it.kind },
        )
        assertEquals(
            listOf(
                "https://b23.tv/AbCdEf",
                "https://v.douyin.com/iRNBho6/",
                "https://m.tb.cn/h.abc",
            ),
            results.map { it.value },
        )
        assertEquals(
            listOf("tv.danmaku.bili", "com.ss.android.ugc.aweme", "com.taobao.taobao"),
            results.map { it.appPackage },
        )
    }

    @Test
    fun sameHostLinksStayDistinguishable() {
        // 同域的多条链接只有气泡正文里的路径能区分，正文不能退化成同一个域名。
        val results = ClipboardClassifier.classifyAll(
            "https://weibo.com/a1 https://weibo.com/b2",
        )
        assertEquals(2, results.size)
        assertEquals(listOf("weibo.com/a1", "weibo.com/b2"), results.map { it.display })
    }

    @Test
    fun repeatedLinkIsOnlySuggestedOnce() {
        val results = ClipboardClassifier.classifyAll(
            "https://b23.tv/AbCdEf https://b23.tv/AbCdEf",
        )
        assertEquals(1, results.size)
    }

    @Test
    fun linkSuggestionsAreCapped() {
        val text = (1..(ClipboardClassifier.MAX_RESULTS + 2))
            .joinToString(" ") { "https://example.com/" + it }
        val links = ClipboardClassifier.classifyAll(text).count {
            it.kind == ClipboardClassifier.KIND_LINK
        }
        assertEquals(ClipboardClassifier.MAX_RESULTS, links)
    }

    @Test
    fun deepLinksCarryTheirSchemeApp() {
        val coolapk = ClipboardClassifier.classifyAll("coolapk://feed/123")
            .first { it.kind == ClipboardClassifier.KIND_APP_LINK }
        assertEquals("com.coolapk.market", coolapk.appPackage)

        val taobao = ClipboardClassifier.classifyAll("tbopen://m.taobao.com/tbopen/index.html?a=1")
            .first { it.kind == ClipboardClassifier.KIND_APP_LINK }
        assertEquals("com.taobao.taobao", taobao.appPackage)
    }

    @Test
    fun entryKeepsCrossProcessKindValues() {
        // 类别数值经广播 extra 跨进程传递：入口常量与 logic/ClipboardKinds 的数值必须一致。
        assertEquals(ClipboardKinds.PHONE, ClipboardClassifier.KIND_PHONE)
        assertEquals(ClipboardKinds.EXPRESS, ClipboardClassifier.KIND_EXPRESS)
        assertEquals(ClipboardKinds.LINK, ClipboardClassifier.KIND_LINK)
        assertEquals(ClipboardKinds.SHOPPING, ClipboardClassifier.KIND_SHOPPING)
        assertEquals(ClipboardKinds.APP_LINK, ClipboardClassifier.KIND_APP_LINK)
        assertEquals(ClipboardKinds.ADDRESS, ClipboardClassifier.KIND_ADDRESS)
        assertEquals(ClipboardKinds.COORDINATES, ClipboardClassifier.KIND_COORDINATES)
        assertEquals(ClipboardKinds.SEARCH, ClipboardClassifier.KIND_SEARCH)
        assertEquals(ClipboardKinds.MAX_RESULTS, ClipboardClassifier.MAX_RESULTS)
        assertEquals("app_link", ClipboardClassifier.kindTag(ClipboardKinds.APP_LINK))
        assertEquals("example.com", ClipboardClassifier.hostOf("https://example.com/a"))
    }
}
