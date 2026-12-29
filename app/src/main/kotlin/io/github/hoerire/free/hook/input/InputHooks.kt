package io.github.hoerire.free.hook.input

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.view.View
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.log.VerboseLog
import io.github.hoerire.free.logic.radial.PredictiveBackSwipeTracker
import io.github.hoerire.free.platform.coloros.core.ColorOsPlatform
import java.lang.reflect.Method
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.runtime.ProcessConfiguration
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.min
import io.github.hoerire.free.runtime.OemReflection
import android.app.ActivityManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Display
import android.view.InputChannel
import android.view.InputDevice
import android.view.InputEvent
import android.view.InputEventReceiver
import android.view.MotionEvent
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.gesture.CornerGestureEngine
import io.github.hoerire.free.gesture.CornerSide
import io.github.hoerire.free.gesture.CornerTriggerRegion
import io.github.hoerire.free.runtime.ModuleEnvironmentState
import io.github.hoerire.free.hook.system.CornerGestureGate
import io.github.hoerire.free.hook.system.ImeWindowVisibility
import io.github.hoerire.free.hook.system.CornerDisplayMetrics

/**
 * 返回手势·侧滑：边缘内滑开始返回手势后，手指**上滑或下拉**超过设定距离执行对应动作。
 *
 * 方向即动作，具体由 [io.github.hoerire.free.config.PredictiveBackMode] 决定：
 * 默认「上滑切窗 · 下拉更多」，也可以选「上滑更多 · 下拉切窗」、只保留上滑 / 只保留下滑，
 * 或「跟随系统」（完全不改写，按原厂返回手势走）。
 *
 * 原厂行为为「松手才返回」：手势过程中仅作预览，`ACTION_UP` 才真正提交返回。
 * 此处接入侧滑手势入口 `BackAnimationController.onMotionEvent(x, y, action, index,
 * displayId)`，只观察，不改写任何事件；未滑够距离即松手时走原厂路径，行为完全不变。
 *
 * 判据为**方向 + 距离**而非停留时长：手指停留多久均不触发；停留期间滑回
 * 原位或直接松手均视为取消本次返回。按时间触发无法做到这一点：时间一到必须执行，
 * 无法撤回。
 *
 * 滑够距离时做两件事：
 *   1. 向 system_server 发送广播，由其执行动作（小窗切换 / 打开面板，链路与菜单一致）；
 *   2. 立即向控制器注入一次 `ACTION_CANCEL`，结束本次返回手势，此后松手不再返回。
 */
@SuppressLint("PrivateApi")
internal class PredictiveBackSwipeHook(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
    private val context: Context,
) {
    /** 本次手势是否已触发动作：触发后至松手之间的事件全部丢弃。 */
    @Volatile private var fired = false

    /** 正在注入取消事件：让这次调用原样穿过钩子，不再被自己的逻辑改写。 */
    @Volatile private var injecting = false

    /**
     * 桌面支持下的「仅方向提示」模式：桌面动作由 system_server 监视器在越过阈值当帧执行，
     * SystemUI 侧仅跟踪手指方向以驱动箭头倾斜，不发送动作广播、不注入取消（原生预览交由系统）。
     */
    private var tiltOnly = false

    private var controller: Any? = null
    private var motionMethod: Method? = null

    /** 竖向行程、方向与动作映射：与桌面返回手势共用同一套判定，见 [PredictiveBackSwipeTracker]。 */
    private val swipe = PredictiveBackSwipeTracker()

    private val vendorHit = java.util.concurrent.atomic.AtomicBoolean(false)

    private var lastIndex = 0
    private var lastDisplay = 0

    /** 屏幕参数现取：安装期固化会在旋转后按旧宽度判 leftEdge，显示大小变更后 dp 阈值漂移。 */
    private val screenWidth: Float get() = context.resources.displayMetrics.widthPixels.toFloat()
    private val density: Float get() = context.resources.displayMetrics.density

    fun install(classLoader: ClassLoader) {
        // 返回手势只支持 ColorOS 17 及以上；非 ColorOS 或旧版即使配置里仍留着开启值也不接线。
        if (!ColorOsPlatform.isColorOs17OrNewer) {
            ModuleLog.info("PREDICTIVE_BACK_SKIPPED_UNSUPPORTED_ROM")
            return
        }
        try {
            val type = classLoader.loadClass(CONTROLLER_CLASS)
            val method =
                type.getDeclaredMethod(
                    "onMotionEvent",
                    Float::class.javaPrimitiveType,
                    Float::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                ).apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.systemui.predictive_back_swipe")
                .intercept { hookCall ->
                    if (injecting) return@intercept hookCall.proceed()
                    val action = (hookCall.getArg(2) as? Number)?.toInt() ?: -1
                    when (action) {
                        ACTION_DOWN -> onDown(hookCall)
                        ACTION_MOVE -> {
                            // 触发之后手势已经结束，后续移动不再交给原厂。
                            if (fired) return@intercept null
                            onMove(hookCall)
                        }
                        ACTION_UP, ACTION_CANCEL -> {
                            if (fired) {
                                // 触发后松手：抬手事件不再交给原厂，否则会提交一次返回。
                                resetGesture()
                                return@intercept null
                            }
                            resetGesture()
                        }
                    }
                    hookCall.proceed()
                }
            installArrowTilt(classLoader)
            ModuleLog.info("PREDICTIVE_BACK_HOOK_INSTALLED")
        } catch (caught: ReflectiveOperationException) {
            ModuleLog.warn("PREDICTIVE_BACK_TARGET_UNAVAILABLE", caught)
        } catch (caught: LinkageError) {
            ModuleLog.warn("PREDICTIVE_BACK_TARGET_LINKAGE_FAILED", caught)
        }
    }

    private fun onDown(chain: XposedInterface.Chain) {
        resetGesture()
        controller = chain.thisObject
        motionMethod = chain.executable as? Method
        val downX = (chain.getArg(0) as? Number)?.toFloat() ?: 0f
        val downY = (chain.getArg(1) as? Number)?.toFloat() ?: 0f
        lastIndex = (chain.getArg(3) as? Number)?.toInt() ?: 0
        lastDisplay = (chain.getArg(4) as? Number)?.toInt() ?: 0
        // 只看「侧滑链路」是否生效：方向提示是可选绘制，关掉它不能把侧滑动作一起停掉。
        val snapshot = configuration.snapshot
        val active = snapshot.predictiveBackSwipeActive
        // 桌面支持：原生预览由 SystemUI 绘制，动作由 system_server 监视器统一执行。
        // 此处仍启用 tracker 以跟踪竖向位移驱动方向提示，但标记为仅提示，不触发动作。
        val desktopEnabled = snapshot.predictiveBackDesktopEffective
        val desktop = desktopEnabled && isLauncherForeground()
        tiltOnly = desktop
        if (desktopEnabled && !desktop) {
            ModuleLog.debug(ModuleLog.TAG) { "PREDICTIVE_BACK_DESKTOP_CHECK_FALSE" }
        }
        swipe.start(
            x = downX,
            y = downY,
            now = android.os.SystemClock.uptimeMillis(),
            leftEdge = downX < screenWidth / 2f,
            arm = active,
        )
        if (!active) return
        if (desktop) {
            ModuleLog.debug(ModuleLog.TAG) { "PREDICTIVE_BACK_TILT_ONLY" }
            return
        }
        ModuleLog.debug(ModuleLog.TAG) { "PREDICTIVE_BACK_ARMED" }
    }

    /**
     * 跟踪手指：上滑或下拉超过设定距离就触发，其余情况一律放行。
     *
     * 仅计纵向位移 dy；上滑额外乘一个系数（见 PredictiveBackSwipeTracker），下拉直接使用设置值。
     *
     * 不能使用合位移 sqrt(dx²+dy²) 的原因：onMotionEvent 的 DOWN 在返回手势真正开始之后
     * 才输入，此时手指已完成内滑，downX 本身落在内滑后的位置。因此 dx 衡量的是
     * 「内滑量」而非「手指竖向运动量」；上滑抬手时 dx 还会一路回收
     *（日志显示 -149 → -115），计入距离只会稀释真实行程。两个方向的内滑量相同，
     * 使用 dx 也无法改善方向间的不对称。
     *
     * 实际差异来自生理：内滑之后手腕已内旋，再上抬须先克服该角度，相同行程体感更远。
     * 因此上滑单独给一个更小的系数。
     *
     * 不依赖时间：停住不动不会触发，滑回原位也不会；
     * 阈值每次现场读取，设置页修改后无需重装钩子。
     */
    private fun onMove(chain: XposedInterface.Chain) {
        val x = (chain.getArg(0) as? Number)?.toFloat() ?: return
        val y = (chain.getArg(1) as? Number)?.toFloat() ?: return
        val snapshot = configuration.snapshot
        // 手势中途关闭总开关：立即复位并放行原厂事件。
        if (!snapshot.predictiveBackSwipeActive) {
            resetGesture()
            return
        }
        // 诊断必须在 armed/fired 之前拦截，否则会把"未在跟踪的手势"一并记录。
        if (fired || !swipe.armed) return
        val threshold = snapshot.predictiveBackSwipeDistanceDpEffective * density
        val step =
            swipe.move(
                x = x,
                y = y,
                now = android.os.SystemClock.uptimeMillis(),
                mode = snapshot.predictiveBackMode,
                thresholdPx = threshold,
                density = density,
            )
        // 画面反馈：拉出后向上/向下移动，返回箭头随之倾斜至 ±45°。
        updateArrowTilt(step.delta)
        // 桌面仅提示：动作与取消已由 system_server 监视器处理，这里只保留倾斜绘制。
        if (tiltOnly) return
        val action = step.action
        if (action == null) {
            if (step.angleRejected && VerboseLog.enabled) {
                ModuleLog.debug(ModuleLog.TAG) {
                    "PREDICTIVE_BACK_ANGLE_REJECT_t" +
                        step.totalDegrees + "_r" + step.recentDegrees
                }
            }
            return
        }
        // 二次确认：DOWN 时若桌面判定因转场/任务快照瞬时失败而未生效，此处在实际触发前
        // 再判定一次桌面前台。桌面支持生效时不得触发动作、不得注入取消：动作由
        // system_server 监视器在越过阈值的当帧统一执行；此处重复发送会重复触发，注入取消
        // 则会提前收回系统原生预览。
        if (configuration.snapshot.predictiveBackDesktopEffective && isLauncherForeground()) {
            tiltOnly = true
            ModuleLog.debug(ModuleLog.TAG) { "PREDICTIVE_BACK_TILT_ONLY_LATE" }
            return
        }
        if (VerboseLog.enabled) {
            ModuleLog.debug(ModuleLog.TAG) {
                "PREDICTIVE_BACK_FIRE_dy" + (y - swipe.downY).toInt() + "_thr" + threshold.toInt()
            }
        }
        fire(action)
    }

    /** 滑够距离：通知 system_server 执行动作，并结束这次返回手势。 */
    private fun fire(action: String) {
        // 方向提示只是可选的箭头绘制（updateArrowTilt / installArrowTilt 已单独判开关），
        // 不可作为侧滑动作的开关：关闭提示后侧滑仍须正常触发。
        if (!swipe.armed || fired) return
        // 触发前复核总开关：中途关闭则复位，不发送动作、不注入取消。
        if (!configuration.snapshot.predictiveBackSwipeActive) {
            resetGesture()
            return
        }
        fired = true
        swipe.disarm()
        sendBroadcast(action) { intent ->
            if (action == ModulePreferences.ACTION_PREDICTIVE_BACK_MORE_PANEL) {
                intent.putExtra(ModulePreferences.EXTRA_GESTURE_SIDE, swipe.leftEdge)
                intent.putExtra(ModulePreferences.EXTRA_GESTURE_X, swipe.downX)
                intent.putExtra(ModulePreferences.EXTRA_GESTURE_Y, swipe.downY)
            }
        }
        ModuleLog.info(
            if (action == ModulePreferences.ACTION_PREDICTIVE_BACK_MORE_PANEL) {
                "PREDICTIVE_BACK_MORE_PANEL"
            } else {
                "PREDICTIVE_BACK_ZOOM"
            },
        )
        injectCancel()
    }

    private fun sendBroadcast(action: String, buildExtras: (Intent) -> Unit = {}) {
        try {
            // 不指定包名：该广播为隐式广播，仅 system_server 内注册了该 action 的
            // 动态接收器会收到；硬编码 "android" 在个别版本上会被包过滤丢弃。
            //
            // 必须开启 setShareIdentityEnabled：Android 14 起跨进程广播默认不携带发起方 uid，
            // 接收侧读到 -1，身份校验会将其判成陌生来源并丢弃。
            val options =
                android.app.BroadcastOptions.makeBasic()
                    .setShareIdentityEnabled(true)
                    .toBundle()
            val intent = Intent(action).apply(buildExtras)
            context.sendBroadcast(intent, null, options)
            ModuleLog.debug(ModuleLog.TAG) {
                "PREDICTIVE_BACK_BROADCAST_SENT_" + action.substringAfterLast('.')
            }
        } catch (caught: RuntimeException) {
            ModuleLog.warn("PREDICTIVE_BACK_BROADCAST_FAILED", caught)
        }
    }

    /**
     * 直接把一次 `ACTION_CANCEL` 交给控制器。
     *
     * 否则用户松手时控制器仍会按「手势完成」提交返回；注入取消后控制器走
     * 取消分支，预览动画收回，返回不会发生。
     */
    private fun injectCancel() {
        val target = controller ?: return
        val method = motionMethod ?: return
        injecting = true
        try {
            method.invoke(target, swipe.lastX, swipe.lastY, ACTION_CANCEL, lastIndex, lastDisplay)
            ModuleLog.debug(ModuleLog.TAG) { "PREDICTIVE_BACK_CANCEL_INJECTED" }
        } catch (caught: ReflectiveOperationException) {
            ModuleLog.warn("PREDICTIVE_BACK_CANCEL_FAILED", caught)
        } catch (caught: RuntimeException) {
            ModuleLog.warn("PREDICTIVE_BACK_CANCEL_FAILED", caught)
        } finally {
            injecting = false
        }
    }

    /** 返回箭头倾斜：拦 BackPanel#onDraw，按当前方向重绘箭头；失败退回原绘制。 */
    private fun installArrowTilt(classLoader: ClassLoader) {
        val panel = PredictiveBackArrowTilt.panelClass(classLoader)
        if (panel == null) {
            ModuleLog.warn("PREDICTIVE_BACK_TILT_NO_PANEL", null)
            return
        }
        val method =
            runCatching {
                panel.getDeclaredMethod("onDraw", Canvas::class.java).apply { isAccessible = true }
            }.getOrNull() ?: run {
                ModuleLog.warn("PREDICTIVE_BACK_TILT_NO_ON_DRAW", null)
                return
            }
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.systemui.back_panel.tilt")
            .intercept { hookCall ->
                val view = hookCall.thisObject as? View
                val canvas = hookCall.getArg(0) as? Canvas
                // 只要模块返回手势链路生效即接管绘制：倾斜为 0（纯横滑、尚未超过死区，
                // 或方向提示关闭）时也须将箭头方向修正为指向屏幕内，否则左缘仍按原厂朝外。
                if (view == null || canvas == null ||
                    !configuration.snapshot.predictiveBackSwipeActive
                ) {
                    hookCall.proceed()
                } else if (PredictiveBackArrowTilt.drawTilted(view, canvas)) {
                    null
                } else {
                    hookCall.proceed()
                }
            }
        ModuleLog.info("PREDICTIVE_BACK_TILT_INSTALLED")

        // ColorOS 的侧滑预览为自绘视图（窗口名 ColorSideGestureLeft/Right），
        // 不是 AOSP 的 BackPanel；两条均挂载，命中哪条使用哪条。
        val vendor = PredictiveBackArrowTilt.vendorClass(classLoader)
        if (vendor == null) {
            ModuleLog.warn("PREDICTIVE_BACK_TILT_NO_VENDOR_VIEW", null)
            return
        }
        val vendorDraw =
            runCatching {
                vendor.getDeclaredMethod("onDraw", Canvas::class.java).apply { isAccessible = true }
            }.getOrNull() ?: run {
                ModuleLog.warn("PREDICTIVE_BACK_TILT_VENDOR_NO_ON_DRAW", null)
                return
            }
        module
            .hook(vendorDraw)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.systemui.side_gesture.tilt")
            .intercept { hookCall ->
                if (vendorHit.compareAndSet(false, true)) {
                    ModuleLog.debug(ModuleLog.TAG) { "PREDICTIVE_BACK_TILT_VENDOR_HIT" }
                }
                val view = hookCall.thisObject as? View
                val canvas = hookCall.getArg(0) as? Canvas
                if (view == null || canvas == null ||
                    !configuration.snapshot.predictiveBackSwipeActive
                ) {
                    hookCall.proceed()
                } else if (PredictiveBackArrowTilt.drawVendorTilted(view, canvas)) {
                    null
                } else {
                    hookCall.proceed()
                }
            }
        ModuleLog.info("PREDICTIVE_BACK_TILT_VENDOR_INSTALLED")
    }

    /** 竖向位移超过死区后按比例倾斜到 45°：上滑朝左上，下拉朝左下。 */
    private fun updateArrowTilt(delta: Float) {
        if (!configuration.snapshot.predictiveBackTiltEffective) {
            PredictiveBackArrowTilt.set(0f)
            return
        }
        if (delta == 0f) return
        val up = delta < 0f
        // 死区 + 爬升：小位移完全不倾斜，越过死区后逐步增至 45°。
        // 上滑行程损耗更多，死区与爬升均单独放宽。
        val dead = (if (up) TILT_UP_DEAD_DP else TILT_DOWN_DEAD_DP) * density
        val span = (if (up) TILT_UP_FULL_DP else TILT_DOWN_FULL_DP) * density
        val magnitude = kotlin.math.abs(delta)
        val progress = ((magnitude - dead) / span).coerceIn(0f, 1f)
        val next = (if (up) 1f else -1f) * 45f * progress
        if (kotlin.math.abs(next - PredictiveBackArrowTilt.target()) >= 1f) {
            PredictiveBackArrowTilt.set(next)
            if (VerboseLog.enabled) {
                ModuleLog.debug(ModuleLog.TAG) {
                    "PREDICTIVE_BACK_TILT_deg" + next.toInt() + "_dy" + delta.toInt()
                }
            }
        }
    }

    private fun resetGesture() {
        fired = false
        tiltOnly = false
        swipe.reset()
        PredictiveBackArrowTilt.reset()
    }

    /**
     * 当前前台是否为系统桌面。
     *
     * 桌面没有返回目标，但「桌面支持」开启时仍需让 SystemUI 接受边缘手势以显示原生
     * 侧滑预览；此时 SystemUI 的侧滑动作钩子不得重复执行动作，因此按桌面前台切换为
     * 仅方向提示模式（仅驱动箭头倾斜，动作与取消交由 system_server 监视器）。
     * 查询使用 SystemUI 现成的 ActivityManagerWrapper；取不到时按非桌面处理，保持应用内行为。
     */
    private fun isLauncherForeground(): Boolean =
        runCatching {
            val wrapperClass =
                Class.forName(
                    "com.android.systemui.shared.system.ActivityManagerWrapper",
                    false,
                    context.classLoader,
                )
            val instance = wrapperClass.getMethod("getInstance").invoke(null) ?: return@runCatching false
            val task =
                wrapperClass.getMethod("getRunningTask").invoke(instance)
                    as? android.app.ActivityManager.RunningTaskInfo ?: return@runCatching false
            val packageName = task.topActivity?.packageName ?: task.baseActivity?.packageName
            packageName in LAUNCHER_PACKAGES
        }.getOrDefault(false)

    private companion object {
        const val CONTROLLER_CLASS = "com.android.wm.shell.back.BackAnimationController"

        /** 桌面包名：与 system_server 侧桌面判定保持一致。 */
        val LAUNCHER_PACKAGES = KnownPackages.LAUNCHERS_COLOROS3

        /** 倾斜死区（dp）：小于该值完全不倾斜，避免轻微抖动导致箭头偏斜。 */
        const val TILT_UP_DEAD_DP = 5f
        const val TILT_DOWN_DEAD_DP = 12f

        /** 从死区边缘走到满 45° 需要的额外行程（dp）。 */
        const val TILT_UP_FULL_DP = 16f
        const val TILT_DOWN_FULL_DP = 30f

        const val ACTION_DOWN = 0
        const val ACTION_UP = 1
        const val ACTION_MOVE = 2
        const val ACTION_CANCEL = 3
    }
}

/**
 * 返回手势箭头的方向提示：侧滑拉出后手指向上/向下移动，箭头绕自身旋转至 ±45°。
 *
 * 原厂箭头只有「朝左」（或右边缘的右向）一个方向。模块的返回手势本身就用上滑/下拉
 * 作为动作入口，但界面无任何反馈。此处仅修改绘制，不改手势与判定：
 * [PredictiveBackSwipeHook] 在跟踪到足够竖向位移时写入 [set]，SystemUI 的
 * `BackPanel#onDraw` 被拦截时按角度重绘（背景保持不变，仅旋转箭头路径）。
 *
 * 重绘须与原实现逐行对齐：仅复制绘制，不修改动画与状态字段；
 * 任一步取不到字段即整体放弃并退回原绘制，保证最坏情况仅是缺少倾斜。
 */
internal object PredictiveBackArrowTilt {

    private const val BACK_PANEL = "com.android.systemui.navigationbar.gestural.BackPanel"
    private const val VENDOR_VIEW =
        "com.oplus.systemui.navigationbar.gesture.sidegesture.view.SideGestureNavView"

    /** 阴影跟随的剪切强度：1.0 对应 45°，取 0.55 以避免整块形状拉伸过度。 */
    private const val SHEAR_RATIO = 0.55f

    /** 每帧向目标角度靠拢的比例：0.28 约 6–8 帧完成，换向时视觉上连续。 */
    private const val EASE = 0.28f

    /** 目标角度：上滑取正值（箭头尖端向上），下拉取负值（尖端向下）；0 表示不接管。 */
    @Volatile
    private var targetDegrees = 0f

    /** 当前绘制角度：每帧向目标缓动，避免换向时突变。 */
    private var easedDegrees = 0f
    private val lock = Any()

    fun set(value: Float) {
        targetDegrees = value
    }

    /** 手势结束时直接归零：预览已经收起，不需要再做缓动。 */
    fun reset() {
        targetDegrees = 0f
        easedDegrees = 0f
    }

    /** 当前目标角度（写入侧用于避免重复赋值）。 */
    fun target(): Float = targetDegrees

    /** 是否还需要接管绘制（目标非零，或缓动还没走完）。 */
    fun isActive(): Boolean =
        targetDegrees != 0f || kotlin.math.abs(easedDegrees) > 0.5f

    /** 每帧推进一步缓动，返回本帧使用的角度。 */
    fun frame(): Float =
        synchronized(lock) {
            val diff = targetDegrees - easedDegrees
            easedDegrees += diff * EASE
            if (kotlin.math.abs(targetDegrees - easedDegrees) < 0.3f) easedDegrees = targetDegrees
            easedDegrees
        }

    fun panelClass(loader: ClassLoader): Class<*>? =
        runCatching { loader.loadClass(BACK_PANEL) }.getOrNull()

    /** ColorOS 自带的侧滑预览视图（窗口名 ColorSideGestureLeft/Right）。 */
    fun vendorClass(loader: ClassLoader): Class<*>? =
        runCatching { loader.loadClass(VENDOR_VIEW) }.getOrNull()

    /**
     * 按倾斜角度重绘一帧。返回 false 表示字段不全，调用方应退回原绘制。
     */
    fun drawTilted(view: View, canvas: Canvas): Boolean {
        val tilt = frame()
        if (loggedFrames.add((tilt / 5f).toInt() * 5f)) {
            ModuleLog.debug(ModuleLog.TAG) { "PREDICTIVE_BACK_TILT_FRAME_" + tilt.toInt() }
        }
        return runCatching {
            val edge = pos(view, "backgroundEdgeCornerRadius") ?: return false
            val far = pos(view, "backgroundFarCornerRadius") ?: return false
            val halfHeight = (pos(view, "backgroundHeight") ?: return false) / 2f
            val backgroundWidth = pos(view, "backgroundWidth") ?: return false
            val pivotX = pos(view, "scalePivotX") ?: return false
            val horizontal = pos(view, "horizontalTranslation") ?: return false
            val vertical = pos(view, "verticalTranslation") ?: return false
            val scale = pos(view, "scale") ?: return false
            val backgroundAlpha = pos(view, "backgroundAlpha") ?: return false
            val arrowAlpha = pos(view, "arrowAlpha") ?: return false
            val arrowLength = pos(view, "arrowLength") ?: return false
            val arrowHeight = pos(view, "arrowHeight") ?: return false
            val isLeftPanel = OemReflection.readField(view, "isLeftPanel") as? Boolean ?: return false
            if (loggedSides.add("panel" + isLeftPanel)) {
                ModuleLog.debug(ModuleLog.TAG) {
                    "PREDICTIVE_BACK_TILT_PANEL_" + (if (isLeftPanel) "left" else "right")
                }
            }
            val backgroundPaint = OemReflection.readField(view, "arrowBackgroundPaint") as? Paint ?: return false
            val arrowPaint = OemReflection.readField(view, "arrowPaint") as? Paint ?: return false
            val arrowPath = OemReflection.readField(view, "arrowPath") as? Path ?: return false

            val width = view.width
            canvas.save()
            if (!isLeftPanel) {
                canvas.scale(-1.0f, 1.0f, width / 2.0f, 0.0f)
            }
            canvas.translate(horizontal, vertical + (view.height * 0.5f))
            canvas.scale(scale, scale, pivotX, 0.0f)

            val rect = RectF(0.0f, -halfHeight, backgroundWidth, halfHeight)
            val background = Path()
            background.addRoundRect(
                rect,
                floatArrayOf(edge, edge, far, far, far, far, edge, edge),
                Path.Direction.CW,
            )
            backgroundPaint.alpha = (backgroundAlpha * 255.0f).toInt()
            canvas.drawPath(background, backgroundPaint)

            canvas.translate((backgroundWidth - arrowLength) / 2.0f, 0.0f)
            // 箭头路径本身朝左；两侧都统一镜像一次，保证「左缘朝右、右缘朝左」都指向屏幕内：
            // 左面板只经过内层镜像 -> 朝右；右面板外层已镜像一次，再经内层镜像抵消 -> 朝左。
            canvas.scale(-1.0f, 1.0f, 0.0f, 0.0f)
            canvas.translate(-arrowLength, 0.0f)
            // 旋转作用在镜像前的坐标上，水平镜像不改变纵向，因此 tilt 正负仍对应上/下。
            canvas.rotate(tilt, arrowLength / 2.0f, 0.0f)

            arrowPath.reset()
            arrowPath.moveTo(arrowLength, -arrowHeight)
            arrowPath.lineTo(0.0f, 0.0f)
            arrowPath.lineTo(arrowLength, arrowHeight)
            arrowPath.moveTo(arrowLength, -arrowHeight)
            arrowPaint.alpha = (min(arrowAlpha, backgroundAlpha) * 255.0f).toInt()
            canvas.drawPath(arrowPath, arrowPaint)
            canvas.restore()

            // 宿主原方法在此结束一次延迟统计；省略仅少一条性能数据，不影响画面。
            if (OemReflection.readField(view, "trackingBackArrowLatency") == true) {
                val tracker = OemReflection.readField(view, "latencyTracker")
                if (tracker != null) {
                    runCatching {
                        tracker.javaClass
                            .getMethod("onActionEnd", Int::class.javaPrimitiveType)
                            .apply { isAccessible = true }
                            .invoke(tracker, 15)
                    }
                }
                // 原实现绘制完成后清除标志；不清除则倾斜期间每帧重复上报一次。
                OemReflection.writeField(view, "trackingBackArrowLatency", false)
            }
            true
        }.getOrElse {
            ModuleLog.debug(ModuleLog.TAG) { "PREDICTIVE_BACK_TILT_DRAW_FAILED " + it }
            false
        }
    }

    /**
     * ColorOS 侧滑预览的重绘：底色贝塞尔 + 箭头位图，箭头按角度旋转。
     *
     * 原实现的箭头是 Bitmap 经 `getBackIconMatrix()` 落位，所以旋转要绕位图在视图里的中心，
     * 不能直接绕画布原点。左右两侧原厂视图共用同一张朝左的位图，倾斜角两侧统一取同一个
     * 符号；`position`（0=左窗口，1=右窗口）用于把箭头水平镜像到「指向屏幕内」，并且让
     * 剪切以各自屏幕边缘为锚点（左右互为镜像），不参与倾斜角符号判定（按侧取反会让左缘的
     * 上下方向反向）。
     */
    fun drawVendorTilted(view: View, canvas: Canvas): Boolean {
        val tilt = frame()
        return runCatching {
            val bezierPaint = OemReflection.readField(view, "bezierPaint") as? Paint ?: return false
            val borderPaint = OemReflection.readField(view, "borderPaint") as? Paint ?: return false
            val iconPaint = OemReflection.readField(view, "iconPaint") as? Paint ?: return false
            val calculator = OemReflection.callNoArg(view, "getBezierCalculator") ?: return false
            val path = OemReflection.callNoArg(calculator, "getPath") as? Path ?: return false
            val position = OemReflection.readField(view, "position") as? Int ?: return false

            canvas.save()
            // 阴影跟随：按方向对整块预览做纵向剪切（非旋转）；剪切须以各自的
            // 屏幕边缘为锚点，且左右互为镜像：
            //   左缘（position=0，局部 x=0 即屏幕边缘）：y' = y + shear * x
            //   右缘（position=1，局部 x=width 即屏幕边缘）：y' = y + shear * (width - x)
            // 两侧若均使用 y' = y + shear * x：右缘整块会被平移 shear*width，且左右箭头的
            // 斜切方向不互为镜像，倾斜时两侧箭头外观不一致。按边缘锚定后，
            // 左右画布变换关于视图中线互为镜像，箭头仅保留指向屏幕内的水平朝向差异。
            val shear = (tilt / 45f) * SHEAR_RATIO
            if (shear != 0f) {
                val lean = android.graphics.Matrix()
                if (position == 0) {
                    lean.setSkew(0f, shear)
                } else {
                    lean.setSkew(0f, -shear)
                    lean.postTranslate(0f, shear * view.width.toFloat())
                }
                canvas.concat(lean)
            }
            canvas.drawPath(path, bezierPaint)
            canvas.drawPath(path, borderPaint)

            val state = OemReflection.readField(view, "gestureState") as? Int ?: -1
            val icon = OemReflection.readField(view, "backIcon") as? android.graphics.Bitmap
            var mirrored = false
            if ((state == 1 || state == 2) && icon != null && !icon.isRecycled) {
                val matrix = OemReflection.callNoArg(calculator, "getBackIconMatrix")
                    as? android.graphics.Matrix ?: return false
                val bounds = android.graphics.RectF(0f, 0f, icon.width.toFloat(), icon.height.toFloat())
                matrix.mapRect(bounds)
                // 原厂位图（navbar_side_gesture_back，已从 SystemUI.apk 解码核对）本地朝左。
                // SideGestureViewManager 字节码：navLeftView position=0 放在 x=0（左缘），
                // navRightView position=1 放在 x=screenWidth-width（右缘）。原厂 LTR 下矩阵不旋转，
                // 两侧均绘制朝左：右缘朝内（正常），左缘朝外（缺陷）。此处统一强制指向屏幕内：
                // 左缘（0）朝右，右缘（1）朝左。RTL 下矩阵 preRotate(180°) 把本地朝左映射成朝右，
                // 因此通过矩阵映射本地箭头向量 (-1,0) 判断当前屏幕朝向，而非硬编码。
                val baseDirection = floatArrayOf(-1f, 0f)
                matrix.mapVectors(baseDirection)
                val basePointsRight = baseDirection[0] > 0f
                val wantRight = position == 0
                val mirror = basePointsRight != wantRight
                mirrored = mirror
                if (loggedSides.add("vendor" + position)) {
                    ModuleLog.debug(ModuleLog.TAG) {
                        "PREDICTIVE_BACK_TILT_VENDOR_SIDE_p" + position +
                            "_ld" + view.layoutDirection +
                            "_baseRight" + basePointsRight +
                            "_mirror" + mirror
                    }
                }
                // 先调用 scale 再 rotate：Canvas 预连接顺序等价于位图先旋转再水平镜像。
                // 水平镜像仅翻转 x，不改变纵向；纵向倾斜符号取决于旋转前（基准）的朝向：
                // 朝右的箭头须用 -tilt（顺时针会使上滑变为向下），朝左的箭头直接使用 tilt。
                if (mirror) {
                    canvas.scale(-1f, 1f, bounds.centerX(), bounds.centerY())
                }
                val rotation = if (basePointsRight) -tilt else tilt
                canvas.rotate(rotation, bounds.centerX(), bounds.centerY())
                canvas.drawBitmap(icon, matrix, iconPaint)
            }
            canvas.restore()
            if (loggedFrames.add((tilt / 5f).toInt() * 5f + 1000f + position * 100f)) {
                ModuleLog.debug(ModuleLog.TAG) {
                    "PREDICTIVE_BACK_TILT_VENDOR_" + tilt.toInt() + "_p" + position +
                        (if (mirrored) "_m" else "_n")
                }
            }
            true
        }.getOrElse {
            ModuleLog.debug(ModuleLog.TAG) { "PREDICTIVE_BACK_TILT_VENDOR_FAILED " + it }
            false
        }
    }

    /** 每档角度只打一行，避免手势期间刷屏。 */
    private val loggedFrames = java.util.concurrent.ConcurrentHashMap.newKeySet<Float>()

    /** 每个面板/左右窗口只打一行侧别日志，确认 position 与镜像映射。 */
    private val loggedSides = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private fun pos(view: View, name: String): Float? {
        val animated = OemReflection.readField(view, name) ?: return null
        return OemReflection.callNoArg(animated, "getPos") as? Float
    }
}

/**
 * 角区“抢流”监听者：用 InputMonitor 替代 SystemUI SPY 窗口方案。
 *
 * SPY 窗口方案在底角放置两个 294×294 的可触摸窗口，通过 `pilferPointers` 抢流；
 * 这些窗口会覆盖应用底部按钮（语音、加号），且 `INPUT_FEATURE_SPY` 在 ColorOS 上
 * 无法做到“只旁听不消费”，点按会被窗口接收。
 *
 * InputMonitor 不需要窗口：接收所有触摸的副本且不消费事件，点击照常落到应用；
 * 仅在位移超过 [PILFER_SLOP_DP]（确认为滑动）时调用 `pilferPointers` 夺取事件流，
 * 从而保留“滑动不穿透到下层应用”的能力。
 *
 * 需要 `android.permission.MONITOR_INPUT`（SystemUI 已授予）。
 */
internal class CornerInputPilferMonitor(private val configuration: ProcessConfiguration) {
    private val environmentState = ModuleEnvironmentState(configuration) { code, exception ->
        ModuleLog.warn(code, exception)
    }

    @Volatile private var settings = ModuleSettingsSnapshot(enabled = false)
    private var gate: CornerGestureGate? = null
    private var foregroundPackageCache: String? = null
    private var foregroundPackageReadAt = 0L
    private var monitor: Any? = null
    private var pilferMethod: java.lang.reflect.Method? = null
    private var receiver: InputEventReceiver? = null
    private var thread: HandlerThread? = null

    private var downX = 0f
    private var downY = 0f
    private var tracking = false
    private var pilfered = false
    /** 这一条流从哪一侧角区起手；方向判定用它。 */
    private var side: CornerSide? = null

    /** start() 传入的 SystemUI Context：取它对的实际显示参数（不能用 Resources.getSystem()）。 */
    private var appContext: Context? = null
    private var lastSkipLogAt = 0L
    /** 本条手势的显示参数，DOWN 时取一次。 */
    private var gestureMetrics: DisplayMetrics? = null

    /** 环境监视器重试投递用：start 要求主线程，handle 运行在监视线程。 */
    private val mainHandler = Handler(Looper.getMainLooper())
    private var lastEnvRetryAt = 0L

    fun start(context: Context) {
        appContext = context.applicationContext ?: context
        environmentState.start(context)
        // 设置变更即更换快照：关闭「启用交互」必须**立即**停止抢流。
        // 若仅在 environmentState 变化（锁屏/横竖屏/游戏模式）时刷新，开关将失效：
        // 哨兵仍持有旧快照并继续拦截底角触摸。
        settings = configuration.snapshot
        configuration.observe { next -> settings = next }
        gate =
            CornerGestureGate(
                configuration = configuration,
                environment = environmentState,
                foregroundPackage = { foregroundPackage() },
                keyboardVisible = { ImeWindowVisibility.isVisible(appContext) },
            )

        val global =
            runCatching {
                Class.forName("android.hardware.input.InputManagerGlobal")
                    .getMethod("getInstance")
                    .invoke(null)
            }.getOrNull() ?: throw IllegalStateException("InputManagerGlobal unavailable")

        val errors = StringBuilder()
        fun trace(label: String, t: Throwable?) { errors.append(label).append("=").append(t?.toString()?.take(120)).append("; ") }
        // API 37 上 InputManagerGlobal 只有 monitorGestureInput(String, int)。
        val two = runCatching {
            global.javaClass
                .getMethod("monitorGestureInput", String::class.java, Int::class.javaPrimitiveType)
                .invoke(global, MONITOR_NAME, Display.DEFAULT_DISPLAY)
        }.onFailure { trace("two", it) }.getOrNull()
        val one = two ?: runCatching {
            global.javaClass
                .getMethod("monitorInput", String::class.java)
                .invoke(global, MONITOR_NAME)
        }.onFailure { trace("one", it) }.getOrNull()
        val created = one ?: throw IllegalStateException("monitorInput failed: " + errors + " methods=" +
            runCatching { global.javaClass.declaredMethods.filter { it.name.contains("monitor") }.joinToString { it.name + "/" + it.parameterTypes.size } }.getOrDefault("?"))

        monitor = created
        val channel =
            created.javaClass.getMethod("getInputChannel").invoke(created) as InputChannel
        pilferMethod = created.javaClass.getMethod("pilferPointers").apply { isAccessible = true }

        val looperThread = HandlerThread("Free-corner-monitor").also { it.start() }
        thread = looperThread
        receiver =
            object : InputEventReceiver(channel, looperThread.looper) {
                override fun onInputEvent(event: InputEvent) {
                    try {
                        (event as? MotionEvent)?.let(::handle)
                    } catch (caught: Throwable) {
                        ModuleLog.warn("CORNER_MONITOR_EVENT_FAILED", caught)
                    } finally {
                        finishInputEvent(event, false)
                    }
                }
            }
        ModuleLog.info("CORNER_MONITOR_STARTED")
    }

    /** SystemUI 进程取当前前台包名（带短缓存，避免每次 DOWN 都过 binder）。 */
    @Suppress("DEPRECATION")
    private fun foregroundPackage(): String? {
        val now = android.os.SystemClock.elapsedRealtime()
        if (foregroundPackageReadAt != 0L && now - foregroundPackageReadAt < FOREGROUND_CACHE_MS) {
            return foregroundPackageCache
        }
        foregroundPackageReadAt = now
        foregroundPackageCache =
            runCatching {
                appContext?.getSystemService(ActivityManager::class.java)
                    ?.getRunningTasks(1)
                    ?.firstOrNull()
                    ?.topActivity
                    ?.packageName
            }.getOrNull()
        return foregroundPackageCache
    }

    /**
     * 环境监视器瞬时失败重试：start 失败时内部已回滚 running（可重入），
     * 不重试则一次失败后永久 ENV_UNAVAILABLE。随 DOWN 触发并按间隔限频。
     */
    private fun retryEnvironmentStart() {
        val ctx = appContext ?: return
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastEnvRetryAt < ENV_RETRY_INTERVAL_MS) return
        lastEnvRetryAt = now
        mainHandler.post { runCatching { environmentState.start(ctx) } }
    }

    /** 诊断：这次 DOWN 为什么没被接管。限频，避免每次触摸刷一行。 */
    private fun skip(reason: String) {
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastSkipLogAt < SKIP_LOG_INTERVAL_MS) return
        lastSkipLogAt = now
        ModuleLog.info("CORNER_TRACK_SKIP_" + reason)
    }

    private fun handle(event: MotionEvent) {
        if (!event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN)) return
        // 每条手势仅在 DOWN 时取一次显示参数，避免 getRealMetrics 随每个 MOVE 调用。
        val metrics =
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                CornerDisplayMetrics.resolve(appContext).also { gestureMetrics = it }
            } else {
                gestureMetrics ?: CornerDisplayMetrics.resolve(appContext)
            }
        val radius = CornerTriggerRegion.radiusPx(settings.cornerTriggerRangeDp, metrics.density)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                tracking = false
                pilfered = false
                side = null
                // 关闭「启用交互」等同关闭整套手势：不再抢流，事件原样留给系统。
                if (!settings.cornerInteractionActive || event.pointerCount != 1) {
                    skip("inactive")
                    return
                }
                if (event.getToolType(0) != MotionEvent.TOOL_TYPE_FINGER) {
                    skip("tool")
                    return
                }
                val detected =
                    CornerDisplayMetrics.detectSide(
                        x = event.rawX,
                        y = event.rawY,
                        metrics = metrics,
                        triggerRangeDp = settings.cornerTriggerRangeDp,
                        leftEnabled = settings.leftCornerEnabled,
                        rightEnabled = settings.rightCornerEnabled,
                    ) ?: run {
                        skip("region")
                        return
                    }
                val currentGate = gate
                val blockReason = currentGate?.cornerBlockReason(settings)
                if (currentGate == null || blockReason != null) {
                    // 环境监视器可能启动时瞬时失败（内部已回滚、可重入）：随本次 DOWN 重试。
                    if (blockReason == "ENV_UNAVAILABLE") retryEnvironmentStart()
                    skip("env")
                    return
                }
                side = detected
                downX = event.rawX
                downY = event.rawY
                tracking = true
                ModuleLog.info(
                    "CORNER_TRACK_DOWN_" + detected.name + "_" +
                        event.rawX.toInt() + "_" + event.rawY.toInt() +
                        "_r" + radius.toInt() +
                        "_w" + metrics.widthPixels + "_h" + metrics.heightPixels,
                )
            }

            MotionEvent.ACTION_MOVE -> {
                // 手势进行中关闭「启用交互」亦须立即停止，不得再次抢流。
                if (!settings.cornerInteractionActive) {
                    tracking = false
                    pilfered = false
                    return
                }
                if (!tracking || pilfered) return
                val dx = event.rawX - downX
                val dy = event.rawY - downY
                // 纯垂直上滑属系统手势（回桌面 / 最近任务），不得抢流：
                // 判据与 CornerGestureEngine 的 VERTICAL_UPWARD_RATIO 一致。
                val activeSide = side
                if (activeSide != null) {
                    val inward = if (activeSide == CornerSide.Left) dx else -dx
                    val upward = -dy
                    if (upward > inward * VERTICAL_UPWARD_RATIO) {
                        tracking = false
                        ModuleLog.info("CORNER_PILFER_SKIP_VERTICAL")
                        return
                    }
                    // 几乎纯水平的内向拖动（视频进度条、横向滑动列表）不是角区手势，
                    // 不得抢流；仅放行这一帧，不放弃整条手势，手指转为斜向时仍会正常抢流。
                    // 该比例与 CornerGestureEngine.MIN_UPWARD_RATIO 共用，避免两处取值分叉造成穿透。
                    if (upward < inward * CornerGestureEngine.MIN_UPWARD_RATIO) {
                        skip("horizontal")
                        return
                    }
                }
                val slop = PILFER_SLOP_DP * metrics.density
                if (dx * dx + dy * dy >= slop * slop) {
                    pilfered = true
                    val monitorRef = monitor ?: return
                    runCatching { pilferMethod?.invoke(monitorRef) }
                        .onSuccess {
                            ModuleLog.info("CORNER_PILFER_OK_" + (side?.name ?: "?"))
                        }
                        .onFailure {
                            ModuleLog.warn("CORNER_MONITOR_PILFER_FAILED", it)
                        }
                }
            }

            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> {
                // 角区手势只跟踪单指：第二指落下或原手指抬起（pointer 0 换人）都立即放弃。
                // 否则 MOVE 的 rawX 取 pointer 0 坐标，换指后位移跳变，可能误抢非角区手势的流。
                tracking = false
                side = null
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                tracking = false
                pilfered = false
            }
        }
    }

    private companion object {
        const val MONITOR_NAME = "Free-corner-pilfer"

        /**
         * 位移到这个量就抢流。
         *
         * 取 3dp 时仍可能漏到下层应用：抢流需经一轮 InputDispatcher 才生效，
         * 手指较快时这几帧内应用已越过自身 touchSlop（约 8dp）开始滚动。
         * 1.5dp 将该窗口缩短一半；点按（位移极小）仍然放行。
         */
        const val PILFER_SLOP_DP = 1.5f

        /** 与 CornerGestureEngine 一致：向上位移超过向内位移这么多倍，判为系统上滑。 */
        const val VERTICAL_UPWARD_RATIO = 3f

        /** DOWN 被跳过的诊断日志限频。 */
        const val SKIP_LOG_INTERVAL_MS = 2_000L

        /** 前台包名缓存时长：排除列表判定只在 DOWN 时读取一次，不需要每帧过 binder。 */
        const val FOREGROUND_CACHE_MS = 300L

        /** 环境监视器启动失败后的重试间隔：随 DOWN 触发，限频避免持续失败时每次按下都投递。 */
        const val ENV_RETRY_INTERVAL_MS = 5_000L
    }
}

/**
 * 在 system_server 的 UAH 输入通道上拦截底角触摸。
 *
 * ColorOS 17.5.4 起，桌面侧的 OplusBaseTouchInteractionService 被移除，手势判定搬到：
 * 目标类：com.android.server.oplus.uah.util.OplusUAwareInputHelper$UahExInputEventReceiver
 * 此处仅拦截接收器的 onInputEvent(InputEvent)，不跳过内部业务方法。
 * 落点在触发区内时跳过原方法，UAH 收不到这次触摸，系统的上滑/返回就不会启动。
 */
internal class UahInputSuppressor(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
    private val environment: ModuleEnvironmentState,
) {
    // 与协调器、SystemUI 抢流监视器共用同一套角区手势闸门（环境 + 排除列表 + 键盘暂停）。
    private val gate = CornerGestureGate(configuration, environment)
    @Volatile private var suppressing = false
    private val completion = InputEventCompletionGuard { error ->
        ModuleLog.warn("UAH_INPUT_COMPLETION_FAILED_DISABLED", error)
    }

    init {
        // 登记 system_server 内共享的环境实例（含前台包名观察），供其它抑制入口复用。
        CornerGestureGate.registerSharedEnvironment(environment)
    }

    fun install(loader: ClassLoader) {
        // 底角手势输入抑制属于手势相关功能，仅支持 ColorOS 17+（ColorOS 16 未验证）。
        if (!ColorOsPlatform.isGestureFeaturesSupported) {
            ModuleLog.info("UAH_INPUT_SUPPRESSOR_SKIPPED_UNSUPPORTED_ROM")
            return
        }
        val type = runCatching { loader.loadClass(RECEIVER_CLASS) }.getOrNull()
        if (type == null) {
            ModuleLog.warn("UAH_RECEIVER_UNAVAILABLE")
            return
        }
        // 只接管 InputEventReceiver 的外层回调，避免跳过内部方法中的结算或异步转发。
        if (!android.view.InputEventReceiver::class.java.isAssignableFrom(type)) {
            ModuleLog.warn("UAH_RECEIVER_TYPE_UNSUPPORTED")
            return
        }
        val method = runCatching {
            type.getDeclaredMethod("onInputEvent", android.view.InputEvent::class.java)
                .apply { isAccessible = true }
        }.getOrNull()
        if (method == null || method.returnType != Void.TYPE) {
            ModuleLog.warn("UAH_CALLBACK_UNAVAILABLE")
            return
        }
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.system.uah_input")
            .intercept { hookCall ->
                val event = hookCall.args.firstNotNullOfOrNull { it as? MotionEvent }
                    ?: return@intercept hookCall.proceed()
                val receiver = hookCall.thisObject as? android.view.InputEventReceiver
                    ?: return@intercept hookCall.proceed()
                val settings = configuration.snapshot
                if (completion.disabled || !settings.cornerInteractionActive) {
                    suppressing = false
                    return@intercept hookCall.proceed()
                }
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    if (!gate.isAllowed(settings)) {
                        suppressing = false
                        return@intercept hookCall.proceed()
                    }
                } else if (!environment.isGestureAllowed()) {
                    suppressing = false
                    return@intercept hookCall.proceed()
                }
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    suppressing = insideTrigger(event)
                    if (suppressing && VerboseLog.enabled) ModuleLog.info("UAH_SUPPRESS_DOWN")
                }
                val holding = suppressing
                if (event.actionMasked == MotionEvent.ACTION_UP ||
                    event.actionMasked == MotionEvent.ACTION_CANCEL
                ) {
                    suppressing = false
                }
                if (!holding) return@intercept hookCall.proceed()
                // 只有成功结算才能跳过系统回调；失败时禁用本接管路径并交还原始事件。
                if (completion.tryFinish { receiver.finishInputEvent(event, true) }) {
                    null
                } else {
                    suppressing = false
                    hookCall.proceed()
                }
            }
        ModuleLog.info("UAH_INPUT_HOOK_INSTALLED_onInputEvent")
    }

    private fun insideTrigger(event: MotionEvent): Boolean {
        if (!event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN)) return false
        if (event.pointerCount != 1) return false
        if (event.getToolType(0) != MotionEvent.TOOL_TYPE_FINGER) return false
        val settings = configuration.snapshot
        // 「启用交互」关闭时不再拦截角区触摸，直接放行至下层。
        if (!settings.cornerInteractionActive) return false
        val metrics = CornerDisplayMetrics.resolve()
        return CornerDisplayMetrics.detectSide(
            x = event.rawX,
            y = event.rawY,
            metrics = metrics,
            triggerRangeDp = settings.cornerTriggerRangeDp,
            leftEnabled = settings.leftCornerEnabled,
            rightEnabled = settings.rightCornerEnabled,
        ) != null
    }

    private companion object {
        const val RECEIVER_CLASS =
            "com.android.server.oplus.uah.util.OplusUAwareInputHelper\$UahExInputEventReceiver"
    }
}

/** 结算失败后停止接管，后续事件由系统接收器处理，避免持续积压输入。 */
internal class InputEventCompletionGuard(private val onFailure: (Throwable) -> Unit) {
    @Volatile var disabled: Boolean = false
        private set

    fun tryFinish(finish: () -> Unit): Boolean {
        if (disabled) return false
        return try {
            finish()
            true
        } catch (error: RuntimeException) {
            disable(error)
        } catch (error: LinkageError) {
            disable(error)
        }
    }

    private fun disable(error: Throwable): Boolean {
        disabled = true
        onFailure(error)
        return false
    }
}

/**
 * 内容拖拽：解除内容传送门的长按拖拽准入限制。
 *
 * 由「系统相关 → 内容拖拽」的应用名单控制（**默认关闭**）：仅名单内的包被改写，
 * 其余应用保持原厂规则。全局补充白名单会随 provider 数放大 binder 载荷，部分机型/应用
 * 在 bind 阶段直接崩溃，因此按应用生效。
 *
 * 反编译结论（oplus-services.jar / oplus-framework.jar）：
 *   应用进程 bind 时 OplusViewDragSystemServer#preBindApplication 向
 *   OplusViewDragRusHelper#getPackageDragConfig(pkg) 取配置，取到 null 就直接 return，
 *   应用侧的 OplusViewDragManager#init 也随之提前结束 —— 长按拖拽于是完全不接管。
 *   配置来自 /system_ext/oplus/sys_view_drag_list.xml（可被 /data 下的 RUS 版本覆盖）：
 *     包名 → Activity（窗口标题 contains 匹配）→ 具体 View 类名（getSimpleName() 精确相等）
 *
 * 做法：给每个包补一份通用配置。
 *   · 通用条目的 activityName 用包名 —— findViewDragList 用 windowTitle.contains(name)，
 *     窗口标题形如「包名/Activity」，包名必然命中，等于对所有页面生效；
 *   · ViewDragInfo 只填 viewName + type，其余字段为空时 isEntryNameMatch / isParentMatch /
 *     isExtraInfoMatch 都直接返回 true，不需要额外条件；
 *   · 原厂已登记的应用：将 web 控件追加进其每个 Activity 的控件列表。原厂规则「命中第一条即返回」，
 *     仅追加在末尾无法覆盖「原厂已为该 Activity 登记、但未写 WebView」的页面（浏览器即属此类）；
 *   · 系统按 getSimpleName() 精确匹配，因此名单只能覆盖已知类名。名单**必须保持精简**：
 *     条目随 ApplicationInfo 进入 binder，并按 provider 数放大；堆入长尾类名会使应用
 *     在发布 ContentProvider 时超过 1MB 而 abort（见 CORE_VIEWS 注释）。
 *
 * 两道硬限制（均为应用进程内判定，system_server 无法更改）：
 *   · Compose / 自绘渲染的页面没有标准控件，按类名无法匹配，取不到内容；
 *   · 图片必须能从 ImageView 的 drawable 取到，取不到会被静默丢弃。
 *
 * 只改「能不能拖」，不参与「拖给谁」：投递目标仍由系统自己的规则决定。
 * 游戏模式下不补配置；横屏不做限制。
 */
internal class DragUnlockHookInstaller(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
    private val environment: ModuleEnvironmentState,
) {
    private var packageClass: Class<*>? = null
    private var activityClass: Class<*>? = null
    private var viewClass: Class<*>? = null
    private var genericViews: List<Any> = emptyList()
    private var webViews: List<Any> = emptyList()

    fun install(classLoader: ClassLoader) {
        val helper = runCatching { classLoader.loadClass(HELPER_CLASS) }.getOrNull()
        if (helper == null) {
            ModuleLog.warn("DRAG_UNLOCK_NO_HELPER")
            return
        }
        packageClass = loadClass(classLoader, PACKAGE_CLASS)
        activityClass = loadClass(classLoader, ACTIVITY_CLASS)
        viewClass = loadClass(classLoader, VIEW_CLASS)
        if (packageClass == null || activityClass == null || viewClass == null) {
            ModuleLog.warn("DRAG_UNLOCK_NO_BEAN")
            return
        }
        genericViews = buildGenericViews(CORE_VIEWS)
        // 原厂条目里补充的即此类配置：网页控件（浏览器文章页缺的正是它）。
        webViews = buildGenericViews(APPEND_VIEWS)
        if (genericViews.isEmpty()) {
            ModuleLog.warn("DRAG_UNLOCK_NO_VIEW")
            return
        }
        val installed = hookConfigProvider(helper) + hookRawXmlProvider(helper)
        if (installed == 0) {
            ModuleLog.warn("DRAG_UNLOCK_NO_METHOD")
        } else {
            // hook 注入成功：纳入安装汇总（诊断模式开启时亦逐条记录），
            // 不直接写 LSPosed 日志。
            ModuleLog.install("DRAG_UNLOCK_INSTALLED_" + installed)
        }
    }

    /** 配置读取入口：未登记的包补一份通用白名单。 */
    private fun hookConfigProvider(helper: Class<*>): Int {
        val method = OemReflection.findMethod(helper, "getPackageDragConfig", String::class.java) ?: return 0
        return runCatching {
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.freedrag.config")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    if (!configuration.snapshot.dragUnlockActive) return@intercept proceeded
                    // 游戏模式下不补充配置：游戏内的长按优先级更高；横屏不计入。
                    if (environment.inGameMode) return@intercept proceeded
                    val packageName = hookCall.getArg(0) as? String
                    if (!isRewritable(packageName)) return@intercept proceeded
                    // 仅为用户选中的应用补充配置：全局补充会随 provider 数放大 binder 载荷，
                    // 部分机型/应用在 bind 阶段直接崩溃，逐个排查代价过高。
                    if (!isSelected(packageName)) return@intercept proceeded
                    runCatching { withGenericEntry(packageName as String, proceeded) }
                        .getOrElse { exception ->
                            // 逐次调用的诊断，只在诊断模式开启时输出，避免刷屏。
                            ModuleLog.debug(TAG, exception) { "DRAG_UNLOCK_BUILD_FAILED" }
                            proceeded
                        }
                }
            1
        }.getOrElse { exception ->
            ModuleLog.warn("DRAG_UNLOCK_CONFIG_HOOK_FAILED", exception)
            0
        }
    }

    /**
     * 原始 XML：只负责让应用侧的 init 不要提前 return。
     *
     * 系统仅在取得原始 XML 时才初始化拖拽阴影尺寸（OplusViewDragShadowBuilder.init），
     * 否则阴影静态尺寸为 0。内容与补充的通用条目保持一致，避免两套口径。
     */
    private fun hookRawXmlProvider(helper: Class<*>): Int {
        val method = OemReflection.findMethod(helper, "getPackageRawConfigXml", String::class.java) ?: return 0
        return runCatching {
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.freedrag.rawxml")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed() as? String
                    if (!proceeded.isNullOrEmpty()) return@intercept proceeded
                    if (!configuration.snapshot.dragUnlockActive) return@intercept proceeded
                    if (environment.inGameMode) return@intercept proceeded
                    val packageName = hookCall.getArg(0) as? String
                    if (!isRewritable(packageName)) return@intercept proceeded
                    if (!isSelected(packageName)) return@intercept proceeded
                    buildGenericXml(packageName as String)
                }
            1
        }.getOrElse { exception ->
            ModuleLog.warn("DRAG_UNLOCK_RAWXML_HOOK_FAILED", exception)
            0
        }
    }

    private fun isRewritable(packageName: String?): Boolean =
        !packageName.isNullOrEmpty() && packageName !in EXCLUDED_PACKAGES

    /** 名单里的应用才生效；名单为空时 dragUnlockActive 已经为假，这里只做二次确认。 */
    private fun isSelected(packageName: String?): Boolean =
        packageName != null && configuration.snapshot.dragUnlockPackages.contains(packageName)

    /**
     * 在原有白名单末尾追加通用条目。
     *
     * 应用侧 findViewDragList 命中第一条即返回；追加在末尾等价于「原厂精确规则优先，
     * 未覆盖的页面才走通用规则」，不影响已按控件调优的应用。
     */
    private fun withGenericEntry(packageName: String, original: Any?): Any? {
        val packageType = packageClass ?: return original
        val activityType = activityClass ?: return original

        val merged = packageType.getDeclaredConstructor().newInstance()
        packageType.getMethod("setPackageName", String::class.java).invoke(merged, packageName)

        val originalWhite =
            original?.let {
                runCatching { it.javaClass.getMethod("getWhiteList").invoke(it) as? List<*> }
                    .getOrNull()
            }
        // 原厂已将该包登记得较为完整（大型应用常有 30 多个 Activity）时不再追加：
        // 追加操作为「每个 Activity 补一份 web 控件 + 末尾再挂一份通用条目」，条目数随
        // Activity 数线性膨胀，而 bind 载荷随 ApplicationInfo 一同下发。载荷达到 MB 级时
        // 应用会在 bindApplication 阶段反复被杀（error during bind）。
        // 这类大包的原厂规则本身已足够，追加收益远小于风险。
        if (originalWhite != null && originalWhite.size > MAX_APPEND_ACTIVITIES) {
            if (VerboseLog.enabled) {
                ModuleLog.debug(TAG) {
                    "DRAG_UNLOCK_SKIP_LARGE_" + packageName + "_base" + originalWhite.size
                }
            }
            return original
        }
        val whiteList = ArrayList<Any?>()
        if (originalWhite != null) {
            // 原厂条目先行克隆再补 web 控件：findViewDragList 命中第一条即返回；
            // 仅靠末尾通用条目无法覆盖「原厂已登记但未写 WebView」的页面
            // （浏览器为典型场景：文章页的 WebView 被原厂 Activity 规则挡住）。
            for (entry in originalWhite) whiteList.add(withWebViews(entry, activityType))
        }
        whiteList.add(buildGenericActivity(packageName, activityType))
        packageType.getMethod("setWhiteList", List::class.java).invoke(merged, whiteList)

        if (original != null) {
            runCatching {
                val black = original.javaClass.getMethod("getBlackList").invoke(original) as? List<*>
                if (black != null) {
                    packageType.getMethod("setBlackList", List::class.java)
                        .invoke(merged, ArrayList<Any?>(black))
                }
                val global = original.javaClass.getMethod("getConfigDragInfo").invoke(original)
                if (global != null) {
                    packageType.getMethod("setConfigDragInfo", global.javaClass)
                        .invoke(merged, global)
                }
            }
        }
        if (VerboseLog.enabled) {
            ModuleLog.debug(TAG) {
                "DRAG_UNLOCK_CONFIG_" + packageName + "_base" + (originalWhite?.size ?: 0) +
                    "_generic" + genericViews.size +
                    "_entries" + (whiteList.size + (originalWhite?.size ?: 0) * webViews.size)
            }
        }
        return merged
    }

    /**
     * 克隆原厂的 Activity 条目，并在其控件列表末尾补上 web 控件。
     *
     * 只补 web 这一类：原厂条目的属性（parent / brother / type / source）保持原样，
     * 追加项排在最后，已有规则优先级不变，只覆盖它没登记的网页控件。
     */
    private fun withWebViews(entry: Any?, activityType: Class<*>): Any? {
        if (entry == null) return null
        val existing =
            runCatching { entry.javaClass.getMethod("getViewDragInfoList").invoke(entry) as? List<*> }
                .getOrNull() ?: return entry
        val merged = ArrayList<Any?>(existing)
        merged.addAll(webViews)
        val clone = runCatching {
            activityType.getDeclaredConstructor().newInstance().also { copy ->
                val name = entry.javaClass.getMethod("getActivityName").invoke(entry) as? String
                activityType.getMethod("setActivityName", String::class.java).invoke(copy, name)
                activityType.getMethod("setViewDragInfoList", List::class.java).invoke(copy, merged)
            }
        }.getOrNull() ?: return entry
        return clone
    }

    private fun buildGenericActivity(packageName: String, activityType: Class<*>): Any {
        val activity = activityType.getDeclaredConstructor().newInstance()
        // 使用包名而非空串：应用侧判断 activityName 是否出现在窗口标题中（WindowManager 标题
        // 形如 "包名/Activity"），包名必然命中，且非空字符串不会在解析/传参时退化为 null。
        // 不可写空串：配置经 XML 重解析时空属性会被解析为 null，
        // findViewDragList 中 title.contains(null) 直接抛 NPE，应用在触摸时崩溃。
        activityType.getMethod("setActivityName", String::class.java).invoke(activity, packageName)
        activityType.getMethod("setViewDragInfoList", List::class.java)
            .invoke(activity, ArrayList<Any?>(genericViews))
        return activity
    }

    /** 按 (类名, 类型) 批量构造 ViewDragInfo；表尽量精简，见 CORE_VIEWS 注释。 */
    private fun buildGenericViews(
        source: List<Pair<String, String>>,
    ): List<Any> {
        val viewType = viewClass ?: return emptyList()
        val constructor = runCatching { viewType.getDeclaredConstructor() }.getOrNull() ?: return emptyList()
        val nameSetter =
            runCatching { viewType.getMethod("setViewName", String::class.java) }.getOrNull()
                ?: return emptyList()
        val typeSetter =
            runCatching { viewType.getMethod("setType", String::class.java) }.getOrNull()
                ?: return emptyList()
        return source.mapNotNull { (name, type) ->
            runCatching {
                constructor.newInstance().also {
                    nameSetter.invoke(it, name)
                    typeSetter.invoke(it, type)
                }
            }.getOrNull()
        }
    }

    /**
     * 合成原始 XML：**只用来让应用侧的 init 跑起来**，不参与匹配。
     *
     * preBindApplication 中存在分界：原始 XML 长度 ≥ 0x2000 会被压缩为 gz 下发，
     * 应用侧走「解压 + 重新解析」流程，并用解析结果**覆盖**注入侧传入的配置对象；
     * 小于 0x2000 时仅作为字符串保存，配置对象是唯一匹配依据。
     *
     * 因此此处刻意不将控件表写入 XML：写入必然超过 8KB，等于把匹配交给解析器
     * （属性缺失会被解析为 null，匹配必然失效）。保持短小，以配置对象为准。
     */
    private fun buildGenericXml(packageName: String): String = buildString {
        append("<packageConfig><whiteList><package name=\"")
        append(packageName)
        append("\"><activity name=\"")
        append(packageName)
        append("\"/></package></whiteList></packageConfig>")
    }

    private fun loadClass(loader: ClassLoader, name: String): Class<*>? =
        runCatching { loader.loadClass(name) }.getOrNull()
            ?: runCatching { Class.forName(name, false, loader) }.getOrNull()

    private companion object {
        const val TAG = "DragUnlock"
        const val HELPER_CLASS = "com.android.server.viewdrag.OplusViewDragRusHelper"
        const val PACKAGE_CLASS = "android.view.viewdrag.bean.PackageDragConfigInfo"
        const val ACTIVITY_CLASS = "android.view.viewdrag.bean.ActivityDragInfo"
        const val VIEW_CLASS = "android.view.viewdrag.bean.ViewDragInfo"

        /**
         * 原厂 Activity 条目超过这个数就不再追加。
         *
         * 注入侧的追加为「每个 Activity 补一份 web 控件表 + 末尾再挂一份通用条目」，
         * 条目数随 Activity 数线性膨胀；这些条目随 ApplicationInfo 进入 binder，
         * 超过 1MB 时应用会绑定失败。登记了
         * 如此多 Activity 的包，原厂覆盖已较完整，兜底收益远小于风险。
         */
        const val MAX_APPEND_ACTIVITIES = 8

        /**
         * 不参与「内容拖拽」的包。
         *
         * 桌面与系统界面以长按承担排序/编辑操作，其图标大量由 ImageView/TextView 承载；
         * 纳入白名单会与系统自身的长按手势冲突。设置页同理，长按条目易被误触。
         */
        val EXCLUDED_PACKAGES = setOf(
            "android",
            KnownPackages.SYSTEM_UI,
            "com.android.settings",
            KnownPackages.LAUNCHER,
            KnownPackages.LAUNCHER3,
            KnownPackages.OPLUS_LAUNCHER,
        )

        /**
         * 核心控件表（类名 → 拖拽类型）。
         *
         * **不要在此堆入长尾类名。** 该表随 ApplicationInfo 进入 binder，而应用发布
         * ContentProvider 时每个 ProviderInfo 均携带一份 ApplicationInfo，条目数会被
         * 「provider 数」放大。284 条通用控件 × 多个 provider 即超过 1MB 上限，
         * 应用在 Application.onCreate 阶段直接 abort（梦幻西游的 TransactionTooLargeException
         * 即由此产生）。仅保留覆盖面最高的文本/图片/网页控件。
         */
        val CORE_VIEWS = listOf(
            "TextView" to "text",
            "AppCompatTextView" to "text",
            "ImageView" to "image",
            "AppCompatImageView" to "image",
            "WebView" to "web",
            "X5WebView" to "web",
            "SimpleDraweeView" to "image",
            "CircleImageView" to "image",
            "ReactTextView" to "text",
            "ReactImageView" to "image",
        )

        /**
         * 追加到原厂 Activity 条目里的网页控件。
         *
         * 仅补充网页一类：浏览器文章页缺少的正是它。条目数会乘以 Activity 数，
         * 因此同样保持个位数。
         */
        val APPEND_VIEWS = listOf(
            "WebView" to "web",
            "X5WebView" to "web",
            "WebViewAndroid" to "web",
            "BrowserWebViewEx" to "web",
        )
    }
}
