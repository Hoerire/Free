package io.github.hoerire.free.hook

import android.content.Context
import android.graphics.Rect
import android.graphics.Region
import android.graphics.RegionIterator
import android.view.View
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.logic.OutsideTapCloseModePolicy
import io.github.hoerire.free.logic.OutsideTapCloseRegionPolicy

/**
 * 触摸区规划：决定是否把窗外区域并入 caption 的触摸区，并维护保护标记。
 *
 * 放行闸门与坐标换算在 [OutsideTapCloseRegionPolicy]；本类只读取宿主状态、执行区域运算。
 * 改写触摸区是为了把「窗口之外、显示区之内的区域」并进触摸区，这样点在窗外的事件也会先送到
 * 标题输入层，模块才有机会判定要不要关窗。
 */
internal class OutsideTapCloseRegionPlanner(
    private val members: OutsideTapCloseMembers,
    private val host: OutsideTapCloseHostAccess,
    private val ime: OutsideTapCloseImeGuard,
    private val state: OutsideTapCloseState,
    private val environmentActive: () -> Boolean,
    private val onFailure: (String, Throwable) -> Unit,
) {
    /**
     * 计算本次要写回宿主的触摸区。
     *
     * 返回值里的 region 已经包含原触摸区与「窗外区域」的并集；返回 null 表示这次不改写。
     */
    fun planRegion(
        caption: Any,
        incoming: Region,
        settings: ModuleSettingsSnapshot,
    ): OutsideTapCloseTouchPlan? {
        state.rememberCaption(caption)
        val mode =
            OutsideTapCloseModePolicy.activeMode(
                zoomInteractionActive = settings.zoomInteractionActive,
                environmentActive = { environmentActive() },
                configured = settings.outsideTapCloseMode,
            )
        val verdict = OutsideTapCloseRegionPolicy.evaluate(mode, readsFor(caption))
        return when (verdict) {
            is OutsideTapCloseRegionPolicy.Verdict.Skip -> {
                if (verdict.reason == OutsideTapCloseRegionPolicy.Reason.SCALE_MISMATCH) {
                    outsideTapDiag { "REGION_SCALE_MISMATCH_" + verdict.detail }
                }
                abandon(caption, verdict.reason)
            }

            is OutsideTapCloseRegionPolicy.Verdict.Expand ->
                compose(caption, incoming, verdict.window)
        }
    }

    /** 闸门所需的宿主读取；调用时机与顺序由 [OutsideTapCloseRegionPolicy.evaluate] 决定。 */
    private fun readsFor(caption: Any) =
        OutsideTapCloseRegionPolicy.Reads(
            task = { host.captionTask(caption) },
            controller = { host.captionController(caption) },
            isOrdinaryZoom = { task, controller -> host.isOrdinaryZoom(controller, task) },
            menuShowing = { controller -> host.menuShowing(controller) },
            displayContent = { task -> host.displayContentOf(task) },
            ignoreExpandRegion = { controller, displayContent ->
                host.ignoresExpandRegion(controller, displayContent)
            },
            captionSize = {
                (caption as? View)?.let { view ->
                    OutsideTapCloseRegionPolicy.CaptionSize(view.width, view.height)
                }
            },
            visibleBounds = { controller, task ->
                host.visibleTaskBounds(controller, task)?.toScreenRect()
            },
            displayBounds = { displayContent ->
                host.displayBoundsOf(displayContent)?.toScreenRect()
            },
        )

    /**
     * 拼出窗外区域并换算回 caption 坐标系。
     *
     * 状态栏、宿主排除区、输入法区域与其它小窗要从窗外区域里挖掉：
     * 这些区域仍须走宿主原有的输入通道，不能并入标题输入层。
     */
    private fun compose(
        caption: Any,
        incoming: Region,
        window: OutsideTapCloseRegionPolicy.Window,
    ): OutsideTapCloseTouchPlan? {
        val visible = window.visible.toRect()
        val display = window.display.toRect()
        val outside = Region(display)
        outside.op(visible, Region.Op.DIFFERENCE)
        host.siblingBounds(window.controller).forEach { sibling ->
            outside.op(sibling, Region.Op.DIFFERENCE)
        }
        val context = host.contextOf(window.controller) ?: return abandon(caption)
        excludeStatusBar(outside, display, context)
        excludeTapExcludedRegion(outside, window.controller, window.displayContent)
        ime.subtractFrom(outside, window.displayContent, window.task)
        if (outside.isEmpty) return abandon(caption, OutsideTapCloseRegionPolicy.Reason.OUTSIDE_EMPTY)

        val local = toCaptionSpace(outside, visible, window.scaleX, window.scaleY)
        if (local.isEmpty) {
            return abandon(caption, OutsideTapCloseRegionPolicy.Reason.LOCAL_OUTSIDE_EMPTY)
        }
        val combined = Region(incoming)
        combined.op(local, Region.Op.UNION)
        outsideTapDiag { "REGION_OK" }
        return OutsideTapCloseTouchPlan(window.task, combined)
    }

    /** 放弃这次保护：清掉任务标记，并留下放弃原因（仅诊断模式）。 */
    private fun abandon(
        caption: Any,
        reason: OutsideTapCloseRegionPolicy.Reason? = null,
    ): OutsideTapCloseTouchPlan? {
        if (reason != null) outsideTapDiag { "REGION_FAIL_" + reason.name }
        val task = host.captionTask(caption)
        if (task != null) {
            state.unprotect(task)
        }
        return null
    }

    /** 异常兜底：只清标记，不写原因。 */
    fun dropProtection(caption: Any) {
        abandon(caption)
    }

    /** 触摸区已成功写回：记下这个任务处于保护态。 */
    fun confirmProtected(caption: Any, task: Any) {
        state.rememberCaption(caption)
        state.protect(task)
    }

    /** 记录宿主这次传进来的原始触摸区，后续刷新时用它重新触发计算。 */
    fun rememberIncoming(caption: Any, region: Region) {
        state.rememberRegion(caption, region)
    }

    /**
     * 窗口尺寸稳定后重新触发一次触摸区计算。
     *
     * 通知中心、通知横幅、控制中心拉起的小窗，首次更新触摸区时窗口还没缩到小窗尺寸，
     * 窗外区域为空、不会产生保护标记，点击窗外就会穿透到下层应用；窗口尺寸稳定后补算一次，
     * 把窗外区域补上。
     */
    fun refreshCaptionRegion(controller: Any, task: Any) {
        if (state.isProtected(task)) {
            outsideTapDiag { "REFRESH_SKIP_protected" }
            return
        }
        val caption = captionForTask(task) ?: captionViewFallback(controller, task)
        outsideTapDiag { "REFRESH_caption_" + (if (caption != null) "ok" else "null") }
        if (caption == null) return
        recallRegion(caption)
        outsideTapDiag { "REFRESH_after_protected_" + state.isProtected(task) }
    }

    /** 配置变化后重算 caption 的触摸区；失败时撤销保护标记并上报。 */
    fun refreshAfterChange(caption: Any) {
        try {
            members.refreshTouchRegion.invokeOutsideTap(caption)
        } catch (caught: ReflectiveOperationException) {
            dropProtection(caption)
            onFailure("OUTSIDE_TAP_REGION_REFRESH_REFLECTION_FAILED", caught)
        } catch (caught: RuntimeException) {
            dropProtection(caption)
            onFailure("OUTSIDE_TAP_REGION_REFRESH_FAILED", caught)
        }
    }

    /** getFlexibleCaptionView 需要一个 tag 参数，实际常返回 null；两种参数都试一次。 */
    private fun captionViewFallback(controller: Any, task: Any): Any? =
        runCatching { members.flexibleCaptionView.invokeOutsideTap(controller, task, null) }.getOrNull()
            ?: runCatching { members.flexibleCaptionView.invokeOutsideTap(controller, task, "") }.getOrNull()

    /** 按任务反查已记录的 caption。 */
    private fun captionForTask(task: Any): Any? =
        state.captionForTask(task) { caption -> host.captionTask(caption) }

    /**
     * 重新触发一次 caption 的触摸区计算：宿主会再次回调模块侧的写入点，由模块重新并入窗外区域。
     * 没有记录过原始触摸区时无从重算。
     */
    private fun recallRegion(caption: Any) {
        val saved = state.recordedRegion(caption)
        outsideTapDiag { "REFRESH_region_" + (if (saved == null) "null" else "ok") }
        if (saved == null) return
        runCatching { members.refreshTouchRegion.invokeOutsideTap(caption) }
            .onFailure { failure -> onFailure("OUTSIDE_TAP_REFRESH_FAILED", failure) }
    }

    private fun excludeStatusBar(region: Region, display: Rect, context: Context) {
        val exclusion =
            OutsideTapCloseRegionPolicy.statusBarExclusion(
                display.toScreenRect(),
                host.statusBarHeight(context),
            )
        if (exclusion != null) region.op(exclusion.toRect(), Region.Op.DIFFERENCE)
    }

    private fun excludeTapExcludedRegion(region: Region, controller: Any, displayContent: Any) {
        val excluded = host.tapExcludedRegion(controller, displayContent) ?: return
        if (excluded.isEmpty) return
        region.op(excluded, Region.Op.DIFFERENCE)
    }

    /**
     * 把屏幕坐标的「窗外区域」映射回 caption 自己的坐标系。
     * 逐个矩形格子换算后取并集；取整规则见 [OutsideTapCloseRegionPolicy.toCaptionSpace]。
     */
    private fun toCaptionSpace(
        source: Region,
        visible: Rect,
        scaleX: Float,
        scaleY: Float,
    ): Region {
        val mapped = Region()
        val cells = RegionIterator(source)
        val cell = Rect()
        val frame = visible.toScreenRect()
        while (cells.next(cell)) {
            val local =
                OutsideTapCloseRegionPolicy.toCaptionSpace(
                    cell.toScreenRect(),
                    frame,
                    scaleX,
                    scaleY,
                )
            if (local != null) mapped.op(local.toRect(), Region.Op.UNION)
        }
        return mapped
    }
}
