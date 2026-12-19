package io.github.hoerire.free.logic

/**
 * 面板搜索框当前查询词的纯逻辑：取视图树里第一个非空输入，空格记为下划线。
 *
 * 搜索本身由宿主完成；模块侧读取查询词只为判断是否正在搜索。查询词非空期间不恢复模块顺序，
 * 否则把收藏与最近灌回数据会覆盖搜索结果：界面不刷新但数据已被替换，点击第一行会落到收藏组。
 */
internal object AllAppsSearchQuery {
    /** 查询词里的空格替换后的字符。 */
    private const val SPACE_REPLACEMENT = '_'

    /**
     * @param inputCount 搜索框输入框的数量。
     * @param textAt 按顺序读取输入框的文本；找到第一个非空文本后不再读取。
     * @return 第一个非空输入，空格替换为下划线；全部为空时为空串。
     */
    fun current(inputCount: Int, textAt: (Int) -> String?): String {
        for (index in 0 until inputCount) {
            val text = textAt(index)
            if (text != null && text.isNotBlank()) return text.replace(' ', SPACE_REPLACEMENT)
        }
        return ""
    }
}
