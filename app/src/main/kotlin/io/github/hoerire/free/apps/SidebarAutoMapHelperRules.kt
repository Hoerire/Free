package io.github.hoerire.free.apps

import io.github.hoerire.free.logic.SidebarStructure

/** 助手类成员的定位结果；为 null 的项表示该项证据不足。 */
internal class SidebarHelperApi(
    val init: String?,
    val proxiesField: String?,
    val initProxies: String?,
    val helperSingletonField: String?,
    val helperSingletonFactory: String?,
    val helperNoArgConstructor: Boolean,
)

/**
 * 助手类与入口字段的定位规则。
 *
 * 每组规则在独立的 runCatching 里执行：出错只记录该组的 SIDEBAR_AUTOMAP_RULE_* 日志并保留已定位的部分，
 * 其余规则照常执行；一组出错就放弃整个结果会让其余可用的能力一并缺失。
 */
internal class SidebarAutoMapHelperRules(private val graph: SidebarAutoMapClassGraph) {
    /**
     * 按签名与字节码定位助手类的成员：init(Context)、代理集合字段、初始化代理的方法、静态单例字段与单例工厂。
     * 单例工厂只认 new 自身并写单例字段的静态方法，不按方法名猜测。宿主 17.13 起没有静态工厂，
     * 因此同时记录是否存在公开无参构造，调用方据此在构造与静态工厂之间选择。
     */
    fun resolveHelper(structure: SidebarStructure): SidebarHelperApi {
        val helper = structure.helper
        var initName: String? = null
        var proxiesField: String? = null
        var initProxies: String? = null
        var helperSingletonField: String? = null
        var helperSingletonFactory: String? = null
        var helperNoArgConstructor = false
        runCatching {
            val data = helper.data() ?: return@runCatching
            helperNoArgConstructor =
                data.methods.any { m ->
                    m.name == "<init>" && !m.isStatic && !m.isAbstract && m.params.isEmpty() &&
                        (m.flags and 0x1) != 0
                }
            initName =
                data.methods.firstOrNull { m ->
                    !m.isStatic && !m.isAbstract && !graph.isCtor(m.name) && m.params.size == 1 &&
                        m.params[0] == "Landroid/content/Context;" && m.ret == "V"
                }?.name
            val proxyField = data.fields.firstOrNull { !it.isStatic && graph.isCollectionType(it.type) }
            proxiesField = proxyField?.name
            helperSingletonField =
                data.fields.firstOrNull { it.isStatic && it.type == helper.name }?.name
            if (helperSingletonField != null) {
                helperSingletonFactory =
                    data.methods.firstOrNull { m ->
                        m.isStatic && !m.isAbstract && !graph.isCtor(m.name) && m.params.isEmpty() &&
                            m.ret == helper.name &&
                            runCatching {
                                val body = graph.decodeBody(helper, m)
                                body.news.any { it == helper.name } &&
                                    body.fields.any { access ->
                                        !access.read && access.isStatic && access.name == helperSingletonField
                                    }
                            }.getOrDefault(false)
                    }?.name
            }
            if (proxyField != null) {
                initProxies =
                    data.methods.firstOrNull { m ->
                        !m.isStatic && !m.isAbstract && !graph.isCtor(m.name) &&
                            m.params.isEmpty() && m.ret == "V" &&
                            runCatching {
                                val body = graph.decodeBody(helper, m)
                                body.fields.any {
                                    it.read && !it.isStatic && it.name == proxyField.name
                                } && body.calls.any { it.name == "add" }
                            }.getOrDefault(false)
                    }?.name
            }
        }.onFailure { graph.logWarn("SIDEBAR_AUTOMAP_RULE_HELPER_FAILED", it) }
        return SidebarHelperApi(
            initName,
            proxiesField,
            initProxies,
            helperSingletonField,
            helperSingletonFactory,
            helperNoArgConstructor,
        )
    }

    /** 语义名到入口字段名的映射：按 writeToParcel 的字段读取顺序与已知语义顺序逐项对应；出错时返回空表。 */
    fun resolveEntryFields(structure: SidebarStructure): Map<String, String> {
        var entryFields: Map<String, String> = emptyMap()
        runCatching {
            val entry = structure.entry ?: return@runCatching
            val mapped = LinkedHashMap<String, String>(entry.semantics.size)
            for (index in entry.semantics.indices) mapped[entry.semantics[index]] = entry.reads[index].name
            entryFields = mapped
        }.onFailure { graph.logWarn("SIDEBAR_AUTOMAP_RULE_ENTRY_FAILED", it) }
        return entryFields
    }
}
