package io.github.hoerire.free.apps

import android.content.Context
import io.github.hoerire.free.apps.SidebarLocalToolReflection.callNoArgVoid
import io.github.hoerire.free.apps.SidebarLocalToolReflection.declaredMethod
import io.github.hoerire.free.apps.SidebarLocalToolReflection.findField
import io.github.hoerire.free.apps.SidebarLocalToolReflection.findFieldOfType
import io.github.hoerire.free.logic.SidebarToolCatalogRules
import io.github.hoerire.free.logic.SidebarToolCatalogRules.isCatalogProxy
import io.github.hoerire.free.logic.SidebarToolCatalogRules.preloadNameOf
import io.github.hoerire.free.logic.SidebarToolCatalogRules.proxyKindOf
import io.github.hoerire.free.logic.SidebarToolProxyKind
import java.lang.reflect.Modifier

/**
 * 宿主目录的反射读取：经目录助手单例与三类目录代理取出目录条目对象（EntryBean）；目录助手不可用时退回只读工具表。
 *
 * 成员名只来自 SidebarAutoMap；代理归类、预加载方法名的取舍与目录条目对象的识别在 logic/SidebarToolCatalogRules。
 *
 * @param autoMap 侧边栏 APK 的结构解析结果；每次调用都取当前值。
 * @param helpers 宿主助手类的单例获取与初始化。
 * @param warn 输出日志码；带异常时一并给出。
 */
internal class SidebarLocalToolCatalog(
    private val autoMap: () -> SidebarAutoMapResult?,
    private val helpers: SidebarLocalToolHelpers,
    private val warn: (code: String, throwable: Throwable?) -> Unit,
) {
    /** 宿主的完整目录：工具、快捷方式 / 应用与分身，始终经代理表读取。 */
    fun entryBeans(packageContext: Context, loader: ClassLoader): List<Any> {
        val auto = autoMap() ?: return emptyList()
        seedApplicationContext(loader, packageContext, auto)
        val helperName = auto.helperClass?.let { panelClassName(it) } ?: return emptyList()
        val helperClass = loader.loadClass(helperName)
        val helper =
            helpers.helperInstance(
                cls = helperClass,
                singletonField = auto.helperSingletonField,
                factoryMethod = auto.helperSingletonFactory,
                allowNoArgConstructor = auto.helperNoArgConstructor,
                writeSingletonOnConstruct = true,
            ) ?: return emptyList()
        helpers.initHelper(helperClass, helper, packageContext, auto)
        return entryBeansObfuscated(helperClass, helper, packageContext, auto)
    }

    /**
     * 代理表目录读取。
     *
     * 助手单例 → auto.initProxies 把三类结构解析出的代理（应用 / 工具 / 快捷方式）加进
     * auto.proxiesField 列表 → 每个代理继承同一个数据代理基类，数据在 auto.dataAccessor
     * 返回的集合里。所有类名与方法名只来自 SidebarAutoMap。
     */
    private fun entryBeansObfuscated(
        helperClass: Class<*>,
        helper: Any,
        packageContext: Context,
        auto: SidebarAutoMapResult,
    ): List<Any> {
        reportOnce("OBFUSCATED_PATH_USED", "SIDEBAR_LOCAL_OBFUSCATED_PATH")
        val proxiesField =
            auto.proxiesField?.let { name ->
                findField(helper.javaClass, name)?.takeIf {
                    !Modifier.isStatic(it.modifiers) && Collection::class.java.isAssignableFrom(it.type)
                }
            }
        val before = (proxiesField?.get(helper) as? Collection<*>)?.size ?: 0
        if (before == 0) {
            auto.initProxies?.let { callNoArgVoid(helper, it) }
        }
        val launcherDesc = auto.launcherProxyClass
        val toolDesc = auto.toolProxyClass
        val shortcutDesc = auto.shortcutProxyClass
        // 目录只取结构解析出的三类代理：工具、快捷方式、应用/分身。其余代理（如用户布局代理）
        // 会重复携带工具/应用条目，混进来会让目录出现同别名重复项。
        val proxies =
            ((proxiesField?.get(helper) as? Collection<*>) ?: emptyList<Any>())
                .filterNotNull()
                .filter { proxy ->
                    isCatalogProxy(proxy.javaClass.name, launcherDesc, toolDesc, shortcutDesc)
                }
        reportOnce("PROXIES_" + proxies.size, "SIDEBAR_LOCAL_PROXIES_" + proxies.size)
        val beans = ArrayList<Any>()
        for (proxy in proxies) {
            val cls = proxy.javaClass
            val kind = proxyKindOf(cls.name, launcherDesc, toolDesc, shortcutDesc)
            if (kind == null) {
                reportOnce("SKIP_PROXY_" + cls.simpleName, "SIDEBAR_LOCAL_SKIP_PROXY_" + cls.simpleName)
                continue
            }
            // 代理的 Context 字段为空时补上侧边栏包的 Context（按类型查找，不写死字段名）。
            runCatching {
                val ctxField = findFieldOfType(cls, Context::class.java)
                if (ctxField != null && ctxField.get(proxy) == null) ctxField.set(proxy, packageContext)
            }
            if (kind == SidebarToolProxyKind.LAUNCHER) {
                val called = auto.launcherLoad?.let { callNoArgVoid(proxy, it) } ?: false
                reportOnce("LAUNCH_LOAD_" + called, "SIDEBAR_LOCAL_LAUNCHER_LOAD_" + called)
                if (called) runCatching { Thread.sleep(LAUNCHER_LOAD_WAIT_MS) }
            } else {
                val loadName = preloadNameOf(auto.preload, auto.clearLike)
                if (loadName != null) callNoArgVoid(proxy, loadName)
            }
            val data = readProxyData(proxy, auto)
            reportOnce(
                "PROXY_" + cls.simpleName + "_" + data.size,
                "SIDEBAR_LOCAL_DATA_" + cls.simpleName + "_" + data.size,
            )
            for (item in data) if (isEntryBean(item, auto)) beans.add(item)
        }
        if (beans.isEmpty()) {
            // 代理表没有产出时，改读助手类上「无参且返回集合」的静态方法：只按方法形状挑选，
            // 不写方法名，宿主升级后写死的名字会指向别的成员。
            for (method in helperClass.declaredMethods) {
                if (!Modifier.isStatic(method.modifiers) || method.parameterCount != 0) continue
                if (!Collection::class.java.isAssignableFrom(method.returnType)) continue
                val value = runCatching {
                    method.isAccessible = true
                    method.invoke(null) as? Collection<*>
                }.getOrNull() ?: continue
                for (item in value) {
                    if (isEntryBean(item, auto)) item?.let { beans.add(it) }
                }
            }
        }
        return beans
    }

    /** 代理是否为目录条目对象：对象所在类与结构解析出的 EntryBean 类同名。 */
    private fun isEntryBean(item: Any?, auto: SidebarAutoMapResult): Boolean {
        if (item == null) return false
        return SidebarToolCatalogRules.isEntryBean(item.javaClass.name, auto.entryBeanClass)
    }

    /** 读代理的数据集合：调用结构解析出的无参访问器；签名不符或调用失败时返回空集合。 */
    private fun readProxyData(proxy: Any, auto: SidebarAutoMapResult): List<Any> {
        val name = auto.dataAccessor ?: return emptyList()
        val method = declaredMethod(proxy.javaClass, name) ?: return emptyList()
        if (method.parameterCount != 0 || !Collection::class.java.isAssignableFrom(method.returnType)) {
            return emptyList()
        }
        val direct = runCatching { method.invoke(proxy) as? Collection<*> }.getOrNull()
        return direct?.filterNotNull().orEmpty()
    }

    /**
     * 把结构解析出的应用级 Context 静态字段指向侧边栏包的 Context。
     * 助手类的方法体引用这个字段；它为空时，其后的调用与侧边栏进程内的行为不一致。只在字段为空时写入。
     */
    private fun seedApplicationContext(
        loader: ClassLoader,
        packageContext: Context,
        auto: SidebarAutoMapResult,
    ) {
        val clsName = auto.appContextClass?.let { panelClassName(it) } ?: return
        val fieldName = auto.appContextField ?: return
        runCatching {
            val field = loader.loadClass(clsName).getDeclaredField(fieldName)
            field.apply { isAccessible = true }
            if (field.get(null) == null) field.set(null, packageContext)
        }.onFailure { warn("SIDEBAR_LOCAL_APP_CONTEXT_FAILED", it) }
    }

    /** 兜底：只读工具表（目录助手初始化失败时仍保留工具）。 */
    fun toolsOnly(packageContext: Context, loader: ClassLoader): List<Any> {
        val auto = autoMap() ?: return emptyList()
        val toolName = auto.toolHelperClass?.let { panelClassName(it) } ?: return emptyList()
        val helperClass = loader.loadClass(toolName)
        val helper = helpers.helperInstance(helperClass, auto.toolSingletonField) ?: return emptyList()
        helpers.initHelper(helperClass, helper, packageContext, auto)
        val map =
            runCatching {
                findFieldOfType(helperClass, Map::class.java)?.get(helper) as? Map<*, *>
            }.getOrNull() ?: return emptyList()
        return map.values.filterNotNull()
    }

    /** 同一分支的日志码只经 ModuleLog 输出一次，键为分支标签。 */
    private fun reportOnce(tag: String, code: String) {
        if (!reportedOnce.add(tag)) return
        io.github.hoerire.free.log.ModuleLog.warn(code, null)
    }

    private companion object {
        /** 已经输出过日志的适配分支，键为分支标签；进程内共用，避免每次刷新目录都重复输出。 */
        val reportedOnce = java.util.Collections.synchronizedSet(HashSet<String>())

        /** 启动器代理的加载方法调用成功后等待的时间，再读取它的数据。 */
        const val LAUNCHER_LOAD_WAIT_MS = 350L
    }
}
