package io.github.hoerire.free.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.hoerire.free.R
import io.github.hoerire.free.apps.SelectableEntry
import io.github.hoerire.free.framework.FrameworkConnectionState

/**
 * 内容拖拽：为名单内应用补充通用拖拽白名单，任意页面均可长按拖起文字/图片。
 *
 * 与「自动贴边」共用列表骨架，键为普通包名，名单为空即关闭。
 * 不对全部应用注入：配置随 ApplicationInfo 经 Binder 传递，部分应用可能在 bind 阶段崩溃。
 */
@Composable
internal fun DragUnlockScreen(
    state: FrameworkConnectionState,
    apps: List<SelectableEntry>,
    onBack: () -> Unit,
    onAddApps: () -> Unit,
    onDragUnlockPackagesChange: (BubbleSettingsTransform) -> Unit,
) {
    PackageListScreen(
        state = state,
        apps = apps,
        onBack = onBack,
        onAddApps = onAddApps,
        packages = state.settings.dragUnlockPackages,
        onEdit = { edit ->
            onDragUnlockPackagesChange { it.copy(dragUnlockPackages = normalizedPackages(edit(it.dragUnlockPackages))) }
        },
        title = stringResource(R.string.drag_unlock_screen_title),
        subtitle = stringResource(R.string.drag_unlock_subtitle),
        addAction = stringResource(R.string.drag_unlock_add_action),
        addSummary = stringResource(R.string.drag_unlock_add_summary) + "；" + stringResource(R.string.drag_unlock_restart_tip),
        emptyTitle = stringResource(R.string.drag_unlock_empty_title),
        emptySummary = stringResource(R.string.drag_unlock_empty_summary),
    )
}

/** 内容拖拽的应用选择页。 */
@Composable
internal fun DragUnlockPickerScreen(
    state: FrameworkConnectionState,
    apps: List<SelectableEntry>,
    appsLoading: Boolean,
    onBack: () -> Unit,
    onDragUnlockPackagesChange: (BubbleSettingsTransform) -> Unit,
) {
    PackagePickerScreen(
        state = state,
        apps = apps,
        appsLoading = appsLoading,
        onBack = onBack,
        packages = state.settings.dragUnlockPackages,
        onEdit = { edit ->
            onDragUnlockPackagesChange { it.copy(dragUnlockPackages = normalizedPackages(edit(it.dragUnlockPackages))) }
        },
        title = stringResource(R.string.drag_unlock_add_action),
    )
}
