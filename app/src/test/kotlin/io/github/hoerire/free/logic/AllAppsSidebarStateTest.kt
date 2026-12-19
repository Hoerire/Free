package io.github.hoerire.free.logic

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.sidebar.AllAppsSidebarState

/** 宿主主面板状态名的纯逻辑判定。 */
class AllAppsSidebarStateTest {
    @Test
    fun `只有贴边浮标显示态算作原生侧栏已收起`() {
        assertTrue(AllAppsSidebarState.isHidden("FLOAT_BAR_SHOWING"))
    }

    @Test
    fun `其它状态与取不到状态名都不算收起`() {
        assertFalse(AllAppsSidebarState.isHidden("ALL_APP_DIALOG_SHOWING"))
        assertFalse(AllAppsSidebarState.isHidden(""))
        assertFalse(AllAppsSidebarState.isHidden(null))
    }
}
