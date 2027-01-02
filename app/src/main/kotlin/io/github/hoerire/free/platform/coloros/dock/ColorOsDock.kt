package io.github.hoerire.free.platform.coloros.dock

import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import io.github.hoerire.free.log.VerboseLog
import io.github.hoerire.free.logic.window.DockActionFallback
import io.github.hoerire.free.logic.window.DockActionGate
import io.github.hoerire.free.logic.window.DockTakeoverWindow
import io.github.hoerire.free.logic.window.DockActionOutcome
import io.github.hoerire.free.runtime.OemClasses
import io.github.hoerire.free.runtime.OemReflection
import java.util.concurrent.ConcurrentHashMap
import io.github.hoerire.free.logic.window.DockActionFallback.Entry
import io.github.hoerire.free.logic.window.DockActionFallback.Step
import io.github.hoerire.free.platform.coloros.freeform.ColorOsFlexibleWindowState
import io.github.hoerire.free.logic.window.DockActionOrientation
import io.github.hoerire.free.hook.system.ImeWindowVisibility

// ColorOS 贴边收窗执行：入口编排、直建贴边浮标与两步回退路径。

/**
 * 贴边收窗的输入/重复门禁（纯规则 + 输入法状态查询）。
 *
 * 输入法可见/激活时（含键盘动画、收起瞬间与实体键盘编辑态）不收窗，避免打字时反复
 * 把正在编辑的应用收成贴边浮标；同一应用短时间内只尝试一次，抑制反复 DOCK。
 */
internal object DockInputPolicy {
    /** 同一应用两次贴边收窗尝试之间的最短间隔（毫秒）。 */
    const val REPEAT_SUPPRESSION_MS = 15_000L

    enum class Reject(val logSuffix: String) {
        IME("IME"),
        TARGET_FOCUSED("TARGET_FOCUSED"),
        REPEAT("REPEAT"),
    }

    fun reject(
        imeActive: Boolean,
        targetFocused: Boolean,
        lastAttemptAt: Long?,
        nowMs: Long,
        repeatWindowMs: Long = REPEAT_SUPPRESSION_MS,
    ): Reject? =
        when {
            imeActive -> Reject.IME
            targetFocused -> Reject.TARGET_FOCUSED
            lastAttemptAt != null &&
                nowMs >= lastAttemptAt &&
                nowMs - lastAttemptAt < repeatWindowMs -> Reject.REPEAT
            else -> null
        }

    fun isImeBlocking(): Boolean =
        runCatching { ImeWindowVisibility.isActive() }.getOrDefault(false)
}


/**
 * 贴边收窗的系统侧执行器：轻击手势横条选「贴边浮标」时，先回桌面，转场结束后把目标任务收成贴边浮标。
 *
 * 本类只保留入口与编排，各部分的位置如下：
 * - 收窗条件（选定目标、排除没有真正回到后台的情形）：logic/window/WindowRules.kt；
 * - 任务表与任务属性的读取：[ColorOsDockTaskReader]；
 * - 直建贴边浮标：[ColorOsDockDirectDock]；直建失败后的回退「全屏 → 小窗 → 贴边浮标」：[ColorOsDockTwoStepDock]；
 * - 收窗方向的记录与选定：[ColorOsDockOrientation]。
 *
 * 收窗入口是轻击横条「先回桌面再收窗」：由 GestureBarDockHook 在回桌面转场结束后
 * 投递到主线程调用 [dockAfterHome]。这一刻应用任务还在任务树里、bounds 仍是全屏，
 * 可据此计算贴边浮标锚点，并为失败回退保留动画起点。
 *
 * 已经是普通小窗、迷你窗或贴边浮标的任务不接管；所有应用一视同仁，不区分游戏。
 * 主路径先 addFloatHandle(info, 1, true) 入列，再 exitFlexibleTask(task, true, 16, 1) 迁移任务，顺序不能颠倒；
 * 只有直建失败才回退两步转换。早退和失败分支均保留诊断码。
 *
 * @param controller 宿主的小窗控制器。
 * @param logger 日志出口。
 */
internal class ColorOsDock(
    private val controller: Any,
    private val logger: (String, Throwable?) -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())
    private val reported = HashSet<String>()

    private val reader = ColorOsDockTaskReader(controller, logger)
    private val handles = ColorOsDockFloatHandles(controller, logger) { logOnce(it) }
    private val direct = ColorOsDockDirectDock(controller, reader, handles, logger) { logOnce(it) }
    private val twoStep = ColorOsDockTwoStepDock(
        controller, handler, reader, logger, { logOnce(it) },
    )
    private val orientation = ColorOsDockOrientation(reader)

    /** 正在收的任务：同一任务短时间内只接管一次，连续切换不会收两遍。 */
    private val takeover = DockTakeoverWindow()

    /** 最近一次贴边收窗尝试时刻（key = 用户 + 包名）：抑制短时间反复收窗。 */
    private val lastAttempts = ConcurrentHashMap<String, Long>()

    /**
     * 安装时记录直建贴边浮标所需的控制器、方法和信息类是否可用。
     * system_server 启动后即可从诊断码定位缺失项，无需等待手动贴边触发。
     */
    fun logApiState() {
        val ready = handles.apiReadiness()
        logger(
            "DOCK_API_READY_h" + (if (ready.handle) 1 else 0) +
                "_add" + (if (ready.add) 1 else 0) +
                "_exit" + (if (ready.exit) 1 else 0) +
                "_builder" + (if (ready.builder) 1 else 0) +
                "_info" + (if (ready.info) 1 else 0),
            null,
        )
    }

    /**
     * 轻击横条选「贴边浮标」：回桌面转场结束后调用（主线程），
     * 找到该应用的全屏任务并收成贴边浮标（直建失败回退两步转换）。
     *
     * [taskId] 是前台记录里的任务号：主应用与分身包名相同，只按包名会选到另一个实例，
     * 有任务号时必须精确匹配；找不到时跳过，防止误收同包的其它任务。
     */
    fun dockAfterHome(
        packageName: String,
        taskId: Int = 0,
        userId: Int? = null,
    ): Boolean {
        // 输入法可见/激活时不收窗：打字中的应用不能被贴边收窗打断。
        if (DockInputPolicy.isImeBlocking()) {
            logger("DOCK_SKIP_IME_" + packageName, null)
            return false
        }
        val tasks = reader.tasksOfFocusedDisplay()
        if (tasks == null) {
            logOnce("DOCK_NO_TASKS")
            return false
        }
        val mine =
            tasks.filter {
                reader.packageOfTask(it) == packageName && (userId == null || reader.userIdOf(it) == userId)
            }
        if (mine.isEmpty()) {
            logOnce("DOCK_NO_TASK_" + packageName + "_" + reader.describe(tasks))
            return false
        }
        val selection =
            DockActionGate.selectTarget(
                recordedTaskId = taskId,
                samePackageTasks = mine,
                taskIdOf = { reader.taskIdOf(it) },
                inFlexibleScenario = { reader.isFlexibleScenario(it) },
            )
        if (selection.recordedTaskIdMissed) {
            // 有明确的任务号却找不到时，不随意收同包的另一个页面或分身任务。
            logger("DOCK_TASK_ID_MISS_" + packageName + "_" + taskId, null)
            return false
        }
        val task = selection.task
        if (task == null) {
            logger("DOCK_SKIP_WINDOW_" + packageName, null)
            return false
        }
        // 目标自己不在全屏形态（分屏 / 画中画 / 自由窗）时不接管：它没有真正回到后台，
        // 收成贴边浮标会把用户正在看的那块窗口抽走。
        if (reader.isPartialWindow(task)) {
            logger("DOCK_SKIP_PARTIAL_SELF_" + packageName, null)
            return false
        }
        // 新前台只是普通小窗 / 迷你窗 / 分屏 / 画中画盖在目标上面时，目标仍可见、没有回到后台，同样不收。
        // 判据不看目标自己的 isVisible：后台挂机保活会把它的可见性留住，全屏切走时也会读到「仍可见」。
        val covering =
            DockActionGate.partialForegroundCovering(
                focusedTask = { tasks.firstOrNull { reader.isTaskFocused(it) } },
                targetTaskId = { reader.taskIdOf(task) },
                taskIdOf = { reader.taskIdOf(it) },
                inFlexibleScenario = { reader.isFlexibleScenario(it) },
                isPartialWindow = { reader.isPartialWindow(it) },
            )
        if (covering != null) {
            logger(
                "DOCK_SKIP_PARTIAL_FOREGROUND_" + packageName +
                    "_fg_" + reader.packageOfTask(covering) + "#" + reader.taskIdOf(covering),
                null,
            )
            return false
        }
        val taskId = reader.taskIdOf(task)
        val now = SystemClock.uptimeMillis()
        val attemptKey = (userId ?: -1).toString() + ":" + packageName
        val inputReject =
            DockInputPolicy.reject(
                imeActive = DockInputPolicy.isImeBlocking(),
                targetFocused = taskId > 0 && reader.isTaskFocused(task),
                lastAttemptAt = lastAttempts[attemptKey],
                nowMs = now,
            )
        if (inputReject != null) {
            logger("DOCK_SKIP_" + inputReject.logSuffix + "_" + packageName + "_task" + taskId, null)
            return false
        }
        // 兜底：任务正在关闭（标题栏 × / 横条 / 点窗外）时不要再收一次。
        if (io.github.hoerire.free.hook.system.TaskCloseGuard.active(taskId)) {
            logger("DOCK_SKIP_CLOSING_" + packageName, null)
            return false
        }
        if (takeover.isPending(taskId, nowMs = { now })) {
            logger("DOCK_PENDING_" + packageName, null)
            return false
        }
        takeover.markPending(taskId, now)
        lastAttempts[attemptKey] = now
        if (lastAttempts.size > 64) {
            val cutoff = now - DockInputPolicy.REPEAT_SUPPRESSION_MS * 4
            lastAttempts.entries.removeIf { it.value < cutoff }
        }
        // 此刻窗口仍是全屏，bounds 就是收窗动画的起点。
        val startBounds = reader.boundsOf(task)
        val decided = orientation.resolveFor(task, startBounds, packageName)
        logger(
            "DOCK_ORIENT_" + packageName + "_v" + decided.orientation + "_src" + decided.source,
            null,
        )
        return dock(task, packageName, startBounds, decided.orientation)
    }

    /** 回桌面后收窗前探测到的任务状态。 */
    data class HomeDockProbe(
        val targetExists: Boolean,
        val targetFocused: Boolean,
        val foregroundPackage: String?,
    )

    /**
     * 轻击横条选「贴边浮标」时：回桌面转场后探测目标任务与当前焦点任务。
     *
     * 只读任务树：目标任务按任务号+包名+用户精确匹配（分身不串），焦点按 isTaskFocused 读包名。
     * 取不到任务树时返回 targetExists=false，由规则安全放弃。
     */
    fun probeHomeDock(packageName: String, taskId: Int, userId: Int?): HomeDockProbe {
        val tasks = reader.tasksOfFocusedDisplay()
            ?: return HomeDockProbe(false, false, null)
        val focused = tasks.firstOrNull { reader.isTaskFocused(it) }
        val target =
            tasks.firstOrNull { task ->
                reader.taskIdOf(task) == taskId &&
                    reader.packageOfTask(task) == packageName &&
                    (userId == null || reader.userIdOf(task) == userId)
            }
        return HomeDockProbe(
            targetExists = target != null,
            targetFocused = target != null && reader.isTaskFocused(target),
            foregroundPackage = focused?.let(reader::packageOfTask),
        )
    }

    /** 收窗：按任务形态确认需要收，再直建贴边浮标；直建失败才回退两步转换。 */
    private fun dock(
        task: Any,
        packageName: String,
        startBounds: Rect?,
        orientation: Int,
    ): Boolean {
        // 二次确认：选择目标到真正收窗之间输入法可能刚弹出，此时保持系统原状。
        if (DockInputPolicy.isImeBlocking()) {
            logger("DOCK_SKIP_IME_" + packageName, null)
            return false
        }
        val state = ColorOsFlexibleWindowState.zoomStateOf(task)
        when (DockActionFallback.route(state, inFlexibleScenario = { reader.isFlexibleScenario(task) })) {
            DockActionFallback.Route.AlreadyDocked -> {
                logger("DOCK_ALREADY_" + state + "_" + packageName, null)
                return false
            }
            DockActionFallback.Route.SkipFloatingTask -> {
                logger("DOCK_SKIP_WINDOW_" + packageName, null)
                return false
            }
            DockActionFallback.Route.DockFullscreen -> Unit
        }
        logger("DOCK_DOCKING_" + packageName, null)
        // 主路径：跳过普通小窗形态，直接建立贴边浮标；两步宿主调用的顺序见 ColorOsDockDirectDock。
        if (direct.directToFloat(task, packageName, startBounds, orientation)) {
            logger("DOCKED_" + packageName, null)
            return true
        }
        // 兜底：直建失败时退回「全屏 → 小窗 → 贴边浮标」两步转换。
        logger("DOCK_DIRECT_FAILED_" + packageName, null)
        twoStep.start(task, packageName, startBounds)
        return true
    }

    /**
     * 在轻击横条发起回桌面之前（目标仍在前台）记下它的屏幕方向，收窗时优先采用。
     * 记录时刻与依据见 [ColorOsDockOrientation]。
     */
    fun rememberOrientation(packageName: String) {
        orientation.remember(packageName)
    }

    /** 同一日志码在本执行器内只记录一次。 */
    private fun logOnce(code: String) {
        if (!reported.add(code)) return
        logger(code, null)
    }
}

/**
 * 贴边收窗的主路径：跳过普通小窗形态，把全屏任务直接收成贴边浮标。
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
internal class ColorOsDockDirectDock(
    private val controller: Any,
    private val reader: ColorOsDockTaskReader,
    private val handles: ColorOsDockFloatHandles,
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
                logOnce("DOCK_DIRECT_NO_HANDLE")
                return false
            }
        val taskId = reader.taskIdOf(task)
        if (taskId < 0) {
            logOnce("DOCK_DIRECT_NO_TASK_ID")
            return false
        }
        if (handles.isFloating(handle, taskId) == true) {
            logOnce("DOCK_DIRECT_ALREADY_FLOATING")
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
        val addArity = handles.add(handle, info)
        if (addArity == null) {
            logOnce("DOCK_DIRECT_ADD_FAILED")
            return false
        }
        logger(
            "DOCK_DIRECT_ADDED_task" + taskId + "_" + packageName +
                "_side" + OemReflection.readField(info, "side") +
                "_state" + OemReflection.call(info, "getFlexibleTaskState") +
                "_orient" + OemReflection.readField(info, "appOrientation") +
                "_scaleY" + OemReflection.readField(info, "scaleY") +
                if (VerboseLog.enabled) directIdentity(task, taskId, info, addArity) else "",
            null,
        )
        // 状态迁移：与 ExitFlexibleTaskToFloatStrategy#onMinimizeAnimationEndInner 同一次调用。
        val exitBranch = migrateToFloat(task)
        if (exitBranch == null) {
            when (DockActionOutcome.afterMigrationFailed(taskVisible = { reader.isTaskVisible(task) })) {
                DockActionOutcome.FailedMigration.RemoveHandleAndFallBack -> {
                    handles.remove(handle, taskId, task)
                    logOnce("DOCK_DIRECT_EXIT_FAILED_VISIBLE")
                    return false
                }
                DockActionOutcome.FailedMigration.KeepHandle -> {
                    logger("DOCK_DIRECT_EXIT_FAILED_HIDDEN_task" + taskId, null)
                    return true
                }
            }
        }
        logger("DOCK_DIRECT_EXIT_OK_task" + taskId + if (VerboseLog.enabled) "_exit" + exitBranch else "", null)
        return true
    }

    /** 仅记录 add 实参的字段快照，不调用宿主查询，也不把它当作原生名单或隐藏依据。 */
    private fun directIdentity(task: Any, taskId: Int, info: Any, addArity: Int): String {
        fun field(owner: Any, name: String) = runCatching { OemReflection.readField(owner, name) as? Int }.getOrNull()
        val user = field(task, "mUserId")
        val infoTask = field(info, "taskId")
        val infoUser = field(info, "userId")
        val match = when {
            taskId <= 0 || user == null || user < 0 || infoTask == null || infoTask <= 0 ||
                infoUser == null || infoUser < 0 -> "unknown"
            taskId == infoTask && user == infoUser -> "yes"
            else -> "no"
        }
        return "_add" + addArity + "_u" + (user ?: "unknown") + "_infoTask" + (infoTask ?: "unknown") +
            "_infoUser" + (infoUser ?: "unknown") + "_match" + match
    }

    /** 调用未抛出时返回实际选用的签名分支；缺失或异常返回 null，仍走原失败处理。 */
    private fun migrateToFloat(task: Any): String? =
        runCatching {
            val taskClass = Class.forName(OemClasses.TASK, false, controller.javaClass.classLoader)
            val exact =
                OemReflection.findMethod(
                    controller.javaClass,
                    "exitFlexibleTask",
                    taskClass,
                    Boolean::class.javaPrimitiveType!!,
                    Int::class.javaPrimitiveType!!,
                    Int::class.javaPrimitiveType!!,
                )
            val exit = exact ?: OemReflection.findMethodByArity(controller.javaClass, "exitFlexibleTask", 4)
                ?: return@runCatching null
            exit.apply { isAccessible = true }
            exit.invoke(controller, task, true, FLOAT_EXIT_TO, FLOAT_SOURCE_FROM)
            if (exact != null) "Exact" else "Arity4"
        }.onFailure { logger("DOCK_DIRECT_EXIT_ERROR", it as? RuntimeException) }
            .getOrNull()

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
 * 贴边收窗的回退路径：「全屏 → 小窗 → 贴边浮标」两步转换，只在直建贴边浮标失败后使用。
 *
 * 第一步把全屏任务转成普通小窗并轮询任务形态；转换完成后，第二步经宿主的退出门把任务收成贴边浮标。
 * 转换入口在 switchFocusedTaskToZoom 与 fullscreenToZoom 之间重试：前者要求任务仍聚焦，后者按任务处理。
 * 切换转场期间系统会拒绝或丢弃转换，只调用一次会遗漏；轮询节奏与入口的选择见 logic/window/WindowRules.kt。
 *
 * 策略对象与退出门的查找保留各自的写法，不换成 runtime/Runtime.kt 的统一查找：
 * - ExitFlexibleTaskToFloatStrategy 的构造方法按参数类型（Task、boolean、Rect）选取，
 *   runtime/Runtime.kt 不提供构造方法查找；
 * - setStartBounds / setSourceFrom 只按方法名与参数个数从公共方法里选取，宿主没有对应方法时不设置；
 * - exitFlexibleTaskWindowInnerLocked 用 getMethod 取公共方法。OemReflection.findMethod 沿继承链查找声明的方法，
 *   并放开非公共方法的可访问性，查找结果可能不同。
 *
 * @param controller 宿主的小窗控制器；小窗服务、退出门与形态判据都从它取。
 * @param handler 主线程的 Handler：每次轮询经它投递一次，全部在主线程执行。
 * @param logger 日志出口。
 * @param logOnce 同一日志码只记录一次的出口。
 */
internal class ColorOsDockTwoStepDock(
    private val controller: Any,
    private val handler: Handler,
    private val reader: ColorOsDockTaskReader,
    private val logger: (String, Throwable?) -> Unit,
    private val logOnce: (String) -> Unit,
) {

    /** 开始两步转换：转成普通小窗并轮询形态，转换完成后收成贴边浮标。 */
    fun start(task: Any, packageName: String, startBounds: Rect?) {
        convert(task, packageName, startBounds, waited = 0L, invoked = 0)
    }

    /**
     * 转成普通小窗并轮询形态：每 [DockActionFallback.STEP_MS] 轮询一次，
     * 转换入口按 [DockActionFallback.INVOKE_AT] 的节奏重试，转换完成、超时或调用次数用尽时结束。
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
            DockActionFallback.nextStep(state, waited, invoked) {
                reader.isTaskFocused(task) && reader.isTaskVisible(task)
            }
        when (step) {
            Step.Zoomed -> {
                logger("DOCK_ZOOMED_" + packageName + "_w" + waited, null)
                exitToFloat(task, packageName, startBounds)
            }
            Step.Timeout ->
                logger(
                    "DOCK_ZOOM_TIMEOUT_" + packageName + "_z" + state + "_i" + invoked,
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
                    "DOCK_CONVERT_" + step.entry.logLabel + "_" + (if (accepted) 1 else 0) +
                        "_" + packageName + "_z" + state + "_w" + waited,
                    null,
                )
                handler.postDelayed(
                    {
                        convert(
                            task,
                            packageName,
                            startBounds,
                            waited + DockActionFallback.STEP_MS,
                            invoked + 1,
                        )
                    },
                    DockActionFallback.STEP_MS,
                )
            }
            Step.Wait ->
                handler.postDelayed(
                    {
                        convert(
                            task,
                            packageName,
                            startBounds,
                            waited + DockActionFallback.STEP_MS,
                            invoked,
                        )
                    },
                    DockActionFallback.STEP_MS,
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
        result.exceptionOrNull()?.let { logger("DOCK_SWITCH_ERROR", it as? RuntimeException) }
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
        result.exceptionOrNull()?.let { logger("DOCK_ZOOM_ERROR", it as? RuntimeException) }
        val reason = result.getOrNull() as? String
        if (reason != "ok") {
            logOnce("DOCK_ZOOM_REJECT_" + (reason ?: "exception"))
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
            logger("DOCK_NO_CAPTION_" + packageName, null)
        }
        val result = runCatching { submitFloatExit(task, startBounds) }
        result.exceptionOrNull()?.let { logger("DOCK_EXIT_ERROR", it as? RuntimeException) }
        logger(
            (if (result.getOrDefault(false)) "DOCKED_" else "DOCK_FAILED_") + packageName,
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

// ColorOS 贴边收窗支撑：贴边浮标控制器访问、任务读取与收窗方向。


/**
 * 贴边浮标控制器的访问：取控制器实例，查询与增删贴边浮标，并构造贴边浮标信息。
 *
 * 只执行宿主读取与动作，不做判断。贴边浮标入列与任务迁移的先后在 ColorOsDockDirectDock，
 * 迁移失败后的处置在 logic/window/WindowRules.kt。
 *
 * 类与方法的查找保留各自的写法，不换成 runtime/Runtime.kt 的统一查找，依据如下：
 * - 类查找用 Class.forName(name, false, loader)：直接向类加载器解析类，不经过类加载器对 loadClass 的覆写，
 *   OemReflection.loadOrNull 一律调用 loader.loadClass；
 * - FloatHandleController.getInstance 与 createFloatHandleInfo 用 declaredMethods / getDeclaredMethod 只查本类声明的
 *   方法，OemReflection.findMethod 沿继承链查找；
 * - addFloatHandle 按第一个参数能否接受贴边浮标信息筛选，并在 2 参与 3 参的重载里取参数多的一个，
 *   OemReflection.findMethodByArity 只按参数个数取第一个。
 *
 * FloatHandleInfo 与 FlexibleTaskInfo.Builder 的全限定名由本类持有：runtime/Runtime.kt 未收录这两项。
 *
 * @param controller 宿主的小窗控制器；类加载器从它取。
 * @param logger 日志出口。
 * @param logOnce 同一日志码只记录一次的出口。
 */
internal class ColorOsDockFloatHandles(
    private val controller: Any,
    private val logger: (String, Throwable?) -> Unit,
    private val logOnce: (String) -> Unit,
) {

    /** 宿主的类加载器。 */
    private val loader: ClassLoader? get() = controller.javaClass.classLoader

    /** 贴边浮标控制器实例（FloatHandleController.getInstance）；取不到返回 null。 */
    fun instance(): Any? =
        runCatching {
            Class.forName(OemClasses.FLOAT_HANDLE_CONTROLLER, false, loader)
                .getDeclaredMethod("getInstance")
                .apply { isAccessible = true }
                .invoke(null)
        }.getOrNull()

    /** 该任务是否已在贴边浮标列表里；读不到返回 null。 */
    fun isFloating(handle: Any, taskId: Int): Boolean? =
        runCatching { OemReflection.call(handle, "isInFloatingList", taskId) as? Boolean }.getOrNull()

    /**
     * 把贴边浮标信息加入贴边浮标列表：addFloatHandle(info, 1, true)。
     *
     * 第二个参数 1 是 FloatHandleController.FLAG_ADD_FLOAT。第三参 needGrowthAnim 必须传 true：
     * 传 false 时窗口已建立但停在不可见状态（mViewVisibility=0x4），贴边浮标不会显示。
     * 宿主只有 2 参重载时不传该参数。
     *
     * @return 调用成功时返回选中重载的参数个数，找不到或调用异常时返回 null。
     */
    fun add(handle: Any, info: Any): Int? =
        runCatching {
            val add =
                handle.javaClass.declaredMethods
                    .filter { method ->
                        method.name == "addFloatHandle" &&
                            (method.parameterCount == 2 || method.parameterCount == 3) &&
                            method.parameterTypes[0].isAssignableFrom(info.javaClass)
                    }
                    .maxByOrNull { it.parameterCount }
                    ?: return@runCatching null
            add.apply { isAccessible = true }
            val arity = add.parameterCount
            if (arity == 3) {
                add.invoke(handle, info, FLOAT_FLAG_ADD, true)
            } else {
                add.invoke(handle, info, FLOAT_FLAG_ADD)
            }
            arity
        }.getOrNull()

    /** 把该任务的贴边浮标移出贴边浮标列表；宿主没有对应方法时不做任何事。 */
    fun remove(handle: Any, taskId: Int, task: Any) {
        runCatching {
            OemReflection.findMethodByArity(handle.javaClass, "removeFloatHandle", 4)
                ?.apply { isAccessible = true }
                ?.invoke(handle, taskId, task, false, 0)
        }
    }

    /**
     * 构造贴边浮标信息，只带「普通小窗」语义；拿不到返回 null。
     *
     * @param centerX 贴边浮标的横向锚点。
     * @param top 贴边浮标的纵向锚点。
     * @param orientation 收窗时定下的屏幕方向；小于 0 表示取不到，不写入。
     */
    fun createInfo(
        handle: Any,
        task: Any,
        packageName: String,
        centerX: Int,
        top: Int,
        orientation: Int,
    ): Any? {
        val flexibleTaskInfo = buildBareFlexibleTaskInfo(loader) ?: return null
        val create =
            handle.javaClass.declaredMethods
                .filter { method ->
                    method.name == "createFloatHandleInfo" &&
                        method.parameterCount == 4 &&
                        method.parameterTypes.last().isAssignableFrom(task.javaClass)
                }
                .onEach { runCatching { it.isAccessible = true } }
        if (create.isEmpty()) {
            logOnce("DOCK_DIRECT_NO_CREATE_INFO")
            return null
        }
        for (method in create) {
            var intSeen = 0
            val filled =
                method.parameterTypes.map { type ->
                    when {
                        type.isAssignableFrom(task.javaClass) -> task
                        type == Int::class.javaPrimitiveType -> {
                            val value = if (intSeen == 0) centerX else top
                            intSeen++
                            value
                        }
                        type.isAssignableFrom(flexibleTaskInfo.javaClass) -> flexibleTaskInfo
                        else -> null
                    }
                }
            val info =
                runCatching { method.invoke(handle, *filled.toTypedArray()) }.getOrNull()
                    ?: continue
            // 点开贴边浮标时 startActivityByFloatInfo 会用 info.appOrientation 调
            // calcDefaultLaunchBounds（反编译确认）。模块侧构造的信息默认 -2（未指定），
            // 横屏应用会被算成竖屏的普通小窗，因此写入收窗时定下的屏幕方向。
            if (orientation >= 0) {
                runCatching { OemReflection.writeField(info, "appOrientation", orientation) }
                runCatching {
                    OemReflection.writeField(flexibleTaskInfo, "appOrientation", orientation)
                }
            }
            // createFloatHandleInfo 用 componentName 推导包名，个别任务推导不出来：缺省时补写。
            runCatching {
                if (OemReflection.readField(info, "packageName") == null) {
                    val field = OemReflection.findField(info.javaClass, "packageName")
                    if (field != null) {
                        field.apply { isAccessible = true }
                        field.set(info, packageName)
                    }
                }
            }
            runCatching {
                OemReflection.requireMethod(info.javaClass, "setFlexibleTaskState", 1)
                    .invoke(info, ColorOsFlexibleWindowState.ORDINARY)
            }
            return info
        }
        return null
    }

    /**
     * 空的 FlexibleTaskInfo：launchBounds 留空（点开贴边浮标时系统自己算普通小窗的 bounds），
     * flexibleState 标成普通小窗，resizeMode 1 = 可缩放。
     */
    private fun buildBareFlexibleTaskInfo(loader: ClassLoader?): Any? {
        val classLoader = loader ?: return null
        val builderClass =
            runCatching { Class.forName(FLEXIBLE_TASK_INFO_BUILDER, false, classLoader) }
                .getOrNull() ?: return null
        val builder =
            runCatching {
                builderClass.declaredConstructors.firstOrNull { it.parameterCount == 1 }
                    ?.apply { isAccessible = true }
                    ?.newInstance(null)
            }.getOrNull() ?: return null
        runCatching {
            builderClass.getMethod("setLaunchBounds", Rect::class.java).invoke(builder, Rect())
            builderClass.getMethod("setScale", Float::class.javaPrimitiveType)
                .invoke(builder, 1.0f)
            builderClass.getMethod("setResizeMode", Int::class.javaPrimitiveType).invoke(builder, 1)
            builderClass.getMethod("setFlexibleState", Int::class.javaPrimitiveType)
                .invoke(builder, ColorOsFlexibleWindowState.ORDINARY)
            builderClass.getMethod("setCornerRadius", Int::class.javaPrimitiveType).invoke(builder, -1)
        }.onFailure { logger("DOCK_DIRECT_INFO_BUILD_ERROR", it as? RuntimeException) }
        return runCatching { builderClass.getMethod("build").invoke(builder) }.getOrNull()
    }

    /** 直建贴边浮标所需的宿主成员是否可用。 */
    class ApiReadiness(
        /** 贴边浮标控制器实例取得到。 */
        val handle: Boolean,
        /** 贴边浮标控制器有至少 2 参的 addFloatHandle。 */
        val add: Boolean,
        /** 小窗控制器有 4 参的 exitFlexibleTask。 */
        val exit: Boolean,
        /** FlexibleTaskInfo.Builder 类存在。 */
        val builder: Boolean,
        /** FloatHandleInfo 类存在。 */
        val info: Boolean,
    )

    /** 探测直建贴边浮标所需的宿主成员是否可用；各项分别探测，一项缺失不影响其余项的结果。 */
    fun apiReadiness(): ApiReadiness {
        val handle = instance()
        val addReady =
            handle?.javaClass?.declaredMethods
                ?.any { it.name == "addFloatHandle" && it.parameterCount >= 2 } == true
        val exitReady =
            OemReflection.findMethodByArity(controller.javaClass, "exitFlexibleTask", 4) != null
        val builderReady =
            runCatching { Class.forName(FLEXIBLE_TASK_INFO_BUILDER, false, loader) }.isSuccess
        val infoReady =
            runCatching { Class.forName(FLOAT_HANDLE_INFO_CLASS, false, loader) }.isSuccess
        return ApiReadiness(
            handle = handle != null,
            add = addReady,
            exit = exitReady,
            builder = builderReady,
            info = infoReady,
        )
    }

    private companion object {
        /** FloatHandleController.FLAG_ADD_FLOAT：新加一个贴边浮标。 */
        const val FLOAT_FLAG_ADD = 1

        const val FLOAT_HANDLE_INFO_CLASS =
            "com.android.server.wm.floathandle.FloatHandleInfo"

        const val FLEXIBLE_TASK_INFO_BUILDER =
            "com.android.server.wm.FlexibleTaskInfo\$Builder"
    }
}

/**
 * 贴边收窗的任务读取：取焦点显示上的任务表，并读出单个任务的包名、任务号、焦点、可见性、窗口形态、bounds 与屏幕方向。
 *
 * 只读宿主状态，不做判断；收窗条件在 logic/window/WindowRules.kt。
 * 反射取不到值时返回 null、false 或 -1，由调用方决定降级方式。
 *
 * 不复用 ColorOsFreeformTaskReader：两者的读取语义不同，换用会改变贴边收窗的行为。
 * 任务树的下钻深度上限这里是 8、ColorOsFreeformTaskReader 是 12；
 * 任务表扫描失败时这里要记录日志码 DOCK_TASK_SCAN_FAILED，ColorOsFreeformTaskReader 不记录。
 *
 * @param controller 宿主的小窗控制器；任务表与浮动场景判据都从它取。
 * @param logger 任务表扫描失败时的日志出口。
 */
internal class ColorOsDockTaskReader(
    private val controller: Any,
    private val logger: (String, Throwable?) -> Unit,
) {

    /** 焦点显示上的全部任务；取不到返回 null，并记录扫描失败的日志码。 */
    fun tasksOfFocusedDisplay(): List<Any>? =
        try {
            val atms = OemReflection.readField(controller, "mAtms") ?: return null
            val root = OemReflection.readField(atms, "mRootWindowContainer") ?: return null
            val display =
                OemReflection.requireMethod(root.javaClass, "getTopFocusedDisplayContent", 0)
                    .invoke(root) ?: return null
            val collected = ArrayList<Any>(8)
            collectTasks(display, collected, 0)
            collected
        } catch (caught: ReflectiveOperationException) {
            logger("DOCK_TASK_SCAN_FAILED", caught)
            null
        } catch (caught: RuntimeException) {
            logger("DOCK_TASK_SCAN_FAILED", caught)
            null
        }

    /** 只沿 DisplayArea / DisplayContent 下钻；任务节点一命中就收。 */
    private fun collectTasks(container: Any, out: MutableList<Any>, depth: Int) {
        if (depth > MAX_TASK_WALK_DEPTH) return
        val self = OemReflection.requireMethod(container.javaClass, "asTask", 0).invoke(container)
        if (self != null) {
            out.add(self)
            return
        }
        val typeName = container.javaClass.name
        if (!typeName.contains("DisplayArea") &&
            !typeName.contains("DisplayContent") &&
            !typeName.contains("RootWindowContainer")
        ) {
            return
        }
        val count =
            OemReflection.requireMethod(container.javaClass, "getChildCount", 0).invoke(container)
                as? Int ?: 0
        if (count <= 0) return
        val childAt = OemReflection.requireMethod(container.javaClass, "getChildAt", 1)
        for (index in 0 until count) {
            val child = childAt.invoke(container, index) ?: continue
            collectTasks(child, out, depth + 1)
        }
    }

    /** 宿主的判据：该任务是否属于浮动窗口场景（普通小窗、迷你窗、贴边浮标都算）。 */
    fun isFlexibleScenario(task: Any): Boolean =
        runCatching {
            OemReflection.call(controller, "isTaskInFlexibleScenario", task) as? Boolean ?: false
        }.getOrDefault(false)

    /** 该任务此刻是不是焦点任务（Task#isFocused 是包内方法，要放开可访问性）。 */
    fun isTaskFocused(task: Any): Boolean =
        runCatching {
            val method = OemReflection.findMethod(task.javaClass, "isFocused")
            method?.apply { isAccessible = true }
            method?.invoke(task) as? Boolean ?: false
        }.getOrDefault(false)

    /** 任务此刻是否在屏幕上可见。 */
    fun isTaskVisible(task: Any): Boolean =
        runCatching { OemReflection.call(task, "isVisible") as? Boolean ?: false }.getOrDefault(false)

    /**
     * 任务是不是只占一部分屏幕（画中画 / 分屏 / 自由窗 / 多窗口）。
     * 取不到 windowing mode 时按全屏处理：保持原有收窗路径，不因反射缺失而失效。
     */
    fun isPartialWindow(task: Any): Boolean {
        val windowingMode =
            runCatching {
                OemReflection.requireMethod(task.javaClass, "getWindowingMode", 0)
                    .invoke(task) as? Int
            }.getOrNull()
        return DockActionGate.isPartialWindowingMode(windowingMode)
    }

    /** 主应用和分身按 Android 用户号区分，不能把不同的 Task ID 当成分身。 */
    fun userIdOf(task: Any): Int? {
        val direct = (OemReflection.readField(task, "mUserId") as? Int
            ?: OemReflection.readField(task, "userId") as? Int)?.takeIf { it >= 0 }
        if (direct != null) return direct
        val record = OemReflection.callNoArg(task, "getTopNonFinishingActivity")
        return (OemReflection.readField(record, "mUserId") as? Int
            ?: (OemReflection.callNoArg(record, "getUid") as? Int)
                ?.takeIf { it >= 0 }
                ?.div(PER_USER_RANGE))
            ?.takeIf { it >= 0 }
    }

    /** 任务编号；读不到返回 -1。 */
    fun taskIdOf(task: Any): Int =
        OemReflection.readField(task, "mTaskId") as? Int ?: -1

    /** 任务此刻的 bounds；读不到返回 null。 */
    fun boundsOf(task: Any): Rect? =
        runCatching {
            OemReflection.requireMethod(task.javaClass, "getBounds", 0).invoke(task) as? Rect
        }.getOrNull()

    /**
     * 原始任务声明的屏幕方向：ActivityInfo.screenOrientation（0 = 横屏，1 = 竖屏…）。
     * 取不到时返回「未指定」，保持系统默认行为。
     */
    fun declaredOrientationOf(task: Any): Int {
        val activity =
            runCatching {
                OemReflection.requireMethod(task.javaClass, "getTopNonFinishingActivity", 0)
                    .invoke(task)
            }.getOrNull() ?: return DockActionOrientation.UNSPECIFIED
        val activityInfo =
            OemReflection.readField(activity, "info")
                ?: OemReflection.readField(activity, "mActivityInfo")
                ?: return DockActionOrientation.UNSPECIFIED
        return OemReflection.readField(activityInfo, "screenOrientation") as? Int
            ?: DockActionOrientation.UNSPECIFIED
    }

    /** 任务 configuration 的方向换算成的屏幕方向；读不到返回「未指定」。 */
    fun configurationOrientationOf(task: Any): Int {
        val config =
            runCatching {
                OemReflection.requireMethod(task.javaClass, "getConfiguration", 0).invoke(task)
            }.getOrNull() ?: return DockActionOrientation.UNSPECIFIED
        return DockActionOrientation.ofConfiguration(
            OemReflection.readField(config, "orientation") as? Int,
        )
    }

    /** 任务清单快照（诊断用）：包名|f焦点v可见z形态。 */
    fun describe(tasks: List<Any>): String =
        tasks.take(6).joinToString(",") { task ->
            val packageName = packageOfTask(task) ?: "?"
            val focus = if (isTaskFocused(task)) 1 else 0
            val visible = if (isTaskVisible(task)) 1 else 0
            packageName + "|f" + focus + "v" + visible + "z" +
                ColorOsFlexibleWindowState.zoomStateOf(task)
        }

    /**
     * 任务所属包。
     *
     * 依次读 baseIntent 的组件、realActivity、顶层 / 根 Activity 的 packageName：
     * 被收成贴边浮标的任务前两者可能为空，只认 baseIntent 会匹配不到，收窗判定整体失效。
     */
    fun packageOfTask(task: Any): String? {
        runCatching {
            val intent = OemReflection.requireMethod(task.javaClass, "getBaseIntent", 0)
                .invoke(task) as? android.content.Intent
            intent?.component?.packageName
        }.getOrNull()?.let { return it }
        runCatching {
            (OemReflection.requireMethod(task.javaClass, "getRealActivity", 0).invoke(task)
                as? android.content.ComponentName)?.packageName
        }.getOrNull()?.let { return it }
        listOf("topRunningActivity", "getRootActivity", "getTopNonFinishingActivity").forEach { name ->
            runCatching {
                val activity = OemReflection.requireMethod(task.javaClass, name, 0).invoke(task)
                    ?: return@runCatching null
                OemReflection.readField(activity, "packageName") as? String
            }.getOrNull()?.let { return it }
        }
        return null
    }

    private companion object {
        /** Android 每个用户占用的 uid 区间（UserHandle.PER_USER_RANGE）。 */
        const val PER_USER_RANGE = 100_000

        /** 任务树下钻的最大深度。 */
        const val MAX_TASK_WALK_DEPTH = 8
    }
}

/**
 * 贴边收窗的屏幕方向：轻击横条发起回桌面前记下目标应用的屏幕方向，收窗时按来源优先级定下写进贴边浮标信息的方向。
 *
 * 方向要在「目标应用刚回到后台」这一刻记录：切走时系统会先把显示转回新前台的方向。
 * 日志显示回桌面时 CF 的 ROTATION_90 → ROTATION_0 发生在收窗之前（相隔约 0.14 秒），
 * 转场结束后再读任务 bounds 与 configuration 得到的已是竖屏，据此定方向会出错。
 *
 * 记录与读取来自不同线程（前台观察在 binder 线程，收窗在主线程），记下的三项字段在同一把锁内读写。
 * 来源的选择在 logic/window/WindowRules.kt，本类只读取宿主状态。
 */
internal class ColorOsDockOrientation(private val reader: ColorOsDockTaskReader) {

    private val lock = Any()
    private var rememberedPackage: String? = null
    private var rememberedOrientation = DockActionOrientation.UNSPECIFIED
    private var rememberedAt = 0L

    /**
     * 在「目标应用刚回到后台」这一刻记下它的实际方向。
     * 读取失败时放弃记录：收窗时仍会按其余来源定方向，方向记录不因异常中断。
     */
    fun remember(packageName: String) {
        runCatching {
            val tasks = reader.tasksOfFocusedDisplay() ?: return
            val task = tasks.firstOrNull { reader.packageOfTask(it) == packageName } ?: return
            val value = taskOrientationOf(task)
            if (value < 0) return
            synchronized(lock) {
                rememberedPackage = packageName
                rememberedOrientation = value
                rememberedAt = SystemClock.uptimeMillis()
            }
        }
    }

    /**
     * 收窗时定方向：前台时刻记下的方向 → 声明值 → 任务配置 → bounds 横竖。
     * 返回值的 source 同时是日志码 DOCK_ORIENT_* 里 src 后的取值。
     *
     * @param bounds 收窗动画起点所用的 bounds；为空时不按 bounds 定方向。
     */
    fun resolveFor(
        task: Any,
        bounds: Rect?,
        packageName: String,
    ): DockActionOrientation.Choice =
        DockActionOrientation.resolve(
            remembered = { rememberedOrientationOf(packageName) },
            declared = { reader.declaredOrientationOf(task) },
            fromConfiguration = { reader.configurationOrientationOf(task) },
            fromBounds = {
                if (bounds == null) {
                    DockActionOrientation.UNSPECIFIED
                } else {
                    DockActionOrientation.ofBounds(bounds.width(), bounds.height())
                }
            },
        )

    /** 前台时刻记下的方向只在这一次收窗里可信；包名不同或已过有效期时返回「未指定」。 */
    private fun rememberedOrientationOf(packageName: String): Int =
        synchronized(lock) {
            if (
                rememberedPackage == packageName &&
                    SystemClock.uptimeMillis() - rememberedAt <=
                    DockActionOrientation.REMEMBERED_TTL_MS
            ) {
                rememberedOrientation
            } else {
                DockActionOrientation.UNSPECIFIED
            }
        }

    /**
     * 任务此刻的实际方向：声明值 → 任务配置 → bounds 横竖；取不到返回「未指定」。
     * bounds 只在声明值与任务配置都给不出方向时读取，且只读取一次。
     */
    private fun taskOrientationOf(task: Any): Int {
        val bounds = lazy(LazyThreadSafetyMode.NONE) { reader.boundsOf(task) }
        return DockActionOrientation.resolve(
            remembered = { DockActionOrientation.UNSPECIFIED },
            declared = { reader.declaredOrientationOf(task) },
            fromConfiguration = { reader.configurationOrientationOf(task) },
            fromBounds = {
                bounds.value
                    ?.let { DockActionOrientation.ofBounds(it.width(), it.height()) }
                    ?: DockActionOrientation.UNSPECIFIED
            },
        ).orientation
    }
}
