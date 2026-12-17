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

/**
 * 返回手势·侧滑：边缘内滑开始返回手势后，手指**上滑或下拉**超过设定距离执行对应动作。
 *
 * 方向即动作，具体由 [io.github.hoerire.free.config.PredictiveBackMode] 决定：
 * 默认「上滑切窗 · 下拉更多」，也可以选「上滑更多 · 下拉切窗」、只保留上滑 / 只保留下滑，
 * 或「跟随系统」（完全不改写，按原厂返回手势走）。
 *
 * 原厂行为是「松手才返回」：手势过程中只是预览，`ACTION_UP` 才真正提交返回。
 * 这里接在侧滑手势的入口 `BackAnimationController.onMotionEvent(x, y, action, index,
 * displayId)` 上，只观察、不改写任何事件——没滑够距离就松手时走的是原厂路径，行为完全不变。
 *
 * 判据是**方向 + 距离**而不是停留时长：手指在屏幕上停多久都不会触发，停住期间把手指滑回
 * 原位或直接松手都等于取消这次返回。按时间触发做不到这一点——时间一到就必须执行，
 * 想反悔已经晚了。
 *
 * 滑够距离时做两件事：
 *   1. 给 system_server 发一条广播，由它执行动作（小窗切换 / 打开面板，链路与菜单一致）；
 *   2. 立刻向控制器注入一次 `ACTION_CANCEL`，结束这次返回手势，之后松手不会再返回。
 */
@SuppressLint("PrivateApi")
internal class PredictiveBackSwipeHook(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
    private val context: Context,
) {
    /** 本次手势是否已经触发过动作：触发后到松手之间的事件全部吞掉。 */
    @Volatile private var fired = false

    /** 正在注入取消事件：让这次调用原样穿过钩子，不再被自己的逻辑改写。 */
    @Volatile private var injecting = false

    /**
     * 桌面支持下的「仅方向提示」模式：桌面动作由 system_server 监视器在越过阈值当帧执行，
     * SystemUI 侧只跟踪手指方向驱动箭头倾斜，不发送动作广播、不注入取消（原生预览交给系统）。
     */
    private var tiltOnly = false

    private var controller: Any? = null
    private var motionMethod: Method? = null

    /** 竖向行程、方向与动作映射：与桌面返回手势共用同一套判定，见 [PredictiveBackSwipeTracker]。 */
    private val swipe = PredictiveBackSwipeTracker()

    private val vendorHit = java.util.concurrent.atomic.AtomicBoolean(false)

    private var lastIndex = 0
    private var lastDisplay = 0

    private val screenWidth = context.resources.displayMetrics.widthPixels.toFloat()
    private val density = context.resources.displayMetrics.density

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
        // 这里仍武装 tracker 以跟踪竖向位移驱动方向提示，但标记为仅提示，绝不触发动作。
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
     * 只认纵向位移 dy；上滑额外乘一个系数（见 PredictiveBackSwipeTracker），下拉直接用设置值。
     *
     * 为什么不能用合位移 sqrt(dx²+dy²)：onMotionEvent 的 DOWN 是在返回手势真正开始之后
     * 才输入的，那时手指已经完成内滑，downX 本身就落在内滑后的位置。于是 dx 衡量的是
     * 「内滑了多少」，不是「手指竖向运动了多少」——上滑抬手时 dx 还会一路回收
     *（实测 -149 → -115），把它算进距离只会稀释真实行程。两个方向的内滑量相同，
     * 用 dx 也不可能改善方向之间的不对称。
     *
     * 实际差异来自生理：内滑之后手腕已内旋，再上抬要先克服这个角度，同样行程体感更远。
     * 所以上滑单独给一个更小的系数。
     *
     * 不看时间：停住不动永远不会触发，滑回原位也不会；
     * 阈值每次现场取，设置页改完不用重装钩子。
     */
    private fun onMove(chain: XposedInterface.Chain) {
        val x = (chain.getArg(0) as? Number)?.toFloat() ?: return
        val y = (chain.getArg(1) as? Number)?.toFloat() ?: return
        // 诊断必须在 armed/fired 之前就挡掉，否则会把"没在跟踪的手势"也记进来。
        if (fired || !swipe.armed) return
        val snapshot = configuration.snapshot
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
        // 画面反馈：拉出后往上/往下走，返回箭头跟着倾斜到 ±45°。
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
        // 二次确认：DOWN 时若桌面判定因转场/任务快照瞬时失败而没生效，这里在真正开火前
        // 再判一次桌面前台。桌面支持生效时这里绝不触发动作、绝不注入取消：动作由
        // system_server 监视器在越过阈值当帧统一执行，这里再发一次会重复触发，注入取消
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
        // 不能拿它当侧滑动作的闸门：关掉提示后侧滑必须照常触发。
        if (!swipe.armed || fired) return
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
            // 不指定包名：这是一条隐式广播，只有 system_server 里注册了该 action 的
            // 动态接收器会收到；写死 "android" 在个别版本上会被包过滤丢掉。
            //
            // 必须开 setShareIdentityEnabled：Android 14 起跨进程广播默认不带发起方 uid，
            // 接收侧看到的是 -1，身份校验会直接把这条消息判成陌生来源丢掉。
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
     * 不这么做的话，用户松手时控制器仍会按「手势完成」提交返回；注入取消后控制器走的是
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
                // 只要模块的返回手势链路生效就接管绘制：倾斜为 0（纯横滑、尚未超过死区，
                // 或方向提示关闭）时也要把箭头方向修正为指向屏幕内，否则左缘仍按原厂朝外。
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

        // ColorOS 的侧滑预览是自绘视图（窗口名 ColorSideGestureLeft/Right），
        // 不是 AOSP 的 BackPanel；两条都挂，命中哪条用哪条。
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
        // 死区 + 爬升：小位移完全不倾斜，过了死区再逐步到 45°。
        // 上滑丢行程更多，死区与爬升都单独放宽。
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
     * 桌面没有返回目标，但「桌面支持」开启时我们仍需让 SystemUI 接受边缘手势以显示原生
     * 侧滑预览；此时 SystemUI 的侧滑动作钩子不能重复执行动作，因此按桌面前台切到
     * 仅方向提示模式（只驱动箭头倾斜，动作与取消交给 system_server 监视器）。
     * 查询走 SystemUI 现成的 ActivityManagerWrapper；取不到时按非桌面处理，保持应用内行为。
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

        /** 倾斜死区（dp）：小于它完全不倾斜，避免手一抖箭头就歪。 */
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
