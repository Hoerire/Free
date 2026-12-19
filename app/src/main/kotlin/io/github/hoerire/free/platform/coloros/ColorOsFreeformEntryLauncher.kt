package io.github.hoerire.free.platform.coloros

import io.github.hoerire.free.logic.FreeformEntryPolicy
import android.content.Context
import android.os.SystemClock
import android.util.Log
import android.view.Display
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.window.CornerRadialOverlayView
/**
 * 菜单提交后的启动路径：侧边栏条目转交侧边栏进程，应用按任务形态走系统入口或经启动器以小窗启动。
 *
 * 启动入口的选择由 logic/FreeformEntryPolicy 决定；本类读取任务快照、依次执行入口并输出日志码。
 *
 * @param launchGeneration 当前菜单会话的代次。
 * @param nextLaunchGeneration 开始新的会话代次并返回它；之前的会话里排队中的启动随之失效。
 * @param currentSettings 协调器的设置快照；每次读取都取最新值。
 */
internal class ColorOsFreeformEntryLauncher(
    private val context: Context,
    private val logger: (priority: Int, code: String, throwable: Throwable?) -> Unit,
    private val debug: (String) -> Unit,
    private val taskReader: ColorOsFreeformTaskReader,
    private val actions: ColorOsFreeformWindowActions,
    private val balls: ColorOsFreeformFloatBalls,
    private val gate: ColorOsFreeformEnvironmentGate,
    private val sidebarEntries: ColorOsEntryCatalog,
    private val launcher: ColorOsFreeformLauncher,
    private val overlayHost: ColorOsFreeformOverlayHost,
    private val currentSettings: () -> ModuleSettingsSnapshot,
    private val launchGeneration: () -> Long,
    private val nextLaunchGeneration: () -> Long,
) {
    /** 设置快照与协调器共用：每次读取都取最新值。 */
    private val lastSettings: ModuleSettingsSnapshot get() = currentSettings()

    /** 当前菜单浮层；取屏类工具要求浮层彻底消失后才执行。 */
    private val overlay: CornerRadialOverlayView? get() = overlayHost.overlay
    internal fun launchCommittedEntry(entry: RadialEntry) {
        // 诊断：菜单提交后进入启动流程的落点（受「诊断模式」控制）。
        debug(
            "SYSTEM_LAUNCH_ENTER_" + entry.target.javaClass.simpleName + "_" +
                ((entry.target as? PinnedTarget.Sidebar)?.alias ?: ""),
        )
        if (!gate.isGestureEnvironmentAllowed()) {
            logger(Log.WARN, "SYSTEM_LAUNCH_ENV_BLOCKED", null)
            return
        }
        val target = entry.target
        if (target is PinnedTarget.Sidebar) {
            launchSidebarEntry(target)
            return
        }
        launchAppEntry(target as PinnedTarget.App)
    }

    /** 侧边栏条目（工具 / 快捷方式 / 侧边栏应用）：转交侧边栏进程执行原生路由。 */
    private fun launchSidebarEntry(target: PinnedTarget.Sidebar) {
            val focus = gate.focusedWindow()
            if (focus == null) {
                logger(Log.WARN, "SYSTEM_LAUNCH_NO_FOCUS_" + target.alias, null)
                return
            }
            val rotation = context.getSystemService(android.hardware.display.DisplayManager::class.java)
                .getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: return
            val generation = nextLaunchGeneration()
            debug("SYSTEM_LAUNCH_SIDEBAR_" + target.kind.name + "_" + target.alias)
            // 只有取屏类工具要求浮层彻底消失；应用/快捷方式在浮层淡出的同时就放行。
            val requiresHiddenOverlay = target.kind == PinnedTarget.Kind.Tool
            // removeViewImmediate 之后要等两个合成帧，才能把执行权交给取屏工具。
            // removeViewImmediate 后等待两次合成帧再执行。这里不自行判断「浮层是否已消失」：
            // 自行判断只在调用前做一次，时机稍差就静默不启动（连日志都没有）。
            // 交给目录侧的守卫按 30ms 重试，浮层真正消失后才执行 handle()。
            android.view.Choreographer.getInstance().postFrameCallback {
                android.view.Choreographer.getInstance().postFrameCallback {
                    debug(
                        "SYSTEM_LAUNCH_FRAME_" + target.alias +
                            "_g" + (generation == launchGeneration()) +
                            "_env" + gate.isGestureEnvironmentAllowed() +
                            "_ovl" + (overlay == null),
                    )
                    if (generation == launchGeneration() && gate.isGestureEnvironmentAllowed()) {
                        sidebarEntries.launch(target) {
                            // 逐项打印守卫条件：任何一条不过都会让启动被静默丢弃，
                            // 这里把六项判定各打一位，避免再靠猜。
                            val sameGeneration = generation == launchGeneration()
                            val overlayGone = !requiresHiddenOverlay || overlay == null
                            val envOk = gate.isGestureEnvironmentAllowed()
                            val pinned = lastSettings.isPinned(target)
                            val sameFocus = gate.focusedWindow() === focus
                            val sameRotation =
                                context.getSystemService(android.hardware.display.DisplayManager::class.java)
                                    .getDisplay(Display.DEFAULT_DISPLAY)?.rotation == rotation
                            debug(
                                "SYSTEM_GUARD_" + target.alias +
                                    "_gen" + sameGeneration + "_ovl" + overlayGone +
                                    "_env" + envOk + "_pin" + pinned +
                                    "_focus" + sameFocus + "_rot" + sameRotation,
                            )
                            sameGeneration && overlayGone && envOk && pinned && sameFocus && sameRotation
                        }
                    }
                }
            }
    }

    /**
     * 普通应用：按目标包的窗口形态依次尝试系统入口，都没有执行时经启动器以小窗启动。
     */
    private fun launchAppEntry(target: PinnedTarget.App) {
        // 就地切换、迷你窗/贴边浮标恢复和启动判定共用一次窗口树快照，避免重复遍历。
        val startedAt = SystemClock.uptimeMillis()
        val tasks = taskReader.taskSnapshot()
        // 「前台全屏 → 小窗」就地切换：走系统的 switchFocusedTaskToZoom，不启动 Activity、
        // 不建新任务、不出起始窗口，只是同一个窗口改形态。重新拉起要走 ActivityStarter
        // 加 OPEN 转场（转场结束前不可交互，约数百毫秒），差别就在这里。
        // 三项系统入口依次尝试，前一项没有执行成功时才轮到后一项；后两项是否适用由
        // FreeformEntryPolicy 按任务形态决定。就地切换排在最前：入口自身按「小窗服务 →
        // 切换动画 → 全屏任务」的顺序校验，宿主不具备条件时不遍历任务树。
        if (actions.switchFocusedFullscreenToZoom(tasks, target.packageName)) {
            debug("SYSTEM_SWITCH_TO_ZOOM_" + target.packageName + "_" + (SystemClock.uptimeMillis() - startedAt))
            return
        }
        // 其余入口用到的宿主读取都按需求值，同一轮判定内各读取一次：窗口形态在就地切换没有执行后
        // 才读取；可见普通小窗只在窗口形态为「可见窗口」时查找；可恢复的任务在前两项都没有执行后读取。
        val ordinaryZoomTask =
            lazy(LazyThreadSafetyMode.NONE) { taskReader.visibleOrdinaryZoomTaskOf(tasks, target.packageName) }
        val restorableWindows =
            lazy(LazyThreadSafetyMode.NONE) { taskReader.restorableWindowsOf(tasks, target.packageName) }
        val entries =
            FreeformEntryPolicy.decide(
                form = { taskReader.windowFormOf(tasks, target.packageName) },
                visibleOrdinaryZoomTask = { ordinaryZoomTask.value != null },
                restorableTaskCount = { restorableWindows.value.size },
            )
        // 目标已经是一个可见的小窗：菜单再点它 → 切成迷你窗
        // （等于在小窗底部横条上快速上滑）。不处理会让这一下「点了没反应」。
        if (entries.switchToMini) {
            val zoomTask = ordinaryZoomTask.value
            if (zoomTask != null && actions.switchTaskToMini(zoomTask)) {
                debug("SYSTEM_ZOOM_TO_MINI_" + target.packageName)
                return
            }
        }
        debug("SYSTEM_LAUNCH_APP_" + target.packageName + "_LEFT_" + overlayHost.overlayAtLeft)
        // 迷你窗和贴边任务优先通过下方的系统恢复入口展开，避免新建任务或沿用错误比例。
        // 诊断（诊断模式）：把这次决策看到的真实状态打出来——每个该包的任务
        // 编号、是否可见、是否浮动场景、系统 zoomState，以及最终判定。
        runCatching {
            val candidates = tasks?.filter { taskReader.packageOfTask(it) == target.packageName } ?: emptyList()
            val detail = candidates.joinToString(" | ") { task ->
                "id" + taskReader.taskIdOf(task) +
                    "_vis" + taskReader.isTaskVisible(task) +
                    "_flex" + taskReader.isFlexibleScenario(task) +
                    "_zoom" + taskReader.flexZoomStateOf(task)
            }
            debug("SYSTEM_FORM_" + target.packageName + "_n" + candidates.size + "_" + detail)
        }
        val restorable = restorableWindows.value
        debug(
            "SYSTEM_DECISION_" + target.packageName + "_form" + entries.form +
                "_restorable" + restorable.size,
        )
        // 迷你窗/贴边浮标都不该"新建任务"（每点一次多一个任务，任务栈会持续累积）。
        // 系统自己点迷你窗走的是 FlexibleTaskCaptionView.onSingleTapConfirmed →
        //   原厂调用 windowController.switchState(task, 1, "onSingleTapConfirmed")
        // 这里调同一个方法、同一个目标状态，动画与状态机完全一致。
        if (entries.restoreToDefault) {
            var restored = 0
            for (task in restorable) {
                if (actions.switchTaskToDefault(task)) restored++
            }
            if (restored > 0) {
                debug("SYSTEM_RESTORED_TO_DEFAULT_" + target.packageName + "_n" + restored)
                return
            }
        }
        // 贴边浮标里的任务：手指点贴边浮标走的是 FloatHandleView.onSingleTapUp →
        // 原厂入口 FloatHandleController.startActivityByFloatInfo(info, "onSingleTapUp")，
        // 由它把任务从贴边浮标展开成小窗（SurfaceControl 动画 + startActivityFromRecents）。
        // 这里直接调同一个入口：走"提到前台"对贴边浮标无效——保活让这个任务在 AMS 里
        // 仍然是"已恢复/聚焦"状态，系统会判定无需处理，表现就是点了没有任何反应。
        val ballTaskId = balls.ballTaskIdOf(tasks, target.packageName)
        if (ballTaskId != null && balls.openBallTask(ballTaskId)) {
            debug("SYSTEM_LAUNCH_BALL_OPENED_" + target.packageName + "_" + ballTaskId)
            return
        }
        // 后台任务不走 startActivityFromRecents：ColorOS 上它只把任务提到前台，
        // 完全忽略 extra_window_mode 那套小窗参数（结果变成全屏）。
        // 后台任务仍走 launcher.launch → startZoomWindow。
        val launchResult = launcher.launch(
            android.content.ComponentName(target.packageName, target.className),
            atLeft = overlayHost.overlayAtLeft,
            knownForm = entries.form,
        )
        when (val result = launchResult) {
            FreeformLaunchResult.Started -> debug("SYSTEM_LAUNCH_APP_OK_" + target.packageName)
            FreeformLaunchResult.AlreadyOpen ->
                debug("SYSTEM_LAUNCH_APP_ALREADY_OPEN_" + target.packageName)
            is FreeformLaunchResult.Failed -> {
                debug("SYSTEM_LAUNCH_APP_FAILED_" + result.diagnosticCode)
                logger(Log.WARN, result.diagnosticCode, result.cause)
            }
        }
    }


    /** 「更多」面板点中当前前台应用：侧边栏进程拦下原生启动，改由这里原地切成小窗。 */
    internal fun switchPanelTargetToZoom(packageName: String, userId: Int) {
        val tasks = taskReader.taskSnapshot()
        if (actions.switchFocusedFullscreenToZoom(tasks, packageName, userId)) {
            logger(Log.INFO, "SYSTEM_PANEL_SWITCH_TO_ZOOM_" + packageName + "#" + userId, null)
        } else {
            // 已经不在全屏（或正在切）时不插队：这一次点击就当无事发生。
            logger(Log.WARN, "SYSTEM_PANEL_SWITCH_TO_ZOOM_SKIPPED_" + packageName + "#" + userId, null)
        }
    }
}
