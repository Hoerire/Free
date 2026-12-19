package io.github.hoerire.free.logic

import io.github.hoerire.free.logic.sidebar.AllAppsEndpointPhase.Loading
import io.github.hoerire.free.logic.sidebar.AllAppsEndpointPhase.Live
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.sidebar.AllAppsEndpointNativeState
import io.github.hoerire.free.logic.sidebar.AllAppsEndpointPhase

/** 宿主原生侧栏状态变化的判定：状态写入的拦截条件、中止会话的条件与日志码的组成。 */
class AllAppsEndpointNativeStateTest {
    private val calls = ArrayList<String>()

    @Test
    fun `会话进行中且状态名等于结构解析给出的全部应用面板状态时才拦截`() {
        assertTrue(shouldSuppress(ALL_APPS_STATE, sessionActive = true, expected = ALL_APPS_STATE))
        assertFalse(shouldSuppress(ALL_APPS_STATE, sessionActive = true, expected = "SIDE_BAR_SHOWING"))
        assertFalse(shouldSuppress(ALL_APPS_STATE, sessionActive = true, expected = null))
    }

    @Test
    fun `状态名缺失或没有会话时不拦截 且不读取期望状态`() {
        assertFalse(shouldSuppress(null, sessionActive = true, expected = ALL_APPS_STATE))
        assertFalse(shouldSuppress(ALL_APPS_STATE, sessionActive = false, expected = ALL_APPS_STATE))
        assertEquals(emptyList<String>(), calls)
    }

    @Test
    fun `贴边浮标显示与 Loading 阶段的状态变化不中止会话`() {
        assertFalse(AllAppsEndpointNativeState.cancelsSession("FLOAT_BAR_SHOWING", Live))
        assertFalse(AllAppsEndpointNativeState.cancelsSession(ALL_APPS_STATE, Loading))
    }

    @Test
    fun `Loading 之外的阶段收到全部应用面板状态即中止会话`() {
        for (phase in AllAppsEndpointPhase.values()) {
            if (phase == Loading) continue
            assertTrue(phase.name, AllAppsEndpointNativeState.cancelsSession(ALL_APPS_STATE, phase))
        }
    }

    @Test
    fun `拦截日志码由状态名 阶段与主面板状态组成`() {
        assertEquals(
            "ALL_APPS_NATIVE_STATE_SUPPRESSED_ALL_APP_DIALOG_SHOWING_PHASE_Live_MAIN_FLOAT_BAR_SHOWING",
            AllAppsEndpointNativeState.suppressedCode(ALL_APPS_STATE, Live, "FLOAT_BAR_SHOWING"),
        )
        assertEquals(
            "ALL_APPS_NATIVE_STATE_SUPPRESSED_NULL_PHASE_Loading_MAIN_UNSET",
            AllAppsEndpointNativeState.suppressedCode(null, Loading, null),
        )
    }

    @Test
    fun `状态变化日志码由状态名 阶段 主面板状态 期望状态与挂载情况组成`() {
        assertEquals(
            "ALL_APPS_NATIVE_STATE_FLOAT_BAR_SHOWING_PHASE_Loaded_MAIN_FLOAT_BAR_SHOWING" +
                "_EXPECT_ALL_APP_DIALOG_SHOWING_ATTACHED_true",
            AllAppsEndpointNativeState.observedCode(
                "FLOAT_BAR_SHOWING",
                AllAppsEndpointPhase.Loaded,
                "FLOAT_BAR_SHOWING",
                ALL_APPS_STATE,
                true,
            ),
        )
    }

    @Test
    fun `没有会话时阶段记为 NONE 状态名缺失记为 NULL`() {
        assertEquals(
            "ALL_APPS_NATIVE_STATE_NULL_PHASE_NONE_MAIN_UNSET_EXPECT_-_ATTACHED_false",
            AllAppsEndpointNativeState.observedCode(null, null, null, null, false),
        )
    }

    @Test
    fun `中止日志码在状态名之后沿用状态变化日志码的上下文`() {
        val observed =
            AllAppsEndpointNativeState.observedCode(ALL_APPS_STATE, Live, ALL_APPS_STATE, ALL_APPS_STATE, false)
        val cancelled =
            AllAppsEndpointNativeState.cancelCode(ALL_APPS_STATE, Live, ALL_APPS_STATE, ALL_APPS_STATE, false)
        val prefix = "ALL_APPS_NATIVE_STATE_" + ALL_APPS_STATE
        assertEquals(prefix, observed.substring(0, prefix.length))
        assertEquals(
            observed.substring(prefix.length),
            cancelled.substring(("ALL_APPS_NATIVE_STATE_CANCEL_" + ALL_APPS_STATE).length),
        )
    }

    private fun shouldSuppress(state: String?, sessionActive: Boolean, expected: String?): Boolean =
        AllAppsEndpointNativeState.shouldSuppress(state, sessionActive) {
            calls.add("expected")
            expected
        }

    private companion object {
        const val ALL_APPS_STATE = "ALL_APP_DIALOG_SHOWING"
    }
}
