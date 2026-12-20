package io.github.hoerire.free.hook.float

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.hook.float.FloatKeepAliveReflection

// ==== 来源：hook/FloatKeepAliveReflectionTest.kt ====
/** 贴边挂机共用反射读取的回归用例：只用 JDK 类型，不实例化宿主类。 */
class FloatKeepAliveReflectionTest {

    private open class Base {
        fun launch() {}

        fun launch(value: Int) {}

        private fun hidden() {}
    }

    private class Derived : Base() {
        fun launch(text: String) {}
    }

    private class HandleInfo(private val mTaskId: Int)

    @Test
    fun everyOverloadAlongTheHierarchyIsCollected() {
        val overloads = FloatKeepAliveReflection.declaredMethodsNamed(Derived::class.java, "launch")
        // 子类一个重载，父类两个重载。
        assertEquals(3, overloads.size)
        assertTrue(overloads.all { it.name == "launch" })
        assertTrue(overloads.any { it.parameterTypes.contentEquals(arrayOf<Class<*>>(String::class.java)) })
        assertTrue(
            overloads.any {
                it.parameterTypes.contentEquals(arrayOf<Class<*>>(Int::class.javaPrimitiveType!!))
            },
        )
        assertTrue(overloads.any { it.parameterCount == 0 })
        assertTrue(FloatKeepAliveReflection.declaredMethodsNamed(Derived::class.java, "missing").isEmpty())
    }

    @Test
    fun taskIdIsTheFirstPositiveMTaskId() {
        assertEquals(5, FloatKeepAliveReflection.taskIdFromArgs(listOf("text", HandleInfo(5), HandleInfo(9))))
        assertEquals(9, FloatKeepAliveReflection.taskIdFromArgs(listOf(HandleInfo(0), HandleInfo(9))))
        assertEquals(-1, FloatKeepAliveReflection.taskIdFromArgs(listOf(HandleInfo(0))))
        assertEquals(-1, FloatKeepAliveReflection.taskIdFromArgs(listOf("text", null)))
        assertEquals(-1, FloatKeepAliveReflection.taskIdFromArgs(emptyList()))
    }
}
