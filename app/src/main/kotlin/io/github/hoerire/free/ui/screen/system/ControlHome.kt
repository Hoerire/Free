package io.github.hoerire.free.ui.screen.system

import android.content.ActivityNotFoundException
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import io.github.hoerire.free.BuildConfig
import io.github.hoerire.free.R
import io.github.hoerire.free.framework.FrameworkConnectionIssue
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.framework.FrameworkConnectionStatus
import io.github.hoerire.free.framework.ScopeRestartClient
import io.github.hoerire.free.logic.settings.ScopeRestartBlock
import io.github.hoerire.free.logic.settings.ScopeRestartPolicy
import io.github.hoerire.free.platform.coloros.core.DeviceVersionInfo
import io.github.hoerire.free.platform.coloros.core.deviceVersions
import io.github.hoerire.free.theme.FreeText
import io.github.hoerire.free.theme.FreeUI
import io.github.hoerire.free.ui.component.ArrowPreference
import io.github.hoerire.free.ui.component.BasicComponent
import io.github.hoerire.free.ui.component.FreeIcons
import io.github.hoerire.free.ui.component.HomeScaffold
import io.github.hoerire.free.ui.component.PreferenceIcon
import io.github.hoerire.free.ui.component.PreferenceOfficialIcon
import io.github.hoerire.free.ui.component.PreferenceVectorIcon
import io.github.hoerire.free.ui.component.SupportNoticeRow
import io.github.hoerire.free.ui.component.SwitchPreference
import io.github.hoerire.free.update.UpdateState
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 主页内容：标题由 [HomeScaffold] 提供，条目按模块与框架状态、排除列表、反馈、版本信息和关于依次排列。 */
@Composable
internal fun ControlHomeCard(
    state: FrameworkConnectionState,
    systemSupported: Boolean,
    systemUnsupported: Boolean,
    featuresEnabled: Boolean,
    waitingForConnection: Boolean,
    onModuleEnabledChange: (Boolean) -> Unit,
    onRequestScopes: () -> Unit,
    onNavigateToBlacklist: () -> Unit,
    onNavigateToAbout: () -> Unit,
) {
    val info by produceState(initialValue = deviceVersions.cachedOrFallback()) {
        value = withContext(Dispatchers.IO) { versionInfo() }
    }
    val uriHandler = LocalUriHandler.current
    Column(modifier = Modifier.fillMaxWidth()) {
        // 非 ColorOS 系统在主页直接提示「系统不支持」；ColorOS 不提示。
        if (systemUnsupported) {
            SupportNoticeRow(
                title = stringResource(R.string.system_unsupported_title),
                summary = stringResource(R.string.system_unsupported_summary),
            )
        }
        RuntimeSettings(
            state = state,
            waitingForConnection = waitingForConnection,
            onModuleEnabledChange = onModuleEnabledChange,
            onRequestScopes = onRequestScopes,
        )
        // 「排除列表」决定模块对哪些应用整体停用，与模块状态同属一层，因此紧跟「框架服务」。
        ArrowPreference(
            title = stringResource(R.string.blacklist_title),
            summary = stringResource(R.string.blacklist_summary),
            onClick = onNavigateToBlacklist,
            enabled = featuresEnabled,
            startAction = { PreferenceIcon(FreeIcons.Block, featuresEnabled) },
        )
        BasicComponent(
            title = stringResource(R.string.about_feedback_title),
            summary = stringResource(R.string.about_feedback_summary),
            // 只保留 QQ 原图的企鹅轮廓，按当前主题的系统蓝着色。
            startAction = { PreferenceVectorIcon(R.drawable.ic_feedback_qq_silhouette) },
            enabled = systemSupported,
            onClick = {
                try {
                    uriHandler.openUri(FEEDBACK_GROUP_URL)
                } catch (_: IllegalArgumentException) {
                } catch (_: ActivityNotFoundException) {
                }
            },
        )
        BasicComponent(
            title = stringResource(R.string.software_version_title),
            summary = BuildConfig.VERSION_NAME,
            // 用户指定：换参考图中间的双层圆环 i 图标，原图炭黑（浅 #282C35 / 深 #E6E9EF），不用系统蓝。
            startAction = { PreferenceIcon(FreeIcons.SoftwareVersion, tintOverride = FreeUI.colors.iconInk) },
        )
        BasicComponent(
            title = stringResource(R.string.device_name_title),
            summary = info.model,
            // 官方「关于本机」图标（提取自 ColorOS 系统设置 Settings.apk），与下方「系统版本」图标区分。
            startAction = { PreferenceOfficialIcon(R.drawable.ic_device_name_about_phone) },
        )
        BasicComponent(
            title = stringResource(R.string.system_version_title),
            summary = info.colorOs,
            // 用户指定：换参考图右侧的圆角方框图标，与「软件版本」统一原图炭黑；
            // 只覆盖这一行，不改 FreeIcons.SystemUpdate 的全局映射（「有新版本」行仍是橙色）。
            startAction = { PreferenceIcon(FreeIcons.SystemVersion, tintOverride = FreeUI.colors.iconInk) },
        )
        BasicComponent(
            title = stringResource(R.string.kernel_version_title),
            summary = info.kernel,
            startAction = { PreferenceIcon(FreeIcons.Memory) },
        )
        ArrowPreference(
            title = stringResource(R.string.about_app_title),
            summary = stringResource(R.string.about_entry_summary),
            onClick = onNavigateToAbout,
            startAction = { PreferenceIcon(FreeIcons.Info) },
        )
    }
}

/** 「启用模块」开关、框架服务与「模块作用域」入口：配置能否写入取决于这里的连接结果。 */
@Composable
internal fun RuntimeSettings(
    state: FrameworkConnectionState,
    waitingForConnection: Boolean,
    onModuleEnabledChange: (Boolean) -> Unit,
    onRequestScopes: () -> Unit,
) {
    val presentation = frameworkPresentation(state)
    // 写入配置期间不切换摘要文案：改用更短的文案会改变该行行数，整页高度随之跳动。
    val moduleSummary =
        when {
            // 「诊断模式」开启时优先显示这条，不等下次更新或重启；连接状态不影响这条文案。
            state.settings.verboseLogEnabled ->
                stringResource(R.string.module_enabled_summary_diagnostic)
            state.status == FrameworkConnectionStatus.Waiting && state.serviceAvailable ->
                stringResource(R.string.module_enabled_summary_process_waiting)
            !state.canChangeSettings && state.status != FrameworkConnectionStatus.Connected ->
                stringResource(R.string.module_enabled_summary_waiting)
            state.missingScopes.isNotEmpty() -> stringResource(R.string.module_enabled_summary_scope)
            state.settings.enabled -> stringResource(R.string.module_enabled_summary_on)
            else -> stringResource(R.string.module_enabled_summary_off)
        }
    // 等待连接（Waiting）时「启用模块」与「排除列表」一律强制置灰，诊断模式也不例外；
    // 诊断模式的临时编辑只适用于其它设置项（它们仍只由 settingsEditable 控制）。
    val moduleEditable = state.settingsEditable && !waitingForConnection
    // 「模块作用域」的授权申请只依赖框架服务，等待注入进程时也必须可操作。
    val showScopeAction = state.serviceAvailable && state.missingScopes.isNotEmpty()
    SwitchPreference(
        checked = state.settings.enabled,
        onCheckedChange = onModuleEnabledChange,
        title = stringResource(R.string.module_enabled_title),
        summary = moduleSummary,
        enabled = moduleEditable,
        startAction = {
            PreferenceIcon(FreeIcons.PowerSettingsNew, moduleEditable)
        },
    )
    BasicComponent(
        title = stringResource(R.string.framework_service_title),
        summary = presentation.summary,
        onClick = null,
        enabled = !waitingForConnection,
        startAction = { PreferenceIcon(FreeIcons.Extension, enabled = !waitingForConnection) },
        endActions = {
            FreeText(
                text = presentation.label,
                color = if (waitingForConnection) {
                    FreeUI.colors.labelTertiary
                } else {
                    FreeUI.colors.labelSecondary
                },
                style = FreeUI.textStyles.bodyS,
            )
        },

    )
    AnimatedVisibility(visible = showScopeAction) {
        ArrowPreference(
            title = stringResource(R.string.scope_title),
            summary =
                if (state.isRequestingScope) stringResource(R.string.scope_requesting)
                else if (state.issue == FrameworkConnectionIssue.ScopeRequestFailed) {
                    stringResource(R.string.scope_request_failed)
                } else {
                    stringResource(
                        R.string.scope_missing,
                        state.missingScopes.joinToString(" · "),
                    )
                },
            onClick = onRequestScopes,
            enabled = state.canRequestScope,
            startAction = { PreferenceIcon(FreeIcons.AccountTree, state.canRequestScope) },
        )
    }
}

@Composable
private fun frameworkPresentation(state: FrameworkConnectionState): FrameworkPresentation =
    when (state.status) {
        FrameworkConnectionStatus.Waiting -> FrameworkPresentation(stringResource(R.string.framework_status_waiting), stringResource(R.string.framework_waiting_summary))
        FrameworkConnectionStatus.Connected -> {
            val unknown = stringResource(R.string.framework_unknown_value)
            FrameworkPresentation(
                stringResource(R.string.framework_status_connected),
                stringResource(
                    R.string.framework_connected_summary,
                    state.frameworkName ?: unknown,
                    state.frameworkVersion ?: unknown,
                    state.apiVersion?.toString() ?: unknown,
                ),
            )
        }
        FrameworkConnectionStatus.Incompatible -> FrameworkPresentation(stringResource(R.string.framework_status_incompatible), stringResource(state.issue.incompatibleSummary()))
        FrameworkConnectionStatus.Error -> FrameworkPresentation(stringResource(R.string.framework_status_error), stringResource(state.issue.errorSummary()))
    }

@StringRes
private fun FrameworkConnectionIssue?.incompatibleSummary(): Int =
    when (this) {
        FrameworkConnectionIssue.ServiceApiTooOld -> R.string.framework_api_too_old_summary
        FrameworkConnectionIssue.RemoteCapabilityMissing -> R.string.framework_remote_missing_summary
        FrameworkConnectionIssue.SystemCapabilityMissing -> R.string.framework_system_missing_summary
        FrameworkConnectionIssue.MultipleServices -> R.string.framework_multiple_services_summary
        else -> R.string.framework_connection_failed_summary
    }

@StringRes
private fun FrameworkConnectionIssue?.errorSummary(): Int =
    when (this) {
        FrameworkConnectionIssue.WriteFailed -> R.string.framework_write_failed_summary
        else -> R.string.framework_connection_failed_summary
    }

private data class FrameworkPresentation(val label: String, val summary: String)

/**
 * 主页：顶栏显示大标题，点击大标题打开「重启所有作用域」确认弹窗（保留原门禁/回执流程）。
 *
 * 重启流程的状态与回执通道都由本函数持有，确认弹窗与主页标题点击只接收参数：
 * 进行中标记、确认弹窗与标题点击因此读到同一份状态，不会各持一份而相互脱节。
 */
@Composable
internal fun ControlScreen(
    state: FrameworkConnectionState,
    update: UpdateState,
    onDismissUpdate: (String) -> Unit,
    onModuleEnabledChange: (Boolean) -> Unit,
    onRequestScopes: () -> Unit,
    onNavigateToBlacklist: () -> Unit,
    onNavigateToAbout: () -> Unit,
) {
    val context = LocalContext.current
    // 系统门禁与写入门禁统一由状态里的 systemSupported 提供：非 ColorOS 时所有可改选项置灰。
    val systemSupported = state.systemSupported
    val systemUnsupported = !systemSupported
    val restartClient = remember(context) { ScopeRestartClient(context) }
    val restartAcks = remember { Channel<ScopeRestartClient.Ack>(Channel.UNLIMITED) }
    val restartRequestIds = remember { AtomicLong(1L) }
    val restartScope = rememberCoroutineScope()
    var receiverReady by remember { mutableStateOf(false) }
    var showRestartConfirm by remember { mutableStateOf(false) }
    var restarting by remember { mutableStateOf(false) }
    val homePackages = remember(context) { queryHomePackages(context) }
    val restartableScopes =
        remember(state.moduleScopes, state.runningScopePackages, homePackages) {
            // 运行列表可能漏掉较早启动的旧版桌面进程：桌面（HOME/Launcher）始终作为目标。
            ScopeRestartPolicy.restartTargets(
                scopes = state.moduleScopes,
                runningScopes = state.runningScopePackages,
                homePackages = homePackages,
            )
        }
    val launcherPackages =
        remember(restartableScopes, homePackages) {
            ScopeRestartPolicy.launcherScopes(restartableScopes, homePackages)
        }
    val allowedScopePackages = rememberUpdatedState(restartableScopes.toSet())

    val restartReadiness =
        ScopeRestartPolicy.evaluate(
            serviceAvailable = state.serviceAvailable,
            moduleEnabled = state.settings.enabled,
            scopes = restartableScopes,
            requestInFlight = restarting,
        )

    val showRestartBlockedToast: (ScopeRestartBlock?) -> Unit = { block ->
        val resId = scopeRestartBlockMessage(block)
        if (resId != null) {
            Toast.makeText(context, resId, Toast.LENGTH_SHORT).show()
        }
    }

    DisposableEffect(restartClient) {
        receiverReady =
            restartClient.register(
                allowed = { allowedScopePackages.value },
                onAck = { restartAcks.trySend(it) },
            )
        onDispose {
            receiverReady = false
            restartClient.unregister()
        }
    }

    val onHomeTitleClick: () -> Unit = {
        if (restartReadiness.canRestart) {
            showRestartConfirm = true
        } else {
            showRestartBlockedToast(restartReadiness.block)
        }
    }

    val confirmRestart: () -> Unit = {
        showRestartConfirm = false
        if (ScopeRestartPolicy.acceptsRestart(confirmed = true, readiness = restartReadiness)) {
            if (!receiverReady) {
                Toast.makeText(context, R.string.scope_restart_failed, Toast.LENGTH_SHORT).show()
            } else {
                val packages = restartableScopes
                restarting = true
                Toast.makeText(
                    context,
                    R.string.scope_restart_in_progress,
                    Toast.LENGTH_SHORT,
                ).show()
                restartScope.launch {
                    val result = runScopeRestartFlow(
                        client = restartClient,
                        acks = restartAcks,
                        packages = packages,
                        launcherPackages = launcherPackages,
                        requestIds = restartRequestIds,
                    )
                    restarting = false
                    showScopeRestartResult(context, result)
                }
            }
        } else {
            showRestartBlockedToast(restartReadiness.block)
        }
    }

    // Waiting（模块刚更新、尚未重启）时强制置灰「启用模块」与「排除列表」两项，
    // 即使诊断模式下 settingsEditable 为 true 也不放行：这两项必须等框架重启后才生效。
    // 诊断模式的临时编辑只对其它设置项开放（仍由 settingsEditable 控制）。
    val waitingForConnection = state.status == FrameworkConnectionStatus.Waiting
    val featuresEnabled =
        state.settingsEditable && state.settings.enabled && !waitingForConnection

    Box(modifier = Modifier.fillMaxSize()) {
        HomeScaffold(
            title = stringResource(R.string.app_name),
            // 点击居中大标题「Free」打开重启所有作用域确认弹窗；非 ColorOS 不响应点击。
            onTitleClick = if (systemSupported) onHomeTitleClick else null,
            titleClickLabel =
                if (systemSupported) stringResource(R.string.scope_restart_label) else null,
            overlay = {
                UpdateOverlay(
                    update = update,
                    onDismissUpdate = onDismissUpdate,
                )
                ControlScopeRestartDialog(
                    show = showRestartConfirm,
                    onDismiss = { showRestartConfirm = false },
                    onConfirm = confirmRestart,
                )
            },
        ) {
            item(key = "home") {
                ControlHomeCard(
                    state = state,
                    systemSupported = systemSupported,
                    systemUnsupported = systemUnsupported,
                    featuresEnabled = featuresEnabled,
                    waitingForConnection = waitingForConnection,
                    onModuleEnabledChange = onModuleEnabledChange,
                    onRequestScopes = onRequestScopes,
                    onNavigateToBlacklist = onNavigateToBlacklist,
                    onNavigateToAbout = onNavigateToAbout,
                )
            }
        }
    }
}

/** 交流反馈：QQ 群邀请链接，点击后交给系统/QQ 打开。 */
internal const val FEEDBACK_GROUP_URL = "https://qm.qq.com/q/OrRJTQDcsw"

internal typealias VersionInfo = DeviceVersionInfo

/** 兼容原主页入口；首次读取可能调用 getprop 或读取内核版本，须在后台执行。 */
internal fun versionInfo(): VersionInfo = deviceVersions.load()
