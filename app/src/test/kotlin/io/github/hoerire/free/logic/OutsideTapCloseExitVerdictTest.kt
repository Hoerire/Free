package io.github.hoerire.free.logic

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.window.OutsideTapCloseExitVerdict

class OutsideTapCloseExitVerdictTest {

    private fun frame(method: String) =
        StackTraceElement("com.android.server.wm.FlexibleTaskController", method, "FlexibleTaskController.java", 1)

    @Test
    fun `调用栈出现宿主裁决入口即判定为宿主裁决`() {
        val verdictEntries =
            listOf(
                "updateTaskMaxNum",
                "handleFlexibleExChange",
                "determineFlexibleTaskToExit",
                "setLastFlexibleTaskToExit",
            )
        for (entry in verdictEntries) {
            val fromVerdict =
                OutsideTapCloseExitVerdict.fromSystem(
                    arrayOf(frame("onPointerEvent"), frame(entry), frame("exitFlexibleTaskWindowInnerLocked"))
                )
            assertTrue(fromVerdict)
        }
    }

    @Test
    fun `裁决入口按方法名包含匹配`() {
        assertTrue(OutsideTapCloseExitVerdict.fromSystem(arrayOf(frame("updateTaskMaxNumLocked"))))
        assertTrue(OutsideTapCloseExitVerdict.fromSystem(arrayOf(frame("lambda\$handleFlexibleExChange\$1"))))
    }

    @Test
    fun `用户拖动等非裁决入口不算宿主裁决`() {
        val dragExit =
            arrayOf(
                frame("onTouchEvent"),
                frame("exitFlexibleTaskWindowInnerLocked"),
                frame("handleCloseEventForLightOpenIfNeed"),
            )
        assertFalse(OutsideTapCloseExitVerdict.fromSystem(dragExit))
        assertFalse(OutsideTapCloseExitVerdict.fromSystem(emptyArray()))
    }
}
