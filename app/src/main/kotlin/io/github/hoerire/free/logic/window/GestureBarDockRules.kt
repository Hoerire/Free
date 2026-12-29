package io.github.hoerire.free.logic.window

/**
 * 「轻击 → 贴边浮标」的先回桌面再收窗规则（纯逻辑）。
 *
 * 流程：轻击命中贴边浮标 → 记下目标任务（包名/任务号/用户）→ 延迟 [HOME_START_DELAY_MS] 再请求
 * 回到桌面（系统回桌面动画；避开轻击抬手后桌面/最近任务 transient 过渡还原当前应用的竞态）→
 * 等转场完成（WindowOrganizerController.finishTransition）或超时兜底 → 确认目标仍在后台且前台是桌面
 * 后再调用贴边收窗直建路径收成贴边浮标；期间任务消失、目标回到前台或用户切到其它应用都安全放弃。
 * 回桌面后若目标仍聚焦（首次回桌面被过渡态/转场吞掉），按 [shouldRetryHome] 在超时前补发回桌面。
 *
 * 本对象只做判断，不读系统状态/时钟，所有输入由调用方传入，便于单测覆盖状态与超时分支。
 */
internal object GestureBarDockRules {
    /** 轻击广播后到真正请求回桌面的延迟（毫秒）：等系统 transient recents 取消并还原应用焦点。 */
    const val HOME_START_DELAY_MS = 120L

    /** 回桌面转场的最长等待（毫秒）：finishTransition 迟迟不来时用同一套判定兜底。 */
    const val TRANSITION_TIMEOUT_MS = 2_000L

    /** 回桌面后目标仍聚焦时，距上次回桌面请求多久补发下一次（毫秒）。 */
    const val HOME_RETRY_AFTER_MS = 400L

    /** 超时前最多补发回桌面的次数。 */
    const val HOME_MAX_RETRIES = 2

    /** 转场结束/轮询重查间隔（毫秒）：短暂等待前台状态跟上时按此间隔复查。 */
    const val RECHECK_DELAY_MS = 120L

    /** finishTransition 回调距发起回桌面至少这么久才按完成处理，避免误收其它转场的旧回调。 */
    const val MIN_FINISH_WAIT_MS = 100L

    /** 无法执行收窗的原因；codeSuffix 拼进 GESTURE_BAR_TAP_DOCK_ABORT_<原因>_<包名> 日志。 */
    enum class Reject(val codeSuffix: String) {
        TASK_GONE("TASK_GONE"),
        TARGET_FOCUSED("TARGET_FOCUSED"),
        NO_FOREGROUND("NO_FOREGROUND"),
        FOREGROUND_CHANGED("FOREGROUND_CHANGED"),
    }

    /** 一次转场/超时检查后的处置。 */
    sealed interface Decision {
        /** 目标已在后台、前台是桌面：执行收窗。 */
        data object Dock : Decision

        /** 前台/任务状态尚未稳定：延迟 [delayMs] 后再查，超时后按 timedOut 分支收尾。 */
        data class Wait(val delayMs: Long) : Decision

        /** 安全放弃收窗，保持系统原状。 */
        data class Abort(val reason: Reject) : Decision
    }

    /** 是否已有未过期的回桌面收窗请求（用于重复轻击防抖；窗口含起始延迟与转场等待）。 */
    fun isBusy(pendingStartedAt: Long?, nowMs: Long): Boolean =
        pendingStartedAt != null &&
            nowMs - pendingStartedAt < HOME_START_DELAY_MS + TRANSITION_TIMEOUT_MS

    /** finishTransition 回调是否已足够晚（早于 [MIN_FINISH_WAIT_MS] 的旧回调不直接采信）。 */
    fun shouldFinalizeOnFinish(elapsedMs: Long): Boolean = elapsedMs >= MIN_FINISH_WAIT_MS

    /**
     * 目标仍聚焦时是否补发一次回桌面请求（回桌面被 transient 过渡还原吞掉时自愈）。
     *
     * @param elapsedSinceHomeMs 距离上一次实际请求回桌面的时长（毫秒）。
     * @param retriesDone 本次收窗请求已经补发过的次数。
     */
    fun shouldRetryHome(elapsedSinceHomeMs: Long, retriesDone: Int): Boolean =
        retriesDone < HOME_MAX_RETRIES &&
            elapsedSinceHomeMs >= 0L &&
            elapsedSinceHomeMs >= HOME_RETRY_AFTER_MS

    /**
     * 回桌面后的收窗判定。
     *
     * - 目标任务已不存在：放弃（TASK_GONE）；
     * - 目标仍是焦点任务：未超时则等待（前台可能尚未切到桌面），超时则放弃（TARGET_FOCUSED）；
     * - 前台包名取不到：未超时等待，超时放弃（NO_FOREGROUND）；
     * - 前台是桌面：执行收窗（Dock）；
     * - 前台是其它应用：用户已切走，放弃（FOREGROUND_CHANGED）。
     *
     * @param targetExists 目标任务（按任务号+包名+用户）仍在任务树中。
     * @param targetFocused 该目标任务此刻是焦点任务。
     * @param foregroundPackage 当前焦点任务所属包名；取不到为 null。
     * @param launcherPackages 桌面包名集合。
     * @param timedOut 本次检查是否由超时兜底触发。
     */
    fun decision(
        targetExists: Boolean,
        targetFocused: Boolean,
        foregroundPackage: String?,
        launcherPackages: Set<String>,
        timedOut: Boolean,
    ): Decision =
        when {
            !targetExists -> Decision.Abort(Reject.TASK_GONE)
            targetFocused ->
                if (timedOut) Decision.Abort(Reject.TARGET_FOCUSED) else Decision.Wait(RECHECK_DELAY_MS)
            foregroundPackage == null ->
                if (timedOut) Decision.Abort(Reject.NO_FOREGROUND) else Decision.Wait(RECHECK_DELAY_MS)
            foregroundPackage in launcherPackages -> Decision.Dock
            else -> Decision.Abort(Reject.FOREGROUND_CHANGED)
        }
}
