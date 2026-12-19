package io.github.hoerire.free.platform.coloros

import android.graphics.Rect
import io.github.hoerire.free.logic.AutoDockActionOutcome
import io.github.hoerire.free.runtime.OemClasses
import io.github.hoerire.free.runtime.OemReflection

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
