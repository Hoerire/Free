package io.github.hoerire.free.hook

import android.graphics.Rect
import android.graphics.Region
import android.os.SystemClock
import io.github.hoerire.free.gesture.ImeTransitionGuard
import io.github.hoerire.free.logic.OutsideTapCloseRegionPolicy
import java.util.WeakHashMap

/**
 * 输入法信号汇总与过渡闸门：每个显示内容一个闸门。
 *
 * 输入法弹出、收起、切换或高度变化时，输入法窗口的可见性、触摸区与小窗避让边界并不同步更新，
 * 只看某一帧的输入法窗口会把键盘上的点按误判成窗外点击。因此每次读取都先汇总全部可用信号
 * 喂给闸门，再由闸门决定落点是否放行、哪些区域要从窗外区域里挖掉。
 */
internal class OutsideTapCloseImeGuard(private val members: OutsideTapCloseMembers) {

    /** 每个显示内容的输入法过渡闸门：记住最近的输入法区域并熬过切换动画。 */
    private val guards = WeakHashMap<Any, ImeTransitionGuard>()

    /** 从「窗外区域」里挖掉输入法区域：当前区域与闸门记住的最近区域取并集。 */
    fun subtractFrom(region: Region, displayContent: Any, task: Any) {
        val now = SystemClock.uptimeMillis()
        val reading = read(displayContent, task)
        val guard = guardFor(displayContent)
        guard.observe(now, reading.visible, reading.region?.toScreenRect(), reading.taskImeActive)
        val exclusion =
            OutsideTapCloseRegionPolicy.imeExclusion(
                reading.region?.toScreenRect(),
                guard.rememberedRegion(now),
            )
        if (exclusion != null) region.op(exclusion.toRect(), Region.Op.DIFFERENCE)
    }

    /** 落点是否被输入法覆盖，或正处于输入法过渡/窗口信息缺失的保守窗口内。 */
    fun blocksPoint(displayContent: Any, task: Any, x: Int, y: Int): Boolean {
        val now = SystemClock.uptimeMillis()
        val reading = read(displayContent, task)
        val guard = guardFor(displayContent)
        guard.observe(now, reading.visible, reading.region?.toScreenRect(), reading.taskImeActive)
        return guard.blocks(x, y, now)
    }

    private fun guardFor(displayContent: Any): ImeTransitionGuard =
        synchronized(guards) {
            guards.getOrPut(displayContent) { ImeTransitionGuard() }
        }

    /** 一次输入法读取的结果：是否可见、屏幕坐标下的触摸区、小窗任务是否仍处于避让状态。 */
    private class ImeObservation(
        val visible: Boolean,
        val region: Rect?,
        val taskImeActive: Boolean,
    )

    /**
     * 汇总所有可用的输入法信号，避免单一信号在过渡期失真：
     * 1. 输入法窗口（访问器与旧字段都看）的可见性与触摸区；
     * 2. InsetsStateController 的 IME 源（显示状态与屏幕边界，可选兜底）；
     * 3. 小窗任务的输入法避让边界（非空说明输入法仍介入该窗口）。
     */
    private fun read(displayContent: Any, task: Any?): ImeObservation {
        var visible = false
        var region: Rect? = null
        for (imeWindow in members.imeWindowAccess.getAll(displayContent)) {
            if (members.windowVisible.invokeOutsideTap(imeWindow) != true) continue
            visible = true
            val touchRegion = Region()
            members.windowTouchableRegion.invokeOutsideTap(imeWindow, touchRegion)
            if (!touchRegion.isEmpty) {
                val bounds = touchRegion.bounds
                region = region?.let { unionRects(it, bounds) } ?: Rect(bounds)
            }
        }
        val insets = members.imeInsetsAccess.read(displayContent)
        if (insets != null) {
            if (insets.showing) visible = true
            val frame = insets.frame as? Rect
            if (insets.showing && frame != null && !frame.isEmpty) {
                region = region?.let { unionRects(it, frame) } ?: Rect(frame)
            }
        }
        val imeTaskActive =
            task != null && (members.imeTaskBounds.get(task) as? Rect)?.isEmpty == false
        return ImeObservation(visible, region, imeTaskActive)
    }

    private fun unionRects(first: Rect, second: Rect): Rect = Rect(first).apply { union(second) }
}
