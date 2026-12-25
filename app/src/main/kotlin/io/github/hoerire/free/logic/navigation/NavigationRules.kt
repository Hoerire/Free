package io.github.hoerire.free.logic.navigation

import kotlin.math.abs

/** 底栏拖动进度换算出的翻页器位置：整页序号加页内偏移。 */
internal data class TabScrubPosition(
    val page: Int,
    val offsetFraction: Float,
)

/**
 * 底栏拖动切换的位置换算：把手指对应的连续页码换算成整页序号与页内偏移，界面层据此直接写入翻页器。
 *
 * 换算不依赖界面状态，放在纯逻辑层以便在 JVM 单测中固定取值。
 */
internal object TabScrubRules {
    /**
     * 连续页码对应的翻页器位置。
     *
     * 页内偏移限定在 -0.5..0.5，这是 scrollToPage 对分数偏移的要求；换算只改变位置的写法，
     * 换算前后的位置保持一致。
     *
     * @param progress 手指对应的连续页码，超出首尾页的部分按首尾页截断。
     * @param lastPage 最后一页的序号。
     */
    fun position(progress: Float, lastPage: Int): TabScrubPosition {
        val clamped = progress.coerceIn(0f, lastPage.toFloat())
        var page = clamped.toInt().coerceIn(0, lastPage)
        var fraction = clamped - page
        // scrollToPage 要求分数偏移在 -0.5..0.5：超过半页就换成下一页的负偏移，保持连续。
        if (fraction > 0.5f && page < lastPage) {
            page += 1
            fraction -= 1f
        }
        return TabScrubPosition(page = page, offsetFraction = fraction.coerceIn(-0.5f, 0.5f))
    }
}

/**
 * 标签切换的过渡参数：只作用于一级标签之间的切换，不影响栈内二级页的转场。
 *
 * 参数与时长规则不依赖界面，放在纯逻辑层以便在 JVM 单测中固定取值。
 */
internal object TabSwitchSpec {
    /** 相邻标签点击切换的基础时长（毫秒）。 */
    const val BASE_MS = 260

    /** 每多跨一个标签增加的时长（毫秒）：跨多页时中间页保持可见，不会一闪而过。 */
    const val PER_PAGE_MS = 55

    /** 跨多页切换的时长上限（毫秒）：从「首页」切到「系统」标签不超过这一时长。 */
    const val MAX_MS = 420

    /**
     * 翻到目标标签的动画时长：单页切换取基础时长，跨页数每多一页增加一档，最长不超过 [MAX_MS]。
     *
     * 页距最小按 1 计：目标页与当前页相同时（例如页面带着位移或惯性需要落定），时长等于基础时长，
     * 不短于相邻标签之间的切换。
     *
     * @param currentPage 翻页器当前所在的页。
     * @param targetPage 要切换到的页。
     */
    fun durationMs(currentPage: Int, targetPage: Int): Int {
        val distance = abs(targetPage - currentPage).coerceAtLeast(1)
        return (BASE_MS + PER_PAGE_MS * (distance - 1)).coerceAtMost(MAX_MS)
    }
}

/**
 * 悬浮底栏四个顶层导航页（首页、底角、小窗、系统）的系统返回规则。
 *
 * 顶层标签的返回栈栈底固定是标签根页：当前标签停在根页、没有压入二级页面时，系统返回回到桌面
 * （应用不退出，保留后台任务与当前页面状态）；压入二级页面后，系统返回由返回栈与页面自己的返回处理逐级返回。
 * 判定不依赖界面状态，放在纯逻辑层以便在 JVM 单测中固定取值。
 */
internal object TopLevelBackRules {
    /** 悬浮底栏的顶层导航页数量：首页、底角、小窗、系统。 */
    const val TOP_LEVEL_TAB_COUNT = 4

    /** 系统返回键在顶层导航页上的落点。 */
    enum class Action {
        /** 停在顶层导航页根节点（没有进入二级页面）：回到桌面，应用不退出。 */
        BACK_TO_HOME,

        /** 已进入二级页面（栈内压着二级页）：交给页面的返回处理，逐级返回。 */
        SECONDARY_PAGE,
    }

    /**
     * 系统返回键在当前顶层导航页上的落点。
     *
     * 标签栈栈底固定是标签根页，栈大小大于 1 表示压入了二级页面；序号在四个顶层标签之外的
     * 异常输入按二级页处理，不从这里回到桌面。
     *
     * @param tabIndex 当前顶层导航页的序号，应在 `0 until TOP_LEVEL_TAB_COUNT` 内。
     * @param stackSize 当前标签的返回栈大小（含栈底根页）。
     */
    fun onSystemBack(tabIndex: Int, stackSize: Int): Action =
        if (tabIndex in 0 until TOP_LEVEL_TAB_COUNT && !hasSecondaryPage(stackSize)) {
            Action.BACK_TO_HOME
        } else {
            Action.SECONDARY_PAGE
        }

    /** 当前标签的返回栈是否压入了二级页面（除栈底根页之外的页面）。 */
    fun hasSecondaryPage(stackSize: Int): Boolean = stackSize > 1
}
