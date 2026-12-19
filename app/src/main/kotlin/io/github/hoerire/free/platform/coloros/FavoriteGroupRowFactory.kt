package io.github.hoerire.free.platform.coloros

import io.github.hoerire.free.apps.PanelAutoMapResult
import io.github.hoerire.free.apps.PanelSymbol
import io.github.hoerire.free.apps.panelClassName
import io.github.hoerire.free.logic.FavoriteGroupRowRules
import io.github.hoerire.free.logic.FavoriteGroupStaleCheck
import io.github.hoerire.free.logic.FavoriteItemSpec
import io.github.hoerire.free.logic.PanelFavoriteEntryPolicy
import io.github.hoerire.free.logic.RecentRef

/** Android 每个用户占用的 uid 区间：uid / 100000 即 userId。 */
private const val PER_USER_RANGE = 100_000

/**
 * 面板行元素的构造：按标题文本、收藏条目规格、别名或最近引用，反射构造侧边栏的原生 bean。
 *
 * 构造顺序遵循原生行为：工具与普通条目优先由系统的 ToolProxy 解析，分身优先由系统的 LauncherAppProxy 产出，
 * 两者都取不到时才按结构解析出的 EntryBean 构造。别名、缓存与点击路由因此与原生条目一致。
 *
 * @param log 排障日志；受「诊断模式」控制。
 */
internal class FavoriteGroupRowFactory(
    private val log: (Throwable?, () -> String) -> Unit,
) {
    private fun d(throwable: Throwable? = null, message: () -> String) = log(throwable, message)

    private val reflect = FavoriteGroupPanelReflection

    /** 按需加载工具只在首次未命中时尝试一次，之后不再重复触发。 */
    private val toolLoadAttempted = java.util.concurrent.atomic.AtomicBoolean(false)

    /** 还原标题行时把落盘记下的 viewType 写回去；没有就沿用 [makeTitle] 的兜底。 */
    fun applyTitleViewType(item: Any, typeName: String, loader: ClassLoader, panel: PanelAutoMapResult) {
        val field = panel.labels.viewTypeField ?: return
        // PanelField.type 是 DEX 描述符，枚举常量要按描述符把类加载出来再取。
        val typeNameFull = panelClassName(field.type) ?: return
        val typeClass = runCatching { loader.loadClass(typeNameFull) }.getOrNull() ?: return
        val value = typeClass.enumConstants?.firstOrNull { (it as? Enum<*>)?.name == typeName } ?: return
        val setter = panel.labels.setViewType
        if (setter != null) {
            val applied = runCatching { reflect.invokeMethod(item, item.javaClass, setter, value); true }.getOrDefault(false)
            if (applied) return
        }
        reflect.writeInstanceField(item, field.name, value)
    }

    fun buildRecentItem(
        loader: ClassLoader,
        context: android.content.Context,
        ref: RecentRef,
        panel: PanelAutoMapResult,
    ): Any? {
        if (ref.userId > 0) return buildCloneItem(loader, context, ref, panel)
        val activity = activityOf(context, ref.packageName) ?: return null
        return buildAliasItem(loader, context, ref.packageName + "#" + activity, panel)
    }

    /**
     * 分身条目：必须带上 `mutiUserId`，否则点下去会落回主应用。
     *
     * 优先让系统的 LauncherAppProxy 现造 bean：那正是侧边栏「全部应用」里分身条目
     * 的来源（创建方法及其参数语义由 PanelAutoMap 结构解析），别名、缓存与点击路由
     * 都与原生一致。反射失败时才按 EntryBean 结构自行构造。
     */
    private fun buildCloneItem(
        loader: ClassLoader,
        context: android.content.Context,
        ref: RecentRef,
        panel: PanelAutoMapResult,
    ): Any? = buildCloneItem(loader, context, ref.packageName, ref.userId, ref.activity, panel)

    /** 分身条目：按 pkg / userId / activityHint 构造，activityHint 缺省时才查启动入口。 */
    private fun buildCloneItem(
        loader: ClassLoader,
        context: android.content.Context?,
        pkg: String,
        userId: Int,
        activityHint: String?,
        panel: PanelAutoMapResult,
    ): Any? {
        val activity = activityHint?.takeIf { it.isNotEmpty() && it != "null" }
            ?: context?.let { cloneActivityOf(it, pkg, userId) }
            ?: return null
        nativeCloneBean(loader, pkg, activity, userId, panel)?.let { return it }
        return buildAppItem(loader, context, pkg, activity, userId, panel)
    }

    /** 分身用户里该包的启动入口；拿不到返回 null。 */
    private fun cloneActivityOf(
        context: android.content.Context,
        pkg: String,
        userId: Int,
    ): String? = try {
        val user = android.os.UserHandle.getUserHandleForUid(userId * PER_USER_RANGE)
        val launcherApps = context.getSystemService(android.content.pm.LauncherApps::class.java)
        // 取第一个入口即可：分身与主应用组件名通常一致，点击路由按 mutiUserId 分用户。
        launcherApps
            ?.getActivityList(pkg, user)
            ?.firstOrNull()
            ?.componentName
            ?.className
    } catch (_: Throwable) {
        null
    }

    /** 让侧边栏自己的 `LauncherAppProxy` 产出分身 bean（与原生「全部应用」里的完全一致）。 */
    private fun nativeCloneBean(
        loader: ClassLoader,
        pkg: String,
        activity: String,
        userId: Int,
        panel: PanelAutoMapResult,
    ): Any? = try {
        val proxyDesc = panel.classes.launcherProxy ?: return null
        val proxyName = panelClassName(proxyDesc) ?: return null
        val proxyClass = loader.loadClass(proxyName)
        val api = panel.launcherProxy
        val singletonField = api.singletonField
        val proxy: Any? =
            singletonField?.let { sf ->
                runCatching { reflect.findFieldByName(proxyClass, sf.name)?.get(null) }.getOrNull()
            }
        if (proxy == null) {
            d { "nativeCloneBean: LauncherAppProxy singleton unavailable" }
            return null
        }
        val proxyObj: Any = proxy
        runCatching { reflect.invokeMethod(proxyObj, proxyClass, api.loadAllIfNeeded) }
        fun callClone(symbol: PanelSymbol?, roles: List<String>): Any? {
            if (symbol == null) return null
            val sym: PanelSymbol = symbol
            if (roles.size != sym.params.size) return null
            val argRoles = roles
            val values = mapOf<String, Any?>(
                "pkg" to pkg,
                "activity" to activity,
                "userId" to userId,
                "isCloned" to (userId != 0),
            )
            val args = ArrayList<Any?>(argRoles.size)
            for (role in argRoles) {
                val value = values[role] ?: return null
                args.add(value)
            }
            return runCatching { reflect.invokeMethod(proxyObj, proxyClass, sym, *args.toTypedArray()) }.getOrNull()
        }
        val bean =
            callClone(api.findInCache, api.findParams)
                ?: callClone(api.createAndAdd, api.createParams)
                ?: return null
        wrapAppLabelData(loader, bean, panel)
    } catch (t: Throwable) {
        d(t) { "nativeCloneBean fail " + pkg }
        null
    }

    /** 应用显示名。 */
    private fun labelOf(context: android.content.Context?, pkg: String): String? = try {
        val pm = context?.packageManager ?: return null
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Throwable) {
        null
    }

    /** 系统启动器里该包的入口 Activity；拿不到返回 null。 */
    private fun activityOf(context: android.content.Context, pkg: String): String? = try {
        context.packageManager.getLaunchIntentForPackage(pkg)?.component?.className
    } catch (_: Throwable) {
        null
    }

    /** 按 alias 造条目：`pkg#activity` 是应用/快捷入口，`pkg#userId`/`pkg#activity#userId` 是分身，无 # 的是工具。 */
    fun buildAliasItem(loader: ClassLoader, context: android.content.Context?, alias: String, panel: PanelAutoMapResult): Any? {
        val parsed = PanelFavoriteEntryPolicy.parseAlias(alias)
        if (parsed.hasSeparator && parsed.userId > 0) {
            val pkg = parsed.pkg.takeIf { it.isNotEmpty() && it != "null" }
            if (pkg == null) {
                d { "buildAliasItem: clone missing pkg alias=" + alias }
                return null
            }
            val hint = parsed.activity
            val item = buildCloneItem(loader, context, pkg, parsed.userId, hint, panel)
            if (item == null) {
                d { "buildAliasItem: clone fail alias=" + alias + " pkg=" + pkg + " userId=" + parsed.userId + " hint=" + hint }
            }
            return item
        }
        // 工具（无 #）与普通条目优先由系统 ToolProxy 解析（含标签、图标与点击路由），失败时再构造 EntryBean。
        buildItem(loader, alias, panel)?.let { return it }
        if (!parsed.hasSeparator) return null
        val pkg = parsed.pkg.takeIf { it.isNotEmpty() && it != "null" } ?: return null
        val activity = parsed.activity?.takeIf { it.isNotEmpty() && it != "null" } ?: return null
        return buildAppItem(loader, context, pkg, activity, 0, panel)
    }

    /**
     * 按收藏 XML 条目构造面板行：分身必须带 mutiUserId 与其 Activity，主应用保留 ToolProxy 优先。
     */
    fun buildFavoriteItem(
        loader: ClassLoader,
        context: android.content.Context?,
        spec: FavoriteItemSpec,
        panel: PanelAutoMapResult,
    ): Any? {
        val target = try {
            PanelFavoriteEntryPolicy.resolve(spec)
        } catch (t: Throwable) {
            d(t) { "buildFavoriteItem: resolve fail alias=" + spec.alias }
            return null
        }
        if (target == null) {
            d { "buildFavoriteItem: resolve null alias=" + spec.alias + " type=" + spec.type }
            return null
        }
        if (target.isTool) {
            val tool = buildAliasItem(loader, context, target.alias, panel)
            if (tool == null) d { "buildFavoriteItem: tool fail alias=" + target.alias }
            return tool
        }
        val pkg = target.pkg?.takeIf { it.isNotEmpty() && it != "null" }
        if (pkg == null) {
            d { "buildFavoriteItem: no pkg alias=" + target.alias + " type=" + spec.type }
            return null
        }
        if (target.userId > 0) {
            val item = buildCloneItem(loader, context, pkg, target.userId, target.activity, panel)
            if (item == null) {
                d {
                    "buildFavoriteItem: clone fail alias=" + target.alias +
                        " pkg=" + pkg + " userId=" + target.userId + " hint=" + target.activity
                }
            }
            return item
        }
        // 主应用：先保留 ToolProxy 优先，失败再用解析出的 pkg/activity 构造 EntryBean。
        buildItem(loader, target.alias, panel)?.let { return it }
        val activity = target.activity?.takeIf { it.isNotEmpty() && it != "null" }
            ?: context?.let { activityOf(it, pkg) }
        if (activity == null) {
            d { "buildFavoriteItem: app missing activity alias=" + target.alias + " pkg=" + pkg }
            return null
        }
        val app = buildAppItem(loader, context, pkg, activity, 0, panel)
        if (app == null) d { "buildFavoriteItem: app fail alias=" + target.alias + " pkg=" + pkg }
        return app
    }

    /** 在系统现有行里按 XML alias 查找，找不到时再尝试原生三段 alias。 */
    fun findExistingRow(byAlias: Map<String, Any?>, spec: FavoriteItemSpec): Any? {
        byAlias[spec.alias]?.let { return it }
        val target = try {
            PanelFavoriteEntryPolicy.resolve(spec)
        } catch (t: Throwable) {
            d(t) { "findExistingRow: resolve fail alias=" + spec.alias }
            return null
        } ?: return null
        if (target.isTool) return null
        val pkg = target.pkg?.takeIf { it.isNotEmpty() && it != "null" } ?: return null
        val canonical = PanelFavoriteEntryPolicy.canonicalAlias(pkg, target.activity, target.userId)
        if (canonical == spec.alias) return null
        return byAlias[canonical]
    }

    /**
     * 造一个应用条目：按结构解析出的 EntryBean 5 参构造（参数语义顺序）包成 AppLabelData。
     *
     * mutiUserId 必须写对：0 是主用户，分身要写自己的 userId，否则点击会落回主应用。
     * 分身 alias 与系统原生一致，用 包名#activity#userId（ColorOsAllAppsContent 按三段解析 userId）；
     * 模块 PinnedTarget.Sidebar 的 包名#userId 是另一套 identity，本实现不改动它。
     */
    private fun buildAppItem(
        loader: ClassLoader,
        context: android.content.Context?,
        pkg: String,
        activity: String,
        userId: Int = 0,
        panel: PanelAutoMapResult,
    ): Any? = try {
        val entryDesc = panel.classes.entryBean ?: throw IllegalStateException("EntryBean class unavailable")
        val entryName = panelClassName(entryDesc) ?: throw IllegalStateException("EntryBean class invalid")
        val beanCls = loader.loadClass(entryName)
        val ctorSym = panel.labels.entryFiveArgCtor
            ?: throw NoSuchMethodException("EntryBean 5 参构造未解析")
        val semantics = panel.labels.entryFiveArgCtorParams
        if (semantics.size != ctorSym.params.size) {
            throw IllegalStateException("EntryBean 5 参构造语义顺序未解析")
        }
        val ctor = reflect.findCtor(beanCls, ctorSym) ?: throw NoSuchMethodException("EntryBean 5 参构造未找到")
        val alias = PanelFavoriteEntryPolicy.canonicalAlias(pkg, activity, userId)
        val values = mapOf<String, Any?>(
            "alias" to alias,
            "pkg" to pkg,
            "activity" to activity,
            "type" to 2,
            "mutiUserId" to userId,
            "isCloned" to (userId != 0),
        )
        val args = semantics.map { role -> values[role] ?: throw IllegalStateException("未知构造参数语义 " + role) }
        val bean = ctor.newInstance(*args.toTypedArray())
        // 面板标签取自 ItemBean 的 label 字段（结构解析）；构造出的 bean 不含该字段，需单独写入。
        val label = labelOf(context, pkg)
        if (!label.isNullOrEmpty()) {
            val labelField = panel.labels.entryFields["label"]
            if (labelField != null) reflect.writeInstanceField(bean, labelField, label)
        }
        // 分身图标由系统画角标，主用户不画。侧边栏按 isCloned/mutiUserId 判断，构造时已带上。
        wrapAppLabelData(loader, bean, panel)
    } catch (t: Throwable) {
        d(t) { "buildAppItem fail " + pkg }
        null
    }

    /** 把 EntryBean 包成面板认识的 AppLabelData。 */
    fun wrapAppLabelData(loader: ClassLoader, bean: Any, panel: PanelAutoMapResult): Any? = try {
        val dataDesc = panel.classes.appLabelData ?: return null
        val dataName = panelClassName(dataDesc) ?: return null
        val ald = loader.loadClass(dataName)
        val ctor =
            reflect.findCtor(ald, panel.labels.appLabelCtorEntry)
                ?: ald.declaredConstructors.firstOrNull {
                    it.parameterCount == 1 && it.parameterTypes[0].isInstance(bean)
                }?.apply { isAccessible = true }
        ctor?.newInstance(bean)
    } catch (t: Throwable) {
        d(t) { "wrapAppLabelData fail" }
        null
    }

    /**
     * 造一个和 [template] 同 viewType 的分组标题。
     * 系统按 viewType 字段选布局，复用普通条目枚举值会被当成普通图标；本实现直接拷贝模板的
     * 枚举值，没有模板时回退到 4 个 APK 副本中都保留的标题枚举常量。
     */
    fun makeTitle(loader: ClassLoader, template: Any?, text: String, panel: PanelAutoMapResult): Any? = try {
        val titleDesc = panel.classes.titleLabelData ?: return null
        val titleName = panelClassName(titleDesc) ?: return null
        val cls = loader.loadClass(titleName)
        val ctor = reflect.findCtor(cls, panel.labels.titleCtor)
            ?: throw NoSuchMethodException("TitleLabelData 构造未解析")
        val item = ctor.newInstance(text, text)
        val vtField = panel.labels.viewTypeField
        val templateType =
            if (template != null && vtField != null) {
                reflect.readInstanceField(template, vtField.name)
            } else {
                null
            }
        val type = templateType ?: fallbackTitleViewType(loader, panel)
        if (type != null) {
            val viewType: Any = type
            val setter = panel.labels.setViewType
            val invoked =
                if (setter != null) {
                    runCatching { reflect.invokeMethod(item, cls, setter, viewType); true }.getOrDefault(false)
                } else {
                    false
                }
            if (!invoked && vtField != null) reflect.writeInstanceField(item, vtField.name, viewType)
        }
        d { "made title=" + text + " viewType=" + type }
        item
    } catch (t: Throwable) {
        d(t) { "make title fail" }
        null
    }

    private fun fallbackTitleViewType(loader: ClassLoader, panel: PanelAutoMapResult): Any? {
        val vtField = panel.labels.viewTypeField ?: return null
        val vtName = panelClassName(vtField.type) ?: return null
        val vtCls = runCatching { loader.loadClass(vtName) }.getOrNull() ?: return null
        return runCatching { vtCls.getField("ALL_APP_TABLE_TOOL").get(null) }.getOrNull()
    }

    /** 改写分组标题文本：只写结构解析出的 TitleLabelData text/key 字段。 */
    fun setTitle(item: Any, text: String, panel: PanelAutoMapResult?) {
        try {
            if (panel == null) return
            val textField = panel.labels.textField?.name
            val keyField = panel.labels.keyField?.name
            if (textField != null) reflect.writeInstanceField(item, textField, text)
            if (keyField != null) reflect.writeInstanceField(item, keyField, text)
            d { "title -> " + text }
        } catch (t: Throwable) {
            d(t) { "set title fail" }
        }
    }

    /** 用系统 ToolProxy 取 EntryBean，再包成 AppLabelData。 */
    private fun buildItem(loader: ClassLoader, alias: String, panel: PanelAutoMapResult): Any? = try {
        val toolDesc = panel.classes.toolProxy
        if (toolDesc == null) {
            null
        } else {
            val toolName = panelClassName(toolDesc)
            if (toolName == null) {
                null
            } else {
                val proxyClass = loader.loadClass(toolName)
                val api = panel.toolProxy
                var instance: Any? = null
                val getInstance = api.getInstance
                if (getInstance != null) {
                    instance = runCatching { reflect.invokeMethod(null, proxyClass, getInstance) }.getOrNull()
                }
                if (instance == null) {
                    val singleton = api.singletonField
                    if (singleton != null) {
                        val sf = singleton
                        instance = runCatching { reflect.findFieldByName(proxyClass, sf.name)?.get(null) }.getOrNull()
                    }
                }
                if (instance == null) {
                    val init = api.initInstance
                    if (init != null) {
                        instance = runCatching { reflect.invokeMethod(null, proxyClass, init) }.getOrNull()
                        if (instance == null) {
                            val singleton = api.singletonField
                            if (singleton != null) {
                                val sf = singleton
                                instance = runCatching { reflect.findFieldByName(proxyClass, sf.name)?.get(null) }.getOrNull()
                            }
                        }
                    }
                }
                val inst = instance
                if (inst == null) {
                    null
                } else {
                    val getBean = api.getBean
                    var bean: Any? =
                        if (getBean != null) {
                            runCatching { reflect.invokeMethod(inst, proxyClass, getBean, alias) }.getOrNull()
                        } else {
                            null
                        }
                    // 仅在工具 alias（不含 #）首次未命中时尝试一次按需加载。
                    val load = api.loadIfNeeded
                    if (bean == null && getBean != null && load != null && alias.indexOf('#') < 0 &&
                        toolLoadAttempted.compareAndSet(false, true)
                    ) {
                        runCatching { reflect.invokeMethod(inst, proxyClass, load) }
                        bean = runCatching { reflect.invokeMethod(inst, proxyClass, getBean, alias) }.getOrNull()
                    }
                    if (bean == null) null else wrapAppLabelData(loader, bean, panel)
                }
            }
        }
    } catch (t: Throwable) {
        d(t) { "build fail " + alias }
        null
    }

}

/**
 * 适配器列表的原地改写：把算好的行列表写回面板适配器的数据字段，并统一处理数据变更通知。
 *
 * 改写不更换列表对象：清空并填充原列表，需要可见时才显式 notify 一次，避免重建与掉帧；
 * 适配器的数据观察者会在系统重灌原厂数据时再次调用 [apply] 覆盖回来。
 * 是否需要重排、重排后是否需要通知的判断在 logic/FavoriteGroupStaleCheck。
 *
 * @param panelSource 面板结构解析结果的来源。
 * @param prepared 后台预计算结果。
 * @param cache 落盘还原结果；冷启动时先用它上屏。
 * @param builder 没有预计算结果时按当前列表现场重排。
 * @param filter 按「面板过滤」名单筛选行。
 * @param settings 模块设置；「系统原生」数据源的过滤名单读自该入口。
 * @param log 排障日志；受「诊断模式」控制。
 */
internal class FavoriteGroupAdapterWriter(
    private val panelSource: FavoriteGroupPanelSource,
    private val prepared: FavoriteGroupPreparedState,
    private val cache: FavoriteGroupRowsCache,
    private val builder: FavoriteGroupRowBuilder,
    private val filter: FavoriteGroupRowFilter,
    private val settings: FavoriteGroupSettingsSource,
    private val log: (Throwable?, () -> String) -> Unit,
) {
    private fun d(throwable: Throwable? = null, message: () -> String) = log(throwable, message)

    private val access = FavoriteGroupRowAccess
    private val reflect = FavoriteGroupPanelReflection

    /** 每个 adapter 第一次注入前的原始列表；后续注入都以它为基准。 */
    private val originals = java.util.WeakHashMap<Any, List<*>>()

    /** 最近一次成功重排的结果：重排失败时沿用该结果，不回退为系统原始列表。 */
    @Volatile
    private var lastGood: List<Any?>? = null

    /** 正在由本类广播数据变更；自身触发的 hook 通过 [isNotifying] 去重。 */
    @Volatile
    private var notifying = false

    /** 最近一次注入过的 adapter，用于「算完就地回写」。 */
    private var appliedAdapter: java.lang.ref.WeakReference<Any>? = null

    @Volatile
    private var applyObserverToken: Any? = null
    @Volatile
    private var applyObserver: ((Any) -> Unit)? = null

    /** 最近一次成功重排的结果；尚未成功时为 null。 */
    val lastGoodRows: List<Any?>? get() = lastGood

    /** 最近一次注入过的 adapter；尚未注入或已被回收时为 null。 */
    fun appliedAdapter(): Any? = appliedAdapter?.get()

    /** 算完就地回写后的通知：有观察者时由它决定是否与何时 notify，否则直接 notify。 */
    fun notifyApplied(adapter: Any, context: android.content.Context?) {
        val observer = applyObserver
        if (observer != null) {
            runCatching { observer(adapter) }
                .onFailure { d(it) { "prepareAsync: observer callback fail" } }
        } else {
            notifyAdapter(adapter, context)
        }
    }

    fun isNotifying(): Boolean = notifying

    /** 原地改写后广播一次数据变更；自身触发的 hook 通过 [notifying] 去重。 */
    fun notifyAdapter(adapter: Any, context: android.content.Context? = null): Boolean {
        if (notifying) return false
        val panel = panelSource.resolvePanel(context, allowResolve = false) ?: return false
        val symbol = panel.adapter.notifyDataSetChanged
        val fallback =
            if (symbol == null) {
                adapter.javaClass.methods.firstOrNull { m ->
                    m.name == "notifyDataSetChanged" && m.parameterCount == 0
                }?.apply { isAccessible = true }
            } else {
                null
            }
        if (symbol == null && fallback == null) return false
        notifying = true
        try {
            if (symbol != null) {
                reflect.invokeMethod(adapter, adapter.javaClass, symbol)
            } else {
                fallback?.invoke(adapter)
            }
            d { "notify applied" }
            return true
        } catch (t: Throwable) {
            d(t) { "notify fail" }
            return false
        } finally {
            notifying = false
        }
    }

    /** 面板内容注册的回写观察者：后台算完写入 adapter 后由它决定是否/何时 notify。 */
    fun bindApplyObserver(token: Any, observer: (Any) -> Unit) {
        applyObserverToken = token
        applyObserver = observer
    }

    fun clearApplyObserver(token: Any) {
        if (applyObserverToken === token) {
            applyObserverToken = null
            applyObserver = null
        }
    }

    fun apply(
        adapter: Any,
        context: android.content.Context? = null,
        notify: Boolean = false,
    ): Boolean {
        val startedAt = System.currentTimeMillis()
        appliedAdapter = java.lang.ref.WeakReference(adapter)
        try {
            val resolved = panelSource.resolvePanel(context, allowResolve = false)
            if (resolved == null) {
                d { "apply: panel automap unavailable" }
                return false
            }
            val panel: PanelAutoMapResult = resolved
            val dataField = panel.adapter.dataField
            val field = dataField?.let { reflect.findFieldByName(adapter.javaClass, it.name) }
            if (field == null) {
                d { "apply: adapter data field unavailable" }
                return false
            }
            @Suppress("UNCHECKED_CAST")
            val current = field.get(adapter) as? List<*> ?: return false
            val original =
                originals[adapter] ?: current.toList().also {
                    if (it.isNotEmpty()) originals[adapter] = it
                }
            // 用后台算好的结果；冷启动时先用上次落盘的结果，再退回按当前列表重排。
            val cleaned = prepared.rows
                ?: restoredRowsFor(panel)
                ?: builder.reorder(original, adapter, context, panel)
                ?: lastGood.also {
                    d { "apply: reorder 失败，回落上次结果 " + (it?.size ?: -1) }
                } ?: return false
            if (cleaned == current) {
                lastGood = cleaned
                d { "apply: 已是最新，跳过（size=" + current.size + "）" }
                return false
            }
            // 不换列表对象，原地改这份 ArrayList；需要可见时再显式 notify 一次。
            @Suppress("UNCHECKED_CAST")
            val mutable = current as? MutableList<Any?>
            if (mutable != null) {
                mutable.clear()
                mutable.addAll(cleaned)
                if (notify) notifyAdapter(adapter, context)
            } else {
                field.set(adapter, cleaned)
                if (notify) notifyAdapter(adapter, context)
            }
            lastGood = cleaned
            d { "in-place total=" + cleaned.size +
                    " sameList=" + (mutable != null) +
                    " source=" + (if (prepared.rows != null) "prepared" else "reorder/lastGood") +
                    " notify=" + notify + " cost=" + (System.currentTimeMillis() - startedAt) + "ms" }
            return true
        } catch (t: Throwable) {
            d(t) { "apply fail" }
            return false
        }
    }

    /**
     * 冷启动时的落盘结果：只在预计算结果还是空的时候生效。
     *
     * 只读内存：读盘与反射构造条目全部由后台预热完成，而列表改写在面板打开的关键路径上执行，
     * 在改写路径上等待后台还原会抵销预计算省下的时间。尚未还原好时返回 null，退回按当前列表现场重排：
     * 结果相同，只是这一屏多一次重排。
     */
    private fun restoredRowsFor(panel: PanelAutoMapResult): List<Any?>? {
        val rows = cache.restoredRows ?: return null
        // 每次都给一份新列表：apply 的兜底路径会将 cleaned 直接写入 adapter 字段，
        // 若与常驻的 restored 共用同一个对象，适配器后续的增删会污染缓存。
        val visible = ArrayList(filter.dropHidden(rows, panel))
        prepared.rows = visible
        prepared.at = System.currentTimeMillis()
        d { "apply: 冷启动用落盘结果 size=" + visible.size }
        return visible
    }

    /**
     * 廉价校验：列表长度、条目内容、标题或 adapter.itemCount 任一不一致就重新写入并请求 notify。
     * 返回 true 表示数据被改写或 adapter 计数不一致，调用方应在可见时广播一次。
     */
    fun applyIfStale(adapter: Any, context: android.content.Context? = null): Boolean {
        try {
            val panel = panelSource.resolvePanel(context, allowResolve = false) ?: return false
            val field = panel.adapter.dataField?.let { reflect.findFieldByName(adapter.javaClass, it.name) } ?: return false
            @Suppress("UNCHECKED_CAST")
            val current = field.get(adapter) as? List<*> ?: return false
            val good = lastGood
            val itemCount = access.adapterItemCount(adapter)
            // 内容比对只在已有上次结果时执行；没有上次结果时视为不一致，必须重排一次。
            val contentSame = good != null && contentMatches(current, good, panel)
            val countOk = FavoriteGroupStaleCheck.countMatches(good?.size, itemCount)
            if (FavoriteGroupStaleCheck.isSettled(contentSame, countOk)) {
                d { "stale check: 未变化（size=" + current.size + " count=" + itemCount + "），跳过重排" }
                return false
            }
            val applied = apply(adapter, context)
            val after = runCatching { field.get(adapter) as? List<*> }.getOrNull()
            val afterSame = good != null && after != null && contentMatches(after, good, panel)
            val needNotify = FavoriteGroupStaleCheck.needsNotify(applied, contentSame, countOk, afterSame)
            if (needNotify) {
                d { "stale check: changed size=" + current.size + " count=" + itemCount +
                        " applied=" + applied + " notify=" + needNotify }
            }
            return needNotify
        } catch (t: Throwable) {
            d(t) { "stale check fail" }
            return false
        }
    }

    /**
     * 「系统原生」数据源：不注入收藏/最近，只按「面板过滤」名单剔除原厂列表里的应用。
     *
     * 名单为空或本次没有可剔除项时不触碰系统列表；返回 true 表示原地改写了 adapter，
     * 调用方需要按可见性 requestNotify。
     */
    fun applyHiddenFilter(
        adapter: Any,
        context: android.content.Context? = null,
        notify: Boolean = false,
    ): Boolean {
        try {
            val panel = panelSource.resolvePanel(context, allowResolve = false) ?: return false
            val hidden = settings.hiddenPackages()
            if (hidden.isEmpty()) return false
            val field = panel.adapter.dataField?.let { reflect.findFieldByName(adapter.javaClass, it.name) } ?: return false
            @Suppress("UNCHECKED_CAST")
            val current = field.get(adapter) as? List<*> ?: return false
            val filtered = filter.dropHidden(current, panel)
            if (filtered.size == current.size) return false
            @Suppress("UNCHECKED_CAST")
            val mutable = current as? MutableList<Any?>
            if (mutable != null) {
                mutable.clear()
                mutable.addAll(filtered)
                if (notify) notifyAdapter(adapter, context)
            } else {
                field.set(adapter, filtered)
                if (notify) notifyAdapter(adapter, context)
            }
            d { "system-native filter dropped=" + (current.size - filtered.size) }
            return true
        } catch (t: Throwable) {
            d(t) { "system-native filter fail" }
            return false
        }
    }

    private fun contentMatches(a: List<*>, b: List<*>, panel: PanelAutoMapResult): Boolean =
        FavoriteGroupRowRules.contentMatches(a, b) { access.itemSignature(it, panel) }
}
