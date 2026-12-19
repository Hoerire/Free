// ColorOS 自由窗窗口动作：系统入口、形态切换、贴边浮标与触摸窗口。
package io.github.hoerire.free.platform.coloros

import io.github.hoerire.free.logic.FreeformDemotionPolicy
import io.github.hoerire.free.logic.FreeformOrdinaryWindow
import android.util.Log
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.logic.FreeformFormReject
import io.github.hoerire.free.logic.FreeformFormSwitchPolicy
import io.github.hoerire.free.logic.FreeformFormTarget
import android.os.Handler
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.runtime.OemClasses
import io.github.hoerire.free.logic.FreeformOverlayGeometry
import android.content.Context
import android.view.MotionEvent
import android.view.WindowManager
import io.github.hoerire.free.window.CornerRadialOverlayView
import io.github.hoerire.free.window.CornerTouchRegionView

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

/**
 * 贴边浮标访问：查询某包是否已收成贴边浮标，并经宿主入口把贴边浮标展开成小窗。
 *
 * 展开走系统的 startActivityByFloatInfo：与手指点贴边浮标是同一个入口，
 * 展开动画、状态机与窗口恢复都和手动点击一致。
 *
 * @param loader 宿主的类加载器，用来取贴边浮标控制器。
 */
internal class ColorOsFreeformFloatBalls(
    private val loader: ClassLoader,
    private val taskReader: ColorOsFreeformTaskReader,
) {
    /** 系统贴边浮标控制器实例；拿不到就当作没有贴边浮标。 */
    private fun floatHandleController(): Any? =
        try {
            val type = loader.loadClass(FLOAT_HANDLE_CONTROLLER_CLASS)
            type.getDeclaredMethod("getInstance").apply { isAccessible = true }.invoke(null)
        } catch (_: ReflectiveOperationException) {
            null
        } catch (_: RuntimeException) {
            null
        }

    /**
     * 该任务是否已经收成贴边浮标（在贴边浮标列表里）。贴边浮标控制器不可用时返回 null。
     *
     * 贴边浮标态下窗口不可见、也不在浮动窗形态里，但它是同一个窗口，长按静音要继续保持。
     */
    internal fun isFloatingTask(taskId: Int): Boolean? {
        val handleController = floatHandleController() ?: return null
        val method = OemReflection.requireMethod(handleController.javaClass, "isInFloatingList", 1)
        return try {
            method.invoke(handleController, taskId) as? Boolean
        } catch (_: ReflectiveOperationException) {
            null
        } catch (_: RuntimeException) {
            null
        }
    }

    /** 该包当前贴在屏幕边缘的贴边浮标任务 id；没有贴边浮标时返回 null。 */
    internal fun ballTaskIdOf(tasks: List<Any>?, packageName: String): Int? {
        for (task in tasks.orEmpty()) {
            if (taskReader.packageOfTask(task) != packageName) continue
            val id = taskReader.taskIdOf(task)
            if (isFloatingTask(id) == true) return id
        }
        return null
    }

    /**
     * 复刻"手指点贴边浮标"的那一次调用。
     *
     * 系统的调用点是 `FloatHandleController.startActivityByFloatInfo(FloatHandleInfo, String)`，
     * 传的就是贴边浮标自己的 FloatHandleInfo 和原因串 "onSingleTapUp"。用同一个入口，展开动画、
     * 状态机、窗口恢复全部和手动点击一致，不依赖模块侧对 AMS 状态的假设。
     */
    internal fun openBallTask(taskId: Int): Boolean =
        try {
            val handleController = floatHandleController() ?: return false
            val info =
                OemReflection.requireMethod(handleController.javaClass, "getFloatHandleInfo", 1)
                    .invoke(handleController, taskId) ?: return false
            OemReflection.requireMethod(handleController.javaClass, "startActivityByFloatInfo", 2)
                .invoke(handleController, info, BALL_OPEN_REASON)
            true
        } catch (_: ReflectiveOperationException) {
            false
        } catch (_: RuntimeException) {
            false
        }

    private companion object {
        const val FLOAT_HANDLE_CONTROLLER_CLASS =
            OemClasses.FLOAT_HANDLE_CONTROLLER
        /** 与 FloatHandleView.REASON_START_FREEFORM_ONSINGLE_TAPUP 一致。 */
        const val BALL_OPEN_REASON = "onSingleTapUp"
    }
}

/**
 * 触摸窗口：菜单激活后覆盖整屏（底部手势条除外）接住触摸。
 *
 * 主窗口只负责绘制且不可触摸，点选与点空白关闭都由这一层转交；
 * 「更多」面板打开期间必须摘掉它，否则面板与工具的点击会被截获。
 *
 * @param currentOverlay 当前菜单浮层；由浮层宿主持有，这里只读。
 * @param onTouch 触摸事件与窗口的屏幕坐标偏移，交给菜单做命中判定。
 * @param onBackPressed 返回键是否已由菜单处理；菜单不存在时返回 false。
 */
internal class ColorOsFreeformTouchRegion(
    private val context: Context,
    private val windowManager: WindowManager,
    private val logger: (priority: Int, code: String, throwable: Throwable?) -> Unit,
    private val trace: (String) -> Unit,
    private val currentOverlay: () -> CornerRadialOverlayView?,
    private val onTouch: (event: MotionEvent, offsetY: Int) -> Unit,
    private val onBackPressed: () -> Boolean,
) {
    /** 当前菜单浮层：与浮层宿主是同一个实例。 */
    private val overlay: CornerRadialOverlayView? get() = currentOverlay()
    /** 只负责接触摸的小窗口；主窗口 FLAG_NOT_TOUCHABLE，点选靠它。 */
    private var touchRegion: CornerTouchRegionView? = null

    /**
     * 底部手势区的高度（像素）。
     *
     * 保持挂起的浮层要把这一条让给系统，否则从底部上滑会被窗口拦截。
     * 优先读系统 navigation_bar_height（手势导航下就是那条手势区），读不到才用兜底值；
     * 再补一点余量，盖住系统实际判定的吸附边界。
     */
    internal fun bottomGestureInsetPx(metrics: android.util.DisplayMetrics): Int {
        val resources = context.resources
        val identifier = resources.getIdentifier("navigation_bar_height", "dimen", "android")
        val systemHeight =
            if (identifier > 0) {
                runCatching { resources.getDimensionPixelSize(identifier) }.getOrDefault(0)
            } else {
                0
            }
        return FreeformOverlayGeometry.bottomGestureInsetPx(systemHeight, metrics.density)
    }

    /**
     * 挂上"接住触摸"的窗口：覆盖整屏，底部让出手势条。
     *
     * 菜单激活之后屏幕上的触摸一律先由模块接住：落在菜单上选格，落在菜单之外则是
     * 「点空白关闭」。只盖下半屏会让上半屏的触摸直接落到下面的应用（点进按钮、
     * 拖动列表），表现为"划着划着划到下层应用"。
     */
    internal fun attach(type: Int, focusable: Boolean) {
        detach()
        val metrics = context.resources.displayMetrics
        val inset = bottomGestureInsetPx(metrics)
        val params =
            CornerTouchRegionView.layoutParams(
                context = context,
                type = type,
                gestureInsetPx = inset,
                focusable = focusable,
            )
        val view =
            CornerTouchRegionView(
                context = context,
                onTouch = onTouch,
                onBackPressed = onBackPressed,
            )
        // 窗口贴顶摆放，屏幕坐标偏移为 0。
        view.screenOffsetY = 0
        try {
            windowManager.addView(view, params)
            touchRegion = view
            trace("SYSTEM_TOUCH_REGION_ATTACHED_H" + params.height)
        } catch (caught: RuntimeException) {
            logger(Log.WARN, "SYSTEM_TOUCH_REGION_FAILED", caught)
        }
    }

    /** 摘掉触摸窗口；与主窗口同生共死。 */
    internal fun detach() {
        val view = touchRegion ?: return
        touchRegion = null
        try {
            windowManager.removeViewImmediate(view)
        } catch (_: IllegalArgumentException) {
            // 已被系统移除。
        } catch (caught: RuntimeException) {
            logger(Log.WARN, "SYSTEM_TOUCH_REGION_REMOVE_FAILED", caught)
        }
    }


    /** 底部手势区的高度（像素）；菜单之外的按下是否关闭菜单由它划界。 */
    internal fun gestureInsetPx(): Int = bottomGestureInsetPx(context.resources.displayMetrics)
}
