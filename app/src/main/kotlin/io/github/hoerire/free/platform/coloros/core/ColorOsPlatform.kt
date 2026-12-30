// ColorOS 平台能力：ROM 识别与版本判定、AppOps 纠正、厂商小窗入口与输入法边界访问。
package io.github.hoerire.free.platform.coloros.core

import android.os.Build
import io.github.hoerire.free.config.StatusTickerIconMode
import android.app.AppOpsManager
import android.content.Context
import android.content.pm.PackageManager
import io.github.hoerire.free.log.ModuleLog
import android.content.Intent
import android.os.Bundle
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap
import java.lang.reflect.Field
import io.github.hoerire.free.platform.coloros.sidebar.ToolLaunchPolicy

/**
 * 设备实际的 ColorOS 能力（进程内懒加载一次）。
 *
 * 厂商 ROM 属性不在公开 SDK 里：先反射 android.os.SystemProperties.get，读不到再退回
 * getprop 命令（与主页读取系统版本的做法一致）；显示版本、指纹、品牌与厂商直接取 Build
 * 公共字段。任何一个来源失败都只影响对应的键，不会崩溃。
 */
internal object ColorOsPlatform {
    val support: ColorOsSupport by lazy { detect() }

    val isColorOs: Boolean get() = support.isColorOs

    val isColorOs17OrNewer: Boolean get() = support.isColorOs17OrNewer

    /** 灵动窗口（浮标收纳面板）只在 ColorOS 17+ 启用。 */
    val isFloatPanelSupported: Boolean
        get() = ColorOsSupportPolicy.floatPanelSupported(support)

    /** 系统手势功能（手势横条、返回手势、桌面手势/桌面返回）只在 ColorOS 17+ 启用；底角手势另按 ColorOS 15+ 判定。 */
    val isGestureFeaturesSupported: Boolean
        get() = ColorOsSupportPolicy.gestureFeaturesSupported(support)

    /** 底角手势支持 ColorOS 15 及以上；低于 15 或非 ColorOS 不启用。 */
    val isCornerGestureSupported: Boolean
        get() = ColorOsSupportPolicy.cornerGestureSupported(support)

    /** 贴边能力（贴边浮标整组、气泡贴边等）只在 ColorOS 16+ 启用；灵动窗口、除底角手势外的其它系统手势功能与贴边白条另需 17+。 */
    val isDockingSupported: Boolean
        get() = ColorOsSupportPolicy.dockingSupported(support)

    /** 单色通知图标只在 ColorOS 17+ 启用；ColorOS 15/16 与非 ColorOS 返回 false。 */
    val isMonoIconSupported: Boolean
        get() = ColorOsSupportPolicy.monoIconSupported(support)

    /** 灵动通知（流体云通知）只在 ColorOS 17+ 启用；ColorOS 15/16 与非 ColorOS 返回 false。 */
    val isFluidCloudSupported: Boolean
        get() = ColorOsSupportPolicy.fluidCloudSupported(support)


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

/**
 * ColorOS 识别与版本能力判定（纯逻辑，不碰 Android 运行时，便于单测）。
 *
 * 判定依据：
 * - 是否为 ColorOS：优先看 OPlus 专属 ROM 属性（oplusrom / oplusrom.display / opporom /
 *   coloros）；属性缺失时再看品牌、厂商与指纹是否属于 OPlus 体系且构建号是 ColorOS 风格
 *   （如 PLQ110_17.0.1.200(CN01)）。Android SDK 版本不参与认定。
 * - 是否为 ColorOS 17+：从 ROM 版本属性解析主版本号（V17.0.0 / 17.0.1），构建号仅作兜底。
 *   非 ColorOS 的 Android 17 既不是 ColorOS，也不满足 ColorOS 17；ColorOS 15/16 是受支持的
 *   ColorOS，但不满足 17 的版本要求（底角手势单独按 ColorOS 15+ 判定）。
 */
internal data class ColorOsSupport(
    val isColorOs: Boolean,
    val majorVersion: Int?,
    val sdkInt: Int = 0,
) {
    /** ColorOS 17 及以上：灵动窗口、手势横条、返回手势、桌面手势/桌面返回、贴边白条与其它 17+ 增强要求。 */
    val isColorOs17OrNewer: Boolean
        get() = isColorOs && (majorVersion ?: 0) >= 17

    /** ColorOS 15 及以上：底角手势要求的最低版本；非 ColorOS 与更低版本不满足。 */
    val isColorOs15OrNewer: Boolean
        get() = isColorOs && (majorVersion ?: 0) >= 15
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

    /** 主页「系统不支持」：仅完全不是 ColorOS 时提示；ColorOS 15/16/17 都不提示。 */
    fun homepageSystemUnsupported(support: ColorOsSupport): Boolean = !support.isColorOs

    /**
     * 全局选项门禁：非 ColorOS 时把全部设置项 / 开关 / 滑条 / 列表项置灰禁用；
     * ColorOS 15/16/17 都不做全局禁用（版本特定限制走各功能的版本门禁）。
     */
    fun allOptionsDisabled(support: ColorOsSupport): Boolean = !support.isColorOs

    /** 返回手势支持：仅 ColorOS 17+。 */
    fun predictiveBackSupported(support: ColorOsSupport): Boolean = support.isColorOs17OrNewer

    /** 返回手势「版本不支持」：非 ColorOS 17（含非 ColorOS 与 ColorOS 15/16）。 */
    fun predictiveBackVersionUnsupported(support: ColorOsSupport): Boolean =
        !predictiveBackSupported(support)

    /** 系统手势功能（手势横条、返回手势、桌面手势/桌面返回）统一要求 ColorOS 17+；底角手势按 ColorOS 15+、更多面板无版本限制。 */
    fun gestureFeaturesSupported(support: ColorOsSupport): Boolean = support.isColorOs17OrNewer

    /** 系统手势功能「版本不支持」：ColorOS 15/16 与非 ColorOS（底角手势除外）。 */
    fun gestureFeaturesVersionUnsupported(support: ColorOsSupport): Boolean =
        !gestureFeaturesSupported(support)

    /** 底角手势支持：ColorOS 15 及以上可用；低于 15 或非 ColorOS 不支持。 */
    fun cornerGestureSupported(support: ColorOsSupport): Boolean = support.isColorOs15OrNewer

    /** 底角手势「版本不支持」：ColorOS 14 及以下与非 ColorOS。 */
    fun cornerGestureVersionUnsupported(support: ColorOsSupport): Boolean =
        !cornerGestureSupported(support)

    /** 底角手势控件可用性：原可用性成立且系统满足 ColorOS 15+。 */
    fun cornerGestureControlsEnabled(baseEnabled: Boolean, support: ColorOsSupport): Boolean =
        baseEnabled && cornerGestureSupported(support)

    /** 手势横条支持（含沉浸与轻击动作；贴边浮标/Dock 动作也属于手势横条）：仅 ColorOS 17+。 */
    fun gestureBarSupported(support: ColorOsSupport): Boolean = support.isColorOs17OrNewer

    /** 手势横条「版本不支持」：ColorOS 15/16 与非 ColorOS。 */
    fun gestureBarVersionUnsupported(support: ColorOsSupport): Boolean =
        !gestureBarSupported(support)

    /** 手势横条控件可用性：原可用性成立且系统满足 ColorOS 17+。 */
    fun gestureBarControlsEnabled(baseEnabled: Boolean, support: ColorOsSupport): Boolean =
        baseEnabled && gestureBarSupported(support)

    /** 桌面手势支持（桌面快速上滑再折返下滑打开「更多」面板）：仅 ColorOS 17+。 */
    fun desktopSwipeSupported(support: ColorOsSupport): Boolean = support.isColorOs17OrNewer

    /** 桌面手势「版本不支持」：ColorOS 15/16 与非 ColorOS。 */
    fun desktopSwipeVersionUnsupported(support: ColorOsSupport): Boolean =
        !desktopSwipeSupported(support)

    /** 桌面手势控件可用性：原可用性成立且系统满足 ColorOS 17+。 */
    fun desktopSwipeControlsEnabled(baseEnabled: Boolean, support: ColorOsSupport): Boolean =
        baseEnabled && desktopSwipeSupported(support)

    /** 逻辑层桌面手势是否生效：原开关成立且系统满足 ColorOS 17+。 */
    fun desktopSwipeActive(baseActive: Boolean, support: ColorOsSupport): Boolean =
        baseActive && desktopSwipeSupported(support)

    /** 更多面板支持：不属于手势功能，没有 ColorOS 版本限制；非 ColorOS 仍由全局系统门禁禁用。 */
    fun morePanelSupported(support: ColorOsSupport): Boolean = support.isColorOs

    /** 更多面板「版本不支持」：没有版本限制；仅非 ColorOS 随全局系统门禁禁用。 */
    fun morePanelVersionUnsupported(support: ColorOsSupport): Boolean =
        !morePanelSupported(support)

    /** 更多面板控件可用性：原可用性成立且当前是 ColorOS（无版本限制）。 */
    fun morePanelControlsEnabled(baseEnabled: Boolean, support: ColorOsSupport): Boolean =
        baseEnabled && morePanelSupported(support)

    /** 灵动窗口支持：仅 ColorOS 17+（ColorOS 16 未验证）。 */
    fun floatPanelSupported(support: ColorOsSupport): Boolean = support.isColorOs17OrNewer

    /** 灵动窗口「版本不支持」：ColorOS 15/16 与非 ColorOS。 */
    fun floatPanelVersionUnsupported(support: ColorOsSupport): Boolean =
        !floatPanelSupported(support)

    /** 灵动窗口控件可用性：原可用性成立且系统满足 ColorOS 17+。 */
    fun floatPanelControlsEnabled(baseEnabled: Boolean, support: ColorOsSupport): Boolean =
        baseEnabled && floatPanelSupported(support)

    /** 逻辑层灵动窗口是否生效：原开关成立且系统满足 ColorOS 17+（旧配置在 15/16 上不生效）。 */
    fun floatPanelActive(baseActive: Boolean, support: ColorOsSupport): Boolean =
        baseActive && floatPanelSupported(support)

    /** 贴边白条「版本不支持」：非 ColorOS 17（含非 ColorOS 与 ColorOS 15/16）。 */
    fun floatHandleWhiteBarVersionUnsupported(support: ColorOsSupport): Boolean =
        !support.isColorOs17OrNewer

    /**
     * 贴边能力（贴边浮标整组、后台挂机、贴边数量、手动贴边等非手势功能）：ColorOS 16 及以上支持；
     * 日志显示 ColorOS 15 贴边全部不可用，非 ColorOS 也不支持。
     * 灵动窗口、除底角手势外的其它系统手势功能与贴边白条另要求 ColorOS 17+；
     * 底角手势单独要求 ColorOS 15+，不随本门禁放宽。
     */
    fun dockingSupported(support: ColorOsSupport): Boolean =
        support.isColorOs && (support.majorVersion ?: 0) >= 16

    /** 贴边「版本不支持」：ColorOS 15 / 非 ColorOS。 */
    fun dockingVersionUnsupported(support: ColorOsSupport): Boolean = !dockingSupported(support)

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

    /** 返回手势各控件的可用性：原可用性成立且系统满足 ColorOS 17+。 */
    fun predictiveBackControlsEnabled(baseEnabled: Boolean, support: ColorOsSupport): Boolean =
        baseEnabled && predictiveBackSupported(support)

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

    /** 贴边相关入口可用性（贴边浮标组、后台挂机、贴边数量等）：原可用性成立且满足 ColorOS 16+。 */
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

    /** 灵动通知（流体云通知）：仅 ColorOS 17+ 可用，15/16 与非 ColorOS 不可用。 */
    fun fluidCloudSupported(support: ColorOsSupport): Boolean = support.isColorOs17OrNewer

    /** 灵动通知「版本不支持」：ColorOS 15/16 与非 ColorOS。 */
    fun fluidCloudVersionUnsupported(support: ColorOsSupport): Boolean = !fluidCloudSupported(support)

    /** 灵动通知控件可用性：原可用性成立且系统满足 ColorOS 17+。 */
    fun fluidCloudControlsEnabled(baseEnabled: Boolean, support: ColorOsSupport): Boolean =
        baseEnabled && fluidCloudSupported(support)

    /** 逻辑层灵动通知是否生效：原开关成立且系统满足 ColorOS 17+（旧配置在 15/16 与非 ColorOS 上不生效）。 */
    fun fluidCloudActive(baseActive: Boolean, support: ColorOsSupport): Boolean =
        baseActive && fluidCloudSupported(support)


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

/**
 * ROM 世代判定。
 *
 * ColorOS 17 改了两处浮动窗口行为：
 *   1. 启动新窗口时会"避让"已有窗口（avoidOverlappingAreas），落点被推走；
 *   2. 迷你窗/贴边浮标改由状态机 switchState 恢复，toggleFlexibleWindow(包名) 为空调用。
 * 这些补丁只在 ColorOS 17 及以上启用；ColorOS 16 及更早保持模块原有逻辑，不做任何接管。
 *
 * 不能按 Android SDK >= 37 判定——非 ColorOS 的 Android 17 设备也会是 API 37，
 * 但它们不属于支持系统。真正的判定统一交给 [ColorOsPlatform]（ROM 属性 + 指纹）。
 */
internal object RomFlavor {
    val isColorOs17OrNewer: Boolean
        get() = ColorOsPlatform.isColorOs17OrNewer
}

/**
 * 统一启动层用到的后台启动 AppOp 纠正。
 *
 * 目标宿主一旦被系统判成 `RUN_ANY_IN_BACKGROUND: ignore`，连 uid 1000 的
 * `startForegroundService` 都会被拒（AMS 日志 "Background start not allowed"）。
 * 纠正入口是 [ensureAllowed]：任何工具目标服务首次启动失败时都可按需纠正再重试；
 * 开机另为识屏宿主 `com.coloros.colordirectservice` 预热一次（[ensure]）。
 *
 * 模块跑在 system_server 内，持有 `MANAGE_APP_OPS_MODES`；`setMode` 是系统接口，走反射。
 */
internal object ScreenIdentifyAppOps {
    private const val TAG = ModuleLog.TAG
    private const val OP_RUN_ANY_IN_BACKGROUND = "android:run_any_in_background"

    /** 开机给识屏宿主保底一次（保持原有诊断码不变）。 */
    fun ensure(context: Context?) {
        ensureAllowed(context, ToolLaunchPolicy.DIRECT_SERVICE_PACKAGE, "SCREEN_IDENTIFY")
    }

    /**
     * 确保目标应用允许后台运行；返回是否已经处于 allowed（或成功改成了 allowed）。
     * 目标不存在、读不到模式或写入失败返回 false。
     */
    fun ensureAllowed(context: Context?, packageName: String, tag: String): Boolean {
        if (context == null || packageName.isBlank()) return false
        val manager = runCatching { context.getSystemService(AppOpsManager::class.java) }.getOrNull()
        if (manager == null) {
            ModuleLog.debug(TAG) { tag + "_APPOPS_NO_MANAGER" }
            return false
        }
        val uid =
            runCatching {
                context.packageManager
                    .getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
                    .uid
            }.getOrNull()
        if (uid == null) {
            ModuleLog.debug(TAG) { tag + "_APPOPS_NO_HOST" }
            return false
        }
        val before = readMode(manager, uid, packageName)
        if (before == AppOpsManager.MODE_ALLOWED) {
            ModuleLog.debug(TAG) { tag + "_APPOPS_ALREADY_ALLOWED" }
            return true
        }
        val failure = writeAllowed(manager, uid, packageName)
        if (failure != null) {
            ModuleLog.debug(TAG) {
                tag + "_APPOPS_WRITE_FAILED_" + failure.javaClass.simpleName
            }
            return false
        }
        ModuleLog.info(tag + "_APPOPS_ALLOWED_" + (before ?: -1) + "_to_" + (readMode(manager, uid, packageName) ?: -1))
        return true
    }

    @Suppress("DEPRECATION")
    private fun readMode(manager: AppOpsManager, uid: Int, packageName: String): Int? =
        runCatching {
            manager.checkOpNoThrow(OP_RUN_ANY_IN_BACKGROUND, uid, packageName)
        }.getOrNull()

    /** 先试字符串重载，再退到 int 重载；两者都是系统接口，只能反射调用。 */
    private fun writeAllowed(manager: AppOpsManager, uid: Int, packageName: String): Throwable? =
        try {
            val byName =
                runCatching {
                    AppOpsManager::class.java.getMethod(
                        "setMode",
                        String::class.java,
                        Int::class.javaPrimitiveType,
                        String::class.java,
                        Int::class.javaPrimitiveType,
                    )
                }.getOrNull()
            if (byName != null) {
                byName.invoke(manager, OP_RUN_ANY_IN_BACKGROUND, uid, packageName, AppOpsManager.MODE_ALLOWED)
            } else {
                val op =
                    AppOpsManager::class.java
                        .getField("OP_RUN_ANY_IN_BACKGROUND")
                        .getInt(null)
                AppOpsManager::class.java
                    .getMethod(
                        "setMode",
                        Int::class.javaPrimitiveType,
                        Int::class.javaPrimitiveType,
                        String::class.java,
                        Int::class.javaPrimitiveType,
                    )
                    .invoke(manager, op, uid, packageName, AppOpsManager.MODE_ALLOWED)
            }
            null
        } catch (t: Throwable) {
            (t as? java.lang.reflect.InvocationTargetException)?.targetException ?: t
        }
}

/**
 * ColorOS 厂商小窗入口 `OplusZoomWindowManager.startZoomWindow` 的统一常量与反射调用。
 *
 * 常量是平台契约（Intent/Bundle 键名与取值），各启动入口（侧边栏工具、气泡、自由小窗、
 * ActivityStarter 改写）共用同一份，避免改一个键时漏改另一处。
 *
 * [start] 不吞反射/运行期异常：各调用方保留自己既有的 runCatching/日志/时间戳副作用，
 * 行为与整理前完全一致；返回码 >= 0 视为启动成功。
 */
internal object OplusZoomWindow {
    const val MANAGER_CLASS = "com.oplus.zoomwindow.OplusZoomWindowManager"
    const val START_METHOD = "startZoomWindow"

    /** Intent/Bundle 参数键（ColorOS 平台契约，不可改名）。 */
    const val EXTRA_WINDOW_MODE = "extra_window_mode"
    const val EXTRA_LAUNCH_DISPLAY_ID = "android.activity.launchDisplayId"
    const val EXTRA_ZOOM_LAUNCH_FLAGS = "android:activity.mZoomLaunchFlags"
    const val EXTRA_SPLASH_SCREEN_STYLE = "android.activity.splashScreenStyle"
    const val EXTRA_LAUNCH_SIDE = "start_zoom_at_other_side"
    const val EXTRA_WINDOWING_MODE = "android.activity.windowingMode"
    const val EXTRA_LAUNCH_SCENARIO = "androidx.activity.LaunchScenario"
    const val EXTRA_ADJUST_IME = "androidx.activity.AdjustInputMethod"

    /** ColorOS 多应用（分身）标记：把这次启动钉在指定 userId 实例上。 */
    const val EXTRA_CACHED_USER_ID = "oplus.intent.extra.cached_userId"

    const val WINDOW_MODE_ZOOM = 100
    const val LAUNCH_SIDE_LEFT = 13
    const val LAUNCH_SIDE_RIGHT = 14

    /**
     * 调用厂商服务开启小窗；manager 未就绪/返回负值视为失败。
     * 反射异常由调用方按各自既有策略处理（这样既不改变兜底日志，也保留失败后的清理动作）。
     */
    fun start(intent: Intent, options: Bundle, userId: Int, callingPackage: String): Boolean {
        val managerClass = Class.forName(MANAGER_CLASS)
        val manager = managerClass.getMethod("getInstance").invoke(null) ?: return false
        val method =
            managerClass.getMethod(
                START_METHOD,
                Intent::class.java,
                Bundle::class.java,
                Int::class.javaPrimitiveType,
                String::class.java,
            )
        val result = method.invoke(manager, intent, options, userId, callingPackage) as? Int
        return result != null && result >= 0
    }
}

/** 输入法 Insets 的只读快照：是否显示与屏幕坐标下的输入法边界。 */
internal data class ImeInsetsReading(val showing: Boolean, val frame: Any?)

/**
 * 可选读取 DisplayContent 的输入法 Insets 状态（显示状态 + 屏幕边界）。
 *
 * 输入法动画/窗口切换期间，单独的 WindowState 引用或它的触摸区可能短暂滞后；
 * InsetsStateController 的 IME 源是同一套 WMS 状态里的另一条独立信号，用来交叉
 * 验证和兜底。任何成员缺失、访问异常都只降级为 null，不阻断主 hook 的安装。
 */
internal class ColorOsImeInsetsAccess(displayContentClass: Class<*>) {
    private val controllerGetter: Method? =
        methodInHierarchy(displayContentClass, "getInsetsStateController")
    private val methodCache = ConcurrentHashMap<String, Any>()

    fun read(displayContent: Any): ImeInsetsReading? {
        val controller = controllerGetter?.let { call(it, displayContent) } ?: return null
        val provider =
            resolveCall(controller.javaClass, "getImeSourceProvider", controller) ?: return null
        val source = resolveCall(provider.javaClass, "getSource", provider)
        // 两个信号任一为真都按「输入法仍可见」处理，宁可保守。
        val reportedShowing = resolveCall(provider.javaClass, "isImeShowing", provider) as? Boolean
        val sourceVisible = source?.let { resolveCall(it.javaClass, "isVisible", it) } as? Boolean
        val showing = reportedShowing == true || sourceVisible == true
        val frame =
            source?.let { resolveCall(it.javaClass, "getFrame", it) }
                ?: resolveCall(provider.javaClass, "getFrame", provider)
        return ImeInsetsReading(showing, frame)
    }

    private fun resolveCall(targetClass: Class<*>, name: String, receiver: Any): Any? {
        val cacheKey = targetClass.name + "#" + name
        val cached = methodCache[cacheKey]
        val method =
            when (cached) {
                is Method -> cached
                NONE -> return null
                else -> {
                    val found = methodInHierarchy(targetClass, name)
                    methodCache[cacheKey] = found ?: NONE
                    found ?: return null
                }
            }
        return call(method, receiver)
    }

    private fun call(method: Method, receiver: Any): Any? =
        try {
            method.invoke(receiver)
        } catch (_: InvocationTargetException) {
            null
        } catch (_: IllegalAccessException) {
            null
        } catch (_: RuntimeException) {
            null
        }

    private companion object {
        val NONE = Any()

        fun methodInHierarchy(start: Class<*>, name: String): Method? {
            var type: Class<*>? = start
            while (type != null) {
                val current = type
                val method =
                    runCatching {
                        current.getDeclaredMethod(name).also { it.isAccessible = true }
                    }.getOrNull()
                if (method != null && method.parameterCount == 0) return method
                type = current.superclass
            }
            return null
        }
    }
}

/**
 * DisplayContent 上取输入法窗口：Android 17 走 `getImeWindow()`，旧版本只剩字段 `mInputMethodWindow`。
 *
 * 方法优先、字段兜底，两者都沿继承链找——厂商实现常把访问器放在父类里。
 */
internal class ColorOsDisplayContentImeAccess(
    displayContentClass: Class<*>,
    windowStateClass: Class<*>,
) {
    private val accessors: List<Accessor> =
        listOfNotNull(
                methodAccessor(displayContentClass, windowStateClass),
                fieldAccessor(displayContentClass, windowStateClass),
            )
            .ifEmpty { throw NoSuchMethodException("DisplayContent IME window accessor") }

    /** 优先访问器；访问器返回 null 时继续尝试旧字段，避免动画/切换瞬间误判。 */
    fun get(displayContent: Any): Any? {
        for (accessor in accessors) {
            accessor.get(displayContent)?.let { return it }
        }
        return null
    }

    /** 所有候选输入法窗口（方法结果与字段值去重），供调用方交叉验证。 */
    fun getAll(displayContent: Any): List<Any> {
        var result: MutableList<Any>? = null
        for (accessor in accessors) {
            val value = accessor.get(displayContent) ?: continue
            val list = result ?: ArrayList<Any>(accessors.size).also { result = it }
            if (list.none { it === value }) list.add(value)
        }
        return result ?: emptyList()
    }

    private fun methodAccessor(type: Class<*>, windowStateClass: Class<*>): Accessor? =
        walkHierarchy(type) { candidate ->
            val method = declaredMethod(candidate, "getImeWindow") ?: return@walkHierarchy null
            if (method.parameterCount != 0) return@walkHierarchy null
            if (!windowStateClass.isAssignableFrom(method.returnType)) return@walkHierarchy null
            method.apply { isAccessible = true }
            MethodAccessor(method)
        }

    private fun fieldAccessor(type: Class<*>, windowStateClass: Class<*>): Accessor? =
        walkHierarchy(type) { candidate ->
            val field = declaredField(candidate, "mInputMethodWindow") ?: return@walkHierarchy null
            if (!windowStateClass.isAssignableFrom(field.type)) return@walkHierarchy null
            field.apply { isAccessible = true }
            FieldAccessor(field)
        }

    private fun walkHierarchy(start: Class<*>, probe: (Class<*>) -> Accessor?): Accessor? {
        var type: Class<*>? = start
        while (type != null) {
            probe(type)?.let { return it }
            type = type.superclass
        }
        return null
    }

    private fun declaredMethod(type: Class<*>, name: String): Method? =
        try {
            type.getDeclaredMethod(name)
        } catch (_: NoSuchMethodException) {
            null
        }

    private fun declaredField(type: Class<*>, name: String): Field? =
        try {
            type.getDeclaredField(name)
        } catch (_: NoSuchFieldException) {
            null
        }

    private sealed interface Accessor {
        fun get(instance: Any): Any?
    }

    private class MethodAccessor(private val method: Method) : Accessor {
        override fun get(instance: Any): Any? =
            try {
                method.invoke(instance)
            } catch (failure: InvocationTargetException) {
                throw failure.targetException
            }
    }

    private class FieldAccessor(private val field: Field) : Accessor {
        override fun get(instance: Any): Any? = field.get(instance)
    }
}

/**
 * 读取「输入法避让后的任务边界」，这份结果与 Task 自己的布局边界是两回事。
 *
 * 每个任务现场取一次，不做缓存：输入法状态会变，缓存下来的边界会骗人。
 * 返回 null 表示当前没有避让。
 */
internal class ColorOsTaskImeBoundsAccess(
    taskClass: Class<*>,
    taskExtClass: Class<*>,
    boundsClass: Class<*>,
) {
    private val wrapperGetter = taskClass.callable("getWrapper")
    private val extensionGetter = wrapperGetter.returnType.callable("getExtImpl")
    private val imeBoundsGetter =
        taskExtClass.getMethod("getFlexibleTaskPosAfterIme").also { method ->
            method.apply { isAccessible = true }
            val boundsMatches = boundsClass.isAssignableFrom(method.returnType)
            val extensionMatches = extensionGetter.returnType.isAssignableFrom(taskExtClass)
            if (!boundsMatches || !extensionMatches) {
                throw NoSuchMethodException("Task IME bounds accessor signature")
            }
        }

    fun get(task: Any): Any? {
        val wrapper = wrapperGetter.call(task) ?: return null
        val extension = extensionGetter.call(wrapper) ?: return null
        return imeBoundsGetter.call(extension)
    }

    private fun Class<*>.callable(name: String): Method =
        getMethod(name).also { it.isAccessible = true }

    private fun Method.call(receiver: Any): Any? =
        try {
            invoke(receiver)
        } catch (failure: InvocationTargetException) {
            // 反射会把目标异常包一层，这里还原，调用方才能按原类型处理。
            throw failure.targetException
        }
}
