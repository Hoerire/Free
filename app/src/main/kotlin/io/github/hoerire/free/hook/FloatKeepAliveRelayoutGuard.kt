package io.github.hoerire.free.hook

import android.content.res.Configuration
import io.github.hoerire.free.logic.FloatKeepAlivePolicy
import io.github.hoerire.free.log.ModuleLog
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.util.concurrent.ConcurrentHashMap
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.runtime.OemClasses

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
