package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.bubble.ImmediateSuggestionClipItem
import io.github.hoerire.free.logic.bubble.ImmediateSuggestionClipboardRules

/** 「复制内容」建议纯判定的单测：整批签名、建议编号、正文与标题、链接打开目标的优先级。 */
class ImmediateSuggestionClipboardRulesTest {
    private val kindTag: (Int) -> String = { kind ->
        when (kind) {
            1 -> "phone"
            3 -> "link"
            4 -> "shopping"
            else -> "other"
        }
    }

    // ---- 整批签名 ----

    @Test
    fun signatureJoinsNonEmptyItems() {
        val items =
            listOf(
                ImmediateSuggestionClipItem(3, "https://a.com"),
                ImmediateSuggestionClipItem(9, ""),
                ImmediateSuggestionClipItem(1, "13800138000"),
            )
        assertEquals("3=https://a.com;1=13800138000", ImmediateSuggestionClipboardRules.signatureOf(items))
    }

    @Test
    fun signatureOfEmptyBatchIsEmpty() {
        assertEquals("", ImmediateSuggestionClipboardRules.signatureOf(emptyList()))
    }

    @Test
    fun signatureDistinguishesBatchOrder() {
        val first = listOf(ImmediateSuggestionClipItem(3, "https://a.com"), ImmediateSuggestionClipItem(3, "https://b.com"))
        val second = listOf(ImmediateSuggestionClipItem(3, "https://b.com"), ImmediateSuggestionClipItem(3, "https://a.com"))
        assertFalse(
            ImmediateSuggestionClipboardRules.signatureOf(first) == ImmediateSuggestionClipboardRules.signatureOf(second),
        )
    }

    // ---- 建议编号 ----

    @Test
    fun singleOccurrenceKindHasPlainId() {
        val ids = ImmediateSuggestionClipboardRules.suggestionIds(listOf(ImmediateSuggestionClipItem(3, "a")), kindTag)
        assertEquals(listOf("clipboard:link"), ids)
    }

    @Test
    fun repeatedKindIsNumberedInOrder() {
        val items = listOf(ImmediateSuggestionClipItem(3, "a"), ImmediateSuggestionClipItem(3, "b"), ImmediateSuggestionClipItem(3, "c"))
        val ids = ImmediateSuggestionClipboardRules.suggestionIds(items, kindTag)
        assertEquals(listOf("clipboard:link:1", "clipboard:link:2", "clipboard:link:3"), ids)
    }

    @Test
    fun mixedKindsNumberOnlyRepeatedOnes() {
        val items =
            listOf(
                ImmediateSuggestionClipItem(3, "a"),
                ImmediateSuggestionClipItem(4, "b"),
                ImmediateSuggestionClipItem(3, "c"),
            )
        val ids = ImmediateSuggestionClipboardRules.suggestionIds(items, kindTag)
        assertEquals(listOf("clipboard:link:1", "clipboard:shopping", "clipboard:link:2"), ids)
    }

    // ---- 正文与标题 ----

    @Test
    fun searchBodyTruncatesAfterFortyChars() {
        assertEquals("a".repeat(40), ImmediateSuggestionClipboardRules.searchBody("a".repeat(40)))
        assertEquals("b".repeat(40) + "…", ImmediateSuggestionClipboardRules.searchBody("b".repeat(41)))
        assertEquals("关键词", ImmediateSuggestionClipboardRules.searchBody("关键词"))
    }

    @Test
    fun linkBodyPrefersDisplayThenHostThenValue() {
        assertEquals("分享文本", ImmediateSuggestionClipboardRules.linkBody("分享文本", "a.com", "https://a.com/x"))
        assertEquals("a.com", ImmediateSuggestionClipboardRules.linkBody("", "a.com", "https://a.com/x"))
        assertEquals("https://a.com/x", ImmediateSuggestionClipboardRules.linkBody("", null, "https://a.com/x"))
        assertEquals("https://a.com/x", ImmediateSuggestionClipboardRules.linkBody("", "", "https://a.com/x"))
    }

    @Test
    fun openAppTitleWrapsLabel() {
        assertEquals("用淘宝打开", ImmediateSuggestionClipboardRules.openAppTitle("淘宝"))
    }

    @Test
    fun browserFallbackTitleNamesBrowserWhenAvailable() {
        var labelReads = 0
        val title =
            ImmediateSuggestionClipboardRules.browserFallbackTitle(shopping = true) {
                labelReads++
                "Chrome"
            }
        assertEquals("用Chrome打开", title)
        assertEquals(1, labelReads)
    }

    @Test
    fun browserFallbackTitleFallsBackByKind() {
        assertEquals("打开购物链接", ImmediateSuggestionClipboardRules.browserFallbackTitle(shopping = true) { null })
        assertEquals("打开链接", ImmediateSuggestionClipboardRules.browserFallbackTitle(shopping = false) { null })
    }

    @Test
    fun appLinkHostAddsPrefixOnlyOnce() {
        assertEquals("applink.example.com", ImmediateSuggestionClipboardRules.appLinkHost("example.com"))
        assertNull(ImmediateSuggestionClipboardRules.appLinkHost("applink.example.com"))
        assertNull(ImmediateSuggestionClipboardRules.appLinkHost(null))
    }

    @Test
    fun browserPackageNameRecognition() {
        assertTrue(ImmediateSuggestionClipboardRules.isBrowserPackageName("com.android.browser"))
        assertTrue(ImmediateSuggestionClipboardRules.isBrowserPackageName("com.android.chrome"))
        assertTrue(ImmediateSuggestionClipboardRules.isBrowserPackageName("mark.via"))
        assertTrue(ImmediateSuggestionClipboardRules.isBrowserPackageName("com.UCMobile"))
        assertTrue(ImmediateSuggestionClipboardRules.isBrowserPackageName("com.quark.browser"))
        assertFalse(ImmediateSuggestionClipboardRules.isBrowserPackageName("com.taobao.idlefish"))
        assertFalse(ImmediateSuggestionClipboardRules.isBrowserPackageName("com.miui.home"))
    }

    // ---- 链接打开目标的优先级 ----

    @Test
    fun linkTargetPrefersAppHandlingOriginalLink() {
        var appLinkReads = 0
        var browserReads = 0
        val target =
            ImmediateSuggestionClipboardRules.linkTarget(
                appPackage = "com.example.app",
                isInstalled = { true },
                resolveInApp = { "original" },
                resolveAppLinkInApp = { appLinkReads++; null },
                firstNonBrowser = { browserReads++; null },
            )
        assertEquals("original", target)
        assertEquals(0, appLinkReads)
        assertEquals(0, browserReads)
    }

    @Test
    fun linkTargetTriesAppLinkDomainNext() {
        val target =
            ImmediateSuggestionClipboardRules.linkTarget(
                appPackage = "com.example.app",
                isInstalled = { true },
                resolveInApp = { null },
                resolveAppLinkInApp = { "applink" },
                firstNonBrowser = { "browser-only" },
            )
        assertEquals("applink", target)
    }

    @Test
    fun linkTargetFallsBackToFirstNonBrowser() {
        var installReads = 0
        val target =
            ImmediateSuggestionClipboardRules.linkTarget(
                appPackage = "com.example.app",
                isInstalled = { installReads++; true },
                resolveInApp = { null },
                resolveAppLinkInApp = { null },
                firstNonBrowser = { "first-non-browser" },
            )
        assertEquals("first-non-browser", target)
        assertEquals(1, installReads)
    }

    @Test
    fun linkTargetSkipsAppLayersWhenAppMissingOrNotInstalled() {
        var appReads = 0
        val withoutPackage =
            ImmediateSuggestionClipboardRules.linkTarget<String>(
                appPackage = null,
                isInstalled = { true },
                resolveInApp = { appReads++; "original" },
                resolveAppLinkInApp = { appReads++; "applink" },
                firstNonBrowser = { "first-non-browser" },
            )
        val notInstalled =
            ImmediateSuggestionClipboardRules.linkTarget<String>(
                appPackage = "com.example.app",
                isInstalled = { false },
                resolveInApp = { appReads++; "original" },
                resolveAppLinkInApp = { appReads++; "applink" },
                firstNonBrowser = { "first-non-browser" },
            )
        assertEquals("first-non-browser", withoutPackage)
        assertEquals("first-non-browser", notInstalled)
        assertEquals(0, appReads)
    }

    @Test
    fun linkTargetReturnsNullWhenNothingHandlesLink() {
        val target =
            ImmediateSuggestionClipboardRules.linkTarget<String>(
                appPackage = "com.example.app",
                isInstalled = { true },
                resolveInApp = { null },
                resolveAppLinkInApp = { null },
                firstNonBrowser = { null },
            )
        assertNull(target)
    }
}
