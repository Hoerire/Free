package io.github.hoerire.free.platform.coloros

import android.content.Intent
import android.os.Bundle

/**
 * ColorOS 厂商小窗入口 `OplusZoomWindowManager.startZoomWindow` 的统一常量与反射调用。
 *
 * 常量是平台契约（Intent/Bundle 键名与取值），各启动入口（侧边栏工具、气泡、自由小窗、
 * ActivityStarter 改写）共用同一份，避免改一个键时漏改另一处。
 *
 * [start] 不吞反射/运行期异常：各调用方保留自己既有的 runCatching/日志/时间戳副作用，
 * 行为与整理前完全一致；返回码 >= 0 视为启动成功。
 */
internal object OplusZoomWindow {
    const val MANAGER_CLASS = "com.oplus.zoomwindow.OplusZoomWindowManager"
    const val START_METHOD = "startZoomWindow"

    /** Intent/Bundle 参数键（ColorOS 平台契约，不可改名）。 */
    const val EXTRA_WINDOW_MODE = "extra_window_mode"
    const val EXTRA_LAUNCH_DISPLAY_ID = "android.activity.launchDisplayId"
    const val EXTRA_ZOOM_LAUNCH_FLAGS = "android:activity.mZoomLaunchFlags"
    const val EXTRA_SPLASH_SCREEN_STYLE = "android.activity.splashScreenStyle"
    const val EXTRA_LAUNCH_SIDE = "start_zoom_at_other_side"
    const val EXTRA_WINDOWING_MODE = "android.activity.windowingMode"
    const val EXTRA_LAUNCH_SCENARIO = "androidx.activity.LaunchScenario"
    const val EXTRA_ADJUST_IME = "androidx.activity.AdjustInputMethod"

    /** ColorOS 多应用（分身）标记：把这次启动钉在指定 userId 实例上。 */
    const val EXTRA_CACHED_USER_ID = "oplus.intent.extra.cached_userId"

    const val WINDOW_MODE_ZOOM = 100
    const val LAUNCH_SIDE_LEFT = 13
    const val LAUNCH_SIDE_RIGHT = 14

    /**
     * 调用厂商服务开启小窗；manager 未就绪/返回负值视为失败。
     * 反射异常由调用方按各自既有策略处理（这样既不改变兜底日志，也保留失败后的清理动作）。
     */
    fun start(intent: Intent, options: Bundle, userId: Int, callingPackage: String): Boolean {
        val managerClass = Class.forName(MANAGER_CLASS)
        val manager = managerClass.getMethod("getInstance").invoke(null) ?: return false
        val method =
            managerClass.getMethod(
                START_METHOD,
                Intent::class.java,
                Bundle::class.java,
                Int::class.javaPrimitiveType,
                String::class.java,
            )
        val result = method.invoke(manager, intent, options, userId, callingPackage) as? Int
        return result != null && result >= 0
    }
}
