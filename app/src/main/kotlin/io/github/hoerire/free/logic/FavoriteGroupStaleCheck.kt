package io.github.hoerire.free.logic

/**
 * 面板列表是否需要重排、重排后是否需要通知刷新的纯判断。
 *
 * 结论只取决于四项事实：当前内容是否与上次结果一致、条目计数是否与上次结果一致、
 * 这次是否改写了列表、改写后的内容是否与上次结果一致。
 */
internal object FavoriteGroupStaleCheck {

    /**
     * 条目计数是否与上次结果一致。没有上次结果或读不到计数时视为一致：
     * 读不到计数不是数据变化的证据，据此重排会让每次校验都改写列表。
     */
    fun countMatches(expected: Int?, actual: Int?): Boolean =
        expected == null || actual == null || actual == expected

    /** 数据已经是上次结果：内容一致且条目计数一致。 */
    fun isSettled(contentSame: Boolean, countOk: Boolean): Boolean = contentSame && countOk

    /**
     * 是否需要广播一次数据变更：本次改写了列表，或任一项不一致（含改写后仍与上次结果不一致）。
     * 不广播时界面停留在旧列表，数据却已经换成新列表，点击会落到错误的条目上。
     */
    fun needsNotify(
        applied: Boolean,
        contentSame: Boolean,
        countOk: Boolean,
        afterSame: Boolean,
    ): Boolean = applied || !contentSame || !countOk || !afterSame
}
