package io.github.hoerire.free.platform.coloros.launcher

import io.github.hoerire.free.logic.window.RecentsCardRules.Key
import io.github.hoerire.free.runtime.OemReflection
import java.lang.reflect.Modifier
import java.util.concurrent.ConcurrentHashMap

/** 只读展示入口传入的组，不遍历对象图。不同 ROM 的访问器按类型解析一次。 */
internal class RecentsCardReader(private val taskInfo: Class<*> = android.app.TaskInfo::class.java) {
    private val readers = ConcurrentHashMap<Class<*>, (Any) -> List<*>>()

    fun members(group: Any?): List<*> {
        if (group == null) return emptyList<Any>()
        if (taskInfo.isInstance(group)) return listOf(group)
        return runCatching { readers.getOrPut(group.javaClass) { bind(group.javaClass) }(group) }
            .getOrElse { emptyList<Any>() }
    }

    fun keys(group: Any?): List<Key?> = members(group).map(::key)

    fun key(task: Any?): Key? {
        if (task == null) return null
        val info = taskInfo.isInstance(task)
        val owner = when {
            info || task.javaClass.name == "com.android.systemui.shared.recents.model.Task\$TaskKey" -> task
            else -> OemReflection.readField(task, "key") ?: return null
        }
        val id = OemReflection.readField(owner, if (info) "taskId" else "id") as? Int ?: return null
        val user = OemReflection.readField(owner, "userId") as? Int ?: return null
        return Key(id, user).takeIf { it.valid }
    }

    private fun bind(type: Class<*>): (Any) -> List<*> {
        // GroupTask.getTasks() / GroupedTaskInfo.getTasks() 比只看 primary/secondary 更完整（桌面组可多于两个）。
        val tasks = type.methods.singleOrNull {
            it.name == "getTasks" && it.parameterCount == 0 && !Modifier.isStatic(it.modifiers) &&
                List::class.java.isAssignableFrom(it.returnType)
        }
        if (tasks != null) {
            tasks.isAccessible = true
            return { tasks.invoke(it) as List<*> }
        }
        val fields = generateSequence<Class<*>>(type) { it.superclass }.takeWhile { it != Any::class.java }
            .flatMap { it.declaredFields.asSequence() }.filterNot { Modifier.isStatic(it.modifiers) }.toList()
        if (type.name == RecentsFilterQuery.GROUPED_TASK_INFO) {
            // 本 ROM 的 GroupedTaskInfo 是 R8 混淆类：TaskInfo getter 只有 c()/d()（d 可空，混合组调用会抛），
            // 同时 s/v 都是 ArrayList（s 平铺 TaskInfo，v 是混合组的子 GroupedTaskInfo）。
            val getters = type.methods.filter {
                it.parameterCount == 0 && !Modifier.isStatic(it.modifiers) &&
                    taskInfo.isAssignableFrom(it.returnType)
            }
            val listFields = fields.filter { List::class.java.isAssignableFrom(it.type) }
            getters.forEach { it.isAccessible = true }
            listFields.forEach { it.isAccessible = true }
            return { group ->
                val collected = LinkedHashSet<Any?>()
                for (getter in getters) {
                    runCatching { getter.invoke(group) }.getOrNull()?.let { collected.add(it) }
                }
                for (field in listFields) {
                    for (item in listItems(field.get(group))) {
                        when {
                            taskInfo.isInstance(item) -> collected.add(item)
                            item != null && item.javaClass.name == RecentsFilterQuery.GROUPED_TASK_INFO ->
                                collected.addAll(members(item))
                            else -> collected.add(item)
                        }
                    }
                }
                collected.toList()
            }
        }
        if (fields.any { it.name == "key" } && fields.none { it.name == "task1" || it.name == "task2" }) {
            return { listOf(it) }
        }
        // Shell 的 List<TaskInfo> 字段名可混淆。列表项必须逐个有身份，不能略过无法解析的副任务。
        val lists = fields.filter { List::class.java.isAssignableFrom(it.type) ||
            (it.type.isArray && taskInfo.isAssignableFrom(it.type.componentType!!)) }
        if (lists.isNotEmpty()) {
            val named = lists.singleOrNull { it.name == "mTasks" || it.name == "tasks" }
            val chosen = if (named != null) listOf(named) else lists
            chosen.forEach { it.isAccessible = true }
            return { group ->
                buildList<Any?> {
                    for (field in chosen) addAll(listItems(field.get(group)))
                }
            }
        }
        // 旧 GroupTask 是 task1 + 可空 task2；Shell 老版本也可能直接持有 RecentTaskInfo 子类。
        val slots = fields.filter { taskInfo.isAssignableFrom(it.type) || it.name == "task1" || it.name == "task2" }
        if (slots.isNotEmpty()) {
            slots.forEach { it.isAccessible = true }
            return { group ->
                // 只有明确的 task2 可空；首任务无法取得时不能把其余命中成员当作完整组合。
                buildList<Any?> {
                    for (slot in slots) {
                        val item = slot.get(group)
                        if (item != null || slot.name != "task2") add(item)
                    }
                }
            }
        }
        val getters = type.methods.filter {
            (type.name == RecentsFilterQuery.GROUPED_TASK_INFO || it.name.startsWith("get")) &&
                it.parameterCount == 0 && !Modifier.isStatic(it.modifiers) &&
                taskInfo.isAssignableFrom(it.returnType)
        }
        if (getters.isNotEmpty()) {
            getters.forEach { it.isAccessible = true }
            // 仅与明确首槽成对的副槽允许为空；混淆 getter 或缺失首项必须保留未知成员。
            val names = getters.map { it.name }.toSet()
            val optional = when (names) {
                setOf("getPrimary", "getSecondary") -> "getSecondary"
                setOf("getTask1", "getTask2") -> "getTask2"
                else -> null
            }
            return { group ->
                buildList<Any?> {
                    for (getter in getters) {
                        val item = getter.invoke(group)
                        if (item != null || getter.name != optional) add(item)
                    }
                }
            }
        }
        // 单任务 Task / TaskKey 包装。未知结构保留，绝不按包名、顶层任务或可见状态补猜。
        return { listOf(it) }
    }

    private fun listItems(value: Any?): List<*> = when (value) {
        is List<*> -> value
        is Array<*> -> value.asList()
        else -> emptyList<Any>()
    }
}
