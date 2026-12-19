package io.github.hoerire.free.hook

import android.annotation.SuppressLint
import io.github.hoerire.free.log.ModuleLog
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.hoerire.free.platform.coloros.ColorOsFreeformCoordinator
import java.util.concurrent.atomic.AtomicBoolean
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.runtime.ModuleEnvironmentState
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.runtime.OemClasses
import android.content.Context
import android.content.Intent
import android.util.Log
import io.github.hoerire.free.platform.coloros.OplusZoomWindow
import io.github.hoerire.free.platform.coloros.ToolLaunchDispatcher
import io.github.hoerire.free.platform.coloros.ToolLaunchPolicy
import io.github.hoerire.free.platform.coloros.ToolLaunchRelay
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.provider.DocumentsContract
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.config.ModulePreferences
import java.io.File
import io.github.hoerire.free.runtime.FileUriLaunch

internal class SystemServerHookInstaller(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    private val bound = AtomicBoolean(false)
    private val settingsObserverStarted = AtomicBoolean(false)
    private val interAppTracker = io.github.hoerire.free.hook.launch.InterAppLaunchTracker()
    private val environment = ModuleEnvironmentState(configuration) { code, exception ->
        ModuleLog.warn(code, exception)
    }
    private val autoDock = AutoDockHook(module, configuration)
    private val floatKeepAlive = FloatKeepAliveHook(module, configuration)

    fun install(classLoader: ClassLoader) {
        installStep("SYSTEM_SETTINGS_OBSERVER_INSTALL_FAILED") {
            installSettingsObserver()
        }
        runCatching { MtPathLaunchRelay().install() }
            .onFailure { ModuleLog.warn("MT_PATH_RELAY_INSTALL_FAILED", it) }
        installWindowHooks(classLoader)

        // 场景提示·剪贴板：实际写剪贴板的进程才能读到内容（Android 10+ 焦点限制）。
        installStep("SYSTEM_CLIPBOARD_SUGGESTION_INSTALL_FAILED") {
            ClipboardSuggestionHook(
                module = module,
                enabled = {
                    val snapshot = configuration.snapshot
                    snapshot.suggestionsActive && snapshot.suggestionClipboard
                },
                logger = { priority, code, throwable -> ModuleLog.forward(priority, code, throwable) },
            ).install(classLoader)
        }
        // 常亮建议：屏幕进入半暗阶段时向 SystemUI 写入状态（气泡由其弹出）。
        // 工具区统一启动：厂商自启动管理只放行带工具启动 token 的 Intent（屏幕翻译仍按 action 放行）。
        installStep("SYSTEM_TOOL_STARTUP_GATE_INSTALL_FAILED") {
            ToolStartupGateHook(module) { priority, code, throwable ->
                ModuleLog.forward(priority, code, throwable)
            }.install(classLoader)
        }
        installStep("SYSTEM_PRE_SLEEP_DETECTION_INSTALL_FAILED") {
            PreSleepDetectionHook(
                module = module,
                configuration = configuration,
                logger = { priority, code, throwable -> ModuleLog.forward(priority, code, throwable) },
            ).install(classLoader)
        }
        // 分身通知的深链 Intent：在通知入库时捕获，供 SystemUI 点气泡时在目标用户里重建发送。
        // 只读字段 + 主线程写设置，不在钩子里跨进程（见 NotificationCloneCaptureHook 的类注释）。
        installStep("SYSTEM_NOTIFICATION_CLONE_CAPTURE_INSTALL_FAILED") {
            NotificationCloneCaptureHook(module, configuration).install(classLoader)
        }
        // 自动贴边：等切换转场真正结束后再收窗（finishTransition 钩子）。
        installStep("SYSTEM_AUTO_DOCK_INSTALL_FAILED") {
            autoDock.install(classLoader)
        }
        installStep("SYSTEM_FOREGROUND_OBSERVER_INSTALL_FAILED") {
            installForegroundObserver(classLoader)
        }
        installStep("SYSTEM_FREEFORM_READY_HOOK_INSTALL_FAILED") {
            installFreeformReadyHook(classLoader)
        }
    }

    /**
     * 小窗形态与输入手势相关的安装项。
     *
     * 单独成函数只用于控制 [install] 的行数，不改变安装顺序与执行线程。
     * 各项彼此没有依赖，每项单独经 [installStep] 隔离：一项在安装阶段抛出异常时只记录该项的失败码，
     * 其后的项照常安装。
     */
    private fun installWindowHooks(classLoader: ClassLoader) {
        installStep("SYSTEM_OUTSIDE_TAP_CLOSE_INSTALL_FAILED") {
            OutsideTapCloseHookInstaller(module, configuration, environment).install(classLoader)
        }
        // 长按静音的回收：任务被划掉/被杀/被系统清理时，恢复该应用的音量。
        installStep("SYSTEM_WINDOW_MUTE_INSTALL_FAILED") {
            WindowMuteHook(module).install(classLoader)
        }
        installStep("SYSTEM_FLOAT_KEEP_ALIVE_INSTALL_FAILED") {
            floatKeepAlive.install(classLoader)
        }
        // 小窗位置：横屏时只改系统算出来的落点，不动尺寸与动画。
        installStep("SYSTEM_LANDSCAPE_ZOOM_SIDE_INSTALL_FAILED") {
            LandscapeZoomSideHook(module, configuration).install(classLoader)
        }
        installStep("SYSTEM_HANDLE_SWIPE_UP_INSTALL_FAILED") {
            HandleSwipeUpHookInstaller(module, configuration, environment).install(classLoader)
        }
        // 横条沉浸（灵动小窗 → 横条沉浸）：只调系统自身的显隐入口，不建视图、不改布局参数。
        installStep("SYSTEM_EXTERNAL_HANDLE_INSTALL_FAILED") {
            ExternalHandleHookInstaller(module, configuration).install(classLoader)
        }
        installStep("SYSTEM_ACTIVITY_STARTER_ZOOM_INSTALL_FAILED") {
            io.github.hoerire.free.hook.launch.ActivityStarterZoomInjector(
                module,
                configuration,
                environment,
                interAppTracker,
            ).install(classLoader)
        }
        installStep("SYSTEM_FLEXIBLE_WINDOW_LIMIT_INSTALL_FAILED") {
            io.github.hoerire.free.hook.launch.FlexibleWindowLimitHook(
                module,
                configuration,
                environment,
            ).install(classLoader)
        }
        installStep("SYSTEM_FLOAT_HANDLE_LIMIT_INSTALL_FAILED") {
            io.github.hoerire.free.hook.launch.FloatHandleLimitHook(
                module,
                configuration,
                environment,
            ).install(classLoader)
        }
        installStep("SYSTEM_UAH_INPUT_SUPPRESSOR_INSTALL_FAILED") {
            UahInputSuppressor(module, configuration, environment).install(classLoader)
        }
        // 角区触摸由 SystemUI 的受信任 SPY 热区拦截，不走 updateInvalidRegion 挖角：
        // 挖角区在应用之间经常"漏"出手势，表现为穿透到下层应用。

        installStep("SYSTEM_CENTER_ZOOM_WINDOW_INSTALL_FAILED") {
            CenterZoomWindowHook(module, configuration).install(classLoader)
        }
        // 气泡窗口的方形命中区裁成可见圆形：否则气泡「附近」的点击会被窗口接收。
        runCatching { BubbleTouchRegionHook(module).install(classLoader) }
            .onFailure { ModuleLog.warn("SYSTEMUI_BUBBLE_TOUCH_REGION_FAILED", it) }
        // 左右拖动：小窗拖到左右边缘变全屏（放开系统本来就有的侧边缩放与最大化判定）。
        installStep("SYSTEM_EDGE_DRAG_FULL_SCREEN_INSTALL_FAILED") {
            EdgeDragFullScreenHook(module, configuration).install(classLoader)
        }
        // 贴边白条：只换贴边浮标收起态的外观，展开/点击仍走系统自己的图标列表逻辑。
        installStep("SYSTEM_FLOAT_HANDLE_WHITE_BAR_INSTALL_FAILED") {
            FloatHandleWhiteBarHook(module, configuration).install(classLoader)
        }
        // 内容拖拽：给名单里的应用补通用拖拽白名单（名单为空即关，只改「能不能拖」）。
        installStep("SYSTEM_DRAG_UNLOCK_INSTALL_FAILED") {
            DragUnlockHookInstaller(module, configuration, environment).install(classLoader)
        }
        // 系统 Home 手势的指针监听器不识别角区，也不受抢流影响，单独在其入口拦截角区按下。
        installStep("SYSTEM_GESTURE_SUPPRESSOR_INSTALL_FAILED") {
            SystemGestureSuppressor(module, configuration, environment).install(classLoader)
        }
    }

    /**
     * 就绪闸门：宿主执行完 `FlexibleTaskController.systemReady` 之后，回填自动贴边的控制器、启动小窗协调器
     * 并安装 [ToolLaunchSystemServerHook]。
     *
     * 回调里的前两项各自经 [installStep] 隔离：回调运行在 PROTECTIVE 模式下，异常被框架静默处理，
     * 模块日志里没有记录；不隔离时前一项抛出异常，后一项与 [ToolLaunchSystemServerHook] 都不会安装。
     */
    private fun installFreeformReadyHook(classLoader: ClassLoader) {
        try {
            // 厂商初始化入口只能通过反射查找；找不到则按系统原有启动流程继续。
            @SuppressLint("PrivateApi")
            val flexibleTaskClass = classLoader.loadClass(FLEXIBLE_TASK_CONTROLLER_CLASS)
            val readyMethod = flexibleTaskClass.getDeclaredMethod("systemReady", Boolean::class.javaPrimitiveType)
            module
                .hook(readyMethod)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.system.flexible_ready")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    val controller = hookCall.thisObject
                    if (controller != null && bound.compareAndSet(false, true)) {
                        installStep("SYSTEM_AUTO_DOCK_ATTACH_FAILED") {
                            autoDock.attach(controller)
                        }
                        installStep("SYSTEM_GESTURE_COORDINATOR_START_FAILED") {
                            ColorOsFreeformCoordinator(
                                windowController = controller,
                                loader = classLoader,
                                configuration = configuration,
                                environment = environment,
                                logger = { priority, code, throwable ->
                                    ModuleLog.forward(priority, code, throwable)
                                },
                            ).start()
                        }
                        // 统一抓取 system_server 内工具 handle() 发出的启动调用。
                        runCatching {
                            ToolLaunchSystemServerHook(module, configuration).install(classLoader)
                        }.onFailure {
                            ModuleLog.warn("TOOL_LAUNCH_SYS_HOOK_INSTALL_FAILED", it)
                        }
                    }
                    proceeded
                }
            io.github.hoerire.free.log.ModuleLog.info("SYSTEM_FREEFORM_READY_HOOK_INSTALLED")
        } catch (caught: ReflectiveOperationException) {
            ModuleLog.warn("SYSTEM_FREEFORM_TARGET_UNAVAILABLE", caught)
        } catch (caught: LinkageError) {
            ModuleLog.warn("SYSTEM_FREEFORM_TARGET_LINKAGE_FAILED", caught)
        }
    }


    /**
     * system_server 自己的设置广播接收器。
     *
     * 仅由 [ColorOsFreeformCoordinator] 注册、且需等 flexible_task_controller 就绪才创建时，
     * 本进程在其就绪前（以及该 hook 在部分系统上无法安装时）完全收不到推送，各开关只能依赖
     * 各自的兜底重读，而兜底重读得到的是旧值，等同于「修改后需重启系统框架才生效」。
     *
     * system_server 早期没有现成 Context，`ActivityThread.getSystemContext()` 须在
     * ActivityThread.systemMain 之后可用；因此此处轮询等待，取得后注册一次。
     * 首轮 30 秒内仍未就绪时不放弃：以指数退避持续重试，避免开机较慢时开关同步
     * 永久停留在启动快照。
     */
    private fun installSettingsObserver() {
        if (!settingsObserverStarted.compareAndSet(false, true)) return
        Thread {
            repeat(SETTINGS_RECEIVER_TRIES) { attempt ->
                if (tryInstallSettingsObserver()) return@Thread
                if (attempt == SETTINGS_RECEIVER_TRIES - 1) return@repeat
                runCatching { Thread.sleep(SETTINGS_RECEIVER_INTERVAL_MS) }
            }
            ModuleLog.warn("SYSTEM_SETTINGS_OBSERVER_FAILED", null)
            var backoffMs = SETTINGS_RECEIVER_RETRY_MIN_INTERVAL_MS
            while (true) {
                runCatching { Thread.sleep(backoffMs) }
                if (tryInstallSettingsObserver()) return@Thread
                backoffMs = (backoffMs * 2).coerceAtMost(SETTINGS_RECEIVER_RETRY_MAX_INTERVAL_MS)
            }
        }.apply { isDaemon = true }.start()
    }

    /** 尝试安装一次设置广播接收器，已注册返回 true。 */
    private fun tryInstallSettingsObserver(): Boolean {
        val context = OemReflection.systemContext() ?: return false
        // 统一入口：幂等 + 校验发送方 UID + 注册成功后补读一次磁盘。
        SettingsPushRegistrar.install(context, configuration, "SYSTEM")
        // 环境闸门（前台包名、锁屏、游戏模式）若等 flexible 控制器就绪才启动，
        // 其间 running=false、locked 恒真，所有小窗/手势场景即使开关开启也不生效。
        // 因此取得 Context 后即启动（ModuleEnvironmentState 自身幂等）。
        runCatching {
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                runCatching { environment.start(context) }
            }
        }
        return SettingsPushRegistrar.isRegistered
    }

    private fun installForegroundObserver(classLoader: ClassLoader) {
        try {
            val recordClass = classLoader.loadClass(OemClasses.ACTIVITY_RECORD)
            val managerClass = classLoader.loadClass(ACTIVITY_TASK_MANAGER_CLASS)
            val method =
                managerClass.getDeclaredMethod(
                    "setLastResumedActivityUncheckLocked",
                    recordClass,
                    String::class.java,
                )
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.system.foreground")
                .intercept { hookCall ->
                    runCatching {
                        val record = hookCall.getArg(0)
                        val component = OemReflection.readField(record, "mActivityComponent") as? android.content.ComponentName
                        val foregroundPackage =
                            (OemReflection.readField(record, "packageName") as? String) ?: component?.packageName
                        environment.updateForeground(foregroundPackage, component?.className)
                        // 自动贴边：名单里的应用回到后台（被桌面/最近任务/别的应用盖住）就收；
                        // 临时界面与上一个真实前台都不在此处判定：前者见 [AutoDockPolicy]，后者由 AutoDockHook 自行记录。
                        autoDock.onForeground(record, foregroundPackage)
                        // 名单应用不经贴边浮标回前台时，给保活守卫打开可见性放行窗，避免黑屏。
                        floatKeepAlive.onForeground(record, foregroundPackage)
                    }
                    hookCall.proceed()
                }
            io.github.hoerire.free.log.ModuleLog.info("SYSTEM_FOREGROUND_OBSERVER_INSTALLED")
        } catch (caught: ReflectiveOperationException) {
            ModuleLog.warn("SYSTEM_FOREGROUND_OBSERVER_UNAVAILABLE", caught)
        } catch (caught: LinkageError) {
            ModuleLog.warn("SYSTEM_FOREGROUND_OBSERVER_LINKAGE_FAILED", caught)
        }
    }


    private companion object {
        const val ACTIVITY_TASK_MANAGER_CLASS = "com.android.server.wm.ActivityTaskManagerService"

        /** 设置广播接收器：首轮快速轮询最多等待 30 秒，超时后转为指数退避持续重试。 */
        const val SETTINGS_RECEIVER_TRIES = 60
        const val SETTINGS_RECEIVER_INTERVAL_MS = 500L
        const val SETTINGS_RECEIVER_RETRY_MIN_INTERVAL_MS = 2_000L
        const val SETTINGS_RECEIVER_RETRY_MAX_INTERVAL_MS = 15_000L
        const val FLEXIBLE_TASK_CONTROLLER_CLASS = OemClasses.FLEXIBLE_TASK_CONTROLLER
    }
}

/**
 * system_server 内的统一工具启动抓取层。
 *
 * 模块面板 / 自绘兜底 / 底角菜单在 system_server 里以侧边栏的 packageContext 执行工具 handle()，
 * 工具最终都会走 ContextImpl 的 startForegroundService / startService / startActivity 或
 * 平台小窗入口。这里只抓包名为侧边栏的 Context（不碰 system_server 自己的启动），
 * 统一交给 [ToolLaunchDispatcher]；无法处理或模块关闭时 proceed 原厂路径。
 */
internal class ToolLaunchSystemServerHook(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    fun install(classLoader: ClassLoader) {
        val contextImpl =
            runCatching { classLoader.loadClass("android.app.ContextImpl") }
                .recoverCatching { Class.forName("android.app.ContextImpl") }
                .getOrNull()
        if (contextImpl == null) {
            ModuleLog.warn("TOOL_LAUNCH_SYS_CONTEXT_IMPL_UNAVAILABLE", null)
        } else {
            hookContext(contextImpl, "startForegroundService", ToolLaunchPolicy.Kind.FOREGROUND_SERVICE)
            hookContext(contextImpl, "startService", ToolLaunchPolicy.Kind.SERVICE)
            hookContext(contextImpl, "startActivity", ToolLaunchPolicy.Kind.ACTIVITY)
            hookContext(contextImpl, "startActivity", ToolLaunchPolicy.Kind.ACTIVITY, android.os.Bundle::class.java)
        }
        hookZoomManager(classLoader)
    }

    private fun hookContext(
        contextImpl: Class<*>,
        methodName: String,
        kind: ToolLaunchPolicy.Kind,
        vararg extraParams: Class<*>,
    ) {
        val params = arrayOf<Class<*>>(Intent::class.java) + extraParams
        val method =
            runCatching { contextImpl.getDeclaredMethod(methodName, *params) }.getOrNull() ?: run {
                ModuleLog.warn("TOOL_LAUNCH_SYS_METHOD_MISSING_" + methodName + "_" + params.size, null)
                return
            }
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.tool.launch.server." + methodName + "." + params.size)
            .intercept { hookCall ->
                if (!configuration.snapshot.morePanelBridgeActive ||
                    ToolLaunchDispatcher.isDispatching()
                ) {
                    return@intercept hookCall.proceed()
                }
                val context = hookCall.thisObject as? Context
                val intent = hookCall.getArg(0) as? Intent
                if (context == null ||
                    intent == null ||
                    !ToolLaunchPolicy.isToolContextPackage(context.packageName)
                ) {
                    return@intercept hookCall.proceed()
                }
                val facts = ToolLaunchRelay.facts(intent, kind)
                if (!ToolLaunchPolicy.shouldCapture(facts)) {
                    return@intercept hookCall.proceed()
                }
                val handled = runCatching {
                    ToolLaunchDispatcher.dispatch(kind, intent)
                }.getOrDefault(false)
                if (handled) {
                    null
                } else {
                    hookCall.proceed()
                }
            }
    }

    /**
     * 小窗入口（BreenoAssistant / 清理 / 便签）不走 Context：直接调平台
     * OplusZoomWindowManager.startZoomWindow(Intent, Bundle, userId, pkg)。
     * 为 Intent 附加同一个 token/来源补丁，避免其在 AMS 中被厂商自启动管理拦截；
     * 取不到类或方法时只是少一层保护，工具失败后仍会回退到 AppPlatformUtils 的统一通道。
     */
    private fun hookZoomManager(classLoader: ClassLoader) {
        val zoom =
            runCatching { classLoader.loadClass(ZOOM_MANAGER_CLASS) }
                .recoverCatching { Class.forName(ZOOM_MANAGER_CLASS) }
                .getOrNull() ?: return
        val method =
            zoom.declaredMethods.firstOrNull { m ->
                m.name == "startZoomWindow" &&
                    m.parameterCount == 4 &&
                    m.parameterTypes[0] == Intent::class.java
            } ?: return
        val intentIndex = method.parameterTypes.indexOfFirst { it == Intent::class.java }
        method.apply { isAccessible = true }
        runCatching {
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.tool.launch.server.zoom")
                .intercept { hookCall ->
                    if (configuration.snapshot.morePanelBridgeActive &&
                        !ToolLaunchDispatcher.isDispatching()
                    ) {
                        val intent = hookCall.getArg(intentIndex) as? Intent
                        if (intent != null) {
                            runCatching {
                                ToolLaunchDispatcher.stampIntent(ToolLaunchPolicy.Kind.ACTIVITY, intent)
                            }
                        }
                    }
                    hookCall.proceed()
                }
            ModuleLog.debug(ModuleLog.TAG) { "TOOL_LAUNCH_SYS_ZOOM_HOOKED" }
        }.onFailure {
            ModuleLog.warn("TOOL_LAUNCH_SYS_ZOOM_HOOK_FAILED", it)
        }
    }

    private companion object {
        const val ZOOM_MANAGER_CLASS = OplusZoomWindow.MANAGER_CLASS
    }
}

/**
 * ColorOS 自启动管理（`com.android.server.am.OplusAppStartupManager`）的统一工具放行。
 *
 * 系统在 AMS 中挂有一层自启动/后台启动拦截；原生侧边栏在厂商白名单内，故能启动工具，
 * 但模块面板由 system_server 代发或由 SystemUI 兜底代发时，调用方不在白名单内，
 * 多数服务/应用会被当作自启动拦截。
 *
 * 统一启动器在 Intent 中附带仅本次开机有效的随机 token（[ToolLaunchPolicy.EXTRA_TOKEN]）；
 * 此处仅对携带正确 token 的 Intent 返回放行，不清空全局策略，也不影响其它应用的启动。
 * 屏幕翻译另按 action 放行（SystemUI 的 TranslationRelay 会重建 Intent）。
 */
internal class ToolStartupGateHook(
    private val module: XposedModule,
    private val logger: (Int, String, Throwable?) -> Unit,
) {
    fun install(classLoader: ClassLoader) {
        val manager = runCatching { classLoader.loadClass(MANAGER_CLASS) }.getOrNull() ?: run {
            logger(Log.WARN, "TOOL_LAUNCH_GATE_CLASS_MISSING", null)
            return
        }
        var installed = 0
        var index = 0
        for (method in manager.declaredMethods) {
            val currentIndex = index++
            val verdict =
                when (method.name) {
                    "shouldPreventStartService",
                    "shouldPreventStartActivity",
                    -> false
                    "isAllowStartFromService",
                    "isAllowStartFromStartService",
                    "isAllowStartFromBindService",
                    -> true
                    else -> continue
                }
            val intentIndex = method.parameterTypes.indexOfFirst { it == Intent::class.java }
            if (intentIndex < 0) continue
            method.apply { isAccessible = true }
            runCatching {
                module
                    .hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.tool.launch.gate." + method.name + "." + method.parameterCount + "." + currentIndex)
                    .intercept { hookCall ->
                        val intent = hookCall.getArg(intentIndex) as? Intent
                        if (intent != null && allows(intent)) {
                            verbose("TOOL_LAUNCH_GATE_ALLOW_" + method.name)
                            verdict
                        } else {
                            hookCall.proceed()
                        }
                    }
                installed++
            }.onFailure { logger(Log.WARN, "TOOL_LAUNCH_GATE_HOOK_FAILED_" + method.name, it) }
        }
        if (installed > 0) {
            verbose("TOOL_LAUNCH_GATE_INSTALLED_" + installed)
        } else {
            logger(Log.WARN, "TOOL_LAUNCH_GATE_NONE", null)
        }
    }

    private fun allows(intent: Intent): Boolean {
        if (intent.action == TRANSLATION_ACTION) return true
        val token = intent.getStringExtra(ToolLaunchPolicy.EXTRA_TOKEN)
        return ToolLaunchPolicy.isTrustedToken(token, ToolLaunchDispatcher.currentToken())
    }

    private fun verbose(code: String) {
        if (io.github.hoerire.free.log.VerboseLog.enabled) logger(Log.DEBUG, code, null)
    }

    private companion object {
        const val MANAGER_CLASS = "com.android.server.am.OplusAppStartupManager"
        const val TRANSLATION_ACTION = ToolLaunchPolicy.ACTION_GLOBAL_TRANSLATION
    }
}

/**
 * system_server 侧代发 MT 路径跳转。
 *
 * SystemUI 直接发送 file:// Intent 会被 StrictMode 的 FileUriExposedException 拦截；
 * MT 仅在收到 file:// 时才跳转并高亮选中目标文件。system_server 进程不启用
 * 该应用级限制，由其代发可使 MT 定位并选中文件；失败时退回目录 tree URI。
 */
internal class MtPathLaunchRelay {
    private val handler = Handler(Looper.getMainLooper())

    fun install() {
        handler.post { register(0) }
    }

    private fun register(attempt: Int) {
        val context = OemReflection.systemContext()
        if (context == null) {
            if (attempt < MAX_REGISTER_ATTEMPTS) {
                handler.postDelayed({ register(attempt + 1) }, REGISTER_RETRY_MS)
            }
            return
        }
        val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(receiverContext: Context?, intent: Intent?) {
                    if (intent?.action != ModulePreferences.ACTION_MT_OPEN_PATH) return
                    if (!isTrustedSender(context, this)) {
                        ModuleLog.info(
                            "MT_PATH_RELAY_UNTRUSTED_uid" +
                                runCatching { sentFromUid }.getOrDefault(Int.MIN_VALUE),
                        )
                        return
                    }
                    val packageName =
                        intent.getStringExtra(ModulePreferences.EXTRA_MT_PACKAGE)
                            ?.takeIf { it.isNotBlank() } ?: return
                    val path =
                        intent.getStringExtra(ModulePreferences.EXTRA_MT_FILE_PATH)
                            ?.takeIf { it.isNotBlank() } ?: return
                    handler.post { launch(context, packageName, path) }
                }
            }
        try {
            context.registerReceiver(
                receiver,
                IntentFilter(ModulePreferences.ACTION_MT_OPEN_PATH),
                Context.RECEIVER_EXPORTED,
            )
            ModuleLog.info("MT_PATH_RELAY_READY")
        } catch (error: Throwable) {
            ModuleLog.warn("MT_PATH_RELAY_REGISTER_FAILED", error)
        }
    }

    private fun isTrustedSender(context: Context, receiver: BroadcastReceiver): Boolean {
        val uid = runCatching { receiver.sentFromUid }.getOrNull() ?: return false
        if (uid == Process.SYSTEM_UID) return true
        val packages =
            runCatching { context.packageManager.getPackagesForUid(uid) }.getOrNull()
                ?: return false
        return packages.any { it == KnownPackages.SYSTEM_UI || it == KnownPackages.MODULE }
    }

    private fun launch(context: Context, packageName: String, path: String) {
        val file = File(path)
        val fileIntent =
            Intent(Intent.ACTION_VIEW).apply {
                setClassName(packageName, MT_MAIN_ACTIVITY)
                setData(Uri.fromFile(file))
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        if (tryStartFileUri(context, fileIntent, "file " + path)) return

        val directory = file.parentFile ?: file
        val directoryIntent =
            Intent(Intent.ACTION_VIEW).apply {
                setClassName(packageName, MT_MAIN_ACTIVITY)
                setData(directoryTreeUri(directory))
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        if (tryStart(context, directoryIntent, "dir " + directory.absolutePath)) return

        try {
            val launch = context.packageManager.getLaunchIntentForPackage(packageName) ?: return
            context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (error: Throwable) {
            ModuleLog.warn("MT_PATH_RELAY_MAIN_FAILED", error)
        }
    }

    /** system_server 自身 startActivity(file://) 同样会被 StrictMode 拦截，交由 [FileUriLaunch] 绕开。 */
    private fun tryStartFileUri(context: Context, intent: Intent, label: String): Boolean =
        try {
            FileUriLaunch.start(context, intent)
            ModuleLog.info("MT_PATH_RELAY_OK_" + label)
            true
        } catch (error: Throwable) {
            ModuleLog.warn("MT_PATH_RELAY_FAILED_" + label, error)
            false
        }

    private fun tryStart(context: Context, intent: Intent, label: String): Boolean =
        try {
            context.startActivity(intent)
            ModuleLog.info("MT_PATH_RELAY_OK_" + label)
            true
        } catch (error: Throwable) {
            ModuleLog.warn("MT_PATH_RELAY_FAILED_" + label, error)
            false
        }

    private fun directoryTreeUri(directory: File): Uri {
        val root = runCatching { Environment.getExternalStorageDirectory() }.getOrNull()
        if (root != null) {
            val relative = runCatching { directory.relativeTo(root) }.getOrNull()
            if (relative != null && !relative.path.startsWith("..")) {
                val path = relative.invariantSeparatorsPath.ifEmpty { "." }
                return DocumentsContract.buildTreeDocumentUri(
                    EXTERNAL_STORAGE_AUTHORITY,
                    "primary:" + path,
                )
            }
        }
        return Uri.fromFile(directory)
    }

    private companion object {
        const val MT_MAIN_ACTIVITY = "bin.mt.plus.Main"
        const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"
        const val REGISTER_RETRY_MS = 200L
        const val MAX_REGISTER_ATTEMPTS = 100
    }
}
