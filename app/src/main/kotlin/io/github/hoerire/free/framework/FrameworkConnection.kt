package io.github.hoerire.free.framework

import android.annotation.SuppressLint
import android.content.SharedPreferences
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.libxposed.service.XposedService
import android.content.Context
import io.github.hoerire.free.config.LandscapeZoomSide
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.OutsideTapCloseMode
import io.github.hoerire.free.config.PanelDataSource
import io.github.hoerire.free.logic.settings.PinnedEdit
import io.github.hoerire.free.config.PredictiveBackMode
import io.github.hoerire.free.config.RadialGroupSide
import io.github.hoerire.free.config.StatusTickerIconMode
import io.github.hoerire.free.log.DiagnosticKeepAliveService
import io.github.hoerire.free.log.LogPolicy
import io.github.hoerire.free.log.ModuleLogStore
import io.github.hoerire.free.log.VerboseLog
import io.github.hoerire.free.config.FluidCloudSettingsRules
import io.github.hoerire.free.logic.settings.FrameworkConnectionPushTargets
import io.github.hoerire.free.logic.settings.FrameworkConnectionSettingsMerge
import io.github.hoerire.free.logic.settings.FrameworkConnectionWriteGate
import io.github.hoerire.free.platform.coloros.core.ColorOsPlatform
import io.github.libxposed.service.XposedServiceHelper
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import android.util.Log
import io.github.hoerire.free.log.ModuleLog
import io.github.libxposed.service.HookedTarget
import java.util.Collections
import java.util.IdentityHashMap
import android.app.BroadcastOptions
import android.content.Intent
import android.os.Bundle
import io.github.hoerire.free.config.PinnedTargetCodec
import io.github.hoerire.free.config.SettingsBridge
import androidx.compose.runtime.Immutable
import io.github.hoerire.free.config.KnownPackages
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.IntentFilter
import io.github.hoerire.free.config.ScopeRestartProtocol
import io.github.hoerire.free.logic.settings.ScopeRestartPolicy

/** 已注入进程的快照；与 libxposed 类型解耦，便于单测。 */
internal data class RunningTarget(
    val uid: Int,
    val upToDate: Boolean,
)

/**
 * 「已连接」的判定。
 *
 * 只绑定 LSPosed Service 不算连接：首次启用模块、尚未重启时服务已经可用，
 * 但没有任何进程加载模块代码。只有 system_server（uid 1000）加载了当前版本
 * 模块，核心功能才算真正生效；仅桌面或 SystemUI 更新同样不算。
 */
internal object FrameworkConnectionPolicy {
    fun isModuleActive(targets: List<RunningTarget>): Boolean =
        targets.any { it.upToDate && it.uid == android.os.Process.SYSTEM_UID }
}

/**
 * 框架远程偏好的读写。
 *
 * 远端提交失败必须返回给调用方：只吞掉异常会让没写进去的设置在界面上显示为已保存。
 * 框架服务调用抛出的异常一律折成失败结果，由调用方决定降级（读取失败算探测失败，写入失败断开连接）。
 */
internal object FrameworkConnectionRemotePreferences {
    /** 正常读取不做全表迁移；只持久化确需关闭的内容浮层。读取失败交给 probe，不能发布默认快照。 */
    fun readOrRepair(prefs: SharedPreferences): ModuleSettingsSnapshot? {
        val loaded = try {
            ModuleSettingsSnapshot.readFrom(prefs)
        } catch (_: ClassCastException) {
            return repairTypeMismatch(prefs)
        }
        val normalized = FluidCloudSettingsRules.normalizeContentOverlay(loaded, ColorOsPlatform.isFluidCloudSupported)
        if (normalized == loaded) return loaded
        val saved = commit(prefs) { putBoolean(ModulePreferences.KEY_BUBBLE_PREVIEW_ENABLED, false) }
        return normalized.takeIf { saved }
    }

    /** 只有类型错误才复读。先模拟移除坏键，确认读完、没有并发变更后再一次性提交。 */
    private fun repairTypeMismatch(prefs: SharedPreferences): ModuleSettingsSnapshot? {
        val stored = prefs.getAll().toMap()
        val checked = CheckedPreferences(prefs, stored)
        val bad = checked.badKeys
        var loaded: ModuleSettingsSnapshot
        var previousSize: Int
        // 新键被移除后可能启用旧键迁移。每次继续都至少新增一个已核实的坏键，最多复读 stored.size 次。
        do {
            previousSize = bad.size
            loaded = ModuleSettingsSnapshot.readFrom(checked)
        } while (bad.size > previousSize)
        if (bad.isEmpty()) return null
        val normalized = FluidCloudSettingsRules.normalizeContentOverlay(loaded, ColorOsPlatform.isFluidCloudSupported)
        if (prefs.getAll() != stored) return null
        // 仅当整库都已证实错型才沿用首次初始化；任何额外键（包括未知键）都禁止整份重写。
        if (stored.keys == bad) return ModuleSettingsSnapshot().takeIf { write(prefs, it) }
        val saved = commit(prefs) {
            for (key in bad) remove(key)
            if (normalized != loaded) putBoolean(ModulePreferences.KEY_BUBBLE_PREVIEW_ENABLED, false)
        }
        return normalized.takeIf { saved }
    }

    /** 只把原始值和对应 getter 都证实错型的键当作缺失。全表不完整或其它读取异常仍使探测失败。 */
    private class CheckedPreferences(
        private val source: SharedPreferences,
        private val stored: Map<String, *>,
    ) : SharedPreferences by source {
        val badKeys = mutableSetOf<String>()

        override fun contains(key: String): Boolean {
            check(source.contains(key) == stored.containsKey(key))
            return key !in badKeys && key in stored
        }

        override fun getInt(key: String, defValue: Int) =
            checked(key, defValue) { source.getInt(key, defValue) }

        override fun getBoolean(key: String, defValue: Boolean) =
            checked(key, defValue) { source.getBoolean(key, defValue) }

        override fun getString(key: String, defValue: String?): String? =
            checked(key, defValue) { source.getString(key, defValue) }

        private inline fun <reified T> checked(key: String, fallback: T, read: () -> T): T {
            if (key in badKeys) return fallback
            val present = contains(key)
            val value = try {
                read()
            } catch (failure: ClassCastException) {
                val raw = stored[key] ?: throw failure
                if (raw is T) throw failure
                badKeys += key
                return fallback
            }
            check(value == if (present) stored[key] else fallback)
            return value
        }
    }

    fun write(prefs: SharedPreferences, settings: ModuleSettingsSnapshot): Boolean =
        commit(prefs) { settings.writeTo(this) }

    // KTX 的 edit 只返回 Unit；这里必须把远端 commit 的失败结果传回 UI。
    @SuppressLint("UseKtx")
    private fun commit(prefs: SharedPreferences, update: SharedPreferences.Editor.() -> Unit): Boolean =
        try {
            prefs.edit().apply(update).commit()
        } catch (_: XposedService.ServiceException) {
            false
        } catch (_: UnsupportedOperationException) {
            false
        } catch (_: SecurityException) {
            false
        } catch (_: RuntimeException) {
            false
        }
}

private const val QUEUE_THREAD_NAME = "Free-Service"

/** 底角编辑与普通设置共用仓库的状态流和串行队列；本身不持有第二份名单。 */
internal class PinnedEditQueue(
    private val published: MutableStateFlow<FrameworkConnectionState>,
    private val post: (() -> Unit) -> Unit,
    private val writeSettings: ((ModuleSettingsSnapshot) -> ModuleSettingsSnapshot) -> Unit,
) {
    /** 先把意图交给界面预览，再由同一条写入队列按最新确认值执行。 */
    @Synchronized
    fun submit(edit: PinnedEdit) {
        if (edit in published.value.pendingPins) return
        published.update { it.enqueuePin(edit) }
        if (edit !in published.value.pendingPins) return
        try {
            post {
                try {
                    // 失联或写失败已撤销的编辑不在新连接上重放。
                    if (edit in published.value.pendingPins) writeSettings(edit::applyTo)
                } finally {
                    // 包括未变化、门禁拒绝及异常，均只结算本次操作。
                    published.update { it.finishPin(edit) }
                }
            }
        } catch (_: RejectedExecutionException) {
            published.update { it.finishPin(edit) }
        }
    }
}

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

    fun setPauseInLandscape(enabled: Boolean) = revise { copy(pauseInLandscape = enabled) }

    fun setPauseInGameMode(enabled: Boolean) = revise { copy(pauseInGameMode = enabled) }

    /** 拉起键盘：输入法弹出时暂停菜单手势。 */
    fun setPauseInKeyboard(enabled: Boolean) = revise { copy(pauseInKeyboard = enabled) }

    fun setVerboseLogEnabled(enabled: Boolean) = revise { copy(verboseLogEnabled = enabled) }

    fun setRadialKeepOpen(enabled: Boolean) = revise { copy(radialKeepOpen = enabled) }

    fun setRadialHideMore(enabled: Boolean) = revise { copy(radialHideMore = enabled) }

    /** 底角手势总开关：关闭后底角不再呼出菜单。 */
    fun setRadialInteractionEnabled(enabled: Boolean) =
        revise { copy(radialInteractionEnabled = enabled) }

    /** 左右拖动：把小窗的左右边向外拉时变全屏。 */
    fun setEdgeDragFullScreen(enabled: Boolean) = revise { copy(edgeDragFullScreen = enabled) }

    /** 灵动小窗总开关：关闭后整组小窗改写退出，把这条链路让给系统或其它模块。 */
    fun setZoomInteractionEnabled(enabled: Boolean) =
        revise { copy(zoomInteractionEnabled = enabled) }

    /** 流光特效：选中项外沿的动效，与「选中光圈」互相独立。 */
    fun setRadialShimmerEnabled(enabled: Boolean) =
        revise { copy(radialShimmerEnabled = enabled) }

    /** 菜单半径百分比：左右两侧同步缩放。 */
    fun setRadialRadiusPercent(value: Int) = revise {
        copy(radialRadiusPercent = ModulePreferences.coerceRadialRadiusPercent(value))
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

    /**
     * 滚动通知：最新通知在状态栏时钟位置滚动显示，与气泡总闸互不依赖。
     *
     * 与流体云通知互斥：两者都接管状态栏，归一后不会同时生效；写入只改自己的开关，
     * 流体云关闭后原本开着的滚动通知自动恢复。开启时自动关闭气泡通知的「内容浮层」，
     * 不改气泡通知主开关；关闭后内容浮层按规则可重新设置。
     */
    fun setStatusScrollEnabled(enabled: Boolean) =
        revise {
            FluidCloudSettingsRules.withStatusScrollEnabled(
                this,
                enabled,
                ColorOsPlatform.isFluidCloudSupported,
            )
        }

    /**
     * 流体云通知：普通通知以系统流体云胶囊显示（仅 ColorOS 17）。
     *
     * 与滚动通知互斥：流体云开启时滚动通知停用（归一值），写入只改自己的开关，
     * 关闭后原本开着的滚动通知自动恢复。开启时自动关闭气泡通知的「内容浮层」，
     * 不改气泡通知主开关；关闭后内容浮层按规则可重新设置。
     */
    fun setFluidCloudEnabled(enabled: Boolean) {
        val supported = ColorOsPlatform.isFluidCloudSupported
        revise { FluidCloudSettingsRules.withFluidCloudEnabled(this, enabled, supported) }
    }

    fun setStatusScrollSpeed(speed: Int) = revise {
        copy(statusScrollSpeed = ModulePreferences.coerceStatusScrollSpeed(speed))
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

    /** 侧滑手势：跟随系统 / 上滑切窗 + 下滑更多 / 上滑更多 + 下滑切窗 / 四个单向方案。 */
    fun setPredictiveBackMode(mode: PredictiveBackMode) =
        revise { copy(predictiveBackMode = mode) }

    /** 侧滑方向提示：返回箭头随上滑 / 下拉倾斜。 */
    fun setPredictiveBackTilt(enabled: Boolean) = revise { copy(predictiveBackTilt = enabled) }

    /** 桌面返回：系统桌面也能使用返回手势（与内部应用相同的方向动作）。 */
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

    /** 后台管理（浮标收纳）：点按贴边浮标时弹出收纳卡片面板；仅支持 ColorOS 17+（低版本界面置灰，快照侧不生效）。 */
    fun setFloatPanelEnabled(enabled: Boolean) = revise { copy(floatPanelEnabled = enabled) }

    private val pinEdits = PinnedEditQueue(published, ::post, ::writeSettings)

    fun setPinnedTargets(edit: PinnedEdit) = pinEdits.submit(edit)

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
        writeSettings(change)
    }

    private fun writeSettings(change: (ModuleSettingsSnapshot) -> ModuleSettingsSnapshot) {
        val link = registry.currentLink ?: return
        val before = published.value.withoutPendingPins()
        val after =
            FrameworkConnectionSettingsMerge.merge(
                before.settings,
                fluidCloudSupported = ColorOsPlatform.isFluidCloudSupported,
                change = change,
            ) ?: return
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
        if (!permitted) return
        publish(before.copy(isUpdating = true, issue = null))
        val stored = FrameworkConnectionRemotePreferences.write(link.remotePrefs, after)
        // 落盘期间服务可能已经断开：连接句柄换人后，这次写入的结果不再代表当前连接。
        if (registry.currentLink?.binder !== link.binder) return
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
        val next = if (state.systemSupported == supported) state else state.copy(systemSupported = supported)
        // 回执可能比下一次点击晚：只接收已确认的配置，保留发布当下仍在排队的意图。
        published.update { current -> next.withPinsFrom(current) }
        // 应用进程的诊断模式闸门跟随设置快照（含连接/加载/变更与断开重置）。
        // 宿主进程的闸门由 ProcessConfiguration 在读取/覆盖快照时同步。
        val wasVerbose = VerboseLog.enabled
        VerboseLog.update(state.settings.verboseLogEnabled)
        // 诊断会话开启留痕：记录开启时刻（跨进程重启保留，导出头展示）并写一行会话开始标记。
        // 关闭切换会按策略清空历史日志，因此关闭侧不再补标记。
        if (state.settings.verboseLogEnabled && !wasVerbose) {
            runCatching { ModuleLogStore.markDiagnosticSessionStart(appContext) }
            ModuleLog.infoRepeatable("DIAG_SESSION_ON_rev" + state.settings.revision)
        }
        // 诊断模式开启期间以前台服务保持应用进程存活，宿主进程的日志才能源不断地转发过来落盘；
        // 关闭即停止。放在这里：手动切换、应用启动、连接恢复时读到设置都会经过这里，重启后也能恢复。
        if (state.settings.verboseLogEnabled) {
            DiagnosticKeepAliveService.start(appContext)
        } else {
            DiagnosticKeepAliveService.stop(appContext)
        }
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

private const val TAG = ModuleLog.TAG
private const val METADATA_LIMIT = 80

/**
 * 框架服务调用：探测一个已绑定的服务，并把结果组装成要发布的快照。
 *
 * 探测不保存状态；服务的登记与状态迁移由 FrameworkConnectionServiceRegistry 负责。
 */
internal object FrameworkConnectionServiceProber {
    /**
     * 探测一个已绑定的服务：API 版本与能力位、远程偏好里的设置、模块作用域、已注入进程。
     *
     * 框架服务调用抛出的异常一律折成带原因的快照，不向上传递。
     */
    fun probe(service: XposedService): FrameworkConnectionProbeOutcome<XposedService> {
        val meta = FrameworkConnectionProbeMeta()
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
            val settings =
                FrameworkConnectionRemotePreferences.readOrRepair(prefs)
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
                    systemSupported = ColorOsPlatform.isColorOs,
                )
            FrameworkConnectionProbeOutcome(FrameworkConnectionServiceLink(service, prefs, ready), ready)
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

    /**
     * 组装一份快照；探测失败时用同一个入口，保证「已读到的元信息」不丢。
     *
     * @param systemSupported 当前系统是否受支持；由调用方读取，登记表因此可以在 JVM 单测中替换它。
     */
    fun stateFrom(
        meta: FrameworkConnectionProbeMeta,
        status: FrameworkConnectionStatus,
        issue: FrameworkConnectionIssue? = null,
        settings: ModuleSettingsSnapshot = ModuleSettingsSnapshot(),
        scopes: Set<String> = emptySet(),
        moduleScopes: Set<String> = emptySet(),
        runningScopePackages: Set<String> = emptySet(),
        bound: Boolean = false,
        systemSupported: Boolean,
    ): FrameworkConnectionState =
        FrameworkConnectionState(
            status = status,
            serviceAvailable = bound,
            frameworkName = meta.name,
            frameworkVersion = meta.version,
            apiVersion = meta.api,
            settings = settings,
            grantedScopes = scopes,
            moduleScopes = moduleScopes,
            runningScopePackages = runningScopePackages,
            systemSupported = systemSupported,
            issue = issue,
        )

    private fun incompatible(
        meta: FrameworkConnectionProbeMeta,
        issue: FrameworkConnectionIssue,
    ): FrameworkConnectionProbeOutcome<XposedService> =
        FrameworkConnectionProbeOutcome(
            null,
            stateFrom(meta, FrameworkConnectionStatus.Incompatible, issue, systemSupported = ColorOsPlatform.isColorOs),
        )

    private fun failed(
        meta: FrameworkConnectionProbeMeta,
        issue: FrameworkConnectionIssue = FrameworkConnectionIssue.ConnectionFailed,
    ): FrameworkConnectionProbeOutcome<XposedService> =
        FrameworkConnectionProbeOutcome(
            null,
            stateFrom(meta, FrameworkConnectionStatus.Error, issue, systemSupported = ColorOsPlatform.isColorOs),
        )

    /** 框架名称与版本只用于展示；超长或空白的内容不进入快照。 */
    private fun String.normalizedMetadata(): String? =
        trim().take(METADATA_LIMIT).ifEmpty { null }
}

/** 探测途中逐步填入的框架元信息；中途抛异常时已填的部分仍要上报。 */
internal class FrameworkConnectionProbeMeta {
    var name: String? = null
    var version: String? = null
    var api: Int? = null
}

/** 身份语义的集合：服务句柄只能按引用比较，不能走 equals。 */
private fun <T : Any> identitySet(): MutableSet<T> =
    Collections.newSetFromMap(IdentityHashMap<T, Boolean>())

/** 一次成功探测后的连接句柄。 */
internal data class FrameworkConnectionServiceLink<S : Any>(
    val binder: S,
    val remotePrefs: SharedPreferences,
    val confirmed: FrameworkConnectionState,
)

/** 探测结果：link 非空即可用；state 是这次要发布出去的快照。 */
internal class FrameworkConnectionProbeOutcome<S : Any>(
    val link: FrameworkConnectionServiceLink<S>?,
    val state: FrameworkConnectionState,
)

/**
 * 已绑定服务的登记表：记录在线、待探测与已判定不可用的服务，并维护当前生效的连接句柄。
 *
 * 两条约束决定了这里的写法：
 * - 登记表只在仓库的串行队列线程上被调用，自身不加锁；
 * - 服务句柄按引用识别，避免两个不同连接被 equals 当成同一个。
 *
 * @param S 框架服务句柄的类型。
 * @param probe 探测一个已绑定的服务；成功时给出连接句柄，失败时给出要发布的失败快照。
 * @param systemSupported 当前系统是否受支持；组装快照时按需读取。
 * @param publish 发布一份快照。
 */
internal class FrameworkConnectionServiceRegistry<S : Any>(
    private val probe: (S) -> FrameworkConnectionProbeOutcome<S>,
    private val systemSupported: () -> Boolean,
    private val publish: (FrameworkConnectionState) -> Unit,
) {
    /** 回调过 bind、尚未 died 的服务。 */
    private val attachedServices = identitySet<S>()

    /** 先收到 died 再收到 bind 的服务：迟到的那次 bind 直接丢掉。 */
    private val goneBeforeAttach = identitySet<S>()

    /** 已 bind 但还没探测过的服务。 */
    private val awaitingProbe = identitySet<S>()

    /** 探测或写入失败的服务及其失败态；同一服务重连时直接复用。 */
    private val rejectedServices = IdentityHashMap<S, FrameworkConnectionState>()
    private var liveLink: FrameworkConnectionServiceLink<S>? = null

    /** 当前生效的连接句柄；没有可用服务时为 null。 */
    val currentLink: FrameworkConnectionServiceLink<S>? get() = liveLink

    /** 服务回调 bind：首次登记该服务时安排探测。 */
    fun takeOver(service: S) {
        if (goneBeforeAttach.remove(service)) return
        if (!attachedServices.add(service)) return
        awaitingProbe.add(service)
        settle()
    }

    /** 服务回调 died：撤销它的登记；尚未登记过的服务记下来，迟到的 bind 直接丢弃。 */
    fun release(service: S) {
        if (!attachedServices.remove(service)) {
            goneBeforeAttach.add(service)
            return
        }
        awaitingProbe.remove(service)
        rejectedServices.remove(service)
        if (liveLink?.binder === service) liveLink = null
        settle()
    }

    /**
     * 把连接句柄的已确认快照换成 [confirmed] 并发布。
     *
     * 作用域申请与设置写入共用：同一份快照既发布给界面，也记在句柄上，
     * 服务重新对账时才能原样发布，不必重新探测。
     */
    fun confirm(link: FrameworkConnectionServiceLink<S>, confirmed: FrameworkConnectionState) {
        liveLink = link.copy(confirmed = confirmed)
        publish(confirmed)
    }

    /** 作用域申请获批：同一个服务重新探测一次，以框架回报的最新作用域为准。 */
    fun probeAgain(link: FrameworkConnectionServiceLink<S>) {
        if (liveLink?.binder !== link.binder) return
        awaitingProbe.add(link.binder)
        liveLink = null
        settle()
    }

    /** 作用域申请失败：回到申请前的快照并标记失败原因；连接句柄已换到别的服务时忽略这次回复。 */
    fun failScopeRequest(link: FrameworkConnectionServiceLink<S>) {
        if (liveLink?.binder !== link.binder) return
        val broken = link.confirmed.copy(isRequestingScope = false, issue = FrameworkConnectionIssue.ScopeRequestFailed)
        liveLink = link.copy(confirmed = broken)
        publish(if (attachedServices.size > 1) multipleBinderState() else broken)
    }

    /** 写入失败：断开这个句柄，并把失败态记在该服务名下；重新对账时直接发布失败态，不再探测。 */
    fun dropLink(link: FrameworkConnectionServiceLink<S>, base: FrameworkConnectionState) {
        liveLink = null
        val broken = trimmedFailure(base, FrameworkConnectionIssue.WriteFailed)
        rejectedServices[link.binder] = broken
        publish(broken)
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

    private fun resolve(service: S) {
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
            FrameworkConnectionServiceProber.stateFrom(
                FrameworkConnectionProbeMeta(),
                FrameworkConnectionStatus.Error,
                FrameworkConnectionIssue.ConnectionFailed,
                systemSupported = systemSupported(),
            ),
        )
    }

    private fun inspect(service: S) {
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

    private fun trimmedFailure(
        base: FrameworkConnectionState,
        issue: FrameworkConnectionIssue,
    ): FrameworkConnectionState {
        val idle = base.copy(isUpdating = false, isRequestingScope = false)
        return idle.copy(status = FrameworkConnectionStatus.Error, issue = issue)
    }

    private fun multipleBinderState() =
        FrameworkConnectionServiceProber.stateFrom(
            FrameworkConnectionProbeMeta(),
            FrameworkConnectionStatus.Incompatible,
            FrameworkConnectionIssue.MultipleServices,
            systemSupported = systemSupported(),
        )
}

/**
 * 把整份设置推送给各宿主进程。
 *
 * 远程偏好里的提交才是权威值；广播只是让正在运行的进程立刻换内存配置。
 * 每笔写入都整份推送：宿主进程里跨进程 SharedPreferences 的变更监听不可靠，
 * 只推固定项会让诊断模式这类开关停在旧快照里。
 * 广播带发起者身份，接收方据此校验 UID；缺完整载荷时它们会回来重读远程偏好。
 *
 * @param appContext 发送广播使用的上下文。
 * @param targets 本次推送要覆盖的包名集合；每次推送时读取一次，取最新的作用域。
 */
internal class FrameworkConnectionSnapshotPusher(
    private val appContext: Context,
    private val targets: () -> Set<String>,
) {
    fun push(settings: ModuleSettingsSnapshot) {
        val options = BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle()
        val payload = Bundle()
        SettingsBridge.putMap(payload, SettingsBridge.encode(settings))
        payload.putString(ModulePreferences.EXTRA_PINNED_TARGETS, PinnedTargetCodec.encodeList(settings.pinnedTargets))
        payload.putBoolean(ModulePreferences.EXTRA_PINS_SAVED, settings.pinsSaved)
        payload.putBoolean(ModulePreferences.EXTRA_MODULE_ENABLED, settings.enabled)
        val action = ModulePreferences.ACTION_PINNED_TARGETS_CHANGED
        for (target in targets()) {
            val intent = Intent(action).setPackage(target).putExtras(payload)
            try {
                appContext.sendBroadcast(intent, null, options)
            } catch (ignored: RuntimeException) {
                // 目标进程不在，它下次启动会主动来取整份快照。
            }
        }
    }
}

/**
 * 模块侧保存的「与框架的连接」快照。
 *
 * 所有字段都是值语义：每次状态迁移构造一份新的，Compose 侧直接比较即可。
 */
@Immutable
internal data class FrameworkConnectionState(
    val status: FrameworkConnectionStatus = FrameworkConnectionStatus.Waiting,
    /**
     * 框架服务已绑定，且能力探测（远程偏好 + 作用域申请）通过。
     *
     * 它不代表已有进程加载了模块；「是否真的生效」由 [status] 表达。
     */
    val serviceAvailable: Boolean = false,
    val frameworkName: String? = null,
    val frameworkVersion: String? = null,
    val apiVersion: Int? = null,
    val settings: ModuleSettingsSnapshot = ModuleSettingsSnapshot(),
    val grantedScopes: Set<String> = emptySet(),
    /** LSPosed 里本模块的完整作用域包名（用于重启所有作用域，含 system 伪条目）。 */
    val moduleScopes: Set<String> = emptySet(),
    /** 当前正在运行、已加载本模块的作用域包名（不含 system_server，用于确定需要重启的进程）。 */
    val runningScopePackages: Set<String> = emptySet(),
    /**
     * 当前系统是否为受支持系统（ColorOS 15/16/17 为 true；非 ColorOS 为 false）。
     *
     * 由仓库按 ColorOsPlatform 的实际检测结果写入，是界面所有可改选项与写入门禁的统一总闸：
     * 非 ColorOS 时 settingsEditable / canChangeSettings / canRequestScope 全部为 false，
     * 各设置页沿用原有 enabled = state.settingsEditable 链路即可整体置灰，不会漏项；
     * ColorOS 15/16/17 保持 true，版本特定限制仍由 ColorOsSupportPolicy 单独判定。
     */
    val systemSupported: Boolean = true,
    val isUpdating: Boolean = false,
    val isRequestingScope: Boolean = false,
    val issue: FrameworkConnectionIssue? = null,
    /** 仅给底角编辑页预览，绝不并入落盘/推送的 settings。 */
    val pendingPins: List<PinnedEdit> = emptyList(),
) {
    val pinsEditable: Boolean
        get() = settingsEditable && issue != FrameworkConnectionIssue.WriteFailed &&
            settings.enabled && settings.radialInteractionEnabled

    val previewPins: ModuleSettingsSnapshot
        get() = pendingPins.fold(settings) { snapshot, edit -> edit.applyTo(snapshot) }

    fun enqueuePin(edit: PinnedEdit): FrameworkConnectionState {
        if (!pinsEditable) return this
        val preview = previewPins
        if (edit.applyTo(preview) == preview) return this
        return copy(pendingPins = pendingPins + edit)
    }

    fun finishPin(edit: PinnedEdit): FrameworkConnectionState =
        if (edit !in pendingPins) this else copy(pendingPins = pendingPins - edit)

    fun withoutPendingPins(): FrameworkConnectionState =
        if (pendingPins.isEmpty()) this else copy(pendingPins = emptyList())

    fun withPinsFrom(current: FrameworkConnectionState): FrameworkConnectionState =
        if (current.pendingPins.isEmpty() || !pinsEditable) withoutPendingPins()
        else copy(pendingPins = current.pendingPins)

    /** 还没拿到的必需作用域。 */
    val missingScopes: Set<String>
        get() = REQUIRED_SCOPES.minus(grantedScopes)

    private val scopeReplySettled: Boolean
        get() = !isRequestingScope

    private val scopesAllGranted: Boolean
        get() = missingScopes.isEmpty()

    /**
     * 写入门禁：已连接，或诊断模式打开且框架服务可用。
     *
     * 诊断模式放开的只有「必须有已注入进程」这一条：模块更新后进程还跑着旧代码，
     * 状态会停在 Waiting；此时仍允许把配置写进框架远程偏好，重启后全部生效。
     * 作用域仍要求齐全——缺作用域时写入根本到不了目标进程，放宽没有意义。
     *
     * 这里只管「能不能写」；代码本身不能热更新，所以文案只能说
     * 「更新后可直接改配置，重启后全部生效」。
     */
    private val writeAllowed: Boolean
        get() = systemSupported && (
            status == FrameworkConnectionStatus.Connected ||
                (settings.verboseLogEnabled && serviceAvailable)
        )

    /** 完整门禁：写入进行中会挡住下一次写入。 */
    val canChangeSettings: Boolean
        get() = writeAllowed && !isUpdating && scopeReplySettled && scopesAllGranted

    /**
     * 控件可用性：与 [canChangeSettings] 的差别是忽略 [isUpdating]。
     *
     * 每笔写入都会短暂置起 isUpdating，若控件跟着变灰，整页开关会在同一帧内集体失效再恢复，
     * 表现为页面抖动一次。写入本身在单线程队列里串行，不靠禁用交互来防重。
     */
    val settingsEditable: Boolean
        get() = writeAllowed && scopeReplySettled && scopesAllGranted

    /** 申请作用域只要求服务可用，不要求已有进程注入模块；非 ColorOS 同样禁用。 */
    val canRequestScope: Boolean
        get() = systemSupported &&
            serviceAvailable &&
            !isUpdating &&
            scopeReplySettled &&
            missingScopes.isNotEmpty()

    companion object {
        /** 必须被授权的三个作用域，顺序即申请单与诊断页的展示顺序。 */
        val REQUIRED_SCOPES: Set<String> = linkedSetOf(
            KnownPackages.SYSTEM, KnownPackages.LAUNCHER, KnownPackages.SIDEBAR,
        )
    }
}

internal enum class FrameworkConnectionStatus {
    Waiting, Connected, Incompatible, Error,
}

internal enum class FrameworkConnectionIssue {
    ServiceApiTooOld, RemoteCapabilityMissing, SystemCapabilityMissing,
    MultipleServices, ConnectionFailed, WriteFailed, ScopeRequestFailed,
}

/**
 * 模块应用侧的重启所有作用域客户端。
 *
 * - 探测 / 重启请求：显式广播发给各作用域包，附带 share identity 让目标进程校验发送者 UID；
 * - 回执接收：动态注册的导出接收器，只接受当前作用域包对应 UID 的回执；
 * - SystemUI 兜底：模块更新后 SystemUI 主进程可能还没有新版接收器，
 *   此时启动 SystemUI 导出的辅助 Activity（独立子进程加载新版模块）代发同 UID 重启广播；
 *   旧版桌面无 hook 时也由同一辅助进程直接停止桌面进程，由系统自动重新拉起。
 */
internal class ScopeRestartClient(private val context: Context) {
    internal data class Ack(
        val packageName: String,
        val requestId: Long,
        val kind: String,
        val pid: Int,
        val accepted: Boolean,
    )

    private var listener: ((Ack) -> Unit)? = null
    private var allowedPackages: () -> Set<String> = { emptySet() }
    private var registered = false

    private val receiver =
        object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                if (intent?.action != ScopeRestartProtocol.ACTION_ACK) return
                val senderUid = runCatching { sentFromUid }.getOrNull() ?: -1
                val senderPackages =
                    runCatching {
                        context.packageManager.getPackagesForUid(senderUid)?.toList()
                    }.getOrNull()
                val allowed = allowedPackages()
                val senderPackage =
                    senderPackages?.firstOrNull { pkg ->
                        pkg in allowed &&
                            ScopeRestartPolicy.isTrustedSender(senderUid, senderPackages, pkg)
                    } ?: return
                val kind = intent.getStringExtra(ScopeRestartProtocol.EXTRA_KIND) ?: return
                val ack =
                    Ack(
                        packageName = senderPackage,
                        requestId =
                            intent.getLongExtra(ScopeRestartProtocol.EXTRA_REQUEST_ID, 0L),
                        kind = kind,
                        pid = intent.getIntExtra(ScopeRestartProtocol.EXTRA_TARGET_PID, -1),
                        accepted =
                            intent.getBooleanExtra(ScopeRestartProtocol.EXTRA_ACCEPTED, false),
                    )
                listener?.invoke(ack)
            }
        }

    fun register(allowed: () -> Set<String>, onAck: (Ack) -> Unit): Boolean {
        allowedPackages = allowed
        listener = onAck
        if (registered) return true
        registered =
            runCatching {
                context.registerReceiver(
                    receiver,
                    IntentFilter(ScopeRestartProtocol.ACTION_ACK),
                    Context.RECEIVER_EXPORTED,
                )
                true
            }.getOrDefault(false)
        if (!registered) listener = null
        return registered
    }

    fun unregister() {
        listener = null
        if (!registered) return
        registered = false
        runCatching { context.unregisterReceiver(receiver) }
    }

    fun probe(packageName: String, requestId: Long): Boolean =
        send(ScopeRestartProtocol.ACTION_PROBE, packageName, requestId)

    fun requestRestart(packageName: String, requestId: Long): Boolean =
        send(ScopeRestartProtocol.ACTION_RESTART, packageName, requestId)

    /** 启动 SystemUI 辅助 Activity，让新拉起的 SystemUI 子进程用新版模块代码重启 SystemUI 主进程。 */
    fun startSystemUiHelper(): Boolean =
        startHelper { putExtra(ScopeRestartProtocol.EXTRA_SYSTEM_UI_HELPER, true) }

    /** 启动 SystemUI 辅助 Activity，让新拉起的 SystemUI 子进程强制重启旧版桌面并重新拉起桌面进程。 */
    fun startLauncherHelper(packageName: String): Boolean =
        startHelper {
            putExtra(ScopeRestartProtocol.EXTRA_HELPER_TARGET_PACKAGE, packageName)
        }

    private fun startHelper(configure: Intent.() -> Unit): Boolean {
        val component =
            resolveHelperActivity()
                ?: run {
                    ModuleLog.warn("SYSTEM_UI_HELPER_ACTIVITY_UNAVAILABLE")
                    return false
                }
        return runCatching {
                val intent =
                    Intent(ScopeRestartProtocol.ACTION_SYSTEM_UI_HELPER)
                        .setComponent(component)
                        .addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or
                                Intent.FLAG_ACTIVITY_NO_ANIMATION or
                                Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS,
                        )
                        .apply(configure)
                context.startActivity(intent)
            }
            .onSuccess {
                ModuleLog.debug(ModuleLog.TAG) {
                    "SYSTEM_UI_HELPER_STARTED_" + component.className
                }
            }
            .onFailure {
                ModuleLog.warn("SYSTEM_UI_HELPER_START_FAILED_" + component.className, it)
            }
            .isSuccess
    }

    /**
     * 找一个当前真正可启动的 SystemUI 辅助 Activity：
     * 必须是导出、已启用、无权限要求、且运行在 SystemUI 独立子进程里的组件；
     * 主进程组件不会加载未运行的新模块（主进程还是旧代码），不能作为辅助入口。
     */
    private fun resolveHelperActivity(): ComponentName? {
        val pm = context.packageManager
        for (className in ScopeRestartProtocol.SYSTEM_UI_HELPER_ACTIVITIES) {
            val component =
                ComponentName(ScopeRestartProtocol.SYSTEM_UI_PACKAGE, className)
            val info =
                runCatching { pm.getActivityInfo(component, 0) }.getOrNull() ?: continue
            if (!info.exported || !info.enabled) continue
            if (!info.permission.isNullOrEmpty()) continue
            val processName = info.processName
            if (
                processName.isNullOrBlank() ||
                    processName == ScopeRestartProtocol.SYSTEM_UI_PACKAGE
            ) {
                continue
            }
            val probe =
                Intent(ScopeRestartProtocol.ACTION_SYSTEM_UI_HELPER)
                    .setComponent(component)
            if (pm.resolveActivity(probe, 0) == null) continue
            return component
        }
        return null
    }

    private fun send(action: String, packageName: String, requestId: Long): Boolean =
        runCatching {
            val intent =
                Intent(action)
                    .setPackage(packageName)
                    .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                    .putExtra(ScopeRestartProtocol.EXTRA_REQUEST_ID, requestId)
            val options =
                BroadcastOptions.makeBasic()
                    .setShareIdentityEnabled(true)
                    .toBundle()
            context.sendBroadcast(intent, null, options)
            true
        }.getOrDefault(false)
}
