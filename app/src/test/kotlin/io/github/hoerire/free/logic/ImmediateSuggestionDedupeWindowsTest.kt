package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.bubble.ImmediateSuggestionFileSaveDedupe
import io.github.hoerire.free.logic.bubble.ImmediateSuggestionClipboardDedupe

/**
 * 即时建议去重窗口的单测：文件保存按路径去重，复制内容按整批签名去重。
 * 时钟由测试注入，窗口边界按 [ImmediateSuggestionClipboardDedupe] 的 2.5 秒取值核对。
 */
class ImmediateSuggestionDedupeWindowsTest {
    private var now = 0L
    private var clockReads = 0L
    private val clock = { clockReads++; now }

    // ---- 文件保存 ----

    @Test
    fun savedFileAcceptsFirstArrival() {
        val dedupe = ImmediateSuggestionFileSaveDedupe(clock)
        assertTrue(dedupe.accepts("/storage/emulated/0/a.pdf"))
    }

    @Test
    fun savedFileRejectsSamePathInsideWindow() {
        val dedupe = ImmediateSuggestionFileSaveDedupe(clock)
        dedupe.accepts("/storage/emulated/0/a.pdf")
        now = 2_499L
        assertFalse(dedupe.accepts("/storage/emulated/0/a.pdf"))
    }

    @Test
    fun savedFileAcceptsSamePathAtWindowEnd() {
        val dedupe = ImmediateSuggestionFileSaveDedupe(clock)
        dedupe.accepts("/storage/emulated/0/a.pdf")
        now = 2_500L
        assertTrue(dedupe.accepts("/storage/emulated/0/a.pdf"))
    }

    @Test
    fun savedFileAcceptsDifferentPathImmediately() {
        val dedupe = ImmediateSuggestionFileSaveDedupe(clock)
        dedupe.accepts("/storage/emulated/0/a.pdf")
        assertTrue(dedupe.accepts("/storage/emulated/0/b.pdf"))
    }

    @Test
    fun rejectedSavedFileDoesNotExtendWindow() {
        val dedupe = ImmediateSuggestionFileSaveDedupe(clock)
        dedupe.accepts("/storage/emulated/0/a.pdf")
        now = 2_400L
        assertFalse(dedupe.accepts("/storage/emulated/0/a.pdf"))
        // 窗口仍从首次被接受的时刻算起：2.5 秒整即放行。
        now = 2_500L
        assertTrue(dedupe.accepts("/storage/emulated/0/a.pdf"))
    }

    @Test
    fun savedFileReadsClockOnEveryArrival() {
        val dedupe = ImmediateSuggestionFileSaveDedupe(clock)
        dedupe.accepts("/storage/emulated/0/a.pdf")
        dedupe.accepts("/storage/emulated/0/a.pdf")
        assertEquals(2L, clockReads)
    }

    // ---- 复制内容 ----

    @Test
    fun emptyClipboardSignatureIsNeverDuplicate() {
        val dedupe = ImmediateSuggestionClipboardDedupe(clock)
        dedupe.markShown("")
        assertFalse(dedupe.isDuplicate(""))
        // 空签名不读取时钟。
        assertEquals(1L, clockReads)
    }

    @Test
    fun firstClipboardBatchIsNotDuplicate() {
        val dedupe = ImmediateSuggestionClipboardDedupe(clock)
        assertFalse(dedupe.isDuplicate("3=https://a.com"))
    }

    @Test
    fun shownBatchIsDuplicateInsideWindow() {
        val dedupe = ImmediateSuggestionClipboardDedupe(clock)
        dedupe.markShown("3=https://a.com;3=https://b.com")
        now = 2_499L
        assertTrue(dedupe.isDuplicate("3=https://a.com;3=https://b.com"))
    }

    @Test
    fun shownBatchIsNewAtWindowEnd() {
        val dedupe = ImmediateSuggestionClipboardDedupe(clock)
        dedupe.markShown("3=https://a.com")
        now = 2_500L
        assertFalse(dedupe.isDuplicate("3=https://a.com"))
    }

    @Test
    fun differentBatchIsNotDuplicate() {
        val dedupe = ImmediateSuggestionClipboardDedupe(clock)
        dedupe.markShown("3=https://a.com")
        // 只看第一条会把「一次复制多条链接」判错，因此签名按整批比较。
        assertFalse(dedupe.isDuplicate("3=https://a.com;1=13800138000"))
    }

    @Test
    fun duplicateCheckDoesNotRefreshWindow() {
        val dedupe = ImmediateSuggestionClipboardDedupe(clock)
        dedupe.markShown("3=https://a.com")
        now = 2_400L
        assertTrue(dedupe.isDuplicate("3=https://a.com"))
        now = 2_500L
        assertFalse(dedupe.isDuplicate("3=https://a.com"))
    }

    @Test
    fun clipboardClockIsReadOnlyForRepeatedSignature() {
        val dedupe = ImmediateSuggestionClipboardDedupe(clock)
        clockReads = 0L
        assertFalse(dedupe.isDuplicate("3=https://a.com"))
        assertEquals(0L, clockReads)
        dedupe.markShown("3=https://a.com")
        clockReads = 0L
        assertFalse(dedupe.isDuplicate("1=13800138000"))
        assertEquals(0L, clockReads)
        assertTrue(dedupe.isDuplicate("3=https://a.com"))
        assertEquals(1L, clockReads)
    }
}
