package io.github.hoerire.free.logic

/**
 * 小窗的系统形态取值（宿主的 `getFlexibleZoomState()`）。
 *
 * 取值由宿主定义：0 为全屏任务，1 为普通小窗，2 为迷你窗，8 为贴边悬挂。
 * 判断只在数值上进行比较，注入侧读出宿主状态后以这些常量传入。
 */
internal object FreeformZoomState {
    /** 全屏任务：没有进入任何浮动形态。 */
    const val FULLSCREEN = 0

    /** 普通小窗。 */
    const val ORDINARY = 1

    /** 迷你窗。 */
    const val MINI = 2

    /** 贴边悬挂。 */
    const val READY = 8
}

/**
 * 单个任务此刻的形态判定输入。
 *
 * 字段全部由注入侧从宿主读出后传入，本层不读反射；形态判断集中在派生属性上，
 * 可以在 JVM 单测中直接验证。
 *
 * @param visible 任务此刻在屏幕上可见。
 * @param flexibleScenario 宿主判定该任务属于浮动窗口场景（普通小窗、迷你窗、贴边悬挂）。
 * @param zoomState 宿主的 [FreeformZoomState] 取值。
 * @param focused 任务是焦点任务。
 * @param fillsScreen 任务的 bounds 铺满整屏。
 */
internal data class FreeformTaskForm(
    val visible: Boolean,
    val flexibleScenario: Boolean,
    val zoomState: Int,
    val focused: Boolean = false,
    val fillsScreen: Boolean = false,
) {
    /** 必须经系统恢复入口处理的任务：迷你窗、贴边悬挂，或不可见的浮动任务。 */
    val needsSystemRestore: Boolean
        get() = FreeformTaskFormPolicy.needsSystemRestore(visible, flexibleScenario, zoomState)

    /** 迷你窗或贴边悬挂：点一下即恢复为普通小窗的任务。 */
    val restorable: Boolean
        get() = FreeformTaskFormPolicy.isRestorable(zoomState)

    /** 屏幕上可见的普通小窗。 */
    val ordinaryZoomWindow: Boolean
        get() = FreeformTaskFormPolicy.isOrdinaryZoomWindow(visible, zoomState)

    /** 焦点、可见且铺满整屏，可以就地切为普通小窗的全屏任务。 */
    val focusedFullscreen: Boolean
        get() = focused && visible &&
            FreeformTaskFormPolicy.isFullscreenForm(zoomState, { flexibleScenario }, { fillsScreen })
}

/**
 * 任务形态判定：目标包的窗口形态、全屏判据与可恢复判据。
 *
 * 判据全部来自宿主自己的状态（可见性、浮动场景、zoom 状态、bounds），模块不自造状态。
 */
internal object FreeformTaskFormPolicy {
    /**
     * 判定任务「铺满整屏」的阈值。
     *
     * 普通小窗的最大尺寸约为屏宽 100%、屏高 80%，与全屏在高度上差别明显，
     * 两侧都达到该比例即足以认定为全屏。
     */
    const val FULLSCREEN_SIZE_RATIO = 0.9f

    /**
     * 该任务是否必须经系统恢复入口处理。
     *
     * 迷你窗与贴边悬挂同样处于可见状态，只按可见性前置不会改变形态，
     * 因此这两种状态优先于可见性判定；不可见的浮动任务（退出中、挂起）也一并计入。
     */
    fun needsSystemRestore(visible: Boolean, flexibleScenario: Boolean, zoomState: Int): Boolean =
        isRestorable(zoomState) || (!visible && flexibleScenario)

    /** 迷你窗或贴边悬挂：宿主点一下即恢复为普通小窗的两种状态。 */
    fun isRestorable(zoomState: Int): Boolean =
        zoomState == FreeformZoomState.MINI || zoomState == FreeformZoomState.READY

    /** 屏幕上可见的普通小窗：菜单再点它时切为迷你窗。 */
    fun isOrdinaryZoomWindow(visible: Boolean, zoomState: Int): Boolean =
        visible && zoomState == FreeformZoomState.ORDINARY

    /**
     * 全屏判据，分两种 zoom 状态。
     *
     * - 全屏取值且不属于浮动场景：没有进过小窗的普通全屏任务；
     * - 普通小窗取值但 bounds 铺满整屏：进过小窗、之后最大化或重新以全屏拉起的任务。
     *   宿主不会把该字段清回全屏取值，只按字段判定会让这类应用永远无法切换。
     *
     * 迷你窗、贴边悬挂与其它取值一律不接，交回后续入口。两个判据按需求值：
     * 只在对应的 zoom 状态下才读取宿主状态。
     */
    fun isFullscreenForm(
        zoomState: Int,
        flexibleScenario: () -> Boolean,
        fillsScreen: () -> Boolean,
    ): Boolean =
        when (zoomState) {
            FreeformZoomState.FULLSCREEN -> !flexibleScenario()
            FreeformZoomState.ORDINARY -> fillsScreen()
            else -> false
        }

    /**
     * 任务 bounds 是否铺满整屏，容许状态栏与导航条带来的少量差异。
     */
    fun fillsScreen(
        boundsWidthPx: Int,
        boundsHeightPx: Int,
        screenWidthPx: Int,
        screenHeightPx: Int,
    ): Boolean =
        boundsWidthPx >= screenWidthPx * FULLSCREEN_SIZE_RATIO &&
            boundsHeightPx >= screenHeightPx * FULLSCREEN_SIZE_RATIO

    /**
     * 目标包此刻的窗口形态，供启动判断使用。
     *
     * 判定顺序不能调整：迷你窗与贴边悬挂同样是可见任务，先判可见会把它们当成普通可见窗口，
     * 只前置而不改变形态；可见窗口优先于不可见的浮动任务；三者都不是即为后台任务。
     *
     * @param forms 目标包名下的全部任务；任务树取不到时传 null。
     */
    fun windowForm(forms: List<FreeformTaskForm>?): WindowForm {
        if (forms.isNullOrEmpty()) return WindowForm.None
        if (forms.any { it.needsSystemRestore }) return WindowForm.FlexibleHidden
        if (forms.any { it.visible }) return WindowForm.VisibleWindow
        if (forms.any { it.flexibleScenario }) return WindowForm.FlexibleHidden
        return WindowForm.BackgroundTask
    }
}
