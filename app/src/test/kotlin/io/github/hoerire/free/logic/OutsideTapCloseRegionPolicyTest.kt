package io.github.hoerire.free.logic

import io.github.hoerire.free.config.OutsideTapCloseMode
import io.github.hoerire.free.gesture.ScreenRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.window.OutsideTapCloseRegionPolicy

class OutsideTapCloseRegionPolicyTest {

    private val visible = ScreenRect(100, 300, 700, 1100)
    private val display = ScreenRect(0, 0, 1080, 2400)

    /** 可逐项改写的读取口，并记录每个读取的发生次数。 */
    private class Probe(
        var taskValue: Any? = Any(),
        var controllerValue: Any? = Any(),
        var ordinary: Boolean = true,
        var menu: Boolean = false,
        var displayContentValue: Any? = Any(),
        var ignoreRegion: Boolean = false,
        var captionValue: OutsideTapCloseRegionPolicy.CaptionSize? = OutsideTapCloseRegionPolicy.CaptionSize(600, 800),
        var visibleValue: ScreenRect? = ScreenRect(100, 300, 700, 1100),
        var displayValue: ScreenRect? = ScreenRect(0, 0, 1080, 2400),
    ) {
        val calls = mutableListOf<String>()
        var receivedDisplayContent: Any? = null

        val reads =
            OutsideTapCloseRegionPolicy.Reads(
                task = { calls += "task"; taskValue },
                controller = { calls += "controller"; controllerValue },
                isOrdinaryZoom = { _, _ -> calls += "ordinary"; ordinary },
                menuShowing = { _ -> calls += "menu"; menu },
                displayContent = { _ -> calls += "displayContent"; displayContentValue },
                ignoreExpandRegion = { _, content ->
                    calls += "ignore"
                    receivedDisplayContent = content
                    ignoreRegion
                },
                captionSize = { calls += "caption"; captionValue },
                visibleBounds = { _, _ -> calls += "visible"; visibleValue },
                displayBounds = { _ -> calls += "display"; displayValue },
            )
    }

    @Test
    fun `单击与双击档在窗口为普通小窗时放行改写`() {
        for (mode in listOf(OutsideTapCloseMode.SingleTap, OutsideTapCloseMode.DoubleTap)) {
            val probe = Probe()
            val verdict = OutsideTapCloseRegionPolicy.evaluate(mode, probe.reads)
            val window = (verdict as OutsideTapCloseRegionPolicy.Verdict.Expand).window
            assertSame(probe.taskValue, window.task)
            assertSame(probe.controllerValue, window.controller)
            assertSame(probe.displayContentValue, window.displayContent)
            // 后续依赖显示内容的读取拿到的是同一次读出的对象。
            assertSame(probe.displayContentValue, probe.receivedDisplayContent)
            assertEquals(visible, window.visible)
            assertEquals(display, window.display)
            // caption 600×800 对应可见边界 600×800：缩放比为 1。
            assertEquals(1f, window.scaleX, 0f)
            assertEquals(1f, window.scaleY, 0f)
        }
    }

    @Test
    fun `缩放比按可见边界与 caption 尺寸之比计算`() {
        val probe = Probe(captionValue = OutsideTapCloseRegionPolicy.CaptionSize(300, 400))
        val verdict = OutsideTapCloseRegionPolicy.evaluate(OutsideTapCloseMode.SingleTap, probe.reads)
        val window = (verdict as OutsideTapCloseRegionPolicy.Verdict.Expand).window
        assertEquals(2f, window.scaleX, 0f)
        assertEquals(2f, window.scaleY, 0f)
    }

    @Test
    fun `读取顺序即闸门顺序`() {
        val probe = Probe()
        OutsideTapCloseRegionPolicy.evaluate(OutsideTapCloseMode.SingleTap, probe.reads)
        assertEquals(
            listOf(
                "task", "controller", "ordinary", "menu", "displayContent", "ignore", "caption", "visible", "display",
            ),
            probe.calls,
        )
    }

    @Test
    fun `每道闸门挡下后不再发生后继读取`() {
        fun skipReason(probe: Probe): OutsideTapCloseRegionPolicy.Reason {
            val verdict =
                OutsideTapCloseRegionPolicy.evaluate(OutsideTapCloseMode.SingleTap, probe.reads)
            return (verdict as OutsideTapCloseRegionPolicy.Verdict.Skip).reason
        }

        val noTask = Probe(taskValue = null)
        assertEquals(OutsideTapCloseRegionPolicy.Reason.NO_TASK, skipReason(noTask))
        assertEquals(listOf("task"), noTask.calls)

        val noController = Probe(controllerValue = null)
        assertEquals(OutsideTapCloseRegionPolicy.Reason.NO_CONTROLLER, skipReason(noController))
        assertEquals(listOf("task", "controller"), noController.calls)

        val noDisplay = Probe(displayContentValue = null)
        assertEquals(OutsideTapCloseRegionPolicy.Reason.NO_DISPLAY, skipReason(noDisplay))
        assertEquals(listOf("task", "controller", "ordinary", "menu", "displayContent"), noDisplay.calls)

        val noBounds = Probe(visibleValue = null)
        assertEquals(OutsideTapCloseRegionPolicy.Reason.NO_BOUNDS, skipReason(noBounds))
        assertFalse(noBounds.calls.contains("display"))

        val noDisplayBounds = Probe(displayValue = null)
        assertEquals(OutsideTapCloseRegionPolicy.Reason.NO_DISPLAY_BOUNDS, skipReason(noDisplayBounds))
        assertEquals(9, noDisplayBounds.calls.size)
    }

    @Test
    fun `按窗口形态与宿主状态放行`() {
        fun skipReason(probe: Probe): OutsideTapCloseRegionPolicy.Reason {
            val verdict = OutsideTapCloseRegionPolicy.evaluate(OutsideTapCloseMode.SingleTap, probe.reads)
            return (verdict as OutsideTapCloseRegionPolicy.Verdict.Skip).reason
        }

        assertEquals(OutsideTapCloseRegionPolicy.Reason.NOT_ZOOM, skipReason(Probe(ordinary = false)))
        assertEquals(OutsideTapCloseRegionPolicy.Reason.MENU_SHOWING, skipReason(Probe(menu = true)))
        assertEquals(OutsideTapCloseRegionPolicy.Reason.IGNORE_REGION, skipReason(Probe(ignoreRegion = true)))
        assertEquals(OutsideTapCloseRegionPolicy.Reason.NOT_VIEW, skipReason(Probe(captionValue = null)))
        assertEquals(
            OutsideTapCloseRegionPolicy.Reason.CAPTION_ZERO,
            skipReason(Probe(captionValue = OutsideTapCloseRegionPolicy.CaptionSize(0, 800))),
        )
        assertEquals(
            OutsideTapCloseRegionPolicy.Reason.CAPTION_ZERO,
            skipReason(Probe(captionValue = OutsideTapCloseRegionPolicy.CaptionSize(600, -1))),
        )
        assertEquals(
            OutsideTapCloseRegionPolicy.Reason.BOUNDS_EMPTY,
            skipReason(Probe(visibleValue = ScreenRect(700, 300, 100, 1100))),
        )
        assertEquals(
            OutsideTapCloseRegionPolicy.Reason.BOUNDS_EMPTY,
            skipReason(Probe(displayValue = ScreenRect(0, 0, 0, 2400))),
        )
    }

    @Test
    fun `档位未启用或为底部横条时不改写且不读取宿主状态`() {
        val disabled = Probe()
        val disabledVerdict = OutsideTapCloseRegionPolicy.evaluate(OutsideTapCloseMode.Disabled, disabled.reads)
        assertEquals(
            OutsideTapCloseRegionPolicy.Reason.MODE_OFF,
            (disabledVerdict as OutsideTapCloseRegionPolicy.Verdict.Skip).reason,
        )
        assertEquals(listOf("task", "controller"), disabled.calls)

        val bottom = Probe()
        val bottomVerdict = OutsideTapCloseRegionPolicy.evaluate(OutsideTapCloseMode.BottomTap, bottom.reads)
        assertEquals(
            OutsideTapCloseRegionPolicy.Reason.BOTTOM_TAP_NO_GUARD,
            (bottomVerdict as OutsideTapCloseRegionPolicy.Verdict.Skip).reason,
        )
        assertEquals(listOf("task", "controller"), bottom.calls)
    }

    @Test
    fun `缩放比横纵不一致时放弃换算并带上比例`() {
        val probe = Probe(captionValue = OutsideTapCloseRegionPolicy.CaptionSize(500, 800))
        val verdict =
            OutsideTapCloseRegionPolicy.evaluate(OutsideTapCloseMode.SingleTap, probe.reads)
                as OutsideTapCloseRegionPolicy.Verdict.Skip
        assertEquals(OutsideTapCloseRegionPolicy.Reason.SCALE_MISMATCH, verdict.reason)
        assertEquals("1.2_1.0", verdict.detail)
    }

    @Test
    fun `缩放比误差在容许范围内照常改写`() {
        // 横向 1.01、纵向 1.0：差 0.01，未超过 0.02 的容许误差。
        val probe = Probe(captionValue = OutsideTapCloseRegionPolicy.CaptionSize(594, 800))
        val verdict = OutsideTapCloseRegionPolicy.evaluate(OutsideTapCloseMode.SingleTap, probe.reads)
        assertTrue(verdict is OutsideTapCloseRegionPolicy.Verdict.Expand)
    }

    @Test
    fun `原因码的名称即诊断日志后缀`() {
        assertEquals(
            listOf(
                "NO_TASK", "NO_CONTROLLER", "MODE_OFF", "BOTTOM_TAP_NO_GUARD", "NOT_ZOOM",
                "MENU_SHOWING", "NO_DISPLAY", "IGNORE_REGION", "NOT_VIEW", "NO_BOUNDS",
                "NO_DISPLAY_BOUNDS", "CAPTION_ZERO", "BOUNDS_EMPTY", "SCALE_INVALID",
                "SCALE_MISMATCH", "OUTSIDE_EMPTY", "LOCAL_OUTSIDE_EMPTY",
            ),
            OutsideTapCloseRegionPolicy.Reason.entries.map { it.name },
        )
    }

    @Test
    fun `可见边界优先取输入法避让后的边界`() {
        val adjusted = ScreenRect(100, 200, 700, 900)
        var ordinaryReads = 0
        val ordinary = { ordinaryReads++; visible }
        assertEquals(adjusted, OutsideTapCloseRegionPolicy.visibleBounds(adjusted, ordinary))
        assertEquals(0, ordinaryReads)
        assertEquals(visible, OutsideTapCloseRegionPolicy.visibleBounds(null, ordinary))
        assertEquals(visible, OutsideTapCloseRegionPolicy.visibleBounds(ScreenRect(0, 0, 0, 0), ordinary))
        assertEquals(2, ordinaryReads)
        assertNull(OutsideTapCloseRegionPolicy.visibleBounds(null) { null })
    }

    @Test
    fun `状态栏排除区是显示区顶部的一条`() {
        assertEquals(
            ScreenRect(0, 0, 1080, 120),
            OutsideTapCloseRegionPolicy.statusBarExclusion(display, 120),
        )
        assertNull(OutsideTapCloseRegionPolicy.statusBarExclusion(display, 0))
        assertNull(OutsideTapCloseRegionPolicy.statusBarExclusion(display, -1))
    }

    @Test
    fun `输入法排除区取当前区域与记住区域的并集`() {
        val current = ScreenRect(0, 1500, 1080, 2400)
        val remembered = ScreenRect(0, 1300, 1080, 2000)
        assertEquals(ScreenRect(0, 1300, 1080, 2400), OutsideTapCloseRegionPolicy.imeExclusion(current, remembered))
        assertEquals(current, OutsideTapCloseRegionPolicy.imeExclusion(current, null))
        assertEquals(remembered, OutsideTapCloseRegionPolicy.imeExclusion(null, remembered))
        assertNull(OutsideTapCloseRegionPolicy.imeExclusion(null, null))
        assertNull(OutsideTapCloseRegionPolicy.imeExclusion(ScreenRect(0, 0, 0, 0), null))
        assertEquals(remembered, OutsideTapCloseRegionPolicy.imeExclusion(ScreenRect(0, 0, 0, 0), remembered))
    }

    @Test
    fun `映射到 caption 坐标系时向外取整`() {
        val frame = ScreenRect(100, 200, 500, 600)
        // 缩放比 2：左上向下取整、右下向上取整。
        assertEquals(
            ScreenRect(35, 99, 151, 251),
            OutsideTapCloseRegionPolicy.toCaptionSpace(ScreenRect(170, 398, 401, 701), frame, 2f, 2f),
        )
        assertNotNull(OutsideTapCloseRegionPolicy.toCaptionSpace(ScreenRect(100, 200, 101, 201), frame, 2f, 2f))
        assertNull(OutsideTapCloseRegionPolicy.toCaptionSpace(ScreenRect(170, 398, 170, 500), frame, 2f, 2f))
        assertNull(OutsideTapCloseRegionPolicy.toCaptionSpace(ScreenRect(170, 398, 400, 398), frame, 2f, 2f))
    }
}
