package io.github.hoerire.free.logic

import io.github.hoerire.free.config.StatusIconOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.icon.StatusIconSelection
import io.github.hoerire.free.logic.icon.SystemEnhanceHiddenIcons

/**
 * 「隐藏图标」二级页联动与名单写回的回归：页内规则与 [StatusIconSelection] 的整组判定分开验证。
 */
class SystemEnhanceHiddenIconsTest {

    @Test
    fun `信号未隐藏时不连带任何图标`() {
        for (option in StatusIconOption.entries) {
            assertFalse(option.name, SystemEnhanceHiddenIcons.impliedBySignal(false, option))
        }
    }

    @Test
    fun `信号已隐藏时只连带网络制式与网络指示`() {
        // 结果与枚举顺序无关，按集合比较。
        val implied =
            StatusIconOption.entries
                .filter { SystemEnhanceHiddenIcons.impliedBySignal(true, it) }
                .toSet()

        assertEquals(
            setOf(StatusIconOption.NetworkType, StatusIconOption.NetworkActivity),
            implied,
        )
    }

    @Test
    fun `隐藏新图标时追加到名单末尾`() {
        val next = SystemEnhanceHiddenIcons.toggled(listOf("clock"), "bluetooth", hide = true)

        assertEquals(listOf("clock", "bluetooth"), next)
    }

    @Test
    fun `重复隐藏同一图标不产生重复项`() {
        val next =
            SystemEnhanceHiddenIcons.toggled(listOf("clock", "bluetooth"), "bluetooth", hide = true)

        assertEquals(listOf("clock", "bluetooth"), next)
    }

    @Test
    fun `取消隐藏只移除该图标并保持其余顺序`() {
        val next =
            SystemEnhanceHiddenIcons.toggled(
                listOf("clock", "bluetooth", "vpn"),
                "bluetooth",
                hide = false,
            )

        assertEquals(listOf("clock", "vpn"), next)
    }

    @Test
    fun `取消隐藏不在名单里的图标时名单不变`() {
        val next = SystemEnhanceHiddenIcons.toggled(listOf("clock"), "bluetooth", hide = false)

        assertEquals(listOf("clock"), next)
    }

    @Test
    fun `写回结果去掉首尾空白并按首次出现的顺序去重`() {
        val next =
            SystemEnhanceHiddenIcons.toggled(
                listOf(" clock ", "signal", "clock"),
                "signal",
                hide = true,
            )

        assertEquals(listOf("clock", "signal"), next)
    }

    @Test
    fun `名单里另有带空白的同名项时取消隐藏只移除精确匹配的一项`() {
        val next =
            SystemEnhanceHiddenIcons.toggled(
                listOf(" clock ", "clock"),
                "clock",
                hide = false,
            )

        assertEquals(listOf("clock"), next)
    }

    @Test
    fun `状态栏不等于全选这一点与整组选中判定不同`() {
        val statusBarOnly = setOf(StatusIconOption.StatusBar.key)

        assertTrue(StatusIconSelection.isSelected(statusBarOnly, StatusIconOption.Bluetooth.key))
        assertFalse(SystemEnhanceHiddenIcons.impliedBySignal(false, StatusIconOption.Bluetooth))
    }
}
