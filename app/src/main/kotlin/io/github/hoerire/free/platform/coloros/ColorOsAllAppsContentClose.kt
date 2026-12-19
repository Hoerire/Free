package io.github.hoerire.free.platform.coloros

import android.content.Context
import android.view.Menu
import android.view.View
import android.view.ViewGroup
import java.lang.reflect.InvocationTargetException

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
