package io.github.hoerire.free.logic

/**
 * 一个收藏顺序来源：条目规格、写入日志的来源名、是否要求工具条目完整。
 *
 * [strictToolCheck] 为 true 表示该来源是权威顺序：工具代理尚未初始化时造不出工具条目，
 * 不完整的结果不采用，否则收藏条目缺失且无标签；兜底来源按可用条目降级。
 */
internal data class FavoriteOrder(
    val specs: List<FavoriteItemSpec>,
    val source: String,
    val strictToolCheck: Boolean,
)

/** 一个收藏顺序来源构造条目后的结论。 */
internal enum class FavoriteBuildVerdict {
    /** 缺少工具条目且该来源要求完整：整次构造作废，不换下一个来源。 */
    REJECT,

    /** 一条都没有构造出来：换下一个来源。 */
    EMPTY,

    /** 有可用条目：采用该来源。 */
    ACCEPT,
}

internal object FavoriteGroupFavoriteOrder {

    /**
     * 按优先级排列的收藏顺序来源，三个来源各读取一次、顺序固定：
     * 1. 用户 XML（系统侧边栏编辑过收藏后写出的权威顺序）；
     * 2. 系统资源里的默认用户列表（ColorOS 15 未写过 XML 时，系统自身也回退到这份列表）；
     * 3. 模块自己的置顶项（系统资源也拿不到时的兜底）。
     */
    fun candidates(
        userXml: () -> List<FavoriteItemSpec>?,
        defaultResource: () -> List<FavoriteItemSpec>?,
        modulePinned: () -> List<FavoriteItemSpec>?,
    ): List<FavoriteOrder> {
        val out = ArrayList<FavoriteOrder>(3)
        userXml()?.let { out.add(FavoriteOrder(it, "userXml", strictToolCheck = true)) }
        defaultResource()?.let { out.add(FavoriteOrder(it, "defaultResource", strictToolCheck = false)) }
        modulePinned()?.let { out.add(FavoriteOrder(it, "modulePinned", strictToolCheck = false)) }
        return out
    }

    /**
     * 一个来源构造条目后的结论。
     *
     * 结论为 [FavoriteBuildVerdict.REJECT] 时整次构造作废，不换下一个来源：
     * 进程刚起时工具代理与工具助手尚未初始化，造不出工具类条目（只剩应用类），
     * 权威来源的结果不完整时不采用，否则收藏条目缺失且无标签。
     */
    fun verdict(missingTools: Int, builtCount: Int, strictToolCheck: Boolean): FavoriteBuildVerdict = when {
        missingTools > 0 && strictToolCheck -> FavoriteBuildVerdict.REJECT
        builtCount > 0 -> FavoriteBuildVerdict.ACCEPT
        else -> FavoriteBuildVerdict.EMPTY
    }
}
