// ColorOS 自动贴边执行：入口编排、直建贴边浮标与两步回退路径。
package io.github.hoerire.free.platform.coloros

import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import io.github.hoerire.free.logic.AutoDockActionFallback
import io.github.hoerire.free.logic.AutoDockActionGate
import io.github.hoerire.free.logic.AutoDockTakeoverWindow
import io.github.hoerire.free.logic.AutoDockActionOutcome
import io.github.hoerire.free.runtime.OemClasses
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.logic.AutoDockActionFallback.Entry
import io.github.hoerire.free.logic.AutoDockActionFallback.Step

/**
 * 「自动贴边」的系统侧执行器：名单里的应用以全屏回到后台时，自动收成贴边浮标。
 *
 * 本类只保留入口与编排，各部分的位置如下：
 * - 收窗条件（选定目标、排除没有真正回到后台的情形）：logic/AutoDockRules.kt；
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

/**
 * 自动贴边的主路径：跳过普通小窗形态，把全屏任务直接收成贴边浮标。
 *
 * 宿主把任务收成贴边浮标的链路（ExitFlexibleTaskToFloatStrategy）在收窗动画结束时还会调用
 * exitFlexibleTask(task, …, 16, sourceFrom)，把任务迁进贴边浮标态、隐藏窗口并移回后台。
 * 只调用 FloatHandleController#addFloatHandle 只会多出一个贴边浮标，任务本身仍是全屏态；
 * 缺少任务状态迁移会让恢复后的窗口尺寸和关闭行为异常，因此两步调用的顺序固定：
 * 1. 先 addFloatHandle(info, 1, true)：exitFlexibleTask 里有一句「任务不在贴边浮标列表就
 *    resetFlexibleTaskToFullScreen(task)」，先入列才能跳过它；
 * 2. 再 exitFlexibleTask(task, true, 16, 1)：迁移到贴边浮标态、隐藏窗口。
 * 顺序颠倒时任务尚未入列，exitFlexibleTask 会把任务重置回全屏。
 *
 * FlexibleTaskInfo 的 launchBounds 留空：点开贴边浮标时 startActivityByFloatInfo 会走
 * 「按屏幕比例重算默认 bounds」的分支，得到一个普通小窗；填入 calcFlexibleInfo 的结果
 * 得到的是迷你窗尺寸，点开贴边浮标时窗口过小。
 *
 * @param controller 宿主的小窗控制器，任务状态迁移在它上面执行。
 * @param logger 日志出口。
 * @param logOnce 同一日志码只记录一次的出口。
 */
internal class ColorOsAutoDockDirectDock(
    private val controller: Any,
    private val reader: ColorOsAutoDockTaskReader,
    private val handles: ColorOsAutoDockFloatHandles,
    private val logger: (String, Throwable?) -> Unit,
    private val logOnce: (String) -> Unit,
) {

    /**
     * 直建贴边浮标。
     *
     * @param startBounds 切走那一刻窗口的全屏 bounds，用来计算贴边浮标的锚点；为空时取任务此刻的 bounds。
     * @param orientation 收窗时定下的屏幕方向，写进贴边浮标信息。
     * @return 是否已收成贴边浮标；返回 false 时由调用方回退两步转换。
     */
    fun directToFloat(
        task: Any,
        packageName: String,
        startBounds: Rect?,
        orientation: Int,
    ): Boolean {
        val handle =
            handles.instance() ?: run {
                logOnce("AUTO_DOCK_DIRECT_NO_HANDLE")
                return false
            }
        val taskId = reader.taskIdOf(task)
        if (taskId < 0) {
            logOnce("AUTO_DOCK_DIRECT_NO_TASK_ID")
            return false
        }
        if (handles.isFloating(handle, taskId) == true) {
            logOnce("AUTO_DOCK_DIRECT_ALREADY_FLOATING")
            return true
        }
        val bounds = startBounds ?: reader.boundsOf(task)
        // 竖向锚点：全屏 bounds 的 top 是 0，直接传会让贴边浮标落在屏幕最上角；
        // 取 60% 高度，落在右侧中部，和手动收窗的观感也接近。
        val centerX = bounds?.centerX() ?: 0
        val anchorY =
            bounds?.let { (it.top + it.height() * BALL_ANCHOR_FRACTION).toInt() } ?: 0
        val info =
            handles.createInfo(handle, task, packageName, centerX, anchorY, orientation)
                ?: return false
        if (!handles.add(handle, info)) {
            logOnce("AUTO_DOCK_DIRECT_ADD_FAILED")
            return false
        }
        logger(
            "AUTO_DOCK_DIRECT_ADDED_task" + taskId + "_" + packageName +
                "_side" + OemReflection.readField(info, "side") +
                "_state" + OemReflection.call(info, "getFlexibleTaskState") +
                "_orient" + OemReflection.readField(info, "appOrientation") +
                "_scaleY" + OemReflection.readField(info, "scaleY"),
            null,
        )
        // 状态迁移：与 ExitFlexibleTaskToFloatStrategy#onMinimizeAnimationEndInner 同一次调用。
        val moved = migrateToFloat(task)
        if (!moved) {
            when (AutoDockActionOutcome.afterMigrationFailed(taskVisible = { reader.isTaskVisible(task) })) {
                AutoDockActionOutcome.FailedMigration.RemoveHandleAndFallBack -> {
                    handles.remove(handle, taskId, task)
                    logOnce("AUTO_DOCK_DIRECT_EXIT_FAILED_VISIBLE")
                    return false
                }
                AutoDockActionOutcome.FailedMigration.KeepHandle -> {
                    logger("AUTO_DOCK_DIRECT_EXIT_FAILED_HIDDEN_task" + taskId, null)
                    return true
                }
            }
        }
        logger("AUTO_DOCK_DIRECT_EXIT_OK_task" + taskId, null)
        return true
    }

    /** 任务迁进贴边浮标态并隐藏窗口；找不到 exitFlexibleTask 或调用抛出异常时返回 false。 */
    private fun migrateToFloat(task: Any): Boolean =
        runCatching {
            val taskClass = Class.forName(OemClasses.TASK, false, controller.javaClass.classLoader)
            val exit =
                OemReflection.findMethod(
                    controller.javaClass,
                    "exitFlexibleTask",
                    taskClass,
                    Boolean::class.javaPrimitiveType!!,
                    Int::class.javaPrimitiveType!!,
                    Int::class.javaPrimitiveType!!,
                ) ?: OemReflection.findMethodByArity(controller.javaClass, "exitFlexibleTask", 4)
                    ?: return@runCatching false
            exit.apply { isAccessible = true }
            exit.invoke(controller, task, true, FLOAT_EXIT_TO, FLOAT_SOURCE_FROM)
            true
        }.onFailure { logger("AUTO_DOCK_DIRECT_EXIT_ERROR", it as? RuntimeException) }
            .getOrDefault(false)

    private companion object {
        /** exitFlexibleTask 的 flexibleCustomTransition：16 = 收到贴边浮标（宿主 ToFloat 策略用的值）。 */
        const val FLOAT_EXIT_TO = 16

        /** 收窗来源：沿用宿主手势收窗的 1（即 setSourceFrom(1) 的取值），不另造取值。 */
        const val FLOAT_SOURCE_FROM = 1

        /** 贴边浮标纵向锚点占窗口高度的比例。 */
        const val BALL_ANCHOR_FRACTION = 0.6f
    }
}

/**
 * 自动贴边的回退路径：「全屏 → 小窗 → 贴边浮标」两步转换，只在直建贴边浮标失败后使用。
 *
 * 第一步把全屏任务转成普通小窗并轮询任务形态；转换完成后，第二步经宿主的退出门把任务收成贴边浮标。
 * 转换入口在 switchFocusedTaskToZoom 与 fullscreenToZoom 之间重试：前者要求任务仍聚焦，后者按任务处理。
 * 切换转场期间系统会拒绝或丢弃转换，只调用一次会遗漏；轮询节奏与入口的选择见 logic/AutoDockRules.kt。
 *
 * 策略对象与退出门的查找保留各自的写法，不换成 runtime/OemReflection.kt 的统一查找：
 * - ExitFlexibleTaskToFloatStrategy 的构造方法按参数类型（Task、boolean、Rect）选取，
 *   runtime/OemReflection.kt 不提供构造方法查找；
 * - setStartBounds / setSourceFrom 只按方法名与参数个数从公共方法里选取，宿主没有对应方法时不设置；
 * - exitFlexibleTaskWindowInnerLocked 用 getMethod 取公共方法。OemReflection.findMethod 沿继承链查找声明的方法，
 *   并放开非公共方法的可访问性，查找结果可能不同。
 *
 * @param controller 宿主的小窗控制器；小窗服务、退出门与形态判据都从它取。
 * @param handler 主线程的 Handler：每次轮询经它投递一次，全部在主线程执行。
 * @param logger 日志出口。
 * @param logOnce 同一日志码只记录一次的出口。
 */
internal class ColorOsAutoDockTwoStepDock(
    private val controller: Any,
    private val handler: Handler,
    private val reader: ColorOsAutoDockTaskReader,
    private val logger: (String, Throwable?) -> Unit,
    private val logOnce: (String) -> Unit,
) {

    /** 开始两步转换：转成普通小窗并轮询形态，转换完成后收成贴边浮标。 */
    fun start(task: Any, packageName: String, startBounds: Rect?) {
        convert(task, packageName, startBounds, waited = 0L, invoked = 0)
    }

    /**
     * 转成普通小窗并轮询形态：每 [AutoDockActionFallback.STEP_MS] 轮询一次，
     * 转换入口按 [AutoDockActionFallback.INVOKE_AT] 的节奏重试，转换完成、超时或调用次数用尽时结束。
     *
     * @param startBounds 切走那一刻窗口的全屏 bounds，作为收窗动画的起点。
     */
    private fun convert(
        task: Any,
        packageName: String,
        startBounds: Rect?,
        waited: Long,
        invoked: Int,
    ) {
        val state = ColorOsFlexibleWindowState.zoomStateOf(task)
        val step =
            AutoDockActionFallback.nextStep(state, waited, invoked) {
                reader.isTaskFocused(task) && reader.isTaskVisible(task)
            }
        when (step) {
            Step.Zoomed -> {
                logger("AUTO_DOCK_ZOOMED_" + packageName + "_w" + waited, null)
                exitToFloat(task, packageName, startBounds)
            }
            Step.Timeout ->
                logger(
                    "AUTO_DOCK_ZOOM_TIMEOUT_" + packageName + "_z" + state + "_i" + invoked,
                    null,
                )
            is Step.Invoke -> {
                val accepted =
                    if (step.entry == Entry.SwitchFocused) {
                        switchFocusedToZoom(task)
                    } else {
                        fullscreenToZoom(task)
                    }
                logger(
                    "AUTO_DOCK_CONVERT_" + step.entry.logLabel + "_" + (if (accepted) 1 else 0) +
                        "_" + packageName + "_z" + state + "_w" + waited,
                    null,
                )
                handler.postDelayed(
                    {
                        convert(
                            task,
                            packageName,
                            startBounds,
                            waited + AutoDockActionFallback.STEP_MS,
                            invoked + 1,
                        )
                    },
                    AutoDockActionFallback.STEP_MS,
                )
            }
            Step.Wait ->
                handler.postDelayed(
                    {
                        convert(
                            task,
                            packageName,
                            startBounds,
                            waited + AutoDockActionFallback.STEP_MS,
                            invoked,
                        )
                    },
                    AutoDockActionFallback.STEP_MS,
                )
        }
    }

    /** 「全屏 → 小窗」：目标此刻仍是聚焦的全屏任务时，用系统自己的就地切换。 */
    private fun switchFocusedToZoom(task: Any): Boolean {
        val result =
            runCatching {
                val service = flexibleService() ?: return@runCatching "no_service"
                val method =
                    OemReflection.findMethodByArity(service.javaClass, "switchFocusedTaskToZoom", 1)
                        ?: return@runCatching "no_method"
                method.apply { isAccessible = true }
                method.invoke(service, task)
                "ok"
            }
        result.exceptionOrNull()?.let { logger("AUTO_DOCK_SWITCH_ERROR", it as? RuntimeException) }
        return result.getOrNull() == "ok"
    }

    /** 「全屏 → 小窗」：按 Task 转换，不要求焦点（目标已经回到后台时走这条）。 */
    private fun fullscreenToZoom(task: Any): Boolean {
        val result =
            runCatching {
                val service = flexibleService() ?: return@runCatching "no_service"
                val method =
                    OemReflection.findMethod(service.javaClass, "fullscreenToZoom", task.javaClass)
                        ?: OemReflection.findMethodByArity(service.javaClass, "fullscreenToZoom", 1)
                        ?: return@runCatching "no_method"
                method.apply { isAccessible = true }
                method.invoke(service, task)
                "ok"
            }
        result.exceptionOrNull()?.let { logger("AUTO_DOCK_ZOOM_ERROR", it as? RuntimeException) }
        val reason = result.getOrNull() as? String
        if (reason != "ok") {
            logOnce("AUTO_DOCK_ZOOM_REJECT_" + (reason ?: "exception"))
            return false
        }
        return true
    }

    /** 宿主的小窗服务（mFlexibleWindowManagerService）；读不到返回 null。 */
    private fun flexibleService(): Any? =
        OemReflection.readField(controller, "mFlexibleWindowManagerService")

    /** 第二步：经宿主的退出门把普通小窗收成贴边浮标。 */
    private fun exitToFloat(task: Any, packageName: String, startBounds: Rect?) {
        if (runCatching {
                OemReflection.call(controller, "isFlexibleTaskAndHasCaption", task) as? Boolean == true
            }
                .getOrDefault(false) == false
        ) {
            logger("AUTO_DOCK_NO_CAPTION_" + packageName, null)
        }
        val result = runCatching { submitFloatExit(task, startBounds) }
        result.exceptionOrNull()?.let { logger("AUTO_DOCK_EXIT_ERROR", it as? RuntimeException) }
        logger(
            (if (result.getOrDefault(false)) "AUTO_DOCKED_" else "AUTO_DOCK_FAILED_") + packageName,
            null,
        )
    }

    /**
     * 以「收到贴边浮标」策略提交退出；策略类或构造方法找不到时返回 false。
     *
     * 不调用 setNoAnimation(true)：无动画分支在任务还没进浮动列表时走的是
     * resetFlexibleTaskToFullScreen（FlexibleTaskController#exitFlexibleTask 的
     * flexibleCustomTransition == 16 分支），并不会生成贴边浮标；真正建立贴边浮标的是
     * 动画分支里的 FloatHandleController.addFloatHandle。
     */
    private fun submitFloatExit(task: Any, startBounds: Rect?): Boolean {
        val loader = controller.javaClass.classLoader
        val strategyClass =
            Class.forName(OemClasses.EXIT_FLEXIBLE_TASK_TO_FLOAT_STRATEGY, false, loader)
        val taskClass = Class.forName(OemClasses.TASK, false, loader)
        val constructor =
            strategyClass.declaredConstructors.firstOrNull { candidate ->
                candidate.parameterTypes.size == 3 &&
                    candidate.parameterTypes[0] == taskClass &&
                    candidate.parameterTypes[1] == Boolean::class.javaPrimitiveType &&
                    candidate.parameterTypes[2] == Rect::class.java
            } ?: return false
        constructor.apply { isAccessible = true }
        // 恢复尺寸取窗口此刻的 bounds：用户点开贴边浮标展开时按它还原。
        val bounds = reader.boundsOf(task) ?: Rect()
        val strategy = constructor.newInstance(task, false, bounds)
        // 动画起点：切走那一刻窗口还在全屏，从这里收缩才是一段连续的动画。
        if (startBounds != null && !startBounds.isEmpty) {
            strategyClass.methods
                .firstOrNull { it.name == "setStartBounds" && it.parameterTypes.size == 1 }
                ?.let { setter ->
                    setter.apply { isAccessible = true }
                    runCatching { setter.invoke(strategy, Rect(startBounds)) }
                }
        }
        strategyClass.methods
            .firstOrNull { it.name == "setSourceFrom" && it.parameterTypes.size == 1 }
            ?.let { setter ->
                setter.apply { isAccessible = true }
                runCatching { setter.invoke(strategy, 1) }
            }
        val baseClass =
            Class.forName(OemClasses.ABS_FLEXIBLE_TASK_EXIT_STRATEGY, false, loader)
        val inner = controller.javaClass.getMethod("exitFlexibleTaskWindowInnerLocked", baseClass)
        inner.apply { isAccessible = true }
        inner.invoke(controller, strategy)
        return true
    }
}
