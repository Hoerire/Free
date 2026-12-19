package io.github.hoerire.free.hook

import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.platform.coloros.WindowMuteEvents
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.runtime.OemClasses

/**
 * 任务被移除时向长按静音投递「窗口已消失」事件。
 *
 * 关闭小窗走 `FlexibleTaskController` 的退场入口（事件在
 * [OutsideTapCloseHookInstaller] 中投递）；划掉任务、应用被杀、被系统清理等路径不走退场，
 * 任务直接从任务栈消失。若静音只依赖退场事件回收，上述情况会遗留永久静音，
 * 故在此补一路：`Task.removeImmediately()`（`removeIfPossible()` 内部亦调用它）。
 */
internal class WindowMuteHook(private val module: XposedModule) {

    fun install(classLoader: ClassLoader) {
        val taskClass =
            runCatching { classLoader.loadClass(OemClasses.TASK) }.getOrNull()
                ?: run {
                    ModuleLog.warn("WINDOW_MUTE_TASK_UNAVAILABLE", null)
                    return
                }
        var installed = 0
        for ((name, arity) in REMOVE_METHODS) {
            val method =
                runCatching {
                    taskClass.declaredMethods.firstOrNull {
                        it.name == name && it.parameterCount == arity
                    } ?: taskClass.methods.firstOrNull {
                        it.name == name && it.parameterCount == arity
                    }
                }.getOrNull() ?: continue
            installOn(method) || continue
            installed++
        }
        if (installed == 0) {
            ModuleLog.warn("WINDOW_MUTE_REMOVE_UNAVAILABLE", null)
        } else {
            ModuleLog.install("WINDOW_MUTE_REMOVAL_HOOK_INSTALLED_n" + installed)
        }
    }

    private fun installOn(method: java.lang.reflect.Method): Boolean =
        runCatching {
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.system.window_mute_removal_" + method.name + "_" + method.parameterCount)
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    val taskId = OemReflection.readField(hookCall.thisObject, "mTaskId") as? Int ?: -1
                    WindowMuteEvents.windowClosed(taskId)
                    proceeded
                }
            true
        }.getOrElse { exception ->
            ModuleLog.warn("WINDOW_MUTE_REMOVAL_HOOK_FAILED_" + method.name, exception)
            false
        }

    private companion object {
        /** Task 的移除入口；ColorOS 16 是 0 参的 removeImmediately。 */
        val REMOVE_METHODS =
            listOf(
                "removeImmediately" to 0,
                "removeImmediately" to 1,
                "removeIfPossible" to 0,
            )
    }
}
