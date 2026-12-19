package io.github.hoerire.free.logic

import io.github.hoerire.free.config.PinnedTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.radial.PinnedAppsGroup
import io.github.hoerire.free.logic.radial.PinnedAppsListRules

/** 测试用条目：只带规则读取的字段，不依赖图标位图。 */
private data class Entry(
    val target: PinnedTarget,
    val title: String,
    val pkg: String,
)

class PinnedAppsListRulesTest {
    private val app = PinnedTarget.App("com.example.app", "com.example.app.Main")
    private val service = PinnedTarget.App("com.example.service", "")
    private val tool = PinnedTarget.Sidebar(PinnedTarget.Kind.Tool, "tool", 0)
    private val shortcut = PinnedTarget.Sidebar(PinnedTarget.Kind.Shortcut, "shortcut", 0)
    private val appEntry = PinnedTarget.Sidebar(PinnedTarget.Kind.AppEntry, "entry", 0)
    private val clone = PinnedTarget.Sidebar(PinnedTarget.Kind.CloneApp, "com.example.app#999", 999)

    private val pkg: (Entry) -> String = Entry::pkg
    private val title: (Entry) -> String = Entry::title
    private val target: (Entry) -> PinnedTarget = Entry::target

    @Test
    fun appNeedsLaunchEntryWhileSidebarEntriesAreAlwaysLaunchable() {
        assertTrue(PinnedAppsListRules.hasLaunchEntry(app))
        assertFalse(PinnedAppsListRules.hasLaunchEntry(service))
        assertTrue(PinnedAppsListRules.hasLaunchEntry(tool))
        assertTrue(PinnedAppsListRules.hasLaunchEntry(shortcut))
        assertTrue(PinnedAppsListRules.hasLaunchEntry(appEntry))
        assertTrue(PinnedAppsListRules.hasLaunchEntry(clone))
    }

    /** 空白关键字不做过滤，返回的仍是输入列表本身。 */
    @Test
    fun blankQueryReturnsTheInputListItself() {
        val entries = listOf(Entry(tool, "Tool", "tool"), Entry(app, "App", "com.example.app"))
        assertSame(entries, PinnedAppsListRules.candidates(entries, "", pkg, title))
        assertSame(entries, PinnedAppsListRules.candidates(entries, "   ", pkg, title))
    }

    @Test
    fun queryMatchesTitleOrPackageIgnoringCase() {
        val wechat = Entry(app, "WeChat", "com.tencent.mm")
        val reader = Entry(tool, "Reader", "com.example.reader")
        val entries = listOf(wechat, reader)

        assertEquals(listOf(wechat), PinnedAppsListRules.candidates(entries, "wechat", pkg, title))
        assertEquals(listOf(wechat), PinnedAppsListRules.candidates(entries, "TENCENT", pkg, title))
        assertEquals(listOf(reader), PinnedAppsListRules.candidates(entries, "example.reader", pkg, title))
        // 同时命中多条时保持原有顺序。
        assertEquals(entries, PinnedAppsListRules.candidates(entries, "e", pkg, title))
        assertEquals(emptyList<Entry>(), PinnedAppsListRules.candidates(entries, "missing", pkg, title))
    }

    /** 分组顺序固定为工具、快捷入口、分身应用、应用，没有条目的分组不出现。 */
    @Test
    fun groupsFollowFixedOrderAndSkipEmptyOnes() {
        val cloned = Entry(clone, "Clone", "com.example.app")
        val applied = Entry(app, "App", "com.example.app")
        val entries = listOf(applied, cloned, Entry(shortcut, "Shortcut", "shortcut"))

        val groups = PinnedAppsListRules.groups(entries, emptySet(), target)

        assertEquals(
            listOf(PinnedAppsGroup.Shortcuts, PinnedAppsGroup.ClonedApps, PinnedAppsGroup.Apps),
            groups.map { it.first },
        )
        assertEquals(
            listOf(listOf(entries[2]), listOf(cloned), listOf(applied)),
            groups.map { it.second },
        )
    }

    @Test
    fun shortcutsGroupHoldsBothShortcutsAndAppEntries() {
        val entries = listOf(
            Entry(appEntry, "Entry", "entry"),
            Entry(shortcut, "Shortcut", "shortcut"),
            Entry(tool, "Tool", "tool"),
        )

        val groups = PinnedAppsListRules.groups(entries, emptySet(), target)

        assertEquals(
            listOf(
                PinnedAppsGroup.Tools to listOf(entries[2]),
                PinnedAppsGroup.Shortcuts to listOf(entries[0], entries[1]),
            ),
            groups,
        )
    }

    /** 已添加的条目排在本组最前；已添加与未添加的条目各自保持原有相对顺序。 */
    @Test
    fun selectedEntriesComeFirstWithinTheirGroup() {
        val first = Entry(app, "A", "com.a")
        val second = Entry(PinnedTarget.App("com.b", "com.b.Main"), "B", "com.b")
        val third = Entry(PinnedTarget.App("com.c", "com.c.Main"), "C", "com.c")
        val fourth = Entry(PinnedTarget.App("com.d", "com.d.Main"), "D", "com.d")
        val entries = listOf(first, second, third, fourth)

        val groups = PinnedAppsListRules.groups(entries, setOf(second.target, fourth.target), target)

        assertEquals(
            listOf(PinnedAppsGroup.Apps to listOf(second, fourth, first, third)),
            groups,
        )
    }

    /** 没有启动入口的应用项在菜单中无法启动，不出现在任何分组。 */
    @Test
    fun entriesWithoutLaunchEntryBelongToNoGroup() {
        val serviceEntry = Entry(service, "Service", "com.example.service")

        assertEquals(
            emptyList<Pair<PinnedAppsGroup, List<Entry>>>(),
            PinnedAppsListRules.groups(listOf(serviceEntry), emptySet(), target),
        )
        assertEquals(
            emptyList<Pair<PinnedAppsGroup, List<Entry>>>(),
            PinnedAppsListRules.groups(listOf(serviceEntry), setOf(service), target),
        )
    }
}
