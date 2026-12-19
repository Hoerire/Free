package io.github.hoerire.free.apps

import io.github.hoerire.free.logic.sidebar.PanelAutoMapDex
import io.github.hoerire.free.logic.sidebar.PanelAutoMapDexFormat
import io.github.hoerire.free.logic.PanelAutoMapDexFixture
import io.github.hoerire.free.logic.sidebar.PanelDexClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import io.github.hoerire.free.apps.automap.DexAutoMapConstants
import io.github.hoerire.free.apps.automap.PanelAutoMapDexSource
import io.github.hoerire.free.apps.automap.panelClassName
import io.github.hoerire.free.apps.automap.PanelAutoMapClassGraph
import io.github.hoerire.free.apps.automap.PanelAutoMapCoreRules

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
