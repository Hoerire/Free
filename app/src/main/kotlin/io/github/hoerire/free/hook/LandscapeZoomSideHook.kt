package io.github.hoerire.free.hook

import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import io.github.hoerire.free.config.LandscapeZoomSide
import io.github.hoerire.free.log.ModuleLog
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.runtime.OemReflection

/**
 * 小窗位置：横屏时将系统计算出的落点固定到屏幕左侧或右侧。
 *
 * 落点由 OplusFlexibleTaskLayoutPolicy 计算（calcLaunchBounds / layoutLaunchBounds /
 * layoutLaunchBoundsWhenDisplayChanged）；此处仅改写计算完成后 Rect 的横向位置，
 * 宽高、比例、动画均不变。
 *
 * 屏幕范围取策略对象自己的 mScreenWidth / mScreenHeight / mWindowBounds：
 * 候选区列表经常为空（无其它窗口时系统直接采用默认落点），据其判断横屏与边界不可靠。
 * 仅在横屏（宽 > 高）接管；「跟随系统」时整段逻辑不执行。每条提前返回路径均留一行诊断。
 */
internal class LandscapeZoomSideHook(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    private val handler = Handler(Looper.getMainLooper())
    private val reported = HashSet<String>()
    /** 密度现取：安装期缓存会在显示大小变更后漂移贴边间隙的 dp 折算。 */
    private val density: Float
        get() = android.content.res.Resources.getSystem().displayMetrics.density

    fun install(classLoader: ClassLoader) {
        val cls = runCatching { classLoader.loadClass(LAYOUT_POLICY_CLASS) }.getOrNull()
        if (cls == null) {
            ModuleLog.warn("ZOOM_SIDE_NO_CLASS", null)
            return
        }
        val methods =
            cls.declaredMethods.filter { method ->
                PLACEMENT_METHODS.contains(method.name) &&
                    method.parameterTypes.any { it == Rect::class.java }
            }
        if (methods.isEmpty()) {
            ModuleLog.warn("ZOOM_SIDE_NO_METHOD", null)
            return
        }
        methods.forEach { method ->
            runCatching {
                method.apply { isAccessible = true }
                module
                    .hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.zoom_side." + method.name + "." + method.parameterCount)
                    .intercept { hookCall ->
                        val proceeded = hookCall.proceed()
                        runCatching { apply(hookCall.thisObject, hookCall.args, method.name) }
                        proceeded
                    }
            }.onFailure { ModuleLog.warn("ZOOM_SIDE_HOOK_FAILED_" + method.name, it) }
        }
        ModuleLog.info("ZOOM_SIDE_HOOK_INSTALLED_" + methods.size)
    }

    /** 窗口显示缩放：布局尺寸 × 缩放值才是屏幕上可见宽高。取不到时按 1 处理。 */
    private fun taskScale(args: List<Any?>?): Float {
        args.orEmpty().forEach { arg ->
            if (arg == null) return@forEach
            val direct = OemReflection.callNoArg(arg, "getScale") as? Float
            if (direct != null && direct > 0.05f && direct <= 1.05f) return direct
            val wrapper = OemReflection.callNoArg(arg, "getWrapper")
            val ext = wrapper?.let { OemReflection.callNoArg(it, "getExtImpl") }
            val scale = ext?.let { OemReflection.callNoArg(it, "getScale") } as? Float
            if (scale != null && scale > 0.05f && scale <= 1.05f) return scale
        }
        return 1f
    }

    /** 将目标矩形移至选定一侧；仅在横屏且屏幕参数可用时执行。 */
    private fun apply(policy: Any?, args: List<Any?>?, methodName: String) {
        val snapshot = configuration.snapshot
        if (!snapshot.zoomLandscapeSideActive) {
            report("ZOOM_SIDE_SKIP_INACTIVE_" + snapshot.zoomLandscapeSide.storedValue)
            return
        }
        val side = snapshot.zoomLandscapeSide
        val target = args.orEmpty().firstOrNull { it is Rect } as? Rect
        if (target == null) {
            report("ZOOM_SIDE_SKIP_NO_RECT_" + methodName)
            return
        }
        if (target.width() <= 0) {
            report("ZOOM_SIDE_SKIP_EMPTY_" + methodName)
            return
        }
        val screenW = OemReflection.readField(policy, "mScreenWidth") as? Int ?: 0
        val screenH = OemReflection.readField(policy, "mScreenHeight") as? Int ?: 0
        if (screenW <= 0 || screenH <= 0) {
            report("ZOOM_SIDE_SKIP_NO_SCREEN_" + methodName)
            return
        }
        if (screenW <= screenH) {
            report("ZOOM_SIDE_SKIP_PORTRAIT_" + screenW + "x" + screenH)
            return
        }
        val windowBounds = OemReflection.readField(policy, "mWindowBounds") as? Rect
        val left = windowBounds?.left?.takeIf { it >= 0 && it < screenW } ?: 0
        val right =
            windowBounds?.right?.takeIf { it > left && it <= screenW } ?: screenW
        // 与屏幕边缘保留间隙：紧贴物理边缘时，圆角与阴影会被屏幕边缘裁切。
        val margin = (SIDE_MARGIN_DP * density).toInt()
        // Rect 为**布局尺寸**，窗口还会按 scale 缩小显示；右侧落点必须使用可见宽度，
        // 否则会按布局宽度将窗口推向内侧，距屏幕边缘过远（日志显示差 500+px）。
        val scale = taskScale(args)
        val visibleWidth = (target.width() * scale).toInt().coerceAtLeast(1)
        val x =
            when (side) {
                LandscapeZoomSide.Left -> (left + margin)
                LandscapeZoomSide.Right ->
                    (right - visibleWidth - margin).coerceAtLeast(left)
                LandscapeZoomSide.FollowSystem -> return
            }
        if (target.left == x) {
            report("ZOOM_SIDE_ALREADY_" + side.name + "_x" + x)
            return
        }
        target.offsetTo(x, target.top)
        report("ZOOM_SIDE_APPLIED_" + side.name + "_x" + x + "_w" + screenW + "x" + screenH)
    }

    private fun report(code: String) {
        if (!reported.add(code)) return
        handler.post { ModuleLog.warn(code, null) }
    }

    private companion object {
        const val LAYOUT_POLICY_CLASS = "com.android.server.wm.OplusFlexibleTaskLayoutPolicy"

        /** 贴边时与物理屏幕边缘的间隙（dp）。 */
        const val SIDE_MARGIN_DP = 36f

        val PLACEMENT_METHODS =
            setOf("calcLaunchBounds", "layoutLaunchBounds", "layoutLaunchBoundsWhenDisplayChanged")
    }
}
