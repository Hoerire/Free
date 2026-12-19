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
