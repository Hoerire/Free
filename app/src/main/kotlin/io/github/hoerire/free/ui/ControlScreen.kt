package io.github.hoerire.free.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.hoerire.free.BuildConfig
import io.github.hoerire.free.R
import io.github.hoerire.free.config.OutsideTapCloseMode
import io.github.hoerire.free.config.ScopeRestartProtocol
import io.github.hoerire.free.framework.FrameworkConnectionIssue
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.framework.FrameworkConnectionStatus
import io.github.hoerire.free.framework.ScopeRestartClient
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.logic.ScopeRestartBlock
import io.github.hoerire.free.logic.ScopeRestartPolicy
import io.github.hoerire.free.ui.component.ArrowPreference
import io.github.hoerire.free.ui.component.BasicComponent
import io.github.hoerire.free.ui.component.FreeAlertDialog
import io.github.hoerire.free.ui.component.FreeDialogButtonBar
import io.github.hoerire.free.ui.component.HomeScaffold
import io.github.hoerire.free.ui.component.PreferenceIcon
import io.github.hoerire.free.ui.component.SettingsGroup
import io.github.hoerire.free.ui.component.SliderRow
import io.github.hoerire.free.ui.component.SupportNoticeRow
import io.github.hoerire.free.ui.component.SwitchPreference
import io.github.hoerire.free.ui.theme.FreeUI
import io.github.hoerire.free.update.UpdateState
import kotlin.math.roundToInt
import io.github.hoerire.free.ui.component.FreeText
import io.github.hoerire.free.ui.component.FreeIcons
import io.github.hoerire.free.ui.component.FreeIconSpec
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 首页分组标题与状态卡文案。
 *
 * 直接写在文件里：本次改动范围仅限本文件，不新增字符串资源；应用目前也只有中文资源。
 * 日后若要把这些文案抽到 strings.xml，集中在这里替换即可。
 */

private const val SCOPE_RESTART_ACK_WINDOW_MS = 1_000L
private const val SCOPE_RESTART_PROBE_DELAY_MS = 800L
private const val SCOPE_RESTART_PROBE_INTERVAL_MS = 700L
private const val SCOPE_RESTART_PID_TIMEOUT_MS = 15_000L

private data class ScopeRestartResult(val completed: Int, val total: Int)

/**
 * 一次性重启所有可重启作用域，并等待新 PID 确认。
 *
 * 1. 向每个作用域包发显式重启广播；新版模块回执 accepted 后记录旧 PID；
 * 2. SystemUI 若在回执窗口内没有响应（更新后仍是旧版模块），启动其导出辅助 Activity，
 *    由 :tuner 进程（同 UID，已加载新版模块）触发 SystemUI 自带重启入口；
 * 3. 桌面（HOME/Launcher）同样需要真正重启：新版 hook 受理后 500ms 自行退出、由系统/SystemUI
 *    绑定自动拉起；旧版无 hook 时由同一辅助进程直接停止桌面包进程，由系统自动重新拉起；
 * 4. 对每个已受理的目标轮询探测，收到新 PID 回执才算完成；超时则计为未响应。
 */
private suspend fun runScopeRestartFlow(
    client: ScopeRestartClient,
    acks: Channel<ScopeRestartClient.Ack>,
    packages: List<String>,
    launcherPackages: Set<String>,
    requestIds: AtomicLong,
): ScopeRestartResult {
    while (acks.tryReceive().isSuccess) {
        // 清掉上一轮残留回执。
    }
    val expected = packages.toSet()
    ModuleLog.debug("Free") {
        "SCOPE_RESTART_TARGETS_" + packages.joinToString(",") +
            "_LAUNCHERS_" + launcherPackages.joinToString(",")
    }
    val restartIds = mutableMapOf<String, Long>()
    val oldPids = mutableMapOf<String, MutableSet<Int>>()
    val accepted = mutableSetOf<String>()
    val completed = mutableSetOf<String>()
    val failed = mutableSetOf<String>()
    for (pkg in packages) {
        val id = requestIds.getAndIncrement()
        restartIds[pkg] = id
        if (!client.requestRestart(pkg, id)) failed += pkg
    }
    val systemUi = ScopeRestartProtocol.SYSTEM_UI_PACKAGE
    val systemUiNeedsHelper = systemUi in expected && systemUi !in failed
    val ackWindowEnd = SystemClock.elapsedRealtime() + SCOPE_RESTART_ACK_WINDOW_MS
    while (SystemClock.elapsedRealtime() < ackWindowEnd) {
        val wait = (ackWindowEnd - SystemClock.elapsedRealtime()).coerceIn(1L, 100L)
        val ack = withTimeoutOrNull(wait) { acks.receive() } ?: continue
        if (ack.kind != ScopeRestartProtocol.KIND_RESTART) continue
        if (ack.packageName !in expected || ack.requestId != restartIds[ack.packageName]) continue
        if (ack.accepted) {
            accepted += ack.packageName
            if (ack.pid > 0) {
                oldPids.getOrPut(ack.packageName) { mutableSetOf() }.add(ack.pid)
            }
        } else {
            failed += ack.packageName
        }
    }
    // SystemUI 未回执（更新后仍是旧版模块）时才走导出辅助 Activity 兜底，
    // 避免新版 hook 已受理时再次触发 SystemUI 重启。
    val systemUiHelperWanted = systemUiNeedsHelper && systemUi !in accepted
    val helperLaunched = systemUiHelperWanted && client.startSystemUiHelper()
    if (systemUiHelperWanted) {
        ModuleLog.debug("Free") {
            "SCOPE_RESTART_SYSTEMUI_HELPER_" + if (helperLaunched) "STARTED" else "FAILED"
        }
    }
    val pollTargets = accepted.toMutableSet()
    // 无旧 PID 可比的兜底目标（旧版无 hook）：收到任意新进程探测回执即算完成。
    val directProbeTargets = mutableSetOf<String>()
    if (helperLaunched && systemUi in expected) {
        pollTargets += systemUi
        directProbeTargets += systemUi
    }
    val helperLaunchedLaunchers = mutableSetOf<String>()
    for (launcher in launcherPackages) {
        if (launcher !in expected) continue
        if (launcher in accepted) continue
        if (launcher in failed) continue
        // 旧版桌面没有新 hook：由辅助进程直接停止桌面进程，系统自动重新拉起新进程。
        val helperStarted = client.startLauncherHelper(launcher)
        ModuleLog.debug("Free") {
            "SCOPE_RESTART_LAUNCHER_HELPER_" +
                (if (helperStarted) "STARTED_" else "FAILED_") + launcher
        }
        if (helperStarted) {
            helperLaunchedLaunchers += launcher
        }
    }
    pollTargets += helperLaunchedLaunchers
    directProbeTargets += helperLaunchedLaunchers
    val pollDeadline = SystemClock.elapsedRealtime() + SCOPE_RESTART_PID_TIMEOUT_MS
    var nextProbe = SystemClock.elapsedRealtime() + SCOPE_RESTART_PROBE_DELAY_MS
    while (pollTargets.any { it !in completed } && SystemClock.elapsedRealtime() < pollDeadline) {
        val now = SystemClock.elapsedRealtime()
        if (now >= nextProbe) {
            for (pkg in pollTargets) {
                if (pkg in completed) continue
                client.probe(pkg, requestIds.getAndIncrement())
            }
            nextProbe = now + SCOPE_RESTART_PROBE_INTERVAL_MS
        }
        val wait =
            minOf(
                100L,
                (pollDeadline - now).coerceAtLeast(1L),
                (nextProbe - now).coerceAtLeast(1L),
            )
        val ack = withTimeoutOrNull(wait.coerceAtLeast(1L)) { acks.receive() } ?: continue
        if (ack.kind != ScopeRestartProtocol.KIND_PROBE) continue
        if (ack.packageName !in pollTargets || ack.pid <= 0) continue
        val olds = oldPids[ack.packageName]
        val isNew =
            when {
                !olds.isNullOrEmpty() -> ScopeRestartPolicy.isNewProcess(olds, ack.pid)
                ack.packageName in directProbeTargets -> true
                else -> false
            }
        if (isNew) completed += ack.packageName
    }
    return ScopeRestartResult(completed = completed.size, total = expected.size)
}

/** 手机名称、系统版本与内核版本：进页面时读一次，不随重组刷新。 */
private data class VersionInfo(
    val model: String,
    val colorOs: String,
    val kernel: String,
)

private fun versionInfo(): VersionInfo =
    VersionInfo(
        model = deviceModel(),
        colorOs = colorOsVersion(),
        kernel = kernelVersion(),
    )

/**
 * 内核版本。
 *
 * 优先取系统属性 `os.version`（等价于 `uname -r`）：应用进程读 `/proc/version`
 * 在部分 SELinux 策略下会被拒，之前显示空就是走的这条兜底。
 */
private fun kernelVersion(): String {
    System.getProperty("os.version")?.takeIf { it.isNotBlank() }?.let { return it }
    // 兜底也返回完整一行：内核串里带编译机与工具链信息，截断反而看不出区别。
    return runCatching {
        java.io.File("/proc/version").readText().lineSequence().firstOrNull().orEmpty()
            .ifBlank { "-" }
    }.getOrDefault("-")
}

/**
 * ColorOS 版本号。
 *
 * `Build.VERSION.RELEASE` 给的是安卓版本（17），用户要看的是系统版本（V17.0.0），
 * 所以读厂商属性；reflection 被隐藏 API 策略挡住时退回 getprop，最后才退回安卓版本。
 */
private fun colorOsVersion(): String {
    // 与系统「关于手机 → 版本信息」显示的是同一个值（PLQ110_17.0.1.200(CN01) 这种）。
    val vendor =
        readSystemProperty("ro.build.display.id")
            ?: readSystemProperty("ro.build.version.oplusrom")
            ?: readSystemProperty("ro.build.version.oplusrom.display")
    return vendor?.takeIf { it.isNotBlank() } ?: android.os.Build.VERSION.RELEASE
}

/**
 * 手机名称。
 *
 * ColorOS / 一加把机型名放在厂商属性里（`ro.vendor.oplus.market.name`，例如「一加 Ace 6」），
 * `Build.MODEL` 只有 PLQ110 这种代号；属性读不到时退回「厂商 + 型号」。
 */
private fun deviceModel(): String {
    val vendor =
        readSystemProperty("ro.vendor.oplus.market.name")
            ?: readSystemProperty("ro.product.marketname")
            ?: readSystemProperty("ro.oplus.product.marketname")
    if (!vendor.isNullOrBlank()) return vendor
    return (android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL).trim()
}

private fun readSystemProperty(key: String): String? {
    val reflected =
        runCatching {
            Class.forName("android.os.SystemProperties")
                .getMethod("get", String::class.java)
                .invoke(null, key) as? String
        }.getOrNull()
    if (!reflected.isNullOrBlank()) return reflected
    return runCatching {
        val process = Runtime.getRuntime().exec(arrayOf("getprop", key))
        process.inputStream.bufferedReader().use { it.readText().trim() }
            .takeIf { it.isNotEmpty() }
    }.getOrNull()
}

@Composable
internal fun ControlScreen(
    state: FrameworkConnectionState,
    update: UpdateState,
    onDismissUpdate: (String) -> Unit,
    onModuleEnabledChange: (Boolean) -> Unit,
    onCornerSidesChange: (Boolean, Boolean) -> Unit,
    onCornerTriggerRangeChange: (Int) -> Unit,
    onRadialHitRangeChange: (Int) -> Unit,
    onOutsideTapCloseModeChange: (OutsideTapCloseMode) -> Unit,
    onHandleSwipeUpToMiniEnabledChange: (Boolean) -> Unit,
    onPauseInLandscapeChange: (Boolean) -> Unit,
    onPauseInGameModeChange: (Boolean) -> Unit,
    onRequestScopes: () -> Unit,
    onNavigateToPinnedApps: () -> Unit,
    onNavigateToRadialSettings: () -> Unit,
    onNavigateToBlacklist: () -> Unit,
    onNavigateToZoomOptions: () -> Unit,
    onNavigateToNotifications: () -> Unit,
    onNavigateToSystemEnhance: () -> Unit,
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
    val homePackages =
        remember(context) {
            runCatching {
                val homeIntent =
                    Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_HOME) }
                context.packageManager
                    .queryIntentActivities(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
                    .mapNotNull { it.activityInfo?.packageName }
                    .toSet()
            }.getOrDefault(emptySet())
        }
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
        val resId =
            when (block) {
                ScopeRestartBlock.FrameworkUnavailable ->
                    R.string.scope_restart_block_framework
                ScopeRestartBlock.ModuleDisabled ->
                    R.string.scope_restart_block_disabled
                ScopeRestartBlock.NoScopes ->
                    R.string.scope_restart_block_no_scopes
                ScopeRestartBlock.RequestInFlight ->
                    R.string.scope_restart_in_progress
                null -> null
            }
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
                    when {
                        ScopeRestartPolicy.isAllRestarted(result.completed, result.total) ->
                            Toast.makeText(
                                context,
                                R.string.scope_restart_done,
                                Toast.LENGTH_SHORT,
                            ).show()
                        result.completed > 0 ->
                            Toast.makeText(
                                context,
                                context.getString(
                                    R.string.scope_restart_partial,
                                    result.completed,
                                ),
                                Toast.LENGTH_SHORT,
                            ).show()
                        else ->
                            Toast.makeText(
                                context,
                                R.string.scope_restart_failed,
                                Toast.LENGTH_SHORT,
                            ).show()
                    }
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
            // 重启全部作用域属于可操作入口：非 ColorOS 时标题不再响应点击。
            onTitleClick = if (systemSupported) onHomeTitleClick else null,
            titleClickLabel =
                if (systemSupported) stringResource(R.string.scope_restart_label) else null,
            overlay = {
                UpdateOverlay(
                    update = update,
                    onDismissUpdate = onDismissUpdate,
                )
                FreeAlertDialog(
                    show = showRestartConfirm,
                    title = stringResource(R.string.scope_restart_title),
                    onDismissRequest = { showRestartConfirm = false },
                ) {
                    FreeText(
                        text = stringResource(R.string.scope_restart_message),
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp),
                        style = FreeUI.textStyles.bodyS,
                        color = FreeUI.colors.labelSecondary,
                    )
                    Spacer(Modifier.height(12.dp))
                    FreeDialogButtonBar(
                        negativeText = stringResource(R.string.scope_restart_cancel),
                        onNegative = { showRestartConfirm = false },
                        positiveText = stringResource(R.string.scope_restart_confirm),
                        onPositive = confirmRestart,
                    )
                }
            },
        ) {
            // 首页整页只有一张卡：模块状态、排除列表与版本信息并在一起，
            // 不再拆成两张卡——两张卡之间那道间距在浅色主题下只会显得突兀。
            // 连接状态在「框架服务」行里显示。
            item(key = "home") {
                val info = remember { versionInfo() }
                val uriHandler = LocalUriHandler.current
                SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                    // 非 ColorOS 系统直接在首页明确提示「系统不支持」；ColorOS 15/16/17 不提示。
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
                    // 排除列表是「模块对哪些应用整体停用」，跟状态是同一层，放框架服务下面。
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
                        startAction = { PreferenceIcon(FreeIcons.Forum, systemSupported) },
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
                        startAction = { PreferenceIcon(FreeIcons.Inventory2) },
                    )
                    BasicComponent(
                        title = stringResource(R.string.device_name_title),
                        summary = info.model,
                        // 手机形状：与下面「系统版本」（SystemUpdate）区分开。
                        startAction = { PreferenceIcon(FreeIcons.PhoneAndroid) },
                    )
                    BasicComponent(
                        title = stringResource(R.string.system_version_title),
                        summary = info.colorOs,
                        startAction = { PreferenceIcon(FreeIcons.SystemUpdate) },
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
        }
    }
}

/** 模块总开关与框架连接状态：配置能否写入取决于这里的连接结果。 */
@Composable
private fun RuntimeSettings(
    state: FrameworkConnectionState,
    waitingForConnection: Boolean,
    onModuleEnabledChange: (Boolean) -> Unit,
    onRequestScopes: () -> Unit,
) {
    val presentation = frameworkPresentation(state)
    // 写入配置期间不切换文案：isUpdating 只用于禁用交互。
    // 换个更短的文案会让该行行数变化，整页高度随之跳动。
    val moduleSummary =
        when {
            // 诊断模式一开就报这条，不等下次更新/重启；连接状态不该影响这段文案。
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
    // 作用域申请只依赖框架服务，等待注入进程时也必须可操作。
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

/**
 * 带确认时机的整数滑条行。
 *
 * 名字里的 Dp 是历史原因：参数是「整数 + 区间 + 钳位函数」，单位由调用方决定——
 * 尺寸项用默认的 `dp` 文案，时长项传 [valueUnitRes]（如 `%1$d ms`），数量类传
 * `showDpUnit = false`。拖动只走 [onPreviewChange]，抬手才 [onCommit]。
 */
@Composable
internal fun RemoteDpSliderPreference(
    icon: FreeIconSpec,
    confirmedValue: Int,
    isUpdating: Boolean,
    enabled: Boolean,
    title: String,
    summary: String,
    /** 数值区间与钳位：单位由调用方约定，见函数注释。 */
    minDp: Int,
    maxDp: Int,
    coerceDp: (Int) -> Int,
    onPreviewChange: (Int?) -> Unit,
    onCommit: (Int) -> Unit,
    /** false 时只显示数值，不带 dp 单位（用于「个数」这类非尺寸项）。 */
    showDpUnit: Boolean = true,
    /** 单位文案资源（如 `%1$d ms`）：给定时优先于 [showDpUnit]，用于非 dp 的数值项。 */
    valueUnitRes: Int? = null,
) {
    var draftValue by remember { mutableFloatStateOf(coerceDp(confirmedValue).toFloat()) }
    var pressed by remember { mutableStateOf(false) }
    LaunchedEffect(confirmedValue, isUpdating, enabled) {
        if (!enabled && pressed) {
            pressed = false
            onPreviewChange(null)
        }
        if (!pressed && !isUpdating) draftValue = coerceDp(confirmedValue).toFloat()
    }
    val commit =
        {
            onPreviewChange(null)
            val committed = coerceDp(draftValue.roundToInt())
            draftValue = committed.toFloat()
            if (committed != confirmedValue) onCommit(committed)
        }
    val latestCommit by rememberUpdatedState(commit)
    // Initial 阶段只观察不消费；按下才允许改值，抬手才提交。
    Box(
        modifier =
            Modifier.pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.type == PointerEventType.Press) {
                            pressed = true
                        } else if (pressed && event.changes.none { it.pressed }) {
                            // 抬手或被系统手势打断都算结束，避免按下状态卡住。
                            pressed = false
                            latestCommit()
                        }
                    }
                }
            },
    ) {
        SliderRow(
            title = title,
            summary = summary,
            value = draftValue,
            valueRange = minDp.toFloat()..maxDp.toFloat(),
            onValueChange = { value ->
                // 只认真实按下时的回调。滑条在数值同步时也会推送数值，
                // 将那些帧误判为拖动会写入配置，导致数值持续漂移。
                if (pressed) {
                    draftValue = value.coerceIn(minDp.toFloat(), maxDp.toFloat())
                    onPreviewChange(coerceDp(draftValue.roundToInt()))
                }
            },
            onValueChangeFinished = {},
            valueText =
                when {
                    valueUnitRes != null ->
                        stringResource(valueUnitRes, coerceDp(draftValue.roundToInt()))
                    showDpUnit ->
                        stringResource(R.string.dp_value, coerceDp(draftValue.roundToInt()))
                    else -> coerceDp(draftValue.roundToInt()).toString()
                },
            icon = { PreferenceIcon(icon, enabled) },
            enabled = enabled,
        )
    }
}

@Composable
internal fun CornerRangePreview(
    rangeDp: Int,
    leftEnabled: Boolean,
    rightEnabled: Boolean,
) {
    val activeColor = FreeUI.colors.primary
    val inactiveColor = FreeUI.colors.labelSecondary
    Canvas(modifier = Modifier.fillMaxSize()) {
        val radius = rangeDp.dp.toPx()
        val arcSize = Size(radius * 2f, radius * 2f)
        val strokeWidth = 2.dp.toPx()
        val dash = PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(), 5.dp.toPx()))

        fun drawCorner(startAngle: Float, topLeft: Offset, enabled: Boolean) {
            val color = if (enabled) activeColor else inactiveColor
            drawArc(
                color = color.copy(alpha = if (enabled) 0.22f else 0.08f),
                startAngle = startAngle,
                sweepAngle = 90f,
                useCenter = true,
                topLeft = topLeft,
                size = arcSize,
            )
            drawArc(
                color = color.copy(alpha = if (enabled) 0.82f else 0.30f),
                startAngle = startAngle,
                sweepAngle = 90f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokeWidth, pathEffect = dash),
            )
        }

        drawCorner(
            startAngle = 270f,
            topLeft = Offset(-radius, size.height - radius),
            enabled = leftEnabled,
        )
        drawCorner(
            startAngle = 180f,
            topLeft = Offset(size.width - radius, size.height - radius),
            enabled = rightEnabled,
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

internal const val OWN_REPO_URL = "https://github.com/Hoerire/Free"

/** 交流反馈：QQ 群邀请链接，点击后交给系统/QQ 打开。 */
internal const val FEEDBACK_GROUP_URL = "https://qm.qq.com/q/OrRJTQDcsw"

internal val ScreenHorizontalMargin = 12.dp
internal val ScreenContentMaxWidth = 600.dp
