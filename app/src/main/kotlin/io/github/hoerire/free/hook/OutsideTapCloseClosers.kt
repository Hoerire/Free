// 合并自：OutsideTapCloseHookInstaller、OutsideTapCloseEvictionHook、OutsideTapCloseExitHook、OutsideTapCloseWindowCloser

package io.github.hoerire.free.hook

import android.annotation.SuppressLint
import android.graphics.Rect
import android.graphics.Region
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import io.github.hoerire.free.logic.OutsideTapCloseModePolicy
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.log.VerboseLog
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.runtime.ModuleEnvironmentState
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.logic.OutsideTapCloseEvictionOrder
import io.github.hoerire.free.platform.coloros.ColorOsFlexibleWindowState
import java.lang.reflect.Method
import io.github.hoerire.free.logic.CloseDecision
import io.github.hoerire.free.logic.ClosePolicy
import io.github.hoerire.free.logic.OutsideTapCloseExitVerdict
import io.github.hoerire.free.platform.coloros.BubbleDemotionGuard
import io.github.hoerire.free.platform.coloros.WindowMuteEvents
import java.lang.reflect.Constructor
import io.github.hoerire.free.runtime.OemClasses
import android.view.View
import io.github.hoerire.free.config.OutsideTapCloseMode

/** 关闭后暂缓改写触摸区：这段空档留给宿主重排剩余贴边浮标。 */
private const val REGION_SETTLE_MS = 900L

/** 反射失败的日志最小间隔，避免热路径刷屏。 */
private const val FAILURE_LOG_GAP_MS = 10_000L

/** 小窗创建后重新触发触摸区计算的时刻。 */
private val REGION_REFRESH_DELAYS = longArrayOf(500L, 1000L, 1600L, 2600L)

/**
 * 「关闭小窗」的 hook 安装器：窗外点击关闭与底部横条关闭。
 *
 * 两组挂钩各自独立安装：任意一组搭不上（类不存在、方法签名变了）只影响它自己，
 * 其余照常工作。所有反射目标都是 system_server 内部实现，因此每个入口都走
 * 「找不到就降级、找到了才装」的路径，而不是让整个安装过程一起失败。
 * 「自动收窗」的退场入口挂钩由 [OutsideTapCloseExitHook] 单独安装，不在这里的安装范围内。
 */
@SuppressLint("PrivateApi")
internal class OutsideTapCloseHookInstaller(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
    private val environment: ModuleEnvironmentState,
) {
    /** 失败日志节流：同一个反射失败会在热路径上反复触发。 */
    private val failures = OutsideTapCloseFailureLog()

    /** 上一次真正执行关闭的时刻。 */
    @Volatile
    private var closeFiredAt = 0L

    /** 最近一次 addFlexibleTask 的任务号与时刻（诊断用）。 */
    @Volatile
    private var lastAddedTaskId = -1

    @Volatile
    private var lastAddedAt = 0L

    fun install(classLoader: ClassLoader) {
        try {
            val entries = OutsideTapCloseSystemEntries.load(classLoader)
            val runtime =
                OutsideTapCloseRuntime(
                    members = OutsideTapCloseMembers.from(entries),
                    onFailure = failures::log,
                    environmentActive = ::environmentActive,
                )
            outsideTapSettingsSource = { configuration.snapshot }
            installCaptionTouchHook(entries, runtime)
            installProtectedRegionHook(entries, runtime)
            installCaptionRefreshHook(entries, runtime)
            configuration.observe(runtime::onSettingsChanged)
            environment.observe { runtime.onSettingsChanged(configuration.snapshot) }
            installPointerHook(entries, runtime)
            ModuleLog.info("OUTSIDE_TAP_INPUT_REGION_HOOK_INSTALLED")
        } catch (caught: ReflectiveOperationException) {
            ModuleLog.warn("OUTSIDE_TAP_TARGET_UNAVAILABLE", caught)
        } catch (caught: LinkageError) {
            ModuleLog.warn("OUTSIDE_TAP_TARGET_LINKAGE_FAILED", caught)
        }
        // 「收成贴边浮标改关闭」单独安装：它的失败不能连累窗外关闭。
        runCatching { OutsideTapCloseExitHook(module, configuration).install(classLoader) }
            .onFailure { failure ->
                ModuleLog.warn(
                    "ZOOM_REPLACE_TO_CLOSE_FAILED_" + failure.javaClass.simpleName + "_" + failure.message,
                    failure,
                )
            }
    }

    /**
     * 环境闸门：锁屏、息屏以及前台应用在排除列表内时都不参与。
     *
     * 这几种状态下没有需要关闭的小窗，触摸还可能穿透到下层界面。
     * 横屏与游戏模式不在排除范围内：「关闭小窗」只处理已打开的小窗，不涉及呼出手势。
     */
    private fun environmentActive(): Boolean =
        OutsideTapCloseModePolicy.environmentAllowed(
            moduleActive = environment.isModuleActive(refreshKeyguard = true),
            foregroundExcluded = environment.isForegroundExcluded(),
        )

    // ---- 底部横条关闭 ----

    /**
     * 挂在 FlexibleCaptionView 自己的触摸分发上，宿主自己的关闭逻辑也从这里进。
     *
     * 不能改挂 View#onTouchEvent：那是所有控件共用的方法，等于给整机每个 View
     * 的触摸分发插一层，system_server 会被拖垮。
     */
    private fun installCaptionTouchHook(entries: OutsideTapCloseSystemEntries, runtime: OutsideTapCloseRuntime) {
        runCatching {
            val dispatch = entries.captionClass.requireOutsideTapMethod("dispatchTouchEvent", MotionEvent::class.java)
            module
                .hook(dispatch)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.system.bottom_close_caption_touch")
                .intercept { hookCall ->
                    val caption = hookCall.thisObject
                    val event = hookCall.getArg(0) as? MotionEvent
                    if (caption != null && event != null) {
                        runCatching { runtime.handleCaptionTouch(caption, event) }
                    }
                    hookCall.proceed()
                }
            ModuleLog.info("BOTTOM_CLOSE_TOUCH_HOOK_INSTALLED")
        }.onFailure { failure -> failures.log("BOTTOM_CLOSE_TOUCH_HOOK_FAILED", failure) }
    }

    // ---- 窗外点击关闭 ----

    /**
     * 改写窗口的触摸区：把「窗口之外、显示区之内的区域」并进触摸区，
     * 这样点在窗外的事件也会先送到标题输入层，模块才有机会判定要不要关窗。
     */
    private fun installProtectedRegionHook(
        entries: OutsideTapCloseSystemEntries,
        runtime: OutsideTapCloseRuntime,
    ) {
        module
            .hook(entries.regionEntry)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.system.outside_tap_input_region")
            .intercept { hookCall ->
                val caption = hookCall.thisObject ?: return@intercept hookCall.proceed()
                val incoming = hookCall.getArg(0) as? Region ?: return@intercept hookCall.proceed()
                // 刚关过窗口时宿主正在重排剩余贴边浮标；此刻再改触摸区会把重排放大成闪烁。
                if (SystemClock.uptimeMillis() - closeFiredAt < REGION_SETTLE_MS) {
                    return@intercept hookCall.proceed()
                }
                runtime.rememberIncoming(caption, incoming)
                val plan =
                    try {
                        runtime.planRegion(caption, incoming, configuration.snapshot)
                    } catch (caught: ReflectiveOperationException) {
                        runtime.dropProtection(caption)
                        failures.log("OUTSIDE_TAP_REGION_REFLECTION_FAILED", caught)
                        null
                    } catch (caught: RuntimeException) {
                        runtime.dropProtection(caption)
                        failures.log("OUTSIDE_TAP_REGION_FAILED", caught)
                        null
                    }
                if (plan == null) return@intercept hookCall.proceed()
                val result = hookCall.proceed(arrayOf(plan.region))
                runtime.confirmProtected(caption, plan.task)
                result
            }
    }

    /**
     * 小窗刚创建时窗口还是全屏尺寸，算不出窗外区域；等动画走完再触发一次计算。
     *
     * 顺带记下刚创建的任务：驱逐排序要保证它不会被宿主从尾部踢掉，
     * 否则会出现「新窗开出来立刻被自己关掉」。
     */
    private fun installCaptionRefreshHook(
        entries: OutsideTapCloseSystemEntries,
        runtime: OutsideTapCloseRuntime,
    ) {
        runCatching {
            val addTask = entries.controllerClass.requireOutsideTapMethod("addFlexibleTask", entries.taskClass)
            val scheduler = Handler(Looper.getMainLooper())
            module
                .hook(addTask)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.system.caption_region_refresh")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    val controller = hookCall.thisObject
                    val added = hookCall.getArg(0)
                    if (controller != null && added != null) {
                        rememberFreshTask(added)
                        REGION_REFRESH_DELAYS.forEach { delay ->
                            scheduler.postDelayed(
                                { runCatching { runtime.refreshCaptionRegion(controller, added) } },
                                delay,
                            )
                        }
                    }
                    proceeded
                }
        }.onFailure { failure -> failures.log("OUTSIDE_TAP_REFRESH_HOOK_FAILED", failure) }
    }

    /**
     * 记下刚创建的小窗任务。
     *
     * 驱逐排序要保证新窗口不会被宿主从尾部踢掉；同时把加入时的 bounds 打成一行日志——
     * 复用小窗任务时不走 calcLaunchBounds，这行是「窗口最终摆在哪」的唯一现场证据。
     */
    private fun rememberFreshTask(task: Any) {
        lastAddedTaskId = OutsideTapCloseTaskAccess.taskIdOf(task)
        lastAddedAt = SystemClock.uptimeMillis()
        if (!VerboseLog.enabled) return
        val bounds = OemReflection.callNoArg(task, "getBounds") as? Rect
        ModuleLog.debug {
            "ZOOM_ADD_task" + lastAddedTaskId + "_" + (OutsideTapCloseTaskAccess.packageOfTask(task) ?: "-") +
                "_" + (bounds?.flattenToString() ?: "-")
        }
    }

    /** 全局指针监听：窗外短点击的判定入口。 */
    private fun installPointerHook(entries: OutsideTapCloseSystemEntries, runtime: OutsideTapCloseRuntime) {
        module
            .hook(entries.pointerEntry)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.system.outside_tap_close")
            .intercept { hookCall ->
                val listener = hookCall.thisObject
                val event = hookCall.getArg(0) as? MotionEvent
                val candidate = tapStep(runtime, listener, event)
                val proceeded = hookCall.proceed()
                if (listener != null && candidate != null) {
                    fireOutsideClose(runtime, listener, candidate)
                }
                proceeded
            }
    }

    /** 把这次指针事件交给手势状态机；返回「该关哪个任务」，不关时为 null。 */
    private fun tapStep(runtime: OutsideTapCloseRuntime, listener: Any?, event: MotionEvent?): Any? {
        if (listener == null || event == null) return null
        return try {
            runtime.handleBeforePointer(listener, event, configuration.snapshot)
        } catch (caught: ReflectiveOperationException) {
            runtime.interrupt(listener)
            failures.log("OUTSIDE_TAP_RUNTIME_REFLECTION_FAILED", caught)
            null
        } catch (caught: RuntimeException) {
            runtime.interrupt(listener)
            failures.log("OUTSIDE_TAP_RUNTIME_FAILED", caught)
            null
        }
    }

    /**
     * 执行一次关闭。
     *
     * 一次窗外点击会连续投递多个 pointer 事件；逐个关闭会表现为屏幕连续闪烁，
     * 所以用一个短窗口把同一串事件压成一次。
     */
    private fun fireOutsideClose(runtime: OutsideTapCloseRuntime, listener: Any, task: Any) {
        val timestamp = SystemClock.uptimeMillis()
        if (timestamp - closeFiredAt < OUTSIDE_TAP_CLOSE_REPEAT_WINDOW_MS) return
        closeFiredAt = timestamp
        if (VerboseLog.enabled) ModuleLog.debug { "OUTSIDE_TAP_CLOSE_FIRED" }
        try {
            runtime.handleOutsideTapClose(listener, task)
        } catch (caught: ReflectiveOperationException) {
            failures.log("OUTSIDE_TAP_CLOSE_REFLECTION_FAILED", caught)
        } catch (caught: RuntimeException) {
            failures.log("OUTSIDE_TAP_CLOSE_FAILED", caught)
        }
    }
}

/**
 * 失败日志节流：同一个反射失败会在热路径上反复触发，按固定间隔只输出一条。
 */
private class OutsideTapCloseFailureLog {
    /** 上一条失败日志的时间；初值取负，保证第一条一定打得出来。 */
    @Volatile
    private var lastAt = -FAILURE_LOG_GAP_MS

    fun log(code: String, throwable: Throwable) {
        val timestamp = SystemClock.uptimeMillis()
        if (timestamp - lastAt < FAILURE_LOG_GAP_MS) return
        lastAt = timestamp
        ModuleLog.warn(code, throwable)
    }
}


/** 宿主「该谁退出」裁决可能出现的两个 determineFlexibleTaskToExit 参数个数。 */
private val DETERMINE_EXIT_ARITIES = intArrayOf(5, 4)

/**
 * 小窗数量超限时的驱逐顺序挂钩：只把待驱逐列表重排成「最旧在尾部」，不改变任何判定。
 *
 * 宿主的超限判定把浮动窗口排成一个列表（头部是最新创建的），再从尾部往前踢，
 * 于是最新的窗口反而最先被收掉。重排后踢谁、怎么踢、动画怎么播全部交回宿主，
 * 关闭与创建仍落在同一次超限处理里。排序规则见 [OutsideTapCloseEvictionOrder]。
 */
internal class OutsideTapCloseEvictionHook(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    fun install(controllerClass: Class<*>) {
        val budgetEntry = outsideTapMethod(controllerClass, "handleExceedLimitFlexibleTask", 6)
        if (budgetEntry == null) {
            ModuleLog.warn("ZOOM_VICTIM_ORDER_NO_METHOD")
        } else {
            hookEvictionOrder(budgetEntry, "free.system.victim_order.budget", listArgument = 1)
        }
        // 另一条限制驱动入口（非 panoramic 的焦点重算走这里）。日志中尚未出现调用，
        // 但入口存在，排序必须一致；这里只排序、不拦截，判定与时机完全不动。
        for (arity in DETERMINE_EXIT_ARITIES) {
            val entry = outsideTapMethod(controllerClass, "determineFlexibleTaskToExit", arity) ?: continue
            hookEvictionOrder(
                entry,
                "free.system.victim_order.determine_" + entry.parameterCount,
                listArgument = 2,
            )
        }
    }

    /** 只重排列表的 hook；排序失败不得影响宿主自身的驱逐流程，因此整段捕获异常。 */
    private fun hookEvictionOrder(entry: Method, hookId: String, listArgument: Int) {
        module
            .hook(entry)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId(hookId)
            .intercept { hookCall ->
                // 只服务「自动收窗」：不关窗时保持宿主原生的驱逐顺序。
                if (configuration.snapshot.autoCloseWindowEffective) {
                    val tasks = hookCall.args.getOrNull(listArgument) as? MutableList<Any?>
                    if (tasks != null) runCatching { reorderForEviction(tasks) }
                }
                hookCall.proceed()
            }
    }

    private fun reorderForEviction(tasks: MutableList<Any?>) {
        val verbose = VerboseLog.enabled && tasks.isNotEmpty()
        if (verbose) ModuleLog.debug { "ZOOM_VICTIM_BEFORE_" + joinTaskIds(tasks) }
        val reordered =
            OutsideTapCloseEvictionOrder.reorderOldestLast(
                tasks,
                isMiniWindow = { isMiniZoomTask(it) },
                activeKey = { OutsideTapCloseEvictionOrder.activeKey(lastActiveTimeOf(it)) },
                taskId = { OutsideTapCloseTaskAccess.taskIdOf(it) },
            )
        if (reordered && verbose) ModuleLog.debug { "ZOOM_VICTIM_ORDER_OLDEST_LAST" }
        if (verbose) ModuleLog.debug { "ZOOM_VICTIM_AFTER_" + joinTaskIds(tasks) }
    }

    /** 列表内容转成任务号，仅用于诊断。 */
    private fun joinTaskIds(tasks: List<Any?>): String =
        buildString {
            tasks.forEachIndexed { index, task ->
                if (index > 0) append(',')
                append(OutsideTapCloseTaskAccess.taskIdOf(task))
            }
        }

    /** 迷你窗是收起态，额度裁决不该把它踢掉。 */
    private fun isMiniZoomTask(task: Any?): Boolean =
        task != null &&
            ColorOsFlexibleWindowState.zoomStateOf(task) == ColorOsFlexibleWindowState.MINI

    /**
     * 任务最近一次被激活的时间；字段缺失或读取失败为 null。
     *
     * 宿主的 Task.lastActiveTime 写的是 elapsedRealtime，是判断「哪个窗口最旧」的依据；
     * 任务号只是创建顺序，宿主复用同应用的 task 时编号很旧却刚刚被激活。
     */
    private fun lastActiveTimeOf(task: Any?): Long? {
        val type = task?.javaClass ?: return null
        val stamp = outsideTapField(type, "lastActiveTime") ?: return null
        return runCatching { stamp.getLong(task) }.getOrNull()
    }
}


/** 拦截初期的配置重读配额，用完后只认内存快照。 */
private const val CONFIG_RELOAD_BUDGET = 3

/**
 * 「自动收窗」的退场入口挂钩：把「因窗口超过上限被收成贴边浮标」改成「直接关闭」。
 *
 * 判据是调用栈：宿主的超限/统一裁决固定经过 updateTaskMaxNum*、handleFlexibleExChange、
 * determineFlexibleTaskToExit、setLastFlexibleTaskToExit 这几处入口；用户手动拖到边缘
 * 走的是拖拽入口，不经过它们，因此不会被误伤。命中时把 ToFloat（exitTo:5）换成
 * ToBack（exitTo:6）。
 *
 * 与窗外点击关闭分开安装：这里的反射目标缺失时只记录告警，不影响其它挂钩。
 */
internal class OutsideTapCloseExitHook(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    /** 前几次拦截里允许强制重读磁盘配置的次数。 */
    @Volatile
    private var configReloadsLeft = CONFIG_RELOAD_BUDGET

    /** 宿主「退场入口」与「退出到后台策略」的构造器，留给后续扩展使用。 */
    @Volatile
    private var exitInnerLocked: Method? = null

    @Volatile
    private var exitBackConstructor: Constructor<*>? = null

    fun install(loader: ClassLoader) {
        val controllerClass = loader.loadClass(OemClasses.FLEXIBLE_TASK_CONTROLLER)
        // 基类的存在性先确认：拿不到它，下面的构造器与退场入口都无从校验。
        loader.loadClass(OemClasses.ABS_FLEXIBLE_TASK_EXIT_STRATEGY)
        val floatStrategyClass = loader.loadClass(OemClasses.EXIT_FLEXIBLE_TASK_TO_FLOAT_STRATEGY)
        val backStrategyClass = loader.loadClass(OemClasses.EXIT_FLEXIBLE_TASK_TO_BACK_STRATEGY)
        val exitEntry =
            outsideTapMethod(controllerClass, "exitFlexibleTaskWindowInnerLocked", 1)
                ?: run {
                    ModuleLog.warn("ZOOM_REPLACE_TO_CLOSE_NO_METHOD")
                    return
                }
        val taskClass = loader.loadClass(OemClasses.TASK)
        val backConstructor =
            backStrategyClass.declaredConstructors
                .firstOrNull { candidate ->
                    candidate.parameterTypes.size == 2 &&
                        candidate.parameterTypes[0].isAssignableFrom(taskClass) &&
                        candidate.parameterTypes[1] == Boolean::class.javaPrimitiveType
                }
                ?.apply { isAccessible = true }
                ?: run {
                    ModuleLog.warn("ZOOM_REPLACE_TO_CLOSE_NO_CTOR")
                    return
                }
        // 台账超限时要用同一个退场入口关掉最旧的窗口。
        exitInnerLocked = exitEntry
        exitBackConstructor = backConstructor
        OutsideTapCloseEvictionHook(module, configuration).install(controllerClass)
        module
            .hook(exitEntry)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.system.replace_to_close")
            .intercept { hookCall ->
                val settings = configuration.snapshot
                if (!settings.enabled) return@intercept hookCall.proceed()
                val strategy = hookCall.args.getOrNull(0)
                val floatExit = strategy != null && floatStrategyClass.isInstance(strategy)
                // 气泡启动前刚把旧窗口退成迷你窗：只放行宿主数量裁决针对本次相关窗口的
                // 浮动退场，且总闸须生效；用户关窗（ToBack）与其它窗口的退场照常执行。
                if (floatExit && settings.zoomInteractionActive &&
                    BubbleDemotionGuard.windowActive() &&
                    OutsideTapCloseExitVerdict.fromSystem(Throwable().stackTrace) &&
                    BubbleDemotionGuard.consumeFor(
                        OutsideTapCloseTaskAccess.taskIdOfStrategy(strategy),
                        OutsideTapCloseTaskAccess.packageOfStrategy(strategy),
                    )
                ) {
                    ModuleLog.debug { "ZOOM_BUBBLE_EXIT_SKIPPED" }
                    return@intercept null
                }
                // 标题栏 ×、宿主自己的关闭入口也走这里。用户明确关窗时必须先挂「正在关窗」，
                // 否则贴边挂机会挡下这轮的隐藏动作：任务回后台了，窗口却还留在屏幕上。
                if (strategy != null && backStrategyClass.isInstance(strategy)) {
                    markUserClosing(strategy)
                }
                // 长按静音的回收：退成贴边浮标的窗口还有效，静音保持；其余退场就是窗口没了。
                if (!floatExit) {
                    WindowMuteEvents.windowClosed(OutsideTapCloseTaskAccess.taskIdOfStrategy(strategy))
                }
                // 收贴边时交来的策略类偶尔不是浮动策略，只在诊断模式里留痕。
                if (strategy != null && !floatExit && VerboseLog.enabled) {
                    ModuleLog.debug { "ZOOM_EXIT_NOT_FLOAT_" + strategy.javaClass.simpleName }
                }
                if (floatExit) reloadSettingsWhenStale()
                if (floatExit && configuration.snapshot.autoCloseWindowEffective) {
                    // 宿主的「谁该退出」有两条入口：超出数量上限与统一裁决。冷启动新窗口
                    // 走的是后者，只认前者时判据不成立，旧窗口就会被原样收成贴边浮标。
                    val fromSystemVerdict = OutsideTapCloseExitVerdict.fromSystem(Throwable().stackTrace)
                    // 应用自己变小窗时，裁决收到的浮动条数不会超过设置值，闸门已经把它
                    // 挡在退场之前；能走到这里的都是真超限的驱逐。
                    val decision =
                        ClosePolicy.decide(
                            autoCloseEnabled = true,
                            isFloatExitStrategy = floatExit,
                            fromSystemVerdict = fromSystemVerdict,
                        )
                    if (VerboseLog.enabled) {
                        ModuleLog.debug {
                            "ZOOM_CLOSE_POLICY_" + decision.name + "_limit" +
                                (if (fromSystemVerdict) 1 else 0)
                        }
                    }
                    if (decision == CloseDecision.ReplaceWithToBack) {
                        val replacement = closeReplacementFor(strategy, backConstructor)
                        if (replacement != null) {
                            val closeId = OutsideTapCloseTaskAccess.taskIdOf(replacement.task)
                            // 替换成 to-back 这条同样要挂标记：否则贴边保活会挡住隐藏，
                            // 表现为关不掉、窗口一直压在最上层。
                            if (closeId > 0) TaskCloseGuard.begin(closeId)
                            TaskCloseGuard.markClosingPackage(OutsideTapCloseTaskAccess.packageOfTask(replacement.task))
                            if (VerboseLog.enabled) {
                                ModuleLog.debug { "ZOOM_REPLACE_TO_CLOSE_task" + closeId }
                            }
                            // 退场变成了真关窗：窗口确实没了，静音要回收。
                            WindowMuteEvents.windowClosed(closeId)
                            // 同帧换成 ToBack；退场动画仍交给宿主照常播完。
                            return@intercept hookCall.proceed(arrayOf(replacement.strategy))
                        }
                    }
                }
                hookCall.proceed()
            }
        ModuleLog.info("ZOOM_REPLACE_TO_CLOSE_INSTALLED")
    }

    /** 快照里「自动收窗」还没打开时，用一次配额重读磁盘（可能刚在设置里拨开）。 */
    private fun reloadSettingsWhenStale() {
        if (configuration.snapshot.autoCloseWindowEffective) return
        if (configReloadsLeft <= 0) return
        configReloadsLeft--
        configuration.forceReload()
    }

    /** 用同一个退场入口构造「退出到后台」策略；构造不出来时返回 null。 */
    private fun closeReplacementFor(strategy: Any?, constructor: Constructor<*>): OutsideTapCloseReplacement? {
        val source = strategy ?: return null
        val task =
            runCatching { outsideTapField(source.javaClass, "mTask")?.get(source) }
                .getOrNull()
                ?: return null
        val replacement =
            runCatching { constructor.newInstance(task, true) }.getOrNull()
                ?: return null
        return OutsideTapCloseReplacement(task, replacement)
    }

    /** 用户明确关窗：先挂「正在关窗」，再按包名挡住自动贴边的误判。 */
    private fun markUserClosing(strategy: Any) {
        val closingId = OutsideTapCloseTaskAccess.taskIdOfStrategy(strategy)
        if (closingId > 0) TaskCloseGuard.begin(closingId)
        TaskCloseGuard.markClosingPackage(OutsideTapCloseTaskAccess.packageOfStrategy(strategy))
    }
}

/** 一次「收贴边浮标 → 关窗」替换：要关闭的任务与交给宿主的退场策略。 */
private class OutsideTapCloseReplacement(val task: Any, val strategy: Any)


/** 同一次点击里重复触发关闭的抑制窗口。 */
internal const val OUTSIDE_TAP_CLOSE_REPEAT_WINDOW_MS = 400L

/** 提交关闭后多久复核；略长于一次退场动画即可。 */
private const val CLOSE_RECHECK_DELAY_MS = 500L

/**
 * 关窗动作：按宿主自己的链路关闭普通小窗，并复核退出是否生效。
 *
 * 关闭步骤：
 * 1. 去重：同一窗口短时间内只关一次；
 * 2. 先让「轻量打开」状态结清；
 * 3. 构造 ExitFlexibleTaskToBackStrategy(true) 并标注来源，否则会落到强制动画分支；
 * 4. 用同一个退场入口真正退出窗口；
 * 5. 失败时退回 View 层点宿主自己的关闭按钮，再失败就合成一次点击。
 *
 * 缺了 2、3 两步直接调 WMS，窗口状态会和宿主记的不一致，反复关闭会拖垮 system_server。
 */
internal class OutsideTapCloseWindowCloser(
    private val members: OutsideTapCloseMembers,
    private val host: OutsideTapCloseHostAccess,
    private val state: OutsideTapCloseState,
    private val environmentActive: () -> Boolean,
) {
    /** 关窗由输入线程触发，必须回主线程执行，否则会和窗口退出流程抢锁。 */
    private val mainHandler = Handler(Looper.getMainLooper())

    /** 同一窗口短时间内的重复关闭抑制。 */
    private var lastCloseAt = 0L

    /** 把关闭投递到主线程；供输入回调上的调用方使用，失败不向输入回调抛出。 */
    fun postClose(controller: Any, task: Any, caption: Any?) {
        mainHandler.post { runCatching { closeZoomWindow(controller, task, caption) } }
    }

    /** 窗外点击确认后走的关闭入口；调用方已做过去抖。 */
    fun handleOutsideTapClose(listener: Any, task: Any) {
        if (!environmentActive()) return
        val controller = members.listenerController.get(listener) ?: return
        closeZoomWindow(controller, task, captionForTask(task))
    }

    /** 关闭小窗；前置条件在执行时逐项复核，任一不满足即放弃。 */
    fun closeZoomWindow(controller: Any, task: Any, caption: Any?) {
        // 关闭可能经主线程异步执行：按当前快照复核总闸与环境，任一关闭则放弃。
        val settings = outsideTapSettings() ?: return
        val mode =
            OutsideTapCloseModePolicy.activeMode(
                zoomInteractionActive = settings.zoomInteractionActive,
                environmentActive = { environmentActive() },
                configured = settings.outsideTapCloseMode,
            )
        if (mode == OutsideTapCloseMode.Disabled) return
        if (host.topZoomTask(controller) !== task) return
        if (!host.isOrdinaryZoom(controller, task)) return
        val timestamp = SystemClock.uptimeMillis()
        if (timestamp - lastCloseAt < OUTSIDE_TAP_CLOSE_REPEAT_WINDOW_MS) return
        lastCloseAt = timestamp
        // 关闭是用户的明确意图：先让贴边挂机放开这个任务，否则只会暂停、窗口不消失。
        val taskId = taskIdViaAccessor(task)
        TaskCloseGuard.begin(taskId)
        val throughStrategy = exitThroughStrategy(controller, task, caption)
        ModuleLog.info("BOTTOM_CLOSE_STRATEGY_" + throughStrategy)
        if (throughStrategy) {
            verifyCloseLater(controller, task, caption, taskId)
        } else {
            closeViaCaptionView(caption)
        }
    }

    /** 按任务反查已记录的 caption，用于 View 层回退；查不到时为 null。 */
    private fun captionForTask(task: Any): Any? =
        state.captionForTask(task) { caption -> host.captionTask(caption) }

    /** 走宿主原生退场链路；任一步拿不到就返回 false，交给 View 层兜底。 */
    private fun exitThroughStrategy(controller: Any, task: Any, caption: Any?): Boolean =
        runCatching {
            if (caption != null) settleLightOpen(controller, caption)
            val strategy = buildBackExitStrategy(controller, task) ?: return@runCatching false
            callNativeExit(controller, strategy)
            true
        }.getOrDefault(false)

    /** 让「轻量打开」状态先结清。 */
    private fun settleLightOpen(controller: Any, caption: Any) {
        val settle =
            controller.javaClass.methods.firstOrNull {
                it.name == "handleCloseEventForLightOpenIfNeed" && it.parameterCount == 1
            } ?: return
        settle.apply { isAccessible = true }
        runCatching { settle.invoke(controller, caption) }
    }

    /** 构造 ToBack 退场策略并标注来源（1）；拿不到构造函数时返回 null。 */
    private fun buildBackExitStrategy(controller: Any, task: Any): Any? {
        val loader = controller.javaClass.classLoader
        val strategyClass =
            Class.forName(OemClasses.EXIT_FLEXIBLE_TASK_TO_BACK_STRATEGY, false, loader)
        val constructor =
            strategyClass.declaredConstructors.firstOrNull { candidate ->
                candidate.parameterTypes.size == 2 &&
                    candidate.parameterTypes[1] == Boolean::class.javaPrimitiveType
            } ?: return null
        constructor.apply { isAccessible = true }
        val strategy = constructor.newInstance(task, true)
        strategyClass.methods
            .firstOrNull { it.name == "setSourceFrom" && it.parameterTypes.size == 1 }
            ?.let { setter ->
                setter.apply { isAccessible = true }
                runCatching { setter.invoke(strategy, 1) }
            }
        return strategy
    }

    /** 真正退出窗口：走同一个 innerLocked 入口，参数是策略对象。 */
    private fun callNativeExit(controller: Any, strategy: Any) {
        val baseClass =
            Class.forName(
                OemClasses.ABS_FLEXIBLE_TASK_EXIT_STRATEGY,
                false,
                controller.javaClass.classLoader,
            )
        val inner = controller.javaClass.getMethod("exitFlexibleTaskWindowInnerLocked", baseClass)
        inner.apply { isAccessible = true }
        inner.invoke(controller, strategy)
    }

    /**
     * 复核：从贴边浮标还原、刚转过方向的任务，偶尔会使本次退出被宿主丢弃，
     * 窗口停在原地（表现为「点了横条没反应」）。等退场动画走完再看一眼，
     * 还是同一个顶层普通小窗就退回 View 层点一次关闭按钮。
     */
    private fun verifyCloseLater(controller: Any, task: Any, caption: Any?, taskId: Int) {
        mainHandler.postDelayed(
            {
                runCatching {
                    if (TaskCloseGuard.active(taskId) &&
                        host.topZoomTask(controller) === task &&
                        host.isOrdinaryZoom(controller, task)
                    ) {
                        ModuleLog.warn("BOTTOM_CLOSE_STUCK_task" + taskId, null)
                        closeViaCaptionView(caption)
                    }
                }
            },
            CLOSE_RECHECK_DELAY_MS,
        )
    }

    /**
     * 回退到 View 层关闭：点宿主自己的关闭按钮。
     *
     * 这条路完全不碰 WMS，最安全；performClick 无效时再合成一次 DOWN/UP。
     */
    private fun closeViaCaptionView(caption: Any?) {
        val closeAnchor = captionCloseAnchor(caption) ?: return
        val clicked = runCatching { closeAnchor.performClick() }.getOrDefault(false)
        ModuleLog.info("BOTTOM_CLOSE_PERFORM_CLICK_" + clicked)
        if (clicked) return
        runCatching { sendSyntheticClick(closeAnchor) }
            .onFailure { failure -> ModuleLog.warn("BOTTOM_CLOSE_CLICK_FAILED", failure) }
    }

    /** caption 上的关闭按钮；只查本类声明，不做继承链回退。 */
    private fun captionCloseAnchor(caption: Any?): View? {
        val holder = caption ?: return null
        return runCatching {
            holder.javaClass.getDeclaredField("mCloseView").apply { isAccessible = true }.get(holder) as? View
        }.getOrNull()
    }

    private fun sendSyntheticClick(anchor: View) {
        val location = IntArray(2)
        anchor.getLocationInWindow(location)
        val centerX = location[0] + anchor.width / 2f
        val centerY = location[1] + anchor.height / 2f
        val timestamp = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(timestamp, timestamp, MotionEvent.ACTION_DOWN, centerX, centerY, 0)
        val up = MotionEvent.obtain(timestamp, timestamp + 40, MotionEvent.ACTION_UP, centerX, centerY, 0)
        anchor.dispatchTouchEvent(down)
        anchor.dispatchTouchEvent(up)
        down.recycle()
        up.recycle()
        ModuleLog.info("BOTTOM_CLOSE_SYNTHETIC_CLICK")
    }

    /** Task.getTaskId()：底部横条关闭这条链路只用公开访问器取任务号；取不到为 -1。 */
    private fun taskIdViaAccessor(task: Any): Int =
        runCatching {
            task.javaClass.methods
                .firstOrNull { it.name == "getTaskId" && it.parameterCount == 0 }
                ?.apply { isAccessible = true }
                ?.invoke(task) as? Int
        }.getOrNull() ?: -1
}
