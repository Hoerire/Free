package io.github.hoerire.free.runtime

import android.annotation.SuppressLint
import android.content.Context
import android.os.UserHandle
import java.lang.reflect.Field
import java.lang.reflect.Method
import io.github.hoerire.free.runtime.OemReflection

/**
 * 系统进程内访问厂商私有成员的统一入口。
 *
 * 各 Hook 分别实现字段/方法查找会导致行为差异（有的沿继承链查找、有的只找本类；
 * 有的按参数个数匹配、有的按参数类型匹配），排查问题时难以判断某处的实际取值方式。
 * 此处统一语义：
 *
 * - 查找一律沿继承链向上，命中即返回；厂商常把访问器放在父类。
 * - [readField] / [findMethod] 找不到时返回 null，由调用方决定是否降级；
 *   [requireMethod] 找不到时抛 [NoSuchMethodException]，用于「缺失即无法继续」的场景。
 * - [call] 按参数个数定位方法，[findMethod] 按精确参数类型定位，二者不可互换：
 *   同名重载较多时（例如 `Task.resize`）必须用后者。
 */
internal object OemReflection {

    fun loadOrNull(loader: ClassLoader, name: String): Class<*>? =
        runCatching { loader.loadClass(name) }.getOrNull()

    /**
     * 当前进程的 Application 上下文（`ActivityThread.currentApplication()`）。
     * 应用尚未创建时为 null，调用方自行决定是否回退到 [systemContext]。
     */
    @SuppressLint("PrivateApi")
    fun currentApplicationContext(): Context? =
        runCatching {
            Class.forName("android.app.ActivityThread")
                .getMethod("currentApplication")
                .invoke(null) as? Context
        }.getOrNull()

    /**
     * system_server 等无现成 Context 的进程里，`ActivityThread.getSystemContext()` 是唯一稳定来源。
     * 任何反射失败都返回 null，不向调用方抛异常。
     */
    @SuppressLint("PrivateApi")
    fun systemContext(): Context? =
        runCatching {
            val threadClass = Class.forName("android.app.ActivityThread")
            val thread =
                threadClass.getDeclaredMethod("currentActivityThread").invoke(null)
                    ?: return@runCatching null
            threadClass.getDeclaredMethod("getSystemContext").invoke(thread) as? Context
        }.getOrNull()

    /** 以指定用户身份获取 Context；隐藏 API `Context.createContextAsUser` 失败时返回 null。 */
    @SuppressLint("PrivateApi")
    fun contextAsUser(context: Context, user: UserHandle): Context? =
        runCatching {
            val method =
                Context::class.java.getMethod(
                    "createContextAsUser",
                    UserHandle::class.java,
                    Int::class.javaPrimitiveType,
                )
            method.apply { isAccessible = true }
            method.invoke(context, user, 0) as? Context
        }.getOrNull()

    fun readField(instance: Any?, name: String): Any? {
        if (instance == null) return null
        val field = findField(instance.javaClass, name) ?: return null
        return runCatching { field.get(instance) }.getOrNull()
    }

    /**
     * 写私有字段，返回是否成功。
     *
     * 仅用于「厂商未提供 public setter、又必须临时修改某个状态位」的场景（例如贴边浮标滑动时的
     * mScrollState）；业务状态仍应优先调用厂商自身方法。
     */
    fun writeField(instance: Any?, name: String, value: Any?): Boolean {
        val target = instance ?: return false
        val field = findField(target.javaClass, name) ?: return false
        return runCatching { field.set(target, value) }.isSuccess
    }

    fun findField(type: Class<*>, name: String): Field? {
        val key = type.name + "#" + name
        fieldCache[key]?.let { return it }
        var current: Class<*>? = type
        while (current != null) {
            runCatching { current!!.getDeclaredField(name) }
                .getOrNull()
                ?.let {
                    val found = it.apply { isAccessible = true }
                    fieldCache[key] = found
                    return found
                }
            current = current.superclass
        }
        return null
    }

    /**
     * 方法查找缓存：键是「类名#方法名/参数」。
     *
     * 菜单每次松手需执行多次反射（isFocused、getBounds、可见性、包名……），每次均需
     * 扫描声明方法并沿父类链查找。仅缓存**命中**结果：找不到时仍每次重查，避免将"类尚未
     * 加载"的瞬时失败永久固定。
     */
    private val methodCache = java.util.concurrent.ConcurrentHashMap<String, Method>()

    /**
     * 字段查找缓存：键是「类名#字段名」，语义与 [methodCache] 相同，仅缓存命中结果。
     *
     * 输入热路径上每个 DOWN 均需读取 WMS（mAtms/mWindowManager/mRoot）与 IME 窗口状态；
     * 字段不走缓存时每次均沿父类链 getDeclaredField，monitor 接管全屏事件后该成本
     * 将放大到全部触摸。找不到仍每次重查，不固定类未加载的瞬时失败。
     */
    private val fieldCache = java.util.concurrent.ConcurrentHashMap<String, Field>()

    fun findMethod(type: Class<*>, name: String, vararg parameterTypes: Class<*>): Method? {
        val key = type.name + "#" + name + "/" + parameterTypes.joinToString(",") { it.name }
        methodCache[key]?.let { return it }
        var current: Class<*>? = type
        while (current != null) {
            runCatching { current!!.getDeclaredMethod(name, *parameterTypes) }
                .getOrNull()
                ?.let {
                    val found = it.apply { isAccessible = true }
                    methodCache[key] = found
                    return found
                }
            current = current.superclass
        }
        // 部分厂商类把访问器声明在接口上，只查 declared 方法会漏掉。
        val fromInterface = runCatching { type.getMethod(name, *parameterTypes) }
            .getOrNull()
            ?.apply { isAccessible = true }
            ?: return null
        methodCache[key] = fromInterface
        return fromInterface
    }

    fun findMethodByArity(type: Class<*>, name: String, parameterCount: Int): Method? {
        val key = type.name + "#" + name + "/" + parameterCount + "params"
        methodCache[key]?.let { return it }
        var current: Class<*>? = type
        while (current != null) {
            runCatching {
                current!!.declaredMethods.firstOrNull {
                    it.name == name && it.parameterCount == parameterCount
                }
            }.getOrNull()?.let {
                val found = it.apply { isAccessible = true }
                methodCache[key] = found
                return found
            }
            current = current.superclass
        }
        return null
    }

    fun requireMethod(type: Class<*>, name: String, parameterCount: Int): Method =
        findMethodByArity(type, name, parameterCount) ?: throw NoSuchMethodException(name)

    /** 按参数个数调用；返回值取不到（方法缺失或抛异常）时为 null。 */
    fun call(instance: Any?, name: String, vararg args: Any?): Any? {
        if (instance == null) return null
        val method = findMethodByArity(instance.javaClass, name, args.size) ?: return null
        return runCatching { method.invoke(instance, *args) }.getOrNull()
    }

    fun callNoArg(instance: Any?, name: String): Any? {
        if (instance == null) return null
        val method = findMethod(instance.javaClass, name) ?: return null
        return runCatching { method.invoke(instance) }.getOrNull()
    }

    /** 只关心调用是否成功，例如无返回值的状态更新函数。 */
    fun callBoolean(instance: Any?, name: String, vararg args: Any?): Boolean {
        if (instance == null) return false
        val method = findMethodByArity(instance.javaClass, name, args.size) ?: return false
        return runCatching { method.invoke(instance, *args) }.isSuccess
    }
}
