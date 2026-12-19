package io.github.hoerire.free.hook.launch

import io.github.hoerire.free.runtime.ModuleEnvironmentState
import io.github.hoerire.free.runtime.OemClasses
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.platform.coloros.ColorOsPlatform
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Field
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 贴边浮标同时保留的个数（设置项「贴边数量」）。
 *
 * 上限由 `FloatHandleController#getLimitMaxFloatNum()` 返回，字段 `mLimitMaxFloatNum`
 * 在 `loadResource()` 中按机型硬编码：手机 2 个。该 getter 很可能被内联；因此除改写返回值外，
 * 还在新增贴边浮标入口 `updateInfoMapForAdd` 中先将缓存字段改为设置值，两条路径任一命中即可。
 *
 * 字段改写前记录控制器实例的系统原值：模块关闭、前台被排除或设置关闭时，getter 与新增入口
 * 均将字段还原为原值，配置监听亦在关闭时同步还原，避免残留上限继续生效。
 */
internal class FloatHandleLimitHook(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
    private val environment: ModuleEnvironmentState? = null,
) {
    private var limitField: Field? = null
    private val reported = AtomicBoolean(false)
    private val restoredLogged = AtomicBoolean(false)

    /** 已改写字段的控制器实例 → 首次改写前的系统原值；读写均在自身锁内。 */
    private val patchedOriginals = WeakHashMap<Any, Int>()

    fun install(classLoader: ClassLoader) {
        // 贴边数量只在 ColorOS 16+ 启用：ColorOS 15 不接管系统贴边浮标数量上限。
        if (!ColorOsPlatform.isDockingSupported) {
            ModuleLog.info("FLOAT_HANDLE_LIMIT_SKIPPED_UNSUPPORTED_ROM")
            return
        }
        val controller =
            runCatching { classLoader.loadClass(OemClasses.FLOAT_HANDLE_CONTROLLER) }.getOrNull()
        if (controller == null) {
            ModuleLog.warn("FLOAT_HANDLE_CLASS_MISSING", null)
            return
        }
        val getter =
            controller.declaredMethods.firstOrNull {
                it.name == "getLimitMaxFloatNum" && it.parameterCount == 0 &&
                    it.returnType == Int::class.javaPrimitiveType
            }
        val addPath =
            controller.declaredMethods.firstOrNull {
                it.name.contains("updateInfoMapForAdd") && it.parameterCount == 1
            }
        if (getter == null && addPath == null) {
            ModuleLog.warn("FLOAT_HANDLE_NO_ENTRY_" + controller.declaredMethods.size, null)
            return
        }
        if (getter != null) {
            runCatching {
                getter.apply { isAccessible = true }
                module.hook(getter)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.floathandle.max")
                    .intercept { hookCall ->
                        val proceeded = hookCall.proceed()
                        val wanted = wantedLimit()
                        if (wanted == null) {
                            // 设置关闭或被排除时还原字段，并返回系统原值。
                            val original = restoreOriginal(hookCall.thisObject)
                            return@intercept if (proceeded is Int && original != null) original else proceeded
                        }
                        if (proceeded is Int && proceeded != wanted) wanted else proceeded
                    }
            }.onFailure { ModuleLog.warn("FLOAT_HANDLE_HOOK_FAILED_getter", it) }
        }
        if (addPath != null) {
            runCatching {
                addPath.apply { isAccessible = true }
                module.hook(addPath)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.floathandle.add")
                    .intercept { hookCall ->
                        val instance = hookCall.thisObject
                        val wanted = wantedLimit()
                        if (instance != null) {
                            if (wanted == null) {
                                restoreOriginal(instance)
                            } else {
                                applyLimit(instance, wanted)
                            }
                        }
                        hookCall.proceed()
                    }
            }.onFailure { ModuleLog.warn("FLOAT_HANDLE_HOOK_FAILED_add", it) }
        }
        ModuleLog.install("FLOAT_HANDLE_LIMIT_INSTALLED_" + (if (getter != null) 1 else 0) + (if (addPath != null) 1 else 0))
        // 设置热切换：模块关闭或前台被排除时，将已改写的字段同步还原为系统原值。
        runCatching {
            configuration.observe { snapshot ->
                val active = snapshot.enabled && environment?.isForegroundExcluded() != true
                if (!active) restoreAllPatched()
            }
        }.onFailure { ModuleLog.warn("FLOAT_HANDLE_LIMIT_OBSERVE_FAILED", it) }
    }

    /** 将缓存字段改写为设置值；首次改写前记录系统原值，供还原使用。 */
    private fun applyLimit(instance: Any, wanted: Int) {
        val field = limitFieldOf(instance) ?: return
        synchronized(patchedOriginals) {
            val current = runCatching { field.getInt(instance) }.getOrNull() ?: return
            if (current == wanted) return
            if (!patchedOriginals.containsKey(instance)) patchedOriginals[instance] = current
            runCatching { field.setInt(instance, wanted) }
                .onSuccess {
                    if (reported.compareAndSet(false, true)) {
                        ModuleLog.info("FLOAT_HANDLE_LIMIT_PATCH_" + current + "_TO_" + wanted)
                    }
                }
        }
    }

    /** 将实例字段还原为系统原值；未改写过的实例忽略，返回记录的原值。 */
    private fun restoreOriginal(instance: Any?): Int? {
        if (instance == null) return null
        synchronized(patchedOriginals) {
            val original = patchedOriginals[instance] ?: return null
            val field = limitFieldOf(instance) ?: return original
            val current = runCatching { field.getInt(instance) }.getOrNull()
            if (runCatching { field.setInt(instance, original) }.isSuccess) {
                patchedOriginals.remove(instance)
                if (restoredLogged.compareAndSet(false, true)) {
                    ModuleLog.info("FLOAT_HANDLE_LIMIT_RESTORE_" + (current ?: -1) + "_TO_" + original)
                }
            }
            return original
        }
    }

    /** 同步还原全部已改写实例。 */
    private fun restoreAllPatched() {
        val instances = synchronized(patchedOriginals) { patchedOriginals.keys.toList() }
        for (instance in instances) restoreOriginal(instance)
    }

    /** 当前应当生效的上限；模块关闭或前台被排除时保持系统原值。 */
    private fun wantedLimit(): Int? {
        if (!ColorOsPlatform.isDockingSupported) return null
        val settings = configuration.snapshot
        // 贴边浮标不受「启用交互」总开关管理，仅跟随模块总开关。
        if (!settings.enabled) return null
        if (environment?.isForegroundExcluded() == true) return null
        return settings.floatHandleMaxCountEffective
    }

    private fun limitFieldOf(instance: Any?): Field? {
        limitField?.let { return it }
        val clazz = instance?.javaClass ?: return null
        var type: Class<*>? = clazz
        var found: Field? = null
        while (type != null && type != Any::class.java && found == null) {
            val candidates = type.declaredFields.filter {
                it.type == Int::class.javaPrimitiveType && !java.lang.reflect.Modifier.isStatic(it.modifiers)
            }
            found =
                candidates.firstOrNull { it.name.equals("mLimitMaxFloatNum", ignoreCase = true) }
                    ?: candidates.firstOrNull {
                        val name = it.name.lowercase()
                        name.contains("limit") && name.contains("max") && name.contains("float")
                    }
            type = type.superclass
        }
        val resolved = found ?: return null
        if (runCatching { resolved.isAccessible = true }.isFailure) return null
        limitField = resolved
        return resolved
    }
}
