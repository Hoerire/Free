package io.github.hoerire.free.framework

import android.content.Context
import io.github.hoerire.free.config.LandscapeZoomSide
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.config.OutsideTapCloseMode
import io.github.hoerire.free.config.PanelDataSource
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.config.PredictiveBackMode
import io.github.hoerire.free.config.RadialGroup
import io.github.hoerire.free.config.RadialGroupSide
import io.github.hoerire.free.config.RadialShimmer
import io.github.hoerire.free.config.StatusTickerIconMode
import io.github.hoerire.free.config.ZoomScenario
import io.github.hoerire.free.log.LogPolicy
import io.github.hoerire.free.log.ModuleLogStore
import io.github.hoerire.free.log.VerboseLog
import io.github.hoerire.free.logic.FrameworkConnectionPushTargets
import io.github.hoerire.free.logic.FrameworkConnectionSettingsMerge
import io.github.hoerire.free.logic.FrameworkConnectionWriteGate
import io.github.hoerire.free.platform.coloros.ColorOsPlatform
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val QUEUE_THREAD_NAME = "Free-Service"

/**
 * 设置应用与框架服务之间的连接入口：保存设置快照、维护设置版本号、把设置推送给各宿主进程，
 * 并处理诊断模式开关的写入放行。
 *
 * 本类只保留入口与编排，各步职责分开：
 * - 写入门禁、内容合并与版本号比较、推送目标的选取是纯判断，见 logic/ 下的 FrameworkConnectionWriteGate、
 *   FrameworkConnectionSettingsMerge、FrameworkConnectionPushTargets；
 * - 服务的登记、探测与连接句柄由 [FrameworkConnectionServiceRegistry] 维护，框架服务调用在
 *   [FrameworkConnectionServiceProber]，远程偏好读写见 [FrameworkConnectionRemotePreferences]；
 * - 快照广播由 [FrameworkConnectionSnapshotPusher] 发送。
 *
 * 两条约束决定了这里的写法：
 * - 所有对框架的调用都排进同一条后台线程，状态发布因此天然有序；
 * - 每次迁移先算好下一份快照再一次性发布，界面看不到中间态。
 */
internal class FrameworkConnectionRepository(private val appContext: Context) {
    private val registered = AtomicBoolean(false)
    private val binderQueue =
        Executors.newSingleThreadExecutor { job -> Thread(job, QUEUE_THREAD_NAME) }

    private val published =
        MutableStateFlow(
            FrameworkConnectionState(systemSupported = ColorOsPlatform.isColorOs),
        )
    val state: StateFlow<FrameworkConnectionState> = published.asStateFlow()

    private val registry =
        FrameworkConnectionServiceRegistry<XposedService>(
            probe = FrameworkConnectionServiceProber::probe,
            systemSupported = { ColorOsPlatform.isColorOs },
            publish = ::publish,
        )

    private val snapshotPusher =
        FrameworkConnectionSnapshotPusher(appContext) { snapshotTargets() }

    private val serviceEvents = object : XposedServiceHelper.OnServiceListener {
        override fun onServiceBind(service: XposedService) = post { registry.takeOver(service) }

        override fun onServiceDied(service: XposedService) = post { registry.release(service) }
    }

    fun start() {
        check(registered.compareAndSet(false, true)) {
            "Xposed Service listener is already registered"
        }
        XposedServiceHelper.registerListener(serviceEvents)
    }

    private fun post(action: () -> Unit) {
        binderQueue.execute { action() }
    }

    // ---------------------------------------------------------------- 设置写入

    /**
     * 所有设置项共用的写入口：只给出一份「改哪些字段」，
     * 门禁、落盘与回执校正统一交给 [updateSettings]。
     */
    private fun revise(change: ModuleSettingsSnapshot.() -> ModuleSettingsSnapshot) =
        updateSettings(change)

    fun setModuleEnabled(enabled: Boolean) = revise { copy(enabled = enabled) }

    fun setCornerSides(leftEnabled: Boolean, rightEnabled: Boolean) = revise {
        FrameworkConnectionSettingsMerge.cornerSides(this, leftEnabled, rightEnabled)
    }

    fun setCornerTriggerRangeDp(rangeDp: Int) = revise {
        copy(cornerTriggerRangeDp = ModulePreferences.coerceCornerTriggerRangeDp(rangeDp))
    }

    fun setRadialHitRangeDp(rangeDp: Int) = revise {
        copy(radialHitRangeDp = ModulePreferences.coerceRadialHitRangeDp(rangeDp))
    }

    fun setRadialExpandDurationMs(durationMs: Int) = revise {
        copy(radialExpandDurationMs = ModulePreferences.coerceRadialExpandDurationMs(durationMs))
    }

    fun setRadialRetractDurationMs(durationMs: Int) = revise {
        copy(radialRetractDurationMs = ModulePreferences.coerceRadialRetractDurationMs(durationMs))
    }

    fun setBackdropLevel(level: Int) = revise {
        copy(backdropLevel = ModulePreferences.coerceBackdropLevel(level))
    }

    fun setOutsideTapCloseMode(mode: OutsideTapCloseMode) =
        revise { copy(outsideTapCloseMode = mode) }

    fun setHandleSwipeUpToMiniEnabled(enabled: Boolean) =
        revise { copy(handleSwipeUpToMiniEnabled = enabled) }

    fun setExternalHandleEnabled(enabled: Boolean) =
        revise { copy(externalHandleEnabled = enabled) }

    /** 网速刷新：每秒自行采样，接管状态栏网速的数值来源与刷新频率。 */
    fun setNetSpeedRefresh(enabled: Boolean) = revise { copy(netSpeedRefresh = enabled) }

    /** 通知图标单色：把彩色小图标压成系统当前的通知图标颜色。 */
    fun setNotificationIconStyle(style: StatusTickerIconMode) =
        revise { copy(notificationIconStyle = style) }

    /** 息屏显示：息屏时钟下方通知图标的显示方式（跟随系统 / 单色图标）。 */
    fun setAodIconStyle(style: StatusTickerIconMode) = revise { copy(aodIconStyle = style) }

    /** 锁定标识：锁屏顶部的锁标识（上锁 / 解锁两种状态）都不显示。 */
    fun setHideLockIcon(enabled: Boolean) = revise { copy(hideLockIcon = enabled) }

    /** 隐藏状态：锁屏页面下隐藏整条状态栏。 */
    fun setHideKeyguardStatusBar(enabled: Boolean) =
        revise { copy(hideKeyguardStatusBar = enabled) }

    /** 隐藏图标：状态栏收起时隐藏这些图标，面板展开后恢复显示。 */
    fun setHiddenStatusIcons(keys: List<String>) = revise {
        FrameworkConnectionSettingsMerge.hiddenStatusIcons(this, keys)
    }

    fun setPauseInLandscape(enabled: Boolean) = revise { copy(pauseInLandscape = enabled) }

    fun setPauseInGameMode(enabled: Boolean) = revise { copy(pauseInGameMode = enabled) }

    /** 屏蔽键盘：输入法弹出时暂停菜单手势。 */
    fun setPauseInKeyboard(enabled: Boolean) = revise { copy(pauseInKeyboard = enabled) }

    fun setVerboseLogEnabled(enabled: Boolean) = revise { copy(verboseLogEnabled = enabled) }

    fun setRadialKeepOpen(enabled: Boolean) = revise { copy(radialKeepOpen = enabled) }

    fun setRadialHideMore(enabled: Boolean) = revise { copy(radialHideMore = enabled) }

    /** 底角手势总开关：关闭后底角不再呼出菜单。 */
    fun setRadialInteractionEnabled(enabled: Boolean) =
        revise { copy(radialInteractionEnabled = enabled) }

    /** 左右拖动：把小窗的左右边向外拉时变全屏。 */
    fun setEdgeDragFullScreen(enabled: Boolean) = revise { copy(edgeDragFullScreen = enabled) }

    /** 内容拖拽：给这些应用补通用拖拽白名单（空名单即关闭）。 */
    fun setDragUnlockPackages(packages: List<String>) = revise {
        copy(dragUnlockPackages = FrameworkConnectionSettingsMerge.decodePackageList(packages))
    }

    /** 灵动小窗总开关：关闭后整组小窗改写退出，把这条链路让给系统或其它模块。 */
    fun setZoomInteractionEnabled(enabled: Boolean) =
        revise { copy(zoomInteractionEnabled = enabled) }

    /** 流光特效：选中项外沿的动效，与「选中光圈」互相独立。 */
    fun setRadialShimmerEnabled(enabled: Boolean) =
        revise { copy(radialShimmerEnabled = enabled) }

    /** 选中流光的参数集合。 */
    fun setRadialShimmer(value: RadialShimmer) = revise { copy(radialShimmer = value) }

    /** 菜单半径百分比：左右两侧同步缩放。 */
    fun setRadialRadiusPercent(value: Int) = revise {
        copy(radialRadiusPercent = ModulePreferences.coerceRadialRadiusPercent(value))
    }

    /** 面板过滤：不出现在「更多」面板列表里。 */
    fun setPanelHiddenPackages(packages: List<String>) = revise {
        copy(panelHiddenPackages = FrameworkConnectionSettingsMerge.decodePackageList(packages))
    }

    /** 「更多」面板的数据来源：系统原生 / 模块数据（默认模块数据）。 */
    fun setPanelDataSource(source: PanelDataSource) = revise {
        copy(panelDataSource = source)
    }

    /** 桌面手势：桌面下快速上滑再折返下滑打开「更多」面板。 */
    fun setDesktopSwipePanel(enabled: Boolean) = revise {
        copy(desktopSwipePanel = enabled)
    }

    /** 横屏时小窗固定落在哪一侧。 */
    fun setZoomLandscapeSide(side: LandscapeZoomSide) = revise { copy(zoomLandscapeSide = side) }

    /** 自动贴边：这些应用回到桌面时自动收成贴边浮标（空名单即关闭）。 */
    fun setAutoDockPackages(packages: List<String>) = revise {
        copy(autoDockPackages = FrameworkConnectionSettingsMerge.decodePackageList(packages))
    }

    /** 滚动通知：最新通知在状态栏时钟位置滚动显示，与气泡总闸互不依赖。 */
    fun setStatusScrollEnabled(enabled: Boolean) =
        revise { copy(statusScrollEnabled = enabled) }

    fun setStatusScrollRounds(rounds: Int) = revise {
        copy(statusScrollRounds = ModulePreferences.coerceStatusScrollRounds(rounds))
    }

    fun setStatusScrollSpeed(speed: Int) = revise {
        copy(statusScrollSpeed = ModulePreferences.coerceStatusScrollSpeed(speed))
    }

    /** 滚动通知的过滤列表：表内应用的通知不进滚动通知（键含分身的 `包名#userId`）。 */
    fun setStatusScrollExcluded(keys: List<String>) = revise {
        copy(statusScrollExcluded = FrameworkConnectionSettingsMerge.statusScrollExcluded(keys))
    }

    /**
     * 气泡设置：整页只提交「下一个快照」，具体字段由页面决定。
     *
     * 这样新增气泡开关时不必在仓库里堆十几个 setter；写入仍走统一的乐观上屏 + 回执校正。
     */
    fun setBubbleSettings(transform: (ModuleSettingsSnapshot) -> ModuleSettingsSnapshot) =
        updateSettings(transform)

    fun setRadialIconSizeDp(value: Int) = revise {
        copy(radialIconSizeDp = ModulePreferences.coerceRadialIconSizeDp(value))
    }

    /** 小窗并发上限。 */
    fun setZoomMaxWindowCount(count: Int) = revise {
        copy(zoomMaxWindowCount = ModulePreferences.coerceZoomMaxWindowCount(count))
    }

    fun setZoomAllowAnyApp(enabled: Boolean) = revise { copy(zoomAllowAnyApp = enabled) }

    // 小窗跳转的细分场景，各自独立存盘、独立判定。
    fun setZoomLaunchNotice(enabled: Boolean) = revise { copy(zoomLaunchNotice = enabled) }

    fun setZoomLaunchHeadsUp(enabled: Boolean) = revise { copy(zoomLaunchHeadsUp = enabled) }

    fun setZoomLaunchControlCenter(enabled: Boolean) =
        revise { copy(zoomLaunchControlCenter = enabled) }

    fun setZoomLaunchInterApp(enabled: Boolean) = revise { copy(zoomLaunchInterApp = enabled) }

    fun setZoomLaunchClipboard(enabled: Boolean) = revise { copy(zoomLaunchClipboard = enabled) }

    /** 超出并发上限时是否自动关掉旧窗口（默认关闭，保持系统收成贴边浮标的行为）。 */
    fun setAutoCloseWindow(enabled: Boolean) = revise { copy(autoCloseWindow = enabled) }

    /** 最近任务里隐藏小窗：开启后小窗任务不再出现在最近任务卡片里。 */
    fun setHideZoomInRecents(enabled: Boolean) = revise { copy(hideZoomInRecents = enabled) }

    /** 长按迷你窗静音 / 恢复。 */
    fun setLongPressMute(enabled: Boolean) = revise { copy(longPressMuteEnabled = enabled) }

    /** 侧滑手势：跟随系统 / 上滑切窗 + 下滑更多 / 上滑更多 + 下滑切窗 / 四个单向方案。 */
    fun setPredictiveBackMode(mode: PredictiveBackMode) =
        revise { copy(predictiveBackMode = mode) }

    /** 侧滑方向提示：返回箭头随上滑 / 下拉倾斜。 */
    fun setPredictiveBackTilt(enabled: Boolean) = revise { copy(predictiveBackTilt = enabled) }

    /** 桌面支持：系统桌面也能使用返回手势（与内部应用相同的方向动作）。 */
    fun setPredictiveBackDesktop(enabled: Boolean) = revise { copy(predictiveBackDesktop = enabled) }

    /** 侧滑的触发距离（dp）：内滑后上滑或下拉超过该距离才接管。 */
    fun setPredictiveBackSwipeDistanceDp(dp: Int) = revise {
        copy(
            predictiveBackSwipeDistanceDp =
                ModulePreferences.coercePredictiveBackSwipeDistanceDp(dp),
        )
    }

    fun setFloatHandleMaxCount(count: Int) = revise {
        copy(floatHandleMaxCount = ModulePreferences.coerceFloatHandleMaxCount(count))
    }

    fun setFloatKeepAlive(enabled: Boolean) = revise { copy(floatKeepAlive = enabled) }

    /** 贴边白条：贴边浮标收起时显示为白色竖条；只换外观，展开与打开仍走系统逻辑。 */
    fun setFloatHandleWhiteBar(enabled: Boolean) = revise { copy(floatHandleWhiteBar = enabled) }

    /** 贴边白条的透明程度（0–100，100 完全透明）；只在白条样式下生效。 */
    fun setFloatHandleWhiteBarAlpha(transparency: Int) = revise {
        copy(
            floatHandleWhiteBarAlpha =
                ModulePreferences.coerceFloatHandleWhiteBarAlpha(transparency),
        )
    }

    fun setBlacklistPackages(packages: List<String>) = revise {
        copy(blacklistPackages = FrameworkConnectionSettingsMerge.decodePackageList(packages))
    }

    /** 按场景排除：该场景下这些应用保持系统原有的启动方式。 */
    fun setZoomSceneExcluded(scenario: ZoomScenario, packages: List<String>) = revise {
        FrameworkConnectionSettingsMerge.zoomSceneExcluded(this, scenario, packages)
    }

    /** 「禁用浮窗」列表；与排除列表各存各的键，互不影响。 */
    fun setZoomExcludedPackages(packages: List<String>) = revise {
        copy(zoomExcludedPackages = FrameworkConnectionSettingsMerge.decodePackageList(packages))
    }

    /**
     * 某一组菜单的固定项。
     *
     * 同一项不允许同时出现在两组：写入前按另一组过滤一遍，界面拦截之外再兜一层。
     */
    fun setPinnedTargets(group: RadialGroup, components: List<PinnedTarget>) = revise {
        FrameworkConnectionSettingsMerge.pinnedTargets(this, group, components)
    }

    /** 第二组生效位置：不启用 / 左侧 / 右侧。 */
    fun setSecondaryGroupSide(side: RadialGroupSide) =
        revise { copy(secondaryGroupSide = side) }
    // ---------------------------------------------------------------- 作用域

    /** 申请缺失的必需作用域；框架的回复落在 Binder 线程，统一排回队列线程后再改状态。 */
    fun requestMissingScopes() = post {
        val link = registry.currentLink ?: return@post
        val snapshot = published.value
        if (!snapshot.canRequestScope) return@post
        val wanted = snapshot.missingScopes.toList()
        val requesting = snapshot.copy(isRequestingScope = true, issue = null)
        registry.confirm(link, requesting)
        val callback = object : XposedService.OnScopeEventListener {
            override fun onScopeRequestApproved(approved: List<String>) =
                post { registry.probeAgain(link) }

            override fun onScopeRequestFailed(message: String) =
                post { registry.failScopeRequest(link) }
        }
        try {
            link.binder.requestScope(wanted, callback)
        } catch (_: XposedService.ServiceException) {
            registry.failScopeRequest(link)
        } catch (_: UnsupportedOperationException) {
            registry.failScopeRequest(link)
        } catch (_: SecurityException) {
            registry.failScopeRequest(link)
        } catch (_: RuntimeException) {
            registry.failScopeRequest(link)
        }
    }

    // ---------------------------------------------------------------- 写入流程

    /**
     * 所有设置写入共用的流程，顺序固定：
     * 合并内容并抬版本号 → 门禁 → 发布写入进行中 → 远端落盘 → 发布回执 → 推送快照。
     *
     * 远端提交失败时断开当前连接句柄并发布写入失败。
     */
    private fun updateSettings(change: (ModuleSettingsSnapshot) -> ModuleSettingsSnapshot) = post {
        val link = registry.currentLink ?: return@post
        val before = published.value
        val after = FrameworkConnectionSettingsMerge.merge(before.settings, change) ?: return@post
        val permitted =
            FrameworkConnectionWriteGate.permits(
                ordinaryGate = before.canChangeSettings,
                diagnosticUnlock = {
                    FrameworkConnectionWriteGate.diagnosticUnlock(
                        nextVerboseLogEnabled = after.verboseLogEnabled,
                        verboseLogEnabled = before.settings.verboseLogEnabled,
                        serviceAvailable = before.serviceAvailable,
                        scopesAllGranted = before.missingScopes.isEmpty(),
                        isUpdating = before.isUpdating,
                        isRequestingScope = before.isRequestingScope,
                        systemSupported = before.systemSupported,
                    )
                },
            )
        if (!permitted) return@post
        publish(before.copy(isUpdating = true, issue = null))
        val stored = FrameworkConnectionRemotePreferences.write(link.remotePrefs, after)
        // 落盘期间服务可能已经断开：连接句柄换人后，这次写入的结果不再代表当前连接。
        if (registry.currentLink?.binder !== link.binder) return@post
        if (stored) {
            val confirmed = before.copy(settings = after, isUpdating = false, issue = null)
            // 回执先记入连接句柄并发布，同时同步应用进程的诊断模式闸门，然后才把快照推给各宿主进程：
            // 关闭时应用侧立即丢弃在途日志，开启时宿主进程收到广播后开始镜像。
            registry.confirm(link, confirmed)
            // 仅「开启 → 关闭」这段切换清空历史日志（含本地轮转文件与导出缓存）；
            // 关闭状态下再次保存/启动不会重复清空（此时本就不会产生本地日志）。
            if (LogPolicy.shouldClearHistory(before.settings.verboseLogEnabled, after.verboseLogEnabled)) {
                runCatching { ModuleLogStore.clearHistory(appContext) }
            }
            snapshotPusher.push(after)
        } else {
            registry.dropLink(link, before)
        }
    }

    /**
     * 发布一份快照。
     *
     * 非 ColorOS 时所有设置项与写入门禁统一锁定；每个发布出口均按实际系统校正一次，
     * 避免初始态 / 断开重置 / 回执校正的 copy 漏带 systemSupported。
     */
    private fun publish(state: FrameworkConnectionState) {
        val supported = ColorOsPlatform.isColorOs
        published.value =
            if (state.systemSupported == supported) state else state.copy(systemSupported = supported)
        // 应用进程的诊断模式闸门跟随设置快照（含连接/加载/变更与断开重置）。
        // 宿主进程的闸门由 ProcessConfiguration 在读取/覆盖快照时同步。
        VerboseLog.update(state.settings.verboseLogEnabled)
    }

    /** 本次推送要覆盖的包名集合；选取规则见 [FrameworkConnectionPushTargets]。 */
    private fun snapshotTargets(): Set<String> {
        val state = published.value
        return FrameworkConnectionPushTargets.select(
            moduleScopes = state.moduleScopes,
            runningScopePackages = state.runningScopePackages,
        )
    }
}
