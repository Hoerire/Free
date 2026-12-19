package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.sidebar.AllAppsCallArguments

/** 调用宿主成员时的占位实参：描述符零值与宿主内联工厂的实参。 */
class AllAppsCallArgumentsTest {
    @Test
    fun `基本类型描述符对应各自的零值`() {
        assertEquals(false, AllAppsCallArguments.zeroValue("Z"))
        assertEquals(0.toByte(), AllAppsCallArguments.zeroValue("B"))
        assertEquals('\u0000', AllAppsCallArguments.zeroValue("C"))
        assertEquals(0.toShort(), AllAppsCallArguments.zeroValue("S"))
        assertEquals(0, AllAppsCallArguments.zeroValue("I"))
        assertEquals(0L, AllAppsCallArguments.zeroValue("J"))
        assertEquals(0f, AllAppsCallArguments.zeroValue("F"))
        assertEquals(0.0, AllAppsCallArguments.zeroValue("D"))
    }

    @Test
    fun `对象 数组与 Void 描述符没有零值`() {
        assertNull(AllAppsCallArguments.zeroValue("Ljava/lang/Object;"))
        assertNull(AllAppsCallArguments.zeroValue("Landroid/content/Context;"))
        assertNull(AllAppsCallArguments.zeroValue("[I"))
        assertNull(AllAppsCallArguments.zeroValue("V"))
        assertNull(AllAppsCallArguments.zeroValue(""))
    }

    @Test
    fun `宿主内联工厂的 boolean 位只有第二个为 true`() {
        assertEquals(false, AllAppsCallArguments.hostFactory("Z", 0) { null })
        assertEquals(true, AllAppsCallArguments.hostFactory("Z", 1) { null })
        assertEquals("第三个 boolean 沿用 false", false, AllAppsCallArguments.hostFactory("Z", 2) { null })
    }

    @Test
    fun `宿主内联工厂的其余基本类型取零值`() {
        assertEquals(0, AllAppsCallArguments.hostFactory("I", 0) { null })
        assertEquals(0L, AllAppsCallArguments.hostFactory("J", 0) { null })
        assertEquals(0f, AllAppsCallArguments.hostFactory("F", 0) { null })
        assertEquals(0.0, AllAppsCallArguments.hostFactory("D", 0) { null })
        assertEquals(0.toByte(), AllAppsCallArguments.hostFactory("B", 0) { null })
        assertEquals('\u0000', AllAppsCallArguments.hostFactory("C", 0) { null })
        assertEquals(0.toShort(), AllAppsCallArguments.hostFactory("S", 0) { null })
    }

    @Test
    fun `以 L 开头的描述符的实参由调用方提供 其它描述符不调用`() {
        val proxy = Any()
        val requested = ArrayList<String>()
        val argument = AllAppsCallArguments.hostFactory("Lcom/demo/Callback;", 0) { descriptor ->
            requested.add(descriptor)
            proxy
        }
        assertSame(proxy, argument)
        assertEquals(listOf("Lcom/demo/Callback;"), requested)
        var requestedFor: String? = null
        assertNull(AllAppsCallArguments.hostFactory("Ljava/lang/Object;", 0) { descriptor ->
            requestedFor = descriptor
            null
        })
        assertEquals("以 L 开头的描述符都交给调用方判断是否为接口", "Ljava/lang/Object;", requestedFor)
    }
}
