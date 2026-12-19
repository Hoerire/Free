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
import io.github.hoerire.free.log.VerboseLog
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.runtime.OemReflection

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

/**
 * 在 system_server 的 UAH 输入通道上拦截底角触摸。
 *
 * ColorOS 17.5.4 起，桌面侧的 OplusBaseTouchInteractionService 被移除，手势判定搬到：
 * 目标类：com.android.server.oplus.uah.util.OplusUAwareInputHelper$UahExInputEventReceiver
 * 此处仅拦截接收器的 onInputEvent(InputEvent)，不跳过内部业务方法。
 * 落点在触发区内时跳过原方法，UAH 收不到这次触摸，系统的上滑/返回就不会启动。
 */
internal class UahInputSuppressor(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
    private val environment: ModuleEnvironmentState,
) {
    // 与协调器、SystemUI 抢流监视器共用同一套角区手势闸门（环境 + 排除列表 + 键盘暂停）。
    private val gate = CornerGestureGate(configuration, environment)
    @Volatile private var suppressing = false
    private val completion = InputEventCompletionGuard { error ->
        ModuleLog.warn("UAH_INPUT_COMPLETION_FAILED_DISABLED", error)
    }

    init {
        // 登记 system_server 内共享的环境实例（含前台包名观察），供其它抑制入口复用。
        CornerGestureGate.registerSharedEnvironment(environment)
    }

    fun install(loader: ClassLoader) {
        val type = runCatching { loader.loadClass(RECEIVER_CLASS) }.getOrNull()
        if (type == null) {
            ModuleLog.warn("UAH_RECEIVER_UNAVAILABLE")
            return
        }
        // 只接管 InputEventReceiver 的外层回调，避免跳过内部方法中的结算或异步转发。
        if (!android.view.InputEventReceiver::class.java.isAssignableFrom(type)) {
            ModuleLog.warn("UAH_RECEIVER_TYPE_UNSUPPORTED")
            return
        }
        val method = runCatching {
            type.getDeclaredMethod("onInputEvent", android.view.InputEvent::class.java)
                .apply { isAccessible = true }
        }.getOrNull()
        if (method == null || method.returnType != Void.TYPE) {
            ModuleLog.warn("UAH_CALLBACK_UNAVAILABLE")
            return
        }
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.system.uah_input")
            .intercept { hookCall ->
                val event = hookCall.args.firstNotNullOfOrNull { it as? MotionEvent }
                    ?: return@intercept hookCall.proceed()
                val receiver = hookCall.thisObject as? android.view.InputEventReceiver
                    ?: return@intercept hookCall.proceed()
                val settings = configuration.snapshot
                if (completion.disabled || !settings.cornerInteractionActive) {
                    suppressing = false
                    return@intercept hookCall.proceed()
                }
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    if (!gate.isAllowed(settings)) {
                        suppressing = false
                        return@intercept hookCall.proceed()
                    }
                } else if (!environment.isGestureAllowed()) {
                    suppressing = false
                    return@intercept hookCall.proceed()
                }
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    suppressing = insideTrigger(event)
                    if (suppressing && VerboseLog.enabled) ModuleLog.info("UAH_SUPPRESS_DOWN")
                }
                val holding = suppressing
                if (event.actionMasked == MotionEvent.ACTION_UP ||
                    event.actionMasked == MotionEvent.ACTION_CANCEL
                ) {
                    suppressing = false
                }
                if (!holding) return@intercept hookCall.proceed()
                // 只有成功结算才能跳过系统回调；失败时禁用本接管路径并交还原始事件。
                if (completion.tryFinish { receiver.finishInputEvent(event, true) }) {
                    null
                } else {
                    suppressing = false
                    hookCall.proceed()
                }
            }
        ModuleLog.info("UAH_INPUT_HOOK_INSTALLED_onInputEvent")
    }

    private fun insideTrigger(event: MotionEvent): Boolean {
        if (!event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN)) return false
        if (event.pointerCount != 1) return false
        if (event.getToolType(0) != MotionEvent.TOOL_TYPE_FINGER) return false
        val settings = configuration.snapshot
        // 「启用交互」关闭时不再拦截角区触摸，直接放行至下层。
        if (!settings.cornerInteractionActive) return false
        val metrics = CornerDisplayMetrics.resolve()
        return CornerDisplayMetrics.detectSide(
            x = event.rawX,
            y = event.rawY,
            metrics = metrics,
            triggerRangeDp = settings.cornerTriggerRangeDp,
            leftEnabled = settings.leftCornerEnabled,
            rightEnabled = settings.rightCornerEnabled,
        ) != null
    }

    private companion object {
        const val RECEIVER_CLASS =
            "com.android.server.oplus.uah.util.OplusUAwareInputHelper\$UahExInputEventReceiver"
    }
}

/** 结算失败后停止接管，后续事件由系统接收器处理，避免持续积压输入。 */
internal class InputEventCompletionGuard(private val onFailure: (Throwable) -> Unit) {
    @Volatile var disabled: Boolean = false
        private set

    fun tryFinish(finish: () -> Unit): Boolean {
        if (disabled) return false
        return try {
            finish()
            true
        } catch (error: RuntimeException) {
            disable(error)
        } catch (error: LinkageError) {
            disable(error)
        }
    }

    private fun disable(error: Throwable): Boolean {
        disabled = true
        onFailure(error)
        return false
    }
}

/**
 * 内容拖拽：解除内容传送门的长按拖拽准入限制。
 *
 * 由「系统相关 → 内容拖拽」的应用名单控制（**默认关闭**）：仅名单内的包被改写，
 * 其余应用保持原厂规则。全局补充白名单会随 provider 数放大 binder 载荷，部分机型/应用
 * 在 bind 阶段直接崩溃，因此按应用生效。
 *
 * 反编译结论（oplus-services.jar / oplus-framework.jar）：
 *   应用进程 bind 时 OplusViewDragSystemServer#preBindApplication 向
 *   OplusViewDragRusHelper#getPackageDragConfig(pkg) 取配置，取到 null 就直接 return，
 *   应用侧的 OplusViewDragManager#init 也随之提前结束 —— 长按拖拽于是完全不接管。
 *   配置来自 /system_ext/oplus/sys_view_drag_list.xml（可被 /data 下的 RUS 版本覆盖）：
 *     包名 → Activity（窗口标题 contains 匹配）→ 具体 View 类名（getSimpleName() 精确相等）
 *
 * 做法：给每个包补一份通用配置。
 *   · 通用条目的 activityName 用包名 —— findViewDragList 用 windowTitle.contains(name)，
 *     窗口标题形如「包名/Activity」，包名必然命中，等于对所有页面生效；
 *   · ViewDragInfo 只填 viewName + type，其余字段为空时 isEntryNameMatch / isParentMatch /
 *     isExtraInfoMatch 都直接返回 true，不需要额外条件；
 *   · 原厂已登记的应用：将 web 控件追加进其每个 Activity 的控件列表。原厂规则「命中第一条即返回」，
 *     仅追加在末尾无法覆盖「原厂已为该 Activity 登记、但未写 WebView」的页面（浏览器即属此类）；
 *   · 系统按 getSimpleName() 精确匹配，因此名单只能覆盖已知类名。名单**必须保持精简**：
 *     条目随 ApplicationInfo 进入 binder，并按 provider 数放大；堆入长尾类名会使应用
 *     在发布 ContentProvider 时超过 1MB 而 abort（见 CORE_VIEWS 注释）。
 *
 * 两道硬限制（均为应用进程内判定，system_server 无法更改）：
 *   · Compose / 自绘渲染的页面没有标准控件，按类名无法匹配，取不到内容；
 *   · 图片必须能从 ImageView 的 drawable 取到，取不到会被静默丢弃。
 *
 * 只改「能不能拖」，不参与「拖给谁」：投递目标仍由系统自己的规则决定。
 * 游戏模式下不补配置；横屏不做限制。
 */
internal class DragUnlockHookInstaller(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
    private val environment: ModuleEnvironmentState,
) {
    private var packageClass: Class<*>? = null
    private var activityClass: Class<*>? = null
    private var viewClass: Class<*>? = null
    private var genericViews: List<Any> = emptyList()
    private var webViews: List<Any> = emptyList()

    fun install(classLoader: ClassLoader) {
        val helper = runCatching { classLoader.loadClass(HELPER_CLASS) }.getOrNull()
        if (helper == null) {
            ModuleLog.warn("DRAG_UNLOCK_NO_HELPER")
            return
        }
        packageClass = loadClass(classLoader, PACKAGE_CLASS)
        activityClass = loadClass(classLoader, ACTIVITY_CLASS)
        viewClass = loadClass(classLoader, VIEW_CLASS)
        if (packageClass == null || activityClass == null || viewClass == null) {
            ModuleLog.warn("DRAG_UNLOCK_NO_BEAN")
            return
        }
        genericViews = buildGenericViews(CORE_VIEWS)
        // 原厂条目里补充的即此类配置：网页控件（浏览器文章页缺的正是它）。
        webViews = buildGenericViews(APPEND_VIEWS)
        if (genericViews.isEmpty()) {
            ModuleLog.warn("DRAG_UNLOCK_NO_VIEW")
            return
        }
        val installed = hookConfigProvider(helper) + hookRawXmlProvider(helper)
        if (installed == 0) {
            ModuleLog.warn("DRAG_UNLOCK_NO_METHOD")
        } else {
            // hook 注入成功：纳入安装汇总（诊断模式开启时亦逐条记录），
            // 不直接写 LSPosed 日志。
            ModuleLog.install("DRAG_UNLOCK_INSTALLED_" + installed)
        }
    }

    /** 配置读取入口：未登记的包补一份通用白名单。 */
    private fun hookConfigProvider(helper: Class<*>): Int {
        val method = OemReflection.findMethod(helper, "getPackageDragConfig", String::class.java) ?: return 0
        return runCatching {
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.freedrag.config")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    if (!configuration.snapshot.dragUnlockActive) return@intercept proceeded
                    // 游戏模式下不补充配置：游戏内的长按优先级更高；横屏不计入。
                    if (environment.inGameMode) return@intercept proceeded
                    val packageName = hookCall.getArg(0) as? String
                    if (!isRewritable(packageName)) return@intercept proceeded
                    // 仅为用户选中的应用补充配置：全局补充会随 provider 数放大 binder 载荷，
                    // 部分机型/应用在 bind 阶段直接崩溃，逐个排查代价过高。
                    if (!isSelected(packageName)) return@intercept proceeded
                    runCatching { withGenericEntry(packageName as String, proceeded) }
                        .getOrElse { exception ->
                            // 逐次调用的诊断，只在诊断模式开启时输出，避免刷屏。
                            ModuleLog.debug(TAG, exception) { "DRAG_UNLOCK_BUILD_FAILED" }
                            proceeded
                        }
                }
            1
        }.getOrElse { exception ->
            ModuleLog.warn("DRAG_UNLOCK_CONFIG_HOOK_FAILED", exception)
            0
        }
    }

    /**
     * 原始 XML：只负责让应用侧的 init 不要提前 return。
     *
     * 系统仅在取得原始 XML 时才初始化拖拽阴影尺寸（OplusViewDragShadowBuilder.init），
     * 否则阴影静态尺寸为 0。内容与补充的通用条目保持一致，避免两套口径。
     */
    private fun hookRawXmlProvider(helper: Class<*>): Int {
        val method = OemReflection.findMethod(helper, "getPackageRawConfigXml", String::class.java) ?: return 0
        return runCatching {
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.freedrag.rawxml")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed() as? String
                    if (!proceeded.isNullOrEmpty()) return@intercept proceeded
                    if (!configuration.snapshot.dragUnlockActive) return@intercept proceeded
                    if (environment.inGameMode) return@intercept proceeded
                    val packageName = hookCall.getArg(0) as? String
                    if (!isRewritable(packageName)) return@intercept proceeded
                    if (!isSelected(packageName)) return@intercept proceeded
                    buildGenericXml(packageName as String)
                }
            1
        }.getOrElse { exception ->
            ModuleLog.warn("DRAG_UNLOCK_RAWXML_HOOK_FAILED", exception)
            0
        }
    }

    private fun isRewritable(packageName: String?): Boolean =
        !packageName.isNullOrEmpty() && packageName !in EXCLUDED_PACKAGES

    /** 名单里的应用才生效；名单为空时 dragUnlockActive 已经为假，这里只做二次确认。 */
    private fun isSelected(packageName: String?): Boolean =
        packageName != null && configuration.snapshot.dragUnlockPackages.contains(packageName)

    /**
     * 在原有白名单末尾追加通用条目。
     *
     * 应用侧 findViewDragList 命中第一条即返回；追加在末尾等价于「原厂精确规则优先，
     * 未覆盖的页面才走通用规则」，不影响已按控件调优的应用。
     */
    private fun withGenericEntry(packageName: String, original: Any?): Any? {
        val packageType = packageClass ?: return original
        val activityType = activityClass ?: return original

        val merged = packageType.getDeclaredConstructor().newInstance()
        packageType.getMethod("setPackageName", String::class.java).invoke(merged, packageName)

        val originalWhite =
            original?.let {
                runCatching { it.javaClass.getMethod("getWhiteList").invoke(it) as? List<*> }
                    .getOrNull()
            }
        // 原厂已将该包登记得较为完整（大型应用常有 30 多个 Activity）时不再追加：
        // 追加操作为「每个 Activity 补一份 web 控件 + 末尾再挂一份通用条目」，条目数随
        // Activity 数线性膨胀，而 bind 载荷随 ApplicationInfo 一同下发。载荷达到 MB 级时
        // 应用会在 bindApplication 阶段反复被杀（error during bind）。
        // 这类大包的原厂规则本身已足够，追加收益远小于风险。
        if (originalWhite != null && originalWhite.size > MAX_APPEND_ACTIVITIES) {
            if (VerboseLog.enabled) {
                ModuleLog.debug(TAG) {
                    "DRAG_UNLOCK_SKIP_LARGE_" + packageName + "_base" + originalWhite.size
                }
            }
            return original
        }
        val whiteList = ArrayList<Any?>()
        if (originalWhite != null) {
            // 原厂条目先行克隆再补 web 控件：findViewDragList 命中第一条即返回；
            // 仅靠末尾通用条目无法覆盖「原厂已登记但未写 WebView」的页面
            // （浏览器为典型场景：文章页的 WebView 被原厂 Activity 规则挡住）。
            for (entry in originalWhite) whiteList.add(withWebViews(entry, activityType))
        }
        whiteList.add(buildGenericActivity(packageName, activityType))
        packageType.getMethod("setWhiteList", List::class.java).invoke(merged, whiteList)

        if (original != null) {
            runCatching {
                val black = original.javaClass.getMethod("getBlackList").invoke(original) as? List<*>
                if (black != null) {
                    packageType.getMethod("setBlackList", List::class.java)
                        .invoke(merged, ArrayList<Any?>(black))
                }
                val global = original.javaClass.getMethod("getConfigDragInfo").invoke(original)
                if (global != null) {
                    packageType.getMethod("setConfigDragInfo", global.javaClass)
                        .invoke(merged, global)
                }
            }
        }
        if (VerboseLog.enabled) {
            ModuleLog.debug(TAG) {
                "DRAG_UNLOCK_CONFIG_" + packageName + "_base" + (originalWhite?.size ?: 0) +
                    "_generic" + genericViews.size +
                    "_entries" + (whiteList.size + (originalWhite?.size ?: 0) * webViews.size)
            }
        }
        return merged
    }

    /**
     * 克隆原厂的 Activity 条目，并在其控件列表末尾补上 web 控件。
     *
     * 只补 web 这一类：原厂条目的属性（parent / brother / type / source）保持原样，
     * 追加项排在最后，已有规则优先级不变，只覆盖它没登记的网页控件。
     */
    private fun withWebViews(entry: Any?, activityType: Class<*>): Any? {
        if (entry == null) return null
        val existing =
            runCatching { entry.javaClass.getMethod("getViewDragInfoList").invoke(entry) as? List<*> }
                .getOrNull() ?: return entry
        val merged = ArrayList<Any?>(existing)
        merged.addAll(webViews)
        val clone = runCatching {
            activityType.getDeclaredConstructor().newInstance().also { copy ->
                val name = entry.javaClass.getMethod("getActivityName").invoke(entry) as? String
                activityType.getMethod("setActivityName", String::class.java).invoke(copy, name)
                activityType.getMethod("setViewDragInfoList", List::class.java).invoke(copy, merged)
            }
        }.getOrNull() ?: return entry
        return clone
    }

    private fun buildGenericActivity(packageName: String, activityType: Class<*>): Any {
        val activity = activityType.getDeclaredConstructor().newInstance()
        // 使用包名而非空串：应用侧判断 activityName 是否出现在窗口标题中（WindowManager 标题
        // 形如 "包名/Activity"），包名必然命中，且非空字符串不会在解析/传参时退化为 null。
        // 不可写空串：配置经 XML 重解析时空属性会被解析为 null，
        // findViewDragList 中 title.contains(null) 直接抛 NPE，应用在触摸时崩溃。
        activityType.getMethod("setActivityName", String::class.java).invoke(activity, packageName)
        activityType.getMethod("setViewDragInfoList", List::class.java)
            .invoke(activity, ArrayList<Any?>(genericViews))
        return activity
    }

    /** 按 (类名, 类型) 批量构造 ViewDragInfo；表尽量精简，见 CORE_VIEWS 注释。 */
    private fun buildGenericViews(
        source: List<Pair<String, String>>,
    ): List<Any> {
        val viewType = viewClass ?: return emptyList()
        val constructor = runCatching { viewType.getDeclaredConstructor() }.getOrNull() ?: return emptyList()
        val nameSetter =
            runCatching { viewType.getMethod("setViewName", String::class.java) }.getOrNull()
                ?: return emptyList()
        val typeSetter =
            runCatching { viewType.getMethod("setType", String::class.java) }.getOrNull()
                ?: return emptyList()
        return source.mapNotNull { (name, type) ->
            runCatching {
                constructor.newInstance().also {
                    nameSetter.invoke(it, name)
                    typeSetter.invoke(it, type)
                }
            }.getOrNull()
        }
    }

    /**
     * 合成原始 XML：**只用来让应用侧的 init 跑起来**，不参与匹配。
     *
     * preBindApplication 中存在分界：原始 XML 长度 ≥ 0x2000 会被压缩为 gz 下发，
     * 应用侧走「解压 + 重新解析」流程，并用解析结果**覆盖**注入侧传入的配置对象；
     * 小于 0x2000 时仅作为字符串保存，配置对象是唯一匹配依据。
     *
     * 因此此处刻意不将控件表写入 XML：写入必然超过 8KB，等于把匹配交给解析器
     * （属性缺失会被解析为 null，匹配必然失效）。保持短小，以配置对象为准。
     */
    private fun buildGenericXml(packageName: String): String = buildString {
        append("<packageConfig><whiteList><package name=\"")
        append(packageName)
        append("\"><activity name=\"")
        append(packageName)
        append("\"/></package></whiteList></packageConfig>")
    }

    private fun loadClass(loader: ClassLoader, name: String): Class<*>? =
        runCatching { loader.loadClass(name) }.getOrNull()
            ?: runCatching { Class.forName(name, false, loader) }.getOrNull()

    private companion object {
        const val TAG = "DragUnlock"
        const val HELPER_CLASS = "com.android.server.viewdrag.OplusViewDragRusHelper"
        const val PACKAGE_CLASS = "android.view.viewdrag.bean.PackageDragConfigInfo"
        const val ACTIVITY_CLASS = "android.view.viewdrag.bean.ActivityDragInfo"
        const val VIEW_CLASS = "android.view.viewdrag.bean.ViewDragInfo"

        /**
         * 原厂 Activity 条目超过这个数就不再追加。
         *
         * 注入侧的追加为「每个 Activity 补一份 web 控件表 + 末尾再挂一份通用条目」，
         * 条目数随 Activity 数线性膨胀；这些条目随 ApplicationInfo 进入 binder，
         * 超过 1MB 时应用会绑定失败。登记了
         * 如此多 Activity 的包，原厂覆盖已较完整，兜底收益远小于风险。
         */
        const val MAX_APPEND_ACTIVITIES = 8

        /**
         * 不参与「内容拖拽」的包。
         *
         * 桌面与系统界面以长按承担排序/编辑操作，其图标大量由 ImageView/TextView 承载；
         * 纳入白名单会与系统自身的长按手势冲突。设置页同理，长按条目易被误触。
         */
        val EXCLUDED_PACKAGES = setOf(
            "android",
            KnownPackages.SYSTEM_UI,
            "com.android.settings",
            KnownPackages.LAUNCHER,
            KnownPackages.LAUNCHER3,
            KnownPackages.OPLUS_LAUNCHER,
        )

        /**
         * 核心控件表（类名 → 拖拽类型）。
         *
         * **不要在此堆入长尾类名。** 该表随 ApplicationInfo 进入 binder，而应用发布
         * ContentProvider 时每个 ProviderInfo 均携带一份 ApplicationInfo，条目数会被
         * 「provider 数」放大。284 条通用控件 × 多个 provider 即超过 1MB 上限，
         * 应用在 Application.onCreate 阶段直接 abort（梦幻西游的 TransactionTooLargeException
         * 即由此产生）。仅保留覆盖面最高的文本/图片/网页控件。
         */
        val CORE_VIEWS = listOf(
            "TextView" to "text",
            "AppCompatTextView" to "text",
            "ImageView" to "image",
            "AppCompatImageView" to "image",
            "WebView" to "web",
            "X5WebView" to "web",
            "SimpleDraweeView" to "image",
            "CircleImageView" to "image",
            "ReactTextView" to "text",
            "ReactImageView" to "image",
        )

        /**
         * 追加到原厂 Activity 条目里的网页控件。
         *
         * 仅补充网页一类：浏览器文章页缺少的正是它。条目数会乘以 Activity 数，
         * 因此同样保持个位数。
         */
        val APPEND_VIEWS = listOf(
            "WebView" to "web",
            "X5WebView" to "web",
            "WebViewAndroid" to "web",
            "BrowserWebViewEx" to "web",
        )
    }
}
