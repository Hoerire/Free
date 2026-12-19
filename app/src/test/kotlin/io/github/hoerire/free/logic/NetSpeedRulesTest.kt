package io.github.hoerire.free.logic

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.icon.NetSpeedRules

/**
 * 网速刷新采样接口筛选的回归：
 * 高通（rmnet_data）与 MTK/天玑（ccmni）两族蜂窝前缀都计入，WiFi/有线计入；
 * 回环、虚拟网桥、隧道与重复统计的内部接口都不计入。
 */
class NetSpeedRulesTest {
    @Test
    fun snapdragonAndWifiInterfacesAreCounted() {
        assertTrue(NetSpeedRules.isPhysicalIface("wlan0"))
        assertTrue(NetSpeedRules.isPhysicalIface("wlan1"))
        assertTrue(NetSpeedRules.isPhysicalIface("eth0"))
        // 高通蜂窝出口
        assertTrue(NetSpeedRules.isPhysicalIface("rmnet_data0"))
        assertTrue(NetSpeedRules.isPhysicalIface("rmnet_data5"))
    }

    @Test
    fun mediatekDimensityCellularInterfacesAreCounted() {
        // MTK/天玑机型的蜂窝出口前缀：缺 ccmni 时天玑机型蜂窝流量不计
        assertTrue(NetSpeedRules.isPhysicalIface("ccmni0"))
        assertTrue(NetSpeedRules.isPhysicalIface("ccmni1"))
        assertTrue(NetSpeedRules.isPhysicalIface("ccmni2"))
        // 天玑机型 WiFi 仍走 wlan 前缀
        assertTrue(NetSpeedRules.isPhysicalIface("wlan0"))
    }

    @Test
    fun virtualTunnelAndInternalInterfacesAreRejected() {
        assertFalse(NetSpeedRules.isPhysicalIface("lo"))
        assertFalse(NetSpeedRules.isPhysicalIface("dummy0"))
        assertFalse(NetSpeedRules.isPhysicalIface("ifb0"))
        assertFalse(NetSpeedRules.isPhysicalIface("ifb1"))
        assertFalse(NetSpeedRules.isPhysicalIface("tun0"))
        assertFalse(NetSpeedRules.isPhysicalIface("tunl0"))
        assertFalse(NetSpeedRules.isPhysicalIface("p2p0"))
        assertFalse(NetSpeedRules.isPhysicalIface("wifi-aware0"))
        // 高通内部/反向接口不是物理出口，不能被当作 rmnet_data 计入
        assertFalse(NetSpeedRules.isPhysicalIface("rmnet_ipa0"))
        assertFalse(NetSpeedRules.isPhysicalIface("r_rmnet_data1"))
        assertFalse(NetSpeedRules.isPhysicalIface(""))
    }
}
