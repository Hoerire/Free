package io.github.hoerire.free.hook.launch

import io.github.hoerire.free.log.ModuleLog
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.runtime.OemClasses
import io.github.hoerire.free.platform.coloros.freeform.BubbleDemotionGuard
import io.github.hoerire.free.runtime.ModuleEnvironmentState
import io.github.hoerire.free.platform.coloros.core.ColorOsPlatform
import java.lang.reflect.Field
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.hook.system.ZoomLaunchMoment
import io.github.hoerire.free.logic.window.ZoomLaunchInjectMemory
import io.github.hoerire.free.logic.window.ZoomLaunchInjectPolicy
import io.github.hoerire.free.logic.window.ZoomLaunchLog
import io.github.hoerire.free.logic.window.ZoomLaunchPreemptPolicy
import io.github.hoerire.free.logic.window.ZoomLaunchReason
import io.github.hoerire.free.logic.window.ZoomLaunchRequest
import io.github.hoerire.free.logic.window.ZoomLaunchRules
import io.github.hoerire.free.platform.coloros.core.OplusZoomWindow
import android.content.ComponentName
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.UserHandle
import io.github.hoerire.free.config.CallNotificationGuard
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.logic.sidebar.SidebarToolUserIds
import io.github.hoerire.free.log.VerboseLog
import android.content.Context
import android.content.pm.ApplicationInfo
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.logic.window.ZoomLaunchHost
import io.github.hoerire.free.logic.window.ZoomLaunchNoticeScene
import android.provider.Settings
import io.github.hoerire.free.platform.coloros.freeform.ColorOsFreeformRuntime
import android.os.Handler

/**
 * 解除系统对小窗的应用准入与数量限制。
 *
 * 判定分布于三个系统类：
 * - FlexibleWindowManagerService#isSupportFlexibleWindow 与 getMaxWinNum：服务端接口，
 *   数量上限由此返回；
 * - FlexibleTaskController#isSupportFlexibleWindow：决定任务能否进入小窗；
 * - FlexibleWindowUtils#isSupportFlexibleWindow：按 Intent 与 ActivityInfo 判定的底层实现，
 *   界面提示「当前应用未支持小窗」由该处产生。
 *
 * 三个类需同时放行，任一遗漏仍会按原厂黑名单拦截。
 *
 * ColorOS 17 的数量判据是两路取大（FlexibleTaskController#handleExceedLimitFlexibleTask）：
 *
 *     shouldChangeToFloatSize = max(0, allVisibleWindowSize - maxNum)
 *                        与  max(0, flexibleTasks.size() - maxFlexibleTaskNum)  取大
 *
 * 前者由 [installEvictionCeilingRelief] 接管；后者由 getMaxFlexibleTaskNum 的覆盖给出设置值。
 * 「总可见窗口上限」maxNum 来自 FlexibleWindowManagerService#getMaxWinNum(1)，本机为 4，
 * 其将全屏任务、迷你窗、分屏选择均计入「可见数」。设置 ≤ 4 时两路不冲突；
 * 一旦超过 5，前一路即会替用户驱逐窗口，此为「上限拉到 10 不生效」的实际原因。
 *
 * installCachedLimitSync 兼容仍持有 maxFlexibleTaskNum 缓存字段的固件。
 * 本机 ColorOS 17 将该值保存在局部变量中，字段同步不适用，数量改写由上述方法钩子处理。
 */
internal class FlexibleWindowLimitHook(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
    private val environment: io.github.hoerire.free.runtime.ModuleEnvironmentState? = null,
) {
    fun install(classLoader: ClassLoader) {
        var total = 0
        total += installOn(classLoader, MANAGER_CLASS)
        total += installOn(classLoader, CONTROLLER_CLASS)
        total += installOn(classLoader, UTILS_CLASS)
        val cached = installCachedLimitSync(classLoader)
        val ceiling = installEvictionCeilingRelief(classLoader)
        // 使用 ModuleLog.install：不受「诊断模式」开关影响，开机时每个进程仅保留此行；
        // 厂商修改接口名亦可由此看出。
        ModuleLog.install("ZOOM_LIMIT_INSTALLED_" + total + "_cache" + cached + "_ceiling" + ceiling)
        // 开机那行常常随缓冲区轮转丢掉，第一次开小窗时再补一份完整小结。
        pendingReport =
            "ZOOM_LIMIT_SUMMARY_sdk" + android.os.Build.VERSION.SDK_INT +
                "_hooks" + total + "_cache" + cached + "_ceiling" + ceiling
    }

    /** 待补打的小结；首次命中任意小窗钩子时输出一次。 */
    private var pendingReport: String? = null
    private val graceReported = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun flushPendingReport() {
        val report = pendingReport ?: return
        pendingReport = null
        ModuleLog.info(report)
    }

    private fun installOn(classLoader: ClassLoader, className: String): Int {
        val target =
            try {
                classLoader.loadClass(className)
            } catch (caught: ClassNotFoundException) {
                ModuleLog.warn("ZOOM_LIMIT_CLASS_MISSING_" + shortName(className), caught)
                return 0
            } catch (caught: LinkageError) {
                ModuleLog.warn("ZOOM_LIMIT_CLASS_LINKAGE_" + shortName(className), caught)
                return 0
            }
        var count = 0
        val matched = ArrayList<String>(6)
        target.declaredMethods.forEach { method ->
            val isSupport =
                method.name == "isSupportFlexibleWindow" &&
                    method.returnType == Boolean::class.javaPrimitiveType
            // getMaxWinNum 为"总可见窗口上限"，系统的超限判定
            // shouldChangeToFloatSize = max(0, allVisibleWindowSize - maxNum) 即由其计算。
            // 不得将其改为用户设置值：一个全屏应用 + 一个合规小窗即会立即判定超限。
            // 17 上放行它，改由 installEvictionCeilingRelief 在裁决入口就地抬高参数；
            // 该路径不可单独点名挂载它，否则 isMaxNumGetter 的排除会失效。
            val isMaxNumLike = isMaxNumGetter(method)
            if (!isSupport && !isMaxNumLike) return@forEach
            matched.add(method.name + "/" + method.parameterCount)
            method.apply { isAccessible = true }
            val hookId =
                "free.limit." + shortName(className) + "." + method.name + "." + method.parameterCount
            runCatching {
                module
                    .hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId(hookId)
                    .intercept { hookCall ->
                        // 两个子功能各自独立生效：数量上限与应用准入互不依赖。
                        // 排除列表内的应用在前台时整体让行，保持系统原值。
                        val settings = configuration.snapshot
                        // 先让链继续（系统与其他模块都有机会参与），再决定是否覆盖返回值，
                        // 关闭本功能时原样返回，不与其它模块争抢。
                        flushPendingReport()
                        val proceeded = hookCall.proceed()
                        if (!settings.zoomInteractionActive || environment?.isForegroundExcluded() == true) {
                            proceeded
                        } else if (isMaxNumLike) {
                            // 上限取用户设置值：让系统自己在超限时触发退场事务。
                            // 系统把全屏任务也计入可见数，会误判超限；该误判在
                            // OutsideTapCloseEvictionHook 的 determineFlexibleTaskToExit 闸门中
                            // 按真实浮动窗口条数拦截；真超限时将驱逐对象换成台账最旧的窗口。
                            // 模块不自行关窗：自行关闭脱离系统 transition，做不到同帧。
                            // 迷你窗不占用「小窗数量」额度：上限 = 设置值 + 迷你窗数。
                            // 仅 17 的语义为"浮动窗口上限"，16 为"总可见窗口上限"，
                            // 后者不叠加，避免将全屏任务计入额度。
                            // 气泡将旧窗口退为迷你窗时，系统可能仍按旧状态计算一次数量；
                            // 该过渡期临时多放一个，避免刚创建的新窗口被当作超限对象。
                            val grace = if (BubbleDemotionGuard.recent()) 1 else 0
                            val override =
                                settings.zoomMaxWindowCountEffective + grace +
                                    if (android.os.Build.VERSION.SDK_INT >= 37) miniWindowCount() else 0
                            if (maxWinNumReported.compareAndSet(false, true)) {
                                ModuleLog.info("ZOOM_LIMIT_MAXNUM_FIRST_" + shortName(target.name) + "." +
                                        method.name + "/" + method.parameterCount +
                                        "_" + proceeded + "_TO_" + override)
                                ModuleLog.info("ZOOM_LIMIT_MAXNUM_FIELDS_" + reportIntFields(hookCall.thisObject))
                            }
                            override
                        } else if (settings.zoomAllowAnyAppEffective) {
                            // 解除限制仅对应用生效：系统分享面板 / 选择器保持系统原判，
                            // 否则系统会认为"该界面支持小窗"，将分享开成小窗。
                            if (isSystemSheet(hookCall.args)) proceeded else true
                        } else {
                            proceeded
                        }
                    }
                count++
            }.onFailure {
                ModuleLog.warn("ZOOM_LIMIT_HOOK_FAILED_" + hookId, it)
            }
        }
        if (count > 0) {
            // 命中列表常开一行：厂商换接口名后，据此确认改动到底挂到了哪些方法。
            ModuleLog.info("ZOOM_LIMIT_METHODS_" + shortName(className) + "_" + matched.joinToString(","))
        }
        if (count == 0) {
            // 零命中必须常开一行：厂商改了接口名时，只有这里能看出来。
            ModuleLog.warn("ZOOM_LIMIT_NO_METHOD_" + shortName(className) + "_" + candidateNames(target))
        }
        io.github.hoerire.free.log.ModuleLog.debug(TAG) { "ZOOM_LIMIT_CLASS_DONE_" + shortName(className) + "_" + count }
        return count
    }

    /**
     * 把「上限」写进 FlexibleTaskController 的缓存字段。
     *
     * 挂载于超限裁决入口（updateTaskMaxNum*）：进入方法前修改字段，方法内读到的新值即
     * 用户设置的个数。ColorOS 16 若无该路径则不挂载，行为不受影响。
     */
    private fun installCachedLimitSync(classLoader: ClassLoader): Int {
        val target =
            try {
                classLoader.loadClass(CONTROLLER_CLASS)
            } catch (_: ClassNotFoundException) {
                return 0
            } catch (_: LinkageError) {
                return 0
            }
        var count = 0
        target.declaredMethods.forEach { method ->
            if (!method.name.contains("updateTaskMaxNum")) return@forEach
            method.apply { isAccessible = true }
            val hookId = "free.limit.cache." + method.name + "." + method.parameterCount
            runCatching {
                module
                    .hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId(hookId)
                    .intercept { hookCall ->
                        val settings = configuration.snapshot
                        if (settings.zoomInteractionActive && environment?.isForegroundExcluded() != true) {
                            // 调用方只传设置基数；迷你窗数与气泡过渡宽限统一在 applyCachedLimit 内叠加。
                            applyCachedLimit(hookCall.thisObject, settings.zoomMaxWindowCountEffective)
                        }
                        hookCall.proceed()
                    }
                count++
            }.onFailure {
                ModuleLog.warn("ZOOM_LIMIT_CACHE_HOOK_FAILED_" + hookId, it)
            }
        }
        if (count == 0 && android.os.Build.VERSION.SDK_INT >= 37) {
            // 仅 17 需要该路径；16 上找不到属正常，不输出日志。
            ModuleLog.warn("ZOOM_LIMIT_CACHE_NO_ENTRY_" + shortName(CONTROLLER_CLASS))
        }
        return count
    }

    /**
     * 使「小窗数量」仅由设置值决定，不被系统的「总可见窗口上限」提前截断。
     *
     * 挂 [FlexibleTaskController#handleExceedLimitFlexibleTask]，参数固定为
     * （allVisibleWindowSize, flexibleTasks, maxNum, maxFlexibleTaskNum, reason, currentTask）。
     * 方法里的退场个数是
     *
     *     max(0, allVisibleWindowSize - maxNum)  与  flexibleTasks.size - maxFlexibleTaskNum  取大
     *
     * maxNum 是系统的「总可见窗口上限」（本机 4），把全屏任务、迷你窗、分屏选择一起算进
     * 「可见数」。用户设置描述「同时可开几个普通小窗」，两者语义不同：设置 1~4 时
     * 前一项不触发，超过 5 即会替用户驱逐窗口，「上限拉到 10 不生效」即由此而来。
     *
     * 此处仅在调用前将 maxNum 抬至不低于当前可见数，使前一项恒为 0；数量完全交给
     * maxFlexibleTaskNum（= 设置值 + 迷你窗数 + 过渡宽限，见 getMaxFlexibleTaskNum 的覆盖）。
     * 仅修改这一个入参，系统的其它判定（驱逐对象、退至何处、动画、同包去重）均不变。
     */
    private fun installEvictionCeilingRelief(classLoader: ClassLoader): Int {
        val target =
            try {
                classLoader.loadClass(CONTROLLER_CLASS)
            } catch (_: ClassNotFoundException) {
                return 0
            } catch (_: LinkageError) {
                return 0
            }
        val method =
            target.declaredMethods.firstOrNull { candidate ->
                candidate.name == "handleExceedLimitFlexibleTask" &&
                    candidate.parameterTypes.size == 6 &&
                    candidate.parameterTypes[0] == Int::class.javaPrimitiveType &&
                    candidate.parameterTypes[2] == Int::class.javaPrimitiveType
            } ?: run {
                // 零命中必须留下痕迹：厂商改名后「数量上限」会静默退回系统值。
                ModuleLog.warn("ZOOM_LIMIT_CEILING_NO_METHOD_" + shortName(CONTROLLER_CLASS))
                return 0
            }
        method.apply { isAccessible = true }
        val hookId = "free.limit.ceiling." + method.name + "." + method.parameterCount
        return runCatching {
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId(hookId)
                .intercept { hookCall ->
                    val settings = configuration.snapshot
                    if (!settings.zoomInteractionActive || environment?.isForegroundExcluded() == true) {
                        return@intercept hookCall.proceed()
                    }
                    val visible = hookCall.getArg(0) as? Int ?: return@intercept hookCall.proceed()
                    val maxNum = hookCall.getArg(2) as? Int ?: return@intercept hookCall.proceed()
                    if (visible <= maxNum) return@intercept hookCall.proceed()
                    val raised = Math.max(maxNum, visible)
                    if (ceilingReported.compareAndSet(false, true)) {
                        // 每个进程仅报告首次出现：该条一旦出现，说明设置值确实被总可见上限限制。
                        ModuleLog.info(
                            "ZOOM_LIMIT_CEILING_RAISED_" + maxNum + "_TO_" + raised +
                                "_visible" + visible + "_limit" + settings.zoomMaxWindowCountEffective,
                        )
                    }
                    val args = hookCall.args.toTypedArray()
                    args[2] = raised
                    hookCall.proceed(args)
                }
            1
        }.onFailure {
            ModuleLog.warn("ZOOM_LIMIT_CEILING_HOOK_FAILED_" + hookId, it)
        }.getOrDefault(0)
    }

    /**
     * 上限类 getter：无参、返回 int、名字里带 max 且带 num/count。
     *
     * 排除宽高尺寸类（MAX_FLEXIBLE_TASK_WIDTH 那种），避免误改绘制参数。
     */
    private fun isMaxNumGetter(method: java.lang.reflect.Method): Boolean {
        if (method.returnType != Int::class.javaPrimitiveType) return false
        // 0 参是 Utils 上的静态入口，1 参是服务上按场景取值的实例入口
        // （ColorOS 16 的 FlexibleWindowManagerService#getMaxWinNum(int scenario)）。
        // ColorOS 16 的静态入口可能被 ART 内联，因此同时覆盖其转发的服务实例入口。
        if (method.parameterCount > 1) return false
        val name = method.name.lowercase()
        if (!name.startsWith("get")) return false
        // getMaxWinNum 是"总可见窗口上限"（全屏任务也算），系统的超限判定里
        // shouldChangeToFloatSize = max(0, allVisibleWindowSize - maxNum) 即由它计算。
        // 将其改为设置值会使「一个全屏应用 + 一个合规小窗」立即判定超限，
        // 菜单一出现即收掉小窗；「无条件加一」仅为抵消该偏差的补丁。
        // 此处仅修改浮动上限，总可见上限保持系统默认。
        // ColorOS 16 以 getMaxWinNum 作为数量判据；
        // 17 改为「总可见窗口上限」并将全屏任务计入，修改它会使
        // 「一个全屏应用 + 一个合规小窗」立即判超限，因此 17 上不修改其返回值，
        // 由 installEvictionCeilingRelief 仅在超出裁决时抬高参数。
        if (name == "getmaxwinnum") return android.os.Build.VERSION.SDK_INT < 37
        if (!name.contains("max")) return false
        if (!name.contains("num") && !name.contains("count")) return false
        if (name.contains("width") || name.contains("height") || name.contains("size")) return false
        return true
    }

    /** 一次性列出实例上的整数字段，用来找 maxFlexibleTaskNum 这类缓存值。 */
    private fun reportIntFields(target: Any?): String {
        if (target == null) return "NO_TARGET"
        val report = StringBuilder()
        var type: Class<*>? = target.javaClass
        while (type != null && type != Any::class.java) {
            for (field in type.declaredFields) {
                if (field.type != Int::class.javaPrimitiveType) continue
                if (java.lang.reflect.Modifier.isStatic(field.modifiers)) continue
                val accessible = runCatching { field.isAccessible = true }.isSuccess
                if (!accessible) continue
                val value = runCatching { field.getInt(target) }.getOrNull() ?: continue
                if (report.isNotEmpty()) report.append(',')
                report.append(field.name).append('=').append(value)
                if (report.length > 380) return report.toString()
            }
            type = type.superclass
        }
        return target.javaClass.simpleName + "_" + report
    }

    /** 每个进程只报一次，避免每次裁决都刷日志。 */
    private val maxWinNumReported = java.util.concurrent.atomic.AtomicBoolean(false)

    /** 控制器实例：从 updateTaskMaxNum 的钩子里记下来，供统计迷你窗数量用。 */
    @Volatile private var controllerRef: Any? = null
    private val cacheReported = java.util.concurrent.atomic.AtomicBoolean(false)

    /** 总可见上限被抬高的第一次：每个进程只报一次，避免超限裁决时刷屏。 */
    private val ceilingReported = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * 一次性把控制器里所有 max/num 相关的整数字段打出来。
     *
     * 17 上窗口上限缓存于某个字段中，只有确认真实字段名与值，才能判断应修改哪一个。
     */
    private fun reportCachedFields(target: Any?, wanted: Int) {
        if (target == null) {
            ModuleLog.info("ZOOM_LIMIT_CACHE_FIELDS_NO_TARGET")
            return
        }
        val report = StringBuilder()
        var type: Class<*>? = target.javaClass
        while (type != null && type != Any::class.java) {
            for (field in type.declaredFields) {
                if (field.type != Int::class.javaPrimitiveType) continue
                val name = field.name
                val lowered = name.lowercase()
                if (!lowered.contains("max") && !lowered.contains("num")) continue
                val accessible = runCatching { field.isAccessible = true }.isSuccess
                if (!accessible) continue
                val value = runCatching { field.getInt(target) }.getOrNull() ?: continue
                if (report.isNotEmpty()) report.append(',')
                report.append(name).append('=').append(value)
                if (report.length > 400) break
            }
            type = type.superclass
        }
        ModuleLog.info("ZOOM_LIMIT_CACHE_FIELDS_" + target.javaClass.simpleName + "_WANT_" + wanted + "_" + report)
    }

    /** 按类缓存候选字段，避免每次裁决都重新扫描反射。 */
    private val limitFields = java.util.concurrent.ConcurrentHashMap<Class<*>, List<java.lang.reflect.Field>>()

    /**
     * 写入缓存上限：入参 [base] 为设置值基数，迷你窗数与气泡过渡宽限统一在此叠加。
     *
     * 迷你窗不占额度；仅 17 的「浮动窗口上限」语义计入迷你窗数，16 不叠加。
     * 气泡退迷你后的过渡期再临时多放一个。
     */
    private fun applyCachedLimit(target: Any?, base: Int) {
        if (target == null) return
        controllerRef = target
        val extra =
            (if (android.os.Build.VERSION.SDK_INT >= 37) miniWindowCount() else 0) +
                (if (BubbleDemotionGuard.recent()) 1 else 0)
        val capped = base + extra
        if (extra > 0 && graceReported.compareAndSet(false, true)) {
            ModuleLog.debug { "ZOOM_LIMIT_EXTRA_" + extra + "_TO_" + capped }
        }
        if (cacheReported.compareAndSet(false, true)) {
            reportCachedFields(target, capped)
        }
        val fields =
            limitFields.getOrPut(target.javaClass) { collectLimitFields(target.javaClass) }
        for (field in fields) {
            val current = runCatching { field.getInt(target) }.getOrNull() ?: continue
            if (current == capped) continue
            if (runCatching { field.setInt(target, capped) }.isSuccess) {
                io.github.hoerire.free.log.ModuleLog.debug(TAG) {
                    "ZOOM_LIMIT_CACHE_PATCHED_" + field.name + "_" + current + "_TO_" + capped
                }
            }
        }
    }

    /**
     * 迷你窗数量：它们不占「小窗数量」额度。
     *
     * 需要「1 个小窗 + 若干迷你窗」共存：迷你窗为收起态，不应挤占普通小窗额度。
     * 因此上限 = 设置值 + 迷你窗数；系统自身的溢出裁决取得即该值，
     * 纯迷你场景不会触发驱逐，普通小窗数量仍按设置值限制。
     *
     * **必须实时统计，不可缓存**：迷你窗转回普通小窗的瞬间若仍按"其仍属迷你"
     * 给出上限 设置值+1，系统即判不超限、不收窗，导致新旧两个普通小窗同时存在，
     * 新窗口被旧窗口覆盖。此处每次调用均重新计数（系统仅在启动/切换时查询，开销可忽略）。
     */
    private fun miniWindowCount(): Int =
        runCatching {
            val controller = controllerRef ?: return 0
            val method =
                io.github.hoerire.free.runtime.OemReflection.requireMethod(
                    controller.javaClass,
                    "getAllFlexibleTask",
                    1,
                )
            val tasks = method.invoke(controller, 0) as? List<*> ?: return 0
            val mini = io.github.hoerire.free.platform.coloros.freeform.ColorOsFlexibleWindowState.MINI
            tasks.count {
                io.github.hoerire.free.platform.coloros.freeform.ColorOsFlexibleWindowState.zoomStateOf(it) == mini
            }
        }.getOrDefault(0)

    /** 找出控制器里缓存上限的整数字段（ColorOS 17 上名为 maxFlexibleTaskNum）。 */
    private fun collectLimitFields(start: Class<*>): List<java.lang.reflect.Field> {
        val result = ArrayList<java.lang.reflect.Field>(2)
        var type: Class<*>? = start
        while (type != null && type != Any::class.java) {
            for (field in type.declaredFields) {
                if (field.isSynthetic) continue
                if (field.type != Int::class.javaPrimitiveType) continue
                val name = field.name.lowercase()
                if (!name.contains("max") || !name.contains("num") || !name.contains("flexible")) continue
                val accessible = runCatching { field.isAccessible = true }.isSuccess
                if (!accessible) continue
                result.add(field)
            }
            type = type.superclass
        }
        return result
    }

    /** 零命中时列出可疑方法名，用于确认厂商是否改了接口名。 */
    private fun candidateNames(target: Class<*>): String =
        runCatching {
            target.declaredMethods
                .filter {
                    it.returnType == Int::class.javaPrimitiveType ||
                        it.returnType == Boolean::class.javaPrimitiveType
                }
                .map { it.name + "/" + it.parameterCount }
                .filter { name ->
                    name.contains("num", true) ||
                        name.contains("max", true) ||
                        name.contains("support", true)
                }
                .distinct()
                .take(12)
                .joinToString(",")
        }.getOrDefault("")

    /** 系统分享面板 / 选择器所在的包。 */
    private fun isSystemSheet(args: List<Any?>): Boolean {
        val intent = args.filterIsInstance<android.content.Intent>().firstOrNull()
            ?: args.firstNotNullOfOrNull { candidate ->
                candidate?.let { task ->
                    runCatching {
                        task.javaClass.getMethod("getBaseIntent").invoke(task) as? android.content.Intent
                    }.getOrNull()
                }
            }
            ?: return false
        val target = intent.component?.packageName
            ?: runCatching {
                intent.javaClass.getMethod("getPackage").invoke(intent) as? String
            }.getOrNull()
            ?: return false
        return target in SYSTEM_SHEET_PACKAGES
    }

    private fun shortName(className: String): String = className.substringAfterLast('.')

    private companion object {
        const val TAG = ModuleLog.TAG
        const val MANAGER_CLASS = OemClasses.FLEXIBLE_WINDOW_SERVICE
        const val CONTROLLER_CLASS = OemClasses.FLEXIBLE_TASK_CONTROLLER
        const val UTILS_CLASS = "com.android.server.wm.FlexibleWindowUtils"


        /** 系统分享面板与选择器所在的包；解除限制不为它们背书。 */
        val SYSTEM_SHEET_PACKAGES = setOf(
            "com.android.intentresolver",
            "com.google.android.intentresolver",
        )
    }
}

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

/**
 * 在 ActivityStarter 执行启动前，将符合条件的请求改写为小窗启动。
 *
 * 仅安装于 system_server 进程。判定依据为 Intent 上的来源标记与控制中心的系统字段，
 * 不推断调用方身份。每个入口各有一个开关，关闭后该分支不做任何改动。
 *
 * 本类只负责挂钩、读取启动事实与执行判定结果；判定本身见 [ZoomLaunchPreemptPolicy]
 * 与 [ZoomLaunchInjectPolicy]。同一次启动先后经过两条路径：
 * - 抢占：改走系统 zoom 入口代发，命中后原启动不再执行；
 * - 补参数：抢占未命中时，在原启动的 ActivityOptions 中补入小窗参数。
 * 补参数只对主用户成立：分身/跨用户启动即使进入补参数判定，也改走系统 zoom 入口并按目标用户
 * 解析显式组件后代入，不能落回主用户。
 */
internal class ActivityStarterZoomInjector(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
    private val environment: ModuleEnvironmentState? = null,
    private val interAppTracker: InterAppLaunchTracker? = null,
) {
    private var installedHooks = 0
    private val preempting = ThreadLocal<Boolean>()
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())

    /** 上一次补参数注入的记录，供抢占路径识别「中转页二次发起同一目标」。 */
    private val memory = ZoomLaunchInjectMemory { SystemClock.uptimeMillis() }
    private val hostQueries = ZoomLaunchHostQueries(configuration, environment, interAppTracker)
    private val bubbleDemote = ZoomLaunchBubbleDemote(configuration)
    private val shadeCollapse = ZoomLaunchShadeCollapse(handler)

    fun install(classLoader: ClassLoader) {
        val starter =
            try {
                classLoader.loadClass(ACTIVITY_STARTER_CLASS)
            } catch (caught: ClassNotFoundException) {
                ModuleLog.warn("ZOOM_STARTER_UNAVAILABLE", caught)
                return
            } catch (caught: LinkageError) {
                ModuleLog.warn("ZOOM_STARTER_LINKAGE_FAILED", caught)
                return
            }
        val targets =
            starter.declaredMethods.filter { method ->
                method.name == "execute" || method.name == "executeRequest"
            }
        if (targets.isEmpty()) {
            ModuleLog.warn("ZOOM_STARTER_METHODS_MISSING")
            return
        }
        targets.forEach { method ->
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.zoom.starter." + method.name + "." + method.parameterCount)
                .intercept { hookCall ->
                    // 总开关关闭时完全让行：不读配置、不改参数、不启动窗口，
                    // 保证与其他同时启用的模块互不干扰。
                    if (!configuration.snapshot.enabled) return@intercept hookCall.proceed()
                    runCatching { ZoomLaunchStarterAccess.trace(hookCall.thisObject, method.name) }
                    // 气泡通知启动前的「旧窗退迷你窗」必须在系统做小窗数量裁决之前完成。
                    runCatching { bubbleDemote.demote(hookCall.thisObject) }
                    val preempted =
                        runCatching { preemptWithZoomWindow(hookCall.thisObject, method.name) }
                            .onFailure { ModuleLog.warn("ZOOM_PREEMPT_FAILED", it) }
                            .getOrDefault(false)
                    if (preempted) {
                        0
                    } else {
                        val intercepted =
                            runCatching { inject(hookCall.thisObject) }
                                .onFailure { ModuleLog.warn("ZOOM_INJECT_FAILED", it) }
                                .getOrDefault(false)
                        if (intercepted) 0 else hookCall.proceed()
                    }
                }
            installedHooks++
        }
        io.github.hoerire.free.log.ModuleLog.info("ZOOM_STARTER_HOOK_INSTALLED_" + installedHooks, null)
    }

    /** 抢占路径：判定通过后改走系统 zoom 入口代发；返回是否已代发。 */
    private fun preemptWithZoomWindow(starter: Any?, stage: String): Boolean {
        if (starter == null) return false
        // 代发引出的新启动会再次进入 ActivityStarter；重入期间不再抢占，避免循环代发。
        if (preempting.get() == true) {
            ModuleLog.debug(TAG) { "ZOOM_SKIP_PREEMPT_REENTRANT_" + stage }
            return false
        }
        val settings = configuration.snapshot
        val launch = hostQueries.forLaunch(starter)
        val preempt =
            ZoomLaunchPreemptPolicy.eligible(
                stage = stage,
                settings = settings,
                request = { launch.facts },
                host = launch,
                memory = memory,
                log = ::emit,
            )
        if (!preempt.eligible) return false
        val intent = launch.intent
        val target = preempt.target
        if (intent == null || target == null) return false
        preempting.set(true)
        return try {
            val started = startZoomWindow(intent, target, launch.facts, launch.starterRequest, stage)
            if (started) {
                // 仅在代发成功后收起：失败时原启动照常执行，面板保持原样。
                shadeCollapse.collapseImmediately()
                ModuleLog.debug(TAG) { "ZOOM_PREEMPTED_" + target }
            } else {
                val currentUserId = ZoomLaunchStarterAccess.currentUserId()
                val targetUser = ZoomLaunchRules.zoomLaunchUser(launch.facts, currentUserId)
                if (targetUser != currentUserId) {
                    ModuleLog.debug(TAG) {
                        "ZOOM_CLONE_PREEMPT_FAILED_" + stage + "_u" + targetUser + "_tg" + target
                    }
                }
            }
            started
        } finally {
            preempting.set(false)
        }
    }

    /**
     * 改走系统 zoom 入口代发。
     *
     * 目标用户由 [ZoomLaunchRules.zoomLaunchUser] 按分身实例标记与请求用户决定；
     * 目标不是当前用户且 Intent 没有显式组件时，先按目标用户解析出显式组件再代发，
     * 避免 ColorOS 多应用服务把隐式启动改写回主用户。
     */
    private fun startZoomWindow(
        intent: Intent,
        targetPackage: String,
        facts: ZoomLaunchRequest,
        request: Any?,
        stage: String,
    ): Boolean {
        val currentUserId = ZoomLaunchStarterAccess.currentUserId()
        val targetUser = ZoomLaunchRules.zoomLaunchUser(facts, currentUserId)
        val launchIntent =
            if (ZoomLaunchRules.needsExplicitComponent(intent.component == null, targetUser, currentUserId)) {
                val component =
                    ZoomLaunchStarterAccess.resolveLaunchComponent(intent, targetPackage, targetUser, request)
                if (component == null) {
                    ModuleLog.debug(TAG) {
                        "ZOOM_CLONE_COMPONENT_MISS_" + stage + "_u" + targetUser + "_tg" + targetPackage
                    }
                    return false
                }
                ModuleLog.debug(TAG) {
                    "ZOOM_CLONE_COMPONENT_" + stage + "_u" + targetUser + "_" +
                        component.flattenToShortString()
                }
                Intent(intent).apply { this.component = component }
            } else {
                intent
            }
        return runCatching {
            // 必须在调用 startZoomWindow 之前记录时刻：复用已有任务时，系统在
            // startZoomWindow 内部同步执行 layoutLaunchBounds / setLaunchBounds，
            // 调用返回后再记录就错过布局阶段（日志显示该情形下的点击未被识别为新开窗口）。
            ZoomLaunchMoment.note()
            val started =
                OplusZoomWindow.start(
                    launchIntent,
                    zoomBundle(),
                    targetUser,
                    targetPackage,
                )
            if (!started) ZoomLaunchMoment.clear()
            started
        }.getOrElse {
            // 启动抛异常同样清除时间戳，避免随后无关布局被误判为新开窗口。
            ZoomLaunchMoment.clear()
            false
        }
    }

    private fun zoomBundle(): Bundle =
        ZoomLaunchSpec.bundle(null).apply {
            putInt(OplusZoomWindow.EXTRA_SPLASH_SCREEN_STYLE, 1)
            // 与 ColorOsFreeformLauncher.createLaunchOptions 同一口径：只允许一个小窗时
            // 不指定出场方向，把落点交给系统默认值，再由 CenterZoomWindowHook 按竖屏居中修正。
            //
            // 指定 14（右侧）会让系统的 calcLaunchBounds 以 flag=14 走「明确靠边」分支，
            // 居中钩子按 isSideFlag 主动跳过。通知中心 / 通知横幅点击走的正是这条
            // 抢占代发路径，窗口会固定偏右（日志显示该次点击没有 ZOOM_CENTER_APPLIED，
            // 其它入口都有）。多窗口模式保留靠右出场，避免窗口叠在一起。
            val settings = configuration.snapshot
            val singleWindowCentered =
                settings.zoomInteractionActive && settings.zoomMaxWindowCountEffective == 1
            if (!singleWindowCentered) {
                putInt(OplusZoomWindow.EXTRA_LAUNCH_SIDE, OplusZoomWindow.LAUNCH_SIDE_RIGHT)
            }
        }

    /**
     * 补参数路径：判定命中场景后，在原启动的 ActivityOptions 中写入小窗参数。
     *
     * 分身/跨用户启动改走系统 zoom 入口代发并返回 true（原启动不再继续）；
     * 主用户写入补参数或未命中时返回 false（调用方继续原启动）。
     */
    private fun inject(starter: Any?): Boolean {
        if (starter == null) return false
        if (preempting.get() == true) {
            ModuleLog.debug(TAG) { "ZOOM_SKIP_INJECT_REENTRANT" }
            return false
        }
        val launch = hostQueries.forLaunch(starter)
        val reason =
            ZoomLaunchInjectPolicy.reason(request = { launch.facts }, host = launch, log = ::emit)
                ?: return false
        val facts = launch.facts
        val intent = launch.intent ?: return false
        val currentUserId = ZoomLaunchStarterAccess.currentUserId()
        val targetUser = ZoomLaunchRules.zoomLaunchUser(facts, currentUserId)
        if (targetUser != currentUserId) {
            // 补参数的小窗启动参数只对主用户成立；分身启动改走系统 zoom 入口按目标用户代发，
            // 并先按目标用户解析显式组件，避免 MultiApp 把隐式启动改写回主用户。
            val original = launch.launchOptions()
            if (ZoomLaunchSpec.alreadyZoom(original)) {
                ModuleLog.debug(TAG) { "ZOOM_NATIVE_CHANNEL_" + reason.id }
                return false
            }
            val target =
                ZoomLaunchRules.launchTarget(facts) { launch.resolveImplicitTarget(targetUser) }
            if (target == null) {
                ModuleLog.debug(TAG) { "ZOOM_CLONE_TARGET_MISS_" + reason.id + "_u" + targetUser }
                return false
            }
            preempting.set(true)
            val started =
                try {
                    startZoomWindow(intent, target, facts, launch.starterRequest, "inject")
                } finally {
                    preempting.set(false)
                }
            if (!started) {
                ModuleLog.debug(TAG) { "ZOOM_CLONE_PREEMPT_FAILED_" + reason.id + "_u" + targetUser }
                return false
            }
            ModuleLog.debug(TAG) {
                "ZOOM_CLONE_PREEMPTED_" + reason.id + "_u" + targetUser + "_tg" + target
            }
            if (reason == ZoomLaunchReason.Notification) shadeCollapse.collapseImmediately()
            memory.record(
                target = intent.component?.packageName ?: intent.getPackage() ?: target,
                trampoline = intent.component?.className?.contains("Trampoline", ignoreCase = true) == true,
            )
            val callingPackage = facts.callingPackage
            if (reason == ZoomLaunchReason.InterApp && callingPackage != null) {
                interAppTracker?.record(callingPackage, target)
            }
            return true
        }
        intent.putExtra(ZoomLaunchSpec.EXTRA_APPLIED, 1)

        val original = launch.launchOptions()
        if (ZoomLaunchSpec.alreadyZoom(original)) {
            ModuleLog.debug(TAG) { "ZOOM_NATIVE_CHANNEL_" + reason.id }
            return false
        }
        val bundle = ZoomLaunchSpec.bundle(original)
        val callingPid = ZoomLaunchStarterAccess.callingPid(launch.starterRequest)
        val appliedByStarter =
            runCatching {
                ZoomLaunchStarterAccess.setActivityOptions(starter, bundle, callingPid, facts.callingUid)
            }.getOrDefault(false)
        if (!appliedByStarter) {
            runCatching { ZoomLaunchStarterAccess.writeOptions(starter, bundle) }
                .onFailure { ModuleLog.warn("ZOOM_OPTIONS_WRITE_FAILED", it) }
        }
        ModuleLog.debug(TAG) { "ZOOM_INJECTED_" + reason.id }
        // 记录本次注入的目标与时刻：目标应用若用中转页二次发起同一目标（Via 的 .Trampoline），
        // 第二次启动的 options 会被 reason:9 拒绝，届时据此抢占重发。
        memory.record(
            target = intent.component?.packageName ?: intent.getPackage(),
            trampoline = intent.component?.className?.contains("Trampoline", ignoreCase = true) == true,
        )
        if (reason == ZoomLaunchReason.Notification) shadeCollapse.collapseAfterInjection()
        // 记录本次跨应用跳转，供发起方回到前台时关闭目标小窗。
        val callingPackage = facts.callingPackage
        if (reason == ZoomLaunchReason.InterApp && callingPackage != null) {
            val destination = intent.component?.packageName ?: intent.getPackage()
            if (destination != null) interAppTracker?.record(callingPackage, destination)
        }
        return false
    }

    /** 按判定给出的级别输出日志：状态日志经 info（同一日志码只输出一次），其余为诊断日志。 */
    private fun emit(log: ZoomLaunchLog) {
        if (log.info) {
            ModuleLog.info(log.message())
        } else {
            ModuleLog.debug(TAG, log.message)
        }
    }

    private companion object {
        const val TAG = ModuleLog.TAG
        const val ACTIVITY_STARTER_CLASS = "com.android.server.wm.ActivityStarter"
    }
}

/**
 * ActivityStarter 实例的反射访问：读取启动事实、读写启动参数。
 *
 * 只做字段与方法访问，不做判定。读取失败一律返回空值或 0，是否降级由判定与调用方决定。
 */
internal object ZoomLaunchStarterAccess {
    /** 控制中心启动应用时携带的字段。 */
    const val EXTRA_QUICK_SETTINGS = "start_from_systemui_qs"

    /** 分身实例的用户标记（与气泡通知启动链路一致）。 */
    private const val MULTI_APP_CACHED_USER_ID_EXTRA = OplusZoomWindow.EXTRA_CACHED_USER_ID

    private const val TAG = ModuleLog.TAG

    /** ActivityStarter.mRequest。 */
    fun request(starter: Any): Any? = OemReflection.readField(starter, "mRequest")

    /**
     * 本次启动的 Intent。
     *
     * 当前框架实现中，execute() 从 ActivityStarter.mIntent 取意图，
     * executeRequest() 从 ActivityStarter$Request.intent 取（该字段无 m 前缀）。
     */
    fun intent(starter: Any, request: Any?): Intent? =
        OemReflection.readField(starter, "mIntent") as? Intent
            ?: (request?.let { OemReflection.readField(it, "intent") } as? Intent)

    /** 发起方 uid：优先取 ActivityStarter.mCallingUid，取不到（为 0）时取 request.callingUid。 */
    fun callingUid(starter: Any, request: Any?): Int =
        intField(starter, "mCallingUid").takeIf { it > 0 }
            ?: request?.let { intField(it, "callingUid") }
            ?: 0

    /** request.callingPid；字段缺失为 0。 */
    fun callingPid(request: Any?): Int = request?.let { intField(it, "callingPid") } ?: 0

    /**
     * 把 Intent 与 ActivityStarter 上的事实整理为判定输入。
     *
     * 取不到 Intent 时只把 [ZoomLaunchRequest.hasIntent] 置为 false，其余字段保持默认值。
     */
    fun launchRequest(starter: Any, request: Any?, intent: Intent?): ZoomLaunchRequest {
        if (intent == null) return ZoomLaunchRequest(hasIntent = false)
        return ZoomLaunchRequest(
            action = intent.action,
            componentPackage = intent.component?.packageName,
            intentPackage = intent.getPackage(),
            hasData = intent.data != null,
            resolvedPackage =
                (request?.let { OemReflection.readField(it, "resolveInfo") } as? ResolveInfo)
                    ?.activityInfo?.packageName,
            callingPackage = request?.let { OemReflection.readField(it, "callingPackage") as? String },
            callingUid = callingUid(starter, request),
            realCallingUid = intField(starter, "mRealCallingUid"),
            requestRealUid = request?.let { intField(it, "realCallingUid") } ?: -1,
            launchUser = request?.let { OemReflection.readField(it, "userId") as? Int } ?: 0,
            cachedUserId =
                runCatching { intent.getIntExtra(MULTI_APP_CACHED_USER_ID_EXTRA, 0) }.getOrDefault(0),
            hasPendingIntent =
                request?.let { OemReflection.readField(it, "originatingPendingIntent") } != null,
            hasResultTo = request?.let { OemReflection.readField(it, "resultTo") } != null,
            markedFullscreen = intent.getBooleanExtra(ModulePreferences.EXTRA_SKIP_ZOOM, false),
            callActivity = CallNotificationGuard.isCallActivity(intent),
            controlCenterMarked = intent.getBooleanExtra(EXTRA_QUICK_SETTINGS, false),
            appliedMark = intent.getIntExtra(ZoomLaunchSpec.EXTRA_APPLIED, 0),
        )
    }

    /** 本次启动原始的 ActivityOptions；宿主未提供时为 null。 */
    fun optionsBundle(starter: Any, request: Any?): Bundle? {
        val options =
            OemReflection.readField(starter, "mOptions")
                ?: request?.let { OemReflection.readField(it, "activityOptions") }
                ?: return null
        return runCatching {
            val toBundle = options.javaClass.getMethod("toBundle")
            toBundle.apply { isAccessible = true }
            toBundle.invoke(options) as? Bundle
        }.getOrNull()
    }

    /** 经 setActivityOptions 写入启动参数；宿主没有该方法时返回 false，由调用方改写字段。 */
    fun setActivityOptions(starter: Any, bundle: Bundle, callingPid: Int, callingUid: Int): Boolean {
        val method =
            starter.javaClass.declaredMethods.firstOrNull { candidate ->
                candidate.name == "setActivityOptions" &&
                    candidate.parameterCount == 3 &&
                    candidate.parameterTypes[0] == Bundle::class.java
            } ?: return false
        method.apply { isAccessible = true }
        method.invoke(starter, bundle, callingPid, callingUid)
        return true
    }

    /** setActivityOptions 不可用时，将 ActivityOptions 直接写回 ActivityStarter。 */
    fun writeOptions(starter: Any, bundle: Bundle) {
        val fromBundle =
            Class.forName("android.app.ActivityOptions").getMethod("fromBundle", Bundle::class.java)
        fromBundle.apply { isAccessible = true }
        val options = fromBundle.invoke(null, bundle)
        var current: Class<*>? = starter.javaClass
        while (current != null) {
            try {
                val field = current.getDeclaredField("mOptions")
                field.apply { isAccessible = true }
                field.set(starter, options)
                return
            } catch (caught: NoSuchFieldException) {
                current = current.superclass
            }
        }
    }

    /** 当前用户 id（UserHandle.myUserId）；取不到按 0。 */
    fun currentUserId(): Int =
        runCatching {
            Class.forName("android.os.UserHandle").getMethod("myUserId").invoke(null) as? Int ?: 0
        }.getOrDefault(0)

    /**
     * 为跨用户（分身）的系统 zoom 代发解析显式组件。
     *
     * ColorOS 多应用服务会把不带显式组件的隐式启动改写回主用户，因此代发前必须按目标用户
     * 解析出组件。顺序：目标用户上下文里的 PackageManager（原始意图与限定目标包各查一次）→
     * ActivityStarter 已解析的 ResolveInfo → LauncherApps 的启动入口 → getLaunchIntentForPackage。
     * Intent 已有显式组件时原样返回；解析失败返回 null，由调用方放弃改走系统入口。
     */
    fun resolveLaunchComponent(
        intent: Intent,
        targetPackage: String?,
        userId: Int,
        request: Any?,
    ): ComponentName? {
        intent.component?.let { return it }
        val base = OemReflection.systemContext() ?: return null
        val user = UserHandle.getUserHandleForUid(SidebarToolUserIds.uidOfUserId(userId))
        val context =
            if (userId == 0) {
                base
            } else {
                OemReflection.contextAsUser(base, user)
            }
        if (context != null) {
            val packageManager = context.packageManager
            val probes = mutableListOf(Intent(intent))
            if (targetPackage != null && intent.getPackage() == null) {
                probes += Intent(intent).setPackage(targetPackage)
            }
            for (probe in probes) {
                val resolved =
                    runCatching {
                        packageManager.resolveActivity(probe, PackageManager.MATCH_DEFAULT_ONLY)
                    }.getOrNull()
                        ?: runCatching { packageManager.resolveActivity(probe, 0) }.getOrNull()
                val activity = resolved?.activityInfo
                if (activity != null && (targetPackage == null || activity.packageName == targetPackage)) {
                    return ComponentName(activity.packageName, activity.name)
                }
                val matches =
                    runCatching { packageManager.queryIntentActivities(probe, 0) }.getOrNull()
                val hit =
                    matches?.firstOrNull { candidate ->
                        val info = candidate.activityInfo
                        info != null && (targetPackage == null || info.packageName == targetPackage)
                    }
                val matched = hit?.activityInfo
                if (matched != null) return ComponentName(matched.packageName, matched.name)
            }
        }
        val resolvedInfo = request?.let { OemReflection.readField(it, "resolveInfo") } as? ResolveInfo
        resolvedInfo?.activityInfo?.let { activity ->
            if (targetPackage == null || activity.packageName == targetPackage) {
                return ComponentName(activity.packageName, activity.name)
            }
        }
        if (targetPackage != null) {
            val launcherApps = base.getSystemService(LauncherApps::class.java)
            runCatching {
                launcherApps?.getActivityList(targetPackage, user)?.firstOrNull()?.componentName
            }.getOrNull()?.let { return it }
            context?.let { userContext ->
                runCatching {
                    userContext.packageManager.getLaunchIntentForPackage(targetPackage)?.component
                }.getOrNull()?.let { return it }
            }
        }
        return null
    }

    /**
     * 气泡通知这次点开的目标「实例」：包名 + 用户。
     *
     * 主应用与分身包名相同，只比包名会把另一个实例的小窗留下，导致被系统当成超限关掉。
     */
    fun bubbleTargetIdentity(starter: Any?): Pair<String?, Int> {
        if (starter == null) return null to 0
        val request = request(starter)
        val intent = intent(starter, request) ?: return null to 0
        val packageName = intent.component?.packageName ?: intent.getPackage()
        val userId = runCatching {
            intent.getIntExtra(MULTI_APP_CACHED_USER_ID_EXTRA, 0)
        }.getOrDefault(0)
        return packageName to userId
    }

    /**
     * 启动来源探针：只读，不改写任何字段，仅在「诊断模式」开启时输出一行。
     *
     * 记录发起包、uid、解析出的目标、action、PendingIntent/resultTo/grants 标志与 intent flags，
     * 排障时据此判断某次启动是否应当被接管。
     */
    fun trace(starter: Any?, stage: String) {
        if (starter == null) return
        if (!VerboseLog.enabled) return
        val request = request(starter)
        val intent = intent(starter, request)
        val resolveInfo = request?.let { OemReflection.readField(it, "resolveInfo") } as? ResolveInfo
        val target =
            intent?.component?.packageName
                ?: resolveInfo?.activityInfo?.packageName
                ?: intent?.getPackage()
        val parts =
            listOf(
                "m=" + stage,
                "cp=" + (request?.let { OemReflection.readField(it, "callingPackage") } as? String).orEmpty(),
                "cu=" + intField(starter, "mCallingUid"),
                "ru=" + intField(starter, "mRealCallingUid"),
                "rr=" + (request?.let { intField(it, "realCallingUid") } ?: -1),
                "tg=" + target.orEmpty(),
                "ac=" + (intent?.let { it.action }.orEmpty()),
                "pi=" + (if (request?.let { OemReflection.readField(it, "originatingPendingIntent") } != null) 1 else 0),
                "rt=" + (if (request?.let { OemReflection.readField(it, "resultTo") } != null) 1 else 0),
                "gr=" + (if (request?.let { OemReflection.readField(it, "intentGrants") } != null) 1 else 0),
                "fl=" + (intent?.let { "0x" + Integer.toHexString(it.flags) }.orEmpty()),
                "cn=" + (intent?.component?.className ?: "-"),
            )
        ModuleLog.debug(TAG) { "ZOOM_TRACE " + parts.joinToString(" ") }
    }

    /** 沿父类链读取名为 [name] 的 int 字段；找不到时返回 0。 */
    fun intField(instance: Any, name: String): Int {
        var current: Class<*>? = instance.javaClass
        while (current != null) {
            try {
                val field = current.getDeclaredField(name)
                field.apply { isAccessible = true }
                return field.getInt(instance)
            } catch (caught: NoSuchFieldException) {
                current = current.superclass
            }
        }
        return 0
    }
}

/**
 * [ZoomLaunchHost] 的注入侧实现：读取环境状态、包管理与厂商记录。
 *
 * 只读状态，不做判定。实例与注入器同寿，持有系统界面 uid 与桌面 uid 两项缓存；
 * 每次启动经 [forLaunch] 得到绑定该次 ActivityStarter 的读取结果 [ZoomLaunchReadout]。
 */
internal class ZoomLaunchHostQueries(
    private val configuration: ProcessConfiguration,
    private val environment: ModuleEnvironmentState?,
    private val interAppTracker: InterAppLaunchTracker?,
) {
    private var cachedSystemUiUid: Int? = null

    /** 桌面的 uid；[ZoomLaunchRules.LAUNCHER_PACKAGES] 列出的包名都计入。 */
    private val launcherUids: Set<Int> by lazy {
        ZoomLaunchRules.LAUNCHER_PACKAGES.mapNotNull { pkg ->
            runCatching {
                systemContext()
                    ?.packageManager
                    ?.getApplicationInfo(pkg, 0)
                    ?.uid
            }.getOrNull()
        }.toSet()
    }

    /** 读取一次启动在 ActivityStarter 上的对象，并建立绑定这次启动的查询入口。 */
    fun forLaunch(starter: Any): ZoomLaunchReadout {
        val request = ZoomLaunchStarterAccess.request(starter)
        val intent = ZoomLaunchStarterAccess.intent(starter, request)
        return ZoomLaunchReadout(starter, request, intent)
    }

    private fun systemContext(): Context? = OemReflection.systemContext()

    /** 是否为非系统应用；无法判定时按系统应用处理，不改写。 */
    private fun isThirdPartyApplication(packageName: String): Boolean =
        runCatching {
            val info = systemContext()?.packageManager?.getApplicationInfo(packageName, 0)
            info != null && (info.flags and ApplicationInfo.FLAG_SYSTEM) == 0
        }.getOrDefault(false)

    /** 查询系统记录的「来自控制中心」包名。 */
    private fun fromControlCenter(packageName: String): Boolean =
        runCatching {
            val cls = Class.forName(OPLUS_LIST_MANAGER)
            val instance = cls.getMethod("getInstance").invoke(null)
            val method = cls.getMethod("isFromControlCenterPkg", String::class.java)
            method.invoke(instance, packageName) as? Boolean ?: false
        }.getOrDefault(false)

    private fun systemUiUid(): Int {
        cachedSystemUiUid?.let { return it }
        val uid = runCatching {
            systemContext()?.packageManager?.getApplicationInfo(SYSTEM_UI_PACKAGE, 0)?.uid ?: 0
        }.getOrDefault(0)
        cachedSystemUiUid = uid
        return uid
    }

    /** 由 uid 反查所属包名；一个 uid 对应多个包时取第一个。 */
    private fun owningPackageOf(uid: Int): String? =
        runCatching {
            if (uid <= 0) null
            else systemContext()?.packageManager?.getPackagesForUid(uid)?.firstOrNull()
        }.getOrNull()

    /**
     * 一次启动在 ActivityStarter 上读取到的对象与判定输入，同时是这次启动的 [ZoomLaunchHost]。
     *
     * 判定输入与启动参数都在首次需要时才读取：被前置门禁拦下的启动不读取 Intent 附加字段，
     * 与「关闭后该分支不做任何改动」的口径一致。
     */
    inner class ZoomLaunchReadout(
        private val starter: Any,
        /** ActivityStarter.mRequest。 */
        val starterRequest: Any?,
        /** 本次启动的 Intent；取不到时为 null。 */
        val intent: Intent?,
    ) : ZoomLaunchHost {
        val facts: ZoomLaunchRequest by lazy {
            ZoomLaunchStarterAccess.launchRequest(starter, starterRequest, intent)
        }

        private val optionsBundle: Bundle? by lazy {
            ZoomLaunchStarterAccess.optionsBundle(starter, starterRequest)
        }

        /** 本次启动原始的 ActivityOptions；宿主未提供时为 null。 */
        fun launchOptions(): Bundle? = optionsBundle

        override val settings: ModuleSettingsSnapshot
            get() = configuration.snapshot

        override fun currentUserId(): Int = ZoomLaunchStarterAccess.currentUserId()

        override fun systemUiUid(): Int = this@ZoomLaunchHostQueries.systemUiUid()

        // 环境状态不可用时的取值：名单类按未命中；锁屏状态取不到时不按锁屏拦截，
        // 否则环境状态暂不可用期间所有启动都会被当成本机仍锁定。
        override fun isDeviceUnlocked(): Boolean =
            environment == null || environment.isDeviceUnlocked(refreshKeyguard = true)

        override fun isForegroundExcluded(): Boolean = environment?.isForegroundExcluded() == true

        override fun isForegroundZoomExcluded(): Boolean =
            environment?.isForegroundZoomExcluded() == true

        override fun isZoomExcluded(packageName: String?): Boolean =
            environment?.isZoomExcluded(packageName) == true

        override fun isExcluded(packageName: String?): Boolean =
            environment?.isExcluded(packageName) == true

        override fun previousForeground(): String? = environment?.previousForeground()

        override fun isThirdPartyApplication(packageName: String): Boolean =
            this@ZoomLaunchHostQueries.isThirdPartyApplication(packageName)

        override fun resolveImplicitTarget(userId: Int): String? =
            runCatching {
                val launchIntent = intent ?: return@runCatching null
                // 系统已解析过时直接沿用（对应目标用户）：executeRequest 阶段可省一次解析，
                // 分身用户上下文不可用时也能拿到系统按该用户解析出的目标。
                val resolved =
                    starterRequest?.let { OemReflection.readField(it, "resolveInfo") } as? ResolveInfo
                resolved?.activityInfo?.packageName?.let { return@runCatching it }
                val base = systemContext() ?: return@runCatching null
                val context =
                    if (userId == 0) {
                        base
                    } else {
                        val user = UserHandle.getUserHandleForUid(SidebarToolUserIds.uidOfUserId(userId))
                        OemReflection.contextAsUser(base, user) ?: return@runCatching null
                    }
                context.packageManager.resolveActivity(launchIntent, 0)?.activityInfo?.packageName
            }.getOrNull()

        override fun launcherUids(): Set<Int> = this@ZoomLaunchHostQueries.launcherUids

        /**
         * 经系统分发服务转交的启动，返回其真实发起者；不属于该情形时返回 null。
         *
         * 分发服务自己不是发起方，只是替原应用把 Intent 交出去，发起方身份需回查 uid。
         */
        override fun pendingDispatchOwner(): String? {
            val callingPackage = facts.callingPackage
            if (callingPackage == null || callingPackage !in ZoomLaunchRules.PENDING_DISPATCH_PACKAGES) {
                return null
            }
            val owner =
                owningPackageOf(facts.realCallingUid)
                    ?: owningPackageOf(facts.requestRealUid)
                    ?: return null
            return owner.takeIf { this@ZoomLaunchHostQueries.isThirdPartyApplication(it) }
        }

        override fun isFromControlCenter(packageName: String): Boolean =
            fromControlCenter(packageName)

        override fun notificationScene(): ZoomLaunchNoticeScene =
            noticeSceneOf(
                ZoomLaunchSpec.consumeScene(
                    systemContext()?.contentResolver,
                    ZoomLaunchSpec.sceneLaunchId(intent),
                ),
            )

        override fun launchOptionsAlreadyZoom(): Boolean = ZoomLaunchSpec.alreadyZoom(optionsBundle)

        override fun consumeInterAppReturn(callingPackage: String?, target: String): Boolean =
            interAppTracker?.consumeIfReturning(callingPackage, target) == true
    }

    companion object {
        private const val SYSTEM_UI_PACKAGE = KnownPackages.SYSTEM_UI
        private const val OPLUS_LIST_MANAGER = "com.android.server.OplusListManagerImpl"

        /** 把系统界面发布的场景值换算为场景；未知或过期的值按 [ZoomLaunchNoticeScene.Unknown]。 */
        fun noticeSceneOf(rawScene: Int): ZoomLaunchNoticeScene =
            when (rawScene) {
                ZoomLaunchSpec.SCENE_HEADS_UP -> ZoomLaunchNoticeScene.HeadsUp
                ZoomLaunchSpec.SCENE_NOTICE -> ZoomLaunchNoticeScene.Notice
                else -> ZoomLaunchNoticeScene.Unknown
            }
    }
}

/**
 * ColorOS 自由小窗的启动参数契约。
 *
 * 系统 zoom 启动由三项参数共同成立：窗口模式 100、zoomFlags 5、LaunchScenario 1。
 * 任意一项缺失，ActivityStarter 会退回窗口模式 0（全屏）。
 */
internal object ZoomLaunchSpec {
    /** 已注入标记，避免同一次启动被重复改写。 */
    const val EXTRA_APPLIED = "free_zoom_applied"

    const val KEY_WINDOW_MODE = OplusZoomWindow.EXTRA_WINDOW_MODE
    private const val KEY_WINDOWING_MODE = OplusZoomWindow.EXTRA_WINDOWING_MODE
    private const val KEY_ZOOM_FLAGS = OplusZoomWindow.EXTRA_ZOOM_LAUNCH_FLAGS
    private const val KEY_ADJUST_IME = OplusZoomWindow.EXTRA_ADJUST_IME
    private const val KEY_LAUNCH_SCENARIO = OplusZoomWindow.EXTRA_LAUNCH_SCENARIO
    private const val WINDOW_MODE_ZOOM = OplusZoomWindow.WINDOW_MODE_ZOOM
    private const val ZOOM_FLAGS = 5
    private const val LAUNCH_SCENARIO = 1

    // ---- 通知点击场景的跨进程标记 ------------------------------------------
    //
    // SystemUI 组装通知点击启动参数时**已知**本次是「通知横幅」还是「通知中心」；
    // 但 system_server 读不到 SystemUI 写入 options 的键（日志显示 alwaysZoom/ex 均为 0），
    // 只能按「两个开关任一开启即接管」判定，表现为：关闭横幅、仅保留通知中心时，
    // 点击横幅仍被改为小窗。
    //
    // 此处以 Settings.Global 传递一次性临时标记：SystemUI 写入，system_server 读取，读后清零。
    // 场景值与时间戳打包进同一个 long、单键写入：Settings 单键读写是原子的，
    // 两键分别写入/读取在连续点击时会错配出「新时间戳 + 旧场景」或误清对方的标记。

    const val KEY_SCENE = "free_notif_zoom_scene"
    const val SCENE_HEADS_UP = 1
    const val SCENE_NOTICE = 2

    /** 标记有效期：自点击到 system_server 判定通常 <200ms，此处留足余量。 */
    private const val SCENE_TTL_MS = 1_500L

    /**
     * 同一次启动的后续回调（execute/executeRequest 中的 preempt 与 inject）会在同线程
     * 紧邻重复读取；标记已清零，只在此时长内回放刚消费的场景，避免第二次读到 0 误判。
     * 回放限定同一次启动的身份，同线程的下一次无标记启动不会继承上次场景。
     */
    private const val SCENE_REPLAY_MS = 300L

    /** 时间戳占低 48 位（毫秒，约 8900 年余量），场景值占高 16 位。 */
    private const val SCENE_AT_BITS = 48
    private const val SCENE_AT_MASK = (1L shl SCENE_AT_BITS) - 1L

    /** 本次启动刚消费的场景（场景值 + 消费时刻 + 启动身份），仅所属线程短时有效。 */
    private val consumedScene = ThreadLocal<ConsumedScene?>()

    private class ConsumedScene(val scene: Int, val at: Long, val launchId: SceneLaunchId?)

    /** 旧版两键标记：首次发布时清理一次，避免陈旧键长期留在 Settings 里。 */
    private val legacySceneKeysCleared = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * 启动身份：显式组件 + action/包名/数据 两段。
     *
     * 隐式意图的组件可能在 execute 之后才解析出来，回放时任一侧缺组件即退而按
     * action/包名/数据 比对，保证同一次启动的后续回调仍能拿到场景。
     */
    internal data class SceneLaunchId(val component: String?, val base: String)

    /** 从 Intent 提取启动身份；intent 为 null 时返回 null（不参与回放）。 */
    fun sceneLaunchId(intent: android.content.Intent?): SceneLaunchId? {
        if (intent == null) return null
        val action = intent.action.orEmpty()
        val pkg = intent.getPackage().orEmpty()
        val data = intent.dataString.orEmpty()
        // 三段全空记为空 base：没有任何可区分信息的意图不参与回放。
        val base = if (action.isEmpty() && pkg.isEmpty() && data.isEmpty()) "" else "$action|$pkg|$data"
        return SceneLaunchId(intent.component?.flattenToShortString(), base)
    }

    /** 打包场景值与时间戳为单 long，供单键原子写入。 */
    internal fun encodeScene(scene: Int, at: Long): Long =
        (scene.toLong() shl SCENE_AT_BITS) or (at and SCENE_AT_MASK)

    /** 标记是否在有效期内：时间戳为正、无负向时钟漂移、未超 TTL。 */
    internal fun sceneFresh(value: Long, now: Long): Boolean {
        val at = value and SCENE_AT_MASK
        if (at <= 0L) return false
        val age = now - at
        return age in 0L..SCENE_TTL_MS
    }

    /** 解出场景值；非法值返回 0（未知）。 */
    internal fun sceneKindOf(value: Long): Int {
        val kind = (value ushr SCENE_AT_BITS).toInt()
        return if (kind == SCENE_HEADS_UP || kind == SCENE_NOTICE) kind else 0
    }

    /** 回放判定：同一次启动身份且在回放窗口内；任一侧身份缺失即不回放。 */
    internal fun replayMatches(stored: SceneLaunchId?, current: SceneLaunchId?, elapsed: Long): Boolean {
        if (elapsed !in 0L..SCENE_REPLAY_MS) return false
        if (stored == null || current == null) return false
        if (stored.component != null && current.component != null) return stored.component == current.component
        return stored.base.isNotEmpty() && stored.base == current.base
    }

    /** SystemUI 侧：记录本次通知点击所属场景。写入失败不影响主流程。 */
    fun publishScene(resolver: android.content.ContentResolver?, scene: Int) {
        if (resolver == null) return
        clearLegacySceneKeys(resolver)
        runCatching {
            android.provider.Settings.Global.putLong(
                resolver,
                KEY_SCENE,
                encodeScene(scene, android.os.SystemClock.elapsedRealtime()),
            )
        }
    }

    /** system_server 侧：取出刚发布的场景标记并立即作废；过期、不存在或已作废时返回 0（未知）。 */
    fun consumeScene(resolver: android.content.ContentResolver?, launchId: SceneLaunchId?): Int {
        if (resolver == null) return 0
        val now = android.os.SystemClock.elapsedRealtime()
        val scene = runCatching {
            val value = android.provider.Settings.Global.getLong(resolver, KEY_SCENE, 0L)
            if (!sceneFresh(value, now)) return@runCatching 0
            // 读后立即作废：单键清零，场景值与时间戳一并原子作废。
            // 清零失败不阻断本次判定，由外层忽略。
            runCatching { android.provider.Settings.Global.putLong(resolver, KEY_SCENE, 0L) }
            sceneKindOf(value)
        }.getOrDefault(0)
        if (scene != 0) {
            consumedScene.set(ConsumedScene(scene, now, launchId))
            return scene
        }
        // 同一次启动的重复回调：只回放同线程、同启动身份刚消费的结果，
        // 超时或身份变化即丢弃、按未知处理。
        val replay = consumedScene.get() ?: return 0
        if (replayMatches(replay.launchId, launchId, now - replay.at)) return replay.scene
        consumedScene.remove()
        return 0
    }

    private fun clearLegacySceneKeys(resolver: android.content.ContentResolver) {
        if (!legacySceneKeysCleared.compareAndSet(false, true)) return
        runCatching {
            android.provider.Settings.Global.putString(resolver, "free_notif_zoom_scene_at", null)
            android.provider.Settings.Global.putString(resolver, "free_notif_zoom_scene_kind", null)
        }
    }

    /** 判定原始 options 是否已携带系统写入的小窗参数；已存在则不再写入。 */
    fun alreadyZoom(original: Bundle?): Boolean =
        original != null && original.getInt(KEY_WINDOW_MODE, 0) == WINDOW_MODE_ZOOM

    /**
     * 在原始 options 之上写入小窗参数，其余键保持原值。
     *
     * 这套补参数只对主用户成立；分身/跨用户启动由执行层按目标用户改走系统 zoom 入口代发。
     */
    fun bundle(original: Bundle?): Bundle {
        val result = Bundle()
        if (original != null) result.putAll(original)
        result.putInt(KEY_ZOOM_FLAGS, ZOOM_FLAGS)
        result.putInt(KEY_WINDOW_MODE, WINDOW_MODE_ZOOM)
        result.putInt(KEY_WINDOWING_MODE, WINDOW_MODE_ZOOM)
        result.putBoolean(KEY_ADJUST_IME, true)
        result.putInt(KEY_LAUNCH_SCENARIO, LAUNCH_SCENARIO)
        return result
    }
}

/**
 * 跨应用跳转关系记录。
 *
 * 应用互相打开时，模块以小窗呈现目标应用；用户在目标应用内完成操作后，
 * 通常由目标应用重新唤起发起方。该次唤起的特征与主动跳转完全相同（跨包、携带
 * resultTo），不加区分则发起方也会被送入小窗。
 *
 * 此处仅保留最近一次跳转的发起方与目标，用于识别原路返回；关闭小窗交由系统
 * 返回入口处理，模块不介入。
 */
internal class InterAppLaunchTracker {
    private var caller: String? = null
    private var target: String? = null
    private var recordedAt = 0L

    /** 已判定为返回的调用指纹；覆盖同一次启动的多次回调。 */
    private var returnCaller: String? = null
    private var returnTarget: String? = null
    private var returnUntil = 0L

    /** 记录一次跨应用跳转；同一时刻只保留最近一条。 */
    fun record(callerPackage: String, targetPackage: String) {
        caller = callerPackage
        target = targetPackage
        recordedAt = SystemClock.uptimeMillis()
        ModuleLog.debug(TAG) { "INTER_APP_RECORD " + callerPackage + "->" + targetPackage }
    }

    /**
     * 当前启动是否为上一次跳转的原路返回。
     *
     * 命中后立即清除记录，防止后续同方向启动被重复判定为返回。
     * 超过 [PENDING_TTL_MS] 未出现返回则自动失效。
     */
    fun consumeIfReturning(callingPackage: String?, targetPackage: String): Boolean {
        val timestamp = SystemClock.uptimeMillis()
        // 同一次启动分别经过 execute 与 executeRequest 两次判定；
        // 命中后在该窗口内持续返回 true，避免第二次回调被当作新的跳转。
        if (timestamp < returnUntil &&
            callingPackage == returnTarget &&
            targetPackage == returnCaller
        ) {
            return true
        }
        val pendingCaller = caller ?: return false
        val pendingTarget = target ?: return false
        if (timestamp - recordedAt > PENDING_TTL_MS) {
            clear("EXPIRED")
            return false
        }
        if (callingPackage != pendingTarget || targetPackage != pendingCaller) return false
        returnCaller = pendingCaller
        returnTarget = pendingTarget
        returnUntil = timestamp + RETURN_WINDOW_MS
        clear(null)
        ModuleLog.debug(TAG) { "INTER_APP_RETURN_" + pendingTarget + "->" + pendingCaller }
        return true
    }

    private fun clear(reason: String?) {
        caller = null
        target = null
        recordedAt = 0L
        if (reason != null) ModuleLog.debug(TAG) { "INTER_APP_CLEAR_" + reason }
    }

    private companion object {
        const val TAG = "FFINTER"
        const val PENDING_TTL_MS = 120_000L

        /** 返回指纹的有效窗口：仅用于覆盖同一次启动的两次回调。 */
        const val RETURN_WINDOW_MS = 2_000L
    }
}

/**
 * 气泡通知点开小窗前的数量让位。
 *
 * 小窗数量已满时，先把最旧的普通小窗退成迷你窗再放行这次启动：迷你窗不占小窗数量额度，
 * 旧窗口得以保留，新窗口也能正常开成小窗。
 *
 * 气泡通知的点击与本判定之间隔一次跨进程调用：系统界面在点开前写一个时间戳，
 * 这里消费它，只在时间窗内生效一次，之后立即清零，不影响其它启动。
 */
internal class ZoomLaunchBubbleDemote(private val configuration: ProcessConfiguration) {
    /** 在系统做小窗数量裁决之前调用，[starter] 为本次启动的 ActivityStarter。 */
    fun demote(starter: Any?) {
        val settings = configuration.snapshot
        if (!settings.enabled || !settings.zoomInteractionActive) return
        val context = systemContext() ?: return
        val openAt = runCatching {
            Settings.Global.getLong(context.contentResolver, ModulePreferences.KEY_BUBBLE_OPEN_AT)
        }.getOrDefault(0L)
        if (!ZoomLaunchRules.isBubbleOpenPending(openAt, SystemClock.elapsedRealtime())) return
        runCatching {
            Settings.Global.putLong(context.contentResolver, ModulePreferences.KEY_BUBBLE_OPEN_AT, 0L)
        }
        val (targetPackage, targetUser) = ZoomLaunchStarterAccess.bubbleTargetIdentity(starter)
        val demoted = ColorOsFreeformRuntime.coordinator
            ?.demoteOldestOrdinaryToMini(targetPackage, targetUser) == true
        ModuleLog.debug(TAG) {
            "BUBBLE_DEMOTE_" + (if (demoted) "OK" else "SKIP") + "_" + targetPackage + "_u" + targetUser
        }
    }

    private fun systemContext(): Context? = OemReflection.systemContext()

    private companion object {
        const val TAG = ModuleLog.TAG
    }
}

/**
 * 收起通知中心与通知横幅的动作入口，只调用宿主自己的收起接口。
 *
 * 两种时机都经主线程 Handler 执行，不在 ActivityStarter 的调用栈内直接收起：
 * - 代发成功后立即收起：此时仍持有 WindowManagerGlobalLock（ActivityStarter.execute 的入参上下文），
 *   而收起请求要取 ActivityManagerService 锁，AMS 侧 attachApplicationLocked 又会反过来取 WM 锁。
 *   日志显示同一次点击中两侧互等 15 秒，宿主被看门狗重启，因此只向主线程投递，
 *   真正的收起在锁全部释放后的下一轮执行；
 * - 补参数注入后延迟收起：面板需等新窗口提交后再收，过早会被启动流程重新展开。
 */
internal class ZoomLaunchShadeCollapse(private val handler: Handler) {
    /** 代发成功后使用：不排延迟，调用即向主线程投递收起请求。 */
    fun collapseImmediately() {
        handler.post {
            collapsePanels(
                collapsedLog = "ZOOM_SHADE_IMMEDIATE",
                unavailableLog = null,
                failedLog = "ZOOM_SHADE_IMMEDIATE_FAILED",
            )
        }
    }

    /** 补参数注入后使用：延迟 [SHADE_COLLAPSE_DELAY_MS] 再收起。 */
    fun collapseAfterInjection() {
        handler.postDelayed(
            {
                collapsePanels(
                    collapsedLog = "ZOOM_SHADE_COLLAPSED",
                    unavailableLog = "ZOOM_SHADE_UNAVAILABLE",
                    failedLog = "ZOOM_SHADE_COLLAPSE_FAILED",
                )
            },
            SHADE_COLLAPSE_DELAY_MS,
        )
    }

    /**
     * 调用宿主的 collapsePanels。
     *
     * [unavailableLog] 为宿主没有状态栏服务时输出的日志码；为 null 表示该时机不输出。
     */
    private fun collapsePanels(collapsedLog: String, unavailableLog: String?, failedLog: String) {
        runCatching {
            val statusBar = systemContext()?.getSystemService("statusbar")
            if (statusBar != null) {
                statusBar.javaClass.getMethod("collapsePanels").invoke(statusBar)
                ModuleLog.debug(TAG) { collapsedLog }
            } else if (unavailableLog != null) {
                ModuleLog.debug(TAG) { unavailableLog }
            }
        }.onFailure { ModuleLog.warn(failedLog, it) }
    }

    private fun systemContext(): Context? = OemReflection.systemContext()

    private companion object {
        const val TAG = ModuleLog.TAG

        /** 收起面板的延迟（毫秒）：过早执行会被启动流程重新展开。 */
        const val SHADE_COLLAPSE_DELAY_MS = 60L
    }
}
