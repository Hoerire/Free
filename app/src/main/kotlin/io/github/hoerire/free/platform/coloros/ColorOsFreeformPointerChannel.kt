package io.github.hoerire.free.platform.coloros

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.util.Log
import android.view.Display
import android.view.MotionEvent
import io.github.hoerire.free.gesture.PointerStreamGate
import java.lang.reflect.Proxy
import io.github.hoerire.free.runtime.OemReflection
/**
 * 输入通道：system_server 输入监视器与 WMS 指针监听的注册、注销，以及角区指针流的排队。
 *
 * 监视器线程只做入队，事件在主线程逐个处理；MOVE 事件只保留最新的一帧。
 * 输入通道重新注册后代次递增，旧代次的排队事件一律丢弃。
 *
 * @param windowManagerService 宿主的 WindowManagerService；WMS 监听的注册与注销需要它。
 * @param onMonitorEvent 输入监视器收到的一帧指针事件；返回这一帧是否抢流。
 * @param onWindowPointerEvent WMS 指针监听收到的一帧事件；监听只观察，不抢流。
 * @param onQueuedEvent 主线程处理一条排队事件。
 */
internal class ColorOsFreeformPointerChannel(
    private val context: Context,
    private val loader: ClassLoader,
    private val handler: Handler,
    private val logger: (priority: Int, code: String, throwable: Throwable?) -> Unit,
    private val debug: (String) -> Unit,
    private val windowManagerService: () -> Any,
    private val onMonitorEvent: (event: MotionEvent, generation: Long) -> Boolean,
    private val onWindowPointerEvent: (event: MotionEvent, generation: Long) -> Unit,
    private val onQueuedEvent: (event: QueuedPointerEvent) -> Unit,
) {
    private var pointerListener: Any? = null

    private var gestureMonitor: SystemServerGestureMonitor? = null

    @Volatile
    internal var pointerRegistered = false

    @Volatile
    internal var pointerGeneration = 0L

    private val pointerQueueLock = Any()

    private val pointerStreamGate = PointerStreamGate()

    private var pendingMove: QueuedPointerEvent? = null

    private var movePosted = false

    internal fun registerPointerListener() {
        if (pointerRegistered) return
        val generation = pointerGeneration
        // 抢流（system_server InputMonitor）**只在 ColorOS 17+ 启用**：
        // 该路径在 Android 16 / ColorOS 16（API 36）上会导致系统界面崩溃，
        // 而 16 的原厂输入分发不需要这层抢流补偿。旧代一律走 WMS 旁观者，
        // 与已发布版本行为一致（代价是旧代的左滑穿透问题依然存在：
        // 宁可保留该问题也不能让 16 用户的系统界面崩）。
        //
        // ColorOS 17 的 SystemUI 侧 monitor 通道收不到事件（CORNER_TRACK 恒为 0），
        // 抢流环节缺失会让触发范围内的左滑穿透到下层应用。
        // 改用 system_server 内建 monitor（收到全部事件副本、不消费）后，
        // 在首个有效 MOVE（6px 阈值）调 pilferPointers 抢流，穿透消失。
        if (RomFlavor.isColorOs17OrNewer && startSystemGestureMonitor(generation)) return
        // 退路：WMS 指针监听（只观察，不抢流）。菜单能用，但左滑会穿透到下层应用。
        registerWindowPointerListener(generation)
    }

    /** 建 system_server 侧 monitor；失败返回 false，调用方回退到 WMS 旁观者。 */
    internal fun startSystemGestureMonitor(generation: Long): Boolean {
        val monitor = SystemServerGestureMonitor(
            context = context,
            onEvent = { event -> onMonitorEvent(event, generation) },
            logger = { priority, code, throwable -> logger(priority, code, throwable) },
        )
        if (!monitor.start(MONITOR_NAME)) return false
        gestureMonitor = monitor
        pointerRegistered = true
        debug("SYSTEM_GESTURE_MONITOR_ACTIVE")
        return true
    }

    /** monitor 建不起来时的退路：WMS 指针监听（只观察，不抢流）。 */
    private fun registerWindowPointerListener(generation: Long) {
        try {
            // 系统指针监听仅有隐藏接口；注册失败由本方法回退，不影响系统输入。
            @SuppressLint("PrivateApi")
            val listenerInterface =
                Class.forName(
                    "android.view.WindowManagerPolicyConstants\$PointerEventListener",
                    false,
                    loader,
                )
            val listener =
                Proxy.newProxyInstance(loader, arrayOf(listenerInterface)) { proxy, method, args ->
                    when (method.name) {
                        "onPointerEvent" -> {
                            val event = args?.firstOrNull() as? MotionEvent
                            if (event != null) onWindowPointerEvent(event, generation)
                            null
                        }
                        "hashCode" -> System.identityHashCode(proxy)
                        "equals" -> proxy === args?.firstOrNull()
                        "toString" -> "FreePointerListener"
                        else -> null
                    }
                }
            val windowManagerService = windowManagerService()
            val register = OemReflection.requireMethod(windowManagerService.javaClass, "registerPointerEventListener", 2)
            register.invoke(windowManagerService, listener, Display.DEFAULT_DISPLAY)
            pointerListener = listener
            pointerRegistered = true
            // 每次重新注册都会走到这里，事件级信息，交给诊断模式。
            debug("SYSTEM_POINTER_LISTENER_REGISTERED")
        } catch (caught: RuntimeException) {
            logger(Log.WARN, "SYSTEM_POINTER_LISTENER_FAILED", caught)
        } catch (caught: ReflectiveOperationException) {
            logger(Log.WARN, "SYSTEM_POINTER_LISTENER_UNAVAILABLE", caught)
        }
    }

    internal fun enqueuePointerEvent(event: MotionEvent, generation: Long) {
        if (!pointerRegistered || generation != pointerGeneration) return
        val stream = if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            pointerStreamGate.begin()
        } else {
            pointerStreamGate.current()
        }
        // DOWN 仍用于取消待执行动作；主线程排除角落手势后才停止复制该流的后续事件。
        if (event.actionMasked != MotionEvent.ACTION_DOWN && !pointerStreamGate.shouldForward(stream)) return
        val copy = QueuedPointerEvent(MotionEvent.obtain(event), generation, stream)
        if (event.actionMasked != MotionEvent.ACTION_MOVE) {
            val precedingMove =
                synchronized(pointerQueueLock) {
                    pendingMove.also { pendingMove = null }
                }
            handler.post {
                precedingMove?.let { onQueuedEvent(it) }
                onQueuedEvent(copy)
            }
            return
        }
        var shouldPost = false
        synchronized(pointerQueueLock) {
            pendingMove?.event?.recycle()
            pendingMove = copy
            if (!movePosted) {
                movePosted = true
                shouldPost = true
            }
        }
        if (shouldPost) handler.post(::drainPendingMove)
    }

    private fun drainPendingMove() {
        val event =
            synchronized(pointerQueueLock) {
                movePosted = false
                pendingMove.also { pendingMove = null }
            } ?: return
        onQueuedEvent(event)
    }

    internal fun unregisterPointerListener(onUnregisterStarted: () -> Unit) {
        pointerGeneration++
        onUnregisterStarted()
        pointerStreamGate.reset()
        clearPendingMove()
        pointerRegistered = false
        gestureMonitor?.stop()
        gestureMonitor = null
        val listener = pointerListener ?: return
        try {
            val windowManagerService = windowManagerService()
            val unregister = OemReflection.requireMethod(windowManagerService.javaClass, "unregisterPointerEventListener", 2)
            unregister.invoke(windowManagerService, listener, Display.DEFAULT_DISPLAY)
        } catch (caught: ReflectiveOperationException) {
            logPointerRemovalFailure(caught)
        } catch (caught: RuntimeException) {
            logPointerRemovalFailure(caught)
        } finally {
            pointerListener = null
        }
    }

    private fun clearPendingMove() {
        synchronized(pointerQueueLock) {
            pendingMove?.event?.recycle()
            pendingMove = null
            movePosted = false
        }
    }

    internal data class QueuedPointerEvent(val event: MotionEvent, val generation: Long, val stream: Long)

    private fun logPointerRemovalFailure(throwable: Throwable) {
        logger(Log.WARN, "SYSTEM_POINTER_LISTENER_REMOVE_FAILED", throwable)
    }


    /** 这条排队事件是否仍属于当前注册代次。 */
    internal fun isCurrent(generation: Long): Boolean = generation == pointerGeneration && pointerRegistered

    /** 主线程排除角落手势后，后续事件是否还要继续复制给引擎。 */
    internal fun shouldForward(stream: Long): Boolean = pointerStreamGate.shouldForward(stream)

    /** 这条指针流不再转发。 */
    internal fun ignore(stream: Long) {
        pointerStreamGate.ignore(stream)
    }

    private companion object {
        const val MONITOR_NAME = "free-corner"
    }
}
