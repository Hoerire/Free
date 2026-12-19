package io.github.hoerire.free.apps

import io.github.hoerire.free.logic.PanelAutoMapRules

/**
 * 「更多」面板（AllAppPanelView / SearchHelper / AllAppRecyclerAdapter / AllAppDataHandlerImpl）
 * 的结构化 dex 解析结果。
 *
 * 所有成员名都只由类路径 + 签名 + 字段类型 + 字节码/常量证据推导，不按业务方法名兜底。
 */
internal data class PanelSymbol(
val owner: String,
val name: String,
val params: List<String>,
val ret: String,
val isStatic: Boolean,
)

internal data class PanelField(
val owner: String,
val name: String,
val type: String,
val isStatic: Boolean,
)

internal data class PanelClasses(
val allPanel: String? = null,
val searchHelper: String? = null,
val viewDataHandler: String? = null,
val panelMain: String? = null,
val userPanel: String? = null,
val appLabelData: String? = null,
val titleLabelData: String? = null,
val entryBean: String? = null,
val toolProxy: String? = null,
val launcherProxy: String? = null,
val userListAdapter: String? = null,
)

internal data class PanelConstruction(
/** 直接构造（存在 <init>(Context) 时可用，否则为 null）。 */
val directCtor: PanelSymbol? = null,
/** 宿主内含 new-instance AllAppPanelView 的方法（现代布局为 startEnter…，ColorOS 15 为 UserPanelView.v0）。 */
val hostFactory: PanelSymbol? = null,
/** 宿主工厂方法所在类上可用的 View 构造（脱离窗口的 UserPanelView 实例；现代布局为 (Context)，ColorOS 15 为 (Context, int)）。 */
val hostCtor: PanelSymbol? = null,
/** 宿主 UserPanelView 上的 AllAppPanelView 字段。 */
val hostAllPanelField: PanelField? = null,
/** 宿主 UserPanelView 上的 AllAppPanelView getter。 */
val hostAllPanelGetter: PanelSymbol? = null,
/** 宿主 v0/内联创建后延迟自动展示原生全部应用面板时读取的 UserPanelView 布尔守卫字段。 */
val hostShowGuardField: PanelField? = null,
)

internal data class PanelViewApi(
val allAppAdapter: PanelSymbol? = null,
val searchHelper: PanelSymbol? = null,
val showAllPanel: PanelSymbol? = null,
val cancelSearch: PanelSymbol? = null,
)

internal data class SearchApi(
val currentDataList: PanelSymbol? = null,
val currentDataListDelegateField: PanelField? = null,
val appDataHandlerGetter: PanelSymbol? = null,
val appDataHandlerDelegateField: PanelField? = null,
val loadData: PanelSymbol? = null,
val stopLoadData: PanelSymbol? = null,
val searchStateGetter: PanelSymbol? = null,
val searchStateField: PanelField? = null,
val consumerField: PanelField? = null,
)

internal data class AdapterApi(
val dataField: PanelField? = null,
val itemClickField: PanelField? = null,
val observerClass: String? = null,
val observerOnChanged: String? = null,
val observerOnItemRangeInserted: String? = null,
/** RecyclerView.Adapter 超类链上的 notifyDataSetChanged / notifyItemRangeInserted / registerAdapterDataObserver（框架契约名保留）。 */
val notifyDataSetChanged: PanelSymbol? = null,
val notifyItemRangeInserted: PanelSymbol? = null,
val registerAdapterDataObserver: PanelSymbol? = null,
/** RecyclerView.Adapter 超类链上全部框架数据通知方法（notifyDataSetChanged / notifyItemChanged / notifyItemRemoved / notifyItemMoved / notifyItemRange* 等）。 */
val notifyMethods: List<PanelSymbol> = emptyList(),
)

internal data class DataHandlerApi(
val subscribe: PanelSymbol? = null,
val clickDispatch: PanelSymbol? = null,
val disposableField: PanelField? = null,
)

internal data class ViewDataHandlerApi(
val singletonField: PanelField? = null,
val panelMainField: PanelField? = null,
val panelMainGetter: PanelSymbol? = null,
val residentField: PanelField? = null,
val residentGetter: PanelSymbol? = null,
val showPanel: PanelSymbol? = null,
val stateType: String? = null,
/** 宿主重建 PanelMainView 的方法（含 new-instance 面板主视图并写回静态字段）。 */
val panelMainBuilder: PanelSymbol? = null,
)

internal data class MainPanelApi(
val stateGetter: PanelSymbol? = null,
val panelGetter: PanelSymbol? = null,
val isLeftGetter: PanelSymbol? = null,
val stateType: String? = null,
val stateCandidates: List<String> = emptyList(),
/** 宿主创建/显示 AllAppPanelView 时切到的面板显示状态（从 UserPanelView 相关方法体唯一解析）。 */
val allAppsState: String? = null,
)

internal data class UserPanelApi(
val bgColorGetter: PanelSymbol? = null,
val recentFilesMethod: PanelSymbol? = null,
)

internal data class LabelApi(
val entryBeanField: PanelField? = null,
val entryBeanGetter: PanelSymbol? = null,
val keyField: PanelField? = null,
val textField: PanelField? = null,
val viewTypeField: PanelField? = null,
val setViewType: PanelSymbol? = null,
val titleCtor: PanelSymbol? = null,
val appLabelCtorEntry: PanelSymbol? = null,
val entryFiveArgCtor: PanelSymbol? = null,
/** EntryBean 5 参构造按位置解析出的语义（alias/pkg/activity/type/mutiUserId 的排列）。 */
val entryFiveArgCtorParams: List<String> = emptyList(),
val clickTypeField: PanelField? = null,
/** Parcelable writeToParcel 解析出的语义字段名（alias/label/pkg/... → 实际字段名）。 */
val entryFields: Map<String, String> = emptyMap(),
)

internal data class ToolProxyApi(
val singletonField: PanelField? = null,
val getInstance: PanelSymbol? = null,
val initInstance: PanelSymbol? = null,
val getBean: PanelSymbol? = null,
/** 按需加载：按工具助手类引用结构唯一解析的方法。 */
val loadIfNeeded: PanelSymbol? = null,
)

internal data class LauncherProxyApi(
val singletonField: PanelField? = null,
val loadAllIfNeeded: PanelSymbol? = null,
val findInCache: PanelSymbol? = null,
val createAndAdd: PanelSymbol? = null,
/** 按参数位置的语义（pkg/activity/userId），由 find/create 字节码比较推导。 */
val findParams: List<String> = emptyList(),
val createParams: List<String> = emptyList(),
)

internal data class UserListAdapterApi(
val dataField: PanelField? = null,
)

internal data class PanelAutoMapResult(
val classes: PanelClasses = PanelClasses(),
val construction: PanelConstruction = PanelConstruction(),
val panel: PanelViewApi = PanelViewApi(),
val search: SearchApi = SearchApi(),
val adapter: AdapterApi = AdapterApi(),
val dataHandler: DataHandlerApi = DataHandlerApi(),
val viewDataHandler: ViewDataHandlerApi = ViewDataHandlerApi(),
val mainPanel: MainPanelApi = MainPanelApi(),
val userPanel: UserPanelApi = UserPanelApi(),
val labels: LabelApi = LabelApi(),
val toolProxy: ToolProxyApi = ToolProxyApi(),
val launcherProxy: LauncherProxyApi = LauncherProxyApi(),
val userListAdapter: UserListAdapterApi = UserListAdapterApi(),
) {
fun summary(): String =
    buildString {
        append("c=")
            .append(if (construction.directCtor != null) "direct" else if (construction.hostFactory != null) "host" else "-")
        append(";a=").append(panel.allAppAdapter?.name ?: "-")
        append(";s=").append(panel.searchHelper?.name ?: "-")
        append(";l=").append(search.currentDataList?.name ?: "-")
        append(";d=").append(adapter.dataField?.name ?: "-")
        append(";k=").append(adapter.itemClickField?.name ?: "-")
        append(";o=").append(adapter.observerClass ?: "-")
        append(";n=").append(adapter.notifyMethods.size)
        append(";g=").append(construction.hostShowGuardField?.name ?: "-")
        append(";c=").append(dataHandler.clickDispatch?.name ?: "-")
        append(";t=").append(labels.clickTypeField?.name ?: "-")
    }.take(220)
}

/** 反射用的描述符换算；判断在 logic/PanelAutoMapRules，本函数保留 apps 包内的既有入口名。 */
internal fun panelClassName(descriptor: String?): String? = PanelAutoMapRules.classNameOf(descriptor)

