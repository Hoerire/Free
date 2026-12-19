package io.github.hoerire.free.apps

import io.github.hoerire.free.logic.sidebar.SidebarAutoMapDex
import io.github.hoerire.free.logic.SidebarAutoMapDexFixture
import io.github.hoerire.free.logic.SidebarAutoMapFixture
import io.github.hoerire.free.logic.SidebarAutoMapDexFixture.Clazz
import io.github.hoerire.free.logic.SidebarAutoMapDexFixture.Method
import io.github.hoerire.free.logic.SidebarAutoMapFixture.ABS_TOOL
import io.github.hoerire.free.logic.SidebarAutoMapFixture.SECOND_HANDLE
import io.github.hoerire.free.logic.sidebar.SidebarAutoMapStructure
import io.github.hoerire.free.logic.sidebar.SidebarDexClass
import io.github.hoerire.free.logic.sidebar.SidebarStructure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.apps.automap.DexAutoMapConstants
import io.github.hoerire.free.apps.automap.SidebarAutoMapClassGraph
import io.github.hoerire.free.apps.automap.SidebarAutoMapHelperRules
import io.github.hoerire.free.apps.automap.SidebarDataProxyApi
import io.github.hoerire.free.apps.automap.SidebarAutoMapProxyRules
import io.github.hoerire.free.apps.automap.SidebarAutoMapShortcutRules
import io.github.hoerire.free.apps.automap.SidebarAutoMapToolRules

/** 侧边栏入口解析的类图与各组定位规则：在合成的宿主 dex 上核对定位结果、方法体缓存与日志出口。 */
class SidebarAutoMapRulesTest {
    private val warnings = ArrayList<String>()
    private val format = SidebarAutoMapDexFixture.format()
    private val graph: SidebarAutoMapClassGraph
    private val structure: SidebarStructure

    init {
        val loaded = load(SidebarAutoMapFixture.dex())
        graph = loaded.first
        structure = loaded.second
    }

    /** 解码一份宿主 dex 并推断结构，返回类图与结构。 */
    private fun load(dex: ByteArray): Pair<SidebarAutoMapClassGraph, SidebarStructure> {
        val classes = LinkedHashMap<String, SidebarDexClass>()
        SidebarAutoMapDex.parse(dex).classDefs.forEach { classes[it.name] = it }
        val graph = SidebarAutoMapClassGraph(classes, format) { message, _ -> warnings += message }
        return graph to SidebarAutoMapStructure.resolve(classes, format)!!
    }

    @Test
    fun `类图缓存方法体并转调结构判断`() {
        val entry = graph.classes[SidebarAutoMapFixture.ENTRY]!!
        val writeToParcel = entry.data()!!.methods.single()
        val body = graph.decodeBody(entry, writeToParcel)
        // 同一个方法的方法体只解码一次，之后返回同一份结果。
        assertSame(body, graph.decodeBody(entry, writeToParcel))
        assertEquals(DexAutoMapConstants.PARCEL_TYPES, body.fields.map { it.type })
        val launcher = graph.classes[SidebarAutoMapFixture.LAUNCHER_PROXY]!!
        assertTrue(graph.isSubclass(launcher, SidebarAutoMapFixture.ABS_PROXY))
        assertFalse(graph.isSubclass(entry, SidebarAutoMapFixture.ABS_PROXY))
        assertTrue(graph.isCollectionType("Ljava/util/ArrayList;"))
        assertFalse(graph.isCollectionType("Ljava/util/Map;"))
        assertTrue(graph.isCtor("<clinit>"))
        assertFalse(graph.isCtor("onClick"))
        graph.logWarn("SIDEBAR_AUTOMAP_RULE_TEST")
        assertEquals(listOf("SIDEBAR_AUTOMAP_RULE_TEST"), warnings)
    }

    @Test
    fun `助手类规则定位 init、代理集合、单例字段与单例工厂`() {
        val helper = SidebarAutoMapHelperRules(graph).resolveHelper(structure)
        assertEquals("init", helper.init)
        assertEquals("proxies", helper.proxiesField)
        assertEquals("initProxies", helper.initProxies)
        assertEquals("INSTANCE", helper.helperSingletonField)
        // 单例工厂取 new 自身的那个，不取只读单例字段的 peek。
        assertEquals("getInstance", helper.helperSingletonFactory)
        assertTrue(helper.helperNoArgConstructor)
    }

    @Test
    fun `入口字段按 Parcel 读取顺序对应语义名`() {
        val fields = SidebarAutoMapHelperRules(graph).resolveEntryFields(structure)
        assertEquals(
            DexAutoMapConstants.PARCEL_SEMANTICS.mapIndexed { index, semantic -> semantic to ("f" + index) }.toMap(),
            fields,
        )
        assertEquals("f7", fields["pkg"])
        assertNull(fields["isCloned"])
    }

    @Test
    fun `代理基类规则定位数据字段、访问方法、预加载方法与清空类方法`() {
        val dataProxy = SidebarAutoMapProxyRules(graph).resolveDataProxy(structure)
        assertEquals("items", dataProxy.dataField)
        assertEquals("getItems", dataProxy.dataAccessor)
        // 预加载取第一个读写集合且不清空、不遍历的有体方法；dump 因调用 iterator 被排除。
        assertEquals("preload", dataProxy.preload)
        assertEquals(listOf("clear"), dataProxy.clearLike)
    }

    @Test
    fun `目录代理规则定位读取数据并写加载标志的方法`() {
        val rules = SidebarAutoMapProxyRules(graph)
        val dataProxy = rules.resolveDataProxy(structure)
        assertEquals("load", rules.resolveLauncherLoad(structure, dataProxy))
        // 数据集合字段未知时不定位加载方法，避免指向只写加载标志的无关方法。
        assertNull(rules.resolveLauncherLoad(structure, SidebarDataProxyApi(null, null, null, emptyList())))
    }

    @Test
    fun `代理基类没有有体的预加载方法时回退到唯一的抽象方法`() {
        val (variant, variantStructure) = load(SidebarAutoMapFixture.dex(concretePreload = false))
        val dataProxy = SidebarAutoMapProxyRules(variant).resolveDataProxy(variantStructure)
        assertEquals("abstractLoad", dataProxy.preload)
        assertEquals(listOf("clear"), dataProxy.clearLike)
    }

    @Test
    fun `加载方法经同类里的另一个方法修改集合时同样被定位`() {
        val (variant, variantStructure) = load(SidebarAutoMapFixture.dex(launcherDelegates = true))
        val rules = SidebarAutoMapProxyRules(variant)
        // 自身只读数据集合并写加载标志，集合写入发生在它调用的同类方法里。
        assertEquals("load", rules.resolveLauncherLoad(variantStructure, rules.resolveDataProxy(variantStructure)))
    }

    @Test
    fun `工具助手规则定位按别名取工具方法与单例工厂`() {
        val tool = SidebarAutoMapToolRules(graph).resolveToolHelper(structure)
        assertEquals("getToolByAlias", tool.getToolByAlias)
        assertEquals("INSTANCE", tool.toolSingletonField)
        assertEquals(SidebarAutoMapFixture.TOOL_HELPER, tool.toolHelperClass)
        assertEquals("getInstance", tool.toolSingletonFactory)
    }

    @Test
    fun `工具基类规则定位 Context 字段、点击处理方法与识屏工具`() {
        val absTool = SidebarAutoMapToolRules(graph).resolveAbsTool(structure)
        assertEquals("mContext", absTool.absToolContextField)
        // 点击处理方法取被最多子类覆盖且唯一领先的无参 void 方法。
        assertEquals("onClick", absTool.handle)
        assertEquals(listOf("onClick=8", "onLongClick=3"), absTool.handleCounts)
        assertEquals(SidebarAutoMapFixture.IDENTIFY_TOOL, absTool.screenIdentifyToolClass)
    }

    @Test
    fun `点击处理方法的覆盖数并列时不下结论`() {
        // 再加 5 个只覆盖长按方法的工具类后，长按与点击的覆盖数同为 8。
        val (variant, variantStructure) = load(
            SidebarAutoMapFixture.dex(
                extraClasses = {
                    for (index in 0 until 5) {
                        classes += Clazz(
                            "Ltest/LongPress" + index + ";",
                            ABS_TOOL,
                            virtualMethods = listOf(Method(SECOND_HANDLE, insns = intArrayOf(0))),
                        )
                    }
                },
            ),
        )
        val absTool = SidebarAutoMapToolRules(variant).resolveAbsTool(variantStructure)
        assertNull(absTool.handle)
        assertEquals(listOf("onClick=8", "onLongClick=8"), absTool.handleCounts)
        assertNull(absTool.screenIdentifyToolClass)
        assertEquals("mContext", absTool.absToolContextField)
    }

    @Test
    fun `快捷方式规则定位取快捷方式方法、单例字段与图标成员`() {
        val rules = SidebarAutoMapShortcutRules(graph)
        val helper = rules.resolveShortcutHelper(structure)
        assertEquals("get", helper.getShortcut)
        assertEquals("INSTANCE", helper.shortcutSingletonField)
        val shortcut = rules.resolveShortcut(structure)
        assertEquals("icon", shortcut.shortcutIconField)
        assertEquals("getIcon", shortcut.shortcutGetIcon)
    }

    @Test
    fun `各组规则在结构完整的宿主上不输出日志`() {
        val helperRules = SidebarAutoMapHelperRules(graph)
        val proxyRules = SidebarAutoMapProxyRules(graph)
        val toolRules = SidebarAutoMapToolRules(graph)
        val shortcutRules = SidebarAutoMapShortcutRules(graph)
        val dataProxy = proxyRules.resolveDataProxy(structure)
        helperRules.resolveHelper(structure)
        proxyRules.resolveLauncherLoad(structure, dataProxy)
        helperRules.resolveEntryFields(structure)
        toolRules.resolveToolHelper(structure)
        toolRules.resolveAbsTool(structure)
        shortcutRules.resolveShortcutHelper(structure)
        shortcutRules.resolveShortcut(structure)
        assertTrue(warnings.toString(), warnings.isEmpty())
    }
}
