package io.github.hoerire.free.platform.coloros.autodock

import android.app.ActivityOptions
import android.app.KeyguardManager
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import io.github.hoerire.free.logic.window.AutoDockActionFallback
import io.github.hoerire.free.logic.window.AutoDockActionGate
import io.github.hoerire.free.logic.window.AutoDockDesktopReturnPolicy
import io.github.hoerire.free.logic.window.AutoDockTakeoverWindow
import io.github.hoerire.free.logic.window.AutoDockActionOutcome
import io.github.hoerire.free.runtime.OemClasses
import io.github.hoerire.free.runtime.OemReflection
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import io.github.hoerire.free.logic.window.AutoDockActionFallback.Entry
import io.github.hoerire.free.logic.window.AutoDockActionFallback.Step
import io.github.hoerire.free.platform.coloros.freeform.ColorOsFlexibleWindowState
import io.github.hoerire.free.logic.window.AutoDockActionOrientation

// ColorOS 自动贴边执行：入口编排、直建贴边浮标与两步回退路径。


/**
 * 「自动贴边」的系统侧执行器：名单里的应用以全屏回到后台时，自动收成贴边浮标。
 *
 * 本类只保留入口与编排，各部分的位置如下：
 * - 收窗条件（选定目标、排除没有真正回到后台的情形）：logic/window/WindowRules.kt；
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
    private val twoStep = ColorOsAutoDockTwoStepDock(
        controller, handler, reader, logger, { logOnce(it) }, ::rememberDesktopTarget,
    )
    private val orientation = ColorOsAutoDockOrientation(reader)

    /** 正在收的任务：同一任务短时间内只接管一次，连续切换不会收两遍。 */
    private val takeover = AutoDockTakeoverWindow()

    // 桌面恢复只针对微信：只记录本模块实际自动收窗的微信任务，按用户区分。
    // 不根据包名任意挑一个后台 Task，避免误展开分身或用户手动贴边的窗口。
    private val autoDockedWechat = ConcurrentHashMap<Int, DesktopTarget>()

    internal data class DesktopTarget(
        val userId: Int,
        val taskId: Int,
        val task: WeakReference<Any>,
    )

    private fun rememberDesktopTarget(task: Any, packageName: String) {
        if (packageName != AutoDockDesktopReturn.WECHAT) return
        val userId = reader.userIdOf(task) ?: return
        val taskId = reader.taskIdOf(task).takeIf { it > 0 } ?: return
        if (AutoDockDesktopReturn.isPermitted(taskId)) return
        autoDockedWechat[userId] = DesktopTarget(userId, taskId, WeakReference(task))
    }

    /** 桌面入口发起恢复前，确认原任务仍确实在贴边列表中。 */
    fun desktopTarget(userId: Int): DesktopTarget? {
        val target = autoDockedWechat[userId] ?: return null
        val task = target.task.get()
        val handle = handles.instance()
        if (task == null || handle == null ||
            handles.isFloating(handle, target.taskId) != true ||
            reader.userIdOf(task) != userId ||
            reader.taskIdOf(task) != target.taskId ||
            reader.packageOfTask(task) != AutoDockDesktopReturn.WECHAT
        ) {
            autoDockedWechat.remove(userId, target)
            return null
        }
        return target
    }

    fun forgetRestoredDesktopTarget(userId: Int?, taskId: Int) {
        val target = autoDockedWechat[userId ?: return] ?: return
        if (target.taskId != taskId) return
        val handle = handles.instance() ?: return
        if (handles.isFloating(handle, taskId) == false) autoDockedWechat.remove(userId, target)
    }

    /**
     * 须在桌面启动成功、转场收尾且微信仍获焦时执行。
     * 先让系统正常处理桌面入口；只有旧任务依旧贴边，才经系统最近任务入口恢复精确 taskId。
     * 不直接改 Task 字段、不强删贴边浮标、不自行猜测厂商 exit/reset 标志。
     */
    fun restoreDesktopTarget(target: DesktopTarget) {
        if (!AutoDockDesktopReturn.isPermitted(target.taskId) || desktopTarget(target.userId) != target) return
        val context = OemReflection.systemContext() ?: return
        val keyguard = context.getSystemService(KeyguardManager::class.java) ?: return
        val power = context.getSystemService(PowerManager::class.java) ?: return
        if (keyguard.isKeyguardLocked || !power.isInteractive) return
        val tasks = reader.tasksOfFocusedDisplay() ?: return
        val task = target.task.get() ?: return
        if (tasks.none { it === task }) return
        val focused = tasks.firstOrNull { reader.isTaskFocused(it) } ?: return
        if (reader.packageOfTask(focused) != AutoDockDesktopReturn.WECHAT ||
            reader.userIdOf(focused) != target.userId ||
            io.github.hoerire.free.hook.system.TaskCloseGuard.active(target.taskId) ||
            io.github.hoerire.free.hook.system.TaskCloseGuard.active(reader.taskIdOf(focused))
        ) {
            return
        }
        // 用户已离开微信/切到另一用户时绝不抢前台；此时确定原任务还在贴边列表。
        val atms = OemReflection.readField(controller, "mAtms") ?: return
        val start = OemReflection.findMethod(
            atms.javaClass, "startActivityFromRecents", Int::class.javaPrimitiveType!!, Bundle::class.java,
        ) ?: run {
            logger("AUTO_DOCK_DESKTOP_RETURN_NO_RECENTS_API", null)
            return
        }
        val setMode = OemReflection.findMethod(
            ActivityOptions::class.java, "setLaunchWindowingMode", Int::class.javaPrimitiveType!!,
        ) ?: return
        val options = ActivityOptions.makeBasic()
        setMode.invoke(options, AutoDockDesktopReturnPolicy.WINDOWING_MODE_FULLSCREEN)
        val restorePermit = AutoDockDesktopReturn.permit(target.taskId)
        val result =
            try {
                start.invoke(atms, target.taskId, options.toBundle()) as? Int
            } catch (error: Throwable) {
                AutoDockDesktopReturn.clear(target.taskId, restorePermit)
                throw error
            }
        if (AutoDockDesktopReturnPolicy.startAccepted(result)) {
            autoDockedWechat.remove(target.userId, target)
        } else {
            AutoDockDesktopReturn.clear(target.taskId, restorePermit)
        }
        logger("AUTO_DOCK_DESKTOP_RETURN_RESULT_task" + target.taskId + "_r" + result, null)
        // 不重复启动、不强行删除浮标。宿主不接受时保留原状，靠诊断记录继续定位。
    }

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
     * 有任务号时必须精确匹配；找不到时跳过，防止误收同包的其它任务。
     */
    fun dockInBackground(packageName: String, taskId: Int = 0, userId: Int? = null): Boolean {
        val tasks = reader.tasksOfFocusedDisplay()
        if (tasks == null) {
            logOnce("AUTO_DOCK_NO_TASKS")
            return false
        }
        val mine =
            tasks.filter {
                reader.packageOfTask(it) == packageName && (userId == null || reader.userIdOf(it) == userId)
            }
        if (mine.isEmpty()) {
            logOnce("AUTO_DOCK_NO_TASK_" + packageName + "_" + reader.describe(tasks))
            return false
        }
        val selection =
            AutoDockActionGate.selectTarget(
                recordedTaskId = taskId,
                samePackageTasks = mine,
                taskIdOf = { reader.taskIdOf(it) },
                inFlexibleScenario = { reader.isFlexibleScenario(it) },
            )
        if (selection.recordedTaskIdMissed) {
            // 有明确的任务号却找不到时，不随意收同包的另一个页面或分身任务。
            logger("AUTO_DOCK_TASK_ID_MISS_" + packageName + "_" + taskId, null)
            return false
        }
        val task = selection.task
        if (task == null) {
            logger("AUTO_DOCK_SKIP_WINDOW_" + packageName, null)
            return false
        }
        // 目标自己不在全屏形态（分屏 / 画中画 / 自由窗）时不接管：它没有真正回到后台，
        // 收成贴边浮标会把用户正在看的那块窗口抽走。
        if (reader.isPartialWindow(task)) {
            logger("AUTO_DOCK_SKIP_PARTIAL_SELF_" + packageName, null)
            return false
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
            return false
        }
        val taskId = reader.taskIdOf(task)
        // 兜底：任务正在关闭（标题栏 × / 横条 / 点窗外）时不要再收一次。
        if (io.github.hoerire.free.hook.system.TaskCloseGuard.active(taskId)) {
            logger("AUTO_DOCK_SKIP_CLOSING_" + packageName, null)
            return false
        }
        if (takeover.isPending(taskId, nowMs = { SystemClock.uptimeMillis() })) {
            logger("AUTO_DOCK_PENDING_" + packageName, null)
            return false
        }
        takeover.markPending(taskId, SystemClock.uptimeMillis())
        // 此刻窗口仍是全屏，bounds 就是收窗动画的起点。
        val startBounds = reader.boundsOf(task)
        val decided = orientation.resolveFor(task, startBounds, packageName)
        logger(
            "AUTO_DOCK_ORIENT_" + packageName + "_v" + decided.orientation + "_src" + decided.source,
            null,
        )
        return dock(task, packageName, startBounds, decided.orientation)
    }

    /** 收窗：按任务形态确认需要收，再直建贴边浮标；直建失败才回退两步转换。 */
    private fun dock(task: Any, packageName: String, startBounds: Rect?, orientation: Int): Boolean {
        val state = ColorOsFlexibleWindowState.zoomStateOf(task)
        when (AutoDockActionFallback.route(state, inFlexibleScenario = { reader.isFlexibleScenario(task) })) {
            AutoDockActionFallback.Route.AlreadyDocked -> {
                logger("AUTO_DOCK_ALREADY_" + state + "_" + packageName, null)
                return false
            }
            AutoDockActionFallback.Route.SkipFloatingTask -> {
                logger("AUTO_DOCK_SKIP_WINDOW_" + packageName, null)
                return false
            }
            AutoDockActionFallback.Route.DockFullscreen -> Unit
        }
        logger("AUTO_DOCK_DOCKING_" + packageName, null)
        // 主路径：跳过普通小窗形态，直接建立贴边浮标；两步宿主调用的顺序见 ColorOsAutoDockDirectDock。
        if (direct.directToFloat(task, packageName, startBounds, orientation)) {
            // 只记录本次自动贴边，实际恢复还要重新查贴边列表。
            rememberDesktopTarget(task, packageName)
            logger("AUTO_DOCKED_" + packageName, null)
            return true
        }
        // 兜底：直建失败时退回「全屏 → 小窗 → 贴边浮标」两步转换。
        logger("AUTO_DOCK_DIRECT_FAILED_" + packageName, null)
        twoStep.start(task, packageName, startBounds)
        return true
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
     * 当前焦点任务如果是全屏形态，返回它的包名、任务号与用户号。
     *
     * 供小窗转全屏补判用：那一刻焦点一直在普通小窗上，没有前台切换事件可等。
     */
    fun fullscreenFocusedTask(): Triple<String, Int, Int?>? {
        val tasks = reader.tasksOfFocusedDisplay() ?: return null
        val focused = tasks.firstOrNull { reader.isTaskFocused(it) } ?: return null
        if (reader.isFlexibleScenario(focused) || reader.isPartialWindow(focused)) return null
        val packageName = reader.packageOfTask(focused) ?: return null
        return Triple(packageName, reader.taskIdOf(focused), reader.userIdOf(focused))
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
internal class ColorOsAutoDockTwoStepDock(
    private val controller: Any,
    private val handler: Handler,
    private val reader: ColorOsAutoDockTaskReader,
    private val logger: (String, Throwable?) -> Unit,
    private val logOnce: (String) -> Unit,
    private val onDockSubmitted: (Any, String) -> Unit,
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
        if (result.getOrDefault(false)) onDockSubmitted(task, packageName)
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

// ColorOS 自动贴边支撑：贴边浮标控制器访问、任务读取与收窗方向。


/**
 * 贴边浮标控制器的访问：取控制器实例，查询与增删贴边浮标，并构造贴边浮标信息。
 *
 * 只执行宿主读取与动作，不做判断。贴边浮标入列与任务迁移的先后在 ColorOsAutoDockDirectDock，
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
internal class ColorOsAutoDockFloatHandles(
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
     * @return 是否调用成功；找不到可用的重载或调用抛出异常时返回 false。
     */
    fun add(handle: Any, info: Any): Boolean =
        runCatching {
            val add =
                handle.javaClass.declaredMethods
                    .filter { method ->
                        method.name == "addFloatHandle" &&
                            (method.parameterCount == 2 || method.parameterCount == 3) &&
                            method.parameterTypes[0].isAssignableFrom(info.javaClass)
                    }
                    .maxByOrNull { it.parameterCount }
                    ?: return@runCatching false
            add.apply { isAccessible = true }
            if (add.parameterCount == 3) {
                add.invoke(handle, info, FLOAT_FLAG_ADD, true)
            } else {
                add.invoke(handle, info, FLOAT_FLAG_ADD)
            }
            true
        }.getOrDefault(false)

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
            logOnce("AUTO_DOCK_DIRECT_NO_CREATE_INFO")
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
        }.onFailure { logger("AUTO_DOCK_DIRECT_INFO_BUILD_ERROR", it as? RuntimeException) }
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
 * 自动贴边的任务读取：取焦点显示上的任务表，并读出单个任务的包名、任务号、焦点、可见性、窗口形态、bounds 与屏幕方向。
 *
 * 只读宿主状态，不做判断；收窗条件在 logic/window/WindowRules.kt。
 * 反射取不到值时返回 null、false 或 -1，由调用方决定降级方式。
 *
 * 不复用 ColorOsFreeformTaskReader：两者的读取语义不同，换用会改变自动贴边的行为。
 * 任务树的下钻深度上限这里是 8、ColorOsFreeformTaskReader 是 12；
 * 任务表扫描失败时这里要记录日志码 AUTO_DOCK_TASK_SCAN_FAILED，ColorOsFreeformTaskReader 不记录。
 *
 * @param controller 宿主的小窗控制器；任务表与浮动场景判据都从它取。
 * @param logger 任务表扫描失败时的日志出口。
 */
internal class ColorOsAutoDockTaskReader(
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
            logger("AUTO_DOCK_TASK_SCAN_FAILED", caught)
            null
        } catch (caught: RuntimeException) {
            logger("AUTO_DOCK_TASK_SCAN_FAILED", caught)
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
        return AutoDockActionGate.isPartialWindowingMode(windowingMode)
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
            }.getOrNull() ?: return AutoDockActionOrientation.UNSPECIFIED
        val activityInfo =
            OemReflection.readField(activity, "info")
                ?: OemReflection.readField(activity, "mActivityInfo")
                ?: return AutoDockActionOrientation.UNSPECIFIED
        return OemReflection.readField(activityInfo, "screenOrientation") as? Int
            ?: AutoDockActionOrientation.UNSPECIFIED
    }

    /** 任务 configuration 的方向换算成的屏幕方向；读不到返回「未指定」。 */
    fun configurationOrientationOf(task: Any): Int {
        val config =
            runCatching {
                OemReflection.requireMethod(task.javaClass, "getConfiguration", 0).invoke(task)
            }.getOrNull() ?: return AutoDockActionOrientation.UNSPECIFIED
        return AutoDockActionOrientation.ofConfiguration(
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
 * 自动贴边的收窗方向：前台切换时记下目标应用的屏幕方向，收窗时按来源优先级定下写进贴边浮标信息的方向。
 *
 * 方向要在「目标应用刚回到后台」这一刻记录：切走时系统会先把显示转回新前台的方向。
 * 日志显示回桌面时 CF 的 ROTATION_90 → ROTATION_0 发生在收窗之前（相隔约 0.14 秒），
 * 转场结束后再读任务 bounds 与 configuration 得到的已是竖屏，据此定方向会出错。
 *
 * 记录与读取来自不同线程（前台观察在 binder 线程，收窗在主线程），记下的三项字段在同一把锁内读写。
 * 来源的选择在 logic/window/WindowRules.kt，本类只读取宿主状态。
 */
internal class ColorOsAutoDockOrientation(private val reader: ColorOsAutoDockTaskReader) {

    private val lock = Any()
    private var rememberedPackage: String? = null
    private var rememberedOrientation = AutoDockActionOrientation.UNSPECIFIED
    private var rememberedAt = 0L

    /**
     * 在「目标应用刚回到后台」这一刻记下它的实际方向。
     * 读取失败时放弃记录：收窗时仍会按其余来源定方向，前台观察不因自动贴边抛出异常。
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
     * 返回值的 source 同时是日志码 AUTO_DOCK_ORIENT_* 里 src 后的取值。
     *
     * @param bounds 收窗动画起点所用的 bounds；为空时不按 bounds 定方向。
     */
    fun resolveFor(
        task: Any,
        bounds: Rect?,
        packageName: String,
    ): AutoDockActionOrientation.Choice =
        AutoDockActionOrientation.resolve(
            remembered = { rememberedOrientationOf(packageName) },
            declared = { reader.declaredOrientationOf(task) },
            fromConfiguration = { reader.configurationOrientationOf(task) },
            fromBounds = {
                if (bounds == null) {
                    AutoDockActionOrientation.UNSPECIFIED
                } else {
                    AutoDockActionOrientation.ofBounds(bounds.width(), bounds.height())
                }
            },
        )

    /** 前台时刻记下的方向只在这一次收窗里可信；包名不同或已过有效期时返回「未指定」。 */
    private fun rememberedOrientationOf(packageName: String): Int =
        synchronized(lock) {
            if (
                rememberedPackage == packageName &&
                    SystemClock.uptimeMillis() - rememberedAt <=
                    AutoDockActionOrientation.REMEMBERED_TTL_MS
            ) {
                rememberedOrientation
            } else {
                AutoDockActionOrientation.UNSPECIFIED
            }
        }

    /**
     * 任务此刻的实际方向：声明值 → 任务配置 → bounds 横竖；取不到返回「未指定」。
     * bounds 只在声明值与任务配置都给不出方向时读取，且只读取一次。
     */
    private fun taskOrientationOf(task: Any): Int {
        val bounds = lazy(LazyThreadSafetyMode.NONE) { reader.boundsOf(task) }
        return AutoDockActionOrientation.resolve(
            remembered = { AutoDockActionOrientation.UNSPECIFIED },
            declared = { reader.declaredOrientationOf(task) },
            fromConfiguration = { reader.configurationOrientationOf(task) },
            fromBounds = {
                bounds.value
                    ?.let { AutoDockActionOrientation.ofBounds(it.width(), it.height()) }
                    ?: AutoDockActionOrientation.UNSPECIFIED
            },
        ).orientation
    }
}
