package io.github.hoerire.free.platform.coloros

import android.content.Context
import android.view.ViewGroup
import io.github.hoerire.free.apps.PanelAutoMapResult
import io.github.hoerire.free.apps.PanelField
import io.github.hoerire.free.apps.PanelSymbol
import io.github.hoerire.free.apps.SidebarAutoMapResult
import io.github.hoerire.free.apps.panelClassName
import io.github.hoerire.free.logic.AllAppsCallArguments
import io.github.hoerire.free.logic.AllAppsClickPolicy
import io.github.hoerire.free.logic.AllAppsEntryLaunchPolicy
import io.github.hoerire.free.logic.AllAppsLabelKey
import java.lang.reflect.Field
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.lang.reflect.Proxy

/**
 * 「更多」面板内容的结构成员访问：加载宿主类，并只按 PanelAutoMap 与 SidebarAutoMap 解析出的成员句柄读字段、调方法。
 *
 * 宿主的成员名随 ROM 被 R8 混淆，同一版本号在不同设备上也可能不同，写死 OEM 的方法、字段或构造名会在新 ROM 上失效，
 * 因此每次查找都以结构解析结果为准。宿主类缺失时抛出带诊断码的异常，面板内容无法在没有宿主类的情况下建立；
 * 字段与方法取不到值时返回 null，由调用方决定降级或输出诊断。
 *
 * @param loader 侧边栏进程的 ClassLoader。
 * @param panel 「更多」面板的结构映射；由构造方保证非空。
 * @param auto 侧边栏 APK 的结构映射，条目字段名与工具入口取自这里。
 */
internal class ColorOsAllAppsContentAccess(
    val loader: ClassLoader,
    val panel: PanelAutoMapResult,
    val auto: SidebarAutoMapResult?,
) {
    val classes = panel.classes

    val allClass = loadClass(classes.allPanel, "PANEL_ALL_CLASS_UNAVAILABLE")
    val searchClass = loadClass(classes.searchHelper, "PANEL_SEARCH_CLASS_UNAVAILABLE")
    val mainClass = loadClass(classes.panelMain, "PANEL_MAIN_CLASS_UNAVAILABLE")
    val userClass = loadClass(classes.userPanel, "PANEL_USER_CLASS_UNAVAILABLE")
    // COUI 卡片是宿主随包携带的 UI 库类型，其方法族在 4 个目标 APK 均保留；按库契约加载。
    val cardClass = loader.loadClass("com.coui.appcompat.cardview.COUICardView")
    val handlerClass = loadClass(classes.viewDataHandler, "PANEL_HANDLER_CLASS_UNAVAILABLE")
    val dataClass = loadClass(classes.appLabelData, "PANEL_DATA_CLASS_UNAVAILABLE")

    /** 宿主的视图数据单例；结构解析没有给出单例字段或读取失败时为 null。 */
    val viewDataHandler: Any? =
        panel.viewDataHandler.singletonField?.let { field ->
            runCatching { readStaticField(handlerClass, field) }.getOrNull()
        }

    /** 按结构解析出的类描述符加载宿主类；描述符缺失或类不存在时抛出带诊断码的异常。 */
    fun loadClass(descriptor: String?, code: String): Class<*> {
        require(!descriptor.isNullOrBlank()) { code }
        val name = panelClassName(descriptor) ?: throw IllegalStateException(code)
        return loader.loadClass(name)
    }

    /** 沿继承链查找字段并开放访问；找不到时返回 null。 */
    fun findDeclaredField(type: Class<*>, name: String): Field? {
        var cur: Class<*>? = type
        while (cur != null) {
            val current = cur
            val field = runCatching { current.getDeclaredField(name) }.getOrNull()
            if (field != null) {
                field.isAccessible = true
                return field
            }
            cur = current.superclass
        }
        return null
    }

    /** 读对象上的结构字段；对象、字段或字段定义缺失时为 null。 */
    fun readField(target: Any?, symbol: PanelField?): Any? {
        if (target == null || symbol == null) return null
        val field = findDeclaredField(target.javaClass, symbol.name) ?: return null
        return runCatching { field.get(if (Modifier.isStatic(field.modifiers)) null else target) }.getOrNull()
    }

    /** 按字段名读对象上的字段；对象或字段名缺失时为 null。 */
    fun readNamedField(target: Any?, name: String?): Any? {
        if (target == null || name == null) return null
        val field = findDeclaredField(target.javaClass, name) ?: return null
        return runCatching { field.get(if (Modifier.isStatic(field.modifiers)) null else target) }.getOrNull()
    }

    /** 读类上的静态结构字段；结构解析没有给出该字段时为 null。 */
    fun readStaticField(ownerClass: Class<*>, symbol: PanelField?): Any? {
        if (symbol == null) return null
        val field = findDeclaredField(ownerClass, symbol.name) ?: return null
        return runCatching { field.get(null) }.getOrNull()
    }

    /** 按字段名读类上的静态字段；字段名缺失时为 null。 */
    fun readStaticNamedField(ownerClass: Class<*>, name: String?): Any? {
        if (name == null) return null
        val field = findDeclaredField(ownerClass, name) ?: return null
        return runCatching { field.get(null) }.getOrNull()
    }

    /**
     * 按结构解析出的方法符号查找方法：按名称与参数个数筛出候选，参数描述符完全一致的方法优先；
     * 整个继承链上都没有描述符一致的方法时，取继承链上最先出现的参数个数相同的方法。
     */
    fun resolveMethod(type: Class<*>, symbol: PanelSymbol?): Method? {
        val wanted = symbol ?: return null
        var cur: Class<*>? = type
        var fallback: Method? = null
        while (cur != null) {
            val current = cur
            for (m in current.declaredMethods) {
                if (m.name != wanted.name || m.parameterCount != wanted.params.size) continue
                if (m.parameterTypes.map { runtimeDescriptor(it) } == wanted.params) {
                    m.isAccessible = true
                    return m
                }
                if (fallback == null) fallback = m
            }
            cur = current.superclass
        }
        val selected = fallback
        if (selected != null) {
            selected.isAccessible = true
            return selected
        }
        return null
    }

    /** 调用已解析的方法；静态方法不使用接收者。 */
    fun callMethod(method: Method, receiver: Any?, args: List<Any?>): Any? {
        method.isAccessible = true
        val target = if (Modifier.isStatic(method.modifiers)) null else receiver
        return method.invoke(target, *args.toTypedArray())
    }

    /** 按方法符号调用；方法找不到时返回 null。 */
    fun invokeSymbol(
        receiver: Any?,
        type: Class<*>,
        symbol: PanelSymbol?,
        args: MutableList<Any?> = ArrayList(),
    ): Any? {
        val method = resolveMethod(type, symbol) ?: return null
        return callMethod(method, receiver, args)
    }

    /**
     * 按方法名与实参调用。
     * 参数类型与实参完全一致的方法优先，其次是同名、参数个数相同的方法；找不到时返回 null。
     */
    fun callByName(target: Any?, name: String?, args: List<Any?> = emptyList()): Any? {
        if (target == null || name == null) return null
        val argDescriptors =
            args.map { value ->
                if (value == null) "Ljava/lang/Object;" else runtimeDescriptor(value.javaClass)
            }
        var cur: Class<*>? = target.javaClass
        while (cur != null) {
            val current = cur
            val method =
                current.declaredMethods.firstOrNull { m ->
                    m.name == name && m.parameterCount == args.size &&
                        (args.isEmpty() || m.parameterTypes.map { runtimeDescriptor(it) } == argDescriptors)
                } ?: current.declaredMethods.firstOrNull { m -> m.name == name && m.parameterCount == args.size }
            if (method != null) {
                method.isAccessible = true
                return method.invoke(if (Modifier.isStatic(method.modifiers)) null else target, *args.toTypedArray())
            }
            cur = current.superclass
        }
        return null
    }

    /** 调用对象上指定名称的无参方法；对象为空或方法不存在时返回 null。 */
    fun callNoArg(target: Any?, name: String): Any? {
        if (target == null) return null
        var cur: Class<*>? = target.javaClass
        while (cur != null) {
            val current = cur
            val method = current.declaredMethods.firstOrNull { it.name == name && it.parameterCount == 0 }
            if (method != null) {
                method.isAccessible = true
                return method.invoke(target)
            }
            cur = current.superclass
        }
        return null
    }

    /**
     * 接口类型参数的实参：只响应 Object 自身方法的代理对象。
     * 宿主工厂要求传入接口实例，而模块侧不实现该接口的回调，返回值一律取占位值。
     */
    fun interfaceArgument(descriptor: String): Any? {
        val name = panelClassName(descriptor) ?: return null
        val type = runCatching { loader.loadClass(name) }.getOrNull() ?: return null
        if (!type.isInterface) return null
        return Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { self, method, args ->
            when (method.name) {
                "equals" -> self === args?.getOrNull(0)
                "hashCode" -> System.identityHashCode(self)
                "toString" -> "PanelHostCallback"
                else -> defaultValue(method.returnType)
            }
        }
    }

    /** 按参数描述符查找构造：描述符完全一致的构造优先，否则取参数个数相同的构造；都没有时为 null。 */
    fun constructorFor(type: Class<*>, symbol: PanelSymbol): java.lang.reflect.Constructor<*>? {
        val exact =
            type.declaredConstructors.firstOrNull { ctor ->
                ctor.parameterTypes.map { runtimeDescriptor(it) } == symbol.params
            }
        val picked =
            exact ?: type.declaredConstructors.firstOrNull { ctor -> ctor.parameterCount == symbol.params.size }
        if (picked != null) picked.isAccessible = true
        return picked
    }

    /** 宿主 Application 的 Context（侧边栏助手的静态字段）；结构解析没有给出或读取失败时为 null。 */
    fun appContext(): Context? {
        val meta = auto ?: return null
        val clsDesc = meta.appContextClass ?: return null
        val fieldName = meta.appContextField ?: return null
        val clsName = panelClassName(clsDesc) ?: return null
        val cls = runCatching { loader.loadClass(clsName) }.getOrNull() ?: return null
        val field = runCatching { cls.getDeclaredField(fieldName) }.getOrNull() ?: return null
        field.isAccessible = true
        return runCatching { field.get(null) as? Context }.getOrNull()
    }
}

/** Class 到 JVM 描述符的换算；用于按结构解析出的参数描述符匹配方法与构造。 */
internal fun runtimeDescriptor(type: Class<*>): String =
    when (type) {
        java.lang.Boolean.TYPE -> "Z"
        java.lang.Byte.TYPE -> "B"
        java.lang.Character.TYPE -> "C"
        java.lang.Short.TYPE -> "S"
        java.lang.Integer.TYPE -> "I"
        java.lang.Long.TYPE -> "J"
        java.lang.Float.TYPE -> "F"
        java.lang.Double.TYPE -> "D"
        java.lang.Void.TYPE -> "V"
        else -> "L" + type.name.replace('.', '/') + ";"
    }

/** 反射成员的占位返回值，按 Class 取基本类型的零值；对象类型没有占位值时为 null。 */
internal fun defaultValue(type: Class<*>): Any? =
    when (type) {
        java.lang.Boolean.TYPE, java.lang.Boolean::class.java -> false
        java.lang.Byte.TYPE, java.lang.Byte::class.java -> 0.toByte()
        java.lang.Character.TYPE, java.lang.Character::class.java -> '\u0000'
        java.lang.Short.TYPE, java.lang.Short::class.java -> 0.toShort()
        java.lang.Integer.TYPE, java.lang.Integer::class.java -> 0
        java.lang.Long.TYPE, java.lang.Long::class.java -> 0L
        java.lang.Float.TYPE, java.lang.Float::class.java -> 0f
        java.lang.Double.TYPE, java.lang.Double::class.java -> 0.0
        else -> null
    }

/** 描述符对应的占位实参见 logic/AllAppsCallArguments；这里保留按描述符调用的入口名。 */
internal fun defaultValue(descriptor: String): Any? = AllAppsCallArguments.zeroValue(descriptor)

/** 异常的诊断描述：宿主方法抛出的异常取其根本原因，格式为「类名_消息」。 */
internal fun failureDescription(failure: Throwable): String {
    val cause = (failure as? InvocationTargetException)?.cause ?: failure
    val message = cause.message
    return cause.javaClass.simpleName + if (message.isNullOrBlank()) "" else "_" + message
}

/**
 * 调用反射方法。宿主方法抛出的 Error 原样抛出；其余异常保留 InvocationTargetException，交给调用方按异常处理。
 */
internal fun Method.invokeUnwrappingError(target: Any?, vararg callArgs: Any?): Any? =
    try {
        invoke(target, *callArgs)
    } catch (failure: InvocationTargetException) {
        val cause = failure.cause
        if (cause is Error) throw cause
        throw failure
    }

/**
 * 适配器点击回调的代理：解析被点的条目，并决定交给工具通道、宿主点击实现还是切换为普通小窗。
 *
 * 宿主把点击回调保存在适配器的字段里；这里用动态代理替换该字段，点击先经过代理再决定去向。
 * 条目是否与宿主列表对齐、是否点中当前前台应用的判断在 logic/AllAppsClickPolicy；
 * 本类只读取宿主状态并执行动作，启动条目交给 ColorOsAllAppsContentEntryLauncher。
 */
internal class ColorOsAllAppsContentClicks(
    private val access: ColorOsAllAppsContentAccess,
    private val entries: ColorOsAllAppsContentEntries,
    private val search: ColorOsAllAppsContentSearch,
    private val close: ColorOsAllAppsContentClose,
    private val state: ColorOsAllAppsContentState,
    private val context: Context,
    private val nativeUnit: Any,
    private val entryLauncher: ColorOsAllAppsContentEntryLauncher,
) {
    private val panel get() = access.panel
    private val closed get() = state.closed
    private val dataClass get() = access.dataClass

    /**
     * 用代理替换适配器上的点击回调。
     * 结构解析没有给出回调字段、字段不存在或取不到宿主的回调对象时不替换，面板保留宿主原生点击。
     */
    fun installClickProxy(adapter: Any, onClick: (Boolean, () -> Unit) -> Unit) {
        val clickFieldSymbol = panel.adapter.itemClickField
        if (clickFieldSymbol == null) {
            panelLog("PANEL_CLICK_CALLBACK_UNAVAILABLE")
            return
        }
        val clickField = access.findDeclaredField(adapter.javaClass, clickFieldSymbol.name)
        if (clickField == null) {
            panelLog("PANEL_CLICK_FIELD_MISSING")
            return
        }
        val systemClick = runCatching { clickField.get(adapter) }.getOrNull() ?: return
        val callbackType = clickField.type
        val invokeClick =
            callbackType.methods.firstOrNull { it.name == "invoke" && it.parameterCount == 2 }
                ?: runCatching { callbackType.getMethod("invoke", Any::class.java, Any::class.java) }.getOrNull()
                ?: return
        invokeClick.isAccessible = true
        val clickProxy =
            Proxy.newProxyInstance(callbackType.classLoader, arrayOf(callbackType)) { self, called, arguments ->
                when (called.name) {
                    "invoke" -> {
                        if (!closed) {
                            handleInvoke(adapter, onClick, systemClick, invokeClick, arguments)
                        }
                        nativeUnit
                    }
                    "equals" -> self === arguments?.getOrNull(0)
                    "hashCode" -> System.identityHashCode(self)
                    "toString" -> "AllAppsClickCallback"
                    else -> defaultValue(called.returnType)
                }
            }
        runCatching { clickField.set(adapter, clickProxy) }
            .onFailure { panelLog("PANEL_CLICK_INSTALL_FAILED_" + it.message) }
    }

    /** 一次点击的解析与分发；[arguments] 是宿主点击回调的两个实参：行索引与点击类型。 */
    private fun handleInvoke(
        adapter: Any,
        onClick: (Boolean, () -> Unit) -> Unit,
        systemClick: Any,
        invokeClick: Method,
        arguments: Array<out Any?>?,
    ) {
        val index = arguments?.getOrNull(0) as? Int
        val clickType = arguments?.getOrNull(1) as? Int
        val alias = index?.let { entries.aliasAt(adapter, it) }
        val item = index?.let { entries.itemAt(adapter, it) }
        val list = search.currentDataList()
        // 宿主的点击实现按索引读取 currentDataList。列表被重排、或面板搜索后换成搜索结果时，
        // 这一行的索引在宿主列表里未必还是同一个对象，按索引分发会打开错误的条目
        // （例如搜索「计算器」却点开其它应用）；是否对齐的判断见 logic/AllAppsClickPolicy。
        val aligned = AllAppsClickPolicy.isRowAligned(index, item, list)
        val query = search.currentQuery()
        panelLog(
            "PANEL_CLICK index=" + index +
                " alias=" + alias +
                " aligned=" + aligned +
                " clickType=" + clickType +
                " size=" + (list?.size ?: -1) +
                " data=" + (entries.adapterData(adapter)?.size ?: -1) +
                " query=" + query,
        )
        val data =
            AllAppsClickPolicy.clickedRow(aligned, item, alias, list) { row, name ->
                entries.hasAlias(row, name)
            }
        // 工具（type=0，微信扫一扫/支付宝付款码这类）和现造的快捷方式都不在
        // 系统的应用表里，按位置分发会找不到；工具走它自己的 handle()，
        // 快捷方式按 pkg/activity 拉起。
        if (data == null || entries.type(item) == AllAppsClickPolicy.TOOL_TYPE) {
            launchUnlisted(alias, item, onClick)
            return
        }
        when {
            // 索引对不上：按“屏幕上被点的这一行”直接交给系统 handler。
            !aligned && item != null && clickType != null && dataClass.isInstance(item) ->
                launchDisplayed(item, clickType, onClick)
            aligned && clickType != null ->
                launchAligned(item, clickType, onClick, systemClick, invokeClick)
        }
    }

    /**
     * 不在系统应用表里的条目（工具与现造的快捷方式）的点击。
     * 工具（截屏、录屏这类取屏入口）与现造快捷方式都先收起面板，等窗口提交不可见帧后再执行，
     * 否则取屏工具会把手里的面板一起截进画面。
     */
    private fun launchUnlisted(alias: String?, item: Any?, onClick: (Boolean, () -> Unit) -> Unit) {
        // 「最近文件」是主面板内嵌视图，工具 handle() 不负责切换页面；
        // 先显示侧边栏主面板，再调用原生文件袋切换方法。
        if (alias?.toString() == "recent_files") {
            panelLog("PANEL_RECENT_FILES_VIA_SIDEBAR")
            onClick(false) {
                runCatching {
                    if (!entryLauncher.showMainPanel()) error("PANEL_MAIN_SHOW_UNAVAILABLE")
                    panelLog("PANEL_MAIN_SHOW_CALLED")
                    entryLauncher.scheduleRecentFilesShow()
                }.onFailure { panelLog("PANEL_MAIN_SHOW_FAILED_" + it.message) }
            }
            return
        }
        onClick(true) { entryLauncher.launchEntry(alias, item) }
    }

    /** 索引对不上时按屏幕上被点的那一行交给宿主的点击分发；分发成功后收起面板。 */
    private fun launchDisplayed(item: Any, clickType: Int, onClick: (Boolean, () -> Unit) -> Unit) {
        panelLog(
            "PANEL_LAUNCH_DISPLAYED " +
                (runCatching { entries.labelKey(item) }.getOrNull() ?: "?") +
                " type=" + entries.type(item),
        )
        onClick(entries.type(item) == AllAppsClickPolicy.TOOL_TYPE) {
            if (entryLauncher.dispatchDisplayed(item, clickType)) close.closeAction?.invoke()
        }
    }

    /**
     * 行与宿主列表对齐时的点击。
     * 点中当前前台应用时改为切换为普通小窗；否则在执行前按标签键到宿主列表里重新定位条目再启动。
     */
    private fun launchAligned(
        item: Any?,
        clickType: Int?,
        onClick: (Boolean, () -> Unit) -> Unit,
        systemClick: Any,
        invokeClick: Method,
    ) {
        val key = entries.labelKey(item)
        val entry = entries.entryBean(item)
        val type = (entries.entryField(entry, "type") as? Number)?.toInt()
        val tool = type == AllAppsClickPolicy.TOOL_TYPE
        panelLog("PANEL_LAUNCH_ALIGNED " + key + " tool=" + tool)
        // 点中当前前台应用（包名与用户都相同）时改为切换为普通小窗；判断见 logic/AllAppsClickPolicy。
        val entryKey = AllAppsLabelKey.parse(key)
        val focus = PanelFocusState
        val switchesToZoom =
            AllAppsClickPolicy.isFocusedApp(
                isTool = tool,
                entry = entryKey,
                focusedPackage = { focus.focusedPackage },
                focusedUserId = { focus.focusedUserId },
            )
        if (switchesToZoom) {
            val panelPackage = entryKey.packageName
            val panelUser = entryKey.userId
            panelLog("PANEL_SWITCH_ZOOM " + panelPackage + "#" + panelUser)
            // 切换为普通小窗由广播的接收方执行：侧边栏进程没有 GET_TASKS，查不到任务，
            // 这里只把目标包名与用户广播出去。
            onClick(false) {
                runCatching {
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
                close.closeAction?.invoke()
            }
            return
        }
        onClick(tool) { launchRelocated(entry, key, tool, type, clickType, systemClick, invokeClick) }
    }

    /**
     * 在执行前按标签键到宿主列表里重新定位条目，再启动。
     * 收起动画期间目录随时可能刷新，执行时的索引与点击时不同，沿用点击时的索引会启动错误的条目。
     */
    private fun launchRelocated(
        entry: Any?,
        key: Any?,
        isTool: Boolean,
        type: Int?,
        clickType: Int?,
        systemClick: Any,
        invokeClick: Method,
    ) {
        val latest = search.currentDataList()
        val hitIndex =
            latest?.indexOfFirst {
                it != null && dataClass.isInstance(it) && entries.labelKey(it) == key
            } ?: -1
        // 旧布局下先识别分身，再决定是否由模块侧显式拉起；判断见 logic/AllAppsEntryLaunchPolicy。
        val legacy = entryLauncher.legacyDecision(entry, isTool)
        panelLog(
            "PANEL_LAUNCH_RELOCATE hit=" + hitIndex +
                " closed=" + closed +
                " legacy=" + entryLauncher.legacyEntryLayout +
                " clone=" + legacy.clone +
                " type=" + type,
        )
        if (!closed && hitIndex >= 0) {
            // 旧布局下普通应用与快捷方式由模块侧显式拉起：宿主 PageRoutUtils 走厂商
            // 小窗入口失败后不回退 startActivity，保留宿主点击只会收起面板、应用不打开。
            // 分身保留宿主点击。
            var handled = false
            if (legacy.launchSelf) {
                handled = entryLauncher.launchBean(entry!!)
                panelLog("PANEL_LAUNCH_LEGACY_SELF ok=" + handled)
            } else if (legacy.cloneUsesHostClick) {
                panelLog("PANEL_LAUNCH_LEGACY_CLONE_SYSTEM")
            }
            if (!handled) {
                runCatching { invokeClick.invokeUnwrappingError(systemClick, hitIndex, clickType) }
                    .onFailure {
                        panelLog(
                            "PANEL_LAUNCH_SYSTEM_FAIL_" +
                                it.javaClass.simpleName,
                        )
                    }
            }
        } else {
            panelLog("PANEL_LAUNCH_SKIP hit=" + hitIndex + " closed=" + closed)
        }
    }
}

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
