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
