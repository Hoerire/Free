package io.github.hoerire.free.platform.coloros

import java.lang.reflect.Method

/**
 * SystemUI 的 Application 类定位。
 *
 * 不同系统版本用的实现类不同，这里按代际顺序逐个试，命中第一个可用的即返回。
 * 类加载器由调用方从目标进程取：候选类不存在只说明这一代没有，其余链接错误照旧抛出去，
 * 免得把真正的注入问题伪装成「没找到」。
 */
internal object ColorOsSystemUiApplicationTarget {
    internal data class Resolved(
        val className: String,
        val onCreate: Method,
    )

    /** 顺序即优先级：新框架在前，旧框架兜底。 */
    private val generations =
        arrayOf(
            "com.android.systemui.application.impl.SystemUIApplicationImpl",
            "com.android.systemui.SystemUIApplication",
        )

    fun resolve(loadClass: (String) -> Class<*>): Resolved? {
        for (name in generations) {
            probe(loadClass, name)?.let { return it }
        }
        return null
    }

    /** 单个候选：类或 onCreate 任一缺失都算这一代不可用，交给下一个候选。 */
    private fun probe(loadClass: (String) -> Class<*>, name: String): Resolved? {
        val type = loadClassOrNull(loadClass, name) ?: return null
        val onCreate = onCreateOrNull(type) ?: return null
        onCreate.apply { isAccessible = true }
        return Resolved(name, onCreate)
    }

    private fun loadClassOrNull(loadClass: (String) -> Class<*>, name: String): Class<*>? =
        try { loadClass(name) } catch (_: ClassNotFoundException) { null }

    private fun onCreateOrNull(type: Class<*>): Method? =
        try { type.getDeclaredMethod("onCreate") } catch (_: NoSuchMethodException) { null }
}
