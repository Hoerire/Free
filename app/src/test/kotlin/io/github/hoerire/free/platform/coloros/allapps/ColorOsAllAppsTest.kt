package io.github.hoerire.free.platform.coloros.allapps

import java.lang.reflect.InvocationTargetException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import io.github.hoerire.free.logic.sidebar.AllAppsCallArguments
import io.github.hoerire.free.platform.coloros.allapps.defaultValue
import io.github.hoerire.free.platform.coloros.allapps.failureDescription
import io.github.hoerire.free.platform.coloros.allapps.invokeUnwrappingError
import io.github.hoerire.free.platform.coloros.allapps.runtimeDescriptor

// ==== 来源：platform/coloros/ColorOsAllAppsContentAccessTest.kt ====
/** 「更多」面板内容在 JVM 上可验证的结构成员访问规则：描述符、占位值、诊断描述与反射调用。 */
class ColorOsAllAppsContentAccessTest {
    class Fixture {
        fun value(): Int = 7

        fun fail(message: String): Nothing = throw IllegalStateException(message)

        fun failWithError(): Nothing = throw AssertionError("boom")
    }

    @Test
    fun `基本类型的 Class 与描述符两条入口给出相同的占位值`() {
        val primitives =
            listOf(
                java.lang.Boolean.TYPE,
                java.lang.Byte.TYPE,
                java.lang.Character.TYPE,
                java.lang.Short.TYPE,
                java.lang.Integer.TYPE,
                java.lang.Long.TYPE,
                java.lang.Float.TYPE,
                java.lang.Double.TYPE,
            )
        for (type in primitives) {
            val descriptor = runtimeDescriptor(type)
            assertEquals(type.name, defaultValue(type), defaultValue(descriptor))
            assertEquals(type.name, defaultValue(type), AllAppsCallArguments.zeroValue(descriptor))
        }
    }

    @Test
    fun `描述符按 JVM 约定换算`() {
        assertEquals("Z", runtimeDescriptor(java.lang.Boolean.TYPE))
        assertEquals("B", runtimeDescriptor(java.lang.Byte.TYPE))
        assertEquals("C", runtimeDescriptor(java.lang.Character.TYPE))
        assertEquals("S", runtimeDescriptor(java.lang.Short.TYPE))
        assertEquals("I", runtimeDescriptor(java.lang.Integer.TYPE))
        assertEquals("J", runtimeDescriptor(java.lang.Long.TYPE))
        assertEquals("F", runtimeDescriptor(java.lang.Float.TYPE))
        assertEquals("D", runtimeDescriptor(java.lang.Double.TYPE))
        assertEquals("V", runtimeDescriptor(java.lang.Void.TYPE))
        assertEquals("Ljava/lang/Object;", runtimeDescriptor(Any::class.java))
        assertEquals("Landroid/content/Context;", runtimeDescriptor(android.content.Context::class.java))
    }

    @Test
    fun `对象与 Void 没有占位值 包装类型与基本类型取值一致`() {
        assertNull(defaultValue(java.lang.Void.TYPE))
        assertNull(defaultValue(Any::class.java))
        assertNull(defaultValue(Array<Int>::class.java))
        assertEquals(false, defaultValue(java.lang.Boolean::class.java))
        assertEquals(0, defaultValue(java.lang.Integer::class.java))
    }

    @Test
    fun `诊断描述取宿主异常的根本原因 没有消息时只有类名`() {
        assertEquals("IllegalStateException_x", failureDescription(IllegalStateException("x")))
        assertEquals(
            "IllegalStateException_x",
            failureDescription(InvocationTargetException(IllegalStateException("x"))),
        )
        assertEquals("IllegalStateException", failureDescription(IllegalStateException()))
        assertEquals("IllegalStateException", failureDescription(InvocationTargetException(IllegalStateException())))
        assertEquals("IllegalStateException", failureDescription(IllegalStateException("   ")))
    }

    @Test
    fun `反射调用返回宿主方法的返回值`() {
        val result = Fixture::class.java.getDeclaredMethod("value").invokeUnwrappingError(Fixture())
        assertEquals(7, result)
    }

    @Test
    fun `宿主方法抛出普通异常时保留 InvocationTargetException`() {
        val method = Fixture::class.java.getDeclaredMethod("fail", String::class.java)
        try {
            method.invokeUnwrappingError(Fixture(), "x")
            fail("宿主方法抛出异常时调用必须失败")
        } catch (failure: InvocationTargetException) {
            assertTrue(failure.cause is IllegalStateException)
        }
    }

    @Test
    fun `宿主方法抛出 Error 时原样抛出`() {
        val method = Fixture::class.java.getDeclaredMethod("failWithError")
        val thrown =
            try {
                method.invokeUnwrappingError(Fixture())
                null
            } catch (failure: AssertionError) {
                failure
            }
        assertEquals("宿主方法抛出的 Error 原样抛出", "boom", thrown?.message)
    }
}
