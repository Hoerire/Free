package io.github.hoerire.free.logic

/**
 * 目标包当前适用的系统入口；两项都在读取时才向宿主取值，读到后复用。
 *
 * 三项系统入口按固定顺序依次尝试，前一项没有执行成功时才轮到后一项：
 * - 前台全屏任务就地切为普通小窗：由调用方最先尝试。入口自身按「小窗服务 → 切换动画 → 全屏任务」
 *   的顺序校验，宿主不具备条件时不遍历任务树，因此不在这里预先读取；
 * - [switchToMini]：可见普通小窗切为迷你窗；
 * - [restoreToDefault]：迷你窗或贴边悬挂恢复为普通小窗。
 *
 * 三项都不适用或执行失败后，由调用方继续查询贴边浮标，再经启动器以小窗启动；
 * 这两步不依赖窗口形态，不属于本决策。
 *
 * @param readForm 目标包的窗口形态，见 [FreeformTaskFormPolicy.windowForm]；就地切换没有执行后才读取。
 * @param readVisibleOrdinaryZoomTask 目标包有可见的普通小窗；窗口形态为「可见窗口」时才读取。
 * @param readRestorableTaskCount 目标包里迷你窗或贴边悬挂的任务数；前两项都没有执行时才读取。
 */
internal class FreeformWindowEntries(
    private val readForm: () -> WindowForm,
    private val readVisibleOrdinaryZoomTask: () -> Boolean,
    private val readRestorableTaskCount: () -> Int,
) {
    /** 目标包的窗口形态。 */
    val form: WindowForm by lazy(LazyThreadSafetyMode.NONE) { readForm() }

    /**
     * 目标包有可见的普通小窗，可以切成迷你窗。
     *
     * 同一包名下另有迷你窗或贴边悬挂任务时形态不是「可见窗口」，此时不切迷你窗，
     * 交给恢复入口统一处理；窗口形态不是「可见窗口」时不查找可见普通小窗。
     */
    val switchToMini: Boolean by lazy(LazyThreadSafetyMode.NONE) {
        form == WindowForm.VisibleWindow && readVisibleOrdinaryZoomTask()
    }

    /** 目标包有迷你窗或贴边悬挂的任务，必须先走恢复入口：每点一次多一个任务，任务栈会持续累积。 */
    val restoreToDefault: Boolean by lazy(LazyThreadSafetyMode.NONE) { readRestorableTaskCount() > 0 }
}

/**
 * 菜单点中应用后的入口决策：按目标包当前的窗口形态，决定哪些系统入口适用。
 *
 * 宿主读取一律经 lambda 传入，在对应入口被读取时才执行，同一轮判定内各读取一次。
 */
internal object FreeformEntryPolicy {
    /**
     * @param form 目标包的窗口形态，见 [FreeformTaskFormPolicy.windowForm]。
     * @param visibleOrdinaryZoomTask 目标包有可见的普通小窗。
     * @param restorableTaskCount 目标包里迷你窗或贴边悬挂的任务数。
     */
    fun decide(
        form: () -> WindowForm,
        visibleOrdinaryZoomTask: () -> Boolean,
        restorableTaskCount: () -> Int,
    ): FreeformWindowEntries =
        FreeformWindowEntries(
            readForm = form,
            readVisibleOrdinaryZoomTask = visibleOrdinaryZoomTask,
            readRestorableTaskCount = restorableTaskCount,
        )
}
