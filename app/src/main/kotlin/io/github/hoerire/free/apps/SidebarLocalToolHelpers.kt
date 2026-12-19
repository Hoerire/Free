package io.github.hoerire.free.apps

import android.content.Context
import io.github.hoerire.free.apps.SidebarLocalToolReflection.declaredMethod
import io.github.hoerire.free.apps.SidebarLocalToolReflection.findField
import io.github.hoerire.free.log.ModuleLog
import java.lang.reflect.Modifier

/** 助手缺失诊断在 logcat 里的标签，与入口 SidebarLocalTools 的标签一致。 */
private const val LOG_TAG = "FreeSidebarLocal"

/**
 * 宿主助手类单例的获取与初始化；目录助手、工具助手、快捷方式助手都经这里取单例并调用 init(Context)。
 *
 * 成员名只认 SidebarAutoMap 的结构解析结果，不按写死的名字或通用反射兜底查找：宿主升级后写死的名字会指向
 * 别的成员。
 *
 * @param warn 输出日志码；带异常时一并给出。
 */
internal class SidebarLocalToolHelpers(
    private val warn: (code: String, throwable: Throwable?) -> Unit,
) {
    /**
     * 取助手类的单例，依次尝试：读结构解析出的静态单例字段 → 调用结构解析出的静态工厂 →
     * 在 [allowNoArgConstructor] 为 true（宿主确认有公开无参构造）时构造实例，
     * [writeSingletonOnConstruct] 为 true 时再把构造的实例写回静态单例字段。
     *
     * 新进程里静态单例字段可能为 null，只读字段会让目录读取整体失败，因此保留后两步。
     * 三步都取不到时返回 null，并输出该类的成员签名。
     */
    fun helperInstance(
        cls: Class<*>,
        singletonField: String?,
        factoryMethod: String? = null,
        allowNoArgConstructor: Boolean = false,
        writeSingletonOnConstruct: Boolean = false,
    ): Any? {
        if (singletonField != null) {
            val field = findField(cls, singletonField)
            val value =
                if (field != null && Modifier.isStatic(field.modifiers)) {
                    runCatching { field.get(null) }.getOrNull()
                } else {
                    null
                }
            if (value != null && cls.isInstance(value)) return value
        }
        if (factoryMethod != null) {
            val method = declaredMethod(cls, factoryMethod)
            val candidate = runCatching { method?.invoke(null) }.getOrNull()
            if (candidate != null && cls.isInstance(candidate)) return candidate
        }
        if (allowNoArgConstructor) {
            val candidate =
                runCatching {
                    cls.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
                }.getOrNull()
            if (candidate != null && cls.isInstance(candidate)) {
                if (writeSingletonOnConstruct && singletonField != null) {
                    runCatching {
                        findField(cls, singletonField)
                            ?.takeIf { Modifier.isStatic(it.modifiers) }
                            ?.set(null, candidate)
                    }
                }
                return candidate
            }
        }
        reportHelperMissing(cls)
        return null
    }

    /** 调用结构解析出的 init(Context) 初始化助手；方法名只来自 SidebarAutoMap，缺失或调用失败时只记录日志码。 */
    fun initHelper(
        cls: Class<*>,
        helper: Any,
        packageContext: Context,
        auto: SidebarAutoMapResult?,
    ) {
        val name = auto?.init
        if (name == null) {
            warn("SIDEBAR_LOCAL_INIT_UNAVAILABLE_" + cls.simpleName, null)
            return
        }
        val method = declaredMethod(cls, name, Context::class.java)
        if (method == null) {
            warn("SIDEBAR_LOCAL_INIT_METHOD_MISSING_" + cls.simpleName, null)
            return
        }
        runCatching { method.invoke(helper, packageContext) }
            .onFailure { warn("SIDEBAR_LOCAL_INIT_FAILED_" + cls.simpleName, it) }
    }

    /**
     * 取不到助手单例时输出该类的静态方法、静态字段与构造签名，供按新 ROM 补适配。
     * 每个类只输出一次：目录每次刷新都会重新取单例，重复输出会淹没其它日志码。
     */
    private fun reportHelperMissing(cls: Class<*>) {
        val key = cls.name
        if (!reportedMissing.add(key)) return
        val methods = cls.declaredMethods
            .filter { Modifier.isStatic(it.modifiers) }
            .joinToString(";") { m -> m.name + "(" + m.parameterTypes.joinToString(",") { t -> t.simpleName } + ")=" + m.returnType.simpleName }
        val fields = cls.declaredFields
            .filter { Modifier.isStatic(it.modifiers) }
            .joinToString(";") { f -> f.name + ":" + f.type.simpleName }
        val ctors = cls.declaredConstructors
            .joinToString(";") { c -> "(" + c.parameterTypes.joinToString(",") { t -> t.simpleName } + ")" }
        val detail = "SIDEBAR_HELPER_MISSING_" + cls.simpleName + "_static_methods[" + methods + "]_static_fields[" + fields + "]_ctors[" + ctors + "]"
        // 诊断文本可能很长：这里用不带异常的两参重载输出，避免三参重载在末尾多拼一个换行。
        android.util.Log.w(LOG_TAG, detail)
        ModuleLog.warn(detail, null)
    }

    private companion object {
        /** 已经输出过「助手单例缺失」的类；进程内共用，避免每次刷新目录都重复输出。 */
        val reportedMissing = java.util.Collections.synchronizedSet(HashSet<String>())
    }
}
