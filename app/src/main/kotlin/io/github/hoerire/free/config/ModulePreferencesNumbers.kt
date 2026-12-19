package io.github.hoerire.free.config

/**
 * 数值型设置的收口与换算，[ModulePreferences] 的同名成员转发到这里。
 *
 * 允许区间是对外引用的常量，只定义在 [ModulePreferences]；本对象按限定名引用，不另存一份数值，
 * 否则两处各改一半，收口结果会与界面滑条的范围不一致。
 * 换算函数一律先收口再折算，越界的输入值不会换算出越界或溢出的绘制参数。
 */
internal object ModulePreferencesNumbers {
    fun coercePredictiveBackSwipeDistanceDp(value: Int): Int =
        value.coerceIn(
            ModulePreferences.MIN_PREDICTIVE_BACK_SWIPE_DISTANCE_DP,
            ModulePreferences.MAX_PREDICTIVE_BACK_SWIPE_DISTANCE_DP,
        )

    fun coerceFloatHandleWhiteBarAlpha(value: Int): Int =
        value.coerceIn(
            ModulePreferences.MIN_FLOAT_HANDLE_WHITE_BAR_ALPHA,
            ModulePreferences.MAX_FLOAT_HANDLE_WHITE_BAR_ALPHA,
        )

    fun floatHandleWhiteBarOpacity(transparency: Int): Float =
        1f - coerceFloatHandleWhiteBarAlpha(transparency) / 100f

    fun coerceBubbleSizePercent(value: Int): Int =
        value.coerceIn(
            ModulePreferences.MIN_BUBBLE_SIZE_PERCENT,
            ModulePreferences.MAX_BUBBLE_SIZE_PERCENT,
        )

    fun coerceBubbleIconPercent(value: Int): Int =
        value.coerceIn(
            ModulePreferences.MIN_BUBBLE_ICON_PERCENT,
            ModulePreferences.MAX_BUBBLE_ICON_PERCENT,
        )

    fun coerceBubbleBadgePercent(value: Int): Int =
        value.coerceIn(
            ModulePreferences.MIN_BUBBLE_BADGE_PERCENT,
            ModulePreferences.MAX_BUBBLE_BADGE_PERCENT,
        )

    fun coerceBubbleTimeoutSeconds(value: Int): Int =
        value.coerceIn(
            ModulePreferences.MIN_BUBBLE_TIMEOUT_SECONDS,
            ModulePreferences.MAX_BUBBLE_TIMEOUT_SECONDS,
        )

    fun coerceBubblePreviewAlpha(value: Int): Int =
        value.coerceIn(
            ModulePreferences.MIN_BUBBLE_PREVIEW_ALPHA,
            ModulePreferences.MAX_BUBBLE_PREVIEW_ALPHA,
        )

    fun coerceStatusScrollRounds(value: Int): Int =
        value.coerceIn(
            ModulePreferences.MIN_STATUS_SCROLL_ROUNDS,
            ModulePreferences.MAX_STATUS_SCROLL_ROUNDS,
        )

    fun coerceStatusScrollSpeed(value: Int): Int =
        value.coerceIn(
            ModulePreferences.MIN_STATUS_SCROLL_SPEED,
            ModulePreferences.MAX_STATUS_SCROLL_SPEED,
        )

    fun coerceStatusTickerDwellSeconds(value: Int): Int =
        value.coerceIn(
            ModulePreferences.MIN_STATUS_TICKER_DWELL_SECONDS,
            ModulePreferences.MAX_STATUS_TICKER_DWELL_SECONDS,
        )

    fun coerceRadialRadiusPercent(value: Int): Int =
        value.coerceIn(
            ModulePreferences.MIN_RADIAL_RADIUS_PERCENT,
            ModulePreferences.MAX_RADIAL_RADIUS_PERCENT,
        )

    fun coerceCornerTriggerRangeDp(value: Int): Int =
        value.coerceIn(
            ModulePreferences.MIN_CORNER_TRIGGER_RANGE_DP,
            ModulePreferences.MAX_CORNER_TRIGGER_RANGE_DP,
        )

    fun coerceRadialHitRangeDp(value: Int): Int =
        value.coerceIn(
            ModulePreferences.MIN_RADIAL_HIT_RANGE_DP,
            ModulePreferences.MAX_RADIAL_HIT_RANGE_DP,
        )

    fun coerceRadialIconSizeDp(value: Int): Int =
        value.coerceIn(
            ModulePreferences.MIN_RADIAL_ICON_SIZE_DP,
            ModulePreferences.MAX_RADIAL_ICON_SIZE_DP,
        )

    fun coerceRadialExpandDurationMs(value: Int): Int =
        value.coerceIn(
            ModulePreferences.MIN_RADIAL_DURATION_MS,
            ModulePreferences.MAX_RADIAL_DURATION_MS,
        )

    fun coerceRadialRetractDurationMs(value: Int): Int =
        value.coerceIn(
            ModulePreferences.MIN_RADIAL_DURATION_MS,
            ModulePreferences.MAX_RADIAL_DURATION_MS,
        )

    fun coerceFloatHandleMaxCount(value: Int): Int =
        value.coerceIn(
            ModulePreferences.MIN_FLOAT_HANDLE_MAX_COUNT,
            ModulePreferences.MAX_FLOAT_HANDLE_MAX_COUNT,
        )

    fun coerceZoomMaxWindowCount(value: Int): Int =
        value.coerceIn(
            ModulePreferences.MIN_ZOOM_MAX_WINDOW_COUNT,
            ModulePreferences.MAX_ZOOM_MAX_WINDOW_COUNT,
        )

    fun coerceBackdropLevel(value: Int): Int =
        value.coerceIn(ModulePreferences.MIN_BACKDROP_LEVEL, ModulePreferences.MAX_BACKDROP_LEVEL)

    fun backdropShadeAlpha(level: Int): Float =
        (-coerceBackdropLevel(level).coerceAtMost(0)).toFloat() /
            -ModulePreferences.MIN_BACKDROP_LEVEL

    fun backdropBlurDp(level: Int): Int =
        coerceBackdropLevel(level).coerceAtLeast(0) * ModulePreferences.MAX_RADIAL_BLUR_DP /
            ModulePreferences.MAX_BACKDROP_LEVEL
}
