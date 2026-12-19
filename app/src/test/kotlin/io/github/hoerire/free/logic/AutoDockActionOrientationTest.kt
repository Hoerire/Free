package io.github.hoerire.free.logic

import io.github.hoerire.free.logic.window.AutoDockActionOrientation.LANDSCAPE
import io.github.hoerire.free.logic.window.AutoDockActionOrientation.PORTRAIT
import io.github.hoerire.free.logic.window.AutoDockActionOrientation.SOURCE_BOUNDS
import io.github.hoerire.free.logic.window.AutoDockActionOrientation.SOURCE_CONFIGURATION
import io.github.hoerire.free.logic.window.AutoDockActionOrientation.SOURCE_DECLARED
import io.github.hoerire.free.logic.window.AutoDockActionOrientation.SOURCE_NONE
import io.github.hoerire.free.logic.window.AutoDockActionOrientation.SOURCE_REMEMBERED
import io.github.hoerire.free.logic.window.AutoDockActionOrientation.UNSPECIFIED
import org.junit.Assert.assertEquals
import org.junit.Test
import io.github.hoerire.free.logic.window.AutoDockActionOrientation

class AutoDockActionOrientationTest {

    private fun resolve(
        remembered: Int = UNSPECIFIED,
        declared: Int = UNSPECIFIED,
        fromConfiguration: Int = UNSPECIFIED,
        fromBounds: Int = UNSPECIFIED,
        reads: MutableList<String> = mutableListOf(),
    ): AutoDockActionOrientation.Choice =
        AutoDockActionOrientation.resolve(
            remembered = {
                reads += "remembered"
                remembered
            },
            declared = {
                reads += "declared"
                declared
            },
            fromConfiguration = {
                reads += "config"
                fromConfiguration
            },
            fromBounds = {
                reads += "bounds"
                fromBounds
            },
        )

    @Test
    fun orientationRecordedInTheForegroundComesFirst() {
        val reads = mutableListOf<String>()
        val choice = resolve(remembered = PORTRAIT, declared = LANDSCAPE, reads = reads)

        assertEquals(PORTRAIT, choice.orientation)
        assertEquals(SOURCE_REMEMBERED, choice.source)
        // 前台时刻记下的方向足以定论，其余来源不读取。
        assertEquals(listOf("remembered"), reads)
    }

    @Test
    fun declaredOrientationIsNext() {
        val reads = mutableListOf<String>()
        val choice = resolve(declared = LANDSCAPE, fromConfiguration = PORTRAIT, reads = reads)

        assertEquals(LANDSCAPE, choice.orientation)
        assertEquals(SOURCE_DECLARED, choice.source)
        assertEquals(listOf("remembered", "declared"), reads)
    }

    @Test
    fun configurationOrientationIsThird() {
        val reads = mutableListOf<String>()
        val choice = resolve(fromConfiguration = PORTRAIT, fromBounds = LANDSCAPE, reads = reads)

        assertEquals(PORTRAIT, choice.orientation)
        assertEquals(SOURCE_CONFIGURATION, choice.source)
        assertEquals(listOf("remembered", "declared", "config"), reads)
    }

    @Test
    fun boundsAreTheLastSource() {
        val reads = mutableListOf<String>()
        val choice = resolve(fromBounds = LANDSCAPE, reads = reads)

        assertEquals(LANDSCAPE, choice.orientation)
        assertEquals(SOURCE_BOUNDS, choice.source)
        assertEquals(listOf("remembered", "declared", "config", "bounds"), reads)
    }

    @Test
    fun noSourceLeavesTheOrientationUnspecified() {
        val choice = resolve()
        assertEquals(UNSPECIFIED, choice.orientation)
        assertEquals(SOURCE_NONE, choice.source)
    }

    @Test
    fun outOfRangeValuesFromEarlierSourcesAreSkipped() {
        // 未指定（-2）及其它负值不算方向，继续看下一个来源。
        assertEquals(SOURCE_DECLARED, resolve(remembered = -2, declared = PORTRAIT).source)
        assertEquals(SOURCE_DECLARED, resolve(remembered = -1, declared = PORTRAIT).source)
        assertEquals(SOURCE_BOUNDS, resolve(declared = -2, fromConfiguration = -1, fromBounds = PORTRAIT).source)
    }

    @Test
    fun boundsDecideByWidthAgainstHeight() {
        assertEquals(LANDSCAPE, AutoDockActionOrientation.ofBounds(2400, 1080))
        assertEquals(PORTRAIT, AutoDockActionOrientation.ofBounds(1080, 2400))
        assertEquals(PORTRAIT, AutoDockActionOrientation.ofBounds(1080, 1080))
    }

    @Test
    fun emptyBoundsDecideNothing() {
        assertEquals(UNSPECIFIED, AutoDockActionOrientation.ofBounds(0, 2400))
        assertEquals(UNSPECIFIED, AutoDockActionOrientation.ofBounds(1080, 0))
        assertEquals(UNSPECIFIED, AutoDockActionOrientation.ofBounds(-5, 2400))
    }

    @Test
    fun configurationValuesMapToActivityOrientations() {
        assertEquals(PORTRAIT, AutoDockActionOrientation.ofConfiguration(1))
        assertEquals(LANDSCAPE, AutoDockActionOrientation.ofConfiguration(2))
        assertEquals(UNSPECIFIED, AutoDockActionOrientation.ofConfiguration(0))
        assertEquals(UNSPECIFIED, AutoDockActionOrientation.ofConfiguration(3))
        assertEquals(UNSPECIFIED, AutoDockActionOrientation.ofConfiguration(null))
    }

    @Test
    fun sourceLabelsMatchTheOrientationLogCode() {
        // 日志码 AUTO_DOCK_ORIENT_*_src<来源> 的来源字段不随常量名变化。
        assertEquals("remembered", SOURCE_REMEMBERED)
        assertEquals("declared", SOURCE_DECLARED)
        assertEquals("config", SOURCE_CONFIGURATION)
        assertEquals("bounds", SOURCE_BOUNDS)
        assertEquals("none", SOURCE_NONE)
    }

    @Test
    fun orientationValuesFollowActivityInfo() {
        assertEquals(-2, UNSPECIFIED)
        assertEquals(0, LANDSCAPE)
        assertEquals(1, PORTRAIT)
    }
}
