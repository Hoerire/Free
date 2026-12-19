package io.github.hoerire.free.logic

import io.github.hoerire.free.config.OutsideTapCloseMode
import io.github.hoerire.free.gesture.ScreenRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.window.OutsideTapCloseReleasePolicy

class OutsideTapCloseReleasePolicyTest {

    /** 可逐项改写的读取口，并记录每个读取的发生顺序。 */
    private class Probe(
        var barHeight: Int? = 100,
        var displayContentValue: Any? = Any(),
        var ignore: Boolean = false,
        var menu: Boolean = false,
        var ime: Boolean = false,
        var excluded: Boolean = false,
        var touchable: Boolean = false,
        var visibleValue: ScreenRect? = ScreenRect(100, 300, 700, 1100),
    ) : OutsideTapCloseReleasePolicy.Reads {
        val calls = mutableListOf<String>()

        override fun statusBarHeight(): Int? = run { calls += "bar"; barHeight }

        override fun displayContent(): Any? = run { calls += "displayContent"; displayContentValue }

        override fun ignoreExpandRegion(displayContent: Any): Boolean = run { calls += "ignore"; ignore }

        override fun menuShowing(): Boolean = run { calls += "menu"; menu }

        override fun imeBlocks(displayContent: Any): Boolean = run { calls += "ime"; ime }

        override fun insideTapExcluded(displayContent: Any): Boolean = run { calls += "excluded"; excluded }

        override fun insideOtherTouchableRegion(): Boolean = run { calls += "touchable"; touchable }

        override fun visibleBounds(): ScreenRect? = run { calls += "visible"; visibleValue }
    }

    @Test
    fun `窗口可见边界之外的落点属于窗外`() {
        val probe = Probe()
        assertTrue(OutsideTapCloseReleasePolicy.pointOutside(50, 1200, probe))
        assertEquals(
            listOf("bar", "displayContent", "ignore", "menu", "ime", "excluded", "touchable", "visible"),
            probe.calls,
        )
    }

    @Test
    fun `窗口可见边界之内与边界线上的落点不属于窗外`() {
        assertFalse(OutsideTapCloseReleasePolicy.pointOutside(400, 700, Probe()))
        assertFalse(OutsideTapCloseReleasePolicy.pointOutside(100, 300, Probe()))
        assertFalse(OutsideTapCloseReleasePolicy.pointOutside(699, 1099, Probe()))
        assertTrue(OutsideTapCloseReleasePolicy.pointOutside(700, 700, Probe()))
        assertTrue(OutsideTapCloseReleasePolicy.pointOutside(400, 1100, Probe()))
    }

    @Test
    fun `状态栏区域与宿主上下文不可用时判否`() {
        val inBar = Probe()
        assertFalse(OutsideTapCloseReleasePolicy.pointOutside(400, 99, inBar))
        assertEquals(listOf("bar"), inBar.calls)
        assertTrue(OutsideTapCloseReleasePolicy.pointOutside(400, 100, Probe()))

        val noContext = Probe(barHeight = null)
        assertFalse(OutsideTapCloseReleasePolicy.pointOutside(400, 1200, noContext))
        assertEquals(listOf("bar"), noContext.calls)

        // 状态栏资源缺失时高度为 0，整个显示区都可以是窗外。
        assertTrue(OutsideTapCloseReleasePolicy.pointOutside(400, 0, Probe(barHeight = 0)))
    }

    @Test
    fun `宿主状态不满足时任一条件判否且不再发生后继读取`() {
        val noDisplay = Probe(displayContentValue = null)
        assertFalse(OutsideTapCloseReleasePolicy.pointOutside(400, 1200, noDisplay))
        assertEquals(listOf("bar", "displayContent"), noDisplay.calls)

        val ignoring = Probe(ignore = true)
        assertFalse(OutsideTapCloseReleasePolicy.pointOutside(400, 1200, ignoring))
        assertEquals(listOf("bar", "displayContent", "ignore"), ignoring.calls)

        val menuOpen = Probe(menu = true)
        assertFalse(OutsideTapCloseReleasePolicy.pointOutside(400, 1200, menuOpen))
        assertFalse(menuOpen.calls.contains("ime"))

        val imeShown = Probe(ime = true)
        assertFalse(OutsideTapCloseReleasePolicy.pointOutside(400, 1200, imeShown))
        assertFalse(imeShown.calls.contains("excluded"))

        val excludedPoint = Probe(excluded = true)
        assertFalse(OutsideTapCloseReleasePolicy.pointOutside(400, 1200, excludedPoint))
        assertFalse(excludedPoint.calls.contains("touchable"))

        val otherWindow = Probe(touchable = true)
        assertFalse(OutsideTapCloseReleasePolicy.pointOutside(400, 1200, otherWindow))
        assertFalse(otherWindow.calls.contains("visible"))
    }

    @Test
    fun `取不到可见边界或可见边界为空时判否`() {
        assertFalse(OutsideTapCloseReleasePolicy.pointOutside(400, 1200, Probe(visibleValue = null)))
        assertFalse(OutsideTapCloseReleasePolicy.pointOutside(400, 1200, Probe(visibleValue = ScreenRect(0, 0, 0, 0))))
    }

    @Test
    fun `档位生效宿主可响应的单指触摸屏事件可以开始跟踪`() {
        val calls = mutableListOf<String>()
        val trackable =
            OutsideTapCloseReleasePolicy.pressTrackable(
                OutsideTapCloseMode.SingleTap,
                canRespondEvent = { calls += "respond"; true },
                singleFinger = { calls += "finger"; true },
                fromTouchscreen = { calls += "source"; true },
            )
        assertTrue(trackable)
        assertEquals(listOf("respond", "finger", "source"), calls)
    }

    @Test
    fun `档位未启用时不读取事件与宿主状态`() {
        val calls = mutableListOf<String>()
        val trackable =
            OutsideTapCloseReleasePolicy.pressTrackable(
                OutsideTapCloseMode.Disabled,
                canRespondEvent = { calls += "respond"; true },
                singleFinger = { calls += "finger"; true },
                fromTouchscreen = { calls += "source"; true },
            )
        assertFalse(trackable)
        assertEquals(emptyList<String>(), calls)
    }

    @Test
    fun `宿主不能响应多指或非触摸屏事件不开始跟踪`() {
        fun trackable(respond: Boolean = true, finger: Boolean = true, source: Boolean = true) =
            OutsideTapCloseReleasePolicy.pressTrackable(
                OutsideTapCloseMode.DoubleTap,
                canRespondEvent = { respond },
                singleFinger = { finger },
                fromTouchscreen = { source },
            )

        assertFalse(trackable(respond = false))
        assertFalse(trackable(finger = false))
        assertFalse(trackable(source = false))
        assertTrue(trackable())
    }
}