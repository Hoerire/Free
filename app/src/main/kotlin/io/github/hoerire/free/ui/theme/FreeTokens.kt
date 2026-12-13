package io.github.hoerire.free.ui.theme

import androidx.compose.ui.unit.dp

/**
 * 页面级间距令牌。
 *
 * 这一层只定义「页与页之间的一致节奏」，控件内部的留白仍然由 COUI 偏好组件负责：
 * 各页只引用这里的常量，不各写一套 dp，改版时一处调整、全站生效。
 */
internal object FreeTokens {
    /** 页面左右留白，与 COUI 卡片的外边距保持一致。 */
    val pageHorizontal = 16.dp

    /** 同一分组内相邻卡片/行之间的间距。 */
    val itemGap = 8.dp

    /** 两个分组之间的间距：比 itemGap 大一档，形成视觉分段。 */
    val sectionGap = 16.dp

    /** 顶部标题区与第一组内容之间的间距。 */
    val headerGap = 12.dp

    /** 列表底部留白：避免最后一行贴住手势条。 */
    val bottomPadding = 24.dp

    /** 底栏高度（含导航栏 inset 由调用方处理）。 */
    val tabBarHeight = 56.dp
}
