package io.github.hoerire.free.logic

/**
 * 自动贴边的收窗条件：在名单应用的任务里选定收窗目标，并排除「目标并没有真正回到后台」的情形。
 *
 * 是否回到后台由 [AutoDockPolicy] 在前台切换时判定；这里判定的是切换转场结束后任务表里的状态。
 * 只做判定：宿主状态一律经 lambda 传入并按判定顺序求值，排在前面的判据足以定论时，其后的读取不会发生。
 */
internal object AutoDockActionGate {

    /** 收窗目标的选定结果。 */
    class TargetSelection<out T>(
        /** 选定的收窗目标；该包的任务都在浮动场景里时为 null。 */
        val task: T?,
        /** 前台记录里的任务号在任务表里找不到，已退回按包名选定。 */
        val recordedTaskIdMissed: Boolean,
    )

    /**
     * 选定收窗目标：任务号精确命中优先，否则取该包里第一个不在浮动场景的任务。
     *
     * 主应用与分身包名相同，只按包名会选到另一个实例，因此有任务号时先按任务号精确匹配。
     * 任务可能被合并或重建，记录的任务号随之失效，此时退回按包名选定，并记下失效供日志码使用。
     *
     * @param recordedTaskId 前台记录里的任务号；不大于 0 时只按包名选定。
     * @param samePackageTasks 任务表里属于名单应用的任务。
     * @param taskIdOf 读任务的编号；只在有记录任务号时按列表顺序读取，命中即停。
     * @param inFlexibleScenario 读任务是否属于浮动场景；只在记录任务号没有命中时按列表顺序读取，
     * 遇到不在浮动场景的任务即停。
     */
    fun <T> selectTarget(
        recordedTaskId: Int,
        samePackageTasks: List<T>,
        taskIdOf: (T) -> Int,
        inFlexibleScenario: (T) -> Boolean,
    ): TargetSelection<T> {
        val exact =
            if (recordedTaskId > 0) {
                samePackageTasks.firstOrNull { taskIdOf(it) == recordedTaskId }
            } else {
                null
            }
        if (exact != null) return TargetSelection(exact, recordedTaskIdMissed = false)
        return TargetSelection(
            task = samePackageTasks.firstOrNull { !inFlexibleScenario(it) },
            recordedTaskIdMissed = recordedTaskId > 0,
        )
    }

    /**
     * 盖在目标上面的局部窗口前台：有则返回该前台任务，没有返回 null。
     *
     * 新前台只是普通小窗、迷你窗、分屏或画中画时，目标仍可见、没有回到后台；
     * 此时收成贴边浮标会抽走用户正在看的那块窗口。
     * 判据不能改看目标自己的可见性：贴边挂机保活会把目标的可见性留住，全屏切走时也会读到「仍可见」。
     * 焦点与目标按任务号区分：分身与主应用包名相同，包名分不出「焦点就是目标自己」与「同一包的另一份」。
     *
     * 读取按需求值：没有焦点任务时不读任务号；焦点就是目标时不读形态；焦点属于浮动场景时不读 windowing mode。
     *
     * @param focusedTask 读焦点显示上的焦点任务。
     * @param targetTaskId 读收窗目标的任务号。
     * @param isPartialWindow 读任务是否只占一部分屏幕。
     */
    fun <T> partialForegroundCovering(
        focusedTask: () -> T?,
        targetTaskId: () -> Int,
        taskIdOf: (T) -> Int,
        inFlexibleScenario: (T) -> Boolean,
        isPartialWindow: (T) -> Boolean,
    ): T? {
        val focused = focusedTask() ?: return null
        if (taskIdOf(focused) == targetTaskId()) return null
        return if (inFlexibleScenario(focused) || isPartialWindow(focused)) focused else null
    }

    /**
     * 只占一部分屏幕的 windowing mode：画中画 2、分屏 3/4、自由窗 5、多窗口 6。
     * 全屏是 1、未指定是 0，都不算局部窗口。
     */
    val PARTIAL_WINDOWING_MODES = setOf(2, 3, 4, 5, 6)

    /**
     * 任务的 windowing mode 是否只占一部分屏幕（画中画 / 分屏 / 自由窗 / 多窗口）。
     *
     * 取不到 windowing mode 时按全屏处理：保持原有收窗路径，不因反射缺失而失效。
     */
    fun isPartialWindowingMode(windowingMode: Int?): Boolean =
        windowingMode != null && windowingMode in PARTIAL_WINDOWING_MODES
}

/**
 * 同一任务的接管窗口：窗口内同一任务只接管一次，连续切换不会把同一任务收两遍。
 *
 * 不加锁，由调用方保证同一线程访问；时刻由调用方传入，本类不读时钟。
 */
internal class AutoDockTakeoverWindow(private val windowMs: Long = WINDOW_MS) {
    private var pendingTaskId = -1
    private var pendingAt = 0L

    /** 该任务是否在接管窗口内。任务号小于 0 时不在窗口内；时钟只在任务号命中时读取。 */
    fun isPending(taskId: Int, nowMs: () -> Long): Boolean {
        if (taskId < 0) return false
        return taskId == pendingTaskId && nowMs() - pendingAt < windowMs
    }

    /** 记下该任务的接管时刻，此后 [windowMs] 内同一任务不再接管。 */
    fun markPending(taskId: Int, nowMs: Long) {
        pendingTaskId = taskId
        pendingAt = nowMs
    }

    private companion object {
        /** 接管窗口时长（毫秒）。 */
        const val WINDOW_MS = 2_500L
    }
}
