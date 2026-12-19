// 合并自：FloatKeepAliveEnvironmentGuard、FloatKeepAliveEjectGuard、FloatKeepAliveFreezeGuard、FloatKeepAliveFloatListSync

package io.github.hoerire.free.hook

import android.media.AudioAttributes
import android.os.Binder
import android.os.SystemClock
import io.github.hoerire.free.logic.FloatKeepAliveBackgroundPolicy
import io.github.hoerire.free.log.ModuleLog
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.util.concurrent.ConcurrentHashMap
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.runtime.OemClasses
import io.github.hoerire.free.logic.FloatKeepAlivePolicy
import io.github.hoerire.free.platform.coloros.ColorOsPlatform
import io.github.hoerire.free.logic.FloatKeepAliveFreezeMatch
import java.lang.reflect.Method

/**
 * 贴边挂机的代答守卫：对正在接管的贴边浮标应用伪装成「仍在亮屏前台运行」。
 *
 * 应用贴边成贴边浮标后，在宿主看来已是后台，省电与锁屏策略逐项生效；视频类应用在换集前
 * 会查询屏幕、锁屏、窗口可见性与电源状态，不满足即不连播。本类按调用方识别保活应用，
 * 只对它改写下列应答，其它进程不受影响：
 * - 音频焦点：允许申请；
 * - 电源与显示：亮屏、未进入省电、显示状态为亮屏；
 * - 锁屏：未锁屏；
 * - 息屏广播：不投递；窗口可见性：保持可见。
 * 开关随时可改，每次调用都按当前设置判断，不依赖安装时的取值。
 */
internal class FloatKeepAliveEnvironmentGuard(
    private val module: XposedModule,
    private val state: FloatKeepAliveState,
) {
    private val focusAllowedLogged = ConcurrentHashMap<String, Boolean>()
    private val awakeLogged = ConcurrentHashMap<String, Boolean>()
    private val screenOffLogged = ConcurrentHashMap<String, Boolean>()
    private val clientKeepLogged = ConcurrentHashMap<String, Boolean>()
    private val displayLogged = ConcurrentHashMap<String, Boolean>()
    private val keyguardLogged = ConcurrentHashMap<String, Boolean>()

    /** 保活应用包名缓存及其写入时刻：窗口可见性回调很频繁，不能每次都遍历任务。 */
    private var keptPackagesCache: Set<String>? = null
    private var keptPackagesAt = 0L

    /**
     * 保活期间放行音频焦点。
     *
     * ColorOS 的音频加固（`HardeningEnforcer.blockFocusMethod`）不允许后台应用申请音频焦点
     * （AppOps 只给前台）。应用贴边成贴边浮标后就是后台，换集或换曲时重新申请焦点被拒，
     * 播放自行停止，回到前台才恢复。贴边挂机的语义是「这个应用仍在提供服务」，因此判为不拦截。
     */
    fun installAudioFocusGuard(classLoader: ClassLoader) {
        val enforcerClass = runCatching { classLoader.loadClass(HARDENING_ENFORCER_CLASS) }.getOrNull() ?: return
        val method =
            OemReflection.findMethod(
                enforcerClass,
                "blockFocusMethod",
                Int::class.javaPrimitiveType!!,
                Int::class.javaPrimitiveType!!,
                String::class.java,
                Int::class.javaPrimitiveType!!,
                String::class.java,
                String::class.java,
                Int::class.javaPrimitiveType!!,
                AudioAttributes::class.java,
            ) ?: return
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.float_keep_alive.audio_focus")
            .intercept { hookCall ->
                if (!state.effective) return@intercept hookCall.proceed()
                val uid = hookCall.getArg(0) as? Int ?: -1
                val taskId = state.keptFloatTaskOfUid(uid)
                if (FloatKeepAliveBackgroundPolicy.isKeptCaller(taskId)) {
                    logFocusAllowed(taskId, uid)
                    false
                } else {
                    hookCall.proceed()
                }
            }
    }

    private fun logFocusAllowed(taskId: Int, uid: Int) {
        if (focusAllowedLogged.putIfAbsent(taskId.toString(), true) != null) return
        ModuleLog.info("FLOAT_KEEP_ALIVE_FOCUS_task" + taskId + "_uid" + uid + "_allowed")
    }

    /**
     * 对保活应用伪装成「亮屏、未进入省电」。
     *
     * 视频类应用在播放下一集前普遍会查询 `PowerManager.isInteractive()`，息屏时不自动连播，
     * 贴边浮标里的播放因此停在换集那一刻。只对调用方属于保活应用的查询改写应答。
     */
    fun installAwakeGuard(classLoader: ClassLoader) {
        val binderClass = runCatching { classLoader.loadClass(POWER_BINDER_CLASS) }.getOrNull() ?: return
        hookAwakeAnswer(binderClass, "isInteractive", true)
        hookAwakeAnswer(binderClass, "isDeviceIdleMode", false)
        hookAwakeAnswer(binderClass, "isLightDeviceIdleMode", false)
    }

    private fun hookAwakeAnswer(binderClass: Class<*>, name: String, answer: Boolean) {
        val method = OemReflection.findMethod(binderClass, name) ?: return
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.float_keep_alive.awake_" + name)
            .intercept { hookCall ->
                if (!state.effective) return@intercept hookCall.proceed()
                val uid = Binder.getCallingUid()
                val taskId = state.keptFloatTaskOfUid(uid)
                if (FloatKeepAliveBackgroundPolicy.isKeptCaller(taskId)) {
                    logAwakeAnswer(name, taskId, uid)
                    answer
                } else {
                    hookCall.proceed()
                }
            }
    }

    private fun logAwakeAnswer(name: String, taskId: Int, uid: Int) {
        if (awakeLogged.putIfAbsent(name + "/" + taskId, true) != null) return
        ModuleLog.info("FLOAT_KEEP_ALIVE_AWAKE_" + name + "_task" + taskId + "_uid" + uid)
    }

    /**
     * 不把息屏广播投给正在接管的贴边浮标应用。
     *
     * 视频类应用收到 `ACTION_SCREEN_OFF` 后会把自己标成「息屏」，当前这一集继续播放，
     * 但下一集不自动连播；亮屏时同样的换集正常，因此判断依据是屏幕状态，不是焦点或进程档位。
     * 做法只在这一条广播上把保活应用的包名加进 `excludedPackages`，其它应用照常收到。
     */
    fun installScreenOffGuard(classLoader: ClassLoader) {
        val controllerClass = runCatching { classLoader.loadClass(BROADCAST_CONTROLLER_CLASS) }.getOrNull() ?: return
        val method =
            controllerClass.declaredMethods.firstOrNull {
                it.name == "broadcastIntentLocked" && it.parameterCount >= 20
            }?.apply { isAccessible = true } ?: return
        val excludedIdx = FloatKeepAliveBackgroundPolicy.excludedPackagesIndex(method.parameterTypes.asList())
        if (excludedIdx < 0) return
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.float_keep_alive.screen_off")
            .intercept { hookCall ->
                if (!state.effective) return@intercept hookCall.proceed()
                val action = (hookCall.getArg(3) as? android.content.Intent)?.action
                if (action != android.content.Intent.ACTION_SCREEN_OFF) {
                    hookCall.proceed()
                } else {
                    val packages = state.keptFloatPackages()
                    if (packages.isEmpty()) {
                        hookCall.proceed()
                    } else {
                        val args = Array<Any?>(method.parameterCount) { hookCall.getArg(it) }
                        val previous = (args[excludedIdx] as? Array<*>)?.filterIsInstance<String>() ?: emptyList()
                        args[excludedIdx] = FloatKeepAliveBackgroundPolicy.mergeExcludedPackages(previous, packages)
                        logScreenOffSkipped(packages)
                        hookCall.proceed(args)
                    }
                }
            }
    }

    private fun logScreenOffSkipped(packages: List<String>) {
        val key = packages.joinToString(",")
        if (screenOffLogged.putIfAbsent(key, true) != null) return
        ModuleLog.info("FLOAT_KEEP_ALIVE_SCREEN_OFF_skipped_" + key)
    }

    /**
     * 锁屏期间仍然向应用报告「窗口可见」。
     *
     * 窗口管理器侧该任务照旧不可见（不会显示在锁屏上），这里只改下发给应用的那一个标志：
     * 应用侧 `onWindowVisibilityChanged(true)` 与 `View.isShown()` 保持可见。
     * 对视频类应用是关键路径：锁屏后播完当前集、准备连播下一集时，窗口被判为不可见就不连播；
     * 亮屏贴边时窗口可见，连播正常。
     */
    fun installClientVisibleKeepOn(classLoader: ClassLoader) {
        val tokenClass = runCatching { classLoader.loadClass(OemClasses.WINDOW_TOKEN) }.getOrNull() ?: return
        val method =
            OemReflection.findMethod(tokenClass, "setClientVisible", Boolean::class.javaPrimitiveType!!) ?: return
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.float_keep_alive.client_visible_keep")
            .intercept { hookCall ->
                if (!state.effective) return@intercept hookCall.proceed()
                val visible = hookCall.getArg(0) as? Boolean
                val target = hookCall.thisObject
                if (visible == false && target != null) {
                    val keep =
                        (target.javaClass.name == OemClasses.ACTIVITY_RECORD && state.shouldKeep(target)) ||
                            tokenBelongsToKeptFloat(target)
                    if (keep) {
                        logClientKeep(target)
                        return@intercept hookCall.proceed(arrayOf<Any?>(true))
                    }
                }
                hookCall.proceed()
            }
    }

    /** 窗口级 token（不是 ActivityRecord）是否属于保活应用：看它自身或它下面窗口的包名。 */
    private fun tokenBelongsToKeptFloat(token: Any?): Boolean {
        val packages = keptFloatPackagesCached()
        if (packages.isEmpty()) return false
        val direct = OemReflection.readField(token, "packageName") as? String
        if (direct != null) return direct in packages
        val windows = OemReflection.readField(token, "mWindows") as? List<*> ?: return false
        for (window in windows) {
            val attrs = OemReflection.readField(window, "mAttrs") ?: continue
            val packageName = OemReflection.readField(attrs, "packageName") as? String ?: continue
            if (packageName in packages) return true
        }
        return false
    }

    /** 保活应用包名集合：[KEPT_PACKAGES_TTL_MS] 内复用上一次的结果。 */
    private fun keptFloatPackagesCached(): Set<String> {
        val now = SystemClock.uptimeMillis()
        FloatKeepAliveBackgroundPolicy.usablePackageCache(keptPackagesCache, now - keptPackagesAt, KEPT_PACKAGES_TTL_MS)
            ?.let { return it }
        val packages = state.keptFloatPackages().toHashSet()
        keptPackagesCache = packages
        keptPackagesAt = now
        return packages
    }

    private fun logClientKeep(record: Any?) {
        val taskId = state.taskIdOfRecord(record)
        if (clientKeepLogged.putIfAbsent(taskId.toString(), true) != null) return
        ModuleLog.info("FLOAT_KEEP_ALIVE_CLIENT_VISIBLE_task" + taskId + "_kept")
    }

    /**
     * 对保活应用把 `Display.getState()` 报成 STATE_ON。
     *
     * 除电源状态外，播放器还常用 `DisplayManager.getDisplayInfo(0).state` 判断屏幕是否可用；
     * 息屏时它是 STATE_OFF 或 STATE_DOZE，播放器据此不启动下一集。这里对保活应用返回一份
     * 显示状态为 STATE_ON 的副本，不修改宿主内部对象。
     */
    fun installDisplayStateGuard(classLoader: ClassLoader) {
        val cls = runCatching { classLoader.loadClass(DISPLAY_BINDER_CLASS) }.getOrNull() ?: return
        val method = OemReflection.findMethod(cls, "getDisplayInfo", Int::class.javaPrimitiveType!!) ?: return
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.float_keep_alive.display_state")
            .intercept { hookCall ->
                if (!state.effective) return@intercept hookCall.proceed()
                val taskId = state.keptFloatTaskOfUid(Binder.getCallingUid())
                if (!FloatKeepAliveBackgroundPolicy.isKeptCaller(taskId)) {
                    hookCall.proceed()
                } else {
                    val info = hookCall.proceed()
                    val displayState = OemReflection.readField(info, "state") as? Int ?: -1
                    val patch =
                        FloatKeepAliveBackgroundPolicy.needsDisplayStatePatch(
                            hasDisplayInfo = info != null,
                            state = displayState,
                            screenOnState = DISPLAY_STATE_ON,
                        )
                    if (!patch) {
                        info
                    } else {
                        val patched = info?.let { copyAsScreenOn(it) }
                        if (patched == null) {
                            info
                        } else {
                            logDisplayState(taskId, displayState)
                            patched
                        }
                    }
                }
            }
    }

    /** 复制一份显示信息并把显示状态改为亮屏；宿主的内部对象保持不变，复制失败返回 null。 */
    private fun copyAsScreenOn(info: Any): Any? =
        runCatching {
            val ctor = info.javaClass.getDeclaredConstructor(info.javaClass).apply { isAccessible = true }
            val copy = ctor.newInstance(info)
            copy.javaClass.getDeclaredField("state").apply { isAccessible = true }.set(copy, DISPLAY_STATE_ON)
            copy
        }.getOrNull()

    private fun logDisplayState(taskId: Int, original: Int) {
        if (displayLogged.putIfAbsent(taskId.toString(), true) != null) return
        ModuleLog.info("FLOAT_KEEP_ALIVE_DISPLAY_task" + taskId + "_off" + original + "_reported_2")
    }

    /**
     * 对保活应用回答「没有锁屏」。
     *
     * 客户端的换集判断点是 `KeyguardManager.isKeyguardLocked()`：锁屏时整段跳过，换集不连播。
     * 它的服务端实现是 `WindowManagerService.isKeyguardLocked()`。只对保活应用的调用方返回 false，
     * 宿主内部组件走 LocalService，不受影响。
     */
    fun installKeyguardLockGuard(classLoader: ClassLoader) {
        val wmsClass = runCatching { classLoader.loadClass(OemClasses.WINDOW_MANAGER_SERVICE) }.getOrNull() ?: return
        val method = OemReflection.findMethod(wmsClass, "isKeyguardLocked") ?: return
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.float_keep_alive.keyguard_locked")
            .intercept { hookCall ->
                if (!state.effective) return@intercept hookCall.proceed()
                val taskId = state.keptFloatTaskOfUid(Binder.getCallingUid())
                if (FloatKeepAliveBackgroundPolicy.isKeptCaller(taskId)) {
                    logKeyguardFaked(taskId)
                    false
                } else {
                    hookCall.proceed()
                }
            }
    }

    private fun logKeyguardFaked(taskId: Int) {
        if (keyguardLogged.putIfAbsent(taskId.toString(), true) != null) return
        ModuleLog.info("FLOAT_KEEP_ALIVE_KEYGUARD_task" + taskId + "_reported_unlocked")
    }

    private companion object {
        /** ColorOS 音频加固：决定要不要拒绝后台应用的音频焦点申请。 */
        const val HARDENING_ENFORCER_CLASS = "com.android.server.audio.HardeningEnforcer"

        /** 电源服务的 Binder 实现：应用的 isInteractive() 与省电查询都从这里过。 */
        const val POWER_BINDER_CLASS = "com.android.server.power.PowerManagerService\$BinderService"

        /** 广播分发的收口：在这里可以按包名排除某条广播的接收者。 */
        const val BROADCAST_CONTROLLER_CLASS = "com.android.server.am.BroadcastController"

        /** 显示服务的 Binder 实现：`Display.getState()` 等查询都从这里过。 */
        const val DISPLAY_BINDER_CLASS = "com.android.server.display.DisplayManagerService\$BinderService"

        /** 亮屏状态：Display.STATE_ON。 */
        const val DISPLAY_STATE_ON = 2

        /** 保活应用包名缓存的有效时长（毫秒）。 */
        const val KEPT_PACKAGES_TTL_MS = 1_000L
    }
}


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


/**
 * 贴边挂机的冻结守卫：保活的贴边浮标应用在息屏后不被冻结。
 *
 * Hans 的自定义白名单与 `secure no_frozen` 在 ColorOS 17 上不足以保证不冻结：
 * 贴边加息屏后 Hans 仍可能带着应用走 `freeze` 场景 `LcdOff`。这里在两个层面直接拦下冻结调用：
 * Hans 管理器里的 `freeze*` 方法，以及最终执行冻结的底层入口（`Process.setProcessFrozen`、
 * `CachedAppOptimizer.freezeProcess`）。参数里出现保活应用的 uid、pid 或包名即跳过这一次冻结。
 *
 * 开关关闭后不再豁免：只按「任务是否被接管过」判断，会让关闭贴边挂机后已贴边的任务继续跳过冻结。
 */
internal class FloatKeepAliveFreezeGuard(
    private val module: XposedModule,
    private val state: FloatKeepAliveState,
) {
    private val hansFreezeCallLogged = ConcurrentHashMap<String, Boolean>()

    /**
     * 挂 Hans 管理器及其内部类里所有 `freeze*` 方法。
     * 返回 void 的方法命中时跳过；返回其它类型的方法无法用跳过表达结果，命中时只记一行。
     * 另挂 Hans 自己的「持有 wakelock 就免冻」判定：保活应用一律当免冻处理。
     */
    fun installHansGuard(classLoader: ClassLoader) {
        val outer = runCatching { classLoader.loadClass(HANS_MANAGER_CLASS) }.getOrNull() ?: return
        val types = ArrayList<Class<*>>(4)
        types.add(outer)
        runCatching { outer.declaredClasses.forEach { types.add(it) } }
        val methods = ArrayList<Method>(32)
        val names = ArrayList<String>(32)
        for (type in types) {
            for (method in type.declaredMethods) {
                if (!FloatKeepAliveFreezeMatch.isHansFreezeMethod(method.name.lowercase())) continue
                runCatching { method.isAccessible = true }
                methods.add(method)
                names.add(method.name + "(" + method.parameterTypes.joinToString(",") { it.simpleName } + ")")
            }
        }
        if (methods.isEmpty()) {
            ModuleLog.warn("FLOAT_KEEP_ALIVE_NO_HANS_FREEZE")
            return
        }
        ModuleLog.info("FLOAT_KEEP_ALIVE_HANS_FREEZE_METHODS_" + names.take(40).joinToString("|"))
        methods.forEachIndexed { index, method ->
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.hans.freeze_" + index)
                .intercept { hookCall ->
                    if (!state.effective) {
                        return@intercept hookCall.proceed()
                    }
                    runCatching { logHansFreezeCall(method.name, hookCall.args) }
                    val kept = state.keptFloatIdentities()
                    val packages = state.keptFloatPackages().toSet()
                    val hit =
                        hookCall.args.any { argument ->
                            FloatKeepAliveFreezeMatch.hitsHansArgument(argument, kept, packages)
                        }
                    if (hit) {
                        ModuleLog.info("FLOAT_KEEP_ALIVE_HANS_FREEZE_HIT_" + method.name)
                        if (method.returnType == Void.TYPE) {
                            logHansFreezeSkipped(method.name)
                            null
                        } else {
                            hookCall.proceed()
                        }
                    } else {
                        hookCall.proceed()
                    }
                }
        }
        ModuleLog.install("FLOAT_KEEP_ALIVE_HANS_FREEZE_HOOKED_" + methods.size)
        val exempt =
            types.flatMap { it.declaredMethods.asList() }.filter {
                FloatKeepAliveFreezeMatch.isHansWakelockExemptMethod(
                    it.name,
                    returnsBoolean = it.returnType == Boolean::class.javaPrimitiveType,
                    parameterCount = it.parameterCount,
                )
            }
        exempt.forEach { method ->
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.hans.exempt_" + method.name.hashCode())
                .intercept { hookCall ->
                    if (!state.effective) {
                        return@intercept hookCall.proceed()
                    }
                    val uid = hookCall.getArg(0) as? Int ?: -1
                    if (uid in state.keptFloatIdentities()) true else hookCall.proceed()
                }
        }
    }

    /**
     * 兜底：直接拦住真正执行冻结的底层入口。
     * Hans 那层的判断（白名单、wakelock 豁免）不足以保证不冻结，冻结最终要落到
     * `Process.setProcessFrozen` 或 `CachedAppOptimizer.freezeProcess`，因此这一层同样按 uid、pid 识别保活应用。
     */
    fun installLowLevelGuard(classLoader: ClassLoader) {
        var hooked = 0
        for (className in LOW_FREEZE_CLASSES) {
            val type = runCatching { classLoader.loadClass(className) }.getOrNull() ?: continue
            for (method in type.declaredMethods) {
                if (!FloatKeepAliveFreezeMatch.isLowLevelFreezeMethod(method.name.lowercase())) continue
                if (!FloatKeepAliveFreezeMatch.isGuardableReturnType(method.returnType)) continue
                runCatching { method.isAccessible = true }
                runCatching {
                    module
                        .hook(method)
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .setId("free.low_freeze_" + className.hashCode() + "_" + method.name.hashCode())
                        .intercept { hookCall ->
                            if (!state.effective) {
                                return@intercept hookCall.proceed()
                            }
                            val kept = state.keptFloatIdentities()
                            val hit = hookCall.args.any { argument ->
                                FloatKeepAliveFreezeMatch.hitsLowLevelArgument(argument, kept)
                            }
                            if (hit) {
                                ModuleLog.info("FLOAT_KEEP_ALIVE_LOW_FREEZE_SKIPPED_" + method.name)
                                if (method.returnType == Boolean::class.javaPrimitiveType) false else null
                            } else {
                                hookCall.proceed()
                            }
                        }
                }
                hooked++
            }
        }
        ModuleLog.install("FLOAT_KEEP_ALIVE_LOW_FREEZE_HOOKED_" + hooked)
    }

    /** 每个方法第一次被调用时打一行方法名与参数摘要，用来确认真正的冻结入口。 */
    private fun logHansFreezeCall(methodName: String, args: List<Any?>) {
        if (hansFreezeCallLogged.putIfAbsent(methodName, true) != null) return
        val summary = FloatKeepAliveFreezeMatch.summarize(args)
        ModuleLog.info("FLOAT_KEEP_ALIVE_HANS_FREEZE_CALL_" + methodName + "_" + summary)
    }

    private fun logHansFreezeSkipped(methodName: String) {
        ModuleLog.info("FLOAT_KEEP_ALIVE_HANS_FREEZE_SKIPPED_" + methodName)
    }

    private companion object {
        /** ColorOS 的 Hans 冻结管理器。 */
        const val HANS_MANAGER_CLASS = "com.android.server.am.OplusHansManager"

        /** 真正执行冻结的底层类。 */
        val LOW_FREEZE_CLASSES = listOf("android.os.Process", "com.android.server.am.CachedAppOptimizer")
    }
}


/**
 * 贴边挂机的贴边浮标列表同步：观察宿主贴边浮标列表的变化，转给可见性放行窗与省电豁免。
 *
 * - 用户点开贴边浮标（`startActivityByFloatInfo`）：打开可见性放行窗，随后的展开请求才不会被拒绝；
 * - 贴边浮标被摘掉（`removeFloatHandle`）：同样打开放行窗，并同步撤销该应用的省电豁免；
 * - 贴边浮标建立（`addFloatHandle`）：补挂省电豁免，不依赖接管判定重跑。
 */
internal class FloatKeepAliveFloatListSync(
    private val module: XposedModule,
    private val state: FloatKeepAliveState,
) {
    private val handleRemovedLogged = ConcurrentHashMap<String, Boolean>()

    /**
     * 用户点开贴边浮标时打开可见性放行窗，随后的可见性请求放行。
     *
     * 宿主把「点贴边浮标展开成窗口」也走 `startActivityByFloatInfo`，展开依赖一次
     * `setVisibleRequested(true)`。那次请求如果被「非游戏应用拒绝抬可见」拦掉，
     * 窗口就停在 always_hidden，屏幕上只剩任务快照。
     */
    fun installUnfloatObserver(classLoader: ClassLoader) {
        val controller =
            runCatching { classLoader.loadClass(OemClasses.FLOAT_HANDLE_CONTROLLER) }.getOrNull() ?: return
        val methods = FloatKeepAliveReflection.declaredMethodsNamed(controller, "startActivityByFloatInfo")
        if (methods.isEmpty()) {
            ModuleLog.warn("FLOAT_KEEP_ALIVE_NO_START_BY_FLOAT_INFO")
            return
        }
        methods.forEachIndexed { index, method ->
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.float_keep_alive.unfloat_" + index)
                .intercept { hookCall ->
                    if (state.effective) {
                        // 参数里不一定带任务号，拿不到时整段放行：
                        // 放行窗只覆盖「刚点开贴边浮标」这几秒，短剧换集不受影响。
                        val taskId = FloatKeepAliveReflection.taskIdFromArgs(hookCall.args)
                        state.markUnfloating(taskId)
                        ModuleLog.info("FLOAT_KEEP_ALIVE_UNFLOAT_OPEN_task" + taskId)
                    }
                    hookCall.proceed()
                }
        }
        ModuleLog.install("FLOAT_KEEP_ALIVE_UNFLOAT_HOOKED_" + methods.size)
    }

    /**
     * 贴边浮标被摘掉时打开可见性放行窗、同步省电豁免，并记一行任务号与原因码：
     * 息屏期间宿主如果摘掉贴边浮标，可以直接看到是哪一个任务、原因码是什么。
     * 公开入口只做转发，实际清场在内部入口执行，两个入口都挂。
     */
    fun installHandleObserver(classLoader: ClassLoader) {
        val floatClass =
            runCatching { classLoader.loadClass(OemClasses.FLOAT_HANDLE_CONTROLLER) }.getOrNull() ?: return
        val publicMethod =
            OemReflection.findMethod(
                floatClass,
                "removeFloatHandle",
                Int::class.javaPrimitiveType!!,
                Any::class.java,
                Boolean::class.javaPrimitiveType!!,
                Int::class.javaPrimitiveType!!,
            ) ?: return
        module
            .hook(publicMethod)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.float_keep_alive.handle_removed")
            .intercept { hookCall ->
                val taskId = hookCall.getArg(0) as? Int ?: -1
                val flag = hookCall.getArg(3) as? Int ?: -1
                state.markUnfloating(taskId)
                logHandleRemoved(taskId, flag, "public")
                runCatching { state.exemption.onFloatHandleRemoved(taskId) }
                hookCall.proceed()
            }
        OemReflection.findMethod(
            floatClass,
            "removeFloatHandleInner",
            Int::class.javaPrimitiveType!!,
            Boolean::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!,
        )?.let { inner ->
            module
                .hook(inner)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.float_keep_alive.handle_removed_inner")
                .intercept { hookCall ->
                    val taskId = hookCall.getArg(0) as? Int ?: -1
                    val flag = hookCall.getArg(2) as? Int ?: -1
                    state.markUnfloating(taskId)
                    logHandleRemoved(taskId, flag, "inner")
                    runCatching { state.exemption.onFloatHandleRemoved(taskId) }
                    hookCall.proceed()
                }
        }
    }

    private fun logHandleRemoved(taskId: Int, flag: Int, source: String) {
        if (handleRemovedLogged.putIfAbsent(taskId.toString() + "/" + source, true) != null) return
        ModuleLog.info("FLOAT_KEEP_ALIVE_HANDLE_REMOVED_task" + taskId + "_flag" + flag + "_" + source)
    }

    /** 贴边浮标建立时补挂省电豁免，不依赖接管判定重跑；依据见 [FloatKeepAliveExemption.onFloatHandleAdded]。 */
    fun installFloatHandleSync(classLoader: ClassLoader) {
        val controller =
            runCatching { classLoader.loadClass(OemClasses.FLOAT_HANDLE_CONTROLLER) }.getOrNull() ?: return
        val methods =
            FloatKeepAliveReflection.declaredMethodsNamed(controller, "addFloatHandle") +
                FloatKeepAliveReflection.declaredMethodsNamed(controller, "addFloatHandleImmediately")
        methods
            .distinctBy { it.parameterTypes.joinToString(",") { type -> type.name } }
            .forEachIndexed { index, method ->
                module
                    .hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.float_keep_alive.float_added_" + index)
                    .intercept { hookCall ->
                        if (state.effective) {
                            runCatching { state.exemption.onFloatHandleAdded(hookCall.args) }
                        }
                        hookCall.proceed()
                    }
            }
        ModuleLog.install("FLOAT_KEEP_ALIVE_FLOAT_ADD_HOOKED_" + methods.size)
    }
}
