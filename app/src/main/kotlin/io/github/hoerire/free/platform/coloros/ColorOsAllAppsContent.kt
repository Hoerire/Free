package io.github.hoerire.free.platform.coloros

import android.animation.Animator
import android.content.Context
import android.os.IInterface
import android.util.TypedValue
import android.view.Menu
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.core.view.isNotEmpty
import io.github.hoerire.free.window.AllAppsPanelGeometry

import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy

/** 只适配核对过的侧栏版本：内容视图自己建，原生面板的状态一概不碰。 */
internal class ColorOsAllAppsContent(loader: ClassLoader, target: ColorOsSidebarVisualTarget) {
    // 按宿主类分组保存反射句柄，后面所有调用都基于这一组句柄。
    private val allClass = loader.loadClass(ALL_CLASS)
    private val searchClass = loader.loadClass(SEARCH_CLASS)
    private val mainClass = loader.loadClass(MAIN_CLASS)
    private val userClass = loader.loadClass(USER_CLASS)
    private val cardClass = loader.loadClass("com.coui.appcompat.cardview.COUICardView")
    private val handlerClass = loader.loadClass(HANDLER_CLASS)
    private val dataClass = loader.loadClass(DATA_CLASS)
    private val adapterClass = loader.loadClass(ADAPTER_CLASS)

    private val handler = handlerClass.getField("INSTANCE").get(null)
    private val getMain = handlerClass.getMethod("getMPanelMainView")
    private val getResident = handlerClass.getMethod("getMResidentProcessHandler")

    private val getState = mainClass.getMethod("getMState")
    private val getUser = mainClass.getMethod("getMPanel")
    private val getLeft = mainClass.getMethod("getMIsLeft")

    private val getRadius = cardClass.getMethod("getRadius")
    private val getWeight = cardClass.getMethod("getWeight")
    private val getColor = userClass.getMethod("getUserPanelBgColor")

    private val getSearch = allClass.getMethod("getSearchHelper")
    private val cancelSearch = allClass.getMethod("cancelSearchEditing", Boolean::class.javaPrimitiveType)
    private val getRouter = searchClass.getMethod("getAppDataHandler")
    private val load = searchClass.getMethod("loadData")
    private val stop = searchClass.getMethod("stopLoadData")
    private val getSearchState = searchClass.getMethod("getSearchState")
    private val getData = searchClass.getMethod("getCurrentDataList")
    private val enterSearch = optionalAnimator("getEnterSearchAnimatorSet")
    private val exitSearch = optionalAnimator("getExitSearchAnimatorSet")

    private val getKey = dataClass.getMethod("getKey")
    private val getEntry = dataClass.getMethod("getEntryBean")
    private val getType = getEntry.returnType.getMethod("getType")

    private val getClick = adapterClass.getMethod("getOnItemClick")
    private val setClick = adapterClass.getMethod("setOnItemClick", getClick.returnType)
    private val invokeClick = getClick.returnType.getMethod("invoke", Any::class.java, Any::class.java)

    private val nativeUnit = checkNotNull(target.unit.get(null))
    private val resource = checkNotNull(target.resource.get(null))
    private val isLandscape = target.landscape
    private val isPortrait = target.portrait
    private val isTabletop = target.hover
    private val gap = loader.loadClass("com.oplus.smartsidebar.panelview.edgepanel.utils.MainPanelSizeHelper").getMethod("getPanelGap")
    private val sidebarBlur = ColorOsSidebarBlur(target.blur)
    private val shadow = target.shadow
    private val setClickType = loader
        .loadClass("com.oplus.smartsidebar.panelview.edgepanel.data.entrybeans.models.beans.ItemBean")
        .getMethod("setClickType", Int::class.javaPrimitiveType)

    // Service 用平台默认主题创建；原厂内容依赖 App 的配置与主题包装，不能直接把 Service 传进去。
    private val context = themedContext(loader)

    val view = construct(allClass) as ViewGroup
    private val search = getSearch.call(view)!!
    val router = getRouter.call(search)!!
    private val onAppItemClicked =
        router.javaClass.getMethod("onAppItemClicked", dataClass, Boolean::class.javaPrimitiveType)

    private var closed = false
    private var loading = false
    private var blur: ColorOsSidebarBlur.Session? = null
    private var blurView: View? = null
    private var blurPrepared = false
    private var card: FrameLayout? = null

    init {
        require(ViewGroup::class.java.isAssignableFrom(allClass)) { "ALL_CLASS_NOT_VIEW_GROUP" }
        require(FrameLayout::class.java.isAssignableFrom(cardClass)) { "CARD_CLASS_NOT_FRAME_LAYOUT" }
        require(getRouter.returnType.name == ROUTER_CLASS) { "ROUTER_TYPE_MISMATCH" }
        allClass.getMethod("showAllPanel", Boolean::class.javaPrimitiveType).call(view, leftSide())
    }

    fun ready(): Boolean {
        if (!view.isNotEmpty()) return false
        if (getMain.call(handler) == null) return false
        val resident = getResident.call(handler) as? IInterface
        return resident?.asBinder()?.isBinderAlive == true
    }

    fun sidebarHidden(): Boolean {
        val state = getMain.call(handler)?.let { getState.call(it) } as? Enum<*>
        return state?.name == "FLOAT_BAR_SHOWING"
    }

    fun leftSide(): Boolean {
        val main = getMain.call(handler) ?: return false
        return getLeft.call(main) as Boolean
    }

    fun startLoading() {
        if (closed) return
        if (loading) return
        loading = true
        load.call(search)
    }

    fun refresh() {
        if (closed || !loading) return
        stop.call(search)
        load.call(search)
    }

    @Suppress("DiscouragedApi")
    /** 「关闭」动作，供快捷方式拉起后自动收起面板用。 */
    private var closeAction: (() -> Unit)? = null

    fun bindClose(action: () -> Unit) {
        closeAction = action
        if (closed) return
        val toolbar = findToolbar()
        val close = findCloseView()
        when {
            toolbar != null -> bindToolbarCancel(toolbar, action)
            close != null -> close.setOnClickListener { action() }
            else -> throw IllegalStateException("SIDEBAR_CLOSE_CONTROL_UNAVAILABLE")
        }
    }

    private fun findToolbar(): View? {
        val id = context.resources.getIdentifier("all_app_toolbar", "id", ColorOsSidebarTarget.PACKAGE_NAME)
        return if (id == 0) null else view.findViewById(id)
    }

    private fun findCloseView(): View? {
        val id = context.resources.getIdentifier("close", "id", ColorOsSidebarTarget.PACKAGE_NAME)
        return if (id == 0) null else view.findViewById(id)
    }

    private fun bindToolbarCancel(toolbar: View, action: () -> Unit) {
        val menu = toolbar.javaClass.getMethod("getMenu").call(toolbar) as Menu
        val cancelItem = checkNotNull(menu.findItem(resourceId("cancel", "id"))) { "SIDEBAR_CANCEL_ITEM_UNAVAILABLE" }
        cancelItem.setOnMenuItemClickListener {
            action()
            true
        }
    }

    private fun optionalAnimator(animatorName: String): Method? = try {
        searchClass.getMethod(animatorName).also { candidate ->
            require(Animator::class.java.isAssignableFrom(candidate.returnType))
        }
    } catch (_: NoSuchMethodException) {
        null
    }

    fun bindAdapter(adapter: Any, onClick: (Boolean, () -> Unit) -> Unit) {
        // 每次打开面板都要重新校正一次标题（对象可能被复用）。
        titlesRenamed = false
        panelLog(
            "PANEL_BIND " + adapter.javaClass.simpleName +
                " count=" + runCatching { adapter.javaClass.getMethod("getItemCount").invoke(adapter) }.getOrNull(),
        )
        // 每次打开都强制重算：最近组要反映刚用过的应用，不能吃 15s 缓存；
        // 先用上一份结果立刻上屏，算完再原地回写新顺序。
        FavoriteGroupInjector.prepareAsync(context, adapter.javaClass.classLoader, force = true)
        FavoriteGroupInjector.apply(adapter, context)
        // 系统会在面板显示后再次灌入原厂数据，覆盖先前写入的顺序。
        // 监听 adapter 变化，原地改写为模块顺序，不 notify、不重建。
        attachDataObserver(adapter)
        val h = android.os.Handler(android.os.Looper.getMainLooper())
        // 兜底：面板显示后系统可能再灌一次数据，几个时间点再原地校验一次（数据相同则完全不做事）。
        // 首次打开时系统在面板显示后才灌数据，覆盖先前写入的顺序，
        // 这几个点只做廉价比对，命中直接返回，未命中才重排。
        listOf(300L, 700L, 1200L, 2000L, 3000L).forEach { d ->
            h.postDelayed({
                // 搜索框有内容时一律不重排：把收藏/最近灌回 mData 会覆盖搜索结果，
                // 界面不刷新但数据已经换了，点第一行就落到收藏组里（搜「文件」点出「翻译」）。
                if (currentQuery().isEmpty()) {
                    FavoriteGroupInjector.prepareAsync(context, adapter.javaClass.classLoader)
                    FavoriteGroupInjector.applyIfStale(adapter, context)
                }
            }, d)
        }
        scheduleTitleRename()
        val systemClick = getClick.call(adapter) ?: return
        val clickProxy = Proxy.newProxyInstance(getClick.returnType.classLoader, arrayOf(getClick.returnType)) { self, called, arguments ->
            when (called.name) {
                "invoke" -> {
                    if (!closed) {
                        val index = arguments?.getOrNull(0) as? Int
                        val clickType = arguments?.getOrNull(1) as? Int
                        val alias = index?.let { aliasAt(adapter, it) }
                        val item = index?.let { itemAt(adapter, it) }
                        val list = getData.call(search) as? List<*>
                        // 系统点击实现取的是 currentDataList.get(index)。列表被重排、
                        // 或者面板搜索后换成搜索结果时，这一行未必还是那份列表里的同一个对象，
                        // 此时按索引分发会打开错误的条目（例如搜索「计算器」却点开其它应用）。
                        val aligned =
                            index != null && item != null && list != null &&
                                index in list.indices && list[index] === item
                        // 诊断模式：还原一次点击的完整上下文。搜索后索引与 currentDataList
                        // 对不上时按索引分发会打开错误条目（点搜索结果却打开收藏组第一条），
                        // 这里把 index / 实际条目 / 是否对齐 / 当前搜索词全部打出来。
                        val query = currentQuery()
                        panelLog(
                            "PANEL_CLICK index=" + index +
                                " alias=" + alias +
                                " aligned=" + aligned +
                                " clickType=" + clickType +
                                " size=" + (list?.size ?: -1) +
                                " mdata=" + (runCatching { (adapter.javaClass.getMethod("getMData").invoke(adapter) as? List<*>)?.size }.getOrNull() ?: -1) +
                                " query=" + query,
                        )
                        val data = when {
                            aligned -> item
                            alias != null -> list?.firstOrNull { sameAlias(it, alias) }
                            else -> null
                        }
                        // 工具（type=0，微信扫一扫/支付宝付款码这类）和现造的快捷方式都不在
                        // 系统的应用表里，按位置分发会找不到；工具走它自己的 handle()，
                        // 快捷方式按 pkg/activity 拉起。
                        if (data == null || itemType(item) == 0) {
                            // 「最近文件」是主面板内嵌视图，工具 handle() 不负责切换页面；
                            // 先显示侧边栏主面板，再调用原生文件袋切换方法。
                            if (alias?.toString() == "recent_files") {
                                // 「最近文件」是原生主面板里的「文件袋」内嵌视图，在「更多」面板里
                                // 没有可打开的落点（连原生点击都没反应）。收起面板，唤出原生侧边栏，
                                // 文件袋就在那里。
                                panelLog("PANEL_RECENT_FILES_VIA_SIDEBAR")
                                onClick(false) {
                                    // 原生 AIDL 的 showScalePanelFromRect 最终转发到
                                    // ViewDataHandlerImpl.showOrCloseUserPanel$default；
                                    // 当前代码运行于侧边栏进程，直接调用该实现以显示主面板。
                                    runCatching {
                                        val loader = context.classLoader
                                        val handlerClass = loader.loadClass(
                                            "com.oplus.smartsidebar.panelview.edgepanel.data.viewdatahandlers.ViewDataHandlerImpl",
                                        )
                                        val instance = handlerClass.getField("INSTANCE").get(null)
                                        val state = loader
                                            .loadClass("com.oplus.smartsidebar.aidl.SingleStateType")
                                            .getField("PANEL_SHOW_STATE")
                                            .get(null)
                                        val metrics = context.resources.displayMetrics
                                        val bar = android.graphics.Rect(
                                            metrics.widthPixels - metrics.widthPixels / 32,
                                            0,
                                            metrics.widthPixels,
                                            metrics.heightPixels,
                                        )
                                        // showScalePanelFromRect 挂在 AIDL stub 的匿名类上，反射找不到；
                                        // 它最终落到的就是下面这个带默认参数的实现（反编译里 stub 的原样调用）。
                                        val method = handlerClass.getDeclaredMethod(
                                            "showOrCloseUserPanel\$default",
                                            handlerClass,
                                            Boolean::class.javaPrimitiveType,
                                            state.javaClass,
                                            java.lang.Float::class.java,
                                            android.graphics.Rect::class.java,
                                            java.lang.Integer::class.java,
                                            java.lang.Float::class.java,
                                            java.lang.Integer::class.java,
                                            java.lang.Float::class.java,
                                            Long::class.javaPrimitiveType,
                                            Boolean::class.javaPrimitiveType,
                                            Int::class.javaPrimitiveType,
                                            Any::class.java,
                                        ).apply { isAccessible = true }
                                        method.invoke(
                                            null,
                                            instance,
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
                                            992,
                                            null,
                                        )
                                        panelLog("PANEL_MAIN_SHOW_CALLED")
                                        // 主面板起来后，按原生点「最近文件」的落点重放那一下：
                                        // UserPanelView.onItemClick 命中 RECENT_FILES_ALIAS 时最终调的就是
                                        // userPanelRecentFiles(true)，这里直接拿面板实例调它。
                                        val main = android.os.Handler(android.os.Looper.getMainLooper())
                                        listOf(900L, 1400L, 1900L, 2400L).forEach { delay ->
                                            main.postDelayed({
                                                runCatching {
                                                    val inst = handlerClass.getField("INSTANCE").get(null)
                                                    val panelMain = handlerClass
                                                        .getMethod("getMPanelMainView").invoke(inst)
                                                        ?: return@postDelayed
                                                    val userPanel = panelMain.javaClass
                                                        .getMethod("getMPanel").invoke(panelMain)
                                                        ?: return@postDelayed
                                                    userPanel.javaClass.getMethod(
                                                        "userPanelRecentFiles",
                                                        Boolean::class.javaPrimitiveType,
                                                    ).invoke(userPanel, true)
                                                    panelLog("PANEL_RECENT_FILES_SHOW_CALLED_" + delay)
                                                }.onFailure {
                                                    panelLog("PANEL_RECENT_FILES_SHOW_FAILED_" + it.message)
                                                }
                                            }, delay)
                                        }
                                    }.onFailure { panelLog("PANEL_MAIN_SHOW_FAILED_" + it.message) }
                                }
                                return@newProxyInstance nativeUnit
                            }
                            // 工具（截屏/录屏这类取屏入口）与现造快捷方式都先收起面板、等窗口提交
                            // 不可见帧后再执行，否则取屏工具会把手里的面板一起截进画面。
                            onClick(true) { launchEntry(alias, item) }
                            return@newProxyInstance nativeUnit
                        }
                        when {
                            // 索引对不上：按“屏幕上被点的这一行”直接交给系统 handler。
                            !aligned && item != null && clickType != null && dataClass.isInstance(item) -> {
                                panelLog(
                                    "PANEL_LAUNCH_DISPLAYED " +
                                        (runCatching { getKey.call(item) }.getOrNull() ?: "?") +
                                        " type=" + itemType(item),
                                )
                                onClick(itemType(item) == 0) {
                                    dispatchDisplayed(item, clickType)
                                    closeAction?.invoke()
                                }
                            }
                            aligned && clickType != null -> {
                                val key = getKey.call(item)
                                val entry = getEntry.call(item)
                                val tool = entry != null && getType.call(entry) == 0
                                panelLog("PANEL_LAUNCH_ALIGNED " + key + " tool=" + tool)
                                // 「更多」面板点中当前前台应用：原生路径只会弹「该应用已打开」。
                                // 这里拦下来，请 system_server 把前台任务原地切成小窗。
                                // 条目 key 形如「包名#Activity#用户id」：分身与主应用包名相同，
                                // 必须连用户一起比——只比包名会把「点分身」当成「点当前应用」，
                                // 于是主应用被原地切成小窗，分身根本没打开。
                                val keyParts = key?.toString()?.split('#').orEmpty()
                                val panelPackage =
                                    keyParts.firstOrNull()?.takeIf { it.isNotEmpty() }
                                val panelUser =
                                    if (keyParts.size >= 3) {
                                        keyParts.last().toIntOrNull() ?: 0
                                    } else {
                                        0
                                    }
                                val focus =
                                    io.github.hoerire.free.platform.coloros.PanelFocusState
                                if (tool.not() && panelPackage != null &&
                                    panelPackage == focus.focusedPackage &&
                                    panelUser == focus.focusedUserId
                                ) {
                                    panelLog("PANEL_SWITCH_ZOOM " + panelPackage + "#" + panelUser)
                                    onClick(false) {
                                        runCatching {
                                            // 必须让系统带上发起方 uid：Android 14 起跨进程广播默认不带身份，
                                            // 接收侧看到的 sentFromUid 是 -1，会被直接判成陌生来源丢掉
                                            //（真机日志：SYSTEM_PANEL_ZOOM_FOREIGN_SENDER_-1）。
                                            val options =
                                                android.app.BroadcastOptions.makeBasic()
                                                    .setShareIdentityEnabled(true)
                                                    .toBundle()
                                            context.sendBroadcast(
                                                android.content.Intent(
                                                    io.github.hoerire.free.config.ModulePreferences
                                                        .ACTION_PANEL_SWITCH_ZOOM,
                                                ).putExtra(
                                                    io.github.hoerire.free.config.ModulePreferences
                                                        .EXTRA_PANEL_SWITCH_ZOOM_PACKAGE,
                                                    panelPackage,
                                                ).putExtra(
                                                    io.github.hoerire.free.config.ModulePreferences
                                                        .EXTRA_PANEL_SWITCH_ZOOM_USER,
                                                    panelUser,
                                                ),
                                                null,
                                                options,
                                            )
                                        }
                                        closeAction?.invoke()
                                    }
                                    return@newProxyInstance nativeUnit
                                }
                                onClick(tool) {
                                    // 动画期间目录随时可能刷新，执行前要按原条目标识重找，旧索引不能再用。
                                    val latest = getData.call(search) as? List<*>
                                    val hitIndex = latest?.indexOfFirst {
                                        it != null && dataClass.isInstance(it) && getKey.call(it) == key
                                    } ?: -1
                                    if (!closed && hitIndex >= 0) invokeClick.call(systemClick, hitIndex, clickType)
                                }
                            }
                        }
                    }
                    nativeUnit
                }
                "equals" -> self === arguments?.firstOrNull()
                "hashCode" -> System.identityHashCode(self)
                "toString" -> "AllAppsClickCallback"
                else -> throw UnsupportedOperationException(called.name)
            }
        }
        setClick.call(adapter, clickProxy)
    }

    /**
     * 直接按“屏幕上被点的那一行”分发：等价于系统实现里的
     * 原厂写法 `entry.setClickType(type); handler.onAppItemClicked(data, false)`，
     * 只是不再经过 currentDataList 的索引。
     */
    private fun dispatchDisplayed(item: Any?, clickType: Int?): Boolean = try {
        val data = item?.let { dataClass.cast(it) } ?: return false
        val entry = getEntry.call(data)
        if (entry != null && clickType != null) setClickType.invoke(entry, clickType)
        panelLog("PANEL_SEARCH_ROW_DISPATCH " + (runCatching { getKey.call(data) }.getOrNull() ?: "?"))
        onAppItemClicked.invoke(router, data, false)
        true
    } catch (_: Throwable) {
        false
    }

    /** 当前搜索框里的词；面板搜索用的是系统 EditText，遍历视图树取非空输入。 */
    private fun currentQuery(): String = try {
        val edits = ArrayList<android.widget.EditText>()
        collectEdits(view, edits)
        val text = edits.firstOrNull { it.text?.isNotBlank() == true }?.text?.toString() ?: ""
        text.replace(' ', '_')
    } catch (_: Throwable) {
        ""
    }

    private fun collectEdits(root: android.view.View, out: MutableList<android.widget.EditText>) {
        if (root is android.widget.EditText) {
            out.add(root)
            return
        }
        if (root is android.view.ViewGroup) {
            for (i in 0 until root.childCount) collectEdits(root.getChildAt(i), out)
        }
    }

    /** 诊断模式：面板里的工具/快捷方式启动结果。 */
    private fun panelLog(code: String) {
        io.github.hoerire.free.log.ModuleLog.debug("FFLAUNCH") { code }
    }

    private fun itemType(item: Any?): Int? = try {
        val bean = item?.javaClass?.getMethod("getEntryBean")?.invoke(item) ?: return null
        bean.javaClass.getMethod("getType").invoke(bean) as? Int
    } catch (_: Throwable) {
        null
    }

    /**
     * 工具类入口：从 ToolEntryHelper.mTools 取 AbsTool 实例，调它的 handle()。
     *
     * 工具的启动由系统 uid 代发，模块只在面板收起后放行，不插手窗口形态：
     * 付款码、扫一扫这类入口按全屏打开，避免支付流程被塞进小窗。
     */
    private fun launchTool(alias: String): Boolean = try {
        val helper = Class.forName(
            "com.oplus.smartsidebar.panelview.edgepanel.data.entrybeans.ToolEntryHelper",
            false,
            view.javaClass.classLoader,
        )
        val instance = helper.getMethod("getActiveInstance").invoke(null)
        val field = helper.getDeclaredField("mTools").apply { isAccessible = true }
        val map = field.get(instance) as? Map<*, *>
        val tool = map?.get(alias)
        if (tool == null) {
            panelLog("PANEL_TOOL_MISSING_" + alias)
            false
        } else {
            tool.javaClass.getMethod("handle").invoke(tool)
            panelLog("PANEL_TOOL_HANDLED_" + alias)
            true
        }
    } catch (t: Throwable) {
        false
    }

    /** 取 adapter 第 [index] 个条目本身。 */
    private fun itemAt(adapter: Any, index: Int): Any? = try {
        (adapter.javaClass.getMethod("getMData").invoke(adapter) as? List<*>)?.getOrNull(index)
    } catch (_: Throwable) {
        null
    }

    /**
     * 直接拉起一个条目：
     * 1. 工具（type=0，如微信扫一扫/支付宝付款码）调它自己的 `handle()`，系统就是这么做；
     * 2. 应用快捷方式按 pkg/activity 或 intentString 启动。
     */
    private fun launchEntry(alias: String?, item: Any?): Boolean {
        if (!alias.isNullOrEmpty() && launchTool(alias)) return true
        panelLog("PANEL_TOOL_FALLBACK_" + (alias ?: "?"))
        val bean = try {
            item?.javaClass?.getMethod("getEntryBean")?.invoke(item)
        } catch (_: Throwable) {
            null
        } ?: return false
        val cls = bean.javaClass
        val pkg = runCatching { cls.getMethod("getPkg").invoke(bean) as? String }.getOrNull()
        val activity = runCatching { cls.getMethod("getActivity").invoke(bean) as? String }.getOrNull()
        if (!pkg.isNullOrEmpty() && !activity.isNullOrEmpty()) {
            val done = runCatching {
                val intent = android.content.Intent()
                    .setClassName(pkg, activity)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    // 快捷方式指向应用内的具体页面，保持全屏：开成小窗会让支付等流程变形。
                    .putExtra(
                        io.github.hoerire.free.config.ModulePreferences.EXTRA_SKIP_ZOOM,
                        true,
                    )
                context.startActivity(intent)
                true
            }.getOrElse { false }
            if (done) return true
        }
        val uri = runCatching { cls.getMethod("getIntentString").invoke(bean) as? String }.getOrNull()
        if (!uri.isNullOrEmpty()) {
            val done = runCatching {
                val intent = android.content.Intent.parseUri(uri, 0)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(
                        io.github.hoerire.free.config.ModulePreferences.EXTRA_SKIP_ZOOM,
                        true,
                    )
                context.startActivity(intent)
                true
            }.getOrElse { false }
            if (done) return true
        }
        return false
    }

    /** 取 adapter 第 [index] 个条目的 alias（重排后按 alias 回查系统列表）。 */
    private fun aliasAt(adapter: Any, index: Int): String? = try {
        val data = adapter.javaClass.getMethod("getMData").invoke(adapter) as? List<*> ?: return null
        val item = data.getOrNull(index) ?: return null
        val bean = item.javaClass.getMethod("getEntryBean").invoke(item) ?: return null
        bean.javaClass.getMethod("getAlias").invoke(bean) as? String
    } catch (_: Throwable) {
        null
    }

    private fun sameAlias(data: Any?, alias: String): Boolean = try {
        val bean = data?.let { dataClass.cast(it) }?.let { getEntry.call(it) } ?: return false
        bean.javaClass.getMethod("getAlias").invoke(bean) == alias
    } catch (_: Throwable) {
        false
    }

    /** 系统重灌数据时恢复模块顺序：原地改列表，不触发重建。 */
    private fun attachDataObserver(adapter: Any) {
        runCatching {
            // RecyclerView 的类加载器和 adapter 自己的不一定相同（adapter 是侧边栏 dex 里的），
            // 从 adapter 的父类链上找 RecyclerView.Adapter，再从它的类加载器取内部类。
            var sup: Class<*>? = adapter.javaClass.superclass
            while (sup != null && !sup.name.startsWith("androidx.recyclerview")) sup = sup.superclass
            val rvLoader = sup?.classLoader ?: adapter.javaClass.classLoader
            val observerCls = Class.forName(
                "androidx.recyclerview.widget.RecyclerView\$AdapterDataObserver",
                false,
                rvLoader,
            )
            val observer = java.lang.reflect.Proxy.newProxyInstance(
                observerCls.classLoader,
                arrayOf(observerCls),
            ) { _, method, _ ->
                if (method.name == "onChanged" || method.name == "onItemRangeInserted") {
                    // 带上条目数与前三项，搜索前后数据被换成什么一眼可见。
                    panelLog(
                        "PANEL_OBSERVER_" + method.name +
                            " size=" + runCatching {
                                (getData.call(search) as? List<*>)?.size ?: -1
                            }.getOrDefault(-1) +
                            " head=" + runCatching {
                                (getData.call(search) as? List<*>)
                                    ?.take(3)
                                    ?.joinToString(",") { row ->
                                        (runCatching { getKey.call(dataClass.cast(row)) }.getOrNull() ?: "?") as String
                                    }
                            }.getOrDefault(""),
                    )
                    // 同上：搜索期间数据变化是系统的过滤结果，不能被收藏组覆盖。
                    if (currentQuery().isEmpty()) FavoriteGroupInjector.apply(adapter, context)
                }
                null
            }
            adapter.javaClass.getMethod("registerAdapterDataObserver", observerCls).invoke(adapter, observer)
        }
    }



    /**
     * 分组标题：数据层的标题在某些布局里不会直接渲染（横屏尤其明显），
     * 原生两段标题文本都是「工具」，所以按**屏幕纵坐标**取前两个标题 View 改写：
     * 第一个「收藏」、第二个「最近」，第三个（原生工具组）保持「工具」。
     *
     * - 面板打开后短时重试；只找到一段时先改为「收藏」，第二段出现后再改为「最近」。
     * - 第二段完成改名后置位停止重试，避免滚动回收标题行后按新坐标重复改名。
     */
    private var titlesRenamed = false

    private fun scheduleTitleRename() {
        if (titlesRenamed) return
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        listOf(0L, 120L, 400L, 900L, 1600L, 2600L).forEach { delay ->
            handler.postDelayed({ renameGroupTitles() }, delay)
        }
    }

    private fun renameGroupTitles() {
        if (closed || titlesRenamed) return
        runCatching {
            val found = ArrayList<android.widget.TextView>()
            collectTitles(view, GROUP_TITLE_LABELS, found)
            if (found.isEmpty()) return
            val location = IntArray(2)
            found.sortWith { a, b ->
                a.getLocationOnScreen(location)
                val ay = location[1]
                b.getLocationOnScreen(location)
                val by = location[1]
                if (ay != by) ay.compareTo(by) else 0
            }
            // 竖屏时第二段标题常常还没布局出来：先改第一段为「收藏」，
            // 等两段都就位再把第二段改成「最近」，全部完成才置位停止重试。
            var renamed = 0
            if (found[0].text?.toString() != GROUP_TITLE_PINNED) {
                found[0].text = GROUP_TITLE_PINNED
                renamed++
            }
            if (found.size > 1 && found[1].text?.toString() != GROUP_TITLE_RECENT) {
                found[1].text = GROUP_TITLE_RECENT
                renamed++
                titlesRenamed = true
            }
            if (renamed > 0) panelLog("PANEL_TITLES_RENAMED_" + renamed)
        }
    }

    private fun collectTitles(root: View, labels: Set<String>, out: MutableList<android.widget.TextView>) {
        if (root is android.widget.TextView) {
            val text = root.text?.toString()?.trim()
            if (text != null && text in labels) out.add(root)
            return
        }
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) collectTitles(root.getChildAt(i), labels, out)
        }
    }

    fun leaveSearch(): Boolean = when (getSearchState.call(search)) {
        true -> {
            cancelSearch.call(view, true)
            true
        }
        else -> false
    }

    fun createCard(): FrameLayout {
        val panel = getMain.call(handler)?.let { getUser.call(it) }
            ?: throw IllegalStateException("SIDEBAR_STYLE_NOT_READY")
        val surface = construct(cardClass) as FrameLayout
        val floatType = Float::class.javaPrimitiveType
        val booleanType = Boolean::class.javaPrimitiveType
        val intType = Int::class.javaPrimitiveType
        cardClass.getMethod("setRadius", floatType).call(surface, getRadius.call(panel))
        cardClass.getMethod("setWeight", floatType).call(surface, getWeight.call(panel))
        cardClass.getMethod("setPreventCornerOverlap", booleanType).call(surface, false)
        cardClass.getMethod("setUseCompatPadding", booleanType).call(surface, false)
        cardClass.getMethod("setCardBackgroundColor", intType).call(surface, getColor.call(panel))
        surface.clipToOutline = true
        surface.isForceDarkAllowed = false
        shadow?.let { implement ->
            implement.setup?.call(null, surface)
            implement.update?.call(null, surface, 1f)
        }
        val fill = FrameLayout.LayoutParams(-1, -1)
        surface.addView(view, fill)
        card = surface
        return surface
    }

    /** 新加的背景 View 得先走完一次布局，厂商模糊管理器才能拿到它的窗口坐标。 */
    fun attachBlur(): Boolean {
        val surface = card ?: return false
        if (blur != null) return true
        if (blurPrepared) {
            val layer = blurView ?: return true
            if (!layer.isLaidOut || layer.isLayoutRequested ||
                layer.width != surface.width || layer.height != surface.height
            ) {
                return false
            }
            val session = sidebarBlur.attach(layer) ?: run {
                surface.removeView(layer)
                blurView = null
                return true
            }
            layer.background?.setBounds(0, 0, layer.width, layer.height)
            cardClass.getMethod("setCardBackgroundColor", Int::class.javaPrimitiveType).call(surface, 0)
            blur = session
            blurView = layer
            updateBlur(1f)
            return true
        }
        blurPrepared = true
        if (!sidebarBlur.available) return true
        val layer = View(context)
        surface.addView(layer, 0, FrameLayout.LayoutParams(-1, -1))
        blurView = layer
        return false
    }

    fun updateBlur(alpha: Float) {
        blur?.update(alpha)
        card?.let { surface -> shadow?.update?.call(null, surface, alpha) }
    }

    fun dimensions(): AllAppsPanelGeometry.Dimensions {
        val maxWidth = dimension("all_app_panel_max_width")
        val maxHeight = dimension("all_app_panel_max_height")
        val smallPortrait = dimension("all_app_panel_height_small_portrait")
        val marginMin = dimension("all_app_panel_margin_min")
        val marginMax = dimension("all_app_panel_margin_max")
        return AllAppsPanelGeometry.Dimensions(maxWidth, maxHeight, smallPortrait, marginMin, marginMax, gap.call(null) as Int)
    }

    fun mode(): AllAppsPanelGeometry.Mode {
        if (isTabletop.call(resource, false) == true) return AllAppsPanelGeometry.Mode.Tabletop
        // 优先用本进程的 Configuration 判横竖：侧边栏那几个 isLandscape/isPortrait
        // 反射调用在横屏下会给出竖屏结果，面板就按竖屏高度展开、底部被屏幕截断。
        when (context.resources.configuration.orientation) {
            android.content.res.Configuration.ORIENTATION_LANDSCAPE -> return AllAppsPanelGeometry.Mode.Landscape
            android.content.res.Configuration.ORIENTATION_PORTRAIT -> return AllAppsPanelGeometry.Mode.Portrait
        }
        if (isLandscape.call(resource) == true) return AllAppsPanelGeometry.Mode.Landscape
        if (isPortrait.call(resource) == true) return AllAppsPanelGeometry.Mode.Portrait
        return AllAppsPanelGeometry.Mode.LargePortrait
    }

    fun close() {
        if (closed) return
        closed = true
        try {
            if (view.isNotEmpty()) cancelSearchAnimators()
        } finally {
            try {
                if (loading) stop.call(search)
            } finally {
                releaseBlurResources()
            }
        }
    }

    private fun cancelSearchAnimators() {
        (enterSearch?.call(search) as? Animator)?.cancel()
        (exitSearch?.call(search) as? Animator)?.cancel()
    }

    private fun releaseBlurResources() {
        loading = false
        blurView?.background = null
        blurView = null
        sidebarBlur.close()
        blur = null
        card = null
    }

    private fun dimension(name: String): Int {
        val id = resourceId(name, "dimen")
        return context.resources.getDimensionPixelSize(id)
    }

    @Suppress("DiscouragedApi")
    private fun resourceId(name: String, type: String): Int {
        val id = context.resources.getIdentifier(name, type, ColorOsSidebarTarget.PACKAGE_NAME)
        require(id != 0) { "SIDEBAR_RESOURCE_MISSING_" + name }
        return id
    }

    private fun Method.call(target: Any?, vararg callArgs: Any?): Any? =
        try {
            invoke(target, *callArgs)
        } catch (failure: InvocationTargetException) {
            val cause = failure.cause
            if (cause is Error) throw cause
            throw failure
        }

    private fun construct(type: Class<*>): Any {
        return try {
            type.getConstructor(Context::class.java).newInstance(context)
        } catch (failure: InvocationTargetException) {
            throw failure.cause?.takeIf { it is Error } ?: failure
        }
    }

    @Suppress("DiscouragedApi")
    private fun themedContext(loader: ClassLoader): Context {
        val fromPanel = (getMain.call(handler) as? View)?.context
        val fromApp = if (fromPanel == null) {
            loader.loadClass("com.coloros.common.App").getField("sContext").get(null) as? Context
        } else {
            null
        }
        val native = fromPanel ?: fromApp ?: throw IllegalStateException("ALL_APPS_THEME_CONTEXT_UNAVAILABLE")
        val attributes = listOf("couiColorPrimaryTextOnPopup", "couiColorPrimaryNeutral", "couiColorSurfaceWithCard")
        attributes.forEach { name ->
            val id = native.resources.getIdentifier(name, "attr", ColorOsSidebarTarget.PACKAGE_NAME)
            val value = TypedValue()
            val resolved = id != 0 && native.theme.resolveAttribute(id, value, true)
            check(resolved && value.type != TypedValue.TYPE_ATTRIBUTE && value.type != TypedValue.TYPE_NULL) {
                "ALL_APPS_THEME_ATTRIBUTE_UNAVAILABLE"
            }
        }
        return native
    }

    companion object {
        /** 标题行的原始文案与改写后的文案；重复回调时按此比较，已改写的不再计数。 */
        private val GROUP_TITLE_LABELS = hashSetOf("工具", "应用", "收藏", "最近")
        private const val GROUP_TITLE_PINNED = "收藏"
        private const val GROUP_TITLE_RECENT = "最近"

        const val ALL_CLASS = "com.oplus.smartsidebar.panelview.edgepanel.allpanel.AllAppPanelView"
        const val ADAPTER_CLASS = "com.oplus.smartsidebar.panelview.edgepanel.allpanel.AllAppRecyclerAdapter"
        const val ROUTER_CLASS = "com.oplus.smartsidebar.panelview.edgepanel.data.viewdatahandlers.AllAppDataHandlerImpl"
        const val DATA_CLASS = "com.oplus.smartsidebar.panelview.edgepanel.data.AppLabelData"
        const val SEARCH_CLASS = "com.oplus.smartsidebar.panelview.edgepanel.utils.SearchHelper"
        const val HANDLER_CLASS = "com.oplus.smartsidebar.panelview.edgepanel.data.viewdatahandlers.ViewDataHandlerImpl"
        const val MAIN_CLASS = "com.oplus.smartsidebar.panelview.edgepanel.PanelMainView"
        const val USER_CLASS = "com.oplus.smartsidebar.panelview.edgepanel.mainpanel.UserPanelView"
    }
}
