package io.github.hoerire.free.platform.coloros

import io.github.hoerire.free.apps.PanelSymbol
import io.github.hoerire.free.runtime.OemReflection
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/**
 * 收藏分组注入的面板反射工具：按结构解析结果（[PanelSymbol] 的描述符）定位方法与构造，按字段名读写实例字段。
 *
 * 方法与构造按描述符比对而不按 Class 比对：参数类型属于侧边栏的类加载器，按 Class 定位会因加载器不符而失败。
 * 字段与方法查找都沿继承链最多 64 层，字段查找在 Any 之前停止。
 */
internal object FavoriteGroupPanelReflection {

    /** 侧边栏进程自己的 Application，用作 UsageStatsManager 的 context。 */
    fun appContext(): android.content.Context? = OemReflection.currentApplicationContext()

    fun findFieldByName(cls: Class<*>, name: String): Field? {
        var current: Class<*>? = cls
        var guard = 0
        while (current != null && current != Any::class.java && guard++ < 64) {
            val c = current
            val field = runCatching { c.getDeclaredField(name) }.getOrNull()
            if (field != null) {
                runCatching { field.isAccessible = true }
                return field
            }
            current = c.superclass
        }
        return null
    }

    fun readInstanceField(target: Any, name: String): Any? {
        val field = findFieldByName(target.javaClass, name) ?: return null
        return runCatching { field.get(target) }.getOrNull()
    }

    fun writeInstanceField(target: Any, name: String, value: Any?) {
        val field = findFieldByName(target.javaClass, name) ?: return
        runCatching { field.set(target, value) }
    }

    private fun descriptorOf(type: Class<*>): String = when {
        type.isPrimitive -> when (type.name) {
            "int" -> "I"
            "boolean" -> "Z"
            "long" -> "J"
            "float" -> "F"
            "double" -> "D"
            "short" -> "S"
            "byte" -> "B"
            "char" -> "C"
            "void" -> "V"
            else -> "V"
        }
        type.isArray -> "[" + descriptorOf(type.componentType!!)
        else -> "L" + type.name.replace('.', '/') + ";"
    }

    fun findCtor(cls: Class<*>, symbol: PanelSymbol?): java.lang.reflect.Constructor<*>? {
        if (symbol == null) return null
        val sym: PanelSymbol = symbol
        val ctor =
            cls.declaredConstructors.firstOrNull { c ->
                c.parameterCount == sym.params.size &&
                    c.parameterTypes.indices.all { i -> descriptorOf(c.parameterTypes[i]) == sym.params[i] }
            } ?: return null
        runCatching { ctor.isAccessible = true }
        return ctor
    }

    private fun findMethodInHierarchy(cls: Class<*>, symbol: PanelSymbol): Method? {
        var current: Class<*>? = cls
        var guard = 0
        while (current != null && guard++ < 64) {
            val c = current
            val methods = runCatching { c.declaredMethods }.getOrNull()
            if (methods != null) {
                val found =
                    methods.firstOrNull { m ->
                        m.name == symbol.name && m.parameterCount == symbol.params.size &&
                            descriptorOf(m.returnType) == symbol.ret &&
                            m.parameterTypes.indices.all { i -> descriptorOf(m.parameterTypes[i]) == symbol.params[i] }
                    }
                if (found != null) {
                    runCatching { found.isAccessible = true }
                    return found
                }
            }
            current = c.superclass
        }
        return null
    }

    fun invokeMethod(target: Any?, cls: Class<*>, symbol: PanelSymbol?, vararg args: Any?): Any? {
        if (symbol == null) return null
        val method = findMethodInHierarchy(cls, symbol) ?: return null
        val receiver = if (Modifier.isStatic(method.modifiers)) null else target
        return method.invoke(receiver, *args)
    }

}
