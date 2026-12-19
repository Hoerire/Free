package io.github.hoerire.free.logic

/**
 * 宿主主面板状态名的纯逻辑判定：只有贴边浮标显示态算作原生侧栏已收起。
 *
 * ALL_APP_DIALOG_SHOWING 是宿主原生全部应用面板正在显示的状态，不能当成收起态放行，
 * 否则模块面板与宿主原生面板会并存。
 */
internal object AllAppsSidebarState {
    /** 贴边浮标显示时宿主主面板的状态名。 */
    const val FLOAT_BAR_SHOWING = "FLOAT_BAR_SHOWING"

    /** 宿主主面板状态名是否表示原生侧栏已收起；取不到状态名时为 false。 */
    fun isHidden(stateName: String?): Boolean = stateName == FLOAT_BAR_SHOWING
}
