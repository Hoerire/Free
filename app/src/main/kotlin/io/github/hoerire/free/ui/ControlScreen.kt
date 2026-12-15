package io.github.hoerire.free.ui

import android.content.ActivityNotFoundException
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.hoerire.free.BuildConfig
import io.github.hoerire.free.R
import io.github.hoerire.free.config.OutsideTapCloseMode
import io.github.hoerire.free.framework.FrameworkConnectionIssue
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.framework.FrameworkConnectionStatus
import io.github.hoerire.free.ui.component.ArrowPreference
import io.github.hoerire.free.ui.component.BasicComponent
import io.github.hoerire.free.ui.component.HomeScaffold
import io.github.hoerire.free.ui.component.PreferenceIcon
import io.github.hoerire.free.ui.component.SettingsGroup
import io.github.hoerire.free.ui.component.SliderRow
import io.github.hoerire.free.ui.component.SwitchPreference
import io.github.hoerire.free.ui.theme.FreeUI
import io.github.hoerire.free.update.UpdateState
import kotlin.math.roundToInt
import io.github.hoerire.free.ui.component.FreeText
import io.github.hoerire.free.ui.component.FreeIcons
import io.github.hoerire.free.ui.component.FreeIconSpec

/**
 * 首页分组标题与状态卡文案。
 *
 * 直接写在文件里：本次改动范围仅限本文件，不新增字符串资源；应用目前也只有中文资源。
 * 日后若要把这些文案抽到 strings.xml，集中在这里替换即可。
 */

/** 系统版本与内核版本：进页面时读一次，不随重组刷新。 */
private data class VersionInfo(
    val colorOs: String,
    val kernel: String,
)

private fun versionInfo(): VersionInfo =
    VersionInfo(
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
    // Waiting（模块刚更新、尚未重启）时强制置灰「启用模块」与「排除列表」两项，
    // 即使诊断模式下 settingsEditable 为 true 也不放行：这两项必须等框架重启后才生效。
    // 诊断模式的临时编辑只对其它设置项开放（仍由 settingsEditable 控制）。
    val waitingForConnection = state.status == FrameworkConnectionStatus.Waiting
    val featuresEnabled =
        state.settingsEditable && state.settings.enabled && !waitingForConnection

    Box(modifier = Modifier.fillMaxSize()) {
        HomeScaffold(
            title = stringResource(R.string.app_name),
            overlay = {
                UpdateOverlay(
                    update = update,
                    onDismissUpdate = onDismissUpdate,
                )
            },
        ) {
            // 首页整页只有一张卡：模块状态、排除列表与版本信息并在一起，
            // 不再拆成两张卡——两张卡之间那道间距在浅色主题下只会显得突兀。
            // 连接状态在「框架服务」行里显示。
            item(key = "home") {
                val info = remember { versionInfo() }
                val uriHandler = LocalUriHandler.current
                SettingsGroup(modifier = Modifier.fillMaxWidth()) {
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
                        startAction = { PreferenceIcon(FreeIcons.Forum) },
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
                        title = stringResource(R.string.system_version_title),
                        summary = info.colorOs,
                        startAction = { PreferenceIcon(FreeIcons.PhoneAndroid) },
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
