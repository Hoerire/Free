package io.github.hoerire.free.platform.coloros

import android.content.Context
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.core.view.isNotEmpty
import io.github.hoerire.free.apps.SidebarAutoMapResult
import io.github.hoerire.free.config.PanelDataSource
import io.github.hoerire.free.logic.PanelEntryLaunchPolicy
import io.github.hoerire.free.window.AllAppsPanelGeometry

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
