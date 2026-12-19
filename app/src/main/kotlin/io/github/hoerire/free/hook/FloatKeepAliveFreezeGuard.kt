package io.github.hoerire.free.hook

import io.github.hoerire.free.logic.FloatKeepAliveFreezeMatch
import io.github.hoerire.free.log.ModuleLog
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap

/**
 * 贴边挂机的冻结守卫：保活的贴边浮标应用在息屏后不被冻结。
 *
 * Hans 的自定义白名单与 `secure no_frozen` 在 ColorOS 17 上不足以保证不冻结：
 * 贴边加息屏后 Hans 仍可能带着应用走 `freeze` 场景 `LcdOff`。这里在两个层面直接拦下冻结调用：
 * Hans 管理器里的 `freeze*` 方法，以及最终执行冻结的底层入口（`Process.setProcessFrozen`、
 * `CachedAppOptimizer.freezeProcess`）。参数里出现保活应用的 uid、pid 或包名即跳过这一次冻结。
 *
 * 开关关闭后不再豁免：只按「任务是否被接管过」判断，会让关闭贴边挂机后已贴边的任务继续跳过冻结。
 */
internal class FloatKeepAliveFreezeGuard(
    private val module: XposedModule,
    private val state: FloatKeepAliveState,
) {
    private val hansFreezeCallLogged = ConcurrentHashMap<String, Boolean>()

    /**
     * 挂 Hans 管理器及其内部类里所有 `freeze*` 方法。
     * 返回 void 的方法命中时跳过；返回其它类型的方法无法用跳过表达结果，命中时只记一行。
     * 另挂 Hans 自己的「持有 wakelock 就免冻」判定：保活应用一律当免冻处理。
     */
    fun installHansGuard(classLoader: ClassLoader) {
        val outer = runCatching { classLoader.loadClass(HANS_MANAGER_CLASS) }.getOrNull() ?: return
        val types = ArrayList<Class<*>>(4)
        types.add(outer)
        runCatching { outer.declaredClasses.forEach { types.add(it) } }
        val methods = ArrayList<Method>(32)
        val names = ArrayList<String>(32)
        for (type in types) {
            for (method in type.declaredMethods) {
                if (!FloatKeepAliveFreezeMatch.isHansFreezeMethod(method.name.lowercase())) continue
                runCatching { method.isAccessible = true }
                methods.add(method)
                names.add(method.name + "(" + method.parameterTypes.joinToString(",") { it.simpleName } + ")")
            }
        }
        if (methods.isEmpty()) {
            ModuleLog.warn("FLOAT_KEEP_ALIVE_NO_HANS_FREEZE")
            return
        }
        ModuleLog.info("FLOAT_KEEP_ALIVE_HANS_FREEZE_METHODS_" + names.take(40).joinToString("|"))
        methods.forEachIndexed { index, method ->
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.hans.freeze_" + index)
                .intercept { hookCall ->
                    if (!state.effective) {
                        return@intercept hookCall.proceed()
                    }
                    runCatching { logHansFreezeCall(method.name, hookCall.args) }
                    val kept = state.keptFloatIdentities()
                    val packages = state.keptFloatPackages().toSet()
                    val hit =
                        hookCall.args.any { argument ->
                            FloatKeepAliveFreezeMatch.hitsHansArgument(argument, kept, packages)
                        }
                    if (hit) {
                        ModuleLog.info("FLOAT_KEEP_ALIVE_HANS_FREEZE_HIT_" + method.name)
                        if (method.returnType == Void.TYPE) {
                            logHansFreezeSkipped(method.name)
                            null
                        } else {
                            hookCall.proceed()
                        }
                    } else {
                        hookCall.proceed()
                    }
                }
        }
        ModuleLog.install("FLOAT_KEEP_ALIVE_HANS_FREEZE_HOOKED_" + methods.size)
        val exempt =
            types.flatMap { it.declaredMethods.asList() }.filter {
                FloatKeepAliveFreezeMatch.isHansWakelockExemptMethod(
                    it.name,
                    returnsBoolean = it.returnType == Boolean::class.javaPrimitiveType,
                    parameterCount = it.parameterCount,
                )
            }
        exempt.forEach { method ->
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.hans.exempt_" + method.name.hashCode())
                .intercept { hookCall ->
                    if (!state.effective) {
                        return@intercept hookCall.proceed()
                    }
                    val uid = hookCall.getArg(0) as? Int ?: -1
                    if (uid in state.keptFloatIdentities()) true else hookCall.proceed()
                }
        }
    }

    /**
     * 兜底：直接拦住真正执行冻结的底层入口。
     * Hans 那层的判断（白名单、wakelock 豁免）不足以保证不冻结，冻结最终要落到
     * `Process.setProcessFrozen` 或 `CachedAppOptimizer.freezeProcess`，因此这一层同样按 uid、pid 识别保活应用。
     */
    fun installLowLevelGuard(classLoader: ClassLoader) {
        var hooked = 0
        for (className in LOW_FREEZE_CLASSES) {
            val type = runCatching { classLoader.loadClass(className) }.getOrNull() ?: continue
            for (method in type.declaredMethods) {
                if (!FloatKeepAliveFreezeMatch.isLowLevelFreezeMethod(method.name.lowercase())) continue
                if (!FloatKeepAliveFreezeMatch.isGuardableReturnType(method.returnType)) continue
                runCatching { method.isAccessible = true }
                runCatching {
                    module
                        .hook(method)
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .setId("free.low_freeze_" + className.hashCode() + "_" + method.name.hashCode())
                        .intercept { hookCall ->
                            if (!state.effective) {
                                return@intercept hookCall.proceed()
                            }
                            val kept = state.keptFloatIdentities()
                            val hit = hookCall.args.any { argument ->
                                FloatKeepAliveFreezeMatch.hitsLowLevelArgument(argument, kept)
                            }
                            if (hit) {
                                ModuleLog.info("FLOAT_KEEP_ALIVE_LOW_FREEZE_SKIPPED_" + method.name)
                                if (method.returnType == Boolean::class.javaPrimitiveType) false else null
                            } else {
                                hookCall.proceed()
                            }
                        }
                }
                hooked++
            }
        }
        ModuleLog.install("FLOAT_KEEP_ALIVE_LOW_FREEZE_HOOKED_" + hooked)
    }

    /** 每个方法第一次被调用时打一行方法名与参数摘要，用来确认真正的冻结入口。 */
    private fun logHansFreezeCall(methodName: String, args: List<Any?>) {
        if (hansFreezeCallLogged.putIfAbsent(methodName, true) != null) return
        val summary = FloatKeepAliveFreezeMatch.summarize(args)
        ModuleLog.info("FLOAT_KEEP_ALIVE_HANS_FREEZE_CALL_" + methodName + "_" + summary)
    }

    private fun logHansFreezeSkipped(methodName: String) {
        ModuleLog.info("FLOAT_KEEP_ALIVE_HANS_FREEZE_SKIPPED_" + methodName)
    }

    private companion object {
        /** ColorOS 的 Hans 冻结管理器。 */
        const val HANS_MANAGER_CLASS = "com.android.server.am.OplusHansManager"

        /** 真正执行冻结的底层类。 */
        val LOW_FREEZE_CLASSES = listOf("android.os.Process", "com.android.server.am.CachedAppOptimizer")
    }
}
