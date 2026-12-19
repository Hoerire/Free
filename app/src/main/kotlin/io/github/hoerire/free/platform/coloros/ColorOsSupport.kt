package io.github.hoerire.free.platform.coloros

import io.github.hoerire.free.config.StatusTickerIconMode

/**
 * ColorOS 识别与版本能力判定（纯逻辑，不碰 Android 运行时，便于单测）。
 *
 * 判定依据：
 * - 是否为 ColorOS：优先看 OPlus 专属 ROM 属性（oplusrom / oplusrom.display / opporom /
 *   coloros）；属性缺失时再看品牌、厂商与指纹是否属于 OPlus 体系且构建号是 ColorOS 风格
 *   （如 PLQ110_17.0.1.200(CN01)）。Android SDK 版本不参与认定。
 * - 是否为 ColorOS 17+：从 ROM 版本属性解析主版本号（V17.0.0 / 17.0.1），构建号仅作兜底。
 *   非 ColorOS 的 Android 17 既不是 ColorOS，也不满足 ColorOS 17；ColorOS 15/16 是受支持的
 *   ColorOS，但不满足 17 的版本要求。
 */
internal data class ColorOsSupport(
    val isColorOs: Boolean,
    val majorVersion: Int?,
    val sdkInt: Int = 0,
) {
    /** ColorOS 17 及以上：仅返回手势与贴边白条要求。 */
    val isColorOs17OrNewer: Boolean
        get() = isColorOs && (majorVersion ?: 0) >= 17
}

internal object ColorOsSupportPolicy {
    const val PROP_OPLUS_ROM = "ro.build.version.oplusrom"
    const val PROP_OPLUS_ROM_DISPLAY = "ro.build.version.oplusrom.display"
    const val PROP_OPPO_ROM = "ro.build.version.opporom"
    const val PROP_COLOROS_ROM = "ro.build.version.coloros"
    const val PROP_DISPLAY_ID = "ro.build.display.id"
    const val PROP_FINGERPRINT = "ro.build.fingerprint"
    const val PROP_BRAND = "ro.product.brand"
    const val PROP_MANUFACTURER = "ro.product.manufacturer"

    /** 运行时需要从系统属性读取的键；其余字段直接取 Build 公共字段。 */
    val ROM_PROPERTY_KEYS =
        listOf(PROP_OPLUS_ROM, PROP_OPLUS_ROM_DISPLAY, PROP_OPPO_ROM, PROP_COLOROS_ROM)

    private val OPLUS_BRANDS = listOf("oppo", "oneplus", "oplus", "realme")

    /** 厂商 ROM 属性值：V17.0.0 / 17.0.1 / ColorOS 17.0.0 等。 */
    private val ROM_VERSION =
        Regex("""^[ \t]*(?:coloros[\s_-]*)?[Vv]?(\d{1,2})(?:\.\d+)*""", RegexOption.IGNORE_CASE)

    /** 构建号：PLQ110_17.0.1.200(CN01) / PLK110_16.0.10.500(CN01) 等。 */
    private val BUILD_ID_VERSION = Regex("""(?:^|[_\s-])(\d{1,2})(?:\.\d+)+(?=[(（\s]|$)""")

    fun detect(properties: Map<String, String>, sdkInt: Int): ColorOsSupport {
        val oplusRom = properties[PROP_OPLUS_ROM].orEmpty().trim()
        val oplusRomDisplay = properties[PROP_OPLUS_ROM_DISPLAY].orEmpty().trim()
        val oppoRom = properties[PROP_OPPO_ROM].orEmpty().trim()
        val colorOsRom = properties[PROP_COLOROS_ROM].orEmpty().trim()
        val buildDisplay = properties[PROP_DISPLAY_ID].orEmpty().trim()
        val fingerprint = properties[PROP_FINGERPRINT].orEmpty().trim()
        val brand = properties[PROP_BRAND].orEmpty().trim()
        val manufacturer = properties[PROP_MANUFACTURER].orEmpty().trim()

        val hasRomProperty =
            listOf(oplusRom, oplusRomDisplay, oppoRom, colorOsRom).any { it.isNotEmpty() }
        val mentionsColorOs =
            listOf(
                oplusRom, oplusRomDisplay, oppoRom, colorOsRom,
                buildDisplay, fingerprint, brand, manufacturer,
            ).any { it.contains("coloros", ignoreCase = true) }
        val oplusFamily =
            listOf(brand, manufacturer, fingerprint).any { value ->
                OPLUS_BRANDS.any { name -> value.contains(name, ignoreCase = true) }
            }
        val colorOsStyleBuildId = BUILD_ID_VERSION.containsMatchIn(buildDisplay)
        val isColorOs = hasRomProperty || mentionsColorOs || (oplusFamily && colorOsStyleBuildId)

        val major =
            parseRomVersion(oplusRom)
                ?: parseRomVersion(oplusRomDisplay)
                ?: parseRomVersion(colorOsRom)
                ?: parseRomVersion(oppoRom)
                ?: parseDisplayIdVersion(buildDisplay)
        return ColorOsSupport(
            isColorOs = isColorOs,
            majorVersion = if (isColorOs) major else null,
            sdkInt = sdkInt,
        )
    }

    private fun parseRomVersion(raw: String): Int? {
        if (raw.isEmpty()) return null
        return ROM_VERSION.find(raw)?.groupValues?.get(1)?.toIntOrNull()
    }

    private fun parseDisplayIdVersion(raw: String): Int? {
        if (raw.isEmpty()) return null
        ROM_VERSION.find(raw)?.let { return it.groupValues[1].toIntOrNull() }
        return BUILD_ID_VERSION.find(raw)?.groupValues?.get(1)?.toIntOrNull()
    }

    // ---- UI 门禁（纯逻辑，便于单测） ---------------------------------------

    /** 首页「系统不支持」：仅完全不是 ColorOS 时提示；ColorOS 15/16/17 都不提示。 */
    fun homepageSystemUnsupported(support: ColorOsSupport): Boolean = !support.isColorOs

    /**
     * 全局选项门禁：非 ColorOS 时把全部设置项 / 开关 / 滑条 / 列表项置灰禁用；
     * ColorOS 15/16/17 都不做全局禁用（版本特定限制只走返回手势与贴边白条那两个门禁）。
     */
    fun allOptionsDisabled(support: ColorOsSupport): Boolean = !support.isColorOs

    /** 返回手势「版本不支持」：非 ColorOS 17（含非 ColorOS 与 ColorOS 15/16）。 */
    fun predictiveBackVersionUnsupported(support: ColorOsSupport): Boolean =
        !support.isColorOs17OrNewer

    /** 贴边白条「版本不支持」：非 ColorOS 17（含非 ColorOS 与 ColorOS 15/16）。 */
    fun floatHandleWhiteBarVersionUnsupported(support: ColorOsSupport): Boolean =
        !support.isColorOs17OrNewer

    /**
     * 贴边能力（贴边浮标整组、自动贴边、气泡贴边/贴边浮层等）：ColorOS 16 及以上支持；
     * 日志显示 ColorOS 15 贴边全部不可用，非 ColorOS 也不支持。贴边白条仍额外要求 ColorOS 17+。
     */
    fun dockingSupported(support: ColorOsSupport): Boolean =
        support.isColorOs && (support.majorVersion ?: 0) >= 16

    /** 贴边「版本不支持」：ColorOS 15 / 非 ColorOS。 */
    fun dockingVersionUnsupported(support: ColorOsSupport): Boolean = !dockingSupported(support)

    /** 自动贴边：ColorOS 16 及以上支持；日志显示 ColorOS 15 不可用，非 ColorOS 也不支持。 */
    fun autoDockSupported(support: ColorOsSupport): Boolean = dockingSupported(support)

    /** 滚动通知：ColorOS 15/16/17 均可用，不做版本门禁；仅非 ColorOS 走全局禁用。 */
    fun statusScrollSupported(support: ColorOsSupport): Boolean = support.isColorOs

    /** 滚动通知在非 ColorOS 上随全局门禁禁用；ColorOS 15/16/17 不提示版本不支持。 */
    fun statusScrollVersionUnsupported(support: ColorOsSupport): Boolean =
        !statusScrollSupported(support)

    /** 单色通知图标（状态栏 / AOD / 滚动通知单色样式）：仅 ColorOS 17+ 可用，15/16 与非 ColorOS 不可用。 */
    fun monoIconSupported(support: ColorOsSupport): Boolean = support.isColorOs17OrNewer

    /** 单色通知图标「版本不支持」：ColorOS 15/16 与非 ColorOS。 */
    fun monoIconVersionUnsupported(support: ColorOsSupport): Boolean = !monoIconSupported(support)

    /** 气泡通知：ColorOS 15/16/17 均可用，不做版本门禁；仅非 ColorOS 走全局禁用。 */
    fun bubbleNotifySupported(support: ColorOsSupport): Boolean = support.isColorOs

    /** 气泡通知在非 ColorOS 上随全局门禁禁用；ColorOS 15/16/17 不提示版本不支持。 */
    fun bubbleNotifyVersionUnsupported(support: ColorOsSupport): Boolean =
        !bubbleNotifySupported(support)

    /** 自动贴边「版本不支持」：ColorOS 15 / 非 ColorOS。 */
    fun autoDockVersionUnsupported(support: ColorOsSupport): Boolean = !autoDockSupported(support)

    /** 返回手势各控件的可用性：原可用性成立且系统满足 ColorOS 17。 */
    fun predictiveBackControlsEnabled(baseEnabled: Boolean, support: ColorOsSupport): Boolean =
        baseEnabled && !predictiveBackVersionUnsupported(support)

    /** 贴边白条开关可用性：原可用性成立且系统满足 ColorOS 17。 */
    fun floatHandleWhiteBarControlsEnabled(baseEnabled: Boolean, support: ColorOsSupport): Boolean =
        baseEnabled && !floatHandleWhiteBarVersionUnsupported(support)

    /** 白条透明程度滑条可用性：白条开关可用且已打开。 */
    fun floatHandleWhiteBarAlphaControlsEnabled(
        baseEnabled: Boolean,
        whiteBarChecked: Boolean,
        support: ColorOsSupport,
    ): Boolean =
        floatHandleWhiteBarControlsEnabled(baseEnabled, support) && whiteBarChecked

    /** 自动贴边入口可用性：原可用性成立且系统满足 ColorOS 16+。 */
    fun autoDockControlsEnabled(baseEnabled: Boolean, support: ColorOsSupport): Boolean =
        baseEnabled && autoDockSupported(support)

    /** 逻辑层自动贴边是否生效：原开关成立且系统满足 ColorOS 16+（旧配置在 15 上不生效）。 */
    fun autoDockActive(baseActive: Boolean, support: ColorOsSupport): Boolean =
        baseActive && autoDockSupported(support)

    /** 贴边相关入口可用性（贴边浮标组、贴边挂机、贴边数量等）：原可用性成立且满足 ColorOS 16+。 */
    fun dockingControlsEnabled(baseEnabled: Boolean, support: ColorOsSupport): Boolean =
        baseEnabled && dockingSupported(support)

    /** 逻辑层贴边是否生效：原开关成立且满足 ColorOS 16+（旧配置在 15 上不执行任何贴边逻辑）。 */
    fun dockingActive(baseActive: Boolean, support: ColorOsSupport): Boolean =
        baseActive && dockingSupported(support)

    /** 滚动通知控件可用性：原可用性成立且当前是 ColorOS（15/16/17 都可用；非 ColorOS 全局禁用）。 */
    fun statusScrollControlsEnabled(baseEnabled: Boolean, support: ColorOsSupport): Boolean =
        baseEnabled && statusScrollSupported(support)

    /** 逻辑层滚动通知是否生效：原开关成立且当前是 ColorOS（15/16/17 都可用；非 ColorOS 不可用）。 */
    fun statusScrollActive(baseActive: Boolean, support: ColorOsSupport): Boolean =
        baseActive && statusScrollSupported(support)

    /** 气泡通知控件可用性：原可用性成立且当前是 ColorOS（15/16/17 都可用；非 ColorOS 全局禁用）。 */
    fun bubbleNotifyControlsEnabled(baseEnabled: Boolean, support: ColorOsSupport): Boolean =
        baseEnabled && bubbleNotifySupported(support)

    /** 逻辑层气泡通知是否生效：原开关成立且当前是 ColorOS（15/16/17 都可用；非 ColorOS 不可用）。 */
    fun bubbleNotifyActive(baseActive: Boolean, support: ColorOsSupport): Boolean =
        baseActive && bubbleNotifySupported(support)

    /** 单色图标控件可用性：原可用性成立且系统满足 ColorOS 17+。 */
    fun monoIconControlsEnabled(baseEnabled: Boolean, support: ColorOsSupport): Boolean =
        baseEnabled && monoIconSupported(support)

    /** 逻辑层单色图标是否生效：原开关成立且系统满足 ColorOS 17+（旧配置在 15/16 上不生效）。 */
    fun monoIconActive(baseActive: Boolean, support: ColorOsSupport): Boolean =
        baseActive && monoIconSupported(support)

    /** 滚动通知的图标样式：非 ColorOS 17 时即使旧配置为单色也强制回退跟随系统。 */
    fun effectiveTickerIconMode(
        configured: StatusTickerIconMode,
        support: ColorOsSupport,
    ): StatusTickerIconMode =
        if (monoIconSupported(support)) configured else StatusTickerIconMode.FollowSystem

    /**
     * 气泡「贴边浮层」逻辑：气泡通知自己的贴边/贴边浮层不属于系统贴边浮标限制范围，
     * ColorOS 15/16/17 均可用；仅非 ColorOS 走全局禁用。
     */
    fun bubbleEdgePreviewActive(edgeOnly: Boolean, support: ColorOsSupport): Boolean =
        edgeOnly && bubbleNotifySupported(support)
}
