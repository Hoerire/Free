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
