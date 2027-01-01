package io.github.hoerire.free.logic.window

/**
 * 最近任务（多任务）卡片过滤的纯判定：处于小窗形态的任务在最近任务列表里隐藏卡片。
 *
 * 判定只读注入侧从 `TaskInfo` 提取出的窗口形态证据，不依赖 Android 类，便于单测；
 * 反射提取与挂钩转发留在系统侧安装器 hook/system/SystemHooks.kt。
 *
 * ColorOS 的小窗任务在任务栈里窗口模式仍可能报全屏，因此先排除分屏，再按以下证据判定：
 * 1. 窗口模式是自由窗（5）；
 * 2. 任务配置里的窗口边界明显小于可用最大边界；
 * 3. 厂商状态位（小窗/迷你窗/悬浮/贴边等非普通、非分屏取值）。
 *
 * 全屏任务（边界等于最大边界、状态为普通或缺失）不会被误判；离开小窗回到全屏后，
 * 下一次过滤重新按任务现状判定，卡片恢复正常显示。只影响最近任务列表展示，
 * 不修改任务栈、不杀进程，也不抢占焦点或创建窗口。
 */
internal object RecentsCardRules {
    /** 与 `WindowConfiguration` 的窗口模式取值一致。 */
    const val WINDOWING_MODE_SPLIT_PRIMARY = 3
    const val WINDOWING_MODE_SPLIT_SECONDARY = 4
    const val WINDOWING_MODE_FREEFORM = 5

    /** 边界小于最大边界的这两个比例即视为小窗；宽/高分开判定以覆盖横竖屏小窗。 */
    const val BOUNDS_WIDTH_RATIO = 0.98f
    const val BOUNDS_HEIGHT_RATIO = 0.90f

    /** 厂商写在 `TaskInfo.mOplusExtraBundle` 里的窗口形态键与取值。 */
    const val KEY_FLEXIBLE_STATE = "key_flexible_task_state"
    const val FLEXIBLE_STATE_IDLE = 0
    const val FLEXIBLE_STATE_TILING = 9

    /**
     * 单个任务的窗口形态证据。
     *
     * 反射缺失时统一传 0 / null：越界或缺失的边界不触发边界判定，避免把读不到信息的
     * 普通全屏任务误判成小窗。
     */
    data class TaskWindowSnapshot(
        val windowingMode: Int = 0,
        val boundsWidth: Int = 0,
        val boundsHeight: Int = 0,
        val maxWidth: Int = 0,
        val maxHeight: Int = 0,
        val flexibleState: Int? = null,
    )

    /** 单个任务是否处于小窗形态（自由浮窗/迷你窗/贴边浮标等）。 */
    fun isSmallWindowTask(task: TaskWindowSnapshot): Boolean {
        if (task.windowingMode == WINDOWING_MODE_SPLIT_PRIMARY ||
            task.windowingMode == WINDOWING_MODE_SPLIT_SECONDARY
        ) {
            return false
        }
        if (task.windowingMode == WINDOWING_MODE_FREEFORM) return true
        if (task.boundsWidth > 0 && task.boundsHeight > 0 &&
            task.maxWidth > 0 && task.maxHeight > 0 &&
            (task.boundsWidth < task.maxWidth * BOUNDS_WIDTH_RATIO ||
                task.boundsHeight < task.maxHeight * BOUNDS_HEIGHT_RATIO)
        ) {
            return true
        }
        val state = task.flexibleState
        return state != null && state != FLEXIBLE_STATE_IDLE && state != FLEXIBLE_STATE_TILING
    }

    /** 一组卡片里任意一个任务是「小窗」就整组不显示。 */
    fun isSmallWindowGroup(tasks: List<TaskWindowSnapshot>): Boolean =
        tasks.any(::isSmallWindowTask)
}
