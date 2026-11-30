package io.github.hoerire.free.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 页面转场的统一参数。
 *
 * 所有页面（顶层路由与二级页）都读这一份：要调手感只改这里，不用逐个页面改。
 */
internal object PageTransitionSpec {
    /** 滑动转场时长（毫秒）。纯时间动画：被打断只是重起一次，不会把退出页挂在组合树上。 */
    const val SLIDE_MS = 300

    /** 退场页与目标页的视差比例：目标页只退到屏幕外的 1/3 处。 */
    const val PARALLAX_RATIO = 1f / 3f
}

/**
 * 页面转场状态：当前页 + 正在退场的上一页 + 方向。
 *
 * 只由导航动作（[switchTo]）写，不依赖组合期的推断，所以切页那一帧就能拿到
 * 「新页 + 旧页」的正确组合，不会先闪一下再开始动画。
 */
internal class RouteTransitionState<T>(initial: T) {
    /** 当前显示的页。 */
    var displayed by mutableStateOf(initial)
        private set

    /** 正在退场的页；`null` 表示没有进行中的转场。 */
    var leaving by mutableStateOf<T?>(null)

    /** true = 进入（新页从右侧盖上）；false = 返回（当前页整页向右滑走）。 */
    var forward by mutableStateOf(true)
        private set

    /** 每次切换自增，作为动画的 key。 */
    var generation by mutableIntStateOf(0)
        private set

    fun switchTo(target: T, forward: Boolean) {
        if (target == displayed) return
        leaving = displayed
        this.forward = forward
        displayed = target
        generation++
    }
}
