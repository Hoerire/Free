package io.github.hoerire.free.logic

import io.github.hoerire.free.logic.sidebar.SidebarToolCatalogRules.descriptorOf
import io.github.hoerire.free.logic.sidebar.SidebarToolCatalogRules.isCatalogProxy
import io.github.hoerire.free.logic.sidebar.SidebarToolCatalogRules.isEntryBean
import io.github.hoerire.free.logic.sidebar.SidebarToolCatalogRules.preloadNameOf
import io.github.hoerire.free.logic.sidebar.SidebarToolCatalogRules.proxyKindOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.sidebar.SidebarToolProxyKind

/** 目录读取中的纯判断：代理归类、预加载方法名取舍与目录条目对象识别。 */
class SidebarToolCatalogRulesTest {
    private val launcher = "Lcom/sb/DataProxy\$Launcher;"
    private val tool = "Lcom/sb/DataProxy\$Tool;"
    private val shortcut = "Lcom/sb/DataProxy\$Shortcut;"

    @Test
    fun descriptorUsesStructureNotation() {
        assertEquals("Lfoo/bar/Baz;", descriptorOf("foo.bar.Baz"))
    }

    @Test
    fun onlyTheThreeCatalogProxiesAreRead() {
        assertTrue(isCatalogProxy("com.sb.DataProxy\$Launcher", launcher, tool, shortcut))
        assertTrue(isCatalogProxy("com.sb.DataProxy\$Tool", launcher, tool, shortcut))
        assertTrue(isCatalogProxy("com.sb.DataProxy\$Shortcut", launcher, tool, shortcut))

        assertFalse(isCatalogProxy("com.sb.DataProxy\$UserLayout", launcher, tool, shortcut))
        assertFalse(isCatalogProxy("com.sb.DataProxy\$Launcher", null, null, null))
    }

    @Test
    fun proxyKindTakesLauncherBeforeToolBeforeShortcut() {
        assertEquals(
            SidebarToolProxyKind.LAUNCHER,
            proxyKindOf("com.sb.DataProxy\$Launcher", launcher, tool, shortcut),
        )
        assertEquals(
            SidebarToolProxyKind.TOOL,
            proxyKindOf("com.sb.DataProxy\$Tool", launcher, tool, shortcut),
        )
        assertEquals(
            SidebarToolProxyKind.SHORTCUT,
            proxyKindOf("com.sb.DataProxy\$Shortcut", launcher, tool, shortcut),
        )
        assertNull(proxyKindOf("com.sb.DataProxy\$UserLayout", launcher, tool, shortcut))
        assertNull(proxyKindOf("com.sb.DataProxy\$Tool", null, null, null))

        // 描述符重复时先命中的类别生效：同一个类同时被解析为启动器与工具代理时按启动器处理。
        assertEquals(
            SidebarToolProxyKind.LAUNCHER,
            proxyKindOf("com.sb.DataProxy\$Tool", tool, tool, tool),
        )
        assertEquals(
            SidebarToolProxyKind.TOOL,
            proxyKindOf("com.sb.DataProxy\$Shortcut", null, shortcut, shortcut),
        )
    }

    @Test
    fun preloadNameSkipsDestructiveAndEmptyNames() {
        assertEquals("load", preloadNameOf("load", listOf("clear", "destroy")))
        assertEquals("load", preloadNameOf("load", emptyList()))

        assertNull(preloadNameOf("clear", listOf("clear", "destroy")))
        assertNull(preloadNameOf("destroy", listOf("clear", "destroy")))
        assertNull(preloadNameOf(null, listOf("clear")))
    }

    @Test
    fun entryBeanIsRecognizedByResolvedClassNameOnly() {
        assertTrue(isEntryBean("com.sb.EntryBean", "Lcom/sb/EntryBean;"))

        assertFalse(isEntryBean("com.sb.EntryBean", null))
        assertFalse(isEntryBean("com.sb.EntryBean\$Sub", "Lcom/sb/EntryBean;"))
    }
}
