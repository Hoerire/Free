package io.github.hoerire.free.logic.window

import io.github.hoerire.free.logic.radial.FreeformOverlayGeometry
import io.github.hoerire.free.logic.radial.FreeformTaskFormPolicy
import io.github.hoerire.free.logic.radial.FreeformZoomState

/** 只决定是否展示一张桌面卡片。身份缺一项都放行，不能用包名推断另一个任务/分身。 */
internal object RecentsCardRules {
    const val KEY_FLEXIBLE_STATE = "key_flexible_task_state"
    private const val MAX_TASKS = 128
    private const val MAX_AGE_MS = 15_000L
    private const val BIND_LEAD_MS = 1_000L
    const val REQUEST_TIMEOUT_MS = 1_000L

    data class Key(val taskId: Int, val userId: Int) {
        val valid: Boolean get() = taskId > 0 && userId >= 0
    }

    data class TaskWindowSnapshot(
        val windowingMode: Int = 0,
        val boundsWidth: Int = 0,
        val boundsHeight: Int = 0,
        val maxWidth: Int = 0,
        val maxHeight: Int = 0,
        val flexibleState: Int? = null,
    )

    /** 仅用于原生浮窗列表上的任务，或无系统快照时本次装载的 TaskInfo。贴边另认原生浮标名单。 */
    fun isSmallWindowTask(task: TaskWindowSnapshot): Boolean {
        // 画中画、分屏和泛多窗口不是小窗；letterbox、未知厂商状态也不单独作证。
        if (task.windowingMode != 0 && task.windowingMode != 1 && task.windowingMode != 5) return false
        if (task.flexibleState != FreeformZoomState.ORDINARY && task.flexibleState != FreeformZoomState.MINI) {
            return false
        }
        if (task.boundsWidth <= 0 || task.boundsHeight <= 0 || task.maxWidth <= 0 || task.maxHeight <= 0) {
            return false
        }
        // 已最大化的任务可能仍有 zoomState=1。和切换形态共用同一全屏判据，但不以小尺寸认定浮窗。
        return !FreeformTaskFormPolicy.fillsScreen(task.boundsWidth, task.boundsHeight, task.maxWidth, task.maxHeight)
    }

    /** null 为没有可信快照；空集合是系统确认当前没有目标，优先于历史 TaskInfo。 */
    data class Snapshot(val capturedAt: Long, val keys: Set<Key>) {
        fun fresh(now: Long): Boolean = capturedAt >= 0 && now - capturedAt in 0L until MAX_AGE_MS
    }

    /** 只在收窗完成时对新入标的身份提示一次重绑。历史集合只去重，绝不并回当前隐藏名单。 */
    class DockRefresh {
        private val settled = HashSet<Key>()

        fun observe(docked: Set<Key>?, finish: Boolean, baseline: Boolean = false): Boolean {
            if (docked == null) {
                settled.clear()
                return false
            }
            settled.retainAll(docked)
            if (baseline) settled.addAll(docked) // 非转场握手已存在的浮标不算新入标
            return finish && settled.addAll(docked)
        }
    }

    /** 主线程按请求代际接收全量替换；卡片过滤线程只读不可变快照。旧响应不得复活已移除任务。 */
    class WindowCache {
        @Volatile private var snapshot: Snapshot? = null
        @Volatile private var generation = 0L
        private var lastReply = -1L

        fun current(now: Long): Set<Key>? = snapshot?.takeIf { it.fresh(now) }?.keys

        /** 代际取自 elapsedRealtimeNanos。无论是预取还是装载，握手在途/冷却窗口内不再发请求。 */
        fun needsRequest(now: Long, prefetch: Boolean = false): Boolean {
            val request = generation
            if (request != 0L && now - request / 1_000_000L < REQUEST_TIMEOUT_MS) return false
            // 只提前申请，绝不把旧名单的使用时限向后延长。
            return current(if (prefetch) now + BIND_LEAD_MS else now) == null
        }

        fun begin(request: Long) {
            generation = request
            lastReply = -1L
            if (request == 0L) snapshot = null
        }

        fun accept(request: Long, capturedAt: Long, pairs: IntArray?, now: Long, dockSettled: Boolean = false): Boolean {
            if (generation == 0L || request != generation || capturedAt < 0 || capturedAt < lastReply) return false
            val rebind = dockSettled && capturedAt > lastReply
            lastReply = capturedAt
            val previous = snapshot
            snapshot = decode(pairs)?.let { Snapshot(capturedAt, it) }?.takeIf { it.fresh(now) }
            return previous?.keys != snapshot?.keys || (snapshot != null && previous?.fresh(now) == false) ||
                (rebind && !snapshot?.keys.isNullOrEmpty())
        }
    }

    fun encode(keys: Set<Key>): IntArray? {
        if (keys.size > MAX_TASKS || keys.any { !it.valid }) return null
        val pairs = IntArray(keys.size * 2)
        keys.forEachIndexed { index, key ->
            pairs[index * 2] = key.taskId
            pairs[index * 2 + 1] = key.userId
        }
        return pairs
    }

    fun decode(pairs: IntArray?): Set<Key>? {
        if (pairs == null || pairs.size % 2 != 0 || pairs.size > MAX_TASKS * 2) return null
        val keys = HashSet<Key>()
        for (index in pairs.indices step 2) {
            val key = Key(pairs[index], pairs[index + 1])
            if (!key.valid) return null
            keys.add(key)
        }
        return keys
    }

    /** 只作为预取提示，不据此判断是否进入多任务或是否小窗。用已有手势区兜底值，输入路径不查系统资源 ID。 */
    fun bottomDown(pointerCount: Int, finger: Boolean, y: Float, height: Int, density: Float): Boolean {
        if (pointerCount != 1 || !finger || height <= 0) return false
        val inset = FreeformOverlayGeometry.bottomGestureInsetPx(0, density)
        return inset in 1..height && y >= height - inset && y <= height
    }

    /** 摘标到入窗有短暂空档；只延迟首帧纯移除，收尾取新名单。新增、失败不延迟。 */
    fun deferRemoval(before: Set<Key>?, next: Set<Key>?): Boolean =
        before != null && next != null && before.size > next.size && before.containsAll(next)

    /** 一个组只有一个展示槽。不得因首任务命中就连同未知成员或全屏副任务一起删掉。 */
    fun hideGroup(members: List<Key?>, hidden: Set<Key>): Boolean =
        members.isNotEmpty() && members.all { it != null && it.valid && it in hidden }

    /** 只给展示层传副本，绝不改缓存列表。未启用、证据缺失、未命中时保留原对象。 */
    fun <T> visibleCards(
        source: List<T>,
        enabled: Boolean,
        hidden: Set<Key>?,
        members: (T) -> List<Key?>,
    ): List<T> {
        if (!enabled || hidden.isNullOrEmpty()) return source
        var filtered: ArrayList<T>? = null
        source.forEachIndexed { index, group ->
            if (hideGroup(members(group), hidden)) {
                if (filtered == null) filtered = ArrayList(source.subList(0, index))
            } else {
                filtered?.add(group)
            }
        }
        return filtered ?: source
    }
}
