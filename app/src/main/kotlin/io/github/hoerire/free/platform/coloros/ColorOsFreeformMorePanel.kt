package io.github.hoerire.free.platform.coloros

import io.github.hoerire.free.logic.FreeformPanelBlock
import io.github.hoerire.free.logic.FreeformPanelGate
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.SystemClock
import android.util.Log
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.gesture.CornerSide
import io.github.hoerire.free.logic.MorePanelFallbackPolicy
import io.github.hoerire.free.window.CornerRadialOverlayView
/**
 * 「更多」面板：打开前的门禁、原生面板与内建面板的回退，以及面板所需的最近任务同步。
 *
 * 面板窗口属于宿主的独立窗口，本类只负责让出屏幕（摘掉触摸层、背景透明）与收回背景层；
 * 门禁的判定在 logic/FreeformPanelGate.kt，这里只读取状态并执行。
 *
 * @param endMenuGesture 面板接管屏幕时结束当前的菜单手势。
 * @param currentSettings 协调器的设置快照；每次读取都取最新值。
 */
internal class ColorOsFreeformMorePanel(
    private val context: Context,
    private val handler: Handler,
    private val logger: (priority: Int, code: String, throwable: Throwable?) -> Unit,
    private val debug: (String) -> Unit,
    private val sidebar: ColorOsSidebarClient,
    private val appCatalog: ColorOsAppCatalog,
    private val taskReader: ColorOsFreeformTaskReader,
    private val gate: ColorOsFreeformEnvironmentGate,
    private val overlayHost: ColorOsFreeformOverlayHost,
    private val overlayWindow: ColorOsFreeformOverlayWindow,
    private val touchRegion: ColorOsFreeformTouchRegion,
    private val currentSettings: () -> ModuleSettingsSnapshot,
    private val endMenuGesture: () -> Unit,
) {
    /** 设置快照与协调器共用：每次读取都取最新值。 */
    private val lastSettings: ModuleSettingsSnapshot get() = currentSettings()

    /** 当前菜单浮层或面板背景层；窗口归 [ColorOsFreeformOverlayHost]，这里只读。 */
    private val overlay: CornerRadialOverlayView? get() = overlayHost.overlay

    /** 「更多」面板最近任务重排的节流时间戳。 */
    private var lastRecentsCheckAt = 0L

    /** 主通道失败后的短冷却：避免连续触发时在原生面板与内建自绘面板之间来回切换。 */
    private val morePanelFallback = MorePanelFallbackPolicy()

    /** 打开「更多」面板前按最新最近任务重排一次；菜单呼出不走这里。 */
    private fun refreshPanelRecents() {
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastRecentsCheckAt < RECENTS_CHECK_INTERVAL_MS) return
        lastRecentsCheckAt = now
        appCatalog.refresh(lastSettings, reloadApps = false, forceRecentOrder = true)
        syncRecentsToSidebar()
    }

    /**
     * 把最近任务推给侧边栏进程（「更多」面板的「最近」分组在那里拼）。
     *
     * ColorOS 不把游戏写进 UsageStats，侧边栏只能看到「用过但不含游戏」的那一份；
     * system_server 这边 `getRecentTasks` 是完整的，用它补上游戏。
     *
     * 分身（u998 / u999）与主应用**包名相同**，只推包名会在侧边栏合并时并成一条，
     * 分身就永远进不了「最近」。所以这里带上任务的 userId：主用户推 `包名`，
     * 其他用户推 `包名#userId`。
     */
    private fun syncRecentsToSidebar() {
        val manager = runCatching { context.getSystemService(android.app.ActivityManager::class.java) }.getOrNull() ?: return
        val packages =
            runCatching {
                @Suppress("DEPRECATION")
                manager.getRecentTasks(RECENT_TASKS_LIMIT, android.app.ActivityManager.RECENT_WITH_EXCLUDED)
                    .mapNotNull { task ->
                        val pkg = task.baseIntent?.component?.packageName
                            ?: task.origActivity?.packageName
                            ?: return@mapNotNull null
                        if (pkg == ModulePreferences.SIDEBAR_PACKAGE || pkg == context.packageName) {
                            return@mapNotNull null
                        }
                        // userId 是 TaskInfo 的公开字段（API 29+），取不到按主用户处理。
                        val userId = runCatching {
                            task.javaClass.getField("userId").getInt(task)
                        }.getOrDefault(0)
                        if (userId > 0) "$pkg#$userId" else pkg
                    }
                    .distinct()
            }.getOrDefault(emptyList())
        if (packages.isEmpty()) return
        runCatching {
            context.sendBroadcast(
                Intent(ModulePreferences.ACTION_RECENTS_SYNC)
                    .setPackage(ModulePreferences.SIDEBAR_PACKAGE)
                    .putExtra(ModulePreferences.EXTRA_RECENT_PACKAGES, packages.toTypedArray()),
            )
        }
    }

    /**
     * 把「面板打开这一刻的前台应用」广播给侧边栏进程。
     *
     * 侧边栏进程没有 GET_TASKS，自己查不到当前前台是谁；面板点击时用它判断
     * 「点的是不是当前应用」，是就改成原地变小窗。
     */
    internal fun announcePanelFocus() {
        val focused =
            runCatching {
                val tasks = taskReader.tasksOfFocusedDisplay()
                tasks?.firstOrNull { taskReader.isTaskFocused(it) && taskReader.isTaskVisible(it) }
            }.getOrNull()
        val packageName = focused?.let { taskReader.packageOfTask(it) }
        // 分身与主应用包名相同：把用户一起报过去，面板才分得清点的是哪一个。
        val userId = focused?.let { taskReader.userIdOf(it) } ?: 0
        runCatching {
            // 必须开启 setShareIdentityEnabled：接收侧（侧边栏进程）按 sentFromUid 校验发送方，
            // 不开身份时 sentFromUid=-1，广播会被当成陌生来源丢弃。
            val options =
                android.app.BroadcastOptions.makeBasic()
                    .setShareIdentityEnabled(true)
                    .toBundle()
            context.sendBroadcast(
                Intent(ModulePreferences.ACTION_PANEL_FOCUS)
                    .putExtra(ModulePreferences.EXTRA_PANEL_FOCUS_PACKAGE, packageName ?: "")
                    .putExtra(ModulePreferences.EXTRA_PANEL_FOCUS_USER, userId),
                null,
                options,
            )
        }
        debug("SYSTEM_PANEL_FOCUS_" + (packageName ?: "none") + "#" + userId)
    }

    internal fun openMorePanelRequested() {
        debug("SYSTEM_MORE_PANEL_REQUESTED")
        debug("SYSTEM_MORE_PANEL_DATASOURCE_" + lastSettings.panelDataSource.name)
        announcePanelFocus()
        // 「更多」面板按最新的最近任务重排（菜单本身不使用最近任务）。
        refreshPanelRecents()
        if (!gate.isGestureEnvironmentAllowed()) {
            overlayHost.removeOverlay()
            return
        }
        val view = overlay ?: return
        endMenuGesture()
        // 原生已成功显示过：只走原生通道，不再使用自绘兜底（避免还原生/自绘来回切换）。
        val nativeConfirmed = sidebar.isNativeConfirmed()
        debug("SYSTEM_MORE_PANEL_NATIVE_CONFIRMED_" + nativeConfirmed)
        // 从未成功过原生时才接受冷却期内的自绘兜底；一旦原生确认可用直接忽略旧冷却。
        if (MorePanelFallbackPolicy.canUseStickyBuiltIn(nativeConfirmed, morePanelFallback.preferBuiltIn(SystemClock.uptimeMillis()))) {
            debug("SYSTEM_MORE_PANEL_BUILTIN_STICKY")
            view.retainBackdropForPanel()
            view.visibility = android.view.View.VISIBLE
            showBuiltInMorePanel(view)
            return
        }
        sidebar.open(
                beforeOpen = {
                    val ready =
                        overlay === view && lastSettings.enabled && gate.isGestureEnvironmentAllowed()
                    debug("SYSTEM_MORE_PANEL_BEFORE_OPEN_" + ready)
                    if (ready) {
                        view.retainBackdropForPanel()
                        // 面板是系统独立窗口，必须把屏幕让给它：摘掉模块自己的触摸层，
                        // 否则面板与工具的首次点击会被 [CornerTouchRegionView] 截获。
                        applyBackdropPassThrough(view)
                        true
                    } else {
                        false
                    }
                },
                onResult = { result ->
                    debug("SYSTEM_MORE_PANEL_RESULT_" + result.name)
                    if (result == ColorOsSidebarClient.Outcome.Shown) {
                        morePanelFallback.onNativeShown()
                    } else if (result == ColorOsSidebarClient.Outcome.Fallback) {
                        morePanelFallback.onFallbackToBuiltIn(SystemClock.uptimeMillis())
                    }
                    if (overlay === view) {
                        val canFallBack = if (result != ColorOsSidebarClient.Outcome.Fallback) {
                            false
                        } else {
                            // 原生已确认可用后即使回调异常也不再显示自绘兜底。
                            !sidebar.isNativeConfirmed() &&
                                lastSettings.enabled &&
                                gate.isGestureEnvironmentAllowed() &&
                                context.getSystemService(android.os.UserManager::class.java)?.isUserForeground == true
                        }
                        if (canFallBack) {
                            view.visibility = android.view.View.VISIBLE
                            showBuiltInMorePanel(view)
                        } else if (result != ColorOsSidebarClient.Outcome.Shown) {
                            overlayHost.removeOverlay()
                        }
                    }
                },
                onExitStarted = { if (overlay === view) view.beginBackdropExit() },
                onHideBackdrop = { hidden ->
                    when {
                        overlay === view -> view.hideBackdropAfterFrame(hidden)
                        else -> hidden()
                    }
                },
                onClosed = { if (overlay === view) overlayHost.removeOverlay() },
            )
    }

    private fun showBuiltInMorePanel(view: CornerRadialOverlayView) {
        val params = overlayWindow.createPanelParams(overlayHost.overlayWindowType)
        touchRegion.detach()
        // 面板模式不参与模糊渐变：先停掉，再把当前参数换成面板那一份。
        overlayHost.stopBlur()
        try {
            overlayHost.useWindowParams(view, params)
            view.showBuiltInMorePanel()
            view.requestFocus()
            debug("SYSTEM_BUILTIN_PANEL_SHOWN_f" + params.flags)
        } catch (caught: RuntimeException) {
            logger(Log.WARN, "SYSTEM_OVERLAY_FOCUS_FAILED", caught)
            overlayHost.removeOverlay()
        }
    }

    /**
     * 面板打开期间让出屏幕。
     *
     * 「更多」面板是系统的独立窗口，模块这层必须彻底退到它后面：
     * - 主窗口在面板模式下不画遮罩（见 [CornerRadialOverlayView] 的 backdropOnlyState），
     *   否则会把面板整体压暗；
     * - 摘掉 [CornerTouchRegionView]：它覆盖屏幕下半部分且可触摸，保留会丢弃
     *   面板与工具的点击（现象：面板无法点击）。
     */
    private fun applyBackdropPassThrough(view: CornerRadialOverlayView) {
        // 面板接管背景：停掉模糊渐变，参数整体换成不带模糊的那一份。
        overlayHost.stopBlur()
        try {
            // 不带模糊重建参数：「更多」面板自己负责背景，这一层退成完全透明。
            val params = overlayWindow.createOverlayParams(overlayHost.overlayWindowType)
            overlayHost.useWindowParams(view, params)
            touchRegion.detach()
            debug("SYSTEM_BACKDROP_PASS_THROUGH_OK")
        } catch (caught: RuntimeException) {
            logger(Log.WARN, "SYSTEM_BACKDROP_PASS_THROUGH_FAILED", caught)
        }
    }

    /**
     * 「更多」面板动作能否执行的原因；返回 null 表示前置条件全部满足。
     *
     * [requireNoOverlay] 供桌面返回手势与桌面手势使用：桌面路径命中当帧先确认屏幕上没有
     * 菜单/背景层，避免执行到真正开面板时才发现被拦下（桌面手势被拦下时不抢流）。
     */
    internal fun morePanelBlockReason(requireNoOverlay: Boolean): String? =
        FreeformPanelGate.triggerBlock(
            moduleEnabled = lastSettings.enabled,
            requireNoOverlay = requireNoOverlay,
            overlayPresent = overlay != null,
            panelBusy = sidebar.isPending || sidebar.isPanelActive(),
            environmentBlock = {
                gate.gestureEnvironmentBlockReason()?.let { FreeformPanelBlock.Environment(it) }
            },
        )?.reasonCode

    /**
     * 返回手势下拉（应用内与桌面）打开「更多」面板。
     *
     * 与菜单上的「更多」走同一条宿主链路（原生面板、模块背景层、内建面板兜底），
     * 但不要求底角手势的菜单先存在：屏幕上没有背景层时，由
     * [ColorOsFreeformOverlayHost.ensurePanelBackdrop] 建一个只负责背景与让位的空窗口。
     * 不借用 [ColorOsFreeformOverlayHost.showOverlay]：它面向菜单呼出，会带出目录、
     * 入场动画与菜单超时。
     */
    internal fun openMorePanelFromGesture(
        sideLeft: Boolean,
        x: Float,
        y: Float,
        requireNoOverlay: Boolean = false,
    ) {
        val block =
            FreeformPanelGate.openBlock(
                moduleEnabled = lastSettings.enabled,
                requireNoOverlay = requireNoOverlay,
                overlayPresent = overlay != null,
                panelBusy = sidebar.isPending || sidebar.isPanelActive(),
                environmentBlock = {
                    gate.gestureEnvironmentBlockReason()?.let { FreeformPanelBlock.Environment(it) }
                },
            )
        when (block) {
            FreeformPanelBlock.ModuleOff -> debug("SYSTEM_PREDICTIVE_BACK_PANEL_BLOCKED_MODULE_OFF")
            FreeformPanelBlock.OverlayPresent ->
                debug("SYSTEM_PREDICTIVE_BACK_PANEL_BLOCKED_OVERLAY_PRESENT")
            FreeformPanelBlock.PanelBusy -> debug("SYSTEM_MORE_PANEL_BUSY")
            is FreeformPanelBlock.Environment ->
                debug("SYSTEM_PREDICTIVE_BACK_PANEL_ENV_BLOCKED_" + block.reason)
            null -> Unit
        }
        if (block != null) return
        debug("SYSTEM_PREDICTIVE_BACK_PANEL_OPEN_L" + sideLeft)
        if (overlay == null) {
            overlayHost.ensurePanelBackdrop(if (sideLeft) CornerSide.Left else CornerSide.Right, x, y)
        }
        val view = overlay ?: return
        view.retainBackdropForPanel()
        openMorePanelRequested()
    }


    /** 设置变更时清掉回退冷却：切到系统原生后应立刻按新来源尝试，不残留旧回退。 */
    internal fun resetFallback() {
        morePanelFallback.reset()
    }

    /** 触发通道的前置校验（返回手势下拉、桌面返回手势与桌面手势）。 */
    internal fun blockReason(requireNoOverlay: Boolean): String? = morePanelBlockReason(requireNoOverlay)

    private companion object {
        /** 浮层最小可见时长：短于该值的「呼出即收起」会造成一次画面闪烁。 */


        /** 最近任务校验的最小间隔。 */
        const val RECENTS_CHECK_INTERVAL_MS = 2_000L
        /** 推给侧边栏的最近任务条数。 */
        const val RECENT_TASKS_LIMIT = 16
    }
}
