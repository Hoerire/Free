package io.github.hoerire.free.platform.coloros.allapps

import android.content.Context
import android.os.IInterface
import android.util.TypedValue
import android.view.Menu
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.core.view.isNotEmpty
import io.github.hoerire.free.apps.automap.PanelSymbol
import io.github.hoerire.free.apps.automap.SidebarAutoMapResult
import io.github.hoerire.free.apps.automap.panelClassName
import io.github.hoerire.free.config.PanelDataSource
import io.github.hoerire.free.logic.sidebar.AllAppsCallArguments
import io.github.hoerire.free.logic.sidebar.AllAppsSearchQuery
import io.github.hoerire.free.logic.sidebar.AllAppsSidebarState
import io.github.hoerire.free.logic.sidebar.PanelEntryLaunchPolicy
import io.github.hoerire.free.window.radial.AllAppsPanelGeometry
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Modifier
import java.lang.reflect.Proxy
import io.github.hoerire.free.platform.coloros.sidebar.ColorOsSidebarBlur
import io.github.hoerire.free.platform.coloros.sidebar.ColorOsSidebarTarget
import io.github.hoerire.free.platform.coloros.sidebar.ColorOsSidebarVisualTarget
import io.github.hoerire.free.apps.automap.PanelAutoMapResult
import io.github.hoerire.free.apps.automap.PanelField
import io.github.hoerire.free.logic.sidebar.AllAppsClickPolicy
import io.github.hoerire.free.logic.sidebar.AllAppsEntryLaunchPolicy
import io.github.hoerire.free.logic.sidebar.AllAppsLabelKey
import java.lang.reflect.Field
import java.lang.reflect.Method
import io.github.hoerire.free.platform.coloros.sidebar.PanelFocusState
import android.os.Handler
import android.view.Gravity
import io.github.hoerire.free.logic.sidebar.AllAppsGroupTitles
import io.github.hoerire.free.logic.sidebar.AllAppsHostPanelProbe
import io.github.hoerire.free.logic.sidebar.AllAppsMutationGate
import io.github.hoerire.free.logic.sidebar.AllAppsNotifyGate
import io.github.hoerire.free.logic.sidebar.AllAppsPanelPosture
import io.github.hoerire.free.platform.coloros.sidebar.ColorOsPanelDimensions
import android.app.Service
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.os.RemoteException
import android.os.SystemClock
import android.util.Log
import io.github.hoerire.free.logic.sidebar.AllAppsEndpointAdapterSchedule
import io.github.hoerire.free.logic.sidebar.AllAppsEndpointGate
import io.github.hoerire.free.logic.sidebar.AllAppsEndpointGate.Pulse
import io.github.hoerire.free.logic.sidebar.AllAppsEndpointNativeState
import io.github.hoerire.free.logic.sidebar.AllAppsEndpointPhase
import io.github.hoerire.free.logic.sidebar.AllAppsEndpointSessionRules
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.window.radial.AllAppsActionHandoff
import io.github.hoerire.free.platform.coloros.sidebar.SidebarProtocol
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Insets
import android.graphics.PixelFormat
import android.os.UserManager
import android.provider.Settings
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import io.github.hoerire.free.config.ColorOsSystemSettings
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.runtime.ModuleEnvironmentState
import io.github.hoerire.free.window.radial.AllAppsPanelMotion
import io.github.hoerire.free.apps.automap.SidebarAutoMap
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.logic.sidebar.FavoriteGroupUsagePolicy
import io.github.hoerire.free.logic.sidebar.RecentRef
import io.github.hoerire.free.logic.sidebar.UsageCacheChoice
import io.github.hoerire.free.logic.sidebar.UsageSnapshot
import io.github.hoerire.free.logic.sidebar.UsageStatRow
import io.github.hoerire.free.runtime.OemReflection
import java.io.File
import io.github.hoerire.free.logic.sidebar.FavoriteGroupRowRules
import io.github.hoerire.free.logic.sidebar.FavoriteGroupStaleCheck
import io.github.hoerire.free.logic.sidebar.FavoriteItemSpec
import io.github.hoerire.free.logic.sidebar.PanelFavoriteEntryPolicy
import io.github.hoerire.free.logic.sidebar.FavoriteBuildVerdict
import io.github.hoerire.free.logic.sidebar.FavoriteGroupDefaultListCollector
import io.github.hoerire.free.logic.sidebar.FavoriteGroupFavoriteOrder
import io.github.hoerire.free.logic.sidebar.FavoriteGroupRecentRefs
import io.github.hoerire.free.logic.sidebar.FavoriteGroupRowCache
import io.github.hoerire.free.logic.sidebar.FavoriteGroupTitles
import io.github.hoerire.free.logic.sidebar.FavoriteOrder
import io.github.hoerire.free.logic.sidebar.FavoriteRowLine
import io.github.hoerire.free.logic.sidebar.FavoriteRowsDecode
import io.github.hoerire.free.logic.sidebar.FavoriteRowsEncoder
import org.xmlpull.v1.XmlPullParser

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

/**
 * 适配器点击回调的代理：解析被点的条目，并决定交给工具通道、宿主点击实现还是切换为普通小窗。
 *
 * 宿主把点击回调保存在适配器的字段里；这里用动态代理替换该字段，点击先经过代理再决定去向。
 * 条目是否与宿主列表对齐、是否点中当前前台应用的判断在 logic/AllAppsClickPolicy；
 * 本类只读取宿主状态并执行动作，启动条目交给 ColorOsAllAppsContentEntryLauncher。
 */
internal class ColorOsAllAppsContentClicks(
    private val access: ColorOsAllAppsContentAccess,
    private val entries: ColorOsAllAppsContentEntries,
    private val search: ColorOsAllAppsContentSearch,
    private val close: ColorOsAllAppsContentClose,
    private val state: ColorOsAllAppsContentState,
    private val context: Context,
    private val nativeUnit: Any,
    private val entryLauncher: ColorOsAllAppsContentEntryLauncher,
) {
    private val panel get() = access.panel
    private val closed get() = state.closed
    private val dataClass get() = access.dataClass

    /**
     * 用代理替换适配器上的点击回调。
     * 结构解析没有给出回调字段、字段不存在或取不到宿主的回调对象时不替换，面板保留宿主原生点击。
     */
    fun installClickProxy(adapter: Any, onClick: (Boolean, () -> Unit) -> Unit) {
        val clickFieldSymbol = panel.adapter.itemClickField
        if (clickFieldSymbol == null) {
            panelLog("PANEL_CLICK_CALLBACK_UNAVAILABLE")
            return
        }
        val clickField = access.findDeclaredField(adapter.javaClass, clickFieldSymbol.name)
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
                            handleInvoke(adapter, onClick, systemClick, invokeClick, arguments)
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

    /** 一次点击的解析与分发；[arguments] 是宿主点击回调的两个实参：行索引与点击类型。 */
    private fun handleInvoke(
        adapter: Any,
        onClick: (Boolean, () -> Unit) -> Unit,
        systemClick: Any,
        invokeClick: Method,
        arguments: Array<out Any?>?,
    ) {
        val index = arguments?.getOrNull(0) as? Int
        val clickType = arguments?.getOrNull(1) as? Int
        val alias = index?.let { entries.aliasAt(adapter, it) }
        val item = index?.let { entries.itemAt(adapter, it) }
        val list = search.currentDataList()
        // 宿主的点击实现按索引读取 currentDataList。列表被重排、或面板搜索后换成搜索结果时，
        // 这一行的索引在宿主列表里未必还是同一个对象，按索引分发会打开错误的条目
        // （例如搜索「计算器」却点开其它应用）；是否对齐的判断见 logic/AllAppsClickPolicy。
        val aligned = AllAppsClickPolicy.isRowAligned(index, item, list)
        val query = search.currentQuery()
        panelLog(
            "PANEL_CLICK index=" + index +
                " alias=" + alias +
                " aligned=" + aligned +
                " clickType=" + clickType +
                " size=" + (list?.size ?: -1) +
                " data=" + (entries.adapterData(adapter)?.size ?: -1) +
                " query=" + query,
        )
        val data =
            AllAppsClickPolicy.clickedRow(aligned, item, alias, list) { row, name ->
                entries.hasAlias(row, name)
            }
        // 工具（type=0，微信扫一扫/支付宝付款码这类）和现造的快捷方式都不在
        // 系统的应用表里，按位置分发会找不到；工具走它自己的 handle()，
        // 快捷方式按 pkg/activity 拉起。
        if (data == null || entries.type(item) == AllAppsClickPolicy.TOOL_TYPE) {
            launchUnlisted(alias, item, onClick)
            return
        }
        when {
            // 索引对不上：按“屏幕上被点的这一行”直接交给系统 handler。
            !aligned && item != null && clickType != null && dataClass.isInstance(item) ->
                launchDisplayed(item, clickType, onClick)
            aligned && clickType != null ->
                launchAligned(item, clickType, onClick, systemClick, invokeClick)
        }
    }

    /**
     * 不在系统应用表里的条目（工具与现造的快捷方式）的点击。
     * 工具（截屏、录屏这类取屏入口）与现造快捷方式都先收起面板，等窗口提交不可见帧后再执行，
     * 否则取屏工具会把手里的面板一起截进画面。
     */
    private fun launchUnlisted(alias: String?, item: Any?, onClick: (Boolean, () -> Unit) -> Unit) {
        // 「最近文件」是主面板内嵌视图，工具 handle() 不负责切换页面；
        // 先显示侧边栏主面板，再调用原生文件袋切换方法。
        if (alias?.toString() == "recent_files") {
            panelLog("PANEL_RECENT_FILES_VIA_SIDEBAR")
            onClick(false) {
                runCatching {
                    if (!entryLauncher.showMainPanel()) error("PANEL_MAIN_SHOW_UNAVAILABLE")
                    panelLog("PANEL_MAIN_SHOW_CALLED")
                    entryLauncher.scheduleRecentFilesShow()
                }.onFailure { panelLog("PANEL_MAIN_SHOW_FAILED_" + it.message) }
            }
            return
        }
        onClick(true) { entryLauncher.launchEntry(alias, item) }
    }

    /** 索引对不上时按屏幕上被点的那一行交给宿主的点击分发；分发成功后收起面板。 */
    private fun launchDisplayed(item: Any, clickType: Int, onClick: (Boolean, () -> Unit) -> Unit) {
        panelLog(
            "PANEL_LAUNCH_DISPLAYED " +
                (runCatching { entries.labelKey(item) }.getOrNull() ?: "?") +
                " type=" + entries.type(item),
        )
        onClick(entries.type(item) == AllAppsClickPolicy.TOOL_TYPE) {
            if (entryLauncher.dispatchDisplayed(item, clickType)) close.closeAction?.invoke()
        }
    }

    /**
     * 行与宿主列表对齐时的点击。
     * 点中当前前台应用时改为切换为普通小窗；否则在执行前按标签键到宿主列表里重新定位条目再启动。
     */
    private fun launchAligned(
        item: Any?,
        clickType: Int?,
        onClick: (Boolean, () -> Unit) -> Unit,
        systemClick: Any,
        invokeClick: Method,
    ) {
        val key = entries.labelKey(item)
        val entry = entries.entryBean(item)
        val type = (entries.entryField(entry, "type") as? Number)?.toInt()
        val tool = type == AllAppsClickPolicy.TOOL_TYPE
        panelLog("PANEL_LAUNCH_ALIGNED " + key + " tool=" + tool)
        // 点中当前前台应用（包名与用户都相同）时改为切换为普通小窗；判断见 logic/AllAppsClickPolicy。
        val entryKey = AllAppsLabelKey.parse(key)
        val focus = PanelFocusState
        val switchesToZoom =
            AllAppsClickPolicy.isFocusedApp(
                isTool = tool,
                entry = entryKey,
                focusedPackage = { focus.focusedPackage },
                focusedUserId = { focus.focusedUserId },
            )
        if (switchesToZoom) {
            val panelPackage = entryKey.packageName
            val panelUser = entryKey.userId
            panelLog("PANEL_SWITCH_ZOOM " + panelPackage + "#" + panelUser)
            // 切换为普通小窗由广播的接收方执行：侧边栏进程没有 GET_TASKS，查不到任务，
            // 这里只把目标包名与用户广播出去。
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
                close.closeAction?.invoke()
            }
            return
        }
        onClick(tool) { launchRelocated(entry, key, tool, type, clickType, systemClick, invokeClick) }
    }

    /**
     * 在执行前按标签键到宿主列表里重新定位条目，再启动。
     * 收起动画期间目录随时可能刷新，执行时的索引与点击时不同，沿用点击时的索引会启动错误的条目。
     */
    private fun launchRelocated(
        entry: Any?,
        key: Any?,
        isTool: Boolean,
        type: Int?,
        clickType: Int?,
        systemClick: Any,
        invokeClick: Method,
    ) {
        val latest = search.currentDataList()
        val hitIndex =
            latest?.indexOfFirst {
                it != null && dataClass.isInstance(it) && entries.labelKey(it) == key
            } ?: -1
        // 旧布局下先识别分身，再决定是否由模块侧显式拉起；判断见 logic/AllAppsEntryLaunchPolicy。
        val legacy = entryLauncher.legacyDecision(entry, isTool)
        panelLog(
            "PANEL_LAUNCH_RELOCATE hit=" + hitIndex +
                " closed=" + closed +
                " legacy=" + entryLauncher.legacyEntryLayout +
                " clone=" + legacy.clone +
                " type=" + type,
        )
        if (!closed && hitIndex >= 0) {
            // 旧布局下普通应用与快捷方式由模块侧显式拉起：宿主 PageRoutUtils 走厂商
            // 小窗入口失败后不回退 startActivity，保留宿主点击只会收起面板、应用不打开。
            // 分身保留宿主点击。
            var handled = false
            if (legacy.launchSelf) {
                handled = entryLauncher.launchBean(entry!!)
                panelLog("PANEL_LAUNCH_LEGACY_SELF ok=" + handled)
            } else if (legacy.cloneUsesHostClick) {
                panelLog("PANEL_LAUNCH_LEGACY_CLONE_SYSTEM")
            }
            if (!handled) {
                runCatching { invokeClick.invokeUnwrappingError(systemClick, hitIndex, clickType) }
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

/**
 * 条目启动：工具走宿主的工具通道，应用与快捷方式按 EntryBean 启动，显示行交给宿主的点击分发。
 *
 * 启动顺序与分身识别的判断在 logic/AllAppsEntryLaunchPolicy；本类只读取 EntryBean 字段并执行启动。
 *
 * @param legacyEntryLayout 是否为旧 EntryBean 布局：ColorOS 15（侧边栏 15.5.7）的 EntryBean 用布尔 isCloned 表示分身，
 * 没有 mutiUserId 字段。旧布局的宿主点击回调走到 PageRoutUtils.startNormalApp 后，普通应用会被送进厂商
 * zoom 入口，失败时的默认回调是空实现（不回退 startActivity），表现为点击应用只收起面板、应用不打开；
 * 因此旧布局由模块侧按 EntryBean 显式拉起，失败时再回退宿主点击。现代布局（17）保留宿主原生点击。
 */
internal class ColorOsAllAppsContentEntryLauncher(
    private val access: ColorOsAllAppsContentAccess,
    private val host: ColorOsAllAppsContentHost,
    private val entries: ColorOsAllAppsContentEntries,
    private val search: ColorOsAllAppsContentSearch,
    private val context: Context,
    private val view: ViewGroup,
    private val handler: android.os.Handler,
    val legacyEntryLayout: Boolean,
) {
    private val panel get() = access.panel
    private val classes get() = access.classes
    private val dataClass get() = access.dataClass

    /** 旧 EntryBean 布局下是否由模块侧显式拉起；判断见 logic/AllAppsEntryLaunchPolicy。 */
    fun legacyDecision(entry: Any?, isTool: Boolean): AllAppsEntryLaunchPolicy.LegacyDecision =
        AllAppsEntryLaunchPolicy.legacyDecision(
            legacyLayout = legacyEntryLayout,
            isTool = isTool,
            isCloned = { entries.entryField(entry, "isCloned") as? Boolean },
            hasEntry = entry != null,
        )

    /**
     * 直接按“屏幕上被点的那一行”分发：PanelAutoMap 解析出系统点击方法时调用它；
     * 该逻辑被内联而解析不到时，按解析出的 EntryBean 字段由模块自行启动。
     */
    fun dispatchDisplayed(item: Any?, clickType: Int?): Boolean = try {
        val data = item?.let { dataClass.cast(it) } ?: return false
        val entry = entries.entryBean(data)
        if (entry != null && clickType != null) entries.writeClickType(entry, clickType)
        panelLog("PANEL_SEARCH_ROW_DISPATCH " + (entries.labelKey(data) ?: "?"))
        val type = (entries.entryField(entry, "type") as? Number)?.toInt()
        // 旧布局下先识别分身，再决定是否由模块侧显式拉起；判断见 logic/AllAppsEntryLaunchPolicy。
        val legacy = legacyDecision(entry, isTool = type == AllAppsClickPolicy.TOOL_TYPE)
        if (legacy.launchSelf) {
            val launched = launchBean(entry!!)
            panelLog("PANEL_SEARCH_LEGACY_SELF ok=" + launched)
            if (launched) return true
        }
        val dispatch = panel.dataHandler.clickDispatch
        if (dispatch != null) {
            val router = search.appDataHandler() ?: return false
            val args =
                dispatch.params.map { desc ->
                    when {
                        desc == classes.appLabelData -> data
                        desc == "Z" -> false
                        else -> defaultValue(desc)
                    }
                }.toMutableList()
            access.invokeSymbol(router, router.javaClass, dispatch, args)
            true
        } else {
            dispatchFallback(data, entry)
        }
    } catch (_: Throwable) {
        false
    }

    /** 系统点击方法解析不到时的兜底；工具通道与 EntryBean 启动的先后见 logic/AllAppsEntryLaunchPolicy。 */
    private fun dispatchFallback(data: Any?, entry: Any?): Boolean {
        if (entry == null) return false
        val type = (entries.entryField(entry, "type") as? Number)?.toInt()
        val alias = entries.entryField(entry, "alias") as? String
        return AllAppsEntryLaunchPolicy.dispatchFallback(
            alias = alias,
            isTool = type == AllAppsClickPolicy.TOOL_TYPE,
            launchTool = { launchTool(it) },
            launchBean = { launchBean(entry) },
        )
    }

    /**
     * 工具类入口：使用 SidebarAutoMap 结构解析出的工具助手单例、按 alias 取工具方法与
     * 工具处理入口，不写死任何字段或方法名。
     */
    private fun launchTool(alias: String): Boolean = try {
        val meta = access.auto
        val helperDescriptor = meta?.toolHelperClass
        val lookupName = meta?.getToolByAlias
        val handleName = meta?.handle
        if (helperDescriptor == null || lookupName == null || handleName == null) {
            false
        } else {
            val helperClass = view.javaClass.classLoader.loadClass(panelClassName(helperDescriptor)!!)
            var helper = access.readStaticNamedField(helperClass, meta.toolSingletonField)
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
                val tool = access.callByName(helper, lookupName, listOf(alias))
                if (tool == null) {
                    panelLog("PANEL_TOOL_MISSING_" + alias)
                    false
                } else {
                    access.callByName(tool, handleName, emptyList())
                    panelLog("PANEL_TOOL_HANDLED_" + alias)
                    true
                }
            }
        }
    } catch (t: Throwable) {
        false
    }

    /**
     * 按 EntryBean 启动应用或快捷方式，依次尝试：显式组件、Intent URI、包名的系统启动入口、包名的隐式入口。
     * 前一个入口没有启动成功时才读取并尝试后一个。
     */
    fun launchBean(bean: Any): Boolean {
        val pkg = entries.entryField(bean, "pkg") as? String
        val activity = entries.entryField(bean, "activity") as? String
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
        val uri = entries.entryField(bean, "intentString") as? String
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
    fun launchEntry(alias: String?, item: Any?): Boolean =
        AllAppsEntryLaunchPolicy.launchEntry(
            alias = alias,
            onToolMissed = { panelLog("PANEL_TOOL_FALLBACK_" + (alias ?: "?")) },
            launchTool = { launchTool(it) },
            launchBean = { entries.entryBean(item)?.let { bean -> launchBean(bean) } ?: false },
        )

    /** 让宿主显示侧边栏主面板；参数个数与结构解析结果不一致或宿主对象缺失时返回 false，不调用宿主方法。 */
    fun showMainPanel(): Boolean {
        val show = panel.viewDataHandler.showPanel ?: return false
        val stateDesc = panel.viewDataHandler.stateType ?: return false
        val stateClass =
            runCatching { access.loadClass(stateDesc, "PANEL_STATE_TYPE_UNAVAILABLE") }.getOrNull() ?: return false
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
        val instance = access.viewDataHandler ?: return false
        access.callMethod(access.resolveMethod(access.handlerClass, show) ?: return false, instance, args)
        return true
    }

    /** 按 4 个递增的延迟各调用一次宿主的最近文件展示方法；单个时间点调用失败只输出诊断。 */
    fun scheduleRecentFilesShow() {
        listOf(900L, 1400L, 1900L, 2400L).forEach { delay ->
            handler.postDelayed({
                runCatching {
                    val panelMain = host.panelMain() ?: return@postDelayed
                    val getter = panel.mainPanel.panelGetter ?: return@postDelayed
                    val userPanel = access.invokeSymbol(panelMain, access.mainClass, getter) ?: return@postDelayed
                    val recent = panel.userPanel.recentFilesMethod ?: return@postDelayed
                    val args = recent.params.map { desc -> if (desc == "Z") true else defaultValue(desc) }.toMutableList()
                    access.invokeSymbol(userPanel, access.userClass, recent, args)
                    panelLog("PANEL_RECENT_FILES_SHOW_CALLED_" + delay)
                }.onFailure {
                    panelLog("PANEL_RECENT_FILES_SHOW_FAILED_" + it.message)
                }
            }, delay)
        }
    }
}

/**
 * 适配器的查找、绑定与列表内容维护。
 *
 * 宿主 getAllAppAdapter 每次调用都新建适配器，面板显示后还会再次灌入原厂数据、覆盖模块写入的顺序；
 * 因此只认视图树里实际挂载的 RecyclerView 适配器，并在绑定、数据变化与面板显示后重新校验。
 * 模块数据源下恢复收藏与最近的顺序，系统原生数据源下只按「面板过滤」剔除应用。
 * 顺序与过滤由 FavoriteGroupInjector 完成，本类只决定调用时机，并把由此产生的刷新合并为一次 notify。
 */
internal class ColorOsAllAppsContentAdapter(
    private val access: ColorOsAllAppsContentAccess,
    private val entries: ColorOsAllAppsContentEntries,
    private val search: ColorOsAllAppsContentSearch,
    private val state: ColorOsAllAppsContentState,
    private val context: Context,
    private val view: ViewGroup,
    private val handler: Handler,
    private val dataSource: PanelDataSource,
) {
    private val panel get() = access.panel
    private val closed get() = state.closed

    /** 面板当前绑定的适配器；面板关闭后为 null。 */
    private var boundAdapter: Any? = null

    /**
     * 分组标题是否已改写完成，置位后不再重试。
     * 数据层的标题在某些布局里不直接渲染（横屏尤其明显），所以按屏幕纵坐标取标题 View 改写；
     * 停止重试是因为滚动会回收标题行，按新的纵坐标再次改写会改到其它分组。
     * 改写哪一段的判断见 logic/AllAppsGroupTitles。
     */
    private var titlesRenamed = false

    /** 刷新请求与数据变化的合并状态；合并规则见 logic/AllAppsNotifyGate 与 logic/AllAppsMutationGate。 */
    private val notifyGate = AllAppsNotifyGate()
    private val mutationGate = AllAppsMutationGate()

    private val recyclerClass: Class<*>? =
        runCatching { access.loader.loadClass("androidx.recyclerview.widget.RecyclerView") }.getOrNull()
    private val recyclerAdapterGetter: Method? =
        recyclerClass?.let { runCatching { it.getMethod("getAdapter") }.getOrNull() }

    /**
     * 只认真正挂在视图树 RecyclerView 上的适配器。宿主 getAllAppAdapter 每次调用都新建一个
     * 适配器（不缓存），直接调它会把只存在于内存、未挂载的适配器当成面板数据源。
     */
    private fun attachedRecyclerAdapter(): Any? {
        val type = recyclerClass ?: return null
        val getter = recyclerAdapterGetter ?: return null
        val adapters = ArrayList<Any>()
        collectRecyclerAdapters(view, type, getter, adapters)
        if (adapters.isEmpty()) return null
        if (adapters.size == 1) return adapters[0]
        return adapters.firstOrNull { adapter -> entries.adapterData(adapter) != null } ?: adapters[0]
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

    /**
     * 适配器是否就是当前面板视图树里实际挂载的 RecyclerView 适配器。
     * RecyclerView 类型不可用时无法遍历，按已挂载处理，不因此放弃绑定。
     */
    fun isAdapterAttached(adapter: Any?): Boolean {
        if (adapter == null) return false
        val type = recyclerClass ?: return true
        val getter = recyclerAdapterGetter ?: return true
        val adapters = ArrayList<Any>()
        collectRecyclerAdapters(view, type, getter, adapters)
        return adapters.any { it === adapter }
    }

    /**
     * 绑定面板当前使用的适配器：立即校正一次列表，安装数据变化观察者，并安排几次延迟校验。
     * 每次打开面板都要重新校正一次标题（对象可能被复用）。
     */
    fun bind(adapter: Any) {
        boundAdapter = adapter
        titlesRenamed = false
        panelLog(
            "PANEL_BIND " + adapter.javaClass.simpleName +
                " count=" + runCatching { adapter.javaClass.getMethod("getItemCount").invoke(adapter) }.getOrNull() +
                " data=" + (entries.adapterData(adapter)?.size ?: -1) +
                " source=" + dataSource.name,
        )
        if (dataSource.usesModuleData) {
            // 后台算完就地回写后，由这个观察者决定是否刷新。
            FavoriteGroupInjector.bindApplyObserver(this) { changed ->
                if (!closed && changed === boundAdapter) requestNotify()
            }
            // 每次打开都强制重算：最近组要反映刚用过的应用，不能使用 15 秒内的缓存结果；
            // 先用上一份结果立即上屏，算完再原地回写新顺序。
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
        // 监听 adapter 变化，原地改写为模块顺序（系统原生数据源下补一次过滤），可见时统一 notify 一次。
        // 观察者注册失败不能中断点击代理安装，否则宿主原生点击会绕过面板关闭流程。
        runCatching { attachDataObserver(adapter) }
            .onFailure { panelLog("PANEL_OBSERVER_FAILED_" + it.message) }
        // 兜底：面板显示后系统可能再灌一次数据，在几个时间点再校验一次（内容或条目计数有差异才重写）。
        listOf(300L, 700L, 1200L, 2000L, 3000L).forEach { d ->
            handler.postDelayed({
                if (closed || adapter !== boundAdapter) return@postDelayed
                // 搜索框有内容时不重排：把收藏与最近灌回 data 会覆盖搜索结果，
                // 界面不刷新但数据已经换了，点第一行会落到收藏组里（搜「文件」点出「翻译」）。
                if (search.currentQuery().isEmpty()) {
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
                ?: runCatching { access.loader.loadClass(observerName) }.getOrNull()
                ?: return
        // RecyclerView.AdapterDataObserver 是抽象类而非接口，不能交给 Proxy；
        // 此时由 SidebarHookInstaller 挂钩 notifyDataSetChanged / notifyItemRangeInserted 转发到
        // onAdapterMutated，同时保留定时重排兜底，不抛异常打断 bindAdapter。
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
                        onMutated(adapter, "OBS_" + method.name)
                        defaultValue(method.returnType)
                    }
                }
            }
        val registerSymbol = panel.adapter.registerAdapterDataObserver
        val registerMethod =
            registerSymbol?.let { access.resolveMethod(adapter.javaClass, it) }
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

    private fun dataSizeLog(): Int = search.currentDataList()?.size ?: -1

    private fun dataHeadLog(): String = runCatching {
        search.currentDataList()
            ?.take(3)
            ?.joinToString(",") { row ->
                (runCatching { entries.labelKey(access.dataClass.cast(row)) }.getOrNull() ?: "?") as String
            }
    }.getOrDefault("").orEmpty()

    /**
     * RecyclerView.Adapter 的观察者类是抽象类（非接口）时，由 SidebarHookInstaller 挂钩
     * RecyclerView.Adapter 超类链上的所有 notify* 方法转发到这里，等价于观察者回调。
     * 合并同一轮多次通知，在下一帧主线程执行 apply，并在数据变化且面板可见时统一 notify 一次。
     */
    fun onMutated(adapter: Any, source: String) {
        if (closed || adapter !== boundAdapter) return
        if (FavoriteGroupInjector.isNotifying()) return
        if (mutationGate.offer(source)) handler.post { handlePendingMutation() }
    }

    private fun handlePendingMutation() {
        val source = mutationGate.take()
        if (closed) return
        val adapter = boundAdapter ?: return
        if (FavoriteGroupInjector.isNotifying()) return
        panelLog("PANEL_OBSERVER_HOOK_" + source + " size=" + dataSizeLog() + " head=" + dataHeadLog())
        if (dataSource.usesModuleData) {
            if (search.currentQuery().isEmpty()) {
                val changed =
                    runCatching { FavoriteGroupInjector.apply(adapter, context) }
                        .onFailure { panelLog("PANEL_OBSERVER_APPLY_FAILED_" + it.message) }
                        .getOrDefault(false)
                if (changed) requestNotify()
                // 系统重灌或重绑会重建标题视图，重新安排一次标题校正。
                titlesRenamed = false
                scheduleTitleRename()
            }
        } else if (search.currentQuery().isEmpty()) {
            if (runCatching { FavoriteGroupInjector.applyHiddenFilter(adapter, context) }.getOrDefault(false)) {
                requestNotify()
            }
        }
    }

    /** 面板内容真正进入窗口并可见后调用：补一次校验与统一 notify。 */
    fun onPanelShown() {
        if (closed) return
        val adapter = boundAdapter
        if (adapter != null && search.currentQuery().isEmpty()) {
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

    private fun scheduleTitleRename() {
        if (closed || titlesRenamed || !dataSource.usesModuleData) return
        listOf(0L, 120L, 400L, 900L, 1600L, 2600L).forEach { delay ->
            handler.postDelayed({ renameGroupTitles() }, delay)
        }
    }

    /** 按屏幕纵坐标排序各段分组标题并改写；面板打开后短时重试，直到两段标题都已到位。 */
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

    /** 面板关闭的第一步：解除适配器绑定，丢弃尚未执行的刷新与尚未处理的数据变化。 */
    fun unbind() {
        boundAdapter = null
        notifyGate.reset()
        mutationGate.reset()
    }

    /** 面板关闭时撤销回写观察者；不是当前登记的观察者时不做处理。 */
    fun clearApplyObserver() {
        FavoriteGroupInjector.clearApplyObserver(this)
    }
}

/**
 * 「更多」面板的卡片、模糊、尺寸与姿态：把宿主内容视图放进与宿主样式一致的 COUICardView，
 * 并读取窗口摆放所需的尺寸与姿态。
 *
 * 背景层加入后必须先完成一次布局才能挂上模糊：宿主模糊管理器读取的是背景层的窗口坐标。
 * 因此 [attachBlur] 在背景层布局完成前返回 false。
 */
internal class ColorOsAllAppsContentCard(
    private val access: ColorOsAllAppsContentAccess,
    private val host: ColorOsAllAppsContentHost,
    private val context: Context,
    private val view: ViewGroup,
    private val resource: Any,
    private val isLandscape: Method,
    private val isPortrait: Method,
    private val isTabletop: Method,
    private val gap: Method,
    private val sidebarBlur: ColorOsSidebarBlur,
    private val shadow: ColorOsSidebarVisualTarget.Shadow?,
    private val state: ColorOsAllAppsContentState,
) {
    private val panel get() = access.panel
    private val cardClass get() = access.cardClass

    /** 宿主「全部」视图是全屏覆盖容器（ColorOS 15）时，记录其内层卡片的测量结果；否则为 null。 */
    var hostPanel: AllAppsPanelGeometry.HostPanel? = null
        private set

    private var blur: ColorOsSidebarBlur.Session? = null
    private var blurView: View? = null
    private var blurPrepared = false
    private var card: FrameLayout? = null

    private fun userBackgroundColor(): Int? = host.userPanel()?.let { user ->
        panel.userPanel.bgColorGetter?.let { getter ->
            (runCatching { access.invokeSymbol(user, access.userClass, getter) }.getOrNull() as? Number)?.toInt()
        }
    }

    /**
     * 创建面板卡片并把宿主内容视图放入其中；卡片样式取自宿主用户面板，
     * 宿主用户面板尚未建立时抛出异常。
     */
    fun create(screenWidth: Int, screenHeight: Int): FrameLayout {
        val userPanel = host.userPanel() ?: throw IllegalStateException("SIDEBAR_STYLE_NOT_READY")
        val surface = construct(cardClass) as FrameLayout
        val floatType = Float::class.javaPrimitiveType
        val booleanType = Boolean::class.javaPrimitiveType
        val intType = Int::class.javaPrimitiveType
        cardClass.getMethod("setRadius", floatType).call(surface, cardClass.getMethod("getRadius").call(userPanel))
        cardClass.getMethod("setWeight", floatType).call(surface, cardClass.getMethod("getWeight").call(userPanel))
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
     * 直接将其放入模块卡片会按全屏坐标偏移或裁切。这里用全屏规格探测一次真实布局，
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
            val inner =
                AllAppsHostPanelProbe.innerCard(
                    hostWidth,
                    hostHeight,
                    child.left,
                    child.top,
                    child.width,
                    child.height,
                ) ?: return null
            AllAppsPanelGeometry.HostPanel(
                inner.hostWidth,
                inner.hostHeight,
                inner.left,
                inner.top,
                inner.width,
                inner.height,
                inner.top,
            )
        } catch (failure: Exception) {
            panelLog("PANEL_HOST_PROBE_FAILED_" + failureDescription(failure))
            null
        }
    }

    /** 全屏容器的直接子视图里代表内层卡片的那一个；取哪一个的判断见 logic/AllAppsHostPanelProbe。 */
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

    /** 读取宿主的面板尺寸资源；资源缺失时的回退见 ColorOsPanelDimensions。 */
    fun dimensions(): AllAppsPanelGeometry.Dimensions {
        val resources = context.resources
        val readDimen: (String) -> Int? = { name ->
            val id = hostResourceId(context, name, "dimen")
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

    /** 面板的摆放姿态；姿态来源的优先级见 logic/AllAppsPanelPosture。 */
    fun mode(): AllAppsPanelGeometry.Mode {
        // Configuration 只在桌平判定不成立时读取一次。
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

    /** 调用宿主的姿态判定方法；调用失败时输出诊断并返回 null。 */
    private fun modePredicate(method: Method, vararg args: Any?): Boolean? =
        try {
            method.call(resource, *args) as? Boolean
        } catch (failure: Exception) {
            panelLog("PANEL_MODE_PREDICATE_FAILED_" + method.name + "_" + failureDescription(failure))
            null
        }

    /** 关闭面板时释放模糊与卡片资源；加载标志一并清除，面板不再视为订阅中。 */
    fun release() {
        state.loading = false
        blurView?.background = null
        blurView = null
        sidebarBlur.close()
        blur = null
        card = null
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
}

/** 端点编排代码里对会话的简称；会话状态的定义见 ColorOsAllAppsEndpointSession。 */
private typealias Session = ColorOsAllAppsEndpointSession

/**
 * 「更多」面板的跨进程端点，也是侧边栏进程里模块面板会话的入口与编排。
 *
 * 模块进程只会发交易码：图标、条目、执行对象全部留在侧边栏进程，协议里只有字符串和数字。
 * 放行要同时满足两层约束——发送方必须是 system_server，且每次请求都带本进程 UID 和一个
 * 有效期上限；任何一层单独成立都不够。
 *
 * 本类只保留对外入口、交易码路由与会话推进（准备、开窗、提交、工具交接、终结）。
 * 适配器的定位与绑定、环境许可与生命周期监听、原生侧栏状态接入分别交给
 * ColorOsAllAppsEndpointAdapterBinding、ColorOsAllAppsEndpointEnvironment、ColorOsAllAppsEndpointNativeState；
 * 会话阶段与各处判定取自 logic/AllAppsEndpoint*。
 *
 * @param service 被模块绑定的侧边栏 Service。
 * @param loader 侧边栏进程的 ClassLoader。
 * @param configuration 本进程的配置快照来源。
 * @param visualTarget 读取侧边栏视觉链路的解析结果；只在为会话创建内容页时读取。
 * @param log 输出日志码。
 * @param auto 侧边栏 APK 的结构映射。
 */
internal class ColorOsAllAppsEndpoint(
    val service: Service,
    private val loader: ClassLoader,
    private val configuration: ProcessConfiguration,
    private val visualTarget: () -> ColorOsSidebarVisualTarget?,
    /** 异步解析尚未结束（既未成功也未确定失败）：PREPARE 可在此期间等待。 */
    private val visualTargetPending: () -> Boolean,
    private val log: (Int, String, Throwable?) -> Unit,
    private val auto: io.github.hoerire.free.apps.automap.SidebarAutoMapResult? = null,
) {
    private val main = Handler(Looper.getMainLooper())
    private val environment =
        ColorOsAllAppsEndpointEnvironment(
            service,
            configuration,
            main,
            { session },
            ::cancel,
            { action -> safely(action) },
            log,
        )
    private val channel = Messenger(Handler(Looper.getMainLooper(), ::receive))
    private val nativeState =
        ColorOsAllAppsEndpointNativeState(
            { session },
            { disposed },
            { auto?.panel?.mainPanel?.allAppsState },
            log,
            ::cancel,
        )
    private val adapterBinding =
        ColorOsAllAppsEndpointAdapterBinding(
            main,
            { session },
            { disposed },
            log,
            { action -> safely(action) },
            ::chooseEntry,
        )

    private var session: Session? = null
    private var outcome: Pair<String, Int>? = null
    private var disposed = false
    private var lastFailureAt = -LOG_INTERVAL_MS

    private val pulse = Runnable { advance() }

    val binder: IBinder get() = channel.binder

    init {
        environment.start()
        // 进程一被拉起（含手势预热）就先还原上次落盘的行结果：不读 XML、不查 UsageStats，
        // 打开面板时主线程直接上屏；下面 2s 那次仍会重算并覆盖。
        if (configuration.snapshot.panelDataSource.usesModuleData) {
            FavoriteGroupInjector.warmFromCache(service, loader)
        }
        // 首帧之前先把「收藏 + 最近」算好，否则面板会先闪一下原厂列表。
        // 延后 2s 是等工具助手与工具代理初始化完，工具类条目才不会缺。
        main.postDelayed({
            // 只有模块数据源才需要预热收藏/最近；系统原生数据源不触碰原厂列表。
            if (!disposed && configuration.snapshot.panelDataSource.usesModuleData) {
                FavoriteGroupInjector.prepareAsync(service, loader, force = true)
            }
        }, 2_000L)
    }

    fun onUnbound(id: String?) {
        // 绑定断开：还没进入 Live 的会话一律中止；已提交的由面板自己走完退场。
        val current = session ?: return
        if (current.id != id || current.phase == AllAppsEndpointPhase.Live) return
        finish(current, SidebarProtocol.ABORTED)
    }

    /**
     * 是否拦截宿主对主面板状态的写入；条件与依据见 logic/AllAppsEndpointNativeState.shouldSuppress。
     * 判定为拦截时挂钩不执行原方法，宿主的原生面板窗口保持隐藏。
     */
    fun shouldSuppressNativeState(state: String?): Boolean = nativeState.shouldSuppress(state)

    fun onNativeStateSuppressed(state: String?) = nativeState.onSuppressed(state)

    fun onNativeSidebarState(state: String?) = nativeState.onNativeState(state)

    fun onAdapterDataChanged(adapter: Any?) = adapterBinding.onAdapterDataChanged(adapter)

    fun onAdapterCreated(view: Any?, adapter: Any?) = adapterBinding.onAdapterCreated(view, adapter)

    fun dispose() {
        if (disposed) return
        disposed = true
        cancel()
        main.removeCallbacksAndMessages(null)
        environment.close()
    }

    private fun receive(incoming: Message): Boolean {
        // 版本号与发送方 UID 都不对就静默丢弃：给陌生进程回错误码等于泄露内部状态。
        val trusted = !disposed && SidebarProtocol.isTrustedPeer(incoming.sendingUid, Process.SYSTEM_UID, incoming.arg1)
        if (!trusted) return true
        safely { route(incoming) }
        return true
    }

    private fun route(message: Message) {
        val data = message.peekData() ?: return
        val id = data.getString(SidebarProtocol.REQUEST_ID) ?: return
        if (!SidebarProtocol.isValidRequestId(id)) return
        if (data.getInt(SidebarProtocol.TARGET_UID, -1) != Process.myUid()) return
        val reply = message.replyTo ?: return
        when (message.what) {
            SidebarProtocol.BACKDROP_HIDDEN -> return releaseBackdrop(id, reply)
            SidebarProtocol.CANCEL -> if (abortMatching(id, reply)) return
        }
        // binder 重试会使同一条消息重复到达：已有结果则原样重放，不得再推进会话。
        outcome?.takeIf { it.first == id }?.let { cached ->
            send(reply, id, cached.second)
            return
        }
        if (message.what == SidebarProtocol.PREPARE) {
            prepare(id, data.getLong(SidebarProtocol.DEADLINE), reply)
            return
        }
        val current = matching(id, reply) ?: return
        when (message.what) {
            SidebarProtocol.OPEN -> open(current, data.getLong(SidebarProtocol.DEADLINE))
            SidebarProtocol.CONFIRM -> confirm(current)
            else -> Unit
        }
    }

    private fun releaseBackdrop(id: String, reply: Messenger) {
        // system_server 已把面板背景收掉：这时才轮到真正的动作；
        // 会话已换人（迟到回执）就什么都不做。
        val current = matching(id, reply) ?: return
        val pending = current.deferredTool ?: return
        current.deferredTool = null
        main.removeCallbacks(current.toolWatchdog)
        if (environment.allowed()) pending() else cancel()
    }

    private fun abortMatching(id: String, reply: Messenger): Boolean {
        val current = matching(id, reply) ?: return false
        finish(current, SidebarProtocol.CLEANED)
        return true
    }

    private fun matching(id: String, reply: Messenger): Session? =
        session?.takeIf { it.id == id && it.reply.binder == reply.binder }

    private fun open(current: Session, deadline: Long) {
        if (current.phase != AllAppsEndpointPhase.Loaded) return
        val timestamp = SystemClock.uptimeMillis()
        val content = current.content
        // 四项都是前置条件：会话自己的期限、调用方给的期限、环境许可、原生侧栏确实已收起。
        val usable =
            AllAppsEndpointGate.canOpen(
                sessionDeadline = current.deadline,
                now = timestamp,
                requestDeadlineValid = {
                    SidebarProtocol.isValidDeadline(deadline, timestamp, SidebarProtocol.OPEN_TIMEOUT_MS)
                },
                environmentAllowed = environment::allowed,
                sidebarHidden = { content?.sidebarHidden() == true },
            )
        if (!usable) {
            finish(current, SidebarProtocol.CLEANED)
            return
        }
        current.deadline = deadline
        current.phase = AllAppsEndpointPhase.Revealing
        if (content == null) return
        val window = buildWindow(current, content)
        current.window = window
        window.show()
        schedule()
    }

    private fun buildWindow(current: Session, content: ColorOsAllAppsContent): ColorOsAllAppsWindow =
        ColorOsAllAppsWindow(
            service,
            content,
            onShown = { onWindowShown(current) },
            onClosed = { onWindowClosed(current) },
            onExitStarted = { onExitStarted(current) },
            beforeTool = { execute -> deferTool(current, execute) },
            onFailure = ::reportFailure,
        )

    private fun onWindowShown(current: Session) {
        // 入场动画走完才算 SHOWN；期间会话可能已被取消，用对象身份挡住迟到回调。
        if (session !== current || current.phase != AllAppsEndpointPhase.Revealing) return
        adapterBinding.bindOnWindowShown(current)
        current.phase = AllAppsEndpointPhase.OnScreen
        send(current.reply, current.id, SidebarProtocol.SHOWN)
    }

    private fun onWindowClosed(current: Session) {
        val live = current.phase == AllAppsEndpointPhase.Live
        val terminal =
            if (AllAppsEndpointSessionRules.closesAsAborted(live, current.exitStarted)) SidebarProtocol.ABORTED
            else SidebarProtocol.CLEANED
        finish(current, terminal)
    }

    private fun onExitStarted(current: Session) {
        current.exitStarted = true
        send(current.reply, current.id, SidebarProtocol.EXIT_STARTED)
    }

    private fun deferTool(current: Session, execute: () -> Unit) {
        // 取屏类工具必须等面板不可见：先请 system_server 收背景，回执到了再放行动作。
        if (session !== current) return
        current.deferredTool = execute
        main.postDelayed(current.toolWatchdog, SidebarProtocol.CLEANUP_TIMEOUT_MS)
        send(current.reply, current.id, SidebarProtocol.HIDE_BACKDROP)
    }

    private fun confirm(current: Session) {
        if (current.phase != AllAppsEndpointPhase.OnScreen) return
        val live =
            AllAppsEndpointGate.canCommit(
                sessionDeadline = current.deadline,
                now = SystemClock.uptimeMillis(),
                environmentAllowed = environment::allowed,
                windowShown = { current.window?.isShown() == true },
            )
        if (!live) {
            finish(current, SidebarProtocol.CLEANED)
            return
        }
        current.phase = AllAppsEndpointPhase.Live
        main.removeCallbacks(pulse)
        outcome = current.id to SidebarProtocol.COMMITTED
        send(current.reply, current.id, SidebarProtocol.COMMITTED)
    }

    private fun chooseEntry(current: Session, tool: Boolean, execute: () -> Unit) {
        if (session !== current || current.phase != AllAppsEndpointPhase.Live) return
        if (!environment.allowed()) return
        val window = current.window ?: return
        if (!window.isShown()) return
        // 一次选择只允许执行一次：取屏类工具等隐藏，普通应用立即执行。
        when (current.handoff.select(tool)) {
            AllAppsActionHandoff.Action.Ignore -> Unit
            AllAppsActionHandoff.Action.ExecuteNow -> {
                execute()
                if (session === current) window.beginItemClick()
            }
            AllAppsActionHandoff.Action.ExecuteWhenHidden -> window.beginItemClick {
                if (session === current && environment.allowed() && current.handoff.hidden()) execute()
            }
        }
    }

    private fun prepare(id: String, deadline: Long, reply: Messenger) {
        if (!environment.allowed()) return reject(reply, id)
        val now = SystemClock.uptimeMillis()
        if (!SidebarProtocol.isValidDeadline(deadline, now, SidebarProtocol.PREPARE_TIMEOUT_MS)) {
            return reject(reply, id)
        }
        session?.let { existing ->
            if (existing.id == id) return
            // 上一轮超时的 Loading 会话（同一时间只允许一个）：先向旧调用方回 CLEANED，
            // 再接受新请求，避免迟到会话把下一次触发直接拒成 Abandoned。
            val stale = AllAppsEndpointSessionRules.isStale(existing.phase, now, existing.deadline)
            if (!stale) return reject(reply, id)
            finish(existing, SidebarProtocol.CLEANED)
        }
        // 视觉目标缺失时不在这里立刻回退：侧栏进程冷启动时视觉/模糊链路由后台异步解析，
        // 在 Loading 阶段由 promote() 在期限内轮询等待（就绪就走原生窗口，确定不可用再
        // CLEANED 回退），避免首次或偶发失败导致面板在原生与自绘之间来回切换。
        val next = Session(id, deadline, reply, main, ::abandon, ::retryBind)
        session = next
        arm(next)
        advance()
    }

    private fun reject(reply: Messenger, id: String) {
        send(reply, id, SidebarProtocol.ABORTED)
    }

    /** 看门狗超时或调用方进程死亡：本会话仍是当前会话时才中止。 */
    private fun abandon(current: Session) {
        if (session === current) cancel()
    }

    private fun retryBind(current: Session) {
        adapterBinding.bindFallback(current)
    }

    private fun arm(next: Session) {
        // 死亡通知先挂：模块进程被杀时面板不能留在屏幕上。
        next.reply.binder.linkToDeath(next.death, 0)
        next.deathHooked = true
        environment.arm()
    }

    private fun advance(): Unit = safely {
        main.removeCallbacks(pulse)
        val current = session ?: return@safely
        when (
            AllAppsEndpointGate.pulse(
                environmentAllowed = environment::allowed,
                live = { current.phase == AllAppsEndpointPhase.Live },
                expired = { SystemClock.uptimeMillis() >= current.deadline },
            )
        ) {
            Pulse.Abort -> finish(current, SidebarProtocol.ABORTED)
            Pulse.Hold -> Unit
            Pulse.Clean -> finish(current, SidebarProtocol.CLEANED)
            Pulse.Promote -> {
                promote(current)
                schedule()
            }
        }
    }

    /** 内容加载完成后把会话推到 Loaded 并回 READY；此时原生侧栏必须已经收起。 */
    private fun promote(current: Session) {
        if (current.phase != AllAppsEndpointPhase.Loading) return
        if (current.content == null) {
            val target = visualTarget()
            if (target == null) {
                // 解析仍未结束：保持 Loading，由 advance() 的脉冲继续轮询到期限；
                // 已确定不可用则回 CLEANED（客户端走内建面板兜底）。
                if (!visualTargetPending()) {
                    log(Log.WARN, "ALL_APPS_VISUAL_TARGET_UNAVAILABLE", null)
                    finish(current, SidebarProtocol.CLEANED)
                } else if (!current.waitedTargetLogged) {
                    current.waitedTargetLogged = true
                    log(Log.INFO, "ALL_APPS_WAIT_VISUAL_TARGET", null)
                }
                return
            }
            val created = ColorOsAllAppsContent(
                loader,
                target,
                auto,
                { configuration.snapshot.panelDataSource },
            )
            current.content = created
            created.existingAdapter()?.let { adapterBinding.bindAdapter(current, it) }
            if (current.boundAdapter == null) adapterBinding.bindFallback(current)
        }
        val content = current.content ?: return
        if (!content.ready()) return
        if (!content.sidebarHidden()) {
            // 侧栏可能正在收起/转场：只记录状态变化并在本次期限内继续等待，不在一帧上
            // 立刻判失败（时序抖动会让面板退回自绘、下次又走原生，形成来回切换）。
            val mainState = content.nativeStateName()
            val state = mainState ?: "UNSET"
            if (current.lastSidebarState != state) {
                current.lastSidebarState = state
                log(
                    Log.INFO,
                    AllAppsEndpointSessionRules.sidebarPendingCode(mainState, auto?.panel?.mainPanel?.allAppsState),
                    null,
                )
            }
            return
        }
        content.startLoading()
        current.phase = AllAppsEndpointPhase.Loaded
        send(current.reply, current.id, SidebarProtocol.READY)
    }

    private fun schedule() {
        main.removeCallbacks(pulse)
        // 32ms ≈ 两帧：轮询等内容加载就绪，比一次长延迟更跟手，也不会把主线程压满。
        if (session != null) main.postDelayed(pulse, 32L)
    }

    private fun cancel() {
        session?.let { finish(it, SidebarProtocol.ABORTED) }
    }

    private fun finish(current: Session, result: Int) {
        if (session !== current) return
        session = null
        current.handoff.cancel()
        current.deferredTool = null
        main.removeCallbacks(current.toolWatchdog)
        main.removeCallbacks(current.bindRetry)
        main.removeCallbacks(pulse)
        environment.discardRelist()
        var clean = true
        fun attempt(action: () -> Unit) {
            try {
                action()
            } catch (caught: Exception) {
                clean = false
                reportFailure(caught)
            }
        }
        attempt { current.window?.dispose() ?: current.content?.close() }
        if (current.deathHooked) attempt { current.reply.binder.unlinkToDeath(current.death, 0) }
        if (!environment.release(::reportFailure)) clean = false
        // 已经发过 EXIT_STARTED 就不能再报「已清理」，否则调用方会以为面板根本没显示过；
        // 清理过程中有异常也一样按中止处理。
        val terminal =
            if (AllAppsEndpointSessionRules.keepsResult(
                    clean = clean,
                    exitStarted = current.exitStarted,
                    requestedCleaned = result == SidebarProtocol.CLEANED,
                )
            ) {
                result
            } else {
                SidebarProtocol.ABORTED
            }
        outcome = current.id to terminal
        send(current.reply, current.id, terminal)
    }

    private fun send(reply: Messenger, id: String, what: Int) {
        val message = SidebarProtocol.message(what, id, 0, Process.myUid())
        try {
            reply.send(message)
        } catch (caught: RemoteException) {
            reportFailure(caught)
            val stale = session?.id == id
            if (stale) cancel()
        }
    }

    private inline fun safely(action: () -> Unit) {
        try {
            action()
        } catch (caught: Exception) {
            val current = session
            reportFailure(caught)
            if (current != null) finish(current, SidebarProtocol.CLEANED)
        }
    }

    private fun reportFailure(exception: Exception) {
        // 面板会在一帧内连环失败（模糊/反射都可能抛），5 秒内只留一条日志。
        val timestamp = SystemClock.uptimeMillis()
        if (timestamp - lastFailureAt < LOG_INTERVAL_MS) return
        lastFailureAt = timestamp
        log(Log.WARN, "ALL_APPS_SESSION_FAILED", exception)
    }

    private companion object {
        const val LOG_INTERVAL_MS = 5_000L
    }
}

/**
 * 更多面板适配器的定位与绑定：把会话的内容页接到宿主面板 RecyclerView 实际挂载的适配器上。
 *
 * 宿主 getAllAppAdapter 是每次新建适配器的工厂，只有面板视图树里实际挂载的那一个值得绑定。
 * 会话的内容页创建、宿主创建适配器、面板窗口首帧三个时机先后不定，因此每个时机都重新核对实际挂载的适配器；
 * 适配器的创建晚于内容页就绪而错过创建通知时，按 logic/AllAppsEndpointAdapterSchedule 的间隔轮询补绑。
 *
 * 只在主线程执行；数据变化通知来自其它线程时投递到主线程。
 *
 * @param main 侧边栏进程的主线程 Handler。
 * @param session 读取当前会话；每次调用都取最新值。
 * @param disposed 端点是否已释放。
 * @param log 输出日志码。
 * @param safely 执行一个动作，抛出异常时记录日志并清理当前会话。
 * @param onEntryChosen 面板条目被点中后的处理；第一个实参为 true 表示执行第二个实参给出的动作之前必须先让面板不可见。
 */
internal class ColorOsAllAppsEndpointAdapterBinding(
    private val main: Handler,
    private val session: () -> ColorOsAllAppsEndpointSession?,
    private val disposed: () -> Boolean,
    private val log: (Int, String, Throwable?) -> Unit,
    private val safely: (() -> Unit) -> Unit,
    private val onEntryChosen: (ColorOsAllAppsEndpointSession, Boolean, () -> Unit) -> Unit,
) {
    /** 适配器通知方法的挂钩转发入口（观察者类是抽象类时用）。 */
    fun onAdapterDataChanged(adapter: Any?) {
        if (disposed() || adapter == null) return
        val current = session()
        val content = current?.content
        if (current == null || content == null) return
        val action = {
            safely {
                if (session() === current) content.onAdapterMutated(adapter, AllAppsMutationGate.DEFAULT_SOURCE)
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) action() else main.post(action)
    }

    /** 宿主创建适配器之后调用：确认它是面板视图树里挂载的适配器后再绑定。 */
    fun onAdapterCreated(view: Any?, adapter: Any?) {
        val current = session() ?: return
        if (adapter == null || current.content?.view !== view) return
        val content = current.content ?: return
        // 宿主 getAllAppAdapter 是每次新建适配器的工厂：等调用方同步 setAdapter 后，
        // 再确认它确实是面板 RecyclerView 上挂载的适配器，避免绑定到未显示的临时实例。
        main.post {
            if (session() !== current) return@post
            if (current.boundAdapter === adapter) return@post
            if (!content.isAdapterAttached(adapter)) return@post
            bindAdapter(current, adapter)
        }
    }

    /** 把适配器绑定到会话的内容页，条目点击经 [onEntryChosen] 转交会话。 */
    fun bindAdapter(current: ColorOsAllAppsEndpointSession, adapter: Any) {
        if (session() !== current || current.boundAdapter === adapter) return
        val content = current.content ?: return
        current.boundAdapter = adapter
        main.removeCallbacks(current.bindRetry)
        content.bindAdapter(adapter) { tool, execute ->
            safely { onEntryChosen(current, tool, execute) }
        }
    }

    /** 面板窗口真正显示后调用：以面板视图树里实际挂载的 RecyclerView 适配器为准再核对、绑定一次，
     * 确保 :ui 冷启动、重启或宿主重建适配器后的会话都绑定到可见适配器。 */
    fun bindOnWindowShown(current: ColorOsAllAppsEndpointSession) {
        val content = current.content
        val attached = runCatching { content?.existingAdapter() }.getOrNull()
        if (attached != null && attached !== current.boundAdapter) {
            bindAdapter(current, attached)
        }
        if (current.boundAdapter == null) {
            bindExistingAdapter(current)
            if (current.boundAdapter == null) {
                current.bindAttempt = 0
                main.postDelayed(current.bindRetry, SHOWN_BIND_RETRY_DELAY_MS)
            }
        } else {
            content?.onPanelShown()
        }
    }

    /** 主动通过 AllAppPanelView 的 adapter getter 取已存在的 adapter（含 :ui 进程重启后的会话）。 */
    private fun bindExistingAdapter(current: ColorOsAllAppsEndpointSession) {
        if (session() !== current || current.boundAdapter != null) return
        val content = current.content ?: return
        val adapter = runCatching { content.existingAdapter() }.getOrNull()
        if (adapter != null) bindAdapter(current, adapter)
    }

    /** 适配器创建可能晚于 prepare 且错过 hook：按递增间隔轮询 existingAdapter，直到绑定成功或次数用尽。 */
    fun bindFallback(current: ColorOsAllAppsEndpointSession) {
        if (session() !== current) return
        bindExistingAdapter(current)
        if (current.boundAdapter != null) return
        val attempt = current.bindAttempt
        val delayMs = AllAppsEndpointAdapterSchedule.fallbackDelayMs(attempt)
        if (delayMs == null) {
            log(
                Log.WARN,
                "ALL_APPS_BIND_FALLBACK_EXHAUSTED_PHASE_" + current.phase.name,
                null,
            )
            return
        }
        current.bindAttempt = attempt + 1
        main.postDelayed(current.bindRetry, delayMs)
    }

    private companion object {
        /** 窗口显示后仍未绑定适配器时，第一次补绑轮询的等待间隔。 */
        const val SHOWN_BIND_RETRY_DELAY_MS = 150L
    }
}

/**
 * 宿主原生侧栏状态变化的接入：判定是否拦截宿主对主面板状态的写入，并在原生面板确实显示时中止模块会话。
 *
 * 拦截与中止的条件、日志码的组成见 logic/AllAppsEndpointNativeState；本类只读取当前会话与主面板状态并输出日志。
 * 同一个状态名连续到达时只输出一次日志。
 *
 * @param session 读取当前会话；每次调用都取最新值。
 * @param disposed 端点是否已释放。
 * @param expectedState 读取结构解析给出的全部应用面板状态名。
 * @param log 输出日志码。
 * @param cancel 中止当前会话。
 */
internal class ColorOsAllAppsEndpointNativeState(
    private val session: () -> ColorOsAllAppsEndpointSession?,
    private val disposed: () -> Boolean,
    private val expectedState: () -> String?,
    private val log: (Int, String, Throwable?) -> Unit,
    private val cancel: () -> Unit,
) {
    private var lastNativeState: String? = null

    /** 是否拦截宿主对主面板状态的写入。 */
    fun shouldSuppress(state: String?): Boolean =
        AllAppsEndpointNativeState.shouldSuppress(
            state = state,
            sessionActive = !disposed() && session() != null,
            expected = expectedState,
        )

    /** 主面板状态的写入被拦截之后调用。 */
    fun onSuppressed(state: String?) {
        val current = session() ?: return
        log(
            Log.INFO,
            AllAppsEndpointNativeState.suppressedCode(state, current.phase, current.content?.nativeStateName()),
            null,
        )
    }

    /** 宿主主面板状态写入完成之后调用。 */
    fun onNativeState(state: String?) {
        val current = session()
        val expected = expectedState()
        val mainState = current?.content?.nativeStateName()
        val hostAttached = current?.content?.hostAttached() == true
        if (state != lastNativeState) {
            lastNativeState = state
            log(
                Log.INFO,
                AllAppsEndpointNativeState.observedCode(state, current?.phase, mainState, expected, hostAttached),
                null,
            )
        }
        if (current == null || state == null) return
        // 浮标显示：原生侧栏处于收起态。
        // 仍在等待能力/视图就绪（Loading）时，状态变化可能只是侧栏收起/转场的中间态：
        // 只记录，交给会话推进在期限内等待回到 FLOAT_BAR_SHOWING，不立刻中止会话。
        if (!AllAppsEndpointNativeState.cancelsSession(state, current.phase)) return
        // allAppsState 已在 hook 层被拦截（shouldSuppressNativeState）；仍到这里说明原生窗口真的
        // 显示了全部应用面板，不能当成隐藏态放行，也不让两套面板并存。
        log(
            Log.WARN,
            AllAppsEndpointNativeState.cancelCode(state, current.phase, mainState, expected, hostAttached),
            null,
        )
        cancel()
    }
}

/**
 * 更多面板的一次会话：从 PREPARE 被接受到终结之间，端点读写的全部状态。
 *
 * 只在主线程读写。会话里的延时动作与死亡通知都先确认「本会话仍是当前会话」才生效，
 * 迟到的看门狗或死亡通知因此不会中止之后的新会话。
 *
 * @param id 请求 id，回复时原样带回。
 * @param deadline 会话的期限（uptime 毫秒）；OPEN 时改为 OPEN 请求给出的期限。
 * @param reply 调用方的回复通道。
 * @param main 侧边栏进程的主线程 Handler；调用方的死亡通知在 Binder 线程到达，经它投递到主线程。
 * @param onAbandoned 本会话仍是当前会话时中止它；看门狗超时与调用方进程死亡时调用。
 * @param onBindRetry 为本会话再轮询一次已挂载的适配器。
 */
internal class ColorOsAllAppsEndpointSession(
    val id: String,
    var deadline: Long,
    val reply: Messenger,
    main: Handler,
    onAbandoned: (ColorOsAllAppsEndpointSession) -> Unit,
    onBindRetry: (ColorOsAllAppsEndpointSession) -> Unit,
) {
    var phase = AllAppsEndpointPhase.Loading
    var exitStarted = false

    /** 等面板背景收掉之后才执行的动作。 */
    var deferredTool: (() -> Unit)? = null

    /** 等待面板背景收掉的超时看门狗。 */
    val toolWatchdog = Runnable { onAbandoned(this) }

    /** 面板里的一次选择只允许执行一次的状态机。 */
    val handoff = AllAppsActionHandoff()

    var content: ColorOsAllAppsContent? = null

    /** 已绑定到内容页的宿主适配器。 */
    var boundAdapter: Any? = null

    var window: ColorOsAllAppsWindow? = null

    /** 已挂上调用方的死亡通知；终结时需要成对解除。 */
    var deathHooked = false

    /** 已安排的适配器补绑轮询次数。 */
    var bindAttempt = 0

    /** 是否已输出过等待视觉目标的日志；每次会话只输出一条。 */
    var waitedTargetLogged = false

    /** 上次记录的主面板状态名；状态变化时才输出日志。 */
    var lastSidebarState: String? = null

    val bindRetry = Runnable { onBindRetry(this) }

    /** 调用方进程的死亡通知；经主线程 Handler 投递后再中止会话。 */
    val death = IBinder.DeathRecipient { main.post { onAbandoned(this) } }
}

/**
 * 「全部应用」面板的独立窗口：只承载本次新建的内容，不挂接侧栏父视图，也不碰它的状态机。
 *
 * 生命周期收在 [Stage] 一个变量里：拆成 attached/closed/exiting/entering 四个布尔的话，
 * 组合出来的一半是非法状态（例如「已经销毁但仍在场」），只能靠调用顺序保证不自相矛盾；
 * 单一变量下每一步只允许一条转移边，动画期间也只有一个读者。
 */
internal class ColorOsAllAppsWindow(
    private val context: Context,
    val content: ColorOsAllAppsContent,
    private val onShown: () -> Unit,
    private val onClosed: () -> Unit,
    private val onExitStarted: () -> Unit,
    private val beforeTool: (() -> Unit) -> Unit,
    private val onFailure: (Exception) -> Unit,
) {
    /** Pending=已创建、首帧未提交；Entering/Open=入场中/已就位；Leaving=退场中；Disposed=已销毁。 */
    private enum class Stage { Pending, Entering, Open, Leaving, Disposed }

    private val windowManager = context.getSystemService(WindowManager::class.java)
    private val reservedInsets = WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
    private val initialMetrics = windowManager.currentWindowMetrics
    private val initialSafe = initialMetrics.windowInsets.getInsets(reservedInsets)
    private val panel = content.createCard(initialMetrics.bounds.width(), initialMetrics.bounds.height())
    private val panelSize = content.dimensions()
    private val layoutMode = content.mode()
    private val startsOnLeft = content.leftSide()

    private var stage = Stage.Pending
    private var added = false
    private var announced = false
    private var queuedAction: (() -> Unit)? = null
    private var animationClock = 0L
    private var durationScale = 1f
    private var hostInsets: WindowInsets? = null
    private var backDispatcher: OnBackInvokedDispatcher? = null

    private val backCallback = OnBackInvokedCallback { navigateBack() }
    private val frameJob = Runnable { renderFrame() }
    private val idleJob = Runnable { dismiss() }
    private val firstFrameProbe = ViewTreeObserver.OnPreDrawListener { settleFirstFrame() }

    private val root = object : FrameLayout(context) {
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            // 入场/退场期间一律丢弃触摸：此时面板的可见位置与命中区不一致。
            if (stage != Stage.Open) return true
            resetTimeout()
            return super.dispatchTouchEvent(event)
        }

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(event)
            if (event.action == KeyEvent.ACTION_UP) navigateBack()
            return true
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            // 优先走 Android 13 的返回回调；拿不到的分发器说明该系统版本只能靠按键事件。
            findOnBackInvokedDispatcher()?.let { dispatcher ->
                dispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, backCallback)
                backDispatcher = dispatcher
            }
        }

        override fun onDetachedFromWindow() {
            backDispatcher?.unregisterOnBackInvokedCallback(backCallback)
            backDispatcher = null
            super.onDetachedFromWindow()
            // 被系统以外的路径摘掉（例如窗口管理器回收）时也要把内容与回调收干净。
            if (stage != Stage.Disposed) dispose()
        }

        override fun onSizeChanged(width: Int, height: Int, previousWidth: Int, previousHeight: Int) {
            super.onSizeChanged(width, height, previousWidth, previousHeight)
            placePanel()
        }
    }

    init {
        root.setBackgroundColor(0)
        root.isFocusableInTouchMode = true
        root.clipChildren = false
        // 首帧提交前内容整体不可见：等布局稳定、模糊层就位后再由 settleFirstFrame 决定何时上屏。
        panel.alpha = 0f
        panel.visibility = View.INVISIBLE
        panel.isClickable = true
        content.view.alpha = 0f
        attachPanel(initialMetrics.bounds.width(), initialMetrics.bounds.height(), initialSafe)
        root.setOnClickListener { dismiss() }
        root.setOnApplyWindowInsetsListener { _, current ->
            hostInsets = current
            placePanel()
            current
        }
        content.bindClose { dismiss() }
    }

    @SuppressLint("RtlHardcoded")
    private fun attachPanel(screenWidth: Int, screenHeight: Int, safe: Insets) {
        val bounds = panelBounds(screenWidth, screenHeight, safe.left, safe.top, safe.right, safe.bottom)
        // 几何结果以显示左上角为原点；RTL 只影响文本方向，不镜像窗口的物理位置。
        val layout = FrameLayout.LayoutParams(bounds.width, bounds.height).apply {
            leftMargin = bounds.left
            topMargin = bounds.top
            gravity = Gravity.TOP or Gravity.LEFT
        }
        root.addView(panel, layout)
    }

    private fun overlayParams(): WindowManager.LayoutParams = WindowManager.LayoutParams(
        -1, -1, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
        setFitInsetsTypes(0)
        title = WINDOW_TITLE
    }

    fun show() {
        check(!added && stage != Stage.Disposed)
        windowManager.addView(root, overlayParams())
        added = true
        root.viewTreeObserver.addOnPreDrawListener(firstFrameProbe)
        root.requestApplyInsets()
        root.requestFocus()
    }

    private fun settleFirstFrame(): Boolean {
        // 首帧只提交一次；已提交（或已销毁）的重复回调直接放行，不再干涉绘制。
        if (stage != Stage.Pending) return true
        return try {
            if (!layoutSettled()) return false
            centerPivot()
            val start = AllAppsPanelMotion.enter(0f)
            panel.scaleX = start.scale
            panel.scaleY = start.scale
            // 底板和内容共用同一条 alpha：底板若恒为 1f，30% 宽的卡片会先露出一条白。
            panel.alpha = start.alpha
            content.view.alpha = start.alpha
            panel.visibility = View.VISIBLE
            stage = Stage.Entering
            root.viewTreeObserver.removeOnPreDrawListener(firstFrameProbe)
            startAnimation()
            resetTimeout()
            true
        } catch (caught: Exception) {
            onFailure(caught)
            dispose()
            true
        }
    }

    /** 首帧前置条件，按“代价从低到高”排序；[ColorOsAllAppsContent.attachBlur] 有副作用，必须最后调。 */
    private fun layoutSettled(): Boolean {
        if (root.width <= 0 || root.height <= 0) return false
        if (hostInsets == null) return false
        val layout = panel.layoutParams as FrameLayout.LayoutParams
        if (panel.isLayoutRequested) return false
        if (panel.width != layout.width || panel.height != layout.height) return false
        if (panel.left != layout.leftMargin || panel.top != layout.topMargin) return false
        return content.attachBlur()
    }

    fun isShown(): Boolean {
        if (!added || stage != Stage.Open || !root.isShown) return false
        return panel.width > 0 && content.view.isNotEmpty()
    }

    fun beginItemClick(afterHidden: (() -> Unit)? = null): Boolean {
        if (!isShown()) return false
        queuedAction = afterHidden
        // 有后续动作（取屏类工具、快捷方式）就不播退场动画：直接提交不可见帧，
        // 否则 0.3–0.4 秒的弹簧淡出会先被执行的动作拍进画面。
        if (afterHidden == null) dismiss() else hideNow()
        return true
    }

    private fun hideNow() {
        if (stage == Stage.Disposed || stage == Stage.Leaving) return
        val beforeFirstFrame = stage == Stage.Pending
        stage = Stage.Leaving
        onExitStarted()
        root.removeCallbacks(frameJob)
        root.removeCallbacks(idleJob)
        panel.alpha = 0f
        content.view.alpha = 0f
        content.updateBlur(0f)
        root.setBackgroundColor(0)
        if (beforeFirstFrame) {
            queuedAction = null
            dispose()
            return
        }
        hideIme()
        finishExit()
    }

    fun dismiss() {
        if (stage == Stage.Disposed || stage == Stage.Leaving) return
        val beforeFirstFrame = stage == Stage.Pending
        stage = Stage.Leaving
        onExitStarted()
        root.removeCallbacks(idleJob)
        if (beforeFirstFrame) {
            dispose()
            return
        }
        hideIme()
        startAnimation()
    }

    fun dispose() {
        if (stage == Stage.Disposed) return
        stage = Stage.Disposed
        if (root.viewTreeObserver.isAlive) root.viewTreeObserver.removeOnPreDrawListener(firstFrameProbe)
        queuedAction = null
        root.removeCallbacks(frameJob)
        root.removeCallbacks(idleJob)
        try {
            content.close()
        } catch (caught: Exception) {
            onFailure(caught)
        } finally {
            detach()
            root.removeAllViews()
            onClosed()
        }
    }

    private fun detach() {
        if (!added) return
        added = false
        try {
            windowManager.removeViewImmediate(root)
        } catch (_: IllegalArgumentException) {
            // 窗口已由系统摘除（进程退出、显示切换），再删一次只会抛同一个异常。
        }
    }

    private fun navigateBack() = safely {
        // 搜索框还开着时，返回键先退出搜索；没开搜索才收起面板。
        if (stage != Stage.Leaving && !content.leaveSearch()) dismiss()
    }

    // leftMargin 是物理坐标，必须与初次放置用同一套坐标系（TOP|LEFT）。
    @SuppressLint("RtlHardcoded")
    private fun placePanel() {
        if (stage == Stage.Disposed || root.width <= 0 || root.height <= 0) return
        val safe = hostInsets?.getInsets(reservedInsets)
        // 键盘弹出时可视高度会缩：可用底边取系统栏与 IME 中更深的一个。
        val imeBottom = hostInsets?.getInsets(WindowInsets.Type.ime())?.bottom ?: 0
        val bounds = panelBounds(
            root.width, root.height,
            safe?.left ?: 0, safe?.top ?: 0, safe?.right ?: 0, maxOf(safe?.bottom ?: 0, imeBottom),
        )
        val layout = panel.layoutParams as FrameLayout.LayoutParams
        val unchanged = layout.width == bounds.width && layout.height == bounds.height &&
            layout.leftMargin == bounds.left && layout.topMargin == bounds.top
        if (unchanged) return
        layout.width = bounds.width
        layout.height = bounds.height
        layout.leftMargin = bounds.left
        layout.topMargin = bounds.top
        layout.gravity = Gravity.TOP or Gravity.LEFT
        panel.layoutParams = layout
    }

    private fun panelBounds(
        screenWidth: Int,
        screenHeight: Int,
        insetLeft: Int,
        insetTop: Int,
        insetRight: Int,
        insetBottom: Int,
    ): AllAppsPanelGeometry.Bounds {
        val host = content.hostPanel
        if (host != null) {
            return AllAppsPanelGeometry.placeHostPanel(
                host, screenWidth, screenHeight, panelSize.gap, startsOnLeft,
                insetLeft, insetTop, insetRight, insetBottom,
            )
        }
        return AllAppsPanelGeometry.calculate(
            screenWidth, screenHeight, panelSize, layoutMode, startsOnLeft,
            insetLeft, insetTop, insetRight, insetBottom,
        )
    }

    private fun startAnimation() {
        root.removeCallbacks(frameJob)
        durationScale = ValueAnimator.getDurationScale()
        animationClock = SystemClock.uptimeMillis()
        if (!ValueAnimator.areAnimatorsEnabled() || durationScale <= 0f) {
            // 系统关掉了动画：直接落到终态，别留一个永远不推进的重绘回调。
            if (stage == Stage.Leaving) finishExit() else finishEnter()
            return
        }
        root.postOnAnimation(frameJob)
    }

    private fun renderFrame(): Unit = safely {
        if (stage == Stage.Disposed) return@safely
        val leaving = stage == Stage.Leaving
        val elapsed = (SystemClock.uptimeMillis() - animationClock) / durationScale
        val frame = if (leaving) {
            AllAppsPanelMotion.exit(elapsed / 1_000f)
        } else {
            AllAppsPanelMotion.enter(elapsed / 1_000f)
        }
        // 入场时底板和内容一起淡入；退场只淡底板，内容保持不透明到最后一帧。
        panel.alpha = frame.alpha
        content.view.alpha = if (leaving) 1f else frame.alpha
        centerPivot()
        panel.scaleX = frame.scale
        panel.scaleY = frame.scale
        content.updateBlur(if (leaving) frame.alpha else 1f)
        val settled = if (leaving) {
            frame.alpha <= AllAppsPanelMotion.EXIT_ALPHA_THRESHOLD || elapsed >= AllAppsPanelMotion.MAX_DURATION_MS
        } else {
            elapsed >= AllAppsPanelMotion.ENTER_DURATION_MS || elapsed >= AllAppsPanelMotion.MAX_DURATION_MS
        }
        when {
            !settled -> root.postOnAnimation(frameJob)
            leaving -> finishExit()
            else -> finishEnter()
        }
    }

    private fun finishEnter() {
        stage = Stage.Open
        panel.alpha = 1f
        content.view.alpha = 1f
        panel.scaleX = 1f
        panel.scaleY = 1f
        content.updateBlur(1f)
        runCatching { content.onPanelShown() }
        // 一条会话只上报一次「已显示」：重复上报会让端点的阶段校验把后续消息当迟到消息。
        if (announced) return
        announced = true
        onShown()
    }

    private fun finishExit() {
        panel.alpha = 0f
        root.setBackgroundColor(0)
        content.updateBlur(0f)
        val continuation = queuedAction
        queuedAction = null
        if (continuation == null) {
            dispose()
            return
        }
        // 先提交不可见帧，再把控制权交给调用方；窗口所有权短暂保留，好让系统判定
        // 前台发起者仍是本面板（取屏类工具靠这个判据）。
        root.postOnAnimation {
            safely {
                if (stage == Stage.Disposed) return@safely
                beforeTool {
                    safely {
                        if (stage == Stage.Disposed) return@safely
                        continuation()
                        root.postOnAnimation { if (stage != Stage.Disposed) dispose() }
                    }
                }
            }
        }
    }

    private fun resetTimeout() {
        root.removeCallbacks(idleJob)
        // 闲置两分钟自动收起：面板占着顶层窗口却没有交互时，用户多半已经忘了它。
        root.postDelayed(idleJob, IDLE_TIMEOUT_MS)
    }

    private fun centerPivot() {
        // 缩放必须以卡片自身中心为轴；窗口尺寸变化后重新取一次。
        panel.pivotX = panel.width / 2f
        panel.pivotY = panel.height / 2f
    }

    private fun hideIme() {
        context.getSystemService(InputMethodManager::class.java)
            ?.hideSoftInputFromWindow(root.windowToken, 0)
    }

    private inline fun safely(action: () -> Unit) {
        try {
            action()
        } catch (caught: Exception) {
            onFailure(caught)
            dispose()
        }
    }

    private companion object {
        const val WINDOW_TITLE = "FreeAllApps"
        const val IDLE_TIMEOUT_MS = 120_000L
    }
}

/**
 * 更多面板端点的环境许可与生命周期监听。
 *
 * 环境许可由四项宿主读取组成（手势环境、前台用户、锁屏、侧边栏总开关），任一不成立面板即不可用。
 * 监听在环境失效时收回会话：熄屏、切换用户、屏幕配置变化与模块设置变化都会中止当前会话，
 * 应用安装与卸载只安排一次延迟的内容刷新。
 *
 * 只在主线程执行。
 *
 * @param service 被模块绑定的侧边栏 Service，用来取得系统服务与注册监听。
 * @param configuration 本进程的配置快照来源。
 * @param main 侧边栏进程的主线程 Handler。
 * @param session 读取当前会话；每次调用都取最新值。
 * @param cancel 中止当前会话。
 * @param safely 执行一个动作，抛出异常时记录日志并清理当前会话。
 * @param log 输出日志码。
 */
internal class ColorOsAllAppsEndpointEnvironment(
    private val service: Service,
    private val configuration: ProcessConfiguration,
    private val main: Handler,
    private val session: () -> ColorOsAllAppsEndpointSession?,
    private val cancel: () -> Unit,
    private val safely: (() -> Unit) -> Unit,
    log: (Int, String, Throwable?) -> Unit,
) {
    private val environment = ModuleEnvironmentState(configuration) { code, failure ->
        log(Log.WARN, code, failure)
    }

    /** 每次会话注册的监听；会话结束时按注册顺序成对撤销，避免漏掉一半。 */
    private val teardown = mutableListOf<() -> Unit>()

    private val relist = Runnable { safely { session()?.content?.refresh() } }

    private val settingsListener: (ModuleSettingsSnapshot) -> Unit = {
        // 关掉模块或环境不再允许时，已经打开的面板要立刻收：不能等下一次交互才处理。
        main.post { if (!environment.isGestureAllowed()) cancel() }
    }

    private val aliveWatcher = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) = cancel()
    }

    private val catalogWatcher = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            // 应用的安装与卸载会连续带来多条广播，合并成一次延迟刷新，避免列表反复抖动。
            main.removeCallbacks(relist)
            main.postDelayed(relist, RELIST_DELAY_MS)
        }
    }

    private val layoutWatcher = object : ComponentCallbacks {
        override fun onConfigurationChanged(newConfig: Configuration) = cancel()
        @Suppress("OVERRIDE_DEPRECATION") override fun onLowMemory() = Unit
    }

    /** 启动环境监控并订阅设置变化；端点构造时调用一次，先于任何会话。 */
    fun start() {
        environment.start(service)
        environment.observe { if (!environment.isGestureAllowed()) cancel() }
        configuration.observe(settingsListener)
    }

    /** 当前环境是否允许显示面板；四项条件的组成与读取顺序见 logic/AllAppsEndpointGate.environmentAllowed。 */
    fun allowed(): Boolean =
        AllAppsEndpointGate.environmentAllowed(
            gestureAllowed = { environment.isGestureAllowed(refreshKeyguard = true) },
            userForeground = { service.getSystemService(UserManager::class.java)?.isUserForeground == true },
            unlocked = { service.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == false },
            // 系统设置里的侧边栏总开关：关掉后进程还活着，但面板已经不可用。
            sidebarEnabled = { Settings.Secure.getInt(service.contentResolver, EDGE_PANEL_KEY, -1) == 1 },
        )

    /** 为一次新会话注册监听；调用方先挂好调用方的死亡通知，再调用本方法。 */
    fun arm() {
        service.registerReceiver(
            aliveWatcher,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(SidebarProtocol.ACTION_USER_SWITCHED)
            },
            Context.RECEIVER_NOT_EXPORTED,
        )
        teardown.add { service.unregisterReceiver(aliveWatcher) }
        service.registerReceiver(
            catalogWatcher,
            IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addAction(Intent.ACTION_PACKAGE_CHANGED)
                addDataScheme("package")
            },
            Context.RECEIVER_NOT_EXPORTED,
        )
        teardown.add { service.unregisterReceiver(catalogWatcher) }
        service.registerComponentCallbacks(layoutWatcher)
        teardown.add { service.unregisterComponentCallbacks(layoutWatcher) }
    }

    /**
     * 按注册顺序撤销 [arm] 登记的全部监听。
     * 每个撤销动作的异常单独交给 [onFailure]，一个动作失败不影响其余动作；返回是否全部成功。
     */
    fun release(onFailure: (Exception) -> Unit): Boolean {
        var clean = true
        while (teardown.isNotEmpty()) {
            try {
                teardown.removeAt(0)()
            } catch (caught: Exception) {
                clean = false
                onFailure(caught)
            }
        }
        return clean
    }

    /** 丢弃尚未执行的内容刷新。 */
    fun discardRelist() {
        main.removeCallbacks(relist)
    }

    /** 端点释放时停止订阅设置变化并关闭环境监控。 */
    fun close() {
        configuration.removeObserver(settingsListener)
        environment.close()
    }

    private companion object {
        const val EDGE_PANEL_KEY = ColorOsSystemSettings.EDGE_PANEL_TOGGLE

        /** 应用安装、卸载广播合并成一次内容刷新的延迟。 */
        const val RELIST_DELAY_MS = 300L
    }
}

/**
 * 「更多」面板收藏分组注入的入口与编排：把系统「全部应用」面板的列表改成「收藏 + 最近」两组。
 *
 * 判断在 logic/FavoriteGroup*；本对象只持有各协作者的进程内唯一实例，并把外部调用转交给它们：
 * 1. [prepareAsync] 由 FavoriteGroupPrepareQueue 在后台线程构造行数据（读侧边栏顺序 XML 与 UsageStats 最近记录），
 *    结果存放在 FavoriteGroupPreparedState；
 * 2. [apply] 由 FavoriteGroupAdapterWriter 在主线程把结果原地写进适配器的列表字段（不换对象、默认不 notify）；
 * 3. 适配器的数据观察者会在系统重灌原厂数据时再次调用 [apply] 覆盖回来。
 *
 * 数据契约：行元素是从侧边栏 dex 反射构造的原生 bean，顺序即最终展示顺序；
 * 列表字段必须是可变 List，否则退化为字段赋值加 notifyDataSetChanged。
 *
 * 各协作者都是进程内唯一实例，状态、锁与线程模型不因拆分而改变。
 */
internal object FavoriteGroupInjector {
    private const val TAG = "FFFAV"

    /** 排障日志由设置里的「诊断模式」实时控制；关闭时消息构造一并跳过。 */
    private fun d(throwable: Throwable? = null, message: () -> String) {
        io.github.hoerire.free.log.ModuleLog.debug(TAG, throwable, message)
    }

    private val log: (Throwable?, () -> String) -> Unit = { throwable, message -> d(throwable, message) }

    /** 后台算完的结果与后台补查都经它投递到主线程。 */
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private val panelSource = FavoriteGroupPanelSource()
    private val settings = FavoriteGroupSettingsSource()
    private val prepared = FavoriteGroupPreparedState()
    private val cacheFiles = FavoriteGroupCacheFiles(log)
    private val rowFactory = FavoriteGroupRowFactory(log)
    private val recentsSync = FavoriteGroupRecentsSync({ context -> prepareAsync(context, force = true) }, log)
    private val usageCache = FavoriteGroupUsageCache(
        mainHandler,
        { context -> prepareAsync(context, force = true, forceUsage = true) },
        cacheFiles,
        log,
    )
    private val rowsCache = FavoriteGroupRowsCache(rowFactory, cacheFiles, log)
    private val rowFilter = FavoriteGroupRowFilter(settings, log)
    private val rowBuilder = FavoriteGroupRowBuilder(
        rowFactory,
        usageCache,
        recentsSync,
        rowFilter,
        settings,
        rowsCache,
        log,
    )
    private val writer = FavoriteGroupAdapterWriter(
        panelSource,
        prepared,
        rowsCache,
        rowBuilder,
        rowFilter,
        settings,
        log,
    )
    private val queue = FavoriteGroupPrepareQueue(
        prepared,
        recentsSync,
        panelSource,
        rowsCache,
        usageCache,
        rowBuilder,
        writer,
        mainHandler,
        log,
    )

    /** 在后台把「收藏 + 最近」算好；主线程后续只做内存替换。 */
    fun prepareAsync(
        context: android.content.Context? = null,
        loader: ClassLoader? = null,
        force: Boolean = false,
        /** 忽略用量统计缓存，强制重查一次（缓存过期后的后台刷新走这条）。 */
        forceUsage: Boolean = false,
    ) {
        queue.prepareAsync(context, loader, force, forceUsage)
    }

    /** 进程刚起来时先还原落盘的行结果（后台线程）。 */
    fun warmFromCache(context: android.content.Context?, loader: ClassLoader?) {
        queue.warmFromCache(context, loader)
    }

    fun isNotifying(): Boolean = writer.isNotifying()

    /** 原地改写后广播一次数据变更；自身触发的 hook 通过 [isNotifying] 去重。 */
    fun notifyAdapter(adapter: Any, context: android.content.Context? = null): Boolean =
        writer.notifyAdapter(adapter, context)

    /** 面板内容注册的回写观察者：后台算完写入 adapter 后由它决定是否与何时 notify。 */
    fun bindApplyObserver(token: Any, observer: (Any) -> Unit) {
        writer.bindApplyObserver(token, observer)
    }

    fun clearApplyObserver(token: Any) {
        writer.clearApplyObserver(token)
    }

    fun apply(
        adapter: Any,
        context: android.content.Context? = null,
        notify: Boolean = false,
    ): Boolean = writer.apply(adapter, context, notify)

    /**
     * 廉价校验：列表长度、条目内容、标题或 adapter.itemCount 任一不一致就重新写入并请求 notify。
     * 返回 true 表示数据被改写或 adapter 计数不一致，调用方应在可见时广播一次。
     */
    fun applyIfStale(adapter: Any, context: android.content.Context? = null): Boolean =
        writer.applyIfStale(adapter, context)

    /**
     * 「系统原生」数据源：不注入收藏/最近，只按「面板过滤」名单剔除原厂列表里的应用。
     *
     * 名单为空或本次没有可剔除项时不触碰系统列表；返回 true 表示原地改写了 adapter，
     * 调用方需要按可见性 requestNotify。
     */
    fun applyHiddenFilter(
        adapter: Any,
        context: android.content.Context? = null,
        notify: Boolean = false,
    ): Boolean = writer.applyHiddenFilter(adapter, context, notify)

    /**
     * 绑定设置来源。
     *
     * 侧边栏进程里由 [io.github.hoerire.free.hook.system.SidebarHookInstaller] 传进来；
     * 读的是同一个 [io.github.hoerire.free.runtime.ProcessConfiguration] 快照，
     * 因此改设置后不需要重开面板（广播会让快照重读）。
     */
    fun bindSettings(provider: () -> ModuleSettingsSnapshot) {
        settings.bind(provider)
    }
}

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

/**
 * 面板结构解析结果的来源：进程内保存一份 PanelAutoMapResult，列表改写路径只读这份结果。
 *
 * 结构解析只在允许解析且带有 Context 时执行一次；主线程上的改写路径一律传 allowResolve = false，
 * 不会在改写列表时触发解析。
 */
internal class FavoriteGroupPanelSource {
    /** 最近一次取得的面板结构解析结果；取得后进程内一直复用。 */
    @Volatile
    private var latestPanel: PanelAutoMapResult? = null


    /**
     * 取面板结构解析结果。
     *
     * @param allowResolve 为 true 且 [context] 不为空时，进程内没有结果才执行一次结构解析。
     */
    fun resolvePanel(context: android.content.Context?, allowResolve: Boolean): PanelAutoMapResult? {
        latestPanel?.let { return it }
        SidebarAutoMap.cachedResult()?.panel?.let { latestPanel = it; return it }
        if (allowResolve && context != null) {
            val ctx: android.content.Context = context
            val resolved = runCatching { SidebarAutoMap.resolve(ctx)?.panel }.getOrNull()
            if (resolved != null) {
                latestPanel = resolved
                return resolved
            }
        }
        return null
    }
}

/**
 * 后台预计算结果的共享状态：预计算队列写入，列表改写读取；冷启动时也由落盘还原结果填充。
 *
 * 三个字段分别被后台线程与主线程读写，因此都是 volatile。
 */
internal class FavoriteGroupPreparedState {
    /** 后台预计算结果：主线程只做「把这份列表原地写进去」，不查 XML 与 UsageStats。 */
    @Volatile
    var rows: List<Any?>? = null

    /** 预计算结果的生成时间（毫秒），用于 TTL 判断。 */
    @Volatile
    var at = 0L

    /** 是否有一次预计算正在后台执行；同一时刻只允许一次。 */
    @Volatile
    var running = false
}

/**
 * 模块设置的读取入口：侧边栏进程安装钩子时由 SidebarHookInstaller 注入快照提供者。
 *
 * 读的是同一个 ProcessConfiguration 快照：修改设置后广播会让快照重读，因此不需要重开面板。
 * 未绑定提供者时（应用进程）各项读取返回空。
 */
internal class FavoriteGroupSettingsSource {
    @Volatile
    private var settings: (() -> ModuleSettingsSnapshot)? = null

    /** 绑定设置来源。 */
    fun bind(provider: () -> ModuleSettingsSnapshot) {
        settings = provider
    }

    /** 当前生效的「面板过滤」名单（来自模块设置）。 */
    fun hiddenPackages(): List<String> =
        settings?.invoke()?.panelHiddenPackages ?: emptyList()

    /** 当前设置快照；尚未绑定时为 null。 */
    fun snapshot(): ModuleSettingsSnapshot? = settings?.invoke()
}

/**
 * system_server 推送的最近任务包名的接收与保存。
 *
 * 侧边栏进程拿不到 getRecentTasks，由 system_server 经广播推送；每收到一次就请求一次强制重算。
 *
 * @param requestPrepare 请求一次强制重算。
 * @param log 排障日志；受「诊断模式」控制。
 */
internal class FavoriteGroupRecentsSync(
    private val requestPrepare: (Context) -> Unit,
    private val log: (Throwable?, () -> String) -> Unit,
) {
    private fun d(throwable: Throwable? = null, message: () -> String) = log(throwable, message)

    private val reflect = FavoriteGroupPanelReflection

    /** system_server 推来的最近任务包名（含被 UsageStats 漏掉的游戏）。 */
    @Volatile
    private var sidebarRecents: List<String> = emptyList()
    private var recentsReceiverRegistered = false

    /** 最近一次收到的包名；形如 包名 或 包名#userId#activity。 */
    fun recentPackages(): List<String> = sidebarRecents

    /** 侧边栏进程拿不到 getRecentTasks，由 system_server 推送补上。 */
    fun ensureRecentsReceiver(context: Context?) {
        if (recentsReceiverRegistered) return
        val ctx = context ?: reflect.appContext() ?: return
        recentsReceiverRegistered = true
        runCatching {
            ctx.registerReceiver(
                object : BroadcastReceiver() {
                    override fun onReceive(receiverContext: Context?, intent: Intent?) {
                        val packages = intent?.getStringArrayExtra(ModulePreferences.EXTRA_RECENT_PACKAGES) ?: return
                        sidebarRecents = packages.toList()
                        d { "recents sync size=" + packages.size + " " + packages.take(5) }
                        requestPrepare(receiverContext ?: ctx)
                    }
                },
                IntentFilter(ModulePreferences.ACTION_RECENTS_SYNC),
                Context.RECEIVER_EXPORTED,
            )
        }
    }
}

/**
 * 侧边栏进程内的落盘缓存文件：统一确定缓存目录并原子写入。
 *
 * 目录用侧边栏进程自己的 files/edge_panel（与收藏 XML 同级）。写不进去时返回 null，
 * 缓存自动退化成「不落盘」，不影响面板打开。
 *
 * @param log 排障日志；受「诊断模式」控制。
 */
internal class FavoriteGroupCacheFiles(
    private val log: (Throwable?, () -> String) -> Unit,
) {
    private fun d(throwable: Throwable? = null, message: () -> String) = log(throwable, message)

    /**
     * 落盘缓存目录。
     *
     * 用的是侧边栏进程自己的 files 目录（同一进程内运行，与收藏 XML 同级），
     * 写不进去时返回 null，缓存自动退化成「不落盘」，不影响面板打开。
     */
    fun cacheFile(context: android.content.Context?, name: String): File? = try {
        val files = context?.filesDir ?: return null
        val dir = File(files, "edge_panel")
        if (dir.isDirectory || dir.mkdirs()) File(dir, name) else null
    } catch (t: Throwable) {
        d(t) { "cache dir unavailable" }
        null
    }

    /** 先写临时文件再改名：进程被杀时不会留下半份缓存（Android 上 rename 是原子的）。 */
    fun writeAtomically(file: File, content: String) {
        try {
            val temp = File(file.parentFile, file.name + ".tmp")
            temp.writeText(content)
            if (!temp.renameTo(file)) {
                file.delete()
                if (!temp.renameTo(file)) temp.delete()
            }
        } catch (t: Throwable) {
            d(t) { "cache write fail " + file.name }
        }
    }
}

/** 预计算结果的有效期（毫秒）：期内再次请求预计算直接复用已有结果。 */
private const val PREPARE_TTL_MS = 15_000L

/**
 * 行数据的后台预计算队列：单线程执行器按提交顺序计算「收藏 + 最近」，结果写入共享的预计算状态。
 *
 * 预计算在后台线程读取侧边栏顺序 XML 与 UsageStats；面板已打开时，算完的结果经主线程回写一次。
 * 同一时刻只允许一次预计算：计算进行中时新到的请求直接丢弃，强制请求也一样。
 *
 * @param prepared 预计算结果。
 * @param recents system_server 推送的最近任务；首次请求预计算时注册接收器。
 * @param panelSource 面板结构解析结果的来源。
 * @param cache 行结果的落盘与还原；冷启动先用落盘结果。
 * @param usage 用量统计缓存；预热时先读进内存。
 * @param builder 行列表的构造。
 * @param writer 算完后就地回写。
 * @param mainHandler 回写经它投递到主线程。
 * @param log 排障日志；受「诊断模式」控制。
 */
internal class FavoriteGroupPrepareQueue(
    private val prepared: FavoriteGroupPreparedState,
    private val recents: FavoriteGroupRecentsSync,
    private val panelSource: FavoriteGroupPanelSource,
    private val cache: FavoriteGroupRowsCache,
    private val usage: FavoriteGroupUsageCache,
    private val builder: FavoriteGroupRowBuilder,
    private val writer: FavoriteGroupAdapterWriter,
    private val mainHandler: Handler,
    private val log: (Throwable?, () -> String) -> Unit,
) {
    private fun d(throwable: Throwable? = null, message: () -> String) = log(throwable, message)

    private val reflect = FavoriteGroupPanelReflection

    private val executor = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "Free-PanelPrepare").apply { isDaemon = true }
    }

    /** 在后台把「收藏 + 最近」算好；主线程后续只做内存替换。 */
    fun prepareAsync(
        context: android.content.Context? = null,
        loader: ClassLoader? = null,
        force: Boolean = false,
        /** 忽略用量统计缓存，强制重查一次（缓存过期后的后台刷新走这条）。 */
        forceUsage: Boolean = false,
    ) {
        recents.ensureRecentsReceiver(context)
        if (prepared.running) {
            d { "prepareAsync: busy, skip (force=" + force + ")" }
            return
        }
        if (!force && prepared.rows != null && System.currentTimeMillis() - prepared.at < PREPARE_TTL_MS) {
            d { "prepareAsync: cache hit age=" + (System.currentTimeMillis() - prepared.at) + "ms" }
            return
        }
        d { "prepareAsync: start force=" + force + " prepared=" + (prepared.rows?.size ?: -1) }
        prepared.running = true
        val requestedAt = System.currentTimeMillis()
        executor.execute {
            try {
                val ctx = context ?: reflect.appContext()
                val cl = loader
                    ?: writer.lastGoodRows?.firstOrNull { it != null }?.javaClass?.classLoader
                    ?: return@execute
                val panel = panelSource.resolvePanel(ctx, allowResolve = true)
                if (panel == null) {
                    d { "prepareAsync: panel automap unavailable" }
                    return@execute
                }
                // 冷启动先把上次落盘的结果顶上：这一份不读 XML、不查 UsageStats，面板打开时能立刻有列表，
                // 随后算完的新结果会原地覆盖。
                if (prepared.rows == null) {
                    cache.ensureRestoredRows(cl, ctx, panel)?.let { cachedRows ->
                        // 复制一份：落盘还原结果要跨多次打开复用，不能被 adapter 的原地改写污染。
                        prepared.rows = ArrayList(cachedRows)
                        // 按正常预计算记时：打开面板期间的 prepareAsync(force=false) 由此命中 TTL 缓存，
                        // 不会为同一份列表在后台重算多次；本次的强制重算紧随其后，仍会覆盖它。
                        prepared.at = System.currentTimeMillis()
                        publishPrepared(ctx)
                        d { "prepareAsync: restored size=" + cachedRows.size +
                                " cost=" + (System.currentTimeMillis() - requestedAt) + "ms" }
                    }
                }
                val rows = builder.buildRows(cl, ctx, panel, forceUsage)
                if (rows != null) {
                    prepared.rows = rows
                    prepared.at = System.currentTimeMillis()
                    // 落盘在 buildRows 内部完成：只有那里知道实际采用的收藏来源。
                    d { "prepareAsync done size=" + rows.size +
                            " cost=" + (System.currentTimeMillis() - requestedAt) + "ms" }
                    publishPrepared(ctx)
                } else {
                    d { "prepareAsync: buildRows 返回 null" }
                }
            } catch (t: Throwable) {
                d(t) { "prepareAsync fail" }
            } finally {
                prepared.running = false
            }
        }
    }

    /**
     * 进程刚起来时先还原落盘的行结果（后台线程）。
     *
     * 预热已经把进程拉起来的情况下，打开面板时预计算结果已经就绪，主线程只做原地写入。
     * 任何失败都不上报：打开面板时仍按当前列表现场重排。
     */
    fun warmFromCache(context: android.content.Context?, loader: ClassLoader?) {
        val ctx = context ?: return
        val cl = loader ?: return
        if (cache.restoredRows != null && usage.cacheLoaded) return
        executor.execute {
            // 用量缓存也在还原阶段先读进内存：否则第一次构造「最近」条目时会在主线程上读一次盘。
            usage.ensureUsageCacheLoaded(ctx)
            val panel = panelSource.resolvePanel(ctx, allowResolve = true) ?: return@execute
            cache.ensureRestoredRows(cl, ctx, panel)
        }
    }

    /** 把算好的结果原地回写；面板已打开时由已绑定的面板内容决定是否可见并统一 notify。 */
    private fun publishPrepared(ctx: android.content.Context?) {
        val adapter = writer.appliedAdapter() ?: return
        mainHandler.post {
            val changed = writer.apply(adapter, ctx, notify = false)
            if (changed) writer.notifyApplied(adapter, ctx)
        }
    }
}

/**
 * 「最近」组的统计窗口（毫秒）。
 *
 * 取 7 天：覆盖一周内使用过的应用。该窗口同时用于事件流与兜底的 queryUsageStats 统计，保证两条路径口径一致。
 * 7 天窗口的单次查询耗时在数百毫秒量级，只在后台预计算里执行（15 秒 TTL 缓存），不阻塞面板打开。
 */
private const val RECENT_WINDOW_MS = 7L * 24 * 60 * 60 * 1000

/** 后台补查的延迟（毫秒）：先让面板把已有列表画出来，不和首帧抢 CPU。 */
private const val USAGE_REFRESH_DELAY_MS = 600L

/** 用量统计落盘文件名。 */
private const val USAGE_CACHE_FILE = "free_panel_usage_v1.txt"

/**
 * 「最近」用量统计的缓存与查询：进程内与落盘各存一份缓存，缓存过期后由后台补查。
 *
 * 缓存的取舍规则在 logic/FavoriteGroupUsagePolicy；本类只负责读写缓存文件、调用 UsageStatsManager
 * 与安排后台重查。落盘缓存过期后仍先用旧结果上屏，真正的重查交给后台预计算，打开面板的路径不等它。
 *
 * @param mainHandler 后台补查经它延时投递到主线程。
 * @param refresh 请求一次忽略缓存的后台重算。
 * @param cacheFiles 落盘缓存文件。
 * @param log 排障日志；受「诊断模式」控制。
 */
internal class FavoriteGroupUsageCache(
    private val mainHandler: Handler,
    private val refresh: (android.content.Context) -> Unit,
    private val cacheFiles: FavoriteGroupCacheFiles,
    private val log: (Throwable?, () -> String) -> Unit,
) {
    private fun d(throwable: Throwable? = null, message: () -> String) = log(throwable, message)

    /** 用量统计缓存：上一次查到的有序「最近」引用，进程内与落盘各一份。 */
    @Volatile
    private var usageRefs: List<RecentRef>? = null
    @Volatile
    private var usageRefsAt = 0L
    @Volatile
    private var usageCacheLoaded = false
    @Volatile
    private var usageRefreshPending = false
    private val usageLock = Any()

    /** 落盘缓存是否已经读过（读到与否都只读一次）。 */
    val cacheLoaded: Boolean get() = usageCacheLoaded

    /**
     * 用量统计缓存：进程内 → 落盘 → 现场查询。
     *
     * 现场查询是 7 天窗口，日志显示单次耗时 180–320ms，是冷启动 [prepareAsync] 的主要开销。
     * 有缓存就先用缓存：过期时先用旧结果上屏，重查交给 [requestUsageRefresh] 在后台执行。
     * 完全没有缓存（首次运行或刚清除数据）时就地查一次，否则首屏会缺「最近」分组。
     */
    fun cachedRecentRefs(
        manager: android.app.usage.UsageStatsManager,
        context: android.content.Context,
        end: Long,
        force: Boolean,
    ): List<RecentRef> {
        val cached = ensureUsageCacheLoaded(context)
        if (cached != null) {
            when (FavoriteGroupUsagePolicy.choose(
                force,
                cacheFresh = end - usageRefsAt < FavoriteGroupUsagePolicy.CACHE_TTL_MS,
            )) {
                UsageCacheChoice.HIT -> {
                    d { "usage cache hit age=" + (end - usageRefsAt) + "ms" }
                    return cached
                }
                UsageCacheChoice.STALE -> {
                    // 先用旧结果上屏，重查交给后台；主线程在缓存过期分支不查 UsageStats。
                    d { "usage cache stale age=" + (end - usageRefsAt) + "ms refresh=background" }
                    requestUsageRefresh(context)
                    return cached
                }
                UsageCacheChoice.QUERY -> Unit
            }
        }
        val queried = queryRecentRefs(manager, end)
        if (queried.isNotEmpty()) {
            storeUsageCache(context, queried, end)
            return queried
        }
        // 查询失败或确实没有记录：只推进时间戳，避免每次重算都再排一次后台重查；旧结果继续用。
        usageRefsAt = end
        return usageRefs ?: emptyList()
    }

    /** 进程内快照没有时从落盘读一次；读不到返回 null（由调用方决定现场查）。 */
    fun ensureUsageCacheLoaded(context: android.content.Context): List<RecentRef>? {
        usageRefs?.let { return it }
        if (usageCacheLoaded) return usageRefs
        synchronized(usageLock) {
            if (usageCacheLoaded) return usageRefs
            usageCacheLoaded = true
            val file = cacheFiles.cacheFile(context, USAGE_CACHE_FILE) ?: return null
            return try {
                if (!file.exists()) return null
                val snapshot = FavoriteGroupUsagePolicy.decode(file.readLines()) ?: return null
                val refs = snapshot.refs
                usageRefs = refs
                usageRefsAt = snapshot.savedAt
                d { "usage cache loaded=" + refs.size + " age=" + (System.currentTimeMillis() - snapshot.savedAt) + "ms" }
                refs
            } catch (t: Throwable) {
                d(t) { "usage cache read fail" }
                null
            }
        }
    }

    private fun storeUsageCache(context: android.content.Context, refs: List<RecentRef>, at: Long) {
        usageRefs = refs
        usageRefsAt = at
        val file = cacheFiles.cacheFile(context, USAGE_CACHE_FILE) ?: return
        cacheFiles.writeAtomically(file, FavoriteGroupUsagePolicy.encode(UsageSnapshot(at, refs)))
    }

    /** 后台补一次用量统计：不阻塞当前这次打开，算完会原地覆盖列表。 */
    private fun requestUsageRefresh(context: android.content.Context) {
        if (usageRefreshPending) return
        usageRefreshPending = true
        mainHandler.postDelayed({
            usageRefreshPending = false
            refresh(context)
        }, USAGE_REFRESH_DELAY_MS)
    }

    /**
     * 现场查 UsageStats（7 天窗口）：先按「切到前台」事件排真实先后，
     * 合并结果不足三项时再用聚合统计补充。只在后台线程调用。
     */
    private fun queryRecentRefs(
        manager: android.app.usage.UsageStatsManager,
        end: Long,
    ): List<RecentRef> {
        val hits = ArrayList<Pair<Long, RecentRef>>()
        try {
            val events = manager.queryEvents(end - RECENT_WINDOW_MS, end)
            val event = android.app.usage.UsageEvents.Event()
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                if (event.eventType == android.app.usage.UsageEvents.Event.MOVE_TO_FOREGROUND) {
                    val pkg = event.packageName ?: continue
                    hits.add(event.timeStamp to RecentRef(pkg, 0, null))
                }
            }
        } catch (t: Throwable) {
            d(t) { "recent: queryEvents fail" }
            // 遍历中途失败时整次事件查询作废：不完整的事件序会给出失真的使用先后，
            // 最近条目改由后面的聚合统计补齐。
            hits.clear()
        }
        // 合并结果不足三项时补充聚合统计；按最近使用时间排序，保留已有优先级。
        return FavoriteGroupUsagePolicy.order(hits) {
            val stats = try {
                manager.queryUsageStats(
                    android.app.usage.UsageStatsManager.INTERVAL_DAILY,
                    end - RECENT_WINDOW_MS,
                    end,
                )
            } catch (t: Throwable) {
                null
            } ?: emptyList()
            stats.map { stat ->
                UsageStatRow(stat.packageName, stat.lastTimeUsed, stat.totalTimeInForeground)
            }
        }
    }
}

/** Android 每个用户占用的 uid 区间：uid / 100000 即 userId。 */
private const val PER_USER_RANGE = 100_000

/**
 * 面板行元素的构造：按标题文本、收藏条目规格、别名或最近引用，反射构造侧边栏的原生 bean。
 *
 * 构造顺序遵循原生行为：工具与普通条目优先由系统的 ToolProxy 解析，分身优先由系统的 LauncherAppProxy 产出，
 * 两者都取不到时才按结构解析出的 EntryBean 构造。别名、缓存与点击路由因此与原生条目一致。
 *
 * @param log 排障日志；受「诊断模式」控制。
 */
internal class FavoriteGroupRowFactory(
    private val log: (Throwable?, () -> String) -> Unit,
) {
    private fun d(throwable: Throwable? = null, message: () -> String) = log(throwable, message)

    private val reflect = FavoriteGroupPanelReflection

    /** 按需加载工具只在首次未命中时尝试一次，之后不再重复触发。 */
    private val toolLoadAttempted = java.util.concurrent.atomic.AtomicBoolean(false)

    /** 还原标题行时把落盘记下的 viewType 写回去；没有就沿用 [makeTitle] 的兜底。 */
    fun applyTitleViewType(item: Any, typeName: String, loader: ClassLoader, panel: PanelAutoMapResult) {
        val field = panel.labels.viewTypeField ?: return
        // PanelField.type 是 DEX 描述符，枚举常量要按描述符把类加载出来再取。
        val typeNameFull = panelClassName(field.type) ?: return
        val typeClass = runCatching { loader.loadClass(typeNameFull) }.getOrNull() ?: return
        val value = typeClass.enumConstants?.firstOrNull { (it as? Enum<*>)?.name == typeName } ?: return
        val setter = panel.labels.setViewType
        if (setter != null) {
            val applied = runCatching { reflect.invokeMethod(item, item.javaClass, setter, value); true }.getOrDefault(false)
            if (applied) return
        }
        reflect.writeInstanceField(item, field.name, value)
    }

    fun buildRecentItem(
        loader: ClassLoader,
        context: android.content.Context,
        ref: RecentRef,
        panel: PanelAutoMapResult,
    ): Any? {
        if (ref.userId > 0) return buildCloneItem(loader, context, ref, panel)
        val activity = activityOf(context, ref.packageName) ?: return null
        return buildAliasItem(loader, context, ref.packageName + "#" + activity, panel)
    }

    /**
     * 分身条目：必须带上 `mutiUserId`，否则点下去会落回主应用。
     *
     * 优先让系统的 LauncherAppProxy 现造 bean：那正是侧边栏「全部应用」里分身条目
     * 的来源（创建方法及其参数语义由 PanelAutoMap 结构解析），别名、缓存与点击路由
     * 都与原生一致。反射失败时才按 EntryBean 结构自行构造。
     */
    private fun buildCloneItem(
        loader: ClassLoader,
        context: android.content.Context,
        ref: RecentRef,
        panel: PanelAutoMapResult,
    ): Any? = buildCloneItem(loader, context, ref.packageName, ref.userId, ref.activity, panel)

    /** 分身条目：按 pkg / userId / activityHint 构造，activityHint 缺省时才查启动入口。 */
    private fun buildCloneItem(
        loader: ClassLoader,
        context: android.content.Context?,
        pkg: String,
        userId: Int,
        activityHint: String?,
        panel: PanelAutoMapResult,
    ): Any? {
        val activity = activityHint?.takeIf { it.isNotEmpty() && it != "null" }
            ?: context?.let { cloneActivityOf(it, pkg, userId) }
            ?: return null
        nativeCloneBean(loader, pkg, activity, userId, panel)?.let { return it }
        return buildAppItem(loader, context, pkg, activity, userId, panel)
    }

    /** 分身用户里该包的启动入口；拿不到返回 null。 */
    private fun cloneActivityOf(
        context: android.content.Context,
        pkg: String,
        userId: Int,
    ): String? = try {
        val user = android.os.UserHandle.getUserHandleForUid(userId * PER_USER_RANGE)
        val launcherApps = context.getSystemService(android.content.pm.LauncherApps::class.java)
        // 取第一个入口即可：分身与主应用组件名通常一致，点击路由按 mutiUserId 分用户。
        launcherApps
            ?.getActivityList(pkg, user)
            ?.firstOrNull()
            ?.componentName
            ?.className
    } catch (_: Throwable) {
        null
    }

    /** 让侧边栏自己的 `LauncherAppProxy` 产出分身 bean（与原生「全部应用」里的完全一致）。 */
    private fun nativeCloneBean(
        loader: ClassLoader,
        pkg: String,
        activity: String,
        userId: Int,
        panel: PanelAutoMapResult,
    ): Any? = try {
        val proxyDesc = panel.classes.launcherProxy ?: return null
        val proxyName = panelClassName(proxyDesc) ?: return null
        val proxyClass = loader.loadClass(proxyName)
        val api = panel.launcherProxy
        val singletonField = api.singletonField
        val proxy: Any? =
            singletonField?.let { sf ->
                runCatching { reflect.findFieldByName(proxyClass, sf.name)?.get(null) }.getOrNull()
            }
        if (proxy == null) {
            d { "nativeCloneBean: LauncherAppProxy singleton unavailable" }
            return null
        }
        val proxyObj: Any = proxy
        runCatching { reflect.invokeMethod(proxyObj, proxyClass, api.loadAllIfNeeded) }
        fun callClone(symbol: PanelSymbol?, roles: List<String>): Any? {
            if (symbol == null) return null
            val sym: PanelSymbol = symbol
            if (roles.size != sym.params.size) return null
            val argRoles = roles
            val values = mapOf<String, Any?>(
                "pkg" to pkg,
                "activity" to activity,
                "userId" to userId,
                "isCloned" to (userId != 0),
            )
            val args = ArrayList<Any?>(argRoles.size)
            for (role in argRoles) {
                val value = values[role] ?: return null
                args.add(value)
            }
            return runCatching { reflect.invokeMethod(proxyObj, proxyClass, sym, *args.toTypedArray()) }.getOrNull()
        }
        val bean =
            callClone(api.findInCache, api.findParams)
                ?: callClone(api.createAndAdd, api.createParams)
                ?: return null
        wrapAppLabelData(loader, bean, panel)
    } catch (t: Throwable) {
        d(t) { "nativeCloneBean fail " + pkg }
        null
    }

    /** 应用显示名。 */
    private fun labelOf(context: android.content.Context?, pkg: String): String? = try {
        val pm = context?.packageManager ?: return null
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Throwable) {
        null
    }

    /** 系统启动器里该包的入口 Activity；拿不到返回 null。 */
    private fun activityOf(context: android.content.Context, pkg: String): String? = try {
        context.packageManager.getLaunchIntentForPackage(pkg)?.component?.className
    } catch (_: Throwable) {
        null
    }

    /** 按 alias 造条目：`pkg#activity` 是应用/快捷入口，`pkg#userId`/`pkg#activity#userId` 是分身，无 # 的是工具。 */
    fun buildAliasItem(loader: ClassLoader, context: android.content.Context?, alias: String, panel: PanelAutoMapResult): Any? {
        val parsed = PanelFavoriteEntryPolicy.parseAlias(alias)
        if (parsed.hasSeparator && parsed.userId > 0) {
            val pkg = parsed.pkg.takeIf { it.isNotEmpty() && it != "null" }
            if (pkg == null) {
                d { "buildAliasItem: clone missing pkg alias=" + alias }
                return null
            }
            val hint = parsed.activity
            val item = buildCloneItem(loader, context, pkg, parsed.userId, hint, panel)
            if (item == null) {
                d { "buildAliasItem: clone fail alias=" + alias + " pkg=" + pkg + " userId=" + parsed.userId + " hint=" + hint }
            }
            return item
        }
        // 工具（无 #）与普通条目优先由系统 ToolProxy 解析（含标签、图标与点击路由），失败时再构造 EntryBean。
        buildItem(loader, alias, panel)?.let { return it }
        if (!parsed.hasSeparator) return null
        val pkg = parsed.pkg.takeIf { it.isNotEmpty() && it != "null" } ?: return null
        val activity = parsed.activity?.takeIf { it.isNotEmpty() && it != "null" } ?: return null
        return buildAppItem(loader, context, pkg, activity, 0, panel)
    }

    /**
     * 按收藏 XML 条目构造面板行：分身必须带 mutiUserId 与其 Activity，主应用保留 ToolProxy 优先。
     */
    fun buildFavoriteItem(
        loader: ClassLoader,
        context: android.content.Context?,
        spec: FavoriteItemSpec,
        panel: PanelAutoMapResult,
    ): Any? {
        val target = try {
            PanelFavoriteEntryPolicy.resolve(spec)
        } catch (t: Throwable) {
            d(t) { "buildFavoriteItem: resolve fail alias=" + spec.alias }
            return null
        }
        if (target == null) {
            d { "buildFavoriteItem: resolve null alias=" + spec.alias + " type=" + spec.type }
            return null
        }
        if (target.isTool) {
            val tool = buildAliasItem(loader, context, target.alias, panel)
            if (tool == null) d { "buildFavoriteItem: tool fail alias=" + target.alias }
            return tool
        }
        val pkg = target.pkg?.takeIf { it.isNotEmpty() && it != "null" }
        if (pkg == null) {
            d { "buildFavoriteItem: no pkg alias=" + target.alias + " type=" + spec.type }
            return null
        }
        if (target.userId > 0) {
            val item = buildCloneItem(loader, context, pkg, target.userId, target.activity, panel)
            if (item == null) {
                d {
                    "buildFavoriteItem: clone fail alias=" + target.alias +
                        " pkg=" + pkg + " userId=" + target.userId + " hint=" + target.activity
                }
            }
            return item
        }
        // 主应用：先保留 ToolProxy 优先，失败再用解析出的 pkg/activity 构造 EntryBean。
        buildItem(loader, target.alias, panel)?.let { return it }
        val activity = target.activity?.takeIf { it.isNotEmpty() && it != "null" }
            ?: context?.let { activityOf(it, pkg) }
        if (activity == null) {
            d { "buildFavoriteItem: app missing activity alias=" + target.alias + " pkg=" + pkg }
            return null
        }
        val app = buildAppItem(loader, context, pkg, activity, 0, panel)
        if (app == null) d { "buildFavoriteItem: app fail alias=" + target.alias + " pkg=" + pkg }
        return app
    }

    /** 在系统现有行里按 XML alias 查找，找不到时再尝试原生三段 alias。 */
    fun findExistingRow(byAlias: Map<String, Any?>, spec: FavoriteItemSpec): Any? {
        byAlias[spec.alias]?.let { return it }
        val target = try {
            PanelFavoriteEntryPolicy.resolve(spec)
        } catch (t: Throwable) {
            d(t) { "findExistingRow: resolve fail alias=" + spec.alias }
            return null
        } ?: return null
        if (target.isTool) return null
        val pkg = target.pkg?.takeIf { it.isNotEmpty() && it != "null" } ?: return null
        val canonical = PanelFavoriteEntryPolicy.canonicalAlias(pkg, target.activity, target.userId)
        if (canonical == spec.alias) return null
        return byAlias[canonical]
    }

    /**
     * 造一个应用条目：按结构解析出的 EntryBean 5 参构造（参数语义顺序）包成 AppLabelData。
     *
     * mutiUserId 必须写对：0 是主用户，分身要写自己的 userId，否则点击会落回主应用。
     * 分身 alias 与系统原生一致，用 包名#activity#userId（ColorOsAllAppsContent 按三段解析 userId）；
     * 模块 PinnedTarget.Sidebar 的 包名#userId 是另一套 identity，本实现不改动它。
     */
    private fun buildAppItem(
        loader: ClassLoader,
        context: android.content.Context?,
        pkg: String,
        activity: String,
        userId: Int = 0,
        panel: PanelAutoMapResult,
    ): Any? = try {
        val entryDesc = panel.classes.entryBean ?: throw IllegalStateException("EntryBean class unavailable")
        val entryName = panelClassName(entryDesc) ?: throw IllegalStateException("EntryBean class invalid")
        val beanCls = loader.loadClass(entryName)
        val ctorSym = panel.labels.entryFiveArgCtor
            ?: throw NoSuchMethodException("EntryBean 5 参构造未解析")
        val semantics = panel.labels.entryFiveArgCtorParams
        if (semantics.size != ctorSym.params.size) {
            throw IllegalStateException("EntryBean 5 参构造语义顺序未解析")
        }
        val ctor = reflect.findCtor(beanCls, ctorSym) ?: throw NoSuchMethodException("EntryBean 5 参构造未找到")
        val alias = PanelFavoriteEntryPolicy.canonicalAlias(pkg, activity, userId)
        val values = mapOf<String, Any?>(
            "alias" to alias,
            "pkg" to pkg,
            "activity" to activity,
            "type" to 2,
            "mutiUserId" to userId,
            "isCloned" to (userId != 0),
        )
        val args = semantics.map { role -> values[role] ?: throw IllegalStateException("未知构造参数语义 " + role) }
        val bean = ctor.newInstance(*args.toTypedArray())
        // 面板标签取自 ItemBean 的 label 字段（结构解析）；构造出的 bean 不含该字段，需单独写入。
        val label = labelOf(context, pkg)
        if (!label.isNullOrEmpty()) {
            val labelField = panel.labels.entryFields["label"]
            if (labelField != null) reflect.writeInstanceField(bean, labelField, label)
        }
        // 分身图标由系统画角标，主用户不画。侧边栏按 isCloned/mutiUserId 判断，构造时已带上。
        wrapAppLabelData(loader, bean, panel)
    } catch (t: Throwable) {
        d(t) { "buildAppItem fail " + pkg }
        null
    }

    /** 把 EntryBean 包成面板认识的 AppLabelData。 */
    fun wrapAppLabelData(loader: ClassLoader, bean: Any, panel: PanelAutoMapResult): Any? = try {
        val dataDesc = panel.classes.appLabelData ?: return null
        val dataName = panelClassName(dataDesc) ?: return null
        val ald = loader.loadClass(dataName)
        val ctor =
            reflect.findCtor(ald, panel.labels.appLabelCtorEntry)
                ?: ald.declaredConstructors.firstOrNull {
                    it.parameterCount == 1 && it.parameterTypes[0].isInstance(bean)
                }?.apply { isAccessible = true }
        ctor?.newInstance(bean)
    } catch (t: Throwable) {
        d(t) { "wrapAppLabelData fail" }
        null
    }

    /**
     * 造一个和 [template] 同 viewType 的分组标题。
     * 系统按 viewType 字段选布局，复用普通条目枚举值会被当成普通图标；本实现直接拷贝模板的
     * 枚举值，没有模板时回退到 4 个 APK 副本中都保留的标题枚举常量。
     */
    fun makeTitle(loader: ClassLoader, template: Any?, text: String, panel: PanelAutoMapResult): Any? = try {
        val titleDesc = panel.classes.titleLabelData ?: return null
        val titleName = panelClassName(titleDesc) ?: return null
        val cls = loader.loadClass(titleName)
        val ctor = reflect.findCtor(cls, panel.labels.titleCtor)
            ?: throw NoSuchMethodException("TitleLabelData 构造未解析")
        val item = ctor.newInstance(text, text)
        val vtField = panel.labels.viewTypeField
        val templateType =
            if (template != null && vtField != null) {
                reflect.readInstanceField(template, vtField.name)
            } else {
                null
            }
        val type = templateType ?: fallbackTitleViewType(loader, panel)
        if (type != null) {
            val viewType: Any = type
            val setter = panel.labels.setViewType
            val invoked =
                if (setter != null) {
                    runCatching { reflect.invokeMethod(item, cls, setter, viewType); true }.getOrDefault(false)
                } else {
                    false
                }
            if (!invoked && vtField != null) reflect.writeInstanceField(item, vtField.name, viewType)
        }
        d { "made title=" + text + " viewType=" + type }
        item
    } catch (t: Throwable) {
        d(t) { "make title fail" }
        null
    }

    private fun fallbackTitleViewType(loader: ClassLoader, panel: PanelAutoMapResult): Any? {
        val vtField = panel.labels.viewTypeField ?: return null
        val vtName = panelClassName(vtField.type) ?: return null
        val vtCls = runCatching { loader.loadClass(vtName) }.getOrNull() ?: return null
        return runCatching { vtCls.getField("ALL_APP_TABLE_TOOL").get(null) }.getOrNull()
    }

    /** 改写分组标题文本：只写结构解析出的 TitleLabelData text/key 字段。 */
    fun setTitle(item: Any, text: String, panel: PanelAutoMapResult?) {
        try {
            if (panel == null) return
            val textField = panel.labels.textField?.name
            val keyField = panel.labels.keyField?.name
            if (textField != null) reflect.writeInstanceField(item, textField, text)
            if (keyField != null) reflect.writeInstanceField(item, keyField, text)
            d { "title -> " + text }
        } catch (t: Throwable) {
            d(t) { "set title fail" }
        }
    }

    /** 用系统 ToolProxy 取 EntryBean，再包成 AppLabelData。 */
    private fun buildItem(loader: ClassLoader, alias: String, panel: PanelAutoMapResult): Any? = try {
        val toolDesc = panel.classes.toolProxy
        if (toolDesc == null) {
            null
        } else {
            val toolName = panelClassName(toolDesc)
            if (toolName == null) {
                null
            } else {
                val proxyClass = loader.loadClass(toolName)
                val api = panel.toolProxy
                var instance: Any? = null
                val getInstance = api.getInstance
                if (getInstance != null) {
                    instance = runCatching { reflect.invokeMethod(null, proxyClass, getInstance) }.getOrNull()
                }
                if (instance == null) {
                    val singleton = api.singletonField
                    if (singleton != null) {
                        val sf = singleton
                        instance = runCatching { reflect.findFieldByName(proxyClass, sf.name)?.get(null) }.getOrNull()
                    }
                }
                if (instance == null) {
                    val init = api.initInstance
                    if (init != null) {
                        instance = runCatching { reflect.invokeMethod(null, proxyClass, init) }.getOrNull()
                        if (instance == null) {
                            val singleton = api.singletonField
                            if (singleton != null) {
                                val sf = singleton
                                instance = runCatching { reflect.findFieldByName(proxyClass, sf.name)?.get(null) }.getOrNull()
                            }
                        }
                    }
                }
                val inst = instance
                if (inst == null) {
                    null
                } else {
                    val getBean = api.getBean
                    var bean: Any? =
                        if (getBean != null) {
                            runCatching { reflect.invokeMethod(inst, proxyClass, getBean, alias) }.getOrNull()
                        } else {
                            null
                        }
                    // 仅在工具 alias（不含 #）首次未命中时尝试一次按需加载。
                    val load = api.loadIfNeeded
                    if (bean == null && getBean != null && load != null && alias.indexOf('#') < 0 &&
                        toolLoadAttempted.compareAndSet(false, true)
                    ) {
                        runCatching { reflect.invokeMethod(inst, proxyClass, load) }
                        bean = runCatching { reflect.invokeMethod(inst, proxyClass, getBean, alias) }.getOrNull()
                    }
                    if (bean == null) null else wrapAppLabelData(loader, bean, panel)
                }
            }
        }
    } catch (t: Throwable) {
        d(t) { "build fail " + alias }
        null
    }

}

/**
 * 适配器列表的原地改写：把算好的行列表写回面板适配器的数据字段，并统一处理数据变更通知。
 *
 * 改写不更换列表对象：清空并填充原列表，需要可见时才显式 notify 一次，避免重建与掉帧；
 * 适配器的数据观察者会在系统重灌原厂数据时再次调用 [apply] 覆盖回来。
 * 是否需要重排、重排后是否需要通知的判断在 logic/FavoriteGroupStaleCheck。
 *
 * @param panelSource 面板结构解析结果的来源。
 * @param prepared 后台预计算结果。
 * @param cache 落盘还原结果；冷启动时先用它上屏。
 * @param builder 没有预计算结果时按当前列表现场重排。
 * @param filter 按「面板过滤」名单筛选行。
 * @param settings 模块设置；「系统原生」数据源的过滤名单读自该入口。
 * @param log 排障日志；受「诊断模式」控制。
 */
internal class FavoriteGroupAdapterWriter(
    private val panelSource: FavoriteGroupPanelSource,
    private val prepared: FavoriteGroupPreparedState,
    private val cache: FavoriteGroupRowsCache,
    private val builder: FavoriteGroupRowBuilder,
    private val filter: FavoriteGroupRowFilter,
    private val settings: FavoriteGroupSettingsSource,
    private val log: (Throwable?, () -> String) -> Unit,
) {
    private fun d(throwable: Throwable? = null, message: () -> String) = log(throwable, message)

    private val access = FavoriteGroupRowAccess
    private val reflect = FavoriteGroupPanelReflection

    /** 每个 adapter 第一次注入前的原始列表；后续注入都以它为基准。 */
    private val originals = java.util.WeakHashMap<Any, List<*>>()

    /** 最近一次成功重排的结果：重排失败时沿用该结果，不回退为系统原始列表。 */
    @Volatile
    private var lastGood: List<Any?>? = null

    /** 正在由本类广播数据变更；自身触发的 hook 通过 [isNotifying] 去重。 */
    @Volatile
    private var notifying = false

    /** 最近一次注入过的 adapter，用于「算完就地回写」。 */
    private var appliedAdapter: java.lang.ref.WeakReference<Any>? = null

    @Volatile
    private var applyObserverToken: Any? = null
    @Volatile
    private var applyObserver: ((Any) -> Unit)? = null

    /** 最近一次成功重排的结果；尚未成功时为 null。 */
    val lastGoodRows: List<Any?>? get() = lastGood

    /** 最近一次注入过的 adapter；尚未注入或已被回收时为 null。 */
    fun appliedAdapter(): Any? = appliedAdapter?.get()

    /** 算完就地回写后的通知：有观察者时由它决定是否与何时 notify，否则直接 notify。 */
    fun notifyApplied(adapter: Any, context: android.content.Context?) {
        val observer = applyObserver
        if (observer != null) {
            runCatching { observer(adapter) }
                .onFailure { d(it) { "prepareAsync: observer callback fail" } }
        } else {
            notifyAdapter(adapter, context)
        }
    }

    fun isNotifying(): Boolean = notifying

    /** 原地改写后广播一次数据变更；自身触发的 hook 通过 [notifying] 去重。 */
    fun notifyAdapter(adapter: Any, context: android.content.Context? = null): Boolean {
        if (notifying) return false
        val panel = panelSource.resolvePanel(context, allowResolve = false) ?: return false
        val symbol = panel.adapter.notifyDataSetChanged
        val fallback =
            if (symbol == null) {
                adapter.javaClass.methods.firstOrNull { m ->
                    m.name == "notifyDataSetChanged" && m.parameterCount == 0
                }?.apply { isAccessible = true }
            } else {
                null
            }
        if (symbol == null && fallback == null) return false
        notifying = true
        try {
            if (symbol != null) {
                reflect.invokeMethod(adapter, adapter.javaClass, symbol)
            } else {
                fallback?.invoke(adapter)
            }
            d { "notify applied" }
            return true
        } catch (t: Throwable) {
            d(t) { "notify fail" }
            return false
        } finally {
            notifying = false
        }
    }

    /** 面板内容注册的回写观察者：后台算完写入 adapter 后由它决定是否/何时 notify。 */
    fun bindApplyObserver(token: Any, observer: (Any) -> Unit) {
        applyObserverToken = token
        applyObserver = observer
    }

    fun clearApplyObserver(token: Any) {
        if (applyObserverToken === token) {
            applyObserverToken = null
            applyObserver = null
        }
    }

    fun apply(
        adapter: Any,
        context: android.content.Context? = null,
        notify: Boolean = false,
    ): Boolean {
        val startedAt = System.currentTimeMillis()
        appliedAdapter = java.lang.ref.WeakReference(adapter)
        try {
            val resolved = panelSource.resolvePanel(context, allowResolve = false)
            if (resolved == null) {
                d { "apply: panel automap unavailable" }
                return false
            }
            val panel: PanelAutoMapResult = resolved
            val dataField = panel.adapter.dataField
            val field = dataField?.let { reflect.findFieldByName(adapter.javaClass, it.name) }
            if (field == null) {
                d { "apply: adapter data field unavailable" }
                return false
            }
            @Suppress("UNCHECKED_CAST")
            val current = field.get(adapter) as? List<*> ?: return false
            val original =
                originals[adapter] ?: current.toList().also {
                    if (it.isNotEmpty()) originals[adapter] = it
                }
            // 用后台算好的结果；冷启动时先用上次落盘的结果，再退回按当前列表重排。
            val cleaned = prepared.rows
                ?: restoredRowsFor(panel)
                ?: builder.reorder(original, adapter, context, panel)
                ?: lastGood.also {
                    d { "apply: reorder 失败，回落上次结果 " + (it?.size ?: -1) }
                } ?: return false
            if (cleaned == current) {
                lastGood = cleaned
                d { "apply: 已是最新，跳过（size=" + current.size + "）" }
                return false
            }
            // 不换列表对象，原地改这份 ArrayList；需要可见时再显式 notify 一次。
            @Suppress("UNCHECKED_CAST")
            val mutable = current as? MutableList<Any?>
            if (mutable != null) {
                mutable.clear()
                mutable.addAll(cleaned)
                if (notify) notifyAdapter(adapter, context)
            } else {
                field.set(adapter, cleaned)
                if (notify) notifyAdapter(adapter, context)
            }
            lastGood = cleaned
            d { "in-place total=" + cleaned.size +
                    " sameList=" + (mutable != null) +
                    " source=" + (if (prepared.rows != null) "prepared" else "reorder/lastGood") +
                    " notify=" + notify + " cost=" + (System.currentTimeMillis() - startedAt) + "ms" }
            return true
        } catch (t: Throwable) {
            d(t) { "apply fail" }
            return false
        }
    }

    /**
     * 冷启动时的落盘结果：只在预计算结果还是空的时候生效。
     *
     * 只读内存：读盘与反射构造条目全部由后台预热完成，而列表改写在面板打开的关键路径上执行，
     * 在改写路径上等待后台还原会抵销预计算省下的时间。尚未还原好时返回 null，退回按当前列表现场重排：
     * 结果相同，只是这一屏多一次重排。
     */
    private fun restoredRowsFor(panel: PanelAutoMapResult): List<Any?>? {
        val rows = cache.restoredRows ?: return null
        // 每次都给一份新列表：apply 的兜底路径会将 cleaned 直接写入 adapter 字段，
        // 若与常驻的 restored 共用同一个对象，适配器后续的增删会污染缓存。
        val visible = ArrayList(filter.dropHidden(rows, panel))
        prepared.rows = visible
        prepared.at = System.currentTimeMillis()
        d { "apply: 冷启动用落盘结果 size=" + visible.size }
        return visible
    }

    /**
     * 廉价校验：列表长度、条目内容、标题或 adapter.itemCount 任一不一致就重新写入并请求 notify。
     * 返回 true 表示数据被改写或 adapter 计数不一致，调用方应在可见时广播一次。
     */
    fun applyIfStale(adapter: Any, context: android.content.Context? = null): Boolean {
        try {
            val panel = panelSource.resolvePanel(context, allowResolve = false) ?: return false
            val field = panel.adapter.dataField?.let { reflect.findFieldByName(adapter.javaClass, it.name) } ?: return false
            @Suppress("UNCHECKED_CAST")
            val current = field.get(adapter) as? List<*> ?: return false
            val good = lastGood
            val itemCount = access.adapterItemCount(adapter)
            // 内容比对只在已有上次结果时执行；没有上次结果时视为不一致，必须重排一次。
            val contentSame = good != null && contentMatches(current, good, panel)
            val countOk = FavoriteGroupStaleCheck.countMatches(good?.size, itemCount)
            if (FavoriteGroupStaleCheck.isSettled(contentSame, countOk)) {
                d { "stale check: 未变化（size=" + current.size + " count=" + itemCount + "），跳过重排" }
                return false
            }
            val applied = apply(adapter, context)
            val after = runCatching { field.get(adapter) as? List<*> }.getOrNull()
            val afterSame = good != null && after != null && contentMatches(after, good, panel)
            val needNotify = FavoriteGroupStaleCheck.needsNotify(applied, contentSame, countOk, afterSame)
            if (needNotify) {
                d { "stale check: changed size=" + current.size + " count=" + itemCount +
                        " applied=" + applied + " notify=" + needNotify }
            }
            return needNotify
        } catch (t: Throwable) {
            d(t) { "stale check fail" }
            return false
        }
    }

    /**
     * 「系统原生」数据源：不注入收藏/最近，只按「面板过滤」名单剔除原厂列表里的应用。
     *
     * 名单为空或本次没有可剔除项时不触碰系统列表；返回 true 表示原地改写了 adapter，
     * 调用方需要按可见性 requestNotify。
     */
    fun applyHiddenFilter(
        adapter: Any,
        context: android.content.Context? = null,
        notify: Boolean = false,
    ): Boolean {
        try {
            val panel = panelSource.resolvePanel(context, allowResolve = false) ?: return false
            val hidden = settings.hiddenPackages()
            if (hidden.isEmpty()) return false
            val field = panel.adapter.dataField?.let { reflect.findFieldByName(adapter.javaClass, it.name) } ?: return false
            @Suppress("UNCHECKED_CAST")
            val current = field.get(adapter) as? List<*> ?: return false
            val filtered = filter.dropHidden(current, panel)
            if (filtered.size == current.size) return false
            @Suppress("UNCHECKED_CAST")
            val mutable = current as? MutableList<Any?>
            if (mutable != null) {
                mutable.clear()
                mutable.addAll(filtered)
                if (notify) notifyAdapter(adapter, context)
            } else {
                field.set(adapter, filtered)
                if (notify) notifyAdapter(adapter, context)
            }
            d { "system-native filter dropped=" + (current.size - filtered.size) }
            return true
        } catch (t: Throwable) {
            d(t) { "system-native filter fail" }
            return false
        }
    }

    private fun contentMatches(a: List<*>, b: List<*>, panel: PanelAutoMapResult): Boolean =
        FavoriteGroupRowRules.contentMatches(a, b) { access.itemSignature(it, panel) }
}

/** 侧边栏收藏设置 XML 的固定路径；上下文取不到 files 目录时使用。 */
private val XML = File("/data/user/0/com.coloros.smartsidebar/files/edge_panel/coloros_ep_entry_user.xml")

/**
 * 行列表的构造：按收藏顺序来源挑出收藏条目，补上「最近」条目，再加上两个分组标题。
 *
 * 两条路径：
 * - [buildRows] 不依赖当前列表，在后台线程按收藏顺序来源逐个构造条目，并把结果落盘；
 * - [reorder] 以面板当前列表为素材，在主线程按用户 XML 的顺序重排，列表里取不到的条目才构造。
 *
 * 收藏顺序来源的优先级与条目构造后的结论在 logic/FavoriteGroupFavoriteOrder；
 * 行元素的构造由 [FavoriteGroupRowFactory] 完成。
 *
 * @param factory 行元素的构造。
 * @param usage 「最近」用量统计的缓存与查询。
 * @param recents system_server 推送的最近任务。
 * @param filter 按「面板过滤」名单与别名白名单筛选行。
 * @param settings 模块设置；置顶项兜底来源读自该入口。
 * @param cache 行结果落盘。
 * @param log 排障日志；受「诊断模式」控制。
 */
internal class FavoriteGroupRowBuilder(
    private val factory: FavoriteGroupRowFactory,
    private val usage: FavoriteGroupUsageCache,
    private val recents: FavoriteGroupRecentsSync,
    private val filter: FavoriteGroupRowFilter,
    private val settings: FavoriteGroupSettingsSource,
    private val cache: FavoriteGroupRowsCache,
    private val log: (Throwable?, () -> String) -> Unit,
) {
    private fun d(throwable: Throwable? = null, message: () -> String) = log(throwable, message)

    private val access = FavoriteGroupRowAccess

    /**
     * 纯数据构造：只看用户设置 XML（或默认资源/置顶兜底）与最近使用，不依赖当前列表内容。
     * 在后台线程调用，主线程只负责把结果原地写进 adapter 的列表。
     */
    fun buildRows(
        loader: ClassLoader,
        context: android.content.Context?,
        panel: PanelAutoMapResult,
        forceUsage: Boolean = false,
    ): List<Any?>? {
        var picked: List<Any?> = emptyList()
        var usedSource: String? = null
        for (candidate in favoriteOrders(context)) {
            // 稳定去重：重复 alias 不应被误判为「有条目构造失败」。
            val order = candidate.specs.distinctBy { it.alias }
            if (order.isEmpty()) continue
            val built = ArrayList<Any?>(order.size)
            var missing = 0
            var missingTools = 0
            for (spec in order) {
                val item = factory.buildFavoriteItem(loader, context, spec, panel)
                if (item == null) {
                    missing++
                    if (PanelFavoriteEntryPolicy.resolve(spec)?.isTool == true) missingTools++
                    continue
                }
                built.add(item)
            }
            if (missing > 0) {
                d { "buildRows: source=" + candidate.source + " 缺失=" + missing + " 合计=" + order.size }
            }
            // 进程刚起时工具代理与工具助手尚未初始化，造不出工具类条目（只剩应用类）；
            // 权威来源缺工具条目的结果不采用，否则收藏条目缺失且无标签。
            val verdict = FavoriteGroupFavoriteOrder.verdict(missingTools, built.size, candidate.strictToolCheck)
            if (verdict == FavoriteBuildVerdict.REJECT) {
                d { "buildRows: 收藏工具不完整 source=" + candidate.source + " missing=" + missing }
                return null
            }
            if (verdict == FavoriteBuildVerdict.ACCEPT) {
                picked = built.distinctBy { access.aliasOf(it, panel) }
                usedSource = candidate.source
                break
            }
        }
        val recent = recentItems(loader, context, panel, forceUsage)
        // 收藏区先按「面板过滤」名单剔除应用，再用它的别名给「最近」去重：
        // 收藏里已经出现过的条目不该在最近里再出现一次。
        val favoriteRows = filter.dropHidden(picked, panel)
        val favoriteAliases = favoriteRows.mapNotNull { access.aliasOf(it, panel) }
        val recentRows = filter.dropHidden(recent, panel)
        val recentKept = filter.keepByAlias(
            recentRows,
            io.github.hoerire.free.logic.sidebar.PanelListPolicy.dedupeRecent(
                recentRows.mapNotNull { access.aliasOf(it, panel) },
                favoriteAliases,
            ),
            panel,
        )
        val out = ArrayList<Any?>(favoriteRows.size + recentKept.size + 2)
        if (favoriteRows.isNotEmpty()) {
            factory.makeTitle(loader, null, FavoriteGroupTitles.FAVORITE, panel)?.let { out.add(it) }
            out.addAll(favoriteRows)
        }
        if (recentKept.isNotEmpty()) {
            factory.makeTitle(loader, null, FavoriteGroupTitles.RECENT, panel)?.let { out.add(it) }
            out.addAll(recentKept)
        }
        if (out.isEmpty()) {
            d { "buildRows: 收藏与最近均为空 source=" + usedSource }
            return null
        }
        // 行结果落盘：下次冷启动先用它上屏，不用再等 XML 与 UsageStats。
        cache.persistRows(context, panel, out)
        d { "buildRows: source=" + usedSource + " 收藏=" + picked.size + " 最近=" + recent.size + " 合计=" + out.size }
        return out
    }

    /** 按收藏顺序来源重排当前列表；没有可用来源或结果为空时返回 null。 */
    fun reorder(data: List<*>, source: Any, context: android.content.Context?, panel: PanelAutoMapResult): List<Any?>? {
        // 优先复用系统主面板 UserListAdapter 的行数据（结构解析出的数据字段），仅重命名两个分组标题。
        systemPanelRows(panel)?.let { rows ->
            val cleaned = normalize(filter.dropHidden(rows, panel), panel)
            val titles = cleaned.filter { access.isTitleRow(it, panel) }
            d { "rows=" + cleaned.size + " titles=" + titles.size }
            // 日志显示主面板行数据可能没有分组标题行（titles=0，只有工具区条目和占位项），
            // 只有它确实带分组标题时才整份采用。
            if (FavoriteGroupRowRules.adoptsSystemRows(cleaned.size, titles.size)) {
                for ((index, text) in FavoriteGroupRowRules.titleRenames(hasFavoriteSection = true)) {
                    titles.getOrNull(index)?.let { factory.setTitle(it, text, panel) }
                }
                return cleaned
            }
        }
        return reorderByUserXml(data, source, context, panel)
    }

    /** 去掉没有后续应用条目的空标题；其余原样保留。 */
    private fun normalize(rows: List<Any?>, panel: PanelAutoMapResult): List<Any?> =
        FavoriteGroupRowRules.dropEmptyTitles(
            rows,
            isTitle = { access.isTitleRow(it, panel) },
            isApp = { access.isAppRow(it, panel) },
        )

    /** 系统主面板的数据：扫描所有窗口，找结构解析出的 UserListAdapter 数据字段。 */
    private fun systemPanelRows(panel: PanelAutoMapResult): List<Any?>? {
        try {
            val ulaDesc = panel.classes.userListAdapter
            if (ulaDesc == null) {
                d { "UserListAdapter class unavailable" }
                return null
            }
            val ulaName = panelClassName(ulaDesc) ?: return null
            val ulaData = panel.userListAdapter.dataField
            if (ulaData == null) {
                d { "UserListAdapter data field unavailable" }
                return null
            }
            val wmg = Class.forName("android.view.WindowManagerGlobal")
            val instance = wmg.getMethod("getInstance").invoke(null)
            val field = wmg.getDeclaredField("mViews").apply { isAccessible = true }
            val views = field.get(instance) as? List<*> ?: return null
            for (view in views) {
                if (view !is android.view.View) continue
                val adapter = findAdapter(view) ?: continue
                if (adapter.javaClass.name != ulaName) continue
                val rows = access.panelDataOf(adapter, ulaData.name)
                if (rows != null) {
                    d { "userListRows=" + rows.size }
                    return rows
                }
            }
            d { "UserListAdapter not found" }
            return null
        } catch (t: Throwable) {
            d(t) { "panel rows fail" }
            return null
        }
    }

    private fun findAdapter(view: android.view.View): Any? {
        if (view is android.view.ViewGroup) {
            for (i in 0 until view.childCount) {
                findAdapter(view.getChildAt(i))?.let { return it }
            }
        }
        return runCatching { view.javaClass.getMethod("getAdapter").invoke(view) }.getOrNull()
    }

    private fun reorderByUserXml(data: List<*>, source: Any, context: android.content.Context?, panel: PanelAutoMapResult): List<Any?>? {
        try {
            @Suppress("UNCHECKED_CAST")
            val items = data as List<Any?>
            val byAlias = HashMap<String, Any?>()
            for (item in items) {
                val alias = access.aliasOf(item, panel) ?: continue
                byAlias.putIfAbsent(alias, item)
            }
            // 列表对象本身是 java.util.ArrayList（boot loader），类加载器必须取条目自己的，
            // 否则加载 OEM 类会 ClassNotFoundException。
            val loader = items.firstOrNull { it != null }?.javaClass?.classLoader
                ?: source.javaClass.classLoader
            for (candidate in favoriteOrders(context)) {
                val order = candidate.specs.distinctBy { it.alias }
                if (order.isEmpty()) continue
                val picked = order.mapNotNull { spec ->
                    factory.findExistingRow(byAlias, spec) ?: factory.buildFavoriteItem(loader, context, spec, panel)
                }.distinctBy { access.aliasOf(it, panel) }
                if (picked.isEmpty()) {
                    d { "no match source=" + candidate.source + " order=" + order.size + " data=" + items.size }
                    continue
                }
                val groupTitles = items.filter { access.isTitleRow(it, panel) }
                val head = groupTitles.getOrNull(0)
                val second = groupTitles.getOrNull(1)
                // 收藏段先按「面板过滤」名单剔除应用，再用它的别名给「最近」去重，规则与 buildRows 相同。
                val favoriteRows = filter.dropHidden(picked, panel)
                val favoriteAliases = favoriteRows.mapNotNull { access.aliasOf(it, panel) }
                // 最近打开：直接采用侧边栏基于「使用情况访问权限」统计出的名单。
                val recentItems = recentItems(loader, context, panel)
                d { "picked=" + picked.size + " recent=" + recentItems.size +
                    " second=" + (second != null) + " source=" + candidate.source }
                d { "recentAliases=" + recentItems.mapNotNull { access.aliasOf(it, panel) } }
                // ColorOS 15 的系统全部应用列表没有分组标题行（日志显示 titles=0），因此自行构造收藏标题；
                // 否则最近标题会被分组标题改名逻辑误当成收藏标题。
                val favoriteTitle = head ?: factory.makeTitle(loader, null, FavoriteGroupTitles.FAVORITE, panel)
                val out = ArrayList<Any?>(picked.size + recentItems.size + 2)
                var favoriteTitleAdded = false
                if (favoriteRows.isNotEmpty()) {
                    favoriteTitle?.let {
                        out.add(it)
                        favoriteTitleAdded = true
                    }
                    out.addAll(favoriteRows)
                }
                // 最近：先按「面板过滤」名单剔除应用，再去掉收藏区已有的条目（菜单固定项不参与）。
                val recentVisible = filter.dropHidden(recentItems, panel)
                val recentKept = filter.keepByAlias(
                    recentVisible,
                    io.github.hoerire.free.logic.sidebar.PanelListPolicy.dedupeRecent(
                        recentVisible.mapNotNull { access.aliasOf(it, panel) },
                        favoriteAliases,
                    ),
                    panel,
                )
                if (recentKept.isNotEmpty()) {
                    // 用与「收藏」相同的模板新建标题，保证该标题一定按标题布局渲染。
                    val recentTitle = factory.makeTitle(loader, head ?: favoriteTitle, FavoriteGroupTitles.RECENT, panel) ?: second
                    recentTitle?.let { out.add(it) }
                    out.addAll(recentKept)
                }
                // 标题后面没有应用条目会多出一个可展开箭头，空分组直接去掉。
                val cleaned = FavoriteGroupRowRules.dropEmptyTitles(
                    out,
                    isTitle = { access.isTitleRow(it, panel) },
                    isApp = { access.isAppRow(it, panel) },
                )
                if (cleaned.isEmpty()) {
                    d { "reorderByUserXml: source=" + candidate.source + " 结果为空" }
                    continue
                }
                // 分组标题：收藏段与最近段。只有确实加入了收藏段时才把第一个标题改为「收藏」。
                val titles = cleaned.filter { access.isTitleRow(it, panel) }
                for ((index, text) in FavoriteGroupRowRules.titleRenames(favoriteTitleAdded)) {
                    titles.getOrNull(index)?.let { factory.setTitle(it, text, panel) }
                }
                return cleaned
            }
            d { "reorderByUserXml: 无可用收藏来源 data=" + items.size }
            return null
        } catch (t: Throwable) {
            d(t) { "reorder fail" }
            return null
        }
    }

    /**
     * 「最近打开的应用」：侧边栏本身就是按「使用情况访问权限」统计的，
     * 本实现用同一个 UsageStatsManager 查，按最后使用时间倒序，再映射成面板条目。
     *
     * 分身（u998 / u999）与主应用包名相同：UsageStats 的事件只带包名，分身在这一步
     * 就会和主应用合并。因此分身只能靠 system_server 推送的那一份（带 userId）补齐。
     */
    private fun recentItems(
        loader: ClassLoader,
        context: android.content.Context?,
        panel: PanelAutoMapResult,
        forceUsage: Boolean = false,
    ): List<Any?> {
        if (context == null) {
            d { "recent: no context" }
            return emptyList()
        }
        val manager = context.getSystemService(android.app.usage.UsageStatsManager::class.java)
        if (manager == null) {
            d { "recent: no UsageStatsManager" }
            return emptyList()
        }
        val end = System.currentTimeMillis()
        // 合并规则见 FavoriteGroupRecentRefs.merge：推送在前补齐游戏与分身，用量统计在后。
        // 用量统计走缓存（进程内 + 落盘）：过期后先用旧结果上屏，重查交给后台 prepareAsync。
        val ordered = FavoriteGroupRecentRefs.merge(recents.recentPackages(), usage.cachedRecentRefs(manager, context, end, forceUsage))
        d { "usage pkgs=" + ordered.size + " " + ordered.map { it.key }.take(12) }
        val self = context.packageName
        val picked = ordered.asSequence()
            // 侧边栏进程自身不出现在「最近」里。
            .filterNot { it.packageName == self }
            .mapNotNull { ref -> factory.buildRecentItem(loader, context, ref, panel) }
            .toList()
            // 分身与主应用的 alias 必须不同：分身的 alias 是 包名#userId，主应用是 包名#activity。
            .distinctBy { access.aliasOf(it, panel) }
        d { "recent built=" + picked.size + " " + picked.mapNotNull { access.aliasOf(it, panel) }.take(12) }
        return picked
    }

    /**
     * 收藏顺序候选列表，按优先级排列；三个来源各读取一次，顺序见 [FavoriteGroupFavoriteOrder.candidates]。
     */
    private fun favoriteOrders(context: android.content.Context?): List<FavoriteOrder> =
        FavoriteGroupFavoriteOrder.candidates(
            userXml = { readUserXmlOrder(context) },
            defaultResource = { readDefaultResourceOrder(context) },
            modulePinned = { readPinnedOrder() },
        )

    private fun userXmlFile(context: android.content.Context?): File =
        context?.filesDir?.let { File(it, "edge_panel/coloros_ep_entry_user.xml") } ?: XML

    /** 按文件里的先后顺序返回收藏条目属性（工具 0 / 应用与快捷入口 2），保留分身相关字段。 */
    private fun readUserXmlOrder(context: android.content.Context?): List<FavoriteItemSpec>? = try {
        val file = userXmlFile(context)
        if (!file.exists()) {
            d { "xml missing: " + file }
            null
        } else {
            val specs = PanelFavoriteEntryPolicy.parseUserXml(file.readText())
            if (specs.isEmpty()) {
                d { "xml empty: " + file }
                null
            } else {
                specs
            }
        }
    } catch (t: Throwable) {
        d(t) { "read xml fail" }
        null
    }

    /**
     * 读取侧边栏 APK 自带的默认 coloros_ep_entry_user 资源（ColorOS 15/17 都在，
     * 15 的默认收藏就是这份；list 的 type 为 normal / exp / light 时优先取 normal）。
     * 资源按当前侧边栏上下文自己的 packageName 查找，不按包名硬编码。
     */
    private fun readDefaultResourceOrder(context: android.content.Context?): List<FavoriteItemSpec>? {
        val ctx = context ?: return null
        val res = ctx.resources
        val id = runCatching {
            res.getIdentifier("coloros_ep_entry_user", "xml", ctx.packageName)
        }.getOrDefault(0)
        if (id == 0) {
            d { "default xml resource unavailable package=" + ctx.packageName }
            return null
        }
        var opened: android.content.res.XmlResourceParser? = null
        return try {
            val parser = res.getXml(id)
            opened = parser
            val collector = FavoriteGroupDefaultListCollector()
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> {
                        when (parser.name?.lowercase().orEmpty()) {
                            "list" -> collector.onListStart(
                                parser.getAttributeValue(null, "type")?.lowercase().orEmpty(),
                            )
                            "item" -> {
                                val map = HashMap<String, String>()
                                for (i in 0 until parser.attributeCount) {
                                    map[parser.getAttributeName(i).lowercase()] = parser.getAttributeValue(i)
                                }
                                collector.onItemStart(map)
                            }
                        }
                    }
                    XmlPullParser.TEXT -> collector.onText(parser.text.orEmpty())
                    XmlPullParser.END_TAG -> {
                        when (parser.name?.lowercase().orEmpty()) {
                            "item" -> collector.onItemEnd()
                            "list" -> collector.onListEnd()
                        }
                    }
                }
                event = parser.next()
            }
            val chosen = collector.result()
            if (chosen == null) {
                d { "default xml resource empty keys=" + collector.keys() }
                null
            } else {
                d { "default xml resource specs=" + chosen.size + " lists=" + collector.sizes() }
                chosen
            }
        } catch (t: Throwable) {
            d(t) { "read default xml resource fail" }
            null
        } finally {
            runCatching { opened?.close() }
        }
    }

    /** 模块自己的置顶项映射成收藏条目（仅在系统用户 XML 与默认资源都不可用时兜底）。 */
    private fun readPinnedOrder(): List<FavoriteItemSpec>? {
        val snapshot = settings.snapshot() ?: return null
        val targets = snapshot.pinnedTargets + snapshot.alternatePinnedTargets
        if (targets.isEmpty()) return null
        val specs = PanelFavoriteEntryPolicy.fromPinnedTargets(targets)
        if (specs.isEmpty()) return null
        d { "pinned fallback targets=" + targets.size + " specs=" + specs.size }
        return specs
    }
}

/**
 * 面板行元素的只读访问：判断行类型，读取条目的 bean、别名、包名、标题文本与内容签名。
 *
 * 行元素是侧边栏的原生 bean：应用条目是包着 EntryBean 的 AppLabelData，分组标题是 TitleLabelData。
 * 字段名与类名全部取自结构解析结果（PanelAutoMapResult）；取不到时返回 null，由调用方决定降级。
 */
internal object FavoriteGroupRowAccess {
    private val reflect = FavoriteGroupPanelReflection

    fun adapterItemCount(adapter: Any): Int? =
        runCatching { adapter.javaClass.getMethod("getItemCount").invoke(adapter) as? Int }.getOrNull()

    fun panelDataOf(adapter: Any, dataFieldName: String): List<Any?>? {
        val field = reflect.findFieldByName(adapter.javaClass, dataFieldName) ?: return null
        @Suppress("UNCHECKED_CAST")
        return runCatching { field.get(adapter) as? List<Any?> }.getOrNull()
    }

    fun entryBeanOf(item: Any?, panel: PanelAutoMapResult): Any? {
        if (item == null) return null
        val beanField = panel.labels.entryBeanField ?: return null
        val field = reflect.findFieldByName(item.javaClass, beanField.name) ?: return null
        return runCatching { field.get(item) }.getOrNull()
    }

    fun aliasOf(item: Any?, panel: PanelAutoMapResult?): String? = try {
        if (panel == null) {
            null
        } else {
            val bean = entryBeanOf(item, panel) ?: return null
            val aliasField = panel.labels.entryFields["alias"] ?: return null
            reflect.readInstanceField(bean, aliasField) as? String
        }
    } catch (_: Throwable) {
        null
    }

    /**
     * 条目所属包名。
     *
     * 优先读 EntryBean 的 pkg 字段；取不到时退回 alias 前缀：
     * 主应用的 alias 是 包名#Activity，分身是 包名#Activity#userId（旧推送别名 包名#userId），都在第一个 # 之前。
     */
    fun packageOf(item: Any?, panel: PanelAutoMapResult?): String? {
        val fromBean =
            try {
                val bean = if (panel != null) entryBeanOf(item, panel) else null
                val pkgField = panel?.labels?.entryFields?.get("pkg")
                if (bean != null && pkgField != null) {
                    reflect.readInstanceField(bean, pkgField) as? String
                } else {
                    null
                }
            } catch (_: Throwable) {
                null
            }
        if (!fromBean.isNullOrEmpty()) return fromBean
        return aliasOf(item, panel)?.substringBefore('#')?.takeIf { it.isNotEmpty() }
    }

    /** 标题行的文本：优先 text 字段，取不到退回 key（两者都写着分组名）。 */
    fun titleTextOf(item: Any?, panel: PanelAutoMapResult): String? {
        if (item == null) return null
        val name = panel.labels.textField?.name ?: panel.labels.keyField?.name ?: return null
        return (reflect.readInstanceField(item, name) as? String)?.takeIf { it.isNotEmpty() }
    }

    fun isTitleRow(item: Any?, panel: PanelAutoMapResult): Boolean {
        if (item == null) return false
        val desc = panel.classes.titleLabelData ?: return false
        val name = panelClassName(desc) ?: return false
        return item.javaClass.name == name
    }

    fun isAppRow(item: Any?, panel: PanelAutoMapResult): Boolean {
        if (item == null) return false
        val desc = panel.classes.appLabelData ?: return false
        val name = panelClassName(desc) ?: return false
        return item.javaClass.name == name
    }

    fun itemSignature(item: Any?, panel: PanelAutoMapResult): String {
        if (item == null) return "null"
        if (isTitleRow(item, panel)) {
            val text = panel.labels.textField?.name?.let { reflect.readInstanceField(item, it) }?.toString()
                ?: panel.labels.keyField?.name?.let { reflect.readInstanceField(item, it) }?.toString()
                ?: "?"
            return "T:" + text
        }
        aliasOf(item, panel)?.let { return "A:" + it }
        return "C:" + item.javaClass.name
    }

}

/**
 * 面板行列表的两种筛选：按「面板过滤」名单剔除应用条目，按别名白名单保留条目。
 *
 * 判断在 logic/FavoriteGroupRowRules；本类只负责读取条目的包名与别名、取当前隐藏名单并输出日志。
 *
 * @param settings 模块设置的读取入口。
 * @param log 排障日志；受「诊断模式」控制。
 */
internal class FavoriteGroupRowFilter(
    private val settings: FavoriteGroupSettingsSource,
    private val log: (Throwable?, () -> String) -> Unit,
) {
    private fun d(throwable: Throwable? = null, message: () -> String) = log(throwable, message)

    private val access = FavoriteGroupRowAccess

    /** 按允许的别名白名单保留条目，顺序跟随原列表。 */
    fun keepByAlias(items: List<Any?>, allowed: List<String>, panel: PanelAutoMapResult): List<Any?> =
        FavoriteGroupRowRules.keepByAlias(items, allowed) { access.aliasOf(it, panel) }

    /** 按面板过滤名单剔除应用；非应用条目（分组标题、工具）原样保留。 */
    fun dropHidden(items: List<Any?>, panel: PanelAutoMapResult): List<Any?> {
        val kept = FavoriteGroupRowRules.dropHidden(items, settings.hiddenPackages()) { access.packageOf(it, panel) }
        if (kept.dropped > 0) d { "hidden dropped=" + kept.dropped }
        return kept.rows
    }
}

/** 行结果落盘文件名。 */
private const val ROWS_CACHE_FILE = "free_panel_rows_v1.txt"

/** 冷启动还原的最小重试间隔（毫秒）：工具代理未就绪时首次还原会失败，间隔后再试，避免连续重建整份条目。 */
private const val RESTORE_RETRY_INTERVAL_MS = 500L

/**
 * 还原连续失败到这个次数就放弃，下次进程重启再试。
 *
 * 失败几乎只发生在进程刚起、工具代理尚未初始化的时候：收藏里的工具条目构造不出来就整份放弃。
 * 触发点只有后台的预热与预计算，列表改写不参与重试，因此放宽次数不会拖慢主线程。
 */
private const val MAX_RESTORE_FAILURES = 8

/**
 * 行结果的落盘与还原：把「收藏 + 最近」的行描述写入侧边栏进程的缓存文件，冷启动时按描述重新构造行。
 *
 * 还原只做反射构造，不读 XML、不查 UsageStats，因此进程一被拉起就能在后台完成；
 * 打开面板时主线程只读内存中的还原结果。格式与分段规则在 logic/FavoriteGroupRowCache。
 *
 * @param factory 按标题文本与别名构造行元素。
 * @param cacheFiles 落盘缓存文件。
 * @param log 排障日志；受「诊断模式」控制。
 */
internal class FavoriteGroupRowsCache(
    private val factory: FavoriteGroupRowFactory,
    private val cacheFiles: FavoriteGroupCacheFiles,
    private val log: (Throwable?, () -> String) -> Unit,
) {
    private fun d(throwable: Throwable? = null, message: () -> String) = log(throwable, message)

    private val access = FavoriteGroupRowAccess
    private val reflect = FavoriteGroupPanelReflection

    /** 落盘行结果的冷启动还原：只在预计算结果还是空的时候用它上屏。 */
    @Volatile
    private var restored: List<Any?>? = null

    /** 上次还原尝试的时间：失败后隔一段时间再试，成功或文件不存在则不再试。 */
    private var restoreAttemptedAt = 0L
    @Volatile
    private var restoreSettled = false
    private var restoreFailures = 0
    private val restoreLock = Any()

    /** 上一次落盘的行描述：内容没变就不再写盘（一次打开会重算好几次）。 */
    private var lastPersistedRows: String? = null

    /** 已还原的行结果；尚未还原或已放弃时为 null。 */
    val restoredRows: List<Any?>? get() = restored

    /**
     * 行结果落盘：只记「显示什么」（标题文本 + 条目 alias），不记宿主 bean 本身。
     *
     * 冷启动时按同一套反射重新造 bean，可以省掉读 XML 与查 UsageStats 两段开销。
     * 任一行取不到标题文本或 alias 时整份不写：半份缓存会在还原时被当成完整结果。
     */
    fun persistRows(
        context: android.content.Context?,
        panel: PanelAutoMapResult,
        rows: List<Any?>,
    ) {
        val file = cacheFiles.cacheFile(context, ROWS_CACHE_FILE) ?: return
        val now = System.currentTimeMillis()
        val encoder = FavoriteRowsEncoder()
        for (item in rows) {
            if (access.isTitleRow(item, panel)) {
                val text = access.titleTextOf(item, panel) ?: return
                val type = panel.labels.viewTypeField?.let { field ->
                    (reflect.readInstanceField(item!!, field.name) as? Enum<*>)?.name
                }.orEmpty()
                encoder.addTitle(text, type)
            } else {
                encoder.addEntry(access.aliasOf(item, panel) ?: return)
            }
        }
        val body = encoder.encode()
        // 内容没变就不写盘：一次打开面板会重算好几次，写盘只落在内容变化的那一次。
        if (body == lastPersistedRows) return
        lastPersistedRows = body
        cacheFiles.writeAtomically(file, FavoriteGroupRowCache.fileContent(now, body))
        d { "rows cache saved=" + rows.size }
    }

    /**
     * 落盘行结果的还原入口：进程内只读一次盘，之后走内存。
     *
     * 只做反射构造（不读 XML、不查 UsageStats），所以主线程也能用；
     * 收藏段构造不出来（工具代理尚未初始化）时整份放弃，避免出现半份收藏。
     */
    fun ensureRestoredRows(
        loader: ClassLoader,
        context: android.content.Context?,
        panel: PanelAutoMapResult,
    ): List<Any?>? {
        restored?.let { return it }
        if (restoreSettled) return null
        synchronized(restoreLock) {
            restored?.let { return it }
            if (restoreSettled) return null
            val now = System.currentTimeMillis()
            if (now - restoreAttemptedAt < RESTORE_RETRY_INTERVAL_MS) return null
            restoreAttemptedAt = now
            val file = cacheFiles.cacheFile(context, ROWS_CACHE_FILE) ?: return null
            val rows = try {
                if (!file.exists()) {
                    // 没有缓存就彻底不再试：这台设备上从未成功落盘过。
                    restoreSettled = true
                    return null
                }
                restoreRows(file.readLines(), loader, context, panel)
            } catch (t: Throwable) {
                d(t) { "rows restore fail" }
                null
            }
            if (rows == null) {
                // 连续几次都构造不出来就放弃：进程刚起时工具代理尚未初始化，收藏里的工具条目
                // 会构造失败；间隔后再试，不能无限重试。
                restoreFailures++
                if (restoreFailures >= MAX_RESTORE_FAILURES) restoreSettled = true
                d { "rows restore 未采用，等下次重试 failures=" + restoreFailures }
                return null
            }
            restored = rows
            restoreSettled = true
            d { "rows restored=" + rows.size }
            return rows
        }
    }

    /** 按落盘的行描述重建列表；格式见 [FavoriteGroupRowCache]。 */
    private fun restoreRows(
        lines: List<String>,
        loader: ClassLoader,
        context: android.content.Context?,
        panel: PanelAutoMapResult,
    ): List<Any?>? {
        val cached = when (val decoded = FavoriteGroupRowCache.decode(lines, System.currentTimeMillis())) {
            null -> return null
            is FavoriteRowsDecode.Expired -> {
                d { "rows cache expired age=" + decoded.ageMs + "ms" }
                return null
            }
            is FavoriteRowsDecode.Valid -> decoded.lines
        }
        val out = ArrayList<Any?>(lines.size - 2)
        var sawTitle = false
        for (line in cached) {
            when (line) {
                is FavoriteRowLine.Title -> {
                    val title = factory.makeTitle(loader, null, line.text, panel) ?: return null
                    if (line.viewType.isNotEmpty()) factory.applyTitleViewType(title, line.viewType, loader, panel)
                    out.add(title)
                    sawTitle = true
                }
                is FavoriteRowLine.Entry -> {
                    val item = factory.buildAliasItem(loader, context, line.alias, panel)
                    // 收藏段一条都不能少，否则面板会缺图标，宁可退回现场重排；
                    // 最近段允许个别条目缺失（应用已卸载、快捷入口失效）。
                    if (item == null && line.favorite) return null
                    item?.let { out.add(it) }
                }
            }
        }
        if (!sawTitle || out.size < FavoriteGroupRowCache.MIN_ROWS) return null
        return out
    }
}
