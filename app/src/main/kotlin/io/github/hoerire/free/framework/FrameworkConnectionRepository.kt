package io.github.hoerire.free.framework

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.util.Log
import io.github.libxposed.service.HookedTarget
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.RadialShimmer
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.config.OutsideTapCloseMode
import io.github.hoerire.free.config.PredictiveBackMode
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.config.PinnedTargetCodec
import io.github.hoerire.free.config.RadialGroup
import io.github.hoerire.free.config.RadialGroupSide
import io.github.hoerire.free.config.SettingsBridge
import io.github.hoerire.free.config.ZoomScenario
import java.util.IdentityHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Service 102 的进程级所有者；所有同步 Binder 调用都串行限制在单一后台线程。 */
internal class FrameworkConnectionRepository(private val context: Context) {
    private val started = AtomicBoolean(false)
    private val worker = Executors.newSingleThreadExecutor { task -> Thread(task, WORKER_THREAD_NAME) }
    private val liveServices = IdentityHashMap<XposedService, Unit>()
    private val diedBeforeBind = IdentityHashMap<XposedService, Unit>()
    private val pendingServices = IdentityHashMap<XposedService, Unit>()
    private val unavailableServices = IdentityHashMap<XposedService, FrameworkConnectionState>()
    private var activeConnection: ActiveConnection? = null

    private val mutableState = MutableStateFlow(FrameworkConnectionState())
    val state: StateFlow<FrameworkConnectionState> = mutableState.asStateFlow()

    private val serviceListener =
        object : XposedServiceHelper.OnServiceListener {
            override fun onServiceBind(service: XposedService) {
                worker.execute { handleServiceBind(service) }
            }

            override fun onServiceDied(service: XposedService) {
                worker.execute { handleServiceDied(service) }
            }
        }

    fun start() {
        check(started.compareAndSet(false, true)) { "Xposed Service listener is already registered" }
        XposedServiceHelper.registerListener(serviceListener)
    }

    fun setModuleEnabled(enabled: Boolean) =
        updateSettings { it.copy(enabled = enabled) }

    fun setCornerSides(leftEnabled: Boolean, rightEnabled: Boolean) =
        updateSettings {
            val bothDisabled = !leftEnabled && !rightEnabled
            it.copy(
                leftCornerEnabled = if (bothDisabled) true else leftEnabled,
                rightCornerEnabled = if (bothDisabled) true else rightEnabled,
            )
        }

    fun setCornerTriggerRangeDp(rangeDp: Int) =
        updateSettings {
            it.copy(
                cornerTriggerRangeDp =
                    ModulePreferences.coerceCornerTriggerRangeDp(rangeDp),
            )
        }

    fun setRadialHitRangeDp(rangeDp: Int) =
        updateSettings {
            it.copy(
                radialHitRangeDp =
                    ModulePreferences.coerceRadialHitRangeDp(rangeDp),
            )
        }

    fun setRadialExpandDurationMs(durationMs: Int) =
        updateSettings {
            it.copy(
                radialExpandDurationMs =
                    ModulePreferences.coerceRadialExpandDurationMs(durationMs),
            )
        }

    fun setRadialRetractDurationMs(durationMs: Int) =
        updateSettings {
            it.copy(
                radialRetractDurationMs =
                    ModulePreferences.coerceRadialRetractDurationMs(durationMs),
            )
        }

    fun setBackdropLevel(level: Int) =
        updateSettings {
            it.copy(backdropLevel = ModulePreferences.coerceBackdropLevel(level))
        }

    fun setOutsideTapCloseMode(mode: OutsideTapCloseMode) =
        updateSettings { it.copy(outsideTapCloseMode = mode) }


    fun setHandleSwipeUpToMiniEnabled(enabled: Boolean) =
        updateSettings { it.copy(handleSwipeUpToMiniEnabled = enabled) }

    fun setExternalHandleEnabled(enabled: Boolean) =
        updateSettings { it.copy(externalHandleEnabled = enabled) }

    /** 网速刷新：每秒自己采样并接管状态栏网速的数值来源与刷新频率。 */
    fun setNetSpeedRefresh(enabled: Boolean) =
        updateSettings { it.copy(netSpeedRefresh = enabled) }

    /** 通知图标单色：把应用彩色小图标压成系统当前的通知图标颜色。 */
    fun setNotificationIconStyle(style: io.github.hoerire.free.config.StatusTickerIconMode) =
        updateSettings { it.copy(notificationIconStyle = style) }

    /** 息屏显示：息屏时钟下方通知图标的显示方式（跟随系统 / 单色图标）。 */
    fun setAodIconStyle(style: io.github.hoerire.free.config.StatusTickerIconMode) =
        updateSettings { it.copy(aodIconStyle = style) }

    /** 隐藏解锁：锁屏顶部的锁标识（上锁 / 解锁两种状态）都不显示。 */
    fun setHideLockIcon(enabled: Boolean) =
        updateSettings { it.copy(hideLockIcon = enabled) }

    /** 隐藏状态：锁屏页面下隐藏整条状态栏。 */
    fun setHideKeyguardStatusBar(enabled: Boolean) =
        updateSettings { it.copy(hideKeyguardStatusBar = enabled) }

    /** 隐藏图标：状态栏收起时隐藏这些图标，面板展开后恢复显示。 */
    fun setHiddenStatusIcons(keys: List<String>) =
        updateSettings {
            it.copy(hiddenStatusIcons = keys.map { key -> key.trim() }.distinct())
        }

    fun setPauseInLandscape(enabled: Boolean) =
        updateSettings { it.copy(pauseInLandscape = enabled) }

    fun setPauseInGameMode(enabled: Boolean) =
        updateSettings { it.copy(pauseInGameMode = enabled) }

    /** 屏蔽键盘：输入法弹出时暂停菜单手势。 */
    fun setPauseInKeyboard(enabled: Boolean) =
        updateSettings { it.copy(pauseInKeyboard = enabled) }

    fun setVerboseLogEnabled(enabled: Boolean) =
        updateSettings { it.copy(verboseLogEnabled = enabled) }

    fun setRadialKeepOpen(enabled: Boolean) =
        updateSettings { it.copy(radialKeepOpen = enabled) }

    fun setRadialHideMore(enabled: Boolean) =
        updateSettings { it.copy(radialHideMore = enabled) }

    /** 底角手势总开关：关闭后底角不再呼出菜单。 */
    fun setRadialInteractionEnabled(enabled: Boolean) =
        updateSettings { it.copy(radialInteractionEnabled = enabled) }

    /** 左右拖动：把小窗的左右边向外拉时变全屏。 */
    fun setEdgeDragFullScreen(enabled: Boolean) =
        updateSettings { it.copy(edgeDragFullScreen = enabled) }

    /** 内容拖拽：这些应用补通用拖拽白名单（空名单即关闭）。 */
    fun setDragUnlockPackages(packages: List<String>) =
        updateSettings {
            it.copy(
                dragUnlockPackages = ModulePreferences.decodePackages(packages.joinToString("\n")),
            )
        }

    /** 灵动小窗总开关：关闭后整组小窗改写退出，把这条链路让给系统或其它模块。 */
    fun setZoomInteractionEnabled(enabled: Boolean) =
        updateSettings { it.copy(zoomInteractionEnabled = enabled) }

    /** 流光特效：选中项外沿的动效，与「选中光圈」互相独立。 */
    fun setRadialShimmerEnabled(enabled: Boolean) =
        updateSettings { it.copy(radialShimmerEnabled = enabled) }

    /** 呼吸特效：菜单图标持续轻微起伏。 */
    fun setRadialBreathingEnabled(enabled: Boolean) =
        updateSettings { it.copy(radialBreathingEnabled = enabled) }

    /** 选中流光的参数集合。 */
    fun setRadialShimmer(value: RadialShimmer) =
        updateSettings { it.copy(radialShimmer = value) }

    /** 菜单半径百分比：左右两侧同步缩放。 */
    fun setRadialRadiusPercent(value: Int) =
        updateSettings {
            it.copy(radialRadiusPercent = ModulePreferences.coerceRadialRadiusPercent(value))
        }

    /** 面板过滤：不出现在「更多」面板列表里。 */
    fun setPanelHiddenPackages(packages: List<String>) =
        updateSettings {
            it.copy(
                panelHiddenPackages =
                    ModulePreferences.decodePackages(packages.joinToString("\n")),
            )
        }

    /** 横屏时小窗固定落在哪一侧。 */
    fun setZoomLandscapeSide(side: io.github.hoerire.free.config.LandscapeZoomSide) =
        updateSettings { it.copy(zoomLandscapeSide = side) }

    /** 自动贴边：这些应用回到桌面时自动收成贴边浮标（空名单即关闭）。 */
    fun setAutoDockPackages(packages: List<String>) =
        updateSettings {
            it.copy(
                autoDockPackages = ModulePreferences.decodePackages(packages.joinToString("\n")),
            )
        }

    /** 滚动通知：最新通知在状态栏时钟位置滚动显示，与气泡总闸互不依赖。 */
    fun setStatusScrollEnabled(enabled: Boolean) =
        updateSettings { it.copy(statusScrollEnabled = enabled) }

    fun setStatusScrollRounds(rounds: Int) =
        updateSettings {
            it.copy(statusScrollRounds = ModulePreferences.coerceStatusScrollRounds(rounds))
        }

    fun setStatusScrollSpeed(speed: Int) =
        updateSettings {
            it.copy(statusScrollSpeed = ModulePreferences.coerceStatusScrollSpeed(speed))
        }

    /** 滚动通知的过滤列表：表内应用的通知不进状态栏滚动（键含分身的 `包名#userId`）。 */
    fun setStatusScrollExcluded(keys: List<String>) =
        updateSettings {
            it.copy(
                statusScrollExcluded =
                    ModulePreferences.decodeBubbleKeys(ModulePreferences.encodeBubbleKeys(keys)),
            )
        }

    /**
     * 气泡设置：整页只提交「下一个快照」，具体字段由页面决定。
     *
     * 这样新增气泡开关时不用在仓库里加十几个 setter；写入仍走统一的乐观上屏 + 回执校正。
     */
    fun setBubbleSettings(transform: (ModuleSettingsSnapshot) -> ModuleSettingsSnapshot) =
        updateSettings(transform)

    fun setRadialIconSizeDp(value: Int) =
        updateSettings {
            it.copy(radialIconSizeDp = ModulePreferences.coerceRadialIconSizeDp(value))
        }

    /** 小窗并发上限。 */
    fun setZoomMaxWindowCount(count: Int) =
        updateSettings {
            it.copy(
                zoomMaxWindowCount = ModulePreferences.coerceZoomMaxWindowCount(count),
            )
        }

    fun setZoomAllowAnyApp(enabled: Boolean) =
        updateSettings { it.copy(zoomAllowAnyApp = enabled) }

    // 小窗跳转的细分场景，各自独立存盘、独立判定。
    fun setZoomLaunchNotice(enabled: Boolean) =
        updateSettings { it.copy(zoomLaunchNotice = enabled) }

    fun setZoomLaunchHeadsUp(enabled: Boolean) =
        updateSettings { it.copy(zoomLaunchHeadsUp = enabled) }

    fun setZoomLaunchControlCenter(enabled: Boolean) =
        updateSettings { it.copy(zoomLaunchControlCenter = enabled) }

    fun setZoomLaunchInterApp(enabled: Boolean) =
        updateSettings { it.copy(zoomLaunchInterApp = enabled) }



    fun setZoomLaunchClipboard(enabled: Boolean) =
        updateSettings { it.copy(zoomLaunchClipboard = enabled) }

    /** 窗口超过数量限制时是否自动关闭旧窗口（默认关闭，保持系统收成浮标的行为）。 */
    fun setAutoCloseWindow(enabled: Boolean) =
        updateSettings { it.copy(autoCloseWindow = enabled) }

    /** 最近任务里隐藏小窗：开启后小窗任务不再出现在最近任务卡片里。 */
    fun setHideZoomInRecents(enabled: Boolean) =
        updateSettings { it.copy(hideZoomInRecents = enabled) }

    /** 长按迷你窗静音/恢复。 */
    fun setLongPressMute(enabled: Boolean) =
        updateSettings { it.copy(longPressMuteEnabled = enabled) }

    /** 返回手势·侧滑：边缘内滑后上滑切小窗、下拉打开更多。 */
    fun setPredictiveBackEnabled(enabled: Boolean) =
        updateSettings { it.copy(predictiveBackEnabled = enabled) }

    /** 侧滑手势：上滑切窗+下滑更多 / 上滑更多+下滑切窗 / 关闭。 */
    fun setPredictiveBackMode(mode: PredictiveBackMode) =
        updateSettings { it.copy(predictiveBackMode = mode) }

    /** 侧滑方向提示：返回箭头随上滑/下拉倾斜。 */
    fun setPredictiveBackTilt(enabled: Boolean) =
        updateSettings { it.copy(predictiveBackTilt = enabled) }

    /** 上下滑动：桌面下上滑再下滑打开「更多」面板。 */
    fun setDesktopSwipePanel(enabled: Boolean) =
        updateSettings { it.copy(desktopSwipePanel = enabled) }

    /** 侧滑的触发距离（dp）：内滑后上滑或下拉超过该距离才接管。 */
    fun setPredictiveBackSwipeDistanceDp(dp: Int) =
        updateSettings {
            it.copy(
                predictiveBackSwipeDistanceDp =
                    ModulePreferences.coercePredictiveBackSwipeDistanceDp(dp),
            )
        }


    fun setFloatHandleMaxCount(count: Int) =
        updateSettings {
            it.copy(floatHandleMaxCount = ModulePreferences.coerceFloatHandleMaxCount(count))
        }
    fun setFloatKeepAlive(enabled: Boolean) =
        updateSettings { it.copy(floatKeepAlive = enabled) }

    /** 贴边白条：浮标收起时显示为白色竖条；只换外观，展开与打开仍走系统逻辑。 */
    fun setFloatHandleWhiteBar(enabled: Boolean) =
        updateSettings { it.copy(floatHandleWhiteBar = enabled) }

    /** 贴边白条的透明程度（0–100，100 完全透明）；只在白条样式下生效。 */
    fun setFloatHandleWhiteBarAlpha(transparency: Int) =
        updateSettings {
            it.copy(
                floatHandleWhiteBarAlpha =
                    ModulePreferences.coerceFloatHandleWhiteBarAlpha(transparency),
            )
        }


    fun setBlacklistPackages(packages: List<String>) =
        updateSettings { it.copy(blacklistPackages = ModulePreferences.decodePackages(ModulePreferences.encodePackages(packages))) }

    /** 按场景排除：该场景下这些应用保持系统原有启动方式。 */
    fun setZoomSceneExcluded(scenario: ZoomScenario, packages: List<String>) =
        updateSettings { settings ->
            val next = settings.zoomSceneExcluded.toMutableMap()
            val cleaned = ModulePreferences.decodePackages(packages.joinToString("\n"))
            if (cleaned.isEmpty()) next.remove(scenario) else next[scenario] = cleaned
            settings.copy(zoomSceneExcluded = next)
        }

    /** 「禁用浮窗」列表；与排除列表各存各的键，互不影响。 */
    fun setZoomExcludedPackages(packages: List<String>) =
        updateSettings {
            it.copy(zoomExcludedPackages = ModulePreferences.decodePackages(ModulePreferences.encodePackages(packages)))
        }

    /**
     * 某一组菜单固定项。
     *
     * 同一项不允许同时出现在两组：写入前按另一组过滤一次，界面上的拦截之外再兜一层。
     */
    fun setPinnedTargets(group: RadialGroup, components: List<PinnedTarget>) =
        updateSettings { settings ->
            val other = settings.pinsFor(group.opposite).toSet()
            val cleaned = PinnedTargetCodec.normalize(components.filterNot { it in other })
            when (group) {
                RadialGroup.Primary -> settings.copy(pinsSaved = true, pinnedTargets = cleaned)
                RadialGroup.Alternate -> settings.copy(alternatePinnedTargets = cleaned)
            }
        }

    /** 第二组生效位置：不启用 / 左侧 / 右侧。 */
    fun setSecondaryGroupSide(side: RadialGroupSide) =
        updateSettings { it.copy(secondaryGroupSide = side) }

    fun requestMissingScopes() {
        worker.execute {
            val connection = activeConnection ?: return@execute
            val current = mutableState.value
            if (!current.canRequestScope) return@execute
            val requested = current.missingScopes.toList()
            val requesting = current.copy(isRequestingScope = true, issue = null)
            activeConnection = connection.copy(confirmedState = requesting)
            mutableState.value = requesting
            try {
                connection.service.requestScope(
                    requested,
                    object : XposedService.OnScopeEventListener {
                        override fun onScopeRequestApproved(approved: List<String>) {
                            worker.execute { refreshAfterScopeRequest(connection) }
                        }

                        override fun onScopeRequestFailed(message: String) {
                            worker.execute { finishScopeRequestWithError(connection) }
                        }
                    },
                )
            } catch (exception: XposedService.ServiceException) {
                finishScopeRequestWithError(connection)
            } catch (exception: UnsupportedOperationException) {
                finishScopeRequestWithError(connection)
            } catch (exception: SecurityException) {
                finishScopeRequestWithError(connection)
            } catch (exception: RuntimeException) {
                finishScopeRequestWithError(connection)
            }
        }
    }

    private fun updateSettings(transform: (ModuleSettingsSnapshot) -> ModuleSettingsSnapshot) {
        worker.execute {
            val connection = activeConnection ?: return@execute
            val previous = mutableState.value
            val next = transform(previous.settings)
            if (!previous.canChangeSettings && !opensDiagnosticMode(previous, next)) {
                return@execute
            }
            if (next == previous.settings) return@execute
            mutableState.value = previous.copy(isUpdating = true, issue = null)
            val committed = commitSettings(connection.preferences, next)
            if (activeConnection?.service !== connection.service) return@execute
            if (committed) {
                val confirmed = previous.copy(settings = next, isUpdating = false, issue = null)
                activeConnection = connection.copy(confirmedState = confirmed)
                mutableState.value = confirmed
                // 任何设置变更都推送一次：跨进程 SharedPreferences 的变更监听不可靠，
                // 只推固定项会让"诊断模式""自动收窗"这类开关停留在旧快照里。
                notifySettingsChanged(next)
            } else {
                isolateFailedConnection(connection, previous)
            }
        }
    }

    /**
     * 唯一一条不依赖「已连接」的写入：打开诊断模式本身。
     *
     * 否则模块更新后进程还没重启，连这个开关都写不进去，
     * 「更新后可直接改配置」就永远打不开。这里只放行「关 → 开」这一次；
     * 打开之后其余设置走 [FrameworkConnectionState.canChangeSettings] 的放宽规则，
     * 关闭时因为此前诊断模式已开，普通门禁本身就放行。
     */
    private fun opensDiagnosticMode(
        previous: FrameworkConnectionState,
        next: ModuleSettingsSnapshot,
    ): Boolean =
        next.verboseLogEnabled &&
            !previous.settings.verboseLogEnabled &&
            previous.serviceAvailable &&
            previous.missingScopes.isEmpty() &&
            !previous.isUpdating &&
            !previous.isRequestingScope

    /**
     * 把整份设置推给各作用域进程。
     *
     * 模块应用写入框架远程偏好后广播完整快照，各作用域进程据此更新内存配置。
     * 广播携带发起者身份，接收方校验 UID；缺少完整载荷时可重读远程偏好。
     */
    private fun notifySettingsChanged(settings: ModuleSettingsSnapshot) {
        val options =
            android.app.BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle()
        // 沿用统一配置广播动作；完整快照为主载荷，固定项与开关字段供旧格式接收路径使用。
        val extras = android.os.Bundle()
        SettingsBridge.putMap(extras, SettingsBridge.encode(settings))
        extras.putString(
            ModulePreferences.EXTRA_PINNED_TARGETS,
            PinnedTargetCodec.encodeList(settings.pinnedTargets),
        )
        extras.putBoolean(ModulePreferences.EXTRA_PINS_SAVED, settings.pinsSaved)
        extras.putBoolean(ModulePreferences.EXTRA_MODULE_ENABLED, settings.enabled)
        listOf(
            "android",
            "com.android.launcher",
            "com.android.systemui",
            "com.coloros.smartsidebar",
        ).forEach { target ->
            val intent =
                Intent(ModulePreferences.ACTION_PINNED_TARGETS_CHANGED).apply {
                    setPackage(target)
                    putExtras(extras)
                }
            try {
                context.sendBroadcast(intent, null, options)
            } catch (_: RuntimeException) {
                // 目标进程未运行时忽略：它启动后会主动索取当前设置。
            }
        }
    }

    private fun handleServiceBind(service: XposedService) {
        if (diedBeforeBind.remove(service) != null) return
        if (liveServices.put(service, Unit) != null) return
        pendingServices[service] = Unit
        reconcileServices()
    }

    private fun handleServiceDied(service: XposedService) {
        if (liveServices.remove(service) == null) {
            diedBeforeBind[service] = Unit
            return
        }
        pendingServices.remove(service)
        unavailableServices.remove(service)
        if (activeConnection?.service === service) activeConnection = null
        reconcileServices()
    }

    private fun reconcileServices() {
        if (liveServices.size > 1) {
            mutableState.value = multipleServicesState()
            return
        }
        val service = liveServices.keys.firstOrNull()
        if (service == null) {
            activeConnection = null
            mutableState.value = FrameworkConnectionState()
            return
        }
        activeConnection?.takeIf { it.service === service }?.let { connection ->
            mutableState.value = connection.confirmedState
            return
        }
        unavailableServices[service]?.let { state ->
            mutableState.value = state
            return
        }
        if (pendingServices.remove(service) != null) {
            activateService(service)
            return
        }
        mutableState.value =
            FrameworkConnectionState(
                status = FrameworkConnectionStatus.Error,
                issue = FrameworkConnectionIssue.ConnectionFailed,
            )
    }

    private fun activateService(service: XposedService) {
        val result = probeService(service)
        if (result.connection != null) {
            unavailableServices.remove(service)
            activeConnection = result.connection
        } else {
            activeConnection = null
            unavailableServices[service] = result.state
        }
        mutableState.value = result.state
    }

    private fun probeService(service: XposedService): ProbeResult {
        var frameworkName: String? = null
        var frameworkVersion: String? = null
        var apiVersion: Int? = null
        return try {
            apiVersion = service.apiVersion
            frameworkName = service.frameworkName.normalizedMetadata()
            frameworkVersion = service.frameworkVersion.normalizedMetadata()
            val properties = service.frameworkProperties
            when {
                apiVersion < XposedService.API_102 ->
                    ProbeResult.failure(frameworkName, frameworkVersion, apiVersion, FrameworkConnectionIssue.ServiceApiTooOld)
                properties and XposedService.PROP_CAP_REMOTE == 0L ->
                    ProbeResult.failure(frameworkName, frameworkVersion, apiVersion, FrameworkConnectionIssue.RemoteCapabilityMissing)
                properties and XposedService.PROP_CAP_SYSTEM == 0L ->
                    ProbeResult.failure(frameworkName, frameworkVersion, apiVersion, FrameworkConnectionIssue.SystemCapabilityMissing)
                else -> {
                    val preferences = service.getRemotePreferences(ModulePreferences.GROUP)
                    val settings = readOrRepairSettings(preferences) ?: return ProbeResult.error(
                        frameworkName,
                        frameworkVersion,
                        apiVersion,
                        FrameworkConnectionIssue.WriteFailed,
                    )
                    val scopes = service.scope.filterTo(linkedSetOf()) { it in FrameworkConnectionState.REQUIRED_SCOPES }
                    // 以 system_server 为准：只有它加载了当前版本模块，核心功能才算生效。
                    // 仅绑定 Service、或只更新了桌面/SystemUI 时都不算已连接。
                    val runningTargets = service.runningTargets
                    val snapshots =
                        runningTargets.map { target ->
                            RunningTarget(
                                uid = target.uid,
                                upToDate = target.state == HookedTarget.State.UP_TO_DATE,
                            )
                        }
                    val upToDateCount = snapshots.count { it.upToDate }
                    val systemServerActive = FrameworkConnectionPolicy.isModuleActive(snapshots)
                    Log.i(
                        TAG,
                        "FRAMEWORK_TARGETS_n" + runningTargets.size +
                            "_up" + upToDateCount +
                            "_sys" + (if (systemServerActive) 1 else 0) +
                            "_targets" +
                            runningTargets.joinToString(",") { it.processName + "#" + it.uid + ":" + it.state.name },
                    )
                    ProbeResult.ready(
                        service,
                        preferences,
                        frameworkName,
                        frameworkVersion,
                        apiVersion,
                        settings,
                        scopes,
                        moduleRunning = systemServerActive,
                    )
                }
            }
        } catch (exception: XposedService.ServiceException) {
            ProbeResult.error(frameworkName, frameworkVersion, apiVersion)
        } catch (exception: UnsupportedOperationException) {
            ProbeResult.failure(frameworkName, frameworkVersion, apiVersion, FrameworkConnectionIssue.RemoteCapabilityMissing)
        } catch (exception: SecurityException) {
            ProbeResult.error(frameworkName, frameworkVersion, apiVersion)
        } catch (exception: RuntimeException) {
            ProbeResult.error(frameworkName, frameworkVersion, apiVersion)
        }
    }

    private fun readOrRepairSettings(preferences: SharedPreferences): ModuleSettingsSnapshot? =
        try {
            ModuleSettingsSnapshot.readFrom(preferences)
        } catch (exception: ClassCastException) {
            ModuleSettingsSnapshot().takeIf { defaults -> commitSettings(preferences, defaults) }
        }

    // KTX edit 返回 Unit；这里必须将远端 commit 的失败结果传回 UI。
    @SuppressLint("UseKtx")
    private fun commitSettings(preferences: SharedPreferences, settings: ModuleSettingsSnapshot): Boolean =
        try {
            settings.writeTo(preferences.edit()).commit()
        } catch (exception: XposedService.ServiceException) {
            false
        } catch (exception: UnsupportedOperationException) {
            false
        } catch (exception: SecurityException) {
            false
        } catch (exception: RuntimeException) {
            false
        }

    private fun isolateFailedConnection(connection: ActiveConnection, previous: FrameworkConnectionState) {
        activeConnection = null
        val failed =
            previous.copy(
                status = FrameworkConnectionStatus.Error,
                isUpdating = false,
                isRequestingScope = false,
                issue = FrameworkConnectionIssue.WriteFailed,
            )
        unavailableServices[connection.service] = failed
        mutableState.value = failed
    }

    private fun refreshAfterScopeRequest(connection: ActiveConnection) {
        if (activeConnection?.service !== connection.service) return
        pendingServices[connection.service] = Unit
        activeConnection = null
        reconcileServices()
    }

    private fun finishScopeRequestWithError(connection: ActiveConnection) {
        if (activeConnection?.service !== connection.service) return
        val failed =
            connection.confirmedState.copy(
                isRequestingScope = false,
                issue = FrameworkConnectionIssue.ScopeRequestFailed,
            )
        activeConnection = connection.copy(confirmedState = failed)
        mutableState.value = if (liveServices.size > 1) multipleServicesState() else failed
    }

    private fun multipleServicesState() =
        FrameworkConnectionState(
            status = FrameworkConnectionStatus.Incompatible,
            issue = FrameworkConnectionIssue.MultipleServices,
        )

    private fun String.normalizedMetadata(): String? = trim().take(MAX_METADATA_LENGTH).ifEmpty { null }

    private data class ActiveConnection(
        val service: XposedService,
        val preferences: SharedPreferences,
        val confirmedState: FrameworkConnectionState,
    )

    private data class ProbeResult(val connection: ActiveConnection?, val state: FrameworkConnectionState) {
        companion object {
            fun ready(
                service: XposedService,
                preferences: SharedPreferences,
                frameworkName: String?,
                frameworkVersion: String?,
                apiVersion: Int,
                settings: ModuleSettingsSnapshot,
                scopes: Set<String>,
                moduleRunning: Boolean,
            ): ProbeResult {
                val state =
                    FrameworkConnectionState(
                        status =
                            if (moduleRunning) {
                                FrameworkConnectionStatus.Connected
                            } else {
                                FrameworkConnectionStatus.Waiting
                            },
                        serviceAvailable = true,
                        frameworkName = frameworkName,
                        frameworkVersion = frameworkVersion,
                        apiVersion = apiVersion,
                        settings = settings,
                        grantedScopes = scopes,
                    )
                return ProbeResult(ActiveConnection(service, preferences, state), state)
            }

            fun failure(name: String?, version: String?, api: Int?, issue: FrameworkConnectionIssue) =
                ProbeResult(
                    null,
                    FrameworkConnectionState(
                        status = FrameworkConnectionStatus.Incompatible,
                        frameworkName = name,
                        frameworkVersion = version,
                        apiVersion = api,
                        issue = issue,
                    ),
                )

            fun error(
                name: String?,
                version: String?,
                api: Int?,
                issue: FrameworkConnectionIssue = FrameworkConnectionIssue.ConnectionFailed,
            ) =
                ProbeResult(
                    null,
                    FrameworkConnectionState(
                        status = FrameworkConnectionStatus.Error,
                        frameworkName = name,
                        frameworkVersion = version,
                        apiVersion = api,
                        issue = issue,
                    ),
                )
        }
    }

    private companion object {
        const val TAG = "Free"
        const val WORKER_THREAD_NAME = "Free-Service"
        const val MAX_METADATA_LENGTH = 80
    }
}
