package io.github.hoerire.free.hook

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.hoerire.free.log.ModuleLog
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.runtime.OemClasses

/**
 * 小窗的底部横条与顶部三点（设置项：灵动小窗 → 横条沉浸）。
 *
 * ## 行为
 *
 * - 平时**不绘制**，不看窗口大小、不看形态、不看谁触发的；
 * - 手指碰到底部**立刻显示**，拖动窗口期间全程显示；
 * - **抬手立即收回**（不需要等窗口失焦、不需要点别处）；
 * - 不撤 inset、不改布局参数、不改可见性、不改 alpha —— 小窗位置与内容始终不变。
 *
 * ## 为什么不改 vendor 的 alpha / 可见性
 *
 * 修改 vendor 状态（`updateThreeButtonVisibility(false)`、
 * 逐个将 `mControlView` / `mBottomHandleView` / 四个按钮的 alpha 归零）不可行：
 *
 * 1. `updateThreeButtonVisibility` 开头有 `if (mLastVisible == 请求值) return`，
 *    一旦 `mLastVisible` 已被写成 false，收尾那次调用直接返回，不执行任何操作。
 * 2. 实际绘制由 alpha 决定，而系统会**持续**通过
 *    `animateControlView` / `animateToolBarMode` / `animateBottomHandleView`
 *    将 alpha 拉回 1（日志中 `requestVisible = true` 连续出现）。
 *    逐字段修改始终追不上一帧之后的重绘。
 *
 * 因此**仅控制这一帧是否绘制**，不修改任何 vendor 状态：
 *
 * | 钩子 | 目标 | 作用 |
 * |---|---|---|
 * | `external_handle_draw` | `ViewGroup.dispatchDraw(Canvas)` | 命中 caption 且处于隐藏态时跳过绘制（整棵子树一帧都不画） |
 * | `external_handle_touch` | `FlexibleCaptionView.dispatchTouchEvent(MotionEvent)` | 触摸/拖动信号：落到小窗底部就显示，抬手立即收回 |
 *
 * 这与 [NavigationHandleImmersiveHook] 处理全面屏手势指示条思路相同：
 * 那边同样是"空闲时 `onDraw` 不调用原方法"，同样不改 inset、不改可见性、不触发重排。
 *
 * ## "不可见"仍可交互的原因
 *
 * 仅是不绘制。View 仍在布局中，命中判定依据
 * `mFlexibleCaptionViewRegionMgr` 的几何区域（`isInHandleButtonRegion()` /
 * `getFlexibleTaskActionFlag()`），与绘制、可见性、alpha 无关。
 * 因此点击横条关窗、横条上滑转迷你窗、三点菜单均照常工作。
 *
 * **不要改为 `setVisibility(GONE)`、不要移除触摸区域、不要修改 alpha**：
 * 前两者会使点击失效，后者会与 vendor 动画互相覆盖。
 */
@SuppressLint("PrivateApi")
internal class ExternalHandleHookInstaller(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    private val installed = AtomicBoolean(false)
    private val handler = Handler(Looper.getMainLooper())

    /** 当前是否处于「显示」状态：手指按住期间为 true，抬手即 false。 */
    @Volatile private var revealed = false

    /** caption 的类型，用于在 `dispatchDraw` 中判断本帧绘制的是否为该类型。 */
    @Volatile private var captionType: Class<*>? = null

    /**
     * 最近一次被隐藏/触摸的 caption。弱引用，不阻止已销毁窗口回收。
     * android.ui 线程（钩子）写、主线程（兜底收回/设置关闭）读，须 volatile。
     */
    @Volatile private var lastCaption: WeakReference<View>? = null

    /**
     * 兜底收回：正常路径依赖 `ACTION_UP` / `ACTION_CANCEL` 立即收回，
     * 此处仅处理"抬手事件丢失"的情况（窗口在拖动中被销毁、事件被上层拦截等）。
     */
    private val safetyHide =
        Runnable {
            if (revealed) {
                revealed = false
                // caption 属 android.ui 线程，主线程直接 invalidate 会抛
                // CalledFromWrongThreadException；postInvalidate 线程安全。
                lastCaption?.get()?.postInvalidate()
                ModuleLog.debug("EXTERNAL_HANDLE_AUTO_HIDE") { "timeout" }
            }
        }

    fun install(classLoader: ClassLoader) {
        val captionClass = OemReflection.loadOrNull(classLoader, OemClasses.FLEXIBLE_CAPTION_VIEW)
        if (captionClass == null) {
            ModuleLog.warn("EXTERNAL_HANDLE_CAPTION_CLASS_MISSING", null)
            return
        }
        if (!installed.compareAndSet(false, true)) return
        captionType = captionClass

        hookDrawGate(classLoader)
        hookTouch(captionClass)

        configuration.observe { snapshot ->
            if (!snapshot.externalHandleEffective) handler.post { resetAll() }
        }
        ModuleLog.info("EXTERNAL_HANDLE_INSTALLED")
    }

    /**
     * 绘制闸门：隐藏态下 caption 的整棵子树一帧都不画。
     *
     * 仅挂 `ViewGroup.dispatchDraw(Canvas)` 一个点即可：它覆盖
     * `mThreeButtonFrame` / `mBottomFrame` / `mControlView` / `mBottomHandleView`
     * 以及工具条模式下四个按钮的全部绘制，无需逐个追赶 vendor 动画。
     *
     * 代价控制：`gateActive` 是 volatile 布尔，关闭本功能或处于显示态时
     * 只有一次读 + 一次 `proceed()`，不做类型判断、不做反射。
     */
    private fun hookDrawGate(classLoader: ClassLoader) {
        val target =
            runCatching {
                ViewGroup::class.java.getDeclaredMethod("dispatchDraw", Canvas::class.java)
                    .apply { isAccessible = true }
            }.getOrNull()
                ?: runCatching {
                    classLoader.loadClass("android.view.ViewGroup")
                        .getDeclaredMethod("dispatchDraw", Canvas::class.java)
                        .apply { isAccessible = true }
                }.getOrNull()
        if (target == null) {
            ModuleLog.warn("EXTERNAL_HANDLE_DRAW_TARGET_MISSING", null)
            return
        }
        module
            .hook(target)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.system.external_handle_draw")
            .intercept { hookCall ->
                if (gateActive() && captionType?.isInstance(hookCall.thisObject) == true) {
                    // 记下最近被隐藏的 caption：设置关闭时用它请求重绘；
                    // 只在触摸时记录的话，从未被触摸过的 caption 关闭后得不到刷新。
                    val caption = hookCall.thisObject as? View
                    if (caption != null && lastCaption?.get() !== caption) {
                        lastCaption = WeakReference(caption)
                    }
                    return@intercept null
                }
                hookCall.proceed()
            }
    }

    /**
     * 触摸信号：落到小窗底部就显示，抬手立即收回。
     *
     * 只观察、不消费事件——`chain.proceed()` 照常把事件交给原厂处理，
     * 所以点击关闭、拖拽缩放、底部上滑转迷你窗的行为完全不变。
     *
     * 续时覆盖整次触摸：拖动时手指很快离开底部条带；仅在"仍在条带内"的事件上续时
     * 会使横条在拖动中途消失。显示期内任何 DOWN/MOVE 均续时，抬手即收。
     */
    private fun hookTouch(captionClass: Class<*>) {
        val target =
            captionClass.declaredMethods.firstOrNull {
                it.name == "dispatchTouchEvent" &&
                    it.parameterCount == 1 &&
                    it.parameterTypes[0] == MotionEvent::class.java
            }?.apply { isAccessible = true } ?: run {
                ModuleLog.warn("EXTERNAL_HANDLE_TOUCH_TARGET_MISSING", null)
                return
            }
        module
            .hook(target)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.system.external_handle_touch")
            .intercept { hookCall ->
                val caption = hookCall.thisObject as? View
                val event = hookCall.getArg(0) as? MotionEvent
                if (caption != null && event != null && configuration.snapshot.externalHandleEffective) {
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN,
                        MotionEvent.ACTION_MOVE,
                        -> if (revealed || isInBottomBand(caption, event)) reveal(caption)

                        MotionEvent.ACTION_UP,
                        MotionEvent.ACTION_CANCEL,
                        -> if (revealed) hideNow()
                    }
                }
                hookCall.proceed()
            }
    }

    /** 闸门是否生效：功能开启且当前不处于显示态。 */
    private fun gateActive(): Boolean =
        !revealed && configuration.snapshot.externalHandleEffective

    private fun reveal(caption: View) {
        lastCaption = WeakReference(caption)
        if (!revealed) {
            revealed = true
            // 由"不绘制"切换到"绘制"必须请求重绘，否则需等待下一帧由其它原因触发。
            runCatching { caption.invalidate() }
            ModuleLog.debug("EXTERNAL_HANDLE_REVEALED") { "shown" }
        }
        // 丢失抬手事件时在超时后收回，避免横条持续显示。
        handler.removeCallbacks(safetyHide)
        handler.postDelayed(safetyHide, SAFETY_HIDE_MS)
    }

    private fun hideNow() {
        handler.removeCallbacks(safetyHide)
        if (!revealed) return
        revealed = false
        // 同理：由"绘制"切回"不绘制"时主动请求一帧清除残影。
        lastCaption?.get()?.let { caption -> runCatching { caption.invalidate() } }
        ModuleLog.debug("EXTERNAL_HANDLE_HIDDEN") { "released" }
    }

    /**
     * 触点是否落在小窗底部条带内。
     *
     * 优先使用 caption 自身的手柄区域判定（`isInHandleButtonRegion`，即横条的可点范围）；
     * 取不到时退回"底部四分之一"这一粗略判据，保证触摸总能唤出。
     */
    private fun isInBottomBand(caption: View, event: MotionEvent): Boolean {
        if (event.actionMasked != MotionEvent.ACTION_DOWN &&
            event.actionMasked != MotionEvent.ACTION_MOVE
        ) {
            return false
        }
        val y = event.y
        if (y <= 0f || y > caption.height) return false
        val precise =
            runCatching {
                OemReflection.call(caption, "isInHandleButtonRegion", event.x.toInt(), y.toInt()) as? Boolean
            }.getOrNull()
        if (precise == true) return true
        return y >= caption.height * BOTTOM_BAND_RATIO
    }

    /** 设置关闭：解除闸门，绘制立即回到系统原本的样子。 */
    private fun resetAll() {
        handler.removeCallbacks(safetyHide)
        revealed = false
        // 闸门只影响后续 dispatchDraw：不主动请求重绘，caption 会停留在
        // 上一帧的隐藏态，直到其它原因触发绘制才恢复。
        // 本方法在主线程执行，caption 属 android.ui 线程：直接 invalidate 会抛
        // CalledFromWrongThreadException（被吞则不重绘），用线程安全的 postInvalidate。
        lastCaption?.get()?.postInvalidate()
        lastCaption = null
        ModuleLog.info("EXTERNAL_HANDLE_RESTORED")
    }

    private companion object {
        /**
         * 兜底收回的超时（毫秒）。
         *
         * 正常路径抬手即收，该值仅在"抬手事件丢失"时生效；
         * 取明显长于一次拖拽的时长即可，不参与常规时序。
         */
        const val SAFETY_HIDE_MS = 3000L

        /** 兜底判据：触点落在小窗底部该范围内即视为"触及底部"。 */
        const val BOTTOM_BAND_RATIO = 0.75f
    }
}
