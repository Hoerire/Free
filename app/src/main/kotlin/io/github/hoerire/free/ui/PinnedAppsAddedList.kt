package io.github.hoerire.free.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import io.github.hoerire.free.R
import io.github.hoerire.free.apps.SelectableEntry
import io.github.hoerire.free.apps.SidebarCatalogState
import io.github.hoerire.free.apps.SidebarCatalogStatus
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.config.PinnedTargetCodec
import io.github.hoerire.free.theme.AppEntryIconShape
import io.github.hoerire.free.theme.FreeText
import io.github.hoerire.free.theme.FreeUI
import io.github.hoerire.free.ui.component.AppEntryRemoveButton
import io.github.hoerire.free.ui.component.BasicComponent
import io.github.hoerire.free.ui.component.SettingsGroup

/** 「已添加」标题：显示当前分组的条目数与上限，条目数取当前显示的顺序。 */
@Composable
internal fun PinnedAppsAddedHeading(count: Int) {
    FreeText(
        text =
            stringResource(
                R.string.added_apps_title,
                count,
                ModulePreferences.MAX_PINNED_APPS,
            ),
        modifier =
            Modifier
                .padding(start = 16.dp, bottom = 8.dp)
                .semantics { heading() },
        color = FreeUI.colors.labelSecondary,
        style = FreeUI.textStyles.bodyS,
    )
}

/**
 * 「已添加」列表：按顺序逐行显示当前分组的固定项，没有条目时显示空态说明。
 *
 * 换位与移除改写的是页面持有的顺序，本组只把每一行的事件连同该行的条目上报给页面。
 */
@Composable
internal fun PinnedAppsAddedGroup(
    displayed: List<PinnedTarget>,
    appByComponent: Map<PinnedTarget, SelectableEntry>,
    sidebarCatalog: SidebarCatalogState,
    enabled: Boolean,
    draggingComponent: PinnedTarget?,
    dragOffsetY: Float,
    rowHeightPx: Float,
    onRowHeight: (Float) -> Unit,
    onRemove: (PinnedTarget) -> Unit,
    onDragStart: (PinnedTarget) -> Unit,
    onDrag: (PinnedTarget, Float) -> Unit,
    onDragEnd: () -> Unit,
) {
    SettingsGroup(modifier = Modifier.fillMaxWidth()) {
        displayed.forEachIndexed { index, component ->
            key(PinnedTargetCodec.encode(component)) {
                AddedAppRow(
                    component = component,
                    app = appByComponent[component],
                    catalogLoading = sidebarCatalog.status == SidebarCatalogStatus.Loading,
                    index = index,
                    enabled = enabled,
                    draggable = enabled && displayed.size > 1,
                    dragging = draggingComponent == component,
                    dragOffsetY = dragOffsetY,
                    rowHeightPx = rowHeightPx,
                    onRowHeight = onRowHeight,
                    onRemove = { onRemove(component) },
                    onDragStart = { onDragStart(component) },
                    onDrag = { deltaY -> onDrag(component, deltaY) },
                    onDragEnd = onDragEnd,
                )
            }
        }
        if (displayed.isEmpty()) {
            BasicComponent(
                title = stringResource(R.string.added_apps_empty),
                summary = stringResource(R.string.added_apps_empty_summary),
                enabled = false,
            )
        }
    }
}

/** 「已添加」列表中的一行：长按拖动换位，尾部为移除按钮；条目在目录里找不到时以身份代替名称。 */
@Composable
private fun AddedAppRow(
    component: PinnedTarget,
    app: SelectableEntry?,
    catalogLoading: Boolean,
    index: Int,
    enabled: Boolean,
    draggable: Boolean,
    dragging: Boolean,
    dragOffsetY: Float,
    rowHeightPx: Float,
    onRowHeight: (Float) -> Unit,
    onRemove: () -> Unit,
    onDragStart: () -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
) {
    // 被拖行换位时，其余行先从旧视觉位置吸附再弹簧归位，形成实时让位动画
    val offsetAnim = remember { Animatable(0f) }
    var restIndex by remember { mutableIntStateOf(index) }
    LaunchedEffect(index, dragging) {
        if (dragging || index == restIndex) {
            restIndex = index
        } else {
            offsetAnim.snapTo(offsetAnim.value + (restIndex - index) * rowHeightPx)
            restIndex = index
            offsetAnim.animateTo(0f, spring(stiffness = Spring.StiffnessMedium))
        }
    }
    val currentOnDragStart by rememberUpdatedState(onDragStart)
    val currentOnDrag by rememberUpdatedState(onDrag)
    val currentOnDragEnd by rememberUpdatedState(onDragEnd)
    val dragModifier =
        if (draggable) {
            Modifier.pointerInput(Unit) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { currentOnDragStart() },
                    onDragCancel = { currentOnDragEnd() },
                    onDragEnd = { currentOnDragEnd() },
                    onDrag = { change, amount ->
                        change.consume()
                        currentOnDrag(amount.y)
                    },
                )
            }
        } else {
            Modifier
        }
    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .onSizeChanged { size -> onRowHeight(size.height.toFloat()) }
                .graphicsLayer { translationY = if (dragging) dragOffsetY else offsetAnim.value }
                .zIndex(if (dragging) 1f else 0f)
                .then(dragModifier),
    ) {
        BasicComponent(
            title = app?.title ?: component.displayIdentity(),
            summary = when {
                app != null -> null
                catalogLoading -> stringResource(R.string.sidebar_catalog_loading)
                else -> stringResource(R.string.pinned_app_missing)
            },
            startAction = {
                if (app != null) {
                    AppIcon(app)
                } else {
                    Box(
                        modifier =
                            Modifier
                                .size(44.dp)
                                .clip(AppEntryIconShape)
                                .background(FreeUI.colors.backgroundElevated),
                        contentAlignment = Alignment.Center,
                    ) {
                        FreeText(
                            text = "?",
                            color = FreeUI.colors.labelSecondary,
                            style = FreeUI.textStyles.bodyM,
                        )
                    }
                }
            },
            endActions = {
                AppEntryRemoveButton(
                    contentDescription =
                        stringResource(
                            R.string.remove_named_app_action,
                            app?.title ?: component.displayIdentity(),
                        ),
                    enabled = enabled,
                    onClick = onRemove,
                )
            },
            enabled = enabled,
        )
    }
}

/** 条目在目录里找不到时用于显示的身份：应用显示包名，侧边栏的工具、快捷入口与分身应用显示别名。 */
private fun PinnedTarget.displayIdentity(): String = when (this) {
    is PinnedTarget.App -> packageName
    is PinnedTarget.Sidebar -> alias
}
