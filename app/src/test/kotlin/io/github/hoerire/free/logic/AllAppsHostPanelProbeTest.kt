package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.sidebar.AllAppsHostPanelProbe

/** 宿主全部视图按全屏规格测量后，内层卡片矩形与直接子视图选取的纯逻辑。 */
class AllAppsHostPanelProbeTest {
    @Test
    fun `宽高都大于 0 才是可用尺寸`() {
        assertTrue(AllAppsHostPanelProbe.hasSize(1, 1))
        assertFalse(AllAppsHostPanelProbe.hasSize(0, 10))
        assertFalse(AllAppsHostPanelProbe.hasSize(10, 0))
        assertFalse(AllAppsHostPanelProbe.hasSize(-1, 10))
    }

    @Test
    fun `内层卡片有偏移或小于全屏容器时返回它的矩形`() {
        val card = AllAppsHostPanelProbe.innerCard(1264, 2778, 30, 500, 1204, 1778)!!
        assertEquals(AllAppsHostPanelProbe.InnerCard(1264, 2778, 30, 500, 1204, 1778), card)
    }

    @Test
    fun `内层卡片铺满容器时返回 null 保持原路径`() {
        assertNull(AllAppsHostPanelProbe.innerCard(1264, 2778, 0, 0, 1264, 2778))
        assertNotNull("位置为 0 但尺寸小于容器时仍需要对齐", AllAppsHostPanelProbe.innerCard(1264, 2778, 0, 0, 1204, 2778))
    }

    @Test
    fun `容器或卡片尺寸无效时返回 null`() {
        assertNull(AllAppsHostPanelProbe.innerCard(0, 2778, 30, 500, 1204, 1778))
        assertNull(AllAppsHostPanelProbe.innerCard(1264, 0, 30, 500, 1204, 1778))
        assertNull(AllAppsHostPanelProbe.innerCard(1264, 2778, 30, 500, 0, 1778))
        assertNull(AllAppsHostPanelProbe.innerCard(1264, 2778, 30, 500, 1204, 0))
    }

    @Test
    fun `优先取卡片类型的子视图 找到后不再判断后面的子视图`() {
        val checked = ArrayList<Int>()
        val index = AllAppsHostPanelProbe.directChildIndex(4) { candidate ->
            checked.add(candidate)
            candidate == 2
        }
        assertEquals(2, index)
        assertEquals(listOf(0, 1, 2), checked)
    }

    @Test
    fun `没有卡片类型的子视图时只有恰好一个子视图才取它`() {
        assertEquals(0, AllAppsHostPanelProbe.directChildIndex(1) { false })
        assertNull(AllAppsHostPanelProbe.directChildIndex(3) { false })
        assertNull(AllAppsHostPanelProbe.directChildIndex(0) { throw AssertionError("没有子视图时不判断") })
    }
}
