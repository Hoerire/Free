package io.github.hoerire.free.platform.coloros.launcher

import android.graphics.Rect
import io.github.hoerire.free.logic.window.RecentsCardRules
import io.github.hoerire.free.logic.window.RecentsCardRules.Key
import io.github.hoerire.free.platform.coloros.freeform.ColorOsFlexibleWindowState
import io.github.hoerire.free.runtime.OemClasses
import io.github.hoerire.free.runtime.OemReflection

/** system_server 只读。原生浮标和小窗分属两个列表，贴边后不能继续依赖最近任务里的旧配置。 */
internal class ColorOsRecentsTasks(private val controller: Any, private val loader: ClassLoader) {
    companion object {
        /** 入标首参是 FloatHandleInfo，结束首参是 Task。只复制字段作刷新提示，不调用宿主方法或保留对象。 */
        internal fun dockHint(value: Any?, fromHandle: Boolean): Key? = runCatching {
            val id = OemReflection.readField(value, if (fromHandle) "taskId" else "mTaskId") as? Int
            val user = OemReflection.readField(value, if (fromHandle) "userId" else "mUserId") as? Int
            if (id == null || user == null) null else Key(id, user).takeIf { it.valid }
        }.getOrNull()

        /** 普通与立即入标都可能直接调用短签名。只观察已知的 (info, int[, boolean])。 */
        internal fun additions(
            handles: Class<*>,
            infoName: String = "com.android.server.wm.floathandle.FloatHandleInfo",
        ) = handles.declaredMethods.filter { method ->
            val types = method.parameterTypes
            (method.name == "addFloatHandle" || method.name == "addFloatHandleImmediately") &&
                types.size in 2..3 && types[0].name == infoName && types[1] == Int::class.javaPrimitiveType &&
                (types.size == 2 || types[2] == Boolean::class.javaPrimitiveType) &&
                !java.lang.reflect.Modifier.isStatic(method.modifiers) && !method.isBridge
        }
    }

    private fun handles(): Any? = runCatching {
        loader.loadClass(OemClasses.FLOAT_HANDLE_CONTROLLER).getDeclaredMethod("getInstance")
            .apply { isAccessible = true }.invoke(null)
    }.getOrNull()

    /** docked 是 keys 的子集，只用来分辨「同一小窗已收成浮标」，不是另一份可追加的缓存。 */
    internal class Membership(val keys: Set<Key>, val docked: Set<Key>, val pointHits: Set<Key>)

    /** 在系统主线程取短快照，不把宿主列表、任务或控制器传给桌面。读失败与确认空分开。 */
    fun read(hints: Set<Key>): Membership? = readFrom(handles(), hints)

    internal fun readFrom(handleController: Any?, hints: Set<Key> = emptySet()): Membership? {
        val dock = copy(OemReflection.callNoArg(handleController, "getFloatHandleInfoList"))
        val windows = copy(OemReflection.readField(controller, "mFlexibleTasks"))
        val docked = HashSet<Key>()
        val reported = HashSet<Int>()
        var complete = dock != null && windows != null
        dock?.forEach { info ->
            val key = Key(intOf(info, "taskId", "getTaskId"), intOf(info, "userId", "getUserId"))
            reported.add(key.taskId)
            if (key.valid) docked.add(key) else complete = false
        }
        val keys = HashSet(docked)
        val tasks = windows.orEmpty().map { task ->
            Key(intOf(task, "mTaskId", "getTaskId"), intOf(task, "mUserId", "getUserId")) to task
        }
        // 横条收窗时列表与任务形态的更新时间不同。只用当前小窗任务补查原生布尔成员关系；
        // 接口没有 userId，列表里已出现该号（含缺用户）或当前有重号时绝不能据此推断另一个用户。
        val counts = tasks.groupingBy { it.first.taskId }.eachCount()
        val member = handleController?.let { owner ->
            runCatching {
                OemReflection.findMethod(owner.javaClass, "isInFloatingList", Int::class.javaPrimitiveType!!)
            }.getOrNull()?.takeIf { it.returnType == Boolean::class.javaPrimitiveType }
        }
        for ((key, task) in tasks) {
            if (!key.valid) {
                complete = false
            } else if (key !in keys) {
                if (member != null && key.taskId !in reported && counts[key.taskId] == 1 &&
                    hints.none { it.taskId == key.taskId && it != key } &&
                    runCatching { member.invoke(handleController, key.taskId) }.getOrNull() == true
                ) {
                    docked.add(key)
                    keys.add(key)
                    continue
                }
                when (isWindow(task)) {
                    true -> keys.add(key)
                    null -> complete = false
                    false -> Unit
                }
            }
        }
        // 全屏直建可能不经过 mFlexibleTasks。事件仅作索引，两个原生入口都确认当前身份才补。
        val pointHits = HashSet<Key>()
        if (hints.isNotEmpty() && handleController != null && member != null &&
            !java.lang.reflect.Modifier.isStatic(member.modifiers)
        ) {
            val lookup = runCatching {
                OemReflection.findMethod(handleController.javaClass, "getFloatHandleInfo", Int::class.javaPrimitiveType!!)
            }.getOrNull()
            if (lookup != null && !java.lang.reflect.Modifier.isStatic(lookup.modifiers)) {
                for (key in hints) {
                    val id = key.taskId
                    if (!key.valid || id in reported || id in counts || hints.any { it.taskId == id && it != key }) continue
                    val confirmed = runCatching {
                        val info = lookup.invoke(handleController, id) ?: return@runCatching false
                        exactInt(info, "taskId", "getTaskId", id) && exactInt(info, "userId", "getUserId", key.userId) &&
                            member.invoke(handleController, id) == true
                    }.getOrDefault(false)
                    if (confirmed) {
                        pointHits.add(key)
                        docked.add(key)
                        keys.add(key)
                    }
                }
            }
        }
        return if (complete || keys.isNotEmpty()) Membership(keys, docked, pointHits) else null
    }

    private fun copy(raw: Any?): List<Any>? {
        if (raw !is Collection<*>) return null
        // 与窗外点击现有逻辑相同，只在列表自己的锁内复制引用，不持锁查询任务或发消息。
        return runCatching { synchronized(raw) { raw.filterNotNull() } }.getOrNull()
    }

    private fun intOf(owner: Any, field: String, getter: String): Int =
        OemReflection.readField(owner, field) as? Int ?: OemReflection.callNoArg(owner, getter) as? Int ?: -1

    private fun exactInt(owner: Any, field: String, getter: String, expected: Int): Boolean {
        val value = OemReflection.readField(owner, field)
        val method = OemReflection.findMethod(owner.javaClass, getter)
        if (value != null && value != expected) return false
        if (method == null) return value == expected
        return !java.lang.reflect.Modifier.isStatic(method.modifiers) && method.invoke(owner) == expected
    }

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
