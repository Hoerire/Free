package io.github.hoerire.free.hook

import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.log.VerboseLog
import io.github.hoerire.free.logic.OutsideTapCloseEvictionOrder
import io.github.hoerire.free.platform.coloros.ColorOsFlexibleWindowState
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Method
import io.github.hoerire.free.runtime.ProcessConfiguration

/** 宿主「该谁退出」裁决可能出现的两个 determineFlexibleTaskToExit 参数个数。 */
private val DETERMINE_EXIT_ARITIES = intArrayOf(5, 4)

/**
 * 小窗数量超限时的驱逐顺序挂钩：只把待驱逐列表重排成「最旧在尾部」，不改变任何判定。
 *
 * 宿主的超限判定把浮动窗口排成一个列表（头部是最新创建的），再从尾部往前踢，
 * 于是最新的窗口反而最先被收掉。重排后踢谁、怎么踢、动画怎么播全部交回宿主，
 * 关闭与创建仍落在同一次超限处理里。排序规则见 [OutsideTapCloseEvictionOrder]。
 */
internal class OutsideTapCloseEvictionHook(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    fun install(controllerClass: Class<*>) {
        val budgetEntry = outsideTapMethod(controllerClass, "handleExceedLimitFlexibleTask", 6)
        if (budgetEntry == null) {
            ModuleLog.warn("ZOOM_VICTIM_ORDER_NO_METHOD")
        } else {
            hookEvictionOrder(budgetEntry, "free.system.victim_order.budget", listArgument = 1)
        }
        // 另一条限制驱动入口（非 panoramic 的焦点重算走这里）。日志中尚未出现调用，
        // 但入口存在，排序必须一致；这里只排序、不拦截，判定与时机完全不动。
        for (arity in DETERMINE_EXIT_ARITIES) {
            val entry = outsideTapMethod(controllerClass, "determineFlexibleTaskToExit", arity) ?: continue
            hookEvictionOrder(
                entry,
                "free.system.victim_order.determine_" + entry.parameterCount,
                listArgument = 2,
            )
        }
    }

    /** 只重排列表的 hook；排序失败不得影响宿主自身的驱逐流程，因此整段捕获异常。 */
    private fun hookEvictionOrder(entry: Method, hookId: String, listArgument: Int) {
        module
            .hook(entry)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId(hookId)
            .intercept { hookCall ->
                // 只服务「自动收窗」：不关窗时保持宿主原生的驱逐顺序。
                if (configuration.snapshot.autoCloseWindowEffective) {
                    val tasks = hookCall.args.getOrNull(listArgument) as? MutableList<Any?>
                    if (tasks != null) runCatching { reorderForEviction(tasks) }
                }
                hookCall.proceed()
            }
    }

    private fun reorderForEviction(tasks: MutableList<Any?>) {
        val verbose = VerboseLog.enabled && tasks.isNotEmpty()
        if (verbose) ModuleLog.debug { "ZOOM_VICTIM_BEFORE_" + joinTaskIds(tasks) }
        val reordered =
            OutsideTapCloseEvictionOrder.reorderOldestLast(
                tasks,
                isMiniWindow = { isMiniZoomTask(it) },
                activeKey = { OutsideTapCloseEvictionOrder.activeKey(lastActiveTimeOf(it)) },
                taskId = { OutsideTapCloseTaskAccess.taskIdOf(it) },
            )
        if (reordered && verbose) ModuleLog.debug { "ZOOM_VICTIM_ORDER_OLDEST_LAST" }
        if (verbose) ModuleLog.debug { "ZOOM_VICTIM_AFTER_" + joinTaskIds(tasks) }
    }

    /** 列表内容转成任务号，仅用于诊断。 */
    private fun joinTaskIds(tasks: List<Any?>): String =
        buildString {
            tasks.forEachIndexed { index, task ->
                if (index > 0) append(',')
                append(OutsideTapCloseTaskAccess.taskIdOf(task))
            }
        }

    /** 迷你窗是收起态，额度裁决不该把它踢掉。 */
    private fun isMiniZoomTask(task: Any?): Boolean =
        task != null &&
            ColorOsFlexibleWindowState.zoomStateOf(task) == ColorOsFlexibleWindowState.MINI

    /**
     * 任务最近一次被激活的时间；字段缺失或读取失败为 null。
     *
     * 宿主的 Task.lastActiveTime 写的是 elapsedRealtime，是判断「哪个窗口最旧」的依据；
     * 任务号只是创建顺序，宿主复用同应用的 task 时编号很旧却刚刚被激活。
     */
    private fun lastActiveTimeOf(task: Any?): Long? {
        val type = task?.javaClass ?: return null
        val stamp = outsideTapField(type, "lastActiveTime") ?: return null
        return runCatching { stamp.getLong(task) }.getOrNull()
    }
}
