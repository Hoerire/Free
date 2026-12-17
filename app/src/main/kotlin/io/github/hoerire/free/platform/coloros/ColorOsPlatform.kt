package io.github.hoerire.free.platform.coloros

import android.os.Build

/**
 * 设备实际的 ColorOS 能力（进程内懒加载一次）。
 *
 * 厂商 ROM 属性不在公开 SDK 里：先反射 android.os.SystemProperties.get，读不到再退回
 * getprop 命令（与首页读取系统版本的做法一致）；显示版本、指纹、品牌与厂商直接取 Build
 * 公共字段。任何一个来源失败都只影响对应的键，不会崩溃。
 */
internal object ColorOsPlatform {
    val support: ColorOsSupport by lazy { detect() }

    val isColorOs: Boolean get() = support.isColorOs

    val isColorOs17OrNewer: Boolean get() = support.isColorOs17OrNewer

    /** 贴边能力（贴边浮标整组、自动贴边、气泡贴边等）只在 ColorOS 16+ 启用。 */
    val isDockingSupported: Boolean
        get() = ColorOsSupportPolicy.dockingSupported(support)

    /** 自动贴边与贴边能力同一条版本线（ColorOS 16+）；ColorOS 15 与非 ColorOS 返回 false。 */
    val isAutoDockSupported: Boolean
        get() = isDockingSupported

    /** 滚动通知在 ColorOS 15/16/17 均可用；仅非 ColorOS 返回 false（走全局禁用）。 */
    val isStatusScrollSupported: Boolean
        get() = ColorOsSupportPolicy.statusScrollSupported(support)

    /** 气泡通知在 ColorOS 15/16/17 均可用；仅非 ColorOS 返回 false（走全局禁用）。 */
    val isBubbleNotifySupported: Boolean
        get() = ColorOsSupportPolicy.bubbleNotifySupported(support)

    /** 单色通知图标只在 ColorOS 17+ 启用；ColorOS 15/16 与非 ColorOS 返回 false。 */
    val isMonoIconSupported: Boolean
        get() = ColorOsSupportPolicy.monoIconSupported(support)

    private fun detect(): ColorOsSupport {
        val properties = LinkedHashMap<String, String>()
        for (key in ColorOsSupportPolicy.ROM_PROPERTY_KEYS) {
            readSystemProperty(key)?.trim()?.takeIf { it.isNotEmpty() }?.let { properties[key] = it }
        }
        putIfAbsent(properties, ColorOsSupportPolicy.PROP_DISPLAY_ID, Build.DISPLAY)
        putIfAbsent(properties, ColorOsSupportPolicy.PROP_FINGERPRINT, Build.FINGERPRINT)
        putIfAbsent(properties, ColorOsSupportPolicy.PROP_BRAND, Build.BRAND)
        putIfAbsent(properties, ColorOsSupportPolicy.PROP_MANUFACTURER, Build.MANUFACTURER)
        return ColorOsSupportPolicy.detect(properties, Build.VERSION.SDK_INT)
    }

    private fun putIfAbsent(properties: MutableMap<String, String>, key: String, value: String?) {
        if (!properties[key].isNullOrEmpty()) return
        val trimmed = value?.trim().orEmpty()
        if (trimmed.isNotEmpty()) properties[key] = trimmed
    }

    private fun readSystemProperty(key: String): String? {
        val reflected =
            runCatching {
                Class.forName("android.os.SystemProperties")
                    .getMethod("get", String::class.java)
                    .invoke(null, key) as? String
            }.getOrNull()
        if (!reflected.isNullOrBlank()) return reflected
        return runCatching {
            val process = Runtime.getRuntime().exec(arrayOf("getprop", key))
            process.inputStream.bufferedReader().use { it.readText().trim() }
                .takeIf { it.isNotEmpty() }
        }.getOrNull()
    }
}
