package io.github.hoerire.free.hook

import android.app.Service
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Handler
import android.os.Looper
import android.os.IBinder
import android.os.Process
import android.util.Log
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.hoerire.free.apps.PanelSymbol
import io.github.hoerire.free.apps.SidebarAutoMap
import io.github.hoerire.free.apps.SidebarAutoMapResult
import io.github.hoerire.free.apps.panelClassName
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.platform.coloros.ColorOsAllAppsEndpoint
import io.github.hoerire.free.platform.coloros.ColorOsSidebarTarget
import io.github.hoerire.free.platform.coloros.ColorOsSidebarVisualTarget
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** 仅注入侧栏 UI 进程：服务方法照常执行一次，应用与工具仍由原厂路由拉起。 */
internal class SidebarHookInstaller(private val module: XposedModule, private val configuration: ProcessConfiguration) {
    private var endpoint: ColorOsAllAppsEndpoint? = null
    private val settingsSyncInstalled = AtomicBoolean(false)

    @Volatile
    private var visualTarget: ColorOsSidebarVisualTarget? = null
    private val resolutionStarted = AtomicBoolean(false)

    /**
     * 识屏工具的原生点击改由 system_server 代发。
     *
     * 识屏工具的处理方法会对 `com.coloros.colordirectservice` 调 `startForegroundService`；
     * 侧边栏进程处于后台时这次启动被系统拒绝（ActivityManager: "Background start not allowed"），
     * 表现为点了没反应。这里拦下它，改发一条广播，由 system_server（uid 1000，不受该限制）
     * 代发同一个 Intent。
     *
     * 工具类与处理方法都由 SidebarAutoMap 结构解析：AbsTool 子类中处理体含识屏协议串的唯一类，
     * 以及 AbsTool 上被子类高频覆盖的无参 void 方法。取不到坐标时按 0 传。
     */
    private fun installScreenIdentifyRedirect(loader: ClassLoader, auto: SidebarAutoMapResult?) {
        // 该机型没有这个工具条目时不需要接管。
        val resolved = auto ?: return
        val toolName = resolved.screenIdentifyToolClass?.let { panelClassName(it) } ?: return
        val toolClass = runCatching { loader.loadClass(toolName) }.getOrNull() ?: return
        val handleName = resolved.handle ?: return
        val handle =
            runCatching { toolClass.getDeclaredMethod(handleName).apply { isAccessible = true } }
                .getOrNull()
                ?: toolClass.declaredMethods.firstOrNull { m ->
                    m.name == handleName && m.parameterCount == 0
                }?.apply { isAccessible = true }
                ?: return
        module
            .hook(handle)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.sidebar.screen_identify")
            .intercept { hookCall ->
                // 没有任何入口能打开「更多」面板时，走侧边栏自己的启动逻辑，不接管。
                // 底角关闭但返回手势（含桌面支持）还开着时，面板仍可能把识屏工具摆出来，必须接管。
                if (!configuration.snapshot.morePanelTriggerActive) return@intercept hookCall.proceed()
                val sent = runCatching {
                    val service = hookCall.thisObject
                    val context = readContext(service, auto)
                    // 必须开启身份共享：系统侧的 receiver 要靠 getSentFromPackage/getSentFromUid
                    // 核对发起者；普通 sendBroadcast 这两项是 null/-1，会被当作伪造请求丢掉。
                    context?.sendBroadcast(
                        Intent(io.github.hoerire.free.platform.coloros.ScreenIdentifyStarter.REQUEST_ACTION)
                            .setPackage("android")
                            .putExtra("first_point_down_x", 0f)
                            .putExtra("first_point_down_y", 0f),
                        null,
                        android.app.BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle(),
                    ) != null
                }.getOrDefault(false)
                if (sent) {
                    log(Log.DEBUG, "SIDEBAR_SCREEN_IDENTIFY_REDIRECTED", null)
                    null
                } else {
                    hookCall.proceed()
                }
            }
    }

    /** 从工具实例上取 Context：字段名来自 SidebarAutoMap 解析的 AbsTool Context 字段。 */
    private fun readContext(
        instance: Any?,
        auto: SidebarAutoMapResult?,
    ): android.content.Context? {
        if (instance == null) return null
        val fieldName = auto?.absToolContextField ?: return null
        var type: Class<*>? = instance.javaClass
        while (type != null) {
            val field = runCatching { type!!.getDeclaredField(fieldName) }.getOrNull()
            if (field != null) {
                field.apply { isAccessible = true }
                return runCatching { field.get(instance) as? android.content.Context }.getOrNull()
            }
            type = type.superclass
        }
        return null
    }

    /**
     * 找面板状态回调：只按 PanelAutoMap 结构解析出的候选方法名顺序尝试，且参数类型必须匹配解析出的状态类；
     * 全部失败返回 null（由调用方跳过该 hook 并记录告警）。
     */
    private fun resolveStateMethod(
        panelType: Class<*>,
        stateType: Class<*>,
        candidates: List<String>,
    ): java.lang.reflect.Method? {
        for (name in candidates) {
            runCatching { panelType.getDeclaredMethod(name, stateType) }.getOrNull()?.let { return it }
            panelType.declaredMethods.firstOrNull { m ->
                m.name == name && m.parameterCount == 1 && m.parameterTypes[0] == stateType
            }?.let { return it }
        }
        return null
    }

    /** PanelSymbol 的 DEX 描述符转换为运行时类，供反射定位挂钩方法。 */
    private fun descriptorClass(loader: ClassLoader, desc: String): Class<*>? =
        when (desc) {
            "Z" -> Boolean::class.javaPrimitiveType
            "B" -> Byte::class.javaPrimitiveType
            "C" -> Char::class.javaPrimitiveType
            "S" -> Short::class.javaPrimitiveType
            "I" -> Int::class.javaPrimitiveType
            "J" -> Long::class.javaPrimitiveType
            "F" -> Float::class.javaPrimitiveType
            "D" -> Double::class.javaPrimitiveType
            "V" -> Void.TYPE
            else -> panelClassName(desc)?.let { name -> runCatching { loader.loadClass(name) }.getOrNull() }
        }

    private fun runtimeDescriptor(type: Class<*>): String =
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

    private fun resolvePanelMethod(loader: ClassLoader, symbol: PanelSymbol): java.lang.reflect.Method? {
        val ownerName = panelClassName(symbol.owner) ?: return null
        val owner = runCatching { loader.loadClass(ownerName) }.getOrNull() ?: return null
        val params = symbol.params.map { descriptorClass(loader, it) ?: return null }.toTypedArray()
        val resolved =
            runCatching { owner.getDeclaredMethod(symbol.name, *params) }.getOrNull()
                ?: owner.declaredMethods.firstOrNull { m ->
                    m.name == symbol.name && m.parameterCount == symbol.params.size &&
                        m.parameterTypes.map { runtimeDescriptor(it) } == symbol.params
                }
        return resolved?.apply { isAccessible = true }
    }

    /** 诊断用：把类的全部方法名列出来（截断到 700 字符），方便按新 ROM 补适配。 */
    private fun panelMethodSummary(panelType: Class<*>): String =
        panelType.declaredMethods
            .joinToString(";") { m ->
                m.name + "(" + m.parameterTypes.joinToString(",") { it.simpleName } + ")"
            }
            .take(700)

    fun install(loader: ClassLoader, applicationInfo: ApplicationInfo) {
        // 面板进程的诊断日志统一走框架日志，落到 /data/adb/lspd/log/modules_*.log。
        io.github.hoerire.free.log.ModuleLog.attach { priority, code, throwable ->
            module.log(priority, "Free", code, throwable)
        }
        // 侧边栏进程启动时解析一次 APK dex；解析失败返回 null，各入口按能力缺失降级。
        val auto = runCatching {
            val paths = ArrayList<String>()
            applicationInfo.sourceDir?.takeIf { it.isNotBlank() }?.let(paths::add)
            applicationInfo.splitSourceDirs?.forEach { split ->
                split?.takeIf { it.isNotBlank() }?.let(paths::add)
            }
            SidebarAutoMap.resolvePaths(paths)
        }.getOrNull()
        val hooks = mutableListOf<XposedInterface.HookHandle>()
        try {
            val serviceType = loader.loadClass(ColorOsSidebarTarget.SERVICE_CLASS)
            require(Service::class.java.isAssignableFrom(serviceType)) { "SIDEBAR_SERVICE_TYPE" }
            // Service 生命周期回调名是 Android 框架契约，必然被保留；service 类来自目标组件身份。
            val bindMethod = serviceType.getDeclaredMethod("onBind", Intent::class.java)
            val unbindMethod = serviceType.getDeclaredMethod("onUnbind", Intent::class.java)
            val destroyMethod = serviceType.getDeclaredMethod("onDestroy")
            require(bindMethod.returnType == IBinder::class.java) { "SIDEBAR_BIND_RETURN" }
            val panelMap = auto?.panel
            val allAppsType =
                panelMap?.classes?.allPanel?.let { descriptor ->
                    runCatching { loader.loadClass(panelClassName(descriptor)!!) }.getOrNull()
                }
            val adapterSymbol = panelMap?.panel?.allAppAdapter
            val adapterMethod =
                if (allAppsType != null && adapterSymbol != null) {
                    runCatching {
                        allAppsType.declaredMethods.firstOrNull { m ->
                            m.name == adapterSymbol.name && m.parameterCount == adapterSymbol.params.size
                        }
                    }.getOrNull()
                } else {
                    null
                }
            if (adapterMethod == null) {
                log(Log.WARN, "SIDEBAR_ADAPTER_METHOD_UNAVAILABLE", null)
            }
            val panelType =
                panelMap?.classes?.panelMain?.let { descriptor ->
                    runCatching { loader.loadClass(panelClassName(descriptor)!!) }.getOrNull()
                }
            val stateType =
                (panelMap?.mainPanel?.stateType ?: panelMap?.viewDataHandler?.stateType)?.let { descriptor ->
                    runCatching { loader.loadClass(panelClassName(descriptor)!!) }.getOrNull()
                }
            // 状态回调候选只来自 PanelAutoMap 的结构解析（mainPanel.stateCandidates）。
            // 新 ROM 可能把这个状态回调改名/改签名；解析不到就跳过这一条 hook 并告警，
            // 不再按旧类名后缀扫描兜底。其余 hook（绑定、更多面板、启动等）照常装。
            val stateCandidates = panelMap?.mainPanel?.stateCandidates.orEmpty()
            val stateMethod =
                if (panelType != null && stateType != null) {
                    resolveStateMethod(panelType, stateType, stateCandidates)
                } else {
                    null
                }
            if (stateMethod == null) {
                log(
                    Log.WARN,
                    "ALL_APPS_STATE_SIGNATURE_UNAVAILABLE_" +
                        (panelType?.let { panelMethodSummary(it) } ?: "PANEL_TYPE_UNAVAILABLE"),
                    null,
                )
            }

            hooks += module.hook(bindMethod).setId("free.allapps.bind")
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    val boundService = hookCall.thisObject as? Service
                    val boundIntent = hookCall.getArg(0) as? Intent
                    // 第一次被本模块的 action 绑定时补齐设置通道：install() 时
                    // ActivityThread.currentApplication() 常为 null，拿不到 Context。
                    // 必须放在「启用交互」判断之前：侧边栏可能在模块关闭时启动，之后用户
                    // 再打开模块时只能靠这条广播把快照更新过来；否则进程会一直停在关闭
                    // 状态，原生面板通道不会接上，只能退回内建面板。
                    if (boundService != null &&
                        boundIntent?.action == ColorOsSidebarTarget.BIND_ACTION &&
                        settingsSyncInstalled.compareAndSet(false, true)
                    ) {
                        installSettingsSync(boundService)
                    }
                    // 模块停用：侧边栏按原厂逻辑走，完全不接管面板与目录。
                    // 底角开关不再参与：返回手势（含桌面支持）打开的面板同样要这份原生桥。
                    if (!configuration.snapshot.morePanelBridgeActive) return@intercept proceeded
                    // 只保留「更多」面板的原生桥。目录读取已经改成各进程自己直读侧边栏 APK，
                    // 不再需要向侧边栏进程要数据，也没有任何跨进程目录通道。
                    if (boundService != null && boundIntent?.action == ColorOsSidebarTarget.BIND_ACTION) {
                        if (endpoint == null) {
                            val peerUid = ColorOsSidebarTarget.supportedUid(boundService)
                            if (peerUid == Process.myUid()) {
                                // 「更多」面板的列表改写（面板过滤、最近去重）要读模块设置；
                                // 注入本进程同一份快照，改设置后广播会重读，不必重开面板。
                                io.github.hoerire.free.platform.coloros.FavoriteGroupInjector
                                    .bindSettings { configuration.snapshot }
                                endpoint = ColorOsAllAppsEndpoint(
                                    boundService, loader, configuration, { visualTarget }, ::log, auto,
                                )
                            } else {
                                log(
                                    Log.WARN,
                                    "ALL_APPS_TARGET_REJECT_uid" + (peerUid ?: -1) +
                                        "_me" + Process.myUid(),
                                    null,
                                )
                            }
                        }
                        endpoint?.takeIf { it.service === boundService }?.binder ?: proceeded
                    } else {
                        proceeded
                    }
                }
            hooks += module.hook(unbindMethod).setId("free.allapps.unbind")
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    val unbindIntent = hookCall.getArg(0) as? Intent
                    if (unbindIntent?.action == ColorOsSidebarTarget.BIND_ACTION) {
                        endpoint?.onUnbound(unbindIntent.identifier)
                    }
                    proceeded
                }
            hooks += module.hook(destroyMethod).setId("free.allapps.destroy")
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { hookCall ->
                    endpoint?.let { current ->
                        if (current.service === hookCall.thisObject) {
                            endpoint = null
                            current.dispose()
                        }
                    }
                    hookCall.proceed()
                }
            if (adapterMethod != null) {
                hooks += module.hook(adapterMethod).setId("free.allapps.adapter")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { hookCall ->
                        val proceeded = hookCall.proceed()
                        if (!configuration.snapshot.morePanelBridgeActive) return@intercept proceeded
                        endpoint?.onAdapterCreated(hookCall.thisObject, proceeded)
                        proceeded
                    }
            }
            // 观察者类是抽象类（不能 Proxy）时，改由框架契约方法转发数据变更。
            // notifyMethods 由 PanelAutoMap 从 RecyclerView.Adapter 超类链结构化收集（含 ItemChanged/Removed/Moved/Range*）。
            val notifySymbols = ArrayList<io.github.hoerire.free.apps.PanelSymbol>()
            panelMap?.adapter?.notifyMethods?.let { notifySymbols.addAll(it) }
            panelMap?.adapter?.notifyDataSetChanged?.let { if (it !in notifySymbols) notifySymbols.add(it) }
            panelMap?.adapter?.notifyItemRangeInserted?.let { if (it !in notifySymbols) notifySymbols.add(it) }
            notifySymbols.forEachIndexed { index, symbol ->
                val label = symbol.name.uppercase()
                val notifyMethod = resolvePanelMethod(loader, symbol)
                if (notifyMethod == null) {
                    log(Log.WARN, "ALL_APPS_NOTIFY_METHOD_MISSING_" + label + "_" + index, null)
                } else {
                    val handle =
                        runCatching {
                            module.hook(notifyMethod).setId("free.allapps.notify_" + label.lowercase() + "_" + index)
                                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { hookCall ->
                                    val proceeded = hookCall.proceed()
                                    if (!configuration.snapshot.morePanelBridgeActive) return@intercept proceeded
                                    endpoint?.onAdapterDataChanged(hookCall.thisObject)
                                    proceeded
                                }
                        }.onFailure { log(Log.WARN, "ALL_APPS_NOTIFY_HOOK_FAILED_" + label + "_" + index, it) }.getOrNull()
                    if (handle != null) hooks += handle
                }
            }
            if (stateMethod != null) {
                hooks += module.hook(stateMethod).setId("free.allapps.native_state")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { hookCall ->
                        val incoming = (hookCall.getArg(0) as? Enum<*>)?.name
                        // 原生全部应用面板显示态：模块会话进行中直接抑制状态切换，避免宿主原生窗口盖在模块窗口上。
                        if (configuration.snapshot.morePanelBridgeActive &&
                            endpoint?.shouldSuppressNativeState(incoming) == true
                        ) {
                            endpoint?.onNativeStateSuppressed(incoming)
                            return@intercept null
                        }
                        val proceeded = hookCall.proceed()
                        if (!configuration.snapshot.morePanelBridgeActive) return@intercept proceeded
                        endpoint?.onNativeSidebarState(incoming)
                        proceeded
                    }
            }
            log(Log.INFO, "ALL_APPS_BRIDGE_INSTALLED", null)
            // 能拿到应用 Context 时补注册设置同步通道（bind 回调里也会按需注册）。
            runCatching {
                val app = Class.forName("android.app.ActivityThread")
                    .getMethod("currentApplication")
                    .invoke(null) as? android.content.Context
                if (app != null) installSettingsSync(app)
            }.onFailure { log(Log.WARN, "SIDEBAR_SETTINGS_SYNC_INSTALL_FAILED", it) }
            // 识屏：把原生工具处理方法的启动改由 system_server 代发，缺这个工具条目的机型自动跳过。
            runCatching { installScreenIdentifyRedirect(loader, auto) }
                .onFailure { log(Log.WARN, "SCREEN_IDENTIFY_REDIRECT_FAILED", it) }
            // 「更多」面板里的工具（付款码、扫一扫这类）保持系统行为：原样交给系统 uid 代发，
            // 不由模块改成小窗。
            resolveVisualTarget(loader, applicationInfo)
        } catch (error: LinkageError) {
            hooks.forEach { it.unhook() }
            log(Log.WARN, "ALL_APPS_LINKAGE_FAILED", error)
        } catch (caught: ReflectiveOperationException) {
            hooks.forEach { it.unhook() }
            log(Log.WARN, "ALL_APPS_SIGNATURE_UNAVAILABLE", caught)
        } catch (caught: RuntimeException) {
            hooks.forEach { it.unhook() }
            log(Log.WARN, "ALL_APPS_HOOK_INSTALL_FAILED", caught)
        }
    }

    /**
     * 接收模块应用的设置变更广播。
     *
     * 侧边栏进程的设置来自 LSPosed 远程偏好，模块重装后那份存储会变空、进程会一直停在
     * 「总开关关闭」的旧快照上。这里收模块应用每次改设置都发的广播，载荷带整份快照，
     * 直接覆盖内存快照即可。
     */
    private fun installSettingsSync(context: android.content.Context) {
        val receiver =
            object : android.content.BroadcastReceiver() {
                override fun onReceive(receiverContext: android.content.Context?, intent: android.content.Intent?) {
                    if (intent?.action ==
                        io.github.hoerire.free.config.ModulePreferences.ACTION_PANEL_FOCUS
                    ) {
                        io.github.hoerire.free.platform.coloros.PanelFocusState.update(
                            intent.getStringExtra(
                                io.github.hoerire.free.config.ModulePreferences.EXTRA_PANEL_FOCUS_PACKAGE,
                            ),
                            intent.getIntExtra(
                                io.github.hoerire.free.config.ModulePreferences.EXTRA_PANEL_FOCUS_USER,
                                0,
                            ),
                        )
                        return
                    }
                    if (intent?.action !=
                        io.github.hoerire.free.config.ModulePreferences.ACTION_PINNED_TARGETS_CHANGED
                    ) return
                    val map = io.github.hoerire.free.config.SettingsBridge.readMap(intent.extras)
                    if (map == null) {
                        configuration.forceReload()
                        return
                    }
                    runCatching { io.github.hoerire.free.config.SettingsBridge.decode(map) }
                        .onSuccess { configuration.override(it) }
                        .onFailure { log(Log.WARN, "SIDEBAR_SETTINGS_DECODE_FAILED", it) }
                }
            }
        runCatching {
            context.registerReceiver(
                receiver,
                android.content.IntentFilter().apply {
                    addAction(io.github.hoerire.free.config.ModulePreferences.ACTION_PINNED_TARGETS_CHANGED)
                    addAction(io.github.hoerire.free.config.ModulePreferences.ACTION_PANEL_FOCUS)
                },
                android.content.Context.RECEIVER_EXPORTED,
            )
            log(Log.INFO, "SIDEBAR_SETTINGS_SYNC_REGISTERED", null)
        }.onFailure { log(Log.WARN, "SIDEBAR_SETTINGS_SYNC_FAILED", it) }
    }

    private fun resolveVisualTarget(loader: ClassLoader, info: ApplicationInfo) {
        if (!resolutionStarted.compareAndSet(false, true)) return
        val handler = Handler(Looper.getMainLooper())
        val settled = AtomicBoolean(false)
        val worker = Executors.newSingleThreadExecutor { task ->
            Thread(task, "Free-SidebarDex").apply { isDaemon = true }
        }
        val deadline = Runnable {
            if (settled.compareAndSet(false, true)) {
                worker.shutdownNow()
                log(Log.WARN, "SIDEBAR_DEX_RESOLUTION_TIMEOUT", null)
            }
        }
        handler.postDelayed(deadline, 10_000L)
        worker.execute {
            // 解析结果只通过主线程那次 post 落地：工作线程结束前不得抢 settled，
            // 否则 post 的回调还没跑，finally 先把状态占掉，visualTarget 就永远是 null。
            val resolved =
                try {
                    ColorOsSidebarVisualTarget.resolve(
                        loader, File(info.sourceDir), File(info.dataDir, "code_cache/free/sidebar-symbols"),
                    ) { code, exception -> log(if (exception == null) Log.INFO else Log.WARN, code, exception) }
                } catch (error: LinkageError) {
                    log(Log.WARN, "SIDEBAR_DEX_LINKAGE_FAILED", error)
                    null
                } catch (caught: IOException) {
                    log(Log.WARN, "SIDEBAR_DEX_IO_FAILED", caught)
                    null
                } catch (caught: ReflectiveOperationException) {
                    log(Log.WARN, "SIDEBAR_DEX_TARGET_UNAVAILABLE", caught)
                    null
                } catch (caught: RuntimeException) {
                    log(Log.WARN, "SIDEBAR_DEX_RESOLUTION_FAILED", caught)
                    null
                }
            handler.post {
                if (settled.compareAndSet(false, true)) {
                    handler.removeCallbacks(deadline)
                    if (resolved != null) {
                        visualTarget = resolved
                        log(Log.INFO, "SIDEBAR_DEX_TARGET_READY", null)
                    }
                }
            }
        }
        worker.shutdown()
    }

    private fun log(priority: Int, code: String, throwable: Throwable?) = ModuleLog.forward(priority, code, throwable)
}