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
 * - 流体云：hook/icon/NotificationGlyphRenderer 按同一顺序取图，产出交给厂商胶囊解析器的 Icon。
 *
 * 回退顺序与状态栏的通知图标同源：通知自带的 smallIcon 优先，取不到才用调用方的备用图标
 * （气泡 payload 的头像 → 通知小图标 → 应用图标那一串）；单色取图失败一律退回原图，
 * 绝不让图标位空掉。
 */
internal object NotificationGlyphSource {

    /** 图标来自哪里。 */
    enum class Origin {
        /** 通知自带的 smallIcon：与状态栏的通知图标同源。 */
        SMALL_ICON,

        /** 调用方的备用图标：滚动通知为气泡 payload.icon（头像 → 通知小图标 → 应用图标）。 */
        FALLBACK_ICON,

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
