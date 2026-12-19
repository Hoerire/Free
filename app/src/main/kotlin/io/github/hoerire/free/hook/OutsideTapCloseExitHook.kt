package io.github.hoerire.free.hook

import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.log.VerboseLog
import io.github.hoerire.free.logic.CloseDecision
import io.github.hoerire.free.logic.ClosePolicy
import io.github.hoerire.free.logic.OutsideTapCloseExitVerdict
import io.github.hoerire.free.platform.coloros.BubbleDemotionGuard
import io.github.hoerire.free.platform.coloros.WindowMuteEvents
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Constructor
import java.lang.reflect.Method
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.runtime.OemClasses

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
