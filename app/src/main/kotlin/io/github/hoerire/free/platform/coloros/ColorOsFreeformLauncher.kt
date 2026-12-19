// ColorOS 自由窗启动路径、条目转交与气泡退场守卫。
package io.github.hoerire.free.platform.coloros

import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import io.github.hoerire.free.logic.FanLaunchAction
import io.github.hoerire.free.logic.FanLaunchPolicy
import io.github.hoerire.free.logic.WindowForm
import android.content.pm.PackageManager
import android.os.Bundle
import io.github.hoerire.free.logic.FreeformEntryPolicy
import android.os.SystemClock
import android.util.Log
import android.view.Display
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.window.CornerRadialOverlayView

/**
 * 以 ColorOS 自由窗（zoom window）方式启动应用。
 *
 * 参数逐项对照系统智能侧边栏的 `PageRoutUtils.startActivityAsZoomWindow`：
 * - `extra_window_mode = 100`：小窗/自由窗窗口模式；
 * - `android.activity.splashScreenStyle = 1`：允许应用自己的起始窗口立即上屏，
 *   否则要等应用画出首帧才出现（两者相差约 1 秒）；
 * - `start_zoom_at_other_side`：13/14 指定窗口从左侧/右侧出现，避免系统再算一次落点。
 *
 * 启动顺序：先尝试厂商 `OplusZoomWindowManager.startZoomWindow`（与侧边栏同一条路径，
 * 由侧边栏 uid 发起），失败则退化为携带同一 Bundle 的 `startActivity`。
 * 每次启动前重新校验组件可用性，避免清单变化后启动到不存在的 Activity。
 */
internal class ColorOsFreeformLauncher(
    private val context: Context,
    /**
     * 该包是否命中「禁用浮窗」（不以任何形式的小窗打开）。
     *
     * 菜单走厂商 zoom 入口，不经过 ActivityStarter，那边的三道闸门管不到这里，
     * 所以启动源头必须自己判一次；命中就退化成普通全屏启动。
     */
    private val isZoomBlocked: (String) -> Boolean = { false },
    /** 该包此刻在屏幕上的状态；决定是前置还是启动，判断在 FanLaunchPolicy 里。 */
    private val existingForm: (String) -> WindowForm = { WindowForm.None },

    /** 把该包的可见任务提到前台。 */
    private val frontExisting: (String) -> Boolean = { false },

    /** 让系统把该包处于迷你/贴边状态的窗口切回可见小窗。 */
    private val toggleFlexible: (String) -> Boolean = { false },

    /** 只保留一个小窗时不要指定出现方向，交给系统自己决定落点。 */
    private val centerPlacement: () -> Boolean = { false },
) {
    /** 诊断模式：仅在「诊断模式」开启时输出，与其他模块日志同一出口。 */
    private fun debug(code: String) {
        io.github.hoerire.free.log.ModuleLog.debug(io.github.hoerire.free.log.ModuleLog.TAG) { code }
    }

    fun launch(
        requested: ComponentName,
        atLeft: Boolean = true,
        /** 协调器已经算过的窗口状态：传入就不再自己扫一遍窗口树。 */
        knownForm: WindowForm? = null,
    ): FreeformLaunchResult {
        val form = knownForm ?: existingForm(requested.packageName)
        when (FanLaunchPolicy.decide(form, RomFlavor.isColorOs17OrNewer)) {
            FanLaunchAction.FrontExisting -> {
                debug("SYSTEM_LAUNCH_FRONT_EXISTING_" + requested.packageName)
                frontExisting(requested.packageName)
                return FreeformLaunchResult.AlreadyOpen
            }
            FanLaunchAction.ToggleFlexible -> {
                debug("SYSTEM_LAUNCH_TOGGLE_FLEXIBLE_" + requested.packageName)
                toggleFlexible(requested.packageName)
                return FreeformLaunchResult.AlreadyOpen
            }
            FanLaunchAction.LaunchAsZoom -> Unit
        }
        var component = requested
        var reason = unavailableReason(component)
        if (reason != null) {
            // 图标包类应用（Telegram 系常见）把启动 Activity 做成多个 activity-alias，
            // 未启用的别名会在清单里 disabled；此时改用它当前的启动入口。
            val fallback = enabledLauncherComponent(requested.packageName, requested)
            if (fallback != null) {
                component = fallback
                reason = null
                debug("SYSTEM_LAUNCH_ALIAS_SWITCHED_" + requested.className + "_TO_" + fallback.className)
            }
        }
        // 最后一级兜底：别名/组件都对不上时，交给系统按包名解析当前入口。
        // 系统会自行挑选启用中的 activity-alias，避免按过期的类名硬启动。
        // APP_DISABLED（被系统/速冻停用的应用）只能按显式组件启动：
        // 隐式 MAIN/LAUNCHER 查询会把这类应用过滤掉，setPackage 会直接 "unable to resolve"。
        val byPackage = reason != null && reason != "APP_DISABLED"
        if (reason != null) {
            debug("SYSTEM_LAUNCH_RESOLVE_BY_PACKAGE_" + requested.packageName + "_" + reason)
        }
        val intent =
            Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                .apply {
                    if (byPackage) {
                        setPackage(requested.packageName)
                    } else {
                        setComponent(component)
                    }
                }
        // 命中「禁用浮窗」的目标不改写：不带任何 window mode 参数启动。
        if (isZoomBlocked(intent.component?.packageName ?: requested.packageName)) {
            val target = intent.component?.packageName ?: requested.packageName
            debug("SYSTEM_LAUNCH_FULLSCREEN_EXCLUDED_" + target)
            return try {
                context.startActivity(intent)
                FreeformLaunchResult.Started
            } catch (caught: SecurityException) {
                FreeformLaunchResult.Failed("FREEFORM_LAUNCH_SECURITY_REJECTED", caught)
            } catch (caught: RuntimeException) {
                FreeformLaunchResult.Failed("FREEFORM_LAUNCH_START_FAILED", caught)
            }
        }
        val options = createLaunchOptions(atLeft)

        if (startAsZoomWindow(intent, options)) {
            debug("SYSTEM_LAUNCH_ZOOM_OK_" + requested.packageName)
            return FreeformLaunchResult.Started
        }
        debug("SYSTEM_LAUNCH_ZOOM_FALLBACK_" + requested.packageName)
        val started = runCatching { context.startActivity(intent, options) }
        return when (val failure = started.exceptionOrNull()) {
            null -> FreeformLaunchResult.Started
            is SecurityException -> FreeformLaunchResult.Failed("FREEFORM_LAUNCH_SECURITY_REJECTED", failure)
            is RuntimeException -> FreeformLaunchResult.Failed("FREEFORM_LAUNCH_START_FAILED", failure)
            else -> throw failure
        }
    }

    /**
     * 解析该包当前真正可用的启动入口。
     *
     * 「改图标/改名字」类功能（图标包、应用内改名，如 Salt Player）的实现是把启动入口
     * 做成多个 activity-alias，切换时把旧别名 `setComponentEnabledSetting(DISABLED)`、
     * 启用新别名。菜单里记录的是当时的入口，改名后就变成 disabled，直接按记录启动会失败。
     * 顺序：
     *   1. 系统解析的启动入口（getLaunchIntentForPackage）；
     *   2. PMS 按 MAIN/LAUNCHER 枚举——AMS.startActivity 内部走的就是这条解析引擎，
     *      与实际启动行为最一致；system_server 有完整包可见性，不依赖桌面角色；
     *   3. LauncherApps 里该包当前可启动的入口。
     */
    private fun enabledLauncherComponent(packageName: String, requested: ComponentName): ComponentName? {
        try {
            val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName)
            launchIntent?.component?.let { resolved ->
                if (resolved != requested && unavailableReason(resolved) == null) return resolved
            }
        } catch (_: RuntimeException) {
            // 继续走枚举兜底。
        }
        val probe = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(packageName)
        // flags 必须是 0，不能用 MATCH_DEFAULT_ONLY：
        // 改名/图标包类应用的启动入口是 activity-alias，filter 只有 MAIN+LAUNCHER、
        // 不带 CATEGORY_DEFAULT，而 DEFAULT 匹配语义会把它整个过滤掉——隐式按包名
        // startActivity 对这类入口解析不到。
        // 桌面点得开是因为桌面拿显式组件启动，从不走隐式解析；这里 flags=0 枚举出
        // 启用中的入口再显式启动，与桌面对齐。
        runCatching {
            context.packageManager.queryIntentActivities(probe, PackageManager.ResolveInfoFlags.of(0))
        }.onSuccess { results ->
            // 信任枚举结果：getLaunchIntentForPackage / queryIntentActivities / LauncherApps
            // 三个同源枚举认可的入口，就是桌面会启动的那个。不要再用 unavailableReason
            // （getActivityInfo.enabled）否决它——改名类应用的枚举唯一入口恰好就是
            // 菜单记录的组件，getActivityInfo 却可能误报 ACTIVITY_DISABLED，
            // 「候选必须 != requested」的过滤会把唯一可用入口排除掉，启动必然失败。
            // 就算组件真不可用，startActivity 的失败与不过滤时相同，不会更糟。
            val first = results?.firstOrNull()?.activityInfo ?: return null
            return ComponentName(first.packageName, first.name)
        }.onFailure { _ -> }
        // LauncherApps 只返回当前启用、可被桌面启动的入口；部分系统环境下这条路
        // 对改名类应用返回空，只作最后一级。
        val launcherApps = context.getSystemService(android.content.pm.LauncherApps::class.java) ?: return null
        return try {
            val activities = launcherApps
                .getActivityList(packageName, android.os.Process.myUserHandle())
            // 与 query 同口径：枚举认可的第一条直接用，不做 enabled 单点否决。
            activities.firstOrNull()?.componentName
        } catch (_: RuntimeException) {
            null
        }
    }

    /** 目标不可用的具体原因；null 表示可用。 */
    private fun unavailableReason(component: ComponentName): String? =
        try {
            val info = context.packageManager
                .getActivityInfo(component, PackageManager.ComponentInfoFlags.of(0))
            // 不要求 exported：模块侧在 system_server（uid 1000）内启动，
            // 具备 START_ANY_ACTIVITY，系统应用把启动 Activity 标成 exported=false 也能拉起；
            // 按 exported 拦截会把这类应用一律判成"目标不可用"而根本不去启动。
            when {
                !info.applicationInfo.enabled -> "APP_DISABLED"
                !info.enabled -> "ACTIVITY_DISABLED"
                else -> null
            }
        } catch (_: PackageManager.NameNotFoundException) {
            "NOT_FOUND"
        } catch (_: RuntimeException) {
            "QUERY_FAILED"
        }

    /**
     * 启动参数，逐项对齐原生侧边栏（按抓包结果）：
     * 参数 `launchDisplayId=0`、`splashScreenStyle=1`、`mZoomLaunchFlags=0`、
     * `extra_window_mode=100`、`start_zoom_at_other_side`（13 左 / 14 右）。
     *
     * 关键：原生**不传** `android.activity.windowingMode`。多传这一项时，
     * 系统不走"替换已有窗口"的分支，会多出一个窗口并被收成贴边浮标。
     * 另外 splashScreenStyle 必须放在平台 options 之后写，否则会被覆盖成 -1。
     */
    private fun createLaunchOptions(atLeft: Boolean): Bundle =
        Bundle().apply {
            createPlatformOptions()?.let(::putAll)
            putInt(OplusZoomWindow.EXTRA_ZOOM_LAUNCH_FLAGS, 0)
            putInt(OplusZoomWindow.EXTRA_LAUNCH_DISPLAY_ID, 0)
            putInt(OplusZoomWindow.EXTRA_SPLASH_SCREEN_STYLE, 1)
            putInt(OplusZoomWindow.EXTRA_WINDOW_MODE, OplusZoomWindow.WINDOW_MODE_ZOOM)
            // start_zoom_at_other_side 会让系统按指定方向摆放；
            // 只保留一个小窗时不指定，交给系统的默认落点。
            if (!centerPlacement()) {
                putInt(
                    OplusZoomWindow.EXTRA_LAUNCH_SIDE,
                    if (atLeft) OplusZoomWindow.LAUNCH_SIDE_LEFT else OplusZoomWindow.LAUNCH_SIDE_RIGHT,
                )
            }
        }

    /** 走厂商 zoom 入口；不可用或返回失败码时回落到普通启动。 */
    @SuppressLint("PrivateApi", "DiscouragedPrivateApi")
    private fun startAsZoomWindow(intent: Intent, options: Bundle): Boolean =
        try {
            OplusZoomWindow.start(intent, options, currentUserId(), context.packageName)
        } catch (_: ReflectiveOperationException) {
            false
        } catch (_: RuntimeException) {
            false
        } catch (_: LinkageError) {
            false
        }

    /** `UserHandle.myUserId` 不在公开 SDK，交给反射取；取不到就按 0 号用户。 */
    private fun currentUserId(): Int =
        try {
            (Class.forName(USER_HANDLE_CLASS).getMethod("myUserId").invoke(null) as? Int) ?: 0
        } catch (_: ReflectiveOperationException) {
            0
        } catch (_: RuntimeException) {
            0
        }

    /** 仅构造基础 options；小窗模式由厂商入口的 `extra_window_mode` 指定。 */
    @SuppressLint("BlockedPrivateApi")
    private fun createPlatformOptions(): Bundle? =
        try {
            ActivityOptions.makeBasic().toBundle()
        } catch (_: RuntimeException) {
            null
        }
    private companion object {
        const val USER_HANDLE_CLASS = "android.os.UserHandle"
    }
}

internal sealed interface FreeformLaunchResult {
    data object Started : FreeformLaunchResult

    /** 目标已经有一个窗口（全屏任务或小窗），不再重新启动。 */
    data object AlreadyOpen : FreeformLaunchResult

    data class Failed(
        val diagnosticCode: String,
        val cause: Throwable,
    ) : FreeformLaunchResult
}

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

/**
 * 气泡启动刚刚把旧窗口退成迷你窗的那一小段时间。
 *
 * 退成迷你窗要先播一段动画，系统的数量裁决可能仍按「旧窗口还是普通小窗」算一次，
 * 于是把刚出现的新窗口当成超限对象踢掉。这里留一个短时间标记：
 * 标记有效期内，只放行系统裁决针对这次启动相关窗口发起的浮动退场。
 */
internal object BubbleDemotionGuard {
    /** 只覆盖「退迷你 → 新窗口创建 → 超限裁决」这一小段。 */
    private const val WINDOW_MS = 2_000L

    /** 数量上限的宽限窗口：覆盖从 cut 成迷你到新窗口创建完成这一段。 */
    private const val GRACE_MS = 1_200L

    @Volatile
    private var armedAt = 0L

    /** 刚被退成迷你窗的旧任务号；退场目标是它时也算本次气泡启动引发的裁决。 */
    @Volatile
    private var demotedTaskId = -1

    /** 气泡目标应用包名；新开的窗口与它同包，超限裁决误踢新窗时据此识别。 */
    @Volatile
    private var bubblePackage: String? = null

    @Synchronized
    fun arm(demotedTaskId: Int, bubblePackage: String?) {
        this.demotedTaskId = demotedTaskId
        this.bubblePackage = bubblePackage
        armedAt = SystemClock.elapsedRealtime()
    }

    /** 窗口切换还没结算完：一小段时间内数量上限临时多放一个，等迷你窗状态生效。 */
    fun recent(): Boolean {
        val at = armedAt
        if (at <= 0L) return false
        return SystemClock.elapsedRealtime() - at in 0L..GRACE_MS
    }

    /** 退场宽限是否仍然有效（尚未消费且未超时）。 */
    fun windowActive(): Boolean {
        val at = armedAt
        if (at <= 0L) return false
        return SystemClock.elapsedRealtime() - at in 0L..WINDOW_MS
    }

    /**
     * 仅消费与本次气泡启动相关的那一次退场。
     *
     * 退场目标须是刚降级的旧任务，或气泡目标应用的新窗口（同包名）；
     * 其它任务（用户关窗、其它超限裁决）不匹配时保留标记，不提前消耗。
     */
    @Synchronized
    fun consumeFor(taskId: Int, packageName: String?): Boolean {
        val at = armedAt
        if (at <= 0L) return false
        val elapsed = SystemClock.elapsedRealtime() - at
        if (elapsed !in 0L..WINDOW_MS) {
            armedAt = 0L
            return false
        }
        val related =
            (demotedTaskId > 0 && taskId == demotedTaskId) ||
                (!bubblePackage.isNullOrEmpty() && packageName == bubblePackage)
        if (!related) return false
        armedAt = 0L
        return true
    }
}
