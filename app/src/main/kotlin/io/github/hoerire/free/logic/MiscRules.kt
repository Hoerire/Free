// 应用级规则：桌面图标别名显隐与网速采样接口筛选。

package io.github.hoerire.free.logic

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * 桌面图标的显示状态。
 *
 * 桌面入口由清单里的 `activity-alias`（[ALIAS]）提供，主 Activity 本身不带 LAUNCHER 过滤器：
 * 禁用别名只会让桌面和应用列表里少一个入口，主 Activity 仍然可以被系统设置里的
 * 「Free」条目用显式组件拉起。用组件状态而不是自存配置，避免出现「配置说隐藏、图标还在」。
 */
internal object LauncherIcon {
    private const val ALIAS = "io.github.hoerire.free.LauncherAlias"

    fun isHidden(context: Context): Boolean =
        runCatching {
            context.packageManager.getComponentEnabledSetting(alias(context)) ==
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }.getOrDefault(false)

    fun setHidden(context: Context, hidden: Boolean): Boolean =
        runCatching {
            context.packageManager.setComponentEnabledSetting(
                alias(context),
                if (hidden) {
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                } else {
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                },
                PackageManager.DONT_KILL_APP,
            )
            true
        }.getOrDefault(false)

    private fun alias(context: Context) = ComponentName(context.packageName, ALIAS)
}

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
