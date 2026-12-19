package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import io.github.hoerire.free.logic.bubble.ClipboardExpressRules

/** 快递单号的识别范围保持不变：既有的单号格式继续被识别，普通数字不产生建议。 */
class ClipboardExpressRulesTest {
    @Test
    fun trackingNumbersAreNormalized() {
        assertEquals("SF1234567890123", ClipboardExpressRules.expressNumber("SF1234567890123"))
        assertEquals("SF1234567890123", ClipboardExpressRules.expressNumber("sf1234567890123"))
        assertEquals("YT778912345678", ClipboardExpressRules.expressNumber("YT 7789 1234 5678"))
        assertEquals("EE123456789AA", ClipboardExpressRules.expressNumber("ee123456789aa"))
        assertEquals("7731466401128", ClipboardExpressRules.expressNumber("7731 4664 01128"))
    }

    @Test
    fun trackingNumberInsideShareTextIsExtracted() {
        assertEquals("SF1234567890123", ClipboardExpressRules.expressNumber("顺丰快递单号 sf1234567890123"))
        // 关键词后面的数字片段长度不足，不算运单号。
        assertNull(ClipboardExpressRules.expressNumber("快递 12345678"))
    }

    @Test
    fun plainNumbersAndWordsAreRejected() {
        assertNull(ClipboardExpressRules.expressNumber(null))
        assertNull(ClipboardExpressRules.expressNumber("123456789"))
        assertNull(ClipboardExpressRules.expressNumber("无线耳机"))
    }
}
