package io.github.hoerire.free.hook

import android.os.Handler
import android.os.IBinder
import io.github.hoerire.free.logic.FloatKeepAlivePolicy
import io.github.hoerire.free.log.ModuleLog
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.runtime.OemClasses

/**
 * 贴边挂机的可见性守卫：贴边浮标任务不做可见性收尾，保持「可见但未置顶」，进程留在 perceptible 档。
 *
 * 代价：锁屏、横竖屏切换、切换应用时宿主会按「任务仍可见」重排，窗口可能被重新提交出来；
 * 整屏重排期间的放行由 [FloatKeepAliveState.shouldKeepVisible] 与重排守卫处理。
 */
internal class FloatKeepAliveVisibilityGuard(
    private val module: XposedModule,
    private val state: FloatKeepAliveState,
    private val gameDetector: FloatKeepAliveGameDetector,
) {
    private val denyRaisedLogged = ConcurrentHashMap<Int, Boolean>()
    private val denyVisibilityLogged = ConcurrentHashMap<Int, Boolean>()
    private val pausePathLogged = ConcurrentHashMap<String, Boolean>()

    fun install(recordClass: Class<*>, classLoader: ClassLoader) {
        installWithoutVisibility(recordClass)
        installVisibleRequested(recordClass)
        installSetVisibilityGuard(recordClass)
        installStateGuard(recordClass)
        installStopGuard(recordClass)
        installPauseSkip(recordClass, classLoader)
        installPauseTimeout(recordClass)
    }

    /** 跳过 `makeInvisible`：贴边浮标里的游戏任务保持可见，不掉出感知档。 */
    private fun installWithoutVisibility(recordClass: Class<*>) {
        val method =
            OemReflection.findMethod(recordClass, "makeInvisible") ?: run {
                ModuleLog.warn("FLOAT_KEEP_ALIVE_NO_MAKE_INVISIBLE")
                return
            }
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.float_keep_alive.make_invisible")
            .intercept { hookCall ->
                val record = hookCall.thisObject
                val action =
                    FloatKeepAlivePolicy.makeInvisible(
                        keepVisible = { state.shouldKeepVisible(record) },
                        game = { gameDetector.isGameRecord(record) },
                    )
                if (action == FloatKeepAlivePolicy.VisibilityAction.KEEP_VISIBLE) {
                    state.logSkip(record, "invisible")
                    null
                } else {
                    hookCall.proceed()
                }
            }
    }

    private fun installVisibleRequested(recordClass: Class<*>) {
        val method =
            OemReflection.findMethod(recordClass, "setVisibleRequested", Boolean::class.javaPrimitiveType!!) ?: run {
                ModuleLog.warn("FLOAT_KEEP_ALIVE_NO_VISIBLE_REQUESTED")
                return
            }
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.float_keep_alive.visible_requested")
            .intercept { hookCall ->
                val record = hookCall.thisObject
                val keep = state.shouldKeep(record)
                val action =
                    FloatKeepAlivePolicy.visibleRequested(
                        visible = hookCall.getArg(0) as? Boolean,
                        keep = keep,
                        game = keep && gameDetector.isGameRecord(record),
                        keepVisible = { state.shouldKeepVisible(record) },
                        stillKept = { state.shouldKeep(record) },
                        unfloating = { state.isUnfloating(state.taskIdOfRecord(record)) },
                    )
                when (action) {
                    FloatKeepAlivePolicy.VisibilityAction.PROCEED_UNFLOATING -> {
                        // 用户刚点开贴边浮标：这次可见性是展开窗口，放行。
                        ModuleLog.info("FLOAT_KEEP_ALIVE_UNFLOAT_ALLOW_task" + state.taskIdOfRecord(record))
                        hookCall.proceed()
                    }
                    FloatKeepAlivePolicy.VisibilityAction.DENY_RAISE -> {
                        // 非游戏应用（视频、短剧）：拒绝抬成可见，换集时窗口不会弹出。
                        logDenyRaised(record)
                        hookCall.proceed(arrayOf<Any?>(false))
                    }
                    FloatKeepAlivePolicy.VisibilityAction.KEEP_VISIBLE -> {
                        state.logSkip(record, "visible_requested")
                        hookCall.proceed(arrayOf<Any?>(true))
                    }
                    FloatKeepAlivePolicy.VisibilityAction.PROCEED_RELEASED -> {
                        state.logRelease(record, "visible_requested")
                        hookCall.proceed()
                    }
                    FloatKeepAlivePolicy.VisibilityAction.PROCEED_RAISED -> {
                        state.logRaised(record)
                        hookCall.proceed()
                    }
                    FloatKeepAlivePolicy.VisibilityAction.PROCEED -> hookCall.proceed()
                }
            }
    }

    /** 非游戏应用的可见性请求被拒绝时，每个任务只记一行。 */
    private fun logDenyRaised(record: Any?) {
        val task = OemReflection.readField(record, "task") ?: OemReflection.readField(record, "mTask")
        val taskId = (task?.let { OemReflection.readField(it, "mTaskId") } as? Int) ?: return
        if (denyRaisedLogged.putIfAbsent(taskId, true) != null) return
        ModuleLog.info("FLOAT_KEEP_ALIVE_DENY_RAISED_task" + taskId)
    }

    /**
     * 另一条可见性通道：宿主的解锁与应用切换流程会直接写 `setVisibility(boolean)`，
     * 不经过 `setVisibleRequested`。贴边浮标里的非游戏应用同样拒绝「可见」。
     */
    private fun installSetVisibilityGuard(recordClass: Class<*>) {
        val methods =
            FloatKeepAliveReflection.declaredMethodsNamed(recordClass, "setVisibility")
                .filter { it.parameterCount == 1 && it.parameterTypes[0] == Boolean::class.javaPrimitiveType }
        if (methods.isEmpty()) {
            ModuleLog.warn("FLOAT_KEEP_ALIVE_NO_SET_VISIBILITY")
            return
        }
        methods.forEachIndexed { index, method ->
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.float_keep_alive.set_visibility_" + index)
                .intercept { hookCall ->
                    val record = hookCall.thisObject
                    val action =
                        FloatKeepAlivePolicy.visibilitySet(
                            visible = hookCall.getArg(0) as? Boolean,
                            keep = state.shouldKeep(record),
                            game = { gameDetector.isGameRecord(record) },
                            unfloating = { state.isUnfloating(state.taskIdOfRecord(record)) },
                        )
                    when (action) {
                        FloatKeepAlivePolicy.VisibilityAction.PROCEED_UNFLOATING -> {
                            // 用户刚点开贴边浮标：这次可见性是展开窗口，放行。
                            ModuleLog.info(
                                "FLOAT_KEEP_ALIVE_UNFLOAT_ALLOW_VIS_task" + state.taskIdOfRecord(record),
                            )
                            hookCall.proceed()
                        }
                        FloatKeepAlivePolicy.VisibilityAction.DENY_RAISE -> {
                            logDenyVisibility(record)
                            hookCall.proceed(arrayOf<Any?>(false))
                        }
                        else -> hookCall.proceed()
                    }
                }
        }
        ModuleLog.install("FLOAT_KEEP_ALIVE_SET_VISIBILITY_HOOKED_" + methods.size)
    }

    /** `setVisibility` 的拒绝每个任务只记一行。 */
    private fun logDenyVisibility(record: Any?) {
        val task = OemReflection.readField(record, "task") ?: OemReflection.readField(record, "mTask")
        val taskId = (task?.let { OemReflection.readField(it, "mTaskId") } as? Int) ?: return
        if (denyVisibilityLogged.putIfAbsent(taskId, true) != null) return
        ModuleLog.info("FLOAT_KEEP_ALIVE_DENY_VISIBILITY_task" + taskId)
    }

    /** 到 STOPPING/STOPPED 的状态迁移跳过；保活任务的其它状态迁移照常执行并留痕。 */
    private fun installStateGuard(recordClass: Class<*>) {
        val recordStateName = OemClasses.ACTIVITY_RECORD + "\$State"
        val stateClass =
            runCatching { recordClass.classLoader?.loadClass(recordStateName) ?: Class.forName(recordStateName) }
                .getOrNull()
                ?: return
        val method =
            OemReflection.findMethod(recordClass, "setState", stateClass, String::class.java) ?: run {
                ModuleLog.warn("FLOAT_KEEP_ALIVE_NO_SET_STATE")
                return
            }
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.float_keep_alive.set_state")
            .intercept { hookCall ->
                val record = hookCall.thisObject
                val stateName = (hookCall.getArg(0) as? Enum<*>)?.name
                val action = FloatKeepAlivePolicy.stateChange(stateName, kept = { state.shouldKeep(record) })
                when (action) {
                    FloatKeepAlivePolicy.StateAction.SKIP -> {
                        state.logSkip(record, "state_" + stateName)
                        null
                    }
                    FloatKeepAlivePolicy.StateAction.PROCEED_KEPT -> {
                        state.logStateOnce(record, stateName!!)
                        hookCall.proceed()
                    }
                    FloatKeepAlivePolicy.StateAction.PROCEED -> hookCall.proceed()
                }
            }
    }

    /**
     * 挡下停止：ActivityRecord 的所有 `addToStopping` 重载都挂上。
     *
     * 签名会随 ROM 版本变化（有的机器是 `(boolean, String)`，有的多一个 boolean），
     * 按名字遍历全部 void 重载，只挂一种签名会让这道保护在某台机器上静默缺失。
     */
    private fun installStopGuard(recordClass: Class<*>) {
        val overloads =
            generateSequence(recordClass as Class<*>?) { it.superclass }
                .flatMap { type -> type.declaredMethods.asSequence() }
                .filter { it.name == "addToStopping" && it.returnType == Void.TYPE }
                .distinctBy { method -> method.parameterTypes.joinToString { it.name } }
                .toList()
        if (overloads.isEmpty()) {
            ModuleLog.warn("FLOAT_KEEP_ALIVE_NO_ADD_TO_STOPPING")
            return
        }
        overloads.forEachIndexed { index, method ->
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.float_keep_alive.add_to_stopping_" + index)
                .intercept { hookCall ->
                    if (state.shouldKeep(hookCall.thisObject)) {
                        state.logSkip(hookCall.thisObject, "add_to_stopping")
                        null
                    } else {
                        hookCall.proceed()
                    }
                }
        }
    }

    /**
     * 暂停请求不发给客户端：服务端照常进入 PAUSING，再由这里补一次 activityPaused，
     * 让 AMS 完成暂停并继续恢复下一个应用；客户端收不到 onPause，画面与逻辑继续运行。
     *
     * 只挂一个固定签名会漏：`schedulePauseActivity` 在 TaskFragment 上还有带
     * `pauseInRecentsAnim` 等参数的重载，首次贴边时的暂停会从这些重载漏过去，应用当场暂停。
     * 因此按方法名把 TaskFragment 上所有带 ActivityRecord 参数的重载全部挂上。
     */
    private fun installPauseSkip(recordClass: Class<*>, classLoader: ClassLoader) {
        val fragmentClass =
            runCatching { classLoader.loadClass(OemClasses.TASK_FRAGMENT) }.getOrNull() ?: run {
                ModuleLog.warn("FLOAT_KEEP_ALIVE_NO_TASK_FRAGMENT")
                return
            }
        val methods =
            FloatKeepAliveReflection.declaredMethodsNamed(fragmentClass, "schedulePauseActivity")
                .filter { method -> method.parameterTypes.any { it == recordClass } }
        if (methods.isEmpty()) {
            ModuleLog.warn("FLOAT_KEEP_ALIVE_NO_SCHEDULE_PAUSE")
            return
        }
        methods.forEachIndexed { index, method ->
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.float_keep_alive.schedule_pause_" + index)
                .intercept { hookCall ->
                    val record = hookCall.args.firstOrNull { recordClass.isInstance(it) }
                    if (record != null && state.shouldKeep(record, FloatKeepAlivePolicy.userLeavingOf(hookCall.args)) &&
                        scheduleFakePause(record)
                    ) {
                        logPausePath(method)
                        state.logSkip(record, "pause")
                        markPausing(hookCall.thisObject, record)
                        null
                    } else {
                        hookCall.proceed()
                    }
                }
        }
        ModuleLog.install("FLOAT_KEEP_ALIVE_PAUSE_HOOKED_" + methods.size)
    }

    /** 每种签名只记一行，用于确认暂停实际走的是哪个重载。 */
    private fun logPausePath(method: Method) {
        val signature = method.parameterTypes.joinToString(",") { it.simpleName }
        if (pausePathLogged.putIfAbsent(signature, true) != null) return
        ModuleLog.info("FLOAT_KEEP_ALIVE_PAUSE_PATH_" + signature)
    }

    /** 暂停超时同样跳过：客户端不暂停，就不会有超时后的停止。 */
    private fun installPauseTimeout(recordClass: Class<*>) {
        val method = OemReflection.findMethod(recordClass, "schedulePauseTimeout") ?: return
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.float_keep_alive.pause_timeout")
            .intercept { hookCall ->
                if (state.shouldKeep(hookCall.thisObject)) {
                    null
                } else {
                    hookCall.proceed()
                }
            }
    }

    /** 把 fragment 的 `mPausingActivity` 指向被接管的记录，宿主随后按它完成暂停收尾。 */
    private fun markPausing(fragment: Any?, record: Any?) {
        if (fragment == null || record == null) return
        var type: Class<*>? = fragment.javaClass
        while (type != null) {
            val field = runCatching { type!!.getDeclaredField("mPausingActivity") }.getOrNull()
            if (field != null) {
                runCatching {
                    field.apply { isAccessible = true }
                    field.set(fragment, record)
                }
                return
            }
            type = type.superclass
        }
    }

    /**
     * 向 AMS 补一次 `activityPaused`，返回是否已投递。
     * 取不到 ATM 服务、主线程 Handler 或页面 token 时返回 false，这次暂停按原样执行。
     */
    private fun scheduleFakePause(record: Any?): Boolean {
        val target = record ?: return false
        val atmService = OemReflection.readField(target, "mAtmService") ?: return false
        val controller = OemReflection.readField(atmService, "mActivityClientController") ?: return false
        val atmHandler = OemReflection.readField(atmService, "mH") as? Handler ?: return false
        val token = OemReflection.readField(target, "token") as? IBinder ?: return false
        val pausedMethod =
            runCatching {
                controller.javaClass.getDeclaredMethod("activityPaused", IBinder::class.java)
                    .apply { isAccessible = true }
            }.getOrNull() ?: return false
        atmHandler.post {
            runCatching { pausedMethod.invoke(controller, token) }
                .onFailure {
                    ModuleLog.warn("FLOAT_KEEP_ALIVE_FAKE_PAUSE_FAILED", it)
                }
        }
        return true
    }
}
