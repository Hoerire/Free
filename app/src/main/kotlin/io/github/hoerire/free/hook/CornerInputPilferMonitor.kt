package io.github.hoerire.free.hook

import android.app.ActivityManager
import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.DisplayMetrics
import io.github.hoerire.free.log.ModuleLog
import android.view.Display
import android.view.InputChannel
import android.view.InputDevice
import android.view.InputEvent
import android.view.InputEventReceiver
import android.view.MotionEvent
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.gesture.CornerGestureEngine
import io.github.hoerire.free.gesture.CornerSide
import io.github.hoerire.free.gesture.CornerTriggerRegion
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.runtime.ModuleEnvironmentState

/**
 * 角区“抢流”监听者：用 InputMonitor 替代 SystemUI SPY 窗口方案。
 *
 * SPY 窗口方案在底角放置两个 294×294 的可触摸窗口，通过 `pilferPointers` 抢流；
 * 这些窗口会覆盖应用底部按钮（语音、加号），且 `INPUT_FEATURE_SPY` 在 ColorOS 上
 * 无法做到“只旁听不消费”，点按会被窗口接收。
 *
 * InputMonitor 不需要窗口：接收所有触摸的副本且不消费事件，点击照常落到应用；
 * 仅在位移超过 [PILFER_SLOP_DP]（确认为滑动）时调用 `pilferPointers` 夺取事件流，
 * 从而保留“滑动不穿透到下层应用”的能力。
 *
 * 需要 `android.permission.MONITOR_INPUT`（SystemUI 已授予）。
 */
internal class CornerInputPilferMonitor(private val configuration: ProcessConfiguration) {
    private val environmentState = ModuleEnvironmentState(configuration) { code, exception ->
        ModuleLog.warn(code, exception)
    }

    @Volatile private var settings = ModuleSettingsSnapshot(enabled = false)
    private var gate: CornerGestureGate? = null
    private var foregroundPackageCache: String? = null
    private var foregroundPackageReadAt = 0L
    private var monitor: Any? = null
    private var pilferMethod: java.lang.reflect.Method? = null
    private var receiver: InputEventReceiver? = null
    private var thread: HandlerThread? = null

    private var downX = 0f
    private var downY = 0f
    private var tracking = false
    private var pilfered = false
    /** 这一条流从哪一侧角区起手；方向判定用它。 */
    private var side: CornerSide? = null

    /** start() 传入的 SystemUI Context：取它对的实际显示参数（不能用 Resources.getSystem()）。 */
    private var appContext: Context? = null
    private var lastSkipLogAt = 0L
    /** 本条手势的显示参数，DOWN 时取一次。 */
    private var gestureMetrics: DisplayMetrics? = null

    /** 环境监视器重试投递用：start 要求主线程，handle 运行在监视线程。 */
    private val mainHandler = Handler(Looper.getMainLooper())
    private var lastEnvRetryAt = 0L

    fun start(context: Context) {
        appContext = context.applicationContext ?: context
        environmentState.start(context)
        // 设置变更即更换快照：关闭「启用交互」必须**立即**停止抢流。
        // 若仅在 environmentState 变化（锁屏/横竖屏/游戏模式）时刷新，开关将失效：
        // 哨兵仍持有旧快照并继续拦截底角触摸。
        settings = configuration.snapshot
        configuration.observe { next -> settings = next }
        gate =
            CornerGestureGate(
                configuration = configuration,
                environment = environmentState,
                foregroundPackage = { foregroundPackage() },
                keyboardVisible = { ImeWindowVisibility.isVisible(appContext) },
            )

        val global =
            runCatching {
                Class.forName("android.hardware.input.InputManagerGlobal")
                    .getMethod("getInstance")
                    .invoke(null)
            }.getOrNull() ?: throw IllegalStateException("InputManagerGlobal unavailable")

        val errors = StringBuilder()
        fun trace(label: String, t: Throwable?) { errors.append(label).append("=").append(t?.toString()?.take(120)).append("; ") }
        // API 37 上 InputManagerGlobal 只有 monitorGestureInput(String, int)。
        val two = runCatching {
            global.javaClass
                .getMethod("monitorGestureInput", String::class.java, Int::class.javaPrimitiveType)
                .invoke(global, MONITOR_NAME, Display.DEFAULT_DISPLAY)
        }.onFailure { trace("two", it) }.getOrNull()
        val one = two ?: runCatching {
            global.javaClass
                .getMethod("monitorInput", String::class.java)
                .invoke(global, MONITOR_NAME)
        }.onFailure { trace("one", it) }.getOrNull()
        val created = one ?: throw IllegalStateException("monitorInput failed: " + errors + " methods=" +
            runCatching { global.javaClass.declaredMethods.filter { it.name.contains("monitor") }.joinToString { it.name + "/" + it.parameterTypes.size } }.getOrDefault("?"))

        monitor = created
        val channel =
            created.javaClass.getMethod("getInputChannel").invoke(created) as InputChannel
        pilferMethod = created.javaClass.getMethod("pilferPointers").apply { isAccessible = true }

        val looperThread = HandlerThread("Free-corner-monitor").also { it.start() }
        thread = looperThread
        receiver =
            object : InputEventReceiver(channel, looperThread.looper) {
                override fun onInputEvent(event: InputEvent) {
                    try {
                        (event as? MotionEvent)?.let(::handle)
                    } catch (caught: Throwable) {
                        ModuleLog.warn("CORNER_MONITOR_EVENT_FAILED", caught)
                    } finally {
                        finishInputEvent(event, false)
                    }
                }
            }
        ModuleLog.info("CORNER_MONITOR_STARTED")
    }

    /** SystemUI 进程取当前前台包名（带短缓存，避免每次 DOWN 都过 binder）。 */
    @Suppress("DEPRECATION")
    private fun foregroundPackage(): String? {
        val now = android.os.SystemClock.elapsedRealtime()
        if (foregroundPackageReadAt != 0L && now - foregroundPackageReadAt < FOREGROUND_CACHE_MS) {
            return foregroundPackageCache
        }
        foregroundPackageReadAt = now
        foregroundPackageCache =
            runCatching {
                appContext?.getSystemService(ActivityManager::class.java)
                    ?.getRunningTasks(1)
                    ?.firstOrNull()
                    ?.topActivity
                    ?.packageName
            }.getOrNull()
        return foregroundPackageCache
    }

    /**
     * 环境监视器瞬时失败重试：start 失败时内部已回滚 running（可重入），
     * 不重试则一次失败后永久 ENV_UNAVAILABLE。随 DOWN 触发并按间隔限频。
     */
    private fun retryEnvironmentStart() {
        val ctx = appContext ?: return
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastEnvRetryAt < ENV_RETRY_INTERVAL_MS) return
        lastEnvRetryAt = now
        mainHandler.post { runCatching { environmentState.start(ctx) } }
    }

    /** 诊断：这次 DOWN 为什么没被接管。限频，避免每次触摸刷一行。 */
    private fun skip(reason: String) {
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastSkipLogAt < SKIP_LOG_INTERVAL_MS) return
        lastSkipLogAt = now
        ModuleLog.info("CORNER_TRACK_SKIP_" + reason)
    }

    private fun handle(event: MotionEvent) {
        if (!event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN)) return
        // 每条手势仅在 DOWN 时取一次显示参数，避免 getRealMetrics 随每个 MOVE 调用。
        val metrics =
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                CornerDisplayMetrics.resolve(appContext).also { gestureMetrics = it }
            } else {
                gestureMetrics ?: CornerDisplayMetrics.resolve(appContext)
            }
        val radius = CornerTriggerRegion.radiusPx(settings.cornerTriggerRangeDp, metrics.density)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                tracking = false
                pilfered = false
                side = null
                // 关闭「启用交互」等同关闭整套手势：不再抢流，事件原样留给系统。
                if (!settings.cornerInteractionActive || event.pointerCount != 1) {
                    skip("inactive")
                    return
                }
                if (event.getToolType(0) != MotionEvent.TOOL_TYPE_FINGER) {
                    skip("tool")
                    return
                }
                val detected =
                    CornerDisplayMetrics.detectSide(
                        x = event.rawX,
                        y = event.rawY,
                        metrics = metrics,
                        triggerRangeDp = settings.cornerTriggerRangeDp,
                        leftEnabled = settings.leftCornerEnabled,
                        rightEnabled = settings.rightCornerEnabled,
                    ) ?: run {
                        skip("region")
                        return
                    }
                val currentGate = gate
                val blockReason = currentGate?.cornerBlockReason(settings)
                if (currentGate == null || blockReason != null) {
                    // 环境监视器可能启动时瞬时失败（内部已回滚、可重入）：随本次 DOWN 重试。
                    if (blockReason == "ENV_UNAVAILABLE") retryEnvironmentStart()
                    skip("env")
                    return
                }
                side = detected
                downX = event.rawX
                downY = event.rawY
                tracking = true
                ModuleLog.info(
                    "CORNER_TRACK_DOWN_" + detected.name + "_" +
                        event.rawX.toInt() + "_" + event.rawY.toInt() +
                        "_r" + radius.toInt() +
                        "_w" + metrics.widthPixels + "_h" + metrics.heightPixels,
                )
            }

            MotionEvent.ACTION_MOVE -> {
                // 手势进行中关闭「启用交互」亦须立即停止，不得再次抢流。
                if (!settings.cornerInteractionActive) {
                    tracking = false
                    pilfered = false
                    return
                }
                if (!tracking || pilfered) return
                val dx = event.rawX - downX
                val dy = event.rawY - downY
                // 纯垂直上滑属系统手势（回桌面 / 最近任务），不得抢流：
                // 判据与 CornerGestureEngine 的 VERTICAL_UPWARD_RATIO 一致。
                val activeSide = side
                if (activeSide != null) {
                    val inward = if (activeSide == CornerSide.Left) dx else -dx
                    val upward = -dy
                    if (upward > inward * VERTICAL_UPWARD_RATIO) {
                        tracking = false
                        ModuleLog.info("CORNER_PILFER_SKIP_VERTICAL")
                        return
                    }
                    // 几乎纯水平的内向拖动（视频进度条、横向滑动列表）不是角区手势，
                    // 不得抢流；仅放行这一帧，不放弃整条手势，手指转为斜向时仍会正常抢流。
                    // 该比例与 CornerGestureEngine.MIN_UPWARD_RATIO 共用，避免两处取值分叉造成穿透。
                    if (upward < inward * CornerGestureEngine.MIN_UPWARD_RATIO) {
                        skip("horizontal")
                        return
                    }
                }
                val slop = PILFER_SLOP_DP * metrics.density
                if (dx * dx + dy * dy >= slop * slop) {
                    pilfered = true
                    val monitorRef = monitor ?: return
                    runCatching { pilferMethod?.invoke(monitorRef) }
                        .onSuccess {
                            ModuleLog.info("CORNER_PILFER_OK_" + (side?.name ?: "?"))
                        }
                        .onFailure {
                            ModuleLog.warn("CORNER_MONITOR_PILFER_FAILED", it)
                        }
                }
            }

            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> {
                // 角区手势只跟踪单指：第二指落下或原手指抬起（pointer 0 换人）都立即放弃。
                // 否则 MOVE 的 rawX 取 pointer 0 坐标，换指后位移跳变，可能误抢非角区手势的流。
                tracking = false
                side = null
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                tracking = false
                pilfered = false
            }
        }
    }

    private companion object {
        const val MONITOR_NAME = "Free-corner-pilfer"

        /**
         * 位移到这个量就抢流。
         *
         * 取 3dp 时仍可能漏到下层应用：抢流需经一轮 InputDispatcher 才生效，
         * 手指较快时这几帧内应用已越过自身 touchSlop（约 8dp）开始滚动。
         * 1.5dp 将该窗口缩短一半；点按（位移极小）仍然放行。
         */
        const val PILFER_SLOP_DP = 1.5f

        /** 与 CornerGestureEngine 一致：向上位移超过向内位移这么多倍，判为系统上滑。 */
        const val VERTICAL_UPWARD_RATIO = 3f

        /** DOWN 被跳过的诊断日志限频。 */
        const val SKIP_LOG_INTERVAL_MS = 2_000L

        /** 前台包名缓存时长：排除列表判定只在 DOWN 时读取一次，不需要每帧过 binder。 */
        const val FOREGROUND_CACHE_MS = 300L

        /** 环境监视器启动失败后的重试间隔：随 DOWN 触发，限频避免持续失败时每次按下都投递。 */
        const val ENV_RETRY_INTERVAL_MS = 5_000L
    }
}
