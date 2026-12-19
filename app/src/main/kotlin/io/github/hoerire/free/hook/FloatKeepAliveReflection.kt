package io.github.hoerire.free.hook

import java.lang.reflect.Method
import io.github.hoerire.free.runtime.OemReflection

/**
 * 贴边挂机各守卫共用的反射读取：按方法名取全部重载、从调用参数里取任务号。
 *
 * 只做读取与查找，不做判断。宿主的签名随 ROM 版本变化，按方法名取全部重载再由调用方筛选，
 * 可以避免只挂一个固定签名时某台机器上守卫静默缺失。
 */
internal object FloatKeepAliveReflection {

    /**
     * 按方法名取全部重载，沿继承链向上收集。
     * 被子类覆写的方法会在子类与父类各出现一次，需要去重的调用方按参数列表自行处理。
     */
    fun declaredMethodsNamed(type: Class<*>, name: String): List<Method> {
        val found = ArrayList<Method>(4)
        var current: Class<*>? = type
        while (current != null) {
            for (method in current.declaredMethods) {
                if (method.name != name) continue
                runCatching { method.isAccessible = true }
                found.add(method)
            }
            current = current.superclass
        }
        return found
    }

    /** 依次读取参数对象的 `mTaskId`，返回第一个大于 0 的任务号；取不到返回 -1。 */
    fun taskIdFromArgs(args: List<Any?>): Int {
        for (arg in args) {
            val taskId = OemReflection.readField(arg, "mTaskId") as? Int ?: continue
            if (taskId > 0) return taskId
        }
        return -1
    }
}
