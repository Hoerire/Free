package io.github.hoerire.free.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.hoerire.free.R
import io.github.hoerire.free.config.StatusIconOption
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.ui.component.SettingsGroup
import io.github.hoerire.free.ui.component.SwitchPreference

/**
 * 隐藏图标二级页：每个图标项一行开关，名单经 [onHiddenStatusIconsChange] 以 transform 写回。
 *
 * 可用性门禁取自扩展接收者 [SystemEnhanceGates]。
 */
@Composable
internal fun SystemEnhanceGates.SystemEnhanceHiddenIconsPage(
    state: FrameworkConnectionState,
    goBack: () -> Unit,
    onHiddenStatusIconsChange: (BubbleSettingsTransform) -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.hidden_icons_title),
        onBack = goBack,
    ) {
        item(key = "hiddenIcons") {
            SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                // 「信号」已隐藏时，WiFi / 制式 / 网络指示由它统一接管：
                // 对应行置灰并显示为已隐藏，已保存的单独勾选不改动（「信号」未隐藏时照常可用）。
                val signalOn =
                    state.settings.hiddenStatusIcons.contains(
                        StatusIconOption.Signal.key,
                    )
                StatusIconOption.entries.forEach { option ->
                    val implied =
                        signalOn &&
                            option != StatusIconOption.Signal &&
                            option in StatusIconOption.SIGNAL_GROUP
                    SwitchPreference(
                        checked =
                            state.settings.hiddenStatusIcons.contains(option.key) ||
                                implied,
                        onCheckedChange = { hide ->
                            // 勾选结果按 transform 收到的最新名单计算：若使用组合期捕获的旧名单，
                            // 快速连续拨动会丢失其中的更新。
                            onHiddenStatusIconsChange { snapshot ->
                                val next = snapshot.hiddenStatusIcons.toMutableList()
                                if (hide) {
                                    if (!next.contains(option.key)) next.add(option.key)
                                } else {
                                    next.remove(option.key)
                                }
                                snapshot.copy(hiddenStatusIcons = next.map { it.trim() }.distinct())
                            }
                        },
                        title = stringResource(option.titleRes()),
                        summary =
                            when {
                                option == StatusIconOption.Signal ->
                                    stringResource(R.string.hidden_icon_signal_summary)
                                implied ->
                                    stringResource(R.string.hidden_icon_follows_signal)
                                else -> null
                            },
                        enabled = enabled && !implied,
                    )
                }
            }
        }
    }
}

