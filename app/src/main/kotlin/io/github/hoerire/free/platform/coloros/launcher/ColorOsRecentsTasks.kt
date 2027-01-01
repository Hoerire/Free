package io.github.hoerire.free.platform.coloros.launcher

import android.graphics.Rect
import io.github.hoerire.free.logic.window.RecentsCardRules
import io.github.hoerire.free.logic.window.RecentsCardRules.Key
import io.github.hoerire.free.platform.coloros.freeform.ColorOsFlexibleWindowState
import io.github.hoerire.free.runtime.OemClasses
import io.github.hoerire.free.runtime.OemReflection

/** system_server 只读。原生浮标和小窗分属两个列表，贴边后不能继续依赖最近任务里的旧配置。 */
internal class ColorOsRecentsTasks(private val controller: Any, private val loader: ClassLoader) {
    private fun handles(): Any? = runCatching {
        loader.loadClass(OemClasses.FLOAT_HANDLE_CONTROLLER).getDeclaredMethod("getInstance")
            .apply { isAccessible = true }.invoke(null)
    }.getOrNull()

    /** 在系统主线程取短快照，不把宿主列表、任务或控制器传给桌面。读失败与确认空分开。 */
    fun read(): Set<Key>? = readFrom(handles())

    internal fun readFrom(handleController: Any?): Set<Key>? {
        val dock = copy(OemReflection.callNoArg(handleController, "getFloatHandleInfoList"))
        val windows = copy(OemReflection.readField(controller, "mFlexibleTasks"))
        val keys = HashSet<Key>()
        var complete = dock != null && windows != null
        dock?.forEach { info ->
            val id = intOf(info, "taskId", "getTaskId")
            val user = intOf(info, "userId", "getUserId")
            val key = Key(id, user)
            if (key.valid) keys.add(key) else complete = false
        }
        windows?.forEach { task ->
            val key = Key(intOf(task, "mTaskId", "getTaskId"), intOf(task, "mUserId", "getUserId"))
            if (!key.valid) {
                complete = false
            } else if (key !in keys) {
                when (isWindow(task)) {
                    true -> keys.add(key)
                    null -> complete = false
                    false -> Unit
                }
            }
        }
        return keys.takeIf { complete || it.isNotEmpty() }
    }

    private fun copy(raw: Any?): List<Any>? {
        if (raw !is Collection<*>) return null
        // 与窗外点击现有逻辑相同，只在列表自己的锁内复制引用，不持锁查询任务或发消息。
        return runCatching { synchronized(raw) { raw.filterNotNull() } }.getOrNull()
    }

    private fun intOf(owner: Any, field: String, getter: String): Int =
        OemReflection.readField(owner, field) as? Int ?: OemReflection.callNoArg(owner, getter) as? Int ?: -1

    private fun isWindow(task: Any): Boolean? {
        // 最大化后可能残留 zoomState=1；必须仍属原生浮动场景，且在任务自己的显示屏上没有铺满。
        val flexible = OemReflection.call(controller, "isTaskInFlexibleScenario", task) as? Boolean ?: return null
        if (!flexible) return false
        val bounds = OemReflection.callNoArg(task, "getBounds") as? Rect ?: return null
        val display = OemReflection.callNoArg(task, "getDisplayContent") ?: return null
        val screen = OemReflection.callNoArg(display, "getBounds") as? Rect ?: return null
        val state = ColorOsFlexibleWindowState.zoomStateOf(task)
        if (state == ColorOsFlexibleWindowState.UNREADABLE) return null
        return RecentsCardRules.isSmallWindowTask(
            RecentsCardRules.TaskWindowSnapshot(
                windowingMode = OemReflection.callNoArg(task, "getWindowingMode") as? Int ?: 0,
                boundsWidth = bounds.width(), boundsHeight = bounds.height(),
                maxWidth = screen.width(), maxHeight = screen.height(),
                flexibleState = state,
            ),
        )
    }
}
