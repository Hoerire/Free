package io.github.hoerire.free.logic

/**
 * 更多面板的侧边栏 dex 解析：不依赖类图的纯判断。
 *
 * 描述符换算、集合类型识别与构造方法识别直接按输入判断；EntryBean 构造与 LauncherAppProxy
 * 查找/创建方法的参数语义沿方法体的寄存器流转追踪每个参数的来源，不按参数顺序假设。
 * 方法体与指令流经 lambda 按需读取：未走到对应分支时不触发解码。
 */
internal object PanelAutoMapRules {
    /** 反射用的描述符 → 类名（Lfoo/bar; → foo.bar）。非对象描述符原样返回斜杠替换结果。 */
    fun classNameOf(descriptor: String?): String? {
if (descriptor == null) return null
if (descriptor.length >= 3 && descriptor.startsWith("L") && descriptor.endsWith(";")) {
    return descriptor.substring(1, descriptor.length - 1).replace('/', '.')
}
return descriptor.replace('/', '.')
    }

    /** 集合类型：已知集合描述符，或 java.util / java.util.concurrent / android.util 下按后缀识别的集合。 */
    fun isCollectionType(type: String, format: PanelAutoMapDexFormat): Boolean {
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

    fun isCtor(name: String): Boolean = name == "<init>" || name == "<clinit>"

    /** EntryBean 5 参构造的参数形态：3 String + 2 int，或 ColorOS 15 的 3 String + int + boolean；不要求参数顺序。 */
    fun hasEntryBeanCtorShape(m: PanelDexMethodInfo, format: PanelAutoMapDexFormat): Boolean {
        if (m.name != "<init>" || m.params.size != 5) return false
        val sorted = m.params.sorted().joinToString(",")
        val modern =
            listOf("I", "I", format.stringDescriptor, format.stringDescriptor, format.stringDescriptor)
                .sorted().joinToString(",")
        val legacy =
            listOf("I", "Z", format.stringDescriptor, format.stringDescriptor, format.stringDescriptor)
                .sorted().joinToString(",")
        return sorted == modern || sorted == legacy
    }

    /**
     * EntryBean 5 参构造的参数语义顺序（alias/pkg/activity/type/mutiUserId）。
     * 通过 ctor 体内 iput 的参数来源 + 剩余 String 参数推出，不依赖参数顺序假设。
     */
    fun entryCtorParams(
        entryMethods: List<PanelDexMethodInfo>,
        entryFields: Map<String, String>,
        format: PanelAutoMapDexFormat,
        readParamOrigins: (PanelDexMethodInfo) -> Map<Int, Int>,
        readHierarchyNames: () -> Set<String>,
        readInsns: (PanelDexMethodInfo) -> List<PanelDexInsn>,
    ): List<String> {
        if (entryFields.isEmpty()) return emptyList()
        val cands = entryMethods.filter { m ->
            if (m.name != "<init>" || m.params.size != 5) return@filter false
            if (m.params.count { it == format.stringDescriptor } != 3) return@filter false
            // 依据：现代布局（17）为 3 String + 2 int（alias/pkg/activity/type/mutiUserId）；
            // ColorOS 15 为 3 String + int + boolean（最后一个参数写 mIsCloned）。
            (m.params.count { it == "I" } == 2) ||
                (m.params.count { it == "I" } == 1 && m.params.count { it == "Z" } == 1)
        }
        if (cands.size != 1) return emptyList()
        val m = cands[0]
        if (m.codeOff <= 0) return emptyList()
        val legacyCloneCtor = m.params.count { it == "Z" } == 1
        val reverse = HashMap<String, String>(entryFields.size)
        // ColorOS 15 的 Parcel 里同一个 mIsCloned 同时出现在 isCloned / isZoomCloneEnable 两个语义位；
        // 反向映射保留先出现的主语义，同一字段才不会被记成后出现的语义。
        for ((semantic, fieldName) in entryFields) {
            if (fieldName !in reverse) reverse[fieldName] = semantic
        }
        val origins = readParamOrigins(m).toMutableMap()
        if (origins.isEmpty()) return emptyList()
        val assigned = arrayOfNulls<String>(m.params.size)
        val hierarchyNames = readHierarchyNames()
        for (ins in readInsns(m)) {
            val op = ins.op
            when {
                op == 0x01 || op == 0x04 || op == 0x07 || op == 0x02 || op == 0x05 || op == 0x08 -> {
                    val dst = ins.dst
                    val src = ins.srcReg
                    if (dst != null) {
                        val origin = if (src != null) origins[src] else null
                        if (origin != null) origins[dst] = origin else origins.remove(dst)
                    }
                }
                op in 0x0a..0x0d || op in 0x12..0x15 || op == 0x1a || op == 0x1b ||
                    op == 0x1c || op == 0x1f || op == 0x20 || op == 0x22 || op == 0x23 -> {
                    ins.dst?.let { origins.remove(it) }
                }
                op in 0x59..0x5f || op in 0x67..0x6d -> {
                    val f = ins.field
                    val valueReg = ins.dst
                    if (f != null && valueReg != null && f.owner in hierarchyNames) {
                        val origin = origins[valueReg]
                        val semantic = reverse[f.name]
                        if (origin != null && origin in assigned.indices &&
                            semantic != null && semantic != "alias" && semantic != "label"
                        ) {
                            assigned[origin] = semantic
                        }
                    }
                }
                op in 0x52..0x58 || op in 0x60..0x66 -> {
                    ins.dst?.let { origins.remove(it) }
                }
            }
        }
        val remainingStrings =
            m.params.indices.filter { assigned[it] == null && m.params[it] == format.stringDescriptor }
        if (remainingStrings.size == 1) assigned[remainingStrings[0]] = "alias"
        val list = ArrayList<String>(assigned.size)
        for (item in assigned) list.add(item ?: return emptyList())
        val required =
            if (legacyCloneCtor) {
                setOf("alias", "pkg", "activity", "type", "isCloned")
            } else {
                setOf("alias", "pkg", "activity", "type", "mutiUserId")
            }
        if (list.toSet().size != 5 || !list.containsAll(required)) return emptyList()
        return list
    }

    /**
     * LauncherAppProxy 的 find/create 三参方法（2 String + 1 int）的参数语义：
     * 唯一的 int 是 userId；通过 find 字节码里 EntryBean 的 pkg/activity 字段（或读取单字段的
     * 访问方法）与参数寄存器的比较推导两个 String 参数的顺序。
     * 调用方保证 EntryBean 类存在。
     */
    fun launcherParams(
        m: PanelDexMethodInfo?,
        entryFields: Map<String, String>,
        format: PanelAutoMapDexFormat,
        entryHierarchy: () -> List<PanelDexClass>,
        methods: (PanelDexClass) -> List<PanelDexMethodInfo>,
        body: (PanelDexClass, PanelDexMethodInfo) -> PanelDexBody,
        readParamOrigins: () -> Map<Int, Int>,
        readInsns: () -> List<PanelDexInsn>,
    ): List<String> {
        if (m == null || entryFields.isEmpty()) return emptyList()
        val params = m.params
        if (params.size != 3 || params.count { it == format.stringDescriptor } != 2 || m.codeOff <= 0) {
            return emptyList()
        }
        val discriminatorIndex =
            when {
                params.count { it == "I" } == 1 && params.count { it == "Z" } == 0 -> params.indexOf("I")
                params.count { it == "Z" } == 1 && params.count { it == "I" } == 0 -> params.indexOf("Z")
                else -> return emptyList()
            }
        val discriminatorRole = if (params[discriminatorIndex] == "I") "userId" else "isCloned"
        val roles = arrayOfNulls<String>(params.size)
        roles[discriminatorIndex] = discriminatorRole
        val pkgField = entryFields["pkg"] ?: return emptyList()
        val activityField = entryFields["activity"] ?: return emptyList()
        val hierarchy = entryHierarchy()
        val entryNames = hierarchy.map { it.name }.toSet()
        val accessorSemantic =
            accessorSemantics(hierarchy, entryNames, methods, body, format, pkgField, activityField)
        return launcherRoles(
            params,
            roles,
            discriminatorRole,
            pkgField,
            activityField,
            entryNames,
            accessorSemantic,
            readParamOrigins,
            readInsns,
            format,
        )
    }

    /** EntryBean 的访问方法语义：无参、返回 String 且方法体只读一个自身字段的方法，按所读字段记为 pkg / activity。 */
    private fun accessorSemantics(
        entryHierarchy: List<PanelDexClass>,
        entryNames: Set<String>,
        methods: (PanelDexClass) -> List<PanelDexMethodInfo>,
        body: (PanelDexClass, PanelDexMethodInfo) -> PanelDexBody,
        format: PanelAutoMapDexFormat,
        pkgField: String,
        activityField: String,
    ): Map<String, String> {
        val accessorSemantic = HashMap<String, String>()
        for (ec in entryHierarchy) {
            for (gm in methods(ec)) {
                if (gm.isStatic || gm.params.isNotEmpty() || gm.ret != format.stringDescriptor || gm.codeOff <= 0) continue
                val reads = body(ec, gm).fields.filter { f ->
                    f.read && !f.isStatic && f.owner in entryNames
                }
                if (reads.size == 1) {
                    val fieldName = reads[0].name
                    if (fieldName == pkgField) {
                        accessorSemantic[ec.name + "#" + gm.name] = "pkg"
                    } else if (fieldName == activityField) {
                        accessorSemantic[ec.name + "#" + gm.name] = "activity"
                    }
                }
            }
        }
        return accessorSemantic
    }

    /** 沿指令流维护「寄存器 → 参数下标 / 语义」，把 pkg / activity 语义落到尚未定角色的 String 参数上。 */
    private fun launcherRoles(
        params: List<String>,
        roles: Array<String?>,
        discriminatorRole: String,
        pkgField: String,
        activityField: String,
        entryNames: Set<String>,
        accessorSemantic: Map<String, String>,
        readParamOrigins: () -> Map<Int, Int>,
        readInsns: () -> List<PanelDexInsn>,
        format: PanelAutoMapDexFormat,
    ): List<String> {
        val origins = readParamOrigins().toMutableMap()
        if (origins.isEmpty()) return emptyList()
        val paramRegs = origins.keys.toSet()
        fun clearOrigin(dst: Int?) {
            if (dst != null && dst !in paramRegs) origins.remove(dst)
        }
        val regSem = HashMap<Int, String>()
        var pendingResult: String? = null
        for (ins in readInsns()) {
            val op = ins.op
            when {
                op == 0x01 || op == 0x04 || op == 0x07 || op == 0x02 || op == 0x05 || op == 0x08 -> {
                    val dst = ins.dst
                    val src = ins.srcReg
                    if (dst != null) {
                        val origin = if (src != null) origins[src] else null
                        if (origin != null) origins[dst] = origin else clearOrigin(dst)
                        val sem = if (src != null) regSem[src] else null
                        if (sem != null) regSem[dst] = sem else regSem.remove(dst)
                    }
                    pendingResult = null
                }
                op in 0x0a..0x0d -> {
                    val dst = ins.dst
                    if (dst != null) {
                        clearOrigin(dst)
                        val pending = pendingResult
                        if (pending != null) regSem[dst] = pending else regSem.remove(dst)
                    }
                    pendingResult = null
                }
                op in 0x12..0x15 || op == 0x1a || op == 0x1b || op == 0x1c || op == 0x1f ||
                    op == 0x20 || op == 0x22 || op == 0x23 -> {
                    ins.dst?.let {
                        clearOrigin(it)
                        regSem.remove(it)
                    }
                    pendingResult = null
                }
                ins.field != null -> {
                    val f = ins.field
                    val dst = ins.dst
                    if (f != null && dst != null) {
                        clearOrigin(dst)
                        val isRead = op in 0x52..0x58 || op in 0x60..0x66
                        val instanceRead = op in 0x52..0x58
                        var sem: String? = null
                        if (isRead && instanceRead && f.owner in entryNames) {
                            if (f.name == pkgField) sem = "pkg"
                            else if (f.name == activityField) sem = "activity"
                        }
                        if (sem != null) regSem[dst] = sem else regSem.remove(dst)
                    }
                    pendingResult = null
                }
                ins.ref != null -> {
                    val ref = ins.ref
                    val args = ins.argRegs
                    if (ref != null && args != null) {
                        for (i in args.indices) {
                            val sem = regSem[args[i]] ?: continue
                            if (sem != "pkg" && sem != "activity") continue
                            for (j in args.indices) {
                                if (i == j) continue
                                val origin = origins[args[j]] ?: continue
                                if (origin < 0 || origin >= params.size) continue
                                if (params[origin] != format.stringDescriptor) continue
                                if (roles[origin] != null) continue
                                if (sem == "pkg" && roles.contains("pkg")) continue
                                if (sem == "activity" && roles.contains("activity")) continue
                                roles[origin] = sem
                            }
                        }
                        val key = ref.owner + "#" + ref.name
                        pendingResult =
                            if (ref.params.isEmpty() && ref.ret == format.stringDescriptor &&
                                accessorSemantic.containsKey(key)
                            ) {
                                accessorSemantic[key]
                            } else {
                                null
                            }
                    } else {
                        pendingResult = null
                    }
                }
                else -> pendingResult = null
            }
        }
        if (roles.any { it == null }) return emptyList()
        if (!roles.contains("pkg") || !roles.contains("activity") || !roles.contains(discriminatorRole)) {
            return emptyList()
        }
        val out = ArrayList<String>(roles.size)
        for (role in roles) out.add(role ?: return emptyList())
        return out
    }
}
