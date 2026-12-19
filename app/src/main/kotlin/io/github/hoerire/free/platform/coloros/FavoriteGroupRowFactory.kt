package io.github.hoerire.free.platform.coloros

import io.github.hoerire.free.apps.PanelAutoMapResult
import io.github.hoerire.free.apps.PanelSymbol
import io.github.hoerire.free.apps.panelClassName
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
