package io.github.hoerire.free.hook

import android.app.BroadcastOptions
import android.content.ClipData
import android.content.ClipDescription
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import io.github.hoerire.free.bubble.ClipboardClassifier
import io.github.hoerire.free.config.ModulePreferences
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.runtime.OemReflection
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.platform.coloros.WindowMuteEvents
import io.github.hoerire.free.runtime.OemClasses
import java.util.concurrent.ConcurrentHashMap
import android.content.res.Resources
import android.hardware.display.DisplayManager
import android.util.DisplayMetrics
import android.view.Display
import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewConfiguration
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.gesture.AdaptiveCornerGestureConfig
import io.github.hoerire.free.gesture.CornerGestureConfig
import io.github.hoerire.free.gesture.CornerGestureEngine
import io.github.hoerire.free.gesture.CornerSide
import io.github.hoerire.free.gesture.CornerTriggerRegion
import io.github.hoerire.free.gesture.GestureAction
import io.github.hoerire.free.gesture.GesturePhase
import io.github.hoerire.free.runtime.ModuleEnvironmentState

/**
 * system_server 侧的剪贴板分类。
 *
 * Android 10+ 的剪贴板读取受焦点限制，在 SystemUI 中直接监听 ClipboardManager 无法取得内容；
 * 因此在实际写入剪贴板的进程中 hook `ClipboardService.setPrimaryClip`，将分类结果
 * 定向广播给 SystemUI 的气泡子系统。仅传分类后的短文本，不传整段剪贴板。
 */
internal class ClipboardSuggestionHook(
    private val module: XposedModule,
    private val enabled: () -> Boolean,
    private val logger: (priority: Int, code: String, throwable: Throwable?) -> Unit,
) {
    private var lastSignature: String? = null
    private var lastAt = 0L

    fun install(classLoader: ClassLoader) {
        val outer =
            SERVICE_CLASSES.firstNotNullOfOrNull { name ->
                runCatching { Class.forName(name, false, classLoader) }.getOrNull()
            }
        if (outer == null) {
            logger(Log.INFO, "CLIPBOARD_SUGGESTION_CLASS_MISSING", null)
            return
        }
        // 写入剪贴板的方法不一定声明在服务类本体上：ColorOS 将 AIDL 实现移入
        // `ClipboardService$ClipboardImpl`，本体仅剩 Internal 系列。因此将嵌套类一并纳入候选，
        // 再按「第一个参数为 ClipData + 名称为写入语义」筛选方法。
        val allClasses =
            (listOf(outer) + outer.declaredClasses.filterNot { it.name.contains("$$") })
                .distinct()
        val allMethods = allClasses.flatMap { it.declaredMethods.toList() }
        val named = allMethods.filter { isClipboardWrite(it, requireNameHint = true) }
        val candidates = named.ifEmpty { allMethods.filter { isClipboardWrite(it, requireNameHint = false) } }
        var count = 0
        for (method in candidates) {
            method.apply { isAccessible = true }
            runCatching {
                module
                    .hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.clipboard." + method.name + "." + method.parameterCount)
                    .intercept { hookCall ->
                        val proceeded = hookCall.proceed()
                        (hookCall.args?.firstOrNull() as? ClipData)?.let { clip ->
                            runCatching { onClipboardChanged(clip, hookCall.thisObject) }
                        }
                        proceeded
                    }
                count++
            }.onFailure {
                logger(Log.WARN, "CLIPBOARD_SUGGESTION_HOOK_FAILED_" + method.name, it)
            }
        }
        logger(
            Log.INFO,
            if (count > 0) "CLIPBOARD_SUGGESTION_HOOKS_$count" else "CLIPBOARD_SUGGESTION_HOOKS_NONE",
            null,
        )
        // 全部未挂载时输出候选签名，避免仅凭推测：类名 + 方法名 + 参数类型足以定位版本差异。
        if (count == 0) {
            allClasses.flatMap { it.declaredMethods.toList() }
                .take(MAX_DIAGNOSTIC_METHODS)
                .forEachIndexed { index, m ->
                    logger(
                        Log.INFO,
                        "CLIPBOARD_SUGGESTION_CAND_" + index + "_" + m.declaringClass.simpleName +
                            "_" + m.name + "_" +
                            m.parameterTypes.joinToString(",") { it.simpleName },
                        null,
                    )
                }
        }
    }

    /** 第一个参数为剪贴板、且名称为「写入」语义的方法。 */
    private fun isClipboardWrite(method: java.lang.reflect.Method, requireNameHint: Boolean): Boolean {
        val parameters = method.parameterTypes
        if (parameters.isEmpty()) return false
        if (!ClipData::class.java.isAssignableFrom(parameters[0])) return false
        val lower = method.name.lowercase()
        return if (requireNameHint) {
            lower.contains("setprimary")
        } else {
            lower.contains("set") || lower.contains("write")
        }
    }

    /**
     * 服务自身的 Context：方法可能声明在嵌套类上，此时 Context 位于外部类，
     * 需沿 `this$0` 向外查找；`ClipboardService` 本身不带 `mContext`，
     * 最后退回 `ActivityThread` 的系统上下文。
     */
    private fun contextOf(service: Any?): Context? {
        var current: Any? = service
        repeat(MAX_CONTEXT_DEPTH) {
            val target = current ?: return@repeat
            (OemReflection.readField(target, "mContext") as? Context)?.let { return it }
            current = OemReflection.readField(target, "this$0")
        }
        return systemContext()
    }

    private var cachedSystemContext: Context? = null

    /** system_server 里没有现成 Context，`ActivityThread#getSystemContext` 是唯一稳定来源。 */
    private fun systemContext(): Context? {
        cachedSystemContext?.let { return it }
        val context = OemReflection.systemContext()
        cachedSystemContext = context
        return context
    }

    private fun onClipboardChanged(clip: ClipData, service: Any?) {
        if (!enabled()) return
        if (clip.itemCount == 0) return
        // 密码管理器等会标记敏感剪贴板；此类内容不应出现在搜索建议中。
        if (clip.description?.extras
                ?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false) == true
        ) {
            return
        }
        // 复制文件 / 图片时 ClipData 里是 URI，不是可执行文本，直接忽略。
        if (ClipboardClassifier.isUriClip(clip)) return
        val context = contextOf(service) ?: return
        // 多条目复制（多段选中）同样须全部参与分类，否则会遗漏后续链接。
        val text = ClipboardClassifier.textOf(clip, context)
        if (text.isEmpty()) return
        if (ClipboardClassifier.isFileOrUriPayload(text)) return
        val results = ClipboardClassifier.classifyAll(text)
        if (results.isEmpty()) return
        val signature =
            results.joinToString(separator = ";") { "${it.kind}=${it.value}" }
        val now = SystemClock.elapsedRealtime()
        if (signature == lastSignature && now - lastAt < 3_000L) return
        lastSignature = signature
        lastAt = now
        val intent =
            Intent(ModulePreferences.ACTION_CLIPBOARD_SUGGESTION)
                .setPackage(KnownPackages.SYSTEM_UI)
                .putExtra(
                    ModulePreferences.EXTRA_CLIP_KINDS,
                    results.map { it.kind }.toIntArray(),
                )
                .putExtra(
                    ModulePreferences.EXTRA_CLIP_VALUES,
                    results.map { it.value }.toTypedArray(),
                )
                .putExtra(
                    ModulePreferences.EXTRA_CLIP_DISPLAYS,
                    results.map { it.display }.toTypedArray(),
                )
                .putExtra(
                    ModulePreferences.EXTRA_CLIP_APPS,
                    results.map { it.appPackage.orEmpty() }.toTypedArray(),
                )
                .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        // 公开发送方 UID：SystemUI 接收端据此只接受 system_server 的剪贴板建议。
        val options = BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle()
        context.sendBroadcast(intent, null, options)
        logger(Log.INFO, "CLIPBOARD_SUGGESTION_SENT_${results.size}", null)
    }

    private companion object {
        /**
         * 写入剪贴板的服务类名候选。
         *
         * AOSP 始终为 `com.android.server.clipboard.ClipboardService`；ColorOS 将 AIDL 实现
         * 移入其内部类 `ClipboardService$ClipboardImpl`，本体会被自动展开为候选，
         * 因此此处仅列出服务本体及其厂商变体。
         */
        val SERVICE_CLASSES =
            listOf(
                "com.android.server.clipboard.ClipboardService",
                "com.oplus.server.clipboard.ClipboardService",
            )

        /** 没挂上 hook 时最多打印多少条方法签名用于定位版本差异。 */
        const val MAX_DIAGNOSTIC_METHODS = 40

        /** 顺着 `this$0` 找 Context 的最大层数。 */
        const val MAX_CONTEXT_DEPTH = 3
    }
}

/**
 * system_server 侧的「即将休眠」检测，供常亮建议使用。
 *
 * `PowerManagerService` 每次重算用户活动汇总时会给出屏幕所处的阶段：
 * 仅 DIMMED 位（2）或汇总为 0，表示屏幕正在变暗、即将休眠。此处将结论写入
 * [ModulePreferences.KEY_PRE_SLEEP_ARMED]；SystemUI 侧轮询该标志后弹出「保持常亮」气泡。
 *
 * 两条约束：
 * 1. 钩子运行于 PowerManagerService 的持锁路径，函数内不执行 binder 调用，
 *    写入一律交主线程；
 * 2. 仅在取值变化时写入一次 `Settings.Global`，避免用户每次触摸都写入设置。
 */
internal class PreSleepDetectionHook(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
    private val logger: (priority: Int, code: String, throwable: Throwable?) -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())

    /** 已落盘值的进程内镜像；[ARMED_UNRECORDED] 表示镜像不可信，下一次判定必须重新写一次。 */
    @Volatile
    private var lastArmed = ARMED_UNRECORDED

    /** 上一次判定时「常亮建议」是否处于开启状态：翻转时 [lastArmed] 必须作废，见 [detect]。 */
    @Volatile
    private var lastWatching = false

    fun install(classLoader: ClassLoader) {
        val powerClass =
            runCatching {
                Class.forName("com.android.server.power.PowerManagerService", false, classLoader)
            }.getOrNull()
        if (powerClass == null) {
            logger(Log.INFO, "PRESLEEP_HOOKS_NONE", null)
            return
        }
        val methods =
            powerClass.declaredMethods.filter {
                it.name == "updateUserActivitySummaryLocked" &&
                    it.parameterTypes.any { type -> type == Long::class.javaPrimitiveType }
            }
        if (methods.isEmpty()) {
            logger(Log.INFO, "PRESLEEP_HOOKS_NONE", null)
            return
        }
        methods.forEachIndexed { index, method ->
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.presleep.$index")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    runCatching { detect(hookCall.thisObject) }
                    proceeded
                }
        }
        logger(Log.INFO, "PRESLEEP_HOOKS_" + methods.size, null)
        // 上一轮进程留下的标志是不准的，启动即清一次。
        handler.post { write(0) }
    }

    private fun detect(service: Any?) {
        val snapshot = configuration.snapshot
        val watching = snapshot.suggestionsActive && snapshot.suggestionKeepAwake
        // 开关状态翻转时作废镜像（置为「未记录」）：展示端 setEnabled 与灭屏均会将
        // KEY_PRE_SLEEP_ARMED 置 0，注入侧收不到该次写入。若镜像保持旧值，
        // 重新开启后的首次变暗会因 armed == lastArmed 提前返回，本轮状态不再落盘。
        // 关闭期间仅作废镜像、不写 Settings；置 0 仍由展示端单向负责。
        if (!watching || !lastWatching) lastArmed = ARMED_UNRECORDED
        lastWatching = watching
        if (!watching) return
        val armed = if (isDimOrSleepImminent(service)) 1 else 0
        if (armed == lastArmed) return
        probe(service, armed)
        handler.post { write(armed) }
    }

    /**
     * 诊断：把判定所看到的原始信号打出来。
     *
     * 走 DEBUG 通道（不受 `info` 的按 code 去重影响），仅在取值翻转时输出，
     * 每次翻转一行。播放视频时屏幕本不应休眠（应用持有 `FLAG_KEEP_SCREEN_ON`）；
     * 若此时仍判定为「即将休眠」，该行将显示具体出错的字段。
     */
    private fun probe(service: Any?, armed: Int) {
        runCatching {
            val legacy = OemReflection.readField(service, "mUserActivitySummary")
            val stayOn = OemReflection.readField(service, "mStayOn")
            val override =
                OemReflection.readField(service, "mUserActivityTimeoutOverrideFromWindowManager")
            val groups =
                powerGroupsOf(service).map { group ->
                    val wakefulness = OemReflection.readField(group, "mWakefulness")
                    val summary = OemReflection.readField(group, "mUserActivitySummary")
                    val timeout = OemReflection.readField(group, "mScreenOffTimeout")
                    "w" + wakefulness + "s" + summary + "t" + timeout
                }
            logger(
                Log.DEBUG,
                "PRESLEEP_PROBE_arm" + armed + "_legacy[" + legacy + "]_groups" + groups +
                    "_stayOn" + stayOn + "_ovr" + override,
                null,
            )
        }
    }

    /**
     * 屏幕是否正处在「变暗 / 即将息屏」。
     *
     * 两个来源都要看：
     * - Android 16 起将用户活动汇总移入 `PowerGroup`（PSM 上仅有 `mPowerGroups`），
     *   旧版本才在 `PowerManagerService` 上直接持有 `mUserActivitySummary`；
     * - 汇总值：BRIGHT=1，DIMMED=2，0 表示没有可继续的屏幕状态（即将息屏）。
     *   还须确认该组的 wakefulness 为 AWAKE，否则息屏后汇总同为 0，会误判。
     */
    private fun isDimOrSleepImminent(service: Any?): Boolean {
        (OemReflection.readField(service, "mUserActivitySummary") as? Int)?.let { summary ->
            return (summary and DIMMED_BIT) != 0 || summary == 0
        }
        for (group in powerGroupsOf(service)) {
            val wakefulness = OemReflection.readField(group, "mWakefulness") as? Int
            if (wakefulness != WAKEFULNESS_AWAKE) continue
            val summary = OemReflection.readField(group, "mUserActivitySummary") as? Int ?: continue
            if ((summary and DIMMED_BIT) != 0 || summary == 0) return true
        }
        return false
    }

    /** `mPowerGroups` 是 `SparseArray<PowerGroup>`，反射取一遍值。 */
    private fun powerGroupsOf(service: Any?): List<Any?> {
        val raw = OemReflection.readField(service, "mPowerGroups") ?: return emptyList()
        return when (raw) {
            is Map<*, *> -> raw.values.filterNotNull()
            is Iterable<*> -> raw.filterNotNull()
            is Array<*> -> raw.filterNotNull()
            else -> sparseArrayValues(raw)
        }
    }

    private fun sparseArrayValues(array: Any): List<Any?> =
        runCatching {
            val size = array.javaClass.getMethod("size").invoke(array) as Int
            val valueAt = array.javaClass.getMethod("valueAt", Int::class.javaPrimitiveType!!)
            (0 until size).mapNotNull { index -> valueAt.invoke(array, index) }
        }.getOrDefault(emptyList())

    private fun write(armed: Int) {
        val context = systemContext() ?: return
        val resolver = context.contentResolver
        runCatching {
            val current =
                Settings.Global.getInt(
                    resolver,
                    ModulePreferences.KEY_PRE_SLEEP_ARMED,
                    0,
                )
            if (current != armed) {
                Settings.Global.putInt(
                    resolver,
                    ModulePreferences.KEY_PRE_SLEEP_ARMED,
                    armed,
                )
            }
            lastArmed = armed
        }.onFailure { logger(Log.WARN, "PRESLEEP_WRITE_FAILED", it) }
    }

    /** system_server 里没有现成 Context，ActivityThread 的系统上下文是唯一稳定来源。 */
    private fun systemContext(): Context? = OemReflection.systemContext()

    private companion object {
        /** 「未记录」：与 0/1 都不同，保证开关翻转后的第一次判定一定写入。 */
        const val ARMED_UNRECORDED = Int.MIN_VALUE

        /** 用户活动汇总里的 DIMMED 位。 */
        const val DIMMED_BIT = 2

        /** 亮屏唤醒态：PowerManagerInternal.WAKEFULNESS_AWAKE */
        const val WAKEFULNESS_AWAKE = 1
    }
}

/**
 * 任务被移除时向长按静音投递「窗口已消失」事件。
 *
 * 关闭小窗走 `FlexibleTaskController` 的退场入口（事件在
 * [OutsideTapCloseExitHook] 中投递）；划掉任务、应用被杀、被系统清理等路径不走退场，
 * 任务直接从任务栈消失。若静音只依赖退场事件回收，上述情况会遗留永久静音，
 * 故在此补一路：`Task.removeImmediately()`（`removeIfPossible()` 内部亦调用它）。
 */
internal class WindowMuteHook(private val module: XposedModule) {

    fun install(classLoader: ClassLoader) {
        val taskClass =
            runCatching { classLoader.loadClass(OemClasses.TASK) }.getOrNull()
                ?: run {
                    ModuleLog.warn("WINDOW_MUTE_TASK_UNAVAILABLE", null)
                    return
                }
        var installed = 0
        for ((name, arity) in REMOVE_METHODS) {
            val method =
                runCatching {
                    taskClass.declaredMethods.firstOrNull {
                        it.name == name && it.parameterCount == arity
                    } ?: taskClass.methods.firstOrNull {
                        it.name == name && it.parameterCount == arity
                    }
                }.getOrNull() ?: continue
            installOn(method) || continue
            installed++
        }
        if (installed == 0) {
            ModuleLog.warn("WINDOW_MUTE_REMOVE_UNAVAILABLE", null)
        } else {
            ModuleLog.install("WINDOW_MUTE_REMOVAL_HOOK_INSTALLED_n" + installed)
        }
    }

    private fun installOn(method: java.lang.reflect.Method): Boolean =
        runCatching {
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.system.window_mute_removal_" + method.name + "_" + method.parameterCount)
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    val taskId = OemReflection.readField(hookCall.thisObject, "mTaskId") as? Int ?: -1
                    WindowMuteEvents.windowClosed(taskId)
                    proceeded
                }
            true
        }.getOrElse { exception ->
            ModuleLog.warn("WINDOW_MUTE_REMOVAL_HOOK_FAILED_" + method.name, exception)
            false
        }

    private companion object {
        /** Task 的移除入口；ColorOS 16 是 0 参的 removeImmediately。 */
        val REMOVE_METHODS =
            listOf(
                "removeImmediately" to 0,
                "removeImmediately" to 1,
                "removeIfPossible" to 0,
            )
    }
}

/**
 * 「正在主动关窗」的短标记。
 *
 * 贴边挂机守卫按贴边浮标列表生效：贴边浮标展开成小窗后，任务通常仍留在浮动列表；
 * 用户关闭时系统走 ExitFlexibleTaskToBackStrategy → 任务回后台并停止；
 * 保活会一并拦下这次停止，结果窗口只暂停、不消失。
 *
 * 关闭是用户的明确意图，优先于保活：closeTask 开始时按任务号挂标记，
 * [FloatKeepAliveHook] 在该时段内不再接管此任务的暂停/停止。
 */
internal object TaskCloseGuard {

    /**
     * 覆盖退出动画与状态收尾；关闭失败时亦会较快自然过期。
     *
     * 冷启动应用/高负载下退场事务可能超过 1.5s；时间过短会使保活在收尾阶段重新接管，
     * 窗口停留在最上层（「关闭后未消失」）。因此取 3s：关闭失败时仅多等一会儿。
     */
    private const val WINDOW_MS = 3_000L

    private val closing = ConcurrentHashMap<Int, Long>()

    fun begin(taskId: Int) {
        if (taskId <= 0) return
        closing[taskId] = SystemClock.uptimeMillis() + WINDOW_MS
    }

    fun active(taskId: Int): Boolean {
        if (taskId <= 0) return false
        val until = closing[taskId] ?: return false
        if (SystemClock.uptimeMillis() <= until) return true
        closing.remove(taskId)
        return false
    }

    /**
     * 「该包刚被用户关闭」的包名级短标记。
     *
     * 关闭由贴边浮标打开的小窗后，应用退回后台、桌面成为前台；自动贴边会把这次切换
     * 误判为「上滑返回桌面」，0.6 秒后重新挂一个贴边浮标，桌面上因此多出残留的贴边浮标。
     * 标记有效期内自动贴边直接跳过。
     */
    private val closingPackages = ConcurrentHashMap<String, Long>()
    private const val PACKAGE_WINDOW_MS = 2_500L

    fun markClosingPackage(packageName: String?) {
        if (packageName.isNullOrEmpty()) return
        closingPackages[packageName] = SystemClock.uptimeMillis() + PACKAGE_WINDOW_MS
    }

    fun closingPackage(packageName: String?): Boolean {
        if (packageName.isNullOrEmpty()) return false
        val until = closingPackages[packageName] ?: return false
        if (SystemClock.uptimeMillis() <= until) return true
        closingPackages.remove(packageName)
        return false
    }
}

/**
 * 阻止「从角落斜滑」被系统 Home/最近任务手势接管。
 *
 * 系统手势的入口是 com.android.server.wm.SystemGesturesPointerEventListener：
 * 它是 WMS 的指针监听器，既不受 pilferPointers 影响，也不受 updateInvalidRegion
 * 挖出的区域影响；因此角落斜滑时它仍会将整屏缩放为最近任务。
 *
 * 与协调器共用 [CornerGestureGate] 环境闸门，并按 [CornerGestureEngine] 的同款方向
 * 判定延迟抑制：DOWN 先放行，确认是角区斜推后才丢弃后续事件；纯垂直上滑（系统手势）
 * 与多指触摸不受影响。菜单自身走模块的 gesture monitor，不经过此处。
 */
internal class SystemGestureSuppressor(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
    private val environment: ModuleEnvironmentState? = null,
) {
    private val gestureEngine = CornerGestureEngine()
    @Volatile private var suppressing = false
    private var tracking = false
    private var trackedPointerId = MotionEvent.INVALID_POINTER_ID
    private var gestureConfig: CornerGestureConfig? = null
    private var touchSlopPx = -1f

    fun install(loader: ClassLoader) {
        // 与 UahInputSuppressor 共用 system_server 内的同一份环境状态（含前台包名观察）。
        val resolvedEnvironment = environment ?: CornerGestureGate.sharedEnvironment()
        if (resolvedEnvironment == null) {
            ModuleLog.warn("SYSTEM_GESTURE_SUPPRESS_ENV_UNAVAILABLE")
            return
        }
        val cornerGate = CornerGestureGate(configuration, resolvedEnvironment)
        val target =
            runCatching { loader.loadClass(CLASS_NAME) }.getOrNull()
                ?: run {
                    ModuleLog.warn("SYSTEM_GESTURE_SUPPRESS_TARGET_MISSING")
                    return
                }
        val method =
            target.declaredMethods.firstOrNull { it.name == "onPointerEvent" && it.parameterCount == 1 }
                ?: run {
                    ModuleLog.warn("SYSTEM_GESTURE_SUPPRESS_METHOD_MISSING")
                    return
                }
        method.apply { isAccessible = true }
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.system.gesture_suppress")
            .intercept { hookCall ->
                val event = hookCall.getArg(0) as? MotionEvent
                if (event == null) return@intercept hookCall.proceed()
                val settings = configuration.snapshot
                // 开关关闭（含底角全关）时立即复位，不得继续吞掉后续事件。
                if (!settings.cornerInteractionActive) {
                    resetGesture()
                    return@intercept hookCall.proceed()
                }
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        resetGesture()
                        if (!event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN) ||
                            event.pointerCount != 1 ||
                            event.getToolType(0) != MotionEvent.TOOL_TYPE_FINGER ||
                            !cornerGate.isAllowed(settings)
                        ) {
                            return@intercept hookCall.proceed()
                        }
                        val metrics = CornerDisplayMetrics.resolve()
                        val config =
                            AdaptiveCornerGestureConfig.create(
                                displayWidth = metrics.widthPixels.toFloat(),
                                displayHeight = metrics.heightPixels.toFloat(),
                                touchSlop = touchSlop(),
                                density = metrics.density,
                                triggerRangeDp = settings.cornerTriggerRangeDp,
                                leftEnabled = settings.leftCornerEnabled,
                                rightEnabled = settings.rightCornerEnabled,
                            )
                        gestureConfig = config
                        trackedPointerId = event.getPointerId(0)
                        gestureEngine.down(trackedPointerId, event.x, event.y, config)
                        tracking = gestureEngine.phase == GesturePhase.Armed
                        hookCall.proceed()
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (!tracking) {
                            if (suppressing) resetGesture()
                            return@intercept hookCall.proceed()
                        }
                        // 手势进行中环境失效（锁屏/横屏/游戏模式等）时放行并复位。
                        if (!resolvedEnvironment.isGestureAllowed()) {
                            resetGesture()
                            return@intercept hookCall.proceed()
                        }
                        if (suppressing) return@intercept null
                        val config = gestureConfig
                        val index = event.findPointerIndex(trackedPointerId)
                        if (config == null || index < 0) {
                            resetGesture()
                            return@intercept hookCall.proceed()
                        }
                        val action =
                            gestureEngine.move(
                                pointerId = trackedPointerId,
                                pointerCount = event.pointerCount,
                                x = event.getX(index),
                                y = event.getY(index),
                                config = config,
                            )
                        if (action is GestureAction.Activate) {
                            suppressing = true
                            return@intercept null
                        }
                        hookCall.proceed()
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        val wasSuppressing = suppressing
                        resetGesture()
                        if (wasSuppressing) return@intercept null
                        hookCall.proceed()
                    }
                    MotionEvent.ACTION_POINTER_DOWN -> {
                        // 未开始抑制前多指介入即放弃跟踪；已抑制的流继续吞到抬手。
                        if (!suppressing) resetGesture()
                        if (suppressing) return@intercept null
                        hookCall.proceed()
                    }
                    MotionEvent.ACTION_POINTER_UP -> {
                        if (suppressing) return@intercept null
                        hookCall.proceed()
                    }
                    else -> {
                        if (suppressing) return@intercept null
                        hookCall.proceed()
                    }
                }
            }
        ModuleLog.info("SYSTEM_GESTURE_SUPPRESS_INSTALLED")
    }

    private fun resetGesture() {
        suppressing = false
        tracking = false
        trackedPointerId = MotionEvent.INVALID_POINTER_ID
        gestureConfig = null
        gestureEngine.cancel()
    }

    private fun touchSlop(): Float {
        val cached = touchSlopPx
        if (cached >= 0f) return cached
        val context = OemReflection.systemContext() ?: return 0f
        val slop =
            runCatching { ViewConfiguration.get(context).scaledTouchSlop.toFloat() }
                .getOrDefault(0f)
        touchSlopPx = slop
        return slop
    }

    private companion object {
        const val CLASS_NAME = "com.android.server.wm.SystemGesturesPointerEventListener"
    }
}

/**
 * 角区手势的统一环境闸门（抑制类 hook 与协调器激活阶段共用同一口径）。
 *
 * 判定与 ColorOsFreeformEnvironmentGate.gestureEnvironmentBlockReason 一致：
 * 系统面板 → 额外拦截 → 键盘暂停 → 前台排除列表 → 模块/环境状态（锁屏、横屏、
 * 游戏模式、手势导航等）。前台包名与输入法可见性由各进程注入，避免重复实现。
 */
internal class CornerGestureGate(
    private val configuration: ProcessConfiguration,
    private val environment: ModuleEnvironmentState,
    private val foregroundPackage: () -> String? = { environment.foregroundPackageName() },
    private val keyboardVisible: () -> Boolean = { ImeWindowVisibility.isVisible() },
    private val extraBlockReason: (ModuleSettingsSnapshot) -> String? = { null },
) {
    /** 返回拦截原因；null 表示环境允许（不含底角开关本身）。 */
    fun blockReason(settings: ModuleSettingsSnapshot = configuration.snapshot): String? {
        if (environment.isSystemPanelForeground()) return "SYSTEM_PANEL_FOREGROUND"
        extraBlockReason(settings)?.let { return it }
        if (settings.pauseInKeyboard && keyboardVisible()) return "KEYBOARD_SHOWN"
        if (settings.blacklistPackages.isNotEmpty()) {
            val foreground = foregroundPackage()
            if (settings.isBlacklisted(foreground)) return "BLACKLISTED_" + (foreground ?: "unknown")
        }
        environment.gestureBlockReason(refreshKeyguard = true)?.let { return it }
        return null
    }

    /** 角区手势闸门：在 [blockReason] 基础上再要求底角交互开关有效。 */
    fun cornerBlockReason(settings: ModuleSettingsSnapshot = configuration.snapshot): String? {
        if (!settings.cornerInteractionActive) return "CORNER_OFF"
        return blockReason(settings)
    }

    fun isAllowed(settings: ModuleSettingsSnapshot = configuration.snapshot): Boolean =
        cornerBlockReason(settings) == null

    companion object {
        @Volatile private var sharedEnvironment: ModuleEnvironmentState? = null

        /** 登记本进程共享的环境状态，供未显式注入 environment 的入口复用。 */
        fun registerSharedEnvironment(environment: ModuleEnvironmentState) {
            sharedEnvironment = environment
        }

        fun sharedEnvironment(): ModuleEnvironmentState? = sharedEnvironment
    }
}

/**
 * 输入法窗口可见性判定。
 *
 * 走系统隐藏接口 InputMethodManager#getInputMethodWindowVisibleHeight()：
 * system_server 与 SystemUI 都能取到 WMS 侧的真实输入法窗口高度，口径与协调器的
 * 「屏蔽键盘」一致；取不到时按不可见处理，不抛异常到输入热路径。
 */
internal object ImeWindowVisibility {
    @Volatile private var cachedHost: Context? = null
    @Volatile private var cachedManager: android.view.inputmethod.InputMethodManager? = null

    fun isVisible(context: Context? = null): Boolean {
        val host = context ?: OemReflection.systemContext() ?: return false
        val manager = managerFor(host) ?: return false
        val method = OemReflection.findMethod(manager.javaClass, METHOD_NAME) ?: return false
        val height =
            runCatching { method.invoke(manager) as? Int }.getOrNull() ?: return false
        return height > 0
    }

    private fun managerFor(host: Context): android.view.inputmethod.InputMethodManager? {
        cachedManager?.let { if (cachedHost === host) return it }
        val created =
            runCatching {
                host.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            }.getOrNull() ?: return null
        cachedHost = host
        cachedManager = created
        return created
    }

    private const val METHOD_NAME = "getInputMethodWindowVisibleHeight"
}

/**
 * 角区判定共用的显示参数与命中测试。
 *
 * 优先取默认显示屏的 real metrics（含状态栏/导航条，与实际显示一致），取不到时按
 * 「调用方资源 → 系统资源」回退。UAH 抑制、系统手势抑制与抢流监视器共用同一口径，
 * 避免修改显示大小/分辨率或特殊屏幕上三处角区范围错位。
 */
internal object CornerDisplayMetrics {
    /**
     * 当前显示参数。优先默认显示屏 real metrics；无 Context 时通过系统 Context 取
     * DisplayManager，取不到再回退 [Resources.getSystem]。
     */
    fun resolve(context: Context? = null): DisplayMetrics {
        val fallback =
            context?.resources?.displayMetrics ?: Resources.getSystem().displayMetrics
        val host = context ?: OemReflection.systemContext() ?: return fallback
        val manager =
            runCatching { host.getSystemService(DisplayManager::class.java) }.getOrNull()
                ?: return fallback
        val display =
            runCatching { manager.getDisplay(Display.DEFAULT_DISPLAY) }.getOrNull()
                ?: return fallback
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        return runCatching { display.getRealMetrics(metrics); metrics }.getOrDefault(fallback)
    }

    /** 按统一显示参数判定 (x, y) 是否落在启用的底角触发区内。 */
    fun detectSide(
        x: Float,
        y: Float,
        metrics: DisplayMetrics,
        triggerRangeDp: Int,
        leftEnabled: Boolean,
        rightEnabled: Boolean,
    ): CornerSide? {
        val width = metrics.widthPixels.toFloat()
        val height = metrics.heightPixels.toFloat()
        if (width <= 0f || height <= 0f) return null
        return CornerTriggerRegion.detectSide(
            x = x,
            y = y,
            displayWidth = width,
            displayHeight = height,
            radius = CornerTriggerRegion.radiusPx(triggerRangeDp, metrics.density),
            leftEnabled = leftEnabled,
            rightEnabled = rightEnabled,
        )
    }
}
