package io.github.hoerire.free.hook

import android.content.ComponentName
import android.content.Intent

/**
 * 任务与退场策略字段的只读访问。
 *
 * 只读取并归一结果，不做判断：取不到字段或读取失败时返回兜底值（任务号为 -1、包名为 null、
 * 任务为 null），由调用方决定是否继续。
 */
internal object OutsideTapCloseTaskAccess {

    /** 宿主任务号；取不到为 -1。 */
    fun taskIdOf(task: Any?): Int {
        val type = task?.javaClass ?: return -1
        val field = outsideTapField(type, "mTaskId") ?: return -1
        return runCatching { field.getInt(task) }.getOrDefault(-1)
    }

    /** 浮动任务所属包名；取不到为 null。 */
    fun packageOfTask(task: Any): String? =
        runCatching {
            (outsideTapField(task.javaClass, "realActivity")?.get(task) as? ComponentName)
                ?.packageName
        }.getOrNull()

    /** 退出策略持有的 Task。 */
    fun taskOfStrategy(strategy: Any?): Any? {
        val source = strategy ?: return null
        return runCatching { outsideTapField(source.javaClass, "mTask")?.get(source) }.getOrNull()
    }

    /** 退出策略里的任务号；取不到为 -1。 */
    fun taskIdOfStrategy(strategy: Any?): Int = taskIdOf(taskOfStrategy(strategy))

    /** 退出策略里的任务包名，用于关窗后挡住自动贴边的误判。 */
    fun packageOfStrategy(strategy: Any?): String? {
        val task = taskOfStrategy(strategy) ?: return null
        val intent =
            runCatching {
                task.javaClass.methods
                    .firstOrNull { it.name == "getBaseIntent" && it.parameterCount == 0 }
                    ?.apply { isAccessible = true }
                    ?.invoke(task)
            }.getOrNull() as? Intent
        return intent?.component?.packageName
    }
}
