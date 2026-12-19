package io.github.hoerire.free.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.hoerire.free.R
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.framework.FrameworkConnectionStatus
import io.github.hoerire.free.framework.ScopeRestartClient
import io.github.hoerire.free.logic.ScopeRestartBlock
import io.github.hoerire.free.logic.ScopeRestartPolicy
import io.github.hoerire.free.ui.component.HomeScaffold
import io.github.hoerire.free.update.UpdateState
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * 首页：标题是「重启所有作用域」的入口，正文只有一张卡片。
 *
 * 重启流程的状态与回执通道都由本函数持有，确认弹窗与首页卡片只接收参数：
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
            // 重启全部作用域属于可操作入口：非 ColorOS 时标题不再响应点击。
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
