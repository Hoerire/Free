package io.github.hoerire.free.platform.coloros

import android.content.Context
import android.os.IInterface
import android.util.TypedValue
import android.view.Menu
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.core.view.isNotEmpty
import io.github.hoerire.free.apps.PanelSymbol
import io.github.hoerire.free.apps.SidebarAutoMapResult
import io.github.hoerire.free.apps.panelClassName
import io.github.hoerire.free.config.PanelDataSource
import io.github.hoerire.free.logic.AllAppsCallArguments
import io.github.hoerire.free.logic.AllAppsSearchQuery
import io.github.hoerire.free.logic.AllAppsSidebarState
import io.github.hoerire.free.logic.PanelEntryLaunchPolicy
import io.github.hoerire.free.window.AllAppsPanelGeometry
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Modifier
import java.lang.reflect.Proxy

/** 「更多」面板内容的诊断日志：只输出诊断码，受「诊断模式」开关控制。 */
internal fun panelLog(code: String) {
    io.github.hoerire.free.log.ModuleLog.debug("FFLAUNCH") { code }
}

/**
 * 「更多」面板内容的入口与编排：创建宿主内容视图，并把数据订阅、适配器维护、点击分发、关闭绑定与卡片样式
 * 分别交给协作类；本类只负责它们的创建顺序与对外的生命周期。
 *
 * 内容运行在侧边栏进程的主线程。所有协作类共用一个主线程 Handler，关闭面板时一次清除全部投递。
 * 只使用 PanelAutoMap 按结构解析出的成员句柄，不写死任何 OEM 的方法、字段与构造名。
 *
 * @param loader 侧边栏进程的 ClassLoader。
 * @param target 侧边栏视觉链路的成员绑定结果。
 * @param auto 侧边栏 APK 的结构映射。
 * @param panelDataSourceProvider 读取面板数据来源；只在创建内容时读取一次。
 */
internal class ColorOsAllAppsContent(
    private val loader: ClassLoader,
    target: ColorOsSidebarVisualTarget,
    private val auto: SidebarAutoMapResult?,
    private val panelDataSourceProvider: () -> PanelDataSource = { PanelDataSource.ModuleData },
) {
    private val state = ColorOsAllAppsContentState()

    private val access =
        ColorOsAllAppsContentAccess(
            loader,
            requireNotNull(auto?.panel) { "PANEL_AUTOMAP_UNAVAILABLE" },
            auto,
        )
    private val host = ColorOsAllAppsContentHost(access)
    /** 宿主点击回调的固定返回值（VisualTarget 解析出的 unit 字段）；代理回调一律返回它。 */
    private val nativeUnit = checkNotNull(target.unit.get(null))
    private val resource = checkNotNull(target.resource.get(null))
    private val sidebarBlur = ColorOsSidebarBlur(target.blur)
    private val shadow = target.shadow
    // 数据来源在本次面板创建时定死：面板打开期间不随设置广播来回切换数据源。
    private val dataSource: PanelDataSource = panelDataSourceProvider()

    /**
     * 是否为旧 EntryBean 布局；只按结构字段判定，不按版本号或 SDK 写死。
     * 该取值对启动路径的影响见 ColorOsAllAppsContentEntryLauncher。
     */
    private val legacyEntryLayout: Boolean =
        runCatching {
            PanelEntryLaunchPolicy.usesLegacyEntryLayout(
                access.panel.labels.entryFields,
            )
        }.getOrDefault(false)

    private val panelView = ColorOsAllAppsContentPanelView(access, host)

    // 宿主内容依赖 App 的配置与主题包装，必须使用宿主主题的 Context；取法见 ColorOsAllAppsContentPanelView。
    private val context: Context = panelView.themedContext()

    private val handler = android.os.Handler(android.os.Looper.getMainLooper())

    val view: ViewGroup = panelView.create(context)

    private val search: Any = run {
        val symbol = access.panel.panel.searchHelper ?: throw IllegalStateException("PANEL_SEARCH_HELPER_UNAVAILABLE")
        access.invokeSymbol(view, access.allClass, symbol) ?: throw IllegalStateException("PANEL_SEARCH_HELPER_NULL")
    }

    private val searchAccess = ColorOsAllAppsContentSearch(access, search, view, state)
    private val entries = ColorOsAllAppsContentEntries(access)
    private val close = ColorOsAllAppsContentClose(view, context, state)
    private val entryLauncher =
        ColorOsAllAppsContentEntryLauncher(
            access,
            host,
            entries,
            searchAccess,
            context,
            view,
            handler,
            legacyEntryLayout,
        )
    private val clicks =
        ColorOsAllAppsContentClicks(access, entries, searchAccess, close, state, context, nativeUnit, entryLauncher)
    private val adapter =
        ColorOsAllAppsContentAdapter(access, entries, searchAccess, state, context, view, handler, dataSource)
    private val card =
        ColorOsAllAppsContentCard(
            access,
            host,
            context,
            view,
            resource,
            target.landscape,
            target.portrait,
            target.hover,
            target.panelGap,
            sidebarBlur,
            shadow,
            state,
        )

    /** 宿主「全部」视图是全屏覆盖容器（ColorOS 15）时，记录其内层卡片的测量结果；否则为 null。 */
    val hostPanel: AllAppsPanelGeometry.HostPanel?
        get() = card.hostPanel

    init {
        require(ViewGroup::class.java.isAssignableFrom(access.allClass)) { "ALL_CLASS_NOT_VIEW_GROUP" }
        require(FrameLayout::class.java.isAssignableFrom(access.cardClass)) { "CARD_CLASS_NOT_FRAME_LAYOUT" }
        panelView.showAllPanel(view)
    }

    /** 宿主 getAllAppAdapter 是工厂：这里只返回视图树里实际显示的 RecyclerView 当前适配器。 */
    fun existingAdapter(): Any? = adapter.existingAdapter()

    /** 适配器是否就是当前面板视图树里实际挂载的 RecyclerView 适配器。 */
    fun isAdapterAttached(adapter: Any?): Boolean = this.adapter.isAdapterAttached(adapter)

    /** 面板内容是否就绪：内容视图非空、主面板已建立，且 resident 处理器的 Binder 仍然存活。 */
    fun ready(): Boolean {
        if (!view.isNotEmpty()) return false
        return host.isReady()
    }

    /** 宿主主面板当前状态的名字；取不到时为 null。 */
    fun nativeStateName(): String? = host.stateName()

    /** 宿主主面板视图是否已进入窗口。 */
    fun hostAttached(): Boolean = host.isAttached()

    /** 原生侧栏是否已收起。 */
    fun sidebarHidden(): Boolean = host.isSidebarHidden()

    /** 侧边栏是否在屏幕左侧。 */
    fun leftSide(): Boolean = host.isLeftSide()

    /** 开始让宿主加载数据。 */
    fun startLoading() = searchAccess.startLoading()

    /** 解除订阅后重新让宿主加载数据。 */
    fun refresh() = searchAccess.refresh()

    /** 把窗口的关闭动作接到宿主的取消入口上。 */
    fun bindClose(action: () -> Unit) = close.bind(action)

    /**
     * 绑定面板当前使用的适配器，并用代理替换它的点击回调。
     * 点击经 [onClick] 转交会话层：第一个实参为 true 表示执行第二个实参给出的动作之前必须先收起面板。
     * 回调安装在列表校正之后执行；列表校正抛出异常时回调不会安装。
     */
    fun bindAdapter(adapter: Any, onClick: (Boolean, () -> Unit) -> Unit) {
        if (state.closed) return
        this.adapter.bind(adapter)
        clicks.installClickProxy(adapter, onClick)
    }

    /** 适配器通知方法的挂钩转发入口（观察者类是抽象类时用）。 */
    fun onAdapterMutated(adapter: Any, source: String) = this.adapter.onMutated(adapter, source)

    /** 面板内容真正进入窗口并可见后调用：补一次校验与统一 notify。 */
    fun onPanelShown() = adapter.onPanelShown()

    /** 处于搜索状态时退出搜索并返回 true；不在搜索状态时返回 false。 */
    fun leaveSearch(): Boolean = searchAccess.leaveSearch()

    /** 创建面板卡片并把宿主内容视图放入其中。 */
    fun createCard(screenWidth: Int, screenHeight: Int): FrameLayout =
        card.create(screenWidth, screenHeight)

    /**
     * 让背景层就位并挂上模糊。
     * 背景层布局完成前返回 false，调用方需要再次调用；有副作用，必须排在其它首帧前置条件之后。
     */
    fun attachBlur(): Boolean = card.attachBlur()

    fun updateBlur(alpha: Float) = card.updateBlur(alpha)

    /** 读取宿主的面板尺寸资源。 */
    fun dimensions(): AllAppsPanelGeometry.Dimensions = card.dimensions()

    /** 面板的摆放姿态。 */
    fun mode(): AllAppsPanelGeometry.Mode = card.mode()

    /** 关闭面板：之后的回调与投递全部失效，并解除数据订阅、释放模糊与卡片资源；重复关闭不做处理。 */
    fun close() {
        if (state.closed) return
        state.closed = true
        adapter.unbind()
        handler.removeCallbacksAndMessages(null)
        adapter.clearApplyObserver()
        try {
            if (state.loading) runCatching { searchAccess.stopLoading() }
        } finally {
            card.release()
        }
    }
}

/**
 * 「更多」面板「关闭」动作的绑定：把窗口传入的关闭动作接到宿主的取消入口上。
 *
 * 优先接工具栏菜单的取消项，工具栏不可用时接到关闭视图；两个入口都不可用时抛出异常，
 * 由调用方结束这次原生面板，不留下一个无法关闭的面板。
 */
internal class ColorOsAllAppsContentClose(
    private val view: ViewGroup,
    private val context: Context,
    private val state: ColorOsAllAppsContentState,
) {
    /** 「关闭」动作，供快捷方式拉起后自动收起面板用。 */
    var closeAction: (() -> Unit)? = null
        private set

    /** 面板已关闭时只记录动作，不再查找宿主的取消入口。 */
    fun bind(action: () -> Unit) {
        closeAction = action
        if (state.closed) return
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
        hostResourceId(context, "all_app_toolbar", "id")?.let { view.findViewById<View>(it) }

    private fun findCloseView(): View? =
        hostResourceId(context, "close", "id")?.let { view.findViewById<View>(it) }

    /** 把关闭动作接到工具栏菜单的取消项上；菜单、取消项任一不可用时返回 false。 */
    private fun bindToolbarCancel(toolbar: View, action: () -> Unit): Boolean {
        val menu =
            try {
                toolbar.javaClass.getMethod("getMenu").invokeUnwrappingError(toolbar) as? Menu
            } catch (failure: Exception) {
                panelLog("PANEL_CLOSE_TOOLBAR_FAILED_" + failureDescription(failure))
                null
            } ?: return false
        val cancelId = hostResourceId(context, "cancel", "id")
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
}

/**
 * 列表条目的字段读取：适配器数据里的行（app label data）与行内 EntryBean 的字段访问。
 *
 * 行与 EntryBean 的字段名都取自结构解析（PanelAutoMap 的 labels 与 SidebarAutoMap 的 entryFields），
 * 按语义名（type、alias、pkg、activity 等）取值；字段缺失或读取失败时返回 null。
 */
internal class ColorOsAllAppsContentEntries(
    private val access: ColorOsAllAppsContentAccess,
) {
    private val panel get() = access.panel
    private val dataClass get() = access.dataClass

    /** 行的标签键（宿主 labels 的 key 字段）。 */
    fun labelKey(item: Any?): Any? = access.readField(item, panel.labels.keyField)

    /** 行内的 EntryBean；结构字段与 getter 都取不到时为 null。 */
    fun entryBean(item: Any?): Any? {
        if (item == null) return null
        panel.labels.entryBeanField?.let { field ->
            access.readField(item, field)?.let { return it }
        }
        panel.labels.entryBeanGetter?.let { getter ->
            runCatching { access.invokeSymbol(item, dataClass, getter) }.getOrNull()?.let { return it }
        }
        return null
    }

    /** EntryBean 按语义名取字段；结构解析没有给出该语义的字段名时为 null。 */
    fun entryField(entry: Any?, semantic: String): Any? {
        val fieldName = access.auto?.entryFields?.get(semantic) ?: return null
        return access.readNamedField(entry, fieldName)
    }

    /** 把点击类型写回 EntryBean；EntryBean 为空、宿主没有该字段或写入失败时不做处理。 */
    fun writeClickType(entry: Any?, clickType: Int) {
        if (entry == null) return
        val symbol = panel.labels.clickTypeField ?: return
        val field = access.findDeclaredField(entry.javaClass, symbol.name) ?: return
        runCatching { field.set(entry, clickType) }
    }

    /** 条目类型（EntryBean 的 type）；取不到时为 null。 */
    fun type(item: Any?): Int? =
        (entryBean(item)?.let { entryField(it, "type") } as? Number)?.toInt()

    /** 适配器的数据列表（宿主 adapter 的 data 字段）；字段缺失或读取失败时为 null。 */
    fun adapterData(adapter: Any): List<*>? =
        runCatching { access.readField(adapter, panel.adapter.dataField) as? List<*> }.getOrNull()

    /** 取 adapter 第 [index] 个条目本身。 */
    fun itemAt(adapter: Any, index: Int): Any? = adapterData(adapter)?.getOrNull(index)

    /** 取 adapter 第 [index] 个条目的 alias（重排后按 alias 回查系统列表）。 */
    fun aliasAt(adapter: Any, index: Int): String? {
        val item = itemAt(adapter, index) ?: return null
        val bean = entryBean(item) ?: return null
        return entryField(bean, "alias") as? String
    }

    /** 系统列表里的条目是否带有该 alias；条目没有 EntryBean 或读取抛出异常时为 false。 */
    fun hasAlias(data: Any?, alias: String): Boolean = try {
        val bean = entryBean(data) ?: return false
        entryField(bean, "alias") == alias
    } catch (_: Throwable) {
        false
    }
}

/**
 * 宿主面板对象的导航：从视图数据单例依次取主面板、用户面板与主面板状态。
 *
 * 每个对象都优先调用结构解析出的 getter，没有 getter 时读字段；取不到时返回 null，由调用方决定降级或输出诊断。
 */
internal class ColorOsAllAppsContentHost(
    private val access: ColorOsAllAppsContentAccess,
) {
    private val panel get() = access.panel

    /** 主面板视图（PanelMainView）；视图数据单例或主面板都取不到时为 null。 */
    fun panelMain(): Any? {
        val instance = access.viewDataHandler ?: return null
        val getter = panel.viewDataHandler.panelMainGetter
        if (getter != null) {
            return runCatching { access.invokeSymbol(instance, access.handlerClass, getter) }.getOrNull()
        }
        val field = panel.viewDataHandler.panelMainField ?: return null
        return runCatching { access.readStaticField(access.handlerClass, field) }.getOrNull()
            ?: runCatching { access.readField(instance, field) }.getOrNull()
    }

    /** 视图数据单例上的 resident 处理器；取不到时为 null。 */
    fun residentHandler(): Any? {
        val instance = access.viewDataHandler ?: return null
        val getter = panel.viewDataHandler.residentGetter
        if (getter != null) {
            return runCatching { access.invokeSymbol(instance, access.handlerClass, getter) }.getOrNull()
        }
        val field = panel.viewDataHandler.residentField ?: return null
        return runCatching { access.readStaticField(access.handlerClass, field) }.getOrNull()
            ?: runCatching { access.readField(instance, field) }.getOrNull()
    }

    /** 主面板持有的用户面板视图（UserPanelView）；主面板或其 getter 取不到时为 null。 */
    fun userPanel(): Any? {
        val main = panelMain() ?: return null
        val getter = panel.mainPanel.panelGetter ?: return null
        return runCatching { access.invokeSymbol(main, access.mainClass, getter) }.getOrNull()
    }

    /** 主面板当前的状态对象；主面板或状态 getter 取不到时为 null。 */
    fun mainState(): Any? {
        val main = panelMain() ?: return null
        val getter = panel.mainPanel.stateGetter ?: return null
        return runCatching { access.invokeSymbol(main, access.mainClass, getter) }.getOrNull()
    }

    /** 哑宿主实例上的 AllAppPanelView；字段与 getter 都取不到时为 null。 */
    fun hostAllPanel(host: Any, type: Class<*>): Any? {
        panel.construction.hostAllPanelField?.let { field ->
            access.readField(host, field)?.let { return it }
        }
        panel.construction.hostAllPanelGetter?.let { getter ->
            access.invokeSymbol(host, type, getter)?.let { return it }
        }
        return null
    }

    /** 宿主主视图在冷启动的 :ui 进程里尚未建立时，按结构解析出的重建方法让宿主自己创建。 */
    private fun ensureHostPanel(): Boolean {
        if (panelMain() != null) return userPanel() != null
        val builder = panel.viewDataHandler.panelMainBuilder
        if (builder == null) {
            panelLog("PANEL_HOST_BUILD_UNAVAILABLE")
            return false
        }
        val instance = access.viewDataHandler
        if (instance == null) {
            panelLog("PANEL_HOST_BUILD_NO_HANDLER")
            return false
        }
        val method = access.resolveMethod(access.handlerClass, builder)
        if (method == null) {
            panelLog("PANEL_HOST_BUILD_METHOD_MISSING")
            return false
        }
        val built = runCatching { access.callMethod(method, instance, emptyList()) }
            .onFailure { panelLog("PANEL_HOST_BUILD_FAILED_" + it.message) }
            .isSuccess
        val ready = panelMain() != null && userPanel() != null
        panelLog("PANEL_HOST_BUILD_" + built + "_READY_" + ready)
        return ready
    }

    /** 主面板是否可用：主面板已建立，且 resident 处理器的 Binder 仍然存活。 */
    fun isReady(): Boolean {
        if (panelMain() == null) return false
        val resident = residentHandler() as? IInterface
        return resident?.asBinder()?.isBinderAlive == true
    }

    /** 主面板当前状态的名字；状态取不到或不是枚举时为 null。 */
    fun stateName(): String? = (mainState() as? Enum<*>)?.name

    /** 主面板视图是否已进入窗口。 */
    fun isAttached(): Boolean = (panelMain() as? View)?.isAttachedToWindow == true

    /** 原生侧栏是否已收起；哪些状态算收起见 logic/AllAppsSidebarState。 */
    fun isSidebarHidden(): Boolean = AllAppsSidebarState.isHidden(stateName())

    /** 侧边栏是否在屏幕左侧；宿主没有提供判定方法或调用失败时为 false。 */
    fun isLeftSide(): Boolean {
        val main = panelMain() ?: return false
        val getter = panel.mainPanel.isLeftGetter ?: return false
        return runCatching { access.invokeSymbol(main, access.mainClass, getter) as? Boolean }.getOrNull() ?: false
    }
}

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

/**
 * 宿主搜索助手（SearchHelper）的访问：数据订阅的建立与解除、当前数据列表、搜索状态与查询词。
 *
 * 面板内容的数据由宿主加载，模块侧不自行查询应用列表，只通过结构解析出的 loadData 或 subscribe 让宿主加载，
 * 再读取宿主的 currentDataList；解除订阅后宿主不再向已关闭的面板推送数据。
 */
internal class ColorOsAllAppsContentSearch(
    private val access: ColorOsAllAppsContentAccess,
    private val search: Any,
    private val view: ViewGroup,
    private val state: ColorOsAllAppsContentState,
) {
    private val panel get() = access.panel
    private val searchClass get() = access.searchClass
    private val closed get() = state.closed

    /** 宿主的应用数据处理器；getter 与委托字段都取不到时为 null。 */
    fun appDataHandler(): Any? {
        panel.search.appDataHandlerGetter?.let { getter ->
            runCatching { access.invokeSymbol(search, searchClass, getter) }.getOrNull()?.let { return it }
        }
        val delegateField = panel.search.appDataHandlerDelegateField ?: return null
        val delegate = access.readField(search, delegateField) ?: return null
        return runCatching { access.callNoArg(delegate, "getValue") }.getOrNull()
    }

    /** 宿主当前的条目列表；读取结果不是列表时为 null。 */
    fun currentDataList(): List<*>? {
        panel.search.currentDataList?.let { symbol ->
            val value = runCatching { access.invokeSymbol(search, searchClass, symbol) }.getOrNull()
            if (value is List<*>) return value
        }
        val delegateField = panel.search.currentDataListDelegateField ?: return null
        val delegate = access.readField(search, delegateField) ?: return null
        return runCatching { access.callNoArg(delegate, "getValue") }.getOrNull() as? List<*>
    }

    /** 宿主是否处于搜索状态；getter 与字段都取不到时为 null。 */
    fun searchState(): Boolean? {
        panel.search.searchStateGetter?.let { getter ->
            val value = runCatching { access.invokeSymbol(search, searchClass, getter) }.getOrNull()
            if (value is Boolean) return value
        }
        val field = panel.search.searchStateField ?: return null
        return access.readField(search, field) as? Boolean
    }

    /**
     * 让宿主加载数据。宿主提供 loadData 时直接调用；否则订阅应用数据处理器。
     * 宿主新版内联创建路径已经自动订阅过一次，已有活跃 observer 时不重复订阅。
     */
    private fun subscribeData() {
        panel.search.loadData?.let { symbol ->
            runCatching { access.invokeSymbol(search, searchClass, symbol) }
                .onFailure { panelLog("PANEL_LOAD_FAILED_" + it.message) }
            return
        }
        val subscribe = panel.dataHandler.subscribe
        val consumerValue = runCatching { access.readField(search, panel.search.consumerField) }.getOrNull()
        val routerValue = appDataHandler()
        if (subscribe == null || consumerValue == null || routerValue == null) {
            panelLog("PANEL_SUBSCRIBE_UNAVAILABLE")
            return
        }
        val disposableField = panel.dataHandler.disposableField
        if (disposableField != null && access.readField(routerValue, disposableField) != null) {
            panelLog("PANEL_SUBSCRIBE_ALREADY_ACTIVE")
            return
        }
        val args =
            subscribe.params.mapIndexed { index, desc ->
                if (index == 0) consumerValue else defaultValue(desc)
            }.toMutableList()
        runCatching { access.invokeSymbol(routerValue, routerValue.javaClass, subscribe, args) }
            .onFailure { panelLog("PANEL_SUBSCRIBE_FAILED_" + it.message) }
    }

    /** 解除宿主的数据订阅：宿主提供 stopLoadData 时直接调用，否则释放订阅并清空宿主上的引用。 */
    fun stopLoading() {
        panel.search.stopLoadData?.let { symbol ->
            runCatching { access.invokeSymbol(search, searchClass, symbol) }
                .onFailure { panelLog("PANEL_STOP_LOAD_FAILED_" + it.message) }
            return
        }
        val router = appDataHandler() ?: return
        val disposableField = panel.dataHandler.disposableField ?: return
        val observer = access.readField(router, disposableField) ?: return
        runCatching {
            access.callNoArg(observer, "dispose")
            val observerField = access.findDeclaredField(router.javaClass, disposableField.name)
            if (observerField != null) {
                observerField.set(if (Modifier.isStatic(observerField.modifiers)) null else router, null)
            }
        }.onFailure { panelLog("PANEL_DISPOSE_FAILED_" + it.message) }
    }

    /** 开始让宿主加载数据；面板已关闭或已在加载时不重复订阅。 */
    fun startLoading() {
        if (closed) return
        if (state.loading) return
        state.loading = true
        subscribeData()
    }

    /** 解除订阅后重新让宿主加载数据；面板已关闭或尚未开始加载时不做处理。 */
    fun refresh() {
        if (closed || !state.loading) return
        stopLoading()
        subscribeData()
    }

    /** 当前搜索框里的词；面板搜索用的是系统 EditText，遍历视图树取非空输入，取值规则见 logic/AllAppsSearchQuery。 */
    fun currentQuery(): String = try {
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

    /** 处于搜索状态时调用宿主的 cancelSearch 退出搜索并返回 true；不在搜索状态时返回 false。 */
    fun leaveSearch(): Boolean = when (searchState()) {
        true -> {
            val cancel = panel.panel.cancelSearch
            if (cancel != null) {
                val args =
                    cancel.params.map { desc ->
                        when {
                            desc == access.classes.allPanel -> view
                            desc == "Z" -> true
                            else -> defaultValue(desc)
                        }
                    }.toMutableList()
                runCatching { access.invokeSymbol(view, access.allClass, cancel, args) }
            }
            true
        }
        else -> false
    }
}

/**
 * 面板会话的生命周期标志，由入口与各协作类共用。
 *
 * 关闭标志置位后，各协作类的回调、投递与宿主读取立即返回，不再改动已交给窗口释放的视图；
 * 加载标志记录宿主数据订阅是否已建立，关闭面板时据此决定是否解除订阅。
 *
 * 只在主线程读写，不做线程同步。
 */
internal class ColorOsAllAppsContentState {
    /** 面板是否已关闭。 */
    var closed: Boolean = false

    /** 宿主数据订阅是否已建立。 */
    var loading: Boolean = false
}
