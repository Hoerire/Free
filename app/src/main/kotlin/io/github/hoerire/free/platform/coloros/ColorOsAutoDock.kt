package io.github.hoerire.free.platform.coloros

import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import io.github.hoerire.free.logic.AutoDockActionFallback
import io.github.hoerire.free.logic.AutoDockActionGate
import io.github.hoerire.free.logic.AutoDockTakeoverWindow

/**
 * 「自动贴边」的系统侧执行器：名单里的应用以全屏回到后台时，自动收成贴边浮标。
 *
 * 本类只保留入口与编排，各部分的位置如下：
 * - 收窗条件（选定目标、排除没有真正回到后台的情形）：logic/AutoDockActionGate.kt；
 * - 任务表与任务属性的读取：[ColorOsAutoDockTaskReader]；
 * - 直建贴边浮标：[ColorOsAutoDockDirectDock]；直建失败后的回退「全屏 → 小窗 → 贴边浮标」：[ColorOsAutoDockTwoStepDock]；
 * - 收窗方向的记录与选定：[ColorOsAutoDockOrientation]。
 *
 * 收窗入口是「名单应用被另一个真实界面盖住」这一次前台切换，由 AutoDockHook 判定，并在切换转场结束后
 * 投递到主线程调用 [dockInBackground]：回桌面、进最近任务、切到别的应用都算；
 * 权限 / 分享 / 文件选择 / 应用锁 / 锁屏这类流程性临时界面不算。这一刻应用任务还在任务树里、bounds 仍是全屏，
 * 可据此计算贴边浮标锚点，并为失败回退保留动画起点。
 *
 * 已经是普通小窗、迷你窗或贴边浮标的任务不接管；所有应用一视同仁，不区分游戏。
 * 主路径先 addFloatHandle(info, 1, true) 入列，再 exitFlexibleTask(task, true, 16, 1) 迁移任务，顺序不能颠倒；
 * 只有直建失败才回退两步转换。早退和失败分支均保留诊断码。
 *
 * @param controller 宿主的小窗控制器。
 * @param logger 日志出口。
 */
internal class ColorOsAutoDock(
    private val controller: Any,
    private val logger: (String, Throwable?) -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())
    private val reported = HashSet<String>()

    private val reader = ColorOsAutoDockTaskReader(controller, logger)
    private val handles = ColorOsAutoDockFloatHandles(controller, logger) { logOnce(it) }
    private val direct = ColorOsAutoDockDirectDock(controller, reader, handles, logger) { logOnce(it) }
    private val twoStep = ColorOsAutoDockTwoStepDock(controller, handler, reader, logger) { logOnce(it) }
    private val orientation = ColorOsAutoDockOrientation(reader)

    /** 正在收的任务：同一任务短时间内只接管一次，连续切换不会收两遍。 */
    private val takeover = AutoDockTakeoverWindow()

    /**
     * 安装时记录直建贴边浮标所需的控制器、方法和信息类是否可用。
     * system_server 启动后即可从诊断码定位缺失项，无需等待前台切换触发。
     */
    fun logApiState() {
        val ready = handles.apiReadiness()
        logger(
            "AUTO_DOCK_API_READY_h" + (if (ready.handle) 1 else 0) +
                "_add" + (if (ready.add) 1 else 0) +
                "_exit" + (if (ready.exit) 1 else 0) +
                "_builder" + (if (ready.builder) 1 else 0) +
                "_info" + (if (ready.info) 1 else 0),
            null,
        )
    }

    /**
     * 回到后台后调用（主线程）：找到该应用的全屏任务并收成贴边浮标。
     *
     * [taskId] 是前台记录里的任务号：主应用与分身包名相同，只按包名会选到另一个实例，
     * 有任务号时优先精确匹配；记录的任务号在任务表里找不到时退回到按包名选定。
     */
    fun dockInBackground(packageName: String, taskId: Int = 0) {
        val tasks = reader.tasksOfFocusedDisplay()
        if (tasks == null) {
            logOnce("AUTO_DOCK_NO_TASKS")
            return
        }
        val mine = tasks.filter { reader.packageOfTask(it) == packageName }
        if (mine.isEmpty()) {
            logOnce("AUTO_DOCK_NO_TASK_" + packageName + "_" + reader.describe(tasks))
            return
        }
        val selection =
            AutoDockActionGate.selectTarget(
                recordedTaskId = taskId,
                samePackageTasks = mine,
                taskIdOf = { reader.taskIdOf(it) },
                inFlexibleScenario = { reader.isFlexibleScenario(it) },
            )
        if (selection.recordedTaskIdMissed) {
            // 记录里的任务号在任务表里找不到（任务已被合并 / 重建）：记录日志码后，按包名选定的目标继续。
            logger("AUTO_DOCK_TASK_ID_MISS_" + packageName + "_" + taskId, null)
        }
        val task = selection.task
        if (task == null) {
            logger("AUTO_DOCK_SKIP_WINDOW_" + packageName, null)
            return
        }
        // 目标自己不在全屏形态（分屏 / 画中画 / 自由窗）时不接管：它没有真正回到后台，
        // 收成贴边浮标会把用户正在看的那块窗口抽走。
        if (reader.isPartialWindow(task)) {
            logger("AUTO_DOCK_SKIP_PARTIAL_SELF_" + packageName, null)
            return
        }
        // 新前台只是普通小窗 / 迷你窗 / 分屏 / 画中画盖在目标上面时，目标仍可见、没有回到后台，同样不收。
        // 判据不看目标自己的 isVisible：贴边挂机保活会把它的可见性留住，全屏切走时也会读到「仍可见」。
        val covering =
            AutoDockActionGate.partialForegroundCovering(
                focusedTask = { tasks.firstOrNull { reader.isTaskFocused(it) } },
                targetTaskId = { reader.taskIdOf(task) },
                taskIdOf = { reader.taskIdOf(it) },
                inFlexibleScenario = { reader.isFlexibleScenario(it) },
                isPartialWindow = { reader.isPartialWindow(it) },
            )
        if (covering != null) {
            logger(
                "AUTO_DOCK_SKIP_PARTIAL_FOREGROUND_" + packageName +
                    "_fg_" + reader.packageOfTask(covering) + "#" + reader.taskIdOf(covering),
                null,
            )
            return
        }
        val taskId = reader.taskIdOf(task)
        // 兜底：任务正在关闭（标题栏 × / 横条 / 点窗外）时不要再收一次。
        if (io.github.hoerire.free.hook.TaskCloseGuard.active(taskId)) {
            logger("AUTO_DOCK_SKIP_CLOSING_" + packageName, null)
            return
        }
        if (takeover.isPending(taskId, nowMs = { SystemClock.uptimeMillis() })) {
            logger("AUTO_DOCK_PENDING_" + packageName, null)
            return
        }
        takeover.markPending(taskId, SystemClock.uptimeMillis())
        // 此刻窗口仍是全屏，bounds 就是收窗动画的起点。
        val startBounds = reader.boundsOf(task)
        val decided = orientation.resolveFor(task, startBounds, packageName)
        logger(
            "AUTO_DOCK_ORIENT_" + packageName + "_v" + decided.orientation + "_src" + decided.source,
            null,
        )
        dock(task, packageName, startBounds, decided.orientation)
    }

    /** 收窗：按任务形态确认需要收，再直建贴边浮标；直建失败才回退两步转换。 */
    private fun dock(task: Any, packageName: String, startBounds: Rect?, orientation: Int) {
        val state = ColorOsFlexibleWindowState.zoomStateOf(task)
        when (AutoDockActionFallback.route(state, inFlexibleScenario = { reader.isFlexibleScenario(task) })) {
            AutoDockActionFallback.Route.AlreadyDocked -> {
                logger("AUTO_DOCK_ALREADY_" + state + "_" + packageName, null)
                return
            }
            AutoDockActionFallback.Route.SkipFloatingTask -> {
                logger("AUTO_DOCK_SKIP_WINDOW_" + packageName, null)
                return
            }
            AutoDockActionFallback.Route.DockFullscreen -> Unit
        }
        logger("AUTO_DOCK_DOCKING_" + packageName, null)
        // 主路径：跳过普通小窗形态，直接建立贴边浮标；两步宿主调用的顺序见 ColorOsAutoDockDirectDock。
        if (direct.directToFloat(task, packageName, startBounds, orientation)) {
            logger("AUTO_DOCKED_" + packageName, null)
            return
        }
        // 兜底：直建失败时退回「全屏 → 小窗 → 贴边浮标」两步转换。
        logger("AUTO_DOCK_DIRECT_FAILED_" + packageName, null)
        twoStep.start(task, packageName, startBounds)
    }

    /**
     * 在「目标应用刚回到后台」这一刻记下它的屏幕方向，收窗时优先采用。
     * 记录时刻与依据见 [ColorOsAutoDockOrientation]。
     */
    fun rememberOrientation(packageName: String) {
        orientation.remember(packageName)
    }

    /**
     * 这个任务是不是普通小窗 / 迷你窗 / 贴边浮标、分屏或画中画等非全屏形态（按任务号）。
     *
     * AutoDockHook 用它判断「新前台只是盖在目标上面」：这类前台不算真实前台，
     * 底下的全屏应用并没有回到后台。
     */
    fun isFlexibleTask(taskId: Int): Boolean {
        if (taskId <= 0) return false
        val task =
            reader.tasksOfFocusedDisplay()
                ?.firstOrNull { reader.taskIdOf(it) == taskId }
                ?: return false
        return reader.isFlexibleScenario(task) || reader.isPartialWindow(task)
    }

    /**
     * 当前焦点任务如果是全屏形态，返回它的包名与任务号。
     *
     * 供小窗转全屏补判用：那一刻焦点一直在普通小窗上，没有前台切换事件可等。
     */
    fun fullscreenFocusedTask(): Pair<String, Int>? {
        val tasks = reader.tasksOfFocusedDisplay() ?: return null
        val focused = tasks.firstOrNull { reader.isTaskFocused(it) } ?: return null
        if (reader.isFlexibleScenario(focused) || reader.isPartialWindow(focused)) return null
        val packageName = reader.packageOfTask(focused) ?: return null
        return packageName to reader.taskIdOf(focused)
    }

    /** 同一日志码在本执行器内只记录一次。 */
    private fun logOnce(code: String) {
        if (!reported.add(code)) return
        logger(code, null)
    }
}
