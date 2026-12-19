// ColorOS 自由窗输入链路：输入监视器、输入通道与监视线程事件分发。
package io.github.hoerire.free.platform.coloros

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.input.InputManager
import android.os.HandlerThread
import android.os.Process
import android.util.Log
import android.view.Display
import android.view.InputChannel
import android.view.InputEvent
import android.view.InputEventReceiver
import android.view.MotionEvent
import java.lang.reflect.Method
import android.os.Handler
import io.github.hoerire.free.gesture.PointerStreamGate
import java.lang.reflect.Proxy
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.gesture.AdaptiveCornerGestureConfig
import io.github.hoerire.free.gesture.CornerSide
import io.github.hoerire.free.gesture.CornerTriggerRegion
import io.github.hoerire.free.logic.FreeformPilferDecision
import io.github.hoerire.free.logic.FreeformPilferTracker
import io.github.hoerire.free.logic.FreeformPointerSample
import io.github.hoerire.free.runtime.ModuleEnvironmentState

/**
 * system_server 进程内的 gesture monitor。
 *
 * 为什么必须在本进程：`pilferPointers()` 抢下的只是"这一个 monitor 通道"，事件继续投递给
 * 本进程。monitor 如果建在 SystemUI，抢完之后 MOVE 全落在另一个进程，system_server 里的
 * 底角手势会话（`ColorOsFreeformGestureSession`）只收到 DOWN，手势引擎停在待命阶段，菜单不激活
 * （表现为角区手势间歇性无法激活）。
 *
 * 硬性约束：
 * 1. 每个事件分支都必须 finishInputEvent，否则这条通道会被判 not responsive；
 * 2. 建立失败必须把系统侧通道 dispose 掉，绝不留一条没人读的活通道；
 * 3. 任何异常都不得向外抛出：system_server 内一次崩溃的影响范围过大；
 * 4. 通道建立与销毁必须成对，否则残留的活通道会继续消耗输入事件。
 */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi")
internal class SystemServerGestureMonitor(
    private val context: Context,
    private val onEvent: (MotionEvent) -> Boolean,
    private val logger: (priority: Int, code: String, throwable: Throwable?) -> Unit,
) {
    private val inputManager: InputManager? =
        runCatching { context.getSystemService(InputManager::class.java) }.getOrNull()

    private val monitorGestureInput: Method? =
        runCatching {
            InputManager::class.java
                .getMethod("monitorGestureInput", String::class.java, Integer.TYPE)
                .apply { isAccessible = true }
        }.getOrNull()

    private val getInputChannel: Method? =
        runCatching {
            INPUT_MONITOR_CLASS.getMethod("getInputChannel").apply { isAccessible = true }
        }.getOrNull()

    private val pilferPointers: Method? =
        runCatching {
            INPUT_MONITOR_CLASS.getMethod("pilferPointers").apply { isAccessible = true }
        }.getOrNull()

    private var thread: HandlerThread? = null
    private var monitor: Any? = null
    private var receiver: InputEventReceiver? = null
    private var pilferCount = 0L
    private var pilferActive = false
    private var downCount = 0L
    private var moveCount = 0L

    /** 建 monitor；返回 false 表示没建起来，调用方自行回退。 */
    fun start(name: String): Boolean {
        if (receiver != null) return true
        val manager = inputManager ?: return fail("MONITOR_INPUT_MANAGER_MISSING")
        val monitorMethod = monitorGestureInput ?: return fail("MONITOR_API_MISSING")
        val channelMethod = getInputChannel ?: return fail("MONITOR_CHANNEL_API_MISSING")
        val pilferMethod = pilferPointers ?: return fail("MONITOR_PILFER_API_MISSING")

        var worker: HandlerThread? = null
        var created: Any? = null
        var createdReceiver: InputEventReceiver? = null
        return try {
            val started = HandlerThread(THREAD_NAME, Process.THREAD_PRIORITY_DISPLAY).apply { start() }
            worker = started
            created = monitorMethod.invoke(manager, name, Display.DEFAULT_DISPLAY)
            val rawChannel = channelMethod.invoke(created)
            val channel = rawChannel as? InputChannel
            if (channel == null) {
                releaseQuietly(rawChannel)
                started.quitSafely()
                fail("MONITOR_CHANNEL_MISSING")
            } else {
                createdReceiver =
                    object : InputEventReceiver(channel, started.looper) {
                        override fun onInputEvent(event: InputEvent) {
                            var handled = false
                            try {
                                val motion = event as? MotionEvent
                                if (motion != null) handled = dispatch(motion, pilferMethod)
                            } catch (error: RuntimeException) {
                                logger(Log.WARN, MONITOR_TAG, error)
                            } catch (error: LinkageError) {
                                logger(Log.WARN, MONITOR_TAG, error)
                            } finally {
                                try {
                                    finishInputEvent(event, handled)
                                } catch (_: IllegalArgumentException) {
                                    // 通道已释放。
                                }
                            }
                        }
                    }
                thread = worker
                monitor = created
                receiver = createdReceiver
                logger(Log.INFO, "MONITOR_READY_" + name, null)
                true
            }
        } catch (error: Throwable) {
            // monitor/接收器可能已在系统侧建成：只退线程会残留一条没人读的活通道，
            // 必须成对 dispose（与上文 channel==null 分支同一口径）。
            runCatching { createdReceiver?.dispose() }
            releaseQuietly(created)
            runCatching { worker?.quitSafely() }
            thread = null
            monitor = null
            receiver = null
            logger(Log.WARN, MONITOR_TAG, error)
            false
        }
    }

    fun stop() {
        val current = receiver
        receiver = null
        monitor = null
        if (current != null) {
            runCatching { current.javaClass.getMethod("dispose").invoke(current) }
        }
        val worker = thread
        thread = null
        pilferActive = false
        runCatching { worker?.quitSafely() }
    }

    /**
     * 交给协调器处理，并在"确认是角落斜推"的那一帧把流抢过来。
     *
     * 抢流不可逆：DOWN 即抢会连带丢弃普通点击（1081 的问题）。因此仅当协调器判定
     * 引擎已 Activate 的那一帧才抢；抬手/取消时复位。
     */
    private fun dispatch(event: MotionEvent, pilferMethod: Method): Boolean {
        val startedAt = android.os.SystemClock.uptimeMillis()
        // 诊断计数器：只累加，不输出。真正要看时再开「诊断模式」。
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> downCount++
            MotionEvent.ACTION_MOVE -> moveCount++
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (io.github.hoerire.free.log.VerboseLog.enabled) {
                    logger(
                        Log.DEBUG,
                        "MONITOR_SESSION_END_" + (if (pilferActive) "PILFERED" else "PASSIVE") +
                            "_down=" + downCount + "_move=" + moveCount,
                        null,
                    )
                }
            }
        }
        val wantsPilfer = onEvent(event)
        // 触摸诊断：抬手/按下各一行，慢处理（>=8ms）也记一行。
        // 用于判断「首次点按是否到达该通道、是否在此处被拖慢」。
        if (io.github.hoerire.free.log.VerboseLog.enabled) {
            val cost = android.os.SystemClock.uptimeMillis() - startedAt
            if (event.actionMasked == MotionEvent.ACTION_DOWN ||
                event.actionMasked == MotionEvent.ACTION_UP ||
                event.actionMasked == MotionEvent.ACTION_CANCEL ||
                cost >= SLOW_DISPATCH_MS
            ) {
                logger(
                    Log.DEBUG,
                    "SYSTEM_TOUCH_a" + event.actionMasked +
                        "_x" + event.rawX.toInt() + "_y" + event.rawY.toInt() +
                        "_cost" + cost + "_pc" + event.pointerCount +
                        "_p" + (if (wantsPilfer) 1 else 0),
                    null,
                )
            }
        }
        if (wantsPilfer && !pilferActive) {
            val instance = monitor ?: return false
            try {
                pilferMethod.invoke(instance)
                pilferActive = true
                pilferCount++
                if (io.github.hoerire.free.log.VerboseLog.enabled) {
                    logger(Log.DEBUG, "MONITOR_PILFER_OK_count=" + pilferCount, null)
                }
            } catch (error: ReflectiveOperationException) {
                logger(Log.WARN, MONITOR_TAG, error)
                return false
            } catch (error: RuntimeException) {
                logger(Log.WARN, MONITOR_TAG, error)
                return false
            }
        }
        if (event.actionMasked == MotionEvent.ACTION_UP ||
            event.actionMasked == MotionEvent.ACTION_CANCEL
        ) {
            pilferActive = false
        }
        return pilferActive
    }

    private fun releaseQuietly(channel: Any?) {
        if (channel == null) return
        runCatching { channel.javaClass.getMethod("dispose").invoke(channel) }
    }

    private fun fail(code: String): Boolean {
        logger(Log.WARN, code, null)
        return false
    }

    private companion object {
        const val MONITOR_TAG = io.github.hoerire.free.log.ModuleLog.TAG

        /** 单帧处理超过这个毫秒数就打一行诊断（触摸卡顿定位）。 */
        const val SLOW_DISPATCH_MS = 8L
        const val THREAD_NAME = "Free-corner-system"
        val INPUT_MONITOR_CLASS: Class<*> = Class.forName("android.view.InputMonitor")
    }
}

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
        // 行为保持不变（代价是旧代的左滑穿透问题依然存在：
        // 宁可保留该问题也不能让 16 的系统界面崩溃）。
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
        // DOWN 仍用于取消待执行动作；主线程排除底角手势后才停止复制该流的后续事件。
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

    /** 主线程排除底角手势后，后续事件是否还要继续复制给引擎。 */
    internal fun shouldForward(stream: Long): Boolean = pointerStreamGate.shouldForward(stream)

    /** 这条指针流不再转发。 */
    internal fun ignore(stream: Long) {
        pointerStreamGate.ignore(stream)
    }

    private companion object {
        const val MONITOR_NAME = "free-corner"
    }
}

/**
 * 监视线程上的事件分发：system_server 输入监视器收到的每一帧指针事件先到这里。
 *
 * 分发顺序固定，前一环节接手后不再进入后续环节：
 * - 桌面返回手势接手的指针流整条放行给系统：不抢流、不注入取消，SystemUI 的原生侧滑预览继续收到事件；
 * - 桌面「上下滑动」命中时由监视器抢流，桌面收到 CANCEL、不会停在半开抽屉；
 * - 其余事件先喂给原始指针流（浮动窗口手势、菜单外点击、角区归属），再回答「这一帧抢不抢」。
 *
 * 抢流判定的状态机在 logic/FreeformPilferTracker，本实现只读取设置、环境与指针位置。
 *
 * 线程：只在本进程的输入监视器线程上运行。监视器必须建在本进程：抢流抢下的只是这一条监视器通道，
 * 事件继续投递给本进程。这里不执行浮层操作：菜单之外的按下经 Handler 投递到主线程，
 * 角区指针流交给输入通道排队、在主线程消费。
 *
 * @param windowGestures 浮动窗口手势（长按静音、双击放大）；与底角手势互不影响，先看它。
 * @param desktopGestures 桌面返回手势与桌面「上下滑动」的识别。
 * @param pointerChannel 输入通道；底角起手的指针流经它排队。
 * @param gestureSession 底角手势会话；抢流成功时记下待消费的激活，指针流被桌面手势接手时丢弃它。
 * @param handler 主线程的 Handler；菜单之外的按下经它投递。
 * @param currentSettings 协调器的设置快照；每次读取都取最新值。
 * @param touchSlop 系统的 touchSlop（像素），抢流判定的手势参数输入之一。
 */
internal class ColorOsFreeformMonitorDispatch(
    private val context: Context,
    private val environment: ModuleEnvironmentState,
    private val windowGestures: ColorOsWindowGestures,
    private val desktopGestures: ColorOsFreeformDesktopGestures,
    private val pointerChannel: ColorOsFreeformPointerChannel,
    private val gestureSession: ColorOsFreeformGestureSession,
    private val overlayHost: ColorOsFreeformOverlayHost,
    private val handler: Handler,
    private val debug: (String) -> Unit,
    private val currentSettings: () -> ModuleSettingsSnapshot,
    private val touchSlop: Float,
) {
    /** 设置快照与协调器共用：每次读取都取最新值。 */
    private val lastSettings: ModuleSettingsSnapshot get() = currentSettings()

    /** 当前这条指针流是不是从底角起手的；监视线程读写。 */
    @Volatile private var cornerStream = false

    /** 与菜单引擎分开的一份抢流判定实例：只在监视线程同步运行，专门回答「这一帧能不能抢流」。 */
    private val pilferTracker = FreeformPilferTracker()

    /**
     * 输入监视器收到的一帧指针事件；只在监视线程调用，返回这一帧是否抢流。
     *
     * 桌面返回手势优先：桌面没有返回目标，系统不会开始返回手势，需要本进程补认。
     * 桌面路径全程不抢流、不注入取消：SystemUI 的原生侧滑预览继续收到事件，由系统
     * 照常维持与收起。越过阈值的那一帧就做前置校验并立即执行动作（与手势内一致），
     * 之后只清理、不重复触发。从桌面路径接手的整条指针流都归它（[ColorOsFreeformDesktopGestures.desktopBackStream]），
     * 即使中途因前置条件失效退出跟踪，也不再落到底角逻辑或抢流：抢流会立即取消系统原生预览。
     */
    internal fun onMonitorEvent(event: MotionEvent, generation: Long): Boolean {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            desktopGestures.desktopBackStream = false
            // 每次新的按下都从干净状态开始：桌面返回手势接手的流不能残留桌面上下滑状态。
            desktopGestures.desktopSwipeTracker.reset()
        }
        val desktopBackWasActive = desktopGestures.desktopBackTracker.isActive
        desktopGestures.handleDesktopBackSwipe(event)
        val ownsDesktopStream =
            desktopGestures.desktopBackStream || desktopBackWasActive || desktopGestures.desktopBackTracker.isActive
        if (ownsDesktopStream) {
            if (!desktopGestures.desktopBackStream) {
                debug("DESKTOP_BACK_SWIPE_STREAM_OWNED")
                // 丢弃上一次可能残留的角区抢流状态，避免任何后续帧误触发抢流。
                pilferTracker.reset()
                gestureSession.dropPilferState()
            }
            desktopGestures.desktopBackStream =
                action != MotionEvent.ACTION_UP && action != MotionEvent.ACTION_CANCEL
            return false
        }
        if (desktopGestures.handleDesktopVSwipe(event)) {
            // 桌面「上下滑动」命中：由监视器抢流，桌面收到 CANCEL、不会停在半开抽屉。
            return true
        }
        // 先喂原始流（窗口手势 / 菜单外点击 / 角区归属），再回答"这一帧抢不抢"。
        handleRawPointer(event, generation)
        return shouldStartPilfer(event)
    }

    /** 这条指针流归桌面返回手势：放弃它的底角归属，后续事件不再复制进指针队列。 */
    internal fun releaseCornerStream() {
        cornerStream = false
    }

    /**
     * 这次按下是否落在底角手势的热区内。
     *
     * 只用来决定「这条流要不要继续处理」，与菜单引擎判定用同一套参数，两边的判断因此一致。
     * 必须在监视线程调用，避免每帧都跨线程。
     *
     * @param margin 放大半径的倍数：桌面返回手势的禁区比扇形热区再外扩一圈，
     *   斜着起手时手指在边缘抖动也不会落进底角手势的判定。
     */
    internal fun isInCornerZone(event: MotionEvent, margin: Float = 1f): Boolean {
        val settings = lastSettings
        // 底角手势关闭时角区不再属于菜单：输入监视器可能仍在（为桌面返回手势、长按静音保留），
        // 但这批事件不该被当成菜单手势复制进队列。
        if (!settings.cornerInteractionActive) return false
        if (!environment.isGestureAllowed()) return false
        val metrics = context.resources.displayMetrics
        return CornerTriggerRegion.detectSide(
            x = event.x,
            y = event.y,
            displayWidth = metrics.widthPixels.toFloat(),
            displayHeight = metrics.heightPixels.toFloat(),
            radius = CornerTriggerRegion.radiusPx(settings.cornerTriggerRangeDp, metrics.density) * margin,
            leftEnabled = settings.leftCornerEnabled,
            rightEnabled = settings.rightCornerEnabled,
        ) != null
    }

    /** 原始指针流：浮动窗口手势、菜单外点击、角区归属都在这里判一次；只观察，不抢流。 */
    internal fun handleRawPointer(event: MotionEvent, generation: Long): Boolean {
        // 浮动窗口手势（长按静音、双击放大）：与底角手势互不影响，先看它。
        windowGestures.onEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            val overlay = overlayHost.overlay
            if (overlay != null) {
                // 菜单已经显示时，主窗口不可触摸，事件会穿透到下层应用：
                // 这里只是确认有没有点在菜单外面，用来关闭菜单。
                // 只对菜单做点空白关闭。「更多」面板的背景层不算菜单：面板是系统独立窗口，
                // 点空白与返回键由它自己处理；这里再收一次会在面板刚打开时
                // （面板打开后系统重发 DOWN）把背景层直接拆掉。
                if (overlay.isPanelHost() != true) {
                    val y = event.y
                    handler.post { gestureSession.handleOutsideTouch(y) }
                }
                cornerStream = false
            } else {
                // 区域归属只在 DOWN 判定一次，避免手指滑出角区后 MOVE 被放给应用。
                cornerStream = isInCornerZone(event)
            }
        }
        if (cornerStream) pointerChannel.enqueuePointerEvent(event, generation)
        // 旁观者从不抢流；返回 false 让系统继续按系统自身的路由分发。
        return false
    }

    /**
     * 这一帧是否抢流；只在监视线程调用。
     *
     * 抢流不可逆，必须等判定确认这是底角手势的斜向内推才抢，普通点击不能被一并抢走。
     * 判定只跟踪底角热区内的一次按下：底角手势关闭或手势环境不允许时，按下不开始判定，
     * 之后的移动都不会抢流。
     */
    private fun shouldStartPilfer(event: MotionEvent): Boolean =
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pilferTracker.reset()
                val settings = lastSettings
                // 只有底角手势会抢流。底角手势关闭而输入监视器仍在（为桌面返回手势、长按静音保留）时，
                // 不能因为角落热区仍在就抢占应用的指针流：菜单不会呼出，该指针流随即被丢弃。
                if (!settings.cornerInteractionActive || !environment.isGestureAllowed()) {
                    false
                } else {
                    val metrics = context.resources.displayMetrics
                    val config =
                        AdaptiveCornerGestureConfig.create(
                            displayWidth = metrics.widthPixels.toFloat(),
                            displayHeight = metrics.heightPixels.toFloat(),
                            touchSlop = touchSlop,
                            density = metrics.density,
                            triggerRangeDp = settings.cornerTriggerRangeDp,
                            leftEnabled = settings.leftCornerEnabled,
                            rightEnabled = settings.rightCornerEnabled,
                        )
                    pilferTracker.begin(event.getPointerId(0), event.x, event.y, config)
                    false
                }
            }
            MotionEvent.ACTION_MOVE ->
                when (val decision = pilferTracker.move { primaryPointerOf(event) }) {
                    FreeformPilferDecision.Hold -> false
                    is FreeformPilferDecision.TakeAtFirstMove -> {
                        // 诊断：抢流这一刻手指已经移动了多远。数值大说明应用在抢流前就收到了足够的位移。
                        gestureSession.logFirstPilfer(decision.movedPx)
                        // 抢流即激活：记下角侧与原始落点，系统重发的按下到达时直接呼出菜单，
                        // 不等后续 MOVE 攒位移；等移动攒够激活阈值对快速轻扫来不及。
                        gestureSession.markPilferTaken(
                            side = if (decision.leftSide) CornerSide.Left else CornerSide.Right,
                            x = decision.originX,
                            y = decision.originY,
                        )
                        true
                    }
                    FreeformPilferDecision.ActivatedByMovement -> true
                }
            else -> {
                pilferTracker.reset()
                false
            }
        }

    /** 首根手指此刻的位置：按下时的那根手指在事件里的索引与坐标。 */
    private fun primaryPointerOf(event: MotionEvent): FreeformPointerSample {
        val index = event.findPointerIndex(event.getPointerId(0)).coerceAtLeast(0)
        return FreeformPointerSample(
            pointerId = event.getPointerId(index),
            pointerCount = event.pointerCount,
            x = event.getX(index),
            y = event.getY(index),
        )
    }
}
