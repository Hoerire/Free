package io.github.hoerire.free.platform.coloros

import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import io.github.hoerire.free.runtime.OemClasses
import io.github.hoerire.free.runtime.OemReflection

/**
 * 「自动贴边」的系统侧执行器。
 *
 * 语义：名单里的应用**全屏**时只要**回到后台**，就自动收成贴边浮标。
 * 已经是小窗 / 迷你 / 贴边的不接管（用户自己拖到边缘就能收）。所有应用一视同仁，不区分游戏。
 *
 * 入口是「名单应用被另一个真实界面盖住」这一次前台切换（由 AutoDockHook 判定）：
 * 回桌面、进最近任务、切到别的应用都算；权限/分享/文件选择/应用锁/锁屏这类
 * 流程性临时界面不算。这一刻应用任务还在任务树里、bounds 仍是全屏，
 * 可据此计算贴边浮标锚点，并为失败兜底保留动画起点。
 *
 * 主路径先 addFloatHandle(info, 1, true) 入列，再 exitFlexibleTask(task, true, 16, 1) 迁移任务。
 * FlexibleTaskInfo.launchBounds 留空，使系统在点开贴边浮标时重算普通小窗的尺寸。
 *
 * 只有直建失败才回退为「全屏 → 小窗 → 贴边浮标」：转换入口在 switchFocusedTaskToZoom 与
 * fullscreenToZoom 之间重试，前者要求任务仍聚焦，后者按任务处理。
 * 切换转场期间的动画标志不能作为放弃转换的条件，否则正常的切换转场也会阻断兜底。
 * 早退和失败分支均保留诊断码。
 */
internal class ColorOsAutoDock(
    private val controller: Any,
    private val logger: (String, Throwable?) -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())
    private val reported = HashSet<String>()

    /** 正在收的任务：同一任务短时间内只接管一次，连续切换不会收两遍。 */
    private var pendingTaskId = -1
    private var pendingAt = 0L

    /** 前台时刻记下的方向：切走后显示可能先转方向，收窗时再读就不准了（见 rememberOrientation）。 */
    private val orientationLock = Any()
    private var rememberedPackage: String? = null
    private var rememberedOrientation = ORIENTATION_UNSPECIFIED
    private var rememberedAt = 0L

    /**
     * 安装时记录直建贴边浮标所需的控制器、方法和信息类是否可用。
     * system_server 启动后即可从诊断码定位缺失项，无需等待手势触发。
     */
    fun logApiState() {
        val loader = controller.javaClass.classLoader
        val handle = runCatching {
            Class.forName(OemClasses.FLOAT_HANDLE_CONTROLLER, false, loader)
                .getDeclaredMethod("getInstance")
                .apply { isAccessible = true }
                .invoke(null)
        }.getOrNull()
        val addReady = handle?.javaClass?.declaredMethods
            ?.any { it.name == "addFloatHandle" && it.parameterCount >= 2 } == true
        val exitReady =
            OemReflection.findMethodByArity(controller.javaClass, "exitFlexibleTask", 4) != null
        val builderReady =
            runCatching { Class.forName(FLEXIBLE_TASK_INFO_BUILDER, false, loader) }.isSuccess
        val infoReady =
            runCatching { Class.forName(FLOAT_HANDLE_INFO_CLASS, false, loader) }.isSuccess
        logger(
            "AUTO_DOCK_API_READY_h" + (if (handle != null) 1 else 0) +
                "_add" + (if (addReady) 1 else 0) +
                "_exit" + (if (exitReady) 1 else 0) +
                "_builder" + (if (builderReady) 1 else 0) +
                "_info" + (if (infoReady) 1 else 0),
            null,
        )
    }

    /**
     * 回到后台后调用（主线程）：找到那个应用的全屏任务并收成贴边浮标。
     *
     * [taskId] 是前台记录里的任务号：主应用与分身包名相同，只按包名会收到另一个实例，
     * 传了任务号就优先精确匹配；取不到时退回到按包名找。
     */
    fun dockInBackground(packageName: String, taskId: Int = 0) {
        val tasks = tasksOfFocusedDisplay()
        if (tasks == null) {
            logOnce("AUTO_DOCK_NO_TASKS")
            return
        }
        val mine = tasks.filter { packageOfTask(it) == packageName }
        if (mine.isEmpty()) {
            logOnce("AUTO_DOCK_NO_TASK_" + packageName + "_" + describe(tasks))
            return
        }
        val exact = if (taskId > 0) mine.firstOrNull { taskIdOf(it) == taskId } else null
        if (exact == null && taskId > 0) {
            // 记录里的任务号在任务表里找不到（任务已被合并/重建）：记一笔再按包名兜底。
            logger("AUTO_DOCK_TASK_ID_MISS_" + packageName + "_" + taskId, null)
        }
        val task =
            (exact ?: mine.firstOrNull { !isFlexibleScenario(it) })
                ?: run {
                    logger("AUTO_DOCK_SKIP_WINDOW_" + packageName, null)
                    null
                }
        if (task == null) return
        // 目标自己不在全屏形态（分屏 / 画中画 / 自由窗）时不接管：它没有真正回到后台，
        // 收成贴边浮标会把用户正在看的那块窗口抽走。
        if (isPartialWindow(task)) {
            logger("AUTO_DOCK_SKIP_PARTIAL_SELF_" + packageName, null)
            return
        }
        // 新前台只是小窗 / 分屏 / 画中画盖在目标上面时，目标仍可见、没有回到后台，
        // 同样不收。不能改看目标的 isVisible：贴边挂机保活会把它的可见性留住，
        // 全屏切走时也会误判成「还可见」。
        // 分身与主应用包名相同：用任务号区分「焦点就是目标自己」还是「同一包的另一份」。
        val focused = tasks.firstOrNull { isTaskFocused(it) }
        if (focused != null &&
            taskIdOf(focused) != taskIdOf(task) &&
            (isFlexibleScenario(focused) || isPartialWindow(focused))
        ) {
            logger(
                "AUTO_DOCK_SKIP_PARTIAL_FOREGROUND_" + packageName +
                    "_fg_" + packageOfTask(focused) + "#" + taskIdOf(focused),
                null,
            )
            return
        }
        val taskId = taskIdOf(task)
        // 兜底：任务正在关闭（标题栏 × / 横条 / 点窗外）时不要再收一次。
        if (io.github.hoerire.free.hook.TaskCloseGuard.active(taskId)) {
            logger("AUTO_DOCK_SKIP_CLOSING_" + packageName, null)
            return
        }
        if (isPending(taskId)) {
            logger("AUTO_DOCK_PENDING_" + packageName, null)
            return
        }
        markPending(taskId)
        // 此刻窗口仍是全屏，bounds 就是收窗动画的起点。
        val startBounds =
            runCatching {
                OemReflection.requireMethod(task.javaClass, "getBounds", 0).invoke(task) as? Rect
            }.getOrNull()
        val (orientation, source) = orientationFor(task, startBounds, packageName)
        logger("AUTO_DOCK_ORIENT_" + packageName + "_v" + orientation + "_src" + source, null)
        dock(task, packageName, startBounds, orientation)
    }

    private fun dock(task: Any, packageName: String, startBounds: Rect?, orientation: Int) {
        val state = ColorOsFlexibleWindowState.zoomStateOf(task)
        if (state == ColorOsFlexibleWindowState.MINI || state == ColorOsFlexibleWindowState.READY) {
            logger("AUTO_DOCK_ALREADY_" + state + "_" + packageName, null)
            return
        }
        if (isFlexibleScenario(task)) {
            logger("AUTO_DOCK_SKIP_WINDOW_" + packageName, null)
            return
        }
        logger("AUTO_DOCK_DOCKING_" + packageName, null)
        // 主路径：跳过小窗，直接建贴边浮标（见 directToFloat 的注释）。
        if (directToFloat(task, packageName, startBounds, orientation)) {
            logger("AUTO_DOCKED_" + packageName, null)
            return
        }
        // 兜底：直建失败时退回「全屏 → 小窗 → 贴边浮标」两步转换。
        logger("AUTO_DOCK_DIRECT_FAILED_" + packageName, null)
        convert(task, packageName, startBounds, waited = 0L, invoked = 0)
    }

    /**
     * 转成小窗并盯住形态。每 40ms 轮一次，转换入口按 [INVOKE_AT] 的节奏重试：
     * 切换转场期间系统会拒绝或丢弃这次转换，仅调用一次会遗漏。
     */
    private fun convert(
        task: Any,
        packageName: String,
        startBounds: Rect?,
        waited: Long,
        invoked: Int,
    ) {
        val state = ColorOsFlexibleWindowState.zoomStateOf(task)
        if (state == ColorOsFlexibleWindowState.ORDINARY ||
            state == ColorOsFlexibleWindowState.MINI ||
            state == ColorOsFlexibleWindowState.READY
        ) {
            logger("AUTO_DOCK_ZOOMED_" + packageName + "_w" + waited, null)
            exitToFloat(task, packageName, startBounds)
            return
        }
        if (waited >= MAX_WAIT_MS || invoked >= MAX_INVOKES) {
            logger("AUTO_DOCK_ZOOM_TIMEOUT_" + packageName + "_z" + state + "_i" + invoked, null)
            return
        }
        if (invoked < INVOKE_AT.size && waited >= INVOKE_AT[invoked]) {
            val focused = isTaskFocused(task) && isTaskVisible(task)
            val how = if (focused && invoked % 2 == 0) "switch" else "task"
            val accepted = if (how == "switch") switchFocusedToZoom(task) else fullscreenToZoom(task)
            logger(
                "AUTO_DOCK_CONVERT_" + how + "_" + (if (accepted) 1 else 0) + "_" + packageName +
                    "_z" + state + "_w" + waited,
                null,
            )
            handler.postDelayed(
                { convert(task, packageName, startBounds, waited + STEP_MS, invoked + 1) },
                STEP_MS,
            )
            return
        }
        handler.postDelayed(
            { convert(task, packageName, startBounds, waited + STEP_MS, invoked) },
            STEP_MS,
        )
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

    /** 「全屏 → 小窗」：按 Task 转，不要求焦点（已经回到后台时走这条）。 */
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

    private fun flexibleService(): Any? =
        OemReflection.readField(controller, "mFlexibleWindowManagerService")

    private fun exitToFloat(task: Any, packageName: String, startBounds: Rect?) {
        if (runCatching { OemReflection.call(controller, "isFlexibleTaskAndHasCaption", task) as? Boolean == true }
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
        // 恢复尺寸取窗口此刻的 bounds：用户点贴边浮标展开时按它还原。
        val bounds =
            runCatching {
                OemReflection.requireMethod(task.javaClass, "getBounds", 0).invoke(task) as? Rect
            }.getOrNull() ?: Rect()
        val strategy = constructor.newInstance(task, false, bounds)
        // 动画起点：切走那一刻窗口还在全屏，从这里收才是一段连续的收缩。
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
        // **不要** setNoAnimation(true)：无动画分支在任务还没进浮动列表时走的是
        // resetFlexibleTaskToFullScreen（FlexibleTaskController#exitFlexibleTask 的
        // flexibleCustomTransition == 16 分支），并不会生成贴边浮标；真正建贴边浮标的是
        // 动画分支里的 FloatHandleController.addFloatHandle。
        val baseClass = Class.forName(OemClasses.ABS_FLEXIBLE_TASK_EXIT_STRATEGY, false, loader)
        val inner = controller.javaClass.getMethod("exitFlexibleTaskWindowInnerLocked", baseClass)
        inner.apply { isAccessible = true }
        inner.invoke(controller, strategy)
        return true
    }

    /**
     * 直建贴边浮标：跳过小窗形态，把全屏任务直接收成贴边浮标。
     *
     * 原厂收贴边浮标的链路（ExitFlexibleTaskToFloatStrategy）在收窗动画结束时还会调用
     * exitFlexibleTask(task, …, 16, sourceFrom)，把任务迁进贴边浮标态、隐藏窗口并移回后台。
     * 仅调用 FloatHandleController#addFloatHandle 只会多出一个图标，任务本身仍为全屏态，
     * 缺少任务状态迁移会使恢复后的窗口尺寸和关闭行为异常，因此必须保持以下顺序：
     *
     * 1. 先 addFloatHandle：exitFlexibleTask 里有一句「不在贴边浮标列表就
     *    resetFlexibleTaskToFullScreen(task)」，先入列才能跳过它；
     * 2. 再 exitFlexibleTask(task, true, 16, 1)：迁移到贴边浮标态、隐藏窗口。
     *
     * FlexibleTaskInfo 的 launchBounds 故意留空：点贴边浮标时 startActivityByFloatInfo 会走
     * 「按屏幕比例重算默认 bounds」的分支，得到一个普通小窗；如果填 calcFlexibleInfo 的结果，
     * 拿到的是迷你窗尺寸——那正是「点开极小窗」的根因。
     */
    private fun directToFloat(
        task: Any,
        packageName: String,
        startBounds: Rect?,
        orientation: Int,
    ): Boolean {
        val loader = controller.javaClass.classLoader
        val handle = runCatching {
            Class.forName(OemClasses.FLOAT_HANDLE_CONTROLLER, false, loader)
                .getDeclaredMethod("getInstance")
                .apply { isAccessible = true }
                .invoke(null)
        }.getOrNull() ?: run {
            logOnce("AUTO_DOCK_DIRECT_NO_HANDLE")
            return false
        }
        val taskId = taskIdOf(task)
        if (taskId < 0) {
            logOnce("AUTO_DOCK_DIRECT_NO_TASK_ID")
            return false
        }
        if (runCatching { OemReflection.call(handle, "isInFloatingList", taskId) as? Boolean }
                .getOrNull() == true
        ) {
            logOnce("AUTO_DOCK_DIRECT_ALREADY_FLOATING")
            return true
        }
        val bounds = startBounds ?: runCatching {
            OemReflection.requireMethod(task.javaClass, "getBounds", 0).invoke(task) as? Rect
        }.getOrNull()
        // 竖向下锚点：全屏 bounds 的 top 是 0，直接传会让贴边浮标落在屏幕最上角；
        // 取 60% 高度，落在右侧中部，和手动收窗的观感也接近。
        val centerX = bounds?.centerX() ?: 0
        val anchorY =
            bounds?.let { (it.top + it.height() * BALL_ANCHOR_FRACTION).toInt() } ?: 0
        val info =
            buildFloatHandleInfo(handle, task, packageName, centerX, anchorY, orientation)
                ?: return false
        val added = runCatching {
            val add = handle.javaClass.declaredMethods
                .filter { method ->
                    method.name == "addFloatHandle" &&
                        (method.parameterCount == 2 || method.parameterCount == 3) &&
                        method.parameterTypes[0].isAssignableFrom(info.javaClass)
                }
                .maxByOrNull { it.parameterCount }
                ?: return@runCatching false
            add.apply { isAccessible = true }
            // flag 1 = FLAG_ADD_FLOAT；第三参 needGrowthAnim 必须传 true：
            // 传 false 时窗口建出来但停在不可见状态（mViewVisibility=0x4），用户看不到贴边浮标。
            if (add.parameterCount == 3) {
                add.invoke(handle, info, FLOAT_FLAG_ADD, true)
            } else {
                add.invoke(handle, info, FLOAT_FLAG_ADD)
            }
            true
        }.getOrDefault(false)
        if (!added) {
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
        val moved = runCatching {
            val taskClass = Class.forName(OemClasses.TASK, false, loader)
            val exit = OemReflection.findMethod(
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
        if (!moved) {
            // 迁移失败分两种：
            // - 任务仍可见：撤掉贴边浮标，回退两步链路，避免「窗口与贴边浮标同时存在」；
            // - 任务已经不可见：说明迁移只做了一半（surface 已隐藏），这时贴边浮标是用户回到
            //   该应用的唯一入口，撤掉后应用将无法再次进入。保留贴边浮标并返回成功。
            if (isTaskVisible(task)) {
                runCatching {
                    OemReflection.findMethodByArity(handle.javaClass, "removeFloatHandle", 4)
                        ?.apply { isAccessible = true }
                        ?.invoke(handle, taskId, task, false, 0)
                }
                logOnce("AUTO_DOCK_DIRECT_EXIT_FAILED_VISIBLE")
                return false
            }
            logger("AUTO_DOCK_DIRECT_EXIT_FAILED_HIDDEN_task" + taskId, null)
            return true
        }
        logger("AUTO_DOCK_DIRECT_EXIT_OK_task" + taskId, null)
        return true
    }

    /** 造一个只带「普通小窗」语义的 [FloatHandleInfo]；拿不到返回 null。 */
    private fun buildFloatHandleInfo(
        handle: Any,
        task: Any,
        packageName: String,
        centerX: Int,
        top: Int,
        orientation: Int,
    ): Any? {
        val loader = controller.javaClass.classLoader
        val flexibleTaskInfo = buildBareFlexibleTaskInfo(loader) ?: return null
        val create = handle.javaClass.declaredMethods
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
            val filled = method.parameterTypes.map { type ->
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
            val info = runCatching { method.invoke(handle, *filled.toTypedArray()) }.getOrNull()
                ?: continue
            // 点开贴边浮标时 startActivityByFloatInfo 会拿 info.appOrientation 调
            // calcDefaultLaunchBounds（反编译确认）。模块侧构造的信息默认 -2（未指定），
            // 横屏应用会被算成竖屏小窗——这里补上收窗时定下的屏幕方向。
            if (orientation >= 0) {
                runCatching { OemReflection.writeField(info, "appOrientation", orientation) }
                runCatching {
                    OemReflection.writeField(flexibleTaskInfo, "appOrientation", orientation)
                }
            }
            // createFloatHandleInfo 用 componentName 推包名，个别任务推不出来，补一次。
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
     * 空的 FlexibleTaskInfo：launchBounds 留空（点贴边浮标时系统自己算普通小窗的 bounds），
     * flexibleState 标成普通小窗，resizeMode 1 = 可缩放。
     */
    private fun buildBareFlexibleTaskInfo(loader: ClassLoader?): Any? {
        val classLoader = loader ?: return null
        val builderClass =
            runCatching { Class.forName(FLEXIBLE_TASK_INFO_BUILDER, false, classLoader) }
                .getOrNull() ?: return null
        val builder = runCatching {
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

    /**
     * 原始任务的屏幕方向：ActivityInfo.screenOrientation（0 = 横屏，1 = 竖屏…）。
     *
     * 取不到时返回 -2（未指定），保持系统默认行为。
     */
    private fun orientationOf(task: Any): Int {
        val activity =
            runCatching {
                OemReflection.requireMethod(task.javaClass, "getTopNonFinishingActivity", 0)
                    .invoke(task)
            }.getOrNull() ?: return ORIENTATION_UNSPECIFIED
        val activityInfo =
            OemReflection.readField(activity, "info")
                ?: OemReflection.readField(activity, "mActivityInfo")
                ?: return ORIENTATION_UNSPECIFIED
        return OemReflection.readField(activityInfo, "screenOrientation") as? Int
            ?: ORIENTATION_UNSPECIFIED
    }

    /**
     * 在「目标应用刚回到后台」这一刻记下它的方向。
     *
     * 切走时系统会先把显示转回新前台的方向：日志显示回桌面时 CF 的 `ROTATION_90 → ROTATION_0` 发生在
     * 收窗之前（相隔约 0.14 秒）——等转场结束再读任务 bounds / configuration 已经是竖屏，
     * 方向必然补错。所以要在应用任务仍是横屏全屏的这一刻先记一份。
     */
    fun rememberOrientation(packageName: String) {
        runCatching {
            val tasks = tasksOfFocusedDisplay() ?: return
            val task = tasks.firstOrNull { packageOfTask(it) == packageName } ?: return
            val value = taskOrientationOf(task)
            if (value < 0) return
            synchronized(orientationLock) {
                rememberedPackage = packageName
                rememberedOrientation = value
                rememberedAt = SystemClock.uptimeMillis()
            }
        }
    }

    private fun rememberedOrientationOf(packageName: String): Int =
        synchronized(orientationLock) {
            if (
                rememberedPackage == packageName &&
                    SystemClock.uptimeMillis() - rememberedAt <= REMEMBERED_ORIENTATION_TTL_MS
            ) {
                rememberedOrientation
            } else {
                ORIENTATION_UNSPECIFIED
            }
        }

    /** 收窗时定方向：前台时刻记下的 → 声明值 → 任务配置 → bounds 横竖。 */
    private fun orientationFor(task: Any, bounds: Rect?, packageName: String): Pair<Int, String> {
        val remembered = rememberedOrientationOf(packageName)
        if (remembered >= 0) return remembered to "remembered"
        val declared = orientationOf(task)
        if (declared >= 0) return declared to "declared"
        val fromConfig = configOrientationOf(task)
        if (fromConfig >= 0) return fromConfig to "config"
        if (bounds != null && bounds.width() > 0 && bounds.height() > 0) {
            val landscape = bounds.width() > bounds.height()
            return (if (landscape) ORIENTATION_LANDSCAPE else ORIENTATION_PORTRAIT) to "bounds"
        }
        return ORIENTATION_UNSPECIFIED to "none"
    }

    /**
     * 任务此刻的方向。
     *
     * 游戏常用 `SCREEN_ORIENTATION_UNSPECIFIED`（日志显示 CF 即如此），声明值永远拿不到，
     * 只能看它当前实际是横还是竖（configuration → bounds）。
     */
    private fun taskOrientationOf(task: Any): Int {
        val declared = orientationOf(task)
        if (declared >= 0) return declared
        val fromConfig = configOrientationOf(task)
        if (fromConfig >= 0) return fromConfig
        val bounds =
            runCatching {
                OemReflection.requireMethod(task.javaClass, "getBounds", 0).invoke(task) as? Rect
            }.getOrNull() ?: return ORIENTATION_UNSPECIFIED
        if (bounds.width() <= 0 || bounds.height() <= 0) return ORIENTATION_UNSPECIFIED
        return if (bounds.width() > bounds.height()) ORIENTATION_LANDSCAPE else ORIENTATION_PORTRAIT
    }

    private fun configOrientationOf(task: Any): Int {
        val config =
            runCatching {
                OemReflection.requireMethod(task.javaClass, "getConfiguration", 0).invoke(task)
            }.getOrNull() ?: return ORIENTATION_UNSPECIFIED
        return when (OemReflection.readField(config, "orientation") as? Int) {
            2 -> ORIENTATION_LANDSCAPE
            1 -> ORIENTATION_PORTRAIT
            else -> ORIENTATION_UNSPECIFIED
        }
    }

    private fun isPending(taskId: Int): Boolean {
        if (taskId < 0) return false
        return taskId == pendingTaskId &&
            SystemClock.uptimeMillis() - pendingAt < PENDING_WINDOW_MS
    }

    private fun markPending(taskId: Int) {
        pendingTaskId = taskId
        pendingAt = SystemClock.uptimeMillis()
    }

    /** 任务清单快照（诊断用）：包名|f焦点v可见z形态。 */
    private fun describe(tasks: List<Any>): String =
        tasks.take(6).joinToString(",") { task ->
            val packageName = packageOfTask(task) ?: "?"
            val focus = if (isTaskFocused(task)) 1 else 0
            val visible = if (isTaskVisible(task)) 1 else 0
            packageName + "|f" + focus + "v" + visible + "z" +
                ColorOsFlexibleWindowState.zoomStateOf(task)
        }

    private fun logOnce(code: String) {
        if (!reported.add(code)) return
        logger(code, null)
    }

    /**
     * 这个任务是不是小窗 / 分屏 / 画中画等非全屏形态（按任务号）。
     *
     * 自动贴边用它判断「新前台只是盖在目标上面」：这类前台不算真实前台，
     * 底下的全屏应用并没有回到后台。
     */
    fun isFlexibleTask(taskId: Int): Boolean {
        if (taskId <= 0) return false
        val task =
            tasksOfFocusedDisplay()
                ?.firstOrNull { taskIdOf(it) == taskId }
                ?: return false
        return isFlexibleScenario(task) || isPartialWindow(task)
    }

    /**
     * 当前焦点任务如果是**全屏**形态，返回它的包名与任务号。
     *
     * 给小窗转全屏补判用：那一刻焦点一直在小窗上，没有前台切换事件可等。
     */
    fun fullscreenFocusedTask(): Pair<String, Int>? {
        val tasks = tasksOfFocusedDisplay() ?: return null
        val focused = tasks.firstOrNull { isTaskFocused(it) } ?: return null
        if (isFlexibleScenario(focused) || isPartialWindow(focused)) return null
        val packageName = packageOfTask(focused) ?: return null
        return packageName to taskIdOf(focused)
    }

    private fun isFlexibleScenario(task: Any): Boolean =
        runCatching {
            OemReflection.call(controller, "isTaskInFlexibleScenario", task) as? Boolean ?: false
        }.getOrDefault(false)

    private fun isTaskFocused(task: Any): Boolean =
        runCatching {
            val method = OemReflection.findMethod(task.javaClass, "isFocused")
            method?.apply { isAccessible = true }
            method?.invoke(task) as? Boolean ?: false
        }.getOrDefault(false)

    private fun isTaskVisible(task: Any): Boolean =
        runCatching { OemReflection.call(task, "isVisible") as? Boolean ?: false }.getOrDefault(false)

    /**
     * 任务是不是只占一部分屏幕（画中画 / 分屏 / 自由窗 / 多窗口）。
     *
     * 取不到 windowing mode 时按全屏处理，保持原有收窗路径，不因反射缺失而失效。
     */
    private fun isPartialWindow(task: Any): Boolean {
        val mode =
            runCatching {
                OemReflection.requireMethod(task.javaClass, "getWindowingMode", 0)
                    .invoke(task) as? Int
            }.getOrNull() ?: return false
        return mode in PARTIAL_WINDOWING_MODES
    }

    private fun taskIdOf(task: Any): Int =
        OemReflection.readField(task, "mTaskId") as? Int ?: -1

    private fun tasksOfFocusedDisplay(): List<Any>? =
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

    private fun packageOfTask(task: Any): String? {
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
        /** FloatHandleController.FLAG_ADD_FLOAT：新加一个贴边浮标。 */
        const val FLOAT_FLAG_ADD = 1

        /** exitFlexibleTask 的 flexibleCustomTransition：16 = 收到贴边浮标（原厂 ToFloat 用的值）。 */
        const val FLOAT_EXIT_TO = 16

        /** 收窗来源：沿用原厂手势收窗的 1（即 setSourceFrom(1) 的取值），不另造取值。 */
        const val FLOAT_SOURCE_FROM = 1

        /** 贴边浮标竖向锚点占窗口高度的比例。 */
        const val BALL_ANCHOR_FRACTION = 0.6f

        /** 取不到任务方向时的占位值，沿用系统的「未指定」。 */
        const val ORIENTATION_UNSPECIFIED = -2

        /** ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE / PORTRAIT。 */
        const val ORIENTATION_LANDSCAPE = 0
        const val ORIENTATION_PORTRAIT = 1

        /** 前台时刻记下的方向只在这一次收窗里可信。 */
        const val REMEMBERED_ORIENTATION_TTL_MS = 30_000L

        const val FLOAT_HANDLE_INFO_CLASS =
            "com.android.server.wm.floathandle.FloatHandleInfo"

        const val FLEXIBLE_TASK_INFO_BUILDER =
            "com.android.server.wm.FlexibleTaskInfo\$Builder"

        const val STEP_MS = 40L
        const val MAX_WAIT_MS = 1800L
        const val MAX_INVOKES = 4
        const val PENDING_WINDOW_MS = 2500L
        const val MAX_TASK_WALK_DEPTH = 8

        /** 第 n 次转换调用最早在「开始后多少毫秒」发起：切换转场期间被拒时要留重试余量。 */
        val INVOKE_AT = longArrayOf(0L, 300L, 700L, 1100L)

        /**
         * 只占一部分屏幕的 windowing mode：画中画 2、分屏 3/4、自由窗 5、多窗口 6。
         * 全屏是 1、未指定是 0，都不算局部窗口。
         */
        val PARTIAL_WINDOWING_MODES = setOf(2, 3, 4, 5, 6)
    }
}