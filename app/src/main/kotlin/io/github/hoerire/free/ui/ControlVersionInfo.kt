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
 * 内核版本优先取系统属性 `os.version`（等价于 `uname -r`）。
 *
 * 应用进程读 `/proc/version` 在部分 SELinux 策略下会被拒绝，因此只作兜底，读不到时显示 `-`。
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
 * 系统版本读厂商属性，不取 `Build.VERSION.RELEASE`：后者是安卓版本（如 17），不是系统版本（如 V17.0.0）。
 *
 * 反射读取被隐藏 API 策略拒绝时退回 getprop，最后才退回安卓版本。
 */
private fun colorOsVersion(): String {
    // 与系统「关于手机 → 版本信息」显示的是同一个值（如 PLQ110_17.0.1.200(CN01)）。
    val vendor =
        readSystemProperty("ro.build.display.id")
            ?: readSystemProperty("ro.build.version.oplusrom")
            ?: readSystemProperty("ro.build.version.oplusrom.display")
    return vendor?.takeIf { it.isNotBlank() } ?: android.os.Build.VERSION.RELEASE
}

/**
 * 手机名称优先取厂商属性：ColorOS / 一加把机型名放在 `ro.vendor.oplus.market.name`（如「一加 Ace 6」），
 * `Build.MODEL` 只有代号（如 PLQ110）。
 *
 * 属性读不到时退回「厂商 + 型号」。
 */
private fun deviceModel(): String {
    val vendor =
        readSystemProperty("ro.vendor.oplus.market.name")
            ?: readSystemProperty("ro.product.marketname")
            ?: readSystemProperty("ro.oplus.product.marketname")
    if (!vendor.isNullOrBlank()) return vendor
    return (android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL).trim()
}

/**
 * 读系统属性：先经 SystemProperties 反射，取不到或为空时退回 getprop；两步都失败返回 null。
 */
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
