package io.github.hoerire.free.platform.coloros

import android.content.Context
import android.os.Handler
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.core.view.isNotEmpty
import io.github.hoerire.free.apps.panelClassName
import io.github.hoerire.free.config.PanelDataSource
import io.github.hoerire.free.logic.AllAppsGroupTitles
import io.github.hoerire.free.logic.AllAppsHostPanelProbe
import io.github.hoerire.free.logic.AllAppsMutationGate
import io.github.hoerire.free.logic.AllAppsNotifyGate
import io.github.hoerire.free.logic.AllAppsPanelPosture
import io.github.hoerire.free.window.AllAppsPanelGeometry
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy

/**
 * 适配器的查找、绑定与列表内容维护。
 *
 * 宿主 getAllAppAdapter 每次调用都新建适配器，面板显示后还会再次灌入原厂数据、覆盖模块写入的顺序；
 * 因此只认视图树里实际挂载的 RecyclerView 适配器，并在绑定、数据变化与面板显示后重新校验。
 * 模块数据源下恢复收藏与最近的顺序，系统原生数据源下只按「面板过滤」剔除应用。
 * 顺序与过滤由 FavoriteGroupInjector 完成，本类只决定调用时机，并把由此产生的刷新合并为一次 notify。
 */
internal class ColorOsAllAppsContentAdapter(
    private val access: ColorOsAllAppsContentAccess,
    private val entries: ColorOsAllAppsContentEntries,
    private val search: ColorOsAllAppsContentSearch,
    private val state: ColorOsAllAppsContentState,
    private val context: Context,
    private val view: ViewGroup,
    private val handler: Handler,
    private val dataSource: PanelDataSource,
) {
    private val panel get() = access.panel
    private val closed get() = state.closed

    /** 面板当前绑定的适配器；面板关闭后为 null。 */
    private var boundAdapter: Any? = null

    /**
     * 分组标题是否已改写完成，置位后不再重试。
     * 数据层的标题在某些布局里不直接渲染（横屏尤其明显），所以按屏幕纵坐标取标题 View 改写；
     * 停止重试是因为滚动会回收标题行，按新的纵坐标再次改写会改到其它分组。
     * 改写哪一段的判断见 logic/AllAppsGroupTitles。
     */
    private var titlesRenamed = false

    /** 刷新请求与数据变化的合并状态；合并规则见 logic/AllAppsNotifyGate 与 logic/AllAppsMutationGate。 */
    private val notifyGate = AllAppsNotifyGate()
    private val mutationGate = AllAppsMutationGate()

    private val recyclerClass: Class<*>? =
        runCatching { access.loader.loadClass("androidx.recyclerview.widget.RecyclerView") }.getOrNull()
    private val recyclerAdapterGetter: Method? =
        recyclerClass?.let { runCatching { it.getMethod("getAdapter") }.getOrNull() }

    /**
     * 只认真正挂在视图树 RecyclerView 上的适配器。宿主 getAllAppAdapter 每次调用都新建一个
     * 适配器（不缓存），直接调它会把只存在于内存、未挂载的适配器当成面板数据源。
     */
    private fun attachedRecyclerAdapter(): Any? {
        val type = recyclerClass ?: return null
        val getter = recyclerAdapterGetter ?: return null
        val adapters = ArrayList<Any>()
        collectRecyclerAdapters(view, type, getter, adapters)
        if (adapters.isEmpty()) return null
        if (adapters.size == 1) return adapters[0]
        return adapters.firstOrNull { adapter -> entries.adapterData(adapter) != null } ?: adapters[0]
    }

    private fun collectRecyclerAdapters(
        node: View,
        type: Class<*>,
        getter: Method,
        out: MutableList<Any>,
    ) {
        if (type.isInstance(node)) {
            runCatching { getter.invoke(node) }.getOrNull()?.let { out.add(it) }
        }
        if (node is ViewGroup) {
            for (i in 0 until node.childCount) collectRecyclerAdapters(node.getChildAt(i), type, getter, out)
        }
    }

    /** 宿主 getAllAppAdapter 是工厂：这里只返回视图树里实际显示的 RecyclerView 当前适配器。 */
    fun existingAdapter(): Any? = attachedRecyclerAdapter()

    /**
     * 适配器是否就是当前面板视图树里实际挂载的 RecyclerView 适配器。
     * RecyclerView 类型不可用时无法遍历，按已挂载处理，不因此放弃绑定。
     */
    fun isAdapterAttached(adapter: Any?): Boolean {
        if (adapter == null) return false
        val type = recyclerClass ?: return true
        val getter = recyclerAdapterGetter ?: return true
        val adapters = ArrayList<Any>()
        collectRecyclerAdapters(view, type, getter, adapters)
        return adapters.any { it === adapter }
    }

    /**
     * 绑定面板当前使用的适配器：立即校正一次列表，安装数据变化观察者，并安排几次延迟校验。
     * 每次打开面板都要重新校正一次标题（对象可能被复用）。
     */
    fun bind(adapter: Any) {
        boundAdapter = adapter
        titlesRenamed = false
        panelLog(
            "PANEL_BIND " + adapter.javaClass.simpleName +
                " count=" + runCatching { adapter.javaClass.getMethod("getItemCount").invoke(adapter) }.getOrNull() +
                " data=" + (entries.adapterData(adapter)?.size ?: -1) +
                " source=" + dataSource.name,
        )
        if (dataSource.usesModuleData) {
            // 后台算完就地回写后，由这个观察者决定是否刷新。
            FavoriteGroupInjector.bindApplyObserver(this) { changed ->
                if (!closed && changed === boundAdapter) requestNotify()
            }
            // 每次打开都强制重算：最近组要反映刚用过的应用，不能使用 15 秒内的缓存结果；
            // 先用上一份结果立即上屏，算完再原地回写新顺序。
            FavoriteGroupInjector.prepareAsync(context, adapter.javaClass.classLoader, force = true)
            val initialChanged = FavoriteGroupInjector.apply(adapter, context)
            if (initialChanged) requestNotify()
        } else {
            // 系统原生数据源：保留原厂列表与分组，只按「面板过滤」名单剔除应用。
            val initialFiltered =
                runCatching { FavoriteGroupInjector.applyHiddenFilter(adapter, context) }.getOrDefault(false)
            if (initialFiltered) requestNotify()
        }
        // 系统会在面板显示后再次灌入原厂数据，覆盖先前写入的顺序。
        // 监听 adapter 变化，原地改写为模块顺序（系统原生数据源下补一次过滤），可见时统一 notify 一次。
        // 观察者注册失败不能中断点击代理安装，否则宿主原生点击会绕过面板关闭流程。
        runCatching { attachDataObserver(adapter) }
            .onFailure { panelLog("PANEL_OBSERVER_FAILED_" + it.message) }
        // 兜底：面板显示后系统可能再灌一次数据，在几个时间点再校验一次（内容或条目计数有差异才重写）。
        listOf(300L, 700L, 1200L, 2000L, 3000L).forEach { d ->
            handler.postDelayed({
                if (closed || adapter !== boundAdapter) return@postDelayed
                // 搜索框有内容时不重排：把收藏与最近灌回 data 会覆盖搜索结果，
                // 界面不刷新但数据已经换了，点第一行会落到收藏组里（搜「文件」点出「翻译」）。
                if (search.currentQuery().isEmpty()) {
                    if (dataSource.usesModuleData) {
                        FavoriteGroupInjector.prepareAsync(context, adapter.javaClass.classLoader)
                        if (FavoriteGroupInjector.applyIfStale(adapter, context)) requestNotify()
                    } else if (
                        runCatching { FavoriteGroupInjector.applyHiddenFilter(adapter, context) }.getOrDefault(false)
                    ) {
                        requestNotify()
                    }
                }
            }, d)
        }
        if (dataSource.usesModuleData) scheduleTitleRename()
    }

    /** 系统重灌数据时恢复模块顺序：原地改列表，不触发重建。 */
    private fun attachDataObserver(adapter: Any) {
        val observerDesc = panel.adapter.observerClass
        if (observerDesc == null) {
            panelLog("PANEL_OBSERVER_UNAVAILABLE")
            return
        }
        val observerName = panelClassName(observerDesc) ?: return
        val observerCls =
            runCatching { adapter.javaClass.classLoader.loadClass(observerName) }.getOrNull()
                ?: runCatching { access.loader.loadClass(observerName) }.getOrNull()
                ?: return
        // RecyclerView.AdapterDataObserver 是抽象类而非接口，不能交给 Proxy；
        // 此时由 SidebarHookInstaller 挂钩 notifyDataSetChanged / notifyItemRangeInserted 转发到
        // onAdapterMutated，同时保留定时重排兜底，不抛异常打断 bindAdapter。
        if (!observerCls.isInterface) {
            panelLog("PANEL_OBSERVER_NOT_INTERFACE")
            return
        }
        val observer =
            Proxy.newProxyInstance(observerCls.classLoader, arrayOf(observerCls)) { self, method, arguments ->
                when (method.name) {
                    "equals" -> self === arguments?.getOrNull(0)
                    "hashCode" -> System.identityHashCode(self)
                    "toString" -> "AllAppsAdapterObserver"
                    else -> {
                        // 观察者接口上的任意回调都代表数据变化（onChanged/ItemRangeChanged/Removed/Moved/Inserted 等）。
                        onMutated(adapter, "OBS_" + method.name)
                        defaultValue(method.returnType)
                    }
                }
            }
        val registerSymbol = panel.adapter.registerAdapterDataObserver
        val registerMethod =
            registerSymbol?.let { access.resolveMethod(adapter.javaClass, it) }
                ?.takeIf { m ->
                    m.parameterCount == 1 && m.parameterTypes[0].isAssignableFrom(observerCls)
                }
        if (registerMethod == null) {
            panelLog("PANEL_OBSERVER_REGISTER_UNAVAILABLE")
            return
        }
        registerMethod.isAccessible = true
        runCatching { registerMethod.invoke(adapter, observer) }
            .onFailure { panelLog("PANEL_OBSERVER_REGISTER_FAILED_" + it.message) }
    }

    private fun dataSizeLog(): Int = search.currentDataList()?.size ?: -1

    private fun dataHeadLog(): String = runCatching {
        search.currentDataList()
            ?.take(3)
            ?.joinToString(",") { row ->
                (runCatching { entries.labelKey(access.dataClass.cast(row)) }.getOrNull() ?: "?") as String
            }
    }.getOrDefault("").orEmpty()

    /**
     * RecyclerView.Adapter 的观察者类是抽象类（非接口）时，由 SidebarHookInstaller 挂钩
     * RecyclerView.Adapter 超类链上的所有 notify* 方法转发到这里，等价于观察者回调。
     * 合并同一轮多次通知，在下一帧主线程执行 apply，并在数据变化且面板可见时统一 notify 一次。
     */
    fun onMutated(adapter: Any, source: String) {
        if (closed || adapter !== boundAdapter) return
        if (FavoriteGroupInjector.isNotifying()) return
        if (mutationGate.offer(source)) handler.post { handlePendingMutation() }
    }

    private fun handlePendingMutation() {
        val source = mutationGate.take()
        if (closed) return
        val adapter = boundAdapter ?: return
        if (FavoriteGroupInjector.isNotifying()) return
        panelLog("PANEL_OBSERVER_HOOK_" + source + " size=" + dataSizeLog() + " head=" + dataHeadLog())
        if (dataSource.usesModuleData) {
            if (search.currentQuery().isEmpty()) {
                val changed =
                    runCatching { FavoriteGroupInjector.apply(adapter, context) }
                        .onFailure { panelLog("PANEL_OBSERVER_APPLY_FAILED_" + it.message) }
                        .getOrDefault(false)
                if (changed) requestNotify()
                // 系统重灌或重绑会重建标题视图，重新安排一次标题校正。
                titlesRenamed = false
                scheduleTitleRename()
            }
        } else if (search.currentQuery().isEmpty()) {
            if (runCatching { FavoriteGroupInjector.applyHiddenFilter(adapter, context) }.getOrDefault(false)) {
                requestNotify()
            }
        }
    }

    /** 面板内容真正进入窗口并可见后调用：补一次校验与统一 notify。 */
    fun onPanelShown() {
        if (closed) return
        val adapter = boundAdapter
        if (adapter != null && search.currentQuery().isEmpty()) {
            if (dataSource.usesModuleData) {
                runCatching {
                    if (FavoriteGroupInjector.applyIfStale(adapter, context)) requestNotify()
                }
            } else {
                runCatching {
                    if (FavoriteGroupInjector.applyHiddenFilter(adapter, context)) requestNotify()
                }
            }
        }
        if (dataSource.usesModuleData) {
            requestNotify()
            titlesRenamed = false
            scheduleTitleRename()
        }
    }

    private fun requestNotify() {
        if (closed) return
        if (notifyGate.request()) handler.post(flushNotifyRunnable)
    }

    private val flushNotifyRunnable = Runnable {
        notifyGate.beginFlush()
        flushNotify()
    }

    private fun flushNotify() {
        if (closed || !notifyGate.pending) return
        val adapter = boundAdapter ?: return
        if (!view.isAttachedToWindow || !view.isShown) return
        notifyGate.consume()
        val delivered = FavoriteGroupInjector.notifyAdapter(adapter, context)
        panelLog("PANEL_NOTIFY delivered=" + delivered + " size=" + dataSizeLog())
        if (dataSource.usesModuleData) {
            titlesRenamed = false
            scheduleTitleRename()
        }
    }

    private fun scheduleTitleRename() {
        if (closed || titlesRenamed || !dataSource.usesModuleData) return
        listOf(0L, 120L, 400L, 900L, 1600L, 2600L).forEach { delay ->
            handler.postDelayed({ renameGroupTitles() }, delay)
        }
    }

    /** 按屏幕纵坐标排序各段分组标题并改写；面板打开后短时重试，直到两段标题都已到位。 */
    private fun renameGroupTitles() {
        if (closed || titlesRenamed || !dataSource.usesModuleData) return
        runCatching {
            val found = ArrayList<android.widget.TextView>()
            collectTitles(view, AllAppsGroupTitles.HOST_TITLE_LABELS, found)
            if (found.isEmpty()) return
            val location = IntArray(2)
            found.sortWith { a, b ->
                a.getLocationOnScreen(location)
                val ay = location[1]
                b.getLocationOnScreen(location)
                val by = location[1]
                if (ay != by) ay.compareTo(by) else 0
            }
            // 各段是否改写、是否停止重试的判断见 logic/AllAppsGroupTitles。
            val plan = AllAppsGroupTitles.plan(found.map { it.text?.toString() }) ?: return
            var renamed = 0
            if (plan.renameFirstToPinned) {
                found[0].text = AllAppsGroupTitles.PINNED_TITLE
                renamed++
            }
            if (plan.renameSecondToRecent) {
                found[1].text = AllAppsGroupTitles.RECENT_TITLE
                renamed++
            }
            if (plan.done) titlesRenamed = true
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

    /** 面板关闭的第一步：解除适配器绑定，丢弃尚未执行的刷新与尚未处理的数据变化。 */
    fun unbind() {
        boundAdapter = null
        notifyGate.reset()
        mutationGate.reset()
    }

    /** 面板关闭时撤销回写观察者；不是当前登记的观察者时不做处理。 */
    fun clearApplyObserver() {
        FavoriteGroupInjector.clearApplyObserver(this)
    }
}

/**
 * 「更多」面板的卡片、模糊、尺寸与姿态：把宿主内容视图放进与宿主样式一致的 COUICardView，
 * 并读取窗口摆放所需的尺寸与姿态。
 *
 * 背景层加入后必须先完成一次布局才能挂上模糊：宿主模糊管理器读取的是背景层的窗口坐标。
 * 因此 [attachBlur] 在背景层布局完成前返回 false。
 */
internal class ColorOsAllAppsContentCard(
    private val access: ColorOsAllAppsContentAccess,
    private val host: ColorOsAllAppsContentHost,
    private val context: Context,
    private val view: ViewGroup,
    private val resource: Any,
    private val isLandscape: Method,
    private val isPortrait: Method,
    private val isTabletop: Method,
    private val gap: Method,
    private val sidebarBlur: ColorOsSidebarBlur,
    private val shadow: ColorOsSidebarVisualTarget.Shadow?,
    private val state: ColorOsAllAppsContentState,
) {
    private val panel get() = access.panel
    private val cardClass get() = access.cardClass

    /** 宿主「全部」视图是全屏覆盖容器（ColorOS 15）时，记录其内层卡片的测量结果；否则为 null。 */
    var hostPanel: AllAppsPanelGeometry.HostPanel? = null
        private set

    private var blur: ColorOsSidebarBlur.Session? = null
    private var blurView: View? = null
    private var blurPrepared = false
    private var card: FrameLayout? = null

    private fun userBackgroundColor(): Int? = host.userPanel()?.let { user ->
        panel.userPanel.bgColorGetter?.let { getter ->
            (runCatching { access.invokeSymbol(user, access.userClass, getter) }.getOrNull() as? Number)?.toInt()
        }
    }

    /**
     * 创建面板卡片并把宿主内容视图放入其中；卡片样式取自宿主用户面板，
     * 宿主用户面板尚未建立时抛出异常。
     */
    fun create(screenWidth: Int, screenHeight: Int): FrameLayout {
        val userPanel = host.userPanel() ?: throw IllegalStateException("SIDEBAR_STYLE_NOT_READY")
        val surface = construct(cardClass) as FrameLayout
        val floatType = Float::class.javaPrimitiveType
        val booleanType = Boolean::class.javaPrimitiveType
        val intType = Int::class.javaPrimitiveType
        cardClass.getMethod("setRadius", floatType).call(surface, cardClass.getMethod("getRadius").call(userPanel))
        cardClass.getMethod("setWeight", floatType).call(surface, cardClass.getMethod("getWeight").call(userPanel))
        cardClass.getMethod("setPreventCornerOverlap", booleanType).call(surface, false)
        cardClass.getMethod("setUseCompatPadding", booleanType).call(surface, false)
        userBackgroundColor()?.let { color ->
            cardClass.getMethod("setCardBackgroundColor", intType).call(surface, color)
        }
        surface.clipToOutline = true
        surface.isForceDarkAllowed = false
        shadow?.let { implement ->
            implement.setup?.call(null, surface)
            implement.update?.call(null, surface, 1f)
        }
        val overlay = probeHostPanel(screenWidth, screenHeight)
        hostPanel = overlay
        if (overlay != null) {
            panelLog(
                "PANEL_HOST_OVERLAY_" + overlay.panelWidth + "x" + overlay.panelHeight +
                    "_AT_" + overlay.offsetLeft + "," + overlay.panelTop +
                    "_HOST_" + overlay.hostWidth + "x" + overlay.hostHeight,
            )
            // 全屏容器仍按自己的全屏坐标系摆放内层卡片：把容器按测量偏移反向平移，
            // 让内层卡片正好落在模块卡片 (0,0) 且与卡片同尺寸。
            val hostParams = FrameLayout.LayoutParams(overlay.hostWidth, overlay.hostHeight).apply {
                leftMargin = -overlay.offsetLeft
                topMargin = -overlay.offsetTop
                gravity = Gravity.TOP or Gravity.LEFT
            }
            surface.addView(view, hostParams)
        } else {
            val fill = FrameLayout.LayoutParams(-1, -1)
            surface.addView(view, fill)
        }
        card = surface
        return surface
    }

    /**
     * ColorOS 15 的 AllAppPanelView 是一层全屏覆盖容器：onMeasure 忽略父约束、按全屏尺寸
     * 测量自己，onLayout 再把内层 COUICardView 摆到按全屏算出的 (marginStart, marginTop)。
     * 直接将其放入模块卡片会按全屏坐标偏移或裁切。这里用全屏规格探测一次真实布局，
     * 若内层卡片不是铺满容器（有偏移或尺寸更小），就返回它的矩形供窗口对齐；
     * ColorOS 17 这类直接铺满容器的内容视图返回 null，保持原路径。
     */
    private fun probeHostPanel(screenWidth: Int, screenHeight: Int): AllAppsPanelGeometry.HostPanel? {
        if (!AllAppsHostPanelProbe.hasSize(screenWidth, screenHeight) || view.childCount <= 0) return null
        return try {
            val widthSpec = View.MeasureSpec.makeMeasureSpec(screenWidth, View.MeasureSpec.EXACTLY)
            val heightSpec = View.MeasureSpec.makeMeasureSpec(screenHeight, View.MeasureSpec.EXACTLY)
            view.measure(widthSpec, heightSpec)
            val hostWidth = view.measuredWidth
            val hostHeight = view.measuredHeight
            if (!AllAppsHostPanelProbe.hasSize(hostWidth, hostHeight)) return null
            view.layout(0, 0, hostWidth, hostHeight)
            val child = directPanelChild() ?: return null
            // 内层卡片不铺满全屏容器时才把它的矩形交给窗口对齐；判断见 logic/AllAppsHostPanelProbe。
            val inner =
                AllAppsHostPanelProbe.innerCard(
                    hostWidth,
                    hostHeight,
                    child.left,
                    child.top,
                    child.width,
                    child.height,
                ) ?: return null
            AllAppsPanelGeometry.HostPanel(
                inner.hostWidth,
                inner.hostHeight,
                inner.left,
                inner.top,
                inner.width,
                inner.height,
                inner.top,
            )
        } catch (failure: Exception) {
            panelLog("PANEL_HOST_PROBE_FAILED_" + failureDescription(failure))
            null
        }
    }

    /** 全屏容器的直接子视图里代表内层卡片的那一个；取哪一个的判断见 logic/AllAppsHostPanelProbe。 */
    private fun directPanelChild(): View? {
        val index =
            AllAppsHostPanelProbe.directChildIndex(view.childCount) { candidate ->
                cardClass.isInstance(view.getChildAt(candidate))
            } ?: return null
        return view.getChildAt(index)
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

    /** 读取宿主的面板尺寸资源；资源缺失时的回退见 ColorOsPanelDimensions。 */
    fun dimensions(): AllAppsPanelGeometry.Dimensions {
        val resources = context.resources
        val readDimen: (String) -> Int? = { name ->
            val id = hostResourceId(context, name, "dimen")
            if (id == null) {
                null
            } else {
                runCatching { resources.getDimensionPixelSize(id) }
                    .getOrNull()
                    ?.takeIf { it > 0 }
            }
        }
        val density = resources.displayMetrics.density
        val resolved = ColorOsPanelDimensions.resolve(readDimen, density)
        resolved.fallbacks.forEach(::panelLog)
        val hostGap =
            try {
                gap.call(null) as? Int
            } catch (failure: Exception) {
                panelLog("PANEL_GAP_CALL_FAILED_" + failureDescription(failure))
                null
            }
        val gapResolved = ColorOsPanelDimensions.resolveGap(hostGap, readDimen, density)
        gapResolved.fallback?.let(::panelLog)
        return resolved.toGeometry(gapResolved.pixels)
    }

    /** 面板的摆放姿态；姿态来源的优先级见 logic/AllAppsPanelPosture。 */
    fun mode(): AllAppsPanelGeometry.Mode {
        // Configuration 只在桌平判定不成立时读取一次。
        val orientation =
            lazy(LazyThreadSafetyMode.NONE) { context.resources.configuration.orientation }
        val posture =
            AllAppsPanelPosture.decide(
                tabletop = { modePredicate(isTabletop, false) },
                configurationLandscape = {
                    orientation.value == android.content.res.Configuration.ORIENTATION_LANDSCAPE
                },
                configurationPortrait = {
                    orientation.value == android.content.res.Configuration.ORIENTATION_PORTRAIT
                },
                landscape = { modePredicate(isLandscape) },
                portrait = { modePredicate(isPortrait) },
            )
        return when (posture) {
            AllAppsPanelPosture.Posture.TABLETOP -> AllAppsPanelGeometry.Mode.Tabletop
            AllAppsPanelPosture.Posture.LANDSCAPE -> AllAppsPanelGeometry.Mode.Landscape
            AllAppsPanelPosture.Posture.PORTRAIT -> AllAppsPanelGeometry.Mode.Portrait
            AllAppsPanelPosture.Posture.LARGE_PORTRAIT -> AllAppsPanelGeometry.Mode.LargePortrait
        }
    }

    /** 调用宿主的姿态判定方法；调用失败时输出诊断并返回 null。 */
    private fun modePredicate(method: Method, vararg args: Any?): Boolean? =
        try {
            method.call(resource, *args) as? Boolean
        } catch (failure: Exception) {
            panelLog("PANEL_MODE_PREDICATE_FAILED_" + method.name + "_" + failureDescription(failure))
            null
        }

    /** 关闭面板时释放模糊与卡片资源；加载标志一并清除，面板不再视为订阅中。 */
    fun release() {
        state.loading = false
        blurView?.background = null
        blurView = null
        sidebarBlur.close()
        blur = null
        card = null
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
}
