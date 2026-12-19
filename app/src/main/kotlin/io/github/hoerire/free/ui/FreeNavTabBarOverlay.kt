package io.github.hoerire.free.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import io.github.hoerire.free.ui.shell.FreeTab
import io.github.hoerire.free.ui.shell.FreeTabBar

/**
 * 悬浮底栏及其进出场：底栏只在标签根页出现，二级页占满整屏，回到标签根页再放出来。
 *
 * 显示条件由导航宿主算出（当前栈停在标签根页，且底栏未被页面滚动收起、未处于沉浸隐藏）；
 * 这里只按 [visible] 播放进出场：淡入淡出加纵向位移。
 */
@Composable
internal fun FreeNavTabBarOverlay(
    visible: Boolean,
    selected: FreeTab,
    onSelect: (FreeTab) -> Unit,
    onScrubStart: () -> Unit,
    onScrubTarget: (Int) -> Unit,
    onScrubProgress: (Float) -> Unit,
    onScrubEnd: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + slideInVertically { it },
        exit = fadeOut() + slideOutVertically { it },
        modifier = modifier,
    ) {
        FreeTabBar(
            selected = selected,
            onSelect = onSelect,
            onScrubStart = onScrubStart,
            onScrubTarget = onScrubTarget,
            onScrubProgress = onScrubProgress,
            onScrubEnd = onScrubEnd,
        )
    }
}
