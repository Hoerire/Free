package io.github.hoerire.free.platform.coloros.floatpanel

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.util.Log
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.logic.window.FloatPanelCard
import io.github.hoerire.free.logic.window.FloatPanelLiveRules
import io.github.hoerire.free.platform.coloros.core.ColorOsPlatform
import io.github.hoerire.free.platform.coloros.freeform.ColorOsFreeformTaskReader
import io.github.hoerire.free.runtime.OemClasses
import io.github.hoerire.free.runtime.OemReflection
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.util.concurrent.Executors

/**
 * 浮标收纳实时预览：只读抓帧 → 普通 ImageView；抓不到帧时降级为「动态刷新静态快照」。
 *
 * 背景：SurfaceView 会在窗口挖洞遮住静态快照；贴边/隐藏任务又被系统停绘，SurfaceControl
 * mirror 与 captureLayers 都可能拿不到帧。因此静态快照/图标占位永远保留在卡片预览底层，
 * 上层普通 ImageView 只在成功抓帧时显示实时画面。
 *
 * 每张实时卡（plan.liveCards，面板可见期所有 liveAllowed 卡片：屏内/前台/自由浮窗任务与
 * 后台/贴边/挂机任务）的状态机（抓帧路径独立于镜像，镜像绑定失败的卡片自动回到这里）：
 * - LIVE：面板可见时按设备最大刷新率轮询（165Hz→6ms/120Hz→8ms/60Hz→16ms，夹取 4..50ms），
 *   投递到多 worker 后台线程池（2-4 线程，inFlight 丢旧帧），按候选源依次只读抓帧：
 *   ① Task 容器 Surface（childrenOnly=true/false）；② 顶层 Activity 主窗口的客户端根 VRI Surface
 *   （getClientViewRootSurface，childrenOnly=false/true，后台/停绘任务的 Task 容器不可见但 VRI 层仍
 *   可能保有最新 buffer）；③ 窗口容器 Surface 兜底。每个源用 ScreenCaptureInternal.captureLayers
 *   （LayerCaptureArgs 可显式指定 childrenOnly）→ asBitmap() 复制软件位图 → 关闭 HardwareBuffer；
 *   成功后写上层 ImageView 并记住命中源（下次优先该源，日志 FLOAT_PANEL_LIVE_SOURCE_taskN_<源>），
 *   首帧记 FIRST_FRAME/BOUND_via<源>，FPS 只每秒记一条 FLOAT_PANEL_LIVE_FPS_taskN_modeCAPTURE_via<源>_fpsN_changedM。
 *   抓帧轮询间隔按设备最大显示刷新率（165Hz→6ms/120Hz→8ms/60Hz→16ms），后台 worker 池并发、
 *   inFlight 丢旧帧、8x8 帧指纹去重（内容未变不更新 ImageView 并回收临时位图）。
 * - DYNAMIC（降级）：全部抓帧源失败（NO_TASK / NO_TASK_SURFACE / INVALID_TASK_SURFACE /
 *   NO_SOURCE / SHOT_NULL / EXC_类名 / SECURE / BITMAP_NULL / COPY_FAILED / EMPTY_FRAME / TIMEOUT）时，
 *   隐藏实时层回退静态，改为每 DYNAMIC_REFRESH_MS(1600ms) 回调协调器用 TaskSnapshotManager 刷新
 *   静态快照（优先 takeTaskSnapshot，失败再读缓存 getTaskSnapshot；变化才更新 ImageView，协调器每轮
 *   记 DYNAMIC_SAME/MISS/CHANGED 心跳日志），同时以 CAPTURE_RETRY_BASE_MS(3500ms) 起步的指数退避
 *   （上限 15s，不永久降级）持续重试全部抓帧源，任一源恢复出帧即记 RECOVERED 回到 LIVE。失败只影响
 *   当前卡片。
 * - 目标集合增量同步（[reconcileTargets]）：只启动新增/任务号变化的卡，停止被移除/转镜像的卡，
 *   其余卡片保持原状态，不因单卡变化重启全部抓帧。
 * - 面板收起/设置关闭/销毁：调用 [releaseAll] 取消全部定时器、隐藏实时层，并按代次丢弃在途抓帧与
 *   动态刷新结果；所有抓帧只在面板可见期间运行。抓帧/镜像只读，绝不改任务状态、焦点或触摸。
 *
 * 能力判定（[FloatPanelLiveSupport.isSupported] / isMirrorSupported / isLiveSupported）：
 * 抓帧需 ColorOS 17+ 且能反射到 Task.getSurfaceControl、SurfaceControl.isValid、
 * ScreenCaptureInternal.captureLayers(SurfaceControl, Rect, float)、ScreenshotHardwareBuffer.asBitmap/
 * getHardwareBuffer 与 HardwareBuffer.close；SurfaceControl.getWidth/getHeight 与
 * ScreenshotHardwareBuffer.containsSecureLayers 为可选增强。镜像能力由 SurfaceControl.mirrorSurface
 * 反射桥判定；任一后端可用即启用实时，逐卡镜像优先、抓帧兜底。
 */
internal object FloatPanelLiveSupport {

    @Volatile
    private var resolved = false

    @Volatile
    private var supported = false

    @Volatile
    private var mirrorResolved = false

    @Volatile
    private var mirrorSupported = false

    /** 实时抓帧预览能力：ColorOS 17+ 且 ScreenCaptureInternal.captureLayers 反射桥可用。 */
    fun isSupported(loader: ClassLoader): Boolean {
        if (resolved) return supported
        synchronized(this) {
            if (resolved) return supported
            val rom = ColorOsPlatform.isColorOs17OrNewer
            val bridge = if (rom) FloatPanelLiveBridge.get(loader) else null
            supported = rom && bridge != null
            if (!rom) {
                ModuleLog.info("FLOAT_PANEL_LIVE_UNSUPPORTED_ROM")
            } else if (bridge == null) {
                ModuleLog.info("FLOAT_PANEL_LIVE_UNSUPPORTED_API")
            }
            resolved = true
            return supported
        }
    }

    /** 实时镜像能力：ColorOS 17+ 且 SurfaceControl.mirrorSurface 反射桥可用。 */
    fun isMirrorSupported(loader: ClassLoader): Boolean {
        if (mirrorResolved) return mirrorSupported
        synchronized(this) {
            if (mirrorResolved) return mirrorSupported
            val rom = ColorOsPlatform.isColorOs17OrNewer
            mirrorSupported = rom && FloatPanelMirrorBridge.get(loader) != null
            if (rom && !mirrorSupported) {
                ModuleLog.info("FLOAT_PANEL_LIVE_MIRROR_UNSUPPORTED_API")
            }
            mirrorResolved = true
            return mirrorSupported
        }
    }

    /** 面板实时画面总能力：镜像或抓帧任一后端可用即可；逐卡镜像优先、抓帧兜底。 */
    fun isLiveSupported(loader: ClassLoader): Boolean =
        isMirrorSupported(loader) || isSupported(loader)
}

/** 单次 captureLayers 调用的结果：shot 或具体失败原因（SHOT_NULL / EXC_类名）。 */
internal class CaptureCall(val shot: Any?, val error: String?)

/**
 * 抓帧所需的隐藏 API 反射桥：ScreenCaptureInternal.captureLayers + ScreenshotHardwareBuffer +
 * Task/SurfaceControl 尺寸与有效性读取。只读抓帧，不修改原任务 surface。
 */
internal class FloatPanelLiveBridge private constructor(loader: ClassLoader) {

    private val surfaceControlClass: Class<*> =
        Class.forName("android.view.SurfaceControl", false, loader)
    private val screenCaptureClass: Class<*> =
        Class.forName("android.window.ScreenCaptureInternal", false, loader)
    private val captureLayersMethod: Method =
        OemReflection.findMethod(
            screenCaptureClass,
            "captureLayers",
            surfaceControlClass,
            Rect::class.java,
            Float::class.javaPrimitiveType!!,
        ) ?: throw NoSuchMethodException("ScreenCaptureInternal.captureLayers")
    private val isValidMethod: Method =
        OemReflection.findMethod(surfaceControlClass, "isValid")
            ?: throw NoSuchMethodException("SurfaceControl.isValid")
    private val widthMethod: Method? = OemReflection.findMethod(surfaceControlClass, "getWidth")
    private val heightMethod: Method? = OemReflection.findMethod(surfaceControlClass, "getHeight")

    /** 可选增强：LayerCaptureArgs 允许显式指定 childrenOnly（默认抓子层 / 抓层自身两条路径都尝试）。 */
    private val layerCaptureArgsClass: Class<*>? =
        runCatching {
            Class.forName("android.window.ScreenCaptureInternal" + '$' + "LayerCaptureArgs", false, loader)
        }.getOrNull()
    private val layerBuilderClass: Class<*>? =
        runCatching {
            Class.forName(
                "android.window.ScreenCaptureInternal" + '$' + "LayerCaptureArgs" + '$' + "Builder",
                false,
                loader,
            )
        }.getOrNull()
    private val layerBuilderCtor: java.lang.reflect.Constructor<*>? =
        layerBuilderClass?.let { builder ->
            runCatching {
                builder.getDeclaredConstructor(surfaceControlClass).apply { isAccessible = true }
            }.getOrNull()
        }
    private val setSourceCropMethod: Method? =
        layerBuilderClass?.let { OemReflection.findMethod(it, "setSourceCrop", Rect::class.java) }
    private val setFrameScaleMethod: Method? =
        layerBuilderClass?.let {
            OemReflection.findMethod(it, "setFrameScale", Float::class.javaPrimitiveType!!)
        }
    private val setChildrenOnlyMethod: Method? =
        layerBuilderClass?.let {
            OemReflection.findMethod(it, "setChildrenOnly", Boolean::class.javaPrimitiveType!!)
        }
    private val buildArgsMethod: Method? =
        layerBuilderClass?.let { OemReflection.findMethodByArity(it, "build", 0) }
    private val captureLayersArgsMethod: Method? =
        layerCaptureArgsClass?.let {
            OemReflection.findMethod(screenCaptureClass, "captureLayers", it)
        }

    init {
        val taskClass = loader.loadClass(OemClasses.TASK)
        OemReflection.findMethodByArity(taskClass, "getSurfaceControl", 0)
            ?: throw NoSuchMethodException("Task.getSurfaceControl")
        val shotClass = captureLayersMethod.returnType
        OemReflection.findMethodByArity(shotClass, "asBitmap", 0)
            ?: throw NoSuchMethodException("ScreenshotHardwareBuffer.asBitmap")
        OemReflection.findMethodByArity(shotClass, "getHardwareBuffer", 0)
            ?: throw NoSuchMethodException("ScreenshotHardwareBuffer.getHardwareBuffer")
        val bufferClass = Class.forName("android.hardware.HardwareBuffer", false, loader)
        OemReflection.findMethodByArity(bufferClass, "close", 0)
            ?: throw NoSuchMethodException("HardwareBuffer.close")
    }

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

    /** 只读抓帧：captureLayers(taskSurface, crop, scale)；记录 SHOT_NULL 或异常类名。 */
    fun captureLayers(taskSurface: Any, crop: Rect, scale: Float): CaptureCall =
        invokeCapture { captureLayersMethod.invoke(null, taskSurface, crop, scale) }

    /**
     * 只读抓帧（显式 childrenOnly）：抓层自身（false，用于隐藏任务的 VRI 客户端根 Surface）或
     * 抓子层（true，用于 Task/窗口容器层）。LayerCaptureArgs 反射不可用时回退 3 参入口。
     */
    fun captureLayers(
        surface: Any,
        crop: Rect,
        scale: Float,
        childrenOnly: Boolean,
    ): CaptureCall {
        val ctor = layerBuilderCtor
        val captureArgs = captureLayersArgsMethod
        val build = buildArgsMethod
        val setCrop = setSourceCropMethod
        val setScale = setFrameScaleMethod
        if (ctor == null || captureArgs == null || build == null || setCrop == null || setScale == null) {
            return if (childrenOnly) {
                captureLayers(surface, crop, scale)
            } else {
                CaptureCall(null, "NO_LAYER_CAPTURE_ARGS")
            }
        }
        return invokeCapture {
            val builder = ctor.newInstance(surface)
            setCrop.invoke(builder, crop)
            setScale.invoke(builder, scale)
            setChildrenOnlyMethod?.invoke(builder, childrenOnly)
            val args = build.invoke(builder)
            captureArgs.invoke(null, args)
        }
    }

    private fun invokeCapture(block: () -> Any?): CaptureCall =
        try {
            val shot = block()
            CaptureCall(shot, if (shot == null) "SHOT_NULL" else null)
        } catch (caught: Throwable) {
            val cause =
                if (caught is InvocationTargetException) {
                    caught.targetException ?: caught
                } else {
                    caught
                }
            CaptureCall(null, "EXC_" + cause.javaClass.simpleName)
        }

    /**
     * 收集该任务可只读抓帧的 SurfaceControl（主线程调用）：
     * - 顶层 ActivityRecord 主窗口的客户端根 Surface（getClientViewRootSurface，即 VRI 层）；
     *   后台/停绘任务的 Task 容器层不可见、无 buffer，但应用 VRI 层仍可能保有最新 buffer；
     * - 同一窗口的容器 Surface（getSurfaceControl），用于 children 抓帧兜底。
     * 只读反射，不修改任何窗口/任务状态。
     */
    fun windowSurfaces(task: Any): List<Pair<String, Any>> {
        val out = ArrayList<Pair<String, Any>>(4)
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

    fun asBitmap(shot: Any?): Bitmap? =
        if (shot == null) {
            null
        } else {
            runCatching { OemReflection.callNoArg(shot, "asBitmap") as? Bitmap }.getOrNull()
        }

    fun hardwareBuffer(shot: Any?): Any? =
        if (shot == null) {
            null
        } else {
            runCatching { OemReflection.callNoArg(shot, "getHardwareBuffer") }.getOrNull()
        }

    fun containsSecureLayers(shot: Any?): Boolean =
        shot != null &&
            runCatching {
                OemReflection.callNoArg(shot, "containsSecureLayers") as? Boolean ?: false
            }.getOrDefault(false)

    fun closeBuffer(buffer: Any?) {
        if (buffer != null) {
            runCatching { OemReflection.callNoArg(buffer, "close") }
        }
    }

    companion object {
        private val TOP_RECORD_METHODS =
            listOf("getTopMostActivity", "topRunningActivity", "getTopNonFinishingActivity", "getRootActivity")

        @Volatile
        private var cached: FloatPanelLiveBridge? = null

        @Volatile
        private var resolved = false

        fun get(loader: ClassLoader): FloatPanelLiveBridge? {
            if (resolved) return cached
            synchronized(this) {
                if (resolved) return cached
                cached = runCatching { FloatPanelLiveBridge(loader) }.getOrNull()
                resolved = true
                if (cached != null) {
                    ModuleLog.info("FLOAT_PANEL_LIVE_API_AVAILABLE")
                } else {
                    ModuleLog.warn("FLOAT_PANEL_LIVE_API_MISSING", null)
                }
                return cached
            }
        }
    }
}

/**
 * 实时抓帧 / 动态刷新管理器（主线程状态机 + 单线程抓帧执行器）。
 *
 * 线程：所有状态只在主线程读写；抓帧在 executor 执行，完成 post 主线程并校验代次。
 * 生命周期由 FloatPanelCoordinator 通过 reconcileTargets / releaseAll 驱动（增量增删，不全局重启）。
 *
 * @param onRefreshSnapshot 动态刷新回退：主线程回调协调器刷新该卡片静态快照（TaskSnapshotManager）。
 * @param onFrame 主线程写卡片上层 ImageView（bitmap=null 隐藏实时层露出静态快照）。
 */
internal class FloatPanelLivePreviews(
    loader: ClassLoader,
    private val context: Context,
    private val windowController: Any,
    private val taskReader: ColorOsFreeformTaskReader,
    private val logger: (priority: Int, code: String, throwable: Throwable?) -> Unit,
    private val onRefreshSnapshot: (taskKey: String, taskId: Int) -> Unit,
    private val onFrame: (taskKey: String, bitmap: Bitmap?, active: Boolean) -> Unit,
) {
    private enum class Mode { IDLE, LIVE, DYNAMIC }

    /** 单个抓帧源：Task 容器层 / 窗口客户端根 VRI 层 / 窗口容器层，含 childrenOnly 变体。 */
    private data class CaptureSource(
        val label: String,
        val surface: Any,
        val childrenOnly: Boolean,
        val sourceWidth: Int,
        val sourceHeight: Int,
        val crop: Rect,
        val scale: Float,
    )

    private val bridge: FloatPanelLiveBridge? = FloatPanelLiveBridge.get(loader)
    private val entries = LinkedHashMap<String, LiveEntry>()
    private var generationCounter: Long = 0L
    private var apiUnavailableLogged = false
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val captureWorkerCount =
        Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
    private val executor =
        Executors.newFixedThreadPool(captureWorkerCount) { runnable ->
            Thread(runnable, "Free-FloatPanelLive").apply { isDaemon = true }
        }
    /** 抓帧轮询间隔：取设备支持的最大刷新率（165Hz→6ms、120Hz→8ms、60Hz→16ms）。 */
    private val capturePollIntervalMs: Long by lazy {
        val dm =
            runCatching {
                context.getSystemService(android.hardware.display.DisplayManager::class.java)
            }.getOrNull()
        val display = runCatching { dm?.getDisplay(android.view.Display.DEFAULT_DISPLAY) }.getOrNull()
        val max =
            runCatching { display?.supportedModes?.maxOfOrNull { it.refreshRate } ?: 0f }
                .getOrDefault(0f)
        val active =
            runCatching { display?.mode?.refreshRate ?: display?.refreshRate ?: 0f }.getOrDefault(0f)
        val target = when {
            max > 0f -> max
            active > 0f -> active
            else -> 60f
        }
        FloatPanelLiveRules.capturePollIntervalMs(target)
    }

    private fun logEvent(code: String) {
        // 可重复状态日志：同一块面板多次打开/刷新都能看到抓帧/降级/恢复的生命周期。
        ModuleLog.infoRepeatable(code)
    }

    /**
     * 增量同步抓帧目标：只移除不再需要的卡、只启动新增/任务号变化的卡；
     * 已在运行且任务号未变的卡保持原状态与定时器，不被其他卡片变化打断。
     */
    fun reconcileTargets(cards: List<FloatPanelCard>) {
        val wanted = LinkedHashMap<String, Int>(cards.size)
        cards.forEach { card -> wanted[card.taskKey] = card.taskId }
        val diff = FloatPanelLiveRules.diffKeys(entries.keys.toSet(), wanted.keys)
        diff.removed.forEach { key ->
            val entry = entries.remove(key) ?: return@forEach
            stopEntry(entry, "TARGET_REMOVED")
        }
        if (bridge == null) {
            if (entries.isNotEmpty()) {
                entries.values.toList().forEach { stopEntry(it, "API_UNAVAILABLE") }
                entries.clear()
            }
            if (!apiUnavailableLogged && wanted.isNotEmpty()) {
                apiUnavailableLogged = true
                ModuleLog.info("FLOAT_PANEL_LIVE_TARGETS_n0_api0")
            }
            return
        }
        var added = 0
        var restarted = 0
        wanted.forEach { (taskKey, taskId) ->
            val existing = entries[taskKey]
            when {
                existing == null -> {
                    val entry = LiveEntry(taskKey, taskId)
                    entries[taskKey] = entry
                    startEntry(entry)
                    added++
                }
                existing.taskId != taskId -> {
                    stopEntry(existing, "TASK_CHANGED")
                    val replacement = LiveEntry(taskKey, taskId)
                    entries[taskKey] = replacement
                    startEntry(replacement)
                    restarted++
                }
                !existing.running -> {
                    startEntry(existing)
                    added++
                }
            }
        }
        if (added + restarted + diff.removed.size > 0) {
            logEvent(
                "FLOAT_PANEL_LIVE_TARGETS_n" + entries.size +
                    "_add" + added + "_restart" + restarted + "_rem" + diff.removed.size + "_api1",
            )
        }
    }

    /** 停止抓帧并清空目标（面板隐藏/销毁/实时能力关闭时调用）。 */
    fun releaseAll(reason: String) {
        val count = entries.size
        entries.values.toList().forEach { entry ->
            stopEntry(entry, reason)
        }
        entries.clear()
        if (count > 0) {
            logEvent("FLOAT_PANEL_LIVE_CAPTURE_RELEASE_ALL_n" + count + "_" + reason)
        }
    }

    private fun startEntry(entry: LiveEntry) {
        if (entry.running) return
        cancelAllTimers(entry)
        entry.generation = ++generationCounter
        entry.running = true
        entry.inFlight = false
        entry.frameCount = 0
        entry.consecutiveFailures = 0
        entry.retryFailures = 0
        entry.lastReason = null
        entry.fpsWindowStart = 0L
        entry.fpsFrames = 0
        entry.fpsChanged = 0
        entry.hasDeliveredFrame = false
        entry.lastDeliveredFingerprint = 0
        entry.task = null
        entry.taskSurface = null
        entry.preferredSource = null
        entry.api = bridge
        val api = bridge ?: run {
            entry.running = false
            return
        }
        if (!resolveCaptureTarget(entry, api)) {
            enterDynamic(entry, entry.lastReason ?: "NO_SURFACE")
            return
        }
        val sources = buildCaptureSources(entry, api)
        if (sources.isEmpty()) {
            enterDynamic(entry, entry.lastReason ?: "NO_SOURCE")
            return
        }
        entry.mode = Mode.LIVE
        entry.preferredSource = entry.preferredSource
            ?.takeIf { label -> sources.any { it.label == label } }
            ?: sources.first().label
        val primary = sources.first()
        val visible =
            runCatching { taskReader.isTaskVisible(entry.task ?: return) }.getOrDefault(false)
        logEvent(
            "FLOAT_PANEL_LIVE_CAPTURE_START_task" + entry.taskId +
                "_src" + primary.sourceWidth + "x" + primary.sourceHeight +
                "_scale" + ((primary.scale * 100f).toInt() / 100f) +
                "_visible" + (if (visible) 1 else 0) +
                "_first" + primary.label +
                "_sources" + sources.map { it.label }.distinct().joinToString("|"),
        )
        scheduleFirstFrameTimeout(entry, entry.generation)
        poll(entry, entry.generation)
    }

    private fun resolveCaptureTarget(entry: LiveEntry, api: FloatPanelLiveBridge): Boolean {
        val task = findTask(entry.taskId)
        if (task == null) {
            entry.lastReason = "NO_TASK"
            return false
        }
        entry.task = task
        val taskSurface = runCatching { OemReflection.callNoArg(task, "getSurfaceControl") }.getOrNull()
        entry.taskSurface = taskSurface?.takeIf { api.isValid(it) }
        // Task Surface 缺失/无效时仍尝试窗口客户端根 Surface（隐藏任务的 Task 容器不可见，
        // 但应用 VRI 层通常仍保有最新 buffer）；两者都不可用才降级动态快照。
        if (taskSurface == null) {
            entry.lastReason = "NO_TASK_SURFACE"
        } else if (entry.taskSurface == null) {
            entry.lastReason = "INVALID_TASK_SURFACE"
        }
        return true
    }

    private fun taskBounds(task: Any): Rect? =
        runCatching { OemReflection.callNoArg(task, "getBounds") as? Rect }.getOrNull()?.let { Rect(it) }

    /**
     * 构造抓帧源候选（主线程）：
     * - Task 容器层（childrenOnly=true 抓子窗口，false 抓层自身）；
     * - 顶层 Activity 主窗口的客户端根 VRI Surface（childrenOnly=false 抓层自身，隐藏任务也能拿到最新帧）；
     * - 窗口容器 Surface（childrenOnly=true/false 兜底）；
     * 源尺寸从 SurfaceControl 宽高或任务 bounds 计算，异常巨大的隐藏容器层跳过；上次成功源优先。
     */
    private fun buildCaptureSources(entry: LiveEntry, api: FloatPanelLiveBridge): List<CaptureSource> {
        val task = entry.task ?: return emptyList()
        val bounds = taskBounds(task)
        val taskW = bounds?.width() ?: 0
        val taskH = bounds?.height() ?: 0
        val landscape = FloatPanelLiveOrientation.isLandscape(task, entry.taskId, windowController)
        val raw = ArrayList<Pair<String, Any>>(6)
        val taskSurface = runCatching { OemReflection.callNoArg(task, "getSurfaceControl") }.getOrNull()
        val windows = runCatching { api.windowSurfaces(task) }.getOrNull().orEmpty()
        val visible = runCatching { taskReader.isTaskVisible(task) }.getOrDefault(false)
        // 后台/贴边隐藏任务的 Task 容器无 buffer，直接优先 VRI 根层减少首帧源尝试耗时；
        // 屏内可见任务仍先抓合成完整的 Task 容器。
        if (visible) {
            if (taskSurface != null && api.isValid(taskSurface)) {
                raw.add("TASK" to taskSurface)
            }
            windows.forEach { raw.add(it) }
        } else {
            windows.forEach { raw.add(it) }
            if (taskSurface != null && api.isValid(taskSurface)) {
                raw.add("TASK" to taskSurface)
            }
        }
        val sources = ArrayList<CaptureSource>(raw.size * 4)
        var usableAny = false
        raw.forEach { (label, surface) ->
            if (!api.isValid(surface)) return@forEach
            val dims = sourceDimensions(api, surface, taskW, taskH) ?: return@forEach
            val (srcW, srcH) = dims
            usableAny = true
            // 横屏任务若源尺寸仍报告为竖屏（旧任务 bounds 残留在竖屏配置），先尝试横向裁剪
            // (max x min)，失败再退回原始裁剪；竖屏任务只走原始裁剪。
            val crops = FloatPanelLiveRules.captureCropCandidates(srcW, srcH, landscape)
            val modes =
                when {
                    label == "TASK" || label == "WIN" -> listOf(true, false)
                    else -> listOf(false, true)
                }
            crops.forEach { (cropSuffix, size) ->
                val (cropW, cropH) = size
                if (!FloatPanelLiveRules.usableCaptureSourceSize(cropW, cropH)) return@forEach
                val scale = FloatPanelLiveRules.captureScale(cropW, cropH)
                val crop = Rect(0, 0, cropW, cropH)
                modes.forEach { childrenOnly ->
                    val modeLabel =
                        (if (childrenOnly) label + "_CH" else label) + cropSuffix
                    sources.add(
                        CaptureSource(
                            label = modeLabel,
                            surface = surface,
                            childrenOnly = childrenOnly,
                            sourceWidth = cropW,
                            sourceHeight = cropH,
                            crop = crop,
                            scale = scale,
                        ),
                    )
                }
            }
        }
        if (!usableAny) {
            entry.lastReason = entry.lastReason ?: "NO_SOURCE"
            return emptyList()
        }
        val preferred = entry.preferredSource
        if (preferred != null) {
            sources.sortBy { if (it.label == preferred) 0 else 1 }
        }
        return sources
    }

    private fun sourceDimensions(
        api: FloatPanelLiveBridge,
        surface: Any,
        taskWidth: Int,
        taskHeight: Int,
    ): Pair<Int, Int>? {
        val surfaceW = api.width(surface)
        val surfaceH = api.height(surface)
        if (FloatPanelLiveRules.usableCaptureSourceSize(surfaceW, surfaceH)) {
            return surfaceW to surfaceH
        }
        if (FloatPanelLiveRules.usableCaptureSourceSize(taskWidth, taskHeight)) {
            return taskWidth to taskHeight
        }
        return null
    }

    private fun scheduleFirstFrameTimeout(entry: LiveEntry, generation: Long) {
        cancelFirstFrameTimeout(entry)
        val runnable =
            Runnable {
                entry.timeout = null
                if (!entry.running || entry.generation != generation || entry.mode != Mode.LIVE) {
                    return@Runnable
                }
                if (entry.frameCount == 0) {
                    enterDynamic(entry, "TIMEOUT_" + (entry.lastReason ?: "NO_FRAME"))
                }
            }
        entry.timeout = runnable
        handler.postDelayed(runnable, FIRST_FRAME_TIMEOUT_MS)
    }

    private fun cancelFirstFrameTimeout(entry: LiveEntry) {
        entry.timeout?.let { handler.removeCallbacks(it) }
        entry.timeout = null
    }

    private fun poll(entry: LiveEntry, generation: Long) {
        if (!entry.running || entry.mode != Mode.LIVE || entry.generation != generation) return
        // 丢旧帧：上一帧仍在抓取时不排队，完成回调会按当前轮询间隔安排下一次。
        if (entry.inFlight) return
        val api = entry.api
        if (api == null || entry.task == null) {
            enterDynamic(entry, entry.lastReason ?: "NO_SURFACE")
            return
        }
        val sources = buildCaptureSources(entry, api)
        if (sources.isEmpty()) {
            enterDynamic(entry, entry.lastReason ?: "NO_SOURCE")
            return
        }
        entry.inFlight = true
        val taskId = entry.taskId
        executor.execute {
            val outcome = captureFrame(api, sources)
            handler.post {
                if (entry.generation != generation) {
                    outcome.bitmap?.recycle()
                    return@post
                }
                entry.inFlight = false
                if (!entry.running) {
                    outcome.bitmap?.recycle()
                    return@post
                }
                if (entry.mode == Mode.DYNAMIC) {
                    // 降级前在途的抓帧：若成功则直接恢复实时，失败忽略（由慢重试负责）。
                    val frame = outcome.bitmap
                    if (frame != null) {
                        recoverLive(
                            entry,
                            generation,
                            frame,
                            outcome.sourceWidth,
                            outcome.sourceHeight,
                            outcome.scale,
                            outcome.sourceLabel,
                            outcome.fingerprint,
                        )
                    }
                    return@post
                }
                val frame = outcome.bitmap
                if (frame != null) {
                    entry.consecutiveFailures = 0
                    entry.lastReason = null
                    entry.frameCount++
                    val via = outcome.sourceLabel ?: "UNKNOWN"
                    if (entry.preferredSource != via) {
                        entry.preferredSource = via
                        logEvent("FLOAT_PANEL_LIVE_SOURCE_task" + taskId + "_" + via)
                    }
                    cancelFirstFrameTimeout(entry)
                    val changed =
                        !entry.hasDeliveredFrame ||
                            entry.lastDeliveredFingerprint != outcome.fingerprint
                    if (changed) {
                        entry.hasDeliveredFrame = true
                        entry.lastDeliveredFingerprint = outcome.fingerprint
                        onFrame(entry.taskKey, frame, true)
                    } else {
                        // 帧内容未变化：不触发 UI 更新，回收临时软件位图避免内存累积。
                        frame.recycle()
                    }
                    if (entry.frameCount == 1) {
                        logEvent(
                            "FLOAT_PANEL_LIVE_FIRST_FRAME_task" + taskId +
                                "_w" + frame.width + "h" + frame.height + "_via" + via,
                        )
                        logEvent(
                            "FLOAT_PANEL_LIVE_BOUND_task" + taskId +
                                "_src" + outcome.sourceWidth + "x" + outcome.sourceHeight +
                                "_frame" + frame.width + "x" + frame.height +
                                "_scale" + ((outcome.scale * 100f).toInt() / 100f) +
                                "_via" + via,
                        )
                    }
                    logCaptureFps(entry, taskId, via, changed)
                    schedulePoll(entry, generation)
                } else {
                    entry.lastReason = outcome.reason ?: "UNKNOWN"
                    entry.consecutiveFailures++
                    logEvent(
                        "FLOAT_PANEL_LIVE_CAPTURE_MISS_task" + taskId +
                            "_" + entry.lastReason + "_n" + entry.consecutiveFailures,
                    )
                    if (entry.frameCount == 0) {
                        if (entry.consecutiveFailures >= MAX_FIRST_FRAME_FAILURES) {
                            enterDynamic(entry, entry.lastReason ?: "CAPTURE_FAILED")
                        } else {
                            // 失败时立即清掉偏好源，下一轮按完整候选顺序重试其它源/层。
                            entry.preferredSource = null
                            schedulePoll(entry, generation)
                        }
                    } else if (entry.consecutiveFailures >= MAX_LIVE_LOST_FAILURES) {
                        onFrame(entry.taskKey, null, false)
                        enterDynamic(entry, entry.lastReason ?: "CAPTURE_LOST")
                    } else {
                        schedulePoll(entry, generation)
                    }
                }
            }
        }
    }

    private fun schedulePoll(entry: LiveEntry, generation: Long) {
        if (!entry.running || entry.mode != Mode.LIVE || entry.generation != generation) return
        entry.poll?.let { handler.removeCallbacks(it) }
        val runnable =
            Runnable {
                entry.poll = null
                if (entry.running && entry.mode == Mode.LIVE && entry.generation == generation) {
                    poll(entry, generation)
                }
            }
        entry.poll = runnable
        handler.postDelayed(runnable, capturePollIntervalMs)
    }

    /** 抓帧 FPS 心跳日志：降频为每任务每 5 秒最多一条（含命中源与变化帧数），不在每帧写日志。 */
    private fun logCaptureFps(entry: LiveEntry, taskId: Int, via: String, changed: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (entry.fpsWindowStart == 0L) {
            entry.fpsWindowStart = now
            entry.fpsFrames = 0
            entry.fpsChanged = 0
        }
        entry.fpsFrames++
        if (changed) entry.fpsChanged++
        val elapsed = now - entry.fpsWindowStart
        if (elapsed < FPS_LOG_INTERVAL_MS) return
        val fps = FloatPanelLiveRules.captureFps(entry.fpsFrames, elapsed)
        val changedFps = FloatPanelLiveRules.captureFps(entry.fpsChanged, elapsed)
        logEvent(
            "FLOAT_PANEL_LIVE_FPS_task" + taskId +
                "_modeCAPTURE_via" + via +
                "_fps" + fps +
                "_changed" + changedFps +
                "_frames" + entry.fpsFrames,
        )
        entry.fpsWindowStart = now
        entry.fpsFrames = 0
        entry.fpsChanged = 0
    }

    /**
     * 进入动态刷新降级（每张卡各自独立，无张数上限）：隐藏实时层让静态快照/图标占位立即可见，
     * 定时刷新 TaskSnapshot，并按更低频率持续重试抓帧（若任务重新可抓帧则恢复 LIVE）。
     */
    private fun enterDynamic(entry: LiveEntry, reason: String) {
        if (!entry.running) return
        val hadLiveFrame = entry.frameCount > 0
        // 递增代次：作废在途 poll/retry 回调，避免降级后并发把旧 LIVE 结果写回或重复置位。
        entry.generation = ++generationCounter
        val generation = entry.generation
        entry.mode = Mode.DYNAMIC
        entry.inFlight = false
        cancelFirstFrameTimeout(entry)
        entry.poll?.let { handler.removeCallbacks(it) }
        entry.poll = null
        entry.frameCount = 0
        entry.consecutiveFailures = 0
        entry.retryFailures = 0
        entry.fpsWindowStart = 0L
        entry.fpsFrames = 0
        entry.fpsChanged = 0
        entry.hasDeliveredFrame = false
        entry.lastDeliveredFingerprint = 0
        entry.lastReason = reason
        if (hadLiveFrame) {
            onFrame(entry.taskKey, null, false)
        }
        logEvent("FLOAT_PANEL_LIVE_FALLBACK_DYNAMIC_task" + entry.taskId + "_" + reason)
        scheduleDynamicRefresh(entry, generation, immediate = true)
        scheduleLiveRetry(entry, generation, initial = true)
    }

    private fun scheduleDynamicRefresh(entry: LiveEntry, generation: Long, immediate: Boolean) {
        entry.dynamicJob?.let { handler.removeCallbacks(it) }
        val runnable =
            Runnable {
                entry.dynamicJob = null
                if (!entry.running || entry.mode != Mode.DYNAMIC || entry.generation != generation) {
                    return@Runnable
                }
                onRefreshSnapshot(entry.taskKey, entry.taskId)
                scheduleDynamicRefresh(entry, generation, immediate = false)
            }
        entry.dynamicJob = runnable
        handler.postDelayed(runnable, if (immediate) 0L else DYNAMIC_REFRESH_MS)
    }

    /**
     * 动态降级期间的低频抓帧重试：失败次数按指数退避到上限（不永久降级），
     * 任一次成功即恢复 LIVE；仅在面板可见且该卡仍处于 DYNAMIC 时继续。
     */
    private fun scheduleLiveRetry(entry: LiveEntry, generation: Long, initial: Boolean) {
        entry.retryJob?.let { handler.removeCallbacks(it) }
        val delay =
            if (initial) {
                LIVE_RETRY_INITIAL_MS
            } else {
                FloatPanelLiveRules.retryDelayMs(
                    maxOf(1, entry.retryFailures),
                    FloatPanelLiveRules.CAPTURE_RETRY_BASE_MS,
                    FloatPanelLiveRules.CAPTURE_RETRY_MAX_MS,
                )
            }
        val runnable =
            Runnable {
                entry.retryJob = null
                if (!entry.running || entry.mode != Mode.DYNAMIC || entry.generation != generation) {
                    return@Runnable
                }
                if (entry.inFlight) {
                    scheduleLiveRetry(entry, generation, initial = false)
                    return@Runnable
                }
                retryLive(entry, generation)
            }
        entry.retryJob = runnable
        handler.postDelayed(runnable, delay)
    }

    private fun onRetryMiss(entry: LiveEntry, generation: Long, reason: String) {
        if (entry.generation != generation) return
        entry.retryFailures++
        val delay =
            FloatPanelLiveRules.retryDelayMs(
                entry.retryFailures,
                FloatPanelLiveRules.CAPTURE_RETRY_BASE_MS,
                FloatPanelLiveRules.CAPTURE_RETRY_MAX_MS,
            )
        if (entry.lastReason != "RETRY_" + reason) {
            entry.lastReason = "RETRY_" + reason
            logger(
                Log.DEBUG,
                "FLOAT_PANEL_LIVE_RETRY_MISS_task" + entry.taskId + "_" + reason +
                    "_n" + entry.retryFailures + "_in" + delay,
                null,
            )
        }
        scheduleLiveRetry(entry, generation, initial = false)
    }

    private fun retryLive(entry: LiveEntry, generation: Long) {
        if (entry.inFlight) return
        val api = entry.api ?: return
        if (!resolveCaptureTarget(entry, api)) {
            onRetryMiss(entry, generation, entry.lastReason ?: "NO_SURFACE")
            return
        }
        val sources = buildCaptureSources(entry, api)
        if (sources.isEmpty()) {
            onRetryMiss(entry, generation, entry.lastReason ?: "NO_SOURCE")
            return
        }
        entry.inFlight = true
        executor.execute {
            val outcome = captureFrame(api, sources)
            handler.post {
                if (entry.generation != generation) {
                    outcome.bitmap?.recycle()
                    return@post
                }
                entry.inFlight = false
                if (!entry.running || entry.mode != Mode.DYNAMIC) {
                    outcome.bitmap?.recycle()
                    return@post
                }
                val frame = outcome.bitmap
                if (frame != null) {
                    recoverLive(
                        entry,
                        generation,
                        frame,
                        outcome.sourceWidth,
                        outcome.sourceHeight,
                        outcome.scale,
                        outcome.sourceLabel,
                        outcome.fingerprint,
                    )
                } else {
                    onRetryMiss(entry, generation, outcome.reason ?: "UNKNOWN")
                }
            }
        }
    }

    private fun recoverLive(
        entry: LiveEntry,
        generation: Long,
        frame: Bitmap,
        srcWidth: Int,
        srcHeight: Int,
        scale: Float,
        via: String?,
        fingerprint: Int,
    ) {
        if (!entry.running || entry.generation != generation) {
            frame.recycle()
            return
        }
        entry.mode = Mode.LIVE
        entry.frameCount = 1
        entry.consecutiveFailures = 0
        entry.retryFailures = 0
        entry.fpsWindowStart = SystemClock.elapsedRealtime()
        entry.fpsFrames = 0
        entry.fpsChanged = 0
        entry.hasDeliveredFrame = true
        entry.lastDeliveredFingerprint = fingerprint
        entry.lastReason = null
        val sourceLabel = via ?: "UNKNOWN"
        if (entry.preferredSource != sourceLabel) {
            entry.preferredSource = sourceLabel
            logEvent("FLOAT_PANEL_LIVE_SOURCE_task" + entry.taskId + "_" + sourceLabel)
        }
        entry.dynamicJob?.let { handler.removeCallbacks(it) }
        entry.dynamicJob = null
        entry.retryJob?.let { handler.removeCallbacks(it) }
        entry.retryJob = null
        cancelFirstFrameTimeout(entry)
        onFrame(entry.taskKey, frame, true)
        logEvent(
            "FLOAT_PANEL_LIVE_RECOVERED_task" + entry.taskId +
                "_w" + frame.width + "h" + frame.height + "_via" + sourceLabel,
        )
        logEvent(
            "FLOAT_PANEL_LIVE_FIRST_FRAME_task" + entry.taskId +
                "_w" + frame.width + "h" + frame.height + "_via" + sourceLabel,
        )
        logEvent(
            "FLOAT_PANEL_LIVE_BOUND_task" + entry.taskId +
                "_src" + srcWidth + "x" + srcHeight +
                "_frame" + frame.width + "x" + frame.height +
                "_scale" + ((scale * 100f).toInt() / 100f) +
                "_via" + sourceLabel,
        )
        schedulePoll(entry, generation)
    }

    private fun stopEntry(entry: LiveEntry, reason: String) {
        val wasActive = entry.running || entry.inFlight || entry.mode != Mode.IDLE
        cancelAllTimers(entry)
        entry.running = false
        entry.mode = Mode.IDLE
        entry.inFlight = false
        entry.frameCount = 0
        entry.consecutiveFailures = 0
        entry.retryFailures = 0
        entry.fpsWindowStart = 0L
        entry.fpsFrames = 0
        entry.fpsChanged = 0
        entry.hasDeliveredFrame = false
        entry.lastDeliveredFingerprint = 0
        entry.lastReason = null
        entry.task = null
        entry.taskSurface = null
        entry.preferredSource = null
        entry.api = null
        entry.generation = ++generationCounter
        if (wasActive) {
            onFrame(entry.taskKey, null, false)
            logEvent("FLOAT_PANEL_LIVE_RELEASED_task" + entry.taskId + "_" + reason)
        }
    }

    private fun cancelAllTimers(entry: LiveEntry) {
        cancelFirstFrameTimeout(entry)
        entry.poll?.let { handler.removeCallbacks(it) }
        entry.poll = null
        entry.dynamicJob?.let { handler.removeCallbacks(it) }
        entry.dynamicJob = null
        entry.retryJob?.let { handler.removeCallbacks(it) }
        entry.retryJob = null
    }

    /** 单次抓帧的完整结果：成功位图 + 命中的抓帧源，或具体失败原因（含各源摘要）。 */
    private class CaptureOutcome(
        val bitmap: Bitmap?,
        val reason: String?,
        val sourceLabel: String? = null,
        val sourceWidth: Int = 0,
        val sourceHeight: Int = 0,
        val scale: Float = 1f,
        val fingerprint: Int = 0,
    )

    /**
     * 后台线程按候选源依次只读抓帧：优先上次成功源；每个源尝试 captureLayers（Task 容器 / 隐藏任务
     * 仍保有 buffer 的窗口客户端根 VRI Surface）→ asBitmap → 复制软件位图 → 关闭 HardwareBuffer；
     * 全部源失败时返回带源标签的失败原因摘要（如 WIN_VRI:EMPTY_FRAME）。
     */
    private fun captureFrame(api: FloatPanelLiveBridge, sources: List<CaptureSource>): CaptureOutcome {
        var lastReason: String? = null
        for (source in sources) {
            val call = api.captureLayers(source.surface, source.crop, source.scale, source.childrenOnly)
            val shot = call.shot
            if (shot == null) {
                lastReason = source.label + ":" + (call.error ?: "SHOT_NULL")
                continue
            }
            val buffer = api.hardwareBuffer(shot)
            val outcome =
                try {
                    if (api.containsSecureLayers(shot)) {
                        CaptureOutcome(null, source.label + ":SECURE")
                    } else {
                        val hardware = api.asBitmap(shot)
                        if (hardware == null) {
                            CaptureOutcome(null, source.label + ":BITMAP_NULL")
                        } else {
                            val software = copyToSoftwareBitmap(hardware)
                            if (software == null) {
                                CaptureOutcome(null, source.label + ":COPY_FAILED")
                            } else if (looksEmpty(software)) {
                                software.recycle()
                                CaptureOutcome(null, source.label + ":EMPTY_FRAME")
                            } else {
                                CaptureOutcome(
                                    bitmap = software,
                                    reason = null,
                                    sourceLabel = source.label,
                                    sourceWidth = source.sourceWidth,
                                    sourceHeight = source.sourceHeight,
                                    scale = source.scale,
                                    fingerprint = frameFingerprint(software),
                                )
                            }
                        }
                    }
                } finally {
                    api.closeBuffer(buffer)
                }
            if (outcome.bitmap != null) return outcome
            lastReason = outcome.reason ?: (source.label + ":FAILED")
        }
        return CaptureOutcome(null, lastReason ?: "NO_SOURCE")
    }

    /** 硬件位图复制到软件 ARGB_8888（ImageView 兼容）。 */
    private fun copyToSoftwareBitmap(source: Bitmap): Bitmap? {
        if (source.width <= 0 || source.height <= 0) return null
        return runCatching { source.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull()
    }

    /**
     * 轻量帧指纹（8x8 采样哈希，在后台线程计算）：内容未变化时主线程不调用 setImageBitmap，
     * 避免 165Hz 轮询下无意义的 UI 重绘与位图分配累积。
     */
    private fun frameFingerprint(bitmap: Bitmap): Int {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return 0
        val stepX = maxOf(1, w / 8)
        val stepY = maxOf(1, h / 8)
        var hash = 17
        var y = stepY / 2
        while (y < h) {
            var x = stepX / 2
            while (x < w) {
                val pixel = runCatching { bitmap.getPixel(x, y) }.getOrNull() ?: 0
                hash = 31 * hash + pixel
                x += stepX
            }
            y += stepY
        }
        return hash
    }

    /** 采样少量像素判断是否为空帧（全透明或全黑），避免隐藏任务返回黑帧盖住静态快照。 */
    private fun looksEmpty(bitmap: Bitmap): Boolean {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return true
        val stepX = maxOf(1, w / 5)
        val stepY = maxOf(1, h / 5)
        var transparent = true
        var black = true
        var samples = 0
        var y = stepY / 2
        while (y < h) {
            var x = stepX / 2
            while (x < w) {
                val pixel = runCatching { bitmap.getPixel(x, y) }.getOrNull() ?: return true
                samples++
                if (((pixel ushr 24) and 0xFF) != 0) transparent = false
                if (pixel != 0xFF000000.toInt()) black = false
                if (!transparent && !black) return false
                x += stepX
            }
            y += stepY
        }
        return samples == 0 || transparent || black
    }

    private fun findTask(taskId: Int): Any? {
        runCatching { taskReader.tasksOfFocusedDisplay() }
            .getOrNull()
            ?.firstOrNull {
                runCatching { taskReader.taskIdOf(it) == taskId }.getOrDefault(false)
            }
            ?.let { return it }
        return runCatching {
            val atms = OemReflection.readField(windowController, "mAtms")
            val root = OemReflection.readField(atms, "mRootWindowContainer")
            OemReflection.call(root, "anyTaskForId", taskId, 0)
        }.getOrNull()
    }

    private class LiveEntry(val taskKey: String, var taskId: Int) {
        var mode: Mode = Mode.IDLE
        var generation: Long = 0L
        var running: Boolean = false
        var inFlight: Boolean = false
        var frameCount: Int = 0
        var consecutiveFailures: Int = 0
        var retryFailures: Int = 0
        var fpsWindowStart: Long = 0L
        var fpsFrames: Int = 0
        var fpsChanged: Int = 0
        var hasDeliveredFrame: Boolean = false
        var lastDeliveredFingerprint: Int = 0
        var lastReason: String? = null
        var task: Any? = null
        var taskSurface: Any? = null
        var preferredSource: String? = null
        var api: FloatPanelLiveBridge? = null
        var timeout: Runnable? = null
        var poll: Runnable? = null
        var dynamicJob: Runnable? = null
        var retryJob: Runnable? = null
    }

    private companion object {
        /** 首帧超时：到期仍无有效帧则转入动态刷新降级。 */
        const val FIRST_FRAME_TIMEOUT_MS = 800L

        /** 首帧前连续抓帧失败次数上限（含超时任一先到）。 */
        const val MAX_FIRST_FRAME_FAILURES = 2

        /** 实时进行中连续失败次数上限（超过则回退动态刷新）。 */
        const val MAX_LIVE_LOST_FAILURES = 3

        /** 动态刷新静态快照的间隔（仅面板可见且该卡降级为 DYNAMIC 时运行）。 */
        const val DYNAMIC_REFRESH_MS = 1600L

        /** 刚降级后第一次重试的延迟（先让静态快照稳定显示）；后续按指数退避。 */
        const val LIVE_RETRY_INITIAL_MS = 1200L

        /** 抓帧 FPS 心跳日志间隔：每任务每 5 秒最多一条（不逐帧写盘；多卡时降低系统高压日志负担）。 */
        const val FPS_LOG_INTERVAL_MS = 5_000L
    }
}
