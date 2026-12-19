package io.github.hoerire.free.logic

/**
 * 侧边栏 APK 默认收藏资源 coloros_ep_entry_user 的列表收集器。
 *
 * 资源由若干 list 组成，每个 list 含若干带 type 属性与文本的 item。本类只接收解析器事件并归一成条目规格，
 * 不依赖 Android；采用哪一份 list 由 [PanelFavoriteEntryPolicy.selectDefaultList] 决定。
 */
internal class FavoriteGroupDefaultListCollector {
    private val lists = LinkedHashMap<String, ArrayList<FavoriteItemSpec>>()
    private var listType: String? = null
    private var attrs: HashMap<String, String>? = null
    private var body = StringBuilder()

    /** 进入一个 list：其内条目归入该类型；未写 type 时归入空串键。 */
    fun onListStart(type: String) {
        listType = type
    }

    /** 进入一个 item：属性名统一转小写，与条目规格的属性取值方式一致。 */
    fun onItemStart(attributes: HashMap<String, String>) {
        attrs = attributes
        body = StringBuilder()
    }

    /** 只有位于 item 内的文本才作为条目正文。 */
    fun onText(text: String) {
        if (attrs != null) body.append(text)
    }

    /** 结束一个 item：属性与正文归一成条目规格，归入当前的 list。 */
    fun onItemEnd() {
        val map = attrs
        if (map != null) {
            val spec = PanelFavoriteEntryPolicy.specFromAttributes(map, body.toString())
            if (spec != null) {
                lists.getOrPut(listType ?: "") { ArrayList() }.add(spec)
            }
        }
        attrs = null
        body = StringBuilder()
    }

    fun onListEnd() {
        listType = null
    }

    /** 各 list 的类型键，按出现顺序。 */
    fun keys(): Set<String> = lists.keys

    /** 各 list 的类型键与条目数，用于日志。 */
    fun sizes(): Map<String, Int> = lists.mapValues { it.value.size }

    /** 采用的默认列表；所有 list 都为空时为 null。 */
    fun result(): List<FavoriteItemSpec>? = PanelFavoriteEntryPolicy.selectDefaultList(lists)
}
