package io.github.hoerire.free.platform.coloros.floatpanel

import android.content.Context
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.SurfaceView
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.hook.system.TaskCloseGuard
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.hook.float.FloatOpenOrientationRuntime
import io.github.hoerire.free.logic.window.FloatOpenOrientationRules
import io.github.hoerire.free.logic.window.FloatPanelCard
import io.github.hoerire.free.logic.window.FloatPanelEdgeLayout
import io.github.hoerire.free.logic.window.FloatPanelLiveRules
import io.github.hoerire.free.platform.coloros.core.ColorOsPlatform
import io.github.hoerire.free.platform.coloros.freeform.ColorOsFreeformTaskReader
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.runtime.ProcessConfiguration
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap

/**
 * 浮标收纳实时画面（只读预览路线）的 in-process 入口与平台实现。
 *
 * 产品定位：灵动窗口核心是面板打开时能看到后台挂机应用的实时画面，并可点卡片切回前台；
 * 悬浮 UI 只负责收纳。因此实时画面必须**安全只读、仅在面板可见期存在**：
 *
 * 1. 只在面板可见期间，为面板里每张 liveAllowed 卡片的任务建立只读预览记录（含屏内/前台/
 *    自由浮窗任务与后台/贴边/挂机任务）；
 * 2. 所有卡片（屏内/前台/后台/贴边）都先尝试多源只读 mirrorSurface（Task 容器 / 窗口客户端根
 *    VRI Surface / 窗口容器），镜像直接跟随 SurfaceFlinger 刷新率（最高 165Hz），每 500ms 巡检只
 *    校验/重建失效源；镜像全部源失败或不可用时回退高帧率 captureLayers 抓帧/动态快照刷新；
 * 3. 绝不调用 exitFlexibleTask 的屏幕外 KEEP/REVIVE、绝不 resize/reparent/隐藏系统任务、
 *    绝不直接改写 WMS 焦点（setFocusedApp/updateFocusedWindowLocked/resumeFocusedTasksTopActivities）、
 *    绝不调用 startHomeActivity、绝不改写 WindowState 触摸区域、绝不跳过系统转场；
 * 4. 面板隐藏立即清空实时记录、解除镜像层与重试任务，不残留任何屏幕外 flexible/隐藏任务；
 * 5. 抓帧管理器按指数退避重试并在失败时回退动态静态快照/图标，不永久降级，
 *    绝不干扰系统焦点、输入法、触摸与桌面启动。
 *
 * 线程：live/mirror 表为并发 Map（钩子/面板线程共享）；窗口/镜像绑定在主线程；
 * 任何异常只记日志，不向宿主抛出。
 */
internal object FloatPanelLiveRuntime {

    @Volatile
    private var manager: FloatPanelLiveManager? = null

    @Volatile
    private var active: Boolean = false

    fun attach(value: FloatPanelLiveManager) {
        manager = value
        refreshActive()
    }

    fun detach() {
        manager = null
        active = false
    }

    fun refreshActive() {
        active = runCatching { manager?.isEnabledNow() == true }.getOrDefault(false)
    }

    fun isActive(): Boolean = active && manager != null

    // ---- 兼容旧入口：实时路线已停用任何系统任务/焦点/触摸改写，全部为安全空实现 ----

    /** exitFlexibleTask 钩子已停用：永不吞掉系统退出，也绝不保持屏幕外 flexible。 */
    fun handleExit(
        task: Any,
        controller: Any,
        transition: Int,
        exitFreeFormStack: Boolean,
        sourceFrom: Int,
    ): Boolean = false

    fun isLiveTask(taskId: Int): Boolean = manager?.isLiveTask(taskId) == true

    /** 该 live 任务是否允许只读镜像（所有卡片均尝试多源镜像，失败时由抓帧/动态快照兜底）。 */
    fun isMirrorAllowed(taskId: Int): Boolean = manager?.isMirrorAllowed(taskId) == true

    /** 不再存在屏幕外 flexible live 任务/复活待办（兼容旧调用点，恒 false）。 */
    fun isOffscreenLiveTask(taskId: Int): Boolean = false

    fun isRevivePending(taskId: Int): Boolean = false

    fun shouldSkipFloatOpen(taskId: Int): Boolean = false

    fun onFloatHandleRemove(taskId: Int, removeFlag: Int): Boolean = false

    fun onTaskBeforeFront(task: Any) {}

    fun onTaskBeforeFlexibleChange(task: Any) {}

    fun onLauncherFullscreenLaunch(task: Any): Boolean = false

    fun onDisplayChanged(task: Any): Boolean = false

    fun injectLaunchInsensible(options: Any, flexibleTaskInfo: Any?) {}

    // ---- 面板侧入口（主线程） ----

    fun onPanelShown(liveCards: List<FloatPanelCard>) {
        runCatching {
            refreshActive()
            manager?.onPanelShown(liveCards)
        }.onFailure { ModuleLog.warn("FLOAT_PANEL_LIVE_PANEL_SHOW_FAILED", it) }
    }

    fun onPanelHidden() {
        runCatching {
            manager?.onPanelHidden()
            refreshActive()
        }.onFailure { ModuleLog.warn("FLOAT_PANEL_LIVE_PANEL_HIDE_FAILED", it) }
    }

    fun prepareForOpen(taskId: Int) {
        runCatching { manager?.prepareForOpen(taskId) }
            .onFailure { ModuleLog.warn("FLOAT_PANEL_LIVE_OPEN_FAILED_task" + taskId, it) }
    }

    fun prepareForClose(taskId: Int) {
        runCatching { manager?.prepareForClose(taskId) }
            .onFailure { ModuleLog.warn("FLOAT_PANEL_LIVE_CLOSE_FAILED_task" + taskId, it) }
    }

    fun onSettingsChanged(snapshot: ModuleSettingsSnapshot) {
        runCatching {
            refreshActive()
            manager?.onSettingsChanged(snapshot)
        }.onFailure { ModuleLog.warn("FLOAT_PANEL_LIVE_SETTINGS_FAILED", it) }
    }

    fun bindMirror(taskKey: String, taskId: Int, surfaceView: SurfaceView, width: Int, height: Int) {
        runCatching { manager?.bindMirror(taskKey, taskId, surfaceView, width, height) }
            .onFailure { ModuleLog.warn("FLOAT_PANEL_LIVE_BIND_FAILED_task" + taskId, it) }
    }

    fun unbindMirror(taskKey: String, surfaceView: SurfaceView?) {
        runCatching { manager?.unbindMirror(taskKey, surfaceView) }
            .onFailure { ModuleLog.warn("FLOAT_PANEL_LIVE_UNBIND_FAILED", it) }
    }

    fun isMirrorBound(taskKey: String): Boolean = manager?.isMirrorBound(taskKey) == true

    fun isMirrorUsable(taskId: Int): Boolean = manager?.isMirrorUsable(taskId) == true

    /** 面板可见期间周期巡检（主线程）：清理已失效 live，并补齐所有卡片只读预览与镜像资格。 */
    fun onPanelTick() {
        if (!isActive()) return
        runCatching { manager?.onPanelTick() }
            .onFailure { ModuleLog.warn("FLOAT_PANEL_LIVE_TICK_FAILED", it) }
    }
}

/**
 * 横屏任务识别（只读）：用于灵动窗口预览方向/裁剪与镜像策略。
 * 依据优先级：bounds 横竖 → 浮标信息 appOrientation（已由方向修正写入）→ Activity 请求方向 →
 * 静态声明方向 → 最近上报配置 → 任务当前 configuration；任何指向横屏即按横屏处理。
 */
internal object FloatPanelLiveOrientation {
    private val LANDSCAPE_REQUESTS = setOf(0, 6, 8, 11)
    private val PORTRAIT_REQUESTS = setOf(1, 7, 9)
    private val TOP_ACTIVITY_METHODS =
        listOf("getTopMostActivity", "topRunningActivity", "getTopNonFinishingActivity", "getRootActivity")
    private val LAST_REPORTED_FIELDS =
        listOf(
            "mLastReportedConfigurations",
            "lastReportedConfigurations",
            "mLastReportedConfiguration",
            "lastReportedConfiguration",
        )
    private val CONFIG_HOLDER_FIELDS =
        listOf("mOverrideConfig", "overrideConfig", "mGlobalConfig", "globalConfig", "mConfiguration", "configuration")

    fun isLandscape(task: Any?, taskId: Int = -1, windowController: Any? = null): Boolean {
        if (task == null) return false
        val bounds =
            runCatching { OemReflection.callNoArg(task, "getBounds") as? Rect }.getOrNull()
        if (bounds != null && bounds.width() > bounds.height()) return true
        val surface =
            runCatching { OemReflection.callNoArg(task, "getSurfaceControl") }.getOrNull()
        val surfaceW =
            runCatching { OemReflection.callNoArg(surface, "getWidth") as? Int }.getOrNull() ?: 0
        val surfaceH =
            runCatching { OemReflection.callNoArg(surface, "getHeight") as? Int }.getOrNull() ?: 0
        if (surfaceW > surfaceH) return true
        val handle = handleAppOrientation(taskId, windowController)
        if (handle == FloatOpenOrientationRules.LANDSCAPE) return true
        val requested = runCatching { FloatOpenOrientationRuntime.requestedOrientationOfTask(task) }.getOrNull()
        requested?.let {
            if (it in LANDSCAPE_REQUESTS) return true
            if (it in PORTRAIT_REQUESTS) return false
        }
        val declared = declaredOrientation(task)
        declared?.let {
            if (it in LANDSCAPE_REQUESTS) return true
            if (it in PORTRAIT_REQUESTS) return false
        }
        lastReportedOrientation(task)?.let { holder ->
            val orientation = orientationFromConfigHolder(holder)
            if (orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE) return true
        }
        configurationOrientation(task)?.let { orientation ->
            if (orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE) return true
        }
        return false
    }

    private fun handleAppOrientation(taskId: Int, windowController: Any?): Int? {
        if (taskId <= 0) return null
        val type =
            runCatching {
                Class.forName(
                    "com.android.server.wm.FloatHandleController",
                    false,
                    windowController?.javaClass?.classLoader,
                )
            }.getOrNull() ?: return null
        val controller =
            runCatching {
                type.getDeclaredMethod("getInstance").apply { isAccessible = true }.invoke(null)
            }.getOrNull() ?: return null
        val info =
            runCatching {
                OemReflection.findMethodByArity(controller.javaClass, "getFloatHandleInfo", 1)
                    ?.invoke(controller, taskId)
            }.getOrNull() ?: return null
        return OemReflection.readField(info, "appOrientation") as? Int
    }

    private fun topActivityOf(task: Any): Any? {
        for (name in TOP_ACTIVITY_METHODS) {
            val activity = OemReflection.callNoArg(task, name)
            if (activity != null) return activity
        }
        return null
    }

    private fun declaredOrientation(task: Any): Int? {
        val activity = topActivityOf(task) ?: return null
        val info =
            OemReflection.readField(activity, "info")
                ?: OemReflection.readField(activity, "mActivityInfo")
                ?: return null
        return OemReflection.readField(info, "screenOrientation") as? Int
    }

    private fun lastReportedOrientation(task: Any): Any? {
        for (name in LAST_REPORTED_FIELDS) {
            OemReflection.readField(task, name)?.let { return it }
            val activity = topActivityOf(task) ?: continue
            OemReflection.readField(activity, name)?.let { return it }
        }
        return null
    }

    private fun orientationFromConfigHolder(holder: Any): Int? {
        (OemReflection.readField(holder, "orientation") as? Int)
            ?.takeIf {
                it == android.content.res.Configuration.ORIENTATION_PORTRAIT ||
                    it == android.content.res.Configuration.ORIENTATION_LANDSCAPE
            }
            ?.let { return it }
        for (name in CONFIG_HOLDER_FIELDS) {
            val config = OemReflection.readField(holder, name) ?: continue
            val orientation = OemReflection.readField(config, "orientation") as? Int
            if (orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT ||
                orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
            ) {
                return orientation
            }
        }
        return null
    }

    private fun configurationOrientation(task: Any): Int? {
        val config =
            OemReflection.callNoArg(task, "getConfiguration")
                ?: OemReflection.readField(task, "mOverrideConfig")
                ?: OemReflection.readField(task, "mConfiguration")
                ?: return null
        return orientationFromConfigHolder(config)
    }
}

/** 镜像层反射桥：SurfaceControl.mirrorSurface + Transaction 操作（隐藏 API，全部反射）。 */
internal class FloatPanelMirrorBridge private constructor(loader: ClassLoader) {

    private val surfaceControlClass: Class<*> =
        Class.forName("android.view.SurfaceControl", false, loader)
    private val transactionClass: Class<*> =
        Class.forName("android.view.SurfaceControl" + '$' + "Transaction", false, loader)
    private val transactionCtor =
        transactionClass.getDeclaredConstructor().apply { isAccessible = true }
    private val mirrorMethod: Method =
        OemReflection.findMethod(surfaceControlClass, "mirrorSurface", surfaceControlClass)
            ?: throw NoSuchMethodException("SurfaceControl.mirrorSurface")
    private val isValidMethod: Method =
        OemReflection.findMethod(surfaceControlClass, "isValid")
            ?: throw NoSuchMethodException("SurfaceControl.isValid")
    private val widthMethod: Method? = OemReflection.findMethod(surfaceControlClass, "getWidth")
    private val heightMethod: Method? = OemReflection.findMethod(surfaceControlClass, "getHeight")
    private val releaseMethod: Method? = OemReflection.findMethod(surfaceControlClass, "release")
    private val reparent: Method =
        method("reparent", surfaceControlClass, surfaceControlClass)
    private val setPosition: Method =
        method("setPosition", surfaceControlClass, Float::class.javaPrimitiveType!!, Float::class.javaPrimitiveType!!)
    private val setMatrix: Method =
        method(
            "setMatrix",
            surfaceControlClass,
            Float::class.javaPrimitiveType!!,
            Float::class.javaPrimitiveType!!,
            Float::class.javaPrimitiveType!!,
            Float::class.javaPrimitiveType!!,
        )
    private val setWindowCrop: Method =
        method("setWindowCrop", surfaceControlClass, Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!)
    private val setCornerRadius: Method? =
        OemReflection.findMethod(
            transactionClass,
            "setCornerRadius",
            surfaceControlClass,
            Float::class.javaPrimitiveType!!,
        )
    private val setAlpha: Method? =
        OemReflection.findMethod(
            transactionClass,
            "setAlpha",
            surfaceControlClass,
            Float::class.javaPrimitiveType!!,
        )
    private val showMethod: Method = method("show", surfaceControlClass)
    private val removeMethod: Method = method("remove", surfaceControlClass)
    private val applyMethod: Method = method("apply")

    private fun method(name: String, vararg types: Class<*>): Method =
        OemReflection.findMethod(transactionClass, name, *types)
            ?: throw NoSuchMethodException("Transaction." + name)

    fun newTransaction(): Any? = runCatching { transactionCtor.newInstance() }.getOrNull()

    fun mirrorSurface(source: Any): Any? =
        runCatching { mirrorMethod.invoke(null, source) }.getOrNull()

    fun isValid(surface: Any?): Boolean =
        surface != null &&
            runCatching { isValidMethod.invoke(surface) as? Boolean ?: false }.getOrDefault(false)

    fun width(surface: Any?): Int =
        if (surface == null) {
            0
        } else {
            widthMethod?.let { method ->
                runCatching { method.invoke(surface) as? Int }.getOrNull()
            } ?: 0
        }

    fun height(surface: Any?): Int =
        if (surface == null) {
            0
        } else {
            heightMethod?.let { method ->
                runCatching { method.invoke(surface) as? Int }.getOrNull()
            } ?: 0
        }

    fun release(surface: Any?) {
        if (surface != null) runCatching { releaseMethod?.invoke(surface) }
    }

    /**
     * 只读收集该任务可用于镜像的额外 SurfaceControl（主线程调用）：
     * 顶层 ActivityRecord 主窗口的客户端根 VRI Surface（getClientViewRootSurface，隐藏后台任务
     * Task/Window 容器不可见但 VRI 根层仍保有最新 buffer）与窗口容器 Surface。
     */
    fun windowSurfaces(task: Any): List<Pair<String, Any>> {
        val out = ArrayList<Pair<String, Any>>(3)
        val record = topRecordOf(task) ?: return out
        val window = mainWindowOf(record) ?: return out
        val clientRoot =
            OemReflection.findMethodByArity(window.javaClass, "getClientViewRootSurface", 0)
                ?.let { runCatching { it.invoke(window) }.getOrNull() }
                ?: OemReflection.readField(window, "mWinAnimator")
                    ?.let { OemReflection.readField(it, "mSurfaceControl") }
        if (clientRoot != null) out.add("WIN_VRI" to clientRoot)
        val container = OemReflection.callNoArg(window, "getSurfaceControl")
        if (container != null) out.add("WIN" to container)
        return out
    }

    private fun topRecordOf(task: Any): Any? {
        for (name in TOP_RECORD_METHODS) {
            val record =
                OemReflection.findMethodByArity(task.javaClass, name, 0)
                    ?.let { runCatching { it.invoke(task) }.getOrNull() }
            if (record != null) return record
        }
        return null
    }

    private fun mainWindowOf(record: Any): Any? {
        OemReflection.findMethodByArity(record.javaClass, "findMainWindow", 0)
            ?.let { method ->
                runCatching { method.invoke(record) }.getOrNull()?.let { return it }
            }
        val withBool =
            record.javaClass.methods.firstOrNull {
                it.name == "findMainWindow" &&
                    it.parameterCount == 1 &&
                    it.parameterTypes[0] == Boolean::class.javaPrimitiveType
            }
        if (withBool != null) {
            runCatching { withBool.isAccessible = true }
            return runCatching { withBool.invoke(record, false) }.getOrNull()
        }
        return null
    }

    fun buildMirrorTransaction(
        transaction: Any,
        mirror: Any,
        parentSurface: Any,
        previewCornerRadiusPx: Float,
        cropWidth: Int,
        cropHeight: Int,
        scale: Float,
        offsetX: Float,
        offsetY: Float,
    ): Boolean =
        runCatching {
            reparent.invoke(transaction, mirror, parentSurface)
            setWindowCrop.invoke(transaction, mirror, cropWidth, cropHeight)
            setMatrix.invoke(transaction, mirror, scale, 0f, 0f, scale)
            setPosition.invoke(transaction, mirror, offsetX, offsetY)
            showMethod.invoke(transaction, mirror)
            if (setAlpha != null) setAlpha.invoke(transaction, mirror, 1f)
            if (previewCornerRadiusPx > 0f && setCornerRadius != null) {
                // 圆角设在 SurfaceView 的父 SurfaceControl（previewCornerRadiusPx 为视图像素坐标）。
                // 之前仅靠这里不生效：ColorOS SurfaceViewExtImpl.isShowSurfaceCornerRadius() 默认为 true，
                // SurfaceView 每次 performSurfaceTransaction 都会把 mSurfaceControl 的 cornerRadius
                // 重置为自身 mCornerRadius（默认 0）；现由 FloatPanelView 调用 SurfaceView.setCornerRadius
                // 让 SurfaceView 持续维护该圆角（并同步打洞/裁剪），父层圆角裁剪子镜像层。
                runCatching { setCornerRadius?.invoke(transaction, parentSurface, previewCornerRadiusPx) }
            }
            true
        }.getOrDefault(false)

    fun remove(transaction: Any, surface: Any): Boolean =
        runCatching { removeMethod.invoke(transaction, surface); true }.getOrDefault(false)

    fun apply(transaction: Any): Boolean =
        runCatching { applyMethod.invoke(transaction); true }.getOrDefault(false)

    companion object {
        private val TOP_RECORD_METHODS =
            listOf("getTopMostActivity", "topRunningActivity", "getTopNonFinishingActivity", "getRootActivity")

        @Volatile
        private var cached: FloatPanelMirrorBridge? = null

        @Volatile
        private var resolved: Boolean = false

        fun get(loader: ClassLoader): FloatPanelMirrorBridge? {
            if (resolved) return cached
            synchronized(this) {
                if (resolved) return cached
                cached =
                    runCatching { FloatPanelMirrorBridge(loader) }
                        .onFailure { ModuleLog.warn("FLOAT_PANEL_LIVE_MIRROR_API_MISSING_" + it.javaClass.simpleName, it) }
                        .getOrNull()
                resolved = true
                return cached
            }
        }
    }
}

/**
 * 实时画面管理器：只维护面板可见期的只读 live 记录与镜像绑定。
 *
 * 不再执行任何系统任务状态改写：不 KEEP/REVIVE、不移动/缩放任务、不抢焦点、不改触摸区域；
 * 面板隐藏立即释放全部 live 记录、镜像层和重试任务；所有 liveAllowed 卡片（含屏内/前台）都建立只读预览。
 */
internal class FloatPanelLiveManager(
    private val context: Context,
    private val windowController: Any,
    private val loader: ClassLoader,
    private val configuration: ProcessConfiguration,
    @Suppress("unused") private val environment: Any?,
    private val taskReader: ColorOsFreeformTaskReader,
    private val mainHandler: Handler,
    private val onLiveChanged: () -> Unit,
    private val onMirrorChanged: () -> Unit,
) {

    private val bridge: FloatPanelMirrorBridge? = FloatPanelMirrorBridge.get(loader)
    private val screenCaptureFallback: Boolean by lazy {
        runCatching { FloatPanelLiveSupport.isSupported(loader) }.getOrDefault(false)
    }

    private val live = ConcurrentHashMap<Int, LiveRecord>()
    private val mirrorRetries = ConcurrentHashMap<Int, RetryState>()
    private val mirrorRetryJobs = ConcurrentHashMap<Int, Runnable>()
    private val mirrors = ConcurrentHashMap<String, MirrorBinding>()
    private val mirrorSurfaces = ConcurrentHashMap<String, MirrorSurfaceRef>()
    private val mirrorFpsLoggedAt = ConcurrentHashMap<String, Long>()
    private var panelVisible = false
    private var panelLiveCards: List<FloatPanelCard> = emptyList()

    private data class RetryState(val failures: Int, val lastFailureAt: Long)

    private fun snapshot(): ModuleSettingsSnapshot? =
        runCatching { configuration.snapshot }.getOrNull()

    fun isEnabledNow(): Boolean {
        if (!ColorOsPlatform.isColorOs17OrNewer) return false
        val s = snapshot() ?: return false
        // 面板开启即启用实时画面（不依赖「贴边挂机」用户开关，也不再有张数设置/上限）；
        // ColorOS 17+ 与镜像/抓帧 API 能力由 bridge / screenCaptureFallback 判定。
        if (!s.floatPanelLiveActive) return false
        return bridge != null || screenCaptureFallback
    }

    fun isLiveTask(taskId: Int): Boolean = panelVisible && live.containsKey(taskId)

    fun isMirrorAllowed(taskId: Int): Boolean = panelVisible && live[taskId]?.mirrorAllowed == true

    fun isMirrorBound(taskKey: String): Boolean = mirrors.containsKey(taskKey)

    fun isMirrorUsable(taskId: Int): Boolean {
        if (bridge == null) return false
        val state = mirrorRetries[taskId] ?: return true
        return FloatPanelLiveRules.retryAllowed(
            nowMs = SystemClock.elapsedRealtime(),
            lastFailureMs = state.lastFailureAt,
            failures = state.failures,
            baseMs = FloatPanelLiveRules.MIRROR_RETRY_BASE_MS,
            maxMs = FloatPanelLiveRules.MIRROR_RETRY_MAX_MS,
        )
    }

    private fun clearMirrorRetry(taskId: Int) {
        mirrorRetries.remove(taskId)
        mirrorRetryJobs.remove(taskId)?.let { mainHandler.removeCallbacks(it) }
    }

    private fun scheduleMirrorRetry(taskId: Int) {
        val state = mirrorRetries[taskId] ?: return
        mirrorRetryJobs.remove(taskId)?.let { mainHandler.removeCallbacks(it) }
        val runnable =
            object : Runnable {
                override fun run() {
                    if (mirrorRetryJobs[taskId] !== this) return
                    mirrorRetryJobs.remove(taskId)
                    if (!panelVisible) return
                    if (panelLiveCards.none { it.taskId == taskId }) return
                    val current = mirrorRetries[taskId] ?: return
                    val dueIn =
                        FloatPanelLiveRules.retryDueInMs(
                            nowMs = SystemClock.elapsedRealtime(),
                            lastFailureMs = current.lastFailureAt,
                            failures = current.failures,
                            baseMs = FloatPanelLiveRules.MIRROR_RETRY_BASE_MS,
                            maxMs = FloatPanelLiveRules.MIRROR_RETRY_MAX_MS,
                        )
                    if (dueIn > 0L) {
                        mirrorRetryJobs[taskId] = this
                        mainHandler.postDelayed(this, dueIn)
                    } else {
                        // 退避到期：通知协调器重新把该卡纳入镜像目标（保留失败次数以继续退避）。
                        notifyMirrorChanged()
                    }
                }
            }
        mirrorRetryJobs[taskId] = runnable
        val delay =
            FloatPanelLiveRules.retryDueInMs(
                nowMs = SystemClock.elapsedRealtime(),
                lastFailureMs = state.lastFailureAt,
                failures = state.failures,
                baseMs = FloatPanelLiveRules.MIRROR_RETRY_BASE_MS,
                maxMs = FloatPanelLiveRules.MIRROR_RETRY_MAX_MS,
            ).coerceAtLeast(1L)
        mainHandler.postDelayed(runnable, delay)
    }

    private fun notifyLiveChanged() {
        mainHandler.post { runCatching { onLiveChanged() } }
    }

    private fun notifyMirrorChanged() {
        mainHandler.post { runCatching { onMirrorChanged() } }
    }

    private fun findTask(taskId: Int): Any? {
        val root = rootContainer() ?: return null
        val byId =
            OemReflection.findMethodByArity(root.javaClass, "anyTaskForId", 2) ?: return null
        return runCatching { byId.invoke(root, taskId, 0) }.getOrNull()
    }

    private fun rootContainer(): Any? {
        val atms = OemReflection.readField(windowController, "mAtms") ?: return null
        return OemReflection.readField(atms, "mRootWindowContainer")
    }

    private fun isTaskVisible(task: Any): Boolean =
        runCatching { taskReader.isTaskVisible(task) }.getOrDefault(false)

    private fun isTaskFocused(task: Any): Boolean =
        runCatching { taskReader.isTaskFocused(task) }.getOrDefault(false)

    private fun taskSurfaceControl(task: Any): Any? =
        runCatching { OemReflection.callNoArg(task, "getSurfaceControl") }.getOrNull()

    private fun boundsOf(task: Any): Rect? =
        runCatching { OemReflection.callNoArg(task, "getBounds") as? Rect }.getOrNull()?.let { Rect(it) }

    private fun toRuleBounds(rect: Rect): FloatPanelLiveRules.Bounds =
        FloatPanelLiveRules.Bounds(rect.left, rect.top, rect.right, rect.bottom)

    /** 显示当前刷新率（Hz），用于镜像 FPS 日志与抓帧轮询策略。 */
    private fun displayCurrentRefreshRate(): Float {
        val dm =
            runCatching {
                context.getSystemService(android.hardware.display.DisplayManager::class.java)
            }.getOrNull()
        val display = runCatching { dm?.getDisplay(android.view.Display.DEFAULT_DISPLAY) }.getOrNull()
        val rate = display?.mode?.refreshRate ?: 0f
        if (rate > 0f) return rate
        return display?.refreshRate?.takeIf { it > 0f } ?: 60f
    }

    /** 显示支持的最大刷新率（Hz），日志用于确认是否达到设备 165Hz 上限。 */
    private fun displayMaxRefreshRate(): Float {
        val dm =
            runCatching {
                context.getSystemService(android.hardware.display.DisplayManager::class.java)
            }.getOrNull()
        val display = runCatching { dm?.getDisplay(android.view.Display.DEFAULT_DISPLAY) }.getOrNull()
        val max =
            runCatching { display?.supportedModes?.maxOfOrNull { it.refreshRate } ?: 0f }
                .getOrDefault(0f)
        if (max > 0f) return max
        return displayCurrentRefreshRate()
    }

    // ---- 面板可见期：只读 live 维护 ----

    fun onPanelShown(liveCards: List<FloatPanelCard>) {
        panelVisible = true
        panelLiveCards = liveCards
        resetPanelRetries(liveCards)
        pruneStaleLive()
        if (!isEnabledNow()) return
        ensureCards(liveCards, "PANEL")
    }

    /** 面板打开期间卡片集合刷新（增删/会话合并）：增量维护，不重置未变化卡片的失败退避。 */
    fun onPanelCardsChanged(liveCards: List<FloatPanelCard>) {
        if (!panelVisible) return
        val previousIds = panelLiveCards.mapTo(HashSet()) { it.taskId }
        panelLiveCards = liveCards
        val wantedByKey = liveCards.associateBy { it.taskKey }
        mirrors.values.toList().forEach { binding ->
            val wanted = wantedByKey[binding.taskKey]
            if (wanted == null || wanted.taskId != binding.taskId) {
                unbindMirrorInternal(
                    binding.taskKey,
                    null,
                    if (wanted == null) "CARD_REMOVED" else "TASK_CHANGED",
                )
                if (wanted == null) mirrorSurfaces.remove(binding.taskKey)
            }
        }
        val wantedIds = liveCards.mapTo(HashSet()) { it.taskId }
        mirrorRetries.keys.filter { it !in wantedIds }.toList().forEach { clearMirrorRetry(it) }
        live.keys.filter { it !in wantedIds }.forEach { dropLiveRecord(it, "CARD_REMOVED", "CARDS") }
        liveCards.forEach { card ->
            if (card.taskId !in previousIds) {
                clearMirrorRetry(card.taskId)
            }
        }
        if (!isEnabledNow()) return
        ensureCards(liveCards, "CARDS")
        rebindMirrorsIfNeeded()
    }

    private fun resetPanelRetries(cards: List<FloatPanelCard>) {
        val validIds = cards.mapTo(HashSet()) { it.taskId }
        cards.forEach { card -> clearMirrorRetry(card.taskId) }
        val validKeys = cards.mapTo(HashSet()) { it.taskKey }
        mirrors.values.toList().forEach { binding ->
            if (binding.taskKey !in validKeys) {
                unbindMirrorInternal(binding.taskKey, null, "PANEL_RESET")
                mirrorSurfaces.remove(binding.taskKey)
            }
        }
        mirrorSurfaces.keys.filter { it !in validKeys }.forEach { mirrorSurfaces.remove(it) }
        mirrorRetries.keys.filter { it !in validIds }.toList().forEach { clearMirrorRetry(it) }
        live.keys.filter { it !in validIds }.forEach { dropLiveRecord(it, "PANEL_RESET", "PANEL") }
    }

    private fun ensureCards(cards: List<FloatPanelCard>, source: String) {
        if (!panelVisible || !isEnabledNow()) return
        cards.forEach { card ->
            runCatching { ensureCardLive(card, source) }
                .onFailure { ModuleLog.warn("FLOAT_PANEL_LIVE_ENSURE_FAILED_task" + card.taskId, it) }
        }
    }

    /** 面板可见期间周期巡检（主线程）：清理已失效 live，补齐所有卡片的只读 live 并更新镜像资格。 */
    fun onPanelTick() {
        if (!panelVisible) return
        pruneStaleLive()
        if (!isEnabledNow()) return
        ensureCards(panelLiveCards, "TICK")
        rebindMirrorsIfNeeded()
        logMirrorFpsIfDue()
    }

    /**
     * 镜像被释放（卡片关闭后暂留、源重建、退避到期）但 SurfaceView 仍存活/可见时自动重绑：
     * 避免出现「SurfaceView 可见但没有 mirror 层」的纯黑卡片；失败走 markMirrorFailed → 抓帧/快照兜底。
     */
    private fun rebindMirrorsIfNeeded() {
        if (!panelVisible || !isEnabledNow()) return
        panelLiveCards.forEach { card ->
            if (mirrors.containsKey(card.taskKey)) return@forEach
            val record = live[card.taskId] ?: return@forEach
            if (!record.mirrorAllowed) return@forEach
            if (!isMirrorUsable(card.taskId)) return@forEach
            val ref = mirrorSurfaces[card.taskKey] ?: return@forEach
            if (ref.width <= 0 || ref.height <= 0) return@forEach
            bindMirror(card.taskKey, card.taskId, ref.surfaceView, ref.width, ref.height)
        }
    }

    /**
     * 镜像 FPS 心跳日志（降频为每任务每 5 秒最多一条）：SurfaceFlinger 镜像直接跟随显示刷新率，
     * 日志记录当前刷新率与设备最大刷新率上限，便于核对 120/165Hz 高帧率是否生效；
     * 多卡同时开启时避免每秒每卡一条日志给系统高压场景增加负担。
     */
    private fun logMirrorFpsIfDue() {
        if (mirrors.isEmpty()) {
            mirrorFpsLoggedAt.clear()
            return
        }
        val now = SystemClock.elapsedRealtime()
        val active = displayCurrentRefreshRate()
        val max = displayMaxRefreshRate()
        val activeLabel = (active * 10f).toInt() / 10f
        val maxLabel = (max * 10f).toInt() / 10f
        mirrors.values.forEach { binding ->
            val last = mirrorFpsLoggedAt[binding.taskKey] ?: 0L
            if (now - last < 5_000L) return@forEach
            mirrorFpsLoggedAt[binding.taskKey] = now
            ModuleLog.infoRepeatable(
                "FLOAT_PANEL_LIVE_FPS_task" + binding.taskId +
                    "_modeMIRROR_via" + binding.sourceLabel +
                    "_fps" + activeLabel +
                    "_max" + maxLabel,
            )
        }
        val keySet = mirrors.keys
        mirrorFpsLoggedAt.keys.filter { it !in keySet }.forEach { mirrorFpsLoggedAt.remove(it) }
    }

    private fun dropLiveRecord(taskId: Int, reason: String, source: String) {
        val record = live.remove(taskId) ?: return
        clearMirrorRetry(taskId)
        unbindMirrorsForTask(taskId, "DROP_" + reason)
        ModuleLog.infoRepeatable(
            "FLOAT_PANEL_LIVE_DROP_task" + taskId + "_" + reason + "_src" + source,
        )
        notifyLiveChanged()
    }

    /**
     * 保证一张卡片对应任务处于正确的实时状态（只读、绝不改系统任务/焦点）：
     * - 每张 liveAllowed 卡片都建立只读 live 记录（含屏内/前台/自由浮窗/后台/贴边/挂机任务）；
     * - 所有卡片都先尝试多源只读镜像（后台/贴边隐藏任务优先客户端根 VRI Surface），镜像直接跟随
     *   显示刷新率（60/120/165Hz），不在主线程定时重绑；
     * - 镜像全部源失败时才走抓帧/动态快照刷新 + 指数退避重试，恢复后回到镜像；
     * - 不移动/缩放/复活/前置任务，不改任务可见性；拿不到画面时由抓帧管理器回退静态快照/图标。
     */
    private fun ensureCardLive(card: FloatPanelCard, source: String) {
        val taskId = card.taskId
        if (taskId <= 0) return
        if (!panelVisible) return
        if (!card.liveAllowed) {
            dropLiveRecord(taskId, "NOT_ALLOWED", source)
            return
        }
        if (TaskCloseGuard.active(taskId)) {
            dropLiveRecord(taskId, "CLOSING", source)
            return
        }
        val task = findTask(taskId)
        if (task == null) {
            dropLiveRecord(taskId, "NO_TASK", source)
            return
        }
        val bounds = boundsOf(task)?.let { toRuleBounds(it) }
        // 横屏任务在隐藏态下 VRI 镜像可能出黑帧/方向不匹配：不绑镜像，走多源高帧率抓帧（横屏裁剪）兜底；
        // 竖屏卡片仍走多源只读镜像跟随 120/165Hz。横竖屏变化时由 tick 自动切换。
        val landscape = FloatPanelLiveOrientation.isLandscape(task, taskId, windowController)
        val mirrorAllowed = !landscape
        val existing = live[taskId]
        if (existing != null) {
            if (existing.mirrorAllowed != mirrorAllowed || existing.bounds != bounds) {
                live[taskId] =
                    existing.copy(
                        bounds = bounds ?: existing.bounds,
                        mirrorAllowed = mirrorAllowed,
                    )
                if (!mirrorAllowed) {
                    unbindMirrorsForTask(taskId, "LANDSCAPE_CAPTURE")
                }
                notifyLiveChanged()
                if (landscape) {
                    ModuleLog.infoRepeatable("FLOAT_PANEL_LIVE_LANDSCAPE_CAPTURE_task" + taskId)
                }
            }
            refreshMirrorsForTask(taskId, "TICK")
            return
        }
        val record =
            LiveRecord(
                taskId = taskId,
                packageName = card.packageName,
                userId = card.userId,
                bounds = bounds,
                mirrorAllowed = mirrorAllowed,
                createdAt = SystemClock.elapsedRealtime(),
            )
        live[taskId] = record
        clearMirrorRetry(taskId)
        ModuleLog.infoRepeatable(
            "FLOAT_PANEL_LIVE_READONLY_START_task" + taskId + "_" + card.packageName +
                "_src" + source +
                (if (mirrorAllowed) "_modeMIRROR" else "_modeCAPTURE") +
                (bounds?.let { "_size" + it.width + "x" + it.height } ?: ""),
        )
        if (landscape) {
            ModuleLog.infoRepeatable("FLOAT_PANEL_LIVE_LANDSCAPE_CAPTURE_task" + taskId)
        }
        notifyLiveChanged()
    }

    private data class LiveRecord(
        val taskId: Int,
        val packageName: String,
        val userId: Int,
        val bounds: FloatPanelLiveRules.Bounds?,
        val mirrorAllowed: Boolean,
        val createdAt: Long,
    )

    private data class MirrorBinding(
        val taskKey: String,
        val taskId: Int,
        val surfaceView: SurfaceView,
        val surfaceControl: Any,
        val mirror: Any,
        val sourceSurface: Any,
        val sourceLabel: String,
        val sourceWidth: Int,
        val sourceHeight: Int,
        val viewWidth: Int,
        val viewHeight: Int,
    )

    private data class MirrorSource(val label: String, val surface: Any)

    /** 卡片镜像 SurfaceView 最近一次就绪尺寸：镜像释放但卡片保留时用于自动重绑，避免留下黑色 SurfaceView。 */
    private data class MirrorSurfaceRef(
        val surfaceView: SurfaceView,
        val width: Int,
        val height: Int,
    )

    private fun pruneStaleLive() {
        live.keys.toList().forEach { taskId ->
            val record = live[taskId] ?: return@forEach
            val task = findTask(taskId)
            val closing = TaskCloseGuard.active(taskId)
            if (!panelVisible || task == null || closing) {
                if (!live.remove(taskId, record)) return@forEach
                clearMirrorRetry(taskId)
                unbindMirrorsForTask(taskId, "PRUNE")
                val reason =
                    when {
                        !panelVisible -> "PANEL_HIDDEN"
                        task == null -> "GONE"
                        else -> "CLOSING"
                    }
                ModuleLog.infoRepeatable("FLOAT_PANEL_LIVE_PRUNE_task" + taskId + "_" + reason)
                notifyLiveChanged()
            }
        }
    }

    // ---- 面板/设置入口（主线程） ----

    fun onPanelHidden() {
        val count = live.size
        panelVisible = false
        panelLiveCards = emptyList()
        unbindAllMirrors("PANEL_HIDDEN")
        mirrorSurfaces.clear()
        live.clear()
        mirrorFpsLoggedAt.clear()
        mirrorRetries.keys.toList().forEach { clearMirrorRetry(it) }
        ModuleLog.infoRepeatable("FLOAT_PANEL_LIVE_PANEL_HIDDEN_RELEASE_n" + count)
    }

    /** 卡片点击打开前：只释放该任务的只读镜像/预览记录，不改动任务本身（前台切换由系统正常入口完成）。 */
    fun prepareForOpen(taskId: Int) {
        if (taskId <= 0) return
        val record = live.remove(taskId) ?: return
        clearMirrorRetry(taskId)
        unbindMirrorsForTask(taskId, "CARD_OPEN")
        ModuleLog.infoRepeatable("FLOAT_PANEL_LIVE_DROP_task" + taskId + "_CARD_OPEN")
        notifyLiveChanged()
    }

    fun prepareForClose(taskId: Int) {
        if (taskId <= 0) return
        val removed = live.remove(taskId) != null
        clearMirrorRetry(taskId)
        unbindMirrorsForTask(taskId, "CARD_CLOSE")
        if (removed) {
            ModuleLog.infoRepeatable("FLOAT_PANEL_LIVE_DROP_task" + taskId + "_CARD_CLOSE")
            notifyLiveChanged()
        }
    }

    fun onSettingsChanged(snapshot: ModuleSettingsSnapshot) {
        FloatPanelLiveRuntime.refreshActive()
        if (!isEnabledNow() && panelVisible) {
            mainHandler.post { releaseAllLive("SETTINGS_OFF") }
        }
    }

    private fun releaseAllLive(reason: String) {
        val count = live.size
        live.clear()
        unbindAllMirrors(reason)
        mirrorRetries.keys.toList().forEach { clearMirrorRetry(it) }
        ModuleLog.infoRepeatable("FLOAT_PANEL_LIVE_RELEASE_ALL_n" + count + "_" + reason)
        notifyLiveChanged()
    }

    // ---- 面板镜像绑定（主线程） ----

    /**
     * 多源只读镜像候选（主线程）：
     * - 屏内可见任务：Task 容器（合成全部子窗口）→ 窗口客户端根 VRI → 窗口容器；
     * - 后台/贴边/隐藏任务：Task/Window 容器层不可见且无 buffer，VRI 客户端根层仍保有最新 buffer，
     *   故优先 VRI 根层 → 窗口容器 → Task 容器。
     * 所有源均只读 mirrorSurface，不修改任务/窗口/焦点/触摸状态。
     */
    private fun buildMirrorSources(task: Any, record: LiveRecord): List<MirrorSource> {
        val mirrorBridge = bridge ?: return emptyList()
        val out = ArrayList<MirrorSource>(3)
        val taskSurface =
            taskSurfaceControl(task)?.takeIf { mirrorBridge.isValid(it) }?.let {
                MirrorSource("TASK", it)
            }
        val windows = runCatching { mirrorBridge.windowSurfaces(task) }.getOrNull().orEmpty()
        val vri =
            windows.firstOrNull { it.first == "WIN_VRI" }?.second
                ?.takeIf { mirrorBridge.isValid(it) }
                ?.let { MirrorSource("WIN_VRI", it) }
        val win =
            windows.firstOrNull { it.first == "WIN" }?.second
                ?.takeIf { mirrorBridge.isValid(it) }
                ?.let { MirrorSource("WIN", it) }
        val visible = isTaskVisible(task)
        if (visible) {
            taskSurface?.let { out.add(it) }
            vri?.let { out.add(it) }
            win?.let { out.add(it) }
        } else {
            vri?.let { out.add(it) }
            win?.let { out.add(it) }
            taskSurface?.let { out.add(it) }
        }
        return out
    }

    fun bindMirror(taskKey: String, taskId: Int, surfaceView: SurfaceView, width: Int, height: Int) {
        if (panelVisible && width > 0 && height > 0) {
            mirrorSurfaces[taskKey] = MirrorSurfaceRef(surfaceView, width, height)
        }
        if (!panelVisible || !isEnabledNow() || !live.containsKey(taskId) ||
            panelLiveCards.none { it.taskKey == taskKey && it.taskId == taskId }
        ) {
            unbindMirrorInternal(taskKey, surfaceView, "NOT_LIVE")
            return
        }
        if (width <= 0 || height <= 0) return
        if (!isMirrorUsable(taskId)) return
        val mirrorBridge = bridge ?: run {
            markMirrorFailed(taskKey, taskId, "NO_BRIDGE")
            return
        }
        val record = live[taskId] ?: run {
            unbindMirrorInternal(taskKey, surfaceView, "NO_LIVE")
            return
        }
        val task = findTask(taskId) ?: run {
            markMirrorFailed(taskKey, taskId, "NO_TASK")
            return
        }
        val svSurface =
            runCatching { OemReflection.callNoArg(surfaceView, "getSurfaceControl") }.getOrNull()
                ?: run {
                    markMirrorFailed(taskKey, taskId, "NO_SV_SURFACE")
                    return
                }
        val sources = buildMirrorSources(task, record)
        if (sources.isEmpty()) {
            markMirrorFailed(taskKey, taskId, "NO_MIRROR_SOURCE")
            return
        }
        val density = runCatching { context.resources.displayMetrics.density }.getOrDefault(3f)
        val cornerPx = density * FloatPanelEdgeLayout.PREVIEW_CORNER_RADIUS_DP
        val existing = mirrors[taskKey]
        val reusableSource =
            existing?.let { binding ->
                if (binding.taskId == taskId &&
                    binding.surfaceView === surfaceView &&
                    binding.surfaceControl === svSurface &&
                    mirrorBridge.isValid(binding.mirror) &&
                    sources.any { it.surface === binding.sourceSurface }
                ) {
                    sources.first { it.surface === binding.sourceSurface }
                } else {
                    null
                }
            }
        if (existing != null && reusableSource != null) {
            // 复用已有镜像层：仅在预览尺寸/源尺寸变化时重算裁剪缩放，避免重建导致闪烁或停顿。
            val (srcW, srcH) = mirrorSourceSize(record, task, reusableSource.surface)
            val transform =
                FloatPanelLiveRules.mirrorTransform(srcW, srcH, width, height) ?: run {
                    unbindMirrorInternal(taskKey, null, "BAD_SOURCE_SIZE")
                    createMirrorForTarget(taskKey, taskId, svSurface, surfaceView, width, height, record, "REBIND")
                    return
                }
            if (existing.viewWidth != width ||
                existing.viewHeight != height ||
                existing.sourceWidth != srcW ||
                existing.sourceHeight != srcH ||
                existing.sourceLabel != reusableSource.label
            ) {
                if (!applyMirrorTransform(mirrorBridge, existing.mirror, svSurface, cornerPx, transform)) {
                    unbindMirrorInternal(taskKey, null, "RESIZE_FAILED")
                    createMirrorForTarget(taskKey, taskId, svSurface, surfaceView, width, height, record, "REBIND")
                    return
                }
                mirrors[taskKey] =
                    existing.copy(
                        sourceWidth = srcW,
                        sourceHeight = srcH,
                        viewWidth = width,
                        viewHeight = height,
                        sourceLabel = reusableSource.label,
                    )
                ModuleLog.infoRepeatable(
                    "FLOAT_PANEL_LIVE_MIRROR_RESIZED_task" + taskId +
                        "_src" + srcW + "x" + srcH +
                        "_view" + width + "x" + height +
                        "_via" + reusableSource.label,
                )
            }
            clearMirrorRetry(taskId)
            return
        }
        if (existing != null) unbindMirrorInternal(taskKey, null, "REBIND")
        createMirrorForTarget(taskKey, taskId, svSurface, surfaceView, width, height, record, "BIND")
    }

    /** 源尺寸优先取所选镜像源 Surface 宽高（合理上限内），其次任务当前 bounds，最后记录时的兜底 bounds。 */
    private fun mirrorSourceSize(record: LiveRecord, task: Any?, sourceSurface: Any?): Pair<Int, Int> {
        val surfaceW = bridge?.width(sourceSurface) ?: 0
        val surfaceH = bridge?.height(sourceSurface) ?: 0
        if (FloatPanelLiveRules.usableCaptureSourceSize(surfaceW, surfaceH)) {
            return surfaceW to surfaceH
        }
        val taskBounds = task?.let { boundsOf(it) }
        if (taskBounds != null && !taskBounds.isEmpty) {
            return taskBounds.width() to taskBounds.height()
        }
        val fallback = record.bounds
        return (fallback?.width ?: 0) to (fallback?.height ?: 0)
    }

    private fun applyMirrorTransform(
        mirrorBridge: FloatPanelMirrorBridge,
        mirror: Any,
        parentSurface: Any,
        cornerPx: Float,
        transform: FloatPanelLiveRules.MirrorTransform,
    ): Boolean {
        val tx = mirrorBridge.newTransaction() ?: return false
        return mirrorBridge.buildMirrorTransaction(
            transaction = tx,
            mirror = mirror,
            parentSurface = parentSurface,
            previewCornerRadiusPx = cornerPx,
            cropWidth = transform.cropWidth,
            cropHeight = transform.cropHeight,
            scale = transform.scale,
            offsetX = transform.offsetX,
            offsetY = transform.offsetY,
        ) && mirrorBridge.apply(tx)
    }

    private fun createMirrorForTarget(
        taskKey: String,
        taskId: Int,
        svSurface: Any,
        surfaceView: SurfaceView,
        viewW: Int,
        viewH: Int,
        record: LiveRecord,
        reason: String,
    ): Boolean {
        val mirrorBridge = bridge ?: run {
            markMirrorFailed(taskKey, taskId, "NO_BRIDGE")
            return false
        }
        val task = findTask(taskId) ?: run {
            markMirrorFailed(taskKey, taskId, "NO_TASK")
            return false
        }
        val sources = buildMirrorSources(task, record)
        if (sources.isEmpty()) {
            markMirrorFailed(taskKey, taskId, "NO_MIRROR_SOURCE")
            return false
        }
        val density = runCatching { context.resources.displayMetrics.density }.getOrDefault(3f)
        val cornerPx = density * FloatPanelEdgeLayout.PREVIEW_CORNER_RADIUS_DP
        var lastReason = "NO_MIRROR_SOURCE"
        for (source in sources) {
            val (srcW, srcH) = mirrorSourceSize(record, task, source.surface)
            val transform = FloatPanelLiveRules.mirrorTransform(srcW, srcH, viewW, viewH)
            if (transform == null) {
                lastReason = source.label + ":BAD_SOURCE_SIZE_" + srcW + "x" + srcH
                continue
            }
            val mirror = mirrorBridge.mirrorSurface(source.surface)
            if (mirror == null) {
                lastReason = source.label + ":MIRROR_NULL"
                continue
            }
            if (!mirrorBridge.isValid(mirror)) {
                mirrorBridge.release(mirror)
                lastReason = source.label + ":MIRROR_INVALID"
                continue
            }
            if (!applyMirrorTransform(mirrorBridge, mirror, svSurface, cornerPx, transform)) {
                val tx = mirrorBridge.newTransaction()
                if (tx != null) {
                    mirrorBridge.remove(tx, mirror)
                    mirrorBridge.apply(tx)
                }
                mirrorBridge.release(mirror)
                lastReason = source.label + ":TRANSACTION_FAILED"
                continue
            }
            mirrors[taskKey] =
                MirrorBinding(
                    taskKey = taskKey,
                    taskId = taskId,
                    surfaceView = surfaceView,
                    surfaceControl = svSurface,
                    mirror = mirror,
                    sourceSurface = source.surface,
                    sourceLabel = source.label,
                    sourceWidth = srcW,
                    sourceHeight = srcH,
                    viewWidth = viewW,
                    viewHeight = viewH,
                )
            clearMirrorRetry(taskId)
            ModuleLog.infoRepeatable(
                "FLOAT_PANEL_LIVE_MIRROR_BOUND_task" + taskId +
                    "_src" + srcW + "x" + srcH +
                    "_view" + viewW + "x" + viewH +
                    "_s" + (transform.scale * 100f).toInt() +
                    "_via" + source.label +
                    "_readonly_" + reason,
            )
            notifyMirrorChanged()
            return true
        }
        markMirrorFailed(taskKey, taskId, lastReason)
        return false
    }

    /**
     * 周期巡检/形态变化后校验并刷新指定任务已绑定的镜像：源 surface 失效或不在候选列表时重建，
     * 源尺寸变化时重算裁剪缩放；屏内/后台源切换（可见性变化）也能自动择优，避免永久停在失效画面。
     */
    private fun refreshMirrorsForTask(taskId: Int, reason: String) {
        val bindings = mirrors.values.filter { it.taskId == taskId }
        if (bindings.isEmpty()) return
        val record = live[taskId]
        if (record == null) {
            unbindMirrorsForTask(taskId, reason + "_NO_LIVE")
            return
        }
        val task = findTask(taskId)
        if (task == null) {
            unbindMirrorsForTask(taskId, reason + "_NO_TASK")
            return
        }
        val mirrorBridge = bridge ?: return
        val sources = buildMirrorSources(task, record)
        if (sources.isEmpty()) {
            unbindMirrorsForTask(taskId, reason + "_NO_SURFACE")
            markMirrorFailed(bindings.first().taskKey, taskId, "NO_MIRROR_SOURCE")
            return
        }
        val preferred = sources.first()
        val density = runCatching { context.resources.displayMetrics.density }.getOrDefault(3f)
        val cornerPx = density * FloatPanelEdgeLayout.PREVIEW_CORNER_RADIUS_DP
        bindings.forEach { binding ->
            val current = mirrors[binding.taskKey] ?: return@forEach
            if (current !== binding) return@forEach
            val sourceStillValid =
                mirrorBridge.isValid(current.sourceSurface) &&
                    sources.any { it.surface === current.sourceSurface }
            if (!sourceStillValid ||
                !mirrorBridge.isValid(current.mirror) ||
                current.sourceLabel == "TASK" && !isTaskVisible(task) && preferred.surface !== current.sourceSurface
            ) {
                unbindMirrorInternal(current.taskKey, current.surfaceView, reason + "_STALE")
                createMirrorForTarget(
                    taskKey = current.taskKey,
                    taskId = taskId,
                    svSurface = current.surfaceControl,
                    surfaceView = current.surfaceView,
                    viewW = current.viewWidth,
                    viewH = current.viewHeight,
                    record = record,
                    reason = reason + "_REBIND",
                )
                return@forEach
            }
            val (srcW, srcH) = mirrorSourceSize(record, task, current.sourceSurface)
            val transform = FloatPanelLiveRules.mirrorTransform(srcW, srcH, current.viewWidth, current.viewHeight)
            if (transform == null) {
                unbindMirrorInternal(current.taskKey, current.surfaceView, reason + "_BAD_SIZE")
                return@forEach
            }
            if (current.sourceWidth != srcW || current.sourceHeight != srcH) {
                if (applyMirrorTransform(mirrorBridge, current.mirror, current.surfaceControl, cornerPx, transform)) {
                    mirrors[current.taskKey] = current.copy(sourceWidth = srcW, sourceHeight = srcH)
                    ModuleLog.infoRepeatable(
                        "FLOAT_PANEL_LIVE_MIRROR_RESIZED_task" + taskId +
                            "_src" + srcW + "x" + srcH +
                            "_view" + current.viewWidth + "x" + current.viewHeight + "_" + reason,
                    )
                } else {
                    unbindMirrorInternal(current.taskKey, current.surfaceView, reason + "_TRANSFORM_FAILED")
                    markMirrorFailed(current.taskKey, taskId, "TRANSFORM_FAILED")
                }
            }
        }
    }

    private fun markMirrorFailed(taskKey: String, taskId: Int, reason: String) {
        if (mirrors.containsKey(taskKey)) {
            unbindMirrorInternal(taskKey, null, "FAILED_" + reason)
        }
        val previous = mirrorRetries[taskId]
        val failures = (previous?.failures ?: 0) + 1
        mirrorRetries[taskId] = RetryState(failures, SystemClock.elapsedRealtime())
        val delay =
            FloatPanelLiveRules.retryDelayMs(
                failures,
                FloatPanelLiveRules.MIRROR_RETRY_BASE_MS,
                FloatPanelLiveRules.MIRROR_RETRY_MAX_MS,
            )
        if (failures == 1) {
            ModuleLog.warn("FLOAT_PANEL_LIVE_MIRROR_FAILED_task" + taskId + "_" + reason, null)
        } else {
            ModuleLog.infoRepeatable(
                "FLOAT_PANEL_LIVE_MIRROR_FAILED_RETRY_task" + taskId + "_" + reason +
                    "_n" + failures + "_in" + delay,
            )
        }
        // 按指数退避重试；失败期间协调器把该卡切回抓帧兜底，退避到期后再通知重绑，不永久静态。
        scheduleMirrorRetry(taskId)
        notifyMirrorChanged()
    }

    fun unbindMirror(taskKey: String, surfaceView: SurfaceView?) {
        if (surfaceView != null) {
            val ref = mirrorSurfaces[taskKey]
            if (ref != null && ref.surfaceView === surfaceView) mirrorSurfaces.remove(taskKey)
        }
        unbindMirrorInternal(taskKey, surfaceView, "SURFACE_DESTROYED")
    }

    private fun unbindMirrorInternal(taskKey: String, surfaceView: SurfaceView?, reason: String): Boolean {
        val binding = mirrors[taskKey] ?: return false
        if (surfaceView != null && binding.surfaceView !== surfaceView) return false
        mirrors.remove(taskKey)
        releaseMirrorBinding(binding)
        ModuleLog.debug { "FLOAT_PANEL_LIVE_MIRROR_RELEASED_task" + binding.taskId + "_" + reason }
        notifyMirrorChanged()
        return true
    }

    private fun releaseMirrorBinding(binding: MirrorBinding) {
        val mirrorBridge = bridge ?: return
        val tx = mirrorBridge.newTransaction()
        if (tx != null) {
            mirrorBridge.remove(tx, binding.mirror)
            mirrorBridge.apply(tx)
        }
        mirrorBridge.release(binding.mirror)
    }

    private fun unbindMirrorsForTask(taskId: Int, reason: String) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { unbindMirrorsForTask(taskId, reason) }
            return
        }
        mirrors.values.filter { it.taskId == taskId }.forEach { binding ->
            unbindMirrorInternal(binding.taskKey, binding.surfaceView, reason)
        }
    }

    private fun unbindAllMirrors(reason: String) {
        mirrors.values.toList().forEach { binding ->
            unbindMirrorInternal(binding.taskKey, binding.surfaceView, reason)
        }
        mirrors.clear()
        if (reason.isNotEmpty()) {
            ModuleLog.infoRepeatable("FLOAT_PANEL_LIVE_MIRRORS_RELEASED_" + reason)
        }
    }
}
