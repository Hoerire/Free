package io.github.hoerire.free.hook.launch

import io.github.hoerire.free.log.ModuleLog
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.runtime.OemClasses
import io.github.hoerire.free.platform.coloros.BubbleDemotionGuard
import io.github.hoerire.free.runtime.ModuleEnvironmentState
import io.github.hoerire.free.platform.coloros.ColorOsPlatform
import java.lang.reflect.Field
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean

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
            val mini = io.github.hoerire.free.platform.coloros.ColorOsFlexibleWindowState.MINI
            tasks.count {
                io.github.hoerire.free.platform.coloros.ColorOsFlexibleWindowState.zoomStateOf(it) == mini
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
