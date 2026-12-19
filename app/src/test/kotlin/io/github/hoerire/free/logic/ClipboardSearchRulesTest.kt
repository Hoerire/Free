package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import io.github.hoerire.free.logic.bubble.ClipboardSearchRules

/** 普通文字搜索的范围保持不变：一个词或一小段话可搜，口令样式的片段与无意义文本不产生建议。 */
class ClipboardSearchRulesTest {
    @Test
    fun wordsAndShortPassagesBecomeSearchQueries() {
        assertEquals("无线耳机", ClipboardSearchRules.searchQuery("无线耳机"))
        assertEquals("测", ClipboardSearchRules.searchQuery("测"))
        assertEquals(
            "明天 下午三点 开会 记得带电脑",
            ClipboardSearchRules.searchQuery("  明天   下午三点 开会\n记得带电脑 "),
        )
        assertEquals("明天 下午三点 开会", ClipboardSearchRules.searchQuery("明天\u3000下午三点 开会"))
    }

    @Test
    fun textWithoutLettersOrHanIsRejected() {
        assertNull(ClipboardSearchRules.searchQuery(null))
        assertNull(ClipboardSearchRules.searchQuery("   "))
        assertNull(ClipboardSearchRules.searchQuery("123456"))
        assertNull(ClipboardSearchRules.searchQuery("！！！"))
        assertNull(ClipboardSearchRules.searchQuery("😀😀"))
    }

    @Test
    fun overlongTextIsRejected() {
        assertNull(ClipboardSearchRules.searchQuery("测".repeat(121)))
        assertEquals("测".repeat(120), ClipboardSearchRules.searchQuery("测".repeat(120)))
    }

    @Test
    fun longUnbrokenNonHanTokenIsRejected() {
        // 较长、无空格且不含汉字的片段更像口令、密钥或哈希，不作为搜索建议。
        assertNull(ClipboardSearchRules.searchQuery("a".repeat(41)))
        assertEquals("a".repeat(40), ClipboardSearchRules.searchQuery("a".repeat(40)))
        val passage = "a".repeat(60) + " " + "b"
        assertEquals(passage, ClipboardSearchRules.searchQuery(passage))
        assertEquals("测".repeat(60), ClipboardSearchRules.searchQuery("测".repeat(60)))
    }
}
