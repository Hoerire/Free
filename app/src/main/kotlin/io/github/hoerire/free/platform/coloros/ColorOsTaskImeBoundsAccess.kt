package io.github.hoerire.free.platform.coloros

import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

/**
 * 读取「输入法避让后的任务边界」，这份结果与 Task 自己的布局边界是两回事。
 *
 * 每个任务现场取一次，不做缓存：输入法状态会变，缓存下来的边界会骗人。
 * 返回 null 表示当前没有避让。
 */
internal class ColorOsTaskImeBoundsAccess(
    taskClass: Class<*>,
    taskExtClass: Class<*>,
    boundsClass: Class<*>,
) {
    private val wrapperGetter = taskClass.callable("getWrapper")
    private val extensionGetter = wrapperGetter.returnType.callable("getExtImpl")
    private val imeBoundsGetter =
        taskExtClass.getMethod("getFlexibleTaskPosAfterIme").also { method ->
            method.apply { isAccessible = true }
            val boundsMatches = boundsClass.isAssignableFrom(method.returnType)
            val extensionMatches = extensionGetter.returnType.isAssignableFrom(taskExtClass)
            if (!boundsMatches || !extensionMatches) {
                throw NoSuchMethodException("Task IME bounds accessor signature")
            }
        }

    fun get(task: Any): Any? {
        val wrapper = wrapperGetter.call(task) ?: return null
        val extension = extensionGetter.call(wrapper) ?: return null
        return imeBoundsGetter.call(extension)
    }

    private fun Class<*>.callable(name: String): Method =
        getMethod(name).also { it.isAccessible = true }

    private fun Method.call(receiver: Any): Any? =
        try {
            invoke(receiver)
        } catch (failure: InvocationTargetException) {
            // 反射会把目标异常包一层，这里还原，调用方才能按原类型处理。
            throw failure.targetException
        }
}
