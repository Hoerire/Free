package io.github.hoerire.free.hook

import android.app.Service
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.IBinder
import android.os.Process
import android.util.Log
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.hoerire.free.apps.SidebarAutoMap
import io.github.hoerire.free.apps.SidebarAutoMapResult
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.platform.coloros.ColorOsAllAppsContent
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
     * `BreenoScreenIdentifyTool.handle()` 直接对 `com.coloros.colordirectservice` 调
     * `startForegroundService`；侧边栏进程处于后台时这次启动被系统拒绝（ActivityManager:
     * "Background start not allowed"），表现为点了没反应。这里拦下它，改发一条广播，
     * 由 system_server（uid 1000，不受该限制）代发同一个 Intent。
     *
     * 取不到坐标时按 0 传：宿主只是用它定位识屏浮层，不影响能否拉起。
     */
    private fun installScreenIdentifyRedirect(loader: ClassLoader, auto: SidebarAutoMapResult?) {
        // 该机型没有这个工具条目时不需要接管。
        val toolClass =
            runCatching {
                loader.loadClass("com.oplus.smartsidebar.panelview.edgepanel.data.entrybeans.models.tools.BreenoScreenIdentifyTool")
            }.getOrNull() ?: return
        // 自动解析出的 handle 名优先，退回老名字 handle，再退回写死的 k。
        val handle =
            listOfNotNull(auto?.handle, "handle", "k").distinct()
                .asSequence()
                .mapNotNull { name -> runCatching { toolClass.getDeclaredMethod(name) }.getOrNull() }
                .firstOrNull() ?: return
        module
            .hook(handle)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.sidebar.breeno_identify")
            .intercept { hookCall ->
                // 没有任何入口能打开「更多」面板时，走侧边栏自己的启动逻辑，不接管。
                // 底角关闭但返回手势/桌面滑动还开着时，面板仍可能把识屏工具摆出来，必须接管。
                if (!configuration.snapshot.morePanelTriggerActive) return@intercept hookCall.proceed()
                val sent = runCatching {
                    val service = hookCall.thisObject
                    val context = readContext(service)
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

    /** 从工具实例上取 Context（AbsTool.mContext）。 */
    private fun readContext(instance: Any?): android.content.Context? {
        if (instance == null) return null
        var type: Class<*>? = instance.javaClass
        while (type != null) {
            val field = runCatching { type!!.getDeclaredField("mContext") }.getOrNull()
            if (field != null) {
                field.apply { isAccessible = true }
                return runCatching { field.get(instance) as? android.content.Context }.getOrNull()
            }
            type = type.superclass
        }
        return null
    }

    /**
     * 找面板状态回调：先按老签名 changeState(State) 找；名字换了就在单参、
     * 参数是 State 的方法里按已知名字挑。都找不到返回 null（由调用方跳过该 hook）。
     */
    private fun resolveStateMethod(
        panelType: Class<*>,
        stateType: Class<*>,
        auto: SidebarAutoMapResult?,
    ): java.lang.reflect.Method? {
        runCatching { panelType.getDeclaredMethod("changeState", stateType) }.getOrNull()?.let { return it }
        // 自动解析出的 panelState 候选优先于通用的 set/get 排除逻辑。
        for (name in auto?.panelStateCandidates.orEmpty()) {
            runCatching { panelType.getDeclaredMethod(name, stateType) }.getOrNull()?.let { return it }
            panelType.declaredMethods.firstOrNull { m ->
                m.name == name && m.parameterCount == 1 &&
                    (m.parameterTypes[0] == stateType || m.parameterTypes[0].name.endsWith("\$State"))
            }?.let { return it }
        }
        val candidates =
            panelType.declaredMethods.filter { m ->
                m.parameterCount == 1 &&
                    (m.parameterTypes[0] == stateType || m.parameterTypes[0].name.endsWith("\$State"))
            }
        val preferred = listOf("changeState", "setState", "updateState", "onStateChange", "applyState")
        for (name in preferred) {
            candidates.firstOrNull { it.name == name }?.let { return it }
        }
        // 17.13.0：整个方法名被混淆成单个大写字母（S(State)），排除 set*/get* 后取那个 void 回调。
        return candidates.firstOrNull { m ->
            m.returnType == Void.TYPE && !m.name.startsWith("set") && !m.name.startsWith("get")
        }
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
        // 侧边栏进程启动时解析一次 APK dex；解析失败返回 null，后续全部走原有兜底。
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
            val bindMethod = serviceType.getDeclaredMethod("onBind", Intent::class.java)
            val unbindMethod = serviceType.getDeclaredMethod("onUnbind", Intent::class.java)
            val destroyMethod = serviceType.getDeclaredMethod("onDestroy")
            require(bindMethod.returnType == IBinder::class.java) { "SIDEBAR_BIND_RETURN" }
            val allAppsType = loader.loadClass(ColorOsAllAppsContent.ALL_CLASS)
            val adapterMethod = allAppsType.getDeclaredMethod("getAllAppAdapter")
            require(adapterMethod.returnType.name == ColorOsAllAppsContent.ADAPTER_CLASS) { "SIDEBAR_ADAPTER_TYPE" }
            val panelType = loader.loadClass(ColorOsAllAppsContent.MAIN_CLASS)
            val stateType = loader.loadClass("${ColorOsAllAppsContent.MAIN_CLASS}\$State")
            // 新 ROM 可能把这个状态回调改名/改签名（ColorOS 17.0.2 就找不到 changeState(State)）。
            // 找不到就只跳过这一条 hook——其余（目录、更多面板、启动）照常装，不能整包放弃。
            val stateMethod = resolveStateMethod(panelType, stateType, auto)
            if (stateMethod == null) {
                log(
                    Log.WARN,
                    "ALL_APPS_STATE_SIGNATURE_UNAVAILABLE_" + panelMethodSummary(panelType),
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
                    // 底角开关不再参与：桌面滑动 / 返回手势打开的面板同样要这份原生桥。
                    if (!configuration.snapshot.morePanelBridgeActive) return@intercept proceeded
                    // 只保留「更多」面板的原生桥。目录读取已经改成各进程自己直读侧边栏 APK，
                    // 不再需要向侧边栏进程要数据，也没有任何跨进程通道。
                    if (boundService != null && boundIntent?.action == ColorOsSidebarTarget.BIND_ACTION) {
                        if (endpoint == null) {
                            val peerUid = ColorOsSidebarTarget.supportedUid(boundService)
                            if (peerUid == Process.myUid()) {
                                // 「更多」面板的列表改写（面板过滤、最近去重）要读模块设置；
                                // 注入本进程同一份快照，改设置后广播会重读，不必重开面板。
                                io.github.hoerire.free.platform.coloros.FavoriteGroupInjector
                                    .bindSettings { configuration.snapshot }
                                endpoint = ColorOsAllAppsEndpoint(
                                    boundService, loader, configuration, { visualTarget }, ::log,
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
            hooks += module.hook(adapterMethod).setId("free.allapps.adapter")
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    if (!configuration.snapshot.morePanelBridgeActive) return@intercept proceeded
                    endpoint?.onAdapterCreated(hookCall.thisObject, proceeded)
                    proceeded
                }
            if (stateMethod != null) {
                hooks += module.hook(stateMethod).setId("free.allapps.native_state")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { hookCall ->
                        val proceeded = hookCall.proceed()
                        if (!configuration.snapshot.morePanelBridgeActive) return@intercept proceeded
                        endpoint?.onNativeSidebarState((hookCall.getArg(0) as? Enum<*>)?.name)
                        proceeded
                    }
            }
            log(Log.INFO, "ALL_APPS_BRIDGE_INSTALLED", null)
            // 侧边栏进程就绪：通知 system_server 现在可以安全地读目录（事件驱动，不再轮询重试）。
            runCatching {
                val app = Class.forName("android.app.ActivityThread")
                    .getMethod("currentApplication")
                    .invoke(null) as? android.content.Context
                // 不能 setPackage(模块包名)：接收方注册在 system_server，定向到模块 App 会收不到。
                app?.sendBroadcast(
                    Intent(io.github.hoerire.free.config.ModulePreferences.ACTION_SIDEBAR_READY),
                )
                log(Log.INFO, "SIDEBAR_READY_BROADCAST_SENT", null)
                if (app != null) installSettingsSync(app)
            }.onFailure { log(Log.WARN, "SIDEBAR_READY_BROADCAST_FAILED", it) }
            // 识屏：把原生 handle() 的启动改由 system_server 代发，缺这个工具条目的机型自动跳过。
            runCatching { installScreenIdentifyRedirect(loader, auto) }
                .onFailure { log(Log.WARN, "SCREEN_IDENTIFY_REDIRECT_FAILED", it) }
            // 「更多」面板里的工具（付款码、扫一扫这类）保持系统行为：原样交给系统 uid 代发，
            // 不由模块改成小窗。不要在这里挂 `AppPlatformUtils.n(Intent, Bundle, UserHandle)`
            // 去并小窗参数：登记入口（PanelToolLaunchBridge.arm）已不在，hook 永远匹配不上。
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

    private companion object {
    }
}