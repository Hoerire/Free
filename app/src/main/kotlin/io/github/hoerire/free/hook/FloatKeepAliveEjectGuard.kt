package io.github.hoerire.free.hook

import android.os.SystemClock
import io.github.hoerire.free.logic.FloatKeepAlivePolicy
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.platform.coloros.ColorOsPlatform
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.util.concurrent.ConcurrentHashMap
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.runtime.OemClasses

/**
 * 贴边挂机的移出守卫：保活期间不把贴边浮标里的任务移出贴边浮标。
 *
 * 贴边浮标里的应用仍在运行，它自己起新页面（短剧自动连播、换集）时宿主会把任务移回前台，
 * 锁屏期间则会把小窗任务直接放回全屏，解锁后用户看到的是一屏全屏窗口。三条路径各有一道拦截：
 * - `isAllowedToAdjustOptions`：识别「应用在贴边浮标内自己起新页面」，产出短时窗口；
 * - `moveTaskToFront`：窗口期内不把任务移回前台；
 * - `resetFlexibleTaskToFullScreen`：窗口来源任务在锁屏、息屏、应用内跳转或刚解锁时不放回全屏。
 * 另有一条全屏化路径诊断，不改变任何行为。
 */
internal class FloatKeepAliveEjectGuard(
    private val module: XposedModule,
    private val state: FloatKeepAliveState,
    private val gameDetector: FloatKeepAliveGameDetector,
) {
    private val floatSelfStartLogged = ConcurrentHashMap<String, Boolean>()
    private val ejectBlockedLogged = ConcurrentHashMap<Int, Boolean>()
    private val resetSkippedLogged = ConcurrentHashMap<Int, Boolean>()

    /** 贴边浮标内起新页面后的拦截窗口终点（uptimeMillis）：只对非游戏应用生效。 */
    @Volatile
    private var suppressFloatEjectAt = 0L

    /**
     * 识别「贴边浮标里的非游戏应用自己起了新页面」：只识别、不改宿主的判定结果，
     * 产出是一个时间窗，供 [installEjectGuard] 使用。
     */
    fun installSelfStartObserver(classLoader: ClassLoader) {
        val flexibleClass =
            runCatching { classLoader.loadClass(OemClasses.FLEXIBLE_TASK_CONTROLLER) }.getOrNull() ?: return
        val methods =
            FloatKeepAliveReflection.declaredMethodsNamed(flexibleClass, "isAllowedToAdjustOptions")
                .filter { it.returnType == Int::class.javaPrimitiveType }
        if (methods.isEmpty()) {
            ModuleLog.warn("FLOAT_KEEP_ALIVE_NO_ADJUST_OPTIONS")
            return
        }
        methods.forEachIndexed { index, method ->
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.float_keep_alive.adjust_options_" + index)
                .intercept { hookCall ->
                    if (state.effective) {
                        runCatching { noteFloatSelfStart(hookCall.args) }
                    }
                    hookCall.proceed()
                }
        }
        ModuleLog.install("FLOAT_KEEP_ALIVE_ADJUST_OPTIONS_INSTALLED_" + methods.size)
    }

    /** 从调用参数里找出仍在贴边浮标列表里的来源任务；命中「自己起新页面」时打开拦截窗口。 */
    private fun noteFloatSelfStart(args: List<Any?>) {
        var sourceTaskId = -1
        var sourcePackage: String? = null
        var lastPackage: String? = null
        var packageCount = 0
        for (arg in args) {
            val packageName = OemReflection.readField(arg, "packageName") as? String
            if (packageName != null) {
                lastPackage = packageName
                packageCount++
            }
            val task = OemReflection.readField(arg, "task") ?: OemReflection.readField(arg, "mTask")
            val taskId = (OemReflection.readField(task, "mTaskId") as? Int) ?: -1
            if (taskId > 0 && state.isFloating(taskId)) {
                sourceTaskId = taskId
                if (packageName != null) sourcePackage = packageName
            }
        }
        if (!FloatKeepAlivePolicy.isFloatSelfStart(sourceTaskId, sourcePackage, packageCount, lastPackage)) return
        if (gameDetector.isGamePackage(sourcePackage)) return
        suppressFloatEjectAt = SystemClock.uptimeMillis() + FLOAT_EJECT_WINDOW_MS
        if (floatSelfStartLogged.putIfAbsent(sourceTaskId.toString() + "/" + sourcePackage, true) == null) {
            ModuleLog.info("FLOAT_KEEP_ALIVE_FLOAT_SELF_START_task" + sourceTaskId + "_pkg" + sourcePackage)
        }
    }

    /** 非游戏应用在贴边浮标内自己起新页面时，不让宿主把任务移回前台、摘掉贴边浮标（换集弹窗的根因）。 */
    fun installEjectGuard(classLoader: ClassLoader) {
        val controller =
            runCatching { classLoader.loadClass(OemClasses.FLOAT_HANDLE_CONTROLLER) }.getOrNull() ?: return
        val methods =
            FloatKeepAliveReflection.declaredMethodsNamed(controller, "moveTaskToFront")
                .filter { it.returnType == Void.TYPE }
        if (methods.isEmpty()) {
            ModuleLog.warn("FLOAT_KEEP_ALIVE_NO_MOVE_TASK_TO_FRONT")
            return
        }
        methods.forEachIndexed { index, method ->
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.float_keep_alive.eject_" + index)
                .intercept { hookCall ->
                    val taskId = FloatKeepAliveReflection.taskIdFromArgs(hookCall.args)
                    val block =
                        FloatKeepAlivePolicy.shouldBlockEject(
                            taskId = taskId,
                            floating = { state.isFloating(taskId) },
                            suppressActive = {
                                FloatKeepAlivePolicy.isEjectSuppressed(
                                    SystemClock.uptimeMillis(),
                                    suppressFloatEjectAt,
                                )
                            },
                        )
                    if (block) {
                        if (ejectBlockedLogged.putIfAbsent(taskId, true) == null) {
                            ModuleLog.info("FLOAT_KEEP_ALIVE_EJECT_BLOCKED_task" + taskId)
                        }
                        null
                    } else {
                        hookCall.proceed()
                    }
                }
        }
        ModuleLog.install("FLOAT_KEEP_ALIVE_EJECT_GUARD_INSTALLED_" + methods.size)
    }

    /**
     * 锁屏、息屏期间不让宿主把贴边浮标任务放回全屏。
     *
     * 宿主在 `isAllowedToAdjustOptions()` 里有一条：锁屏状态下若目标任务是小窗，直接把任务
     * `resetFlexibleTaskToFullScreen()`。保活时应用在锁屏期间还在运行，它自己启动一个新页面
     * （短剧自动连播）就会命中这条，贴边浮标被摘掉、任务变全屏。
     */
    fun installFullScreenResetGuard(classLoader: ClassLoader) {
        val flexibleClass =
            runCatching { classLoader.loadClass(OemClasses.FLEXIBLE_TASK_CONTROLLER) }.getOrNull() ?: return
        val taskClass = runCatching { classLoader.loadClass(OemClasses.TASK) }.getOrNull() ?: return
        val method =
            OemReflection.findMethod(
                flexibleClass,
                "resetFlexibleTaskToFullScreen",
                taskClass,
                Int::class.javaPrimitiveType!!,
            ) ?: return
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.float_keep_alive.fullscreen_reset")
            .intercept { hookCall ->
                val taskId = (OemReflection.readField(hookCall.getArg(0), "mTaskId") as? Int) ?: -1
                val skip =
                    FloatKeepAlivePolicy.shouldSkipFullScreenReset(
                        effective = state.effective,
                        keptFloat = { state.isKeptFloat(taskId) },
                        guarded = {
                            // 放回全屏也可能来自应用自己起新页面（短剧连播、换集），
                            // 此时任务仍是保活的贴边浮标，不能被放成全屏。
                            isLockedOrOff(hookCall.thisObject) ||
                                FloatKeepAlivePolicy.isAppStartOnStack(Throwable().stackTrace) ||
                                state.isUnlockSettling()
                        },
                    )
                if (skip) {
                    logResetSkipped(taskId)
                    null
                } else {
                    hookCall.proceed()
                }
            }
    }

    private fun logResetSkipped(taskId: Int) {
        if (resetSkippedLogged.putIfAbsent(taskId, true) != null) return
        ModuleLog.info("FLOAT_KEEP_ALIVE_SKIP_FULLSCREEN_task" + taskId)
    }

    /** 宿主的小窗控制器是否处于锁屏或息屏状态。 */
    private fun isLockedOrOff(controller: Any?): Boolean {
        if (OemReflection.readField(controller, "mIsKeyGuardShowing") == true) return true
        val wms = OemReflection.readField(controller, "mFlexibleWindowManagerService")
        return OemReflection.callNoArg(wms, "isScreenOff") == true
    }

    /**
     * 全屏化路径诊断：把控制器里所有名字带 fullScreen 的方法挂一遍，
     * 保活的贴边浮标被这些方法处理时打一行（每个方法只打一次），
     * 用来定位「换集后贴边浮标自己展开」走的是哪条路径。
     */
    fun installFullScreenDiagnostics(classLoader: ClassLoader) {
        if (!ColorOsPlatform.isDockingSupported) return
        val flexibleClass =
            runCatching { classLoader.loadClass(OemClasses.FLEXIBLE_TASK_CONTROLLER) }.getOrNull() ?: return
        val seen = ConcurrentHashMap.newKeySet<String>()
        for (method in flexibleClass.declaredMethods) {
            if (!method.name.contains("ullScreen", ignoreCase = true)) continue
            runCatching {
                method.apply { isAccessible = true }
                module
                    .hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.keep.fullscreen_diag." + method.name + "." + method.parameterCount)
                    .intercept { hookCall ->
                        val taskId =
                            hookCall.args.firstOrNull()?.let { OemReflection.readField(it, "mTaskId") as? Int } ?: -1
                        if (state.effective && state.isKeptFloat(taskId) && seen.add(method.name)) {
                            val frames = Throwable().stackTrace.take(6).joinToString("<-") { it.methodName }
                            ModuleLog.info(
                                "FLOAT_KEEP_ALIVE_FULLSCREEN_CALL_" + method.name + "_task" + taskId + "_" + frames,
                            )
                        }
                        hookCall.proceed()
                    }
            }
        }
    }

    private companion object {
        /** 贴边浮标内启动新页面后，覆盖「移出贴边浮标」的窗口期（毫秒）。 */
        const val FLOAT_EJECT_WINDOW_MS = 2_500L
    }
}
