package io.github.hoerire.free.platform.coloros.floatpanel

import io.github.hoerire.free.logic.window.FloatPanelCard
import io.github.hoerire.free.logic.window.FloatPanelClosePolicy
import io.github.hoerire.free.runtime.OemReflection
import java.util.IdentityHashMap

/** 仅给面板「关闭」追加整包停止时使用。原任务表可以否决，不能单凭它放行。 */
internal class FloatPanelStopGuard(
    private val controller: Any,
    private val packageOf: (Any) -> String?,
    private val originalCheck: (String, Int, Int) -> Boolean?,
) {
    /** 首次及延迟复核都重新读树。只在锁内读 WM 本地状态，离开锁后调用方才可停包。 */
    fun otherTaskExists(mode: FloatPanelClosePolicy.Mode, card: FloatPanelCard, target: Any?): Boolean? {
        if (!FloatPanelClosePolicy.shouldStopProcess(mode) || target == null ||
            card.taskId <= 0 || card.userId < 0 || card.packageName.isEmpty() || card.packageName.any { it.isWhitespace() }
        ) return null
        return runCatching {
            val atms = OemReflection.readField(controller, "mAtms") ?: return null
            val lock = OemReflection.readField(atms, "mGlobalLock")
                ?: OemReflection.callNoArg(atms, "getGlobalLock") ?: return null
            if (Thread.holdsLock(lock)) return null // 不允许调用方带着 WM 锁继续做停包 IPC。
            synchronized(lock) {
                // 共享 userIdOf 在读不到时会退回主用户；停包不能把这个默认值当身份证据。
                if (OemReflection.callNoArg(target, "asTask") !== target ||
                    OemReflection.readField(target, "mTaskId") != card.taskId ||
                    OemReflection.readField(target, "mUserId") != card.userId ||
                    packageOf(target) != card.packageName
                ) return null
                val original = originalCheck(card.packageName, card.userId, card.taskId)
                if (original != false) return original
                val root = OemReflection.readField(atms, "mRootWindowContainer") ?: return null
                scan(root, card, target)
            }
        }.getOrNull()
    }

    private fun scan(root: Any, card: FloatPanelCard, target: Any): Boolean? {
        val visited = IdentityHashMap<Any, Boolean>()
        var found = false

        // 返回子树是否含 Task。不能在首个 Task 截断：分屏根的包名不能代表它的子任务。
        fun visit(node: Any, depth: Int): Boolean {
            check(depth <= MAX_DEPTH && visited.size < MAX_NODES && visited.put(node, true) == null)
            val type = node.javaClass
            val task = OemReflection.requireMethod(type, "asTask", 0).invoke(node)
            check(task == null || (task === node && node !== root))
            val childCount = OemReflection.requireMethod(type, "getChildCount", 0)
            val count = childCount.invoke(node) as Int
            check(count in 0..(MAX_NODES - visited.size))
            var nested = false
            if (count > 0) {
                val childAt = checkNotNull(OemReflection.findMethod(type, "getChildAt", Int::class.javaPrimitiveType!!))
                for (index in 0 until count) {
                    val child = checkNotNull(childAt.invoke(node, index))
                    if (visit(child, depth + 1)) nested = true
                    if (found) return true
                }
                check(childCount.invoke(node) == count)
            }
            if (task == null) return nested
            // 无包名的组容器可由完整的子任务判定；叶任务身份缺失则整次结果未知。
            if (isOriginalTarget(task, target)) return true
            val name = packageOf(task)
            if (nested && name != card.packageName) return true
            val id = OemReflection.readField(task, "mTaskId") as Int
            val user = OemReflection.readField(task, "mUserId") as Int
            check(id > 0 && user >= 0 && !name.isNullOrEmpty() && name.none { it.isWhitespace() })
            if (user == card.userId) {
                // 不同对象即使同号也不能被当成待关任务；同号异包则视为身份冲突。
                if (name == card.packageName) found = true else check(id != card.taskId)
            }
            return true
        }

        // 空根/整棵树没有任何任务不是可信的负证据；越界、断链、反射失败也由外层统一返回未知。
        return if (visit(root, 0)) found else null
    }

    companion object {
        private const val MAX_DEPTH = 32
        private const val MAX_NODES = 2048

        fun resolvePackage(real: String?, base: String?): String? =
            if (real != null && base != null && real != base) null else real ?: base

        fun isOriginalTarget(task: Any, target: Any): Boolean = task === target
    }
}
