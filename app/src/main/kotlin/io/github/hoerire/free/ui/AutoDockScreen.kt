package io.github.hoerire.free.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.hoerire.free.R
import io.github.hoerire.free.apps.SelectableEntry
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.platform.coloros.ColorOsPlatform

/**
 * 自动贴边：名单内的应用被「返回桌面」遮挡时，自动收起为贴边浮标。
 *
 * 与「面板过滤」同一套列表骨架，键为普通包名（此处不区分分身：分身回桌面同样收起）。
 * 无独立开关——名单为空即关闭。
 */
@Composable
internal fun AutoDockScreen(
    state: FrameworkConnectionState,
    apps: List<SelectableEntry>,
    onBack: () -> Unit,
    onAddApps: () -> Unit,
    onAutoDockPackagesChange: (BubbleSettingsTransform) -> Unit,
) {
    val dockingSupported = ColorOsPlatform.isDockingSupported
    PackageListScreen(
        state = state,
        apps = apps,
        onBack = onBack,
        onAddApps = onAddApps,
        packages = state.settings.autoDockPackages,
        onEdit = { edit ->
            onAutoDockPackagesChange { it.copy(autoDockPackages = normalizedPackages(edit(it.autoDockPackages))) }
        },
        title = stringResource(R.string.auto_dock_screen_title),
        addAction = stringResource(R.string.auto_dock_add_action),
        addSummary =
            if (dockingSupported) {
                stringResource(R.string.auto_dock_add_summary)
            } else {
                stringResource(R.string.version_unsupported_coloros16_row_summary)
            },
        emptyTitle = stringResource(R.string.auto_dock_empty_title),
        emptySummary =
            if (dockingSupported) {
                stringResource(R.string.auto_dock_empty_summary)
            } else {
                stringResource(R.string.version_unsupported_coloros16_row_summary)
            },
        subtitle =
            if (dockingSupported) {
                null
            } else {
                stringResource(R.string.version_unsupported_coloros16_row_summary)
            },
        featureEnabled = dockingSupported,
    )
}

/** 自动贴边的应用选择页。 */
@Composable
internal fun AutoDockPickerScreen(
    state: FrameworkConnectionState,
    apps: List<SelectableEntry>,
    appsLoading: Boolean,
    onBack: () -> Unit,
    onAutoDockPackagesChange: (BubbleSettingsTransform) -> Unit,
) {
    PackagePickerScreen(
        state = state,
        apps = apps,
        appsLoading = appsLoading,
        onBack = onBack,
        packages = state.settings.autoDockPackages,
        onEdit = { edit ->
            onAutoDockPackagesChange { it.copy(autoDockPackages = normalizedPackages(edit(it.autoDockPackages))) }
        },
        title = stringResource(R.string.auto_dock_add_action),
        featureEnabled = ColorOsPlatform.isDockingSupported,
    )
}
