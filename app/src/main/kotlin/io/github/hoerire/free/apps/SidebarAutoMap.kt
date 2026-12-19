package io.github.hoerire.free.apps

import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.logic.SidebarAutoMapCode
import io.github.hoerire.free.logic.SidebarAutoMapDex
import io.github.hoerire.free.logic.SidebarAutoMapDex.AutoMapException
import io.github.hoerire.free.logic.SidebarAutoMapDexFormat
import io.github.hoerire.free.logic.SidebarAutoMapStructure
import io.github.hoerire.free.logic.SidebarDexBody
import io.github.hoerire.free.logic.SidebarDexClass
import io.github.hoerire.free.logic.SidebarDexMethodInfo
import io.github.hoerire.free.logic.SidebarStructure
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipFile

/**
 * 侧边栏 APK 的运行时自动解析（纯 Kotlin 解析 dex，不依赖 Android / DexKit）。
 *
 * 新 ROM 上 SmartSideBar 被 R8 混淆，而且同一版本号在不同设备上的混淆名都可能不同，
 * 所以不能只靠写死的短名。这里直接读已安装 APK 的 classes*.dex：
 * 结构特征 + 字节码特征 → 语义映射（方法名 / 字段名），供反射调用使用。
 *
 * 只解析目标类以及 AbsTool 子类的签名；只有需要判定行为的目标方法才解码字节码。
 * 结果按进程缓存；解析失败记录一行诊断并返回 null，调用方按能力缺失降级。
 */
internal data class SidebarAutoMapResult(
    val helperClass: String? = null,
    val init: String? = null,
    val proxiesField: String? = null,
    val initProxies: String? = null,
    val helperSingletonField: String? = null,
    /** 旧 ROM 的静态单例工厂（结构解析：无参、返回助手自身、写单例字段并 new 自身）。 */
    val helperSingletonFactory: String? = null,
    /** 助手类是否有公开无参构造（17.13 不再有静态工厂，只能构造后 init）。 */
    val helperNoArgConstructor: Boolean = false,
    val dataAccessor: String? = null,
    val preload: String? = null,
    val clearLike: List<String> = emptyList(),
    val launcherLoad: String? = null,
    /** 语义名（alias/label/iconRes/type/pkg/category/mutiUserId/isHidden/...）→ 实际字段名。 */
    val entryFields: Map<String, String> = emptyMap(),
    val getToolByAlias: String? = null,
    val toolSingletonField: String? = null,
    val handle: String? = null,
    /** 形如 "k=26" 的覆盖计数摘要，按次数降序，仅用于诊断。 */
    val handleCounts: List<String> = emptyList(),
    val getShortcut: String? = null,
    val shortcutSingletonField: String? = null,
    val shortcutIconField: String? = null,
    val shortcutGetIcon: String? = null,
    val panelStateCandidates: List<String> = emptyList(),
    val appPlatformLaunch: String? = null,
    /** 工具基类的 Context 实例字段（按字段类型定位，不依赖字段名）。 */
    val absToolContextField: String? = null,
    /** 工具助手类描述符（结构解析，供面板工具入口加载）。 */
    val toolHelperClass: String? = null,
    /** 工具助手的静态无参工厂（读取 toolSingletonField 并返回自身，无则 null）。 */
    val toolSingletonFactory: String? = null,
    /** 快捷方式助手类描述符（结构解析，供快捷方式图标读取）。 */
    val shortcutHelperClass: String? = null,
    /** EntryBean 类描述符（由 Parcelable 读写结构与字段类型序列定位）。 */
    val entryBeanClass: String? = null,
    /** 三个目录代理类描述符（由 DataProxy 子类的方法签名结构定位）。 */
    val launcherProxyClass: String? = null,
    val toolProxyClass: String? = null,
    val shortcutProxyClass: String? = null,
    /** 平台启动工具类与静态 (Intent)V 启动方法（按调用形状结构定位）。 */
    val appPlatformClass: String? = null,
    /** 识屏工具类（AbsTool 子类中处理体含识屏协议串的唯一子类）。 */
    val screenIdentifyToolClass: String? = null,
    /** 助手使用的应用级 Context 静态字段（由助手类方法体引用结构定位）。 */
    val appContextClass: String? = null,
    val appContextField: String? = null,
    /** 「更多」面板内容的完整结构映射。 */
    val panel: PanelAutoMapResult? = null,
) {
    fun entryField(semantic: String): String? = entryFields[semantic]

    fun summary(): String {
        val fields = entryFields
        return buildString {
            append("i=").append(initProxies ?: "-")
            append(";x=").append(proxiesField ?: "-")
            append(";d=").append(dataAccessor ?: "-")
            append(";p=").append(preload ?: "-")
            append(";l=").append(launcherLoad ?: "-")
            append(";t=").append(getToolByAlias ?: "-")
            append(";h=").append(handle ?: "-")
            handleCounts.firstOrNull()?.let { first ->
                val count = first.substringAfter("=", "")
                if (count.isNotEmpty()) append(":").append(count)
            }
            append(";s=").append(getShortcut ?: "-")
            append(";c=").append(shortcutIconField ?: shortcutGetIcon ?: "-")
            append(";S=").append(panelStateCandidates.firstOrNull() ?: "-")
            append(";a=").append(appPlatformLaunch ?: "-")
            append(";f=")
                .append(fields["alias"] ?: "-").append("/")
                .append(fields["label"] ?: "-").append("/")
                .append(fields["iconRes"] ?: "-").append("/")
                .append(fields["type"] ?: "-").append("/")
                .append(fields["pkg"] ?: "-").append("/")
                .append(fields["category"] ?: "-").append("/")
                .append(fields["mutiUserId"] ?: "-").append("/")
                .append(fields["isHidden"] ?: "-")
            append(";P=").append(panel?.summary() ?: "-")
        }.take(360)
    }
}

internal object SidebarAutoMap {
    private const val TAG = "FreeSidebarAutoMap"
    private const val SIDEBAR_PACKAGE = KnownPackages.SIDEBAR
    private const val MAX_DEX_BYTES = DexAutoMapConstants.MAX_DEX_BYTES
    private const val MAX_DEX_FILES = DexAutoMapConstants.MAX_DEX_FILES

    private const val DESC_CONTEXT = DexAutoMapConstants.DESC_CONTEXT
    private const val DESC_STRING = DexAutoMapConstants.DESC_STRING
    private const val SCREEN_IDENTIFY_MARK = "full_screen_ocr"

    /** 集合写入/清空调用（结构判定，不依赖方法名或日志串）。 */
    private val MUTATING_COLLECTION_CALLS =
        setOf("add", "addAll", "clear", "remove", "removeAll", "retainAll", "removeIf")
    private val CLEARING_COLLECTION_CALLS =
        setOf("clear", "remove", "removeAll", "retainAll", "removeIf")

    /** dex 格式常量：指令宽度表、描述符与集合类型和「更多」面板解析共用，统一取自 DexAutoMapConstants。 */
    private val format =
        SidebarAutoMapDexFormat(
            insnWidth = DexAutoMapConstants.INSN_WIDTH,
            stringDescriptor = DexAutoMapConstants.DESC_STRING,
            objectDescriptor = DexAutoMapConstants.DESC_OBJECT,
            contextDescriptor = DexAutoMapConstants.DESC_CONTEXT,
            collectionTypes = DexAutoMapConstants.COLLECTION_TYPES,
            parcelSemanticsFor = { types -> DexAutoMapConstants.parcelSchemaFor(types)?.semantics },
        )

    @Volatile
    private var cached: SidebarAutoMapResult? = null

    @Volatile
    private var failed = false

    private val lock = Any()

    /** 供调用方获取需要扫描的 APK 路径（base + split）。 */
    @Suppress("DEPRECATION")
    fun apkPaths(context: Context): List<String> {
        val pm = context.packageManager ?: return emptyList()
        val info =
            runCatching { pm.getApplicationInfo(SIDEBAR_PACKAGE, 0) }.getOrNull()
                ?: runCatching {
                    pm.getApplicationInfo(SIDEBAR_PACKAGE, PackageManager.ApplicationInfoFlags.of(0))
                }.getOrNull()
                ?: return emptyList()
        val paths = ArrayList<String>(1 + (info.splitSourceDirs?.size ?: 0))
        info.sourceDir?.takeIf { it.isNotBlank() }?.let(paths::add)
        info.splitSourceDirs?.forEach { split -> split?.takeIf { it.isNotBlank() }?.let(paths::add) }
        return paths.distinct()
    }

    /** 解析入口。成功结果按进程缓存；失败只诊断一次并返回 null。 */
    fun resolve(context: Context): SidebarAutoMapResult? {
        cached?.let { return it }
        val paths = runCatching { apkPaths(context) }.getOrElse { emptyList() }
        return resolvePaths(paths)
    }

    /** 已经拿到 APK 路径时直接解析（侧边栏进程里 applicationInfo 自带 sourceDir/splitSourceDirs）。 */
    fun resolvePaths(paths: List<String>): SidebarAutoMapResult? {
        cached?.let { return it }
        synchronized(lock) {
            cached?.let { return it }
            if (failed) return null
            val cleanPaths = paths.filter { it.isNotBlank() }.distinct()
            if (cleanPaths.isEmpty()) {
                fail("NO_APK")
                return null
            }
            val result =
                try {
                    parseApks(cleanPaths)
                } catch (caught: AutoMapException) {
                    logWarn("SIDEBAR_AUTOMAP_PARSE_FAILED_" + caught.reason, caught)
                    null.also { pendingReason = caught.reason }
                } catch (caught: Throwable) {
                    logWarn("SIDEBAR_AUTOMAP_PARSE_FAILED", caught)
                    null.also { pendingReason = caught.javaClass.simpleName.ifBlank { "EXCEPTION" } }
                }
            if (result == null) {
                fail(pendingReason ?: "UNKNOWN")
                return null
            }
            cached = result
            val code = "SIDEBAR_AUTOMAP_OK_" + result.summary()
            logInfo(code)
            moduleWarn(code)
            return result
        }
    }

    /** 已解析结果（供「更多」面板注入器等复用，不触发重新解析）。 */
    fun cachedResult(): SidebarAutoMapResult? = cached

    @Volatile
    private var pendingReason: String? = null

    private fun logWarn(message: String, throwable: Throwable? = null) {
        runCatching { Log.w(TAG, message, throwable) }
    }

    private fun logInfo(message: String) {
        runCatching { Log.i(TAG, message) }
    }

    private fun moduleWarn(code: String) {
        runCatching { io.github.hoerire.free.log.ModuleLog.warn(code, null) }
    }

    private fun fail(reason: String) {
        failed = true
        val clean = reason.take(96)
        val code = "SIDEBAR_AUTOMAP_FAILED_" + clean
        logWarn(code)
        moduleWarn(code)
    }


    /** 方法体解码与结构判断的转调：实现在 logic/SidebarAutoMap*，格式常量经 [format] 传入。 */
    private fun decodeBody(cls: SidebarDexClass, method: SidebarDexMethodInfo): SidebarDexBody =
        SidebarAutoMapCode.decodeBody(cls, method, format)

    private fun isCollectionType(type: String): Boolean =
        SidebarAutoMapStructure.isCollectionType(type, format)

    private fun isCtor(name: String): Boolean = SidebarAutoMapStructure.isCtor(name)

    private fun isSubclass(candidate: SidebarDexClass, ancestor: String, classes: Map<String, SidebarDexClass>): Boolean =
        SidebarAutoMapStructure.isSubclass(candidate, ancestor, classes)

    private fun parseApks(paths: List<String>): SidebarAutoMapResult? {
        val classes = LinkedHashMap<String, SidebarDexClass>(4096)
        var lastError: Throwable? = null
        for (path in paths) {
            val dexBytesList =
                try {
                    readDexEntries(path)
                } catch (caught: Throwable) {
                    lastError = caught
                    logWarn("SIDEBAR_AUTOMAP_APK_FAILED_" + File(path).name, caught)
                    emptyList()
                }
            for (bytes in dexBytesList) {
                try {
                    val dex = SidebarAutoMapDex.parse(bytes)
                    for (def in dex.classDefs) {
                        if (!classes.containsKey(def.name)) classes[def.name] = def
                    }
                } catch (caught: Throwable) {
                    lastError = caught
                    logWarn("SIDEBAR_AUTOMAP_DEX_FAILED", caught)
                }
            }
        }
        if (classes.isEmpty()) {
            throw AutoMapException(lastError?.let { it.javaClass.simpleName.ifBlank { "NO_DEX" } } ?: "NO_DEX")
        }
        val structure = SidebarAutoMapStructure.resolve(classes, format) ?: throw AutoMapException("NO_HELPER")
        val base = buildResult(classes, structure)
        val panel = runCatching { PanelAutoMap.resolvePaths(paths) }.getOrNull()
        return base.copy(
            panel = panel,
            panelStateCandidates = panel?.mainPanel?.stateCandidates.orEmpty(),
        )
    }

    private fun readDexEntries(path: String): List<ByteArray> {
        val result = ArrayList<ByteArray>()
        ZipFile(File(path)).use { zip ->
            val entries =
                zip.entries().asSequence()
                    .filter { entry ->
                        !entry.isDirectory && DexAutoMapConstants.DEX_ENTRY.matches(entry.name)
                    }
                    .sortedBy { entry -> DexAutoMapConstants.dexOrder(entry.name) }
                    .take(MAX_DEX_FILES)
                    .toList()
            for (entry in entries) {
                zip.getInputStream(entry).use { input ->
                    val output = ByteArrayOutputStream(entry.size.coerceAtLeast(0L).coerceAtMost(8L * 1024 * 1024).toInt())
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        total += read
                        if (total > MAX_DEX_BYTES) throw AutoMapException("DEX_TOO_LARGE")
                        output.write(buffer, 0, read)
                    }
                    result.add(output.toByteArray())
                }
            }
        }
        return result
    }

    private fun buildResult(classes: LinkedHashMap<String, SidebarDexClass>, structure: SidebarStructure): SidebarAutoMapResult {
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
                    !m.isStatic && !m.isAbstract && !isCtor(m.name) && m.params.size == 1 &&
                        m.params[0] == "Landroid/content/Context;" && m.ret == "V"
                }?.name
            val proxyField = data.fields.firstOrNull { !it.isStatic && isCollectionType(it.type) }
            proxiesField = proxyField?.name
            helperSingletonField =
                data.fields.firstOrNull { it.isStatic && it.type == helper.name }?.name
            if (helperSingletonField != null) {
                helperSingletonFactory =
                    data.methods.firstOrNull { m ->
                        m.isStatic && !m.isAbstract && !isCtor(m.name) && m.params.isEmpty() &&
                            m.ret == helper.name &&
                            runCatching {
                                val body = decodeBody(helper, m)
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
                        !m.isStatic && !m.isAbstract && !isCtor(m.name) &&
                            m.params.isEmpty() && m.ret == "V" &&
                            runCatching {
                                val body = decodeBody(helper, m)
                                body.fields.any {
                                    it.read && !it.isStatic && it.name == proxyField.name
                                } && body.calls.any { it.name == "add" }
                            }.getOrDefault(false)
                    }?.name
            }
        }.onFailure { logWarn("SIDEBAR_AUTOMAP_RULE_HELPER_FAILED", it) }

        var dataField: String? = null
        var dataAccessor: String? = null
        var preload: String? = null
        var clearLike: List<String> = emptyList()
        runCatching {
            val proxy = structure.dataProxy
            val data = proxy.data() ?: return@runCatching
            val collectionField = data.fields.firstOrNull { !it.isStatic && isCollectionType(it.type) }?.name
            dataField = collectionField
            dataAccessor =
                data.methods.firstOrNull { m ->
                    !m.isStatic && !m.isAbstract && !isCtor(m.name) && m.params.isEmpty() &&
                        isCollectionType(m.ret)
                }?.name
            if (collectionField == null) return@runCatching
            val fieldName = collectionField
            val voidNoArg =
                data.methods.filter { m ->
                    !m.isStatic && !isCtor(m.name) && m.params.isEmpty() && m.ret == "V"
                }
            val concrete = voidNoArg.filter { !it.isAbstract && it.codeOff > 0 }
            val bodies = HashMap<String, SidebarDexBody>()
            for (m in concrete) {
                bodies[m.name] =
                    runCatching { decodeBody(proxy, m) }.getOrDefault(SidebarDexBody())
            }
            fun touchesData(body: SidebarDexBody): Boolean =
                body.fields.any { it.owner == proxy.name && it.name == fieldName }
            fun isClearOrDestroy(body: SidebarDexBody): Boolean {
                if (!touchesData(body)) return false
                if (body.fields.any { f ->
                        !f.read && !f.isStatic && f.owner == proxy.name && f.name == fieldName
                    }
                ) return true
                return body.calls.any { call ->
                    isCollectionType(call.owner) && call.name in CLEARING_COLLECTION_CALLS
                }
            }
            fun isPrintOrDump(body: SidebarDexBody): Boolean =
                body.calls.any { call ->
                    call.name == "forEach" || call.name == "iterator" ||
                        call.name == "stream" || call.name == "parallelStream"
                } && body.fields.any { field ->
                    field.read && !field.isStatic && field.name == fieldName
                }
            clearLike =
                concrete.filter { m -> isClearOrDestroy(bodies[m.name] ?: SidebarDexBody()) }
                    .map { it.name }.distinct()
            val clearSet = clearLike.toSet()
            val concretePreload =
                concrete.firstOrNull { m ->
                    val body = bodies[m.name] ?: SidebarDexBody()
                    m.name != dataAccessor && m.name !in clearSet &&
                        !body.isEmpty && !isClearOrDestroy(body) && !isPrintOrDump(body)
                }
            preload = concretePreload?.name
            if (preload == null) {
                val abstractCandidates =
                    voidNoArg.filter { it.isAbstract || it.codeOff == 0L }
                        .map { it.name }.distinct()
                preload =
                    when {
                        abstractCandidates.size == 1 -> abstractCandidates[0]
                        abstractCandidates.isNotEmpty() -> {
                            val subclasses =
                                classes.values.filter { candidate ->
                                    candidate.name != proxy.name && isSubclass(candidate, proxy.name, classes)
                                }
                            val overrideCounts = HashMap<String, Int>()
                            for (name in abstractCandidates) {
                                var count = 0
                                for (subclass in subclasses) {
                                    val subData = runCatching { subclass.data() }.getOrNull() ?: continue
                                    val override = subData.methods.firstOrNull { m ->
                                        m.name == name && !m.isStatic && !m.isAbstract && !isCtor(m.name) &&
                                            m.params.isEmpty() && m.ret == "V" && m.codeOff > 0
                                    } ?: continue
                                    val body = runCatching { decodeBody(subclass, override) }.getOrNull() ?: continue
                                    val touchesData = body.fields.any { it.owner == proxy.name && it.name == fieldName }
                                    val mutates = body.calls.any { call ->
                                        isCollectionType(call.owner) && call.name in MUTATING_COLLECTION_CALLS
                                    }
                                    if (touchesData || mutates) count++
                                }
                                if (count > 0) overrideCounts[name] = count
                            }
                            val ranked =
                                abstractCandidates.filter { (overrideCounts[it] ?: 0) > 0 }
                                    .sortedByDescending { overrideCounts[it] ?: 0 }
                            val top = ranked.firstOrNull()
                            if (top != null && ranked.count { (overrideCounts[it] ?: 0) == (overrideCounts[top] ?: 0) } == 1) {
                                top
                            } else {
                                null
                            }
                        }
                        else -> null
                    }
            }
        }.onFailure { logWarn("SIDEBAR_AUTOMAP_RULE_DATAPROXY_FAILED", it) }

        var launcherLoad: String? = null
        runCatching {
            val launcher = structure.launcherProxy ?: return@runCatching
            val data = launcher.data() ?: return@runCatching
            val proxyName = structure.dataProxy.name
            val fieldName = dataField ?: return@runCatching
            val clearSet = clearLike.toSet()
            val preloadName = preload
            fun readsData(body: SidebarDexBody): Boolean =
                body.fields.any { it.owner == proxyName && it.name == fieldName && it.read }
            fun mutatesCollection(body: SidebarDexBody): Boolean =
                body.calls.any { call -> isCollectionType(call.owner) && call.name in MUTATING_COLLECTION_CALLS }
            val candidates =
                data.methods.filter { m ->
                    if (m.isStatic || m.isAbstract || isCtor(m.name)) return@filter false
                    if (m.params.isNotEmpty() || m.ret != "V" || m.codeOff <= 0) return@filter false
                    if (m.name in clearSet || m.name == preloadName) return@filter false
                    val body = runCatching { decodeBody(launcher, m) }.getOrDefault(SidebarDexBody())
                    if (!readsData(body)) return@filter false
                    val writesLoaderFlag =
                        body.fields.any { f -> !f.read && f.isStatic && f.owner == launcher.name && f.type == "Z" }
                    if (!writesLoaderFlag) return@filter false
                    if (mutatesCollection(body)) return@filter true
                    body.calls.any { call ->
                        if (call.owner != launcher.name) return@any false
                        val callee = data.methods.firstOrNull { cm ->
                            cm.name == call.name && cm.params == call.params && cm.ret == call.ret
                        } ?: return@any false
                        if (callee.codeOff <= 0) return@any false
                        val calleeBody = runCatching { decodeBody(launcher, callee) }.getOrNull() ?: return@any false
                        readsData(calleeBody) && mutatesCollection(calleeBody)
                    }
                }
            launcherLoad = candidates.singleOrNull()?.name
        }.onFailure { logWarn("SIDEBAR_AUTOMAP_RULE_LAUNCHER_FAILED", it) }

        var entryFields: Map<String, String> = emptyMap()
        runCatching {
            val entry = structure.entry ?: return@runCatching
            val mapped = LinkedHashMap<String, String>(entry.semantics.size)
            for (index in entry.semantics.indices) mapped[entry.semantics[index]] = entry.reads[index].name
            entryFields = mapped
        }.onFailure { logWarn("SIDEBAR_AUTOMAP_RULE_ENTRY_FAILED", it) }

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
                    !m.isStatic && !m.isAbstract && !isCtor(m.name) && m.params.size == 1 &&
                        m.params[0] == "Ljava/lang/String;" &&
                        (absToolDesc == null || m.ret == absToolDesc)
                }?.name
            toolSingletonField =
                data.fields.firstOrNull { it.isStatic && it.type == helperClass.name }?.name
            val singletonName = toolSingletonField
            if (singletonName != null) {
                val candidates =
                    data.methods.filter { m ->
                        m.isStatic && !m.isAbstract && !isCtor(m.name) && m.params.isEmpty() &&
                            m.ret == helperClass.name &&
                            runCatching {
                                decodeBody(helperClass, m).fields.any { access ->
                                    access.read && access.isStatic &&
                                        access.owner == helperClass.name && access.name == singletonName
                                }
                            }.getOrDefault(false)
                    }
                val creating =
                    candidates.firstOrNull { m ->
                        runCatching { decodeBody(helperClass, m).news.any { it == helperClass.name } }
                            .getOrDefault(false)
                    }
                val writing =
                    candidates.firstOrNull { m ->
                        runCatching {
                            decodeBody(helperClass, m).fields.any { access ->
                                !access.read && access.isStatic &&
                                    access.owner == helperClass.name && access.name == singletonName
                            }
                        }.getOrDefault(false)
                    }
                toolSingletonFactory = (creating ?: writing ?: candidates.firstOrNull())?.name
            }
        }.onFailure { logWarn("SIDEBAR_AUTOMAP_RULE_TOOL_FAILED", it) }

        var handle: String? = null
        var handleCounts: List<String> = emptyList()
        var absToolContextField: String? = null
        var screenIdentifyToolClass: String? = null
        runCatching {
            val absTool = structure.absTool ?: return@runCatching
            val absData = absTool.data() ?: return@runCatching
            absToolContextField =
                absData.fields.firstOrNull { !it.isStatic && it.type == DESC_CONTEXT }?.name
            val subclasses =
                classes.values.filter { candidate ->
                    candidate.name != absTool.name && isSubclass(candidate, absTool.name, classes)
                }
            val counts = HashMap<String, Int>()
            for (candidate in subclasses) {
                val data = runCatching { candidate.data() }.getOrNull() ?: continue
                val names = HashSet<String>()
                for (m in data.methods) {
                    if (!m.isStatic && !m.isAbstract && !isCtor(m.name) &&
                        m.params.isEmpty() && m.ret == "V"
                    ) {
                        names.add(m.name)
                    }
                }
                for (name in names) counts[name] = (counts[name] ?: 0) + 1
            }
            val declared =
                absData.methods.filter { m ->
                    !m.isStatic && !isCtor(m.name) && m.params.isEmpty() && m.ret == "V"
                }.filter { m ->
                    val body = runCatching { decodeBody(absTool, m) }.getOrDefault(SidebarDexBody())
                    if (body.calls.any { call ->
                            isCollectionType(call.owner) && call.name in CLEARING_COLLECTION_CALLS
                        }
                    ) return@filter false
                    if (body.fields.any { f -> !f.isStatic && !f.read && isCollectionType(f.type) }) return@filter false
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
                            !m.isStatic && !m.isAbstract && !isCtor(m.name) && m.name == handleMethod &&
                                m.params.isEmpty() && m.ret == "V" && m.codeOff > 0
                        } ?: return@filter false
                        val body = runCatching { decodeBody(candidate, override) }.getOrNull() ?: return@filter false
                        body.constStrings.any { it.contains(SCREEN_IDENTIFY_MARK) }
                    }.map { it.name }.distinct()
                screenIdentifyToolClass = identify.singleOrNull()
            }
        }.onFailure { logWarn("SIDEBAR_AUTOMAP_RULE_ABSTOOL_FAILED", it) }

        var getShortcut: String? = null
        var shortcutSingletonField: String? = null
        var shortcutIconField: String? = null
        var shortcutGetIcon: String? = null
        runCatching {
            val shortcutHelper = structure.shortcutHelper ?: return@runCatching
            val shortcutDesc = structure.shortcut?.name
            val helperData = shortcutHelper.data() ?: return@runCatching
            getShortcut =
                helperData.methods.firstOrNull { m ->
                    !m.isStatic && !m.isAbstract && !isCtor(m.name) && m.params.size == 1 &&
                        m.params[0] == DESC_STRING && (shortcutDesc == null || m.ret == shortcutDesc)
                }?.name
            shortcutSingletonField =
                helperData.fields.firstOrNull { it.isStatic && it.type == shortcutHelper.name }?.name
        }.onFailure { logWarn("SIDEBAR_AUTOMAP_RULE_SHORTCUT_HELPER_FAILED", it) }
        runCatching {
            val shortcut = structure.shortcut ?: return@runCatching
            val data = shortcut.data() ?: return@runCatching
            val byteFields = data.fields.filter { !it.isStatic && it.type == "[B" }
            shortcutIconField = byteFields.singleOrNull()?.name
            shortcutGetIcon =
                data.methods.firstOrNull { m ->
                    !m.isStatic && !m.isAbstract && !isCtor(m.name) &&
                        m.params.isEmpty() && m.ret == "[B"
                }?.name
        }.onFailure { logWarn("SIDEBAR_AUTOMAP_RULE_SHORTCUT_FAILED", it) }

        val appPlatformClass = structure.appPlatformClass
        val appPlatformLaunch = structure.appPlatformLaunch
        val shortcutHelperClass = structure.shortcutHelper?.name
        val entryBeanClass = structure.entry?.bean?.name
        val appContextClass = structure.appContextClass
        val appContextField = structure.appContextField

        return SidebarAutoMapResult(
            helperClass = helper.name,
            init = initName,
            proxiesField = proxiesField,
            initProxies = initProxies,
            helperSingletonField = helperSingletonField,
            helperSingletonFactory = helperSingletonFactory,
            helperNoArgConstructor = helperNoArgConstructor,
            dataAccessor = dataAccessor,
            preload = preload,
            clearLike = clearLike,
            launcherLoad = launcherLoad,
            entryFields = entryFields,
            getToolByAlias = getToolByAlias,
            toolSingletonField = toolSingletonField,
            handle = handle,
            handleCounts = handleCounts,
            getShortcut = getShortcut,
            shortcutSingletonField = shortcutSingletonField,
            shortcutIconField = shortcutIconField,
            shortcutGetIcon = shortcutGetIcon,
            appPlatformLaunch = appPlatformLaunch,
            absToolContextField = absToolContextField,
            toolHelperClass = toolHelperClass,
            toolSingletonFactory = toolSingletonFactory,
            shortcutHelperClass = shortcutHelperClass,
            entryBeanClass = entryBeanClass,
            launcherProxyClass = structure.launcherProxy?.name,
            toolProxyClass = structure.toolProxy?.name,
            shortcutProxyClass = structure.shortcutProxy?.name,
            appPlatformClass = appPlatformClass,
            screenIdentifyToolClass = screenIdentifyToolClass,
            appContextClass = appContextClass,
            appContextField = appContextField,
        )
    }
}
