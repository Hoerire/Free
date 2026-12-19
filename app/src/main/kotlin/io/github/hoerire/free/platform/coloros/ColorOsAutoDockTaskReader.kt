package io.github.hoerire.free.platform.coloros

import android.graphics.Rect
import io.github.hoerire.free.logic.AutoDockActionGate
import io.github.hoerire.free.logic.AutoDockActionOrientation
import io.github.hoerire.free.runtime.OemReflection

/**
 * 自动贴边的任务读取：取焦点显示上的任务表，并读出单个任务的包名、任务号、焦点、可见性、窗口形态、bounds 与屏幕方向。
 *
 * 只读宿主状态，不做判断；收窗条件在 logic/AutoDockActionGate.kt。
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
        /** 任务树下钻的最大深度。 */
        const val MAX_TASK_WALK_DEPTH = 8
    }
}
