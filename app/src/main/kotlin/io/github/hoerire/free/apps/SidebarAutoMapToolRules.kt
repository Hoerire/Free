package io.github.hoerire.free.apps

import io.github.hoerire.free.logic.SidebarDexBody
import io.github.hoerire.free.logic.SidebarStructure

/** 工具助手类的定位结果；为 null 的项表示该项证据不足。 */
internal class SidebarToolHelperApi(
    val getToolByAlias: String?,
    val toolSingletonField: String?,
    val toolHelperClass: String?,
    val toolSingletonFactory: String?,
)

/** 工具基类的定位结果；为 null 的项表示该项证据不足。 */
internal class SidebarAbsToolApi(
    val handle: String?,
    val handleCounts: List<String>,
    val absToolContextField: String?,
    val screenIdentifyToolClass: String?,
)

/**
 * 工具助手类与工具基类的定位规则。
 *
 * 每组规则在独立的 runCatching 里执行：出错只记录该组的 SIDEBAR_AUTOMAP_RULE_* 日志并保留已定位的部分，
 * 其余规则照常执行；一组出错就放弃整个结果会让其余可用的能力一并缺失。
 */
internal class SidebarAutoMapToolRules(private val graph: SidebarAutoMapClassGraph) {
    /**
     * 定位工具助手类的按别名取工具方法、静态单例字段与单例工厂。
     * 工厂只认读取静态单例字段的静态无参方法；其中优先取 new 自身的，其次写单例字段的，最后取第一个。
     */
    fun resolveToolHelper(structure: SidebarStructure): SidebarToolHelperApi {
        var getToolByAlias: String? = null
        var toolSingletonField: String? = null
        var toolHelperClass: String? = null
        var toolSingletonFactory: String? = null
        runCatching {
            val helperClass = structure.toolHelper ?: return@runCatching
            val data = helperClass.data() ?: return@runCatching
            val absToolDesc = structure.absTool?.name
            toolHelperClass = helperClass.name
            getToolByAlias =
                data.methods.firstOrNull { m ->
                    !m.isStatic && !m.isAbstract && !graph.isCtor(m.name) && m.params.size == 1 &&
                        m.params[0] == "Ljava/lang/String;" &&
                        (absToolDesc == null || m.ret == absToolDesc)
                }?.name
            toolSingletonField =
                data.fields.firstOrNull { it.isStatic && it.type == helperClass.name }?.name
            val singletonName = toolSingletonField
            if (singletonName != null) {
                val candidates =
                    data.methods.filter { m ->
                        m.isStatic && !m.isAbstract && !graph.isCtor(m.name) && m.params.isEmpty() &&
                            m.ret == helperClass.name &&
                            runCatching {
                                graph.decodeBody(helperClass, m).fields.any { access ->
                                    access.read && access.isStatic &&
                                        access.owner == helperClass.name && access.name == singletonName
                                }
                            }.getOrDefault(false)
                    }
                val creating =
                    candidates.firstOrNull { m ->
                        runCatching { graph.decodeBody(helperClass, m).news.any { it == helperClass.name } }
                            .getOrDefault(false)
                    }
                val writing =
                    candidates.firstOrNull { m ->
                        runCatching {
                            graph.decodeBody(helperClass, m).fields.any { access ->
                                !access.read && access.isStatic &&
                                    access.owner == helperClass.name && access.name == singletonName
                            }
                        }.getOrDefault(false)
                    }
                toolSingletonFactory = (creating ?: writing ?: candidates.firstOrNull())?.name
            }
        }.onFailure { graph.logWarn("SIDEBAR_AUTOMAP_RULE_TOOL_FAILED", it) }
        return SidebarToolHelperApi(getToolByAlias, toolSingletonField, toolHelperClass, toolSingletonFactory)
    }

    /**
     * 定位工具基类的 Context 字段与点击处理方法，并给出诊断用的覆盖计数。
     *
     * - 点击处理方法：基类声明的无参 void 方法里，被最多子类覆盖且唯一领先的那个；并列时不下结论。
     * - 识屏工具类：处理方法的实现体里含识屏协议串的唯一子类。
     */
    fun resolveAbsTool(structure: SidebarStructure): SidebarAbsToolApi {
        var handle: String? = null
        var handleCounts: List<String> = emptyList()
        var absToolContextField: String? = null
        var screenIdentifyToolClass: String? = null
        runCatching {
            val absTool = structure.absTool ?: return@runCatching
            val absData = absTool.data() ?: return@runCatching
            absToolContextField =
                absData.fields.firstOrNull { !it.isStatic && it.type == DexAutoMapConstants.DESC_CONTEXT }?.name
            val subclasses =
                graph.classes.values.filter { candidate ->
                    candidate.name != absTool.name && graph.isSubclass(candidate, absTool.name)
                }
            val counts = HashMap<String, Int>()
            for (candidate in subclasses) {
                val data = runCatching { candidate.data() }.getOrNull() ?: continue
                val names = HashSet<String>()
                for (m in data.methods) {
                    if (!m.isStatic && !m.isAbstract && !graph.isCtor(m.name) &&
                        m.params.isEmpty() && m.ret == "V"
                    ) {
                        names.add(m.name)
                    }
                }
                for (name in names) counts[name] = (counts[name] ?: 0) + 1
            }
            val declared =
                absData.methods.filter { m ->
                    !m.isStatic && !graph.isCtor(m.name) && m.params.isEmpty() && m.ret == "V"
                }.filter { m ->
                    val body = runCatching { graph.decodeBody(absTool, m) }.getOrDefault(SidebarDexBody())
                    if (body.calls.any { call ->
                            graph.isCollectionType(call.owner) && call.name in CLEARING_COLLECTION_CALLS
                        }
                    ) return@filter false
                    if (body.fields.any { f -> !f.isStatic && !f.read && graph.isCollectionType(f.type) }) return@filter false
                    true
                }.map { it.name }.distinct()
            val ranked =
                declared.filter { (counts[it] ?: 0) > 0 }
                    .sortedByDescending { counts[it] ?: 0 }
                    .map { it to (counts[it] ?: 0) }
            val top = ranked.firstOrNull()
            handle =
                if (top != null && ranked.count { it.second == top.second } == 1) top.first else null
            handleCounts = ranked.take(6).map { (name, count) -> name + "=" + count }
            if (handle != null) {
                val handleMethod = handle
                val identify =
                    subclasses.filter { candidate ->
                        val data = runCatching { candidate.data() }.getOrNull() ?: return@filter false
                        val override = data.methods.firstOrNull { m ->
                            !m.isStatic && !m.isAbstract && !graph.isCtor(m.name) && m.name == handleMethod &&
                                m.params.isEmpty() && m.ret == "V" && m.codeOff > 0
                        } ?: return@filter false
                        val body = runCatching { graph.decodeBody(candidate, override) }.getOrNull() ?: return@filter false
                        body.constStrings.any { it.contains(SCREEN_IDENTIFY_MARK) }
                    }.map { it.name }.distinct()
                screenIdentifyToolClass = identify.singleOrNull()
            }
        }.onFailure { graph.logWarn("SIDEBAR_AUTOMAP_RULE_ABSTOOL_FAILED", it) }
        return SidebarAbsToolApi(handle, handleCounts, absToolContextField, screenIdentifyToolClass)
    }
}
