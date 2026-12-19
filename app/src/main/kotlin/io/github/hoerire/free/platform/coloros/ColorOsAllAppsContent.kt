package io.github.hoerire.free.platform.coloros

import android.content.Context
import android.os.IInterface
import android.util.TypedValue
import android.view.Gravity
import android.view.Menu
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.core.view.isNotEmpty
import io.github.hoerire.free.config.PanelDataSource
import io.github.hoerire.free.apps.PanelField
import io.github.hoerire.free.apps.PanelSymbol
import io.github.hoerire.free.apps.SidebarAutoMapResult
import io.github.hoerire.free.apps.panelClassName
import io.github.hoerire.free.logic.AllAppsCallArguments
import io.github.hoerire.free.logic.AllAppsClickPolicy
import io.github.hoerire.free.logic.AllAppsEntryLaunchPolicy
import io.github.hoerire.free.logic.AllAppsGroupTitles
import io.github.hoerire.free.logic.AllAppsHostPanelProbe
import io.github.hoerire.free.logic.AllAppsLabelKey
import io.github.hoerire.free.logic.AllAppsMutationGate
import io.github.hoerire.free.logic.AllAppsNotifyGate
import io.github.hoerire.free.logic.AllAppsPanelPosture
import io.github.hoerire.free.logic.AllAppsSearchQuery
import io.github.hoerire.free.logic.AllAppsSidebarState
import io.github.hoerire.free.window.AllAppsPanelGeometry
import java.lang.reflect.Field
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.lang.reflect.Proxy

/** 只使用 PanelAutoMap 按结构解析出的成员句柄；不再写死任何 OEM 方法/字段/构造名。 */
internal class ColorOsAllAppsContent(
    private val loader: ClassLoader,
    target: ColorOsSidebarVisualTarget,
    private val auto: SidebarAutoMapResult?,
    private val panelDataSourceProvider: () -> PanelDataSource = { PanelDataSource.ModuleData },
) {
    private val panel = requireNotNull(auto?.panel) { "PANEL_AUTOMAP_UNAVAILABLE" }
    private val classes = panel.classes

    private val allClass = loadClass(classes.allPanel, "PANEL_ALL_CLASS_UNAVAILABLE")
    private val searchClass = loadClass(classes.searchHelper, "PANEL_SEARCH_CLASS_UNAVAILABLE")
    private val mainClass = loadClass(classes.panelMain, "PANEL_MAIN_CLASS_UNAVAILABLE")
    private val userClass = loadClass(classes.userPanel, "PANEL_USER_CLASS_UNAVAILABLE")
    // COUI 卡片是宿主随包携带的 UI 库类型，其方法族在 4 个目标 APK 均保留；按库契约加载。
    private val cardClass = loader.loadClass("com.coui.appcompat.cardview.COUICardView")
    private val handlerClass = loadClass(classes.viewDataHandler, "PANEL_HANDLER_CLASS_UNAVAILABLE")
    private val dataClass = loadClass(classes.appLabelData, "PANEL_DATA_CLASS_UNAVAILABLE")

    private val viewDataHandler: Any? =
        panel.viewDataHandler.singletonField?.let { field ->
            runCatching { readStaticField(handlerClass, field) }.getOrNull()
        }

    private val nativeUnit = checkNotNull(target.unit.get(null))
    private val resource = checkNotNull(target.resource.get(null))
    private val isLandscape = target.landscape
    private val isPortrait = target.portrait
    private val isTabletop = target.hover
    private val gap = target.panelGap
    private val sidebarBlur = ColorOsSidebarBlur(target.blur)
    private val shadow = target.shadow
    // 数据来源在本次面板创建时定死：面板打开期间不随设置广播来回切换数据源。
    private val dataSource: PanelDataSource = panelDataSourceProvider()

    /**
     * ColorOS 15（侧边栏 15.5.7 实测）的 EntryBean 用布尔 isCloned 表示分身、没有 mutiUserId 字段。
     *
     * 该版本的宿主点击回调走到 PageRoutUtils.startNormalApp 后，普通应用会被尝试送进厂商
     * zoom 入口且失败时默认回调是空实现（不回退 startActivity），表现为点了应用只收起面板、
     * 应用不打开。现代布局（17）继续走宿主原生点击；旧布局由模块按 EntryBean 显式拉起，
     * 失败时再回退宿主点击。判定只看结构字段，不按版本号/SDK 写死。
     */
    private val legacyEntryLayout: Boolean =
        runCatching {
            io.github.hoerire.free.logic.PanelEntryLaunchPolicy.usesLegacyEntryLayout(
                panel.labels.entryFields,
            )
        }.getOrDefault(false)

    // Service 用平台默认主题创建；原厂内容依赖 App 的配置与主题包装，不能直接把 Service 传进去。
    private val context = themedContext()

    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val hostGuardField = panel.construction.hostShowGuardField
    val view: ViewGroup = acquirePanelView()
    private val search: Any = run {
        val symbol = panel.panel.searchHelper ?: throw IllegalStateException("PANEL_SEARCH_HELPER_UNAVAILABLE")
        invokeSymbol(view, allClass, symbol) ?: throw IllegalStateException("PANEL_SEARCH_HELPER_NULL")
    }

    private var closed = false
    private var loading = false
    private var boundAdapter: Any? = null
    private val notifyGate = AllAppsNotifyGate()
    private val mutationGate = AllAppsMutationGate()
    private var blur: ColorOsSidebarBlur.Session? = null
    private var blurView: View? = null
    private var blurPrepared = false
    private var card: FrameLayout? = null

    /** 宿主「全部」视图是全屏覆盖容器（ColorOS 15）时，记录其内层卡片的测量结果；否则为 null。 */
    var hostPanel: AllAppsPanelGeometry.HostPanel? = null
        private set

    init {
        require(ViewGroup::class.java.isAssignableFrom(allClass)) { "ALL_CLASS_NOT_VIEW_GROUP" }
        require(FrameLayout::class.java.isAssignableFrom(cardClass)) { "CARD_CLASS_NOT_FRAME_LAYOUT" }
        panel.panel.showAllPanel?.let { show ->
            runCatching {
                val args = show.params.map { desc -> if (desc == "Z") leftSide() else defaultValue(desc) }.toMutableList()
                invokeSymbol(view, allClass, show, args)
            }
        }
    }

    private fun loadClass(descriptor: String?, code: String): Class<*> {
        require(!descriptor.isNullOrBlank()) { code }
        val name = panelClassName(descriptor) ?: throw IllegalStateException(code)
        return loader.loadClass(name)
    }

    private fun runtimeDescriptor(type: Class<*>): String =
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

    private fun defaultValue(type: Class<*>): Any? =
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

    /** 描述符对应的占位实参见 logic/AllAppsCallArguments；这里保留成员调用的入口名。 */
    private fun defaultValue(descriptor: String): Any? = AllAppsCallArguments.zeroValue(descriptor)

    private fun findDeclaredField(type: Class<*>, name: String): Field? {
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

    private fun readField(target: Any?, symbol: PanelField?): Any? {
        if (target == null || symbol == null) return null
        val field = findDeclaredField(target.javaClass, symbol.name) ?: return null
        return runCatching { field.get(if (Modifier.isStatic(field.modifiers)) null else target) }.getOrNull()
    }

    private fun readNamedField(target: Any?, name: String?): Any? {
        if (target == null || name == null) return null
        val field = findDeclaredField(target.javaClass, name) ?: return null
        return runCatching { field.get(if (Modifier.isStatic(field.modifiers)) null else target) }.getOrNull()
    }

    private fun readStaticField(ownerClass: Class<*>, symbol: PanelField?): Any? {
        if (symbol == null) return null
        val field = findDeclaredField(ownerClass, symbol.name) ?: return null
        return runCatching { field.get(null) }.getOrNull()
    }

    private fun readStaticNamedField(ownerClass: Class<*>, name: String?): Any? {
        if (name == null) return null
        val field = findDeclaredField(ownerClass, name) ?: return null
        return runCatching { field.get(null) }.getOrNull()
    }

    private fun resolveMethod(type: Class<*>, symbol: PanelSymbol?): Method? {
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

    private fun callMethod(method: Method, receiver: Any?, args: List<Any?>): Any? {
        method.isAccessible = true
        val target = if (Modifier.isStatic(method.modifiers)) null else receiver
        return method.invoke(target, *args.toTypedArray())
    }

    private fun invokeSymbol(
        receiver: Any?,
        type: Class<*>,
        symbol: PanelSymbol?,
        args: MutableList<Any?> = ArrayList(),
    ): Any? {
        val method = resolveMethod(type, symbol) ?: return null
        return callMethod(method, receiver, args)
    }

    private fun callByName(target: Any?, name: String?, args: List<Any?> = emptyList()): Any? {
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

    private fun callNoArg(target: Any?, name: String): Any? {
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

    private fun panelMain(): Any? {
        val instance = viewDataHandler ?: return null
        val getter = panel.viewDataHandler.panelMainGetter
        if (getter != null) {
            return runCatching { invokeSymbol(instance, handlerClass, getter) }.getOrNull()
        }
        val field = panel.viewDataHandler.panelMainField ?: return null
        return runCatching { readStaticField(handlerClass, field) }.getOrNull()
            ?: runCatching { readField(instance, field) }.getOrNull()
    }

    private fun residentHandler(): Any? {
        val instance = viewDataHandler ?: return null
        val getter = panel.viewDataHandler.residentGetter
        if (getter != null) {
            return runCatching { invokeSymbol(instance, handlerClass, getter) }.getOrNull()
        }
        val field = panel.viewDataHandler.residentField ?: return null
        return runCatching { readStaticField(handlerClass, field) }.getOrNull()
            ?: runCatching { readField(instance, field) }.getOrNull()
    }

    private fun userPanel(): Any? {
        val main = panelMain() ?: return null
        val getter = panel.mainPanel.panelGetter ?: return null
        return runCatching { invokeSymbol(main, mainClass, getter) }.getOrNull()
    }

    private fun mainState(): Any? {
        val main = panelMain() ?: return null
        val getter = panel.mainPanel.stateGetter ?: return null
        return runCatching { invokeSymbol(main, mainClass, getter) }.getOrNull()
    }

    private fun hostAllPanel(host: Any, type: Class<*>): Any? {
        panel.construction.hostAllPanelField?.let { field ->
            readField(host, field)?.let { return it }
        }
        panel.construction.hostAllPanelGetter?.let { getter ->
            invokeSymbol(host, type, getter)?.let { return it }
        }
        return null
    }

    private fun interfaceArgument(descriptor: String): Any? {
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

    private fun buildHostFactoryArgs(factory: PanelSymbol): Array<Any?> {
        var booleanIndex = 0
        return factory.params.map { desc ->
            val argument =
                AllAppsCallArguments.hostFactory(desc, booleanIndex) { interfaceArgument(it) }
            if (desc == "Z") booleanIndex++
            argument
        }.toTypedArray()
    }

    private fun constructorFor(type: Class<*>, symbol: PanelSymbol): java.lang.reflect.Constructor<*>? {
        val exact =
            type.declaredConstructors.firstOrNull { ctor ->
                ctor.parameterTypes.map { runtimeDescriptor(it) } == symbol.params
            }
        val picked =
            exact ?: type.declaredConstructors.firstOrNull { ctor -> ctor.parameterCount == symbol.params.size }
        if (picked != null) picked.isAccessible = true
        return picked
    }

    private val recyclerClass: Class<*>? =
        runCatching { loader.loadClass("androidx.recyclerview.widget.RecyclerView") }.getOrNull()
    private val recyclerAdapterGetter: Method? =
        recyclerClass?.let { runCatching { it.getMethod("getAdapter") }.getOrNull() }

    /**
     * 只认真正挂在视图树 RecyclerView 上的适配器。宿主 getAllAppAdapter 每次调用都 new 一个
     * 新适配器（不缓存），直接调它会把只存在于内存、未挂载的适配器当成面板数据源。
     */
    private fun attachedRecyclerAdapter(): Any? {
        val type = recyclerClass ?: return null
        val getter = recyclerAdapterGetter ?: return null
        val adapters = ArrayList<Any>()
        collectRecyclerAdapters(view, type, getter, adapters)
        if (adapters.isEmpty()) return null
        if (adapters.size == 1) return adapters[0]
        return adapters.firstOrNull { adapter -> adapterData(adapter) != null } ?: adapters[0]
    }

    private fun collectRecyclerAdapters(
        node: View,
        type: Class<*>,
        getter: Method,
        out: MutableList<Any>,
    ) {
        if (type.isInstance(node)) {
            runCatching { getter.invoke(node) }.getOrNull()?.let { out.add(it) }
        }
        if (node is ViewGroup) {
            for (i in 0 until node.childCount) collectRecyclerAdapters(node.getChildAt(i), type, getter, out)
        }
    }

    /** 宿主 getAllAppAdapter 是工厂：这里只返回视图树里实际显示的 RecyclerView 当前适配器。 */
    fun existingAdapter(): Any? = attachedRecyclerAdapter()

    /** 适配器是否就是当前面板视图树里实际挂载的 RecyclerView 适配器。 */
    fun isAdapterAttached(adapter: Any?): Boolean {
        if (adapter == null) return false
        val type = recyclerClass ?: return true
        val getter = recyclerAdapterGetter ?: return true
        val adapters = ArrayList<Any>()
        collectRecyclerAdapters(view, type, getter, adapters)
        return adapters.any { it === adapter }
    }

    /** 宿主主视图在冷启动的 :ui 进程里尚未建立时，按结构解析出的重建方法让宿主自己创建。 */
    private fun ensureHostPanel(): Boolean {
        if (panelMain() != null) return userPanel() != null
        val builder = panel.viewDataHandler.panelMainBuilder
        if (builder == null) {
            panelLog("PANEL_HOST_BUILD_UNAVAILABLE")
            return false
        }
        val instance = viewDataHandler
        if (instance == null) {
            panelLog("PANEL_HOST_BUILD_NO_HANDLER")
            return false
        }
        val method = resolveMethod(handlerClass, builder)
        if (method == null) {
            panelLog("PANEL_HOST_BUILD_METHOD_MISSING")
            return false
        }
        val built = runCatching { callMethod(method, instance, emptyList()) }
            .onFailure { panelLog("PANEL_HOST_BUILD_FAILED_" + it.message) }
            .isSuccess
        val ready = panelMain() != null && userPanel() != null
        panelLog("PANEL_HOST_BUILD_" + built + "_READY_" + ready)
        return ready
    }

    private fun acquirePanelView(): ViewGroup {
        val direct = panel.construction.directCtor
        if (direct != null) {
            val ctor = constructorFor(allClass, direct)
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
        // 无直接构造时，在「脱离窗口的哑 UserPanelView 实例」上运行宿主内联工厂（v0），只取走它
        // 创建并初始化的 AllAppPanelView。绝不触碰/复用原厂 PanelMainView 持有的 UserPanelView：
        // 对活的原厂实例调用 v0 会把 AllAppPanelView 挂进原厂主面板并触发展示状态/延迟动画，
        // 导致原生侧栏主面板窗口（编辑/全部按钮）被拉出来。
        return constructDetachedHostPanel()
    }

    private fun constructDetachedHostPanel(): ViewGroup {
        val construction = panel.construction
        val factory = construction.hostFactory ?: throw IllegalStateException("PANEL_CONSTRUCTION_UNAVAILABLE")
        val hostCtorSymbol = construction.hostCtor ?: throw IllegalStateException("PANEL_HOST_CTOR_UNAVAILABLE")
        val hostClass = loadClass(hostCtorSymbol.owner, "PANEL_HOST_CLASS_UNAVAILABLE")
        val ctor = constructorFor(hostClass, hostCtorSymbol) ?: throw IllegalStateException("PANEL_HOST_CTOR_UNAVAILABLE")
        val ctorArgs =
            hostCtorSymbol.params.map { desc ->
                when (desc) {
                    "Landroid/content/Context;" -> context
                    "I" -> 0
                    else -> defaultValue(desc)
                }
            }.toTypedArray()
        val host =
            try {
                ctor.newInstance(*ctorArgs)
            } catch (failure: InvocationTargetException) {
                throw failure.cause?.takeIf { it is Error } ?: failure
            }
        if (host !is ViewGroup) throw IllegalStateException("PANEL_HOST_NOT_VIEW_GROUP")
        val method =
            resolveMethod(hostClass, factory)
                ?: resolveMethod(host.javaClass, factory)
                ?: throw IllegalStateException("PANEL_HOST_FACTORY_UNAVAILABLE")
        method.isAccessible = true
        val args = buildHostFactoryArgs(factory)
        // 宿主工厂在哑实例上同步建出 AllAppPanelView（SearchHelper、layout_all_app 异步 inflate、
        // 标题栏/搜索栏装配全部由宿主自己完成），哑实例不加入任何 Window 或 View 树。
        try {
            method.invoke(if (Modifier.isStatic(method.modifiers)) null else host, *args)
        } catch (failure: InvocationTargetException) {
            throw failure.cause?.takeIf { it is Error } ?: failure
        }
        // v0 会置位「延迟自动播放原生全部应用面板」守卫并 postDelayed；哑实例从未 attach，
        // post 队列不会执行，这里仍把守卫清掉并移除哑实例上的 Runnable 作为第二道保险，且不安排任何恢复。
        suppressDetachedHostAutoShow(host)
        cancelDetachedHostCallbacks(host, host)
        val panelView =
            hostAllPanel(host, hostClass) as? ViewGroup
                ?: throw IllegalStateException("PANEL_HOST_VIEW_UNAVAILABLE")
        val parent = panelView.parent
        if (parent is ViewGroup) parent.removeView(panelView)
        panelLog("PANEL_HOST_DETACHED_" + host.javaClass.simpleName)
        return panelView
    }

    private fun suppressDetachedHostAutoShow(host: Any) {
        val symbol = hostGuardField ?: return
        val field = findDeclaredField(host.javaClass, symbol.name) ?: return
        if (Modifier.isStatic(field.modifiers)) return
        val current = runCatching { field.getBoolean(host) }.getOrNull() ?: return
        runCatching { field.setBoolean(host, false) }
            .onSuccess { panelLog("PANEL_HOST_DETACHED_GUARD_SUPPRESSED current=" + current) }
            .onFailure { panelLog("PANEL_HOST_DETACHED_GUARD_FAILED_" + it.message) }
    }

    /** 哑宿主从未 attach，v0 通过 View.postDelayed 排的自动展示 Runnable 会留在它自己的队列里；按字段类型清掉。 */
    private fun cancelDetachedHostCallbacks(host: Any, view: View) {
        var cur: Class<*>? = host.javaClass
        while (cur != null) {
            for (field in cur.declaredFields) {
                if (Modifier.isStatic(field.modifiers)) continue
                val value = runCatching { field.apply { isAccessible = true }.get(host) }.getOrNull()
                if (value is Runnable) runCatching { view.removeCallbacks(value) }
            }
            cur = cur.superclass
        }
    }

    private fun appDataHandler(): Any? {
        panel.search.appDataHandlerGetter?.let { getter ->
            runCatching { invokeSymbol(search, searchClass, getter) }.getOrNull()?.let { return it }
        }
        val delegateField = panel.search.appDataHandlerDelegateField ?: return null
        val delegate = readField(search, delegateField) ?: return null
        return runCatching { callNoArg(delegate, "getValue") }.getOrNull()
    }

    private fun currentDataList(): List<*>? {
        panel.search.currentDataList?.let { symbol ->
            val value = runCatching { invokeSymbol(search, searchClass, symbol) }.getOrNull()
            if (value is List<*>) return value
        }
        val delegateField = panel.search.currentDataListDelegateField ?: return null
        val delegate = readField(search, delegateField) ?: return null
        return runCatching { callNoArg(delegate, "getValue") }.getOrNull() as? List<*>
    }

    private fun searchState(): Boolean? {
        panel.search.searchStateGetter?.let { getter ->
            val value = runCatching { invokeSymbol(search, searchClass, getter) }.getOrNull()
            if (value is Boolean) return value
        }
        val field = panel.search.searchStateField ?: return null
        return readField(search, field) as? Boolean
    }

    private fun adapterData(adapter: Any): List<*>? =
        runCatching { readField(adapter, panel.adapter.dataField) as? List<*> }.getOrNull()

    private fun subscribeData() {
        panel.search.loadData?.let { symbol ->
            runCatching { invokeSymbol(search, searchClass, symbol) }
                .onFailure { panelLog("PANEL_LOAD_FAILED_" + it.message) }
            return
        }
        val subscribe = panel.dataHandler.subscribe
        val consumerValue = runCatching { readField(search, panel.search.consumerField) }.getOrNull()
        val routerValue = appDataHandler()
        if (subscribe == null || consumerValue == null || routerValue == null) {
            panelLog("PANEL_SUBSCRIBE_UNAVAILABLE")
            return
        }
        // 新版宿主内联的创建路径（v0）已经自动订阅过一次；已有活跃 observer 时不重复订阅。
        val disposableField = panel.dataHandler.disposableField
        if (disposableField != null && readField(routerValue, disposableField) != null) {
            panelLog("PANEL_SUBSCRIBE_ALREADY_ACTIVE")
            return
        }
        val args =
            subscribe.params.mapIndexed { index, desc ->
                if (index == 0) consumerValue else defaultValue(desc)
            }.toMutableList()
        runCatching { invokeSymbol(routerValue, routerValue.javaClass, subscribe, args) }
            .onFailure { panelLog("PANEL_SUBSCRIBE_FAILED_" + it.message) }
    }

    private fun stopLoading() {
        panel.search.stopLoadData?.let { symbol ->
            runCatching { invokeSymbol(search, searchClass, symbol) }
                .onFailure { panelLog("PANEL_STOP_LOAD_FAILED_" + it.message) }
            return
        }
        val router = appDataHandler() ?: return
        val disposableField = panel.dataHandler.disposableField ?: return
        val observer = readField(router, disposableField) ?: return
        runCatching {
            callNoArg(observer, "dispose")
            val observerField = findDeclaredField(router.javaClass, disposableField.name)
            if (observerField != null) {
                observerField.set(if (Modifier.isStatic(observerField.modifiers)) null else router, null)
            }
        }.onFailure { panelLog("PANEL_DISPOSE_FAILED_" + it.message) }
    }

    fun ready(): Boolean {
        if (!view.isNotEmpty()) return false
        if (panelMain() == null) return false
        val resident = residentHandler() as? IInterface
        return resident?.asBinder()?.isBinderAlive == true
    }

    fun nativeStateName(): String? = (mainState() as? Enum<*>)?.name

    fun hostAttached(): Boolean = (panelMain() as? View)?.isAttachedToWindow == true

    fun sidebarHidden(): Boolean = AllAppsSidebarState.isHidden(nativeStateName())

    fun leftSide(): Boolean {
        val main = panelMain() ?: return false
        val getter = panel.mainPanel.isLeftGetter ?: return false
        return runCatching { invokeSymbol(main, mainClass, getter) as? Boolean }.getOrNull() ?: false
    }

    fun startLoading() {
        if (closed) return
        if (loading) return
        loading = true
        subscribeData()
    }

    fun refresh() {
        if (closed || !loading) return
        stopLoading()
        subscribeData()
    }

    @Suppress("DiscouragedApi")
    /** 「关闭」动作，供快捷方式拉起后自动收起面板用。 */
    private var closeAction: (() -> Unit)? = null

    fun bindClose(action: () -> Unit) {
        closeAction = action
        if (closed) return
        val toolbar = findToolbar()
        if (toolbar != null && bindToolbarCancel(toolbar, action)) return
        val close = findCloseView()
        if (close != null) {
            close.setOnClickListener { action() }
            panelLog("PANEL_CLOSE_FALLBACK_CLOSE_VIEW")
            return
        }
        throw IllegalStateException("SIDEBAR_CLOSE_CONTROL_UNAVAILABLE")
    }

    /** ColorOS 15 没有 all_app_toolbar/cancel 资源，这里返回 null 后由 close 视图兜底。 */
    private fun findToolbar(): View? =
        resourceId("all_app_toolbar", "id")?.let { view.findViewById<View>(it) }

    private fun findCloseView(): View? =
        resourceId("close", "id")?.let { view.findViewById<View>(it) }

    private fun bindToolbarCancel(toolbar: View, action: () -> Unit): Boolean {
        val menu =
            try {
                toolbar.javaClass.getMethod("getMenu").call(toolbar) as? Menu
            } catch (failure: Exception) {
                panelLog("PANEL_CLOSE_TOOLBAR_FAILED_" + failureDescription(failure))
                null
            } ?: return false
        val cancelId = resourceId("cancel", "id")
        if (cancelId == null) {
            panelLog("PANEL_CLOSE_CANCEL_RESOURCE_MISSING")
            return false
        }
        val cancelItem = menu.findItem(cancelId)
        if (cancelItem == null) {
            panelLog("PANEL_CLOSE_CANCEL_ITEM_MISSING")
            return false
        }
        cancelItem.setOnMenuItemClickListener {
            action()
            true
        }
        return true
    }

    private fun readLabelKey(item: Any?): Any? =
        readField(item, panel.labels.keyField)

    private fun itemEntryBean(item: Any?): Any? {
        if (item == null) return null
        panel.labels.entryBeanField?.let { field ->
            readField(item, field)?.let { return it }
        }
        panel.labels.entryBeanGetter?.let { getter ->
            runCatching { invokeSymbol(item, dataClass, getter) }.getOrNull()?.let { return it }
        }
        return null
    }

    private fun readEntryField(entry: Any?, semantic: String): Any? {
        val fieldName = auto?.entryFields?.get(semantic) ?: return null
        return readNamedField(entry, fieldName)
    }

    private fun writeClickType(entry: Any?, clickType: Int) {
        if (entry == null) return
        val symbol = panel.labels.clickTypeField ?: return
        val field = findDeclaredField(entry.javaClass, symbol.name) ?: return
        runCatching { field.set(entry, clickType) }
    }

    private fun itemType(item: Any?): Int? =
        (itemEntryBean(item)?.let { readEntryField(it, "type") } as? Number)?.toInt()

    private fun showMainPanel(): Boolean {
        val show = panel.viewDataHandler.showPanel ?: return false
        val stateDesc = panel.viewDataHandler.stateType ?: return false
        val stateClass = runCatching { loadClass(stateDesc, "PANEL_STATE_TYPE_UNAVAILABLE") }.getOrNull() ?: return false
        val state = runCatching { stateClass.getField("PANEL_SHOW_STATE").get(null) }.getOrNull() ?: return false
        val metrics = context.resources.displayMetrics
        val bar =
            android.graphics.Rect(
                metrics.widthPixels - metrics.widthPixels / 32,
                0,
                metrics.widthPixels,
                metrics.heightPixels,
            )
        val args =
            mutableListOf<Any?>(
                true,
                state,
                java.lang.Float.valueOf(1.0f),
                bar,
                java.lang.Integer.valueOf(0),
                null,
                null,
                null,
                0L,
                false,
            )
        if (args.size != show.params.size) return false
        val instance = viewDataHandler ?: return false
        callMethod(resolveMethod(handlerClass, show) ?: return false, instance, args)
        return true
    }

    private fun scheduleRecentFilesShow() {
        listOf(900L, 1400L, 1900L, 2400L).forEach { delay ->
            handler.postDelayed({
                runCatching {
                    val panelMain = panelMain() ?: return@postDelayed
                    val getter = panel.mainPanel.panelGetter ?: return@postDelayed
                    val userPanel = invokeSymbol(panelMain, mainClass, getter) ?: return@postDelayed
                    val recent = panel.userPanel.recentFilesMethod ?: return@postDelayed
                    val args = recent.params.map { desc -> if (desc == "Z") true else defaultValue(desc) }.toMutableList()
                    invokeSymbol(userPanel, userClass, recent, args)
                    panelLog("PANEL_RECENT_FILES_SHOW_CALLED_" + delay)
                }.onFailure {
                    panelLog("PANEL_RECENT_FILES_SHOW_FAILED_" + it.message)
                }
            }, delay)
        }
    }

    fun bindAdapter(adapter: Any, onClick: (Boolean, () -> Unit) -> Unit) {
        if (closed) return
        boundAdapter = adapter
        // 每次打开面板都要重新校正一次标题（对象可能被复用）。
        titlesRenamed = false
        panelLog(
            "PANEL_BIND " + adapter.javaClass.simpleName +
                " count=" + runCatching { adapter.javaClass.getMethod("getItemCount").invoke(adapter) }.getOrNull() +
                " data=" + (adapterData(adapter)?.size ?: -1) +
                " source=" + dataSource.name,
        )
        if (dataSource.usesModuleData) {
            // 算完就地回写后由下面这个观察者决定是否可见时 notify。
            FavoriteGroupInjector.bindApplyObserver(this) { changed ->
                if (!closed && changed === boundAdapter) requestNotify()
            }
            // 每次打开都强制重算：最近组要反映刚用过的应用，不能吃 15s 缓存；
            // 先用上一份结果立刻上屏，算完再原地回写新顺序。
            FavoriteGroupInjector.prepareAsync(context, adapter.javaClass.classLoader, force = true)
            val initialChanged = FavoriteGroupInjector.apply(adapter, context)
            if (initialChanged) requestNotify()
        } else {
            // 系统原生数据源：保留原厂列表与分组，只按「面板过滤」名单剔除应用。
            val initialFiltered =
                runCatching { FavoriteGroupInjector.applyHiddenFilter(adapter, context) }.getOrDefault(false)
            if (initialFiltered) requestNotify()
        }
        // 系统会在面板显示后再次灌入原厂数据，覆盖先前写入的顺序。
        // 监听 adapter 变化，原地改写为模块顺序（或系统原生模式下补一次过滤），并在可见时统一 notify 一次。
        // 观察者注册失败不能中断点击代理安装，否则系统原厂点击会绕过面板关闭流程。
        runCatching { attachDataObserver(adapter) }
            .onFailure { panelLog("PANEL_OBSERVER_FAILED_" + it.message) }
        // 兜底：面板显示后系统可能再灌一次数据，几个时间点再校验一次（内容/条目计数有差异才重写）。
        listOf(300L, 700L, 1200L, 2000L, 3000L).forEach { d ->
            handler.postDelayed({
                if (closed || adapter !== boundAdapter) return@postDelayed
                // 搜索框有内容时一律不重排：把收藏/最近灌回 data 会覆盖搜索结果，
                // 界面不刷新但数据已经换了，点第一行就落到收藏组里（搜「文件」点出「翻译」）。
                if (currentQuery().isEmpty()) {
                    if (dataSource.usesModuleData) {
                        FavoriteGroupInjector.prepareAsync(context, adapter.javaClass.classLoader)
                        if (FavoriteGroupInjector.applyIfStale(adapter, context)) requestNotify()
                    } else if (
                        runCatching { FavoriteGroupInjector.applyHiddenFilter(adapter, context) }.getOrDefault(false)
                    ) {
                        requestNotify()
                    }
                }
            }, d)
        }
        if (dataSource.usesModuleData) scheduleTitleRename()
        val clickFieldSymbol = panel.adapter.itemClickField
        if (clickFieldSymbol == null) {
            panelLog("PANEL_CLICK_CALLBACK_UNAVAILABLE")
            return
        }
        val clickField = findDeclaredField(adapter.javaClass, clickFieldSymbol.name)
        if (clickField == null) {
            panelLog("PANEL_CLICK_FIELD_MISSING")
            return
        }
        val systemClick = runCatching { clickField.get(adapter) }.getOrNull() ?: return
        val callbackType = clickField.type
        val invokeClick =
            callbackType.methods.firstOrNull { it.name == "invoke" && it.parameterCount == 2 }
                ?: runCatching { callbackType.getMethod("invoke", Any::class.java, Any::class.java) }.getOrNull()
                ?: return
        invokeClick.isAccessible = true
        val clickProxy =
            Proxy.newProxyInstance(callbackType.classLoader, arrayOf(callbackType)) { self, called, arguments ->
                when (called.name) {
                    "invoke" -> {
                        if (!closed) {
                            val index = arguments?.getOrNull(0) as? Int
                            val clickType = arguments?.getOrNull(1) as? Int
                            val alias = index?.let { aliasAt(adapter, it) }
                            val item = index?.let { itemAt(adapter, it) }
                            val list = currentDataList()
                            // 宿主的点击实现按索引读取 currentDataList。列表被重排、或面板搜索后换成搜索结果时，
                            // 这一行的索引在宿主列表里未必还是同一个对象，按索引分发会打开错误的条目
                            // （例如搜索「计算器」却点开其它应用）；是否对齐的判断见 logic/AllAppsClickPolicy。
                            val aligned = AllAppsClickPolicy.isRowAligned(index, item, list)
                            val query = currentQuery()
                            panelLog(
                                "PANEL_CLICK index=" + index +
                                    " alias=" + alias +
                                    " aligned=" + aligned +
                                    " clickType=" + clickType +
                                    " size=" + (list?.size ?: -1) +
                                    " data=" + (adapterData(adapter)?.size ?: -1) +
                                    " query=" + query,
                            )
                            val data =
                                AllAppsClickPolicy.clickedRow(aligned, item, alias, list) { row, name ->
                                    sameAlias(row, name)
                                }
                            // 工具（type=0，微信扫一扫/支付宝付款码这类）和现造的快捷方式都不在
                            // 系统的应用表里，按位置分发会找不到；工具走它自己的 handle()，
                            // 快捷方式按 pkg/activity 拉起。
                            if (data == null || itemType(item) == AllAppsClickPolicy.TOOL_TYPE) {
                                // 「最近文件」是主面板内嵌视图，工具 handle() 不负责切换页面；
                                // 先显示侧边栏主面板，再调用原生文件袋切换方法。
                                if (alias?.toString() == "recent_files") {
                                    panelLog("PANEL_RECENT_FILES_VIA_SIDEBAR")
                                    onClick(false) {
                                        runCatching {
                                            if (!showMainPanel()) error("PANEL_MAIN_SHOW_UNAVAILABLE")
                                            panelLog("PANEL_MAIN_SHOW_CALLED")
                                            scheduleRecentFilesShow()
                                        }.onFailure { panelLog("PANEL_MAIN_SHOW_FAILED_" + it.message) }
                                    }
                                    return@newProxyInstance nativeUnit
                                }
                                // 工具（截屏/录屏这类取屏入口）与现造快捷方式都先收起面板、等窗口提交
                                // 不可见帧后再执行，否则取屏工具会把手里的面板一起截进画面。
                                onClick(true) { launchEntry(alias, item) }
                                return@newProxyInstance nativeUnit
                            }
                            when {
                                // 索引对不上：按“屏幕上被点的这一行”直接交给系统 handler。
                                !aligned && item != null && clickType != null && dataClass.isInstance(item) -> {
                                    panelLog(
                                        "PANEL_LAUNCH_DISPLAYED " +
                                            (runCatching { readLabelKey(item) }.getOrNull() ?: "?") +
                                            " type=" + itemType(item),
                                    )
                                    onClick(itemType(item) == AllAppsClickPolicy.TOOL_TYPE) {
                                        if (dispatchDisplayed(item, clickType)) closeAction?.invoke()
                                    }
                                }
                                aligned && clickType != null -> {
                                    val key = readLabelKey(item)
                                    val entry = itemEntryBean(item)
                                    val type = (readEntryField(entry, "type") as? Number)?.toInt()
                                    val tool = type == AllAppsClickPolicy.TOOL_TYPE
                                    panelLog("PANEL_LAUNCH_ALIGNED " + key + " tool=" + tool)
                                    // 点中当前前台应用（包名与用户都相同）时改为切换为普通小窗；判断见 logic/AllAppsClickPolicy。
                                    val entryKey = AllAppsLabelKey.parse(key)
                                    val focus =
                                        io.github.hoerire.free.platform.coloros.PanelFocusState
                                    if (AllAppsClickPolicy.isFocusedApp(
                                            isTool = tool,
                                            entry = entryKey,
                                            focusedPackage = { focus.focusedPackage },
                                            focusedUserId = { focus.focusedUserId },
                                        )
                                    ) {
                                        val panelPackage = entryKey.packageName
                                        val panelUser = entryKey.userId
                                        panelLog("PANEL_SWITCH_ZOOM " + panelPackage + "#" + panelUser)
                                        onClick(false) {
                                            runCatching {
                                                val options =
                                                    android.app.BroadcastOptions.makeBasic()
                                                        .setShareIdentityEnabled(true)
                                                        .toBundle()
                                                context.sendBroadcast(
                                                    android.content.Intent(
                                                        io.github.hoerire.free.config.ModulePreferences
                                                            .ACTION_PANEL_SWITCH_ZOOM,
                                                    ).putExtra(
                                                        io.github.hoerire.free.config.ModulePreferences
                                                            .EXTRA_PANEL_SWITCH_ZOOM_PACKAGE,
                                                        panelPackage,
                                                    ).putExtra(
                                                        io.github.hoerire.free.config.ModulePreferences
                                                            .EXTRA_PANEL_SWITCH_ZOOM_USER,
                                                        panelUser,
                                                    ),
                                                    null,
                                                    options,
                                                )
                                            }
                                            closeAction?.invoke()
                                        }
                                        return@newProxyInstance nativeUnit
                                    }
                                    onClick(tool) {
                                        // 动画期间目录随时可能刷新，执行前要按原条目标识重找，旧索引不能再用。
                                        val latest = currentDataList()
                                        val hitIndex =
                                            latest?.indexOfFirst {
                                                it != null && dataClass.isInstance(it) && readLabelKey(it) == key
                                            } ?: -1
                                        // 旧布局下先识别分身，再决定是否由模块侧显式拉起；判断见 logic/AllAppsEntryLaunchPolicy。
                                        val legacy =
                                            AllAppsEntryLaunchPolicy.legacyDecision(
                                                legacyLayout = legacyEntryLayout,
                                                isTool = tool,
                                                isCloned = { readEntryField(entry, "isCloned") as? Boolean },
                                                hasEntry = entry != null,
                                            )
                                        panelLog(
                                            "PANEL_LAUNCH_RELOCATE hit=" + hitIndex +
                                                " closed=" + closed +
                                                " legacy=" + legacyEntryLayout +
                                                " clone=" + legacy.clone +
                                                " type=" + type,
                                        )
                                        if (!closed && hitIndex >= 0) {
                                            // 旧布局下普通应用与快捷方式由模块侧显式拉起：宿主 PageRoutUtils 走厂商
                                            // 小窗入口失败后不回退 startActivity，保留宿主点击只会收起面板、应用不打开。
                                            // 分身保留宿主点击。
                                            var handled = false
                                            if (legacy.launchSelf) {
                                                handled = launchBean(entry!!)
                                                panelLog("PANEL_LAUNCH_LEGACY_SELF ok=" + handled)
                                            } else if (legacy.cloneUsesHostClick) {
                                                panelLog("PANEL_LAUNCH_LEGACY_CLONE_SYSTEM")
                                            }
                                            if (!handled) {
                                                runCatching { invokeClick.call(systemClick, hitIndex, clickType) }
                                                    .onFailure {
                                                        panelLog(
                                                            "PANEL_LAUNCH_SYSTEM_FAIL_" +
                                                                it.javaClass.simpleName,
                                                        )
                                                    }
                                            }
                                        } else {
                                            panelLog("PANEL_LAUNCH_SKIP hit=" + hitIndex + " closed=" + closed)
                                        }
                                    }
                                }
                            }
                        }
                        nativeUnit
                    }
                    "equals" -> self === arguments?.getOrNull(0)
                    "hashCode" -> System.identityHashCode(self)
                    "toString" -> "AllAppsClickCallback"
                    else -> defaultValue(called.returnType)
                }
            }
        runCatching { clickField.set(adapter, clickProxy) }
            .onFailure { panelLog("PANEL_CLICK_INSTALL_FAILED_" + it.message) }
    }

    /**
     * 直接按“屏幕上被点的那一行”分发：PanelAutoMap 解析出系统点击方法时调用它；
     * 该逻辑被内联而解析不到时，按解析出的 EntryBean 字段由模块自行启动。
     */
    private fun dispatchDisplayed(item: Any?, clickType: Int?): Boolean = try {
        val data = item?.let { dataClass.cast(it) } ?: return false
        val entry = itemEntryBean(data)
        if (entry != null && clickType != null) writeClickType(entry, clickType)
        panelLog("PANEL_SEARCH_ROW_DISPATCH " + (readLabelKey(data) ?: "?"))
        val type = (readEntryField(entry, "type") as? Number)?.toInt()
        // 旧布局下先识别分身，再决定是否由模块侧显式拉起；判断见 logic/AllAppsEntryLaunchPolicy。
        val legacy =
            AllAppsEntryLaunchPolicy.legacyDecision(
                legacyLayout = legacyEntryLayout,
                isTool = type == AllAppsClickPolicy.TOOL_TYPE,
                isCloned = { readEntryField(entry, "isCloned") as? Boolean },
                hasEntry = entry != null,
            )
        if (legacy.launchSelf) {
            val launched = launchBean(entry!!)
            panelLog("PANEL_SEARCH_LEGACY_SELF ok=" + launched)
            if (launched) return true
        }
        val dispatch = panel.dataHandler.clickDispatch
        if (dispatch != null) {
            val router = appDataHandler() ?: return false
            val args =
                dispatch.params.map { desc ->
                    when {
                        desc == classes.appLabelData -> data
                        desc == "Z" -> false
                        else -> defaultValue(desc)
                    }
                }.toMutableList()
            invokeSymbol(router, router.javaClass, dispatch, args)
            true
        } else {
            dispatchFallback(data, entry)
        }
    } catch (_: Throwable) {
        false
    }

    private fun dispatchFallback(data: Any?, entry: Any?): Boolean {
        if (entry == null) return false
        val type = (readEntryField(entry, "type") as? Number)?.toInt()
        val alias = readEntryField(entry, "alias") as? String
        // 工具与 EntryBean 的启动先后见 logic/AllAppsEntryLaunchPolicy。
        return AllAppsEntryLaunchPolicy.dispatchFallback(
            alias = alias,
            isTool = type == AllAppsClickPolicy.TOOL_TYPE,
            launchTool = { launchTool(it) },
            launchBean = { launchBean(entry) },
        )
    }

    /** 当前搜索框里的词；面板搜索用的是系统 EditText，遍历视图树取非空输入。 */
    private fun currentQuery(): String = try {
        val edits = ArrayList<android.widget.EditText>()
        collectEdits(view, edits)
        AllAppsSearchQuery.current(edits.size) { edits[it].text?.toString() }
    } catch (_: Throwable) {
        ""
    }

    private fun collectEdits(root: android.view.View, out: MutableList<android.widget.EditText>) {
        if (root is android.widget.EditText) {
            out.add(root)
            return
        }
        if (root is android.view.ViewGroup) {
            for (i in 0 until root.childCount) collectEdits(root.getChildAt(i), out)
        }
    }

    /** 诊断模式：面板里的工具/快捷方式启动结果。 */
    private fun panelLog(code: String) {
        io.github.hoerire.free.log.ModuleLog.debug("FFLAUNCH") { code }
    }

    /**
     * 工具类入口：使用 SidebarAutoMap 结构解析出的工具助手单例、按 alias 取工具方法与
     * 工具处理入口，不写死任何字段/方法名。
     */
    private fun launchTool(alias: String): Boolean = try {
        val meta = auto
        val helperDescriptor = meta?.toolHelperClass
        val lookupName = meta?.getToolByAlias
        val handleName = meta?.handle
        if (helperDescriptor == null || lookupName == null || handleName == null) {
            false
        } else {
            val helperClass = view.javaClass.classLoader.loadClass(panelClassName(helperDescriptor)!!)
            var helper = readStaticNamedField(helperClass, meta.toolSingletonField)
            if (helper == null && meta.toolSingletonFactory != null) {
                var method: Method? = null
                var cur: Class<*>? = helperClass
                    while (cur != null && method == null) {
                        val current = cur
                        method = current.declaredMethods.firstOrNull {
                            it.name == meta.toolSingletonFactory && it.parameterCount == 0
                        }
                        cur = current.superclass
                    }
                val factoryMethod = method
                if (factoryMethod != null) {
                    factoryMethod.isAccessible = true
                    helper = factoryMethod.invoke(null)
                }
            }
            if (helper == null) {
                panelLog("PANEL_TOOL_HELPER_UNAVAILABLE")
                false
            } else {
                val tool = callByName(helper, lookupName, listOf(alias))
                if (tool == null) {
                    panelLog("PANEL_TOOL_MISSING_" + alias)
                    false
                } else {
                    callByName(tool, handleName, emptyList())
                    panelLog("PANEL_TOOL_HANDLED_" + alias)
                    true
                }
            }
        }
    } catch (t: Throwable) {
        false
    }

    /** 取 adapter 第 [index] 个条目本身。 */
    private fun itemAt(adapter: Any, index: Int): Any? = adapterData(adapter)?.getOrNull(index)

    private fun launchBean(bean: Any): Boolean {
        val pkg = readEntryField(bean, "pkg") as? String
        val activity = readEntryField(bean, "activity") as? String
        fun start(intent: android.content.Intent): Boolean =
            runCatching {
                intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                // 快捷方式指向应用内的具体页面，保持全屏：开成小窗会让支付等流程变形。
                intent.putExtra(
                    io.github.hoerire.free.config.ModulePreferences.EXTRA_SKIP_ZOOM,
                    true,
                )
                context.startActivity(intent)
                true
            }.getOrElse { false }
        if (!pkg.isNullOrEmpty() && !activity.isNullOrEmpty()) {
            if (start(android.content.Intent().setClassName(pkg, activity))) return true
        }
        // 快捷方式（type=1，activity 为空）优先按 Intent URI 打开具体功能页，不能先落到应用主入口。
        val uri = readEntryField(bean, "intentString") as? String
        if (!uri.isNullOrEmpty()) {
            val intent = runCatching { android.content.Intent.parseUri(uri, 0) }.getOrNull()
            if (intent != null && start(intent)) return true
        }
        // 显式组件可能因改名别名/禁用而失败；最后按包名回退到系统当前启动入口。
        if (!pkg.isNullOrEmpty()) {
            val launch =
                runCatching { context.packageManager.getLaunchIntentForPackage(pkg) }.getOrNull()
            if (launch != null && start(launch)) return true
            val implicit =
                android.content.Intent(android.content.Intent.ACTION_MAIN)
                    .addCategory(android.content.Intent.CATEGORY_LAUNCHER)
                    .setPackage(pkg)
            if (start(implicit)) return true
        }
        return false
    }

    /**
     * 直接拉起一个条目：
     * 1. 工具（type=0，如微信扫一扫/支付宝付款码）调它自己的 handle，系统就是这么做；
     * 2. 应用快捷方式按 pkg/activity 或 intentString 启动。
     */
    private fun launchEntry(alias: String?, item: Any?): Boolean =
        AllAppsEntryLaunchPolicy.launchEntry(
            alias = alias,
            onToolMissed = { panelLog("PANEL_TOOL_FALLBACK_" + (alias ?: "?")) },
            launchTool = { launchTool(it) },
            launchBean = { itemEntryBean(item)?.let { bean -> launchBean(bean) } ?: false },
        )

    /** 取 adapter 第 [index] 个条目的 alias（重排后按 alias 回查系统列表）。 */
    private fun aliasAt(adapter: Any, index: Int): String? {
        val item = itemAt(adapter, index) ?: return null
        val bean = itemEntryBean(item) ?: return null
        return readEntryField(bean, "alias") as? String
    }

    private fun sameAlias(data: Any?, alias: String): Boolean = try {
        val bean = itemEntryBean(data) ?: return false
        readEntryField(bean, "alias") == alias
    } catch (_: Throwable) {
        false
    }

    /** 系统重灌数据时恢复模块顺序：原地改列表，不触发重建。 */
    private fun attachDataObserver(adapter: Any) {
        val observerDesc = panel.adapter.observerClass
        if (observerDesc == null) {
            panelLog("PANEL_OBSERVER_UNAVAILABLE")
            return
        }
        val observerName = panelClassName(observerDesc) ?: return
        val observerCls =
            runCatching { adapter.javaClass.classLoader.loadClass(observerName) }.getOrNull()
                ?: runCatching { loader.loadClass(observerName) }.getOrNull()
                ?: return
        // RecyclerView.AdapterDataObserver 是抽象类而非接口，不能交给 Proxy；
        // 此时由 SidebarHookInstaller 挂钩 notifyDataSetChanged / notifyItemRangeInserted 转发到
        // onAdapterMutated，同时保留定时重排兜底，绝不抛异常打断 bindAdapter。
        if (!observerCls.isInterface) {
            panelLog("PANEL_OBSERVER_NOT_INTERFACE")
            return
        }
        val observer =
            Proxy.newProxyInstance(observerCls.classLoader, arrayOf(observerCls)) { self, method, arguments ->
                when (method.name) {
                    "equals" -> self === arguments?.getOrNull(0)
                    "hashCode" -> System.identityHashCode(self)
                    "toString" -> "AllAppsAdapterObserver"
                    else -> {
                        // 观察者接口上的任意回调都代表数据变化（onChanged/ItemRangeChanged/Removed/Moved/Inserted 等）。
                        onAdapterMutated(adapter, "OBS_" + method.name)
                        defaultValue(method.returnType)
                    }
                }
            }
        val registerSymbol = panel.adapter.registerAdapterDataObserver
        val registerMethod =
            registerSymbol?.let { resolveMethod(adapter.javaClass, it) }
                ?.takeIf { m ->
                    m.parameterCount == 1 && m.parameterTypes[0].isAssignableFrom(observerCls)
                }
        if (registerMethod == null) {
            panelLog("PANEL_OBSERVER_REGISTER_UNAVAILABLE")
            return
        }
        registerMethod.isAccessible = true
        runCatching { registerMethod.invoke(adapter, observer) }
            .onFailure { panelLog("PANEL_OBSERVER_REGISTER_FAILED_" + it.message) }
    }

    private fun dataSizeLog(): Int = currentDataList()?.size ?: -1

    private fun dataHeadLog(): String = runCatching {
        currentDataList()
            ?.take(3)
            ?.joinToString(",") { row ->
                (runCatching { readLabelKey(dataClass.cast(row)) }.getOrNull() ?: "?") as String
            }
    }.getOrDefault("").orEmpty()

    /**
     * RecyclerView.Adapter 的观察者类是抽象类（非接口）时，由 SidebarHookInstaller 挂钩
     * RecyclerView.Adapter 超类链上的所有 notify* 方法转发到这里，等价于观察者回调。
     * 合并同一轮多次通知，在下一帧主线程执行 apply，并在数据变化且面板可见时统一 notify 一次。
     */
    fun onAdapterMutated(adapter: Any, source: String) {
        if (closed || adapter !== boundAdapter) return
        if (FavoriteGroupInjector.isNotifying()) return
        // 同一轮的多次通知合并为一次处理；合并状态见 logic/AllAppsMutationGate。
        if (mutationGate.offer(source)) handler.post { handlePendingMutation() }
    }

    private fun handlePendingMutation() {
        val source = mutationGate.take()
        if (closed) return
        val adapter = boundAdapter ?: return
        if (FavoriteGroupInjector.isNotifying()) return
        panelLog("PANEL_OBSERVER_HOOK_" + source + " size=" + dataSizeLog() + " head=" + dataHeadLog())
        if (dataSource.usesModuleData) {
            if (currentQuery().isEmpty()) {
                val changed =
                    runCatching { FavoriteGroupInjector.apply(adapter, context) }
                        .onFailure { panelLog("PANEL_OBSERVER_APPLY_FAILED_" + it.message) }
                        .getOrDefault(false)
                if (changed) requestNotify()
                // 系统重灌/重绑会重建标题视图，重新安排一次标题校正。
                titlesRenamed = false
                scheduleTitleRename()
            }
        } else if (currentQuery().isEmpty()) {
            if (runCatching { FavoriteGroupInjector.applyHiddenFilter(adapter, context) }.getOrDefault(false)) {
                requestNotify()
            }
        }
    }

    /** 面板内容真正进入窗口并可见后调用：补一次校验与统一 notify。 */
    fun onPanelShown() {
        if (closed) return
        val adapter = boundAdapter
        if (adapter != null && currentQuery().isEmpty()) {
            if (dataSource.usesModuleData) {
                runCatching {
                    if (FavoriteGroupInjector.applyIfStale(adapter, context)) requestNotify()
                }
            } else {
                runCatching {
                    if (FavoriteGroupInjector.applyHiddenFilter(adapter, context)) requestNotify()
                }
            }
        }
        if (dataSource.usesModuleData) {
            requestNotify()
            titlesRenamed = false
            scheduleTitleRename()
        }
    }

    private fun requestNotify() {
        if (closed) return
        // 同一轮的多次刷新请求合并为一次 notify；合并状态见 logic/AllAppsNotifyGate。
        if (notifyGate.request()) handler.post(flushNotifyRunnable)
    }

    private val flushNotifyRunnable = Runnable {
        notifyGate.beginFlush()
        flushNotify()
    }

    private fun flushNotify() {
        if (closed || !notifyGate.pending) return
        val adapter = boundAdapter ?: return
        if (!view.isAttachedToWindow || !view.isShown) return
        notifyGate.consume()
        val delivered = FavoriteGroupInjector.notifyAdapter(adapter, context)
        panelLog("PANEL_NOTIFY delivered=" + delivered + " size=" + dataSizeLog())
        if (dataSource.usesModuleData) {
            titlesRenamed = false
            scheduleTitleRename()
        }
    }

    /**
     * 分组标题：数据层的标题在某些布局里不会直接渲染（横屏尤其明显），
     * 原生两段标题文本都是「工具」，所以按**屏幕纵坐标**取前两个标题 View 改写：
     * 第一个「收藏」、第二个「最近」，第三个（原生工具组）保持「工具」。
     *
     * - 面板打开后短时重试；只找到一段时先改为「收藏」，第二段出现后再改为「最近」。
     * - 第二段完成改名后置位停止重试，避免滚动回收标题行后按新坐标重复改名。
     */
    private var titlesRenamed = false

    private fun scheduleTitleRename() {
        if (closed || titlesRenamed || !dataSource.usesModuleData) return
        listOf(0L, 120L, 400L, 900L, 1600L, 2600L).forEach { delay ->
            handler.postDelayed({ renameGroupTitles() }, delay)
        }
    }

    private fun renameGroupTitles() {
        if (closed || titlesRenamed || !dataSource.usesModuleData) return
        runCatching {
            val found = ArrayList<android.widget.TextView>()
            collectTitles(view, AllAppsGroupTitles.HOST_TITLE_LABELS, found)
            if (found.isEmpty()) return
            val location = IntArray(2)
            found.sortWith { a, b ->
                a.getLocationOnScreen(location)
                val ay = location[1]
                b.getLocationOnScreen(location)
                val by = location[1]
                if (ay != by) ay.compareTo(by) else 0
            }
            // 各段是否改写、是否停止重试的判断见 logic/AllAppsGroupTitles。
            val plan = AllAppsGroupTitles.plan(found.map { it.text?.toString() }) ?: return
            var renamed = 0
            if (plan.renameFirstToPinned) {
                found[0].text = AllAppsGroupTitles.PINNED_TITLE
                renamed++
            }
            if (plan.renameSecondToRecent) {
                found[1].text = AllAppsGroupTitles.RECENT_TITLE
                renamed++
            }
            if (plan.done) titlesRenamed = true
            if (renamed > 0) panelLog("PANEL_TITLES_RENAMED_" + renamed)
        }
    }

    private fun collectTitles(root: View, labels: Set<String>, out: MutableList<android.widget.TextView>) {
        if (root is android.widget.TextView) {
            val text = root.text?.toString()?.trim()
            if (text != null && text in labels) out.add(root)
            return
        }
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) collectTitles(root.getChildAt(i), labels, out)
        }
    }

    fun leaveSearch(): Boolean = when (searchState()) {
        true -> {
            val cancel = panel.panel.cancelSearch
            if (cancel != null) {
                val args =
                    cancel.params.map { desc ->
                        when {
                            desc == classes.allPanel -> view
                            desc == "Z" -> true
                            else -> defaultValue(desc)
                        }
                    }.toMutableList()
                runCatching { invokeSymbol(view, allClass, cancel, args) }
            }
            true
        }
        else -> false
    }

    private fun userBackgroundColor(): Int? = userPanel()?.let { user ->
        panel.userPanel.bgColorGetter?.let { getter ->
            (runCatching { invokeSymbol(user, userClass, getter) }.getOrNull() as? Number)?.toInt()
        }
    }

    fun createCard(screenWidth: Int, screenHeight: Int): FrameLayout {
        val panel = userPanel() ?: throw IllegalStateException("SIDEBAR_STYLE_NOT_READY")
        val surface = construct(cardClass) as FrameLayout
        val floatType = Float::class.javaPrimitiveType
        val booleanType = Boolean::class.javaPrimitiveType
        val intType = Int::class.javaPrimitiveType
        cardClass.getMethod("setRadius", floatType).call(surface, cardClass.getMethod("getRadius").call(panel))
        cardClass.getMethod("setWeight", floatType).call(surface, cardClass.getMethod("getWeight").call(panel))
        cardClass.getMethod("setPreventCornerOverlap", booleanType).call(surface, false)
        cardClass.getMethod("setUseCompatPadding", booleanType).call(surface, false)
        userBackgroundColor()?.let { color ->
            cardClass.getMethod("setCardBackgroundColor", intType).call(surface, color)
        }
        surface.clipToOutline = true
        surface.isForceDarkAllowed = false
        shadow?.let { implement ->
            implement.setup?.call(null, surface)
            implement.update?.call(null, surface, 1f)
        }
        val overlay = probeHostPanel(screenWidth, screenHeight)
        hostPanel = overlay
        if (overlay != null) {
            panelLog(
                "PANEL_HOST_OVERLAY_" + overlay.panelWidth + "x" + overlay.panelHeight +
                    "_AT_" + overlay.offsetLeft + "," + overlay.panelTop +
                    "_HOST_" + overlay.hostWidth + "x" + overlay.hostHeight,
            )
            // 全屏容器仍按自己的全屏坐标系摆放内层卡片：把容器按测量偏移反向平移，
            // 让内层卡片正好落在模块卡片 (0,0) 且与卡片同尺寸。
            val hostParams = FrameLayout.LayoutParams(overlay.hostWidth, overlay.hostHeight).apply {
                leftMargin = -overlay.offsetLeft
                topMargin = -overlay.offsetTop
                gravity = Gravity.TOP or Gravity.LEFT
            }
            surface.addView(view, hostParams)
        } else {
            val fill = FrameLayout.LayoutParams(-1, -1)
            surface.addView(view, fill)
        }
        card = surface
        return surface
    }

    /**
     * ColorOS 15 的 AllAppPanelView 是一层全屏覆盖容器：onMeasure 忽略父约束、按全屏尺寸
     * 测量自己，onLayout 再把内层 COUICardView 摆到按全屏算出的 (marginStart, marginTop)。
     * 直接将其放入模块卡片会按全屏坐标偏移/裁切。这里用全屏规格探测一次真实布局，
     * 若内层卡片不是铺满容器（有偏移或尺寸更小），就返回它的矩形供窗口对齐；
     * ColorOS 17 这类直接铺满容器的内容视图返回 null，保持原路径。
     */
    private fun probeHostPanel(screenWidth: Int, screenHeight: Int): AllAppsPanelGeometry.HostPanel? {
        if (!AllAppsHostPanelProbe.hasSize(screenWidth, screenHeight) || view.childCount <= 0) return null
        return try {
            val widthSpec = View.MeasureSpec.makeMeasureSpec(screenWidth, View.MeasureSpec.EXACTLY)
            val heightSpec = View.MeasureSpec.makeMeasureSpec(screenHeight, View.MeasureSpec.EXACTLY)
            view.measure(widthSpec, heightSpec)
            val hostWidth = view.measuredWidth
            val hostHeight = view.measuredHeight
            if (!AllAppsHostPanelProbe.hasSize(hostWidth, hostHeight)) return null
            view.layout(0, 0, hostWidth, hostHeight)
            val child = directPanelChild() ?: return null
            // 内层卡片不铺满全屏容器时才把它的矩形交给窗口对齐；判断见 logic/AllAppsHostPanelProbe。
            val card =
                AllAppsHostPanelProbe.innerCard(
                    hostWidth,
                    hostHeight,
                    child.left,
                    child.top,
                    child.width,
                    child.height,
                ) ?: return null
            AllAppsPanelGeometry.HostPanel(
                card.hostWidth,
                card.hostHeight,
                card.left,
                card.top,
                card.width,
                card.height,
                card.top,
            )
        } catch (failure: Exception) {
            panelLog("PANEL_HOST_PROBE_FAILED_" + failureDescription(failure))
            null
        }
    }

    private fun directPanelChild(): View? {
        val index =
            AllAppsHostPanelProbe.directChildIndex(view.childCount) { candidate ->
                cardClass.isInstance(view.getChildAt(candidate))
            } ?: return null
        return view.getChildAt(index)
    }

    /** 新加的背景 View 得先走完一次布局，厂商模糊管理器才能拿到它的窗口坐标。 */
    fun attachBlur(): Boolean {
        val surface = card ?: return false
        if (blur != null) return true
        if (blurPrepared) {
            val layer = blurView ?: return true
            if (!layer.isLaidOut || layer.isLayoutRequested ||
                layer.width != surface.width || layer.height != surface.height
            ) {
                return false
            }
            val session = sidebarBlur.attach(layer) ?: run {
                surface.removeView(layer)
                blurView = null
                return true
            }
            layer.background?.setBounds(0, 0, layer.width, layer.height)
            cardClass.getMethod("setCardBackgroundColor", Int::class.javaPrimitiveType).call(surface, 0)
            blur = session
            blurView = layer
            updateBlur(1f)
            return true
        }
        blurPrepared = true
        if (!sidebarBlur.available) return true
        val layer = View(context)
        surface.addView(layer, 0, FrameLayout.LayoutParams(-1, -1))
        blurView = layer
        return false
    }

    fun updateBlur(alpha: Float) {
        blur?.update(alpha)
        card?.let { surface -> shadow?.update?.call(null, surface, alpha) }
    }

    fun dimensions(): AllAppsPanelGeometry.Dimensions {
        val resources = context.resources
        val readDimen: (String) -> Int? = { name ->
            val id = resourceId(name, "dimen")
            if (id == null) {
                null
            } else {
                runCatching { resources.getDimensionPixelSize(id) }
                    .getOrNull()
                    ?.takeIf { it > 0 }
            }
        }
        val density = resources.displayMetrics.density
        val resolved = ColorOsPanelDimensions.resolve(readDimen, density)
        resolved.fallbacks.forEach(::panelLog)
        val hostGap =
            try {
                gap.call(null) as? Int
            } catch (failure: Exception) {
                panelLog("PANEL_GAP_CALL_FAILED_" + failureDescription(failure))
                null
            }
        val gapResolved = ColorOsPanelDimensions.resolveGap(hostGap, readDimen, density)
        gapResolved.fallback?.let(::panelLog)
        return resolved.toGeometry(gapResolved.pixels)
    }

    fun mode(): AllAppsPanelGeometry.Mode {
        // 姿态来源的优先级见 logic/AllAppsPanelPosture；Configuration 只在桌平判定不成立时读取。
        val orientation =
            lazy(LazyThreadSafetyMode.NONE) { context.resources.configuration.orientation }
        val posture =
            AllAppsPanelPosture.decide(
                tabletop = { modePredicate(isTabletop, false) },
                configurationLandscape = {
                    orientation.value == android.content.res.Configuration.ORIENTATION_LANDSCAPE
                },
                configurationPortrait = {
                    orientation.value == android.content.res.Configuration.ORIENTATION_PORTRAIT
                },
                landscape = { modePredicate(isLandscape) },
                portrait = { modePredicate(isPortrait) },
            )
        return when (posture) {
            AllAppsPanelPosture.Posture.TABLETOP -> AllAppsPanelGeometry.Mode.Tabletop
            AllAppsPanelPosture.Posture.LANDSCAPE -> AllAppsPanelGeometry.Mode.Landscape
            AllAppsPanelPosture.Posture.PORTRAIT -> AllAppsPanelGeometry.Mode.Portrait
            AllAppsPanelPosture.Posture.LARGE_PORTRAIT -> AllAppsPanelGeometry.Mode.LargePortrait
        }
    }

    private fun modePredicate(method: Method, vararg args: Any?): Boolean? =
        try {
            method.call(resource, *args) as? Boolean
        } catch (failure: Exception) {
            panelLog("PANEL_MODE_PREDICATE_FAILED_" + method.name + "_" + failureDescription(failure))
            null
        }

    fun close() {
        if (closed) return
        closed = true
        boundAdapter = null
        notifyGate.reset()
        mutationGate.reset()
        handler.removeCallbacksAndMessages(null)
        FavoriteGroupInjector.clearApplyObserver(this)
        try {
            if (loading) runCatching { stopLoading() }
        } finally {
            releaseBlurResources()
        }
    }

    private fun releaseBlurResources() {
        loading = false
        blurView?.background = null
        blurView = null
        sidebarBlur.close()
        blur = null
        card = null
    }

    @Suppress("DiscouragedApi")
    private fun resourceId(name: String, type: String): Int? =
        context.resources.getIdentifier(name, type, ColorOsSidebarTarget.PACKAGE_NAME).takeIf { it != 0 }

    private fun failureDescription(failure: Throwable): String {
        val cause = (failure as? InvocationTargetException)?.cause ?: failure
        val message = cause.message
        return cause.javaClass.simpleName + if (message.isNullOrBlank()) "" else "_" + message
    }

    private fun Method.call(target: Any?, vararg callArgs: Any?): Any? =
        try {
            invoke(target, *callArgs)
        } catch (failure: InvocationTargetException) {
            val cause = failure.cause
            if (cause is Error) throw cause
            throw failure
        }

    private fun construct(type: Class<*>): Any {
        return try {
            type.getConstructor(Context::class.java).newInstance(context)
        } catch (failure: InvocationTargetException) {
            throw failure.cause?.takeIf { it is Error } ?: failure
        }
    }

    private fun appContextFromAuto(): Context? {
        val meta = auto ?: return null
        val clsDesc = meta.appContextClass ?: return null
        val fieldName = meta.appContextField ?: return null
        val clsName = panelClassName(clsDesc) ?: return null
        val cls = runCatching { loader.loadClass(clsName) }.getOrNull() ?: return null
        val field = runCatching { cls.getDeclaredField(fieldName) }.getOrNull() ?: return null
        field.isAccessible = true
        return runCatching { field.get(null) as? Context }.getOrNull()
    }

    @Suppress("DiscouragedApi")
    private fun themedContext(): Context {
        val fromPanel = (panelMain() as? View)?.context
        val fromApp = if (fromPanel == null) appContextFromAuto() else null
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

}
