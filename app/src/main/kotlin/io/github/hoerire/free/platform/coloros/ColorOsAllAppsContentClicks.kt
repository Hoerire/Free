package io.github.hoerire.free.platform.coloros

import android.content.Context
import io.github.hoerire.free.logic.AllAppsClickPolicy
import io.github.hoerire.free.logic.AllAppsLabelKey
import java.lang.reflect.Method
import java.lang.reflect.Proxy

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
