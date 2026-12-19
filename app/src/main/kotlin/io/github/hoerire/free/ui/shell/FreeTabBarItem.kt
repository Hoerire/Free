package io.github.hoerire.free.ui.shell

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.hoerire.free.theme.FreeIcon
import io.github.hoerire.free.theme.FreeText
import io.github.hoerire.free.theme.FreeUI

/** 底栏图标边长：图形尺寸，不是页面间距，所以不进 FreeTokens。 */
private val TabIconSize = 22.dp

/** 图标与文字之间的间距。 */
private val TabIconTextGap = 2.dp

/**
 * 底部标签栏的单个标签项：图标在上、文字在下，整项按「标签」角色响应点击。
 *
 * 点击只在切到别的标签时触发系统触感，点击已选中的标签不震动。按压反馈由按压状态驱动的背景色实现，
 * indication 传 null，不绘制系统水波纹。
 *
 * @param tabBounds 底栏全部标签项的边界（父坐标系 = 底栏可见内容区域）；本项测得的边界原地写入其中，
 *   拖动手势据此把指针 x 映射到标签区域。
 * @param onTabBoundsChanged 本项边界变化后的回调，参数为写入后的边界数组副本。界面状态按数组引用判断
 *   是否变化，原地改写不会触发重组，所以回传副本而不回传共享数组。
 * @param hapticTick 系统触感回调，与拖动切标签共用同一个实例。
 * @param onSelect 点击标签后的回调。
 */
@Composable
internal fun RowScope.FreeTabBarItem(
    tab: FreeTab,
    selected: FreeTab,
    tabBounds: Array<Rect>,
    onTabBoundsChanged: (Array<Rect>) -> Unit,
    hapticTick: () -> Unit,
    onSelect: (FreeTab) -> Unit,
) {
    val active = tab == selected
    // 未选中使用黑色而非灰色：灰色在悬浮底栏上显得浑浊；选中时变为蓝色。
    val tint =
        if (active) {
            FreeUI.colors.primary
        } else {
            FreeUI.colors.labelPrimary
        }
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressColor by animateColorAsState(
        targetValue =
            if (pressed) {
                FreeUI.colors.primary.copy(alpha = 0.08f)
            } else {
                Color.Transparent
            },
        label = "tab-press",
    )
    Column(
        modifier =
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .onGloballyPositioned { coordinates ->
                    val rect = coordinates.boundsInParent()
                    val index = tab.ordinal
                    if (tabBounds[index] != rect) {
                        tabBounds[index] = rect
                        onTabBoundsChanged(tabBounds.copyOf())
                    }
                }
                .clip(RoundedCornerShape(14.dp))
                .background(pressColor)
                .selectable(
                    selected = active,
                    interactionSource = interaction,
                    indication = null,
                    role = Role.Tab,
                    onClick = {
                        // 点已选中的标签不震动；只有真正切到别的标签才触发系统触感。
                        if (tab != selected) hapticTick()
                        onSelect(tab)
                    },
                ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        FreeIcon(
            spec = tab.icon,
            contentDescription = null,
            modifier = Modifier.size(TabIconSize),
            tint = tint,
        )
        Spacer(Modifier.height(TabIconTextGap))
        FreeText(
            text = stringResource(tab.labelRes),
            style = FreeUI.textStyles.bodyS,
            color = tint,
        )
    }
}
