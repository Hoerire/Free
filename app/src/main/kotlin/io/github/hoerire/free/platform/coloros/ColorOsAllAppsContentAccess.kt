package io.github.hoerire.free.platform.coloros

import android.content.Context
import io.github.hoerire.free.apps.PanelAutoMapResult
import io.github.hoerire.free.apps.PanelField
import io.github.hoerire.free.apps.PanelSymbol
import io.github.hoerire.free.apps.SidebarAutoMapResult
import io.github.hoerire.free.apps.panelClassName
import io.github.hoerire.free.logic.AllAppsCallArguments
import java.lang.reflect.Field
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.lang.reflect.Proxy

/**
 * 「更多」面板内容的结构成员访问：加载宿主类，并只按 PanelAutoMap 与 SidebarAutoMap 解析出的成员句柄读字段、调方法。
 *
 * 宿主的成员名随 ROM 被 R8 混淆，同一版本号在不同设备上也可能不同，写死 OEM 的方法、字段或构造名会在新 ROM 上失效，
 * 因此每次查找都以结构解析结果为准。宿主类缺失时抛出带诊断码的异常，面板内容无法在没有宿主类的情况下建立；
 * 字段与方法取不到值时返回 null，由调用方决定降级或输出诊断。
 *
 * @param loader 侧边栏进程的 ClassLoader。
 * @param panel 「更多」面板的结构映射；由构造方保证非空。
 * @param auto 侧边栏 APK 的结构映射，条目字段名与工具入口取自这里。
 */
internal class ColorOsAllAppsContentAccess(
    val loader: ClassLoader,
    val panel: PanelAutoMapResult,
    val auto: SidebarAutoMapResult?,
) {
    val classes = panel.classes

    val allClass = loadClass(classes.allPanel, "PANEL_ALL_CLASS_UNAVAILABLE")
    val searchClass = loadClass(classes.searchHelper, "PANEL_SEARCH_CLASS_UNAVAILABLE")
    val mainClass = loadClass(classes.panelMain, "PANEL_MAIN_CLASS_UNAVAILABLE")
    val userClass = loadClass(classes.userPanel, "PANEL_USER_CLASS_UNAVAILABLE")
    // COUI 卡片是宿主随包携带的 UI 库类型，其方法族在 4 个目标 APK 均保留；按库契约加载。
    val cardClass = loader.loadClass("com.coui.appcompat.cardview.COUICardView")
    val handlerClass = loadClass(classes.viewDataHandler, "PANEL_HANDLER_CLASS_UNAVAILABLE")
    val dataClass = loadClass(classes.appLabelData, "PANEL_DATA_CLASS_UNAVAILABLE")

    /** 宿主的视图数据单例；结构解析没有给出单例字段或读取失败时为 null。 */
    val viewDataHandler: Any? =
        panel.viewDataHandler.singletonField?.let { field ->
            runCatching { readStaticField(handlerClass, field) }.getOrNull()
        }

    /** 按结构解析出的类描述符加载宿主类；描述符缺失或类不存在时抛出带诊断码的异常。 */
    fun loadClass(descriptor: String?, code: String): Class<*> {
        require(!descriptor.isNullOrBlank()) { code }
        val name = panelClassName(descriptor) ?: throw IllegalStateException(code)
        return loader.loadClass(name)
    }

    /** 沿继承链查找字段并开放访问；找不到时返回 null。 */
    fun findDeclaredField(type: Class<*>, name: String): Field? {
        var cur: Class<*>? = type
        while (cur != null) {
            val current = cur
            val field = runCatching { current.getDeclaredField(name) }.getOrNull()
            if (field != null) {
                field.isAccessible = true
                return field
            }
            cur = current.superclass
        }
        return null
    }

    /** 读对象上的结构字段；对象、字段或字段定义缺失时为 null。 */
    fun readField(target: Any?, symbol: PanelField?): Any? {
        if (target == null || symbol == null) return null
        val field = findDeclaredField(target.javaClass, symbol.name) ?: return null
        return runCatching { field.get(if (Modifier.isStatic(field.modifiers)) null else target) }.getOrNull()
    }

    /** 按字段名读对象上的字段；对象或字段名缺失时为 null。 */
    fun readNamedField(target: Any?, name: String?): Any? {
        if (target == null || name == null) return null
        val field = findDeclaredField(target.javaClass, name) ?: return null
        return runCatching { field.get(if (Modifier.isStatic(field.modifiers)) null else target) }.getOrNull()
    }

    /** 读类上的静态结构字段；结构解析没有给出该字段时为 null。 */
    fun readStaticField(ownerClass: Class<*>, symbol: PanelField?): Any? {
        if (symbol == null) return null
        val field = findDeclaredField(ownerClass, symbol.name) ?: return null
        return runCatching { field.get(null) }.getOrNull()
    }

    /** 按字段名读类上的静态字段；字段名缺失时为 null。 */
    fun readStaticNamedField(ownerClass: Class<*>, name: String?): Any? {
        if (name == null) return null
        val field = findDeclaredField(ownerClass, name) ?: return null
        return runCatching { field.get(null) }.getOrNull()
    }

    /**
     * 按结构解析出的方法符号查找方法：按名称与参数个数筛出候选，参数描述符完全一致的方法优先；
     * 整个继承链上都没有描述符一致的方法时，取继承链上最先出现的参数个数相同的方法。
     */
    fun resolveMethod(type: Class<*>, symbol: PanelSymbol?): Method? {
        val wanted = symbol ?: return null
        var cur: Class<*>? = type
        var fallback: Method? = null
        while (cur != null) {
            val current = cur
            for (m in current.declaredMethods) {
                if (m.name != wanted.name || m.parameterCount != wanted.params.size) continue
                if (m.parameterTypes.map { runtimeDescriptor(it) } == wanted.params) {
                    m.isAccessible = true
                    return m
                }
                if (fallback == null) fallback = m
            }
            cur = current.superclass
        }
        val selected = fallback
        if (selected != null) {
            selected.isAccessible = true
            return selected
        }
        return null
    }

    /** 调用已解析的方法；静态方法不使用接收者。 */
    fun callMethod(method: Method, receiver: Any?, args: List<Any?>): Any? {
        method.isAccessible = true
        val target = if (Modifier.isStatic(method.modifiers)) null else receiver
        return method.invoke(target, *args.toTypedArray())
    }

    /** 按方法符号调用；方法找不到时返回 null。 */
    fun invokeSymbol(
        receiver: Any?,
        type: Class<*>,
        symbol: PanelSymbol?,
        args: MutableList<Any?> = ArrayList(),
    ): Any? {
        val method = resolveMethod(type, symbol) ?: return null
        return callMethod(method, receiver, args)
    }

    /**
     * 按方法名与实参调用。
     * 参数类型与实参完全一致的方法优先，其次是同名、参数个数相同的方法；找不到时返回 null。
     */
    fun callByName(target: Any?, name: String?, args: List<Any?> = emptyList()): Any? {
        if (target == null || name == null) return null
        val argDescriptors =
            args.map { value ->
                if (value == null) "Ljava/lang/Object;" else runtimeDescriptor(value.javaClass)
            }
        var cur: Class<*>? = target.javaClass
        while (cur != null) {
            val current = cur
            val method =
                current.declaredMethods.firstOrNull { m ->
                    m.name == name && m.parameterCount == args.size &&
                        (args.isEmpty() || m.parameterTypes.map { runtimeDescriptor(it) } == argDescriptors)
                } ?: current.declaredMethods.firstOrNull { m -> m.name == name && m.parameterCount == args.size }
            if (method != null) {
                method.isAccessible = true
                return method.invoke(if (Modifier.isStatic(method.modifiers)) null else target, *args.toTypedArray())
            }
            cur = current.superclass
        }
        return null
    }

    /** 调用对象上指定名称的无参方法；对象为空或方法不存在时返回 null。 */
    fun callNoArg(target: Any?, name: String): Any? {
        if (target == null) return null
        var cur: Class<*>? = target.javaClass
        while (cur != null) {
            val current = cur
            val method = current.declaredMethods.firstOrNull { it.name == name && it.parameterCount == 0 }
            if (method != null) {
                method.isAccessible = true
                return method.invoke(target)
            }
            cur = current.superclass
        }
        return null
    }

    /**
     * 接口类型参数的实参：只响应 Object 自身方法的代理对象。
     * 宿主工厂要求传入接口实例，而模块侧不实现该接口的回调，返回值一律取占位值。
     */
    fun interfaceArgument(descriptor: String): Any? {
        val name = panelClassName(descriptor) ?: return null
        val type = runCatching { loader.loadClass(name) }.getOrNull() ?: return null
        if (!type.isInterface) return null
        return Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { self, method, args ->
            when (method.name) {
                "equals" -> self === args?.getOrNull(0)
                "hashCode" -> System.identityHashCode(self)
                "toString" -> "PanelHostCallback"
                else -> defaultValue(method.returnType)
            }
        }
    }

    /** 按参数描述符查找构造：描述符完全一致的构造优先，否则取参数个数相同的构造；都没有时为 null。 */
    fun constructorFor(type: Class<*>, symbol: PanelSymbol): java.lang.reflect.Constructor<*>? {
        val exact =
            type.declaredConstructors.firstOrNull { ctor ->
                ctor.parameterTypes.map { runtimeDescriptor(it) } == symbol.params
            }
        val picked =
            exact ?: type.declaredConstructors.firstOrNull { ctor -> ctor.parameterCount == symbol.params.size }
        if (picked != null) picked.isAccessible = true
        return picked
    }

    /** 宿主 Application 的 Context（侧边栏助手的静态字段）；结构解析没有给出或读取失败时为 null。 */
    fun appContext(): Context? {
        val meta = auto ?: return null
        val clsDesc = meta.appContextClass ?: return null
        val fieldName = meta.appContextField ?: return null
        val clsName = panelClassName(clsDesc) ?: return null
        val cls = runCatching { loader.loadClass(clsName) }.getOrNull() ?: return null
        val field = runCatching { cls.getDeclaredField(fieldName) }.getOrNull() ?: return null
        field.isAccessible = true
        return runCatching { field.get(null) as? Context }.getOrNull()
    }
}

/** Class 到 JVM 描述符的换算；用于按结构解析出的参数描述符匹配方法与构造。 */
internal fun runtimeDescriptor(type: Class<*>): String =
    when (type) {
        java.lang.Boolean.TYPE -> "Z"
        java.lang.Byte.TYPE -> "B"
        java.lang.Character.TYPE -> "C"
        java.lang.Short.TYPE -> "S"
        java.lang.Integer.TYPE -> "I"
        java.lang.Long.TYPE -> "J"
        java.lang.Float.TYPE -> "F"
        java.lang.Double.TYPE -> "D"
        java.lang.Void.TYPE -> "V"
        else -> "L" + type.name.replace('.', '/') + ";"
    }

/** 反射成员的占位返回值，按 Class 取基本类型的零值；对象类型没有占位值时为 null。 */
internal fun defaultValue(type: Class<*>): Any? =
    when (type) {
        java.lang.Boolean.TYPE, java.lang.Boolean::class.java -> false
        java.lang.Byte.TYPE, java.lang.Byte::class.java -> 0.toByte()
        java.lang.Character.TYPE, java.lang.Character::class.java -> '\u0000'
        java.lang.Short.TYPE, java.lang.Short::class.java -> 0.toShort()
        java.lang.Integer.TYPE, java.lang.Integer::class.java -> 0
        java.lang.Long.TYPE, java.lang.Long::class.java -> 0L
        java.lang.Float.TYPE, java.lang.Float::class.java -> 0f
        java.lang.Double.TYPE, java.lang.Double::class.java -> 0.0
        else -> null
    }

/** 描述符对应的占位实参见 logic/AllAppsCallArguments；这里保留按描述符调用的入口名。 */
internal fun defaultValue(descriptor: String): Any? = AllAppsCallArguments.zeroValue(descriptor)

/** 异常的诊断描述：宿主方法抛出的异常取其根本原因，格式为「类名_消息」。 */
internal fun failureDescription(failure: Throwable): String {
    val cause = (failure as? InvocationTargetException)?.cause ?: failure
    val message = cause.message
    return cause.javaClass.simpleName + if (message.isNullOrBlank()) "" else "_" + message
}

/**
 * 调用反射方法。宿主方法抛出的 Error 原样抛出；其余异常保留 InvocationTargetException，交给调用方按异常处理。
 */
internal fun Method.invokeUnwrappingError(target: Any?, vararg callArgs: Any?): Any? =
    try {
        invoke(target, *callArgs)
    } catch (failure: InvocationTargetException) {
        val cause = failure.cause
        if (cause is Error) throw cause
        throw failure
    }
