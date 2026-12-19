// 合并自：FloatKeepAliveRelayoutGuard、FloatKeepAliveVisibilityGuard

package io.github.hoerire.free.hook

import android.content.res.Configuration
import io.github.hoerire.free.logic.FloatKeepAlivePolicy
import io.github.hoerire.free.log.ModuleLog
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.util.concurrent.ConcurrentHashMap
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.runtime.OemClasses
import android.os.Handler
import android.os.IBinder
import java.lang.reflect.Method

/**
 * 贴边挂机的重排守卫：宿主做整屏可见性重排（横竖屏切换、解锁过渡）时，贴边浮标里的窗口不能重新出现。
 *
 * 保活为保住进程档位一直把 ActivityRecord 按成可见，宿主重排时会按「任务是否可见」重新提交浮动窗口。
 * 做法分三步：重排开始时置位守卫并主动收回贴边浮标任务的可见性（守卫期间可见性两道钩子整体放行，
 * 收回动作才不会被模块侧改回可见）；过渡结束后分几个时点复查，把又被按成可见的任务重新压回去；
 * 最后收回守卫。解锁是整屏重排的另一种来源，处理方式相同。
 */
internal class FloatKeepAliveRelayoutGuard(
    private val module: XposedModule,
    private val state: FloatKeepAliveState,
) {
    private val rotationEndRunnables = ConcurrentHashMap.newKeySet<Runnable>()
    private val unlockEndRunnables = ConcurrentHashMap.newKeySet<Runnable>()
    private val rotationLogged = ConcurrentHashMap<String, Boolean>()
    private val unlockLogged = ConcurrentHashMap<String, Boolean>()

    /**
     * 横竖屏切换：两个入口都挂。配置变化回调带新旧 Configuration，只有旋转才触发；
     * 旋转过渡自身的回调作为配置变化之外的第二个入口。
     */
    fun installRotationGuard(classLoader: ClassLoader) {
        val flexibleClass =
            runCatching { classLoader.loadClass(OemClasses.FLEXIBLE_TASK_CONTROLLER) }.getOrNull()
        if (flexibleClass != null) {
            val method =
                OemReflection.findMethod(
                    flexibleClass,
                    "onGlobalConfigurationChanged",
                    Int::class.javaPrimitiveType!!,
                    Configuration::class.java,
                    Configuration::class.java,
                    Int::class.javaPrimitiveType!!,
                )
            if (method != null) {
                module
                    .hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.float_keep_alive.rotation_config")
                    .intercept { hookCall ->
                        val rotated = isRotationChange(hookCall.getArg(1), hookCall.getArg(2))
                        if (rotated) beginRotation()
                        val proceeded = hookCall.proceed()
                        if (rotated) scheduleRotationEnd()
                        proceeded
                    }
            } else {
                ModuleLog.warn("FLOAT_KEEP_ALIVE_NO_ROTATION_CONFIG")
            }
        }
        val floatClass = runCatching { classLoader.loadClass(OemClasses.FLOAT_HANDLE_CONTROLLER) }.getOrNull()
        if (floatClass != null) {
            OemReflection.findMethod(floatClass, "onDisplayRotationTransitionStarting")?.let { method ->
                module
                    .hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.float_keep_alive.rotation_start")
                    .intercept { hookCall ->
                        beginRotation()
                        val proceeded = hookCall.proceed()
                        scheduleRotationEnd()
                        proceeded
                    }
            }
        }
    }

    /** 新旧 Configuration 的窗口旋转角度是否不同；任一侧读取不到时不算旋转。 */
    private fun isRotationChange(oldConfiguration: Any?, newConfiguration: Any?): Boolean {
        if (oldConfiguration == null || newConfiguration == null) return false
        val oldWindowConfiguration = OemReflection.readField(oldConfiguration, "windowConfiguration") ?: return false
        val newWindowConfiguration = OemReflection.readField(newConfiguration, "windowConfiguration") ?: return false
        val oldRotation = OemReflection.readField(oldWindowConfiguration, "mRotation") as? Int ?: return false
        val newRotation = OemReflection.readField(newWindowConfiguration, "mRotation") as? Int ?: return false
        return oldRotation != newRotation
    }

    /** 横竖屏切换开始：置位守卫，并把仍在贴边浮标列表里的保活任务的可见性收回去。 */
    private fun beginRotation() {
        if (!state.effective) {
            clearTrackedOnDisabled()
            return
        }
        if (!state.rotationGuard.compareAndSet(false, true)) return
        state.floatingKeptRecords().forEach { (taskId, record) ->
            if (OemReflection.callBoolean(record, "setVisibleRequested", false)) {
                logRotation(taskId, "release")
            }
        }
    }

    /** 横竖屏切换结束：按 [FloatKeepAlivePolicy.ROTATION_CHECK_DELAYS_MS] 分几个时点复查。 */
    private fun scheduleRotationEnd() {
        if (!state.effective) {
            clearTrackedOnDisabled()
            return
        }
        FloatKeepAlivePolicy.ROTATION_CHECK_DELAYS_MS.forEach { delay ->
            val runnable = object : Runnable {
                override fun run() {
                    rotationEndRunnables.remove(this)
                    if (!state.effective) {
                        clearTrackedOnDisabled()
                        return
                    }
                    finishRotation(dropGuard = FloatKeepAlivePolicy.dropsRotationGuard(delay))
                }
            }
            rotationEndRunnables.add(runnable)
            state.handler.postDelayed(runnable, delay)
        }
    }

    /** 旋转过程中被重新提交成可见的保活任务再压回去一次；[dropGuard] 为 true 时随后收回守卫。 */
    private fun finishRotation(dropGuard: Boolean) {
        if (!state.effective) {
            clearTrackedOnDisabled()
            return
        }
        state.floatingKeptRecords().forEach { (taskId, record) ->
            if (OemReflection.readField(record, "mVisibleRequested") == true) {
                if (OemReflection.callBoolean(record, "setVisibleRequested", false)) {
                    logRotation(taskId, "rehide")
                }
            }
        }
        if (dropGuard) state.rotationGuard.set(false)
    }

    /**
     * 锁屏状态变化时给每个保活任务拍一张快照：还在不在贴边浮标列表里、可见性是什么。
     * 用于判断「解锁后自己变全屏」是贴边浮标被摘掉了，还是窗口被抬起来了。
     * 解锁与横竖屏切换一样是一次整屏可见性重排：解锁时置位守卫，窗口才不会被顶出来。
     */
    fun installKeyguardSnapshot(classLoader: ClassLoader) {
        val flexibleClass =
            runCatching { classLoader.loadClass(OemClasses.FLEXIBLE_TASK_CONTROLLER) }.getOrNull() ?: return
        val method =
            OemReflection.findMethod(
                flexibleClass,
                "notifyKeyguardStateChanged",
                Boolean::class.javaPrimitiveType!!,
                Boolean::class.javaPrimitiveType!!,
                Int::class.javaPrimitiveType!!,
            ) ?: return
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.float_keep_alive.unlock_snapshot")
            .intercept { hookCall ->
                val showing = hookCall.getArg(1) as? Boolean
                if (showing == false) {
                    state.markUnlocked()
                    beginUnlockGuard()
                }
                val proceeded = hookCall.proceed()
                val phase = if (showing == false) "unlock" else "lock"
                if (showing == false) scheduleUnlockGuardEnd()
                state.handler.postDelayed({ snapshotTrackedTasks(phase) }, SNAPSHOT_DELAY_MS)
                proceeded
            }
    }

    /** 解锁过渡开始：置位守卫，并把被按成可见的保活任务压回不可见。 */
    private fun beginUnlockGuard() {
        if (!state.effective) {
            clearTrackedOnDisabled()
            return
        }
        if (!state.unlockGuard.compareAndSet(false, true)) return
        rehideTracked("unlock")
    }

    /** 解锁过渡结束：按 [FloatKeepAlivePolicy.UNLOCK_CHECK_DELAYS_MS] 分几个时点复查。 */
    private fun scheduleUnlockGuardEnd() {
        if (!state.effective) {
            clearTrackedOnDisabled()
            return
        }
        FloatKeepAlivePolicy.UNLOCK_CHECK_DELAYS_MS.forEach { delay ->
            val runnable = object : Runnable {
                override fun run() {
                    unlockEndRunnables.remove(this)
                    if (!state.effective) {
                        clearTrackedOnDisabled()
                        return
                    }
                    // 先压回去，再收回守卫，否则这次压回会被模块侧自己的钩子改回可见。
                    rehideTracked("unlock" + (delay / 1000))
                    if (FloatKeepAlivePolicy.dropsUnlockGuard(delay)) state.unlockGuard.set(false)
                }
            }
            unlockEndRunnables.add(runnable)
            state.handler.postDelayed(runnable, delay)
        }
    }

    /** 仍是贴边浮标、却被按成可见的任务，重新压回不可见，让它回到贴边浮标状态。 */
    private fun rehideTracked(reason: String) {
        if (!state.effective) {
            clearTrackedOnDisabled()
            return
        }
        state.floatingKeptRecords().forEach { (taskId, record) ->
            if (OemReflection.readField(record, "mVisibleRequested") == true) {
                if (OemReflection.callBoolean(record, "setVisibleRequested", false)) {
                    logUnlockRehide(taskId, reason)
                }
            }
        }
    }

    private fun logUnlockRehide(taskId: Int, reason: String) {
        if (unlockLogged.putIfAbsent(taskId.toString() + "/" + reason, true) != null) return
        ModuleLog.info("FLOAT_KEEP_ALIVE_UNLOCK_task" + taskId + "_rehide_" + reason)
    }

    /** 给每个保活任务记一行快照：任务号、是否仍在贴边浮标列表里、可见性请求的取值。 */
    private fun snapshotTrackedTasks(phase: String) {
        state.keptRecords.forEach { (taskId, reference) ->
            val record = reference.get() ?: return@forEach
            val floating = state.isFloating(taskId)
            val visibleRequested = OemReflection.readField(record, "mVisibleRequested")
            ModuleLog.info(
                "FLOAT_KEEP_ALIVE_SNAPSHOT_" + phase + "_task" + taskId +
                    "_floating" + floating + "_visibleReq" + visibleRequested,
            )
        }
    }

    /** 关闭贴边挂机时清空贴边浮标记录并撤掉重排挂起回调，避免继续压任务可见性。 */
    private fun clearTrackedOnDisabled() {
        state.keptRecords.clear()
        rotationEndRunnables.forEach { state.handler.removeCallbacks(it) }
        rotationEndRunnables.clear()
        unlockEndRunnables.forEach { state.handler.removeCallbacks(it) }
        unlockEndRunnables.clear()
        state.rotationGuard.set(false)
        state.unlockGuard.set(false)
    }

    private fun logRotation(taskId: Int, reason: String) {
        if (rotationLogged.putIfAbsent(taskId.toString() + "/" + reason, true) != null) return
        ModuleLog.info("FLOAT_KEEP_ALIVE_ROTATION_task" + taskId + "_" + reason)
    }

    private companion object {
        /** 锁屏状态变化后延迟采样：等这次整屏重排先落地。 */
        const val SNAPSHOT_DELAY_MS = 500L
    }
}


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
