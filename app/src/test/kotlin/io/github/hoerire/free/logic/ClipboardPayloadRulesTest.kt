package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.bubble.ClipboardKinds
import io.github.hoerire.free.logic.bubble.ClipboardPayloadRules

/** 载荷判定、条目合并与类别标签保持不变：两条来路据此得到同一份文本与同一组类别数值。 */
class ClipboardPayloadRulesTest {
    @Test
    fun fileAndUriPayloadsAreExcluded() {
        assertTrue(ClipboardPayloadRules.isFileOrUriPayload("/storage/emulated/0/Download/a.pdf"))
        assertTrue(ClipboardPayloadRules.isFileOrUriPayload("content://media/external/file/1"))
        assertTrue(ClipboardPayloadRules.isFileOrUriPayload("file:///sdcard/a.jpg"))
        assertTrue(ClipboardPayloadRules.isFileOrUriPayload("media://external/file/1"))
        assertTrue(ClipboardPayloadRules.isFileOrUriPayload("storage/emulated/0/a.pdf"))
    }

    @Test
    fun emptyTextIsNotExecutable() {
        assertTrue(ClipboardPayloadRules.isFileOrUriPayload(null))
        assertTrue(ClipboardPayloadRules.isFileOrUriPayload(""))
        assertTrue(ClipboardPayloadRules.isFileOrUriPayload("   "))
    }

    @Test
    fun ordinaryTextIsNotFilePayload() {
        assertFalse(ClipboardPayloadRules.isFileOrUriPayload("https://example.com/a"))
        assertFalse(ClipboardPayloadRules.isFileOrUriPayload("13800138000"))
        // 只有以路径开头才算文件载荷，正文中间出现路径不影响。
        assertFalse(ClipboardPayloadRules.isFileOrUriPayload("正文 /storage/emulated/0/a.pdf"))
    }

    @Test
    fun itemsAreJoinedInOrderWithoutRepeats() {
        val parts = listOf(
            "https://b23.tv/AbCdEf",
            " https://v.douyin.com/iRNBho6/ ",
            "https://b23.tv/AbCdEf",
            "",
            null,
        )
        assertEquals(
            "https://b23.tv/AbCdEf\nhttps://v.douyin.com/iRNBho6/",
            ClipboardPayloadRules.textOf(parts.size) { parts[it] },
        )
    }

    @Test
    fun singleItemIsTrimmedAndEmptyClipReadsNothing() {
        assertEquals("无线耳机", ClipboardPayloadRules.textOf(1) { "  无线耳机  " })
        assertEquals("", ClipboardPayloadRules.textOf(1) { null })
        var read = false
        assertEquals("", ClipboardPayloadRules.textOf(0) { read = true; "x" })
        assertFalse(read)
    }

    @Test
    fun kindValuesAreStable() {
        assertEquals(1, ClipboardKinds.PHONE)
        assertEquals(2, ClipboardKinds.EXPRESS)
        assertEquals(3, ClipboardKinds.LINK)
        assertEquals(4, ClipboardKinds.SHOPPING)
        assertEquals(5, ClipboardKinds.APP_LINK)
        assertEquals(6, ClipboardKinds.ADDRESS)
        assertEquals(7, ClipboardKinds.COORDINATES)
        assertEquals(8, ClipboardKinds.SEARCH)
        assertEquals(4, ClipboardKinds.MAX_RESULTS)
    }

    @Test
    fun kindTagsAreStable() {
        assertEquals("phone", ClipboardKinds.tagOf(ClipboardKinds.PHONE))
        assertEquals("express", ClipboardKinds.tagOf(ClipboardKinds.EXPRESS))
        assertEquals("link", ClipboardKinds.tagOf(ClipboardKinds.LINK))
        assertEquals("shopping", ClipboardKinds.tagOf(ClipboardKinds.SHOPPING))
        assertEquals("app_link", ClipboardKinds.tagOf(ClipboardKinds.APP_LINK))
        assertEquals("address", ClipboardKinds.tagOf(ClipboardKinds.ADDRESS))
        assertEquals("coordinates", ClipboardKinds.tagOf(ClipboardKinds.COORDINATES))
        assertEquals("search", ClipboardKinds.tagOf(ClipboardKinds.SEARCH))
        assertEquals("99", ClipboardKinds.tagOf(99))
    }
}
