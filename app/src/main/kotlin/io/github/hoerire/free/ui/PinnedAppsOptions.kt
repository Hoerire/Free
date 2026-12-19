package io.github.hoerire.free.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.hoerire.free.R
import io.github.hoerire.free.config.RadialGroup
import io.github.hoerire.free.config.RadialGroupSide
import io.github.hoerire.free.theme.FreeText
import io.github.hoerire.free.theme.FreeUI
import io.github.hoerire.free.ui.component.BasicComponent
import io.github.hoerire.free.ui.component.FreeIcons
import io.github.hoerire.free.ui.component.ListChoicePreference
import io.github.hoerire.free.ui.component.PreferenceIcon
import io.github.hoerire.free.ui.component.SettingsGroup

/** 页首说明：默认组与第二组各用一段文案，随当前编辑的分组切换。 */
@Composable
internal fun PinnedAppsIntro(group: RadialGroup) {
    FreeText(
        text =
            stringResource(
                if (group == RadialGroup.Alternate) {
                    R.string.radial_apps_alt_subtitle
                } else {
                    R.string.radial_apps_screen_subtitle
                },
            ),
        modifier = Modifier.padding(start = 32.dp, end = 16.dp, top = 2.dp, bottom = 2.dp),
        style = FreeUI.textStyles.bodyS,
        color = FreeUI.colors.labelSecondary,
    )
}

/**
 * 页面顶部的选项组：「编辑分组」、第二组专有的「生效位置」，以及打开「添加应用」弹层的入口。
 *
 * 切换分组时清理本地顺序、打开弹层前清空关键字都涉及页面持有的状态，本组只上报选择与点击。
 */
@Composable
internal fun PinnedAppsOptionsGroup(
    group: RadialGroup,
    enabled: Boolean,
    secondarySide: RadialGroupSide,
    onGroupSelected: (RadialGroup) -> Unit,
    onSideSelected: (RadialGroupSide) -> Unit,
    onAdd: () -> Unit,
) {
    SettingsGroup(modifier = Modifier.fillMaxWidth()) {
        ListChoicePreference(
            title = stringResource(R.string.radial_apps_group_title),
            icon = { PreferenceIcon(FreeIcons.Widgets, enabled) },
            selected = group,
            values = RadialGroup.entries,
            valueText = { radialGroupLabel(it) },
            onSelected = onGroupSelected,
            enabled = enabled,
        )
        if (group == RadialGroup.Alternate) {
            // 只有第二组需要「生效位置」：默认不启用，选了哪一侧就只替换那一侧。
            ListChoicePreference(
                title = stringResource(R.string.radial_secondary_side_title),
                icon = { PreferenceIcon(FreeIcons.SwipeRight, enabled) },
                selected = secondarySide,
                values = RadialGroupSide.entries,
                valueText = { radialGroupSideLabel(it) },
                onSelected = onSideSelected,
                enabled = enabled,
                // 右侧值区已经显示当前状态，标题下不再重复一行。
                showSummary = false,
            )
        }
        BasicComponent(
            title = stringResource(R.string.select_apps_action),
            startAction = { PreferenceIcon(FreeIcons.Add, enabled) },
            onClick = onAdd,
            enabled = enabled,
        )
    }
}

/**
 * 分组名称的唯一文案出口。
 *
 * 「编辑分组」的取值与「添加应用」弹层里提示条目已在另一组的文案共用同一份资源，
 * 分开书写会使两处对同一个分组的称呼不一致。
 */
@Composable
internal fun radialGroupLabel(group: RadialGroup): String =
    stringResource(
        when (group) {
            RadialGroup.Primary -> R.string.radial_group_default
            RadialGroup.Alternate -> R.string.radial_group_second
        },
    )

/** 「生效位置」各取值（禁用、左侧、右侧）在界面上的名称。 */
@Composable
internal fun radialGroupSideLabel(side: RadialGroupSide): String =
    stringResource(
        when (side) {
            RadialGroupSide.Disabled -> R.string.radial_group_side_disabled
            RadialGroupSide.Left -> R.string.radial_side_left
            RadialGroupSide.Right -> R.string.radial_side_right
        },
    )
