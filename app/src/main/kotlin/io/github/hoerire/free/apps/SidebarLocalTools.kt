package io.github.hoerire.free.apps

import android.content.Context
import android.os.Process
import android.util.Log
import io.github.hoerire.free.apps.SidebarLocalToolReflection.unwrap
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.logic.SidebarToolUserIds

/**
 * 在本进程内直接加载侧边栏 APK 的 dex，读出工具 / 快捷方式 / 分身应用三类条目，
 * 并在本进程执行工具。
 *
 * 这里**没有任何跨进程调用**：不广播、不经过 system_server 转发、不 bindService。
 * App 进程和 system_server 各自 new 一份，各读各的。
 *
 * 本类只保留入口与编排：加载状态、失败原因与日志码的输出顺序。加载环境、目录读取、条目整理、图标与
 * 工具启动分别在 SidebarLocalTool* 协作类；条目类别、字段读取顺序与冷启动候选的判断在 logic/SidebarTool*。
 *
 * 依据：侧边栏靠助手类初始化工具 / 快捷方式 / 应用三组代理表，再通过各代理取数据；
 * 助手类、代理角色、入口字段与 Context 持有字段都由 SidebarAutoMap 从 APK dex 结构解析，
 * 不写死类名或成员名。工具表读取前会把结构解析出的应用级 Context 静态字段指向侧边栏包的
 * Context，之后的调用与侧边栏进程内完全一致。
 */
internal class SidebarLocalTools(private val context: Context) {
    init {
        // 应用进程启动即预热一次自动解析：目录页没打开时也要能在 logcat 里看到
        // SIDEBAR_AUTOMAP_OK / FAILED。解析结果按进程缓存，后续 load() 直接复用。
        // 作用域进程（有 ModuleRuntime.module）由 SidebarHookInstaller 带 APK 路径解析，
        // 这里不抢先，避免用不到位的 Context 先失败并被进程级 failed 缓存锁定。
        if (!io.github.hoerire.free.settings.HookRuntimeFlag.active) {
            Thread(
                Runnable { runCatching { SidebarAutoMap.resolve(context) } },
                "Free-SidebarAutoMap",
            ).apply { isDaemon = true }.start()
        }
    }

    private var state: State? = null

    /** 最近一次加载失败的原因（只为日志定位）。 */
    @Volatile
    var lastError: String? = null
        private set

    private val environment = SidebarLocalToolEnvironment(context) { lastError = it }
    private val helpers =
        SidebarLocalToolHelpers(
            warn = { code, throwable -> warn(code, throwable) },
            logText = { text -> Log.w(TAG, text) },
        )
    private val catalog = SidebarLocalToolCatalog(
        autoMap = environment::autoMap,
        helpers = helpers,
        warn = { code, throwable -> warn(code, throwable) },
    )
    private val icons = SidebarLocalToolIcons(context, helpers, environment::autoMap)
    private val entryBuilder = SidebarLocalToolEntries(environment::autoMap, icons)
    private val launcher =
        SidebarLocalToolLauncher(
            context,
            environment,
            helpers,
            entries = { state?.entries },
            ensureLoaded = { load() },
            info = { Log.i(TAG, it) },
        )

    private class State(val entries: List<SelectableEntry>)

    fun load(): List<SelectableEntry> = state?.entries ?: synchronized(this) {
        state?.entries ?: read().entries
    }

    fun invalidate() {
        synchronized(this) { state = null }
    }

    /**
     * 在**本进程**执行工具：解析出侧边栏自己的工具实例，直接调 auto.handle 解析出的方法。
     *
     * 与原生侧边栏一致，handle 里的启动逻辑（Intent / 厂商 API）原样保留，
     * 模块侧不复制任何单工具的映射。
     */
    fun launch(alias: String, beforeLaunch: () -> Boolean): Boolean {
        Log.d(TAG, "SIDEBAR_LOCAL_LAUNCH_ENTER_" + alias)
        val instance = try {
            launcher.tool(alias)
        } catch (caught: Throwable) {
            warn("SIDEBAR_LOCAL_LAUNCH_RESOLVE_FAILED_" + alias, unwrap(caught))
            null
        } ?: run {
            warn("SIDEBAR_LOCAL_LAUNCH_NO_TOOL_" + alias, null)
            return false
        }
        Log.d(TAG, "SIDEBAR_LOCAL_TOOL_FOUND_" + alias + "_" + instance.javaClass.name)
        if (!beforeLaunch()) {
            warn("SIDEBAR_LOCAL_GUARD_FALSE_" + alias, null)
            return false
        }
        return try {
            launcher.handle(instance)
            Log.d(TAG, "SIDEBAR_LOCAL_LAUNCHED_" + alias)
            true
        } catch (caught: Throwable) {
            warn("SIDEBAR_LOCAL_LAUNCH_FAILED_" + alias, unwrap(caught))
            // 工具自身 handle() 异常、没有产出 Intent 时，走统一冷启动常量的应用入口兜底。
            runCatching { launcher.fallbackColdStartApp(instance, alias) }
            false
        }
    }

    private fun read(): State {
        val (packageContext, loader) = environment.contextAndLoader() ?: run {
            warn("SIDEBAR_LOCAL_CONTEXT_LOADER_FAILED_" + (lastError ?: "UNKNOWN"), null)
            return State(emptyList())
        }
        val beans = try {
            catalog.entryBeans(packageContext, loader)
        } catch (caught: Throwable) {
            lastError = "ENTRY_BEANS_FAILED"
            warn("SIDEBAR_LOCAL_ENTRY_BEANS_FAILED", unwrap(caught))
            emptyList()
        }
        // 兜底路径单独包一层：该路径失败时不得再抛出，以免覆盖 entryBeans 的失败原因。
        val toolsOnly =
            if (beans.isEmpty()) {
                runCatching { catalog.toolsOnly(packageContext, loader) }
                    .onFailure {
                        warn("SIDEBAR_LOCAL_TOOLS_ONLY_FAILED", unwrap(it))
                        if (lastError == null) lastError = "TOOLS_ONLY_FAILED"
                    }
                    .getOrDefault(emptyList())
            } else {
                emptyList()
            }
        val source = beans.ifEmpty { toolsOnly }
        val ownerUserId = SidebarToolUserIds.userIdOfUid(Process.myUid())
        val result =
            entryBuilder.entries(source, packageContext, loader, ownerUserId) {
                warn("SIDEBAR_LOCAL_BEAN_FAILED", unwrap(it))
            }
        val built = State(result)
        synchronized(this) { state = built }
        lastError = if (result.isEmpty()) "EMPTY" else null
        val kinds = result.groupingBy { (it.pinned as PinnedTarget.Sidebar).kind }.eachCount()
        Log.d(TAG, "SIDEBAR_LOCAL_ENTRIES_" + result.size + "_" + kinds)
        return built
    }

    private fun warn(code: String, throwable: Throwable?) {
        Log.w(TAG, code, throwable)
    }

    private companion object {
        const val TAG = "FreeSidebarLocal"
    }
}
