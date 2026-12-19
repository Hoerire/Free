package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import io.github.hoerire.free.logic.bubble.ClipboardPhoneRules

/** 电话号码的判定与规整保持不变：建议里给出的号码必须仍可直接拨出。 */
class ClipboardPhoneRulesTest {
    @Test
    fun separatorsAndPrefixesAreRemoved() {
        assertEquals("13800138000", ClipboardPhoneRules.phoneNumber("138 0013 8000"))
        assertEquals("13800138000", ClipboardPhoneRules.phoneNumber("tel:13800138000"))
        assertEquals("01012345678", ClipboardPhoneRules.phoneNumber("010-12345678"))
        assertEquals("+8613800138000", ClipboardPhoneRules.phoneNumber("+86 138 0013 8000"))
        assertEquals("+8613800138000", ClipboardPhoneRules.phoneNumber("008613800138000"))
        assertEquals("4001234567", ClipboardPhoneRules.phoneNumber("400-123-4567"))
        assertEquals("12345", ClipboardPhoneRules.phoneNumber("12345"))
    }

    @Test
    fun nonNumbersAreRejected() {
        assertNull(ClipboardPhoneRules.phoneNumber(null))
        assertNull(ClipboardPhoneRules.phoneNumber("无线耳机"))
        assertNull(ClipboardPhoneRules.phoneNumber("123"))
        assertNull(ClipboardPhoneRules.phoneNumber("1380013800"))
        assertNull(ClipboardPhoneRules.phoneNumber("1380013800013800138000222"))
    }

    @Test
    fun firstStandalonePhoneLineWins() {
        assertEquals(
            "057188888888",
            ClipboardPhoneRules.phoneInLines("某餐厅\n电话：0571-88888888\n营业时间 9:00"),
        )
        assertEquals("13800138000", ClipboardPhoneRules.phoneInLines("店铺\n手机: 138 0013 8000"))
        assertEquals(
            "13800138000",
            ClipboardPhoneRules.phoneInLines("电话：13800138000\n电话：13900139000"),
        )
    }

    @Test
    fun textWithoutLineBreakHasNoPhoneLine() {
        // 没有换行时整段文本已经由 phoneNumber 判定过，这里不再重复识别。
        assertNull(ClipboardPhoneRules.phoneInLines(null))
        assertNull(ClipboardPhoneRules.phoneInLines("电话 13800138000"))
        assertNull(ClipboardPhoneRules.phoneInLines("某餐厅\n营业时间 9:00"))
    }
}
