package io.github.hoerire.free.ui

/** 手机名称、系统版本与内核版本：进页面时读一次，不随重组刷新。 */
internal data class VersionInfo(
    val model: String,
    val colorOs: String,
    val kernel: String,
)

internal fun versionInfo(): VersionInfo =
    VersionInfo(
        model = deviceModel(),
        colorOs = colorOsVersion(),
        kernel = kernelVersion(),
    )

/**
 * 内核版本。
 *
 * 优先取系统属性 `os.version`（等价于 `uname -r`）：应用进程读 `/proc/version`
 * 在部分 SELinux 策略下会被拒绝；显示为空即源于这条兜底路径被拒绝。
 */
private fun kernelVersion(): String {
    System.getProperty("os.version")?.takeIf { it.isNotBlank() }?.let { return it }
    // 兜底同样返回完整一行：内核串含编译机与工具链信息，截断后无法体现差异。
    return runCatching {
        java.io.File("/proc/version").readText().lineSequence().firstOrNull().orEmpty()
            .ifBlank { "-" }
    }.getOrDefault("-")
}

/**
 * ColorOS 版本号。
 *
 * `Build.VERSION.RELEASE` 给的是安卓版本（17），用户要看的是系统版本（V17.0.0），
 * 所以读厂商属性；reflection 被隐藏 API 策略拒绝时退回 getprop，最后才退回安卓版本。
 */
private fun colorOsVersion(): String {
    // 与系统「关于手机 → 版本信息」显示的是同一个值（PLQ110_17.0.1.200(CN01) 这种）。
    val vendor =
        readSystemProperty("ro.build.display.id")
            ?: readSystemProperty("ro.build.version.oplusrom")
            ?: readSystemProperty("ro.build.version.oplusrom.display")
    return vendor?.takeIf { it.isNotBlank() } ?: android.os.Build.VERSION.RELEASE
}

/**
 * 手机名称。
 *
 * ColorOS / 一加把机型名放在厂商属性里（`ro.vendor.oplus.market.name`，例如「一加 Ace 6」），
 * `Build.MODEL` 只有 PLQ110 这种代号；属性读不到时退回「厂商 + 型号」。
 */
private fun deviceModel(): String {
    val vendor =
        readSystemProperty("ro.vendor.oplus.market.name")
            ?: readSystemProperty("ro.product.marketname")
            ?: readSystemProperty("ro.oplus.product.marketname")
    if (!vendor.isNullOrBlank()) return vendor
    return (android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL).trim()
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
