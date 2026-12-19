package io.github.hoerire.free.platform.coloros

import android.graphics.Rect
import android.os.SystemClock
import io.github.hoerire.free.logic.AutoDockActionOrientation

/**
 * 自动贴边的收窗方向：前台切换时记下目标应用的屏幕方向，收窗时按来源优先级定下写进贴边浮标信息的方向。
 *
 * 方向要在「目标应用刚回到后台」这一刻记录：切走时系统会先把显示转回新前台的方向。
 * 日志显示回桌面时 CF 的 ROTATION_90 → ROTATION_0 发生在收窗之前（相隔约 0.14 秒），
 * 转场结束后再读任务 bounds 与 configuration 得到的已是竖屏，据此定方向会出错。
 *
 * 记录与读取来自不同线程（前台观察在 binder 线程，收窗在主线程），记下的三项字段在同一把锁内读写。
 * 来源的选择在 logic/AutoDockActionOrientation.kt，本类只读取宿主状态。
 */
internal class ColorOsAutoDockOrientation(private val reader: ColorOsAutoDockTaskReader) {

    private val lock = Any()
    private var rememberedPackage: String? = null
    private var rememberedOrientation = AutoDockActionOrientation.UNSPECIFIED
    private var rememberedAt = 0L

    /**
     * 在「目标应用刚回到后台」这一刻记下它的实际方向。
     * 读取失败时放弃记录：收窗时仍会按其余来源定方向，前台观察不因自动贴边抛出异常。
     */
    fun remember(packageName: String) {
        runCatching {
            val tasks = reader.tasksOfFocusedDisplay() ?: return
            val task = tasks.firstOrNull { reader.packageOfTask(it) == packageName } ?: return
            val value = taskOrientationOf(task)
            if (value < 0) return
            synchronized(lock) {
                rememberedPackage = packageName
                rememberedOrientation = value
                rememberedAt = SystemClock.uptimeMillis()
            }
        }
    }

    /**
     * 收窗时定方向：前台时刻记下的方向 → 声明值 → 任务配置 → bounds 横竖。
     * 返回值的 source 同时是日志码 AUTO_DOCK_ORIENT_* 里 src 后的取值。
     *
     * @param bounds 收窗动画起点所用的 bounds；为空时不按 bounds 定方向。
     */
    fun resolveFor(
        task: Any,
        bounds: Rect?,
        packageName: String,
    ): AutoDockActionOrientation.Choice =
        AutoDockActionOrientation.resolve(
            remembered = { rememberedOrientationOf(packageName) },
            declared = { reader.declaredOrientationOf(task) },
            fromConfiguration = { reader.configurationOrientationOf(task) },
            fromBounds = {
                if (bounds == null) {
                    AutoDockActionOrientation.UNSPECIFIED
                } else {
                    AutoDockActionOrientation.ofBounds(bounds.width(), bounds.height())
                }
            },
        )

    /** 前台时刻记下的方向只在这一次收窗里可信；包名不同或已过有效期时返回「未指定」。 */
    private fun rememberedOrientationOf(packageName: String): Int =
        synchronized(lock) {
            if (
                rememberedPackage == packageName &&
                    SystemClock.uptimeMillis() - rememberedAt <=
                    AutoDockActionOrientation.REMEMBERED_TTL_MS
            ) {
                rememberedOrientation
            } else {
                AutoDockActionOrientation.UNSPECIFIED
            }
        }

    /**
     * 任务此刻的实际方向：声明值 → 任务配置 → bounds 横竖；取不到返回「未指定」。
     * bounds 只在声明值与任务配置都给不出方向时读取，且只读取一次。
     */
    private fun taskOrientationOf(task: Any): Int {
        val bounds = lazy(LazyThreadSafetyMode.NONE) { reader.boundsOf(task) }
        return AutoDockActionOrientation.resolve(
            remembered = { AutoDockActionOrientation.UNSPECIFIED },
            declared = { reader.declaredOrientationOf(task) },
            fromConfiguration = { reader.configurationOrientationOf(task) },
            fromBounds = {
                bounds.value
                    ?.let { AutoDockActionOrientation.ofBounds(it.width(), it.height()) }
                    ?: AutoDockActionOrientation.UNSPECIFIED
            },
        ).orientation
    }
}
