package io.github.hoerire.free.apps

import io.github.hoerire.free.apps.sidebar.SidebarLocalToolReflection.callNoArgVoid
import io.github.hoerire.free.apps.sidebar.SidebarLocalToolReflection.declaredMethod
import io.github.hoerire.free.apps.sidebar.SidebarLocalToolReflection.findField
import io.github.hoerire.free.apps.sidebar.SidebarLocalToolReflection.findFieldOfType
import io.github.hoerire.free.apps.sidebar.SidebarLocalToolReflection.fieldValue
import io.github.hoerire.free.apps.sidebar.SidebarLocalToolReflection.unwrap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.InvocationTargetException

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
