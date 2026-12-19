package io.github.hoerire.free.apps

import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.logic.SidebarAutoMapDex
import io.github.hoerire.free.logic.SidebarAutoMapDex.AutoMapException
import io.github.hoerire.free.logic.SidebarAutoMapDexFormat
import io.github.hoerire.free.logic.SidebarAutoMapStructure
import io.github.hoerire.free.logic.SidebarDexClass
import io.github.hoerire.free.logic.SidebarStructure
import java.io.File
import java.io.ByteArrayOutputStream
import java.util.zip.ZipFile
import io.github.hoerire.free.logic.SidebarAutoMapCode
import io.github.hoerire.free.logic.SidebarDexBody
import io.github.hoerire.free.logic.SidebarDexMethodInfo
import java.util.IdentityHashMap

/**
 * 侧边栏 APK 的运行时自动解析入口（纯 Kotlin 解析 dex，不依赖 Android / DexKit）。
 *
 * 新 ROM 上 SmartSideBar 被 R8 混淆，而且同一版本号在不同设备上的混淆名都可能不同，
 * 所以不能只靠写死的短名。本对象读取已安装 APK 的 classes*.dex，按结构特征与字节码特征产出
 * 语义映射（方法名 / 字段名），供反射调用使用，结果见 [SidebarAutoMapResult]。
 *
 * 解码与结构推断在 logic/SidebarAutoMap*，APK 读取、类图缓存与各组定位规则在 apps/SidebarAutoMap*，
 * 本对象只负责入口、缓存、失败状态与编排。结果按进程缓存；解析失败记录一行诊断并返回 null，
 * 调用方按能力缺失降级。
 */
internal object SidebarAutoMap {
    private const val TAG = "FreeSidebarAutoMap"
    private const val SIDEBAR_PACKAGE = KnownPackages.SIDEBAR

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

    private fun parseApks(paths: List<String>): SidebarAutoMapResult? {
        val classes = LinkedHashMap<String, SidebarDexClass>(4096)
        var lastError: Throwable? = null
        for (path in paths) {
            val dexBytesList =
                try {
                    SidebarAutoMapDexSource.readDexEntries(path)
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
        val base = SidebarAutoMapClassGraph(classes, format, ::logWarn).buildResult(structure)
        val panel = runCatching { PanelAutoMap.resolvePaths(paths) }.getOrNull()
        return base.copy(
            panel = panel,
            panelStateCandidates = panel?.mainPanel?.stateCandidates.orEmpty(),
        )
    }

    /**
     * 定位规则的编排：按固定顺序执行各组规则并组装 [SidebarAutoMapResult]。
     * 顺序即 SIDEBAR_AUTOMAP_RULE_* 日志的输出先后；目录代理的定位结果供启动器的加载方法使用，
     * 因此目录代理规则先于启动器规则执行。
     */
    private fun SidebarAutoMapClassGraph.buildResult(structure: SidebarStructure): SidebarAutoMapResult {
        val helperRules = SidebarAutoMapHelperRules(this)
        val proxyRules = SidebarAutoMapProxyRules(this)
        val toolRules = SidebarAutoMapToolRules(this)
        val shortcutRules = SidebarAutoMapShortcutRules(this)
        val helper = helperRules.resolveHelper(structure)
        val dataProxy = proxyRules.resolveDataProxy(structure)
        val launcherLoad = proxyRules.resolveLauncherLoad(structure, dataProxy)
        val entryFields = helperRules.resolveEntryFields(structure)
        val toolHelper = toolRules.resolveToolHelper(structure)
        val absTool = toolRules.resolveAbsTool(structure)
        val shortcutHelper = shortcutRules.resolveShortcutHelper(structure)
        val shortcut = shortcutRules.resolveShortcut(structure)

        return SidebarAutoMapResult(
            helperClass = structure.helper.name,
            init = helper.init,
            proxiesField = helper.proxiesField,
            initProxies = helper.initProxies,
            helperSingletonField = helper.helperSingletonField,
            helperSingletonFactory = helper.helperSingletonFactory,
            helperNoArgConstructor = helper.helperNoArgConstructor,
            dataAccessor = dataProxy.dataAccessor,
            preload = dataProxy.preload,
            clearLike = dataProxy.clearLike,
            launcherLoad = launcherLoad,
            entryFields = entryFields,
            getToolByAlias = toolHelper.getToolByAlias,
            toolSingletonField = toolHelper.toolSingletonField,
            handle = absTool.handle,
            handleCounts = absTool.handleCounts,
            getShortcut = shortcutHelper.getShortcut,
            shortcutSingletonField = shortcutHelper.shortcutSingletonField,
            shortcutIconField = shortcut.shortcutIconField,
            shortcutGetIcon = shortcut.shortcutGetIcon,
            appPlatformLaunch = structure.appPlatformLaunch,
            absToolContextField = absTool.absToolContextField,
            toolHelperClass = toolHelper.toolHelperClass,
            toolSingletonFactory = toolHelper.toolSingletonFactory,
            shortcutHelperClass = structure.shortcutHelper?.name,
            entryBeanClass = structure.entry?.bean?.name,
            launcherProxyClass = structure.launcherProxy?.name,
            toolProxyClass = structure.toolProxy?.name,
            shortcutProxyClass = structure.shortcutProxy?.name,
            appPlatformClass = structure.appPlatformClass,
            screenIdentifyToolClass = absTool.screenIdentifyToolClass,
            appContextClass = structure.appContextClass,
            appContextField = structure.appContextField,
        )
    }
}

/**
 * 侧边栏 APK 的运行时自动解析结果：语义名到宿主成员名（方法名 / 字段名）的映射，供反射调用使用。
 *
 * 成员名全部来自已安装 APK 的 dex 结构证据与字节码证据（见 [SidebarAutoMap]）。为 null 的项表示证据不足，
 * 调用方按能力缺失降级；按写死的短名兜底会在宿主升级后指向错误的成员。
 */
internal data class SidebarAutoMapResult(
    val helperClass: String? = null,
    val init: String? = null,
    val proxiesField: String? = null,
    val initProxies: String? = null,
    val helperSingletonField: String? = null,
    /** 旧 ROM 的静态单例工厂（结构解析：无参、返回助手自身、写单例字段并 new 自身）。 */
    val helperSingletonFactory: String? = null,
    /** 助手类是否有公开无参构造（宿主 17.13 起没有静态工厂，只能构造后调用 init）。 */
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

/**
 * 侧边栏 APK 的 dex 读取：按 classes.dex、classes2.dex … 的顺序从侧边栏 APK 取出 dex 字节。
 *
 * 读取设上限：最多读取 MAX_DEX_FILES 个 dex，单个 APK 的 dex 总字节数超过 MAX_DEX_BYTES 时以
 * DEX_TOO_LARGE 结束本次读取。不设上限时，异常 APK 会无界占用侧边栏进程的内存。
 */
internal object SidebarAutoMapDexSource {
    private const val MAX_DEX_BYTES = DexAutoMapConstants.MAX_DEX_BYTES
    private const val MAX_DEX_FILES = DexAutoMapConstants.MAX_DEX_FILES

    /** 读取一个 APK 里全部 dex 的字节；APK 打不开或条目读取失败时抛出异常，由调用方记录诊断。 */
    fun readDexEntries(path: String): List<ByteArray> {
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
}

/** 识屏工具的处理方法体里出现的协议串；只有它出现在字节码常量里的工具类才被认作识屏工具。 */
internal const val SCREEN_IDENTIFY_MARK = "full_screen_ocr"

/** 集合写入/清空调用（结构判定，不依赖方法名或日志串）。 */
internal val MUTATING_COLLECTION_CALLS =
    setOf("add", "addAll", "clear", "remove", "removeAll", "retainAll", "removeIf")
internal val CLEARING_COLLECTION_CALLS =
    setOf("clear", "remove", "removeAll", "retainAll", "removeIf")

/**
 * 侧边栏 APK 的类图：一次解析期间全部类定义的访问入口，并缓存已解码的方法体。
 *
 * 各组定位规则共用同一份缓存，同一个方法的方法体只解码一次。解码失败不写入缓存：
 * 调用方每次仍取得同一场异常并按各自的规则降级，规则看到的证据与不缓存时一致。
 * 类图只在一次解析内使用，不跨线程共享。
 */
internal class SidebarAutoMapClassGraph(
    val classes: LinkedHashMap<String, SidebarDexClass>,
    val format: SidebarAutoMapDexFormat,
    private val warn: (String, Throwable?) -> Unit,
) {
    private val bodyCache = IdentityHashMap<SidebarDexMethodInfo, SidebarDexBody>()

    /** 解码一个方法的 code item；越界时抛出异常，由调用方决定跳过还是按空证据处理。 */
    fun decodeBody(cls: SidebarDexClass, method: SidebarDexMethodInfo): SidebarDexBody {
        bodyCache[method]?.let { return it }
        val decoded = SidebarAutoMapCode.decodeBody(cls, method, format)
        bodyCache[method] = decoded
        return decoded
    }

    fun isCollectionType(type: String): Boolean = SidebarAutoMapStructure.isCollectionType(type, format)

    fun isCtor(name: String): Boolean = SidebarAutoMapStructure.isCtor(name)

    fun isSubclass(candidate: SidebarDexClass, ancestor: String): Boolean =
        SidebarAutoMapStructure.isSubclass(candidate, ancestor, classes)

    /** 规则内的日志出口：日志码由入口统一输出，规则不直接依赖 android.util.Log。 */
    fun logWarn(message: String, throwable: Throwable? = null) = warn(message, throwable)
}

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

/** 代理基类的定位结果；为 null 的项表示该项证据不足。 */
internal class SidebarDataProxyApi(
    val dataField: String?,
    val dataAccessor: String?,
    val preload: String?,
    val clearLike: List<String>,
)

/**
 * 代理基类与目录代理的定位规则。
 *
 * 每组规则在独立的 runCatching 里执行：出错只记录该组的 SIDEBAR_AUTOMAP_RULE_* 日志并保留已定位的部分，
 * 其余规则照常执行；一组出错就放弃整个结果会让其余可用的能力一并缺失。
 */
internal class SidebarAutoMapProxyRules(private val graph: SidebarAutoMapClassGraph) {
    /**
     * 定位代理基类的数据集合字段、集合访问方法、预加载方法与清空类方法。
     *
     * - 清空类方法：方法体写数据集合字段，或对集合类型调用清空类方法。
     * - 预加载方法：排除集合访问方法后，第一个方法体非空、既不清空也不遍历（forEach / iterator / stream）的有体方法。
     * - 没有这样的方法时改取唯一的抽象无参 void 方法；抽象方法不止一个时，取被子类实现最多且唯一领先的那个。
     */
    fun resolveDataProxy(structure: SidebarStructure): SidebarDataProxyApi {
        var dataField: String? = null
        var dataAccessor: String? = null
        var preload: String? = null
        var clearLike: List<String> = emptyList()
        runCatching {
            val proxy = structure.dataProxy
            val data = proxy.data() ?: return@runCatching
            val collectionField = data.fields.firstOrNull { !it.isStatic && graph.isCollectionType(it.type) }?.name
            dataField = collectionField
            dataAccessor =
                data.methods.firstOrNull { m ->
                    !m.isStatic && !m.isAbstract && !graph.isCtor(m.name) && m.params.isEmpty() &&
                        graph.isCollectionType(m.ret)
                }?.name
            if (collectionField == null) return@runCatching
            val fieldName = collectionField
            val voidNoArg =
                data.methods.filter { m ->
                    !m.isStatic && !graph.isCtor(m.name) && m.params.isEmpty() && m.ret == "V"
                }
            val concrete = voidNoArg.filter { !it.isAbstract && it.codeOff > 0 }
            val bodies = HashMap<String, SidebarDexBody>()
            for (m in concrete) {
                bodies[m.name] =
                    runCatching { graph.decodeBody(proxy, m) }.getOrDefault(SidebarDexBody())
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
                    graph.isCollectionType(call.owner) && call.name in CLEARING_COLLECTION_CALLS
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
                                graph.classes.values.filter { candidate ->
                                    candidate.name != proxy.name && graph.isSubclass(candidate, proxy.name)
                                }
                            val overrideCounts = HashMap<String, Int>()
                            for (name in abstractCandidates) {
                                var count = 0
                                for (subclass in subclasses) {
                                    val subData = runCatching { subclass.data() }.getOrNull() ?: continue
                                    val override = subData.methods.firstOrNull { m ->
                                        m.name == name && !m.isStatic && !m.isAbstract && !graph.isCtor(m.name) &&
                                            m.params.isEmpty() && m.ret == "V" && m.codeOff > 0
                                    } ?: continue
                                    val body = runCatching { graph.decodeBody(subclass, override) }.getOrNull() ?: continue
                                    val touchesData = body.fields.any { it.owner == proxy.name && it.name == fieldName }
                                    val mutates = body.calls.any { call ->
                                        graph.isCollectionType(call.owner) && call.name in MUTATING_COLLECTION_CALLS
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
        }.onFailure { graph.logWarn("SIDEBAR_AUTOMAP_RULE_DATAPROXY_FAILED", it) }
        return SidebarDataProxyApi(dataField, dataAccessor, preload, clearLike)
    }

    /**
     * 定位目录代理里读取数据集合并写入加载标志的无参 void 方法：方法体直接修改集合，
     * 或者调用同类里同时读取数据集合与修改集合的方法。清空类方法与预加载方法不作为候选。
     */
    fun resolveLauncherLoad(structure: SidebarStructure, dataProxy: SidebarDataProxyApi): String? {
        val dataField = dataProxy.dataField
        val clearLike = dataProxy.clearLike
        val preload = dataProxy.preload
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
                body.calls.any { call -> graph.isCollectionType(call.owner) && call.name in MUTATING_COLLECTION_CALLS }
            val candidates =
                data.methods.filter { m ->
                    if (m.isStatic || m.isAbstract || graph.isCtor(m.name)) return@filter false
                    if (m.params.isNotEmpty() || m.ret != "V" || m.codeOff <= 0) return@filter false
                    if (m.name in clearSet || m.name == preloadName) return@filter false
                    val body = runCatching { graph.decodeBody(launcher, m) }.getOrDefault(SidebarDexBody())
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
                        val calleeBody = runCatching { graph.decodeBody(launcher, callee) }.getOrNull() ?: return@any false
                        readsData(calleeBody) && mutatesCollection(calleeBody)
                    }
                }
            launcherLoad = candidates.singleOrNull()?.name
        }.onFailure { graph.logWarn("SIDEBAR_AUTOMAP_RULE_LAUNCHER_FAILED", it) }
        return launcherLoad
    }
}

/** 快捷方式助手类的定位结果；为 null 的项表示该项证据不足。 */
internal class SidebarShortcutHelperApi(
    val getShortcut: String?,
    val shortcutSingletonField: String?,
)

/** 快捷方式类的定位结果；为 null 的项表示该项证据不足。 */
internal class SidebarShortcutApi(
    val shortcutIconField: String?,
    val shortcutGetIcon: String?,
)

/**
 * 快捷方式助手类与快捷方式类的定位规则。
 *
 * 每组规则在独立的 runCatching 里执行：出错只记录该组的 SIDEBAR_AUTOMAP_RULE_* 日志并保留已定位的部分，
 * 其余规则照常执行；一组出错就放弃整个结果会让其余可用的能力一并缺失。
 */
internal class SidebarAutoMapShortcutRules(private val graph: SidebarAutoMapClassGraph) {
    /** 定位快捷方式助手类的按标识取快捷方式方法与静态单例字段。 */
    fun resolveShortcutHelper(structure: SidebarStructure): SidebarShortcutHelperApi {
        var getShortcut: String? = null
        var shortcutSingletonField: String? = null
        runCatching {
            val shortcutHelper = structure.shortcutHelper ?: return@runCatching
            val shortcutDesc = structure.shortcut?.name
            val helperData = shortcutHelper.data() ?: return@runCatching
            getShortcut =
                helperData.methods.firstOrNull { m ->
                    !m.isStatic && !m.isAbstract && !graph.isCtor(m.name) && m.params.size == 1 &&
                        m.params[0] == DexAutoMapConstants.DESC_STRING && (shortcutDesc == null || m.ret == shortcutDesc)
                }?.name
            shortcutSingletonField =
                helperData.fields.firstOrNull { it.isStatic && it.type == shortcutHelper.name }?.name
        }.onFailure { graph.logWarn("SIDEBAR_AUTOMAP_RULE_SHORTCUT_HELPER_FAILED", it) }
        return SidebarShortcutHelperApi(getShortcut, shortcutSingletonField)
    }

    /** 定位快捷方式类里唯一的 byte[] 实例字段与无参的取图标方法。 */
    fun resolveShortcut(structure: SidebarStructure): SidebarShortcutApi {
        var shortcutIconField: String? = null
        var shortcutGetIcon: String? = null
        runCatching {
            val shortcut = structure.shortcut ?: return@runCatching
            val data = shortcut.data() ?: return@runCatching
            val byteFields = data.fields.filter { !it.isStatic && it.type == "[B" }
            shortcutIconField = byteFields.singleOrNull()?.name
            shortcutGetIcon =
                data.methods.firstOrNull { m ->
                    !m.isStatic && !m.isAbstract && !graph.isCtor(m.name) &&
                        m.params.isEmpty() && m.ret == "[B"
                }?.name
        }.onFailure { graph.logWarn("SIDEBAR_AUTOMAP_RULE_SHORTCUT_FAILED", it) }
        return SidebarShortcutApi(shortcutIconField, shortcutGetIcon)
    }
}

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
