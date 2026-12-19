package io.github.hoerire.free.logic

/**
 * 分组标题的显示文本。系统按标题文本划分分组，落盘与还原都以文本含「最近」识别最近段的起点。
 */
internal object FavoriteGroupTitles {
    const val FAVORITE = "收藏"
    const val RECENT = "最近"

    fun startsRecent(text: String): Boolean = text.contains(RECENT)
}

/** 按「面板过滤」名单剔除的结果：保留的条目与被剔除的条数。 */
internal class FavoriteRowsKept(
    val rows: List<Any?>,
    val dropped: Int,
)

/**
 * 面板行列表的纯判断：名单剔除、别名白名单、空分组清理、内容比对与分组标题改名。
 *
 * 行元素是宿主的对象，本对象不读取它：包名、别名、行类型都由调用方以函数传入，
 * 并且只在判断需要时才求值，宿主读取次数与调用方直接判断时一致。
 */
internal object FavoriteGroupRowRules {

    /**
     * 按「面板过滤」名单剔除应用条目。名单为空时原列表原样返回，并且不读取任何条目的包名。
     */
    fun dropHidden(
        items: List<Any?>,
        hidden: List<String>,
        packageName: (Any?) -> String?,
    ): FavoriteRowsKept {
        if (hidden.isEmpty()) return FavoriteRowsKept(items, 0)
        val out = ArrayList<Any?>(items.size)
        var dropped = 0
        for (item in items) {
            // 只有应用条目带包名；标题与工具取不到包名，一律保留。
            if (PanelListPolicy.isHidden(packageName(item), hidden)) {
                dropped++
                continue
            }
            out.add(item)
        }
        return FavoriteRowsKept(out, dropped)
    }

    /**
     * 按别名白名单保留条目，顺序跟随原列表；取不到别名的条目（分组标题、工具）一律保留。
     * 白名单为空时结果为空，并且不读取任何条目的别名。
     */
    fun keepByAlias(
        items: List<Any?>,
        allowed: List<String>,
        alias: (Any?) -> String?,
    ): List<Any?> {
        if (allowed.isEmpty()) return emptyList()
        val keep = allowed.toHashSet()
        return items.filter { item ->
            val name = alias(item) ?: return@filter true
            keep.contains(name)
        }
    }

    /** 去掉后面没有应用条目的分组标题：标题后面没有条目会多出一个可展开箭头。 */
    fun <T> dropEmptyTitles(
        rows: List<T>,
        isTitle: (T) -> Boolean,
        isApp: (T?) -> Boolean,
    ): List<T> {
        val cleaned = ArrayList<T>(rows.size)
        for (i in rows.indices) {
            val item = rows[i]
            if (isTitle(item)) {
                val next = rows.getOrNull(i + 1)
                if (next == null || !isApp(next)) continue
            }
            cleaned.add(item)
        }
        return cleaned
    }

    /** 两份列表逐项签名一致才算内容一致；遇到第一处不一致即停止比对。 */
    fun contentMatches(
        a: List<*>,
        b: List<*>,
        signature: (Any?) -> String,
    ): Boolean {
        if (a.size != b.size) return false
        for (i in a.indices) {
            if (signature(a[i]) != signature(b[i])) return false
        }
        return true
    }

    /**
     * 系统主面板的行数据是否可以整份采用：行数多于一行且带至少两个分组标题。
     * ColorOS 15 的全部应用列表没有分组标题行，采用它会让最近标题被当成收藏标题。
     */
    fun adoptsSystemRows(rowCount: Int, titleCount: Int): Boolean = rowCount > 1 && titleCount >= 2

    /**
     * 分组标题的改名计划（标题序号到文本）。有收藏段时前两个标题依次为「收藏」「最近」；
     * 没有收藏段时第一个标题就是「最近」。
     */
    fun titleRenames(hasFavoriteSection: Boolean): List<Pair<Int, String>> =
        if (hasFavoriteSection) {
            listOf(0 to FavoriteGroupTitles.FAVORITE, 1 to FavoriteGroupTitles.RECENT)
        } else {
            listOf(0 to FavoriteGroupTitles.RECENT)
        }
}
