package io.github.hoerire.free.platform.coloros

import android.graphics.Rect
import android.os.Handler
import io.github.hoerire.free.logic.AutoDockActionFallback
import io.github.hoerire.free.logic.AutoDockActionFallback.Entry
import io.github.hoerire.free.logic.AutoDockActionFallback.Step
import io.github.hoerire.free.runtime.OemClasses
import io.github.hoerire.free.runtime.OemReflection

/**
 * 自动贴边的回退路径：「全屏 → 小窗 → 贴边浮标」两步转换，只在直建贴边浮标失败后使用。
 *
 * 第一步把全屏任务转成普通小窗并轮询任务形态；转换完成后，第二步经宿主的退出门把任务收成贴边浮标。
 * 转换入口在 switchFocusedTaskToZoom 与 fullscreenToZoom 之间重试：前者要求任务仍聚焦，后者按任务处理。
 * 切换转场期间系统会拒绝或丢弃转换，只调用一次会遗漏；轮询节奏与入口的选择见 logic/AutoDockActionFallback.kt。
 *
 * 策略对象与退出门的查找保留各自的写法，不换成 runtime/OemReflection.kt 的统一查找：
 * - ExitFlexibleTaskToFloatStrategy 的构造方法按参数类型（Task、boolean、Rect）选取，
 *   runtime/OemReflection.kt 不提供构造方法查找；
 * - setStartBounds / setSourceFrom 只按方法名与参数个数从公共方法里选取，宿主没有对应方法时不设置；
 * - exitFlexibleTaskWindowInnerLocked 用 getMethod 取公共方法。OemReflection.findMethod 沿继承链查找声明的方法，
 *   并放开非公共方法的可访问性，查找结果可能不同。
 *
 * @param controller 宿主的小窗控制器；小窗服务、退出门与形态判据都从它取。
 * @param handler 主线程的 Handler：每次轮询经它投递一次，全部在主线程执行。
 * @param logger 日志出口。
 * @param logOnce 同一日志码只记录一次的出口。
 */
internal class ColorOsAutoDockTwoStepDock(
    private val controller: Any,
    private val handler: Handler,
    private val reader: ColorOsAutoDockTaskReader,
    private val logger: (String, Throwable?) -> Unit,
    private val logOnce: (String) -> Unit,
) {

    /** 开始两步转换：转成普通小窗并轮询形态，转换完成后收成贴边浮标。 */
    fun start(task: Any, packageName: String, startBounds: Rect?) {
        convert(task, packageName, startBounds, waited = 0L, invoked = 0)
    }

    /**
     * 转成普通小窗并轮询形态：每 [AutoDockActionFallback.STEP_MS] 轮询一次，
     * 转换入口按 [AutoDockActionFallback.INVOKE_AT] 的节奏重试，转换完成、超时或调用次数用尽时结束。
     *
     * @param startBounds 切走那一刻窗口的全屏 bounds，作为收窗动画的起点。
     */
    private fun convert(
        task: Any,
        packageName: String,
        startBounds: Rect?,
        waited: Long,
        invoked: Int,
    ) {
        val state = ColorOsFlexibleWindowState.zoomStateOf(task)
        val step =
            AutoDockActionFallback.nextStep(state, waited, invoked) {
                reader.isTaskFocused(task) && reader.isTaskVisible(task)
            }
        when (step) {
            Step.Zoomed -> {
                logger("AUTO_DOCK_ZOOMED_" + packageName + "_w" + waited, null)
                exitToFloat(task, packageName, startBounds)
            }
            Step.Timeout ->
                logger(
                    "AUTO_DOCK_ZOOM_TIMEOUT_" + packageName + "_z" + state + "_i" + invoked,
                    null,
                )
            is Step.Invoke -> {
                val accepted =
                    if (step.entry == Entry.SwitchFocused) {
                        switchFocusedToZoom(task)
                    } else {
                        fullscreenToZoom(task)
                    }
                logger(
                    "AUTO_DOCK_CONVERT_" + step.entry.logLabel + "_" + (if (accepted) 1 else 0) +
                        "_" + packageName + "_z" + state + "_w" + waited,
                    null,
                )
                handler.postDelayed(
                    {
                        convert(
                            task,
                            packageName,
                            startBounds,
                            waited + AutoDockActionFallback.STEP_MS,
                            invoked + 1,
                        )
                    },
                    AutoDockActionFallback.STEP_MS,
                )
            }
            Step.Wait ->
                handler.postDelayed(
                    {
                        convert(
                            task,
                            packageName,
                            startBounds,
                            waited + AutoDockActionFallback.STEP_MS,
                            invoked,
                        )
                    },
                    AutoDockActionFallback.STEP_MS,
                )
        }
    }

    /** 「全屏 → 小窗」：目标此刻仍是聚焦的全屏任务时，用系统自己的就地切换。 */
    private fun switchFocusedToZoom(task: Any): Boolean {
        val result =
            runCatching {
                val service = flexibleService() ?: return@runCatching "no_service"
                val method =
                    OemReflection.findMethodByArity(service.javaClass, "switchFocusedTaskToZoom", 1)
                        ?: return@runCatching "no_method"
                method.apply { isAccessible = true }
                method.invoke(service, task)
                "ok"
            }
        result.exceptionOrNull()?.let { logger("AUTO_DOCK_SWITCH_ERROR", it as? RuntimeException) }
        return result.getOrNull() == "ok"
    }

    /** 「全屏 → 小窗」：按 Task 转换，不要求焦点（目标已经回到后台时走这条）。 */
    private fun fullscreenToZoom(task: Any): Boolean {
        val result =
            runCatching {
                val service = flexibleService() ?: return@runCatching "no_service"
                val method =
                    OemReflection.findMethod(service.javaClass, "fullscreenToZoom", task.javaClass)
                        ?: OemReflection.findMethodByArity(service.javaClass, "fullscreenToZoom", 1)
                        ?: return@runCatching "no_method"
                method.apply { isAccessible = true }
                method.invoke(service, task)
                "ok"
            }
        result.exceptionOrNull()?.let { logger("AUTO_DOCK_ZOOM_ERROR", it as? RuntimeException) }
        val reason = result.getOrNull() as? String
        if (reason != "ok") {
            logOnce("AUTO_DOCK_ZOOM_REJECT_" + (reason ?: "exception"))
            return false
        }
        return true
    }

    /** 宿主的小窗服务（mFlexibleWindowManagerService）；读不到返回 null。 */
    private fun flexibleService(): Any? =
        OemReflection.readField(controller, "mFlexibleWindowManagerService")

    /** 第二步：经宿主的退出门把普通小窗收成贴边浮标。 */
    private fun exitToFloat(task: Any, packageName: String, startBounds: Rect?) {
        if (runCatching {
                OemReflection.call(controller, "isFlexibleTaskAndHasCaption", task) as? Boolean == true
            }
                .getOrDefault(false) == false
        ) {
            logger("AUTO_DOCK_NO_CAPTION_" + packageName, null)
        }
        val result = runCatching { submitFloatExit(task, startBounds) }
        result.exceptionOrNull()?.let { logger("AUTO_DOCK_EXIT_ERROR", it as? RuntimeException) }
        logger(
            (if (result.getOrDefault(false)) "AUTO_DOCKED_" else "AUTO_DOCK_FAILED_") + packageName,
            null,
        )
    }

    /**
     * 以「收到贴边浮标」策略提交退出；策略类或构造方法找不到时返回 false。
     *
     * 不调用 setNoAnimation(true)：无动画分支在任务还没进浮动列表时走的是
     * resetFlexibleTaskToFullScreen（FlexibleTaskController#exitFlexibleTask 的
     * flexibleCustomTransition == 16 分支），并不会生成贴边浮标；真正建立贴边浮标的是
     * 动画分支里的 FloatHandleController.addFloatHandle。
     */
    private fun submitFloatExit(task: Any, startBounds: Rect?): Boolean {
        val loader = controller.javaClass.classLoader
        val strategyClass =
            Class.forName(OemClasses.EXIT_FLEXIBLE_TASK_TO_FLOAT_STRATEGY, false, loader)
        val taskClass = Class.forName(OemClasses.TASK, false, loader)
        val constructor =
            strategyClass.declaredConstructors.firstOrNull { candidate ->
                candidate.parameterTypes.size == 3 &&
                    candidate.parameterTypes[0] == taskClass &&
                    candidate.parameterTypes[1] == Boolean::class.javaPrimitiveType &&
                    candidate.parameterTypes[2] == Rect::class.java
            } ?: return false
        constructor.apply { isAccessible = true }
        // 恢复尺寸取窗口此刻的 bounds：用户点开贴边浮标展开时按它还原。
        val bounds = reader.boundsOf(task) ?: Rect()
        val strategy = constructor.newInstance(task, false, bounds)
        // 动画起点：切走那一刻窗口还在全屏，从这里收缩才是一段连续的动画。
        if (startBounds != null && !startBounds.isEmpty) {
            strategyClass.methods
                .firstOrNull { it.name == "setStartBounds" && it.parameterTypes.size == 1 }
                ?.let { setter ->
                    setter.apply { isAccessible = true }
                    runCatching { setter.invoke(strategy, Rect(startBounds)) }
                }
        }
        strategyClass.methods
            .firstOrNull { it.name == "setSourceFrom" && it.parameterTypes.size == 1 }
            ?.let { setter ->
                setter.apply { isAccessible = true }
                runCatching { setter.invoke(strategy, 1) }
            }
        val baseClass =
            Class.forName(OemClasses.ABS_FLEXIBLE_TASK_EXIT_STRATEGY, false, loader)
        val inner = controller.javaClass.getMethod("exitFlexibleTaskWindowInnerLocked", baseClass)
        inner.apply { isAccessible = true }
        inner.invoke(controller, strategy)
        return true
    }
}
