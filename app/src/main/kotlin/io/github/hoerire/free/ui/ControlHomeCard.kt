package io.github.hoerire.free.ui

import android.content.ActivityNotFoundException
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import io.github.hoerire.free.BuildConfig
import io.github.hoerire.free.R
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.ui.component.ArrowPreference
import io.github.hoerire.free.ui.component.BasicComponent
import io.github.hoerire.free.ui.component.FreeIcons
import io.github.hoerire.free.ui.component.PreferenceIcon
import io.github.hoerire.free.ui.component.SettingsGroup
import io.github.hoerire.free.ui.component.SupportNoticeRow

/** 首页卡片：模块状态、排除列表与版本信息所在的分组容器。 */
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
