package io.github.hoerire.free.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.hoerire.free.ui.theme.FreeTokens
import io.github.suqi8.coui.kmp.theme.COUITheme

/** 底栏图标边长：图形尺寸，不是页面间距，所以不进 FreeTokens。 */
private val TabIconSize = 22.dp

/** 悬浮底栏：圆角、离屏幕边缘的留白、以及抬起的高度。 */
private val TabBarCorner = 28.dp
private val TabBarFloatMargin = 8.dp
private val TabBarElevation = 8.dp

/** 图标与文字之间的间距。 */
private val TabIconTextGap = 2.dp

/**
 * 底部标签栏：五项，图标 + 文字。
 *
 * 选中态只靠颜色区分：图标与文字变成主色，未选中为次级色。不再画背后的高亮块——
 * 那层色块在悬空底栏里显得多余。
 */
@Composable
internal fun FreeTabBar(
    selected: FreeTab,
    onSelect: (FreeTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier =
            modifier
                .navigationBarsPadding()
                .padding(horizontal = FreeTokens.pageHorizontal, vertical = TabBarFloatMargin)
                .fillMaxWidth()
                .shadow(
                    elevation = TabBarElevation,
                    shape = RoundedCornerShape(TabBarCorner),
                    clip = false,
                )
                .clip(RoundedCornerShape(TabBarCorner))
                .background(COUITheme.colorScheme.backgroundElevated)
                .height(FreeTokens.tabBarHeight),
    ) {
        FreeTab.entries.forEach { tab ->
            val active = tab == selected
            val tint =
                if (active) {
                    COUITheme.colorScheme.primary
                } else {
                    COUITheme.colorScheme.labelSecondary
                }
            Column(
                modifier =
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .selectable(
                            selected = active,
                            role = Role.Tab,
                            onClick = { onSelect(tab) },
                        ),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(
                    imageVector = tab.icon,
                    contentDescription = null,
                    modifier = Modifier.size(TabIconSize),
                    tint = tint,
                )
                Spacer(Modifier.height(TabIconTextGap))
                Text(
                    text = stringResource(tab.labelRes),
                    style = COUITheme.textStyles.bodyS,
                    color = tint,
                )
            }
        }
    }
}
