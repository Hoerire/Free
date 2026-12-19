package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.sidebar.AllAppsGroupTitles

/** 更多面板分组标题改写的纯逻辑：哪一段改写、何时停止重试。 */
class AllAppsGroupTitlesTest {
    private val pinned = AllAppsGroupTitles.PINNED_TITLE
    private val recent = AllAppsGroupTitles.RECENT_TITLE

    @Test
    fun `没有标题时不改写`() {
        assertNull(AllAppsGroupTitles.plan(emptyList()))
    }

    @Test
    fun `两段原生标题都改写并停止重试`() {
        val plan = AllAppsGroupTitles.plan(listOf("工具", "工具"))!!
        assertTrue(plan.renameFirstToPinned)
        assertTrue(plan.renameSecondToRecent)
        assertTrue(plan.done)
    }

    @Test
    fun `两段都已改写时不再改写但停止重试`() {
        val plan = AllAppsGroupTitles.plan(listOf(pinned, recent))!!
        assertFalse(plan.renameFirstToPinned)
        assertFalse(plan.renameSecondToRecent)
        assertTrue(plan.done)
    }

    @Test
    fun `第二段已到位时只改写第一段`() {
        val plan = AllAppsGroupTitles.plan(listOf("应用", recent))!!
        assertTrue(plan.renameFirstToPinned)
        assertFalse(plan.renameSecondToRecent)
        assertTrue(plan.done)
    }

    @Test
    fun `只找到一段时先改写为收藏并继续重试`() {
        val plan = AllAppsGroupTitles.plan(listOf("工具"))!!
        assertTrue(plan.renameFirstToPinned)
        assertFalse(plan.renameSecondToRecent)
        assertFalse(plan.done)
    }

    @Test
    fun `只有最近一段时保持原样并停止重试`() {
        val plan = AllAppsGroupTitles.plan(listOf("最近"))!!
        assertFalse("唯一的标题改成收藏会让最近分组顶着错误的标题", plan.renameFirstToPinned)
        assertFalse(plan.renameSecondToRecent)
        assertTrue(plan.done)
    }

    @Test
    fun `单段已是收藏时不重复改写也不停止重试`() {
        val plan = AllAppsGroupTitles.plan(listOf(pinned))!!
        assertFalse(plan.renameFirstToPinned)
        assertFalse(plan.done)
    }

    @Test
    fun `识别只有最近一段时忽略首尾空白 其它比较不去除空白`() {
        assertTrue(AllAppsGroupTitles.plan(listOf("  最近  "))!!.done)
        assertFalse(AllAppsGroupTitles.plan(listOf("  最近  "))!!.renameFirstToPinned)
        assertTrue("带空白的收藏文案与目标文案不同，会被改写", AllAppsGroupTitles.plan(listOf(" 收藏 "))!!.renameFirstToPinned)
    }

    @Test
    fun `第三段标题不参与改写`() {
        val plan = AllAppsGroupTitles.plan(listOf("收藏", "最近", "工具"))!!
        assertFalse(plan.renameFirstToPinned)
        assertFalse(plan.renameSecondToRecent)
        assertTrue(plan.done)
    }

    @Test
    fun `识别为分组标题的原生文案包含固定条目与最近条目改写后的文案`() {
        assertEquals(hashSetOf("工具", "应用", "收藏", "最近"), AllAppsGroupTitles.HOST_TITLE_LABELS)
        assertEquals("收藏", pinned)
        assertEquals("最近", recent)
    }

    @Test
    fun `文案为空的标题按需要改写处理`() {
        val plan = AllAppsGroupTitles.plan(listOf(null, null))!!
        assertTrue(plan.renameFirstToPinned)
        assertTrue(plan.renameSecondToRecent)
        assertTrue(plan.done)
    }
}
