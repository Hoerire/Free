package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import io.github.hoerire.free.logic.bubble.ClipboardAddressRules

/** 地址与坐标的识别门槛保持不变：地图应用复制的内容继续被识别，普通句子不产生地址建议。 */
class ClipboardAddressRulesTest {
    @Test
    fun completeAddressIsRecognized() {
        val address = "浙江省杭州市西湖区文三路138号"
        assertEquals(address, ClipboardAddressRules.address(address))
        assertEquals(address, ClipboardAddressRules.address("地址：" + address))
        assertNull(ClipboardAddressRules.address(null))
        assertNull(ClipboardAddressRules.address("西湖区"))
    }

    @Test
    fun placeCardPicksTheAddressLineAndSkipsMetadata() {
        val card = "某餐厅\n浙江省杭州市西湖区文三路138号\n电话：0571-88888888\n营业时间 9:00-21:00"
        assertEquals("浙江省杭州市西湖区文三路138号", ClipboardAddressRules.address(card))
        assertNull(ClipboardAddressRules.address("浙江省杭州市西湖区文三路138号 电话 0571-88888888"))
    }

    @Test
    fun sentencesAreNotAddresses() {
        assertNull(ClipboardAddressRules.address("今天的会议在市中心召开"))
        assertNull(ClipboardAddressRules.address("他住在西湖区的朋友家"))
        assertNull(ClipboardAddressRules.address("浙江省杭州市西湖区文三路138号。"))
    }

    @Test
    fun scoreReflectsAddressCompleteness() {
        assertEquals(5, ClipboardAddressRules.addressScore("浙江省杭州市西湖区文三路138号"))
        assertEquals(4, ClipboardAddressRules.addressScore("杭州市西湖区文三路"))
        assertEquals(4, ClipboardAddressRules.addressScore("西湖区文三路138号"))
        assertEquals(3, ClipboardAddressRules.addressScore("杭州市文三路138号"))
        assertEquals(2, ClipboardAddressRules.addressScore("文三路138号"))
        // 没有门牌号且缺少区 / 县，只有市与街道词不算地址。
        assertEquals(0, ClipboardAddressRules.addressScore("杭州市中心广场"))
        assertEquals(0, ClipboardAddressRules.addressScore("文三路"))
    }

    @Test
    fun englishAddressIsRecognized() {
        val line = "1600 Amphitheatre Pkwy, Mountain View, CA 94043"
        assertEquals(line, ClipboardAddressRules.address(line))
        assertEquals(6, ClipboardAddressRules.addressScore(line))
    }

    @Test
    fun coordinatePairIsNormalizedToLatitudeLongitude() {
        assertEquals("39.989643,116.481028", ClipboardAddressRules.coordinates("116.481028,39.989643"))
        assertEquals("39.989643,116.481028", ClipboardAddressRules.coordinates("39.989643，116.481028"))
        assertEquals("31.230400,121.473700", ClipboardAddressRules.coordinates("31.2304, 121.4737"))
        assertEquals("-33.865143,151.209900", ClipboardAddressRules.coordinates("-33.865143,151.209900"))
        // 两个数都超出纬度范围时不给出坐标。
        assertNull(ClipboardAddressRules.coordinates("100.500,200.500"))
    }

    @Test
    fun coordinatesNeedShortFreeTextWithoutLinks() {
        assertNull(ClipboardAddressRules.coordinates(null))
        assertNull(ClipboardAddressRules.coordinates(""))
        assertNull(ClipboardAddressRules.coordinates("https://example.com/116.481028,39.989643"))
        assertNull(
            ClipboardAddressRules.coordinates("位置 " + "x".repeat(200) + " 116.481028,39.989643"),
        )
    }
}
