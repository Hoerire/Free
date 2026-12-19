package io.github.hoerire.free.ui

import androidx.compose.foundation.pager.PagerState
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import io.github.hoerire.free.logic.TabScrubRules
import io.github.hoerire.free.ui.shell.FreeTab

/**
 * 把拖动进度（0..last 的连续小数页码）同步到 pager。
 *
 * 用 [PagerState.scrollToPage] 直接设置分数位置，而不是 animateScrollToPage：
 * 手指移动距离与页面位移一一对应，不会按区域逐个重启整页缓动动画。
 * 松手后由导航宿主里唯一的落定动画收尾。
 */
internal suspend fun scrollPagerToProgress(pagerState: PagerState, position: Float) {
    val last = FreeTab.entries.lastIndex
    if (last <= 0) return
    val target = TabScrubRules.position(progress = position, lastPage = last)
    pagerState.scrollToPage(
        page = target.page,
        pageOffsetFraction = target.offsetFraction,
    )
}

/**
 * 底栏拖动切换的会话状态。
 *
 * 同一时间只允许一个 pager 驱动协程（单次切页 / 区域切换 / 松手落定共用同一个动画入口）：
 * 新操作会递增 [generation] 并取消 [pagerJob]，旧协程发现代数不匹配就不再回写状态。
 * [scrubActive] 在拖动开始到松手提交之间为 true，期间 settledPage 收集器不记历史、
 * 不改 tabIndex；区域切换只更新选中态，页面位置由 [progressChannel] + [driveJob]
 * 按手指连续进度直接驱动（合流通道只保留最新进度，不会积压滞后）。
 * 历史等松手后按「起点 -> 落点」记一次。
 * [scrubOrigin] 是本次拖动开始时的逻辑标签序号，用来在松手时只记一次返回历史。
 */
internal class TabScrubController {
    var generation = 0
    var pagerJob: Job? = null
    var scrubActive = false
    var scrubOrigin = -1
    var progressChannel: Channel<Float>? = null
    var driveJob: Job? = null
}
