package io.github.hoerire.free.platform.coloros

import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.runtime.OemClasses
/**
 * 贴边浮标访问：查询某包是否已收成贴边浮标，并经宿主入口把贴边浮标展开成小窗。
 *
 * 展开走系统的 startActivityByFloatInfo：与手指点贴边浮标是同一个入口，
 * 展开动画、状态机与窗口恢复都和手动点击一致。
 *
 * @param loader 宿主的类加载器，用来取贴边浮标控制器。
 */
internal class ColorOsFreeformFloatBalls(
    private val loader: ClassLoader,
    private val taskReader: ColorOsFreeformTaskReader,
) {
    /** 系统贴边浮标控制器实例；拿不到就当作没有贴边浮标。 */
    private fun floatHandleController(): Any? =
        try {
            val type = loader.loadClass(FLOAT_HANDLE_CONTROLLER_CLASS)
            type.getDeclaredMethod("getInstance").apply { isAccessible = true }.invoke(null)
        } catch (_: ReflectiveOperationException) {
            null
        } catch (_: RuntimeException) {
            null
        }

    /**
     * 该任务是否已经收成贴边浮标（在贴边浮标列表里）。贴边浮标控制器不可用时返回 null。
     *
     * 贴边浮标态下窗口不可见、也不在浮动窗形态里，但它是同一个窗口，长按静音要继续保持。
     */
    internal fun isFloatingTask(taskId: Int): Boolean? {
        val handleController = floatHandleController() ?: return null
        val method = OemReflection.requireMethod(handleController.javaClass, "isInFloatingList", 1)
        return try {
            method.invoke(handleController, taskId) as? Boolean
        } catch (_: ReflectiveOperationException) {
            null
        } catch (_: RuntimeException) {
            null
        }
    }

    /** 该包当前贴在屏幕边缘的贴边浮标任务 id；没有贴边浮标时返回 null。 */
    internal fun ballTaskIdOf(tasks: List<Any>?, packageName: String): Int? {
        for (task in tasks.orEmpty()) {
            if (taskReader.packageOfTask(task) != packageName) continue
            val id = taskReader.taskIdOf(task)
            if (isFloatingTask(id) == true) return id
        }
        return null
    }

    /**
     * 复刻"手指点贴边浮标"的那一次调用。
     *
     * 系统的调用点是 `FloatHandleController.startActivityByFloatInfo(FloatHandleInfo, String)`，
     * 传的就是贴边浮标自己的 FloatHandleInfo 和原因串 "onSingleTapUp"。用同一个入口，展开动画、
     * 状态机、窗口恢复全部和手动点击一致，不依赖模块侧对 AMS 状态的假设。
     */
    internal fun openBallTask(taskId: Int): Boolean =
        try {
            val handleController = floatHandleController() ?: return false
            val info =
                OemReflection.requireMethod(handleController.javaClass, "getFloatHandleInfo", 1)
                    .invoke(handleController, taskId) ?: return false
            OemReflection.requireMethod(handleController.javaClass, "startActivityByFloatInfo", 2)
                .invoke(handleController, info, BALL_OPEN_REASON)
            true
        } catch (_: ReflectiveOperationException) {
            false
        } catch (_: RuntimeException) {
            false
        }

    private companion object {
        const val FLOAT_HANDLE_CONTROLLER_CLASS =
            OemClasses.FLOAT_HANDLE_CONTROLLER
        /** 与 FloatHandleView.REASON_START_FREEFORM_ONSINGLE_TAPUP 一致。 */
        const val BALL_OPEN_REASON = "onSingleTapUp"
    }
}
