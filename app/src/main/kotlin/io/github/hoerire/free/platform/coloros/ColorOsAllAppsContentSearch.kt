package io.github.hoerire.free.platform.coloros

import android.view.View
import android.view.ViewGroup
import io.github.hoerire.free.logic.AllAppsSearchQuery
import java.lang.reflect.Modifier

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
