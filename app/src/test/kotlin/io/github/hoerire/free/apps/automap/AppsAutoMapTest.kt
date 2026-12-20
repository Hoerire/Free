package io.github.hoerire.free.apps.automap

import java.io.File
import java.io.FileOutputStream
import java.lang.reflect.Field
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Before
import org.junit.Test
import io.github.hoerire.free.apps.automap.DexAutoMapConstants
import io.github.hoerire.free.apps.automap.PanelAutoMap
import io.github.hoerire.free.apps.automap.PanelAutoMapClassGraph
import io.github.hoerire.free.apps.automap.PanelAutoMapCoreRules
import io.github.hoerire.free.apps.automap.PanelAutoMapDexSource
import io.github.hoerire.free.apps.automap.PanelAutoMapResult
import io.github.hoerire.free.apps.automap.panelClassName
import io.github.hoerire.free.apps.automap.SidebarAutoMap
import io.github.hoerire.free.apps.automap.SidebarAutoMapClassGraph
import io.github.hoerire.free.apps.automap.SidebarAutoMapDexSource
import io.github.hoerire.free.apps.automap.SidebarAutoMapHelperRules
import io.github.hoerire.free.apps.automap.SidebarAutoMapProxyRules
import io.github.hoerire.free.apps.automap.SidebarAutoMapShortcutRules
import io.github.hoerire.free.apps.automap.SidebarAutoMapToolRules
import io.github.hoerire.free.apps.automap.SidebarDataProxyApi
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.logic.sidebar.PanelAutoMapDex
import io.github.hoerire.free.logic.sidebar.PanelAutoMapDexFixture
import io.github.hoerire.free.logic.sidebar.PanelAutoMapDexFormat
import io.github.hoerire.free.logic.sidebar.PanelDexClass
import io.github.hoerire.free.logic.sidebar.SidebarAutoMapDex
import io.github.hoerire.free.logic.sidebar.SidebarAutoMapDexFixture
import io.github.hoerire.free.logic.sidebar.SidebarAutoMapDexFixture.Clazz
import io.github.hoerire.free.logic.sidebar.SidebarAutoMapDexFixture.Method
import io.github.hoerire.free.logic.sidebar.SidebarAutoMapDexFixture.OBJECT
import io.github.hoerire.free.logic.sidebar.SidebarAutoMapFixture
import io.github.hoerire.free.logic.sidebar.SidebarAutoMapFixture.ABS_TOOL
import io.github.hoerire.free.logic.sidebar.SidebarAutoMapFixture.SECOND_HANDLE
import io.github.hoerire.free.logic.sidebar.SidebarAutoMapStructure
import io.github.hoerire.free.logic.sidebar.SidebarDexClass
import io.github.hoerire.free.logic.sidebar.SidebarStructure

// ==== 来源：apps/DexAutoMapConstantsTest.kt ====
/** EntryBean Parcel 形态表：现代 17 字段与 ColorOS 15 的 18 次读取都必须按完整类型序列识别。 */
class DexAutoMapConstantsTest {
    @Test
    fun `现代与 ColorOS 15 的 EntryBean 形态都能按类型序列识别`() {
        val modern = DexAutoMapConstants.parcelSchemaFor(DexAutoMapConstants.PARCEL_TYPES)
        assertNotNull(modern)
        modern!!
        assertEquals(17, modern.types.size)
        assertEquals(DexAutoMapConstants.PARCEL_SEMANTICS, modern.semantics)
        assertTrue("mutiUserId" in modern.semantics)

        val legacy = DexAutoMapConstants.parcelSchemaFor(DexAutoMapConstants.LEGACY_PARCEL_TYPES)
        assertNotNull(legacy)
        legacy!!
        assertEquals(18, legacy.types.size)
        assertEquals(DexAutoMapConstants.LEGACY_PARCEL_SEMANTICS, legacy.semantics)
        assertTrue("isCloned" in legacy.semantics)
        assertTrue("iconLink" in legacy.semantics)
        assertTrue("extraData" in legacy.semantics)
        assertFalse("mutiUserId" in legacy.semantics)
        assertNotEquals(modern, legacy)
    }

    @Test
    fun `形态表按长度与全部类型严格匹配`() {
        assertNull(DexAutoMapConstants.parcelSchemaFor(emptyList()))
        assertNull(DexAutoMapConstants.parcelSchemaFor(DexAutoMapConstants.PARCEL_TYPES.dropLast(1)))
        assertNull(DexAutoMapConstants.parcelSchemaFor(DexAutoMapConstants.LEGACY_PARCEL_TYPES.dropLast(1)))
        assertNull(
            DexAutoMapConstants.parcelSchemaFor(
                DexAutoMapConstants.PARCEL_TYPES.toMutableList().also { it[0] = "I" },
            ),
        )
    }
}

// ==== 来源：apps/PanelAutoMapClassGraphTest.kt ====
/** 更多面板的侧边栏 dex 解析在 JVM 上的结构核对：APK 读取、类图与 EntryBean / 代理类的定位规则。 */
class PanelAutoMapClassGraphTest {
    private val s = PanelAutoMapDexFixture.STRING
    private val format =
        PanelAutoMapDexFormat(
            DexAutoMapConstants.INSN_WIDTH,
            DexAutoMapConstants.DESC_STRING,
            DexAutoMapConstants.DESC_OBJECT,
            DexAutoMapConstants.COLLECTION_TYPES,
        )

    @Test
    fun `按 classes 序号读取 dex 并受数量上限约束`() {
        val file = File.createTempFile("panel-automap", ".apk")
        try {
            ZipOutputStream(FileOutputStream(file).buffered()).use { zip ->
                val names =
                    listOf("classes10.dex", "META-INF/classes.dex", "classes.dex", "resources.txt", "classes2.dex") +
                        (11..40).map { "classes" + it + ".dex" }
                names.forEach { name ->
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(name.toByteArray())
                    zip.closeEntry()
                }
            }
            val entries = PanelAutoMapDexSource.readEntries(file.path)
            assertEquals(DexAutoMapConstants.MAX_DEX_FILES, entries.size)
            assertEquals("classes.dex", String(entries[0]))
            assertEquals("classes2.dex", String(entries[1]))
            assertEquals("classes10.dex", String(entries[2]))
            assertEquals("classes39.dex", String(entries[31]))
        } finally {
            file.delete()
        }
    }

    @Test
    fun `描述符换算入口与 logic 判断一致`() {
        assertNull(panelClassName(null))
        assertEquals("com.oplus.sidebar.AllAppPanelView", panelClassName("Lcom/oplus/sidebar/AllAppPanelView;"))
        assertEquals("int", panelClassName("int"))
    }

    private fun method(name: String, params: List<String>, ret: String, insns: IntArray): PanelAutoMapDexFixture.Method =
        PanelAutoMapDexFixture.Method(name, params, ret, flags = 0x1, registers = 4, ins = 3, insns = insns)

    private fun fixtureDex(): ByteArray {
        val types = DexAutoMapConstants.PARCEL_TYPES
        val names = types.indices.map { "f" + it }
        // writeToParcel 按已知顺序读取 17 个字段（iget-object v0, v1, 字段下标）。
        val writes = types.indices.flatMap { listOf(0x54, it) }.toIntArray()
        val entry =
            PanelAutoMapDexFixture.Clazz(
                "Ltest/Entry;",
                "Ltest/Base;",
                instanceFields = types.zip(names),
                virtualMethods = listOf(method("writeToParcel", listOf(PanelAutoMapDexFixture.PARCEL, "I"), "V", writes)),
            )
        val other =
            PanelAutoMapDexFixture.Clazz(
                "Ltest/Other;",
                null,
                instanceFields = listOf(s to "only"),
                virtualMethods = listOf(method("writeToParcel", listOf(PanelAutoMapDexFixture.PARCEL, "I"), "V", intArrayOf(0x54, 0))),
            )
        fun proxy(name: String, m: PanelAutoMapDexFixture.Method): PanelAutoMapDexFixture.Clazz =
            PanelAutoMapDexFixture.Clazz(name, null, staticFields = listOf(name to "INSTANCE"), virtualMethods = listOf(m))
        val tool = proxy("Ltest/ToolProxy;", method("getBean", listOf(s), "Ltest/Entry;", intArrayOf(0)))
        val launcher = proxy("Ltest/LauncherProxy;", method("find", listOf(s, s, "I"), "Ltest/Entry;", intArrayOf(0)))
        val shortcut = proxy("Ltest/ShortcutProxy;", method("load", listOf(s, "Z"), "Ltest/Entry;", intArrayOf(0)))
        return PanelAutoMapDexFixture.Builder().apply {
            classes += entry
            classes += PanelAutoMapDexFixture.Clazz("Ltest/Base;", null)
            classes += other
            classes += tool
            classes += launcher
            classes += shortcut
        }.build()
    }

    @Test
    fun `类图按名取类、沿继承链取成员并缓存方法体`() {
        val classes = LinkedHashMap<String, PanelDexClass>()
        PanelAutoMapDex.parse(fixtureDex()).forEach { classes[it.name] = it }
        val graph = PanelAutoMapClassGraph(classes, format) { _, _ -> }
        val entry = graph.cls("Ltest/Entry;")!!
        assertNull(graph.cls("Ltest/Missing;"))
        assertTrue(graph.fields(null).isEmpty())
        assertTrue(graph.methods(null).isEmpty())
        assertEquals(listOf("Ltest/Entry;", "Ltest/Base;"), graph.hierarchy(entry).map { it.name })
        assertEquals("Ltest/Entry;", graph.findSuffix("/Entry;")?.name)
        assertNull(graph.findSuffix("/Absent;"))
        assertEquals(DexAutoMapConstants.PARCEL_TYPES.size, graph.fields(entry).size)
        val writeToParcel = graph.methods(entry).single()
        val body = graph.body(entry, writeToParcel)
        assertSame(body, graph.body(entry, writeToParcel))
        assertEquals(DexAutoMapConstants.PARCEL_TYPES, body.fields.map { it.type })
        assertTrue(graph.body(entry, writeToParcel).calls.isEmpty())
    }

    @Test
    fun `按 writeToParcel 的字段读取顺序识别 EntryBean 并定位三个代理类`() {
        val classes = LinkedHashMap<String, PanelDexClass>()
        PanelAutoMapDex.parse(fixtureDex()).forEach { classes[it.name] = it }
        val rules = PanelAutoMapCoreRules(PanelAutoMapClassGraph(classes, format) { _, _ -> })
        val (bean, schema) = rules.findEntryBeanClass()!!
        assertEquals("Ltest/Entry;", bean.name)
        assertEquals(DexAutoMapConstants.PARCEL_SEMANTICS, schema.semantics)
        val proxies = rules.findProxyClasses("Ltest/Entry;")!!
        assertEquals("Ltest/ToolProxy;", proxies.first?.name)
        assertEquals("Ltest/LauncherProxy;", proxies.second?.name)
        assertEquals("Ltest/ShortcutProxy;", proxies.third?.name)
        // 没有返回 EntryBean 的方法时不产出代理类。
        assertNull(rules.findProxyClasses("Ltest/Absent;")?.first)
    }
}

// ==== 来源：apps/SidebarAutoMapFixtureTest.kt ====
/**
 * 用真机侧边栏 APK 夹具核对 [SidebarAutoMap]/[PanelAutoMap] 的入口与面板结构解析。
 *
 * 夹具由环境变量 FREE_TEST_SIDEBAR_APKS 给出（分号或换行分隔的 APK 绝对路径）；
 * 未提供时整例跳过，不把大 APK 或带本机路径的清单提交进仓库。
 */
class SidebarAutoMapFixtureTest {
    private fun fixtures(): List<String> {
        val raw = System.getenv("FREE_TEST_SIDEBAR_APKS")
        assumeNotNull(raw)
        return raw!!
            .split(';', '\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    }

    private fun resetCaches() {
        for (name in listOf("SidebarAutoMap", "PanelAutoMap")) {
            val cls = Class.forName("io.github.hoerire.free.apps.automap." + name)
            for (fieldName in listOf("cached", "failed", "pendingReason")) {
                val field = runCatching { cls.getDeclaredField(fieldName) }.getOrNull() ?: continue
                field.isAccessible = true
                when (field.type) {
                    java.lang.Boolean.TYPE -> field.setBoolean(null, false)
                    else -> field.set(null, null)
                }
            }
        }
    }

    @Test
    fun `夹具 APK 的入口字段、代理与面板结构完整解析`() {
        val fixtures = fixtures()
        for (apk in fixtures) {
            resetCaches()
            val side = SidebarAutoMap.resolvePaths(listOf(apk))
            assertNotNull("SidebarAutoMap: " + apk, side)
            side!!
            for (semantic in listOf("alias", "label", "iconRes", "type", "pkg", "category", "isHidden")) {
                assertNotNull(apk + " entryField " + semantic, side.entryField(semantic))
            }
            val legacy = side.entryField("isCloned") != null
            if (legacy) {
                assertNotNull(apk + " legacy iconLink", side.entryField("iconLink"))
                assertNotNull(apk + " legacy extraData", side.entryField("extraData"))
                assertTrue(apk + " legacy schema should not expose mutiUserId", side.entryField("mutiUserId") == null)
            } else {
                assertNotNull(apk + " modern mutiUserId", side.entryField("mutiUserId"))
            }
            assertNotNull(apk + " helperClass", side.helperClass)
            assertNotNull(apk + " entryBeanClass", side.entryBeanClass)
            assertNotNull(apk + " launcherProxyClass", side.launcherProxyClass)
            assertNotNull(apk + " toolProxyClass", side.toolProxyClass)
            assertNotNull(apk + " shortcutProxyClass", side.shortcutProxyClass)
            assertNotNull(apk + " launcherLoad", side.launcherLoad)
            assertNotNull(apk + " toolHelperClass", side.toolHelperClass)
            assertNotNull(apk + " shortcutHelperClass", side.shortcutHelperClass)

            val panel = side.panel
            assertNotNull(apk + " panel", panel)
            panel!!
            assertEquals(apk + " entryBean class", side.entryBeanClass, panel.classes.entryBean)
            assertEquals(apk + " launcherProxy class", side.launcherProxyClass, panel.classes.launcherProxy)
            assertEquals(apk + " toolProxy class", side.toolProxyClass, panel.classes.toolProxy)
            assertEquals(apk + " entry fields", side.entryFields, panel.labels.entryFields)
            assertNotNull(apk + " labels.entryBeanField", panel.labels.entryBeanField)
            assertNotNull(apk + " labels.titleLabelData", panel.classes.titleLabelData)
            assertNotNull(apk + " labels.titleCtor", panel.labels.titleCtor)
            assertNotNull(apk + " labels.titleTextField", panel.labels.textField)
            assertNotNull(apk + " labels.titleKeyField", panel.labels.keyField)
            assertNotNull(apk + " labels.clickTypeField", panel.labels.clickTypeField)
            assertNotNull(apk + " panel.searchHelper", panel.panel.searchHelper)
            assertNotNull(apk + " panel.allAppAdapter", panel.panel.allAppAdapter)
            assertNotNull(apk + " adapter.dataField", panel.adapter.dataField)
            assertNotNull(apk + " adapter.itemClickField", panel.adapter.itemClickField)
            assertNotNull(apk + " launcherProxy.findInCache", panel.launcherProxy.findInCache)
            assertNotNull(apk + " launcherProxy.createAndAdd", panel.launcherProxy.createAndAdd)
            assertNotNull(apk + " labels.entryFiveArgCtor", panel.labels.entryFiveArgCtor)
            val ctorParams = panel.labels.entryFiveArgCtorParams
            assertTrue(apk + " ctor params " + ctorParams, ctorParams.size == 5)
            assertTrue(
                apk + " ctor params should name entry roles " + ctorParams,
                ctorParams.containsAll(listOf("alias", "pkg", "activity", "type")),
            )
            if (legacy) {
                assertNotNull(apk + " legacy isCloned field", panel.labels.entryFields["isCloned"])
                assertTrue(
                    apk + " legacy entryFields should not expose mutiUserId",
                    panel.labels.entryFields["mutiUserId"] == null,
                )
                assertTrue(
                    apk + " legacy launcher params " + panel.launcherProxy.findParams,
                    panel.launcherProxy.findParams.contains("isCloned"),
                )
                assertTrue(
                    apk + " legacy ctor params " + ctorParams,
                    ctorParams.contains("isCloned"),
                )
            } else {
                assertTrue(
                    apk + " launcher params " + panel.launcherProxy.findParams,
                    panel.launcherProxy.findParams.contains("userId"),
                )
                assertTrue(
                    apk + " ctor params " + ctorParams,
                    ctorParams.contains("mutiUserId"),
                )
            }
        }
    }
}

// ==== 来源：apps/SidebarAutoMapRulesTest.kt ====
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

// ==== 来源：apps/SidebarAutoMapTest.kt ====
/**
 * 侧边栏入口解析的 APK 读取与入口对象：在 JVM 上用合成 dex 打成的临时 APK 核对读取上限、
 * 定位结果、进程内缓存与失败状态。模块日志经 [ModuleLog.attach] 截获，用于核对日志码。
 */
class SidebarAutoMapTest {
    private val codes = ArrayList<String>()
    private val files = ArrayList<File>()
    private lateinit var sinkField: Field
    private var originalSink: Any? = null

    @Before
    fun captureModuleLog() {
        sinkField = ModuleLog::class.java.getDeclaredField("sink").apply { isAccessible = true }
        originalSink = sinkField.get(null)
        ModuleLog.attach { _, code, _ -> codes += code }
        resetCaches()
    }

    @After
    fun restoreModuleLog() {
        sinkField.set(null, originalSink)
        resetCaches()
        files.forEach { it.delete() }
    }

    /** 入口对象与「更多」面板解析都按进程记住结果与失败，逐例清空。 */
    private fun resetCaches() {
        for (name in listOf("SidebarAutoMap", "PanelAutoMap")) {
            val cls = Class.forName("io.github.hoerire.free.apps.automap." + name)
            for (fieldName in listOf("cached", "failed", "pendingReason")) {
                val field = runCatching { cls.getDeclaredField(fieldName) }.getOrNull() ?: continue
                field.isAccessible = true
                when (field.type) {
                    java.lang.Boolean.TYPE -> field.setBoolean(null, false)
                    else -> field.set(null, null)
                }
            }
        }
        codes.clear()
    }

    private fun sidebarCodes(): List<String> = codes.filter { it.startsWith("SIDEBAR_AUTOMAP_") }

    /** 把 dex 字节打成只含 classes.dex 的临时 APK。 */
    private fun apk(dex: ByteArray, name: String = "classes.dex"): File {
        val file = File.createTempFile("sidebar-automap", ".apk")
        files += file
        ZipOutputStream(FileOutputStream(file).buffered()).use { zip ->
            zip.putNextEntry(ZipEntry(name))
            zip.write(dex)
            zip.closeEntry()
        }
        return file
    }

    @Test
    fun `按 classes 序号读取 dex 并受数量上限约束`() {
        val file = File.createTempFile("sidebar-automap", ".apk")
        files += file
        ZipOutputStream(FileOutputStream(file).buffered()).use { zip ->
            val names =
                listOf("classes10.dex", "META-INF/classes.dex", "classes.dex", "resources.txt", "classes2.dex") +
                    (11..40).map { "classes" + it + ".dex" }
            names.forEach { name ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(name.toByteArray())
                zip.closeEntry()
            }
        }
        val entries = SidebarAutoMapDexSource.readDexEntries(file.path)
        assertEquals(DexAutoMapConstants.MAX_DEX_FILES, entries.size)
        assertEquals("classes.dex", String(entries[0]))
        assertEquals("classes2.dex", String(entries[1]))
        assertEquals("classes10.dex", String(entries[2]))
        assertEquals("classes39.dex", String(entries[31]))
        assertEquals(emptyList<ByteArray>(), SidebarAutoMapDexSource.readDexEntries(apk(ByteArray(0), "other.bin").path))
    }

    @Test
    fun `从 APK 定位侧边栏宿主的成员并按进程缓存结果`() {
        val apk = apk(SidebarAutoMapFixture.dex())
        val result = SidebarAutoMap.resolvePaths(listOf(apk.path))!!
        assertEquals(SidebarAutoMapFixture.HELPER, result.helperClass)
        assertEquals("init", result.init)
        assertEquals("proxies", result.proxiesField)
        assertEquals("initProxies", result.initProxies)
        assertEquals("INSTANCE", result.helperSingletonField)
        assertEquals("getInstance", result.helperSingletonFactory)
        assertTrue(result.helperNoArgConstructor)
        assertEquals("getItems", result.dataAccessor)
        assertEquals("preload", result.preload)
        assertEquals(listOf("clear"), result.clearLike)
        assertEquals("load", result.launcherLoad)
        assertEquals("f0", result.entryField("alias"))
        assertEquals("f12", result.entryField("isHidden"))
        assertEquals("getToolByAlias", result.getToolByAlias)
        assertEquals("INSTANCE", result.toolSingletonField)
        assertEquals("onClick", result.handle)
        assertEquals(listOf("onClick=8", "onLongClick=3"), result.handleCounts)
        assertEquals("get", result.getShortcut)
        assertEquals("INSTANCE", result.shortcutSingletonField)
        assertEquals("icon", result.shortcutIconField)
        assertEquals("getIcon", result.shortcutGetIcon)
        assertEquals("launch", result.appPlatformLaunch)
        assertEquals("mContext", result.absToolContextField)
        assertEquals(SidebarAutoMapFixture.TOOL_HELPER, result.toolHelperClass)
        assertEquals("getInstance", result.toolSingletonFactory)
        assertEquals(SidebarAutoMapFixture.SHORTCUT_HELPER, result.shortcutHelperClass)
        assertEquals(SidebarAutoMapFixture.ENTRY, result.entryBeanClass)
        assertEquals(SidebarAutoMapFixture.LAUNCHER_PROXY, result.launcherProxyClass)
        assertEquals(SidebarAutoMapFixture.TOOL_PROXY, result.toolProxyClass)
        assertEquals(SidebarAutoMapFixture.SHORTCUT_PROXY, result.shortcutProxyClass)
        assertEquals(SidebarAutoMapFixture.PLATFORM, result.appPlatformClass)
        assertEquals(SidebarAutoMapFixture.IDENTIFY_TOOL, result.screenIdentifyToolClass)
        assertEquals(SidebarAutoMapFixture.APP, result.appContextClass)
        assertEquals("sContext", result.appContextField)
        // 「更多」面板的结构由 PanelAutoMap 解析，入口对象只把它并入结果。
        val panel = PanelAutoMap::class.java.getDeclaredField("cached").apply { isAccessible = true }.get(null) as PanelAutoMapResult?
        assertSame(panel, result.panel)
        assertEquals(panel?.mainPanel?.stateCandidates.orEmpty(), result.panelStateCandidates)
        val state = panel?.mainPanel?.stateCandidates.orEmpty().firstOrNull() ?: "-"
        val summary =
            ("i=initProxies;x=proxies;d=getItems;p=preload;l=load;t=getToolByAlias;h=onClick:8;s=get;c=icon;S=" + state +
                ";a=launch;f=f0/f1/f2/f6/f7/f10/f13/f12;P=" + (panel?.summary() ?: "-")).take(360)
        // 摘要整体截断到 360 个字符。
        assertEquals(summary, result.summary())
        assertEquals(listOf("SIDEBAR_AUTOMAP_OK_" + summary), sidebarCodes())
    }

    @Test
    fun `类表为空时以异常类名作为失败原因码且只诊断一次`() {
        val badMagic = SidebarAutoMapFixture.dex().also { it[3] = 'x'.code.toByte() }
        val apk = apk(badMagic)
        assertNull(SidebarAutoMap.resolvePaths(listOf(apk.path)))
        // dex 解码失败的原因码经 simpleName 进入日志：类名 AutoMapException 是日志码的一部分。
        assertEquals(listOf("SIDEBAR_AUTOMAP_FAILED_AutoMapException"), sidebarCodes())
        // 失败同样被记住：之后不再解析，也不再输出日志。
        assertNull(SidebarAutoMap.resolvePaths(listOf(apk(SidebarAutoMapFixture.dex()).path)))
        assertEquals(1, sidebarCodes().size)
        assertNull(SidebarAutoMap.cachedResult())
    }

    @Test
    fun `找不到助手类时以 NO_HELPER 结束`() {
        val plain =
            SidebarAutoMapDexFixture.Builder().apply { classes += Clazz(OBJECT) }.build()
        assertNull(SidebarAutoMap.resolvePaths(listOf(apk(plain).path)))
        assertEquals(listOf("SIDEBAR_AUTOMAP_FAILED_NO_HELPER"), sidebarCodes())
    }

    @Test
    fun `没有 APK 路径时以 NO_APK 结束`() {
        assertNull(SidebarAutoMap.resolvePaths(listOf("", "  ")))
        assertEquals(listOf("SIDEBAR_AUTOMAP_FAILED_NO_APK"), sidebarCodes())
    }

    @Test
    fun `单个 APK 读取失败不阻断其余 APK`() {
        val missing = File(filesDirectory(), "absent-" + System.nanoTime() + ".apk").path
        val result = SidebarAutoMap.resolvePaths(listOf(missing, apk(SidebarAutoMapFixture.dex()).path))
        assertEquals("load", result!!.launcherLoad)
        assertEquals(1, sidebarCodes().size)
        assertTrue(sidebarCodes().single().startsWith("SIDEBAR_AUTOMAP_OK_"))
    }

    private fun filesDirectory(): File = File(System.getProperty("java.io.tmpdir"))
}
