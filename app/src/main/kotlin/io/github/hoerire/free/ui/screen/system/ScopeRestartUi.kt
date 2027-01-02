package io.github.hoerire.free.ui.screen.system

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.hoerire.free.R
import io.github.hoerire.free.config.ScopeRestartProtocol
import io.github.hoerire.free.framework.ScopeRestartClient
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.logic.settings.ScopeRestartBlock
import io.github.hoerire.free.logic.settings.ScopeRestartPolicy
import io.github.hoerire.free.theme.FreeText
import io.github.hoerire.free.theme.FreeTokens
import io.github.hoerire.free.theme.FreeUI
import io.github.hoerire.free.ui.component.FreeAlertDialog
import io.github.hoerire.free.ui.component.FreeDialogButtonBar
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 「重启所有作用域」执行前的确认弹窗：重启会中断全部模块作用域进程，先确认再执行。
 */
@Composable
internal fun ControlScopeRestartDialog(
    show: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    FreeAlertDialog(
        show = show,
        title = stringResource(R.string.scope_restart_title),
        onDismissRequest = onDismiss,
    ) {
        FreeText(
            text = stringResource(R.string.scope_restart_message),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = FreeTokens.pageHorizontal),
            style = FreeUI.textStyles.bodyM,
            color = FreeUI.colors.labelSecondary,
        )
        Spacer(Modifier.height(12.dp))
        FreeDialogButtonBar(
            negativeText = stringResource(R.string.scope_restart_cancel),
            onNegative = onDismiss,
            positiveText = stringResource(R.string.scope_restart_confirm),
            onPositive = onConfirm,
        )
    }
}

private const val SCOPE_RESTART_ACK_WINDOW_MS = 1_000L
private const val SCOPE_RESTART_PROBE_DELAY_MS = 800L
private const val SCOPE_RESTART_PROBE_INTERVAL_MS = 700L
private const val SCOPE_RESTART_PID_TIMEOUT_MS = 15_000L

/** 重启全部作用域的结果：[completed] 为已确认拿到新 PID 的目标数，[total] 为目标总数。 */
internal data class ScopeRestartResult(val completed: Int, val total: Int)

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
internal suspend fun runScopeRestartFlow(
    client: ScopeRestartClient,
    acks: Channel<ScopeRestartClient.Ack>,
    packages: List<String>,
    launcherPackages: Set<String>,
    requestIds: AtomicLong,
): ScopeRestartResult {
    while (acks.tryReceive().isSuccess) {
        // 清除上一轮残留回执。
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
    // SystemUI 未回执（更新后仍为旧版模块）时，才经导出辅助 Activity 兜底；
    // 新版 hook 已受理时不再触发 SystemUI 重启。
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

/** 重启全部作用域被拦截的原因对应的提示文案；[block] 为空表示没有需要提示的原因。 */
@StringRes
internal fun scopeRestartBlockMessage(block: ScopeRestartBlock?): Int? =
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

/** 重启全部作用域结束时的结果提示：全部完成、部分完成、全部未响应分别使用不同文案。 */
internal fun showScopeRestartResult(context: Context, result: ScopeRestartResult) {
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

/** 桌面（HOME/Launcher）包名；查询失败时返回空集合，重启目标只能按包名段识别桌面。 */
internal fun queryHomePackages(context: Context): Set<String> =
    runCatching {
        val homeIntent =
            Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_HOME) }
        context.packageManager
            .queryIntentActivities(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
            .mapNotNull { it.activityInfo?.packageName }
            .toSet()
    }.getOrDefault(emptySet())
