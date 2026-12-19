package io.github.hoerire.free.apps

import android.content.Context
import android.content.pm.PackageManager
import io.github.hoerire.free.apps.SidebarLocalToolReflection.declaredMethod
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.logic.SidebarToolLaunchRules
import io.github.hoerire.free.platform.coloros.ToolLaunchDispatcher

/**
 * 工具的解析、调用与失败兜底：按别名从宿主工具表取出工具实例并调用其处理方法；处理失败时读出工具声明的
 * 目标包，按顺序尝试冷启动应用入口。
 *
 * 与原生侧边栏一致，处理方法里的启动逻辑（Intent / 厂商 API）原样保留，模块侧不复制任何单工具的映射。
 *
 * @param context 当前进程的 Context，用来查询包是否安装。
 * @param environment 宿主代码的加载环境。
 * @param helpers 宿主助手类的单例获取与初始化。
 * @param entries 当前已加载的目录；冷启动兜底从这里取工具条目的包名，目录未加载时为 null。
 * @param ensureLoaded 解析工具前先执行：读取目录时助手初始化会创建工具助手单例，未读过目录的进程里该单例为 null。
 * @param info 输出 INFO 级日志码。
 */
internal class SidebarLocalToolLauncher(
    private val context: Context,
    private val environment: SidebarLocalToolEnvironment,
    private val helpers: SidebarLocalToolHelpers,
    private val entries: () -> List<SelectableEntry>?,
    private val ensureLoaded: () -> Unit,
    private val info: (code: String) -> Unit,
) {
    /** 按别名取工具实例；加载环境、结构解析结果或任一成员缺失时返回 null。 */
    fun tool(alias: String): Any? {
        // 必须先 load()：助手 init 会顺带创建工具助手单例并写入静态字段，
        // 还没读过目录的进程直接读静态字段会是 null。
        ensureLoaded()
        val loader = environment.contextAndLoader()?.second ?: return null
        val auto = environment.autoMap() ?: return null
        val methodName = auto.getToolByAlias ?: return null
        val helperName = auto.toolHelperClass?.let { panelClassName(it) } ?: return null
        val helperClass = loader.loadClass(helperName)
        val helper = helpers.helperInstance(helperClass, auto.toolSingletonField) ?: return null
        val method = declaredMethod(helperClass, methodName, String::class.java) ?: return null
        return runCatching { method.invoke(helper, alias) }.getOrNull()
    }

    /**
     * 调用工具的处理方法，方法名取结构解析结果。
     * 结构解析结果或方法缺失时抛出原因码为 SIDEBAR_LOCAL_* 的异常，由调用方记入启动失败日志。
     */
    fun handle(instance: Any) {
        val auto = environment.autoMap() ?: error("SIDEBAR_LOCAL_NO_AUTOMAP")
        val methodName = auto.handle ?: error("SIDEBAR_LOCAL_NO_HANDLE")
        val method = declaredMethod(instance.javaClass, methodName)
            ?: error("SIDEBAR_LOCAL_NO_HANDLE_METHOD")
        method.invoke(instance)
    }

    /**
     * 工具处理方法失败后的冷启动兜底：读出工具声明的目标包并启动应用入口。
     *
     * 方法名只是候选（不同 ROM 可能混淆）；取不到目标包或目标未安装时不启动，由调用方汇报失败。
     */
    fun fallbackColdStartApp(instance: Any, alias: String) {
        val packageManager = try {
            context.packageManager
        } catch (_: Throwable) {
            return
        }
        val candidates = LinkedHashSet<String>()
        val entry = entries()?.firstOrNull { entry ->
            val target = entry.pinned as? PinnedTarget.Sidebar
            target?.kind == PinnedTarget.Kind.Tool && target.alias == alias
        }
        entry?.pkg?.takeIf { it.isNotBlank() }?.let(candidates::add)
        var type: Class<*>? = instance.javaClass
        while (type != null) {
            for (name in SidebarToolLaunchRules.PACKAGE_GETTER_NAMES) {
                val method = type.declaredMethods.firstOrNull { m ->
                    m.name == name && m.parameterCount == 0
                } ?: continue
                method.isAccessible = true
                val value = runCatching { method.invoke(instance) }.getOrNull()
                SidebarToolLaunchRules.addDeclaredPackages(candidates, value)
            }
            type = type.superclass
        }
        val launched =
            SidebarToolLaunchRules.coldStart(
                candidates,
                isInstalled = { pkg ->
                    runCatching {
                        packageManager.getApplicationInfo(
                            pkg,
                            PackageManager.ApplicationInfoFlags.of(0),
                        )
                    }.isSuccess
                },
                launch = { pkg ->
                    ToolLaunchDispatcher.coldStartApp(pkg, "tool_error_" + alias)
                },
            )
        if (launched != null) info("SIDEBAR_LOCAL_COLD_START_APP_" + launched + "_" + alias)
    }
}
