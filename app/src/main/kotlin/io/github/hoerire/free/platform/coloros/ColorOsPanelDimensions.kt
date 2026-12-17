package io.github.hoerire.free.platform.coloros

import io.github.hoerire.free.window.AllAppsPanelGeometry
import kotlin.math.roundToInt

/**
 * 侧边栏「全部」面板尺寸的宿主资源解析与低版本回退（纯逻辑，可单测）。
 *
 * ColorOS 17 侧边栏同时提供 all_app_panel_height_small_portrait（578dp）等 5 个 dimen；
 * ColorOS 15（已核对 15.5.7 侧边栏 APK 的 resources.arsc 与 classes.dex 的
 * AllAppPanelView.initPanelSize）只有 all_app_panel_max_width / max_height /
 * margin_min / margin_max 四个，没有 height_small_portrait：15 在普通竖屏下用的是
 * min(max_height, 屏幕高度 * 0.6)，并相对屏幕垂直居中，而不是直接铺满 max_height。
 * 把 15 的竖屏高度简单等同于 max_height 会让独立窗口卡片比原厂内容高出一截，
 * 嵌套在里面的原厂全屏容器按自己的全屏坐标摆放内容后，就会出现顶部大片空白、
 * 底部列表被裁断。任何单个 dimen 缺失都不应让整个原生会话抛
 * SIDEBAR_RESOURCE_MISSING 而回退兜底面板：先读主资源，缺失时按版本特征回退，
 * 最后用按 density 换算的合理默认值。
 */
internal object ColorOsPanelDimensions {
    const val MAX_WIDTH = "all_app_panel_max_width"
    const val MAX_HEIGHT = "all_app_panel_max_height"
    const val PORTRAIT_HEIGHT = "all_app_panel_height_small_portrait"
    const val MARGIN_MIN = "all_app_panel_margin_min"
    const val MARGIN_MAX = "all_app_panel_margin_max"

    /**
     * ColorOS 15 AllAppPanelView 普通竖屏分支的固定系数：
     * panelHeight = min(all_app_panel_max_height, displayHeight * 0.6)，panelTop = (displayHeight - panelHeight) / 2。
     */
    const val LEGACY_PORTRAIT_HEIGHT_RATIO = 0.6f
    const val PORTRAIT_RATIO_FALLBACK = "PANEL_DIMEN_FALLBACK_" + PORTRAIT_HEIGHT + "_RATIO_60"

    private const val GAP_FALLBACK_ALIAS = "panel_gap_small_screen"
    private const val GAP_FALLBACK_SECONDARY = "panel_gap_horizontal"

    /** 每个逻辑尺寸的候选资源名（按优先级）。 */
    private val CANDIDATES: Map<String, List<String>> = linkedMapOf(
        MAX_WIDTH to listOf(MAX_WIDTH),
        MAX_HEIGHT to listOf(MAX_HEIGHT),
        PORTRAIT_HEIGHT to listOf(PORTRAIT_HEIGHT),
        MARGIN_MIN to listOf(MARGIN_MIN),
        MARGIN_MAX to listOf(MARGIN_MAX),
    )

    private const val DEFAULT_MAX_WIDTH_DP = 360
    private const val DEFAULT_MAX_HEIGHT_DP = 640
    private const val DEFAULT_PORTRAIT_HEIGHT_DP = 578
    private const val DEFAULT_MIN_MARGIN_DP = 16
    private const val DEFAULT_MAX_MARGIN_DP = 40
    private const val DEFAULT_GAP_DP = 12

    /** 主资源缺失时的默认尺寸（dp，对齐 ColorOS 17 参考值）。 */
    private val DEFAULTS_DP: Map<String, Int> = mapOf(
        MAX_WIDTH to DEFAULT_MAX_WIDTH_DP,
        MAX_HEIGHT to DEFAULT_MAX_HEIGHT_DP,
        PORTRAIT_HEIGHT to DEFAULT_PORTRAIT_HEIGHT_DP,
        MARGIN_MIN to DEFAULT_MIN_MARGIN_DP,
        MARGIN_MAX to DEFAULT_MAX_MARGIN_DP,
    )

    data class Resolution(
        val maxWidth: Int,
        val maxHeight: Int,
        val portraitHeight: Int,
        val minMargin: Int,
        val maxMargin: Int,
        /** 每个发生回退的尺寸对应一条可写入日志的诊断码；正常读到宿主值时不产生。 */
        val fallbacks: List<String>,
        /**
         * 宿主没有提供 small_portrait dimen（ColorOS 15）时非空：
         * 竖屏高度按屏幕高度 * 该系数 计算，并以 maxHeight 封顶；ColorOS 17 为 null，直接用 portraitHeight。
         */
        val portraitHeightRatio: Float? = null,
    ) {
        fun toGeometry(gap: Int): AllAppsPanelGeometry.Dimensions =
            AllAppsPanelGeometry.Dimensions(
                maxWidth,
                maxHeight,
                portraitHeight,
                minMargin,
                maxMargin,
                gap,
                portraitHeightRatio,
            )
    }

    data class GapResolution(val pixels: Int, val fallback: String?)

    /**
     * @param readPixels 按资源名读取宿主 dimen 像素值；找不到或不可用时返回 null。
     * @param density 宿主 displayMetrics.density，仅用于最终默认值换算。
     */
    fun resolve(readPixels: (String) -> Int?, density: Float): Resolution {
        val scale = usableDensity(density)
        val values = LinkedHashMap<String, Int>()
        val hostRead = HashSet<String>()
        val fallbacks = ArrayList<String>()
        var portraitRatio: Float? = null
        for ((logical, candidates) in CANDIDATES) {
            val primary = candidates.first()
            var foundName: String? = null
            var foundPx: Int? = null
            for (candidate in candidates) {
                val px = readPixels(candidate)
                if (px != null && px > 0) {
                    foundName = candidate
                    foundPx = px
                    break
                }
            }
            val px = foundPx
            if (px != null) {
                values[logical] = px
                hostRead.add(logical)
                if (foundName != primary) {
                    fallbacks.add("PANEL_DIMEN_FALLBACK_" + logical + "_ALIAS_" + foundName + "_" + px)
                }
            } else if (logical == PORTRAIT_HEIGHT && MAX_HEIGHT in hostRead) {
                // ColorOS 15 资源集：没有 small_portrait，但宿主提供了 max_height。
                // 竖屏高度不是 max_height，而是 min(max_height, 屏幕高度 * 0.6)。
                values[logical] = values.getValue(MAX_HEIGHT)
                portraitRatio = LEGACY_PORTRAIT_HEIGHT_RATIO
                fallbacks.add(PORTRAIT_RATIO_FALLBACK)
            } else {
                val fallbackPx = (DEFAULTS_DP.getValue(logical) * scale).roundToInt().coerceAtLeast(1)
                values[logical] = fallbackPx
                fallbacks.add("PANEL_DIMEN_FALLBACK_" + logical + "_DEFAULT_" + fallbackPx)
            }
        }
        return Resolution(
            maxWidth = values.getValue(MAX_WIDTH),
            maxHeight = values.getValue(MAX_HEIGHT),
            portraitHeight = values.getValue(PORTRAIT_HEIGHT),
            minMargin = values.getValue(MARGIN_MIN),
            maxMargin = values.getValue(MARGIN_MAX),
            fallbacks = fallbacks,
            portraitHeightRatio = portraitRatio,
        )
    }

    /**
     * 面板间距仍优先使用宿主 getPanelGap() 的返回值；只有方法调用失败（传入 null/负值）时，
     * 才依次读宿主 panel_gap_* 资源，最后落到 12dp 默认值。
     */
    fun resolveGap(hostPixels: Int?, readPixels: (String) -> Int?, density: Float): GapResolution {
        if (hostPixels != null && hostPixels >= 0) return GapResolution(hostPixels, null)
        for (name in listOf(GAP_FALLBACK_ALIAS, GAP_FALLBACK_SECONDARY)) {
            val px = readPixels(name)
            if (px != null && px > 0) {
                return GapResolution(px, "PANEL_DIMEN_FALLBACK_panel_gap_ALIAS_" + name + "_" + px)
            }
        }
        val fallbackPx = (DEFAULT_GAP_DP * usableDensity(density)).roundToInt().coerceAtLeast(1)
        return GapResolution(fallbackPx, "PANEL_DIMEN_FALLBACK_panel_gap_DEFAULT_" + fallbackPx)
    }

    private fun usableDensity(density: Float): Float =
        if (density.isFinite() && density > 0f) density else 1f
}
