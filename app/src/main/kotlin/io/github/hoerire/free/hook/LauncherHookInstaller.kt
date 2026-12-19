package io.github.hoerire.free.hook

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import io.github.hoerire.free.log.ModuleLog
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.gesture.AdaptiveCornerGestureConfig
import io.github.hoerire.free.gesture.CornerGestureConfig
import io.github.hoerire.free.gesture.CornerGestureEngine
import io.github.hoerire.free.gesture.CornerTriggerRegion
import io.github.hoerire.free.gesture.GestureAction
import io.github.hoerire.free.gesture.GesturePhase
import io.github.hoerire.free.platform.coloros.ColorOsLauncherInputTarget
import io.github.hoerire.free.platform.coloros.ColorOsPlatform
import io.github.hoerire.free.platform.coloros.RecentsFilterQuery
import java.io.File
import java.io.IOException
import java.lang.reflect.Field
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.runtime.ModuleEnvironmentState
import io.github.hoerire.free.runtime.OemReflection

/** ColorOS Quickstep 输入入口；命中角落的指针流从 DOWN 起不再进入系统手势链。 */
@SuppressLint("DiscouragedPrivateApi", "PrivateApi")
internal class LauncherHookInstaller(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    private val gestureEngine = CornerGestureEngine()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val environmentState = ModuleEnvironmentState(configuration) { code, exception ->
        ModuleLog.warn(code, exception)
    }
    /** 环境监听只挂一次；start 本身可重入，瞬时失败后由下次 DOWN 重试。 */
    private var environmentObserversBound = false
    private var activeConfig: CornerGestureConfig? = null
    private var activePointerId = -1
    private var suppressUntilTerminal = false
    private var pilfered = false
    private var inputMonitorField: Field? = null
    private var pilferPointers: ((Any) -> Unit)? = null
    private var lastClaimLogAt = -CLAIM_LOG_INTERVAL_MS
    private var lastPilferFailureAt = -PILFER_FAILURE_LOG_INTERVAL_MS

    private val installationStarted = AtomicBoolean(false)
    private val settingsSyncInstalled = AtomicBoolean(false)

    /** 最近一次挂过返回手势排除区的桌面根视图：设置一变就要按新开关重算一次。 */
    private var backGestureRoot: java.lang.ref.WeakReference<android.view.View>? = null
    private val backGestureObserverBound = AtomicBoolean(false)

    fun install(classLoader: ClassLoader, applicationInfo: ApplicationInfo) {
        if (!installationStarted.compareAndSet(false, true)) return
        val apk = File(applicationInfo.sourceDir)
        val cache = File(applicationInfo.dataDir, "code_cache/free/launcher-symbols")
        val settled = AtomicBoolean(false)
        val executor = Executors.newSingleThreadExecutor { task ->
            Thread(task, "Free-LauncherDex").apply { isDaemon = true }
        }
        val deadline = Runnable {
            if (settled.compareAndSet(false, true)) {
                executor.shutdownNow()
                ModuleLog.warn("LAUNCHER_DEX_RESOLUTION_TIMEOUT")
            }
        }
        mainHandler.postDelayed(deadline, RESOLUTION_TIMEOUT_MS)
        // 解析前的事件完整交给桌面；发布 Hook 后也只从下一次 DOWN 开始接管。
        executor.execute {
            try {
                val resolved = ColorOsLauncherInputTarget.resolve(classLoader, apk, cache) { code, exception ->
                    ModuleLog.forward(if (exception == null) Log.INFO else Log.WARN, code, exception)
                }
                mainHandler.post {
                    if (settled.compareAndSet(false, true)) {
                        mainHandler.removeCallbacks(deadline)
                        installResolved(resolved)
                    }
                }
            } catch (caught: ReflectiveOperationException) {
                ModuleLog.warn("LAUNCHER_CORNER_INPUT_TARGET_UNAVAILABLE", caught)
            } catch (caught: IOException) {
                ModuleLog.warn("LAUNCHER_DEX_IO_FAILED", caught)
            } catch (caught: RuntimeException) {
                ModuleLog.warn("LAUNCHER_DEX_RESOLUTION_FAILED", caught)
            } catch (caught: LinkageError) {
                ModuleLog.warn("LAUNCHER_CORNER_INPUT_TARGET_LINKAGE_FAILED", caught)
            } finally {
                mainHandler.post {
                    if (settled.compareAndSet(false, true)) mainHandler.removeCallbacks(deadline)
                }
            }
            // 最近任务卡片过滤：与底角手势互不依赖，失败只影响这个开关。
            runCatching { installRecentsCardFilter(apk, classLoader) }
                .onFailure { ModuleLog.warn("LAUNCHER_RECENTS_FILTER_FAILED", it as? RuntimeException) }
        }
        // 这里只跑这一项任务，跑完线程即退出，不留线程池也不做重试。
        executor.shutdown()
        // 桌面支持：允许系统侧滑手势在桌面生效，从而显示系统原生的侧滑预览。
        // 只去掉桌面根视图的全屏手势排除，不改动任何触摸事件与返回键路径。
        runCatching { installDesktopBackGestureBridge(classLoader) }
            .onFailure { ModuleLog.warn("LAUNCHER_BACK_EXCLUSION_HOOK_FAILED", it as? RuntimeException) }
    }

    /**
     * 桌面支持开启时，撤掉桌面根视图发布的「全屏系统手势排除区」。
     *
     * ColorOS 桌面在正常主屏状态会调用 OplusLauncherRootView.setDisallowBackGesture
     * 将整块根视图排除在系统手势之外；SystemUI 的侧滑检测据此拒绝整条边缘手势，
     * 因此桌面上既无系统预览也不会开始返回手势。此处仅在模块「桌面支持」生效时
     * 清空排除区，由 SystemUI 自行绘制原生侧滑预览；桌面返回动作仍由 system_server
     * 输入监视器判定与执行，SystemUI 侧仅负责预览与方向提示，不重复触发动作。
     */
    private fun installDesktopBackGestureBridge(classLoader: ClassLoader) {
        val oplusRootClass =
            runCatching { classLoader.loadClass("com.android.launcher3.OplusLauncherRootView") }.getOrNull()
        val rootClass =
            oplusRootClass
                ?: runCatching { classLoader.loadClass("com.android.launcher3.LauncherRootView") }.getOrNull()
                ?: run {
                    ModuleLog.warn("LAUNCHER_BACK_EXCLUSION_TARGET_UNAVAILABLE", null)
                    return
                }
        val setDisallowMethod =
            runCatching {
                rootClass
                    .getDeclaredMethod("setDisallowBackGesture", Boolean::class.javaPrimitiveType)
                    .apply { isAccessible = true }
            }.getOrNull()
        if (setDisallowMethod == null) {
            ModuleLog.warn("LAUNCHER_BACK_EXCLUSION_METHOD_UNAVAILABLE", null)
            return
        }
        val updateMethod =
            oplusRootClass?.let { cls ->
                runCatching {
                    cls.getDeclaredMethod("updateSystemGestureExclusionRects").apply { isAccessible = true }
                }.getOrNull()
            }
        if (updateMethod != null) {
            runCatching {
                module
                    .hook(updateMethod)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.launcher.back_exclusion_update")
                    .intercept { hookCall ->
                        val proceeded = hookCall.proceed()
                        val view = hookCall.thisObject as? View ?: return@intercept proceeded
                        if (desktopBackExclusionAllowed(view)) {
                            runCatching { view.setSystemGestureExclusionRects(emptyList()) }
                        }
                        proceeded
                    }
            }.onFailure { ModuleLog.warn("LAUNCHER_BACK_EXCLUSION_UPDATE_HOOK_FAILED", it) }
        }
        module
            .hook(setDisallowMethod)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.launcher.back_exclusion_state")
            .intercept { hookCall ->
                val proceeded = hookCall.proceed()
                val view = hookCall.thisObject as? View ?: return@intercept proceeded
                runCatching {
                    backGestureRoot = java.lang.ref.WeakReference(view)
                    // 桌面进程尽早挂上设置同步：切回桌面时才能拿到最新的「桌面支持」开关。
                    installSettingsSync(view.context)
                    applyLauncherBackExclusion(view)
                }.onFailure { ModuleLog.warn("LAUNCHER_BACK_EXCLUSION_APPLY_FAILED", it as? RuntimeException) }
                proceeded
            }
        ModuleLog.info("LAUNCHER_BACK_EXCLUSION_HOOK_INSTALLED")
    }

    /** 桌面支持生效且当前不是「启动过渡期强制隐藏返回」时才撤掉排除区。 */
    private fun desktopBackExclusionAllowed(view: View): Boolean {
        val settings = configuration.snapshot
        if (!ColorOsPlatform.isColorOs17OrNewer) return false
        if (!settings.predictiveBackDesktopEffective) return false
        val forceHide = OemReflection.readField(view, "mForceHideBackArrow") as? Boolean ?: false
        return !forceHide
    }

    /**
     * 按桌面根视图当前状态与模块开关设置排除区。
     *
     * 桌面开启支持时清空排除区；关闭时按桌面自身维护的 mLastBackGestureState 与
     * mSystemGestureSettings 还原原有的整屏/双边距排除区。桌面调用可能因状态未变
     * 提前返回，因此此处不能依赖其内部再次调用刷新方法。
     */
    private fun applyLauncherBackExclusion(view: View) {
        if (desktopBackExclusionAllowed(view)) {
            view.setSystemGestureExclusionRects(emptyList())
            return
        }
        val lastState = OemReflection.readField(view, "mLastBackGestureState") as? Boolean
        if (lastState == false) {
            view.setSystemGestureExclusionRects(emptyList())
            return
        }
        if (lastState == null) {
            val disallow = OemReflection.readField(view, "mDisallowBackGesture") as? Boolean ?: false
            val forceHide = OemReflection.readField(view, "mForceHideBackArrow") as? Boolean ?: false
            view.setSystemGestureExclusionRects(
                if (disallow || forceHide) fullScreenRect(view) else emptyList(),
            )
            return
        }
        val systemGestureSettings = OemReflection.readField(view, "mSystemGestureSettings") as? Int ?: 3
        val staticFieldName =
            if (systemGestureSettings != 3) "SYSTEM_GESTURE_EXCLUSION_RECT" else "GESTURE_EXCLUSION_RECT"
        val rects = launcherExclusionRects(view, staticFieldName) ?: fullScreenRect(view)
        view.setSystemGestureExclusionRects(rects)
    }

    @Suppress("UNCHECKED_CAST")
    private fun launcherExclusionRects(view: View, fieldName: String): List<android.graphics.Rect>? {
        var type: Class<*>? = view.javaClass
        while (type != null && type != View::class.java) {
            val current: Class<*> = type
            val field = runCatching { current.getDeclaredField(fieldName) }.getOrNull()
            if (field != null) {
                field.isAccessible = true
                return runCatching { field.get(null) as? List<android.graphics.Rect> }.getOrNull()
            }
            type = current.superclass
        }
        return null
    }

    private fun fullScreenRect(view: View): List<android.graphics.Rect> =
        listOf(android.graphics.Rect(0, 0, view.width, view.height))

    private fun installResolved(target: ColorOsLauncherInputTarget) {
        try {
            inputMonitorField = target.monitorField
            pilferPointers = { wrapper ->
                try {
                    target.pilferMethod.invoke(wrapper)
                } catch (caught: InvocationTargetException) {
                    throw caught.targetException
                }
            }
            module
                .hook(target.inputMethod)
                .setPriority(XposedInterface.PRIORITY_HIGHEST)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.launcher.corner_input_owner")
                .intercept { hookCall ->
                    val motion = hookCall.getArg(0) as? MotionEvent
                        ?: return@intercept hookCall.proceed()
                    val hostContext = hookCall.thisObject as? Context
                        ?: return@intercept hookCall.proceed()
                    if (shouldSuppress(hostContext, motion)) {
                        null
                    } else {
                        hookCall.proceed()
                    }
                }
            ModuleLog.info("LAUNCHER_CORNER_INPUT_HOOK_INSTALLED")
        } catch (caught: IllegalArgumentException) {
            ModuleLog.warn("LAUNCHER_CORNER_INPUT_HOOK_REJECTED", caught)
        } catch (caught: LinkageError) {
            ModuleLog.warn("LAUNCHER_CORNER_INPUT_TARGET_LINKAGE_FAILED", caught)
        }
    }

    /**
     * 最近任务里隐藏小窗卡片。
     *
     * 列表由桌面拼装，过滤点亦在桌面进程内；此处仅将「当前为小窗的任务」这一判定
     * 接入桌面过滤器：命中返回 true（不显示该卡片），其余原样交给桌面。
     */
    private fun installRecentsCardFilter(apk: File, classLoader: ClassLoader) {
        try {
            val filter = RecentsFilterQuery.resolve(classLoader, apk)
            module
                .hook(filter)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.launcher.recents_hide")
                .intercept { hookCall ->
                    if (!configuration.snapshot.hideZoomInRecentsEffective) {
                        return@intercept hookCall.proceed()
                    }
                    val grouped = hookCall.getArg(2)
                    if (grouped != null && isSmallWindowGroup(grouped)) {
                        true
                    } else {
                        hookCall.proceed()
                    }
                }
            ModuleLog.info("LAUNCHER_RECENTS_FILTER_HOOK_INSTALLED")
        } catch (caught: ReflectiveOperationException) {
            ModuleLog.warn("LAUNCHER_RECENTS_FILTER_UNAVAILABLE", caught)
        } catch (caught: LinkageError) {
            ModuleLog.warn("LAUNCHER_RECENTS_FILTER_LINKAGE_FAILED", caught)
        } catch (caught: RuntimeException) {
            ModuleLog.warn("LAUNCHER_RECENTS_FILTER_FAILED", caught)
        }
    }

    /** 一组卡片里任意一个任务是「小窗」就整组不显示。 */
    private fun isSmallWindowGroup(grouped: Any): Boolean =
        taskInfosOf(grouped).any(::isSmallWindowTask)

    /** GroupedTaskInfo 里无参、返回 TaskInfo 的方法就是组内任务（主任务与分屏副任务）。 */
    private fun taskInfosOf(grouped: Any): List<android.app.TaskInfo> =
        grouped.javaClass.methods.mapNotNull { method ->
            if (method.parameterCount != 0 || method.returnType != android.app.TaskInfo::class.java) {
                return@mapNotNull null
            }
            runCatching { method.invoke(grouped) as? android.app.TaskInfo }.getOrNull()
        }

    /**
     * 是否处于小窗形态。
     *
     * ColorOS 的小窗任务在任务栈里窗口模式仍报全屏，所以先排除分屏，再看：
     * 1. 窗口模式是自由窗（5）；
     * 2. 任务配置里的窗口边界明显小于可用最大边界；
     * 3. 厂商状态位（小窗/迷你窗/悬浮等非普通、非分屏取值）。
     */
    private fun isSmallWindowTask(taskInfo: android.app.TaskInfo): Boolean {
        val mode = runCatching {
            taskInfo.javaClass.getMethod("getWindowingMode").invoke(taskInfo) as? Int
        }.getOrNull() ?: 0
        if (mode == WINDOWING_MODE_SPLIT_PRIMARY || mode == WINDOWING_MODE_SPLIT_SECONDARY) {
            return false
        }
        if (mode == WINDOWING_MODE_FREEFORM) return true
        val configuration = runCatching {
            taskInfo.javaClass.getField("configuration").get(taskInfo)
                as? android.content.res.Configuration
        }.getOrNull()
        if (configuration != null) {
            val window = runCatching {
                configuration.javaClass.getField("windowConfiguration").get(configuration)
            }.getOrNull()
            val bounds = rectOf(window, "getBounds")
            val max = rectOf(window, "getMaxBounds")
            if (bounds != null && max != null &&
                max.width() > 0 && max.height() > 0 &&
                (bounds.width() < max.width() * BOUNDS_WIDTH_RATIO ||
                    bounds.height() < max.height() * BOUNDS_HEIGHT_RATIO)
            ) {
                return true
            }
        }
        val state = flexibleState(taskInfo)
        return state != null && state != FLEXIBLE_STATE_IDLE && state != FLEXIBLE_STATE_TILING
    }

    private fun rectOf(owner: Any?, method: String): android.graphics.Rect? = runCatching {
        val target = owner ?: return null
        target.javaClass.getMethod(method).invoke(target) as? android.graphics.Rect
    }.getOrNull()

    /** 厂商加在 TaskInfo extras 里的窗口形态；读不到返回 null。 */
    private fun flexibleState(taskInfo: android.app.TaskInfo): Int? = runCatching {
        val field = taskInfo.javaClass.getField("mOplusExtraBundle")
        val bundle = field.get(taskInfo) as? android.os.Bundle ?: return null
        if (!bundle.containsKey(KEY_FLEXIBLE_STATE)) return null
        bundle.getInt(KEY_FLEXIBLE_STATE)
    }.getOrNull()

    private fun shouldSuppress(owner: Context, event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            resetStream()
            val config = createEligibleConfig(owner, event) ?: return false
            activePointerId = event.getPointerId(0)
            gestureEngine.down(activePointerId, event.rawX, event.rawY, config)
            if (gestureEngine.phase == GesturePhase.Armed) {
                activeConfig = config
                suppressUntilTerminal = true
                return true
            }
            resetStream()
            return false
        }
        if (!suppressUntilTerminal) return false

        if (!environmentState.isGestureAllowed()) cancelClaim()

        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val config = activeConfig
                val pointerIndex = event.findPointerIndex(activePointerId)
                if (config != null && pointerIndex >= 0) {
                    val action =
                        gestureEngine.move(
                            pointerId = activePointerId,
                            pointerCount = event.pointerCount,
                            x = event.getRawX(pointerIndex),
                            y = event.getRawY(pointerIndex),
                            config = config,
                        )
                    // 只接管已识别的斜向角区手势，普通点击、水平拖动和系统上滑不抢流。
                    if (!pilfered && event.pointerCount == 1 && action is GestureAction.Activate) {
                        pilfered = forcePilferPointers(owner)
                        if (pilfered) logClaimed()
                    }
                } else {
                    gestureEngine.cancel()
                }
            }

            MotionEvent.ACTION_POINTER_DOWN -> cancelClaim()

            MotionEvent.ACTION_UP -> {
                gestureEngine.up(event.getPointerId(event.actionIndex))
                resetStream()
            }

            MotionEvent.ACTION_CANCEL -> resetStream()

            else -> Unit
        }
        return true
    }

    private fun createEligibleConfig(
        owner: Context,
        event: MotionEvent,
    ): CornerGestureConfig? {
        if (event.actionMasked != MotionEvent.ACTION_DOWN) return null
        // 无条件挂载设置通道：若仅在「模块未启用」时注册广播接收器，桌面进程
        // 开启模块时将收不到后续设置推送；关闭「启用交互」后
        // 仍持有启动时的旧快照继续抢占底角输入。方法内部具备幂等保护，重复调用无额外代价。
        installSettingsSync(owner)
        val settings = configuration.snapshot
        if (!settings.enabled) return null
        // 「启用交互」关闭即整套底角手势关闭：桌面侧也不再接管上滑与菜单呼出。
        if (!settings.cornerInteractionActive || !configuration.isAvailable) return null
        if (!event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN)) return null
        val singleFinger = event.pointerCount == 1 && event.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER
        if (!singleFinger) return null
        startEnvironment(owner)
        if (!environmentState.isGestureAllowed(refreshKeyguard = true)) return null

        val metrics = owner.resources.displayMetrics
        val width = metrics.widthPixels.toFloat()
        val height = metrics.heightPixels.toFloat()
        if (width <= 0f || height <= 0f) return null
        return AdaptiveCornerGestureConfig.create(
            displayWidth = width,
            displayHeight = height,
            touchSlop = ViewConfiguration.get(owner).scaledTouchSlop.toFloat(),
            density = metrics.density,
            triggerRangeDp = settings.cornerTriggerRangeDp,
            leftEnabled = settings.leftCornerEnabled,
            rightEnabled = settings.rightCornerEnabled,
        ).takeIf { config ->
            CornerTriggerRegion.detectSide(
                x = event.rawX,
                y = event.rawY,
                displayWidth = config.displayWidth,
                displayHeight = config.displayHeight,
                radius = config.triggerRadius,
                leftEnabled = config.leftEnabled,
                rightEnabled = config.rightEnabled,
            ) != null
        }
    }

    private fun resetStream() {
        gestureEngine.cancel()
        activeConfig = null
        activePointerId = -1
        suppressUntilTerminal = false
        pilfered = false
    }

    private fun startEnvironment(owner: Context) {
        val start = {
            // start 可重入：已运行直接返回；瞬时失败时内部已回滚 running，
            // 下次 DOWN 再试，不得一次失败后永久 ENV_UNAVAILABLE。
            environmentState.start(owner)
            if (!environmentObserversBound) {
                environmentObserversBound = true
                environmentState.observe {
                    if (!environmentState.isGestureAllowed()) cancelClaim()
                }
                configuration.observe {
                    mainHandler.post {
                        // 环境不允许或「启用交互」已关闭时，须立即放弃已接管的事件流。
                        if (!environmentState.isGestureAllowed() ||
                            !configuration.snapshot.cornerInteractionActive
                        ) {
                            cancelClaim()
                        }
                    }
                }
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) start() else mainHandler.post { start() }
    }

    private fun cancelClaim() {
        gestureEngine.cancel()
        activeConfig = null
        // 已拦截 DOWN 的旧事件流继续收尾，不得将缺少 DOWN 的 MOVE/UP 交回桌面。
    }

    private fun forcePilferPointers(owner: Context): Boolean {
        return try {
            val monitor = inputMonitorField?.get(owner) ?: return false
            val pilfer = pilferPointers ?: return false
            pilfer(monitor)
            true
        } catch (caught: ReflectiveOperationException) {
            logPilferFailure(caught)
            false
        } catch (caught: RuntimeException) {
            logPilferFailure(caught)
            false
        }
    }

    private fun logPilferFailure(exception: Throwable) {
        val timestamp = SystemClock.uptimeMillis()
        if (timestamp - lastPilferFailureAt < PILFER_FAILURE_LOG_INTERVAL_MS) return
        lastPilferFailureAt = timestamp
        ModuleLog.warn("LAUNCHER_CORNER_INPUT_PILFER_FAILED", exception)
    }

    private fun logClaimed() {
        val timestamp = SystemClock.uptimeMillis()
        if (timestamp - lastClaimLogAt < CLAIM_LOG_INTERVAL_MS) return
        lastClaimLogAt = timestamp
        ModuleLog.info("LAUNCHER_CORNER_INPUT_CLAIMED")
    }

    /**
     * 接收模块应用的设置变更广播并重读远程偏好。
     *
     * 桌面进程仅在底角按下时读取设置；不重读将一直持有开机时的快照。
     * 广播中的整份快照由 SystemUI / 侧边栏等已校验身份的作用域进程消费。
     */
    /**
     * 设置同步：统一入口负责注册时机、幂等与发送方校验。
     *
     * 这里保留一个本地标记，只用来避免每次触摸都重复调用（注册本身也是幂等的）。
     */
    private fun installSettingsSync(context: android.content.Context) {
        if (settingsSyncInstalled.compareAndSet(false, true)) {
            // 「桌面支持」等开关仅影响排除区，桌面自身不会因此重新计算：
            // 快照变更后即按新开关重算最近的根视图，无需等待下次回到桌面。
            backGestureObserverBound.set(true)
            configuration.observe { _ ->
                mainHandler.post {
                    val view = backGestureRoot?.get() ?: return@post
                    runCatching { applyLauncherBackExclusion(view) }
                        .onFailure {
                            ModuleLog.warn("LAUNCHER_BACK_EXCLUSION_REFRESH_FAILED", it as? RuntimeException)
                        }
                }
            }
        }
        SettingsPushRegistrar.install(context, configuration, "LAUNCHER")
    }

    private companion object {

        const val WINDOWING_MODE_FREEFORM = 5
        const val WINDOWING_MODE_SPLIT_PRIMARY = 3
        const val WINDOWING_MODE_SPLIT_SECONDARY = 4
        const val BOUNDS_WIDTH_RATIO = 0.98f
        const val BOUNDS_HEIGHT_RATIO = 0.90f
        const val KEY_FLEXIBLE_STATE = "key_flexible_task_state"
        const val FLEXIBLE_STATE_IDLE = 0
        const val FLEXIBLE_STATE_TILING = 9

        const val RESOLUTION_TIMEOUT_MS = 10_000L
        const val CLAIM_LOG_INTERVAL_MS = 2_000L
        const val PILFER_FAILURE_LOG_INTERVAL_MS = 10_000L
    }

}
