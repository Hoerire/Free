package io.github.hoerire.free.hook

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
import io.github.hoerire.free.logic.PredictiveBackSwipeTracker
import io.github.hoerire.free.platform.coloros.ColorOsPlatform
import java.lang.reflect.Method
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.runtime.ProcessConfiguration
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.min
import io.github.hoerire.free.runtime.OemReflection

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
