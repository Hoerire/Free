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
