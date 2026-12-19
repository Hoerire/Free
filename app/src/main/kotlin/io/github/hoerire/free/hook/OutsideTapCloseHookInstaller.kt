package io.github.hoerire.free.hook

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.graphics.Region
import android.graphics.RegionIterator
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.config.OutsideTapCloseMode
import io.github.hoerire.free.gesture.ImeTransitionGuard
import io.github.hoerire.free.gesture.OutsideTapGestureEngine
import io.github.hoerire.free.gesture.ScreenRect
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.log.VerboseLog
import io.github.hoerire.free.logic.CloseDecision
import io.github.hoerire.free.logic.ClosePolicy
import io.github.hoerire.free.platform.coloros.BubbleDemotionGuard
import io.github.hoerire.free.platform.coloros.ColorOsDisplayContentImeAccess
import io.github.hoerire.free.platform.coloros.ColorOsFlexibleWindowState
import io.github.hoerire.free.platform.coloros.ColorOsImeInsetsAccess
import io.github.hoerire.free.platform.coloros.ColorOsTaskImeBoundsAccess
import io.github.hoerire.free.platform.coloros.WindowMuteEvents
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.util.IdentityHashMap
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

/** 诊断日志的固定标签：与系统日志混排时靠它过滤。 */
private const val DIAG_TAG = "FFOUT"

/** 同一次点击里重复触发关闭的抑制窗口。 */
private const val CLOSE_REPEAT_WINDOW_MS = 400L

/** 关闭后暂缓改写触摸区：这段空档留给系统重排剩余浮标。 */
private const val REGION_SETTLE_MS = 900L

/** 提交关闭后多久复核；略长于一次退场动画即可。 */
private const val CLOSE_RECHECK_DELAY_MS = 500L

/** 反射失败的日志最小间隔，避免热路径刷屏。 */
private const val FAILURE_LOG_GAP_MS = 10_000L

/** 底部横条命中区：高 32dp，两侧各让出 15% 再放宽 6dp。 */
private const val STRIP_HEIGHT_DP = 32f
private const val STRIP_SIDE_SLACK_DP = 6f
private const val STRIP_SIDE_MARGIN_PERCENT = 15

/** 点按判定：按住超过 400ms 算长按，位移超过 8dp 算滑动。 */
private const val TAP_HOLD_LIMIT_MS = 400L
private const val TAP_DRIFT_LIMIT_DP = 8f

/** 向上位移超过 4dp 即判为上滑（变迷你窗），不再当点击处理。 */
private const val TAP_UPWARD_GUARD_DP = 4f

/** caption 与窗口可见边界之间的缩放比容许误差。 */
private const val CAPTION_SCALE_TOLERANCE = 0.02f

/** 普通小窗在系统里的柔性状态值；其余状态由系统自己管。 */
private const val ORDINARY_ZOOM_STATE = 1

/** 拦截初期的配置重读配额，用完后只认内存快照。 */
private const val CONFIG_RELOAD_BUDGET = 3

/** TouchListener 是内部类，只能按二进制名加载。 */
private const val TOUCH_LISTENER_CLASS =
    "com.android.server.wm.FlexibleTaskController\$TouchListener"

/** 小窗创建后重新触发触摸区计算的时刻。 */
private val REGION_REFRESH_DELAYS = longArrayOf(500L, 1000L, 1600L, 2600L)

/** 系统「该谁退出」裁决可能出现的两个 determineFlexibleTaskToExit 参数个数。 */
private val DETERMINE_EXIT_ARITIES = intArrayOf(5, 4)

/** 系统裁决入口的方法名前缀：超限路径与统一裁决路径各一组。 */
private val VERDICT_ENTRIES = arrayOf(
    "updateTaskMaxNum",
    "handleFlexibleExChange",
    "determineFlexibleTaskToExit",
    "setLastFlexibleTaskToExit",
)

/** 当前配置快照的来源；安装时注入，运行时无需持有安装器。 */
@Volatile
private var captionSettingsSource: (() -> ModuleSettingsSnapshot?)? = null

/** 底部横条点击用的配置快照；尚未注入时不处理（返回 null）。 */
private fun settingsForCaption(): ModuleSettingsSnapshot? = captionSettingsSource?.invoke()

/**
 * 小窗相关的三组 hook 安装器：窗外点击关闭、底部横条关闭、以及「收浮标改关闭」。
 *
 * 三组各自独立安装：任意一组搭不上（类不存在、方法签名变了）只影响它自己，
 * 其余两组照常工作。所有反射目标都是 system_server 内部实现，因此每个入口都
 * 走「找不到就降级、找到了才装」的路径，而不是让整个安装过程一起失败。
 */
@SuppressLint("PrivateApi")
internal class OutsideTapCloseHookInstaller(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
    private val environment: ModuleEnvironmentState,
) {
    /** 上一条失败日志的时间；初值取负，保证第一条一定打得出来。 */
    @Volatile
    private var failureLogStamp = -FAILURE_LOG_GAP_MS

    /** 前几次拦截里允许强制重读磁盘配置的次数。 */
    @Volatile
    private var configReloadsLeft = CONFIG_RELOAD_BUDGET

    /** 上一次真正执行关闭的时刻。 */
    @Volatile
    private var closeFiredAt = 0L

    /** 最近一次 addFlexibleTask 的任务号与时刻（诊断用）。 */
    @Volatile
    private var lastAddedTaskId = -1

    @Volatile
    private var lastAddedAt = 0L

    /** 系统「退场入口」与「退出到后台策略」的构造器，留给后续扩展使用。 */
    @Volatile
    private var exitInnerLocked: Method? = null

    @Volatile
    private var exitBackConstructor: Constructor<*>? = null

    fun install(classLoader: ClassLoader) {
        try {
            val entries = SystemEntries.load(classLoader)
            val runtime =
                OutsideTapRuntime(
                    members = CaptionReflection.from(entries),
                    onFailure = ::logFailure,
                    environmentActive = ::environmentActive,
                )
            captionSettingsSource = { configuration.snapshot }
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
        // 「收浮标改关闭」单独安装：它的失败不能连累窗外关闭。
        runCatching { installReplaceToClose(classLoader) }
            .onFailure { failure ->
                ModuleLog.warn(
                    "ZOOM_REPLACE_TO_CLOSE_FAILED_" + failure.javaClass.simpleName + "_" + failure.message,
                    failure,
                )
            }
    }

    /**
     * 环境总开关：锁屏、息屏以及被排除的前台应用都不参与。
     *
     * 这几种状态下没有需要关闭的小窗，触摸还可能穿透到下层界面。
     * 横屏与游戏模式不在排除范围内：该功能只处理已打开的小窗，不涉及呼出手势。
     */
    private fun environmentActive(): Boolean =
        environment.isModuleActive(refreshKeyguard = true) && !environment.isForegroundExcluded()

    // ---- 底部横条关闭 ----

    /**
     * 挂在 FlexibleCaptionView 自己的触摸分发上，系统自己的关闭逻辑也从这里进。
     *
     * 不能改挂 View#onTouchEvent：那是所有控件共用的方法，等于给整机每个 View
     * 的触摸分发插一层，system_server 会被拖垮。
     */
    private fun installCaptionTouchHook(entries: SystemEntries, runtime: OutsideTapRuntime) {
        runCatching {
            val dispatch = entries.captionClass.requireMethod("dispatchTouchEvent", MotionEvent::class.java)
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
        }.onFailure { failure -> logFailure("BOTTOM_CLOSE_TOUCH_HOOK_FAILED", failure) }
    }

    // ---- 窗外点击关闭 ----

    /**
     * 改写窗口的触摸区：把「窗口之外、显示区之内的区域」并进触摸区，
     * 这样点在窗外的事件也会先送到标题输入层，模块才有机会判定要不要关窗。
     */
    private fun installProtectedRegionHook(entries: SystemEntries, runtime: OutsideTapRuntime) {
        module
            .hook(entries.regionEntry)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.system.outside_tap_input_region")
            .intercept { hookCall ->
                val caption = hookCall.thisObject ?: return@intercept hookCall.proceed()
                val incoming = hookCall.getArg(0) as? Region ?: return@intercept hookCall.proceed()
                // 刚关过窗口时系统正在重排剩余浮标；此刻再改触摸区会把重排放大成闪烁。
                if (SystemClock.uptimeMillis() - closeFiredAt < REGION_SETTLE_MS) {
                    return@intercept hookCall.proceed()
                }
                runtime.rememberIncoming(caption, incoming)
                val plan =
                    try {
                        runtime.planRegion(caption, incoming, configuration.snapshot)
                    } catch (caught: ReflectiveOperationException) {
                        runtime.dropProtection(caption)
                        logFailure("OUTSIDE_TAP_REGION_REFLECTION_FAILED", caught)
                        null
                    } catch (caught: RuntimeException) {
                        runtime.dropProtection(caption)
                        logFailure("OUTSIDE_TAP_REGION_FAILED", caught)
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
     * 顺带记下刚创建的任务：驱逐排序要保证它不会被系统从尾部踢掉，
     * 否则会出现「新窗开出来立刻被自己关掉」。
     */
    private fun installCaptionRefreshHook(entries: SystemEntries, runtime: OutsideTapRuntime) {
        runCatching {
            val addTask = entries.controllerClass.requireMethod("addFlexibleTask", entries.taskClass)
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
        }.onFailure { failure -> logFailure("OUTSIDE_TAP_REFRESH_HOOK_FAILED", failure) }
    }

    /**
     * 记下刚创建的小窗任务。
     *
     * 驱逐排序要保证新窗口不会被系统从尾部踢掉；同时把加入时的 bounds 打成一行日志——
     * 复用小窗任务时不再走 calcLaunchBounds，这行是「窗口最终摆在哪」的唯一现场证据。
     */
    private fun rememberFreshTask(task: Any) {
        lastAddedTaskId = taskIdOf(task)
        lastAddedAt = SystemClock.uptimeMillis()
        if (!VerboseLog.enabled) return
        val bounds = OemReflection.callNoArg(task, "getBounds") as? Rect
        ModuleLog.debug {
            "ZOOM_ADD_task" + lastAddedTaskId + "_" + (packageOfTask(task) ?: "-") + "_" +
                (bounds?.flattenToString() ?: "-")
        }
    }

    /** 全局指针监听：窗外短点击的判定入口。 */
    private fun installPointerHook(entries: SystemEntries, runtime: OutsideTapRuntime) {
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
    private fun tapStep(runtime: OutsideTapRuntime, listener: Any?, event: MotionEvent?): Any? {
        if (listener == null || event == null) return null
        return try {
            runtime.handleBeforePointer(listener, event, configuration.snapshot)
        } catch (caught: ReflectiveOperationException) {
            runtime.interrupt(listener)
            logFailure("OUTSIDE_TAP_RUNTIME_REFLECTION_FAILED", caught)
            null
        } catch (caught: RuntimeException) {
            runtime.interrupt(listener)
            logFailure("OUTSIDE_TAP_RUNTIME_FAILED", caught)
            null
        }
    }

    /**
     * 执行一次关闭。
     *
     * 一次窗外点击会连续投递多个 pointer 事件；逐个关闭会表现为屏幕连续闪烁，
     * 所以用一个短窗口把同一串事件压成一次。
     */
    private fun fireOutsideClose(runtime: OutsideTapRuntime, listener: Any, task: Any) {
        val timestamp = SystemClock.uptimeMillis()
        if (timestamp - closeFiredAt < CLOSE_REPEAT_WINDOW_MS) return
        closeFiredAt = timestamp
        if (VerboseLog.enabled) ModuleLog.debug { "OUTSIDE_TAP_CLOSE_FIRED" }
        try {
            runtime.handleOutsideTapClose(listener, task)
        } catch (caught: ReflectiveOperationException) {
            logFailure("OUTSIDE_TAP_CLOSE_REFLECTION_FAILED", caught)
        } catch (caught: RuntimeException) {
            logFailure("OUTSIDE_TAP_CLOSE_FAILED", caught)
        }
    }

    // ---- 收浮标改关闭 ----

    /**
     * 把「因窗口超过上限被收成浮标」改成「直接关闭」。
     *
     * 判据是调用栈：系统的超限/统一裁决固定经过 updateTaskMaxNum*、handleFlexibleExChange、
     * determineFlexibleTaskToExit、setLastFlexibleTaskToExit 这几处入口；用户手动拖到边缘
     * 走的是拖拽入口，不经过它们，因此不会被误伤。命中时把 ToFloat（exitTo:5）换成
     * ToBack（exitTo:6）。
     */
    private fun installReplaceToClose(loader: ClassLoader) {
        val controllerClass = loader.loadClass(OemClasses.FLEXIBLE_TASK_CONTROLLER)
        // 基类的存在性先确认：拿不到它，下面的构造器与退场入口都无从校验。
        loader.loadClass(OemClasses.ABS_FLEXIBLE_TASK_EXIT_STRATEGY)
        val floatStrategyClass = loader.loadClass(OemClasses.EXIT_FLEXIBLE_TASK_TO_FLOAT_STRATEGY)
        val backStrategyClass = loader.loadClass(OemClasses.EXIT_FLEXIBLE_TASK_TO_BACK_STRATEGY)
        val exitEntry =
            methodWithArity(controllerClass, "exitFlexibleTaskWindowInnerLocked", 1)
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
        installVictimOrderHook(controllerClass)
        module
            .hook(exitEntry)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.system.replace_to_close")
            .intercept { hookCall ->
                val settings = configuration.snapshot
                if (!settings.enabled) return@intercept hookCall.proceed()
                val strategy = hookCall.args.getOrNull(0)
                val floatExit = strategy != null && floatStrategyClass.isInstance(strategy)
                // 气泡启动前刚把旧窗口退成迷你窗：只放行系统数量裁决针对本次相关窗口的
                // 浮动退场，且总闸须生效；用户关窗（ToBack）与其它窗口的退场照常执行。
                if (floatExit && settings.zoomInteractionActive &&
                    BubbleDemotionGuard.windowActive() &&
                    calledFromSystemVerdict() &&
                    BubbleDemotionGuard.consumeFor(taskIdOfStrategy(strategy), packageOfStrategy(strategy))
                ) {
                    ModuleLog.debug { "ZOOM_BUBBLE_EXIT_SKIPPED" }
                    return@intercept null
                }
                // 标题栏 ×、系统自己的关闭入口也走这里。用户明确关窗时必须先挂「正在关窗」，
                // 否则贴边挂机会挡下这轮的隐藏动作：任务回后台了，窗口却还留在屏幕上。
                if (strategy != null && backStrategyClass.isInstance(strategy)) {
                    markUserClosing(strategy)
                }
                // 长按静音的回收：退成浮标的窗口还有效，静音保持；其余退场就是窗口没了。
                if (!floatExit) {
                    WindowMuteEvents.windowClosed(taskIdOfStrategy(strategy))
                }
                // ColorOS 17 收贴边时交来的策略类偶尔不是浮动策略，只在诊断模式里留痕。
                if (strategy != null && !floatExit && VerboseLog.enabled) {
                    ModuleLog.debug { "ZOOM_EXIT_NOT_FLOAT_" + strategy.javaClass.simpleName }
                }
                if (floatExit) reloadSettingsWhenStale()
                if (floatExit && configuration.snapshot.autoCloseWindowEffective) {
                    // 系统的「谁该退出」有两条入口：超出数量上限与统一裁决。冷启动新窗口
                    // 走的是后者，只认前者时判据不成立，旧窗口就会被原样收成浮标。
                    val fromSystemVerdict = calledFromSystemVerdict()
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
                            val closeId = taskIdOf(replacement.task)
                            // 替换成 to-back 这条同样要挂标记：否则浮标保活会挡住隐藏，
                            // 表现为关不掉、窗口一直压在最上层。
                            if (closeId > 0) TaskCloseGuard.begin(closeId)
                            TaskCloseGuard.markClosingPackage(packageOfTask(replacement.task))
                            if (VerboseLog.enabled) {
                                ModuleLog.debug { "ZOOM_REPLACE_TO_CLOSE_task" + closeId }
                            }
                            // 退场变成了真关窗：窗口确实没了，静音要回收。
                            WindowMuteEvents.windowClosed(closeId)
                            // 同帧换成 ToBack；退场动画仍交给系统照常播完。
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

    /** 调用栈里是否出现系统的「谁该退出」裁决入口。 */
    private fun calledFromSystemVerdict(): Boolean {
        val frames = Throwable().stackTrace
        return frames.any { frame ->
            VERDICT_ENTRIES.any { marker -> frame.methodName.contains(marker) }
        }
    }

    /** 用同一个退场入口构造「退出到后台」策略；构造不出来时返回 null。 */
    private fun closeReplacementFor(strategy: Any?, constructor: Constructor<*>): CloseReplacement? {
        val source = strategy ?: return null
        val task =
            runCatching { fieldInHierarchy(source.javaClass, "mTask")?.get(source) }
                .getOrNull()
                ?: return null
        val replacement =
            runCatching { constructor.newInstance(task, true) }.getOrNull()
                ?: return null
        return CloseReplacement(task, replacement)
    }

    /** 用户明确关窗：先挂「正在关窗」，再按包名挡住自动贴边的误判。 */
    private fun markUserClosing(strategy: Any) {
        val closingId = taskIdOfStrategy(strategy)
        if (closingId > 0) TaskCloseGuard.begin(closingId)
        TaskCloseGuard.markClosingPackage(packageOfStrategy(strategy))
    }

    // ---- 驱逐顺序 ----

    /**
     * 决定「超限时先踢谁」。
     *
     * 系统的超限判定把浮动窗口排成一个列表（头部是最新创建的），再从尾部往前踢，
     * 于是最新的反而最先被收掉。这里只做一件事：把列表重排成「最旧在尾部」；
     * 踢谁、怎么踢、动画怎么播，全部交回系统，关闭与创建仍落在同一次超限处理里。
     */
    private fun installVictimOrderHook(controllerClass: Class<*>) {
        val budgetEntry = methodWithArity(controllerClass, "handleExceedLimitFlexibleTask", 6)
        if (budgetEntry == null) {
            ModuleLog.warn("ZOOM_VICTIM_ORDER_NO_METHOD")
        } else {
            hookEvictionOrder(budgetEntry, "free.system.victim_order.budget", listArgument = 1)
        }
        // 另一条限制驱动入口（非 panoramic 的焦点重算走这里）。尚未观察到调用，
        // 但入口存在，排序必须一致；这里只排序、不拦截，判定与时机完全不动。
        for (arity in DETERMINE_EXIT_ARITIES) {
            val entry = methodWithArity(controllerClass, "determineFlexibleTaskToExit", arity) ?: continue
            hookEvictionOrder(
                entry,
                "free.system.victim_order.determine_" + entry.parameterCount,
                listArgument = 2,
            )
        }
    }

    /** 只把列表重排成「最旧在尾部」的 hook，不改变任何判定。 */
    private fun hookEvictionOrder(entry: Method, hookId: String, listArgument: Int) {
        module
            .hook(entry)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId(hookId)
            .intercept { hookCall ->
                // 只服务「自动收窗」：不关窗时保持系统原生的驱逐顺序。
                if (configuration.snapshot.autoCloseWindowEffective) {
                    val tasks = hookCall.args.getOrNull(listArgument) as? MutableList<Any?>
                    // 排序失败不得影响系统自身的驱逐流程，因此整段捕获异常。
                    if (tasks != null) runCatching { reorderForEviction(tasks) }
                }
                hookCall.proceed()
            }
    }

    /**
     * 把列表排成「最久没被激活的在最后」。
     *
     * 系统的驱逐循环是从尾部往前取元素的，所以「最旧」必须排到最后。
     * 排序键依次是：迷你窗永远靠前；然后按最近活跃时间降序；最后用任务号兜底。
     *
     * 不要用「上一次 addFlexibleTask 记录」来做保护：驱逐发生在 addFlexibleTask 之前，
     * 那时记录里还是上一个窗口，反而会把新窗推到尾部被判驱逐。
     * 也正因为最近活跃时间取不到（新任务还是 0）时按「最新」处理，
     * 刚打开的窗口自然排在最前。
     */
    private fun reorderForEviction(tasks: MutableList<Any?>) {
        val verbose = VerboseLog.enabled && tasks.isNotEmpty()
        if (verbose) ModuleLog.debug { "ZOOM_VICTIM_BEFORE_" + joinTaskIds(tasks) }
        if (tasks.size > 1) {
            val oldestLast =
                tasks.sortedWith(
                    compareByDescending<Any?> { if (isMiniZoomTask(it)) 1 else 0 }
                        .thenByDescending<Any?> { activeKeyOf(it) }
                        .thenByDescending<Any?> { taskIdOf(it) },
                )
            val untouched = oldestLast.indices.all { oldestLast[it] === tasks[it] }
            if (!untouched) {
                oldestLast.forEachIndexed { index, task -> tasks[index] = task }
                if (verbose) ModuleLog.debug { "ZOOM_VICTIM_ORDER_OLDEST_LAST" }
            }
        }
        if (verbose) ModuleLog.debug { "ZOOM_VICTIM_AFTER_" + joinTaskIds(tasks) }
    }

    /** 列表内容转成任务号，仅用于诊断。 */
    private fun joinTaskIds(tasks: List<Any?>): String =
        buildString {
            tasks.forEachIndexed { index, task ->
                if (index > 0) append(',')
                append(taskIdOf(task))
            }
        }

    /** 迷你窗是收起态，额度裁决不该把它踢掉。 */
    private fun isMiniZoomTask(task: Any?): Boolean =
        task != null &&
            ColorOsFlexibleWindowState.zoomStateOf(task) == ColorOsFlexibleWindowState.MINI

    /**
     * 最近活跃时间键：系统的 Task.touchActiveTime 写的是 elapsedRealtime。
     *
     * 这是判断「哪个窗口最旧」的正确依据：任务号只是创建顺序，而 ColorOS 会复用
     * 同应用已有的 task——被复用的窗口编号很旧但刚刚才被激活，按编号排会认错。
     * 字段缺失或值还是 0 时按「最新」处理，避免新窗口被判成最旧。
     */
    private fun activeKeyOf(task: Any?): Long {
        val type = task?.javaClass ?: return Long.MAX_VALUE
        val stamp = fieldInHierarchy(type, "lastActiveTime") ?: return Long.MAX_VALUE
        val value = runCatching { stamp.getLong(task) }.getOrDefault(0L)
        return if (value > 0L) value else Long.MAX_VALUE
    }

    // ---- 反射取数 ----

    /** 系统任务号；取不到为 -1。 */
    private fun taskIdOf(task: Any?): Int {
        val type = task?.javaClass ?: return -1
        val field = fieldInHierarchy(type, "mTaskId") ?: return -1
        return runCatching { field.getInt(task) }.getOrDefault(-1)
    }

    /** 浮动任务所属包名；取不到为 null。 */
    private fun packageOfTask(task: Any): String? =
        runCatching {
            (fieldInHierarchy(task.javaClass, "realActivity")?.get(task) as? ComponentName)
                ?.packageName
        }.getOrNull()

    /** 退出策略持有的 Task。 */
    private fun taskOfStrategy(strategy: Any?): Any? {
        val source = strategy ?: return null
        return runCatching { fieldInHierarchy(source.javaClass, "mTask")?.get(source) }.getOrNull()
    }

    /** 退出策略里的任务号；取不到为 -1。 */
    private fun taskIdOfStrategy(strategy: Any?): Int = taskIdOf(taskOfStrategy(strategy))

    /** 退出策略里的任务包名，用于关窗后挡住自动贴边的误判。 */
    private fun packageOfStrategy(strategy: Any?): String? {
        val task = taskOfStrategy(strategy) ?: return null
        val intent =
            runCatching {
                task.javaClass.methods
                    .firstOrNull { it.name == "getBaseIntent" && it.parameterCount == 0 }
                    ?.apply { isAccessible = true }
                    ?.invoke(task)
            }.getOrNull() as? Intent
        return intent?.component?.packageName
    }

    /** 失败日志按间隔节流：同一个反射失败会在热路径上反复触发。 */
    private fun logFailure(code: String, throwable: Throwable) {
        val timestamp = SystemClock.uptimeMillis()
        if (timestamp - failureLogStamp < FAILURE_LOG_GAP_MS) return
        failureLogStamp = timestamp
        ModuleLog.warn(code, throwable)
    }
}

/**
 * 窗外点击关闭的运行时。
 *
 * 持有手势状态机、触摸区规划与关窗动作；容器一律用弱引用，避免长期驻留窗口对象。
 * 所有操作都在系统输入线程或主线程上，跨线程的部分用容器自身的锁保护。
 */
private class OutsideTapRuntime(
    private val members: CaptionReflection,
    private val onFailure: (String, Throwable) -> Unit,
    private val environmentActive: () -> Boolean,
) {
    /** 关窗由输入线程触发，必须回主线程执行，否则会和窗口退出流程抢锁。 */
    private val mainHandler = Handler(Looper.getMainLooper())

    /** 同一窗口短时间内的重复关闭抑制。 */
    private var lastCloseAt = 0L

    /** 底部横条的按下状态，只在 caption 的触摸分发里维护。 */
    private var stripTask: Any? = null
    private var stripDownX = 0f
    private var stripDownY = 0f
    private var stripDownAt = 0L

    private val engines = IdentityHashMap<Any, OutsideTapGestureEngine>()
    private val captions = WeakHashMap<Any, Unit>()
    private val protectedTasks = WeakHashMap<Any, Unit>()
    private val captionRegions = WeakHashMap<Any, Region>()

    /** 每个显示内容的输入法过渡闸门：记住最近的输入法区域并熬过切换动画。 */
    private val imeGuards = WeakHashMap<Any, ImeTransitionGuard>()

    // ---- 配置变更 ----

    /** 配置或环境变化：中止进行中的手势，并按新快照重算所有已知 caption 的触摸区。 */
    fun onSettingsChanged(settings: ModuleSettingsSnapshot) {
        interruptAll()
        for (caption in captionSnapshot()) {
            // 回调线程不定（设置推送/环境兜底在调用方线程同步派发）；
            // caption 属 android.ui 线程，必须 post 回其自身 Handler 重算（与贴边白条同范式）。
            val handler = (caption as? View)?.handler
            if (handler == null) {
                // 未附着窗口：无触摸区可重算；重新附着时系统会再次触发 updateTouchRegion。
                continue
            }
            handler.post {
                try {
                    members.refreshTouchRegion.invokeUnchecked(caption)
                } catch (caught: ReflectiveOperationException) {
                    abandon(caption)
                    onFailure("OUTSIDE_TAP_REGION_REFRESH_REFLECTION_FAILED", caught)
                } catch (caught: RuntimeException) {
                    abandon(caption)
                    onFailure("OUTSIDE_TAP_REGION_REFRESH_FAILED", caught)
                }
            }
        }
        val stillWanted =
            environmentActive() &&
                settings.zoomInteractionActive &&
                settings.outsideTapCloseMode != OutsideTapCloseMode.Disabled
        if (!stillWanted) {
            synchronized(protectedTasks) { protectedTasks.clear() }
        }
    }

    // ---- 触摸区规划 ----

    /**
     * 计算本次要写回系统的触摸区。
     *
     * 返回值里的 region 已经包含原触摸区与「窗外区域」的并集；返回 null 表示这次不改写。
     * 每个放弃分支都带一个原因码，排障时能从诊断模式直接看出是哪道闸门挡下的。
     */
    fun planRegion(
        caption: Any,
        incoming: Region,
        settings: ModuleSettingsSnapshot,
    ): TouchPlan? {
        synchronized(captions) { captions[caption] = Unit }
        val task = members.captionTask.get(caption) ?: return abandon(caption, "NO_TASK")
        val controller = members.captionController.get(caption) ?: return abandon(caption, "NO_CONTROLLER")
        val mode = activeMode(settings)
        if (mode == OutsideTapCloseMode.Disabled) return abandon(caption, "MODE_OFF")
        // 底部横条模式不做任何防穿透：这条路径只认「点小窗底部横条」，
        // 触摸区保持窗口原样，窗外点击照常落到下层应用。
        if (mode == OutsideTapCloseMode.BottomTap) return abandon(caption, "BOTTOM_TAP_NO_GUARD")
        if (!isOrdinaryZoom(controller, task)) return abandon(caption, "NOT_ZOOM")
        if (menuShowing(controller)) return abandon(caption, "MENU_SHOWING")
        val displayContent = displayContentOf(task) ?: return abandon(caption, "NO_DISPLAY")
        if (ignoreExpandRegion(controller, displayContent)) return abandon(caption, "IGNORE_REGION")
        val captionView = caption as? View ?: return abandon(caption, "NOT_VIEW")
        val visible = visibleTaskBounds(controller, task) ?: return abandon(caption, "NO_BOUNDS")
        val display = displayBoundsOf(displayContent) ?: return abandon(caption, "NO_DISPLAY_BOUNDS")
        if (captionView.width <= 0 || captionView.height <= 0) return abandon(caption, "CAPTION_ZERO")
        if (visible.isEmpty || display.isEmpty) return abandon(caption, "BOUNDS_EMPTY")
        val scaleX = visible.width().toFloat() / captionView.width
        val scaleY = visible.height().toFloat() / captionView.height
        if (!scaleUsable(scaleX, scaleY)) return abandon(caption, "SCALE_INVALID")
        if (abs(scaleX - scaleY) > CAPTION_SCALE_TOLERANCE) {
            diag { "REGION_SCALE_MISMATCH_" + scaleX + "_" + scaleY }
            return abandon(caption, "SCALE_MISMATCH")
        }

        val outside = Region(display)
        outside.op(visible, Region.Op.DIFFERENCE)
        siblingBounds(controller).forEach { sibling -> outside.op(sibling, Region.Op.DIFFERENCE) }
        val context = members.controllerContext.get(controller) as? Context ?: return abandon(caption)
        excludeStatusBar(outside, display, context)
        excludeTapExcludedRegion(outside, controller, displayContent)
        excludeImeRegion(outside, displayContent, task)
        if (outside.isEmpty) return abandon(caption, "OUTSIDE_EMPTY")

        val local = toCaptionSpace(outside, visible, scaleX, scaleY)
        if (local.isEmpty) return abandon(caption, "LOCAL_OUTSIDE_EMPTY")
        val combined = Region(incoming)
        combined.op(local, Region.Op.UNION)
        diag { "REGION_OK" }
        return TouchPlan(task, combined)
    }

    /** 放弃这次保护：清掉任务标记，并留下放弃原因（仅诊断模式）。 */
    private fun abandon(caption: Any, reason: String = ""): TouchPlan? {
        if (reason.isNotEmpty()) diag { "REGION_FAIL_" + reason }
        val task = members.captionTask.get(caption)
        if (task != null) {
            synchronized(protectedTasks) { protectedTasks.remove(task) }
        }
        return null
    }

    /** 异常兜底：只清标记，不写原因。 */
    fun dropProtection(caption: Any) {
        abandon(caption)
    }

    /** 触摸区已成功写回：记下这个任务处于保护态。 */
    fun confirmProtected(caption: Any, task: Any) {
        synchronized(captions) { captions[caption] = Unit }
        synchronized(protectedTasks) { protectedTasks[task] = Unit }
    }

    /** 记录系统这次传进来的原始触摸区，后续刷新时用它重新触发计算。 */
    fun rememberIncoming(caption: Any, region: Region) {
        synchronized(captionRegions) { captionRegions[caption] = Region(region) }
    }

    /**
     * 系统通道（通知中心、控制中心、横幅）拉起的小窗，首次更新触摸区时窗口还没缩到
     * 小窗尺寸，窗外区域为空、不会产生保护标记，点击窗外就会穿透到下层。
     * 窗口尺寸稳定后重新触发一次触摸区计算，把窗外区域补上。
     */
    fun refreshCaptionRegion(controller: Any, task: Any) {
        if (isProtected(task)) {
            diag { "REFRESH_SKIP_protected" }
            return
        }
        val caption = captionForTask(task) ?: captionViewFallback(controller, task)
        diag { "REFRESH_caption_" + (if (caption != null) "ok" else "null") }
        if (caption == null) return
        recallRegion(caption)
        diag { "REFRESH_after_protected_" + isProtected(task) }
    }

    /** getFlexibleCaptionView 需要一个 tag 参数，实际常返回 null；两种参数都试一次。 */
    private fun captionViewFallback(controller: Any, task: Any): Any? =
        runCatching { members.flexibleCaptionView.invokeUnchecked(controller, task, null) }.getOrNull()
            ?: runCatching { members.flexibleCaptionView.invokeUnchecked(controller, task, "") }.getOrNull()

    /** 按任务反查已记录的 caption。 */
    private fun captionForTask(task: Any): Any? {
        val known = synchronized(captionRegions) { captionRegions.keys.toList() }
        return known.firstOrNull { caption -> members.captionTask.get(caption) === task }
    }

    /** 用记录下来的原始触摸区重新触发一次计算（系统会回调模块侧的写入点）。 */
    private fun recallRegion(caption: Any) {
        val saved = synchronized(captionRegions) { captionRegions[caption]?.let(::Region) }
        diag { "REFRESH_region_" + (if (saved == null) "null" else "ok") }
        if (saved == null) return
        runCatching { members.refreshTouchRegion.invokeUnchecked(caption) }
            .onFailure { failure -> onFailure("OUTSIDE_TAP_REFRESH_FAILED", failure) }
    }

    /** 排障日志：诊断模式关闭时，连字符串拼接一起跳过。 */
    private fun diag(message: () -> String) {
        ModuleLog.debug(DIAG_TAG, message)
    }

    // ---- 底部横条点击 ----

    /**
     * 「底部关闭」：处理 FlexibleCaptionView 的触摸分发。
     *
     * 仅识别按在底部横条上、无明显位移、时长较短的那一次；上滑（变迷你窗）与长按
     * 均须放行，否则会拦截系统自身的手势。
     */
    fun handleCaptionTouch(caption: Any, event: MotionEvent) {
        val settings = settingsForCaption() ?: return
        if (activeMode(settings) != OutsideTapCloseMode.BottomTap) {
            stripTask = null
            return
        }
        val task = members.captionTask.get(caption) ?: return
        val controller = members.captionController.get(caption) ?: return
        if (!isOrdinaryZoom(controller, task)) {
            stripTask = null
            return
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> recordStripPress(task, event)
            MotionEvent.ACTION_UP -> finishStripPress(controller, task, caption, event)
            MotionEvent.ACTION_CANCEL -> stripTask = null
        }
    }

    private fun recordStripPress(task: Any, event: MotionEvent) {
        stripTask = task
        stripDownX = event.rawX
        stripDownY = event.rawY
        stripDownAt = event.eventTime
    }

    private fun finishStripPress(controller: Any, task: Any, caption: Any, event: MotionEvent) {
        val pressed = stripTask
        stripTask = null
        if (pressed !== task) return
        // 抬手超过阈值时长按，不做点击处理。
        if (event.eventTime - stripDownAt > TAP_HOLD_LIMIT_MS) return
        val bounds = visibleTaskBounds(controller, task) ?: return
        if (bounds.isEmpty) return
        if (!insideStrip(stripDownX, stripDownY, bounds, controller)) return
        if (!insideStrip(event.rawX, event.rawY, bounds, controller)) return
        val density = densityOf(controller)
        // 向上移动即上滑（变迷你窗）：这类手势位移小、速度快，光看位移拦不住，
        // 必须单独看方向，否则上滑会被当成点击关窗。
        if (stripDownY - event.rawY > TAP_UPWARD_GUARD_DP * density) return
        val driftX = event.rawX - stripDownX
        val driftY = event.rawY - stripDownY
        val slop = TAP_DRIFT_LIMIT_DP * density
        if (driftX * driftX + driftY * driftY > slop * slop) return
        ModuleLog.info("BOTTOM_CLOSE_TAP")
        mainHandler.post { runCatching { closeZoomWindow(controller, task, caption) } }
    }

    /**
     * 点是否落在小窗底部的小白条带内。
     *
     * 口径对齐系统底部条：底部 32dp 高，水平两侧各让出 15% 再各放宽 6dp，
     * 避免窗口下沿的左右角被误判成横条。
     */
    private fun insideStrip(x: Float, y: Float, bounds: Rect, controller: Any): Boolean {
        if (bounds.width() <= 0 || bounds.height() <= 0) return false
        val density = densityOf(controller)
        val stripTop = bounds.bottom - (STRIP_HEIGHT_DP * density).toInt()
        val slack = (STRIP_SIDE_SLACK_DP * density).toInt()
        val margin = bounds.width() * STRIP_SIDE_MARGIN_PERCENT / 100
        val insideX = x >= bounds.left + margin - slack && x <= bounds.right - margin + slack
        val insideY = y >= stripTop && y <= bounds.bottom + slack
        return insideX && insideY
    }

    private fun densityOf(controller: Any): Float {
        val context = members.controllerContext.get(controller) as? Context
        return context?.resources?.displayMetrics?.density ?: 1f
    }

    // ---- 关窗 ----

    /** 窗外点击确认后走的关闭入口；调用方已做过去抖。 */
    fun handleOutsideTapClose(listener: Any, task: Any) {
        if (!environmentActive()) return
        val controller = members.listenerController.get(listener) ?: return
        closeZoomWindow(controller, task, captionForTask(task))
    }

    /**
     * 关闭小窗，按系统自己的链路：
     *
     * 1. 去重：同一窗口短时间内只关一次；
     * 2. 先让「轻量打开」状态结清；
     * 3. 构造 ExitFlexibleTaskToBackStrategy(true) 并标注来源，否则会落到强制动画分支；
     * 4. 用同一个退场入口真正退出窗口；
     * 5. 失败时退回 View 层点系统自己的关闭按钮，再失败就合成一次点击。
     *
     * 缺了 2、3 两步直接调 WMS，窗口状态会和系统记的不一致，反复关闭会拖垮 system_server。
     */
    fun closeZoomWindow(controller: Any, task: Any, caption: Any?) {
        // 关闭可能经主线程异步执行：按当前快照复核总闸与环境，任一关闭则放弃。
        val settings = settingsForCaption() ?: return
        if (activeMode(settings) == OutsideTapCloseMode.Disabled) return
        if (topZoomTask(controller) !== task) return
        if (!isOrdinaryZoom(controller, task)) return
        val timestamp = SystemClock.uptimeMillis()
        if (timestamp - lastCloseAt < CLOSE_REPEAT_WINDOW_MS) return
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

    /** 走厂商原生退场链路；任一步拿不到就返回 false，交给 View 层兜底。 */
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
     * 复核：从浮标还原、刚转过方向的任务，偶尔会使本次退出被系统丢弃，
     * 窗口停在原地（表现为「点了横条没反应」）。等退场动画走完再看一眼，
     * 还是同一个顶层小窗就退回 View 层点一次关闭按钮。
     */
    private fun verifyCloseLater(controller: Any, task: Any, caption: Any?, taskId: Int) {
        mainHandler.postDelayed(
            {
                runCatching {
                    if (TaskCloseGuard.active(taskId) &&
                        topZoomTask(controller) === task &&
                        isOrdinaryZoom(controller, task)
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
     * 回退到 View 层关闭：点系统自己的关闭按钮。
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

    /** Task.getTaskId()：底部关闭这条链路只用公开访问器取任务号。 */
    private fun taskIdViaAccessor(task: Any): Int =
        runCatching {
            task.javaClass.methods
                .firstOrNull { it.name == "getTaskId" && it.parameterCount == 0 }
                ?.apply { isAccessible = true }
                ?.invoke(task) as? Int
        }.getOrNull() ?: -1

    // ---- 窗外点击手势 ----

    /**
     * 系统全局指针事件的入口。
     *
     * 返回非 null 表示「本次为窗外点击，需关闭该任务」；调用方会先放行原始事件，
     * 再对返回值执行关闭。手势状态按监听器实例分开保存。
     */
    fun handleBeforePointer(
        listener: Any,
        event: MotionEvent,
        settings: ModuleSettingsSnapshot,
    ): Any? =
        synchronized(engines) {
            val engine = engines.getOrPut(listener) { OutsideTapGestureEngine() }
            val mode = activeMode(settings)
            engine.updateMode(mode)
            if (mode == OutsideTapCloseMode.Disabled) {
                null
            } else {
                stepGesture(engine, listener, event, mode)
            }
        }

    private fun stepGesture(
        engine: OutsideTapGestureEngine,
        listener: Any,
        event: MotionEvent,
        mode: OutsideTapCloseMode,
    ): Any? =
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN ->
                controllerOf(listener, engine)?.let { controller ->
                    beginOutsideTap(engine, controller, event, mode)
                }

            MotionEvent.ACTION_MOVE ->
                if (!engine.isTracking) {
                    null
                } else {
                    controllerOf(listener, engine)?.let { controller ->
                        updateOutsideTap(engine, controller, event)
                    }
                }

            MotionEvent.ACTION_UP ->
                if (!engine.isTracking) {
                    engine.interrupt()
                    null
                } else {
                    controllerOf(listener, engine)?.let { controller ->
                        finishOutsideTap(engine, controller, event)
                    }
                }

            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> {
                engine.interrupt()
                null
            }

            else -> null
        }

    /** 监听器的外部控制器；取不到就把手势状态清掉，避免跨事件残留。 */
    private fun controllerOf(listener: Any, engine: OutsideTapGestureEngine): Any? {
        val controller = members.listenerController.get(listener)
        if (controller == null) engine.interrupt()
        return controller
    }

    /** 只有单指、触摸屏、且落点确实在窗外时才开始跟踪。 */
    private fun beginOutsideTap(
        engine: OutsideTapGestureEngine,
        controller: Any,
        event: MotionEvent,
        mode: OutsideTapCloseMode,
    ): Any? {
        val acceptable =
            mode != OutsideTapCloseMode.Disabled &&
                canRespondEvent(controller) &&
                event.pointerCount == 1 &&
                event.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER &&
                event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN)
        if (!acceptable) {
            engine.interrupt()
            return null
        }
        val task =
            topZoomTask(controller)
                ?: run {
                    engine.interrupt()
                    return null
                }
        if (!isOrdinaryZoom(controller, task) || !releasePointEligible(controller, task, event)) {
            engine.interrupt()
            return null
        }
        // 未标记保护的小窗同样允许窗外关闭：防穿透靠触摸区扩展本身，
        // 与这里的标记无关，所以 captured 一律为 true。
        diag { "OUTSIDE_TAP_DOWN_protected_" + isProtected(task) }
        engine.begin(task, event.getPointerId(0), event.rawX, event.rawY, event.eventTime, true)
        return null
    }

    private fun updateOutsideTap(
        engine: OutsideTapGestureEngine,
        controller: Any,
        event: MotionEvent,
    ): Any? {
        val task = topZoomTask(controller)?.takeIf { isOrdinaryZoom(controller, it) } ?: run {
            engine.interrupt()
            return null
        }
        val slop = viewConfiguration(controller).scaledTouchSlop.toFloat()
        engine.move(
            task = task,
            pointerId = event.getPointerId(0),
            pointers = event.pointerCount,
            x = event.getRawX(0),
            y = event.getRawY(0),
            slop = slop,
        )
        return null
    }

    private fun finishOutsideTap(
        engine: OutsideTapGestureEngine,
        controller: Any,
        event: MotionEvent,
    ): Any? {
        if (event.pointerCount == 0) return interruptAndAbort(engine)
        val task = topZoomTask(controller)?.takeIf { isOrdinaryZoom(controller, it) } ?: run {
            engine.interrupt()
            return null
        }
        // 抬手时按当前状态重新核对一次：按下之后键盘可能刚弹出/收起，小窗可能正被
        // 输入法避让挪动，菜单也可能刚展开；按下那一刻的资格不能代表整段手势。
        if (!releasePointEligible(controller, task, event)) {
            diag { "OUTSIDE_TAP_UP_REJECTED" }
            engine.interrupt()
            return null
        }
        val config = viewConfiguration(controller)
        val index = event.actionIndex
        // 参数顺序：task, pointerId, x, y, eventTime, 长按阈值, touchSlop, 双击窗口, 双击容差。
        val shouldClose =
            engine.finish(
                task,
                event.getPointerId(index),
                event.getRawX(index),
                event.getRawY(index),
                event.eventTime,
                ViewConfiguration.getLongPressTimeout().toLong(),
                config.scaledTouchSlop.toFloat(),
                ViewConfiguration.getDoubleTapTimeout().toLong(),
                config.scaledDoubleTapSlop.toFloat(),
            )
        return if (shouldClose) task else null
    }

    fun interrupt(listener: Any) {
        synchronized(engines) { engines[listener]?.interrupt() }
    }

    private fun interruptAll() {
        synchronized(engines) { engines.values.forEach(OutsideTapGestureEngine::interrupt) }
    }

    // ---- 判定 ----

    /** 当前生效的关闭模式：功能没开或环境不允许时一律 Disabled。 */
    private fun activeMode(settings: ModuleSettingsSnapshot): OutsideTapCloseMode =
        if (settings.zoomInteractionActive && environmentActive()) {
            settings.outsideTapCloseMode
        } else {
            OutsideTapCloseMode.Disabled
        }

    /** 普通小窗：只有状态 1 的窗口参与窗外关闭，游戏助手的悬浮窗由系统自己管。 */
    private fun isOrdinaryZoom(controller: Any, task: Any): Boolean =
        members.taskFlexibleState.invokeUnchecked(controller, task, ORDINARY_ZOOM_STATE) == true

    private fun menuShowing(controller: Any): Boolean =
        members.menuShowing.invokeUnchecked(controller) == true

    private fun ignoreExpandRegion(controller: Any, displayContent: Any): Boolean =
        members.ignoreExpandRegion.invokeUnchecked(controller, displayContent) == true

    private fun canRespondEvent(controller: Any): Boolean =
        members.canRespondEvent.invokeUnchecked(controller) == true

    private fun topZoomTask(controller: Any): Any? =
        members.topZoomTask.invokeUnchecked(controller)

    private fun displayContentOf(task: Any): Any? =
        members.taskDisplayContent.invokeUnchecked(task)

    private fun displayBoundsOf(displayContent: Any): Rect? =
        members.displayBounds.invokeUnchecked(displayContent) as? Rect

    private fun tapExcludedRegion(controller: Any, displayContent: Any): Region? =
        members.tapExcludeRegion.invokeUnchecked(controller, displayContent, null) as? Region

    /**
     * 落点本身是否属于「窗外」：状态栏以下的显示区内，且既不在菜单/输入法/其他小窗
     * 可点区域内，也不在本窗口的可见边界内。
     */
    private fun releasePointEligible(controller: Any, task: Any, event: MotionEvent): Boolean {
        val pointX = event.rawX.toInt()
        val pointY = event.rawY.toInt()
        val context = members.controllerContext.get(controller) as? Context ?: return false
        if (pointY < statusBarHeight(context)) return false
        val displayContent = displayContentOf(task) ?: return false
        if (ignoreExpandRegion(controller, displayContent)) return false
        if (menuShowing(controller)) return false
        if (imeBlocksPoint(displayContent, task, pointX, pointY)) return false
        val excluded = tapExcludedRegion(controller, displayContent)
        if (excluded?.contains(pointX, pointY) == true) return false
        if (members.touchableRegionHit.invokeUnchecked(controller, pointX, pointY) == true) return false
        val visible = visibleTaskBounds(controller, task) ?: return false
        return !visible.isEmpty && !visible.contains(pointX, pointY)
    }

    /** 窗口可见边界：输入法会单独平移、裁短标题层，优先用避让后的边界。 */
    private fun visibleTaskBounds(controller: Any, task: Any): Rect? {
        val imeAdjusted = (members.imeTaskBounds.get(task) as? Rect)?.let(::Rect)
        if (imeAdjusted != null && !imeAdjusted.isEmpty) return imeAdjusted
        return (members.visibleTaskBoundsGetter.invokeUnchecked(controller, task) as? Rect)?.let(::Rect)
    }

    /** 所有浮动窗口的可见边界（用于把它们从「窗外区域」里挖掉）。 */
    private fun siblingBounds(controller: Any): List<Rect> {
        val raw = members.flexibleTasks.get(controller) ?: return emptyList()
        val snapshot =
            synchronized(raw) {
                (raw as? Iterable<*>)?.filterNotNull()?.toList().orEmpty()
            }
        return snapshot.mapNotNull { sibling ->
            visibleTaskBounds(controller, sibling)?.takeUnless { it.isEmpty }
        }
    }

    private fun excludeStatusBar(region: Region, display: Rect, context: Context) {
        val barHeight = statusBarHeight(context)
        if (barHeight <= 0) return
        region.op(
            Rect(display.left, display.top, display.right, display.top + barHeight),
            Region.Op.DIFFERENCE,
        )
    }

    private fun excludeTapExcludedRegion(region: Region, controller: Any, displayContent: Any) {
        val excluded = tapExcludedRegion(controller, displayContent) ?: return
        if (excluded.isEmpty) return
        region.op(excluded, Region.Op.DIFFERENCE)
    }

    private fun excludeImeRegion(region: Region, displayContent: Any, task: Any) {
        val now = SystemClock.uptimeMillis()
        val reading = readIme(displayContent, task)
        val guard = imeGuardFor(displayContent)
        guard.observe(now, reading.visible, reading.region?.toScreenRect(), reading.taskImeActive)
        var protectedRegion = reading.region?.let(::Rect)
        guard.rememberedRegion(now)?.let { remembered ->
            val rect = remembered.toRect()
            protectedRegion = protectedRegion?.let { unionRects(it, rect) } ?: rect
        }
        val merged = protectedRegion ?: return
        if (!merged.isEmpty) region.op(merged, Region.Op.DIFFERENCE)
    }

    /** 落点是否被输入法覆盖，或正处于输入法过渡/窗口信息缺失的保守窗口内。 */
    private fun imeBlocksPoint(displayContent: Any, task: Any, x: Int, y: Int): Boolean {
        val now = SystemClock.uptimeMillis()
        val reading = readIme(displayContent, task)
        val guard = imeGuardFor(displayContent)
        guard.observe(now, reading.visible, reading.region?.toScreenRect(), reading.taskImeActive)
        return guard.blocks(x, y, now)
    }

    private fun imeGuardFor(displayContent: Any): ImeTransitionGuard =
        synchronized(imeGuards) {
            imeGuards.getOrPut(displayContent) { ImeTransitionGuard() }
        }

    private class ImeObservation(
        val visible: Boolean,
        val region: Rect?,
        val taskImeActive: Boolean,
    )

    /**
     * 汇总所有可用的输入法信号：
     * 1. 输入法窗口（访问器与旧字段都看）的可见性与触摸区；
     * 2. InsetsStateController 的 IME 源（显示状态与屏幕边界，可选兜底）；
     * 3. 小窗任务的输入法避让边界（非空说明输入法仍介入该窗口）。
     */
    private fun readIme(displayContent: Any, task: Any?): ImeObservation {
        var visible = false
        var region: Rect? = null
        for (imeWindow in members.imeWindowAccess.getAll(displayContent)) {
            if (members.windowVisible.invokeUnchecked(imeWindow) != true) continue
            visible = true
            val touchRegion = Region()
            members.windowTouchableRegion.invokeUnchecked(imeWindow, touchRegion)
            if (!touchRegion.isEmpty) {
                val bounds = touchRegion.bounds
                region = region?.let { unionRects(it, bounds) } ?: Rect(bounds)
            }
        }
        val insets = members.imeInsetsAccess.read(displayContent)
        if (insets != null) {
            if (insets.showing) visible = true
            val frame = insets.frame as? Rect
            if (insets.showing && frame != null && !frame.isEmpty) {
                region = region?.let { unionRects(it, frame) } ?: Rect(frame)
            }
        }
        val imeTaskActive =
            task != null && (members.imeTaskBounds.get(task) as? Rect)?.isEmpty == false
        return ImeObservation(visible, region, imeTaskActive)
    }

    /**
     * 把屏幕坐标的「窗外区域」映射回 caption 自己的坐标系。
     *
     * 左上角向下取整、右下角向上取整，宁可多覆盖一点也不能漏掉像素。
     */
    private fun toCaptionSpace(source: Region, visible: Rect, scaleX: Float, scaleY: Float): Region {
        val mapped = Region()
        val cells = RegionIterator(source)
        val cell = Rect()
        while (cells.next(cell)) {
            val left = floor((cell.left - visible.left) / scaleX).toInt()
            val top = floor((cell.top - visible.top) / scaleY).toInt()
            val right = ceil((cell.right - visible.left) / scaleX).toInt()
            val bottom = ceil((cell.bottom - visible.top) / scaleY).toInt()
            val local = Rect(left, top, right, bottom)
            if (!local.isEmpty) mapped.op(local, Region.Op.UNION)
        }
        return mapped
    }

    private fun scaleUsable(scaleX: Float, scaleY: Float): Boolean =
        scaleX.isFinite() && scaleY.isFinite() && scaleX > 0f && scaleY > 0f

    private fun interruptAndAbort(engine: OutsideTapGestureEngine): Any? {
        engine.interrupt()
        return null
    }

    private fun viewConfiguration(controller: Any): ViewConfiguration {
        val context = members.controllerContext.get(controller) as Context?
        checkNotNull(context) { "Flexible task context unavailable" }
        return ViewConfiguration.get(context)
    }

    // 此处运行于系统输入回调，没有附着的 View；只能退回厂商状态栏资源做顶部排除区。
    @SuppressLint("InternalInsetResource", "DiscouragedApi")
    private fun statusBarHeight(host: Context): Int {
        val id = host.resources.getIdentifier("status_bar_height", "dimen", "android")
        if (id == 0) return 0
        return host.resources.getDimensionPixelSize(id)
    }

    private fun isProtected(task: Any): Boolean =
        synchronized(protectedTasks) { protectedTasks.containsKey(task) }

    private fun captionSnapshot(): List<Any> = synchronized(captions) { captions.keys.toList() }
}

/**
 * 系统侧反射成员的集中缓存。
 *
 * 字段与方法一律沿继承链向上找（厂商常把访问器放在父类），找不到直接抛异常：
 * 缺任何一项这套 hook 都失去意义，早失败比半残好排查。
 */
private class CaptionReflection(
    listenerClass: Class<*>,
    controllerClass: Class<*>,
    taskClass: Class<*>,
    taskExtClass: Class<*>,
    displayContentClass: Class<*>,
    windowStateClass: Class<*>,
    captionClass: Class<*>,
) {
    /** 监听器的外部字段，指向 FlexibleTaskController。 */
    val listenerController: Field = listenerClass.requireField("this$0")

    val controllerContext: Field = controllerClass.requireField("mContext")
    val flexibleTasks: Field = controllerClass.requireField("mFlexibleTasks")
    val captionTask: Field = captionClass.requireField("mTask")
    val captionController: Field = captionClass.requireField("mFlexibleTaskController")

    /** caption 自己重算触摸区；以「同样的原始参数」再触发一次，走到模块侧的写入点。 */
    val refreshTouchRegion: Method = captionClass.requireMethod("updateTouchRegion")

    val flexibleCaptionView: Method =
        controllerClass.requireMethod("getFlexibleCaptionView", taskClass, String::class.java)
    val topZoomTask: Method = controllerClass.requireMethod("getTopZoomTask")
    val canRespondEvent: Method = controllerClass.requireMethod("isCanRespondEvent")
    val taskFlexibleState: Method = controllerClass.requireArity("isTaskInFlexibleState", 2)
    val visibleTaskBoundsGetter: Method =
        controllerClass.requireMethod("getFlexibleTaskVisibleBounds", taskClass)
    val touchableRegionHit: Method =
        controllerClass.requireArity("hasFlexibleTaskInTouchableRegion", 2)
    val menuShowing: Method = controllerClass.requireMethod("hasFlexibleTaskMenuShow")
    val tapExcludeRegion: Method =
        controllerClass.requireMethod(
            "updateWindowTapExcludeRegion",
            displayContentClass,
            Region::class.java,
        )
    val ignoreExpandRegion: Method = controllerClass.requireArity("isIgnoreExpandRegion", 1)

    val taskDisplayContent: Method = taskClass.requireMethod("getDisplayContent")
    val displayBounds: Method = displayContentClass.requireMethod("getBounds")
    val windowVisible: Method = windowStateClass.requireMethod("isVisible")
    val windowTouchableRegion: Method =
        windowStateClass.requireMethod("getTouchableRegion", Region::class.java)

    /** 输入法窗口、输入法 Insets 与任务避让边界的专用访问器。 */
    val imeWindowAccess = ColorOsDisplayContentImeAccess(displayContentClass, windowStateClass)
    val imeInsetsAccess = ColorOsImeInsetsAccess(displayContentClass)
    val imeTaskBounds = ColorOsTaskImeBoundsAccess(taskClass, taskExtClass, Rect::class.java)

    companion object {
        fun from(entries: SystemEntries): CaptionReflection =
            CaptionReflection(
                listenerClass = entries.listenerClass,
                controllerClass = entries.controllerClass,
                taskClass = entries.taskClass,
                taskExtClass = entries.taskExtClass,
                displayContentClass = entries.displayContentClass,
                windowStateClass = entries.windowStateClass,
                captionClass = entries.captionClass,
            )
    }
}

/** 安装这套 hook 需要的系统类，以及两个必须「只在本类声明」的入口方法。 */
private class SystemEntries(
    val listenerClass: Class<*>,
    val controllerClass: Class<*>,
    val taskClass: Class<*>,
    val taskExtClass: Class<*>,
    val displayContentClass: Class<*>,
    val windowStateClass: Class<*>,
    val captionClass: Class<*>,
    val pointerEntry: Method,
    val regionEntry: Method,
) {
    companion object {
        /**
         * 两个入口用 getDeclaredMethod 取：它们必须挂在 TouchListener / FlexibleCaptionView
         * 自己身上；沿继承链回退会落到全机共用的方法上（等于给每个 View 插一层）。
         */
        fun load(loader: ClassLoader): SystemEntries {
            val listenerClass = loader.loadClass(TOUCH_LISTENER_CLASS)
            val controllerClass = loader.loadClass(OemClasses.FLEXIBLE_TASK_CONTROLLER)
            val taskClass = loader.loadClass(OemClasses.TASK)
            val displayContentClass = loader.loadClass(OemClasses.DISPLAY_CONTENT)
            val windowStateClass = loader.loadClass(OemClasses.WINDOW_STATE)
            val captionClass = loader.loadClass(OemClasses.FLEXIBLE_CAPTION_VIEW)
            return SystemEntries(
                listenerClass = listenerClass,
                controllerClass = controllerClass,
                taskClass = taskClass,
                taskExtClass = loader.loadClass(OemClasses.TASK_EXT_IMPL),
                displayContentClass = displayContentClass,
                windowStateClass = windowStateClass,
                captionClass = captionClass,
                pointerEntry = listenerClass.getDeclaredMethod("onPointerEvent", MotionEvent::class.java),
                regionEntry = captionClass.getDeclaredMethod("updateTouchableRegion", Region::class.java),
            )
        }
    }
}

/** 一次「窗外区域已并入」的结果：目标任务与要交给系统的触摸区。 */
private class TouchPlan(val task: Any, val region: Region)

/** 一次「收浮标 → 关窗」替换：要关闭的任务与交给系统的退场策略。 */
private class CloseReplacement(val task: Any, val strategy: Any)

private fun Rect.toScreenRect(): ScreenRect = ScreenRect(left, top, right, bottom)

private fun ScreenRect.toRect(): Rect = Rect(left, top, right, bottom)

private fun unionRects(first: Rect, second: Rect): Rect = Rect(first).apply { union(second) }

// ---- 反射工具 ----

/** 字段查找缓存：键是「类名#字段名」，只缓存命中结果。 */
private val hierarchyFieldCache = ConcurrentHashMap<String, Field>()

/** 沿继承链找字段；找不到为 null。 */
private fun fieldInHierarchy(start: Class<*>, name: String): Field? {
    val cacheKey = start.name + "#" + name
    hierarchyFieldCache[cacheKey]?.let { return it }
    var cursor: Class<*>? = start
    while (cursor != null) {
        val current: Class<*> = cursor
        val declared =
            try {
                current.getDeclaredField(name)
            } catch (_: NoSuchFieldException) {
                null
            }
        if (declared != null) {
            declared.apply { isAccessible = true }
            hierarchyFieldCache[cacheKey] = declared
            return declared
        }
        cursor = current.superclass
    }
    return null
}

/** 沿继承链按参数个数找方法；找不到为 null。 */
private fun methodWithArity(start: Class<*>, name: String, parameterCount: Int): Method? {
    var cursor: Class<*>? = start
    while (cursor != null) {
        val current: Class<*> = cursor
        val declared =
            current.declaredMethods.firstOrNull {
                it.name == name && it.parameterCount == parameterCount
            }
        if (declared != null) {
            declared.apply { isAccessible = true }
            return declared
        }
        cursor = current.superclass
    }
    return null
}

/** 沿继承链按精确参数类型找方法；找不到为 null。 */
private fun methodWithParameters(start: Class<*>, name: String, types: List<Class<*>>): Method? {
    val arguments = types.toTypedArray()
    var cursor: Class<*>? = start
    while (cursor != null) {
        val current: Class<*> = cursor
        val declared =
            try {
                current.getDeclaredMethod(name, *arguments)
            } catch (_: NoSuchMethodException) {
                null
            }
        if (declared != null) {
            declared.apply { isAccessible = true }
            return declared
        }
        cursor = current.superclass
    }
    return null
}

private fun Class<*>.requireField(name: String): Field =
    fieldInHierarchy(this, name) ?: throw NoSuchFieldException(name)

private fun Class<*>.requireMethod(name: String, vararg parameterTypes: Class<*>): Method =
    methodWithParameters(this, name, parameterTypes.toList())
        ?: throw NoSuchMethodException(name)

private fun Class<*>.requireArity(name: String, parameterCount: Int): Method =
    methodWithArity(this, name, parameterCount)
        ?: throw NoSuchMethodException(name + "/" + parameterCount)

/** 调用反射方法并还原目标异常：上层才能按真实异常类型分别处理。 */
private fun Method.invokeUnchecked(receiver: Any?, vararg arguments: Any?): Any? =
    try {
        invoke(receiver, *arguments)
    } catch (caught: InvocationTargetException) {
        throw caught.targetException
    }
