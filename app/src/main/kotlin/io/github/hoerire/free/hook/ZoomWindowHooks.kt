package io.github.hoerire.free.hook

import android.graphics.Rect
import android.os.SystemClock
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.log.VerboseLog
import java.util.concurrent.atomic.AtomicInteger
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.runtime.OemReflection
import android.os.Handler
import android.os.Looper
import io.github.hoerire.free.config.LandscapeZoomSide
import android.graphics.Path
import android.graphics.Region
import android.view.WindowManager
import io.github.hoerire.free.bubble.BubbleGeometry
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 最近一次走系统 zoom 入口（startZoomWindow）的启动时刻。
 *
 * 复用小窗任务时，系统不一定会再次调用 calcLaunchBounds，而走 getDefaultLaunchBounds /
 * layoutLaunchBounds 直接给出默认落点（靠右）。此处记录一个很短的时间窗，布局路径仅在
 * 「刚打开的新窗」时段将靠右的默认落点改为居中；用户此后拖动窗口再触发布局
 * （缩放、旋屏重排）不会被拉回中间。
 */
internal object ZoomLaunchMoment {
    /**
     * 仅覆盖「启动 → 窗口落点」这一小段。窗口打开后用户立即拖动也会触发布局；
     * 时间窗过长会把刚拖到的位置拉回中间。1.5 秒足以覆盖开窗动画。
     */
    private const val RECENT_WINDOW_MS = 1500L

    @Volatile
    private var at = 0L

    fun note() {
        at = SystemClock.uptimeMillis()
    }

    fun isRecent(): Boolean {
        val marked = at
        return marked > 0L && SystemClock.uptimeMillis() - marked <= RECENT_WINDOW_MS
    }

    /** 启动失败时立刻失效，避免随后无关的布局被当成「刚打开的新窗」。 */
    fun clear() {
        at = 0L
    }
}

/**
 * 小窗摆放：只允许一个小窗时，让新窗落在屏幕水平中央。
 *
 * 反编译结论（oplus-services.jar → com.android.server.wm.OplusFlexibleTaskLayoutPolicy）：
 *   - `offsetSingleFlexibleBounds`：只有 `screenType == 1 && isPortScreen` 才走
 *     `left = centerX - visibleWidth/2`；其它机型/屏幕类型走 `left = screenWidth - margin - visibleWidth`，
 *     即**靠右**而非居中。不同机型 screenType 不同，此为「部分机型居中、部分靠右」的来源。
 *   - `getDefaultLaunchBounds`：无 flag 时同样默认靠右。
 *   - `avoidOverlappingAreas`：已有小窗时再推开 rect（由本类的避让还原步骤复原）。
 *
 * 因此分两层：
 *   1. 新窗落点：在 calcLaunchBounds 之后按系统居中公式改写水平位置
 *      （竖屏、未明确要求靠边时）；
 *   2. 避让：`avoidOverlappingAreas` 推开后再还原。
 * 两层均仅修改 Rect，不涉及尺寸、动画与视图；layoutLaunchBounds（缩放/显示变化重排）
 * 不接管，避免将用户拖过的位置拉回中间。
 */
internal class CenterZoomWindowHook(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    private val applied = AtomicInteger()

    fun install(loader: ClassLoader) {
        // ColorOS 17 才引入这些摆放分支；16 及更早不需要也不允许改写摆放。
        if (!io.github.hoerire.free.platform.coloros.RomFlavor.isColorOs17OrNewer) {
            ModuleLog.info("ZOOM_CENTER_SKIP_ROM_" + android.os.Build.VERSION.SDK_INT)
            return
        }
        val target = runCatching { loader.loadClass(POLICY_CLASS) }.getOrNull() ?: run {
            ModuleLog.warn("ZOOM_CENTER_NO_POLICY")
            return
        }
        val avoid = installAvoidHook(target)
        val calc = installCalcLaunchHook(target)
        // 复用小窗任务时系统不一定会再走 calcLaunchBounds；getDefaultLaunchBounds 与
        // layoutLaunchBounds* 也会给出默认（靠右）落点，这里一并接管。
        val layout = installLayoutHooks(target)
        ModuleLog.info("ZOOM_CENTER_INSTALLED_avoid" + avoid + "_calc" + calc + "_layout" + layout)
        // 安装数量为 info 级，诊断模式关闭时由安装汇总合并、不单独输出；缺少方法必须留一条 WARN，
        // 否则用户只看到「居中失效」而日志无任何记录。
        if (avoid == 0) ModuleLog.warn("ZOOM_CENTER_NO_AVOID_METHOD")
        if (calc == 0) ModuleLog.warn("ZOOM_CENTER_NO_CALC_METHOD")
        if (layout == 0) ModuleLog.warn("ZOOM_CENTER_NO_LAYOUT_METHOD")
    }

    /**
     * 复用已有任务 / 新建窗口的「布局落点」出口。
     *
     * 仅在 [ZoomLaunchMoment] 的短时间窗内接管：该时段代表「用户刚从通知/图标打开」，
     * 窗口尚未被移动；超出时间窗（用户拖动后缩放、旋屏重排）一律不变更，避免将用户
     * 摆好的位置拉回中间。
     */
    private fun installLayoutHooks(target: Class<*>): Int {
        var installed = 0
        for (method in target.declaredMethods) {
            if (method.name !in LAYOUT_METHODS) continue
            val rectIndex = method.parameterTypes.indexOfFirst { it == Rect::class.java }
            val returnsRect = method.returnType == Rect::class.java
            if (rectIndex < 0 && !returnsRect) continue
            method.apply { isAccessible = true }
            runCatching {
                module
                    .hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.center.layout." + method.name + "." + installed)
                    .intercept { hookCall ->
                        val proceeded = hookCall.proceed()
                        val rect =
                            if (rectIndex >= 0) {
                                hookCall.getArg(rectIndex) as? Rect
                            } else {
                                proceeded as? Rect
                            }
                        if (rect != null) {
                            runCatching { centerOnLayout(hookCall.thisObject, rect, hookCall.args, method.name) }
                        }
                        proceeded
                    }
                installed++
            }
        }
        return installed
    }

    /** 布局出口的居中：条件比 calcLaunchBounds 更严（必须是一次刚发生的打开）。 */
    private val layoutSkipLogged = HashSet<String>()

    private fun logLayoutSkipOnce(code: String) {
        if (VerboseLog.enabled && layoutSkipLogged.add(code)) {
            ModuleLog.debug(TAG) { code }
        }
    }

    private fun centerOnLayout(
        policy: Any?,
        rect: Rect,
        args: List<Any?>?,
        methodName: String,
    ) {
        if (!centerEnabled()) return
        if (!ZoomLaunchMoment.isRecent()) {
            logLayoutSkipOnce("ZOOM_CENTER_LAYOUT_SKIP_STALE_" + methodName)
            return
        }
        if (rect.width() <= 0 || rect.height() <= 0) return
        if (args.orEmpty().any { it is Int && ZoomCenterGeometry.isSideFlag(it) }) {
            if (VerboseLog.enabled) {
                ModuleLog.debug(TAG) { "ZOOM_CENTER_LAYOUT_SKIP_SIDE_" + methodName }
            }
            return
        }
        val context = screenContext(policy) ?: return
        if (!context.portrait) return
        // 找不到缩放即放弃：按 1 倍计算会将窗口错误地移到屏幕左侧。
        val scale = taskScale(args) ?: run {
            logLayoutSkipOnce("ZOOM_CENTER_LAYOUT_SKIP_NOSCALE_" + methodName)
            return
        }
        val visibleWidth = Math.round(rect.width() * scale)
        if (visibleWidth <= 0) return
        val left = ZoomCenterGeometry.centeredLeft(context.centerX, visibleWidth)
        if (VerboseLog.enabled) {
            ModuleLog.debug(TAG) {
                "ZOOM_CENTER_LAYOUT_SAW_" + methodName + "_flag0_" + rect.left + "->" + left +
                    "_vw" + visibleWidth + "_tw" + rect.width() + "_sw" + context.screenWidth
            }
        }
        if (rect.left == left) return
        val oldLeft = rect.left
        rect.left = left
        rect.right = left + rect.width()
        ModuleLog.info(
            "ZOOM_CENTER_LAYOUT_APPLIED_" + methodName + "_" + oldLeft + "->" + left +
                "_vw" + visibleWidth + "_tw" + rect.width() + "_sw" + context.screenWidth,
        )
    }

    /** 渲染前的窗口缩放：布局宽度 × 该值才是屏幕上可见宽高；参数中找不到时返回 null。 */
    private fun taskScale(args: List<Any?>?): Float? {
        args.orEmpty().forEach { arg ->
            if (arg == null) return@forEach
            // layoutLaunchBounds / updateLaunchBoundsAndCalScale 把缩放作为 Float 参数直接传入。
            if (arg is Float && arg > 0.05f && arg <= 1.05f) return arg
            val direct = OemReflection.callNoArg(arg, "getScale") as? Float
            if (direct != null && direct > 0.05f && direct <= 1.05f) return direct
            val wrapper = OemReflection.callNoArg(arg, "getWrapper")
            val ext = wrapper?.let { OemReflection.callNoArg(it, "getExtImpl") }
            val scale = ext?.let { OemReflection.callNoArg(it, "getScale") } as? Float
            if (scale != null && scale > 0.05f && scale <= 1.05f) return scale
        }
        return null
    }

    /** 还原 avoidOverlappingAreas 推开的位移（已有小窗时的避让）。 */
    private fun installAvoidHook(target: Class<*>): Int {
        var installed = 0
        for (method in target.declaredMethods) {
            if (method.name != AVOID_METHOD) continue
            val rectIndex = method.parameterTypes.indexOfFirst { it == Rect::class.java }
            if (rectIndex < 0) continue
            method.apply { isAccessible = true }
            runCatching {
                module
                    .hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.center." + installed)
                    .intercept { hookCall ->
                        // 仅在"同时只允许一个悬浮小窗"时接管摆放：
                        // 允许多窗口时堆叠会使后续窗口完全不可见，该情况交回系统原生排序。
                        if (!centerEnabled()) return@intercept hookCall.proceed()
                        val rect = hookCall.getArg(rectIndex) as? Rect
                        if (rect == null || rect.width() <= 0 || rect.height() <= 0) {
                            return@intercept hookCall.proceed()
                        }
                        val before = Rect(rect)
                        val proceeded = hookCall.proceed()
                        if (rect.left != before.left || rect.top != before.top ||
                            rect.width() != before.width() || rect.height() != before.height()
                        ) {
                            rect.set(before)
                            if (VerboseLog.enabled) {
                                ModuleLog.debug(TAG) {
                                    "ZOOM_AVOID_SKIPPED_" + before.flattenToString()
                                }
                            }
                        }
                        proceeded
                    }
                installed++
            }
        }
        return installed
    }

    /**
     * 新窗落点：`calcLaunchBounds(Rect, ArrayList, boolean, FlexibleTaskInfo, int)`。
     *
     * 这是启动/迷你转默认等所有"新落点"的公共出口。仅修改此处，不修改
     * `layoutLaunchBounds`（缩放/显示变化重排），避免将用户拖过的位置拉回中间。
     */
    private fun installCalcLaunchHook(target: Class<*>): Int {
        var installed = 0
        for (method in target.declaredMethods) {
            if (method.name != CALC_METHOD) continue
            val types = method.parameterTypes
            if (types.size < 5 || types[0] != Rect::class.java ||
                types[2] != Boolean::class.javaPrimitiveType ||
                types[4] != Int::class.javaPrimitiveType
            ) {
                continue
            }
            method.apply { isAccessible = true }
            runCatching {
                module
                    .hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.center.calc." + installed)
                    .intercept { hookCall ->
                        val proceeded = hookCall.proceed()
                        val rect = hookCall.getArg(0) as? Rect
                        val taskInfo = hookCall.getArg(3)
                        val flag = hookCall.getArg(4) as? Int ?: -1
                        if (rect != null && rect.width() > 0) {
                            val scale = OemReflection.callNoArg(taskInfo, "getScale") as? Float ?: 1f
                            val targetWidth = rect.width()
                            val visibleWidth = Math.round(targetWidth * scale)
                            centerIfNeeded(hookCall.thisObject, rect, visibleWidth, targetWidth, flag)
                        }
                        proceeded
                    }
                installed++
            }
        }
        return installed
    }

    /** 设置条件：模块开着、灵动小窗总闸开着、同时只允许一个小窗。 */
    private fun centerEnabled(): Boolean {
        val settings = configuration.snapshot
        return settings.zoomInteractionActive && settings.zoomMaxWindowCountEffective == 1
    }

    /**
     * 竖屏、未明确要求靠左/靠右时，把落点改成水平居中。
     *
     * 不处理横屏：横屏有单独的「小窗位置」设置与 LandscapeZoomSideHook。
     */
    private fun centerIfNeeded(
        policy: Any?,
        rect: Rect,
        visibleWidth: Int,
        targetWidth: Int,
        flag: Int,
    ) {
        if (!centerEnabled()) return
        if (ZoomCenterGeometry.isSideFlag(flag)) {
            // 明确要求靠边（13/14/22/31）时不接管。该提前返回须留下诊断模式记录，
            // 否则「通知点击后不居中」排查时无任何痕迹。
            if (VerboseLog.enabled) {
                ModuleLog.debug(TAG) { "ZOOM_CENTER_SKIP_SIDE_flag" + flag }
            }
            return
        }
        if (visibleWidth <= 0 || targetWidth <= 0) return
        val context = screenContext(policy) ?: return
        if (!context.portrait) return
        val left = ZoomCenterGeometry.centeredLeft(context.centerX, visibleWidth)
        val right = ZoomCenterGeometry.centeredRight(left, targetWidth)
        if (rect.left == left && rect.right == right) return
        val oldLeft = rect.left
        rect.left = left
        rect.right = right
        // 前几条以 INFO 记录，便于非诊断模式用户反馈「是否生效」；之后降为 debug。
        val index = applied.incrementAndGet()
        if (index <= APPLIED_INFO_LIMIT) {
            ModuleLog.info(
                "ZOOM_CENTER_APPLIED_flag" + flag + "_" + oldLeft + "->" + left +
                    "_vw" + visibleWidth + "_tw" + targetWidth + "_sw" + context.screenWidth,
            )
        } else {
            ModuleLog.debug(TAG) {
                "ZOOM_CENTER_APPLIED_flag" + flag + "_" + oldLeft + "->" + left
            }
        }
    }

    /** 策略对象上的屏幕上下文：居中基准与是否竖屏。 */
    private fun screenContext(policy: Any?): ScreenContext? {
        val windowBounds = OemReflection.readField(policy, "mWindowBounds") as? Rect
        return if (windowBounds != null && windowBounds.width() > 0 && windowBounds.height() > 0) {
            ScreenContext(
                centerX = windowBounds.centerX(),
                screenWidth = windowBounds.width(),
                portrait = windowBounds.height() > windowBounds.width(),
            )
        } else {
            val width = OemReflection.readField(policy, "mScreenWidth") as? Int ?: return null
            val height = OemReflection.readField(policy, "mScreenHeight") as? Int ?: return null
            ScreenContext(centerX = width / 2, screenWidth = width, portrait = height > width)
        }
    }

    private data class ScreenContext(
        val centerX: Int,
        val screenWidth: Int,
        val portrait: Boolean,
    )

    private companion object {
        const val TAG = ModuleLog.TAG
        const val POLICY_CLASS = "com.android.server.wm.OplusFlexibleTaskLayoutPolicy"
        const val AVOID_METHOD = "avoidOverlappingAreas"
        const val CALC_METHOD = "calcLaunchBounds"
        const val APPLIED_INFO_LIMIT = 8

        /**
         * 复用小窗任务时的落点出口。
         *
         * 除与 LandscapeZoomSideHook 同一组的三个布局方法外，还包含最终将 Rect 交给
         * 任务/控制器的 `setLaunchBounds`（两个重载）：21:13 的日志中第三次点击
         * 既无 calcLaunchBounds 也无布局日志，最终 bounds 却为系统默认的 168，
         * 说明落点直至最后一步才确定。
         */
        val LAYOUT_METHODS =
            setOf(
                "getDefaultLaunchBounds",
                "layoutLaunchBounds",
                "layoutLaunchBoundsWhenDisplayChanged",
                "setLaunchBounds",
                "calDefaultLaunchBounds",
                "updateLaunchBoundsAndCalScale",
            )
    }
}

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

/**
 * 气泡窗口的触摸区裁成可见圆形。
 *
 * 气泡窗口随气泡缩放同步缩放 92dp 设计尺寸（可见核心半径 29dp），外侧保留阴影、角标与动画余量。
 * WMS 默认按整个窗口矩形做命中测试：点击气泡「附近」会被窗口接收，下层应用收不到；
 * 气泡靠近屏幕边缘时，贴边一侧几乎无法点穿。
 *
 * ColorOS 17 已移除客户端可用的 touchableRegion 链路（WindowState 只认自身
 * mTouchableInsets），因此直接在 WMS 的 WindowState#getTouchableRegion 中改写输出区域：
 * 仅处理标题以 [TITLE_PREFIX] 开头的窗口，其它窗口原样返回。
 *
 * 标题中携带气泡缩放（Bubble notification#0.85），据此换算核心半径：
 * 92dp 设计下核心半径 29dp，另加 8dp 点按余量。
 */
internal class BubbleTouchRegionHook(
    private val module: XposedModule,
) {
    private val reported = AtomicBoolean()

    fun install(classLoader: ClassLoader) {
        val type = runCatching { classLoader.loadClass(WINDOW_STATE_CLASS) }.getOrNull() ?: return
        var installed = 0
        for (method in type.declaredMethods) {
            if (method.name != TOUCHABLE_METHOD) continue
            val types = method.parameterTypes
            if (types.size != 1 || types[0] != Region::class.java) continue
            method.apply { isAccessible = true }
            runCatching {
                module
                    .hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.bubble.touch_region." + installed)
                    .intercept { hookCall ->
                        val proceeded = hookCall.proceed()
                        val region = hookCall.getArg(0) as? Region
                        if (region != null) applyCircle(hookCall.thisObject, region)
                        proceeded
                    }
                installed++
            }.onFailure { ModuleLog.warn("BUBBLE_TOUCH_REGION_HOOK_FAILED", it) }
        }
        if (installed == 0) {
            ModuleLog.warn("BUBBLE_TOUCH_REGION_NO_METHOD")
        } else {
            ModuleLog.info("BUBBLE_TOUCH_REGION_HOOKED_" + installed)
        }
    }

    private fun applyCircle(window: Any?, region: Region) {
        val attrs = OemReflection.readField(window, "mAttrs") as? WindowManager.LayoutParams ?: return
        val title = attrs.title?.toString() ?: return
        // 只认单个气泡；"Bubble notification row"（堆叠行）与 "content"（内容卡）保持原区域。
        if (!title.startsWith(TITLE_PREFIX + "#")) return
        val bounds = Rect()
        region.getBounds(bounds)
        if (bounds.isEmpty) return
        val minSide = Math.min(bounds.width(), bounds.height()).toFloat()
        if (minSide <= 0f) return
        val scale = title.substringAfter('#', "1").toFloatOrNull()?.coerceIn(0.5f, 1.5f) ?: 1f
        val radius = BubbleGeometry.touchRadiusPx(minSide, scale)
        val path = Path().apply {
            addCircle(bounds.exactCenterX(), bounds.exactCenterY(), radius, Path.Direction.CW)
        }
        region.setPath(path, Region(bounds))
        if (reported.compareAndSet(false, true)) {
            ModuleLog.info(
                "BUBBLE_TOUCH_REGION_APPLIED_r" + radius.toInt() +
                    "_w" + bounds.width() + "_scale" + scale,
            )
        }
    }

    private companion object {
        const val WINDOW_STATE_CLASS = "com.android.server.wm.WindowState"
        const val TOUCHABLE_METHOD = "getTouchableRegion"
        const val TITLE_PREFIX = "Bubble notification"
    }
}
