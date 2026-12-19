package io.github.hoerire.free.bubble

import org.junit.Assert.assertEquals
import org.junit.Test
import io.github.hoerire.free.bubble.ticker.StatusTickerText

class StatusTickerTextTest {

    @Test
    fun wechatMultiMessageKeepsCountAndDropsName() {
        // 实测形状：title=无渡, text=[5条]无渡: 8888
        assertEquals(
            "无渡 [5条] 8888",
            StatusTickerText.compose("无渡", "[5条]无渡: 8888"),
        )
    }

    @Test
    fun countMarkerWithoutDuplicateNameStaysAsIs() {
        assertEquals("无渡 [5条] 8888", StatusTickerText.compose("无渡", "[5条] 8888"))
    }

    @Test
    fun duplicatedSenderIsStripped() {
        assertEquals(
            "无渡 [3条] 88888",
            StatusTickerText.compose("无渡 [3条]", "无渡: 88888"),
        )
    }

    @Test
    fun duplicatedTitleWithoutSuffixIsStripped() {
        assertEquals("无渡 88888", StatusTickerText.compose("无渡", "无渡: 88888"))
    }

    @Test
    fun asciiColonAlsoStripped() {
        assertEquals("Alice hello", StatusTickerText.compose("Alice", "Alice: hello"))
    }

    @Test
    fun plainBodyIsKept() {
        assertEquals("无渡 88888", StatusTickerText.compose("无渡", "88888"))
    }

    @Test
    fun bodyThatOnlyRepeatsTitleIsKept() {
        assertEquals("无渡 无渡:", StatusTickerText.compose("无渡", "无渡:"))
    }

    @Test
    fun titleOnly() {
        assertEquals("无渡", StatusTickerText.compose("无渡", ""))
    }

    @Test
    fun bodyOnly() {
        assertEquals("88888", StatusTickerText.compose("", "88888"))
    }

    @Test
    fun bodyStartingWithSameWordButNoSeparatorIsKept() {
        assertEquals("无渡 无渡山", StatusTickerText.compose("无渡", "无渡山"))
    }
}
