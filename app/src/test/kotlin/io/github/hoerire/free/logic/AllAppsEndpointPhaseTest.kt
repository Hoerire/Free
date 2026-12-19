package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Test
import io.github.hoerire.free.logic.sidebar.AllAppsEndpointPhase

/** 更多面板会话阶段：名称会写进日志码，声明顺序即推进顺序。 */
class AllAppsEndpointPhaseTest {
    @Test
    fun `阶段名与声明顺序保持固定`() {
        assertEquals(
            listOf("Loading", "Loaded", "Revealing", "OnScreen", "Live"),
            AllAppsEndpointPhase.values().map { it.name },
        )
    }
}
