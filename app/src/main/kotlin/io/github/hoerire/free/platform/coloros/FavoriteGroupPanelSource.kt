package io.github.hoerire.free.platform.coloros

import io.github.hoerire.free.apps.PanelAutoMapResult
import io.github.hoerire.free.apps.SidebarAutoMap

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
