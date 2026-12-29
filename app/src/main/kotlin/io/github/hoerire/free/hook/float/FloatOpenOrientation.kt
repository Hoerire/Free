package io.github.hoerire.free.hook.float

import android.content.pm.ActivityInfo
import android.graphics.Rect
import android.os.SystemClock
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.logic.window.FloatOpenOrientationMemory
import io.github.hoerire.free.logic.window.FloatOpenOrientationRules
import io.github.hoerire.free.runtime.OemReflection

/**
 * 贴边浮标 / 灵动窗口的屏幕方向修正执行层（system_server 内）。
 *
 * 只读取宿主任务树与浮标信息、按 [FloatOpenOrientationRules] 定方向并写回
 * `FloatHandleInfo.appOrientation`，不调用任何旋转/改 bounds 接口、不抢焦点、不改任务可见性。
 * 两个入口：
 * - 手动贴边（轻击横条「贴边浮标」）发出回桌面请求前记录目标方向，收窗时即使显示已转回竖屏，
 *   仍能按记录的方向创建/打开；
 * - 点开浮标 / 灵动窗口卡片（startActivityByFloatInfo）与浮标入列（addFloatHandle）前，按目标
 *   Activity 的运行时请求方向 / 回桌面前记录 / 最近上报配置修正信息里的 appOrientation，
 *   让系统自己的打开入口按正确方向重算 bounds 并旋转，普通竖屏应用保持原方向。
 */
internal object FloatOpenOrientationRuntime {
    private val memory = FloatOpenOrientationMemory()

    private const val MAX_TASK_WALK_DEPTH = 8

    private val TOP_ACTIVITY_METHODS =
        listOf(
            "getTopNonFinishingActivity",
            "topRunningActivity",
            "getTopActivity",
            "topRunningActivityLocked",
        )

    private val REQUESTED_FIELDS =
        listOf(
            "requestedOrientation",
            "mRequestedOrientation",
            "overrideOrientation",
            "mOverrideOrientation",
        )

    private val REQUESTED_METHODS =
        listOf(
            "getRequestedOrientation",
            "getOverrideOrientation",
        )

    private val LAST_REPORTED_FIELDS =
        listOf(
            "mLastReportedConfigurations",
            "lastReportedConfigurations",
            "mLastReportedConfiguration",
            "lastReportedConfiguration",
        )

    private val CONFIG_HOLDER_FIELDS =
        listOf(
            "mOverrideConfig",
            "overrideConfig",
            "mGlobalConfig",
            "globalConfig",
            "mConfiguration",
            "configuration",
        )

    /**
     * 手动贴边请求发出前（目标仍在横屏前台）记录它的方向，按任务号保存。
     * 取不到方向时只记日志，不阻止手动贴边。
     */
    fun rememberDockOrientation(task: Any?, packageName: String?, taskId: Int = 0): Int? {
        val target = task ?: return null
        return runCatching {
            val id = if (taskId > 0) taskId else taskIdOf(target)
            if (id <= 0) return@runCatching null
            val activity = topActivityOf(target)
            val requested = activity?.let(::requestedOrientationOf)
            val declared = activity?.let(::declaredOrientationOf)
            val lastReported = activity?.let(::lastReportedOrientationOf)
            val configuration = configurationOrientationOf(target)
            val bounds = boundsOrientationOf(target)
            val choice =
                FloatOpenOrientationRules.resolve(
                    requested = requested,
                    remembered = null,
                    declared = declared,
                    lastReported = lastReported,
                    configuration = configuration,
                    bounds = bounds,
                    current = null,
                )
            val orientation = choice.orientation
            val pkg = packageName ?: packageNameOfTask(target)
            if (orientation != null) {
                memory.remember(id, pkg, orientation, SystemClock.uptimeMillis())
            }
            ModuleLog.info(
                "FLOAT_OPEN_ORIENT_REMEMBER_task" + id +
                    "_" + (pkg ?: "?") +
                    "_v" + (orientation?.toString() ?: "-1") +
                    "_src" + choice.source +
                    "_req" + (requested?.toString() ?: "null") +
                    "_cfg" + (configuration?.toString() ?: "null"),
            )
            orientation
        }.getOrElse { error ->
            ModuleLog.warn("FLOAT_OPEN_ORIENT_REMEMBER_FAILED", error as? RuntimeException)
            null
        }
    }

    /**
     * 按目标任务与已记方向修正浮标信息里的 appOrientation。
     *
     * @param info 宿主的 FloatHandleInfo；没有 taskId / appOrientation 字段时原样返回 false。
     * @param controller 宿主控制器（FloatHandleController），用来读取 mAtms 与任务树。
     * @param source 日志来源标记（OPEN / ADD 等）。
     * @return 是否实际改写了 appOrientation。
     */
    fun normalizeFloatInfo(info: Any?, controller: Any?, source: String): Boolean {
        val target = info ?: return false
        return runCatching {
            val taskId = taskIdOfInfo(target)
            if (taskId <= 0) return@runCatching false
            val packageName = packageNameOfInfo(target)
            val current = OemReflection.readField(target, "appOrientation") as? Int
            val task = findTaskById(controller, taskId)
            val activity = task?.let(::topActivityOf)
            val requested = activity?.let(::requestedOrientationOf)
            val declared = activity?.let(::declaredOrientationOf)
            val lastReported = activity?.let(::lastReportedOrientationOf)
            val configuration = task?.let(::configurationOrientationOf)
            val bounds = task?.let(::boundsOrientationOf)
            val remembered = memory.lookup(taskId, packageName, SystemClock.uptimeMillis())
            val choice =
                FloatOpenOrientationRules.resolve(
                    requested = requested,
                    remembered = remembered,
                    declared = declared,
                    lastReported = lastReported,
                    configuration = configuration,
                    bounds = bounds,
                    current = current,
                )
            if (!FloatOpenOrientationRules.shouldRewrite(current, choice.orientation)) {
                return@runCatching false
            }
            val resolved = choice.orientation ?: return@runCatching false
            val wrote = OemReflection.writeField(target, "appOrientation", resolved)
            val flexible =
                OemReflection.readField(target, "flexibleTaskInfo")
                    ?: OemReflection.readField(target, "mFlexibleTaskInfo")
            val flexibleWrote =
                if (flexible != null) {
                    OemReflection.writeField(flexible, "appOrientation", resolved)
                } else {
                    false
                }
            ModuleLog.info(
                "FLOAT_OPEN_ORIENT_FIX_task" + taskId +
                    "_" + (packageName ?: "?") +
                    "_" + source +
                    "_old" + (current?.toString() ?: "null") +
                    "_new" + resolved +
                    "_src" + choice.source +
                    "_req" + (requested?.toString() ?: "null") +
                    "_cfg" + (configuration?.toString() ?: "null") +
                    "_wrote" + (if (wrote || flexibleWrote) 1 else 0),
            )
            wrote || flexibleWrote
        }.getOrElse { error ->
            ModuleLog.warn("FLOAT_OPEN_ORIENT_FIX_FAILED_" + source, error as? RuntimeException)
            false
        }
    }

    /** 目标任务的顶层非结束 Activity 当前请求的方向（原始 ActivityInfo 常量）；取不到返回 null。 */
    fun requestedOrientationOfTask(task: Any?): Int? {
        val target = task ?: return null
        return runCatching {
            topActivityOf(target)?.let(::requestedOrientationOf)
        }.getOrNull()
    }

    /** 按任务号在焦点显示的任务树里找 Task；取不到返回 null。 */
    fun findTaskById(controller: Any?, taskId: Int): Any? {
        if (taskId <= 0) return null
        val atms =
            OemReflection.readField(controller, "mAtms")
                ?: OemReflection.readField(controller, "mActivityTaskManager")
        val root =
            OemReflection.readField(atms, "mRootWindowContainer")
                ?: OemReflection.readField(controller, "mRootWindowContainer")
                ?: OemReflection.readField(
                    OemReflection.readField(controller, "mFlexibleWindowManagerService"),
                    "mRootWindowContainer",
                )
                ?: return null
        for (method in FloatKeepAliveReflection.declaredMethodsNamed(root.javaClass, "anyTaskForId")) {
            val types = method.parameterTypes
            if (types.isEmpty() || types[0] != Int::class.javaPrimitiveType) continue
            val args = arrayOfNulls<Any?>(types.size)
            args[0] = taskId
            var supported = true
            for (index in 1 until types.size) {
                when (types[index]) {
                    Boolean::class.javaPrimitiveType -> args[index] = false
                    Int::class.javaPrimitiveType -> args[index] = 0
                    else -> {
                        supported = false
                        break
                    }
                }
            }
            if (!supported) continue
            val found = runCatching { method.invoke(root, *args) }.getOrNull()
            if (found != null && taskIdOf(found) == taskId) return found
        }
        val display =
            runCatching {
                OemReflection.findMethod(root.javaClass, "getTopFocusedDisplayContent")
                    ?.invoke(root)
            }.getOrNull()
        if (display != null) {
            findTaskInContainer(display, taskId, 0)?.let { return it }
        }
        return findTaskInContainer(root, taskId, 0)
    }

    private fun findTaskInContainer(container: Any, taskId: Int, depth: Int): Any? {
        if (depth > MAX_TASK_WALK_DEPTH) return null
        val self =
            runCatching {
                OemReflection.findMethod(container.javaClass, "asTask")?.invoke(container)
            }.getOrNull()
        if (self != null) return if (taskIdOf(self) == taskId) self else null
        val name = container.javaClass.name
        if (!name.contains("DisplayArea") &&
            !name.contains("DisplayContent") &&
            !name.contains("RootWindowContainer")
        ) {
            return null
        }
        val count =
            runCatching {
                OemReflection.findMethod(container.javaClass, "getChildCount")?.invoke(container)
                    as? Int
            }.getOrNull() ?: 0
        if (count <= 0) return null
        val childAt =
            runCatching { OemReflection.findMethodByArity(container.javaClass, "getChildAt", 1) }
                .getOrNull() ?: return null
        for (index in 0 until count) {
            val child = runCatching { childAt.invoke(container, index) }.getOrNull() ?: continue
            findTaskInContainer(child, taskId, depth + 1)?.let { return it }
        }
        return null
    }

    private fun topActivityOf(task: Any): Any? {
        for (name in TOP_ACTIVITY_METHODS) {
            val activity = OemReflection.callNoArg(task, name)
            if (activity != null) return activity
        }
        return null
    }

    private fun requestedOrientationOf(activity: Any): Int? {
        var sawField = false
        for (name in REQUESTED_FIELDS) {
            val field = OemReflection.findField(activity.javaClass, name) ?: continue
            sawField = true
            val value = runCatching { field.get(activity) }.getOrNull() as? Int ?: continue
            if (value != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) return value
        }
        // 有字段且值都是 UNSPECIFIED 时不再退到方法：部分 ROM 的 getter 会按当前显示算出方向，
        // 那会把横屏应用在竖屏桌面下误判成竖屏，覆盖掉回桌面前记住的方向。
        if (sawField) return null
        for (name in REQUESTED_METHODS) {
            val value = OemReflection.callNoArg(activity, name) as? Int ?: continue
            if (value != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) return value
        }
        return null
    }

    private fun declaredOrientationOf(activity: Any): Int? {
        val info =
            OemReflection.readField(activity, "info")
                ?: OemReflection.readField(activity, "mActivityInfo")
                ?: return null
        return OemReflection.readField(info, "screenOrientation") as? Int
    }

    private fun lastReportedOrientationOf(activity: Any): Int? {
        for (name in LAST_REPORTED_FIELDS) {
            val holder = OemReflection.readField(activity, name) ?: continue
            orientationFromConfigHolder(holder)?.let { return it }
        }
        return null
    }

    private fun configurationOrientationOf(task: Any): Int? {
        val config =
            OemReflection.callNoArg(task, "getConfiguration")
                ?: OemReflection.readField(task, "mOverrideConfig")
                ?: OemReflection.readField(task, "mConfiguration")
                ?: return null
        return orientationFromConfigHolder(config)
    }

    /** 从 Configuration 或 ColorOS 的 mLastReportedConfigurations 包装对象里读 orientation（1/2）。 */
    private fun orientationFromConfigHolder(holder: Any): Int? {
        (OemReflection.readField(holder, "orientation") as? Int)
            ?.takeIf { it == CONFIG_PORTRAIT || it == CONFIG_LANDSCAPE }
            ?.let { return it }
        for (name in CONFIG_HOLDER_FIELDS) {
            val config = OemReflection.readField(holder, name) ?: continue
            val orientation = OemReflection.readField(config, "orientation") as? Int
            if (orientation == CONFIG_PORTRAIT || orientation == CONFIG_LANDSCAPE) {
                return orientation
            }
        }
        return null
    }

    private fun boundsOrientationOf(task: Any): Int? {
        val bounds = OemReflection.callNoArg(task, "getBounds") as? Rect ?: return null
        return FloatOpenOrientationRules.ofBounds(bounds.width(), bounds.height())
    }

    private fun taskIdOf(task: Any): Int =
        (OemReflection.readField(task, "mTaskId") as? Int)
            ?: (OemReflection.readField(task, "taskId") as? Int)
            ?: (OemReflection.callNoArg(task, "getTaskId") as? Int)
            ?: -1

    private fun taskIdOfInfo(info: Any): Int =
        (OemReflection.readField(info, "taskId") as? Int)
            ?: (OemReflection.readField(info, "mTaskId") as? Int)
            ?: (OemReflection.callNoArg(info, "getTaskId") as? Int)
            ?: -1

    private fun packageNameOfInfo(info: Any): String? =
        (OemReflection.readField(info, "packageName") as? String)
            ?: (OemReflection.callNoArg(info, "getPackageName") as? String)

    private fun packageNameOfTask(task: Any): String? =
        topActivityOf(task)?.let { OemReflection.readField(it, "packageName") as? String }
            ?: runCatching {
                (OemReflection.findMethod(task.javaClass, "getBaseIntent")?.invoke(task)
                    as? android.content.Intent)
                    ?.component
                    ?.packageName
            }.getOrNull()

    private const val CONFIG_PORTRAIT = 1
    private const val CONFIG_LANDSCAPE = 2
}
