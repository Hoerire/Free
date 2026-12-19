package io.github.hoerire.free.hook

import android.graphics.Region
import java.util.WeakHashMap

/**
 * 关闭小窗的运行时状态：已知的 caption、受保护的任务与记录的原始触摸区。
 *
 * 容器一律用弱引用：caption 与任务对象由宿主管理生命周期，强引用会让已销毁的窗口对象
 * 随模块长期驻留。状态可能在输入线程与主线程上被访问，每个容器用自身的锁保护。
 */
internal class OutsideTapCloseState {

    /** 已知的 caption；配置变化时逐个重算触摸区。 */
    private val captions = WeakHashMap<Any, Unit>()

    /** 触摸区已并入窗外区域的任务。 */
    private val protectedTasks = WeakHashMap<Any, Unit>()

    /** 每个 caption 最近一次由宿主传入的原始触摸区；刷新时用它重新触发计算。 */
    private val captionRegions = WeakHashMap<Any, Region>()

    fun rememberCaption(caption: Any) {
        synchronized(captions) { captions[caption] = Unit }
    }

    fun captionSnapshot(): List<Any> = synchronized(captions) { captions.keys.toList() }

    fun isProtected(task: Any): Boolean =
        synchronized(protectedTasks) { protectedTasks.containsKey(task) }

    fun protect(task: Any) {
        synchronized(protectedTasks) { protectedTasks[task] = Unit }
    }

    fun unprotect(task: Any) {
        synchronized(protectedTasks) { protectedTasks.remove(task) }
    }

    fun clearProtection() {
        synchronized(protectedTasks) { protectedTasks.clear() }
    }

    /** 记录宿主这次传入的原始触摸区（副本）。 */
    fun rememberRegion(caption: Any, region: Region) {
        synchronized(captionRegions) { captionRegions[caption] = Region(region) }
    }

    /** 已记录的原始触摸区副本；未记录时为 null。 */
    fun recordedRegion(caption: Any): Region? =
        synchronized(captionRegions) { captionRegions[caption]?.let(::Region) }

    /**
     * 按任务反查已记录的 caption；没有对应记录时为 null。
     *
     * 先在锁内取出 caption 快照，再在锁外逐个读取任务。
     */
    fun captionForTask(task: Any, taskOfCaption: (Any) -> Any?): Any? {
        val known = synchronized(captionRegions) { captionRegions.keys.toList() }
        return known.firstOrNull { caption -> taskOfCaption(caption) === task }
    }
}
