package io.github.hoerire.free.hook.outside

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import io.github.hoerire.free.hook.outside.invokeOutsideTap
import io.github.hoerire.free.hook.outside.OUTSIDE_TAP_TOUCH_LISTENER_CLASS
import io.github.hoerire.free.hook.outside.OutsideTapCloseTaskAccess
import io.github.hoerire.free.hook.outside.outsideTapField
import io.github.hoerire.free.hook.outside.outsideTapMethod
import io.github.hoerire.free.hook.outside.requireOutsideTapArity
import io.github.hoerire.free.hook.outside.requireOutsideTapField
import io.github.hoerire.free.hook.outside.requireOutsideTapMethod

// ==== 来源：hook/OutsideTapCloseReflectionTest.kt ====
/** 「关闭小窗」反射查找与任务取值的回归用例：只用 JDK 类型，不实例化宿主类。 */
class OutsideTapCloseReflectionTest {

    private open class Base {
        private val mTaskId = 7

        private val lastActiveTime = 42L

        fun launch() {}

        fun launch(value: Int): Int = value

        private fun hidden() {}

        fun boom(): Nothing = throw IllegalStateException("host failure")
    }

    private class Derived : Base() {
        fun launch(text: String) {}
    }

    private class Strategy(private val mTask: Any)

    private class Plain

    @Test
    fun `字段沿继承链查找且缺失时为空`() {
        val taskId = outsideTapField(Derived::class.java, "mTaskId")
        assertTrue(taskId != null)
        assertTrue(taskId!!.isAccessible)
        assertEquals(7, taskId.getInt(Derived()))
        assertEquals(42L, outsideTapField(Derived::class.java, "lastActiveTime")!!.getLong(Derived()))
        assertNull(outsideTapField(Derived::class.java, "missing"))
        assertNull(outsideTapField(Base::class.java, "launch"))
    }

    @Test
    fun `按参数个数与按精确类型两种查找语义不同`() {
        // 同名方法有多个重载：按个数取子类先声明的那个，按精确类型才能取到父类的 Int 重载。
        assertEquals(String::class.java, outsideTapMethod(Derived::class.java, "launch", 1)!!.parameterTypes[0])
        assertEquals(
            Int::class.javaPrimitiveType,
            outsideTapMethod(Derived::class.java, "launch", listOf<Class<*>>(Int::class.javaPrimitiveType!!))!!
                .parameterTypes[0],
        )
        assertEquals(0, outsideTapMethod(Derived::class.java, "launch", 0)!!.parameterCount)
        assertNull(outsideTapMethod(Derived::class.java, "launch", 3))
        assertTrue(outsideTapMethod(Derived::class.java, "hidden", 0)!!.isAccessible)
    }

    @Test
    fun `找不到成员时抛出的异常带成员名`() {
        try {
            Plain::class.java.requireOutsideTapField("mTaskId")
            fail("expect NoSuchFieldException")
        } catch (expected: NoSuchFieldException) {
            assertEquals("mTaskId", expected.message)
        }
        try {
            Plain::class.java.requireOutsideTapMethod("launch")
            fail("expect NoSuchMethodException")
        } catch (expected: NoSuchMethodException) {
            assertEquals("launch", expected.message)
        }
        try {
            Plain::class.java.requireOutsideTapArity("launch", 2)
            fail("expect NoSuchMethodException")
        } catch (expected: NoSuchMethodException) {
            assertEquals("launch/2", expected.message)
        }
        assertEquals(
            outsideTapMethod(Derived::class.java, "launch", 0),
            Derived::class.java.requireOutsideTapArity("launch", 0),
        )
    }

    @Test
    fun `调用时还原宿主抛出的目标异常`() {
        val launch =
            checkNotNull(
                outsideTapMethod(Derived::class.java, "launch", listOf<Class<*>>(Int::class.javaPrimitiveType!!))
            )
        assertEquals(5, launch.invokeOutsideTap(Derived(), 5))
        try {
            outsideTapMethod(Derived::class.java, "boom", 0)!!.invokeOutsideTap(Derived())
            fail("expect IllegalStateException")
        } catch (expected: IllegalStateException) {
            assertEquals("host failure", expected.message)
        }
    }

    @Test
    fun `任务号与退场策略持有的任务按兜底值读取`() {
        assertEquals(7, OutsideTapCloseTaskAccess.taskIdOf(Derived()))
        assertEquals(-1, OutsideTapCloseTaskAccess.taskIdOf(Plain()))
        assertEquals(-1, OutsideTapCloseTaskAccess.taskIdOf(null))

        val task = Base()
        val strategy = Strategy(task)
        assertSame(task, OutsideTapCloseTaskAccess.taskOfStrategy(strategy))
        assertNull(OutsideTapCloseTaskAccess.taskOfStrategy(null))
        assertEquals(7, OutsideTapCloseTaskAccess.taskIdOfStrategy(Strategy(Derived())))
        assertEquals(-1, OutsideTapCloseTaskAccess.taskIdOfStrategy(Strategy(Plain())))
        assertEquals(-1, OutsideTapCloseTaskAccess.taskIdOfStrategy(null))
        assertNull(OutsideTapCloseTaskAccess.packageOfStrategy(null))
        assertNull(OutsideTapCloseTaskAccess.packageOfStrategy(Plain()))
    }

    @Test
    fun `指针监听器按二进制名加载`() {
        assertEquals("com.android.server.wm.FlexibleTaskController\$TouchListener", OUTSIDE_TAP_TOUCH_LISTENER_CLASS)
    }
}
