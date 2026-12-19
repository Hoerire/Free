// 合并自：OutsideTapClosePointerTracker、OutsideTapCloseRegionPlanner、OutsideTapCloseStripTap

package io.github.hoerire.free.hook

import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewConfiguration
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.config.OutsideTapCloseMode
import io.github.hoerire.free.gesture.OutsideTapGestureEngine
import io.github.hoerire.free.gesture.ScreenRect
import io.github.hoerire.free.logic.OutsideTapCloseModePolicy
import io.github.hoerire.free.logic.OutsideTapCloseReleasePolicy
import java.util.IdentityHashMap
import android.content.Context
import android.graphics.Rect
import android.graphics.Region
import android.graphics.RegionIterator
import android.view.View
import io.github.hoerire.free.logic.OutsideTapCloseRegionPolicy
import io.github.hoerire.free.logic.OutsideTapCloseBottomStrip
import io.github.hoerire.free.log.ModuleLog

/**
 * 窗外点击手势跟踪：接收宿主的全局指针事件，判定本次是否为「窗外点击」。
 *
 * 点击分类由 OutsideTapGestureEngine 完成，落点放行条件由 [OutsideTapCloseReleasePolicy] 决定；
 * 本类只读取事件与宿主状态，并返回「该关哪个任务」。
 * 返回非 null 表示「本次为窗外点击，需关闭该任务」；调用方会先放行原始事件，再对返回值执行关闭。
 */
internal class OutsideTapClosePointerTracker(
    private val members: OutsideTapCloseMembers,
    private val host: OutsideTapCloseHostAccess,
    private val ime: OutsideTapCloseImeGuard,
    private val state: OutsideTapCloseState,
    private val environmentActive: () -> Boolean,
) {
    /** 每个指针监听器的手势状态机，以监听器实例为键；整段处理都在该容器的锁内。 */
    private val engines = IdentityHashMap<Any, OutsideTapGestureEngine>()

    /** 处理一次指针事件；不关窗时返回 null。 */
    fun handleBeforePointer(
        listener: Any,
        event: MotionEvent,
        settings: ModuleSettingsSnapshot,
    ): Any? =
        synchronized(engines) {
            val engine = engines.getOrPut(listener) { OutsideTapGestureEngine() }
            val mode =
                OutsideTapCloseModePolicy.activeMode(
                    zoomInteractionActive = settings.zoomInteractionActive,
                    environmentActive = { environmentActive() },
                    configured = settings.outsideTapCloseMode,
                )
            engine.updateMode(mode)
            if (mode == OutsideTapCloseMode.Disabled) {
                null
            } else {
                stepGesture(engine, listener, event, mode)
            }
        }

    /** 异常兜底：中止该监听器上进行中的手势。 */
    fun interrupt(listener: Any) {
        synchronized(engines) { engines[listener]?.interrupt() }
    }

    fun interruptAll() {
        synchronized(engines) { engines.values.forEach(OutsideTapGestureEngine::interrupt) }
    }

    private fun stepGesture(
        engine: OutsideTapGestureEngine,
        listener: Any,
        event: MotionEvent,
        mode: OutsideTapCloseMode,
    ): Any? =
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN ->
                controllerOf(listener, engine)?.let { controller ->
                    beginOutsideTap(engine, controller, event, mode)
                }

            MotionEvent.ACTION_MOVE ->
                if (!engine.isTracking) {
                    null
                } else {
                    controllerOf(listener, engine)?.let { controller ->
                        updateOutsideTap(engine, controller, event)
                    }
                }

            MotionEvent.ACTION_UP ->
                if (!engine.isTracking) {
                    engine.interrupt()
                    null
                } else {
                    controllerOf(listener, engine)?.let { controller ->
                        finishOutsideTap(engine, controller, event)
                    }
                }

            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> {
                engine.interrupt()
                null
            }

            else -> null
        }

    /** 监听器的外部控制器；取不到就把手势状态清掉，避免跨事件残留。 */
    private fun controllerOf(listener: Any, engine: OutsideTapGestureEngine): Any? {
        val controller = members.listenerController.get(listener)
        if (controller == null) engine.interrupt()
        return controller
    }

    /** 只有单指、触摸屏、且落点确实在窗外时才开始跟踪。 */
    private fun beginOutsideTap(
        engine: OutsideTapGestureEngine,
        controller: Any,
        event: MotionEvent,
        mode: OutsideTapCloseMode,
    ): Any? {
        val acceptable =
            OutsideTapCloseReleasePolicy.pressTrackable(
                mode,
                canRespondEvent = { host.canRespondEvent(controller) },
                singleFinger = {
                    event.pointerCount == 1 && event.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER
                },
                fromTouchscreen = { event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN) },
            )
        if (!acceptable) {
            engine.interrupt()
            return null
        }
        val task =
            host.topZoomTask(controller)
                ?: run {
                    engine.interrupt()
                    return null
                }
        if (!host.isOrdinaryZoom(controller, task) || !releasePointEligible(controller, task, event)) {
            engine.interrupt()
            return null
        }
        // 未标记保护的小窗同样允许窗外关闭：防穿透靠触摸区扩展本身，
        // 与这里的标记无关，所以 captured 一律为 true。
        outsideTapDiag { "OUTSIDE_TAP_DOWN_protected_" + state.isProtected(task) }
        engine.begin(task, event.getPointerId(0), event.rawX, event.rawY, event.eventTime, true)
        return null
    }

    private fun updateOutsideTap(
        engine: OutsideTapGestureEngine,
        controller: Any,
        event: MotionEvent,
    ): Any? {
        val task = topOrdinaryZoomTask(controller, engine) ?: return null
        val slop = host.viewConfiguration(controller).scaledTouchSlop.toFloat()
        engine.move(
            task = task,
            pointerId = event.getPointerId(0),
            pointers = event.pointerCount,
            x = event.getRawX(0),
            y = event.getRawY(0),
            slop = slop,
        )
        return null
    }

    private fun finishOutsideTap(
        engine: OutsideTapGestureEngine,
        controller: Any,
        event: MotionEvent,
    ): Any? {
        if (event.pointerCount == 0) return interruptAndAbort(engine)
        val task = topOrdinaryZoomTask(controller, engine) ?: return null
        // 抬手时按当前状态重新核对一次：按下之后键盘可能刚弹出/收起，小窗可能正被
        // 输入法避让挪动，菜单也可能刚展开；按下那一刻的资格不能代表整段手势。
        if (!releasePointEligible(controller, task, event)) {
            outsideTapDiag { "OUTSIDE_TAP_UP_REJECTED" }
            engine.interrupt()
            return null
        }
        val config = host.viewConfiguration(controller)
        val index = event.actionIndex
        // 参数顺序：task, pointerId, x, y, eventTime, 长按阈值, touchSlop, 双击窗口, 双击容差。
        val shouldClose =
            engine.finish(
                task,
                event.getPointerId(index),
                event.getRawX(index),
                event.getRawY(index),
                event.eventTime,
                ViewConfiguration.getLongPressTimeout().toLong(),
                config.scaledTouchSlop.toFloat(),
                ViewConfiguration.getDoubleTapTimeout().toLong(),
                config.scaledDoubleTapSlop.toFloat(),
            )
        return if (shouldClose) task else null
    }

    /** 顶层窗口；它不是普通小窗时中止手势并返回 null。 */
    private fun topOrdinaryZoomTask(controller: Any, engine: OutsideTapGestureEngine): Any? {
        val task = host.topZoomTask(controller)?.takeIf { host.isOrdinaryZoom(controller, it) }
        if (task == null) engine.interrupt()
        return task
    }

    private fun interruptAndAbort(engine: OutsideTapGestureEngine): Any? {
        engine.interrupt()
        return null
    }

    /**
     * 落点本身是否属于「窗外」。
     * 每次核对都会读取一遍宿主状态并更新输入法过渡闸门；条件与顺序由放行规则固定。
     */
    private fun releasePointEligible(controller: Any, task: Any, event: MotionEvent): Boolean {
        val x = event.rawX.toInt()
        val y = event.rawY.toInt()
        return OutsideTapCloseReleasePolicy.pointOutside(x, y, ReleaseReads(controller, task, x, y))
    }

    /** 一次落点核对用到的宿主读取；显示内容在轮到时读出，并由放行规则回传给后续依赖它的读取。 */
    private inner class ReleaseReads(
        private val controller: Any,
        private val task: Any,
        private val x: Int,
        private val y: Int,
    ) : OutsideTapCloseReleasePolicy.Reads {
        override fun statusBarHeight(): Int? = host.statusBarHeight(controller)

        override fun displayContent(): Any? = host.displayContentOf(task)

        override fun ignoreExpandRegion(displayContent: Any): Boolean =
            host.ignoresExpandRegion(controller, displayContent)

        override fun menuShowing(): Boolean = host.menuShowing(controller)

        override fun imeBlocks(displayContent: Any): Boolean =
            ime.blocksPoint(displayContent, task, x, y)

        override fun insideTapExcluded(displayContent: Any): Boolean =
            host.tapExcludedRegion(controller, displayContent)?.contains(x, y) == true

        override fun insideOtherTouchableRegion(): Boolean = host.hitsTouchableRegion(controller, x, y)

        override fun visibleBounds(): ScreenRect? =
            host.visibleTaskBounds(controller, task)?.toScreenRect()
    }
}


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


/**
 * 底部横条点击：处理 FlexibleCaptionView 的触摸分发，识别「点小窗底部横条」并触发关闭。
 *
 * 只在档位为底部横条、窗口为普通小窗时跟踪按下状态。点击是否成立由
 * [OutsideTapCloseBottomStrip] 判定；上滑（变迷你窗）与长按必须放行，否则会拦截宿主自身的横条手势。
 */
internal class OutsideTapCloseStripTap(
    private val members: OutsideTapCloseMembers,
    private val host: OutsideTapCloseHostAccess,
    private val environmentActive: () -> Boolean,
    private val closer: OutsideTapCloseWindowCloser,
) {
    /** 底部横条的按下状态，只在 caption 的触摸分发里维护。 */
    private var stripTask: Any? = null
    private var stripDownX = 0f
    private var stripDownY = 0f
    private var stripDownAt = 0L

    fun handleCaptionTouch(caption: Any, event: MotionEvent) {
        val settings = outsideTapSettings() ?: return
        val mode =
            OutsideTapCloseModePolicy.activeMode(
                zoomInteractionActive = settings.zoomInteractionActive,
                environmentActive = { environmentActive() },
                configured = settings.outsideTapCloseMode,
            )
        if (mode != OutsideTapCloseMode.BottomTap) {
            stripTask = null
            return
        }
        val task = members.captionTask.get(caption) ?: return
        val controller = members.captionController.get(caption) ?: return
        if (!host.isOrdinaryZoom(controller, task)) {
            stripTask = null
            return
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> recordStripPress(task, event)
            MotionEvent.ACTION_UP -> finishStripPress(controller, task, caption, event)
            MotionEvent.ACTION_CANCEL -> stripTask = null
        }
    }

    private fun recordStripPress(task: Any, event: MotionEvent) {
        stripTask = task
        stripDownX = event.rawX
        stripDownY = event.rawY
        stripDownAt = event.eventTime
    }

    /** 抬手时按在同一个窗口的横条上、时长与位移都符合点击，才投递一次关闭。 */
    private fun finishStripPress(controller: Any, task: Any, caption: Any, event: MotionEvent) {
        val pressed = stripTask
        stripTask = null
        val tapped =
            OutsideTapCloseBottomStrip.isTap(
                sameWindow = pressed === task,
                heldMs = event.eventTime - stripDownAt,
                downX = stripDownX,
                downY = stripDownY,
                upX = event.rawX,
                upY = event.rawY,
                window = { host.visibleTaskBounds(controller, task)?.toScreenRect() },
                density = { host.densityOf(controller) },
            )
        if (!tapped) return
        ModuleLog.info("BOTTOM_CLOSE_TAP")
        closer.postClose(controller, task, caption)
    }
}
