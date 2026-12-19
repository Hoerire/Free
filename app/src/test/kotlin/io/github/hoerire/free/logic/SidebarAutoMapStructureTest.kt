package io.github.hoerire.free.logic

import io.github.hoerire.free.apps.automap.DexAutoMapConstants
import io.github.hoerire.free.logic.SidebarAutoMapDexFixture.ABSTRACT
import io.github.hoerire.free.logic.SidebarAutoMapDexFixture.CONSTRUCTOR
import io.github.hoerire.free.logic.SidebarAutoMapDexFixture.CONTEXT
import io.github.hoerire.free.logic.SidebarAutoMapDexFixture.Clazz
import io.github.hoerire.free.logic.SidebarAutoMapDexFixture.ITERATOR
import io.github.hoerire.free.logic.SidebarAutoMapDexFixture.INTENT
import io.github.hoerire.free.logic.SidebarAutoMapDexFixture.LIST
import io.github.hoerire.free.logic.SidebarAutoMapDexFixture.Method
import io.github.hoerire.free.logic.SidebarAutoMapDexFixture.OBJECT
import io.github.hoerire.free.logic.SidebarAutoMapDexFixture.PARCEL
import io.github.hoerire.free.logic.SidebarAutoMapDexFixture.PUBLIC
import io.github.hoerire.free.logic.SidebarAutoMapDexFixture.STATIC
import io.github.hoerire.free.logic.SidebarAutoMapDexFixture.STRING
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.sidebar.SidebarAutoMapDexFormat
import io.github.hoerire.free.logic.sidebar.SidebarAutoMapDex
import io.github.hoerire.free.logic.sidebar.SidebarDexClass
import io.github.hoerire.free.logic.sidebar.SidebarAutoMapStructure

/**
 * 合成的侧边栏宿主 dex：按真机侧边栏的结构特征布置助手、代理、入口、工具、快捷方式与平台启动类，
 * 供结构推断与定位规则的 JVM 测试使用。
 */
internal object SidebarAutoMapFixture {
    const val HELPER = "Ltest/Helper;"
    const val ABS_PROXY = "Ltest/AbsProxy;"
    const val LAUNCHER_PROXY = "Ltest/LauncherProxy;"
    const val TOOL_PROXY = "Ltest/ToolProxy;"
    const val SHORTCUT_PROXY = "Ltest/ShortcutProxy;"
    const val ENTRY = "Ltest/EntryBean;"
    const val ITEM = "Ltest/ItemBean;"
    const val TOOL_HELPER = "Ltest/ToolHelper;"
    const val ABS_TOOL = "Ltest/AbsTool;"
    const val IDENTIFY_TOOL = "Ltest/Tool3;"
    const val SHORTCUT_HELPER = "Ltest/ShortcutHelper;"
    const val SHORTCUT = "Ltest/Shortcut;"
    const val APP = "Ltest/App;"
    const val PLATFORM = "Ltest/AppPlatform;"

    /** 每个工具类都覆盖的点击方法名，以及前三个工具类覆盖的长按方法名。 */
    const val HANDLE = "onClick"
    const val SECOND_HANDLE = "onLongClick"
    const val TOOL_COUNT = 8
    const val LONG_PRESS_TOOL_COUNT = 3

    /** 识屏工具的点击方法体里出现的协议串，与入口对象的常量一致。 */
    const val SCREEN_IDENTIFY_MARK = "full_screen_ocr"

    /**
     * 生成宿主 dex。
     *
     * [concretePreload] 为 false 时代理基类没有有体的预加载方法，覆盖回退到抽象方法的分支；
     * [launcherDelegates] 为 true 时目录代理的加载方法把集合写入委托给同类里的另一个方法，覆盖间接修改集合的分支；
     * [extraClasses] 在标准类之后追加类，用于构造命中不唯一的场景。
     */
    fun dex(
        concretePreload: Boolean = true,
        launcherDelegates: Boolean = false,
        extraClasses: SidebarAutoMapDexFixture.Builder.() -> Unit = {},
    ): ByteArray {
        val b = SidebarAutoMapDexFixture.Builder()
        fun m(
            name: String,
            params: List<String> = emptyList(),
            ret: String = "V",
            flags: Int = PUBLIC,
            insns: IntArray = IntArray(0),
        ) = Method(name, params, ret, flags, insns)
        // 调用指令（35c）占 3 个单元：方法下标之后还有一个寄存器单元，夹具一律补 0。
        val listAdd = b.method(LIST, Method("add", listOf(OBJECT), "Z"))
        val listClear = b.method(LIST, Method("clear", emptyList(), "V"))
        val listIterator = b.method(LIST, Method("iterator", emptyList(), ITERATOR))
        val items = b.field(ABS_PROXY, LIST, "items")
        b.classes += Clazz(OBJECT)
        b.classes += Clazz(APP, OBJECT, staticFields = listOf(CONTEXT to "sContext"))
        b.classes += Clazz(
            HELPER,
            OBJECT,
            staticFields = listOf(HELPER to "INSTANCE"),
            instanceFields = listOf(LIST to "proxies"),
            directMethods = listOf(
                m("<init>", flags = CONSTRUCTOR or PUBLIC, insns = intArrayOf(0)),
                m(
                    "getInstance",
                    ret = HELPER,
                    flags = STATIC or PUBLIC,
                    insns = intArrayOf(0x22, b.type(HELPER), 0x69, b.field(HELPER, HELPER, "INSTANCE")),
                ),
            ),
            virtualMethods = listOf(
                m("init", listOf(CONTEXT), insns = intArrayOf(0x60, b.field(APP, CONTEXT, "sContext"))),
                m("initProxies", insns = intArrayOf(0x54, b.field(HELPER, LIST, "proxies"), 0x6e, listAdd, 0)),
                m(
                    "register",
                    insns = intArrayOf(0x22, b.type(LAUNCHER_PROXY), 0x22, b.type(TOOL_PROXY), 0x22, b.type(SHORTCUT_PROXY)),
                ),
            ),
        )
        b.classes += Clazz(
            ABS_PROXY,
            OBJECT,
            instanceFields = listOf(LIST to "items"),
            virtualMethods = listOfNotNull(
                m("getItems", ret = LIST, insns = intArrayOf(0x54, items)),
                m("clear", insns = intArrayOf(0x54, items, 0x6e, listClear, 0)),
                m("dump", insns = intArrayOf(0x54, items, 0x6e, listIterator, 0)),
                if (concretePreload) m("preload", insns = intArrayOf(0x54, items, 0x6e, listAdd, 0)) else null,
                m("abstractLoad", flags = ABSTRACT or PUBLIC),
            ),
        )
        b.classes += Clazz(
            LAUNCHER_PROXY,
            ABS_PROXY,
            staticFields = listOf("Z" to "sLoaded"),
            virtualMethods = listOfNotNull(
                m("findOrClone", listOf(STRING, STRING, "I"), ENTRY, insns = intArrayOf(0)),
                m(
                    "load",
                    insns =
                        if (launcherDelegates) {
                            intArrayOf(0x54, items, 0x6b, b.field(LAUNCHER_PROXY, "Z", "sLoaded"), 0x70, b.method(LAUNCHER_PROXY, Method("fill")), 0)
                        } else {
                            intArrayOf(0x54, items, 0x6b, b.field(LAUNCHER_PROXY, "Z", "sLoaded"), 0x6e, listAdd, 0)
                        },
                ),
                if (launcherDelegates) m("fill", insns = intArrayOf(0x54, items, 0x6e, listAdd, 0)) else null,
            ),
        )
        b.classes += Clazz(
            TOOL_PROXY,
            ABS_PROXY,
            virtualMethods = listOf(m("getTool", listOf(STRING), ENTRY, insns = intArrayOf(0))),
        )
        b.classes += Clazz(
            SHORTCUT_PROXY,
            ABS_PROXY,
            virtualMethods = listOf(m("loadShortcut", listOf(STRING, "Z"), ENTRY, insns = intArrayOf(0))),
        )
        b.classes += Clazz(
            ENTRY,
            ITEM,
            instanceFields = DexAutoMapConstants.PARCEL_TYPES.mapIndexed { index, type -> type to ("f" + index) },
            virtualMethods = listOf(
                m(
                    "writeToParcel",
                    listOf(PARCEL, "I"),
                    insns = DexAutoMapConstants.PARCEL_TYPES
                        .mapIndexed { index, type -> listOf(0x54, b.field(ENTRY, type, "f" + index)) }
                        .flatten()
                        .toIntArray(),
                ),
            ),
        )
        b.classes += Clazz(ITEM, OBJECT)
        b.classes += Clazz(
            TOOL_HELPER,
            OBJECT,
            staticFields = listOf(TOOL_HELPER to "INSTANCE"),
            directMethods = listOf(
                m(
                    "getInstance",
                    ret = TOOL_HELPER,
                    flags = STATIC or PUBLIC,
                    insns = intArrayOf(0x60, b.field(TOOL_HELPER, TOOL_HELPER, "INSTANCE"), 0x22, b.type(TOOL_HELPER), 0x69, b.field(TOOL_HELPER, TOOL_HELPER, "INSTANCE")),
                ),
                m("peek", ret = TOOL_HELPER, flags = STATIC or PUBLIC, insns = intArrayOf(0x60, b.field(TOOL_HELPER, TOOL_HELPER, "INSTANCE"))),
            ),
            virtualMethods = listOf(m("getToolByAlias", listOf(STRING), ABS_TOOL, insns = intArrayOf(0))),
        )
        b.classes += Clazz(
            ABS_TOOL,
            OBJECT,
            instanceFields = listOf(CONTEXT to "mContext"),
            virtualMethods = listOf(
                m(HANDLE, flags = ABSTRACT or PUBLIC),
                m(SECOND_HANDLE, flags = ABSTRACT or PUBLIC),
            ),
        )
        for (index in 0 until TOOL_COUNT) {
            val click = if (index == 3) intArrayOf(0x1a, b.str(SCREEN_IDENTIFY_MARK)) else intArrayOf(0)
            val longPress =
                if (index < LONG_PRESS_TOOL_COUNT) listOf(m(SECOND_HANDLE, insns = intArrayOf(0))) else emptyList()
            b.classes += Clazz("Ltest/Tool" + index + ";", ABS_TOOL, virtualMethods = listOf(m(HANDLE, insns = click)) + longPress)
        }
        b.classes += Clazz(
            SHORTCUT_HELPER,
            OBJECT,
            staticFields = listOf(SHORTCUT_HELPER to "INSTANCE"),
            virtualMethods = listOf(m("get", listOf(STRING), SHORTCUT, insns = intArrayOf(0))),
        )
        b.classes += Clazz(
            SHORTCUT,
            OBJECT,
            instanceFields = listOf("[B" to "icon", INTENT to "intent"),
            virtualMethods = listOf(m("getIcon", ret = "[B", insns = intArrayOf(0))),
        )
        b.classes += Clazz(
            PLATFORM,
            OBJECT,
            directMethods = listOf(
                m(
                    "launch",
                    listOf(INTENT),
                    "V",
                    STATIC or PUBLIC,
                    intArrayOf(0x71, b.method("Ltest/Starter;", Method("start", listOf(INTENT), "V", STATIC or PUBLIC)), 0),
                ),
            ),
        )
        b.classes += Clazz("Ltest/Starter;", OBJECT, directMethods = listOf(m("start", listOf(INTENT), "V", STATIC or PUBLIC, intArrayOf(0))))
        b.extraClasses()
        return b.build()
    }
}

/** 侧边栏入口解析的结构推断。 */
class SidebarAutoMapStructureTest {
    private val format = SidebarAutoMapDexFixture.format()

    private fun classGraph(extraClasses: SidebarAutoMapDexFixture.Builder.() -> Unit = {}): LinkedHashMap<String, SidebarDexClass> {
        val classes = LinkedHashMap<String, SidebarDexClass>()
        SidebarAutoMapDex.parse(SidebarAutoMapFixture.dex(extraClasses = extraClasses)).classDefs.forEach { classes[it.name] = it }
        return classes
    }

    @Test
    fun `按结构证据定位助手、代理基类与入口类`() {
        val structure = SidebarAutoMapStructure.resolve(classGraph(), format)!!
        assertEquals(SidebarAutoMapFixture.HELPER, structure.helper.name)
        assertEquals(SidebarAutoMapFixture.ABS_PROXY, structure.dataProxy.name)
        val entry = structure.entry!!
        assertEquals(SidebarAutoMapFixture.ENTRY, entry.bean.name)
        assertEquals(SidebarAutoMapFixture.ITEM, entry.item!!.name)
        assertEquals(DexAutoMapConstants.PARCEL_SEMANTICS, entry.semantics)
        assertEquals(DexAutoMapConstants.PARCEL_TYPES, entry.reads.map { it.type })
        assertEquals(true, entry.reads.all { it.read && !it.isStatic })
    }

    @Test
    fun `三个目录代理按方法签名区分`() {
        val structure = SidebarAutoMapStructure.resolve(classGraph(), format)!!
        assertEquals(SidebarAutoMapFixture.TOOL_PROXY, structure.toolProxy!!.name)
        assertEquals(SidebarAutoMapFixture.LAUNCHER_PROXY, structure.launcherProxy!!.name)
        assertEquals(SidebarAutoMapFixture.SHORTCUT_PROXY, structure.shortcutProxy!!.name)
    }

    @Test
    fun `工具、快捷方式与平台启动入口各自唯一命中`() {
        val structure = SidebarAutoMapStructure.resolve(classGraph(), format)!!
        assertEquals(SidebarAutoMapFixture.TOOL_HELPER, structure.toolHelper!!.name)
        assertEquals(SidebarAutoMapFixture.ABS_TOOL, structure.absTool!!.name)
        assertEquals(SidebarAutoMapFixture.SHORTCUT_HELPER, structure.shortcutHelper!!.name)
        assertEquals(SidebarAutoMapFixture.SHORTCUT, structure.shortcut!!.name)
        assertEquals(SidebarAutoMapFixture.PLATFORM, structure.appPlatformClass)
        assertEquals("launch", structure.appPlatformLaunch)
        assertEquals(SidebarAutoMapFixture.APP, structure.appContextClass)
        assertEquals("sContext", structure.appContextField)
    }

    @Test
    fun `助手候选不唯一时不产出结构`() {
        val second = "Ltest/Helper2;"
        val structure = SidebarAutoMapStructure.resolve(
            classGraph {
                classes += Clazz(
                    second,
                    OBJECT,
                    staticFields = listOf(second to "INSTANCE"),
                    instanceFields = listOf(LIST to "proxies"),
                    virtualMethods = listOf(
                        Method("init", listOf(CONTEXT)),
                        Method("register", insns = intArrayOf(0x22, type(SidebarAutoMapFixture.LAUNCHER_PROXY), 0x22, type(SidebarAutoMapFixture.TOOL_PROXY))),
                    ),
                )
            },
            format,
        )
        // 取第一个命中会让反射调用指向错误的宿主成员，命中两个候选时整体不产出结构。
        assertNull(structure)
    }

    @Test
    fun `Parcel 字段类型序列没有已知语义时不识别入口`() {
        // 查表函数没有已知形态时入口类不成立，依赖入口类名的三个代理随之不产出。
        val noSchema =
            SidebarAutoMapDexFormat(
                format.insnWidth,
                format.stringDescriptor,
                format.objectDescriptor,
                format.contextDescriptor,
                format.collectionTypes,
                { null },
            )
        val structure = SidebarAutoMapStructure.resolve(classGraph(), noSchema)!!
        assertNull(structure.entry)
        assertNull(structure.toolProxy)
        assertNull(structure.launcherProxy)
        assertNull(structure.shortcutProxy)
        assertEquals(SidebarAutoMapFixture.HELPER, structure.helper.name)
    }

    @Test
    fun `集合类型、构造方法与继承链判断`() {
        val graph = classGraph {
            classes += Clazz("Ltest/CycleA;", "Ltest/CycleB;")
            classes += Clazz("Ltest/CycleB;", "Ltest/CycleA;")
        }
        val cycleA = graph["Ltest/CycleA;"]!!
        assertTrue(SidebarAutoMapStructure.isSubclass(graph[SidebarAutoMapFixture.LAUNCHER_PROXY]!!, SidebarAutoMapFixture.ABS_PROXY, graph))
        assertFalse(SidebarAutoMapStructure.isSubclass(cycleA, "Ltest/Absent;", graph))
        assertEquals(SidebarAutoMapFixture.LAUNCHER_PROXY, SidebarAutoMapStructure.findSuffix(graph, "LauncherProxy;")!!.name)
        assertNull(SidebarAutoMapStructure.findSuffix(graph, "/Absent;"))
        assertEquals(listOf(true, true, false, false, false), listOf("<init>", "<clinit>", "init", "getInstance", "").map { SidebarAutoMapStructure.isCtor(it) })
        val collectionTypes =
            listOf(
                DexAutoMapConstants.COLLECTION_TYPES,
                listOf("Ljava/util/ArrayList;", "Ljava/util/concurrent/CopyOnWriteArraySet;", "Landroid/util/ArraySet;"),
            ).flatten()
        assertTrue(collectionTypes.all { SidebarAutoMapStructure.isCollectionType(it, format) })
        assertEquals(
            listOf(false, false, false),
            listOf(STRING, OBJECT, "Ljava/util/Map;").map { SidebarAutoMapStructure.isCollectionType(it, format) },
        )
    }
}
