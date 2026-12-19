package io.github.hoerire.free.platform.coloros

import io.github.hoerire.free.logic.FreeformDemotionPolicy
import io.github.hoerire.free.logic.FreeformOrdinaryWindow
import android.util.Log
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.runtime.OemReflection
/**
 * 小窗系统入口的执行：就地切普通小窗、切回全屏、切迷你窗、前置已有窗口。
 *
 * 只调用宿主已有的入口，模块不创建、不移动、不缩放窗口；每个入口与手动点击走宿主的同一个方法，
 * 动画与状态机因此一致。是否调用由调用方按 logic/ 的决策决定。
 *
 * @param windowController 宿主的小窗控制器；switchState 等入口在系统全局锁内调用。
 * @param debug 诊断模式下的调试日志出口。
 * @param currentSettings 协调器的设置快照；每次读取都取最新值。
 */
internal class ColorOsFreeformWindowActions(
    private val windowController: Any,
    private val taskReader: ColorOsFreeformTaskReader,
    private val logger: (priority: Int, code: String, throwable: Throwable?) -> Unit,
    private val debug: (String) -> Unit,
    private val currentSettings: () -> ModuleSettingsSnapshot,
) {
    /** 设置快照与协调器共用：每次读取都取最新值。 */
    private val lastSettings: ModuleSettingsSnapshot get() = currentSettings()
    /** 系统小窗服务实例；模块跑在 system_server 内，直接读控制器的现成字段。 */
    internal fun flexibleWindowService(): Any? =
        OemReflection.readField(windowController, "mFlexibleWindowManagerService")

    /**
     * 让系统把该包处于迷你窗/贴边挂起状态的窗口切回可见小窗。
     *
     * 用系统的 toggleFlexibleWindow(String)：这是侧边栏等外部入口用的那条路径，
     * 内部会把动作投递到小窗动画执行器，自己处理迷你态恢复。
     */
    internal fun toggleFlexibleWindow(packageName: String): Boolean =
        try {
            val service = OemReflection.readField(windowController, "mFlexibleWindowManagerService")
                ?: return false
            val method = OemReflection.requireMethod(service.javaClass, "toggleFlexibleWindow", 1)
            method.apply { isAccessible = true }
            val result = method.invoke(service, packageName)
            debug("SYSTEM_LAUNCH_TOGGLE_FLEXIBLE_OK_" + packageName)
            result as? Boolean ?: false
        } catch (_: ReflectiveOperationException) {
            false
        } catch (_: RuntimeException) {
            false
        }

    /** 浮动窗口 → 全屏：系统自己的入口 `moveFocusedTaskToFullscreen(Task)`。 */
    internal fun switchFocusedTaskToFullscreen(task: Any): Boolean =
        try {
            val service = flexibleWindowService() ?: return false
            val method =
                OemReflection.requireMethod(service.javaClass, "moveFocusedTaskToFullscreen", 1)
            method.apply { isAccessible = true }
            method.invoke(service, task)
            true
        } catch (_: NoSuchMethodException) {
            false
        } catch (_: ReflectiveOperationException) {
            false
        } catch (_: RuntimeException) {
            false
        }

    /**
     * 「前台全屏 → 小窗」就地切换：`FlexibleWindowManagerService#switchFocusedTaskToZoom(Task)`。
     * 与 [ColorOsFreeformLauncher] 走的 `OplusZoomWindowManager.startZoomWindow` 区别在于：
     * 后者是一次**启动**（ActivityStarter、新建任务、起始窗口、OPEN 转场，转场结束前不可
     * 交互，约数百毫秒）；前者只是把已经在前台的全屏任务改成小窗形态，同一个窗口和
     * Surface 直接变形，所以点下去几乎立刻可见。
     *
     * 只在「目标包的全屏任务此刻就是焦点任务」时使用 —— 该方法的语义就是切换*聚焦*任务；
     * 可见小窗、迷你窗、贴边浮标、后台任务一律交回原有分支，保证行为可预期。
     * 方法不存在（ColorOS 15/16）或任一条件不满足时返回 false，调用方照常走原路径。
     */
    internal fun switchFocusedFullscreenToZoom(
        tasks: List<Any>?,
        packageName: String,
        userId: Int = 0,
    ): Boolean {
        val service = flexibleWindowService() ?: return false
        // 系统正在播同一次切换动画时不插队：插了会被它自己判成状态冲突而丢弃。
        if (isAnimatingSwitchToZoom(service)) return false
        val task = taskReader.findFocusedFullscreenTaskOf(tasks, packageName, userId) ?: return false
        return try {
            val method = OemReflection.requireMethod(service.javaClass, "switchFocusedTaskToZoom", 1)
            method.apply { isAccessible = true }
            method.invoke(service, task)
            true
        } catch (_: NoSuchMethodException) {
            false
        } catch (_: ReflectiveOperationException) {
            false
        } catch (_: RuntimeException) {
            false
        }
    }

    /** 系统正在播「切到小窗」的动画；方法缺失按「没有」处理。 */
    internal fun isAnimatingSwitchToZoom(service: Any): Boolean =
        try {
            val method = OemReflection.requireMethod(service.javaClass, "isAnimatingSwitchToZoom", 0)
            method.apply { isAccessible = true }
            method.invoke(service) as? Boolean ?: false
        } catch (_: NoSuchMethodException) {
            false
        } catch (_: ReflectiveOperationException) {
            false
        } catch (_: RuntimeException) {
            false
        }

    /** 把该包的可见任务提到前台。 */
    internal fun bringWindowToFront(packageName: String): Boolean {        val tasks = taskReader.tasksOfFocusedDisplay() ?: return false
        val task = tasks.firstOrNull { taskReader.packageOfTask(it) == packageName && taskReader.isTaskVisible(it) }
            ?: return false
        return try {
            val moveToFront = OemReflection.requireMethod(task.javaClass, "moveToFront", 1)
            val atms = OemReflection.readField(windowController, "mAtms")
            val lock = atms?.javaClass?.getMethod("getGlobalLock")?.invoke(atms)
            val action = Runnable { moveToFront.invoke(task, FRONT_REASON) }
            if (lock != null) synchronized(lock) { action.run() } else action.run()
            debug("SYSTEM_LAUNCH_FRONT_EXISTING_" + packageName + "_n" + tasks.size)
            true
        } catch (_: ReflectiveOperationException) {
            false
        } catch (_: RuntimeException) {
            false
        }
    }

    /**
     * 和"手指点迷你窗/贴边浮标"完全相同的一次调用。
     *
     * FlexibleTaskCaptionView.onSingleTapConfirmed 在全局锁内执行：
     *     原厂调用 mFlexibleTaskController.switchState(mTask, 1, "onSingleTapConfirmed")
     * 这里复刻它：同一个方法、同一个目标状态（1 = 普通浮动窗）。
     */
    internal fun switchTaskToDefault(task: Any): Boolean =
        switchTaskState(task, DEFAULT_SWITCH_STATE, RESTORE_REASON)

    /**
     * 把已经在屏幕上的小窗切成迷你窗。
     *
     * 用户看到的那条路径是"在小窗底部的横条上快速上滑"，内部同样是
     * `switchState(task, 状态, 原因)`；这里传 2（小窗的迷你态，与
     * `getFlexibleZoomState()` 的 MINI=2 一致）。
     */
    internal fun switchTaskToMini(task: Any): Boolean =
        switchTaskState(task, MINI_SWITCH_STATE, MINI_REASON)

    /**
     * 在系统全局锁内调用 `FlexibleTaskController#switchState(task, state, reason)`。
     *
     * 系统自己是从 `FlexibleTaskCaptionView` 的点击回调里、持锁状态下调这个方法；
     * 不持锁直接调用会与窗口状态机冲突，表现为切换被丢弃或状态错乱。
     */
    internal fun switchTaskState(task: Any, state: Int, reason: String): Boolean =
        try {
            val method = OemReflection.requireMethod(windowController.javaClass, "switchState", 3)
            method.apply { isAccessible = true }
            val atms = OemReflection.readField(windowController, "mAtms")
            val lock = runCatching {
                atms?.javaClass?.getMethod("getGlobalLock")?.invoke(atms)
            }.getOrNull()
            val action = Runnable {
                runCatching { method.invoke(windowController, task, state, reason) }
                    .onFailure {
                        logger(Log.WARN, "SYSTEM_SWITCH_STATE_FAILED_" + it.javaClass.simpleName, it)
                    }
            }
            if (lock != null) synchronized(lock) { action.run() } else action.run()
            true
        } catch (_: ReflectiveOperationException) {
            false
        } catch (_: RuntimeException) {
            false
        }

    /**
     * 气泡点开新小窗、但窗口数量已满时调用：把最旧的一个普通小窗退成迷你窗。
     *
     * 迷你窗不占「小窗数量」额度，旧窗口因此得以保留，新窗口也能正常开成小窗；
     * 用户之后点它的通知气泡还是能回到原样。返回是否真的切换成功。
     */
    internal fun demoteOldestOrdinaryToMini(
        excludedPackage: String? = null,
        excludedUserId: Int = -1,
    ): Boolean {
        val tasks = taskReader.tasksOfFocusedDisplay() ?: return false
        val ordinary =
            tasks.filter {
                taskReader.isTaskVisible(it) && taskReader.flexZoomStateOf(it) == ColorOsFlexibleWindowState.ORDINARY
            }
        // 没到数量上限就不动：新窗口本来就能正常打开。
        if (!FreeformDemotionPolicy.isQuotaFull(
                zoomInteractionActive = lastSettings.zoomInteractionActive,
                ordinaryWindowCount = ordinary.size,
                maxWindowCount = lastSettings.zoomMaxWindowCountEffective,
            )
        ) {
            return false
        }
        // 气泡所属「实例」自己已经有普通小窗：这次是前置它，不是新开，不能把它缩小。
        // 主应用与分身共用包名，必须连用户一起比，否则会把另一个微信实例的窗口留下。
        // 任务号、包名与用户经 lambda 传入：名额已满才走到这里，读取时再按判定的需要逐项取值。
        val candidates =
            ordinary.map { task ->
                FreeformOrdinaryWindow(
                    readTaskId = { taskReader.taskIdOf(task) },
                    readPackageName = { taskReader.packageOfTask(task) },
                    readUserId = { taskReader.taskUserIdOf(task) },
                )
            }
        val targetIndex =
            FreeformDemotionPolicy.demotionTargetIndex(candidates, excludedPackage, excludedUserId)
                ?: return false
        val target = ordinary[targetIndex]
        val switched = switchTaskToMini(target)
        if (switched) {
            BubbleDemotionGuard.arm(taskReader.taskIdOf(target), excludedPackage)
            logger(Log.INFO, "SYSTEM_BUBBLE_DEMOTE_MINI", null)
        }
        return switched
    }

    private companion object {
        /** 恢复原因串：与系统点击用的 "onSingleTapConfirmed" 区分，便于在系统日志里识别。 */
        const val RESTORE_REASON = "freeFanRestore"
        /** switchState 的目标状态：1 = 普通小窗，2 = 迷你窗。 */
        const val DEFAULT_SWITCH_STATE = 1
        const val MINI_SWITCH_STATE = 2
        /** 菜单点已开的小窗 → 切成迷你窗时用的原因串。 */
        const val MINI_REASON = "freeFanMini"
        /** 前置已有窗口时写进系统日志的原因串。 */
        const val FRONT_REASON = "FreeFan"
    }
}
