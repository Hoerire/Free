package io.github.hoerire.free.apps.sidebar

import java.lang.reflect.Field
import java.lang.reflect.InvocationTargetException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import io.github.hoerire.free.apps.sidebar.SidebarLocalToolHelpers
import io.github.hoerire.free.apps.sidebar.SidebarLocalToolReflection.callNoArgVoid
import io.github.hoerire.free.apps.sidebar.SidebarLocalToolReflection.declaredMethod
import io.github.hoerire.free.apps.sidebar.SidebarLocalToolReflection.fieldValue
import io.github.hoerire.free.apps.sidebar.SidebarLocalToolReflection.findField
import io.github.hoerire.free.apps.sidebar.SidebarLocalToolReflection.findFieldOfType
import io.github.hoerire.free.apps.sidebar.SidebarLocalToolReflection.unwrap
import io.github.hoerire.free.log.ModuleLog

// ==== 来源：apps/SidebarLocalToolHelpersTest.kt ====
/**
 * 宿主助手类单例的获取：静态单例字段、静态工厂与公开无参构造三级尝试，取不到时每个类只报一次。
 * 日志码经构造参数与 [ModuleLog.attach] 截获。
 */
class SidebarLocalToolHelpersTest {
    private class SingletonHolder {
        companion object {
            @JvmStatic
            var instance: Any? = SingletonHolder()
        }
    }

    private class FactoryHolder {
        companion object {
            @JvmStatic
            var instance: Any? = null

            @JvmStatic
            fun get(): FactoryHolder = FactoryHolder()
        }
    }

    private class ConstructibleHolder {
        companion object {
            @JvmStatic
            var instance: Any? = null
        }
    }

    private class ForeignHolder {
        companion object {
            @JvmStatic
            var instance: Any? = "text"
        }
    }

    private class BareHolder

    private val warns = ArrayList<String>()
    private val moduleCodes = ArrayList<String>()
    private val helpers = SidebarLocalToolHelpers(warn = { code, _ -> warns += code })
    private lateinit var sinkField: Field
    private var originalSink: Any? = null

    @Before
    fun captureModuleLog() {
        sinkField = ModuleLog::class.java.getDeclaredField("sink").apply { isAccessible = true }
        originalSink = sinkField.get(null)
        ModuleLog.attach { _, code, _ -> moduleCodes += code }
    }

    @After
    fun restoreModuleLog() {
        sinkField.set(null, originalSink)
    }

    @Test
    fun readsTheStaticSingletonField() {
        val helper = helpers.helperInstance(SingletonHolder::class.java, "instance")

        assertSame(SingletonHolder.instance, helper)
        assertTrue(warns.isEmpty())
    }

    @Test
    fun fallsBackToTheStaticFactoryWhenTheFieldIsEmpty() {
        val helper =
            helpers.helperInstance(
                FactoryHolder::class.java,
                singletonField = "instance",
                factoryMethod = "get",
            )

        assertSame(FactoryHolder::class.java, helper?.javaClass)
        assertTrue(warns.isEmpty())
    }

    @Test
    fun constructsOnlyWhenAllowedAndWritesTheSingletonBack() {
        assertNull(helpers.helperInstance(ConstructibleHolder::class.java, "instance"))
        assertNull(ConstructibleHolder.instance)

        val helper =
            helpers.helperInstance(
                ConstructibleHolder::class.java,
                singletonField = "instance",
                allowNoArgConstructor = true,
                writeSingletonOnConstruct = true,
            )

        assertSame(helper, ConstructibleHolder.instance)
        assertSame(helper, helpers.helperInstance(ConstructibleHolder::class.java, "instance"))
    }

    @Test
    fun rejectsASingletonOfAnotherType() {
        assertNull(helpers.helperInstance(ForeignHolder::class.java, "instance"))
        assertEquals("text", ForeignHolder.instance)
    }

    @Test
    fun reportsAMissingHelperOncePerClass() {
        assertNull(helpers.helperInstance(BareHolder::class.java, "instance"))
        assertNull(helpers.helperInstance(BareHolder::class.java, "instance"))

        assertEquals(1, warns.size)
        val code = warns.single()
        assertTrue(code, code.startsWith("SIDEBAR_HELPER_MISSING_BareHolder_static_methods["))
        assertTrue(code, code.contains("_static_fields[") && code.contains("_ctors[()]"))
        assertEquals(listOf(code), moduleCodes)
    }
}

// ==== 来源：apps/SidebarLocalToolReflectionTest.kt ====
/** 侧边栏本地工具的反射访问：字段与方法沿类层级查找、按精确参数类型匹配、只调用无参 void 方法。 */
class SidebarLocalToolReflectionTest {
    private open class Base {
        protected val inherited: Int = 5

        @JvmField
        var tagged: CharSequence? = null

        companion object {
            @JvmStatic
            val staticText: CharSequence = "static"
        }
    }

    private class Child : Base() {
        private val own: Int = 7

        fun take(text: String): String = "took:" + text

        fun count(text: String): Int = text.length
    }

    class Actions {
        var ran = 0

        fun run() {
            ran++
        }

        fun fail(): Unit = error("boom")

        fun value(): Int = 1
    }

    @Test
    fun findFieldWalksUpToTheDeclaringClass() {
        val type = Child::class.java
        val child = Child()

        assertEquals(7, findField(type, "own")?.get(child))
        assertEquals(5, findField(type, "inherited")?.get(child))
        assertEquals("static", findField(type, "staticText")?.get(null))
        assertNull(findField(type, "missing"))
    }

    @Test
    fun findFieldOfTypeSkipsStaticFieldsAndStopsBeforeObject() {
        val type = Child::class.java
        val child = Child()
        child.tagged = "tag"

        assertEquals("tag", findFieldOfType(type, CharSequence::class.java)?.get(child))
        assertEquals(7, findFieldOfType(type, Int::class.javaPrimitiveType!!)?.get(child))
        assertNull(findFieldOfType(type, Thread::class.java))
    }

    @Test
    fun declaredMethodMatchesNameAndExactParameterTypes() {
        val type = Child::class.java
        val child = Child()

        assertEquals("took:x", declaredMethod(type, "take", String::class.java)?.invoke(child, "x"))
        assertEquals(3, declaredMethod(type, "count", String::class.java)?.invoke(child, "abc"))
        assertNull(declaredMethod(type, "take", Integer.TYPE))
        assertNull(declaredMethod(type, "take"))
        assertNull(declaredMethod(type, "missing", String::class.java))
    }

    @Test
    fun callNoArgVoidOnlyCountsPublicNoArgVoidCalls() {
        val actions = Actions()

        assertTrue(callNoArgVoid(actions, "missing", "run"))
        assertEquals(1, actions.ran)
        assertFalse(callNoArgVoid(actions, "fail"))
        assertFalse(callNoArgVoid(actions, "value"))
        assertFalse(callNoArgVoid(actions, "missing"))
        assertEquals(1, actions.ran)
    }

    @Test
    fun fieldValueReadsByNameAndToleratesMissingNames() {
        val child = Child()

        assertEquals(7, fieldValue(child, "own"))
        assertNull(fieldValue(child, null))
        assertNull(fieldValue(child, "missing"))
    }

    @Test
    fun unwrapReplacesReflectionWrapperWithItsTarget() {
        val target = IllegalStateException("x")
        val wrapped = InvocationTargetException(target)
        val plain = RuntimeException("y")

        assertSame(target, unwrap(wrapped))
        assertSame(plain, unwrap(plain))
    }
}
