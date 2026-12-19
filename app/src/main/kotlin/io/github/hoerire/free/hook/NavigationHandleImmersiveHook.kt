package io.github.hoerire.free.hook

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.hoerire.free.log.ModuleLog
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.runtime.OemReflection

/**
 * 全面屏手势指示条的「沉浸式隐藏」（设置项：灵动小窗 → 横条沉浸）。
 * 与 [ExternalHandleHookInstaller] 共用同一个开关。
 *
 * ## 它解决什么
 *
 * ColorOS 自带的「隐藏手势指示条」会将整条导航栏连同其 inset 一并移除，应用因此
 * **重新布局、内容整体下沉**。此处不采用该做法：inlay 与布局完全不变，
 * 仅让横条**空闲时不绘制**，手指触碰屏幕底部时再出现。
 *
 * 结果：应用位置始终不变，横条平时不可见，需要时立即出现。
 *
 * ## 实现
 *
 * 仅涉及 `OplusNavigationHandle`（ColorOS 手势导航横条的 View）的两个方法：
 *
 * - `onDraw(Canvas)`：空闲时不调用原方法，View 自身透明，等同未绘制。**不改可见性、
 *   不改布局参数、不修改 inset**，因此不会触发重新测量或应用位移。
 * - `handleValidTouchEvent(MotionEvent)`：ColorOS 将底部手势区的触摸送入此方法
 *   （`SideGestureDetector` 内两条路径均调用它），因此它是"手指触及底部"的准确信号。
 *   收到后立即显示并 `invalidate()`，抬手后延时 [HIDE_DELAY_MS] 再返回空闲态。
 *
 * ## 为什么不改 `setAlpha`
 *
 * `OplusNavigationHandle.setAlpha` 已被厂商重写，且与长按/跟手动画共用同一属性；
 * 从外部修改会被动画下一次采样覆盖。`onDraw` 不受此限：每帧都会重新调用，
 * 判定结果始终最新。
 *
 * ## 与官方开关的关系
 *
 * 官方「隐藏手势指示条」开启时，该 View 通常不会创建或绘制，本钩子自然不生效，
 * 也不会产生"重复隐藏"的副作用。三分键导航下无此 View，同样不生效。
 */
@SuppressLint("PrivateApi")
internal class NavigationHandleImmersiveHook(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    private val installed = AtomicBoolean(false)
    private val handler = Handler(Looper.getMainLooper())

    /** 当前是否处于「显示」状态：触摸期间与触摸后的短暂停留期内为 true。 */
    @Volatile private var revealed = false

    /** 最近一次绘制/触摸的手柄；延时收回与设置关闭时用它重绘。弱引用，不拖住已被销毁的窗口。 */
    private var lastHandle: WeakReference<View>? = null

    private val hideAction =
        Runnable {
            revealed = false
            lastHandle?.get()?.invalidate()
        }

    fun install(classLoader: ClassLoader) {
        val handleClass = OemReflection.loadOrNull(classLoader, HANDLE_CLASS)
        if (handleClass == null) {
            ModuleLog.info("NAV_HANDLE_IMMERSIVE_CLASS_MISSING")
            return
        }
        if (!installed.compareAndSet(false, true)) return

        val draw =
            runCatching {
                handleClass.getDeclaredMethod("onDraw", Canvas::class.java)
                    .apply { isAccessible = true }
            }.getOrNull()
        val touch =
            runCatching {
                handleClass.getDeclaredMethod("handleValidTouchEvent", MotionEvent::class.java)
                    .apply { isAccessible = true }
            }.getOrNull()
        if (draw == null && touch == null) {
            ModuleLog.warn("NAV_HANDLE_IMMERSIVE_TARGET_UNAVAILABLE", null)
            return
        }
        if (draw != null) hookDraw(draw)
        if (touch != null) hookTouch(touch)
        // 绘制闸门只影响后续 onDraw：开关变化后须主动请求重绘，
        // 否则横条停留在上一帧的状态（关闭后仍隐藏、开启后仍显示）。
        configuration.observe { snapshot ->
            handler.post {
                if (!snapshot.externalHandleEffective) {
                    revealed = false
                    handler.removeCallbacks(hideAction)
                }
                lastHandle?.get()?.invalidate()
            }
        }
        ModuleLog.info("NAV_HANDLE_IMMERSIVE_INSTALLED")
    }

    /**
     * 空闲时不绘制。
     *
     * 返回 null 表示本次调用不执行任何操作；对返回 void 的 `onDraw` 即跳过本次绘制。
     * 遗留的脏区域由 [View.invalidate] 负责刷新，不会留下残影。
     */
    private fun hookDraw(draw: java.lang.reflect.Method) {
        module
            .hook(draw)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.systemui.nav_handle_immersive_draw")
            .intercept { hookCall ->
                // 记下最近绘制的手柄：设置关闭时用它请求重绘；
                // 只在触摸时记录的话，从未被触摸过的手柄关闭后得不到刷新。
                val handle = hookCall.thisObject as? View
                if (handle != null && lastHandle?.get() !== handle) {
                    lastHandle = WeakReference(handle)
                }
                if (!revealed && configuration.snapshot.externalHandleEffective) {
                    return@intercept null
                }
                hookCall.proceed()
            }
    }

    /** 手指碰到底部手势区就显示，并重新计时收回。 */
    private fun hookTouch(touch: java.lang.reflect.Method) {
        module
            .hook(touch)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.systemui.nav_handle_immersive_touch")
            .intercept { hookCall ->
                val handle = hookCall.thisObject as? View
                if (handle != null && configuration.snapshot.externalHandleEffective) {
                    reveal(handle)
                }
                // 触摸诊断：ColorOS 将底部手势区的触摸送入此处，可据此确认
                // 「首次点按是否进入底部手势链路、走的是哪一条」。
                if (io.github.hoerire.free.log.VerboseLog.enabled) {
                    val motion = hookCall.getArg(0) as? MotionEvent
                    if (motion != null) {
                        io.github.hoerire.free.log.ModuleLog.debug(io.github.hoerire.free.log.ModuleLog.TAG) {
                            "NAV_HANDLE_TOUCH_a" + motion.actionMasked +
                                "_x" + motion.rawX.toInt() + "_y" + motion.rawY.toInt() +
                                "_v" + (if (revealed) 1 else 0)
                        }
                    }
                }
                hookCall.proceed()
            }
    }

    private fun reveal(handle: View) {
        lastHandle = WeakReference(handle)
        if (!revealed) {
            revealed = true
            handle.invalidate()
        }
        handler.removeCallbacks(hideAction)
        handler.postDelayed(hideAction, HIDE_DELAY_MS)
    }

    private companion object {
        /** ColorOS 手势导航的家条 View。 */
        const val HANDLE_CLASS =
            "com.oplus.systemui.navigationbar.gesture.sidegesture.OplusNavigationHandle"

        /**
         * 抬手后停留多久再收回空闲态（毫秒）。
         *
         * 过短会在手指离开瞬间闪烁；过长则上滑回桌面后横条仍停留。
         * 1.2 秒与系统自身操作提示节奏相当。
         */
        const val HIDE_DELAY_MS = 1200L
    }
}
