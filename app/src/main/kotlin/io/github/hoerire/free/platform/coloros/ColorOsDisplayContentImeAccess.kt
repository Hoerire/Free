package io.github.hoerire.free.platform.coloros

import java.lang.reflect.Field
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

/**
 * DisplayContent 上取输入法窗口：Android 17 走 `getImeWindow()`，旧版本只剩字段 `mInputMethodWindow`。
 *
 * 方法优先、字段兜底，两者都沿继承链找——厂商实现常把访问器放在父类里。
 */
internal class ColorOsDisplayContentImeAccess(
    displayContentClass: Class<*>,
    windowStateClass: Class<*>,
) {
    private val accessor: Accessor =
        methodAccessor(displayContentClass, windowStateClass)
            ?: fieldAccessor(displayContentClass, windowStateClass)
            ?: throw NoSuchMethodException("DisplayContent IME window accessor")

    fun get(displayContent: Any): Any? = accessor.get(displayContent)

    private fun methodAccessor(type: Class<*>, windowStateClass: Class<*>): Accessor? =
        walkHierarchy(type) { candidate ->
            val method = declaredMethod(candidate, "getImeWindow") ?: return@walkHierarchy null
            if (method.parameterCount != 0) return@walkHierarchy null
            if (!windowStateClass.isAssignableFrom(method.returnType)) return@walkHierarchy null
            method.apply { isAccessible = true }
            MethodAccessor(method)
        }

    private fun fieldAccessor(type: Class<*>, windowStateClass: Class<*>): Accessor? =
        walkHierarchy(type) { candidate ->
            val field = declaredField(candidate, "mInputMethodWindow") ?: return@walkHierarchy null
            if (!windowStateClass.isAssignableFrom(field.type)) return@walkHierarchy null
            field.apply { isAccessible = true }
            FieldAccessor(field)
        }

    private fun walkHierarchy(start: Class<*>, probe: (Class<*>) -> Accessor?): Accessor? {
        var type: Class<*>? = start
        while (type != null) {
            probe(type)?.let { return it }
            type = type.superclass
        }
        return null
    }

    private fun declaredMethod(type: Class<*>, name: String): Method? =
        try {
            type.getDeclaredMethod(name)
        } catch (_: NoSuchMethodException) {
            null
        }

    private fun declaredField(type: Class<*>, name: String): Field? =
        try {
            type.getDeclaredField(name)
        } catch (_: NoSuchFieldException) {
            null
        }

    private sealed interface Accessor {
        fun get(instance: Any): Any?
    }

    private class MethodAccessor(private val method: Method) : Accessor {
        override fun get(instance: Any): Any? =
            try {
                method.invoke(instance)
            } catch (failure: InvocationTargetException) {
                throw failure.targetException
            }
    }

    private class FieldAccessor(private val field: Field) : Accessor {
        override fun get(instance: Any): Any? = field.get(instance)
    }
}
