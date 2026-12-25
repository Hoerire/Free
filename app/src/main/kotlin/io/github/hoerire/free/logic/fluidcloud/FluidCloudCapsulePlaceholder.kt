package io.github.hoerire.free.logic.fluidcloud

/**
 * 灵动通知胶囊显示期间，插件报给宿主的状态栏避让占位宽度的上限规则。
 *
 * 宿主 CapsulePluginContainerController.notifyRect 按 capsuleWithMap[location] 在 screenWidth 正中划出
 * Rect((screenWidth - width) / 2, 0, (screenWidth + width) / 2, statusBarHeight)；
 * HiddenIconDispatcher.isInAreas 在非空避让区的开区间内包含分钟区左缘或右缘时返回 true，
 * OplusHomeStatusBarViewModelImpl 据此把整个时钟置为 INVISIBLE（只看 HOME 位置）。
 * 插件上报的占位宽度取的是 CapsuleContainer.getMeasuredWidth()，包含挖孔两侧月亮留白及未 GONE 的其它胶囊，
 * 不等于本模块 CapsuleView 的宽度；因此避让宽度直接按分钟区右缘 minRight 限幅，不比对容器宽度：
 * 矩形左缘不小于 minRight 时，两个严格不等式都不成立，时钟保持可见，且该上限为最大值。
 * 本模块胶囊不在该控制器下显示时（limit 为 null）不干预插件原值。
 *
 * 纯规则，不依赖 android.*，可在 JVM 单测中直接验证。
 */
internal object FluidCloudCapsulePlaceholder {
    /** 一次刷新的决定。 */
    sealed interface Plan {
        /** 宿主当前的避让区已经正确，什么都不做。 */
        data object Keep : Plan

        /** 按限幅后的宽度重算避让区。 */
        data class Apply(val width: Int) : Plan

        /** 此前限幅过、现在不需要或插件值本身已不超限：按插件的原值重算。 */
        data object Restore : Plan
    }

    /** 避让矩形左缘：与 notifyRect 的 (screenWidth - width) / 2 相同（向零取整）。 */
    fun avoidanceLeft(screenWidth: Int, width: Int): Int = (screenWidth - width) / 2

    /** 避让矩形右缘：与 notifyRect 的 (screenWidth + width) / 2 相同。 */
    fun avoidanceRight(screenWidth: Int, width: Int): Int = (screenWidth + width) / 2

    /** 与 HiddenIconDispatcher.Companion.isInAreas 对单个矩形的判定一致。 */
    fun intersectsMinutes(screenWidth: Int, width: Int, minLeft: Int, minRight: Int): Boolean {
        val left = avoidanceLeft(screenWidth, width)
        val right = avoidanceRight(screenWidth, width)
        if (left >= right) return false
        return (minLeft > left && minLeft < right) || (minRight > left && minRight < right)
    }

    /**
     * 避让区与时钟分钟区右缘之间额外保留的像素：避让矩形左缘严格大于分钟区右缘，
     * 防止时钟宽度/位置在监听刷新前有 1px 变化就被开区间判定覆盖（只收窄避让区，不影响胶囊宽度）。
     */
    const val CLOCK_SAFE_GAP_PX = 1

    /**
     * 避让区不覆盖分钟区的最大占位宽度：
     * (screenWidth - width) / 2 >= minRight + gap 等价于 width <= screenWidth - 2*(minRight + gap)。
     * [gap] 默认 0 时避让矩形左缘恰好等于分钟区右缘；模块钩子传 [CLOCK_SAFE_GAP_PX] 留出 1px 余量。
     */
    fun maxPlaceholderWidth(screenWidth: Int, minRight: Int, gap: Int = 0): Int =
        (screenWidth - 2 * (minRight + gap.coerceAtLeast(0))).coerceAtLeast(0)

    /**
     * @param reported 插件报给宿主的占位宽度；宿主没有记录时为 null
     * @param limit 避让区不碰时钟分钟区的最大占位宽度；本模块胶囊未在该控制器下显示时为 null
     * @param applied 此前由本模块限幅并生效的宽度；没有则为 null
     */
    fun plan(reported: Int?, limit: Int?, applied: Int?): Plan = when {
        limit == null -> if (applied == null) Plan.Keep else Plan.Restore
        reported == null || reported <= limit -> if (applied == null) Plan.Keep else Plan.Restore
        applied == limit -> Plan.Keep
        else -> Plan.Apply(limit)
    }

    /** 本次原生 notifyRect 应读取的占位宽度：超过上限时用上限替换，其余用插件原值（null 按宿主视为 0）。 */
    fun effectiveWidth(reported: Int?, limit: Int?): Int {
        val value = reported ?: 0
        return if (limit != null && value > limit) limit else value
    }

    /**
     * 模块胶囊收起、恢复插件占位宽度时的实际取值。
     *
     * 系统胶囊与本模块胶囊切换/退场动画期间，插件上报值可能还是同时存在两枚胶囊时的旧宽度
     * （含月亮留白），直接恢复会把避让区铺到时钟上；此时先恢复到当前时钟安全上限 [safeLimit]，
     * 等插件下一次按真实布局上报再由 [effectiveWidth] 原样放行（系统原生胶囊宽度仍按插件值生效）。
     * [safeLimit] 为 null（找不到时钟等无法判断）时按插件原值恢复。
     */
    fun restoreWidth(reported: Int?, safeLimit: Int?): Int? {
        if (reported == null) return null
        if (safeLimit == null) return reported
        return minOf(reported, safeLimit)
    }
}
