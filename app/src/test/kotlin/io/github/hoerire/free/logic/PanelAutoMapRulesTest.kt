package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.sidebar.PanelDexFieldAccess
import io.github.hoerire.free.logic.sidebar.PanelDexBody
import io.github.hoerire.free.logic.sidebar.PanelDexInsn
import io.github.hoerire.free.logic.sidebar.PanelAutoMapDexFormat
import io.github.hoerire.free.logic.sidebar.PanelDex
import io.github.hoerire.free.logic.sidebar.PanelDexFieldRef
import io.github.hoerire.free.logic.sidebar.PanelDexMethodRef
import io.github.hoerire.free.logic.sidebar.PanelDexMethodInfo
import io.github.hoerire.free.logic.sidebar.PanelDexClass
import io.github.hoerire.free.logic.sidebar.PanelAutoMapRules

class PanelAutoMapRulesTest {
    private val s = "Ljava/lang/String;"
    private val format =
        PanelAutoMapDexFormat(IntArray(256) { 1 }, s, "Ljava/lang/Object;", setOf("Ljava/util/List;", "Ljava/util/ArrayList;"))
    private val emptyDex =
        PanelDex(ByteArray(0), arrayOf(), arrayOf(), IntArray(0), IntArray(0), IntArray(0), IntArray(0), arrayOf(), IntArray(0), IntArray(0), IntArray(0))

    private fun cls(name: String, superName: String? = null): PanelDexClass = PanelDexClass(name, superName, emptyDex, 0)

    private fun ctor(params: List<String>, codeOff: Long = 1): PanelDexMethodInfo =
        PanelDexMethodInfo("<init>", params, "V", isStatic = false, flags = 0x10002, codeOff = codeOff)

    private fun iput(reg: Int, name: String): PanelDexInsn =
        PanelDexInsn(0x59, dst = reg, field = PanelDexFieldRef("Ltest/Entry;", s, name))

    @Test
    fun `描述符换算为类名`() {
        assertNull(PanelAutoMapRules.classNameOf(null))
        assertEquals("foo.bar.Baz", PanelAutoMapRules.classNameOf("Lfoo/bar/Baz;"))
        assertEquals("java.util.Map\$Entry", PanelAutoMapRules.classNameOf("Ljava/util/Map\$Entry;"))
        assertEquals("I", PanelAutoMapRules.classNameOf("I"))
        assertEquals("a.b", PanelAutoMapRules.classNameOf("a/b"))
        // 长度不足 3 的描述符不按对象描述符处理。
        assertEquals("L;", PanelAutoMapRules.classNameOf("L;"))
    }

    @Test
    fun `集合类型按已知描述符与包名后缀识别`() {
        val known = listOf("Ljava/util/List;", "Ljava/util/ArrayList;", "Ljava/util/concurrent/CopyOnWriteArrayList;", "Landroid/util/SparseArray;", "Ljava/util/concurrent/Queue;")
        val unknown = listOf("Ljava/util/Map;", s, "I", "Landroid/util/Pair;", "Ljava/io/List;")
        known.forEach { assertTrue(it, PanelAutoMapRules.isCollectionType(it, format)) }
        unknown.forEach { assertFalse(it, PanelAutoMapRules.isCollectionType(it, format)) }
    }

    @Test
    fun `构造方法与类初始化方法都识别为构造`() {
        assertTrue(PanelAutoMapRules.isCtor("<init>"))
        assertTrue(PanelAutoMapRules.isCtor("<clinit>"))
        assertFalse(PanelAutoMapRules.isCtor("init"))
    }

    @Test
    fun `EntryBean 五参构造按参数集合识别而不要求顺序`() {
        val modern = PanelDexMethodInfo("<init>", listOf("I", s, s, "I", s), "V", false, 0x10002, 1)
        val legacy = PanelDexMethodInfo("<init>", listOf(s, s, "Z", s, "I"), "V", false, 0x10002, 1)
        val other = PanelDexMethodInfo("<init>", listOf(s, s, s, "Z", "Z"), "V", false, 0x10002, 1)
        assertTrue(PanelAutoMapRules.hasEntryBeanCtorShape(modern, format))
        assertTrue(PanelAutoMapRules.hasEntryBeanCtorShape(legacy, format))
        assertFalse(PanelAutoMapRules.hasEntryBeanCtorShape(other, format))
        assertFalse(PanelAutoMapRules.hasEntryBeanCtorShape(ctor(listOf(s, s, s, "I")), format))
        assertFalse(PanelAutoMapRules.hasEntryBeanCtorShape(PanelDexMethodInfo("make", listOf("I", s, s, "I", s), s, false, 0x1, 1), format))
    }

    @Test
    fun `构造参数语义由写入字段的寄存器来源推出`() {
        val params = listOf(s, s, "I", "I", s)
        val origins = mapOf(0 to -1, 1 to 0, 2 to 1, 3 to 2, 4 to 3, 5 to 4)
        val insns = listOf(
            iput(1, "mPkg"),
            iput(2, "mActivity"),
            iput(3, "mType"),
            // 经 move 转手后的寄存器仍能追溯到参数。
            PanelDexInsn(0x01, dst = 6, srcReg = 4),
            iput(6, "mMutiUserId"),
            iput(5, "mAlias"),
        )
        val result =
            PanelAutoMapRules.entryCtorParams(
                entryMethods = listOf(ctor(params)),
                entryFields = fields,
                format = format,
                readParamOrigins = { origins },
                readHierarchyNames = { setOf("Ltest/Entry;") },
                readInsns = { insns },
            )
        assertEquals(listOf("pkg", "activity", "type", "mutiUserId", "alias"), result)
    }

    @Test
    fun `ColorOS 15 的分身构造以 isCloned 为主语义`() {
        val params = listOf(s, "I", "Z", s, s)
        val origins = mapOf(0 to -1, 1 to 0, 2 to 1, 3 to 2, 4 to 3, 5 to 4)
        val insns = listOf(iput(2, "mType"), iput(3, "mIsCloned"), iput(4, "mPkg"), iput(5, "mActivity"))
        val legacyFields =
            linkedMapOf(
                "alias" to "mAlias",
                "isCloned" to "mIsCloned",
                "pkg" to "mPkg",
                "activity" to "mActivity",
                "type" to "mType",
                "isZoomCloneEnable" to "mIsCloned",
            )
        val result =
            PanelAutoMapRules.entryCtorParams(
                entryMethods = listOf(ctor(params)),
                entryFields = legacyFields,
                format = format,
                readParamOrigins = { origins },
                readHierarchyNames = { setOf("Ltest/Entry;") },
                readInsns = { insns },
            )
        assertEquals(listOf("alias", "type", "isCloned", "pkg", "activity"), result)
    }

    @Test
    fun `参数语义不完整或候选不唯一时不产出`() {
        val params = listOf(s, s, "I", "I", s)
        val origins = mapOf(0 to -1, 1 to 0, 2 to 1, 3 to 2, 4 to 3, 5 to 4)
        // 缺少 mutiUserId 的写入：对应参数没有语义。
        val incomplete = listOf(iput(1, "mPkg"), iput(2, "mActivity"), iput(3, "mType"))
        assertEquals(
            emptyList<String>(),
            PanelAutoMapRules.entryCtorParams(listOf(ctor(params)), fields, format, { origins }, { setOf("Ltest/Entry;") }, { incomplete }),
        )
        // 字段不属于 EntryBean 的继承链：写入不计入。
        val outside = listOf(PanelDexInsn(0x59, dst = 1, field = PanelDexFieldRef("Ltest/Other;", s, "mPkg")))
        assertEquals(
            emptyList<String>(),
            PanelAutoMapRules.entryCtorParams(listOf(ctor(params)), fields, format, { origins }, { setOf("Ltest/Entry;") }, { outside }),
        )
        var decoded = 0
        val two = listOf(ctor(params), ctor(params.reversed()))
        assertEquals(
            emptyList<String>(),
            PanelAutoMapRules.entryCtorParams(two, fields, format, { origins }, { setOf("Ltest/Entry;") }, { decoded++; emptyList() }),
        )
        // 候选不唯一或没有方法体时不读取指令流。
        assertEquals(0, decoded)
        assertEquals(
            emptyList<String>(),
            PanelAutoMapRules.entryCtorParams(listOf(ctor(params, codeOff = 0)), fields, format, { origins }, { setOf("Ltest/Entry;") }, { decoded++; emptyList() }),
        )
        assertEquals(0, decoded)
        assertEquals(
            emptyList<String>(),
            PanelAutoMapRules.entryCtorParams(listOf(ctor(params)), emptyMap(), format, { origins }, { setOf("Ltest/Entry;") }, { decoded++; emptyList() }),
        )
        assertEquals(0, decoded)
    }

    private fun find(params: List<String>, codeOff: Long = 1): PanelDexMethodInfo =
        PanelDexMethodInfo("find", params, "Ltest/Entry;", isStatic = false, flags = 0x1, codeOff = codeOff)

    @Test
    fun `查找方法的两个 String 参数按与 EntryBean 字段的比较推出`() {
        val origins = mapOf(1 to 0, 2 to 1, 3 to 2)
        val equals = PanelDexMethodRef("Ltest/Entry;", "equals", listOf(s, s), "Z")
        val insns = listOf(
            PanelDexInsn(0x54, dst = 5, srcReg = 0, field = PanelDexFieldRef("Ltest/Entry;", s, "mPkg")),
            PanelDexInsn(0x6e, ref = equals, argRegs = listOf(5, 1)),
            PanelDexInsn(0x54, dst = 6, srcReg = 0, field = PanelDexFieldRef("Ltest/Entry;", s, "mActivity")),
            PanelDexInsn(0x6e, ref = equals, argRegs = listOf(6, 2)),
        )
        val result =
            PanelAutoMapRules.launcherParams(
                m = find(listOf(s, s, "I")),
                entryFields = fields,
                format = format,
                entryHierarchy = { listOf(cls("Ltest/Entry;")) },
                methods = { emptyList() },
                body = { _, _ -> PanelDexBody() },
                readParamOrigins = { origins },
                readInsns = { insns },
            )
        assertEquals(listOf("pkg", "activity", "userId"), result)
    }

    @Test
    fun `经访问方法取得的字段值同样用于比对且布尔参数记为 isCloned`() {
        val origins = mapOf(1 to 0, 2 to 1, 3 to 2)
        val entry = cls("Ltest/Entry;", "Ltest/Base;")
        val getter = PanelDexMethodInfo("getPkg", emptyList(), s, isStatic = false, flags = 0x1, codeOff = 1)
        val readsPkg =
            PanelDexBody(fields = listOf(PanelDexFieldAccess(read = true, isStatic = false, owner = "Ltest/Entry;", name = "mPkg", type = s)))
        val equals = PanelDexMethodRef("Ltest/Entry;", "equals", listOf(s, s), "Z")
        val insns = listOf(
            PanelDexInsn(0x6e, ref = PanelDexMethodRef("Ltest/Entry;", "getPkg", emptyList(), s), argRegs = listOf(0)),
            PanelDexInsn(0x0c, dst = 4),
            PanelDexInsn(0x6e, ref = equals, argRegs = listOf(4, 2)),
            PanelDexInsn(0x54, dst = 6, srcReg = 0, field = PanelDexFieldRef("Ltest/Entry;", s, "mActivity")),
            PanelDexInsn(0x6e, ref = equals, argRegs = listOf(6, 1)),
        )
        val result =
            PanelAutoMapRules.launcherParams(
                m = find(listOf(s, s, "Z")),
                entryFields = fields,
                format = format,
                entryHierarchy = { listOf(entry, cls("Ltest/Base;")) },
                methods = { c -> if (c === entry) listOf(getter) else emptyList() },
                body = { _, _ -> readsPkg },
                readParamOrigins = { origins },
                readInsns = { insns },
            )
        assertEquals(listOf("activity", "pkg", "isCloned"), result)
    }

    @Test
    fun `查找方法参数形状不符或语义推不全时不产出且不读取方法体`() {
        var reads = 0
        val none = { reads++; emptyList<PanelDexInsn>() }
        val hierarchy = { reads++; emptyList<PanelDexClass>() }
        fun run(m: PanelDexMethodInfo?, entryFields: Map<String, String> = fields): List<String> =
            PanelAutoMapRules.launcherParams(
                m = m,
                entryFields = entryFields,
                format = format,
                entryHierarchy = hierarchy,
                methods = { emptyList() },
                body = { _, _ -> PanelDexBody() },
                readParamOrigins = { emptyMap() },
                readInsns = none,
            )
        assertEquals(emptyList<String>(), run(null).also { assertEquals(0, reads) })
        assertEquals(emptyList<String>(), run(find(listOf(s, s, s))).also { assertEquals(0, reads) })
        assertEquals(emptyList<String>(), run(find(listOf(s, s, "I")), emptyMap()).also { assertEquals(0, reads) })
        assertEquals(emptyList<String>(), run(find(listOf(s, s, "I")), mapOf("pkg" to "mPkg")).also { assertEquals(0, reads) })
        // 形状相符但参数来源表为空：只读取继承链，不读取指令流，结果为空。
        assertEquals(emptyList<String>(), run(find(listOf(s, s, "I")), fields).also { assertEquals(1, reads) })
    }

    private val fields =
        linkedMapOf(
            "alias" to "mAlias",
            "label" to "mLabel",
            "pkg" to "mPkg",
            "activity" to "mActivity",
            "type" to "mType",
            "mutiUserId" to "mMutiUserId",
        )
}
