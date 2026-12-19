package io.github.hoerire.free.framework

import android.annotation.SuppressLint
import android.app.BroadcastOptions
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.util.Log
import io.github.libxposed.service.HookedTarget
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import io.github.hoerire.free.config.LandscapeZoomSide
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.config.OutsideTapCloseMode
import io.github.hoerire.free.config.PanelDataSource
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.config.PinnedTargetCodec
import io.github.hoerire.free.config.PredictiveBackMode
import io.github.hoerire.free.config.RadialGroup
import io.github.hoerire.free.config.RadialGroupSide
import io.github.hoerire.free.config.RadialShimmer
import io.github.hoerire.free.config.SettingsBridge
import io.github.hoerire.free.config.StatusTickerIconMode
import io.github.hoerire.free.config.ZoomScenario
import io.github.hoerire.free.log.LogPolicy
import io.github.hoerire.free.log.ModuleLogStore
import io.github.hoerire.free.log.VerboseLog
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.platform.coloros.ColorOsPlatform

private const val TAG = ModuleLog.TAG
private const val QUEUE_THREAD_NAME = "Free-Service"
private const val METADATA_LIMIT = 80

/** 设置快照推送的静态兜底目标；拿不到框架作用域信息时仍覆盖全部已知作用域包。 */
private val SNAPSHOT_TARGETS = listOf(
    KnownPackages.ANDROID,
    KnownPackages.LAUNCHER,
    KnownPackages.LAUNCHER3,
    KnownPackages.OPLUS_LAUNCHER,
    KnownPackages.OPLUS_OHOME,
    KnownPackages.SYSTEM_UI,
    KnownPackages.SIDEBAR,
    KnownPackages.ZOOM_SETTINGS,
    KnownPackages.MEDIA_PROVIDER,
    KnownPackages.MEDIA_PROVIDER_LEGACY,
)

/** 框架作用域里的伪条目（不是真实包名），不能作为广播目标。 */
private val PSEUDO_SCOPE_TARGETS = setOf(
    KnownPackages.SYSTEM,
    KnownPackages.SYSTEM_SERVER,
)

/** 身份语义的集合：服务句柄只能按引用比较，不能走 equals。 */
private fun <T : Any> identitySet(): MutableSet<T> =
    Collections.newSetFromMap(IdentityHashMap<T, Boolean>())

/**
 * LSPosed Service 102 的进程级持有者。
 *
 * 三条约束决定了这里的写法：
 * - 所有对框架的调用都排进同一条后台线程，状态发布因此天然有序；
 * - 服务句柄按引用识别，避免两个不同连接被 equals 当成同一个；
 * - 每次迁移先算好下一份快照再一次性发布，界面看不到中间态。
 */
internal class FrameworkConnectionRepository(private val appContext: Context) {
    private val registered = AtomicBoolean(false)
    private val binderQueue =
        Executors.newSingleThreadExecutor { job -> Thread(job, QUEUE_THREAD_NAME) }

    /** 回调过 bind、尚未 died 的服务。 */
    private val attachedServices = identitySet<XposedService>()

    /** 先收到 died 再收到 bind 的服务：迟到的那次 bind 直接丢掉。 */
    private val goneBeforeAttach = identitySet<XposedService>()

    /** 已 bind 但还没探测过的服务。 */
    private val awaitingProbe = identitySet<XposedService>()

    /** 探测或写入失败的服务及其失败态；同一服务重连时直接复用。 */
    private val rejectedServices = IdentityHashMap<XposedService, FrameworkConnectionState>()
    private var liveLink: ServiceLink? = null

    private val published =
        MutableStateFlow(
            FrameworkConnectionState(systemSupported = ColorOsPlatform.isColorOs),
        )
    val state: StateFlow<FrameworkConnectionState> = published.asStateFlow()

    private val serviceEvents = object : XposedServiceHelper.OnServiceListener {
        override fun onServiceBind(service: XposedService) = post { takeOver(service) }

        override fun onServiceDied(service: XposedService) = post { release(service) }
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
        val bothOff = !leftEnabled && !rightEnabled
        copy(
            leftCornerEnabled = leftEnabled || bothOff,
            rightCornerEnabled = rightEnabled || bothOff,
        )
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
        copy(hiddenStatusIcons = keys.map { it.trim() }.distinct())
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
        copy(dragUnlockPackages = decodeList(packages))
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
        copy(panelHiddenPackages = decodeList(packages))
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
        copy(autoDockPackages = decodeList(packages))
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
        copy(
            statusScrollExcluded =
                ModulePreferences.decodeBubbleKeys(ModulePreferences.encodeBubbleKeys(keys)),
        )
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
        copy(blacklistPackages = decodeList(packages))
    }

    /** 按场景排除：该场景下这些应用保持系统原有的启动方式。 */
    fun setZoomSceneExcluded(scenario: ZoomScenario, packages: List<String>) = revise {
        val table = zoomSceneExcluded.toMutableMap()
        val cleaned = decodeList(packages)
        if (cleaned.isEmpty()) {
            table.remove(scenario)
        } else {
            table[scenario] = cleaned
        }
        copy(zoomSceneExcluded = table)
    }

    /** 「禁用浮窗」列表；与排除列表各存各的键，互不影响。 */
    fun setZoomExcludedPackages(packages: List<String>) = revise {
        copy(zoomExcludedPackages = decodeList(packages))
    }

    /**
     * 某一组菜单的固定项。
     *
     * 同一项不允许同时出现在两组：写入前按另一组过滤一遍，界面拦截之外再兜一层。
     */
    fun setPinnedTargets(group: RadialGroup, components: List<PinnedTarget>) = revise {
        val takenElsewhere = pinsFor(group.opposite).toSet()
        val kept = PinnedTargetCodec.normalize(components.filterNot { pin -> pin in takenElsewhere })
        when (group) {
            RadialGroup.Primary -> copy(pinsSaved = true, pinnedTargets = kept)
            RadialGroup.Alternate -> copy(alternatePinnedTargets = kept)
        }
    }

    /** 第二组生效位置：不启用 / 左侧 / 右侧。 */
    fun setSecondaryGroupSide(side: RadialGroupSide) =
        revise { copy(secondaryGroupSide = side) }

    private fun decodeList(packages: List<String>): List<String> =
        ModulePreferences.decodePackages(packages.joinToString("\n"))

    // ---------------------------------------------------------------- 作用域

    fun requestMissingScopes() = post {
        val link = liveLink ?: return@post
        val snapshot = published.value
        if (!snapshot.canRequestScope) return@post
        val wanted = snapshot.missingScopes.toList()
        val requesting = snapshot.copy(isRequestingScope = true, issue = null)
        liveLink = link.copy(confirmed = requesting)
        publish(requesting)
        val callback = object : XposedService.OnScopeEventListener {
            override fun onScopeRequestApproved(approved: List<String>) =
                post { probeAgain(link) }

            override fun onScopeRequestFailed(message: String) =
                post { failScopeRequest(link) }
        }
        try {
            link.binder.requestScope(wanted, callback)
        } catch (_: XposedService.ServiceException) {
            failScopeRequest(link)
        } catch (_: UnsupportedOperationException) {
            failScopeRequest(link)
        } catch (_: SecurityException) {
            failScopeRequest(link)
        } catch (_: RuntimeException) {
            failScopeRequest(link)
        }
    }

    private fun probeAgain(link: ServiceLink) {
        if (liveLink?.binder !== link.binder) return
        awaitingProbe.add(link.binder)
        liveLink = null
        settle()
    }

    private fun failScopeRequest(link: ServiceLink) {
        if (liveLink?.binder !== link.binder) return
        val broken = link.confirmed.copy(isRequestingScope = false, issue = FrameworkConnectionIssue.ScopeRequestFailed)
        liveLink = link.copy(confirmed = broken)
        publish(if (attachedServices.size > 1) multipleBinderState() else broken)
    }

    // ---------------------------------------------------------------- 写入流程

    private fun updateSettings(change: (ModuleSettingsSnapshot) -> ModuleSettingsSnapshot) = post {
        val link = liveLink ?: return@post
        val before = published.value
        val changed = change(before.settings)
        // 只比内容，不比版本号：版本号由本方法自己抬。
        if (changed.copy(revision = before.settings.revision) == before.settings) return@post
        // 每落一笔设置就抬一版：接收方据此丢弃自己的过期读数（见 ProcessConfiguration）。
        val after = changed.copy(revision = before.settings.revision + 1)
        if (!before.canChangeSettings && !diagnosticModeUnlock(before, after)) return@post
        publish(before.copy(isUpdating = true, issue = null))
        val stored = writeSettings(link.remotePrefs, after)
        if (liveLink?.binder !== link.binder) return@post
        if (stored) {
            val confirmed = before.copy(settings = after, isUpdating = false, issue = null)
            liveLink = link.copy(confirmed = confirmed)
            // 先发布并同步应用进程的诊断模式闸门，再把快照推给各 Hook 进程：
            // 关闭时应用侧立即丢弃在途日志，开启时 Hook 进程收到广播后开始镜像。
            publish(confirmed)
            // 仅「开启 → 关闭」这段切换清空历史日志（含本地轮转文件与导出缓存）；
            // 关闭状态下再次保存/启动不会重复清空（此时本就不会产生本地日志）。
            if (LogPolicy.shouldClearHistory(before.settings.verboseLogEnabled, after.verboseLogEnabled)) {
                runCatching { ModuleLogStore.clearHistory(appContext) }
            }
            // 每笔写入都整份推送：跨进程 SharedPreferences 的变更监听不可靠，
            // 只推固定项会让诊断模式这类开关停在旧快照里。
            broadcastSnapshot(after)
        } else {
            dropLink(link, before)
        }
    }

    /**
     * 唯一一条不依赖「已连接」的写入：打开诊断模式本身。
     *
     * 否则模块更新后进程还没重启，连这个开关都写不进去，「更新后可直接改配置」就永远打不开。
     * 这里只放行「关 → 开」那一次；打开之后其余设置走 canChangeSettings 的放宽规则，
     * 关闭时诊断模式处于已开启状态，普通门禁本身就放行。
     */
    private fun diagnosticModeUnlock(
        before: FrameworkConnectionState,
        after: ModuleSettingsSnapshot,
    ): Boolean =
        after.verboseLogEnabled &&
            !before.settings.verboseLogEnabled &&
            before.serviceAvailable &&
            before.missingScopes.isEmpty() &&
            !before.isUpdating &&
            !before.isRequestingScope &&
            before.systemSupported

    /**
     * 把整份设置推给各作用域进程。
     *
     * 远程偏好里的提交才是权威值；广播只是让正在跑的进程立刻换内存配置。
     * 广播带发起者身份，接收方据此校验 UID；缺完整载荷时它们会回来重读远程偏好。
     */
    private fun broadcastSnapshot(settings: ModuleSettingsSnapshot) {
        val options = BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle()
        val payload = Bundle()
        SettingsBridge.putMap(payload, SettingsBridge.encode(settings))
        payload.putString(ModulePreferences.EXTRA_PINNED_TARGETS, PinnedTargetCodec.encodeList(settings.pinnedTargets))
        payload.putBoolean(ModulePreferences.EXTRA_PINS_SAVED, settings.pinsSaved)
        payload.putBoolean(ModulePreferences.EXTRA_MODULE_ENABLED, settings.enabled)
        val action = ModulePreferences.ACTION_PINNED_TARGETS_CHANGED
        for (target in snapshotTargets()) {
            val intent = Intent(action).setPackage(target).putExtras(payload)
            try {
                appContext.sendBroadcast(intent, null, options)
            } catch (ignored: RuntimeException) {
                // 目标进程不在，它下次启动会主动来取整份快照。
            }
        }
    }

    /**
     * 本次推送要覆盖的包名集合：静态兜底 + 框架回报的完整作用域 + 当前已加载模块的运行进程。
     *
     * 用户后加的作用域、自由浮窗设置宿主与旧版 MediaProvider 都要覆盖，否则这些进程改完设置需重启才生效。
     */
    private fun snapshotTargets(): Set<String> {
        val state = published.value
        return linkedSetOf<String>().apply {
            addAll(SNAPSHOT_TARGETS)
            state.moduleScopes.forEach { pkg ->
                if (pkg.isNotBlank() && pkg !in PSEUDO_SCOPE_TARGETS) add(pkg)
            }
            state.runningScopePackages.forEach { pkg ->
                if (pkg.isNotBlank() && pkg !in PSEUDO_SCOPE_TARGETS) add(pkg)
            }
        }
    }

    private fun dropLink(link: ServiceLink, base: FrameworkConnectionState) {
        liveLink = null
        val broken = trimmedFailure(base, FrameworkConnectionIssue.WriteFailed)
        rejectedServices[link.binder] = broken
        publish(broken)
    }

    private fun trimmedFailure(
        base: FrameworkConnectionState,
        issue: FrameworkConnectionIssue,
    ): FrameworkConnectionState {
        val idle = base.copy(isUpdating = false, isRequestingScope = false)
        return idle.copy(status = FrameworkConnectionStatus.Error, issue = issue)
    }

    // ---------------------------------------------------------------- 服务生命周期

    private fun takeOver(service: XposedService) {
        if (goneBeforeAttach.remove(service)) return
        if (!attachedServices.add(service)) return
        awaitingProbe.add(service)
        settle()
    }

    private fun release(service: XposedService) {
        if (!attachedServices.remove(service)) {
            goneBeforeAttach.add(service)
            return
        }
        awaitingProbe.remove(service)
        rejectedServices.remove(service)
        if (liveLink?.binder === service) liveLink = null
        settle()
    }

    /** 重新对账：多服务 → 无服务 → 单服务三种局面各自发布对应快照。 */
    private fun settle() {
        when {
            attachedServices.size > 1 -> publish(multipleBinderState())
            attachedServices.isEmpty() -> {
                liveLink = null
                publish(FrameworkConnectionState())
            }
            else -> resolve(attachedServices.first())
        }
    }

    private fun resolve(service: XposedService) {
        val link = liveLink
        if (link != null && link.binder === service) {
            publish(link.confirmed)
            return
        }
        val rejected = rejectedServices[service]
        if (rejected != null) {
            publish(rejected)
            return
        }
        if (awaitingProbe.remove(service)) {
            inspect(service)
            return
        }
        publish(
            stateFrom(
                ProbeMeta(),
                FrameworkConnectionStatus.Error,
                FrameworkConnectionIssue.ConnectionFailed,
            ),
        )
    }

    private fun inspect(service: XposedService) {
        val outcome = probe(service)
        val link = outcome.link
        if (link == null) {
            liveLink = null
            rejectedServices[service] = outcome.state
        } else {
            rejectedServices.remove(service)
            liveLink = link
        }
        publish(outcome.state)
    }

    private fun probe(service: XposedService): ProbeOutcome {
        val meta = ProbeMeta()
        return try {
            val api = service.apiVersion
            meta.api = api
            meta.name = service.frameworkName.normalizedMetadata()
            meta.version = service.frameworkVersion.normalizedMetadata()
            val caps = service.frameworkProperties
            val unsupported =
                when {
                    api < XposedService.API_102 -> FrameworkConnectionIssue.ServiceApiTooOld
                    caps and XposedService.PROP_CAP_REMOTE == 0L ->
                        FrameworkConnectionIssue.RemoteCapabilityMissing
                    caps and XposedService.PROP_CAP_SYSTEM == 0L ->
                        FrameworkConnectionIssue.SystemCapabilityMissing
                    else -> null
                }
            if (unsupported != null) return incompatible(meta, unsupported)
            val prefs = service.getRemotePreferences(ModulePreferences.GROUP)
            val settings = readOrRepairSettings(prefs)
                ?: return failed(meta, FrameworkConnectionIssue.WriteFailed)
            val moduleScope = service.scope
            val granted =
                moduleScope.filterTo(linkedSetOf()) { id ->
                    id in FrameworkConnectionState.REQUIRED_SCOPES
                }
            // 以 system_server 为准：只有它加载了本版本模块，核心功能才算生效。
            // 仅绑定 Service、或只更新了桌面 / SystemUI 都不算已连接。
            val injected = service.runningTargets
            val marks = injected.map { target ->
                RunningTarget(
                    uid = target.uid,
                    upToDate = target.state == HookedTarget.State.UP_TO_DATE,
                )
            }
            val systemActive = FrameworkConnectionPolicy.isModuleActive(marks)
            val runningScopePackages =
                injected
                    .map { target -> target.processName.substringBefore(':') }
                    .filter { it.isNotBlank() }
                    .toSet()
            val detail = injected.joinToString(",") { target ->
                target.processName + "#" + target.uid + ":" + target.state.name
            }
            val counts = "FRAMEWORK_TARGETS_n" + injected.size + "_up" + marks.count { it.upToDate }
            Log.i(TAG, counts + "_sys" + (if (systemActive) 1 else 0) + "_targets" + detail)
            val status =
                if (systemActive) {
                    FrameworkConnectionStatus.Connected
                } else {
                    FrameworkConnectionStatus.Waiting
                }
            val ready =
                stateFrom(
                    meta = meta,
                    status = status,
                    settings = settings,
                    scopes = granted,
                    moduleScopes = moduleScope.filterTo(linkedSetOf()) { it.isNotBlank() },
                    runningScopePackages = runningScopePackages,
                    bound = true,
                )
            ProbeOutcome(ServiceLink(service, prefs, ready), ready)
        } catch (_: XposedService.ServiceException) {
            failed(meta)
        } catch (_: UnsupportedOperationException) {
            incompatible(meta, FrameworkConnectionIssue.RemoteCapabilityMissing)
        } catch (_: SecurityException) {
            failed(meta)
        } catch (_: RuntimeException) {
            failed(meta)
        }
    }

    private fun incompatible(meta: ProbeMeta, issue: FrameworkConnectionIssue) =
        ProbeOutcome(null, stateFrom(meta, FrameworkConnectionStatus.Incompatible, issue))

    private fun failed(
        meta: ProbeMeta,
        issue: FrameworkConnectionIssue = FrameworkConnectionIssue.ConnectionFailed,
    ) = ProbeOutcome(null, stateFrom(meta, FrameworkConnectionStatus.Error, issue))

    private fun multipleBinderState() =
        stateFrom(
            ProbeMeta(),
            FrameworkConnectionStatus.Incompatible,
            FrameworkConnectionIssue.MultipleServices,
        )

    // ---------------------------------------------------------------- 快照与状态

    /** 组装一份快照；探测失败时用同一个入口，保证「已读到的元信息」不丢。 */
    private fun stateFrom(
        meta: ProbeMeta,
        status: FrameworkConnectionStatus,
        issue: FrameworkConnectionIssue? = null,
        settings: ModuleSettingsSnapshot = ModuleSettingsSnapshot(),
        scopes: Set<String> = emptySet(),
        moduleScopes: Set<String> = emptySet(),
        runningScopePackages: Set<String> = emptySet(),
        bound: Boolean = false,
    ): FrameworkConnectionState = FrameworkConnectionState(
        status = status,
        serviceAvailable = bound,
        frameworkName = meta.name,
        frameworkVersion = meta.version,
        apiVersion = meta.api,
        settings = settings,
        grantedScopes = scopes,
        moduleScopes = moduleScopes,
        runningScopePackages = runningScopePackages,
        systemSupported = ColorOsPlatform.isColorOs,
        issue = issue,
    )

    private fun publish(state: FrameworkConnectionState) {
        // 非 ColorOS 时所有设置项与写入门禁统一锁定；每个发布出口均按实际系统校正一次，
        // 避免初始态 / 断开重置 / 回执校正的 copy 漏带 systemSupported。
        val supported = ColorOsPlatform.isColorOs
        published.value =
            if (state.systemSupported == supported) state else state.copy(systemSupported = supported)
        // 应用进程的诊断模式闸门跟随设置快照（含连接/加载/变更与断开重置）。
        // Hook 进程的闸门由 ProcessConfiguration 在读取/覆盖快照时同步。
        VerboseLog.update(state.settings.verboseLogEnabled)
    }

    private fun readOrRepairSettings(prefs: SharedPreferences): ModuleSettingsSnapshot? =
        try {
            ModuleSettingsSnapshot.readFrom(prefs)
        } catch (_: ClassCastException) {
            val defaults = ModuleSettingsSnapshot()
            if (writeSettings(prefs, defaults)) defaults else null
        }

    // KTX 的 edit 只返回 Unit；这里必须把远端 commit 的失败结果传回 UI。
    @SuppressLint("UseKtx")
    private fun writeSettings(
        prefs: SharedPreferences,
        settings: ModuleSettingsSnapshot,
    ): Boolean =
        try {
            val editor = prefs.edit()
            settings.writeTo(editor).commit()
        } catch (_: XposedService.ServiceException) {
            false
        } catch (_: UnsupportedOperationException) {
            false
        } catch (_: SecurityException) {
            false
        } catch (_: RuntimeException) {
            false
        }

    private fun String.normalizedMetadata(): String? =
        trim().take(METADATA_LIMIT).ifEmpty { null }

    /** 一次成功探测后的连接句柄。 */
    private data class ServiceLink(
        val binder: XposedService,
        val remotePrefs: SharedPreferences,
        val confirmed: FrameworkConnectionState,
    )

    /** 探测结果：link 非空即可用；state 是这次要发布出去的快照。 */
    private class ProbeOutcome(val link: ServiceLink?, val state: FrameworkConnectionState)

    /** 探测途中逐步填入的框架元信息；中途抛异常时已填的部分仍要上报。 */
    private class ProbeMeta {
        var name: String? = null
        var version: String? = null
        var api: Int? = null
    }
}
