package io.github.hoerire.free.platform.coloros

import android.os.IInterface
import android.view.View
import io.github.hoerire.free.logic.AllAppsSidebarState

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
