package io.github.hoerire.free.apps

import io.github.hoerire.free.logic.PanelDexClass
import io.github.hoerire.free.logic.PanelDexMethodInfo

/**
 * 更多面板的侧边栏 dex 解析的适配器规则（AllAppRecyclerAdapter 及其超类链）：
 * 数据字段、点击回调字段、观察者类型，以及 RecyclerView.Adapter 的数据通知方法。
 */
internal class PanelAutoMapAdapterRules(private val graph: PanelAutoMapClassGraph) {

    /** 适配器回调字段 → Holder 中同类型字段的对应关系。 */
    private class CallbackMapping(val adapterField: String, val holderClass: String, val holderField: String)

    /** 适配器的数据字段与创建 ViewHolder 的方法。 */
    private class AdapterData(val dataField: PanelField?, val onCreateVH: PanelDexMethodInfo?)

    /** 超类链上的数据通知方法。 */
    private class NotifySymbols(
        val notifyChanged: PanelSymbol?,
        val notifyRangeInserted: PanelSymbol?,
        val registerObserver: PanelSymbol?,
        val all: List<PanelSymbol>,
    )

    fun resolveAdapter(core: PanelAutoMapCoreClasses): AdapterApi {
        val data = resolveAdapterData(core)
        val itemClickField = resolveItemClickField(core, data.dataField, data.onCreateVH)
        val observerInfo = resolveObserver(core)
        val notify = resolveNotifySymbols(core)
        return AdapterApi(
            dataField = data.dataField,
            itemClickField = itemClickField,
            observerClass = observerInfo?.first,
            observerOnChanged = observerInfo?.second,
            observerOnItemRangeInserted = observerInfo?.third,
            notifyDataSetChanged = notify.notifyChanged,
            notifyItemRangeInserted = notify.notifyRangeInserted,
            registerAdapterDataObserver = notify.registerObserver,
            notifyMethods = notify.all,
        )
    }

    private fun resolveAdapterData(core: PanelAutoMapCoreClasses): AdapterData {
        val adapterCls = core.adapterCls
        val adapterDataField =
            adapterCls?.let { ac ->
                val cands = graph.fields(ac).filter { f -> !f.isStatic && f.type == DESC_LIST }
                if (cands.size == 1) {
                    graph.fieldSymbol(ac, cands[0])
                } else {
                    val getItemCount = graph.methods(ac).firstOrNull { it.name == "getItemCount" && it.params.isEmpty() }
                    val readNames =
                        getItemCount?.let { graph.body(ac, it).fields.filter { f -> f.read && f.owner == ac.name }.map { it.name } }.orEmpty()
                    cands.firstOrNull { it.name in readNames }?.let { graph.fieldSymbol(ac, it) }
                }
            }
        val onCreateVH =
            adapterCls?.let { ac ->
                val cands =
                    graph.methods(ac).filter { m ->
                        !m.isStatic && m.params.size == 2 && m.params[0] == DESC_VIEW_GROUP &&
                            m.params[1] == "I" && m.codeOff > 0 && m.ret != "V"
                    }
                // ColorOS 15 同时保留 bridge(返回基类) 与真实实现(返回具体 Holder)，排除 synthetic/bridge。
                cands.filter { m -> (m.flags and 0x1040) == 0 }.singleOrNull() ?: cands.singleOrNull()
            }
        return AdapterData(adapterDataField, onCreateVH)
    }

    /** 点击回调字段；取不到数据字段或创建方法时不产出。 */
    private fun resolveItemClickField(
        core: PanelAutoMapCoreClasses,
        adapterDataField: PanelField?,
        onCreateVH: PanelDexMethodInfo?,
    ): PanelField? {
        val adapterCls = core.adapterCls
        var itemClickField: PanelField? = null
        runCatching {
            val ac = adapterCls ?: return@runCatching
            val creating = onCreateVH ?: return@runCatching
            if (adapterDataField == null) return@runCatching
            val cbFields = graph.fields(ac).filter { !it.isStatic && graph.isFuncInterface(it.type, 2) }.map { it.name }.toSet()
            val adapterFieldType = graph.fields(ac).associate { it.name to it.type }

            fun typeMatches(af: String, holderOwner: String, holderField: String): Boolean {
                val hf = graph.fields(graph.cls(holderOwner)).firstOrNull { it.name == holderField } ?: return false
                return hf.type == adapterFieldType[af]
            }

            val mappings = ArrayList<CallbackMapping>()
            val regMap = HashMap<Int, String>()
            for (it in graph.insns(ac, creating)) {
                when (it.op) {
                    0x07, 0x01, 0x04, 0x02, 0x05, 0x08 -> {
                        val dst = it.dst
                        val src = it.srcReg
                        if (dst != null) {
                            if (src != null && regMap.containsKey(src)) regMap[dst] = regMap.getValue(src)
                            else regMap.remove(dst)
                        }
                    }
                }
                if (it.op in 0x0a..0x0d || it.op in 0x12..0x15) {
                    it.dst?.let { regMap.remove(it) }
                }
                val f = it.field
                val ref = it.ref
                if (f != null) {
                    val read = it.op <= 0x58 || it.op in 0x60..0x66
                    val isStatic = it.op >= 0x60
                    if (read && !isStatic) {
                        val dst = it.dst
                        if (dst != null) {
                            if (f.owner == ac.name && f.name in cbFields) regMap[dst] = f.name
                            else regMap.remove(dst)
                        }
                    } else if (!read && !isStatic) {
                        val af = it.dst?.let { regMap[it] }
                        if (af != null && af in cbFields && f.owner != ac.name && typeMatches(af, f.owner, f.name)) {
                            mappings.add(CallbackMapping(af, f.owner, f.name))
                        }
                    }
                } else if (ref != null && ref.owner != ac.name && ref.owner != DESC_OBJECT && it.argRegs != null) {
                    val oc = graph.cls(ref.owner)
                    if (oc != null) {
                        val callee = graph.methods(oc).firstOrNull { x ->
                            x.name == ref.name && x.params == ref.params && x.ret == ref.ret
                        }
                        if (callee != null) {
                            val calleeBody = graph.body(oc, callee)
                            for (i in 1 until it.argRegs.size) {
                                val af = regMap[it.argRegs[i]] ?: continue
                                if (af !in cbFields) continue
                                for (cf in calleeBody.fields) {
                                    if (!cf.read && !cf.isStatic && cf.owner == ref.owner &&
                                        typeMatches(af, ref.owner, cf.name)
                                    ) {
                                        mappings.add(CallbackMapping(af, ref.owner, cf.name))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 点击回调的判别：Holder 中调用 Function2 且返回 V 的方法所读的回调字段即 itemClick。
            val holderClickFields = HashMap<String, String?>()
            for (m in mappings.map { it.holderClass }.distinct()) {
                val hc = graph.cls(m) ?: continue
                var clickField: String? = null
                for (hm in graph.methods(hc)) {
                    if (hm.codeOff <= 0) continue
                    val hb = graph.body(hc, hm)
                    if (!hb.calls.any { x -> x.name == "invoke" && x.params.size == 2 }) continue
                    val hf = hb.fields.firstOrNull { x ->
                        x.read && x.owner == hc.name && graph.isFuncInterface(x.type, 2)
                    } ?: continue
                    if (hm.ret == "V") clickField = hf.name
                }
                holderClickFields[hc.name] = clickField
            }
            fun pick(predicate: (CallbackMapping) -> Boolean): String? {
                val hit = mappings.filter(predicate)
                if (hit.isEmpty()) return null
                val names = hit.map { it.adapterField }.distinct()
                return if (names.size == 1) names[0] else null
            }
            val clickAdapterField =
                pick { mp ->
                    val click = holderClickFields[mp.holderClass] ?: return@pick false
                    mp.holderField == click
                }
            fun findAdapterField(name: String?): PanelField? =
                name?.let { n -> graph.fields(ac).firstOrNull { it.name == n && !it.isStatic }?.let { graph.fieldSymbol(ac, it) } }
            itemClickField = findAdapterField(clickAdapterField)
        }.onFailure { graph.logWarn("PANEL_AUTOMAP_RULE_ADAPTER_CALLBACKS_FAILED", it) }
        return itemClickField
    }

    /** 观察者回调：从 notifyDataSetChanged / notifyItemRangeInserted 出发沿调用链找到的、作用在观察者类型上的方法名。 */
    private fun resolveObserver(core: PanelAutoMapCoreClasses): Triple<String?, String?, String?>? {
        val adapterCls = core.adapterCls
        return adapterCls?.let { ac ->
            val chain = graph.hierarchy(ac).drop(1)
            val registerM = chain.asSequence().mapNotNull { c ->
                graph.methods(c).firstOrNull { m -> m.name == "registerAdapterDataObserver" && m.params.size == 1 && m.ret == "V" }
            }.firstOrNull()
            val observerDesc = registerM?.params?.firstOrNull()
            val notifyCls = chain.firstOrNull { c ->
                graph.methods(c).any { m -> m.name == "notifyDataSetChanged" && m.params.isEmpty() && m.ret == "V" }
            }
            fun resolveObserverTarget(notifyName: String): String? {
                if (observerDesc == null || notifyCls == null) return null
                val startM =
                    graph.methods(notifyCls).firstOrNull { m -> m.name == notifyName && m.params.size == 2 && m.ret == "V" }
                        ?: graph.methods(notifyCls).firstOrNull { m -> m.name == notifyName && m.params.isEmpty() && m.ret == "V" }
                        ?: return null
                val queue = java.util.ArrayDeque<Triple<PanelDexClass, PanelDexMethodInfo, Int>>()
                queue.add(Triple(notifyCls, startM, 0))
                val seen = HashSet<String>()
                while (queue.isNotEmpty()) {
                    val node = queue.removeFirst()
                    val nodeClass = node.first
                    val nodeMethod = node.second
                    val nodeDepth = node.third
                    if (nodeDepth > 4) continue
                    val key = nodeClass.name + "#" + nodeMethod.name + "(" + nodeMethod.params.joinToString(",") + ")" + nodeMethod.ret
                    if (!seen.add(key)) continue
                    val b = graph.body(nodeClass, nodeMethod)
                    for (call in b.calls) {
                        if (call.owner == observerDesc) return call.name
                        if (call.owner.startsWith("Ljava/")) continue
                        val tc = graph.cls(call.owner) ?: continue
                        val tm = graph.methods(tc).firstOrNull { x ->
                            x.name == call.name && x.params == call.params && x.ret == call.ret
                        } ?: continue
                        if (tm.codeOff > 0) queue.add(Triple(tc, tm, nodeDepth + 1))
                    }
                }
                return null
            }
            Triple(observerDesc, resolveObserverTarget("notifyDataSetChanged"), resolveObserverTarget("notifyItemRangeInserted"))
        }
    }

    private fun resolveNotifySymbols(core: PanelAutoMapCoreClasses): NotifySymbols {
        val adapterCls = core.adapterCls
        val adapterSuperChain = adapterCls?.let { graph.hierarchy(it).drop(1) }.orEmpty()
        var notifyOwner: PanelDexClass? = null
        var notifyInfo: PanelDexMethodInfo? = null
        var registerOwner: PanelDexClass? = null
        var registerInfo: PanelDexMethodInfo? = null
        var rangeOwner: PanelDexClass? = null
        var rangeInfo: PanelDexMethodInfo? = null
        for (chainCls in adapterSuperChain) {
            if (notifyInfo == null) {
                val m = graph.methods(chainCls).firstOrNull { it.name == "notifyDataSetChanged" && it.params.isEmpty() && it.ret == "V" }
                if (m != null) {
                    notifyOwner = chainCls
                    notifyInfo = m
                }
            }
            if (rangeInfo == null) {
                val m = graph.methods(chainCls).firstOrNull { m ->
                    m.name == "notifyItemRangeInserted" && m.params.size == 2 &&
                        m.params[0] == "I" && m.params[1] == "I" && m.ret == "V"
                }
                if (m != null) {
                    rangeOwner = chainCls
                    rangeInfo = m
                }
            }
            if (registerInfo == null) {
                val m = graph.methods(chainCls).firstOrNull { it.name == "registerAdapterDataObserver" && it.params.size == 1 && it.ret == "V" }
                if (m != null) {
                    registerOwner = chainCls
                    registerInfo = m
                }
            }
        }
        val notifyMethodSymbols = ArrayList<PanelSymbol>()
        val seenNotify = HashSet<String>()
        for (chainCls in adapterSuperChain) {
            for (m in graph.methods(chainCls)) {
                if (m.isStatic || m.isAbstract || graph.isCtor(m.name)) continue
                if (!m.name.startsWith("notify") || m.ret != "V" || m.codeOff <= 0) continue
                val sym = graph.symbol(chainCls, m)
                val key = sym.owner + "#" + sym.name + sym.params.joinToString(",")
                if (seenNotify.add(key)) notifyMethodSymbols.add(sym)
            }
        }
        val notifySymbol = if (notifyOwner != null && notifyInfo != null) graph.symbol(notifyOwner, notifyInfo) else null
        val rangeSymbol = if (rangeOwner != null && rangeInfo != null) graph.symbol(rangeOwner, rangeInfo) else null
        val registerSymbol = if (registerOwner != null && registerInfo != null) graph.symbol(registerOwner, registerInfo) else null
        return NotifySymbols(notifySymbol, rangeSymbol, registerSymbol, notifyMethodSymbols)
    }
}

