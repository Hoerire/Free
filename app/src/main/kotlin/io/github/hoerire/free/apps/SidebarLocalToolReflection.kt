package io.github.hoerire.free.apps

import java.lang.reflect.Field
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/**
 * 侧边栏本地工具共用的反射访问：沿类层级查找字段与方法、按候选名调用无参 void 方法、剥掉反射的包装异常。
 *
 * 查找不并入 runtime/OemReflection。依据：OemReflection 按「类名#成员名」缓存查找结果，而加载环境的兜底路径
 * 每次新建的 DexClassLoader 都会产出一套同名的新类，缓存命中会把另一套类的成员用到当前实例上，读取结果
 * 随进程内类加载器的数量变化；OemReflection.findMethod 在类层级里找不到时还会退回接口上声明的公开方法
 * （如默认方法），与这里只认类层级内声明成员的取值方式不同。
 *
 * 查不到时返回 null，由调用方降级或记录日志码。
 */
internal object SidebarLocalToolReflection {
    /**
     * 在类层级里找第一个类型兼容的非静态实例字段（含父类，不含 Object）。
     * 按类型而不是按字段名定位：代理的 Context 字段名随宿主版本变化，字段类型不变。
     */
    fun findFieldOfType(cls: Class<*>, want: Class<*>): Field? {
        var t: Class<*>? = cls
        while (t != null && t != Any::class.java) {
            for (field in t.declaredFields) {
                if (Modifier.isStatic(field.modifiers)) continue
                if (want.isAssignableFrom(field.type)) {
                    field.isAccessible = true
                    return field
                }
            }
            t = t.superclass
        }
        return null
    }

    /** 按字段名沿类层级查找（含父类，不含 Object）；找不到返回 null，由调用方降级。 */
    fun findField(cls: Class<*>, name: String): Field? {
        var t: Class<*>? = cls
        while (t != null && t != Any::class.java) {
            val found = runCatching { t!!.getDeclaredField(name) }.getOrNull()
            if (found != null) {
                found.isAccessible = true
                return found
            }
            t = t.superclass
        }
        return null
    }

    /** 按候选名字找公开的无参 void 方法调用，返回是否真的调到了。 */
    fun callNoArgVoid(target: Any, vararg names: String): Boolean {
        for (name in names) {
            val method =
                target.javaClass.methods.firstOrNull {
                    it.name == name && it.parameterCount == 0 && it.returnType == Void.TYPE
                } ?: continue
            val ok = runCatching { method.invoke(target) }.isSuccess
            if (ok) return true
        }
        return false
    }

    /** 按名字与参数类型在类层级里找方法；参数类型按精确匹配。 */
    fun declaredMethod(
        cls: Class<*>,
        name: String,
        vararg params: Class<*>,
    ): Method? {
        var t: Class<*>? = cls
        while (t != null && t != Any::class.java) {
            val method =
                t.declaredMethods.firstOrNull { m ->
                    m.name == name && m.parameterCount == params.size &&
                        params.indices.all { i -> m.parameterTypes[i] == params[i] }
                }
            if (method != null) {
                method.isAccessible = true
                return method
            }
            t = t.superclass
        }
        return null
    }

    /**
     * 按字段名读值（含父类）；字段名为 null 或读取失败时返回 null。
     * 字段名由 SidebarAutoMap 解析得到，各字段的语义见 SidebarToolEntryRules 的条目整理。
     */
    fun fieldValue(bean: Any, name: String?): Any? =
        name?.let { n -> runCatching { findField(bean.javaClass, n)?.get(bean) }.getOrNull() }

    /** 反射调用抛出的 InvocationTargetException 改为其目标异常，日志里直接显示宿主代码的异常。 */
    fun unwrap(throwable: Throwable): Throwable =
        if (throwable is InvocationTargetException) throwable.targetException ?: throwable
        else throwable
}
