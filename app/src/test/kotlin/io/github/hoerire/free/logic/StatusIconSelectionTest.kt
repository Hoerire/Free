package io.github.hoerire.free.logic

import io.github.hoerire.free.config.StatusIconOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.icon.StatusIconSelection
import io.github.hoerire.free.logic.icon.StatusIconSlotMatch

/**
 * 「隐藏图标」选中判定的纯逻辑回归：「状态栏」与「信号」两个整组选项的作用范围。
 */
class StatusIconSelectionTest {

    private fun selectedFor(key: String, vararg hidden: String): Boolean =
        StatusIconSelection.isSelected(hidden.toSet(), key)

    @Test
    fun `名单为空时没有任何选项被选中`() {
        assertFalse(selectedFor(StatusIconOption.Bluetooth.key))
    }

    @Test
    fun `直接勾选的选项被选中`() {
        assertTrue(selectedFor(StatusIconOption.Bluetooth.key, "bluetooth"))
        assertTrue(selectedFor(StatusIconOption.NetSpeed.key, "netspeed"))
        assertFalse(selectedFor(StatusIconOption.Bluetooth.key, "netspeed"))
    }

    @Test
    fun `状态栏等于全选`() {
        for (option in StatusIconOption.entries) {
            assertTrue(option.key, selectedFor(option.key, StatusIconOption.StatusBar.key))
        }
        // 不在选项列表里的 WiFi key 同样被「状态栏」带上。
        assertTrue(selectedFor(StatusIconSlotMatch.WIFI_KEY, StatusIconOption.StatusBar.key))
    }

    @Test
    fun `信号覆盖整套网络图标`() {
        val signal = StatusIconOption.Signal.key
        assertTrue(selectedFor(signal, signal))
        assertTrue(selectedFor(StatusIconSlotMatch.WIFI_KEY, signal))
        assertTrue(selectedFor(StatusIconOption.NetworkType.key, signal))
        assertTrue(selectedFor(StatusIconOption.NetworkActivity.key, signal))
    }

    @Test
    fun `信号不带动网络以外的图标`() {
        val signal = StatusIconOption.Signal.key
        assertFalse(selectedFor(StatusIconOption.Bluetooth.key, signal))
        assertFalse(selectedFor(StatusIconOption.NetSpeed.key, signal))
        assertFalse(selectedFor(StatusIconOption.Battery.key, signal))
        assertFalse(selectedFor(StatusIconOption.Clock.key, signal))
    }

    @Test
    fun `网络制式与网络指示可单独勾选且互不带动`() {
        assertFalse(selectedFor(StatusIconOption.NetworkActivity.key, StatusIconOption.NetworkType.key))
        assertFalse(selectedFor(StatusIconSlotMatch.WIFI_KEY, StatusIconOption.NetworkType.key))
        assertFalse(selectedFor(StatusIconOption.Signal.key, StatusIconOption.NetworkActivity.key))
    }

    @Test
    fun `整组按键集合与信号覆盖范围一致`() {
        assertEquals(
            setOf(
                StatusIconOption.Signal.key,
                StatusIconSlotMatch.WIFI_KEY,
                StatusIconOption.NetworkType.key,
                StatusIconOption.NetworkActivity.key,
            ),
            StatusIconSelection.SIGNAL_GROUP_KEYS,
        )
    }
}
