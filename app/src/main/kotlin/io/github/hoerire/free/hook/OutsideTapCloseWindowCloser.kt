package io.github.hoerire.free.hook

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import io.github.hoerire.free.config.OutsideTapCloseMode
import io.github.hoerire.free.logic.OutsideTapCloseModePolicy
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.runtime.OemClasses

/** 同一次点击里重复触发关闭的抑制窗口。 */
internal const val OUTSIDE_TAP_CLOSE_REPEAT_WINDOW_MS = 400L

/** 提交关闭后多久复核；略长于一次退场动画即可。 */
private const val CLOSE_RECHECK_DELAY_MS = 500L

/**
 * 关窗动作：按宿主自己的链路关闭普通小窗，并复核退出是否生效。
 *
 * 关闭步骤：
 * 1. 去重：同一窗口短时间内只关一次；
 * 2. 先让「轻量打开」状态结清；
 * 3. 构造 ExitFlexibleTaskToBackStrategy(true) 并标注来源，否则会落到强制动画分支；
 * 4. 用同一个退场入口真正退出窗口；
 * 5. 失败时退回 View 层点宿主自己的关闭按钮，再失败就合成一次点击。
 *
 * 缺了 2、3 两步直接调 WMS，窗口状态会和宿主记的不一致，反复关闭会拖垮 system_server。
 */
internal class OutsideTapCloseWindowCloser(
    private val members: OutsideTapCloseMembers,
    private val host: OutsideTapCloseHostAccess,
    private val state: OutsideTapCloseState,
    private val environmentActive: () -> Boolean,
) {
    /** 关窗由输入线程触发，必须回主线程执行，否则会和窗口退出流程抢锁。 */
    private val mainHandler = Handler(Looper.getMainLooper())

    /** 同一窗口短时间内的重复关闭抑制。 */
    private var lastCloseAt = 0L

    /** 把关闭投递到主线程；供输入回调上的调用方使用，失败不向输入回调抛出。 */
    fun postClose(controller: Any, task: Any, caption: Any?) {
        mainHandler.post { runCatching { closeZoomWindow(controller, task, caption) } }
    }

    /** 窗外点击确认后走的关闭入口；调用方已做过去抖。 */
    fun handleOutsideTapClose(listener: Any, task: Any) {
        if (!environmentActive()) return
        val controller = members.listenerController.get(listener) ?: return
        closeZoomWindow(controller, task, captionForTask(task))
    }

    /** 关闭小窗；前置条件在执行时逐项复核，任一不满足即放弃。 */
    fun closeZoomWindow(controller: Any, task: Any, caption: Any?) {
        // 关闭可能经主线程异步执行：按当前快照复核总闸与环境，任一关闭则放弃。
        val settings = outsideTapSettings() ?: return
        val mode =
            OutsideTapCloseModePolicy.activeMode(
                zoomInteractionActive = settings.zoomInteractionActive,
                environmentActive = { environmentActive() },
                configured = settings.outsideTapCloseMode,
            )
        if (mode == OutsideTapCloseMode.Disabled) return
        if (host.topZoomTask(controller) !== task) return
        if (!host.isOrdinaryZoom(controller, task)) return
        val timestamp = SystemClock.uptimeMillis()
        if (timestamp - lastCloseAt < OUTSIDE_TAP_CLOSE_REPEAT_WINDOW_MS) return
        lastCloseAt = timestamp
        // 关闭是用户的明确意图：先让贴边挂机放开这个任务，否则只会暂停、窗口不消失。
        val taskId = taskIdViaAccessor(task)
        TaskCloseGuard.begin(taskId)
        val throughStrategy = exitThroughStrategy(controller, task, caption)
        ModuleLog.info("BOTTOM_CLOSE_STRATEGY_" + throughStrategy)
        if (throughStrategy) {
            verifyCloseLater(controller, task, caption, taskId)
        } else {
            closeViaCaptionView(caption)
        }
    }

    /** 按任务反查已记录的 caption，用于 View 层回退；查不到时为 null。 */
    private fun captionForTask(task: Any): Any? =
        state.captionForTask(task) { caption -> host.captionTask(caption) }

    /** 走宿主原生退场链路；任一步拿不到就返回 false，交给 View 层兜底。 */
    private fun exitThroughStrategy(controller: Any, task: Any, caption: Any?): Boolean =
        runCatching {
            if (caption != null) settleLightOpen(controller, caption)
            val strategy = buildBackExitStrategy(controller, task) ?: return@runCatching false
            callNativeExit(controller, strategy)
            true
        }.getOrDefault(false)

    /** 让「轻量打开」状态先结清。 */
    private fun settleLightOpen(controller: Any, caption: Any) {
        val settle =
            controller.javaClass.methods.firstOrNull {
                it.name == "handleCloseEventForLightOpenIfNeed" && it.parameterCount == 1
            } ?: return
        settle.apply { isAccessible = true }
        runCatching { settle.invoke(controller, caption) }
    }

    /** 构造 ToBack 退场策略并标注来源（1）；拿不到构造函数时返回 null。 */
    private fun buildBackExitStrategy(controller: Any, task: Any): Any? {
        val loader = controller.javaClass.classLoader
        val strategyClass =
            Class.forName(OemClasses.EXIT_FLEXIBLE_TASK_TO_BACK_STRATEGY, false, loader)
        val constructor =
            strategyClass.declaredConstructors.firstOrNull { candidate ->
                candidate.parameterTypes.size == 2 &&
                    candidate.parameterTypes[1] == Boolean::class.javaPrimitiveType
            } ?: return null
        constructor.apply { isAccessible = true }
        val strategy = constructor.newInstance(task, true)
        strategyClass.methods
            .firstOrNull { it.name == "setSourceFrom" && it.parameterTypes.size == 1 }
            ?.let { setter ->
                setter.apply { isAccessible = true }
                runCatching { setter.invoke(strategy, 1) }
            }
        return strategy
    }

    /** 真正退出窗口：走同一个 innerLocked 入口，参数是策略对象。 */
    private fun callNativeExit(controller: Any, strategy: Any) {
        val baseClass =
            Class.forName(
                OemClasses.ABS_FLEXIBLE_TASK_EXIT_STRATEGY,
                false,
                controller.javaClass.classLoader,
            )
        val inner = controller.javaClass.getMethod("exitFlexibleTaskWindowInnerLocked", baseClass)
        inner.apply { isAccessible = true }
        inner.invoke(controller, strategy)
    }

    /**
     * 复核：从贴边浮标还原、刚转过方向的任务，偶尔会使本次退出被宿主丢弃，
     * 窗口停在原地（表现为「点了横条没反应」）。等退场动画走完再看一眼，
     * 还是同一个顶层普通小窗就退回 View 层点一次关闭按钮。
     */
    private fun verifyCloseLater(controller: Any, task: Any, caption: Any?, taskId: Int) {
        mainHandler.postDelayed(
            {
                runCatching {
                    if (TaskCloseGuard.active(taskId) &&
                        host.topZoomTask(controller) === task &&
                        host.isOrdinaryZoom(controller, task)
                    ) {
                        ModuleLog.warn("BOTTOM_CLOSE_STUCK_task" + taskId, null)
                        closeViaCaptionView(caption)
                    }
                }
            },
            CLOSE_RECHECK_DELAY_MS,
        )
    }

    /**
     * 回退到 View 层关闭：点宿主自己的关闭按钮。
     *
     * 这条路完全不碰 WMS，最安全；performClick 无效时再合成一次 DOWN/UP。
     */
    private fun closeViaCaptionView(caption: Any?) {
        val closeAnchor = captionCloseAnchor(caption) ?: return
        val clicked = runCatching { closeAnchor.performClick() }.getOrDefault(false)
        ModuleLog.info("BOTTOM_CLOSE_PERFORM_CLICK_" + clicked)
        if (clicked) return
        runCatching { sendSyntheticClick(closeAnchor) }
            .onFailure { failure -> ModuleLog.warn("BOTTOM_CLOSE_CLICK_FAILED", failure) }
    }

    /** caption 上的关闭按钮；只查本类声明，不做继承链回退。 */
    private fun captionCloseAnchor(caption: Any?): View? {
        val holder = caption ?: return null
        return runCatching {
            holder.javaClass.getDeclaredField("mCloseView").apply { isAccessible = true }.get(holder) as? View
        }.getOrNull()
    }

    private fun sendSyntheticClick(anchor: View) {
        val location = IntArray(2)
        anchor.getLocationInWindow(location)
        val centerX = location[0] + anchor.width / 2f
        val centerY = location[1] + anchor.height / 2f
        val timestamp = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(timestamp, timestamp, MotionEvent.ACTION_DOWN, centerX, centerY, 0)
        val up = MotionEvent.obtain(timestamp, timestamp + 40, MotionEvent.ACTION_UP, centerX, centerY, 0)
        anchor.dispatchTouchEvent(down)
        anchor.dispatchTouchEvent(up)
        down.recycle()
        up.recycle()
        ModuleLog.info("BOTTOM_CLOSE_SYNTHETIC_CLICK")
    }

    /** Task.getTaskId()：底部横条关闭这条链路只用公开访问器取任务号；取不到为 -1。 */
    private fun taskIdViaAccessor(task: Any): Int =
        runCatching {
            task.javaClass.methods
                .firstOrNull { it.name == "getTaskId" && it.parameterCount == 0 }
                ?.apply { isAccessible = true }
                ?.invoke(task) as? Int
        }.getOrNull() ?: -1
}
