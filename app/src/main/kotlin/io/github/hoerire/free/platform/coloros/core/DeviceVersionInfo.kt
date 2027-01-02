package io.github.hoerire.free.platform.coloros.core

import android.os.Build
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** 进程内共享只读 ROM 属性。只缓存成功值，避免暂时读取失败影响稍后的版本门禁。 */
internal class RomPropertyReader(
    private val reflect: (String) -> String?,
    private val getprop: (String) -> String?,
) {
    private val values = ConcurrentHashMap<String, String>()

    fun read(key: String): String? {
        values[key]?.let { return it }
        // 不持锁调用外部命令：读取机型不应让支持策略等待无关的属性。
        val value = runCatching { reflect(key) }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: runCatching { getprop(key) }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
            ?: return null
        return values.putIfAbsent(key, value) ?: value
    }
}

internal val romProperties = RomPropertyReader(
    reflect = { key ->
        Class.forName("android.os.SystemProperties")
            .getMethod("get", String::class.java)
            .invoke(null, key) as? String
    },
    getprop = { key ->
        val process = Runtime.getRuntime().exec(arrayOf("getprop", key))
        process.inputStream.bufferedReader().use { it.readText() }
    },
)

internal data class DeviceVersionInfo(val model: String, val colorOs: String, val kernel: String)

/** 主页展示完整构建号；不同于 [ColorOsSupportPolicy] 的 ROM 识别，不取解析后的主版本号。 */
internal class DeviceVersions(
    private val properties: RomPropertyReader,
    manufacturer: String,
    model: String,
    release: String,
    osVersion: String?,
    private val readKernel: () -> String?,
) {
    @Volatile
    private var cached = DeviceVersionInfo(
        model = "$manufacturer $model".trim(),
        colorOs = release,
        kernel = osVersion?.takeIf { it.isNotBlank() } ?: "-",
    )

    /** 只读上次结果或 Build 初值，首帧不等待后台 I/O。 */
    fun cachedOrFallback(): DeviceVersionInfo = cached

    /** 每次进入主页在后台组装一次。成功的属性仍走缓存，暂时失败或缺失的高优先级属性可以恢复。 */
    @Synchronized
    fun load(): DeviceVersionInfo {
        val previous = cached
        val marketName = properties.read("ro.vendor.oplus.market.name")
            ?: properties.read("ro.product.marketname")
            ?: properties.read("ro.oplus.product.marketname")
        val display = properties.read(ColorOsSupportPolicy.PROP_DISPLAY_ID)
            ?: properties.read(ColorOsSupportPolicy.PROP_OPLUS_ROM)
            ?: properties.read(ColorOsSupportPolicy.PROP_OPLUS_ROM_DISPLAY)
        // os.version 取不到时才读 /proc/version；成功后复用完整首行。
        val kernel = previous.kernel.takeUnless { it == "-" }
            ?: runCatching { readKernel() }.getOrNull()?.takeIf { it.isNotBlank() }
        val next = DeviceVersionInfo(marketName ?: previous.model, display ?: previous.colorOs, kernel ?: "-")
        if (next != previous) cached = next
        return cached
    }
}

// 不让仅使用 ROM 支持门禁的宿主进程初始化主页数据。
internal val deviceVersions by lazy {
    DeviceVersions(
        properties = romProperties,
        manufacturer = Build.MANUFACTURER,
        model = Build.MODEL,
        release = Build.VERSION.RELEASE,
        osVersion = runCatching { System.getProperty("os.version") }.getOrNull(),
        readKernel = { File("/proc/version").bufferedReader().use { it.readLine() } },
    )
}
