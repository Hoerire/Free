package io.github.hoerire.free.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.hoerire.free.R
import io.github.hoerire.free.config.PanelDataSource
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.ui.component.ArrowPreference
import io.github.hoerire.free.ui.component.FreeIcons
import io.github.hoerire.free.ui.component.ListChoicePreference
import io.github.hoerire.free.ui.component.PreferenceIcon
import io.github.hoerire.free.ui.component.SettingsGroup

/**
 * 更多面板二级页：面板过滤、数据来源同处一张卡片。
 *
 * 可用性门禁取自扩展接收者 [SystemEnhanceGates]。
 */
@Composable
internal fun SystemEnhanceGates.SystemEnhanceMorePanelPage(
    state: FrameworkConnectionState,
    goBack: () -> Unit,
    onNavigateToPanelHidden: () -> Unit,
    onPanelDataSourceChange: (PanelDataSource) -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.more_panel_title),
        onBack = goBack,
    ) {
        item(key = "morePanel") {
            SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                // 面板过滤：配置不出现在更多面板里的应用。
                ArrowPreference(
                    title = stringResource(R.string.panel_hidden_title),
                    summary = panelFilterSummary(state),
                    onClick = onNavigateToPanelHidden,
                    enabled = enabled,
                    startAction = {
                        PreferenceIcon(FreeIcons.VisibilityOff, enabled)
                    },
                )
                // 数据来源：系统原生 / 模块数据，默认模块数据。
                ListChoicePreference(
                    title = stringResource(R.string.panel_data_source_title),
                    icon = { PreferenceIcon(FreeIcons.Layers, enabled) },
                    selected = state.settings.panelDataSource,
                    values = PanelDataSource.entries,
                    valueText = { stringResource(panelDataSourceLabelRes(it)) },
                    onSelected = onPanelDataSourceChange,
                    enabled = enabled,
                    description = stringResource(R.string.panel_data_source_summary),
                )
            }
        }
    }
}

