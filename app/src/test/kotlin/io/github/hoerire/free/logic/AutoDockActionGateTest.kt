package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.window.AutoDockActionGate
import io.github.hoerire.free.logic.window.AutoDockTakeoverWindow

class AutoDockActionGateTest {

    private class FakeTask(val id: Int, val flexible: Boolean)

    private fun select(
        recordedTaskId: Int,
        tasks: List<FakeTask>,
        reads: MutableList<String> = mutableListOf(),
    ): AutoDockActionGate.TargetSelection<FakeTask> =
        AutoDockActionGate.selectTarget(
            recordedTaskId = recordedTaskId,
            samePackageTasks = tasks,
            taskIdOf = {
                reads += "id" + it.id
                it.id
            },
            inFlexibleScenario = {
                reads += "flex" + it.id
                it.flexible
            },
        )

    private fun covering(
        focused: FakeTask?,
        targetId: Int = 20,
        focusedPartialWindow: Boolean = false,
        reads: MutableList<String> = mutableListOf(),
    ): FakeTask? =
        AutoDockActionGate.partialForegroundCovering(
            focusedTask = {
                reads += "focus"
                focused
            },
            targetTaskId = {
                reads += "targetId"
                targetId
            },
            taskIdOf = {
                reads += "id" + it.id
                it.id
            },
            inFlexibleScenario = {
                reads += "flex" + it.id
                it.flexible
            },
            isPartialWindow = {
                reads += "partial" + it.id
                focusedPartialWindow
            },
        )

    @Test
    fun recordedTaskIdSelectsThatTaskWithoutReadingForms() {
        val fullscreen = FakeTask(9, flexible = false)
        val reads = mutableListOf<String>()
        val selection = select(9, listOf(FakeTask(5, true), fullscreen), reads)

        assertSame(fullscreen, selection.task)
        assertFalse(selection.recordedTaskIdMissed)
        assertEquals(listOf("id5", "id9"), reads)
    }

    @Test
    fun recordedTaskIdStopsReadingAtTheMatch() {
        val target = FakeTask(7, flexible = true)
        val reads = mutableListOf<String>()
        val selection = select(7, listOf(FakeTask(5, false), target, FakeTask(8, false)), reads)

        // 任务号命中即选定，不再读形态；选定之后是否接管由收窗路径判定。
        assertSame(target, selection.task)
        assertEquals(listOf("id5", "id7"), reads)
    }

    @Test
    fun missedRecordedTaskIdFallsBackToFirstTaskOutsideFlexibleScenario() {
        val fullscreen = FakeTask(8, flexible = false)
        val reads = mutableListOf<String>()
        val selection = select(99, listOf(FakeTask(5, true), fullscreen, FakeTask(6, true)), reads)

        assertSame(fullscreen, selection.task)
        assertTrue(selection.recordedTaskIdMissed)
        // 任务号没有命中后按包名找：形态读取到第一个不在浮动场景的任务为止。
        assertEquals(listOf("id5", "id8", "id6", "flex5", "flex8"), reads)
    }

    @Test
    fun missingRecordedTaskIdSelectsByPackageOnly() {
        val reads = mutableListOf<String>()
        val selection = select(0, listOf(FakeTask(5, true), FakeTask(6, false)), reads)

        assertEquals(6, selection.task?.id)
        assertFalse(selection.recordedTaskIdMissed)
        assertEquals(listOf("flex5", "flex6"), reads)
    }

    @Test
    fun tasksAllInFlexibleScenarioSelectNothing() {
        val missed = select(99, listOf(FakeTask(5, true)))
        assertNull(missed.task)
        assertTrue(missed.recordedTaskIdMissed)

        val byPackage = select(0, listOf(FakeTask(5, true)))
        assertNull(byPackage.task)
        assertFalse(byPackage.recordedTaskIdMissed)
    }

    @Test
    fun noForegroundDoesNotCoverTheTarget() {
        val reads = mutableListOf<String>()
        assertNull(covering(focused = null, reads = reads))
        // 没有焦点任务时不读任务号，也不读形态。
        assertEquals(listOf("focus"), reads)
    }

    @Test
    fun foregroundIsTheTargetItself() {
        val reads = mutableListOf<String>()
        assertNull(covering(focused = FakeTask(20, flexible = false), reads = reads))
        assertEquals(listOf("focus", "id20", "targetId"), reads)
    }

    @Test
    fun flexibleForegroundCoversTheTargetWithoutReadingTheWindowingMode() {
        val reads = mutableListOf<String>()
        val foreground = FakeTask(21, flexible = true)
        assertSame(foreground, covering(focused = foreground, reads = reads))
        // 焦点属于浮动场景即可定论，不再读 windowing mode。
        assertEquals(listOf("focus", "id21", "targetId", "flex21"), reads)
    }

    @Test
    fun splitScreenForegroundCoversTheTarget() {
        val reads = mutableListOf<String>()
        val foreground = FakeTask(21, flexible = false)
        assertSame(foreground, covering(focused = foreground, focusedPartialWindow = true, reads = reads))
        assertEquals(listOf("focus", "id21", "targetId", "flex21", "partial21"), reads)
    }

    @Test
    fun fullscreenForegroundDoesNotCoverTheTarget() {
        assertNull(covering(focused = FakeTask(21, flexible = false)))
    }

    @Test
    fun cloneOfTheTargetCountsAsAnotherForeground() {
        // 分身与目标包名相同、任务号不同：它是盖在目标上面的另一份实例。
        val clone = FakeTask(22, flexible = false)
        assertSame(clone, covering(focused = clone, targetId = 20, focusedPartialWindow = true))
    }

    @Test
    fun partialWindowingModesAreRecognized() {
        for (mode in AutoDockActionGate.PARTIAL_WINDOWING_MODES) {
            assertTrue("mode " + mode, AutoDockActionGate.isPartialWindowingMode(mode))
        }
        assertFalse(AutoDockActionGate.isPartialWindowingMode(0))
        assertFalse(AutoDockActionGate.isPartialWindowingMode(1))
        assertFalse(AutoDockActionGate.isPartialWindowingMode(7))
    }

    @Test
    fun missingWindowingModeCountsAsFullscreen() {
        // 取不到 windowing mode 时按全屏处理，不因反射缺失而放弃收窗。
        assertFalse(AutoDockActionGate.isPartialWindowingMode(null))
    }

    @Test
    fun takeoverWindowBlocksTheSameTaskUntilItExpires() {
        var now = 1_000L
        val window = AutoDockTakeoverWindow(windowMs = 2_500L)
        assertFalse(window.isPending(7, nowMs = { now }))

        window.markPending(7, now)
        now += 2_499L
        assertTrue(window.isPending(7, nowMs = { now }))

        now += 1L
        assertFalse(window.isPending(7, nowMs = { now }))
    }

    @Test
    fun takeoverWindowDoesNotBlockOtherOrUnknownTasks() {
        val window = AutoDockTakeoverWindow(windowMs = 2_500L)
        window.markPending(7, 1_000L)

        assertFalse(window.isPending(8, nowMs = { 1_000L }))
        assertFalse(window.isPending(-1, nowMs = { 1_000L }))
    }

    @Test
    fun remarkingRefreshesTheWindow() {
        var now = 1_000L
        val window = AutoDockTakeoverWindow(windowMs = 2_500L)
        window.markPending(7, now)
        now += 2_000L
        window.markPending(7, now)
        now += 2_000L

        assertTrue(window.isPending(7, nowMs = { now }))
    }

    @Test
    fun takeoverWindowReadsTheClockOnlyForTheMarkedTask() {
        var clockReads = 0
        val now = {
            clockReads++
            1_000L
        }
        val window = AutoDockTakeoverWindow(windowMs = 2_500L)

        window.isPending(7, nowMs = now)
        assertEquals(0, clockReads)

        window.markPending(7, 1_000L)
        window.isPending(8, nowMs = now)
        window.isPending(-1, nowMs = now)
        assertEquals(0, clockReads)

        window.isPending(7, nowMs = now)
        assertEquals(1, clockReads)
    }
}
