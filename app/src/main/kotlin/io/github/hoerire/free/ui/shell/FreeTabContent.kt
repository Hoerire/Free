package io.github.hoerire.free.ui.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.ui.Modifier

/**
 * 标签页内容容器：只负责按标签保存/恢复可保存状态（滚动位置等）并承载页面内容。
 *
 * 切换标签的视觉过渡**不在这里做**：
 * 以前每次进入组合都把整页 alpha 从 0 淡入到 1，叠在 pager 的横向滑动上，
 * 看起来就是「整页换掉再淡入」，跟手拖动时新页也先是透明的，衔接不连续。
 * 现在只由外层 pager 做纯横向滑动（见 FreeNavHost），不再叠加缩放/透明度，
 * 相邻页边缘始终贴合，不会露出页间竖缝；页面一进入视口就是完整内容并随手势实时位移。
 *
 * [states] 由外壳（FreeNavHost）持有并传入：pager 把远处页面移出组合后，
 * 页面里 rememberSaveable 的滚动位置仍保存在这个 holder 里，切回来能原样恢复。
 */
@Composable
internal fun FreeTabContent(
    tab: FreeTab,
    states: SaveableStateHolder,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(modifier = modifier) {
        key(tab) {
            states.SaveableStateProvider(tab.name) {
                content()
            }
        }
    }
}
