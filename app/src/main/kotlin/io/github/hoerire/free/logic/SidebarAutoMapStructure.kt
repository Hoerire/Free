package io.github.hoerire.free.logic

/**
 * 侧边栏 APK 的结构推断：按结构证据从类图里定位侧边栏宿主的类与成员，不依赖混淆后的类名。
 *
 * 每组定位都要求命中唯一，命中多个或零个时返回 null，由调用方按能力缺失降级：
 * 取第一个命中会把反射调用指向错误的宿主成员。
 * 方法体只在需要字节码证据的定位里解码，解码失败按该候选不匹配处理，不结束整个解析。
 */
internal object SidebarAutoMapStructure {
    /** 只在侧边栏入口解析里使用的描述符。 */
    private const val DESC_PARCEL = "Landroid/os/Parcel;"
    private const val DESC_INTENT = "Landroid/content/Intent;"

    /** 集合类型：已知集合描述符，或 java.util / java.util.concurrent / android.util 下按后缀识别的集合。 */
    fun isCollectionType(type: String, format: SidebarAutoMapDexFormat): Boolean {
        if (type in format.collectionTypes) return true
        if (type.startsWith("Ljava/util/") &&
            (type.endsWith("List;") || type.endsWith("Collection;") || type.endsWith("Set;") ||
                type.endsWith("Queue;") || type.endsWith("Deque;"))
        ) return true
        if (type.startsWith("Ljava/util/concurrent/") &&
            (type.endsWith("List;") || type.endsWith("Set;") || type.endsWith("Queue;") ||
                type.contains("CopyOnWrite"))
        ) return true
        if (type.startsWith("Landroid/util/") &&
            (type.endsWith("ArrayList;") || type.endsWith("ArraySet;") || type.endsWith("SparseArray;"))
        ) return true
        return false
    }

    /** 按类名后缀取类图里的第一个类；没有时返回 null。 */
    fun findSuffix(classes: Map<String, SidebarDexClass>, suffix: String): SidebarDexClass? =
        classes.values.firstOrNull { it.name.endsWith(suffix) }

    /** 构造方法与类初始化方法的名字；按行为定位成员时一律排除这两类方法。 */
    fun isCtor(name: String): Boolean = name == "<init>" || name == "<clinit>"

    /** 沿父类链判断候选类是否继承自指定祖先；继承链最多向上走 64 层，环状类定义不会导致死循环。 */
    fun isSubclass(candidate: SidebarDexClass, ancestor: String, classes: Map<String, SidebarDexClass>): Boolean {
        var current = candidate.superName
        var guard = 0
        while (current != null && guard++ < 64) {
            if (current == ancestor) return true
            current = classes[current]?.superName
        }
        return false
    }

    fun resolve(classes: LinkedHashMap<String, SidebarDexClass>, format: SidebarAutoMapDexFormat): SidebarStructure? {
        val helperPair = findHelperAndDataProxy(classes, format) ?: return null
        val helper = helperPair.first
        val dataProxy = helperPair.second
        val entry = findEntryStructure(classes, format)
        val toolPair = findToolHelperAndAbsTool(classes, format)
        val shortcutPair = findShortcutHelperAndShortcut(classes, format)
        val appPlatform = findAppPlatform(classes, format)
        val appContext = findAppContextField(classes, helper, format)
        val proxySubs =
            classes.values.filter { c -> c.name != dataProxy.name && isSubclass(c, dataProxy.name, classes) }
        val entryName = entry?.bean?.name
        val toolProxy =
            entryName?.let { name ->
                proxyMatching(proxySubs) { m ->
                    m.params == listOf(format.stringDescriptor) && m.ret == name
                }
            }
        val launcherProxy =
            entryName?.let { name ->
                proxyMatching(proxySubs) { m ->
                    // 17：查询/创建带 (String, String, int userId)；ColorOS 15：第三参为 boolean isCloned。
                    m.params.size == 3 &&
                        m.params.count { it == format.stringDescriptor } == 2 &&
                        (m.params.count { it == "I" } == 1 || m.params.count { it == "Z" } == 1) &&
                        m.ret == name
                }
            }
        val shortcutProxy =
            entryName?.let { name ->
                proxyMatching(proxySubs) { m ->
                    m.params == listOf(format.stringDescriptor, "Z") && m.ret == name
                }
            }
        return SidebarStructure(
            helper = helper,
            dataProxy = dataProxy,
            entry = entry,
            launcherProxy = launcherProxy,
            toolProxy = toolProxy,
            shortcutProxy = shortcutProxy,
            toolHelper = toolPair?.first,
            absTool = toolPair?.second,
            shortcutHelper = shortcutPair?.first,
            shortcut = shortcutPair?.second,
            appPlatformClass = appPlatform?.first,
            appPlatformLaunch = appPlatform?.second,
            appContextClass = appContext?.first,
            appContextField = appContext?.second,
        )
    }

    private fun proxyMatching(subclasses: List<SidebarDexClass>, predicate: (SidebarDexMethodInfo) -> Boolean): SidebarDexClass? =
        subclasses.filter { c ->
            val data = runCatching { c.data() }.getOrNull() ?: return@filter false
            data.methods.any { m ->
                !m.isStatic && !m.isAbstract && !isCtor(m.name) && m.codeOff > 0 && predicate(m)
            }
        }.singleOrNull()

    /** 助手类根：静态自身单例 + 实例集合字段 + init(Context)，且引用多个共享同一集合型父类的 Proxy 子类。 */
    fun findHelperAndDataProxy(classes: LinkedHashMap<String, SidebarDexClass>, format: SidebarAutoMapDexFormat): Pair<SidebarDexClass, SidebarDexClass>? {
        val resolved = ArrayList<Pair<SidebarDexClass, SidebarDexClass>>()
        for (candidate in classes.values) {
            val data = runCatching { candidate.data() }.getOrNull() ?: continue
            if (data.fields.none { it.isStatic && it.type == candidate.name }) continue
            if (data.fields.none { !it.isStatic && isCollectionType(it.type, format) }) continue
            if (data.methods.none { m ->
                    !m.isStatic && !m.isAbstract && !isCtor(m.name) && m.params.size == 1 &&
                        m.params[0] == format.contextDescriptor && m.ret == "V"
                }
            ) continue
            val refs = HashSet<String>()
            for (m in data.methods) {
                if (m.codeOff <= 0 || m.isAbstract) continue
                val body = runCatching { SidebarAutoMapCode.decodeBody(candidate, m, format) }.getOrNull() ?: continue
                body.fields.forEach { f -> refs.add(f.owner) }
                body.calls.forEach { call -> refs.add(call.owner) }
                body.news.forEach { type -> refs.add(type) }
            }
            val groups = HashMap<String, LinkedHashSet<String>>()
            for (ref in refs) {
                val rc = classes[ref] ?: continue
                val superName = rc.superName ?: continue
                if (superName == format.objectDescriptor || !classes.containsKey(superName)) continue
                groups.getOrPut(superName) { LinkedHashSet() }.add(ref)
            }
            val proxySupers =
                groups.filter { (superName, members) ->
                    members.size >= 2 &&
                        runCatching {
                            classes[superName]?.data()?.fields?.any { !it.isStatic && isCollectionType(it.type, format) } == true
                        }.getOrDefault(false)
                }
            if (proxySupers.size != 1) continue
            val superName = proxySupers.keys.first()
            val proxy = classes[superName] ?: continue
            resolved.add(candidate to proxy)
        }
        return resolved.distinctBy { it.first.name + "->" + it.second.name }.singleOrNull()
    }

    /** EntryBean：Parcelable 写方法 (Parcel,I)V 按固定字段类型序列读取 17 个实例字段的唯一类。 */
    fun findEntryStructure(classes: LinkedHashMap<String, SidebarDexClass>, format: SidebarAutoMapDexFormat): SidebarEntryStructure? {
        val found = ArrayList<SidebarEntryStructure>()
        for (candidate in classes.values) {
            val data = runCatching { candidate.data() }.getOrNull() ?: continue
            val hierarchy = HashSet<String>()
            var cur: SidebarDexClass? = candidate
            var guard = 0
            while (cur != null && guard++ < 64) {
                hierarchy.add(cur.name)
                cur = cur.superName?.let { classes[it] }
            }
            for (m in data.methods) {
                if (m.isStatic || m.isAbstract || isCtor(m.name)) continue
                if (m.params != listOf(DESC_PARCEL, "I") || m.ret != "V" || m.codeOff <= 0) continue
                val reads =
                    runCatching { SidebarAutoMapCode.decodeBody(candidate, m, format) }.getOrNull()?.fields?.filter { access ->
                        access.read && !access.isStatic && access.owner in hierarchy
                    } ?: continue
                val semantics = format.parcelSemanticsFor(reads.map { access -> access.type })
                if (semantics != null) {
                    val item = candidate.superName?.let { classes[it] }
                    found.add(SidebarEntryStructure(candidate, item, reads, semantics))
                }
            }
        }
        return found.distinctBy { it.bean.name }.singleOrNull()
    }

    /** 工具助手 + 工具基类：静态单例助手返回的 (String)→X，X 是多个工具类的公共父类且存在高频被覆盖的无参 void 方法。 */
    fun findToolHelperAndAbsTool(classes: LinkedHashMap<String, SidebarDexClass>, format: SidebarAutoMapDexFormat): Pair<SidebarDexClass, SidebarDexClass>? {
        val children = HashMap<String, MutableList<SidebarDexClass>>()
        for (c in classes.values) {
            val superName = c.superName ?: continue
            children.getOrPut(superName) { ArrayList() }.add(c)
        }
        val descendantCache = HashMap<String, List<SidebarDexClass>>()
        fun descendants(name: String): List<SidebarDexClass> =
            descendantCache.getOrPut(name) {
                val out = ArrayList<SidebarDexClass>()
                val seen = HashSet<String>()
                val queue = java.util.ArrayDeque<SidebarDexClass>()
                children[name]?.let { queue.addAll(it) }
                while (queue.isNotEmpty()) {
                    val next = queue.removeFirst()
                    if (seen.add(next.name)) {
                        out.add(next)
                        children[next.name]?.let { queue.addAll(it) }
                    }
                }
                out
            }
        val found = ArrayList<Pair<SidebarDexClass, SidebarDexClass>>()
        for (candidate in classes.values) {
            val data = runCatching { candidate.data() }.getOrNull() ?: continue
            if (data.fields.none { it.isStatic && it.type == candidate.name }) continue
            for (m in data.methods) {
                if (m.isStatic || m.isAbstract || isCtor(m.name)) continue
                if (m.params != listOf(format.stringDescriptor) || !m.ret.startsWith("L") || !m.ret.endsWith(";")) continue
                val abs = classes[m.ret] ?: continue
                val absData = runCatching { abs.data() }.getOrNull() ?: continue
                if (absData.fields.none { !it.isStatic && it.type == format.contextDescriptor }) continue
                val subs = descendants(abs.name)
                if (subs.size < 8) continue
                var best = 0
                for (declared in absData.methods) {
                    if (declared.isStatic || isCtor(declared.name) || declared.params.isNotEmpty() || declared.ret != "V") continue
                    var count = 0
                    for (sub in subs) {
                        val subData = runCatching { sub.data() }.getOrNull() ?: continue
                        if (subData.methods.any { over ->
                                !over.isStatic && !over.isAbstract && !isCtor(over.name) &&
                                    over.name == declared.name && over.params.isEmpty() && over.ret == "V" && over.codeOff > 0
                            }
                        ) count++
                    }
                    if (count > best) best = count
                }
                if (best >= 8) found.add(candidate to abs)
            }
        }
        return found.distinctBy { it.first.name + "->" + it.second.name }.singleOrNull()
    }

    /** 快捷方式助手 + 快捷方式模型：静态单例助手的 (String)→X，X 只有唯一的 byte[] 实例字段和 Intent 字段。 */
    fun findShortcutHelperAndShortcut(classes: LinkedHashMap<String, SidebarDexClass>, format: SidebarAutoMapDexFormat): Pair<SidebarDexClass, SidebarDexClass>? {
        val found = ArrayList<Pair<SidebarDexClass, SidebarDexClass>>()
        for (candidate in classes.values) {
            val data = runCatching { candidate.data() }.getOrNull() ?: continue
            if (data.fields.none { it.isStatic && it.type == candidate.name }) continue
            for (m in data.methods) {
                if (m.isStatic || m.isAbstract || isCtor(m.name)) continue
                if (m.params != listOf(format.stringDescriptor) || !m.ret.startsWith("L")) continue
                val shortcut = classes[m.ret] ?: continue
                val shortcutData = runCatching { shortcut.data() }.getOrNull() ?: continue
                val byteFields = shortcutData.fields.filter { !it.isStatic && it.type == "[B" }
                val intentFields = shortcutData.fields.filter { !it.isStatic && it.type == DESC_INTENT }
                if (byteFields.size == 1 && intentFields.isNotEmpty()) found.add(candidate to shortcut)
            }
        }
        return found.distinctBy { it.first.name + "->" + it.second.name }.singleOrNull()
    }

    /** 平台启动入口：静态 (Intent)V 且体内调用其它类的 Intent 参数方法（startActivity 等）。 */
    fun findAppPlatform(classes: LinkedHashMap<String, SidebarDexClass>, format: SidebarAutoMapDexFormat): Pair<String, String>? {
        val found = ArrayList<Pair<String, String>>()
        for (candidate in classes.values) {
            val data = runCatching { candidate.data() }.getOrNull() ?: continue
            for (m in data.methods) {
                if (!m.isStatic || m.isAbstract || isCtor(m.name) || m.codeOff <= 0) continue
                if (m.params != listOf(DESC_INTENT) || m.ret != "V") continue
                val body = runCatching { SidebarAutoMapCode.decodeBody(candidate, m, format) }.getOrNull() ?: continue
                if (body.calls.any { call -> call.owner != candidate.name && call.params.contains(DESC_INTENT) }) {
                    found.add(candidate.name to m.name)
                }
            }
        }
        return found.distinct().singleOrNull()
    }

    /** 助手类方法体引用的静态 Context 字段（唯一 owner+field）。 */
    private fun findAppContextField(
        classes: LinkedHashMap<String, SidebarDexClass>,
        helper: SidebarDexClass,
        format: SidebarAutoMapDexFormat,
    ): Pair<String, String>? {
        val data = runCatching { helper.data() }.getOrNull() ?: return null
        val refs = LinkedHashSet<String>()
        for (m in data.methods) {
            if (m.codeOff <= 0 || m.isAbstract) continue
            val body = runCatching { SidebarAutoMapCode.decodeBody(helper, m, format) }.getOrNull() ?: continue
            for (f in body.fields) {
                if (f.isStatic && f.type == format.contextDescriptor) refs.add(f.owner + "\u0000" + f.name)
            }
        }
        if (refs.size != 1) return null
        val parts = refs.first().split("\u0000", limit = 2)
        if (parts.size != 2) return null
        if (!classes.containsKey(parts[0])) return null
        return parts[0] to parts[1]
    }
}

internal class SidebarEntryStructure(
    val bean: SidebarDexClass,
    val item: SidebarDexClass?,
    val reads: List<SidebarDexFieldAccess>,
    val semantics: List<String>,
)

internal class SidebarStructure(
    val helper: SidebarDexClass,
    val dataProxy: SidebarDexClass,
    val entry: SidebarEntryStructure?,
    val launcherProxy: SidebarDexClass?,
    val toolProxy: SidebarDexClass?,
    val shortcutProxy: SidebarDexClass?,
    val toolHelper: SidebarDexClass?,
    val absTool: SidebarDexClass?,
    val shortcutHelper: SidebarDexClass?,
    val shortcut: SidebarDexClass?,
    val appPlatformClass: String?,
    val appPlatformLaunch: String?,
    val appContextClass: String?,
    val appContextField: String?,
)
