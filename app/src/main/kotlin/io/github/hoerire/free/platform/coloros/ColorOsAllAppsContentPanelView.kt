package io.github.hoerire.free.platform.coloros

import android.content.Context
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import io.github.hoerire.free.apps.PanelSymbol
import io.github.hoerire.free.apps.panelClassName
import io.github.hoerire.free.logic.AllAppsCallArguments
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Modifier
import java.lang.reflect.Proxy

/**
 * 宿主「全部」面板视图的构建与主题上下文。
 *
 * 视图必须由宿主自己的代码创建：宿主后续的数据灌入与搜索都依赖它自己装配的 SearchHelper 与标题栏，
 * 模块侧只提供满足宿主要求的 Context 与占位实参，不在模块侧重写宿主布局。
 */
internal class ColorOsAllAppsContentPanelView(
    private val access: ColorOsAllAppsContentAccess,
    private val host: ColorOsAllAppsContentHost,
) {
    private val panel get() = access.panel

    /** 宿主内联创建后延迟自动展示原生全部应用面板时读取的布尔守卫字段。 */
    private val hostGuardField = panel.construction.hostShowGuardField

    /**
     * 宿主内容使用的主题上下文：取宿主面板视图的 Context，主面板尚未建立时取宿主的 Application。
     *
     * 宿主内容依赖 App 的配置与主题包装，而 Service 用平台默认主题创建，直接传入 Service 会让宿主内容
     * 拿不到 App 的主题。这里校验三项 COUI 主题属性都能解析，取不到时抛出异常，不用缺少宿主主题的 Context 创建内容。
     */
    @Suppress("DiscouragedApi")
    fun themedContext(): Context {
        val fromPanel = (host.panelMain() as? View)?.context
        val fromApp = if (fromPanel == null) access.appContext() else null
        val native = fromPanel ?: fromApp ?: throw IllegalStateException("ALL_APPS_THEME_CONTEXT_UNAVAILABLE")
        val attributes = listOf("couiColorPrimaryTextOnPopup", "couiColorPrimaryNeutral", "couiColorSurfaceWithCard")
        attributes.forEach { name ->
            val id = native.resources.getIdentifier(name, "attr", ColorOsSidebarTarget.PACKAGE_NAME)
            if (id == 0) throw IllegalStateException("ALL_APPS_THEME_ATTR_RESOURCE_MISSING_" + name)
            val value = TypedValue()
            val resolved = native.theme.resolveAttribute(id, value, true)
            if (!resolved || value.type == TypedValue.TYPE_ATTRIBUTE || value.type == TypedValue.TYPE_NULL) {
                throw IllegalStateException("ALL_APPS_THEME_ATTR_UNRESOLVED_" + name)
            }
        }
        return native
    }

    /**
     * 取得宿主「全部」面板视图。
     * 有直接构造时直接构造；没有直接构造或找不到匹配的构造时，在脱离窗口的哑 UserPanelView 实例上
     * 运行宿主内联工厂，只取走它创建并初始化的 AllAppPanelView。
     */
    fun create(context: Context): ViewGroup {
        val direct = panel.construction.directCtor
        if (direct != null) {
            val ctor = access.constructorFor(access.allClass, direct)
            if (ctor != null) {
                val args =
                    direct.params.map { desc ->
                        if (desc == "Landroid/content/Context;") context else defaultValue(desc)
                    }.toTypedArray()
                val instance =
                    try {
                        ctor.newInstance(*args)
                    } catch (failure: InvocationTargetException) {
                        throw failure.cause?.takeIf { it is Error } ?: failure
                    }
                require(instance is ViewGroup) { "PANEL_DIRECT_VIEW_NOT_VIEW_GROUP" }
                return instance
            }
        }
        // 不能复用原厂 PanelMainView 持有的 UserPanelView：在活的原厂实例上调用宿主内联工厂会把
        // AllAppPanelView 挂进原厂主面板并触发展示状态与延迟动画，原生侧栏主面板窗口（编辑、全部按钮）会被拉出来。
        return constructDetachedHostPanel(context)
    }

    /**
     * 调用宿主视图的 showAllPanel（结构解析出的展示方法）；boolean 实参按侧边栏所在侧取值。
     * 调用失败只静默返回，不影响已经创建的面板内容。
     */
    fun showAllPanel(panelView: ViewGroup) {
        panel.panel.showAllPanel?.let { show ->
            runCatching {
                val args =
                    show.params.map { desc -> if (desc == "Z") host.isLeftSide() else defaultValue(desc) }
                        .toMutableList()
                access.invokeSymbol(panelView, access.allClass, show, args)
            }
        }
    }

    private fun constructDetachedHostPanel(context: Context): ViewGroup {
        val construction = panel.construction
        val factory = construction.hostFactory ?: throw IllegalStateException("PANEL_CONSTRUCTION_UNAVAILABLE")
        val hostCtorSymbol = construction.hostCtor ?: throw IllegalStateException("PANEL_HOST_CTOR_UNAVAILABLE")
        val hostClass = access.loadClass(hostCtorSymbol.owner, "PANEL_HOST_CLASS_UNAVAILABLE")
        val ctor =
            access.constructorFor(hostClass, hostCtorSymbol)
                ?: throw IllegalStateException("PANEL_HOST_CTOR_UNAVAILABLE")
        val ctorArgs =
            hostCtorSymbol.params.map { desc ->
                when (desc) {
                    "Landroid/content/Context;" -> context
                    "I" -> 0
                    else -> defaultValue(desc)
                }
            }.toTypedArray()
        val dummyHost =
            try {
                ctor.newInstance(*ctorArgs)
            } catch (failure: InvocationTargetException) {
                throw failure.cause?.takeIf { it is Error } ?: failure
            }
        if (dummyHost !is ViewGroup) throw IllegalStateException("PANEL_HOST_NOT_VIEW_GROUP")
        val method =
            access.resolveMethod(hostClass, factory)
                ?: access.resolveMethod(dummyHost.javaClass, factory)
                ?: throw IllegalStateException("PANEL_HOST_FACTORY_UNAVAILABLE")
        method.isAccessible = true
        val args = buildHostFactoryArgs(factory)
        // 宿主工厂在哑实例上同步建出 AllAppPanelView（SearchHelper、layout_all_app 异步 inflate、
        // 标题栏与搜索栏装配全部由宿主自己完成）；哑实例不加入任何 Window 或 View 树。
        try {
            method.invoke(if (Modifier.isStatic(method.modifiers)) null else dummyHost, *args)
        } catch (failure: InvocationTargetException) {
            throw failure.cause?.takeIf { it is Error } ?: failure
        }
        // 宿主内联工厂会置位「延迟自动展示原生全部应用面板」守卫并 postDelayed。哑实例从未 attach，
        // 投递的 Runnable 不会执行；这里仍清除守卫并移除哑实例上的 Runnable 作为第二道保险，不安排任何恢复。
        suppressDetachedHostAutoShow(dummyHost)
        cancelDetachedHostCallbacks(dummyHost, dummyHost)
        val panelView =
            host.hostAllPanel(dummyHost, hostClass) as? ViewGroup
                ?: throw IllegalStateException("PANEL_HOST_VIEW_UNAVAILABLE")
        val parent = panelView.parent
        if (parent is ViewGroup) parent.removeView(panelView)
        panelLog("PANEL_HOST_DETACHED_" + dummyHost.javaClass.simpleName)
        return panelView
    }

    /** 清除哑实例上的延迟自动展示守卫；守卫不是实例字段或读取失败时不做处理。 */
    private fun suppressDetachedHostAutoShow(dummyHost: Any) {
        val symbol = hostGuardField ?: return
        val field = access.findDeclaredField(dummyHost.javaClass, symbol.name) ?: return
        if (Modifier.isStatic(field.modifiers)) return
        val current = runCatching { field.getBoolean(dummyHost) }.getOrNull() ?: return
        runCatching { field.setBoolean(dummyHost, false) }
            .onSuccess { panelLog("PANEL_HOST_DETACHED_GUARD_SUPPRESSED current=" + current) }
            .onFailure { panelLog("PANEL_HOST_DETACHED_GUARD_FAILED_" + it.message) }
    }

    /** 哑宿主从未 attach，宿主内联工厂经 View.postDelayed 排入的自动展示 Runnable 会留在它自己的队列里；按字段类型逐个移除。 */
    private fun cancelDetachedHostCallbacks(dummyHost: Any, view: View) {
        var cur: Class<*>? = dummyHost.javaClass
        while (cur != null) {
            for (field in cur.declaredFields) {
                if (Modifier.isStatic(field.modifiers)) continue
                val value = runCatching { field.apply { isAccessible = true }.get(dummyHost) }.getOrNull()
                if (value is Runnable) runCatching { view.removeCallbacks(value) }
            }
            cur = cur.superclass
        }
    }

    /** 宿主内联工厂的实参；boolean 位与接口位的取值规则见 logic/AllAppsCallArguments。 */
    private fun buildHostFactoryArgs(factory: PanelSymbol): Array<Any?> {
        var booleanIndex = 0
        return factory.params.map { desc ->
            val argument =
                AllAppsCallArguments.hostFactory(desc, booleanIndex) { access.interfaceArgument(it) }
            if (desc == "Z") booleanIndex++
            argument
        }.toTypedArray()
    }
}

/** 宿主包内资源的标识；资源不存在时为 null。 */
@Suppress("DiscouragedApi")
internal fun hostResourceId(context: Context, name: String, type: String): Int? =
    context.resources.getIdentifier(name, type, ColorOsSidebarTarget.PACKAGE_NAME).takeIf { it != 0 }
