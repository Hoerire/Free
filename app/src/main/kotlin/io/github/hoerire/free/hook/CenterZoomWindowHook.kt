package io.github.hoerire.free.hook

import android.graphics.Rect
import android.os.SystemClock
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.log.VerboseLog
import java.util.concurrent.atomic.AtomicInteger

/**
 * 最近一次走系统 zoom 入口（startZoomWindow）的启动时刻。
 *
 * 复用小窗任务时，系统不一定会再调 calcLaunchBounds，而是走 getDefaultLaunchBounds /
 * layoutLaunchBounds 直接给出默认落点（靠右）。这里记一个很短的时间窗，布局路径只在
 * 「刚打开的新窗」这段时间内把靠右的默认落点改成居中；用户之后拖动窗口再触发布局
 * （缩放、旋屏重排）不会被动拉回中间。
 */
internal object ZoomLaunchMoment {
    /**
     * 只覆盖「启动 → 窗口落点」这一小段。窗口打开后用户马上拖动也会触发布局，
     * 时间窗太长会把刚拖到的位置又拉回中间；1.5 秒足够覆盖开窗动画。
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
 *     也就是**靠右**，不是居中。不同机型 screenType 不同，这就是「有的机型居中、有的靠右」的来源。
 *   - `getDefaultLaunchBounds`：无 flag 时同样默认靠右。
 *   - `avoidOverlappingAreas`：已有小窗时再把 rect 推开（old hook 负责还原）。
 *
 * 因此分两层：
 *   1. 新窗落点：在 calcLaunchBounds 之后按系统居中公式改写水平位置
 *      （竖屏、未明确要求靠边时）；
 *   2. 避让：保留原来的「避让后还原」逻辑。
 * 两层都只改 Rect，不碰尺寸、动画与视图；layoutLaunchBounds（缩放/显示变化重排）
 * 不接管，避免把用户拖过的位置又拉回中间。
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
        // 安装数量是 info，诊断模式关闭时会被安装汇总吞掉；缺方法必须留一条 WARN，
        // 否则用户只看到「居中失效」而日志里什么都没有。
        if (avoid == 0) ModuleLog.warn("ZOOM_CENTER_NO_AVOID_METHOD")
        if (calc == 0) ModuleLog.warn("ZOOM_CENTER_NO_CALC_METHOD")
        if (layout == 0) ModuleLog.warn("ZOOM_CENTER_NO_LAYOUT_METHOD")
    }

    /**
     * 复用已有任务 / 新建窗口的「布局落点」出口。
     *
     * 只在 [ZoomLaunchMoment] 的短时间窗内接管：这段时间代表「用户刚刚从通知/图标打开」，
     * 窗口还没被移动过；超过时间窗（用户拖动后缩放、旋屏重排）一律不动，避免把用户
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
        // 找不到缩放就放弃：按 1 倍算会把窗口错误地挪到屏幕左侧。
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

    /** 渲染前的窗口缩放：布局宽度 × 它才是屏幕上看得见的宽高；参数里找不到就返回 null。 */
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
                        // 只在"同时只允许一个悬浮小窗"时接管摆放：
                        // 允许多窗口时堆叠会让后面的窗口完全看不见，那种情况交回系统原生排序。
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
     * 这是启动/迷你转默认等所有"新落点"的公共出口。只改它、不改
     * `layoutLaunchBounds`（缩放/显示变化重排），避免把用户拖过的位置又拉回中间。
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
     * 不处理横屏：横屏有单独的「横屏小窗位置」设置与 LandscapeZoomSideHook。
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
            // 明确要求靠边（13/14/22/31）时不接管。这条早退以前完全静默，
            // 「通知点击后不居中」排查时看不到任何痕迹，这里补一条诊断模式。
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
        // 前几条留 INFO，方便非诊断模式用户反馈「有没有生效」；之后降为 debug。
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
         * 除了与 LandscapeZoomSideHook 同一组的三个布局方法，还包含最终把 Rect 交给
         * 任务/控制器的 `setLaunchBounds`（两个重载）：21:13 的日志里第三次点击
         * 既没有 calcLaunchBounds 也没有布局日志，最终 bounds 却是系统默认的 168，
         * 说明落点是在最后这一步才定下来的。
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
