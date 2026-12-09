package io.github.hoerire.free.hook

import android.graphics.Rect
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.log.VerboseLog
import java.util.concurrent.atomic.AtomicInteger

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
        ModuleLog.info("ZOOM_CENTER_INSTALLED_avoid" + avoid + "_calc" + calc)
        // 安装数量是 info，详细日志关闭时会被安装汇总吞掉；缺方法必须留一条 WARN，
        // 否则用户只看到「居中失效」而日志里什么都没有。
        if (avoid == 0) ModuleLog.warn("ZOOM_CENTER_NO_AVOID_METHOD")
        if (calc == 0) ModuleLog.warn("ZOOM_CENTER_NO_CALC_METHOD")
    }

    /** 还原 avoidOverlappingAreas 推开的位移（已有小窗时的避让）。 */
    private fun installAvoidHook(target: Class<*>): Int {
        var installed = 0
        for (method in target.declaredMethods) {
            if (method.name != AVOID_METHOD) continue
            val rectIndex = method.parameterTypes.indexOfFirst { it == Rect::class.java }
            if (rectIndex < 0) continue
            method.isAccessible = true
            runCatching {
                module
                    .hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.center." + installed)
                    .intercept { chain ->
                        // 只在"同时只允许一个悬浮小窗"时接管摆放：
                        // 允许多窗口时堆叠会让后面的窗口完全看不见，那种情况交回系统原生排序。
                        if (!centerEnabled()) return@intercept chain.proceed()
                        val rect = chain.getArg(rectIndex) as? Rect
                        if (rect == null || rect.width() <= 0 || rect.height() <= 0) {
                            return@intercept chain.proceed()
                        }
                        val before = Rect(rect)
                        val result = chain.proceed()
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
                        result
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
            method.isAccessible = true
            runCatching {
                module
                    .hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.center.calc." + installed)
                    .intercept { chain ->
                        val result = chain.proceed()
                        val rect = chain.getArg(0) as? Rect
                        val taskInfo = chain.getArg(3)
                        val flag = chain.getArg(4) as? Int ?: -1
                        if (rect != null && rect.width() > 0) {
                            val scale = OemReflection.callNoArg(taskInfo, "getScale") as? Float ?: 1f
                            val targetWidth = rect.width()
                            val visibleWidth = Math.round(targetWidth * scale)
                            centerIfNeeded(chain.thisObject, rect, visibleWidth, targetWidth, flag)
                        }
                        result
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
            // 「通知点击后不居中」排查时看不到任何痕迹，这里补一条详细日志。
            if (VerboseLog.enabled) {
                ModuleLog.debug(TAG) { "ZOOM_CENTER_SKIP_SIDE_flag" + flag }
            }
            return
        }
        if (visibleWidth <= 0 || targetWidth <= 0) return
        val windowBounds = OemReflection.readField(policy, "mWindowBounds") as? Rect
        val centerX: Int
        val portrait: Boolean
        val screenWidth: Int
        if (windowBounds != null && windowBounds.width() > 0 && windowBounds.height() > 0) {
            centerX = windowBounds.centerX()
            portrait = windowBounds.height() > windowBounds.width()
            screenWidth = windowBounds.width()
        } else {
            val width = OemReflection.readField(policy, "mScreenWidth") as? Int ?: return
            val height = OemReflection.readField(policy, "mScreenHeight") as? Int ?: return
            centerX = width / 2
            portrait = height > width
            screenWidth = width
        }
        if (!portrait) return
        val left = ZoomCenterGeometry.centeredLeft(centerX, visibleWidth)
        val right = ZoomCenterGeometry.centeredRight(left, targetWidth)
        if (rect.left == left && rect.right == right) return
        val oldLeft = rect.left
        rect.left = left
        rect.right = right
        // 前几条留 INFO，方便非详细日志用户反馈「有没有生效」；之后降为 debug。
        val index = applied.incrementAndGet()
        if (index <= APPLIED_INFO_LIMIT) {
            ModuleLog.info(
                "ZOOM_CENTER_APPLIED_flag" + flag + "_" + oldLeft + "->" + left +
                    "_vw" + visibleWidth + "_tw" + targetWidth + "_sw" + screenWidth,
            )
        } else {
            ModuleLog.debug(TAG) {
                "ZOOM_CENTER_APPLIED_flag" + flag + "_" + oldLeft + "->" + left
            }
        }
    }

    private companion object {
        const val TAG = "Free"
        const val POLICY_CLASS = "com.android.server.wm.OplusFlexibleTaskLayoutPolicy"
        const val AVOID_METHOD = "avoidOverlappingAreas"
        const val CALC_METHOD = "calcLaunchBounds"
        const val APPLIED_INFO_LIMIT = 8
    }
}
