package io.github.hoerire.free.logic

/** 菜单提交后，对目标包已有窗口就地处理的系统入口。 */
internal enum class FreeformWindowEntry {
    /** 前台全屏任务：调用宿主的 `switchFocusedTaskToZoom` 就地切为普通小窗。 */
    SwitchFocusedToZoom,

    /** 可见普通小窗：调用宿主的 `switchState` 切为迷你窗。 */
    SwitchToMini,

    /** 迷你窗或贴边悬挂：调用宿主的 `switchState` 恢复为普通小窗。 */
    RestoreToDefault,
}

/**
 * 目标包当前适用的系统入口。
 *
 * 三项按 [ordered] 的顺序依次尝试：前一项没有执行成功（宿主未执行或入口缺失）时才轮到后一项。
 * 全部不适用或执行失败后，由调用方继续查询贴边浮标，再经启动器以小窗启动；
 * 这两步不依赖窗口形态，不属于本决策。
 *
 * 迷你窗与贴边悬挂都不该新建任务：每点一次多一个任务，任务栈会持续累积，
 * 因此存在可恢复的窗口时必须先走恢复入口。
 */
internal data class FreeformWindowEntries(
    /** 目标包有「焦点 + 可见 + 铺满整屏」的任务。 */
    val switchFocusedToZoom: Boolean,

    /** 目标包有可见的普通小窗。 */
    val switchToMini: Boolean,

    /** 目标包有迷你窗或贴边悬挂的任务。 */
    val restoreToDefault: Boolean,
) {
    /** 依次尝试的顺序。 */
    val ordered: List<FreeformWindowEntry>
        get() = buildList {
            if (switchFocusedToZoom) add(FreeformWindowEntry.SwitchFocusedToZoom)
            if (switchToMini) add(FreeformWindowEntry.SwitchToMini)
            if (restoreToDefault) add(FreeformWindowEntry.RestoreToDefault)
        }
}

/**
 * 菜单点中应用后的入口决策：按目标包当前的窗口形态，决定哪些系统入口适用。
 */
internal object FreeformEntryPolicy {
    /**
     * @param form 目标包的窗口形态，见 [FreeformTaskFormPolicy.windowForm]。
     * @param focusedFullscreenTask 目标包有「焦点 + 可见 + 铺满整屏」的任务。
     * @param visibleOrdinaryZoomTask 目标包有可见的普通小窗。
     * @param restorableTaskCount 目标包里迷你窗或贴边悬挂的任务数。
     */
    fun decide(
        form: WindowForm,
        focusedFullscreenTask: Boolean,
        visibleOrdinaryZoomTask: Boolean,
        restorableTaskCount: Int,
    ): FreeformWindowEntries =
        FreeformWindowEntries(
            switchFocusedToZoom = focusedFullscreenTask,
            // 同一包名下另有迷你窗或贴边悬挂任务时形态不是「可见窗口」，此时不切迷你窗，
            // 交给恢复入口统一处理。
            switchToMini = form == WindowForm.VisibleWindow && visibleOrdinaryZoomTask,
            restoreToDefault = restorableTaskCount > 0,
        )
}
