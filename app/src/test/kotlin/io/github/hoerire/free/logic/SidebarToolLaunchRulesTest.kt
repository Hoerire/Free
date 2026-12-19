package io.github.hoerire.free.logic

import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.logic.sidebar.SidebarToolLaunchRules.addDeclaredPackages
import io.github.hoerire.free.logic.sidebar.SidebarToolLaunchRules.coldStart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 冷启动兜底：候选包的整理顺序、排除规则，以及安装查询与启动调用只按需执行。 */
class SidebarToolLaunchRulesTest {
    @Test
    fun declaredPackagesKeepFirstSeenOrderAndDropBlankOrUnsupportedValues() {
        val candidates = LinkedHashSet<String>()
        candidates += "from.entry"

        addDeclaredPackages(candidates, " a ")
        addDeclaredPackages(candidates, " a ")
        addDeclaredPackages(candidates, "")
        addDeclaredPackages(candidates, "   ")
        addDeclaredPackages(candidates, arrayOf<Any>("b", "", 1))
        addDeclaredPackages(candidates, arrayOfNulls<String>(2))
        addDeclaredPackages(candidates, listOf("list"))
        addDeclaredPackages(candidates, 42)
        addDeclaredPackages(candidates, null)

        assertEquals(listOf("from.entry", " a ", "b"), candidates.toList())
    }

    @Test
    fun coldStartTriesCandidatesInOrderAndStopsAtFirstLaunch() {
        val checked = ArrayList<String>()
        val launched = ArrayList<String>()

        val result =
            coldStart(
                candidates = listOf(
                    KnownPackages.SIDEBAR,
                    "gone",
                    KnownPackages.MODULE,
                    "fails",
                    "ok",
                    "later",
                ),
                isInstalled = {
                    checked += it
                    it != "gone"
                },
                launch = {
                    launched += it
                    it == "ok"
                },
            )

        assertEquals("ok", result)
        assertEquals(listOf("gone", "fails", "ok"), checked)
        assertEquals(listOf("fails", "ok"), launched)
    }

    @Test
    fun coldStartReturnsNullWhenNoCandidateLaunches() {
        val launched = ArrayList<String>()

        val result =
            coldStart(
                candidates = listOf(KnownPackages.SIDEBAR, KnownPackages.MODULE, "fails"),
                isInstalled = { true },
                launch = {
                    launched += it
                    false
                },
            )

        assertNull(result)
        assertEquals(listOf("fails"), launched)
        assertNull(coldStart(emptyList(), isInstalled = { error("不应查询") }, launch = { error("不应启动") }))
    }
}
