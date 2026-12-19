package io.github.hoerire.free.logic

/**
 * 网速刷新的采样接口筛选（纯逻辑）。
 *
 * SystemUI 域读不到 /sys/class/net，只能按 /proc/net/dev 的接口名前缀判断哪些是物理出口。
 * 隧道、回环、虚拟网桥都不算，否则 VPN/代理下同一份流量会被算两次。
 * 蜂窝出口有两族前缀：rmnet_data（高通）与 ccmni（MTK/天玑），缺后者则天玑机型蜂窝流量不计。
 */
internal object NetSpeedRules {
    /** 物理出口接口：WiFi / 蜂窝 / 有线。 */
    fun isPhysicalIface(name: String): Boolean =
        name.startsWith("wlan") || name.startsWith("rmnet_data") || name.startsWith("eth") ||
            name.startsWith("ccmni")
}
