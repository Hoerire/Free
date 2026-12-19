package io.github.hoerire.free.hook

import android.annotation.SuppressLint
import android.graphics.Point
import android.graphics.Rect
import android.os.SystemClock
import io.github.hoerire.free.gesture.HandleSwipeUpModeRemapper
import io.github.hoerire.free.log.ModuleLog
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Field
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.runtime.ModuleEnvironmentState
import io.github.hoerire.free.runtime.OemClasses

/**
 * 把普通小窗上滑的「关闭」改成原生「变迷你」。
 *
 * 原厂手势分工：上滑关闭小窗（模式 0）、下拉伸全屏（模式 1）、角部快速滑动变迷你（模式 4）。
 * 此处将上滑映射到原生已有的 4：仅在目标进程、设置开关、前台策略、窗口状态均满足时
 * 才改写，其余模式原样返回；反射失败一律降级为「不改」——功能不生效只少一个特性，
 * 改错模式会直接影响系统手势。
 */
@SuppressLint("PrivateApi")
internal class HandleSwipeUpHookInstaller(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
    private val environment: ModuleEnvironmentState,
) {
    /** 只在第一次真正改写时留一条记录，避免每次滑动都刷日志。 */
    private val remappedOnce = AtomicBoolean(false)

    /** 本次手势是否由模块侧改写而来；只有改写过的 4 才能放宽下一道门槛。 */
    private val relaxedGate = ThreadLocal<Boolean>()


    /** 状态探测失败在滑动路径上高频发生，必须节流。 */
    private val failureLog = ThrottledFailureLog(FAILURE_LOG_INTERVAL_MS)

    fun install(classLoader: ClassLoader) {
        try {
            val target = SwipeTarget.resolve(classLoader)
            module
                .hook(target.gestureMode)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId(HOOK_ID)
                .intercept { hookCall -> remapGestureMode(hookCall, target) }
            module
                .hook(target.cornerQuickSwip)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId(QUICK_SWIP_HOOK_ID)
                .intercept { hookCall -> relaxCornerQuickSwip(hookCall) }
            ModuleLog.info("HANDLE_SWIPE_UP_HOOK_INSTALLED")
        } catch (caught: ReflectiveOperationException) {
            ModuleLog.warn("HANDLE_SWIPE_UP_TARGET_UNAVAILABLE", caught)
        } catch (caught: LinkageError) {
            ModuleLog.warn("HANDLE_SWIPE_UP_TARGET_LINKAGE_FAILED", caught)
        }
    }

    /** 先放行原厂实现拿原始模式，再决定是否覆盖；任何不确定都退回原值。 */
    private fun remapGestureMode(chain: XposedInterface.Chain, target: SwipeTarget): Any? {
        relaxedGate.remove()
        val returned = chain.proceed()
        val originalMode = (returned as? Number)?.toInt() ?: return returned
        if (!configuration.snapshot.handleSwipeUpToMiniEffective) {
            ModuleLog.info("ZOOM_SCENE_SWIPE_UP_OFF")
            return returned
        }
        if (!environment.isModuleActive() || environment.isForegroundExcluded()) {
            ModuleLog.info("ZOOM_SCENE_SWIPE_UP_BLOCKED")
            return returned
        }
        val actionFlag = (chain.getArg(1) as? Number)?.toInt() ?: return returned
        val flexibleState = if (probeOrdinaryTask(target, chain.thisObject)) {
            ORDINARY_FLEXIBLE_STATE
        } else {
            UNKNOWN_STATE
        }
        val remapped = HandleSwipeUpModeRemapper.remap(
            enabled = true,
            originalMode = originalMode,
            flexibleState = flexibleState,
        )
        if (remapped != originalMode) {
            relaxedGate.set(true)
            if (remappedOnce.compareAndSet(false, true)) {
                ModuleLog.info("HANDLE_SWIPE_UP_MODE_REMAPPED")
            }
        }
        return remapped
    }

    /**
     * 放宽「角部快速上滑」的距离/速度门槛。
     *
     * 原厂对模式 4 要求位移 ≥100dp、速度 ≥0.3×窗高；从「上滑全屏」改写过来的手势
     * 往往只达原厂全屏门槛的位移，因而被该判定退回 -1。此处仅对本次改写产生的 4
     * 生效：按窗高比例放宽门槛，未命中则原样交回原厂判定。
     */
    private fun relaxCornerQuickSwip(chain: XposedInterface.Chain): Any? {
        val ours = relaxedGate.get() == true
        relaxedGate.remove()
        if (!ours) return chain.proceed()
        val gestureMode = (chain.getArg(3) as? Number)?.toInt() ?: return chain.proceed()
        if (gestureMode != MINI_WINDOW_MODE) return chain.proceed()
        val bounds = chain.getArg(1) as? Rect ?: return chain.proceed()
        val currentY = (chain.getArg(2) as? Number)?.toInt() ?: return chain.proceed()
        val start = chain.getArg(4) as? Point ?: return chain.proceed()
        val height = bounds.height().coerceAtLeast(1)
        val travelled = abs(currentY - start.y)
        val speed = abs((chain.getArg(0) as? Number)?.toFloat() ?: 0f)
        val pass = travelled >= height * RELAXED_DISTANCE_RATIO || speed >= height * RELAXED_SPEED_RATIO
        return if (pass) MINI_WINDOW_MODE else chain.proceed()
    }

    /** 取不到窗口状态时按「非普通小窗」处理：宁可不变更，也不改错窗口的模式。 */
    private fun probeOrdinaryTask(target: SwipeTarget, scaleManager: Any?): Boolean {
        if (scaleManager == null) return false
        return try {
            target.isOrdinaryFlexibleTask(scaleManager)
        } catch (caught: ReflectiveOperationException) {
            failureLog.report("HANDLE_SWIPE_UP_STATE_REFLECTION_FAILED", caught)
            false
        } catch (caught: RuntimeException) {
            failureLog.report("HANDLE_SWIPE_UP_STATE_FAILED", caught)
            false
        }
    }

    /** 已校验过的系统成员绑定；绑定之后拦截路径只做调用。 */
    private class SwipeTarget(
        val gestureMode: Method,
        val cornerQuickSwip: Method,
        private val taskField: Field,
        private val controllerField: Field,
        private val flexibleStateQuery: Method,
    ) {
        fun isOrdinaryFlexibleTask(scaleManager: Any): Boolean {
            val task = taskField.get(scaleManager) ?: return false
            val controller = controllerField.get(scaleManager) ?: return false
            return flexibleStateQuery.callUnwrapped(controller, task, ORDINARY_FLEXIBLE_STATE) == true
        }

        companion object {
            fun resolve(classLoader: ClassLoader): SwipeTarget {
                val scaleService = classLoader.loadClass(OemClasses.FLEXIBLE_TASK_SCALE_MANAGER)
                val controller = classLoader.loadClass(OemClasses.FLEXIBLE_TASK_CONTROLLER)
                val task = classLoader.loadClass(OemClasses.TASK)
                // 方法本身不在父类上：换到父类去猜会绑错实现，因此只查声明类。
                val gestureParams = arrayOf(
                    Double::class.javaPrimitiveType!!,
                    Int::class.javaPrimitiveType!!,
                    Float::class.javaPrimitiveType!!,
                    Point::class.java,
                    Point::class.java,
                )
                val gestureModeMethod = scaleService
                    .getDeclaredMethod("getGestureMode", *gestureParams)
                    .apply { isAccessible = true }
                // 模式 4 的后续步骤在调用者中还需通过距离/速度判定，只有调用者自身识别该组阈值。
                val quickSwipMethod = scaleService
                    .getDeclaredMethod(
                        "startGestureCornerQuickSwip",
                        Float::class.javaPrimitiveType!!,
                        Rect::class.java,
                        Int::class.javaPrimitiveType!!,
                        Int::class.javaPrimitiveType!!,
                        Point::class.java,
                    ).apply { isAccessible = true }
                return SwipeTarget(
                    gestureMode = gestureModeMethod,
                    cornerQuickSwip = quickSwipMethod,
                    taskField = scaleService.hiddenField("mTask"),
                    controllerField = scaleService.hiddenField("mFlexibleTaskController"),
                    flexibleStateQuery =
                        controller.hiddenMethod(
                            "isTaskInFlexibleState",
                            arrayOf(task, Int::class.javaPrimitiveType!!),
                        ),
                )
            }
        }
    }
}

/** 计算类继承链（含自身），用于查私有成员。 */
private fun Class<*>.selfAndSupers(): List<Class<*>> {
    val chain = mutableListOf<Class<*>>()
    var current: Class<*>? = this
    while (current != null) {
        chain += current
        current = current.superclass
    }
    return chain
}

private fun Class<*>.hiddenField(name: String): Field =
    selfAndSupers()
        .firstNotNullOfOrNull { owner ->
            try {
                owner.getDeclaredField(name)
            } catch (_: NoSuchFieldException) {
                null
            }
        }?.apply { isAccessible = true }
        ?: throw NoSuchFieldException(name)

private fun Class<*>.hiddenMethod(name: String, parameters: Array<Class<*>>): Method =
    selfAndSupers()
        .firstNotNullOfOrNull { owner ->
            try {
                owner.getDeclaredMethod(name, *parameters)
            } catch (_: NoSuchMethodException) {
                null
            }
        }?.apply { isAccessible = true }
        ?: throw NoSuchMethodException(name)

/** 反射调用透传业务异常，避免包装为 InvocationTargetException 而丢失原因。 */
private fun Method.callUnwrapped(instance: Any?, vararg arguments: Any?): Any? =
    try {
        invoke(instance, *arguments)
    } catch (caught: InvocationTargetException) {
        throw caught.targetException
    }

/** 同一进程内按时间窗丢弃重复的失败日志：滑动路径上的失败会持续触发。 */
private class ThrottledFailureLog(private val intervalMs: Long) {
    private var lastAt = -intervalMs

    fun report(code: String, throwable: Throwable) {
        val timestamp = SystemClock.uptimeMillis()
        if (timestamp - lastAt < intervalMs) return
        lastAt = timestamp
        ModuleLog.warn(code, throwable)
    }
}

private const val HOOK_ID = "free.system.handle_up_to_mini"
private const val QUICK_SWIP_HOOK_ID = "free.system.handle_up_to_mini.quick_swip"
private const val MINI_WINDOW_MODE = 4
private const val RELAXED_DISTANCE_RATIO = 0.08f
private const val RELAXED_SPEED_RATIO = 0.15f
private const val ORDINARY_FLEXIBLE_STATE = 1
private const val UNKNOWN_STATE = -1
private const val FAILURE_LOG_INTERVAL_MS = 10_000L
