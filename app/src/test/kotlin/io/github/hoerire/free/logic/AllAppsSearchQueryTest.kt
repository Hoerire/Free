package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Test
import io.github.hoerire.free.logic.sidebar.AllAppsSearchQuery

/** 面板搜索框当前查询词的纯逻辑。 */
class AllAppsSearchQueryTest {
    @Test
    fun `取第一个非空输入 空格记为下划线`() {
        val query = AllAppsSearchQuery.current(2) { index -> if (index == 1) "文件 管理" else "" }
        assertEquals("文件_管理", query)
    }

    @Test
    fun `找到第一个非空输入后不再读取后面的输入框`() {
        val read = ArrayList<Int>()
        val query = AllAppsSearchQuery.current(3) { index ->
            read.add(index)
            if (index == 1) "calc" else null
        }
        assertEquals("calc", query)
        assertEquals(listOf(0, 1), read)
    }

    @Test
    fun `全部为空 没有输入框或读取失败时为空串`() {
        assertEquals("", AllAppsSearchQuery.current(2) { "   " })
        assertEquals("", AllAppsSearchQuery.current(0) { throw AssertionError("没有输入框时不读取") })
        assertEquals("", AllAppsSearchQuery.current(1) { null })
        assertEquals("", AllAppsSearchQuery.current(1) { "" })
    }
}
