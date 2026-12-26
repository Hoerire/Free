package io.github.hoerire.free.logic.icon

import io.github.hoerire.free.config.StatusTickerIconMode
import kotlin.math.roundToInt

// 通知左侧图标的同源选择：滚动通知与流体云胶囊共用「用哪张图、按什么样式出图」的判断。

/**
 * 通知左侧图标的同源选择（纯逻辑，不依赖 android.*，可在 JVM 单测验证）。
 *
 * 滚动通知与流体云胶囊共用这一处判断。取图本身（加载 Drawable、单色渲染、栅格化）由各自的
 * 调用方完成，这里只决定顺序与开关：
 * - 滚动通知：smallIcon 由 StatusTickerNotificationReader 加载，备用图标是气泡的 payload.icon，
 *   出图在 StatusScrollIconSlot；
 * - 流体云：hook/icon/NotificationGlyphRenderer 产出交给厂商胶囊解析器的 Icon。单色样式按 [pick]
 *   的同一顺序取图后走单色渲染；跟随系统时走 [pickOriginalForCapsule]，优先彩色应用图标
 *   （状态栏 smallIcon 多是纯白 alpha 蒙版，直接交给厂商胶囊插件会变成白底白点）。
 *
 * 滚动通知与单色出图的回退顺序与状态栏的通知图标同源：通知自带的 smallIcon 优先，取不到才用
 * 调用方的备用图标（气泡 payload 的头像 → 通知小图标 → 应用图标那一串）；单色取图失败一律退回原图，
 * 绝不让图标位空掉。流体云胶囊跟随系统另有 [pickOriginalForCapsule]：优先系统提供的彩色通知图标，
 * 再退应用图标/备用图标。
 */
internal object NotificationGlyphSource {

    /** 图标来自哪里。 */
    enum class Origin {
        /** 通知自带的 smallIcon：与状态栏的通知图标同源。 */
        SMALL_ICON,

        /** 调用方的备用图标：滚动通知为气泡 payload.icon（头像 → 通知小图标 → 应用图标）。 */
        FALLBACK_ICON,

        /** 通知 extras 里系统/应用提供的彩色通知图标（oplus_small_icon，状态栏原图同源）。 */
        NOTIFICATION_ICON,

        /** 应用本身的彩色图标：没有系统彩色通知图标时的胶囊兜底（见 [pickOriginalForCapsule]）。 */
        APP_ICON,

        /** 两张都没有：不显示图标。 */
        NONE,
    }

    /** 取图结果：选中的图（没有时为 null）与它的来源。 */
    data class Picked<T>(
        val icon: T?,
        val origin: Origin,
    ) {
        /** 是否有图可画。 */
        val present: Boolean get() = origin != Origin.NONE
    }

    /**
     * 同源取图：通知自带的 smallIcon 优先，取不到才退回备用图标。
     *
     * 两个读取器按需调用：smallIcon 取到时不再触碰备用图标，与滚动通知原先的
     * `smallIconOf(sbn) ?: payload.icon` 逐项一致（流体云的备用图标要查 PackageManager，
     * 绝大多数通知都有 smallIcon，不能每条都白算一遍）。
     */
    fun <T> pick(
        smallIcon: () -> T?,
        fallbackIcon: () -> T?,
    ): Picked<T> {
        val small = smallIcon()
        if (small != null) return Picked(small, Origin.SMALL_ICON)
        val fallback = fallbackIcon()
        return Picked(fallback, if (fallback != null) Origin.FALLBACK_ICON else Origin.NONE)
    }

    /**
     * 胶囊左侧图标的出图方式。
     *
     * [ORIGINAL]：原色原图（跟随系统，或 ROM 不支持单色）；[MONOCHROME]：经单色渲染链路出字形。
     */
    enum class CapsuleGlyph {
        /** 原色原图：不走单色渲染，也不会进入单色渲染器的占位气泡回退。 */
        ORIGINAL,

        /** 单色字形：与滚动通知同一条单色渲染链路。 */
        MONOCHROME,
    }

    /**
     * 胶囊图标最终产出的一类结果（纯逻辑计划，渲染由 hook/icon 执行）。
     *
     * 单色模式下即使单色提取失败/渲染器缺席也只会落到 [MONOCHROME_FALLBACK_SOURCE] 或
     * [MONOCHROME_FALLBACK_PLACEHOLDER]，绝不会回到 [ORIGINAL_ICON] 泄漏彩色原图。
     */
    enum class CapsuleIconOutcome {
        /** 跟随系统（或 ROM 不支持单色）：原色原图。 */
        ORIGINAL_ICON,

        /** 单色渲染器成功产出单色字形。 */
        MONOCHROME_RENDERED,

        /** 单色提取失败但还有来源图：用其轮廓染成单色字形。 */
        MONOCHROME_FALLBACK_SOURCE,

        /** 单色提取失败且完全没有来源图：中性单色占位字形。 */
        MONOCHROME_FALLBACK_PLACEHOLDER,
    }

    /**
     * 生效的图标样式：非 ColorOS 17 即使配置为单色也按「跟随系统」。
     *
     * 与 ColorOsSupportPolicy.effectiveTickerIconMode 是同一条规则；逻辑层不引用 platform/，
     * 由调用方把 ROM 支持情况作为输入传入。
     */
    fun effectiveMode(
        configuredMode: StatusTickerIconMode,
        monoSupported: Boolean,
    ): StatusTickerIconMode =
        if (monoSupported) configuredMode else StatusTickerIconMode.FollowSystem

    /**
     * 是否尝试单色出图：样式为单色且 ROM 支持。
     *
     * 单色渲染器是否可用要在出图时再确认（SystemUI 里滚动通知先于单色图标钩子装配，
     * 选图时渲染器可能尚未登记）；渲染器缺席或没出图都退回原图栅格化，
     * 这一条回退在调用方的出图代码里，与滚动通知的 StatusScrollIconSlot 一致。
     */
    fun wantsMonochrome(
        mode: StatusTickerIconMode,
        monoSupported: Boolean,
    ): Boolean = mode != StatusTickerIconMode.FollowSystem && monoSupported

    /**
     * 流体云胶囊左侧图标的出图方式。
     *
     * 只有「配置为单色且 ROM 支持」才走单色渲染；跟随系统（或 ROM 不支持）一律出原色原图，
     * 不进入单色渲染器，也不会触发它的占位气泡回退。
     */
    fun capsuleGlyph(
        configuredMode: StatusTickerIconMode,
        monoSupported: Boolean,
    ): CapsuleGlyph =
        if (wantsMonochrome(effectiveMode(configuredMode, monoSupported), monoSupported)) {
            CapsuleGlyph.MONOCHROME
        } else {
            CapsuleGlyph.ORIGINAL
        }

    /**
     * 胶囊图标最终产出计划：单色模式下 [monoRendered] 为假时按有没有来源图选择单色兜底，
     * 不返回 [CapsuleIconOutcome.ORIGINAL_ICON]；只有非单色（跟随系统 / ROM 不支持）才出原色原图。
     */
    fun capsuleIconOutcome(
        configuredMode: StatusTickerIconMode,
        monoSupported: Boolean,
        monoRendered: Boolean,
        sourceAvailable: Boolean,
    ): CapsuleIconOutcome {
        if (capsuleGlyph(configuredMode, monoSupported) != CapsuleGlyph.MONOCHROME) {
            return CapsuleIconOutcome.ORIGINAL_ICON
        }
        if (monoRendered) return CapsuleIconOutcome.MONOCHROME_RENDERED
        return if (sourceAvailable) {
            CapsuleIconOutcome.MONOCHROME_FALLBACK_SOURCE
        } else {
            CapsuleIconOutcome.MONOCHROME_FALLBACK_PLACEHOLDER
        }
    }

    /** 系统彩色通知图标候选（oplus_small_icon）算「完整彩色图标」的最小不透明覆盖率。 */
    const val EXTRA_ICON_MIN_OPAQUE_RATIO = 0.55f

    /** 完整彩色图标候选的最小平均饱和度：纯白/黑字形蒙版（如 ColorOS 的应用前景图）不算完整彩色图标。 */
    const val EXTRA_ICON_MIN_SATURATION = 0.12f

    /**
     * 通知 extras 里的 oplus_small_icon 是否可作为胶囊跟随系统的完整彩色图标。
     *
     * ColorOS 17 会在通知 extras 里同时写 `oplus_small_icon` 与 `oplus_smallicon_use_app_icon`：
     * - `oplus_smallicon_use_app_icon=true`：系统状态栏要显示彩色应用图标，此时的 `oplus_small_icon`
     *   往往是应用的自适应前景/单色字形资源（微信、DSH 实测是白色气泡/鲸鱼字形），不能直接用；
     * - 只有未要求用应用图标、且候选确为完整彩色图标（不透明覆盖够大、有彩度）时才用；
     *   否则交给调用方回退应用图标（按系统同款 22% 圆角方形栅格化）或备用图。
     */
    fun canUseExtraCapsuleIcon(
        useAppIconFlag: Boolean,
        extraIconAvailable: Boolean,
        opaqueRatio: Float,
        averageSaturation: Float,
    ): Boolean =
        !useAppIconFlag &&
            extraIconAvailable &&
            opaqueRatio >= EXTRA_ICON_MIN_OPAQUE_RATIO &&
            averageSaturation >= EXTRA_ICON_MIN_SATURATION

    /**
     * 胶囊跟随系统时的取图顺序：优先合格的完整彩色通知图标（若调用方判定允许，见
     * [canUseExtraCapsuleIcon]），取不到再退应用本身的彩色图标，最后退回备用图标
     * （头像 → 通知小图标 → 应用图标）。
     *
     * 不能直接交状态栏用的通知小图标（notification.smallIcon，通常是纯白 alpha 蒙版）：
     * 厂商胶囊插件（gv1.g）会把亮色/白色小图标配上一层白色圆形底，纯白蒙版因此变成白底白点；
     * 也不直接用 LauncherApps 的桌面图标（ColorOS 桌面形状圆角更大约 29%，胶囊里显得像多边形）。
     * 滚动通知仍走 [pick]（smallIcon 优先），不受影响。
     */
    fun <T> pickOriginalForCapsule(
        systemIcon: () -> T?,
        appIcon: () -> T?,
        fallbackIcon: () -> T?,
    ): Picked<T> {
        val system = systemIcon()
        if (system != null) return Picked(system, Origin.NOTIFICATION_ICON)
        val app = appIcon()
        if (app != null) return Picked(app, Origin.APP_ICON)
        val fallback = fallbackIcon()
        return Picked(fallback, if (fallback != null) Origin.FALLBACK_ICON else Origin.NONE)
    }

    /**
     * 胶囊跟随系统图标的圆角比例（相对边长）：与系统状态栏彩色通知图标/滚动通知同一比例，
     * 约 22% 的圆角方形（ColorOS 状态栏原图约 6–7px/30px 量级，实测 42px 图标约 9px 圆角）。
     */
    const val CAPSULE_ORIGINAL_CORNER_RATIO = 0.22f

    /** 流体云胶囊图标的栅格边长（dp）：略大于胶囊里的图标槽，给插件的缩放留余量。 */
    const val CAPSULE_RASTER_DP = 32

    /** 栅格边长的下限（像素）：不低于滚动通知的 72px，低密度设备上也不糊。 */
    const val CAPSULE_RASTER_MIN_PX = 72

    /** 栅格边长的上限（像素）。 */
    const val CAPSULE_RASTER_MAX_PX = 192

    /**
     * 流体云胶囊图标的栅格边长（像素）：按密度换算后夹在 [CAPSULE_RASTER_MIN_PX] 与
     * [CAPSULE_RASTER_MAX_PX] 之间；密度无效（NaN、非正数）时取下限。
     */
    fun capsuleRasterPx(density: Float): Int {
        val scaled =
            if (density.isFinite() && density > 0f) {
                (CAPSULE_RASTER_DP * density).roundToInt()
            } else {
                CAPSULE_RASTER_MIN_PX
            }
        return scaled.coerceIn(CAPSULE_RASTER_MIN_PX, CAPSULE_RASTER_MAX_PX)
    }
}
