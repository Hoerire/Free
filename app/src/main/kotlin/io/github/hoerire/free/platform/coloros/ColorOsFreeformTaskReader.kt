package io.github.hoerire.free.platform.coloros

import io.github.hoerire.free.logic.FreeformTaskForm
import io.github.hoerire.free.logic.FreeformTaskFormPolicy
import android.content.Context
import android.view.Display
import io.github.hoerire.free.logic.WindowForm
import io.github.hoerire.free.runtime.OemReflection
/**
 * 任务状态读取：取宿主任务树里的任务，并读出单个任务的包名、用户、可见性与小窗形态。
 *
 * 只读宿主状态，不做判断；形态判断在 logic/FreeformTaskForm.kt。
 * 反射取不到值时返回 null、false 或 -1，由调用方决定降级方式。
 *
 * @param windowController 宿主的小窗控制器；任务树与浮动场景判据都从它取。
 */
internal class ColorOsFreeformTaskReader(
    private val context: Context,
    private val windowController: Any,
) {
    /** 主用户之外的每个用户占用一段 uid 区间（UserHandle.PER_USER_RANGE）。 */
    private val perUserOffset = 100_000

    /** 从 Task 上取顶层 ActivityRecord 的入口，按可靠性排序。 */
    private val activityOfTask =
        listOf("getTopActivity", "getRootActivity", "topRunningActivity", "getTopNonFinishingActivity")

    /**
     * 任务所属用户：分身任务在独立用户下，包名与主应用相同。
     *
     * WM 的 Task 没有公开的 userId 字段（那是 TaskInfo 的），只读 `userId` 会一直拿到 0，
     * 于是分身被当成主用户：主应用全屏时能认出分身（用户来自面板条目 key），
     * 分身全屏时点主应用却会把分身切成小窗。这里按 Task → ActivityRecord 的顺序找。
     */
    internal fun userIdOf(task: Any): Int {
        runCatching { task.javaClass.getField("userId").getInt(task) }
            .getOrNull()
            ?.let { return it }
        (OemReflection.readField(task, "mUserId") as? Int)?.let { return it }
        for (name in activityOfTask) {
            val record =
                runCatching { OemReflection.requireMethod(task.javaClass, name, 0).invoke(task) }
                    .getOrNull()
                    ?: continue
            (OemReflection.readField(record, "mUserId") as? Int)?.let { return it }
            val info =
                OemReflection.readField(record, "info")
                    ?: OemReflection.readField(record, "mActivityInfo")
            val appInfo = info?.let { OemReflection.readField(it, "applicationInfo") }
            val uid = appInfo?.let { OemReflection.readField(it, "uid") as? Int } ?: continue
            // uid → 用户：UserHandle.getUserId 是隐藏 API，直接按每用户区间折算。
            return uid / perUserOffset
        }
        return 0
    }

    /**
     * 该包此刻在屏幕上的状态，供 FanLaunchPolicy 判断。
     *
     * 三种已有窗口都不该再新建小窗：
     *   - 可见（全屏或小窗）   → 前置即可，等同不作处理
     *   - 不可见但属于浮动场景（迷你窗 / 贴边挂起） → 前置即可恢复为正常小窗
     * 只有"后台的普通全屏任务"才走正常的小窗启动。
     */

    /** 窗口树快照：一次手势只取一份，后续所有判定复用，避免每点一次遍历 4 遍。 */
    internal fun taskSnapshot(): List<Any>? = tasksOfFocusedDisplay()

    internal fun windowFormOf(packageName: String): WindowForm = windowFormOf(taskSnapshot(), packageName)

    /**
     * 单个任务的形态判定输入；可见性、浮动场景与 zoom 状态都取自宿主。
     *
     * 三项读取经 lambda 传入、按判定顺序求值：窗口形态靠 zoom 状态即可定论时，
     * 可见性与浮动场景不会被读取。
     */
    internal fun formOf(task: Any): FreeformTaskForm =
        FreeformTaskForm(
            readZoomState = { flexZoomStateOf(task) },
            readVisible = { isTaskVisible(task) },
            readFlexibleScenario = { isFlexibleScenario(task) },
        )

    internal fun windowFormOf(tasks: List<Any>?, packageName: String): WindowForm =
        FreeformTaskFormPolicy.windowForm(
            tasks?.filter { packageOfTask(it) == packageName }?.map(::formOf),
        )

    /** task.getWrapper().getExtImpl().getFlexibleZoomState()；判据与窗口手势共用一份。 */
    internal fun flexZoomStateOf(task: Any): Int = ColorOsFlexibleWindowState.zoomStateOf(task)

    /** 系统的判据：该任务是否属于浮动窗口场景（带标题的小窗、迷你窗、贴边挂起都算）。 */
    internal fun isFlexibleScenario(task: Any): Boolean =
        try {
            val method = OemReflection.requireMethod(windowController.javaClass, "isTaskInFlexibleScenario", 1)
            method?.apply { isAccessible = true }
            method?.invoke(windowController, task) as? Boolean ?: false
        } catch (_: ReflectiveOperationException) {
            false
        } catch (_: RuntimeException) {
            false
        }

    /** 该任务此刻是不是焦点任务（Task#isFocused 是包内方法，要放开可访问性）。 */
    internal fun isTaskFocused(task: Any): Boolean =
        try {
            val method = OemReflection.requireMethod(task.javaClass, "isFocused", 0)
            method.apply { isAccessible = true }
            method.invoke(task) as? Boolean ?: false
        } catch (_: NoSuchMethodException) {
            false
        } catch (_: ReflectiveOperationException) {
            false
        } catch (_: RuntimeException) {
            false
        }

    /** 任务所属用户（主用户 0 / 分身 999…）；读不到返回 -1。 */
    internal fun taskUserIdOf(task: Any): Int =
        try {
            (OemReflection.call(task, "getUserId") as? Int) ?: -1
        } catch (_: RuntimeException) {
            -1
        }

    /** 任务编号，仅用于诊断与排序兜底。 */
    internal fun taskIdOf(task: Any): Int =
        try {
            val field = OemReflection.readField(task, "mTaskId") ?: return -1
            field as? Int ?: -1
        } catch (_: RuntimeException) {
            -1
        }

    /** 焦点显示内容下的全部任务；取不到返回 null。 */
    internal fun tasksOfFocusedDisplay(): List<Any>? =
        try {
            val atms = OemReflection.readField(windowController, "mAtms") ?: return null
            val root = OemReflection.readField(atms, "mRootWindowContainer") ?: return null
            val display = OemReflection.requireMethod(root.javaClass, "getTopFocusedDisplayContent", 0).invoke(root)
                ?: return null
            val collected = ArrayList<Any>(8)
            collectTasks(display, collected, 0)
            collected
        } catch (_: ReflectiveOperationException) {
            null
        } catch (_: RuntimeException) {
            null
        }

    /**
     * 容器树里收集 Task。实际层级有 8 层左右（ROOT → Display → 若干 DisplayArea →
     * TaskDisplayArea → Task），按 4 层截断时一个任务都爬不到。这里只沿
     * DisplayArea / DisplayContent 下钻，跳过窗口节点。
     */
    internal fun collectTasks(container: Any, out: MutableList<Any>, depth: Int) {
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
        val count = OemReflection.requireMethod(container.javaClass, "getChildCount", 0).invoke(container) as? Int ?: 0
        if (count <= 0) return
        val childAt = OemReflection.requireMethod(container.javaClass, "getChildAt", 1)
        for (index in 0 until count) {
            val child = childAt.invoke(container, index) ?: continue
            collectTasks(child, out, depth + 1)
        }
    }

    /** 任务此刻是否在屏幕上可见。 */
    internal fun isTaskVisible(task: Any): Boolean =
        try {
            OemReflection.requireMethod(task.javaClass, "isVisible", 0).invoke(task) as? Boolean ?: false
        } catch (_: ReflectiveOperationException) {
            false
        } catch (_: RuntimeException) {
            false
        }

    /**
     * 任务所属包。
     *
     * 依次尝试 baseIntent 的组件、realActivity、顶层/根 Activity 的 packageName：
     * 被收成贴边浮标的任务前两者可能为空，只认 baseIntent 会导致匹配不到、判定整体失效。
     */
    internal fun packageOfTask(task: Any): String? {
        runCatching {
            val intent = OemReflection.requireMethod(task.javaClass, "getBaseIntent", 0).invoke(task) as? android.content.Intent
            intent?.component?.packageName
        }.getOrNull()?.let { return it }
        runCatching {
            (OemReflection.requireMethod(task.javaClass, "getRealActivity", 0).invoke(task)
                as? android.content.ComponentName)?.packageName
        }.getOrNull()?.let { return it }
        listOf("topRunningActivity", "getRootActivity", "getTopNonFinishingActivity").forEach { name ->
            runCatching {
                val activity = OemReflection.requireMethod(task.javaClass, name, 0).invoke(task) ?: return@runCatching null
                OemReflection.readField(activity, "packageName") as? String
            }.getOrNull()?.let { return it }
        }
        return null
    }

    /**
     * 该包此刻「焦点 + 可见 + 铺满整屏」的任务；不满足任一条件返回 null。
     *
     * 全屏判据分两种：
     *   - `getFlexibleZoomState() == 0`：从没进过小窗的普通全屏任务；
     *   - `== 1` 但 bounds 铺满屏幕：进过小窗、之后最大化或重新以全屏拉起的任务 ——
     *     ROM 不会把这个字段清回 0，只按字段判会让这类应用永远切不动。
     * 迷你窗(2)、贴边(8) 与其它取值一律不接，交回原有分支。
     */
    internal fun findFocusedFullscreenTaskOf(
        tasks: List<Any>?,
        packageName: String,
        userId: Int = 0,
    ): Any? {
        if (tasks == null) return null
        return tasks.firstOrNull { task ->
            if (packageOfTask(task) != packageName) return@firstOrNull false
            // 主应用与分身共用一个包名：用户对不上就不是同一颗应用。
            if (userIdOf(task) != userId) return@firstOrNull false
            if (!isTaskFocused(task) || !isTaskVisible(task)) return@firstOrNull false
            FreeformTaskFormPolicy.isFullscreenForm(
                zoomState = flexZoomStateOf(task),
                flexibleScenario = { isFlexibleScenario(task) },
                fillsScreen = { fillsScreen(task) },
            )
        }
    }

    /** 该任务的 bounds 是否铺满整屏；阈值见 [FreeformTaskFormPolicy.fillsScreen]。 */
    internal fun fillsScreen(task: Any): Boolean {
        val bounds = OemReflection.callNoArg(task, "getBounds") as? android.graphics.Rect ?: return false
        val screen = displaySizePx() ?: return false
        return FreeformTaskFormPolicy.fillsScreen(
            boundsWidthPx = bounds.width(),
            boundsHeightPx = bounds.height(),
            screenWidthPx = screen.width(),
            screenHeightPx = screen.height(),
        )
    }

    /** 默认显示屏的物理尺寸；取不到返回 null。 */
    internal fun displaySizePx(): android.graphics.Rect? =
        try {
            val display = context.getSystemService(android.hardware.display.DisplayManager::class.java)
                ?.getDisplay(Display.DEFAULT_DISPLAY) ?: return null
            val mode = display.mode ?: return null
            android.graphics.Rect(0, 0, mode.physicalWidth, mode.physicalHeight)
        } catch (_: RuntimeException) {
            null
        }

    /** 该包里处于"可见普通小窗"形态的任务；不是小窗时返回 null。 */
    internal fun visibleOrdinaryZoomTaskOf(tasks: List<Any>?, packageName: String): Any? {
        if (tasks == null) return null
        return tasks.firstOrNull { task ->
            packageOfTask(task) == packageName &&
                FreeformTaskFormPolicy.isOrdinaryZoomWindow(isTaskVisible(task), flexZoomStateOf(task))
        }
    }

    /** 该包里处于迷你窗或贴边悬挂状态、点一下就恢复为小窗的任务。 */
    internal fun restorableWindowsOf(tasks: List<Any>?, packageName: String): List<Any> {
        if (tasks == null) return emptyList()
        return tasks.filter { task ->
            packageOfTask(task) == packageName &&
                FreeformTaskFormPolicy.isRestorable(flexZoomStateOf(task))
        }
    }

    private companion object {
        /** 任务树下钻深度：DisplayContent 下还套着 5 层以上 DisplayArea。 */
        const val MAX_TASK_WALK_DEPTH = 12
    }
}
