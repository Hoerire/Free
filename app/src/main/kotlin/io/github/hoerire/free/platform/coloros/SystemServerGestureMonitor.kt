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

/**
 * system_server 进程内的 gesture monitor。
 *
 * 为什么必须在本进程：`pilferPointers()` 抢下的只是"这一个 monitor 通道"，事件继续投递给
 * 本进程。monitor 如果建在 SystemUI，抢完之后 MOVE 全落在另一个进程，system_server 里的
 * [ColorOsFreeformCoordinator] 只收到 DOWN，`gestureEngine` 停在 Armed，菜单不激活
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
