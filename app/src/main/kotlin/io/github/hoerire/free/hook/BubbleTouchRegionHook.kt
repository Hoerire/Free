package io.github.hoerire.free.hook

import android.graphics.Path
import android.graphics.Rect
import android.graphics.Region
import android.view.WindowManager
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.hoerire.free.log.ModuleLog
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 气泡窗口的触摸区裁成可见圆形。
 *
 * 气泡 View 固定 92dp 方形窗口，但可见核心只有 58dp，外侧留的是阴影、角标和动画余量。
 * WMS 默认按整个窗口矩形做命中测试：点气泡「附近」会被窗口吃掉，下层应用收不到；
 * 气泡靠近屏幕边缘时，靠边那一侧几乎完全点不穿。
 *
 * ColorOS 17 已经删掉了客户端可用的 touchableRegion 链路（WindowState 只认自己的
 * mTouchableInsets），所以直接在 WMS 的 WindowState#getTouchableRegion 里改输出区域：
 * 只处理标题以 [TITLE_PREFIX] 开头的窗口，其它窗口原样返回。
 *
 * 标题里带气泡缩放（Bubble notification#0.85），据此换算核心半径；
 * 92dp 设计里核心半径 29dp，再加 8dp 点按余量。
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
        val radius = minSide * ((CORE_RADIUS_DP * scale + TOUCH_SLOP_DP) / DESIGN_SIZE_DP)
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
        const val DESIGN_SIZE_DP = 92f
        const val CORE_RADIUS_DP = 29f
        const val TOUCH_SLOP_DP = 8f
    }
}
