package io.github.hoerire.free.bubble.suggestion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.bubble.suggestion.ClipboardClassifier
import io.github.hoerire.free.bubble.suggestion.PreSleepKeepAwakeController
import io.github.hoerire.free.logic.bubble.ClipboardKinds

// ==== 来源：bubble/ClipboardClassifierTest.kt ====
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

// ==== 来源：bubble/PreSleepKeepAwakeCooldownTest.kt ====
/**
 * 常亮建议冷却/划掉复位的纯逻辑单测（无 Android 依赖）。
 *
 * 回归场景：用户划掉常亮建议后，下一轮变暗必须能再弹；
 * 同一轮变暗内不重弹，未划掉（视频抖动）时冷却照旧。
 */
class PreSleepKeepAwakeCooldownTest {
    @Test
    fun swipePendingResetsCooldownAtEpisodeStart() {
        assertEquals(0L, PreSleepKeepAwakeController.cooldownAtEpisodeStart(123_456L, true))
    }

    @Test
    fun withoutSwipeCooldownSurvivesEpisodeStart() {
        // 视频播放的瞬时 DIMMED 抖动没有划掉：不能每轮误弹。
        assertEquals(123_456L, PreSleepKeepAwakeController.cooldownAtEpisodeStart(123_456L, false))
    }

    @Test
    fun cooldownBlocksUntilIntervalElapses() {
        val t0 = 1_000_000L
        val cooldown = PreSleepKeepAwakeController.SUGGESTION_COOLDOWN_MS
        assertFalse(PreSleepKeepAwakeController.suggestionAllowed(false, t0, t0 + cooldown - 1))
        assertTrue(PreSleepKeepAwakeController.suggestionAllowed(false, t0, t0 + cooldown))
    }

    @Test
    fun consumedBlocksEvenWithoutCooldown() {
        // 点中之后「本轮已使用」优先于冷却。
        assertFalse(PreSleepKeepAwakeController.suggestionAllowed(true, 0L, 10_000_000L))
    }

    @Test
    fun swipeThenNextEpisodeSuggestsAgainWithinCooldown() {
        // 完整序列：首弹 → 划掉 → 同轮不重弹 → 新轮起点解除冷却 → 冷却期内再弹。
        val cooldown = PreSleepKeepAwakeController.SUGGESTION_COOLDOWN_MS
        var lastSuggestionAt = 0L
        var resetPending = false
        val t0 = 1_000_000L
        // 首轮变暗：冷却为空，弹出并记录时刻。
        assertTrue(PreSleepKeepAwakeController.suggestionAllowed(false, lastSuggestionAt, t0))
        lastSuggestionAt = t0
        // 用户划掉：置一次性复位旗标。
        resetPending = true
        // 同一轮变暗仍在继续（15 秒后）：冷却照旧拦截。
        assertFalse(PreSleepKeepAwakeController.suggestionAllowed(false, lastSuggestionAt, t0 + 15_000L))
        // 划掉触摸回亮、变暗结束；下一轮变暗起点（20 秒后，仍在冷却窗内）。
        lastSuggestionAt = PreSleepKeepAwakeController.cooldownAtEpisodeStart(lastSuggestionAt, resetPending)
        resetPending = false
        val t1 = t0 + 20_000L
        assertTrue(t1 - t0 < cooldown)
        assertTrue(PreSleepKeepAwakeController.suggestionAllowed(false, lastSuggestionAt, t1))
        lastSuggestionAt = t1
        // 再一轮变暗但没有划掉：冷却保留，不弹（防抖）。
        lastSuggestionAt = PreSleepKeepAwakeController.cooldownAtEpisodeStart(lastSuggestionAt, resetPending)
        assertEquals(t1, lastSuggestionAt)
        assertFalse(PreSleepKeepAwakeController.suggestionAllowed(false, lastSuggestionAt, t1 + 30_000L))
    }

    @Test
    fun resetIsOneShot() {
        // 复位旗标在轮起点即被消费：没有再次划掉，后续轮起点不再清零冷却。
        var last = 5_000_000L
        var pending = true
        last = PreSleepKeepAwakeController.cooldownAtEpisodeStart(last, pending)
        pending = false
        assertEquals(0L, last)
        last = 7_000_000L // 假设再次弹出
        last = PreSleepKeepAwakeController.cooldownAtEpisodeStart(last, pending)
        assertEquals(7_000_000L, last)
    }

    @Test
    fun screenOffResetAllowsSuggestionImmediatelyOnNextEpisode() {
        // SCREEN_OFF 处理器复位 consumedThisProcess / lastSuggestionAt / armedSince /
        // resetCooldownOnNextEpisode：灭屏后再点亮、下一轮变暗应立刻允许弹建议，
        // 不受上一轮 10 分钟冷却或「已使用」标记影响。
        val now = 10_000_000L
        val justSuggested = now - 1_000L
        assertFalse(PreSleepKeepAwakeController.suggestionAllowed(false, justSuggested, now))
        assertFalse(PreSleepKeepAwakeController.suggestionAllowed(true, 0L, now))
        // 灭屏复位后的纯判定状态：lastSuggestionAt=0、consumed=false、resetPending=false
        val afterScreenOff = PreSleepKeepAwakeController.cooldownAtEpisodeStart(0L, false)
        assertEquals(0L, afterScreenOff)
        assertTrue(PreSleepKeepAwakeController.suggestionAllowed(false, afterScreenOff, now))
    }
}
