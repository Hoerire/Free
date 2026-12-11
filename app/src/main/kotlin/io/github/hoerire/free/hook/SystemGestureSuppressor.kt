package io.github.hoerire.free.hook

import android.view.MotionEvent
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.hoerire.free.gesture.CornerGestureRuntime
import io.github.hoerire.free.gesture.CornerTriggerRegion
import io.github.hoerire.free.log.ModuleLog

/**
 * 让「从角落上滑」不再被系统的 Home 手势接走。
 *
 * 系统手势的入口是 com.android.server.wm.SystemGesturesPointerEventListener：
 * 它是 WMS 的指针监听器，既不受 pilferPointers 影响，也不吃 updateInvalidRegion
 * 挖出来的那块洞，所以在角落上滑时它照样把整屏缩成最近任务。
 *
 * 这里在它的 onPointerEvent 入口把「落在菜单角区里的按下」整条吞掉：拿不到 DOWN，
 * 它就记不下起点，后续 MOVE/UP 也不会触发任何系统手势。菜单本身走的是模块自己的
 * gesture monitor，不经过这里，系统手势的其余行为不受影响。
 */
internal class SystemGestureSuppressor(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    @Volatile private var suppressing = false

    /** 这条流的按下落在角区里（是否吞，还要看扇形是不是真的在激活）。 */
    private var armed = false

    fun install(loader: ClassLoader) {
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
        method.isAccessible = true
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.system.gesture_suppress")
            .intercept { chain ->
                val event = chain.getArg(0) as? MotionEvent
                if (event == null) return@intercept chain.proceed()
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        // 按下先放行：普通点按必须能到应用。
                        // 「系统隐藏手势指示条」的机型上，底部第一次点击正是系统用来
                        // 唤出横条的那一下，按落点吞掉会让应用永远收不到这次点击。
                        armed = isInCorner(event.x, event.y)
                        suppressing = armed && CornerGestureRuntime.active
                        if (suppressing) return@intercept null
                    }
                    MotionEvent.ACTION_MOVE -> {
                        // 扇形真的激活了（手势进行中）才开始吞：角区上滑不再缩成最近任务。
                        if (armed && (suppressing || CornerGestureRuntime.active)) {
                            suppressing = true
                            return@intercept null
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        val wasSuppressing = suppressing
                        suppressing = false
                        armed = false
                        if (wasSuppressing) return@intercept null
                    }
                    else -> Unit
                }
                chain.proceed()
            }
        ModuleLog.info("SYSTEM_GESTURE_SUPPRESS_INSTALLED")
    }

    private fun isInCorner(x: Float, y: Float): Boolean {
        val settings = configuration.snapshot
        if (!settings.cornerInteractionActive) return false
        if (!settings.leftCornerEnabled && !settings.rightCornerEnabled) return false
        val metrics = android.content.res.Resources.getSystem().displayMetrics
        return CornerTriggerRegion.detectSide(
            x = x,
            y = y,
            displayWidth = metrics.widthPixels.toFloat(),
            displayHeight = metrics.heightPixels.toFloat(),
            radius = CornerTriggerRegion.radiusPx(settings.cornerTriggerRangeDp, metrics.density),
            leftEnabled = settings.leftCornerEnabled,
            rightEnabled = settings.rightCornerEnabled,
        ) != null
    }

    private companion object {
        const val CLASS_NAME = "com.android.server.wm.SystemGesturesPointerEventListener"
    }
}
