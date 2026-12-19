package io.github.hoerire.free.config

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 收口与换算的边界：区间内原样返回，区间外夹到端点，极值不溢出，默认值落在区间内。
 *
 * 上下限写成字面量而不引用常量：收口区间一旦收窄，已保存的设置读出时就会被改写，
 * 因此区间值被改动时用例必须失败。
 */
class ModulePreferencesNumbersTest {
    private class Range(
        val name: String,
        val coerce: (Int) -> Int,
        val min: Int,
        val max: Int,
        val default: Int,
    )

    private val ranges =
        listOf(
            Range(
                "coercePredictiveBackSwipeDistanceDp",
                ModulePreferences::coercePredictiveBackSwipeDistanceDp,
                16, 200, ModulePreferences.DEFAULT_PREDICTIVE_BACK_SWIPE_DISTANCE_DP,
            ),
            Range(
                "coerceFloatHandleWhiteBarAlpha", ModulePreferences::coerceFloatHandleWhiteBarAlpha,
                0, 100, ModulePreferences.DEFAULT_FLOAT_HANDLE_WHITE_BAR_ALPHA,
            ),
            Range(
                "coerceBubbleSizePercent", ModulePreferences::coerceBubbleSizePercent,
                60, 140, ModulePreferences.DEFAULT_BUBBLE_SIZE_PERCENT,
            ),
            Range(
                "coerceBubbleIconPercent", ModulePreferences::coerceBubbleIconPercent,
                60, 150, ModulePreferences.DEFAULT_BUBBLE_ICON_PERCENT,
            ),
            Range(
                "coerceBubbleBadgePercent", ModulePreferences::coerceBubbleBadgePercent,
                50, 180, ModulePreferences.DEFAULT_BUBBLE_BADGE_PERCENT,
            ),
            Range(
                "coerceBubbleTimeoutSeconds", ModulePreferences::coerceBubbleTimeoutSeconds,
                3, 60, ModulePreferences.DEFAULT_BUBBLE_TIMEOUT_SECONDS,
            ),
            Range(
                "coerceBubblePreviewAlpha", ModulePreferences::coerceBubblePreviewAlpha,
                35, 100, ModulePreferences.DEFAULT_BUBBLE_PREVIEW_ALPHA,
            ),
            Range(
                "coerceStatusScrollRounds", ModulePreferences::coerceStatusScrollRounds,
                1, 5, ModulePreferences.DEFAULT_STATUS_SCROLL_ROUNDS,
            ),
            Range(
                "coerceStatusScrollSpeed", ModulePreferences::coerceStatusScrollSpeed,
                100, 500, ModulePreferences.DEFAULT_STATUS_SCROLL_SPEED,
            ),
            Range(
                "coerceStatusTickerDwellSeconds", ModulePreferences::coerceStatusTickerDwellSeconds,
                1, 15, ModulePreferences.DEFAULT_STATUS_TICKER_DWELL_SECONDS,
            ),
            Range(
                "coerceRadialRadiusPercent", ModulePreferences::coerceRadialRadiusPercent,
                70, 140, ModulePreferences.DEFAULT_RADIAL_RADIUS_PERCENT,
            ),
            Range(
                "coerceCornerTriggerRangeDp", ModulePreferences::coerceCornerTriggerRangeDp,
                24, 160, ModulePreferences.DEFAULT_CORNER_TRIGGER_RANGE_DP,
            ),
            Range(
                "coerceRadialHitRangeDp", ModulePreferences::coerceRadialHitRangeDp,
                40, 220, ModulePreferences.DEFAULT_RADIAL_HIT_RANGE_DP,
            ),
            Range(
                "coerceRadialIconSizeDp", ModulePreferences::coerceRadialIconSizeDp,
                32, 56, ModulePreferences.DEFAULT_RADIAL_ICON_SIZE_DP,
            ),
            Range(
                "coerceRadialExpandDurationMs", ModulePreferences::coerceRadialExpandDurationMs,
                100, 1000, ModulePreferences.DEFAULT_RADIAL_EXPAND_DURATION_MS,
            ),
            Range(
                "coerceRadialRetractDurationMs", ModulePreferences::coerceRadialRetractDurationMs,
                100, 1000, ModulePreferences.DEFAULT_RADIAL_RETRACT_DURATION_MS,
            ),
            Range(
                "coerceFloatHandleMaxCount", ModulePreferences::coerceFloatHandleMaxCount,
                2, 12, ModulePreferences.DEFAULT_FLOAT_HANDLE_MAX_COUNT,
            ),
            Range(
                "coerceZoomMaxWindowCount", ModulePreferences::coerceZoomMaxWindowCount,
                1, 12, ModulePreferences.DEFAULT_ZOOM_MAX_WINDOW_COUNT,
            ),
            Range(
                "coerceBackdropLevel", ModulePreferences::coerceBackdropLevel,
                -100, 100, ModulePreferences.DEFAULT_BACKDROP_LEVEL,
            ),
        )

    @Test
    fun valuesInsideRangeAreReturnedUnchanged() {
        ranges.forEach { range ->
            val inside =
                listOf(
                    range.min,
                    range.min + 1,
                    (range.min + range.max) / 2,
                    range.max - 1,
                    range.max,
                )
            inside.forEach { value ->
                assertEquals(range.name, value, range.coerce(value))
            }
        }
    }

    @Test
    fun valuesOutsideRangeAreClampedToTheNearestBound() {
        ranges.forEach { range ->
            assertEquals(range.name, range.min, range.coerce(range.min - 1))
            assertEquals(range.name, range.max, range.coerce(range.max + 1))
            assertEquals(range.name, range.min, range.coerce(Int.MIN_VALUE))
            assertEquals(range.name, range.max, range.coerce(Int.MAX_VALUE))
        }
    }

    @Test
    fun defaultsFallInsideTheirRanges() {
        ranges.forEach { range ->
            assertEquals(range.name, range.default, range.coerce(range.default))
        }
    }

    @Test
    fun whiteBarOpacityRunsFromOpaqueToTransparent() {
        assertEquals(1f, ModulePreferences.floatHandleWhiteBarOpacity(0), 0f)
        assertEquals(0.5f, ModulePreferences.floatHandleWhiteBarOpacity(50), 0.0001f)
        assertEquals(0f, ModulePreferences.floatHandleWhiteBarOpacity(100), 0f)
    }

    @Test
    fun conversionsClampInputFirstSoExtremeValuesStayInBounds() {
        assertEquals(1f, ModulePreferences.floatHandleWhiteBarOpacity(-1), 0f)
        assertEquals(1f, ModulePreferences.floatHandleWhiteBarOpacity(Int.MIN_VALUE), 0f)
        assertEquals(0f, ModulePreferences.floatHandleWhiteBarOpacity(Int.MAX_VALUE), 0f)
        assertEquals(1f, ModulePreferences.backdropShadeAlpha(Int.MIN_VALUE), 0f)
        assertEquals(0f, ModulePreferences.backdropShadeAlpha(Int.MAX_VALUE), 0f)
        assertEquals(0, ModulePreferences.backdropBlurDp(Int.MIN_VALUE))
        assertEquals(
            ModulePreferences.MAX_RADIAL_BLUR_DP,
            ModulePreferences.backdropBlurDp(Int.MAX_VALUE),
        )
    }
}
