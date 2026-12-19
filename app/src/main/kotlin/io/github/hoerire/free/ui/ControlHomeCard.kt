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

/**
 * 首页卡片：首页整页只有这一张卡片，模块状态、排除列表与版本信息合在同一张卡片里。
 *
 * 不拆成两张卡片：两张卡片之间的间距在浅色主题下显得突兀。
 * 连接状态在「框架服务」行内显示。
 */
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
        // 非 ColorOS 系统在首页直接提示「系统不支持」；ColorOS 不提示。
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
            // 手机图标：与下方「系统版本」的 SystemUpdate 图标区分。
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
