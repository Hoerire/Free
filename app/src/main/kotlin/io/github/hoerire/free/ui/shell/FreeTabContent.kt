package io.github.hoerire.free.ui.shell

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer

/** 标签切换的淡入时长（毫秒）。 */
private const val TAB_FADE_MS = 160

/**
 * 当前标签的内容容器。
 *
 * 组合里只保留选中的那个标签：切走时整棵子树退出组合，可保存状态（滚动位置等）
 * 交给 [rememberSaveableStateHolder] 按标签名存着，切回来原样恢复。
 * 四条返回栈是 FreeNavHost 里的独立数据，与这里的组合无关。
 *
 * 淡入只动 alpha（纯绘制）：不叠第二个可交互页面，也就不会出现遮挡层吞点击的问题。
 */
@Composable
internal fun FreeTabContent(
    tab: FreeTab,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val states = rememberSaveableStateHolder()
    Box(modifier = modifier) {
        key(tab) {
            states.SaveableStateProvider(tab.name) {
                val fade = remember { Animatable(0f) }
                LaunchedEffect(Unit) { fade.animateTo(1f, tween(TAB_FADE_MS)) }
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .graphicsLayer { this.alpha = fade.value },
                ) {
                    content()
                }
            }
        }
    }
}
