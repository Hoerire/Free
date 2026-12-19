package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.sidebar.AllAppsClickPolicy
import io.github.hoerire.free.logic.sidebar.AllAppsLabelKey

/** 更多面板条目点击的纯逻辑：行对齐、点击目标回查、当前前台应用判定与标签键解析。 */
class AllAppsClickPolicyTest {
    @Test
    fun `行与宿主列表同一索引是同一个对象才算对齐`() {
        val first = Any()
        val second = Any()
        val list = listOf(first, second)
        assertTrue(AllAppsClickPolicy.isRowAligned(0, first, list))
        assertTrue(AllAppsClickPolicy.isRowAligned(1, second, list))
        assertFalse("同一索引是另一个对象时不算对齐", AllAppsClickPolicy.isRowAligned(0, second, list))
        assertFalse("索引超出列表范围时不算对齐", AllAppsClickPolicy.isRowAligned(2, second, list))
        assertFalse("负索引不算对齐", AllAppsClickPolicy.isRowAligned(-1, second, list))
    }

    @Test
    fun `索引 条目 列表任一缺失都不算对齐`() {
        val item = Any()
        assertFalse(AllAppsClickPolicy.isRowAligned(null, item, listOf(item)))
        assertFalse(AllAppsClickPolicy.isRowAligned(0, null, listOf(item)))
        assertFalse(AllAppsClickPolicy.isRowAligned(0, item, null))
    }

    @Test
    fun `对齐时点击目标就是被点的行 且不按 alias 回查`() {
        val item = Any()
        var lookups = 0
        val data =
            AllAppsClickPolicy.clickedRow(aligned = true, item = item, alias = "calc", list = listOf(Any())) { _, _ ->
                lookups++
                true
            }
        assertSame(item, data)
        assertEquals(0, lookups)
    }

    @Test
    fun `不对齐时按 alias 回查宿主列表里的第一个同 alias 条目`() {
        val hit = Any()
        val list = listOf(Any(), hit, Any())
        var checked = 0
        val data =
            AllAppsClickPolicy.clickedRow(aligned = false, item = Any(), alias = "calc", list = list) { row, alias ->
                checked++
                alias == "calc" && row === hit
            }
        assertSame(hit, data)
        assertEquals("命中之后不再继续查找", 2, checked)
    }

    @Test
    fun `不对齐且没有 alias 或列表时没有点击目标`() {
        assertNull(
            AllAppsClickPolicy.clickedRow(aligned = false, item = Any(), alias = null, list = listOf(Any())) { _, _ ->
                throw AssertionError("没有 alias 时不回查")
            },
        )
        assertNull(
            AllAppsClickPolicy.clickedRow(aligned = false, item = Any(), alias = "calc", list = null) { _, _ ->
                throw AssertionError("没有列表时不回查")
            },
        )
        assertNull(AllAppsClickPolicy.clickedRow(aligned = false, item = null, alias = "calc", list = emptyList<Any>()) { _, _ -> true })
    }

    @Test
    fun `点中当前前台应用要求包名与用户都相同`() {
        val entry = AllAppsLabelKey("com.demo.app", 10)
        assertTrue(AllAppsClickPolicy.isFocusedApp(isTool = false, entry = entry, focusedPackage = { "com.demo.app" }, focusedUserId = { 10 }))
        assertFalse("用户不同（分身与主应用）不算当前应用", AllAppsClickPolicy.isFocusedApp(false, entry, { "com.demo.app" }, { 0 }))
        assertFalse("包名不同不算当前应用", AllAppsClickPolicy.isFocusedApp(false, entry, { "com.other.app" }, { 10 }))
        assertFalse("没有前台应用不算当前应用", AllAppsClickPolicy.isFocusedApp(false, entry, { null }, { 10 }))
    }

    @Test
    fun `工具条目或没有包名时不切换为普通小窗 且不读取前台应用`() {
        var reads = 0
        val focusedPackage = { reads++; "com.demo.app" }
        assertFalse(AllAppsClickPolicy.isFocusedApp(true, AllAppsLabelKey("com.demo.app", 0), focusedPackage, { 0 }))
        assertFalse(AllAppsClickPolicy.isFocusedApp(false, AllAppsLabelKey(null, 0), focusedPackage, { 0 }))
        assertEquals(0, reads)
    }

    @Test
    fun `包名不同时不读取前台用户`() {
        var userReads = 0
        val focused =
            AllAppsClickPolicy.isFocusedApp(
                isTool = false,
                entry = AllAppsLabelKey("com.demo.app", 10),
                focusedPackage = { "com.other.app" },
                focusedUserId = { userReads++; 10 },
            )
        assertFalse(focused)
        assertEquals(0, userReads)
    }

    @Test
    fun `标签键按井号分段 首段是包名 末段是用户编号`() {
        assertEquals(AllAppsLabelKey("com.demo.app", 10), AllAppsLabelKey.parse("com.demo.app#com.demo.app.Main#10"))
        assertEquals(AllAppsLabelKey("com.demo.app", 0), AllAppsLabelKey.parse("com.demo.app#com.demo.app.Main#0"))
        assertEquals(AllAppsLabelKey("com.demo.app", 7), AllAppsLabelKey.parse("com.demo.app#a#b#7"))
    }

    @Test
    fun `键不足三段或末段不是数字时按主用户处理`() {
        assertEquals(AllAppsLabelKey("com.demo.app", 0), AllAppsLabelKey.parse("com.demo.app#com.demo.app.Main"))
        assertEquals(AllAppsLabelKey("com.demo.app", 0), AllAppsLabelKey.parse("com.demo.app#Main#abc"))
        assertEquals(AllAppsLabelKey("com.demo.app", 0), AllAppsLabelKey.parse("com.demo.app"))
    }

    @Test
    fun `首段为空或键没有内容时没有包名`() {
        assertEquals(AllAppsLabelKey(null, 5), AllAppsLabelKey.parse("#Main#5"))
        assertEquals(AllAppsLabelKey(null, 0), AllAppsLabelKey.parse(null))
        assertEquals(AllAppsLabelKey(null, 0), AllAppsLabelKey.parse(""))
    }

    @Test
    fun `工具条目的 type 固定为 0`() {
        assertEquals(0, AllAppsClickPolicy.TOOL_TYPE)
    }
}
