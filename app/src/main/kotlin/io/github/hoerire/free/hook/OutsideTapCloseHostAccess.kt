package io.github.hoerire.free.hook

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Rect
import android.graphics.Region
import android.view.ViewConfiguration
import io.github.hoerire.free.gesture.ScreenRect
import io.github.hoerire.free.logic.OutsideTapCloseRegionPolicy
import io.github.hoerire.free.log.ModuleLog

/** 诊断日志的固定标签：与宿主日志混排时靠它过滤。 */
private const val DIAG_TAG = "FFOUT"

/** 普通小窗在宿主里的柔性状态值；其余状态由宿主自己管。 */
private const val ORDINARY_ZOOM_STATE = 1

/** 排障日志：诊断模式关闭时，连字符串拼接一起跳过。 */
internal fun outsideTapDiag(message: () -> String) {
    ModuleLog.debug(DIAG_TAG, message)
}

/** 屏幕坐标矩形在宿主类型与纯逻辑类型之间转换；两者都按左闭右开表达，转换不改变数值。 */
internal fun Rect.toScreenRect(): ScreenRect = ScreenRect(left, top, right, bottom)

internal fun ScreenRect.toRect(): Rect = Rect(left, top, right, bottom)

/**
 * 宿主状态读取：只通过反射取值并归一结果，不做判断。
 *
 * 取不到值时返回 null 或否定值（false、空列表），是否降级由调用方决定。
 * 宿主返回的对象一律不修改：参与区域运算的窗口可见边界取副本，其余边界先转换为纯逻辑类型。
 */
internal class OutsideTapCloseHostAccess(private val members: OutsideTapCloseMembers) {

    /** caption 所属的任务；caption 未关联任务时为 null。 */
    fun captionTask(caption: Any): Any? = members.captionTask.get(caption)

    /** caption 所属的小窗控制器；未关联时为 null。 */
    fun captionController(caption: Any): Any? = members.captionController.get(caption)

    /** 小窗控制器持有的上下文；取不到时为 null。 */
    fun contextOf(controller: Any): Context? = members.controllerContext.get(controller) as? Context

    /** 显示密度；上下文不可用时按 1 处理。 */
    fun densityOf(controller: Any): Float =
        contextOf(controller)?.resources?.displayMetrics?.density ?: 1f

    /**
     * 窗口是否为普通小窗：只有柔性状态为 [ORDINARY_ZOOM_STATE] 的窗口参与关闭小窗，
     * 游戏助手自己管理的窗口不在其列。
     */
    fun isOrdinaryZoom(controller: Any, task: Any): Boolean =
        members.taskFlexibleState.invokeOutsideTap(controller, task, ORDINARY_ZOOM_STATE) == true

    /** 小窗菜单是否正在显示。 */
    fun menuShowing(controller: Any): Boolean =
        members.menuShowing.invokeOutsideTap(controller) == true

    /** 宿主是否声明当前忽略触摸区扩展。 */
    fun ignoresExpandRegion(controller: Any, displayContent: Any): Boolean =
        members.ignoreExpandRegion.invokeOutsideTap(controller, displayContent) == true

    /** 宿主当前是否响应小窗的输入事件。 */
    fun canRespondEvent(controller: Any): Boolean =
        members.canRespondEvent.invokeOutsideTap(controller) == true

    /** 顶层小窗任务；没有小窗时为 null。 */
    fun topZoomTask(controller: Any): Any? =
        members.topZoomTask.invokeOutsideTap(controller)

    /** 任务所在的显示内容；任务未挂到显示上时为 null。 */
    fun displayContentOf(task: Any): Any? =
        members.taskDisplayContent.invokeOutsideTap(task)

    /** 显示内容的边界；取不到时为 null。 */
    fun displayBoundsOf(displayContent: Any): Rect? =
        members.displayBounds.invokeOutsideTap(displayContent) as? Rect

    /** 宿主划出的点击排除区；没有时为 null。 */
    fun tapExcludedRegion(controller: Any, displayContent: Any): Region? =
        members.tapExcludeRegion.invokeOutsideTap(controller, displayContent, null) as? Region

    /** 落点是否落在任意一个可点击的小窗区域内。 */
    fun hitsTouchableRegion(controller: Any, x: Int, y: Int): Boolean =
        members.touchableRegionHit.invokeOutsideTap(controller, x, y) == true

    /**
     * 窗口可见边界的副本：输入法避让后的边界非空时优先采用，否则取普通可见边界。
     * 输入法避让会平移、裁短小窗，普通可见边界不能代表避让状态。
     */
    fun visibleTaskBounds(controller: Any, task: Any): Rect? {
        val imeAdjusted = (members.imeTaskBounds.get(task) as? Rect)?.let(::Rect)?.toScreenRect()
        val visible =
            OutsideTapCloseRegionPolicy.visibleBounds(imeAdjusted) {
                (members.visibleTaskBoundsGetter.invokeOutsideTap(controller, task) as? Rect)
                    ?.let(::Rect)
                    ?.toScreenRect()
            }
        return visible?.toRect()
    }

    /** 所有浮动窗口的可见边界（空边界已剔除），用于把它们从「窗外区域」里挖掉。 */
    fun siblingBounds(controller: Any): List<Rect> {
        val raw = members.flexibleTasks.get(controller) ?: return emptyList()
        val snapshot =
            synchronized(raw) {
                (raw as? Iterable<*>)?.filterNotNull()?.toList().orEmpty()
            }
        return snapshot.mapNotNull { sibling ->
            visibleTaskBounds(controller, sibling)?.takeUnless { it.isEmpty }
        }
    }

    /** 小窗控制器的触摸阈值配置；上下文不可用时抛出 IllegalStateException。 */
    fun viewConfiguration(controller: Any): ViewConfiguration {
        val context = contextOf(controller)
        checkNotNull(context) { "Flexible task context unavailable" }
        return ViewConfiguration.get(context)
    }

    /** 小窗控制器的状态栏高度；上下文不可用时为 null。 */
    fun statusBarHeight(controller: Any): Int? {
        val context = contextOf(controller) ?: return null
        return statusBarHeight(context)
    }

    /**
     * 状态栏高度；宿主未提供该尺寸资源时为 0。
     * 读取发生在宿主的输入回调里，没有附着的 View，只能读取宿主的状态栏尺寸资源作为顶部排除区。
     */
    @SuppressLint("InternalInsetResource", "DiscouragedApi")
    fun statusBarHeight(host: Context): Int {
        val id = host.resources.getIdentifier("status_bar_height", "dimen", "android")
        if (id == 0) return 0
        return host.resources.getDimensionPixelSize(id)
    }
}
