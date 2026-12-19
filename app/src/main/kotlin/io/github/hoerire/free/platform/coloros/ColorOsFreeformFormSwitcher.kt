package io.github.hoerire.free.platform.coloros

import io.github.hoerire.free.logic.FreeformFormReject
import io.github.hoerire.free.logic.FreeformFormSwitchPolicy
import io.github.hoerire.free.logic.FreeformFormTarget
import android.os.Handler
import android.util.Log
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.config.KnownPackages
/**
 * 返回手势触发的形态切换：在「全屏」与「小窗」之间切换焦点应用。
 *
 * 切换目标与不能执行的原因由 logic/FreeformFormSwitchPolicy 决定，这里只读取焦点任务、
 * 校验宿主入口并执行。
 *
 * @param currentSettings 协调器的设置快照；每次读取都取最新值。
 */
internal class ColorOsFreeformFormSwitcher(
    private val handler: Handler,
    private val logger: (priority: Int, code: String, throwable: Throwable?) -> Unit,
    private val debug: (String) -> Unit,
    private val taskReader: ColorOsFreeformTaskReader,
    private val actions: ColorOsFreeformWindowActions,
    private val currentSettings: () -> ModuleSettingsSnapshot,
) {
    /** 设置快照与协调器共用：每次读取都取最新值。 */
    private val lastSettings: ModuleSettingsSnapshot get() = currentSettings()
    /**
     * 切形态动作此刻是否能真正执行；返回 null 表示可以执行。
     *
     * 桌面返回手势命中当帧用它做前置校验：桌面上焦点任务往往就是启动器自身，
     * 既不是可切小窗的全屏应用，也不该被当成普通目标切成小窗；不具备执行条件时
     * 返回原因让调用方取消跟踪，不执行动作，也不抢流。
     */
    internal fun zoomToggleBlockReason(): String? {
        FreeformFormSwitchPolicy.switchGateReason(lastSettings.enabled, lastSettings.zoomInteractionActive)
            ?.let { return it.blockReason }
        val tasks = taskReader.tasksOfFocusedDisplay() ?: return FreeformFormReject.NO_TASKS.blockReason
        val focused =
            tasks.firstOrNull { taskReader.isTaskFocused(it) && taskReader.isTaskVisible(it) }
                ?: return FreeformFormReject.NO_FOCUSED_TASK.blockReason
        // 小窗服务经 lambda 传入：只有切换目标需要校验宿主入口时才读取，同一轮判定内读取一次。
        val service = lazy(LazyThreadSafetyMode.NONE) { actions.flexibleWindowService() }
        return FreeformFormSwitchPolicy.blockReason(
            target = focusedFormTarget(tasks, focused),
            servicePresent = { service.value != null },
            animatingSwitchToZoom = {
                service.value?.let { actions.isAnimatingSwitchToZoom(it) } == true
            },
            zoomSwitchMethodPresent = {
                service.value?.let {
                    OemReflection.findMethodByArity(it.javaClass, "switchFocusedTaskToZoom", 1) != null
                } == true
            },
            fullscreenMethodPresent = {
                service.value?.let {
                    OemReflection.findMethodByArity(it.javaClass, "moveFocusedTaskToFullscreen", 1) != null
                } == true
            },
        )
    }

    /**
     * 焦点任务的形态切换目标；任务树与焦点任务的读取在这里，判断在 FreeformFormSwitchPolicy。
     *
     * 分身与主应用包名相同：按焦点任务自己的用户定位，不切换到另一份实例。
     * 用户、全屏任务、浮动场景与 zoom 状态都经 lambda 传入：包名为空或属于桌面时读完包名即被拒绝，
     * 这些读取都不会发生；其余读取按判定的先后顺序执行，用户在同一轮判定内只读取一次。
     */
    private fun focusedFormTarget(tasks: List<Any>, focused: Any): FreeformFormTarget {
        val userId = lazy(LazyThreadSafetyMode.NONE) { taskReader.userIdOf(focused) }
        return FreeformFormSwitchPolicy.target(
            focusedPackage = taskReader.packageOfTask(focused),
            launcherPackages = LAUNCHER_PACKAGES,
            focusedUserId = { userId.value },
            focusedFullscreenTask = { packageName ->
                taskReader.findFocusedFullscreenTaskOf(tasks, packageName, userId.value) != null
            },
            focusedFlexibleScenario = { taskReader.isFlexibleScenario(focused) },
            focusedZoomState = { taskReader.flexZoomStateOf(focused) },
        )
    }

    /**
     * 在「全屏」与「小窗」之间切换焦点应用（侧滑手势触发）。
     *
     * 按窗口状态分流，与菜单同一套判断：
     *   - 全屏：switchFocusedTaskToZoom 就地变小窗，不重启 Activity；
     *   - 焦点在普通小窗：moveFocusedTaskToFullscreen 变回全屏；
     *   - 迷你窗 / 贴边浮标不在焦点上，不走这条（点一下会先变回小窗）；
     *   - 其它（分屏等）：不动作。
     *
     * 触发时系统可能还在收返回手势的转场，这一帧切不动就稍后重试两次。
     */
    internal fun toggleFocusedWindowForm(attempt: Int = 0) {
        FreeformFormSwitchPolicy.switchGateReason(lastSettings.enabled, lastSettings.zoomInteractionActive)
            ?.let {
                debug(it.noopCode)
                return
            }
        val tasks = taskReader.tasksOfFocusedDisplay()
        if (tasks == null) {
            debug(FreeformFormReject.NO_TASKS.noopCode)
            return
        }
        val focused = tasks.firstOrNull { taskReader.isTaskFocused(it) && taskReader.isTaskVisible(it) }
        if (focused == null) {
            debug(FreeformFormReject.NO_FOCUSED_TASK.noopCode)
            return
        }
        when (val target = focusedFormTarget(tasks, focused)) {
            is FreeformFormTarget.Rejected -> debug(target.reason.noopCode)
            is FreeformFormTarget.ToZoom -> {
                if (actions.switchFocusedFullscreenToZoom(tasks, target.packageName, target.userId)) {
                    logger(Log.INFO, "SYSTEM_PREDICTIVE_BACK_ZOOM_" + target.packageName, null)
                } else {
                    logger(Log.WARN, "SYSTEM_PREDICTIVE_BACK_ZOOM_RETRY_" + attempt, null)
                    retryToggle(attempt)
                }
            }
            is FreeformFormTarget.ToFullscreen -> {
                if (actions.switchFocusedTaskToFullscreen(focused)) {
                    logger(Log.INFO, "SYSTEM_PREDICTIVE_BACK_FULL_" + target.packageName, null)
                } else {
                    logger(Log.WARN, "SYSTEM_PREDICTIVE_BACK_FULL_RETRY_" + attempt, null)
                    retryToggle(attempt)
                }
            }
            is FreeformFormTarget.Unsupported ->
                debug("SYSTEM_PREDICTIVE_BACK_NOOP_" + target.packageName + "_zoom" + target.zoomState)
        }
    }

    /** 切形态这一帧可能还卡在返回手势的转场里，稍后重试两次。 */
    private fun retryToggle(attempt: Int) {
        if (attempt >= PREDICTIVE_BACK_RETRY_MAX) {
            debug("SYSTEM_PREDICTIVE_BACK_RETRY_GIVEUP_" + attempt)
            return
        }
        handler.postDelayed({ toggleFocusedWindowForm(attempt + 1) }, PREDICTIVE_BACK_RETRY_DELAY_MS)
    }

    companion object {
        /** 桌面返回手势 / 桌面手势：起手必须在前台应用为桌面之一。 */
        val LAUNCHER_PACKAGES = setOf(KnownPackages.LAUNCHER, KnownPackages.LAUNCHER3, KnownPackages.OPLUS_LAUNCHER)
        /** 侧滑手势触发后的形态切换重试：转场未结束时第一次可能切不动。 */
        const val PREDICTIVE_BACK_RETRY_MAX = 2
        const val PREDICTIVE_BACK_RETRY_DELAY_MS = 160L
    }
}
