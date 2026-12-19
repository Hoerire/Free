package io.github.hoerire.free.platform.coloros

import android.content.Context
import android.view.ViewGroup
import io.github.hoerire.free.apps.panelClassName
import io.github.hoerire.free.logic.AllAppsClickPolicy
import io.github.hoerire.free.logic.AllAppsEntryLaunchPolicy
import java.lang.reflect.Method

/**
 * 条目启动：工具走宿主的工具通道，应用与快捷方式按 EntryBean 启动，显示行交给宿主的点击分发。
 *
 * 启动顺序与分身识别的判断在 logic/AllAppsEntryLaunchPolicy；本类只读取 EntryBean 字段并执行启动。
 *
 * @param legacyEntryLayout 是否为旧 EntryBean 布局：ColorOS 15（侧边栏 15.5.7）的 EntryBean 用布尔 isCloned 表示分身，
 * 没有 mutiUserId 字段。旧布局的宿主点击回调走到 PageRoutUtils.startNormalApp 后，普通应用会被送进厂商
 * zoom 入口，失败时的默认回调是空实现（不回退 startActivity），表现为点击应用只收起面板、应用不打开；
 * 因此旧布局由模块侧按 EntryBean 显式拉起，失败时再回退宿主点击。现代布局（17）保留宿主原生点击。
 */
internal class ColorOsAllAppsContentEntryLauncher(
    private val access: ColorOsAllAppsContentAccess,
    private val host: ColorOsAllAppsContentHost,
    private val entries: ColorOsAllAppsContentEntries,
    private val search: ColorOsAllAppsContentSearch,
    private val context: Context,
    private val view: ViewGroup,
    private val handler: android.os.Handler,
    val legacyEntryLayout: Boolean,
) {
    private val panel get() = access.panel
    private val classes get() = access.classes
    private val dataClass get() = access.dataClass

    /** 旧 EntryBean 布局下是否由模块侧显式拉起；判断见 logic/AllAppsEntryLaunchPolicy。 */
    fun legacyDecision(entry: Any?, isTool: Boolean): AllAppsEntryLaunchPolicy.LegacyDecision =
        AllAppsEntryLaunchPolicy.legacyDecision(
            legacyLayout = legacyEntryLayout,
            isTool = isTool,
            isCloned = { entries.entryField(entry, "isCloned") as? Boolean },
            hasEntry = entry != null,
        )

    /**
     * 直接按“屏幕上被点的那一行”分发：PanelAutoMap 解析出系统点击方法时调用它；
     * 该逻辑被内联而解析不到时，按解析出的 EntryBean 字段由模块自行启动。
     */
    fun dispatchDisplayed(item: Any?, clickType: Int?): Boolean = try {
        val data = item?.let { dataClass.cast(it) } ?: return false
        val entry = entries.entryBean(data)
        if (entry != null && clickType != null) entries.writeClickType(entry, clickType)
        panelLog("PANEL_SEARCH_ROW_DISPATCH " + (entries.labelKey(data) ?: "?"))
        val type = (entries.entryField(entry, "type") as? Number)?.toInt()
        // 旧布局下先识别分身，再决定是否由模块侧显式拉起；判断见 logic/AllAppsEntryLaunchPolicy。
        val legacy = legacyDecision(entry, isTool = type == AllAppsClickPolicy.TOOL_TYPE)
        if (legacy.launchSelf) {
            val launched = launchBean(entry!!)
            panelLog("PANEL_SEARCH_LEGACY_SELF ok=" + launched)
            if (launched) return true
        }
        val dispatch = panel.dataHandler.clickDispatch
        if (dispatch != null) {
            val router = search.appDataHandler() ?: return false
            val args =
                dispatch.params.map { desc ->
                    when {
                        desc == classes.appLabelData -> data
                        desc == "Z" -> false
                        else -> defaultValue(desc)
                    }
                }.toMutableList()
            access.invokeSymbol(router, router.javaClass, dispatch, args)
            true
        } else {
            dispatchFallback(data, entry)
        }
    } catch (_: Throwable) {
        false
    }

    /** 系统点击方法解析不到时的兜底；工具通道与 EntryBean 启动的先后见 logic/AllAppsEntryLaunchPolicy。 */
    private fun dispatchFallback(data: Any?, entry: Any?): Boolean {
        if (entry == null) return false
        val type = (entries.entryField(entry, "type") as? Number)?.toInt()
        val alias = entries.entryField(entry, "alias") as? String
        return AllAppsEntryLaunchPolicy.dispatchFallback(
            alias = alias,
            isTool = type == AllAppsClickPolicy.TOOL_TYPE,
            launchTool = { launchTool(it) },
            launchBean = { launchBean(entry) },
        )
    }

    /**
     * 工具类入口：使用 SidebarAutoMap 结构解析出的工具助手单例、按 alias 取工具方法与
     * 工具处理入口，不写死任何字段或方法名。
     */
    private fun launchTool(alias: String): Boolean = try {
        val meta = access.auto
        val helperDescriptor = meta?.toolHelperClass
        val lookupName = meta?.getToolByAlias
        val handleName = meta?.handle
        if (helperDescriptor == null || lookupName == null || handleName == null) {
            false
        } else {
            val helperClass = view.javaClass.classLoader.loadClass(panelClassName(helperDescriptor)!!)
            var helper = access.readStaticNamedField(helperClass, meta.toolSingletonField)
            if (helper == null && meta.toolSingletonFactory != null) {
                var method: Method? = null
                var cur: Class<*>? = helperClass
                while (cur != null && method == null) {
                    val current = cur
                    method = current.declaredMethods.firstOrNull {
                        it.name == meta.toolSingletonFactory && it.parameterCount == 0
                    }
                    cur = current.superclass
                }
                val factoryMethod = method
                if (factoryMethod != null) {
                    factoryMethod.isAccessible = true
                    helper = factoryMethod.invoke(null)
                }
            }
            if (helper == null) {
                panelLog("PANEL_TOOL_HELPER_UNAVAILABLE")
                false
            } else {
                val tool = access.callByName(helper, lookupName, listOf(alias))
                if (tool == null) {
                    panelLog("PANEL_TOOL_MISSING_" + alias)
                    false
                } else {
                    access.callByName(tool, handleName, emptyList())
                    panelLog("PANEL_TOOL_HANDLED_" + alias)
                    true
                }
            }
        }
    } catch (t: Throwable) {
        false
    }

    /**
     * 按 EntryBean 启动应用或快捷方式，依次尝试：显式组件、Intent URI、包名的系统启动入口、包名的隐式入口。
     * 前一个入口没有启动成功时才读取并尝试后一个。
     */
    fun launchBean(bean: Any): Boolean {
        val pkg = entries.entryField(bean, "pkg") as? String
        val activity = entries.entryField(bean, "activity") as? String
        fun start(intent: android.content.Intent): Boolean =
            runCatching {
                intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                // 快捷方式指向应用内的具体页面，保持全屏：开成小窗会让支付等流程变形。
                intent.putExtra(
                    io.github.hoerire.free.config.ModulePreferences.EXTRA_SKIP_ZOOM,
                    true,
                )
                context.startActivity(intent)
                true
            }.getOrElse { false }
        if (!pkg.isNullOrEmpty() && !activity.isNullOrEmpty()) {
            if (start(android.content.Intent().setClassName(pkg, activity))) return true
        }
        // 快捷方式（type=1，activity 为空）优先按 Intent URI 打开具体功能页，不能先落到应用主入口。
        val uri = entries.entryField(bean, "intentString") as? String
        if (!uri.isNullOrEmpty()) {
            val intent = runCatching { android.content.Intent.parseUri(uri, 0) }.getOrNull()
            if (intent != null && start(intent)) return true
        }
        // 显式组件可能因改名别名/禁用而失败；最后按包名回退到系统当前启动入口。
        if (!pkg.isNullOrEmpty()) {
            val launch =
                runCatching { context.packageManager.getLaunchIntentForPackage(pkg) }.getOrNull()
            if (launch != null && start(launch)) return true
            val implicit =
                android.content.Intent(android.content.Intent.ACTION_MAIN)
                    .addCategory(android.content.Intent.CATEGORY_LAUNCHER)
                    .setPackage(pkg)
            if (start(implicit)) return true
        }
        return false
    }

    /**
     * 直接拉起一个条目：
     * 1. 工具（type=0，如微信扫一扫/支付宝付款码）调它自己的 handle，系统就是这么做；
     * 2. 应用快捷方式按 pkg/activity 或 intentString 启动。
     */
    fun launchEntry(alias: String?, item: Any?): Boolean =
        AllAppsEntryLaunchPolicy.launchEntry(
            alias = alias,
            onToolMissed = { panelLog("PANEL_TOOL_FALLBACK_" + (alias ?: "?")) },
            launchTool = { launchTool(it) },
            launchBean = { entries.entryBean(item)?.let { bean -> launchBean(bean) } ?: false },
        )

    /** 让宿主显示侧边栏主面板；参数个数与结构解析结果不一致或宿主对象缺失时返回 false，不调用宿主方法。 */
    fun showMainPanel(): Boolean {
        val show = panel.viewDataHandler.showPanel ?: return false
        val stateDesc = panel.viewDataHandler.stateType ?: return false
        val stateClass =
            runCatching { access.loadClass(stateDesc, "PANEL_STATE_TYPE_UNAVAILABLE") }.getOrNull() ?: return false
        val state = runCatching { stateClass.getField("PANEL_SHOW_STATE").get(null) }.getOrNull() ?: return false
        val metrics = context.resources.displayMetrics
        val bar =
            android.graphics.Rect(
                metrics.widthPixels - metrics.widthPixels / 32,
                0,
                metrics.widthPixels,
                metrics.heightPixels,
            )
        val args =
            mutableListOf<Any?>(
                true,
                state,
                java.lang.Float.valueOf(1.0f),
                bar,
                java.lang.Integer.valueOf(0),
                null,
                null,
                null,
                0L,
                false,
            )
        if (args.size != show.params.size) return false
        val instance = access.viewDataHandler ?: return false
        access.callMethod(access.resolveMethod(access.handlerClass, show) ?: return false, instance, args)
        return true
    }

    /** 按 4 个递增的延迟各调用一次宿主的最近文件展示方法；单个时间点调用失败只输出诊断。 */
    fun scheduleRecentFilesShow() {
        listOf(900L, 1400L, 1900L, 2400L).forEach { delay ->
            handler.postDelayed({
                runCatching {
                    val panelMain = host.panelMain() ?: return@postDelayed
                    val getter = panel.mainPanel.panelGetter ?: return@postDelayed
                    val userPanel = access.invokeSymbol(panelMain, access.mainClass, getter) ?: return@postDelayed
                    val recent = panel.userPanel.recentFilesMethod ?: return@postDelayed
                    val args = recent.params.map { desc -> if (desc == "Z") true else defaultValue(desc) }.toMutableList()
                    access.invokeSymbol(userPanel, access.userClass, recent, args)
                    panelLog("PANEL_RECENT_FILES_SHOW_CALLED_" + delay)
                }.onFailure {
                    panelLog("PANEL_RECENT_FILES_SHOW_FAILED_" + it.message)
                }
            }, delay)
        }
    }
}
