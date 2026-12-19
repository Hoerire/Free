package io.github.hoerire.free.platform.coloros

import io.github.hoerire.free.apps.PanelAutoMapResult
import io.github.hoerire.free.apps.panelClassName
import io.github.hoerire.free.logic.FavoriteBuildVerdict
import io.github.hoerire.free.logic.FavoriteGroupDefaultListCollector
import io.github.hoerire.free.logic.FavoriteGroupFavoriteOrder
import io.github.hoerire.free.logic.FavoriteGroupRecentRefs
import io.github.hoerire.free.logic.FavoriteGroupRowCache
import io.github.hoerire.free.logic.FavoriteGroupRowRules
import io.github.hoerire.free.logic.FavoriteGroupTitles
import io.github.hoerire.free.logic.FavoriteItemSpec
import io.github.hoerire.free.logic.FavoriteOrder
import io.github.hoerire.free.logic.FavoriteRowLine
import io.github.hoerire.free.logic.FavoriteRowsDecode
import io.github.hoerire.free.logic.FavoriteRowsEncoder
import io.github.hoerire.free.logic.PanelFavoriteEntryPolicy
import java.io.File
import org.xmlpull.v1.XmlPullParser

/** 侧边栏收藏设置 XML 的固定路径；上下文取不到 files 目录时使用。 */
private val XML = File("/data/user/0/com.coloros.smartsidebar/files/edge_panel/coloros_ep_entry_user.xml")

/**
 * 行列表的构造：按收藏顺序来源挑出收藏条目，补上「最近」条目，再加上两个分组标题。
 *
 * 两条路径：
 * - [buildRows] 不依赖当前列表，在后台线程按收藏顺序来源逐个构造条目，并把结果落盘；
 * - [reorder] 以面板当前列表为素材，在主线程按用户 XML 的顺序重排，列表里取不到的条目才构造。
 *
 * 收藏顺序来源的优先级与条目构造后的结论在 logic/FavoriteGroupFavoriteOrder；
 * 行元素的构造由 [FavoriteGroupRowFactory] 完成。
 *
 * @param factory 行元素的构造。
 * @param usage 「最近」用量统计的缓存与查询。
 * @param recents system_server 推送的最近任务。
 * @param filter 按「面板过滤」名单与别名白名单筛选行。
 * @param settings 模块设置；置顶项兜底来源读自该入口。
 * @param cache 行结果落盘。
 * @param log 排障日志；受「诊断模式」控制。
 */
internal class FavoriteGroupRowBuilder(
    private val factory: FavoriteGroupRowFactory,
    private val usage: FavoriteGroupUsageCache,
    private val recents: FavoriteGroupRecentsSync,
    private val filter: FavoriteGroupRowFilter,
    private val settings: FavoriteGroupSettingsSource,
    private val cache: FavoriteGroupRowsCache,
    private val log: (Throwable?, () -> String) -> Unit,
) {
    private fun d(throwable: Throwable? = null, message: () -> String) = log(throwable, message)

    private val access = FavoriteGroupRowAccess

    /**
     * 纯数据构造：只看用户设置 XML（或默认资源/置顶兜底）与最近使用，不依赖当前列表内容。
     * 在后台线程调用，主线程只负责把结果原地写进 adapter 的列表。
     */
    fun buildRows(
        loader: ClassLoader,
        context: android.content.Context?,
        panel: PanelAutoMapResult,
        forceUsage: Boolean = false,
    ): List<Any?>? {
        var picked: List<Any?> = emptyList()
        var usedSource: String? = null
        for (candidate in favoriteOrders(context)) {
            // 稳定去重：重复 alias 不应被误判为「有条目构造失败」。
            val order = candidate.specs.distinctBy { it.alias }
            if (order.isEmpty()) continue
            val built = ArrayList<Any?>(order.size)
            var missing = 0
            var missingTools = 0
            for (spec in order) {
                val item = factory.buildFavoriteItem(loader, context, spec, panel)
                if (item == null) {
                    missing++
                    if (PanelFavoriteEntryPolicy.resolve(spec)?.isTool == true) missingTools++
                    continue
                }
                built.add(item)
            }
            if (missing > 0) {
                d { "buildRows: source=" + candidate.source + " 缺失=" + missing + " 合计=" + order.size }
            }
            // 进程刚起时工具代理与工具助手尚未初始化，造不出工具类条目（只剩应用类）；
            // 权威来源缺工具条目的结果不采用，否则收藏条目缺失且无标签。
            val verdict = FavoriteGroupFavoriteOrder.verdict(missingTools, built.size, candidate.strictToolCheck)
            if (verdict == FavoriteBuildVerdict.REJECT) {
                d { "buildRows: 收藏工具不完整 source=" + candidate.source + " missing=" + missing }
                return null
            }
            if (verdict == FavoriteBuildVerdict.ACCEPT) {
                picked = built.distinctBy { access.aliasOf(it, panel) }
                usedSource = candidate.source
                break
            }
        }
        val recent = recentItems(loader, context, panel, forceUsage)
        // 收藏区先按「面板过滤」名单剔除应用，再用它的别名给「最近」去重：
        // 收藏里已经出现过的条目不该在最近里再出现一次。
        val favoriteRows = filter.dropHidden(picked, panel)
        val favoriteAliases = favoriteRows.mapNotNull { access.aliasOf(it, panel) }
        val recentRows = filter.dropHidden(recent, panel)
        val recentKept = filter.keepByAlias(
            recentRows,
            io.github.hoerire.free.logic.PanelListPolicy.dedupeRecent(
                recentRows.mapNotNull { access.aliasOf(it, panel) },
                favoriteAliases,
            ),
            panel,
        )
        val out = ArrayList<Any?>(favoriteRows.size + recentKept.size + 2)
        if (favoriteRows.isNotEmpty()) {
            factory.makeTitle(loader, null, FavoriteGroupTitles.FAVORITE, panel)?.let { out.add(it) }
            out.addAll(favoriteRows)
        }
        if (recentKept.isNotEmpty()) {
            factory.makeTitle(loader, null, FavoriteGroupTitles.RECENT, panel)?.let { out.add(it) }
            out.addAll(recentKept)
        }
        if (out.isEmpty()) {
            d { "buildRows: 收藏与最近均为空 source=" + usedSource }
            return null
        }
        // 行结果落盘：下次冷启动先用它上屏，不用再等 XML 与 UsageStats。
        cache.persistRows(context, panel, out)
        d { "buildRows: source=" + usedSource + " 收藏=" + picked.size + " 最近=" + recent.size + " 合计=" + out.size }
        return out
    }

    /** 按收藏顺序来源重排当前列表；没有可用来源或结果为空时返回 null。 */
    fun reorder(data: List<*>, source: Any, context: android.content.Context?, panel: PanelAutoMapResult): List<Any?>? {
        // 优先复用系统主面板 UserListAdapter 的行数据（结构解析出的数据字段），仅重命名两个分组标题。
        systemPanelRows(panel)?.let { rows ->
            val cleaned = normalize(filter.dropHidden(rows, panel), panel)
            val titles = cleaned.filter { access.isTitleRow(it, panel) }
            d { "rows=" + cleaned.size + " titles=" + titles.size }
            // 日志显示主面板行数据可能没有分组标题行（titles=0，只有工具区条目和占位项），
            // 只有它确实带分组标题时才整份采用。
            if (FavoriteGroupRowRules.adoptsSystemRows(cleaned.size, titles.size)) {
                for ((index, text) in FavoriteGroupRowRules.titleRenames(hasFavoriteSection = true)) {
                    titles.getOrNull(index)?.let { factory.setTitle(it, text, panel) }
                }
                return cleaned
            }
        }
        return reorderByUserXml(data, source, context, panel)
    }

    /** 去掉没有后续应用条目的空标题；其余原样保留。 */
    private fun normalize(rows: List<Any?>, panel: PanelAutoMapResult): List<Any?> =
        FavoriteGroupRowRules.dropEmptyTitles(
            rows,
            isTitle = { access.isTitleRow(it, panel) },
            isApp = { access.isAppRow(it, panel) },
        )

    /** 系统主面板的数据：扫描所有窗口，找结构解析出的 UserListAdapter 数据字段。 */
    private fun systemPanelRows(panel: PanelAutoMapResult): List<Any?>? {
        try {
            val ulaDesc = panel.classes.userListAdapter
            if (ulaDesc == null) {
                d { "UserListAdapter class unavailable" }
                return null
            }
            val ulaName = panelClassName(ulaDesc) ?: return null
            val ulaData = panel.userListAdapter.dataField
            if (ulaData == null) {
                d { "UserListAdapter data field unavailable" }
                return null
            }
            val wmg = Class.forName("android.view.WindowManagerGlobal")
            val instance = wmg.getMethod("getInstance").invoke(null)
            val field = wmg.getDeclaredField("mViews").apply { isAccessible = true }
            val views = field.get(instance) as? List<*> ?: return null
            for (view in views) {
                if (view !is android.view.View) continue
                val adapter = findAdapter(view) ?: continue
                if (adapter.javaClass.name != ulaName) continue
                val rows = access.panelDataOf(adapter, ulaData.name)
                if (rows != null) {
                    d { "userListRows=" + rows.size }
                    return rows
                }
            }
            d { "UserListAdapter not found" }
            return null
        } catch (t: Throwable) {
            d(t) { "panel rows fail" }
            return null
        }
    }

    private fun findAdapter(view: android.view.View): Any? {
        if (view is android.view.ViewGroup) {
            for (i in 0 until view.childCount) {
                findAdapter(view.getChildAt(i))?.let { return it }
            }
        }
        return runCatching { view.javaClass.getMethod("getAdapter").invoke(view) }.getOrNull()
    }

    private fun reorderByUserXml(data: List<*>, source: Any, context: android.content.Context?, panel: PanelAutoMapResult): List<Any?>? {
        try {
            @Suppress("UNCHECKED_CAST")
            val items = data as List<Any?>
            val byAlias = HashMap<String, Any?>()
            for (item in items) {
                val alias = access.aliasOf(item, panel) ?: continue
                byAlias.putIfAbsent(alias, item)
            }
            // 列表对象本身是 java.util.ArrayList（boot loader），类加载器必须取条目自己的，
            // 否则加载 OEM 类会 ClassNotFoundException。
            val loader = items.firstOrNull { it != null }?.javaClass?.classLoader
                ?: source.javaClass.classLoader
            for (candidate in favoriteOrders(context)) {
                val order = candidate.specs.distinctBy { it.alias }
                if (order.isEmpty()) continue
                val picked = order.mapNotNull { spec ->
                    factory.findExistingRow(byAlias, spec) ?: factory.buildFavoriteItem(loader, context, spec, panel)
                }.distinctBy { access.aliasOf(it, panel) }
                if (picked.isEmpty()) {
                    d { "no match source=" + candidate.source + " order=" + order.size + " data=" + items.size }
                    continue
                }
                val groupTitles = items.filter { access.isTitleRow(it, panel) }
                val head = groupTitles.getOrNull(0)
                val second = groupTitles.getOrNull(1)
                // 收藏段先按「面板过滤」名单剔除应用，再用它的别名给「最近」去重，规则与 buildRows 相同。
                val favoriteRows = filter.dropHidden(picked, panel)
                val favoriteAliases = favoriteRows.mapNotNull { access.aliasOf(it, panel) }
                // 最近打开：直接采用侧边栏基于「使用情况访问权限」统计出的名单。
                val recentItems = recentItems(loader, context, panel)
                d { "picked=" + picked.size + " recent=" + recentItems.size +
                    " second=" + (second != null) + " source=" + candidate.source }
                d { "recentAliases=" + recentItems.mapNotNull { access.aliasOf(it, panel) } }
                // ColorOS 15 的系统全部应用列表没有分组标题行（日志显示 titles=0），因此自行构造收藏标题；
                // 否则最近标题会被分组标题改名逻辑误当成收藏标题。
                val favoriteTitle = head ?: factory.makeTitle(loader, null, FavoriteGroupTitles.FAVORITE, panel)
                val out = ArrayList<Any?>(picked.size + recentItems.size + 2)
                var favoriteTitleAdded = false
                if (favoriteRows.isNotEmpty()) {
                    favoriteTitle?.let {
                        out.add(it)
                        favoriteTitleAdded = true
                    }
                    out.addAll(favoriteRows)
                }
                // 最近：先按「面板过滤」名单剔除应用，再去掉收藏区已有的条目（菜单固定项不参与）。
                val recentVisible = filter.dropHidden(recentItems, panel)
                val recentKept = filter.keepByAlias(
                    recentVisible,
                    io.github.hoerire.free.logic.PanelListPolicy.dedupeRecent(
                        recentVisible.mapNotNull { access.aliasOf(it, panel) },
                        favoriteAliases,
                    ),
                    panel,
                )
                if (recentKept.isNotEmpty()) {
                    // 用与「收藏」相同的模板新建标题，保证该标题一定按标题布局渲染。
                    val recentTitle = factory.makeTitle(loader, head ?: favoriteTitle, FavoriteGroupTitles.RECENT, panel) ?: second
                    recentTitle?.let { out.add(it) }
                    out.addAll(recentKept)
                }
                // 标题后面没有应用条目会多出一个可展开箭头，空分组直接去掉。
                val cleaned = FavoriteGroupRowRules.dropEmptyTitles(
                    out,
                    isTitle = { access.isTitleRow(it, panel) },
                    isApp = { access.isAppRow(it, panel) },
                )
                if (cleaned.isEmpty()) {
                    d { "reorderByUserXml: source=" + candidate.source + " 结果为空" }
                    continue
                }
                // 分组标题：收藏段与最近段。只有确实加入了收藏段时才把第一个标题改为「收藏」。
                val titles = cleaned.filter { access.isTitleRow(it, panel) }
                for ((index, text) in FavoriteGroupRowRules.titleRenames(favoriteTitleAdded)) {
                    titles.getOrNull(index)?.let { factory.setTitle(it, text, panel) }
                }
                return cleaned
            }
            d { "reorderByUserXml: 无可用收藏来源 data=" + items.size }
            return null
        } catch (t: Throwable) {
            d(t) { "reorder fail" }
            return null
        }
    }

    /**
     * 「最近打开的应用」：侧边栏本身就是按「使用情况访问权限」统计的，
     * 本实现用同一个 UsageStatsManager 查，按最后使用时间倒序，再映射成面板条目。
     *
     * 分身（u998 / u999）与主应用包名相同：UsageStats 的事件只带包名，分身在这一步
     * 就会和主应用合并。因此分身只能靠 system_server 推送的那一份（带 userId）补齐。
     */
    private fun recentItems(
        loader: ClassLoader,
        context: android.content.Context?,
        panel: PanelAutoMapResult,
        forceUsage: Boolean = false,
    ): List<Any?> {
        if (context == null) {
            d { "recent: no context" }
            return emptyList()
        }
        val manager = context.getSystemService(android.app.usage.UsageStatsManager::class.java)
        if (manager == null) {
            d { "recent: no UsageStatsManager" }
            return emptyList()
        }
        val end = System.currentTimeMillis()
        // 合并规则见 FavoriteGroupRecentRefs.merge：推送在前补齐游戏与分身，用量统计在后。
        // 用量统计走缓存（进程内 + 落盘）：过期后先用旧结果上屏，重查交给后台 prepareAsync。
        val ordered = FavoriteGroupRecentRefs.merge(recents.recentPackages(), usage.cachedRecentRefs(manager, context, end, forceUsage))
        d { "usage pkgs=" + ordered.size + " " + ordered.map { it.key }.take(12) }
        val self = context.packageName
        val picked = ordered.asSequence()
            // 侧边栏进程自身不出现在「最近」里。
            .filterNot { it.packageName == self }
            .mapNotNull { ref -> factory.buildRecentItem(loader, context, ref, panel) }
            .toList()
            // 分身与主应用的 alias 必须不同：分身的 alias 是 包名#userId，主应用是 包名#activity。
            .distinctBy { access.aliasOf(it, panel) }
        d { "recent built=" + picked.size + " " + picked.mapNotNull { access.aliasOf(it, panel) }.take(12) }
        return picked
    }

    /**
     * 收藏顺序候选列表，按优先级排列；三个来源各读取一次，顺序见 [FavoriteGroupFavoriteOrder.candidates]。
     */
    private fun favoriteOrders(context: android.content.Context?): List<FavoriteOrder> =
        FavoriteGroupFavoriteOrder.candidates(
            userXml = { readUserXmlOrder(context) },
            defaultResource = { readDefaultResourceOrder(context) },
            modulePinned = { readPinnedOrder() },
        )

    private fun userXmlFile(context: android.content.Context?): File =
        context?.filesDir?.let { File(it, "edge_panel/coloros_ep_entry_user.xml") } ?: XML

    /** 按文件里的先后顺序返回收藏条目属性（工具 0 / 应用与快捷入口 2），保留分身相关字段。 */
    private fun readUserXmlOrder(context: android.content.Context?): List<FavoriteItemSpec>? = try {
        val file = userXmlFile(context)
        if (!file.exists()) {
            d { "xml missing: " + file }
            null
        } else {
            val specs = PanelFavoriteEntryPolicy.parseUserXml(file.readText())
            if (specs.isEmpty()) {
                d { "xml empty: " + file }
                null
            } else {
                specs
            }
        }
    } catch (t: Throwable) {
        d(t) { "read xml fail" }
        null
    }

    /**
     * 读取侧边栏 APK 自带的默认 coloros_ep_entry_user 资源（ColorOS 15/17 都在，
     * 15 的默认收藏就是这份；list 的 type 为 normal / exp / light 时优先取 normal）。
     * 资源按当前侧边栏上下文自己的 packageName 查找，不按包名硬编码。
     */
    private fun readDefaultResourceOrder(context: android.content.Context?): List<FavoriteItemSpec>? {
        val ctx = context ?: return null
        val res = ctx.resources
        val id = runCatching {
            res.getIdentifier("coloros_ep_entry_user", "xml", ctx.packageName)
        }.getOrDefault(0)
        if (id == 0) {
            d { "default xml resource unavailable package=" + ctx.packageName }
            return null
        }
        var opened: android.content.res.XmlResourceParser? = null
        return try {
            val parser = res.getXml(id)
            opened = parser
            val collector = FavoriteGroupDefaultListCollector()
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> {
                        when (parser.name?.lowercase().orEmpty()) {
                            "list" -> collector.onListStart(
                                parser.getAttributeValue(null, "type")?.lowercase().orEmpty(),
                            )
                            "item" -> {
                                val map = HashMap<String, String>()
                                for (i in 0 until parser.attributeCount) {
                                    map[parser.getAttributeName(i).lowercase()] = parser.getAttributeValue(i)
                                }
                                collector.onItemStart(map)
                            }
                        }
                    }
                    XmlPullParser.TEXT -> collector.onText(parser.text.orEmpty())
                    XmlPullParser.END_TAG -> {
                        when (parser.name?.lowercase().orEmpty()) {
                            "item" -> collector.onItemEnd()
                            "list" -> collector.onListEnd()
                        }
                    }
                }
                event = parser.next()
            }
            val chosen = collector.result()
            if (chosen == null) {
                d { "default xml resource empty keys=" + collector.keys() }
                null
            } else {
                d { "default xml resource specs=" + chosen.size + " lists=" + collector.sizes() }
                chosen
            }
        } catch (t: Throwable) {
            d(t) { "read default xml resource fail" }
            null
        } finally {
            runCatching { opened?.close() }
        }
    }

    /** 模块自己的置顶项映射成收藏条目（仅在系统用户 XML 与默认资源都不可用时兜底）。 */
    private fun readPinnedOrder(): List<FavoriteItemSpec>? {
        val snapshot = settings.snapshot() ?: return null
        val targets = snapshot.pinnedTargets + snapshot.alternatePinnedTargets
        if (targets.isEmpty()) return null
        val specs = PanelFavoriteEntryPolicy.fromPinnedTargets(targets)
        if (specs.isEmpty()) return null
        d { "pinned fallback targets=" + targets.size + " specs=" + specs.size }
        return specs
    }
}

/**
 * 面板行元素的只读访问：判断行类型，读取条目的 bean、别名、包名、标题文本与内容签名。
 *
 * 行元素是侧边栏的原生 bean：应用条目是包着 EntryBean 的 AppLabelData，分组标题是 TitleLabelData。
 * 字段名与类名全部取自结构解析结果（PanelAutoMapResult）；取不到时返回 null，由调用方决定降级。
 */
internal object FavoriteGroupRowAccess {
    private val reflect = FavoriteGroupPanelReflection

    fun adapterItemCount(adapter: Any): Int? =
        runCatching { adapter.javaClass.getMethod("getItemCount").invoke(adapter) as? Int }.getOrNull()

    fun panelDataOf(adapter: Any, dataFieldName: String): List<Any?>? {
        val field = reflect.findFieldByName(adapter.javaClass, dataFieldName) ?: return null
        @Suppress("UNCHECKED_CAST")
        return runCatching { field.get(adapter) as? List<Any?> }.getOrNull()
    }

    fun entryBeanOf(item: Any?, panel: PanelAutoMapResult): Any? {
        if (item == null) return null
        val beanField = panel.labels.entryBeanField ?: return null
        val field = reflect.findFieldByName(item.javaClass, beanField.name) ?: return null
        return runCatching { field.get(item) }.getOrNull()
    }

    fun aliasOf(item: Any?, panel: PanelAutoMapResult?): String? = try {
        if (panel == null) {
            null
        } else {
            val bean = entryBeanOf(item, panel) ?: return null
            val aliasField = panel.labels.entryFields["alias"] ?: return null
            reflect.readInstanceField(bean, aliasField) as? String
        }
    } catch (_: Throwable) {
        null
    }

    /**
     * 条目所属包名。
     *
     * 优先读 EntryBean 的 pkg 字段；取不到时退回 alias 前缀：
     * 主应用的 alias 是 包名#Activity，分身是 包名#Activity#userId（旧推送别名 包名#userId），都在第一个 # 之前。
     */
    fun packageOf(item: Any?, panel: PanelAutoMapResult?): String? {
        val fromBean =
            try {
                val bean = if (panel != null) entryBeanOf(item, panel) else null
                val pkgField = panel?.labels?.entryFields?.get("pkg")
                if (bean != null && pkgField != null) {
                    reflect.readInstanceField(bean, pkgField) as? String
                } else {
                    null
                }
            } catch (_: Throwable) {
                null
            }
        if (!fromBean.isNullOrEmpty()) return fromBean
        return aliasOf(item, panel)?.substringBefore('#')?.takeIf { it.isNotEmpty() }
    }

    /** 标题行的文本：优先 text 字段，取不到退回 key（两者都写着分组名）。 */
    fun titleTextOf(item: Any?, panel: PanelAutoMapResult): String? {
        if (item == null) return null
        val name = panel.labels.textField?.name ?: panel.labels.keyField?.name ?: return null
        return (reflect.readInstanceField(item, name) as? String)?.takeIf { it.isNotEmpty() }
    }

    fun isTitleRow(item: Any?, panel: PanelAutoMapResult): Boolean {
        if (item == null) return false
        val desc = panel.classes.titleLabelData ?: return false
        val name = panelClassName(desc) ?: return false
        return item.javaClass.name == name
    }

    fun isAppRow(item: Any?, panel: PanelAutoMapResult): Boolean {
        if (item == null) return false
        val desc = panel.classes.appLabelData ?: return false
        val name = panelClassName(desc) ?: return false
        return item.javaClass.name == name
    }

    fun itemSignature(item: Any?, panel: PanelAutoMapResult): String {
        if (item == null) return "null"
        if (isTitleRow(item, panel)) {
            val text = panel.labels.textField?.name?.let { reflect.readInstanceField(item, it) }?.toString()
                ?: panel.labels.keyField?.name?.let { reflect.readInstanceField(item, it) }?.toString()
                ?: "?"
            return "T:" + text
        }
        aliasOf(item, panel)?.let { return "A:" + it }
        return "C:" + item.javaClass.name
    }

}

/**
 * 面板行列表的两种筛选：按「面板过滤」名单剔除应用条目，按别名白名单保留条目。
 *
 * 判断在 logic/FavoriteGroupRowRules；本类只负责读取条目的包名与别名、取当前隐藏名单并输出日志。
 *
 * @param settings 模块设置的读取入口。
 * @param log 排障日志；受「诊断模式」控制。
 */
internal class FavoriteGroupRowFilter(
    private val settings: FavoriteGroupSettingsSource,
    private val log: (Throwable?, () -> String) -> Unit,
) {
    private fun d(throwable: Throwable? = null, message: () -> String) = log(throwable, message)

    private val access = FavoriteGroupRowAccess

    /** 按允许的别名白名单保留条目，顺序跟随原列表。 */
    fun keepByAlias(items: List<Any?>, allowed: List<String>, panel: PanelAutoMapResult): List<Any?> =
        FavoriteGroupRowRules.keepByAlias(items, allowed) { access.aliasOf(it, panel) }

    /** 按面板过滤名单剔除应用；非应用条目（分组标题、工具）原样保留。 */
    fun dropHidden(items: List<Any?>, panel: PanelAutoMapResult): List<Any?> {
        val kept = FavoriteGroupRowRules.dropHidden(items, settings.hiddenPackages()) { access.packageOf(it, panel) }
        if (kept.dropped > 0) d { "hidden dropped=" + kept.dropped }
        return kept.rows
    }
}

/** 行结果落盘文件名。 */
private const val ROWS_CACHE_FILE = "free_panel_rows_v1.txt"

/** 冷启动还原的最小重试间隔（毫秒）：工具代理未就绪时首次还原会失败，间隔后再试，避免连续重建整份条目。 */
private const val RESTORE_RETRY_INTERVAL_MS = 500L

/**
 * 还原连续失败到这个次数就放弃，下次进程重启再试。
 *
 * 失败几乎只发生在进程刚起、工具代理尚未初始化的时候：收藏里的工具条目构造不出来就整份放弃。
 * 触发点只有后台的预热与预计算，列表改写不参与重试，因此放宽次数不会拖慢主线程。
 */
private const val MAX_RESTORE_FAILURES = 8

/**
 * 行结果的落盘与还原：把「收藏 + 最近」的行描述写入侧边栏进程的缓存文件，冷启动时按描述重新构造行。
 *
 * 还原只做反射构造，不读 XML、不查 UsageStats，因此进程一被拉起就能在后台完成；
 * 打开面板时主线程只读内存中的还原结果。格式与分段规则在 logic/FavoriteGroupRowCache。
 *
 * @param factory 按标题文本与别名构造行元素。
 * @param cacheFiles 落盘缓存文件。
 * @param log 排障日志；受「诊断模式」控制。
 */
internal class FavoriteGroupRowsCache(
    private val factory: FavoriteGroupRowFactory,
    private val cacheFiles: FavoriteGroupCacheFiles,
    private val log: (Throwable?, () -> String) -> Unit,
) {
    private fun d(throwable: Throwable? = null, message: () -> String) = log(throwable, message)

    private val access = FavoriteGroupRowAccess
    private val reflect = FavoriteGroupPanelReflection

    /** 落盘行结果的冷启动还原：只在预计算结果还是空的时候用它上屏。 */
    @Volatile
    private var restored: List<Any?>? = null

    /** 上次还原尝试的时间：失败后隔一段时间再试，成功或文件不存在则不再试。 */
    private var restoreAttemptedAt = 0L
    @Volatile
    private var restoreSettled = false
    private var restoreFailures = 0
    private val restoreLock = Any()

    /** 上一次落盘的行描述：内容没变就不再写盘（一次打开会重算好几次）。 */
    private var lastPersistedRows: String? = null

    /** 已还原的行结果；尚未还原或已放弃时为 null。 */
    val restoredRows: List<Any?>? get() = restored

    /**
     * 行结果落盘：只记「显示什么」（标题文本 + 条目 alias），不记宿主 bean 本身。
     *
     * 冷启动时按同一套反射重新造 bean，可以省掉读 XML 与查 UsageStats 两段开销。
     * 任一行取不到标题文本或 alias 时整份不写：半份缓存会在还原时被当成完整结果。
     */
    fun persistRows(
        context: android.content.Context?,
        panel: PanelAutoMapResult,
        rows: List<Any?>,
    ) {
        val file = cacheFiles.cacheFile(context, ROWS_CACHE_FILE) ?: return
        val now = System.currentTimeMillis()
        val encoder = FavoriteRowsEncoder()
        for (item in rows) {
            if (access.isTitleRow(item, panel)) {
                val text = access.titleTextOf(item, panel) ?: return
                val type = panel.labels.viewTypeField?.let { field ->
                    (reflect.readInstanceField(item!!, field.name) as? Enum<*>)?.name
                }.orEmpty()
                encoder.addTitle(text, type)
            } else {
                encoder.addEntry(access.aliasOf(item, panel) ?: return)
            }
        }
        val body = encoder.encode()
        // 内容没变就不写盘：一次打开面板会重算好几次，写盘只落在内容变化的那一次。
        if (body == lastPersistedRows) return
        lastPersistedRows = body
        cacheFiles.writeAtomically(file, FavoriteGroupRowCache.fileContent(now, body))
        d { "rows cache saved=" + rows.size }
    }

    /**
     * 落盘行结果的还原入口：进程内只读一次盘，之后走内存。
     *
     * 只做反射构造（不读 XML、不查 UsageStats），所以主线程也能用；
     * 收藏段构造不出来（工具代理尚未初始化）时整份放弃，避免出现半份收藏。
     */
    fun ensureRestoredRows(
        loader: ClassLoader,
        context: android.content.Context?,
        panel: PanelAutoMapResult,
    ): List<Any?>? {
        restored?.let { return it }
        if (restoreSettled) return null
        synchronized(restoreLock) {
            restored?.let { return it }
            if (restoreSettled) return null
            val now = System.currentTimeMillis()
            if (now - restoreAttemptedAt < RESTORE_RETRY_INTERVAL_MS) return null
            restoreAttemptedAt = now
            val file = cacheFiles.cacheFile(context, ROWS_CACHE_FILE) ?: return null
            val rows = try {
                if (!file.exists()) {
                    // 没有缓存就彻底不再试：这台设备上从未成功落盘过。
                    restoreSettled = true
                    return null
                }
                restoreRows(file.readLines(), loader, context, panel)
            } catch (t: Throwable) {
                d(t) { "rows restore fail" }
                null
            }
            if (rows == null) {
                // 连续几次都构造不出来就放弃：进程刚起时工具代理尚未初始化，收藏里的工具条目
                // 会构造失败；间隔后再试，不能无限重试。
                restoreFailures++
                if (restoreFailures >= MAX_RESTORE_FAILURES) restoreSettled = true
                d { "rows restore 未采用，等下次重试 failures=" + restoreFailures }
                return null
            }
            restored = rows
            restoreSettled = true
            d { "rows restored=" + rows.size }
            return rows
        }
    }

    /** 按落盘的行描述重建列表；格式见 [FavoriteGroupRowCache]。 */
    private fun restoreRows(
        lines: List<String>,
        loader: ClassLoader,
        context: android.content.Context?,
        panel: PanelAutoMapResult,
    ): List<Any?>? {
        val cached = when (val decoded = FavoriteGroupRowCache.decode(lines, System.currentTimeMillis())) {
            null -> return null
            is FavoriteRowsDecode.Expired -> {
                d { "rows cache expired age=" + decoded.ageMs + "ms" }
                return null
            }
            is FavoriteRowsDecode.Valid -> decoded.lines
        }
        val out = ArrayList<Any?>(lines.size - 2)
        var sawTitle = false
        for (line in cached) {
            when (line) {
                is FavoriteRowLine.Title -> {
                    val title = factory.makeTitle(loader, null, line.text, panel) ?: return null
                    if (line.viewType.isNotEmpty()) factory.applyTitleViewType(title, line.viewType, loader, panel)
                    out.add(title)
                    sawTitle = true
                }
                is FavoriteRowLine.Entry -> {
                    val item = factory.buildAliasItem(loader, context, line.alias, panel)
                    // 收藏段一条都不能少，否则面板会缺图标，宁可退回现场重排；
                    // 最近段允许个别条目缺失（应用已卸载、快捷入口失效）。
                    if (item == null && line.favorite) return null
                    item?.let { out.add(it) }
                }
            }
        }
        if (!sawTitle || out.size < FavoriteGroupRowCache.MIN_ROWS) return null
        return out
    }
}
