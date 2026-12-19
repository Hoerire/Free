package io.github.hoerire.free.hook

import io.github.hoerire.free.log.ModuleLog
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.util.concurrent.ConcurrentHashMap
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.runtime.OemClasses

/**
 * 贴边挂机的贴边浮标列表同步：观察宿主贴边浮标列表的变化，转给可见性放行窗与省电豁免。
 *
 * - 用户点开贴边浮标（`startActivityByFloatInfo`）：打开可见性放行窗，随后的展开请求才不会被拒绝；
 * - 贴边浮标被摘掉（`removeFloatHandle`）：同样打开放行窗，并同步撤销该应用的省电豁免；
 * - 贴边浮标建立（`addFloatHandle`）：补挂省电豁免，不依赖接管判定重跑。
 */
internal class FloatKeepAliveFloatListSync(
    private val module: XposedModule,
    private val state: FloatKeepAliveState,
) {
    private val handleRemovedLogged = ConcurrentHashMap<String, Boolean>()

    /**
     * 用户点开贴边浮标时打开可见性放行窗，随后的可见性请求放行。
     *
     * 宿主把「点贴边浮标展开成窗口」也走 `startActivityByFloatInfo`，展开依赖一次
     * `setVisibleRequested(true)`。那次请求如果被「非游戏应用拒绝抬可见」拦掉，
     * 窗口就停在 always_hidden，屏幕上只剩任务快照。
     */
    fun installUnfloatObserver(classLoader: ClassLoader) {
        val controller =
            runCatching { classLoader.loadClass(OemClasses.FLOAT_HANDLE_CONTROLLER) }.getOrNull() ?: return
        val methods = FloatKeepAliveReflection.declaredMethodsNamed(controller, "startActivityByFloatInfo")
        if (methods.isEmpty()) {
            ModuleLog.warn("FLOAT_KEEP_ALIVE_NO_START_BY_FLOAT_INFO")
            return
        }
        methods.forEachIndexed { index, method ->
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.float_keep_alive.unfloat_" + index)
                .intercept { hookCall ->
                    if (state.effective) {
                        // 参数里不一定带任务号，拿不到时整段放行：
                        // 放行窗只覆盖「刚点开贴边浮标」这几秒，短剧换集不受影响。
                        val taskId = FloatKeepAliveReflection.taskIdFromArgs(hookCall.args)
                        state.markUnfloating(taskId)
                        ModuleLog.info("FLOAT_KEEP_ALIVE_UNFLOAT_OPEN_task" + taskId)
                    }
                    hookCall.proceed()
                }
        }
        ModuleLog.install("FLOAT_KEEP_ALIVE_UNFLOAT_HOOKED_" + methods.size)
    }

    /**
     * 贴边浮标被摘掉时打开可见性放行窗、同步省电豁免，并记一行任务号与原因码：
     * 息屏期间宿主如果摘掉贴边浮标，可以直接看到是哪一个任务、原因码是什么。
     * 公开入口只做转发，实际清场在内部入口执行，两个入口都挂。
     */
    fun installHandleObserver(classLoader: ClassLoader) {
        val floatClass =
            runCatching { classLoader.loadClass(OemClasses.FLOAT_HANDLE_CONTROLLER) }.getOrNull() ?: return
        val publicMethod =
            OemReflection.findMethod(
                floatClass,
                "removeFloatHandle",
                Int::class.javaPrimitiveType!!,
                Any::class.java,
                Boolean::class.javaPrimitiveType!!,
                Int::class.javaPrimitiveType!!,
            ) ?: return
        module
            .hook(publicMethod)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.float_keep_alive.handle_removed")
            .intercept { hookCall ->
                val taskId = hookCall.getArg(0) as? Int ?: -1
                val flag = hookCall.getArg(3) as? Int ?: -1
                state.markUnfloating(taskId)
                logHandleRemoved(taskId, flag, "public")
                runCatching { state.exemption.onFloatHandleRemoved(taskId) }
                hookCall.proceed()
            }
        OemReflection.findMethod(
            floatClass,
            "removeFloatHandleInner",
            Int::class.javaPrimitiveType!!,
            Boolean::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!,
        )?.let { inner ->
            module
                .hook(inner)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.float_keep_alive.handle_removed_inner")
                .intercept { hookCall ->
                    val taskId = hookCall.getArg(0) as? Int ?: -1
                    val flag = hookCall.getArg(2) as? Int ?: -1
                    state.markUnfloating(taskId)
                    logHandleRemoved(taskId, flag, "inner")
                    runCatching { state.exemption.onFloatHandleRemoved(taskId) }
                    hookCall.proceed()
                }
        }
    }

    private fun logHandleRemoved(taskId: Int, flag: Int, source: String) {
        if (handleRemovedLogged.putIfAbsent(taskId.toString() + "/" + source, true) != null) return
        ModuleLog.info("FLOAT_KEEP_ALIVE_HANDLE_REMOVED_task" + taskId + "_flag" + flag + "_" + source)
    }

    /** 贴边浮标建立时补挂省电豁免，不依赖接管判定重跑；依据见 [FloatKeepAliveExemption.onFloatHandleAdded]。 */
    fun installFloatHandleSync(classLoader: ClassLoader) {
        val controller =
            runCatching { classLoader.loadClass(OemClasses.FLOAT_HANDLE_CONTROLLER) }.getOrNull() ?: return
        val methods =
            FloatKeepAliveReflection.declaredMethodsNamed(controller, "addFloatHandle") +
                FloatKeepAliveReflection.declaredMethodsNamed(controller, "addFloatHandleImmediately")
        methods
            .distinctBy { it.parameterTypes.joinToString(",") { type -> type.name } }
            .forEachIndexed { index, method ->
                module
                    .hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.float_keep_alive.float_added_" + index)
                    .intercept { hookCall ->
                        if (state.effective) {
                            runCatching { state.exemption.onFloatHandleAdded(hookCall.args) }
                        }
                        hookCall.proceed()
                    }
            }
        ModuleLog.install("FLOAT_KEEP_ALIVE_FLOAT_ADD_HOOKED_" + methods.size)
    }
}
