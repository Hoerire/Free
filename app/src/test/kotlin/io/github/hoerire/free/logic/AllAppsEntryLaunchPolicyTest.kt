package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.sidebar.AllAppsEntryLaunchPolicy

/** 更多面板条目启动顺序的纯逻辑：工具通道与 EntryBean 启动的先后、旧布局下的分身识别。 */
class AllAppsEntryLaunchPolicyTest {
    private val calls = ArrayList<String>()

    private fun tool(result: Boolean = true): (String) -> Boolean = { alias ->
        calls.add("tool:" + alias)
        result
    }

    private fun bean(result: Boolean = true): () -> Boolean = {
        calls.add("bean")
        result
    }

    @Test
    fun `显示行分发兜底时工具先走工具通道`() {
        assertTrue(AllAppsEntryLaunchPolicy.dispatchFallback("scan", isTool = true, tool(), bean()))
        assertEquals(listOf("tool:scan"), calls)
    }

    @Test
    fun `工具通道没有执行成功时再按 EntryBean 启动`() {
        assertTrue(AllAppsEntryLaunchPolicy.dispatchFallback("scan", isTool = true, tool(false), bean()))
        assertEquals(listOf("tool:scan", "bean"), calls)
    }

    @Test
    fun `非工具条目先按 EntryBean 启动 成功后不再走工具通道`() {
        assertTrue(AllAppsEntryLaunchPolicy.dispatchFallback("alias", isTool = false, tool(), bean()))
        assertEquals(listOf("bean"), calls)
    }

    @Test
    fun `非工具条目按 EntryBean 启动失败后才走工具通道`() {
        assertTrue(AllAppsEntryLaunchPolicy.dispatchFallback("alias", isTool = false, tool(), bean(false)))
        assertEquals(listOf("bean", "tool:alias"), calls)
    }

    @Test
    fun `没有别名时不走工具通道`() {
        assertFalse(AllAppsEntryLaunchPolicy.dispatchFallback(null, isTool = true, tool(), bean(false)))
        assertEquals(listOf("bean"), calls)
        calls.clear()
        assertFalse(AllAppsEntryLaunchPolicy.dispatchFallback("", isTool = false, tool(), bean(false)))
        assertEquals(listOf("bean"), calls)
    }

    @Test
    fun `所有入口都没有执行成功时返回 false`() {
        assertFalse(AllAppsEntryLaunchPolicy.dispatchFallback("scan", isTool = true, tool(false), bean(false)))
        assertFalse(AllAppsEntryLaunchPolicy.launchEntry("scan", {}, tool(false), bean(false)))
    }

    @Test
    fun `直接拉起时工具通道成功则不输出诊断也不按 EntryBean 启动`() {
        var diagnostics = 0
        val launched = AllAppsEntryLaunchPolicy.launchEntry("scan", { diagnostics++ }, tool(), bean())
        assertTrue(launched)
        assertEquals(0, diagnostics)
        assertEquals(listOf("tool:scan"), calls)
    }

    @Test
    fun `工具通道没有承接时先输出一次诊断再按 EntryBean 启动`() {
        val order = ArrayList<String>()
        val launched =
            AllAppsEntryLaunchPolicy.launchEntry(
                alias = "scan",
                onToolMissed = { order.add("diagnostic") },
                launchTool = { alias ->
                    order.add("tool:" + alias)
                    false
                },
                launchBean = {
                    order.add("bean")
                    true
                },
            )
        assertTrue(launched)
        assertEquals(listOf("tool:scan", "diagnostic", "bean"), order)
    }

    @Test
    fun `没有别名时同样先输出诊断再按 EntryBean 启动`() {
        var diagnostics = 0
        val launched = AllAppsEntryLaunchPolicy.launchEntry(null, { diagnostics++ }, tool(), bean(false))
        assertFalse(launched)
        assertEquals(1, diagnostics)
        assertEquals(listOf("bean"), calls)
    }

    @Test
    fun `现代布局不由模块侧拉起 且不读取分身字段`() {
        var reads = 0
        val decision =
            AllAppsEntryLaunchPolicy.legacyDecision(
                legacyLayout = false,
                isTool = false,
                isCloned = { reads++; true },
                hasEntry = true,
            )
        assertFalse(decision.launchSelf)
        assertFalse(decision.clone)
        assertFalse(decision.cloneUsesHostClick)
        assertEquals(0, reads)
    }

    @Test
    fun `旧布局下普通应用由模块侧显式拉起`() {
        val decision = AllAppsEntryLaunchPolicy.legacyDecision(true, isTool = false, isCloned = { false }, hasEntry = true)
        assertTrue(decision.launchSelf)
        assertFalse(decision.clone)
        assertFalse(decision.cloneUsesHostClick)
    }

    @Test
    fun `旧布局下分身保留宿主点击并输出诊断`() {
        val decision = AllAppsEntryLaunchPolicy.legacyDecision(true, isTool = false, isCloned = { true }, hasEntry = true)
        assertFalse(decision.launchSelf)
        assertTrue(decision.clone)
        assertTrue(decision.cloneUsesHostClick)
    }

    @Test
    fun `旧布局下工具或没有 EntryBean 时不由模块侧拉起`() {
        val tool = AllAppsEntryLaunchPolicy.legacyDecision(true, isTool = true, isCloned = { false }, hasEntry = true)
        assertFalse(tool.launchSelf)
        assertFalse(tool.cloneUsesHostClick)
        val missing = AllAppsEntryLaunchPolicy.legacyDecision(true, isTool = false, isCloned = { false }, hasEntry = false)
        assertFalse(missing.launchSelf)
        assertFalse(missing.cloneUsesHostClick)
    }

    @Test
    fun `分身字段缺失时不是分身`() {
        assertFalse(AllAppsEntryLaunchPolicy.legacyDecision(true, isTool = false, isCloned = { null }, hasEntry = true).clone)
    }
}
