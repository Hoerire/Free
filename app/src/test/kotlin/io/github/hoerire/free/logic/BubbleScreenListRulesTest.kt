package io.github.hoerire.free.logic

import io.github.hoerire.free.config.KnownPackages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 测试用候选：只带规则读取的字段，不依赖图标位图。 */
private data class Candidate(
    val pkg: String,
    val title: String,
    val user: Int = 0,
)

class BubbleScreenListRulesTest {
    private val pkg: (Candidate) -> String = Candidate::pkg
    private val title: (Candidate) -> String = Candidate::title
    private val user: (Candidate) -> Int = Candidate::user
    private val key: (Candidate) -> String = { "${it.pkg}#${it.user}" }

    private fun cloneCandidates(clones: List<Candidate>, query: String): List<Candidate> =
        BubbleScreenListRules.cloneCandidates(
            clones,
            query,
            packageName = pkg,
            label = title,
            userId = user,
        )

    @Test
    fun modulePackageIsThePackageExcludedFromCandidates() {
        assertEquals("io.github.hoerire.free", KnownPackages.MODULE)
    }

    @Test
    fun mainCandidatesDropModuleItself() {
        val module = Candidate(KnownPackages.MODULE, "Free")
        val other = Candidate("com.example.chat", "Chat")
        assertEquals(
            listOf(other),
            BubbleScreenListRules.mainCandidates(listOf(module, other), "", pkg, title),
        )
    }

    @Test
    fun blankQueryKeepsEveryCandidate() {
        val b = Candidate("com.b", "B")
        val a = Candidate("com.a", "A")
        assertEquals(listOf(a, b), BubbleScreenListRules.mainCandidates(listOf(b, a), "", pkg, title))
        assertEquals(listOf(a, b), BubbleScreenListRules.mainCandidates(listOf(b, a), "   ", pkg, title))

        val cloneB = Candidate("com.b", "B", 2)
        val cloneA = Candidate("com.a", "A", 1)
        assertEquals(listOf(cloneA, cloneB), cloneCandidates(listOf(cloneB, cloneA), ""))
        assertEquals(listOf(cloneA, cloneB), cloneCandidates(listOf(cloneB, cloneA), "   "))
    }

    @Test
    fun queryMatchesTitleOrPackageIgnoringCase() {
        val weChat = Candidate("com.tencent.mm", "WeChat")
        val reader = Candidate("com.example.reader", "Reader")
        val mail = Candidate("com.example.mail", "Mail")
        val apps = listOf(weChat, reader, mail)

        assertEquals(listOf(weChat), BubbleScreenListRules.mainCandidates(apps, "wechat", pkg, title))
        assertEquals(listOf(weChat), BubbleScreenListRules.mainCandidates(apps, "TENCENT", pkg, title))
        // 命中多条时仍按名称排序：Mail 排在 Reader 之前。
        assertEquals(
            listOf(mail, reader),
            BubbleScreenListRules.mainCandidates(apps, "com.example", pkg, title),
        )
        assertEquals(
            emptyList<Candidate>(),
            BubbleScreenListRules.mainCandidates(apps, "missing", pkg, title),
        )
    }

    @Test
    fun mainCandidatesSortByTitleAndKeepInputOrderForEqualTitles() {
        val zed = Candidate("com.z", "Zed")
        val alphaSecond = Candidate("com.a2", "Alpha")
        val mike = Candidate("com.m", "Mike")
        val alphaFirst = Candidate("com.a1", "Alpha")

        assertEquals(
            listOf(alphaSecond, alphaFirst, mike, zed),
            BubbleScreenListRules.mainCandidates(listOf(zed, alphaSecond, mike, alphaFirst), "", pkg, title),
        )
    }

    @Test
    fun cloneCandidatesMatchLabelOrPackageIgnoringCase() {
        val weChat = Candidate("com.tencent.mm", "微信", 10)
        val reader = Candidate("com.example.reader", "Reader", 11)
        val clones = listOf(weChat, reader)

        assertEquals(listOf(weChat), cloneCandidates(clones, "微信"))
        assertEquals(listOf(weChat), cloneCandidates(clones, "Tencent"))
        assertEquals(listOf(reader), cloneCandidates(clones, "reader"))
        assertEquals(emptyList<Candidate>(), cloneCandidates(clones, "missing"))
    }

    @Test
    fun cloneCandidatesSortByLabelThenUser() {
        val late = Candidate("com.a", "Same", 999)
        val beta = Candidate("com.b", "Beta", 5)
        val early = Candidate("com.a", "Same", 10)

        assertEquals(listOf(beta, early, late), cloneCandidates(listOf(late, beta, early), ""))
    }

    @Test
    fun cloneIndexNumbersEachPackageFromOneInUserOrder() {
        val late = Candidate("com.a", "A", 999)
        val other = Candidate("com.b", "B", 5)
        val early = Candidate("com.a", "A", 10)

        assertEquals(
            mapOf("com.a#10" to 1, "com.a#999" to 2, "com.b#5" to 1),
            BubbleScreenListRules.cloneIndexByKey(listOf(late, other, early), pkg, user, key),
        )
        assertEquals(
            emptyMap<String, Int>(),
            BubbleScreenListRules.cloneIndexByKey(emptyList(), pkg, user, key),
        )
    }

    @Test
    fun appListGroupIsEditableOnlyWhenTakeoverIsEnabled() {
        assertTrue(
            BubbleScreenListRules.appListGroupEditable(editable = true, takeoverEnabled = true),
        )
        assertFalse(
            BubbleScreenListRules.appListGroupEditable(editable = true, takeoverEnabled = false),
        )
    }

    @Test
    fun appListGroupIsNotEditableWhenSettingsAreNotEditable() {
        assertFalse(
            BubbleScreenListRules.appListGroupEditable(editable = false, takeoverEnabled = true),
        )
        assertFalse(
            BubbleScreenListRules.appListGroupEditable(editable = false, takeoverEnabled = false),
        )
    }
}
