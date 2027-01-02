package io.github.hoerire.free.hook.system

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import io.github.hoerire.free.log.ModuleLog
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.hoerire.free.platform.coloros.sidebar.ColorOsSystemUiApplicationTarget
import io.github.hoerire.free.platform.coloros.core.RomFlavor
import java.util.concurrent.atomic.AtomicBoolean
import io.github.hoerire.free.runtime.ProcessConfiguration
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import io.github.hoerire.free.config.ScopeRestartProtocol
import io.github.hoerire.free.platform.coloros.launcher.LauncherRestartSupport
import android.app.BroadcastOptions
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.graphics.Bitmap
import io.github.hoerire.free.logic.settings.ScopeRestartPolicy
import io.github.hoerire.free.hook.input.PredictiveBackSwipeHook
import io.github.hoerire.free.hook.icon.KeyguardStatusBarHider
import io.github.hoerire.free.hook.icon.LockIconHider
import io.github.hoerire.free.hook.notification.NotifBundleHook
import io.github.hoerire.free.hook.notification.FullScreenNotificationHook
import io.github.hoerire.free.hook.icon.NotificationIconMonoHook
import io.github.hoerire.free.hook.icon.StatusIconHider
import io.github.hoerire.free.hook.icon.NetSpeedRefreshHook
import io.github.hoerire.free.hook.icon.StatusIconVisibility
import io.github.hoerire.free.platform.coloros.freeform.ColorOsFreeformCoordinator
import io.github.hoerire.free.runtime.ModuleEnvironmentState
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.runtime.OemClasses
import android.util.Log
import io.github.hoerire.free.platform.coloros.core.OplusZoomWindow
import io.github.hoerire.free.platform.coloros.sidebar.ToolLaunchDispatcher
import io.github.hoerire.free.platform.coloros.sidebar.ToolLaunchPolicy
import io.github.hoerire.free.platform.coloros.sidebar.ToolLaunchRelay
import android.os.Environment
import android.provider.DocumentsContract
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.config.ModulePreferences
import java.io.File
import io.github.hoerire.free.runtime.FileUriLaunch
import io.github.hoerire.free.hook.float.GestureBarDockHook
import io.github.hoerire.free.hook.float.EdgeDragFullScreenHook
import io.github.hoerire.free.hook.float.ExternalHandleHookInstaller
import io.github.hoerire.free.hook.float.HandleSwipeUpHookInstaller
import io.github.hoerire.free.hook.float.FloatHandleWhiteBarHook
import io.github.hoerire.free.hook.float.FloatHandleCenterHook
import io.github.hoerire.free.hook.float.FloatKeepAliveHook
import io.github.hoerire.free.hook.float.FloatPanelHook
import io.github.hoerire.free.hook.float.PendingDock
import io.github.hoerire.free.platform.coloros.floatpanel.FloatPanelCoordinator
import io.github.hoerire.free.platform.coloros.floatpanel.FloatPanelRuntime
import io.github.hoerire.free.hook.input.UahInputSuppressor
import io.github.hoerire.free.hook.input.DragUnlockHookInstaller
import io.github.hoerire.free.hook.notification.NotificationCloneCaptureHook
import io.github.hoerire.free.hook.outside.OutsideTapCloseHookInstaller
import android.content.ClipData
import android.content.ClipDescription
import io.github.hoerire.free.bubble.suggestion.ClipboardClassifier
import android.provider.Settings
import io.github.hoerire.free.platform.coloros.freeform.WindowMuteEvents
import java.util.concurrent.ConcurrentHashMap
import android.content.res.Resources
import android.hardware.display.DisplayManager
import android.util.DisplayMetrics
import android.view.Display
import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewConfiguration
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.gesture.AdaptiveCornerGestureConfig
import io.github.hoerire.free.gesture.CornerGestureConfig
import io.github.hoerire.free.gesture.CornerGestureEngine
import io.github.hoerire.free.gesture.CornerSide
import io.github.hoerire.free.gesture.CornerTriggerRegion
import io.github.hoerire.free.gesture.GestureAction
import io.github.hoerire.free.gesture.GesturePhase
import android.graphics.Rect
import io.github.hoerire.free.log.VerboseLog
import java.util.concurrent.atomic.AtomicInteger
import io.github.hoerire.free.config.LandscapeZoomSide
import android.graphics.Path
import android.graphics.Region
import android.view.WindowManager
import io.github.hoerire.free.bubble.surface.BubbleGeometry
import android.content.pm.PackageManager
import io.github.hoerire.free.config.SettingsBridge
import android.content.pm.ApplicationInfo
import android.view.View
import io.github.hoerire.free.platform.coloros.launcher.ColorOsLauncherInputTarget
import io.github.hoerire.free.platform.coloros.launcher.RecentsFilterQuery
import io.github.hoerire.free.platform.coloros.launcher.RecentsCardReader
import io.github.hoerire.free.logic.window.RecentsCardRules
import io.github.hoerire.free.platform.coloros.core.ColorOsPlatform
import java.io.IOException
import java.lang.reflect.Field
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.Executors
import android.app.Service
import android.os.IBinder
import io.github.hoerire.free.apps.automap.PanelSymbol
import io.github.hoerire.free.apps.automap.SidebarAutoMap
import io.github.hoerire.free.apps.automap.SidebarAutoMapResult
import io.github.hoerire.free.apps.automap.panelClassName
import io.github.hoerire.free.platform.coloros.allapps.ColorOsAllAppsEndpoint
import io.github.hoerire.free.platform.coloros.sidebar.ColorOsSidebarTarget
import io.github.hoerire.free.platform.coloros.sidebar.ColorOsSidebarVisualTarget
import android.database.ContentObserver
import android.provider.MediaStore
import io.github.hoerire.free.bubble.suggestion.FileSaveThumbnailDecoder
import io.github.hoerire.free.bubble.suggestion.FileSaveWatcher
import io.github.hoerire.free.logic.bubble.ImmediateSuggestionFileSaveThumbnail
import java.util.Locale
import android.graphics.Canvas
import java.lang.ref.WeakReference

@SuppressLint("PrivateApi")
internal class SystemUiHookInstaller(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    private val bound = AtomicBoolean(false)
    private val restartBound = AtomicBoolean(false)
    private val retryRunning = AtomicBoolean(false)
    private val handler = Handler(Looper.getMainLooper())

    fun install(classLoader: ClassLoader) {
        // SystemUI 主进程不走 ScopeRestartInstaller：若以下主路径目标解析失败或注册抛异常，
        // 设置推送与自重启会整进程缺失；先挂 Application 创建前的兜底入口，保证取得 Context。
        installStep("SYSTEMUI_FALLBACK_ENTRY_INSTALL_FAILED") {
            installFallbackEntry(classLoader)
        }
        // 不在 onNotificationClicked / onStartFloatWindow 上接管通知点击。
        //
        // 这两个入口在 ColorOS 17 上回调不稳定：改写后一旦小窗通道返回空值，原始点击即被丢弃，
        // 常驻通知与自动分组通知会表现为点击无响应。
        // 窗口形态改由 NotifBundleHook 组装启动参数，通知中心与通知横幅各自只受自己的开关约束。
        try {
            val applicationTarget =
                ColorOsSystemUiApplicationTarget.resolve { className ->
                    classLoader.loadClass(className)
                } ?: throw NoSuchMethodException("SystemUI application onCreate")
            val onCreateMethod = applicationTarget.onCreate
            // 隐藏图标：必须早于 SystemUIApplication.onCreate 安装。
            // ColorOS 的下拉进度对象（OplusPanelAnimationExImpl$PanelExpandedFraction 等）
            // 在启动阶段构造；安装过晚会收不到通知中心的下拉比例（日志显示：控制中心正常、通知中心不恢复）。
            runCatching {
                val hider = StatusIconHider(module, configuration)
                hider.install(classLoader)
                // 绘制层（方案 B）：视图 GONE 无法隐藏无缝镜像，必须在 drawChild / 镜像帧绘制时隐藏。
                // 与 hider 同阶段安装，保证早期创建的容器也走新绘制路径。
                StatusIconVisibility(module, hider).install(classLoader)
            }.onFailure {
                ModuleLog.warn("SYSTEMUI_HIDE_ICONS_INSTALL_FAILED", it)
            }
            module
                .hook(onCreateMethod)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.systemui.corner_spy_owner")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    val host = hookCall.thisObject as? Context
                    if (host != null && bound.compareAndSet(false, true)) {
                        // 通知点击小窗：改写 Bundle（含剥离 remote 转场），使窗口不被横幅遮挡。
                        // PROTECTIVE 模式会静默异常，故在此就地捕获；
                        // 否则后续气泡、设置推送、导航条等装配均不执行。
                        runCatching {
                            NotifBundleHook(module, configuration, host).install(classLoader)
                        }.onFailure {
                            ModuleLog.warn("SYSTEMUI_NOTIF_BUNDLE_INSTALL_FAILED", it)
                        }
                        // 全屏通知：解锁时拦截第三方应用的全屏拉起，锁屏保持原样；只拦拉起、不改通知。
                        runCatching {
                            FullScreenNotificationHook(module, configuration, host)
                                .install(classLoader)
                        }.onFailure {
                            ModuleLog.warn("SYSTEMUI_FULLSCREEN_HOOK_FAILED", it)
                        }
                        // 气泡通知：独立子系统，任何失败都不影响 SystemUI 自身启动。
                        runCatching {
                            io.github.hoerire.free.bubble.coordinator.BubbleCoordinator(
                                module,
                                host,
                                configuration,
                            ).start(classLoader)
                        }.onFailure {
                            ModuleLog.warn("SYSTEMUI_BUBBLE_INSTALL_FAILED", it)
                        }
                        // 流体云通知：作为同一条通知管线的第二个消费者，把普通通知喂给厂商原生胶囊；
                        // 任何失败（插件合同不匹配、宿主类缺失）都只记录，不影响其它装配。
                        installStep("SYSTEM_FLUID_CLOUD_INSTALL_FAILED") {
                            io.github.hoerire.free.hook.fluidcloud.FluidCloudHookInstaller(
                                module,
                                configuration,
                            ).install(classLoader)
                        }
                        // 设置推送注册同样是裸调用：失败只降级为「开关改了要重启」，不能中断后续装配。
                        installSettingsPush(host)
                        // 工具启动兜底中继：system_server 主路径失败时由 SystemUI 代发（持有全部 OEM safe 权限）。
                        runCatching {
                            io.github.hoerire.free.platform.coloros.sidebar.ToolLaunchSystemUiRelay(host).start()
                        }.onFailure {
                            ModuleLog.warn("SYSTEMUI_TOOL_LAUNCH_RELAY_INSTALL_FAILED", it)
                        }
                        // 作用域自重启：只接受模块应用 UID 的显式广播，结束当前 SystemUI 进程，
                        // 由系统自动重新拉起（persistent 进程）；不涉及 system_server/root。
                        installScopeRestart(host)
                        // 任一通道未装好即按 60 × 500ms 重试，避免一次性失败锁死到进程重启。
                        if (!isChannelReady()) startRetry(host)
                        // 全面屏手势指示条：与「沉浸」共用一个开关，空闲时不绘制、触摸时出现。
                        // 只跳过绘制，不改可见性、不改布局参数。
                        runCatching {
                            NavigationHandleImmersiveHook(module, configuration)
                                .install(classLoader)
                        }.onFailure {
                            ModuleLog.warn("SYSTEMUI_NAV_HANDLE_IMMERSIVE_FAILED", it)
                        }
                        // 返回手势·侧滑：边缘内滑后按方向执行动作。
                        // 仅在 ColorOS 17+ 接线（侧滑手势与本地小窗切换均自该版本提供）。
                        if (RomFlavor.isColorOs17OrNewer) {
                            runCatching {
                                PredictiveBackSwipeHook(module, configuration, host)
                                    .install(classLoader)
                            }.onFailure {
                                ModuleLog.warn("SYSTEMUI_PREDICTIVE_BACK_INSTALL_FAILED", it)
                            }
                            // 网速刷新：自己每秒采样、接管 getSpeedText 的返回值。
                            // 只改数值与刷新频率，不创建图标；找不到类/方法只打诊断码。
                            runCatching {
                                NetSpeedRefreshHook(module, configuration)
                                    .install(classLoader)
                            }.onFailure {
                                ModuleLog.warn("SYSTEMUI_NET_SPEED_INSTALL_FAILED", it)
                            }
                            // 通知图标单色：只 hook StatusBarIconView.setDecorColor，
                            // 复用系统算好的通知图标 tint，不自己判壁纸亮度。
                            runCatching {
                                NotificationIconMonoHook(module, configuration)
                                    .install(classLoader)
                            }.onFailure {
                                ModuleLog.warn("SYSTEMUI_MONO_ICON_INSTALL_FAILED", it)
                            }
                            // 锁定标识：锁屏页面顶部的锁标识，上锁/解锁两种状态都不显示。
                            runCatching {
                                LockIconHider(module, configuration).install(classLoader)
                            }.onFailure {
                                ModuleLog.warn("SYSTEMUI_LOCK_ICON_INSTALL_FAILED", it)
                            }
                            // 隐藏状态：锁屏页隐藏整条状态栏。
                            runCatching {
                                KeyguardStatusBarHider(module, configuration).install(classLoader)
                            }.onFailure {
                                ModuleLog.warn("SYSTEMUI_KGSB_INSTALL_FAILED", it)
                            }
                            // 不要在此 hook SideGestureDetector 的竖向取消分支。
                            // 当前手势路径的诊断未命中该分支；
                            // 跳过其 cancelGesture 会连带跳过 injectAllEvent()，
                            // 后者是应用侧接收被扣事件的放行点，将导致小窗内无法滚动。
                        } else {
                            // 单色图标、网速刷新、锁屏隐藏等 SystemUI 增强只在 ColorOS 17+ 接线；
                            // 单色图标单独留诊断码，便于确认 15/16 是版本门禁跳过而非安装失败。
                            ModuleLog.info("NOTIFICATION_ICON_MONO_SKIPPED_UNSUPPORTED_ROM")
                        }
                        // 角区抢流已由 system_server 内建 monitor 承担；SystemUI 侧旧通道在 ColorOS 17 收不到事件，
                        // 在低版本会引起 SystemUI 崩溃循环，两个版本都不再启动，避免第二条 monitor 抢流后让角区会话收不到 MOVE。
                        ModuleLog.info(
                            "SYSTEMUI_CORNER_SPY_SKIPPED_SYSTEM_MONITOR_" +
                                android.os.Build.VERSION.SDK_INT,
                        )
                    }
                    proceeded
                }
            io.github.hoerire.free.log.ModuleLog.info("SYSTEMUI_HOOK_INSTALLED")
        } catch (caught: ReflectiveOperationException) {
            ModuleLog.warn("SYSTEMUI_APPLICATION_TARGET_UNAVAILABLE", caught)
        } catch (caught: LinkageError) {
            ModuleLog.warn("SYSTEMUI_APPLICATION_TARGET_LINKAGE_FAILED", caught)
        }
    }

    /**
     * 接收设置变更广播并重读磁盘配置。
     *
     * SystemUI 不在服务端实时推送范围内时，本进程开关会停留在开机时的取值，
     * 表现为「通知横幅」修改后需重启才生效。此处只做重读，不校验发起者：
     * 伪造广播最多触发一次读盘，不影响任何判定。
     */
    private fun installSettingsObserver(context: Context) {
        // 统一入口：幂等 + 校验发送方 UID + 注册成功后再补读一次磁盘。
        SettingsPushRegistrar.install(context, configuration, "SYSTEMUI")
    }

    /**
     * 兜底入口：挂 Instrumentation.callApplicationOnCreate，早于 SystemUIApplication.onCreate
     * 取得 Application Context，主路径目标解析失败时仍能补齐设置推送与自重启。
     * 两项安装均自带幂等/占位判定，主路径成功时不会重复注册。
     */
    private fun installFallbackEntry(classLoader: ClassLoader) {
        try {
            val instrumentation = classLoader.loadClass("android.app.Instrumentation")
            val method =
                instrumentation.getDeclaredMethod(
                    "callApplicationOnCreate",
                    android.app.Application::class.java,
                )
            method.isAccessible = true
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.systemui.channel_fallback_owner")
                .intercept { hookCall ->
                    val application = hookCall.getArg(0) as? Context
                    if (application != null) {
                        val host = application.applicationContext ?: application
                        installSettingsPush(host)
                        installScopeRestart(host)
                        if (!isChannelReady()) startRetry(host)
                    }
                    hookCall.proceed()
                }
            ModuleLog.info("SYSTEMUI_FALLBACK_ENTRY_INSTALLED")
        } catch (caught: ReflectiveOperationException) {
            ModuleLog.warn("SYSTEMUI_FALLBACK_ENTRY_UNAVAILABLE", caught)
        } catch (caught: LinkageError) {
            ModuleLog.warn("SYSTEMUI_FALLBACK_ENTRY_LINKAGE_FAILED", caught)
        }
    }

    /** 设置推送与自重启均已装好才算通道就绪；任一缺失都需要重试。 */
    private fun isChannelReady(): Boolean =
        restartBound.get() && SettingsPushRegistrar.isRegistered

    private fun installSettingsPush(host: Context) {
        if (SettingsPushRegistrar.isRegistered) return
        runCatching {
            installSettingsObserver(host)
        }.onFailure {
            ModuleLog.warn("SYSTEMUI_SETTINGS_OBSERVER_FAILED", it)
        }
    }

    /** 安装成功才置位；失败回退标记，保留重试机会，同时避免与主路径重复注册。 */
    private fun installScopeRestart(host: Context) {
        if (!restartBound.compareAndSet(false, true)) return
        runCatching {
            ScopeRestartHook(host) { configuration.snapshot.enabled }.install()
        }.onFailure {
            restartBound.set(false)
            ModuleLog.warn("SCOPE_RESTART_HOOK_FAILED", it)
        }
    }

    private fun startRetry(host: Context) {
        if (!retryRunning.compareAndSet(false, true)) return
        retry(host, 0)
    }

    /** 与 ScopeRestartInstaller 同节奏：60 × 500ms，通道就绪即停。 */
    private fun retry(host: Context, attempt: Int) {
        if (isChannelReady()) {
            retryRunning.set(false)
            return
        }
        if (attempt >= RETRY_TRIES) {
            retryRunning.set(false)
            ModuleLog.warn("SYSTEMUI_CHANNEL_RETRY_EXHAUSTED", null)
            return
        }
        handler.postDelayed(
            {
                installSettingsPush(host)
                installScopeRestart(host)
                retry(host, attempt + 1)
            },
            RETRY_INTERVAL_MS,
        )
    }

    private companion object {
        const val RETRY_TRIES = 60
        const val RETRY_INTERVAL_MS = 500L
    }
}

/**
 * SystemUI 辅助进程的兜底重启桥。
 *
 * 模块更新后，SystemUI / 桌面主进程可能仍运行旧版模块（无 ScopeRestartHook）。
 * 模块应用启动 SystemUI 导出的辅助 Activity（运行在 SystemUI 独立子进程）会拉起新进程，
 * LSPosed 在其中加载当前安装的新版模块；本 hook 在 onCreate 识别模块应用发来的辅助 Intent：
 * - SystemUI 模式：以同 UID 向 SystemUI 自带的 SysuiRestartReceiver 发广播，结束 SystemUI 主进程；
 * - 桌面模式：以同 UID 的 MANAGE_ACTIVITY_TASKS 权限调用 ActivityManager.stopPackageForUser
 *   直接停止桌面进程，由系统/SystemUI 绑定自动拉起新桌面进程并注入新版模块。
 * 仅接受模块应用（Activity.getLaunchedFromPackage）触发；不涉及系统框架（system_server）。
 */
internal class SystemUiAuxProcessHook(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var exitDueUptime = 0L
    private val exitRunnable = Runnable { Process.killProcess(Process.myPid()) }

    fun install(classLoader: ClassLoader) {
        try {
            val activityClass = classLoader.loadClass("android.app.Activity")
            val onCreate = activityClass.getDeclaredMethod("onCreate", Bundle::class.java)
            onCreate.isAccessible = true
            module
                .hook(onCreate)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.systemui.aux_restart_bridge")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    val activity = hookCall.thisObject as? Activity
                    val intent = activity?.intent
                    if (activity != null && intent != null) {
                        handleIntent(activity, intent)
                    }
                    proceeded
                }
            ModuleLog.info("SYSTEMUI_AUX_RESTART_HOOK_INSTALLED")
        } catch (caught: ReflectiveOperationException) {
            ModuleLog.warn("SYSTEMUI_AUX_RESTART_HOOK_UNAVAILABLE", caught)
        } catch (caught: LinkageError) {
            ModuleLog.warn("SYSTEMUI_AUX_RESTART_HOOK_LINKAGE_FAILED", caught)
        }
    }

    private fun handleIntent(activity: Activity, intent: Intent) {
        val targetPackage = intent.getStringExtra(ScopeRestartProtocol.EXTRA_HELPER_TARGET_PACKAGE)
        val systemUiRequested =
            intent.getBooleanExtra(ScopeRestartProtocol.EXTRA_SYSTEM_UI_HELPER, false)
        if (targetPackage.isNullOrBlank() && !systemUiRequested) return
        val launchedFrom = runCatching { activity.launchedFromPackage }.getOrNull()
        if (launchedFrom != ScopeRestartProtocol.MODULE_PACKAGE) {
            ModuleLog.warn("SYSTEMUI_AUX_HELPER_REJECTED_SENDER_" + launchedFrom, null)
            return
        }
        ModuleLog.info(
            "SYSTEMUI_AUX_HELPER_TARGET_" +
                (targetPackage?.takeIf { it.isNotBlank() }
                    ?: ScopeRestartProtocol.SYSTEM_UI_PACKAGE),
        )
        if (!configuration.snapshot.enabled) {
            ModuleLog.info("SYSTEMUI_RESTART_HELPER_REFUSED_DISABLED")
            runCatching { activity.finish() }
            return
        }
        if (!targetPackage.isNullOrBlank()) {
            val restarted = restartLauncher(activity, targetPackage)
            // 无论成功与否均结束辅助 Activity，避免辅助页面暴露给用户。
            runCatching { activity.finish() }
            scheduleExit(if (restarted) LAUNCHER_HELPER_EXIT_MS else HELPER_FAIL_EXIT_MS)
            return
        }
        val restarted = restartSystemUi(activity)
        runCatching { activity.finish() }
        scheduleExit(if (restarted) SYSTEMUI_HELPER_EXIT_MS else HELPER_FAIL_EXIT_MS)
    }

    private fun restartSystemUi(activity: Activity): Boolean =
        runCatching {
            val restart =
                Intent(ScopeRestartProtocol.ACTION_SYSTEM_UI_RESTART)
                    .setComponent(
                        ComponentName(
                            ScopeRestartProtocol.SYSTEM_UI_PACKAGE,
                            ScopeRestartProtocol.SYSTEM_UI_RESTART_RECEIVER,
                        ),
                    )
                    .setData(Uri.parse(ScopeRestartProtocol.SYSTEM_UI_RESTART_DATA))
                    .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            activity.sendBroadcast(restart)
            ModuleLog.info("SYSTEMUI_RESTART_HELPER_SENT")
            true
        }.getOrElse {
            ModuleLog.warn("SYSTEMUI_RESTART_HELPER_FAILED", it)
            false
        }

    private fun restartLauncher(activity: Activity, targetPackage: String): Boolean {
        if (!LauncherRestartSupport.isHomePackage(activity, targetPackage)) {
            ModuleLog.warn("LAUNCHER_RESTART_HELPER_NOT_HOME_" + targetPackage, null)
            return false
        }
        return LauncherRestartSupport.stopPackage(activity, targetPackage)
            .onSuccess { ModuleLog.info("LAUNCHER_RESTART_HELPER_KILL_REQUESTED") }
            .onFailure { ModuleLog.warn("LAUNCHER_RESTART_HELPER_KILL_FAILED", it) }
            .isSuccess
    }

    /** 延长辅助进程存活时间（不缩短已有计划），等日志镜像刷出后再退出。 */
    private fun scheduleExit(delayMs: Long) {
        val due = SystemClock.uptimeMillis() + delayMs
        if (exitDueUptime != 0L && due <= exitDueUptime) return
        exitDueUptime = due
        mainHandler.removeCallbacks(exitRunnable)
        mainHandler.postDelayed(exitRunnable, delayMs)
    }

    private companion object {
        const val SYSTEMUI_HELPER_EXIT_MS = 800L
        const val HELPER_FAIL_EXIT_MS = 300L
        const val LAUNCHER_HELPER_EXIT_MS = 1_800L
    }
}

/**
 * 各作用域进程通用的自重启接收器（无 root，不涉及 system_server）。
 *
 * 安装后只接受模块应用 UID 的显式广播：
 * - PROBE：回执当前 PID；
 * - RESTART：模块启用时回执 accepted 并短暂延迟后结束自身进程，由系统/宿主重新拉起；
 *   模块总开关关闭时拒绝（accepted=false），不结束进程。
 */
internal class ScopeRestartHook(
    private val context: Context,
    private val isModuleEnabled: () -> Boolean,
) {
    private val handler = Handler(Looper.getMainLooper())

    private val receiver =
        object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                val action = intent?.action ?: return
                if (
                    action != ScopeRestartProtocol.ACTION_PROBE &&
                        action != ScopeRestartProtocol.ACTION_RESTART
                ) {
                    return
                }
                val senderUid = runCatching { sentFromUid }.getOrNull() ?: -1
                val senderPackages =
                    runCatching {
                        context.packageManager.getPackagesForUid(senderUid)?.toList()
                    }.getOrNull()
                if (
                    !ScopeRestartPolicy.isTrustedSender(
                        senderUid,
                        senderPackages,
                        ScopeRestartProtocol.MODULE_PACKAGE,
                    )
                ) {
                    ModuleLog.info("SCOPE_RESTART_REJECTED_SENDER")
                    return
                }
                val requestId = intent.getLongExtra(ScopeRestartProtocol.EXTRA_REQUEST_ID, 0L)
                val restart = action == ScopeRestartProtocol.ACTION_RESTART
                val accepted = !restart || isModuleEnabled()
                sendAck(requestId, restart, accepted)
                if (!restart) return
                if (!accepted) {
                    ModuleLog.info("SCOPE_RESTART_REFUSED_DISABLED")
                    return
                }
                ModuleLog.info("SCOPE_RESTART_ACCEPTED_PID" + Process.myPid())
                handler.postDelayed(
                    { Process.killProcess(Process.myPid()) },
                    KILL_DELAY_MS,
                )
            }
        }

    fun install() {
        context.registerReceiver(
            receiver,
            IntentFilter().apply {
                addAction(ScopeRestartProtocol.ACTION_PROBE)
                addAction(ScopeRestartProtocol.ACTION_RESTART)
            },
            Context.RECEIVER_EXPORTED,
        )
        ModuleLog.info("SCOPE_RESTART_HOOK_INSTALLED")
    }

    private fun sendAck(requestId: Long, restart: Boolean, accepted: Boolean) {
        runCatching {
            val ack =
                Intent(ScopeRestartProtocol.ACTION_ACK)
                    .setPackage(ScopeRestartProtocol.MODULE_PACKAGE)
                    .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                    .putExtra(ScopeRestartProtocol.EXTRA_REQUEST_ID, requestId)
                    .putExtra(
                        ScopeRestartProtocol.EXTRA_KIND,
                        if (restart) {
                            ScopeRestartProtocol.KIND_RESTART
                        } else {
                            ScopeRestartProtocol.KIND_PROBE
                        },
                    )
                    .putExtra(ScopeRestartProtocol.EXTRA_TARGET_PID, Process.myPid())
                    .putExtra(ScopeRestartProtocol.EXTRA_ACCEPTED, accepted)
            val options =
                BroadcastOptions.makeBasic()
                    .setShareIdentityEnabled(true)
                    .toBundle()
            context.sendBroadcast(ack, null, options)
        }
    }

    private companion object {
        const val KILL_DELAY_MS = 500L
    }
}

/**
 * 在任意作用域进程里安装 [ScopeRestartHook]。
 *
 * 自 onPackageReady 挂载 Instrumentation.callApplicationOnCreate：无论 Application 子类
 * 是否调用 super.onCreate，均可在应用启动早期取得 Context 并注册接收器。
 * 主 SystemUI 由 SystemUiHookInstaller 安装；本安装器不重复注册。
 */
internal class ScopeRestartInstaller(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    private val handler = Handler(Looper.getMainLooper())
    private val restartBound = AtomicBoolean(false)
    private val retryRunning = AtomicBoolean(false)

    fun install(classLoader: ClassLoader) {
        try {
            val instrumentation = classLoader.loadClass("android.app.Instrumentation")
            val method =
                instrumentation.getDeclaredMethod(
                    "callApplicationOnCreate",
                    android.app.Application::class.java,
                )
            method.isAccessible = true
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.scope_restart.owner")
                .intercept { hookCall ->
                    val application = hookCall.getArg(0) as? Context
                    if (application != null) {
                        val host = application.applicationContext ?: application
                        installScopeRestart(host)
                        // 设置推送亦在此安装：这是本进程最早取得 applicationContext 的时机，
                        // 且不依赖 bind Service / 首次触摸，子进程（如侧边栏 :edgepanel）同样覆盖。
                        installSettingsPush(host)
                        // 早期注册可能失败，而 callApplicationOnCreate 通常只触发一次；
                        // 未装好的项按 60 × 500ms 重试，避免一次性锁死到进程重启。
                        if (!restartBound.get() || !SettingsPushRegistrar.isRegistered) {
                            startRetry(host)
                        }
                    }
                    hookCall.proceed()
                }
        } catch (caught: ReflectiveOperationException) {
            ModuleLog.warn("SCOPE_RESTART_INSTALLER_UNAVAILABLE", caught)
        } catch (caught: LinkageError) {
            ModuleLog.warn("SCOPE_RESTART_INSTALLER_LINKAGE_FAILED", caught)
        }
    }

    /** 安装成功才置位；失败回退标记，保留重试机会。 */
    private fun installScopeRestart(host: Context) {
        if (!restartBound.compareAndSet(false, true)) return
        runCatching {
            ScopeRestartHook(host) { configuration.snapshot.enabled }.install()
        }.onFailure {
            restartBound.set(false)
            ModuleLog.warn("SCOPE_RESTART_INSTALL_FAILED", it)
        }
    }

    private fun installSettingsPush(host: Context) {
        if (SettingsPushRegistrar.isRegistered) return
        runCatching {
            SettingsPushRegistrar.install(host, configuration, "SCOPE")
        }.onFailure {
            ModuleLog.warn("SCOPE_SETTINGS_SYNC_FAILED", it)
        }
    }

    private fun startRetry(host: Context) {
        if (!retryRunning.compareAndSet(false, true)) return
        retry(host, 0)
    }

    /** 与 system_server / MediaProvider 同节奏：60 × 500ms，装好即停。 */
    private fun retry(host: Context, attempt: Int) {
        if (restartBound.get() && SettingsPushRegistrar.isRegistered) {
            retryRunning.set(false)
            return
        }
        if (attempt >= RETRY_TRIES) {
            retryRunning.set(false)
            ModuleLog.warn("SCOPE_RESTART_RETRY_EXHAUSTED", null)
            return
        }
        handler.postDelayed(
            {
                if (!restartBound.get()) installScopeRestart(host)
                installSettingsPush(host)
                retry(host, attempt + 1)
            },
            RETRY_INTERVAL_MS,
        )
    }

    private companion object {
        const val RETRY_TRIES = 60
        const val RETRY_INTERVAL_MS = 500L
    }
}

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
    private val gestureBarDock = GestureBarDockHook(module, configuration)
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
        // 手势横条轻击贴边：等回桌面转场真正结束后再收窗（finishTransition 钩子）。
        installStep("SYSTEM_GESTURE_BAR_DOCK_INSTALL_FAILED") {
            gestureBarDock.install(classLoader)
        }
        installStep("SYSTEM_FOREGROUND_OBSERVER_INSTALL_FAILED") {
            installForegroundObserver(classLoader)
        }
        installStep("SYSTEM_FREEFORM_READY_HOOK_INSTALL_FAILED") {
            installFreeformReadyHook(classLoader)
        }
    }

    /**
     * 小窗形态与输入系统手势的安装项。
     *
     * 单独成函数只用于控制 [install] 的行数，不改变安装顺序与执行线程。
     * 各项彼此没有依赖，每项单独经 [installStep] 隔离：一项在安装阶段抛出异常时只记录该项的失败码，
     * 其后的项照常安装。
     */
    private fun installWindowHooks(classLoader: ClassLoader) {
        installStep("SYSTEM_OUTSIDE_TAP_CLOSE_INSTALL_FAILED") {
            OutsideTapCloseHookInstaller(module, configuration, environment).install(classLoader)
        }
        // 窗口静音的回收：任务被划掉/被杀/被系统清理时，恢复该应用的音量。
        installStep("SYSTEM_WINDOW_MUTE_INSTALL_FAILED") {
            WindowMuteHook(module).install(classLoader)
        }
        installStep("SYSTEM_FLOAT_KEEP_ALIVE_INSTALL_FAILED") {
            floatKeepAlive.install(classLoader)
        }
        // 浮标收纳：点按贴边浮标改为弹出模块自有收纳面板（卡片/窗口在 FloatPanelCoordinator）。
        installStep("SYSTEM_FLOAT_PANEL_INSTALL_FAILED") {
            FloatPanelHook(module, configuration, environment).install(classLoader)
        }
        // 桌面图标启动不再为实时画面强制全屏 reset：实时路线已改为只读预览，不残留屏幕外任务。
        // 小窗位置：横屏时只改系统算出来的落点，不动尺寸与动画。
        installStep("SYSTEM_LANDSCAPE_ZOOM_SIDE_INSTALL_FAILED") {
            LandscapeZoomSideHook(module, configuration).install(classLoader)
        }
        installStep("SYSTEM_HANDLE_SWIPE_UP_INSTALL_FAILED") {
            HandleSwipeUpHookInstaller(module, configuration, environment).install(classLoader)
        }
        // 沉浸（手势横条 → 沉浸）：只调系统自身的显隐入口，不建视图、不改布局参数。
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
        // 贴边白条：白条态下左右拖动可换边（跨重启记住），非白条态不生效。
        installStep("SYSTEM_FLOAT_HANDLE_WHITE_BAR_SIDE_INSTALL_FAILED") {
            io.github.hoerire.free.hook.float.FloatHandleWhiteBarSideHook(module, configuration)
                .install(classLoader)
        }
        // 贴边浮标生成时初始位置无条件垂直居中；只作用于生成/初始化，拖动改的位置保持原样。
        installStep("SYSTEM_FLOAT_HANDLE_CENTER_INSTALL_FAILED") {
            FloatHandleCenterHook(module).install(classLoader)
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
     * 就绪闸门：宿主执行完 `FlexibleTaskController.systemReady` 之后，回填贴边收窗执行器的控制器、启动小窗协调器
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
                        installStep("SYSTEM_GESTURE_BAR_DOCK_ATTACH_FAILED") {
                            gestureBarDock.attach(controller)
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
                                // 手势横条轻击选「贴边浮标」：先回桌面，转场结束后再收成贴边浮标。
                                startHomeThenDock = { packageName, taskId, userId ->
                                    gestureBarDock.startHomeThenDock(packageName, taskId, userId)
                                },
                            ).start()
                        }
                        // 最近任务只读状态独立于浮标面板和后台挂机，复用已就绪的原生控制器。
                        installStep("RECENTS_WINDOWS_ATTACH_FAILED") {
                            RecentsWindowPublisher(module, configuration).attach(controller, classLoader)
                        }
                        // 灵动窗口（浮标收纳）仅支持 ColorOS 17+：控制器就绪后也只在该版本线启动协调器。
                        if (ColorOsPlatform.isFloatPanelSupported) {
                            installStep("SYSTEM_FLOAT_PANEL_COORDINATOR_START_FAILED") {
                                FloatPanelCoordinator(
                                    windowController = controller,
                                    loader = classLoader,
                                    configuration = configuration,
                                    environment = environment,
                                    logger = { priority, code, throwable ->
                                        ModuleLog.forward(priority, code, throwable)
                                    },
                                    keptFloatRecords = { floatKeepAlive.floatingKeptRecords() },
                                    markUnfloating = { taskId -> floatKeepAlive.markUnfloating(taskId) },
                                    clearPendingDock = { packageName, taskId ->
                                        PendingDock.clear(packageName, taskId)
                                    },
                                    releaseKeepAlive = { taskId, packageName ->
                                        floatKeepAlive.releaseKeepAlive(taskId, packageName)
                                    },
                                ).also { FloatPanelRuntime.attach(it) }.start()
                            }
                        } else {
                            ModuleLog.info("FLOAT_PANEL_COORDINATOR_SKIPPED_UNSUPPORTED_ROM")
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
                        // 贴边应用不经贴边浮标回前台时，给保活守卫打开可见性放行窗，避免黑屏。
                        floatKeepAlive.onForeground(record, foregroundPackage)
                        // 浮标收纳：排除列表应用回到前台时收起面板。
                        FloatPanelRuntime.onForegroundChanged(foregroundPackage)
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

/**
 * system_server 侧的剪贴板分类。
 *
 * Android 10+ 的剪贴板读取受焦点限制，在 SystemUI 中直接监听 ClipboardManager 无法取得内容；
 * 因此在实际写入剪贴板的进程中 hook `ClipboardService.setPrimaryClip`，将分类结果
 * 定向广播给 SystemUI 的气泡子系统。仅传分类后的短文本，不传整段剪贴板。
 */
internal class ClipboardSuggestionHook(
    private val module: XposedModule,
    private val enabled: () -> Boolean,
    private val logger: (priority: Int, code: String, throwable: Throwable?) -> Unit,
) {
    private var lastSignature: String? = null
    private var lastAt = 0L

    fun install(classLoader: ClassLoader) {
        val outer =
            SERVICE_CLASSES.firstNotNullOfOrNull { name ->
                runCatching { Class.forName(name, false, classLoader) }.getOrNull()
            }
        if (outer == null) {
            logger(Log.INFO, "CLIPBOARD_SUGGESTION_CLASS_MISSING", null)
            return
        }
        // 写入剪贴板的方法不一定声明在服务类本体上：ColorOS 将 AIDL 实现移入
        // `ClipboardService$ClipboardImpl`，本体仅剩 Internal 系列。因此将嵌套类一并纳入候选，
        // 再按「第一个参数为 ClipData + 名称为写入语义」筛选方法。
        val allClasses =
            (listOf(outer) + outer.declaredClasses.filterNot { it.name.contains("$$") })
                .distinct()
        val allMethods = allClasses.flatMap { it.declaredMethods.toList() }
        val named = allMethods.filter { isClipboardWrite(it, requireNameHint = true) }
        val candidates = named.ifEmpty { allMethods.filter { isClipboardWrite(it, requireNameHint = false) } }
        var count = 0
        for (method in candidates) {
            method.apply { isAccessible = true }
            runCatching {
                module
                    .hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.clipboard." + method.name + "." + method.parameterCount)
                    .intercept { hookCall ->
                        val proceeded = hookCall.proceed()
                        (hookCall.args?.firstOrNull() as? ClipData)?.let { clip ->
                            runCatching { onClipboardChanged(clip, hookCall.thisObject) }
                        }
                        proceeded
                    }
                count++
            }.onFailure {
                logger(Log.WARN, "CLIPBOARD_SUGGESTION_HOOK_FAILED_" + method.name, it)
            }
        }
        logger(
            Log.INFO,
            if (count > 0) "CLIPBOARD_SUGGESTION_HOOKS_$count" else "CLIPBOARD_SUGGESTION_HOOKS_NONE",
            null,
        )
        // 全部未挂载时输出候选签名，避免仅凭推测：类名 + 方法名 + 参数类型足以定位版本差异。
        if (count == 0) {
            allClasses.flatMap { it.declaredMethods.toList() }
                .take(MAX_DIAGNOSTIC_METHODS)
                .forEachIndexed { index, m ->
                    logger(
                        Log.INFO,
                        "CLIPBOARD_SUGGESTION_CAND_" + index + "_" + m.declaringClass.simpleName +
                            "_" + m.name + "_" +
                            m.parameterTypes.joinToString(",") { it.simpleName },
                        null,
                    )
                }
        }
    }

    /** 第一个参数为剪贴板、且名称为「写入」语义的方法。 */
    private fun isClipboardWrite(method: java.lang.reflect.Method, requireNameHint: Boolean): Boolean {
        val parameters = method.parameterTypes
        if (parameters.isEmpty()) return false
        if (!ClipData::class.java.isAssignableFrom(parameters[0])) return false
        val lower = method.name.lowercase()
        return if (requireNameHint) {
            lower.contains("setprimary")
        } else {
            lower.contains("set") || lower.contains("write")
        }
    }

    /**
     * 服务自身的 Context：方法可能声明在嵌套类上，此时 Context 位于外部类，
     * 需沿 `this$0` 向外查找；`ClipboardService` 本身不带 `mContext`，
     * 最后退回 `ActivityThread` 的系统上下文。
     */
    private fun contextOf(service: Any?): Context? {
        var current: Any? = service
        repeat(MAX_CONTEXT_DEPTH) {
            val target = current ?: return@repeat
            (OemReflection.readField(target, "mContext") as? Context)?.let { return it }
            current = OemReflection.readField(target, "this$0")
        }
        return systemContext()
    }

    private var cachedSystemContext: Context? = null

    /** system_server 里没有现成 Context，`ActivityThread#getSystemContext` 是唯一稳定来源。 */
    private fun systemContext(): Context? {
        cachedSystemContext?.let { return it }
        val context = OemReflection.systemContext()
        cachedSystemContext = context
        return context
    }

    private fun onClipboardChanged(clip: ClipData, service: Any?) {
        if (!enabled()) return
        if (clip.itemCount == 0) return
        // 密码管理器等会标记敏感剪贴板；此类内容不应出现在搜索建议中。
        if (clip.description?.extras
                ?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false) == true
        ) {
            return
        }
        // 复制文件 / 图片时 ClipData 里是 URI，不是可执行文本，直接忽略。
        if (ClipboardClassifier.isUriClip(clip)) return
        val context = contextOf(service) ?: return
        // 多条目复制（多段选中）同样须全部参与分类，否则会遗漏后续链接。
        val text = ClipboardClassifier.textOf(clip, context)
        if (text.isEmpty()) return
        if (ClipboardClassifier.isFileOrUriPayload(text)) return
        val results = ClipboardClassifier.classifyAll(text)
        if (results.isEmpty()) return
        val signature =
            results.joinToString(separator = ";") { "${it.kind}=${it.value}" }
        val now = SystemClock.elapsedRealtime()
        if (signature == lastSignature && now - lastAt < 3_000L) return
        lastSignature = signature
        lastAt = now
        val intent =
            Intent(ModulePreferences.ACTION_CLIPBOARD_SUGGESTION)
                .setPackage(KnownPackages.SYSTEM_UI)
                .putExtra(
                    ModulePreferences.EXTRA_CLIP_KINDS,
                    results.map { it.kind }.toIntArray(),
                )
                .putExtra(
                    ModulePreferences.EXTRA_CLIP_VALUES,
                    results.map { it.value }.toTypedArray(),
                )
                .putExtra(
                    ModulePreferences.EXTRA_CLIP_DISPLAYS,
                    results.map { it.display }.toTypedArray(),
                )
                .putExtra(
                    ModulePreferences.EXTRA_CLIP_APPS,
                    results.map { it.appPackage.orEmpty() }.toTypedArray(),
                )
                .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        // 公开发送方 UID：SystemUI 接收端据此只接受 system_server 的剪贴板建议。
        val options = BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle()
        context.sendBroadcast(intent, null, options)
        logger(Log.INFO, "CLIPBOARD_SUGGESTION_SENT_${results.size}", null)
    }

    private companion object {
        /**
         * 写入剪贴板的服务类名候选。
         *
         * AOSP 始终为 `com.android.server.clipboard.ClipboardService`；ColorOS 将 AIDL 实现
         * 移入其内部类 `ClipboardService$ClipboardImpl`，本体会被自动展开为候选，
         * 因此此处仅列出服务本体及其厂商变体。
         */
        val SERVICE_CLASSES =
            listOf(
                "com.android.server.clipboard.ClipboardService",
                "com.oplus.server.clipboard.ClipboardService",
            )

        /** 没挂上 hook 时最多打印多少条方法签名用于定位版本差异。 */
        const val MAX_DIAGNOSTIC_METHODS = 40

        /** 顺着 `this$0` 找 Context 的最大层数。 */
        const val MAX_CONTEXT_DEPTH = 3
    }
}

/**
 * system_server 侧的「即将休眠」检测，供常亮建议使用。
 *
 * `PowerManagerService` 每次重算用户活动汇总时会给出屏幕所处的阶段：
 * 仅 DIMMED 位（2）或汇总为 0，表示屏幕正在变暗、即将休眠。此处将结论写入
 * [ModulePreferences.KEY_PRE_SLEEP_ARMED]；SystemUI 侧轮询该标志后弹出「保持常亮」气泡。
 *
 * 两条约束：
 * 1. 钩子运行于 PowerManagerService 的持锁路径，函数内不执行 binder 调用，
 *    写入一律交主线程；
 * 2. 仅在取值变化时写入一次 `Settings.Global`，避免用户每次触摸都写入设置。
 */
internal class PreSleepDetectionHook(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
    private val logger: (priority: Int, code: String, throwable: Throwable?) -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())

    /** 已落盘值的进程内镜像；[ARMED_UNRECORDED] 表示镜像不可信，下一次判定必须重新写一次。 */
    @Volatile
    private var lastArmed = ARMED_UNRECORDED

    /** 上一次判定时「常亮建议」是否处于开启状态：翻转时 [lastArmed] 必须作废，见 [detect]。 */
    @Volatile
    private var lastWatching = false

    fun install(classLoader: ClassLoader) {
        val powerClass =
            runCatching {
                Class.forName("com.android.server.power.PowerManagerService", false, classLoader)
            }.getOrNull()
        if (powerClass == null) {
            logger(Log.INFO, "PRESLEEP_HOOKS_NONE", null)
            return
        }
        val methods =
            powerClass.declaredMethods.filter {
                it.name == "updateUserActivitySummaryLocked" &&
                    it.parameterTypes.any { type -> type == Long::class.javaPrimitiveType }
            }
        if (methods.isEmpty()) {
            logger(Log.INFO, "PRESLEEP_HOOKS_NONE", null)
            return
        }
        methods.forEachIndexed { index, method ->
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.presleep.$index")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    runCatching { detect(hookCall.thisObject) }
                    proceeded
                }
        }
        logger(Log.INFO, "PRESLEEP_HOOKS_" + methods.size, null)
        // 上一轮进程留下的标志是不准的，启动即清一次。
        handler.post { write(0) }
    }

    private fun detect(service: Any?) {
        val snapshot = configuration.snapshot
        val watching = snapshot.suggestionsActive && snapshot.suggestionKeepAwake
        // 开关状态翻转时作废镜像（置为「未记录」）：展示端 setEnabled 与灭屏均会将
        // KEY_PRE_SLEEP_ARMED 置 0，注入侧收不到该次写入。若镜像保持旧值，
        // 重新开启后的首次变暗会因 armed == lastArmed 提前返回，本轮状态不再落盘。
        // 关闭期间仅作废镜像、不写 Settings；置 0 仍由展示端单向负责。
        if (!watching || !lastWatching) lastArmed = ARMED_UNRECORDED
        lastWatching = watching
        if (!watching) return
        val armed = if (isDimOrSleepImminent(service)) 1 else 0
        if (armed == lastArmed) return
        probe(service, armed)
        handler.post { write(armed) }
    }

    /**
     * 诊断：把判定所看到的原始信号打出来。
     *
     * 走 DEBUG 通道（不受 `info` 的按 code 去重影响），仅在取值翻转时输出，
     * 每次翻转一行。播放视频时屏幕本不应休眠（应用持有 `FLAG_KEEP_SCREEN_ON`）；
     * 若此时仍判定为「即将休眠」，该行将显示具体出错的字段。
     */
    private fun probe(service: Any?, armed: Int) {
        runCatching {
            val legacy = OemReflection.readField(service, "mUserActivitySummary")
            val stayOn = OemReflection.readField(service, "mStayOn")
            val override =
                OemReflection.readField(service, "mUserActivityTimeoutOverrideFromWindowManager")
            val groups =
                powerGroupsOf(service).map { group ->
                    val wakefulness = OemReflection.readField(group, "mWakefulness")
                    val summary = OemReflection.readField(group, "mUserActivitySummary")
                    val timeout = OemReflection.readField(group, "mScreenOffTimeout")
                    "w" + wakefulness + "s" + summary + "t" + timeout
                }
            logger(
                Log.DEBUG,
                "PRESLEEP_PROBE_arm" + armed + "_legacy[" + legacy + "]_groups" + groups +
                    "_stayOn" + stayOn + "_ovr" + override,
                null,
            )
        }
    }

    /**
     * 屏幕是否正处在「变暗 / 即将息屏」。
     *
     * 两个来源都要看：
     * - Android 16 起将用户活动汇总移入 `PowerGroup`（PSM 上仅有 `mPowerGroups`），
     *   旧版本才在 `PowerManagerService` 上直接持有 `mUserActivitySummary`；
     * - 汇总值：BRIGHT=1，DIMMED=2，0 表示没有可继续的屏幕状态（即将息屏）。
     *   还须确认该组的 wakefulness 为 AWAKE，否则息屏后汇总同为 0，会误判。
     */
    private fun isDimOrSleepImminent(service: Any?): Boolean {
        (OemReflection.readField(service, "mUserActivitySummary") as? Int)?.let { summary ->
            return (summary and DIMMED_BIT) != 0 || summary == 0
        }
        for (group in powerGroupsOf(service)) {
            val wakefulness = OemReflection.readField(group, "mWakefulness") as? Int
            if (wakefulness != WAKEFULNESS_AWAKE) continue
            val summary = OemReflection.readField(group, "mUserActivitySummary") as? Int ?: continue
            if ((summary and DIMMED_BIT) != 0 || summary == 0) return true
        }
        return false
    }

    /** `mPowerGroups` 是 `SparseArray<PowerGroup>`，反射取一遍值。 */
    private fun powerGroupsOf(service: Any?): List<Any?> {
        val raw = OemReflection.readField(service, "mPowerGroups") ?: return emptyList()
        return when (raw) {
            is Map<*, *> -> raw.values.filterNotNull()
            is Iterable<*> -> raw.filterNotNull()
            is Array<*> -> raw.filterNotNull()
            else -> sparseArrayValues(raw)
        }
    }

    private fun sparseArrayValues(array: Any): List<Any?> =
        runCatching {
            val size = array.javaClass.getMethod("size").invoke(array) as Int
            val valueAt = array.javaClass.getMethod("valueAt", Int::class.javaPrimitiveType!!)
            (0 until size).mapNotNull { index -> valueAt.invoke(array, index) }
        }.getOrDefault(emptyList())

    private fun write(armed: Int) {
        val context = systemContext() ?: return
        val resolver = context.contentResolver
        runCatching {
            val current =
                Settings.Global.getInt(
                    resolver,
                    ModulePreferences.KEY_PRE_SLEEP_ARMED,
                    0,
                )
            if (current != armed) {
                Settings.Global.putInt(
                    resolver,
                    ModulePreferences.KEY_PRE_SLEEP_ARMED,
                    armed,
                )
            }
            lastArmed = armed
        }.onFailure { logger(Log.WARN, "PRESLEEP_WRITE_FAILED", it) }
    }

    /** system_server 里没有现成 Context，ActivityThread 的系统上下文是唯一稳定来源。 */
    private fun systemContext(): Context? = OemReflection.systemContext()

    private companion object {
        /** 「未记录」：与 0/1 都不同，保证开关翻转后的第一次判定一定写入。 */
        const val ARMED_UNRECORDED = Int.MIN_VALUE

        /** 用户活动汇总里的 DIMMED 位。 */
        const val DIMMED_BIT = 2

        /** 亮屏唤醒态：PowerManagerInternal.WAKEFULNESS_AWAKE */
        const val WAKEFULNESS_AWAKE = 1
    }
}

/**
 * 任务被移除时向窗口静音台账投递「窗口已消失」事件。
 *
 * 关闭小窗走 `FlexibleTaskController` 的退场入口（事件在
 * [OutsideTapCloseExitHook] 中投递）；划掉任务、应用被杀、被系统清理等路径不走退场，
 * 任务直接从任务栈消失。若静音只依赖退场事件回收，上述情况会遗留永久静音，
 * 故在此补一路：`Task.removeImmediately()`（`removeIfPossible()` 内部亦调用它）。
 */
internal class WindowMuteHook(private val module: XposedModule) {

    fun install(classLoader: ClassLoader) {
        val taskClass =
            runCatching { classLoader.loadClass(OemClasses.TASK) }.getOrNull()
                ?: run {
                    ModuleLog.warn("WINDOW_MUTE_TASK_UNAVAILABLE", null)
                    return
                }
        var installed = 0
        for ((name, arity) in REMOVE_METHODS) {
            val method =
                runCatching {
                    taskClass.declaredMethods.firstOrNull {
                        it.name == name && it.parameterCount == arity
                    } ?: taskClass.methods.firstOrNull {
                        it.name == name && it.parameterCount == arity
                    }
                }.getOrNull() ?: continue
            installOn(method) || continue
            installed++
        }
        if (installed == 0) {
            ModuleLog.warn("WINDOW_MUTE_REMOVE_UNAVAILABLE", null)
        } else {
            ModuleLog.install("WINDOW_MUTE_REMOVAL_HOOK_INSTALLED_n" + installed)
        }
    }

    private fun installOn(method: java.lang.reflect.Method): Boolean =
        runCatching {
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.system.window_mute_removal_" + method.name + "_" + method.parameterCount)
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    val taskId = OemReflection.readField(hookCall.thisObject, "mTaskId") as? Int ?: -1
                    WindowMuteEvents.windowClosed(taskId)
                    proceeded
                }
            true
        }.getOrElse { exception ->
            ModuleLog.warn("WINDOW_MUTE_REMOVAL_HOOK_FAILED_" + method.name, exception)
            false
        }

    private companion object {
        /** Task 的移除入口；ColorOS 16 是 0 参的 removeImmediately。 */
        val REMOVE_METHODS =
            listOf(
                "removeImmediately" to 0,
                "removeImmediately" to 1,
                "removeIfPossible" to 0,
            )
    }
}

/**
 * 「正在主动关窗」的短标记。
 *
 * 后台挂机守卫按贴边浮标列表生效：贴边浮标展开成小窗后，任务通常仍留在浮动列表；
 * 用户关闭时系统走 ExitFlexibleTaskToBackStrategy → 任务回后台并停止；
 * 保活会一并拦下这次停止，结果窗口只暂停、不消失。
 *
 * 关闭是用户的明确意图，优先于保活：closeTask 开始时按任务号挂标记，
 * [FloatKeepAliveHook] 在该时段内不再接管此任务的暂停/停止。
 */
internal object TaskCloseGuard {

    /**
     * 覆盖退出动画与状态收尾；关闭失败时亦会较快自然过期。
     *
     * 冷启动应用/高负载下退场事务可能超过 1.5s；时间过短会使保活在收尾阶段重新接管，
     * 窗口停留在最上层（「关闭后未消失」）。因此取 3s：关闭失败时仅多等一会儿。
     */
    private const val WINDOW_MS = 3_000L

    private val closing = ConcurrentHashMap<Int, Long>()

    fun begin(taskId: Int) {
        if (taskId <= 0) return
        closing[taskId] = SystemClock.uptimeMillis() + WINDOW_MS
    }

    fun active(taskId: Int): Boolean {
        if (taskId <= 0) return false
        val until = closing[taskId] ?: return false
        if (SystemClock.uptimeMillis() <= until) return true
        closing.remove(taskId)
        return false
    }

}

/**
 * 阻止「从角落斜滑」被系统 Home/最近任务手势接管。
 *
 * 系统手势的入口是 com.android.server.wm.SystemGesturesPointerEventListener：
 * 它是 WMS 的指针监听器，既不受 pilferPointers 影响，也不受 updateInvalidRegion
 * 挖出的区域影响；因此角落斜滑时它仍会将整屏缩放为最近任务。
 *
 * 与协调器共用 [CornerGestureGate] 环境闸门，并按 [CornerGestureEngine] 的同款方向
 * 判定延迟抑制：DOWN 先放行，确认是角区斜推后才丢弃后续事件；纯垂直上滑（系统手势）
 * 与多指触摸不受影响。菜单自身走模块的 gesture monitor，不经过此处。
 */
internal class SystemGestureSuppressor(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
    private val environment: ModuleEnvironmentState? = null,
) {
    private val gestureEngine = CornerGestureEngine()
    @Volatile private var suppressing = false
    private var tracking = false
    private var trackedPointerId = MotionEvent.INVALID_POINTER_ID
    private var gestureConfig: CornerGestureConfig? = null
    private var touchSlopPx = -1f

    fun install(loader: ClassLoader) {
        // 底角手势支持 ColorOS 15 及以上；低于 15 或非 ColorOS 不装钩子。
        if (!ColorOsPlatform.isCornerGestureSupported) {
            ModuleLog.info("SYSTEM_GESTURE_SUPPRESS_SKIPPED_UNSUPPORTED_ROM")
            return
        }
        // 与 UahInputSuppressor 共用 system_server 内的同一份环境状态（含前台包名观察）。
        val resolvedEnvironment = environment ?: CornerGestureGate.sharedEnvironment()
        if (resolvedEnvironment == null) {
            ModuleLog.warn("SYSTEM_GESTURE_SUPPRESS_ENV_UNAVAILABLE")
            return
        }
        val cornerGate = CornerGestureGate(configuration, resolvedEnvironment)
        val target =
            runCatching { loader.loadClass(CLASS_NAME) }.getOrNull()
                ?: run {
                    ModuleLog.warn("SYSTEM_GESTURE_SUPPRESS_TARGET_MISSING")
                    return
                }
        val method =
            target.declaredMethods.firstOrNull { it.name == "onPointerEvent" && it.parameterCount == 1 }
                ?: run {
                    ModuleLog.warn("SYSTEM_GESTURE_SUPPRESS_METHOD_MISSING")
                    return
                }
        method.apply { isAccessible = true }
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.system.gesture_suppress")
            .intercept { hookCall ->
                val event = hookCall.getArg(0) as? MotionEvent
                if (event == null) return@intercept hookCall.proceed()
                val settings = configuration.snapshot
                // 开关关闭（含底角全关）时立即复位，不得继续吞掉后续事件。
                if (!settings.cornerInteractionActive) {
                    resetGesture()
                    return@intercept hookCall.proceed()
                }
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        resetGesture()
                        if (!event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN) ||
                            event.pointerCount != 1 ||
                            event.getToolType(0) != MotionEvent.TOOL_TYPE_FINGER ||
                            !cornerGate.isAllowed(settings)
                        ) {
                            return@intercept hookCall.proceed()
                        }
                        val metrics = CornerDisplayMetrics.resolve()
                        val config =
                            AdaptiveCornerGestureConfig.create(
                                displayWidth = metrics.widthPixels.toFloat(),
                                displayHeight = metrics.heightPixels.toFloat(),
                                touchSlop = touchSlop(),
                                density = metrics.density,
                                triggerRangeDp = settings.cornerTriggerRangeDp,
                                leftEnabled = settings.leftCornerEnabled,
                                rightEnabled = settings.rightCornerEnabled,
                            )
                        gestureConfig = config
                        trackedPointerId = event.getPointerId(0)
                        gestureEngine.down(trackedPointerId, event.x, event.y, config)
                        tracking = gestureEngine.phase == GesturePhase.Armed
                        hookCall.proceed()
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (!tracking) {
                            if (suppressing) resetGesture()
                            return@intercept hookCall.proceed()
                        }
                        // 手势进行中环境失效（锁屏/横屏/游戏模式等）时放行并复位。
                        if (!resolvedEnvironment.isGestureAllowed()) {
                            resetGesture()
                            return@intercept hookCall.proceed()
                        }
                        if (suppressing) return@intercept null
                        val config = gestureConfig
                        val index = event.findPointerIndex(trackedPointerId)
                        if (config == null || index < 0) {
                            resetGesture()
                            return@intercept hookCall.proceed()
                        }
                        val action =
                            gestureEngine.move(
                                pointerId = trackedPointerId,
                                pointerCount = event.pointerCount,
                                x = event.getX(index),
                                y = event.getY(index),
                                config = config,
                            )
                        if (action is GestureAction.Activate) {
                            suppressing = true
                            return@intercept null
                        }
                        hookCall.proceed()
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        val wasSuppressing = suppressing
                        resetGesture()
                        if (wasSuppressing) return@intercept null
                        hookCall.proceed()
                    }
                    MotionEvent.ACTION_POINTER_DOWN -> {
                        // 未开始抑制前多指介入即放弃跟踪；已抑制的流继续吞到抬手。
                        if (!suppressing) resetGesture()
                        if (suppressing) return@intercept null
                        hookCall.proceed()
                    }
                    MotionEvent.ACTION_POINTER_UP -> {
                        if (suppressing) return@intercept null
                        hookCall.proceed()
                    }
                    else -> {
                        if (suppressing) return@intercept null
                        hookCall.proceed()
                    }
                }
            }
        ModuleLog.info("SYSTEM_GESTURE_SUPPRESS_INSTALLED")
    }

    private fun resetGesture() {
        suppressing = false
        tracking = false
        trackedPointerId = MotionEvent.INVALID_POINTER_ID
        gestureConfig = null
        gestureEngine.cancel()
    }

    private fun touchSlop(): Float {
        val cached = touchSlopPx
        if (cached >= 0f) return cached
        val context = OemReflection.systemContext() ?: return 0f
        val slop =
            runCatching { ViewConfiguration.get(context).scaledTouchSlop.toFloat() }
                .getOrDefault(0f)
        touchSlopPx = slop
        return slop
    }

    private companion object {
        const val CLASS_NAME = "com.android.server.wm.SystemGesturesPointerEventListener"
    }
}

/**
 * 角区手势的统一环境闸门（抑制类 hook 与协调器激活阶段共用同一口径）。
 *
 * 判定与 ColorOsFreeformEnvironmentGate.gestureEnvironmentBlockReason 一致：
 * 系统面板 → 额外拦截 → 键盘暂停 → 前台排除列表 → 模块/环境状态（锁屏、横屏、
 * 游戏模式、手势导航等）。前台包名与输入法可见性由各进程注入，避免重复实现。
 */
internal class CornerGestureGate(
    private val configuration: ProcessConfiguration,
    private val environment: ModuleEnvironmentState,
    private val foregroundPackage: () -> String? = { environment.foregroundPackageName() },
    private val keyboardVisible: () -> Boolean = { ImeWindowVisibility.isActive() },
    private val extraBlockReason: (ModuleSettingsSnapshot) -> String? = { null },
) {
    /** 返回拦截原因；null 表示环境允许（不含底角开关本身）。 */
    fun blockReason(settings: ModuleSettingsSnapshot = configuration.snapshot): String? {
        if (environment.isSystemPanelForeground()) return "SYSTEM_PANEL_FOREGROUND"
        extraBlockReason(settings)?.let { return it }
        // 输入法可见/激活时底角手势与系统手势抑制一律避让键盘区域，避免键盘底部角落被抢。
        // （「拉起键盘」设置项保留用于界面显示；输入法区域的硬门禁不再允许关闭。）
        if (keyboardVisible()) return "KEYBOARD_SHOWN"
        if (settings.blacklistPackages.isNotEmpty()) {
            val foreground = foregroundPackage()
            if (settings.isBlacklisted(foreground)) return "BLACKLISTED_" + (foreground ?: "unknown")
        }
        environment.gestureBlockReason(refreshKeyguard = true)?.let { return it }
        return null
    }

    /** 角区手势闸门：在 [blockReason] 基础上再要求底角交互开关有效。 */
    fun cornerBlockReason(settings: ModuleSettingsSnapshot = configuration.snapshot): String? {
        if (!settings.cornerInteractionActive) return "CORNER_OFF"
        return blockReason(settings)
    }

    fun isAllowed(settings: ModuleSettingsSnapshot = configuration.snapshot): Boolean =
        cornerBlockReason(settings) == null

    companion object {
        @Volatile private var sharedEnvironment: ModuleEnvironmentState? = null

        /** 登记本进程共享的环境状态，供未显式注入 environment 的入口复用。 */
        fun registerSharedEnvironment(environment: ModuleEnvironmentState) {
            sharedEnvironment = environment
        }

        fun sharedEnvironment(): ModuleEnvironmentState? = sharedEnvironment
    }
}

/**
 * 输入法窗口可见性判定。
 *
 * 走系统隐藏接口 InputMethodManager#getInputMethodWindowVisibleHeight()：
 * system_server 与 SystemUI 都能取到 WMS 侧的真实输入法窗口高度，口径与协调器的
 * 「拉起键盘」一致；取不到时按不可见处理，不抛异常到输入热路径。
 */
internal object ImeWindowVisibility {
    @Volatile private var cachedHost: Context? = null
    @Volatile private var cachedManager: android.view.inputmethod.InputMethodManager? = null
    @Volatile private var imsResolved = false
    @Volatile private var cachedIms: Any? = null

    /** 输入法窗口可见：可见高度 > 0，或 IMMS 的 mImeWindowVis 报 IME_VISIBLE。 */
    fun isVisible(context: Context? = null): Boolean {
        val host = context ?: OemReflection.systemContext() ?: return false
        managerFor(host)?.let { manager ->
            val method = OemReflection.findMethod(manager.javaClass, METHOD_NAME)
            val height =
                method?.let { runCatching { it.invoke(manager) as? Int }.getOrNull() }
            if (height != null && height > 0) return true
        }
        // SystemUI/桌面进程取不到 WMS 内部状态时，用 IMMS 的可见标志兜底（system_server 可用）。
        return (OemReflection.readField(inputMethodService(), "mImeWindowVis") as? Int)
            ?.let { (it and IME_VISIBLE_BIT) != 0 } == true
    }

    /**
     * 输入法可见或激活（输入法正在接受文本/窗口已请求显示/动画中）。
     *
     * 只要可见或处于输入状态就返回 true：用于手势横条轻击、底角手势与贴边收窗的硬门禁，
     * 避免键盘底部角落被抢流、打字时被贴边收窗或轻击打断。
     */
    fun isActive(context: Context? = null): Boolean {
        if (isVisible(context)) return true
        val host = context ?: OemReflection.systemContext() ?: return false
        managerFor(host)?.let { manager ->
            for (name in MANAGER_ACTIVE_METHODS) {
                if ((OemReflection.callNoArg(manager, name) as? Boolean) == true) return true
            }
        }
        val service = inputMethodService() ?: return false
        (OemReflection.readField(service, "mImeWindowVis") as? Int)?.let {
            if ((it and (IME_VISIBLE_BIT or IME_ACTIVE_BIT)) != 0) return true
        }
        if ((OemReflection.readField(service, "mInputShown") as? Boolean) == true) return true
        return (OemReflection.callNoArg(service, "isInputMethodShown") as? Boolean) == true
    }

    private fun inputMethodService(): Any? {
        if (imsResolved) return cachedIms
        imsResolved = true
        cachedIms =
            runCatching {
                val type = Class.forName(IMS_CLASS)
                val localServices = Class.forName(LOCAL_SERVICES_CLASS)
                localServices.getMethod("getService", Class::class.java).invoke(null, type)
            }.getOrNull()
        return cachedIms
    }

    private fun managerFor(host: Context): android.view.inputmethod.InputMethodManager? {
        cachedManager?.let { if (cachedHost === host) return it }
        val created =
            runCatching {
                host.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            }.getOrNull() ?: return null
        cachedHost = host
        cachedManager = created
        return created
    }

    private const val METHOD_NAME = "getInputMethodWindowVisibleHeight"
    private const val IMS_CLASS = "com.android.server.inputmethod.InputMethodManagerService"
    private const val LOCAL_SERVICES_CLASS = "com.android.server.LocalServices"
    private const val IME_VISIBLE_BIT = 1
    private const val IME_ACTIVE_BIT = 2
    private val MANAGER_ACTIVE_METHODS = listOf("isInputMethodShown", "isAcceptingText")
}

/**
 * 角区判定共用的显示参数与命中测试。
 *
 * 优先取默认显示屏的 real metrics（含状态栏/导航条，与实际显示一致），取不到时按
 * 「调用方资源 → 系统资源」回退。UAH 抑制、系统手势抑制与抢流监视器共用同一口径，
 * 避免修改显示大小/分辨率或特殊屏幕上三处角区范围错位。
 */
internal object CornerDisplayMetrics {
    /**
     * 当前显示参数。优先默认显示屏 real metrics；无 Context 时通过系统 Context 取
     * DisplayManager，取不到再回退 [Resources.getSystem]。
     */
    fun resolve(context: Context? = null): DisplayMetrics {
        val fallback =
            context?.resources?.displayMetrics ?: Resources.getSystem().displayMetrics
        val host = context ?: OemReflection.systemContext() ?: return fallback
        val manager =
            runCatching { host.getSystemService(DisplayManager::class.java) }.getOrNull()
                ?: return fallback
        val display =
            runCatching { manager.getDisplay(Display.DEFAULT_DISPLAY) }.getOrNull()
                ?: return fallback
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        return runCatching { display.getRealMetrics(metrics); metrics }.getOrDefault(fallback)
    }

    /** 按统一显示参数判定 (x, y) 是否落在启用的底角触发区内。 */
    fun detectSide(
        x: Float,
        y: Float,
        metrics: DisplayMetrics,
        triggerRangeDp: Int,
        leftEnabled: Boolean,
        rightEnabled: Boolean,
    ): CornerSide? {
        val width = metrics.widthPixels.toFloat()
        val height = metrics.heightPixels.toFloat()
        if (width <= 0f || height <= 0f) return null
        return CornerTriggerRegion.detectSide(
            x = x,
            y = y,
            displayWidth = width,
            displayHeight = height,
            radius = CornerTriggerRegion.radiusPx(triggerRangeDp, metrics.density),
            leftEnabled = leftEnabled,
            rightEnabled = rightEnabled,
        )
    }
}

/**
 * 最近一次走系统 zoom 入口（startZoomWindow）的启动时刻。
 *
 * 复用小窗任务时，系统不一定会再次调用 calcLaunchBounds，而走 getDefaultLaunchBounds /
 * layoutLaunchBounds 直接给出默认落点（靠右）。此处记录一个很短的时间窗，布局路径仅在
 * 「刚打开的新窗」时段将靠右的默认落点改为居中；用户此后拖动窗口再触发布局
 * （缩放、旋屏重排）不会被拉回中间。
 */
internal object ZoomLaunchMoment {
    /**
     * 仅覆盖「启动 → 窗口落点」这一小段。窗口打开后用户立即拖动也会触发布局；
     * 时间窗过长会把刚拖到的位置拉回中间。1.5 秒足以覆盖开窗动画。
     */
    private const val RECENT_WINDOW_MS = 1500L

    @Volatile
    private var at = 0L

    fun note() {
        at = SystemClock.uptimeMillis()
    }

    fun isRecent(): Boolean {
        val marked = at
        return marked > 0L && SystemClock.uptimeMillis() - marked <= RECENT_WINDOW_MS
    }

    /** 启动失败时立刻失效，避免随后无关的布局被当成「刚打开的新窗」。 */
    fun clear() {
        at = 0L
    }
}

/**
 * 小窗摆放：只允许一个小窗时，让新窗落在屏幕水平中央。
 *
 * 反编译结论（oplus-services.jar → com.android.server.wm.OplusFlexibleTaskLayoutPolicy）：
 *   - `offsetSingleFlexibleBounds`：只有 `screenType == 1 && isPortScreen` 才走
 *     `left = centerX - visibleWidth/2`；其它机型/屏幕类型走 `left = screenWidth - margin - visibleWidth`，
 *     即**靠右**而非居中。不同机型 screenType 不同，此为「部分机型居中、部分靠右」的来源。
 *   - `getDefaultLaunchBounds`：无 flag 时同样默认靠右。
 *   - `avoidOverlappingAreas`：已有小窗时再推开 rect（由本类的避让还原步骤复原）。
 *
 * 因此分两层：
 *   1. 新窗落点：在 calcLaunchBounds 之后按系统居中公式改写水平位置
 *      （竖屏、未明确要求靠边时）；
 *   2. 避让：`avoidOverlappingAreas` 推开后再还原。
 * 两层均仅修改 Rect，不涉及尺寸、动画与视图；layoutLaunchBounds（缩放/显示变化重排）
 * 不接管，避免将用户拖过的位置拉回中间。
 */
internal class CenterZoomWindowHook(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    private val applied = AtomicInteger()

    fun install(loader: ClassLoader) {
        // ColorOS 17 才引入这些摆放分支；16 及更早不需要也不允许改写摆放。
        if (!io.github.hoerire.free.platform.coloros.core.RomFlavor.isColorOs17OrNewer) {
            ModuleLog.info("ZOOM_CENTER_SKIP_ROM_" + android.os.Build.VERSION.SDK_INT)
            return
        }
        val target = runCatching { loader.loadClass(POLICY_CLASS) }.getOrNull() ?: run {
            ModuleLog.warn("ZOOM_CENTER_NO_POLICY")
            return
        }
        val avoid = installAvoidHook(target)
        val calc = installCalcLaunchHook(target)
        // 复用小窗任务时系统不一定会再走 calcLaunchBounds；getDefaultLaunchBounds 与
        // layoutLaunchBounds* 也会给出默认（靠右）落点，这里一并接管。
        val layout = installLayoutHooks(target)
        ModuleLog.info("ZOOM_CENTER_INSTALLED_avoid" + avoid + "_calc" + calc + "_layout" + layout)
        // 安装数量为 info 级，诊断模式关闭时由安装汇总合并、不单独输出；缺少方法必须留一条 WARN，
        // 否则用户只看到「居中失效」而日志无任何记录。
        if (avoid == 0) ModuleLog.warn("ZOOM_CENTER_NO_AVOID_METHOD")
        if (calc == 0) ModuleLog.warn("ZOOM_CENTER_NO_CALC_METHOD")
        if (layout == 0) ModuleLog.warn("ZOOM_CENTER_NO_LAYOUT_METHOD")
    }

    /**
     * 复用已有任务 / 新建窗口的「布局落点」出口。
     *
     * 仅在 [ZoomLaunchMoment] 的短时间窗内接管：该时段代表「用户刚从通知/图标打开」，
     * 窗口尚未被移动；超出时间窗（用户拖动后缩放、旋屏重排）一律不变更，避免将用户
     * 摆好的位置拉回中间。
     */
    private fun installLayoutHooks(target: Class<*>): Int {
        var installed = 0
        for (method in target.declaredMethods) {
            if (method.name !in LAYOUT_METHODS) continue
            val rectIndex = method.parameterTypes.indexOfFirst { it == Rect::class.java }
            val returnsRect = method.returnType == Rect::class.java
            if (rectIndex < 0 && !returnsRect) continue
            method.apply { isAccessible = true }
            runCatching {
                module
                    .hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.center.layout." + method.name + "." + installed)
                    .intercept { hookCall ->
                        val proceeded = hookCall.proceed()
                        val rect =
                            if (rectIndex >= 0) {
                                hookCall.getArg(rectIndex) as? Rect
                            } else {
                                proceeded as? Rect
                            }
                        if (rect != null) {
                            runCatching { centerOnLayout(hookCall.thisObject, rect, hookCall.args, method.name) }
                        }
                        proceeded
                    }
                installed++
            }
        }
        return installed
    }

    /** 布局出口的居中：条件比 calcLaunchBounds 更严（必须是一次刚发生的打开）。 */
    private val layoutSkipLogged = HashSet<String>()

    private fun logLayoutSkipOnce(code: String) {
        if (VerboseLog.enabled && layoutSkipLogged.add(code)) {
            ModuleLog.debug(TAG) { code }
        }
    }

    private fun centerOnLayout(
        policy: Any?,
        rect: Rect,
        args: List<Any?>?,
        methodName: String,
    ) {
        if (!centerEnabled()) return
        if (!ZoomLaunchMoment.isRecent()) {
            logLayoutSkipOnce("ZOOM_CENTER_LAYOUT_SKIP_STALE_" + methodName)
            return
        }
        if (rect.width() <= 0 || rect.height() <= 0) return
        if (args.orEmpty().any { it is Int && ZoomCenterGeometry.isSideFlag(it) }) {
            if (VerboseLog.enabled) {
                ModuleLog.debug(TAG) { "ZOOM_CENTER_LAYOUT_SKIP_SIDE_" + methodName }
            }
            return
        }
        val context = screenContext(policy) ?: return
        if (!context.portrait) return
        // 找不到缩放即放弃：按 1 倍计算会将窗口错误地移到屏幕左侧。
        val scale = taskScale(args) ?: run {
            logLayoutSkipOnce("ZOOM_CENTER_LAYOUT_SKIP_NOSCALE_" + methodName)
            return
        }
        val visibleWidth = Math.round(rect.width() * scale)
        if (visibleWidth <= 0) return
        val left = ZoomCenterGeometry.centeredLeft(context.centerX, visibleWidth)
        if (VerboseLog.enabled) {
            ModuleLog.debug(TAG) {
                "ZOOM_CENTER_LAYOUT_SAW_" + methodName + "_flag0_" + rect.left + "->" + left +
                    "_vw" + visibleWidth + "_tw" + rect.width() + "_sw" + context.screenWidth
            }
        }
        if (rect.left == left) return
        val oldLeft = rect.left
        rect.left = left
        rect.right = left + rect.width()
        ModuleLog.info(
            "ZOOM_CENTER_LAYOUT_APPLIED_" + methodName + "_" + oldLeft + "->" + left +
                "_vw" + visibleWidth + "_tw" + rect.width() + "_sw" + context.screenWidth,
        )
    }

    /** 渲染前的窗口缩放：布局宽度 × 该值才是屏幕上可见宽高；参数中找不到时返回 null。 */
    private fun taskScale(args: List<Any?>?): Float? {
        args.orEmpty().forEach { arg ->
            if (arg == null) return@forEach
            // layoutLaunchBounds / updateLaunchBoundsAndCalScale 把缩放作为 Float 参数直接传入。
            if (arg is Float && arg > 0.05f && arg <= 1.05f) return arg
            val direct = OemReflection.callNoArg(arg, "getScale") as? Float
            if (direct != null && direct > 0.05f && direct <= 1.05f) return direct
            val wrapper = OemReflection.callNoArg(arg, "getWrapper")
            val ext = wrapper?.let { OemReflection.callNoArg(it, "getExtImpl") }
            val scale = ext?.let { OemReflection.callNoArg(it, "getScale") } as? Float
            if (scale != null && scale > 0.05f && scale <= 1.05f) return scale
        }
        return null
    }

    /** 还原 avoidOverlappingAreas 推开的位移（已有小窗时的避让）。 */
    private fun installAvoidHook(target: Class<*>): Int {
        var installed = 0
        for (method in target.declaredMethods) {
            if (method.name != AVOID_METHOD) continue
            val rectIndex = method.parameterTypes.indexOfFirst { it == Rect::class.java }
            if (rectIndex < 0) continue
            method.apply { isAccessible = true }
            runCatching {
                module
                    .hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.center." + installed)
                    .intercept { hookCall ->
                        // 仅在"同时只允许一个悬浮小窗"时接管摆放：
                        // 允许多窗口时堆叠会使后续窗口完全不可见，该情况交回系统原生排序。
                        if (!centerEnabled()) return@intercept hookCall.proceed()
                        val rect = hookCall.getArg(rectIndex) as? Rect
                        if (rect == null || rect.width() <= 0 || rect.height() <= 0) {
                            return@intercept hookCall.proceed()
                        }
                        val before = Rect(rect)
                        val proceeded = hookCall.proceed()
                        if (rect.left != before.left || rect.top != before.top ||
                            rect.width() != before.width() || rect.height() != before.height()
                        ) {
                            rect.set(before)
                            if (VerboseLog.enabled) {
                                ModuleLog.debug(TAG) {
                                    "ZOOM_AVOID_SKIPPED_" + before.flattenToString()
                                }
                            }
                        }
                        proceeded
                    }
                installed++
            }
        }
        return installed
    }

    /**
     * 新窗落点：`calcLaunchBounds(Rect, ArrayList, boolean, FlexibleTaskInfo, int)`。
     *
     * 这是启动/迷你转默认等所有"新落点"的公共出口。仅修改此处，不修改
     * `layoutLaunchBounds`（缩放/显示变化重排），避免将用户拖过的位置拉回中间。
     */
    private fun installCalcLaunchHook(target: Class<*>): Int {
        var installed = 0
        for (method in target.declaredMethods) {
            if (method.name != CALC_METHOD) continue
            val types = method.parameterTypes
            if (types.size < 5 || types[0] != Rect::class.java ||
                types[2] != Boolean::class.javaPrimitiveType ||
                types[4] != Int::class.javaPrimitiveType
            ) {
                continue
            }
            method.apply { isAccessible = true }
            runCatching {
                module
                    .hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.center.calc." + installed)
                    .intercept { hookCall ->
                        val proceeded = hookCall.proceed()
                        val rect = hookCall.getArg(0) as? Rect
                        val taskInfo = hookCall.getArg(3)
                        val flag = hookCall.getArg(4) as? Int ?: -1
                        if (rect != null && rect.width() > 0) {
                            val scale = OemReflection.callNoArg(taskInfo, "getScale") as? Float ?: 1f
                            val targetWidth = rect.width()
                            val visibleWidth = Math.round(targetWidth * scale)
                            centerIfNeeded(hookCall.thisObject, rect, visibleWidth, targetWidth, flag)
                        }
                        proceeded
                    }
                installed++
            }
        }
        return installed
    }

    /** 设置条件：模块开着、灵动小窗总闸开着、同时只允许一个小窗。 */
    private fun centerEnabled(): Boolean {
        val settings = configuration.snapshot
        return settings.zoomInteractionActive && settings.zoomMaxWindowCountEffective == 1
    }

    /**
     * 竖屏、未明确要求靠左/靠右时，把落点改成水平居中。
     *
     * 不处理横屏：横屏有单独的「小窗位置」设置与 LandscapeZoomSideHook。
     */
    private fun centerIfNeeded(
        policy: Any?,
        rect: Rect,
        visibleWidth: Int,
        targetWidth: Int,
        flag: Int,
    ) {
        if (!centerEnabled()) return
        if (ZoomCenterGeometry.isSideFlag(flag)) {
            // 明确要求靠边（13/14/22/31）时不接管。该提前返回须留下诊断模式记录，
            // 否则「通知点击后不居中」排查时无任何痕迹。
            if (VerboseLog.enabled) {
                ModuleLog.debug(TAG) { "ZOOM_CENTER_SKIP_SIDE_flag" + flag }
            }
            return
        }
        if (visibleWidth <= 0 || targetWidth <= 0) return
        val context = screenContext(policy) ?: return
        if (!context.portrait) return
        val left = ZoomCenterGeometry.centeredLeft(context.centerX, visibleWidth)
        val right = ZoomCenterGeometry.centeredRight(left, targetWidth)
        if (rect.left == left && rect.right == right) return
        val oldLeft = rect.left
        rect.left = left
        rect.right = right
        // 前几条以 INFO 记录，便于非诊断模式用户反馈「是否生效」；之后降为 debug。
        val index = applied.incrementAndGet()
        if (index <= APPLIED_INFO_LIMIT) {
            ModuleLog.info(
                "ZOOM_CENTER_APPLIED_flag" + flag + "_" + oldLeft + "->" + left +
                    "_vw" + visibleWidth + "_tw" + targetWidth + "_sw" + context.screenWidth,
            )
        } else {
            ModuleLog.debug(TAG) {
                "ZOOM_CENTER_APPLIED_flag" + flag + "_" + oldLeft + "->" + left
            }
        }
    }

    /** 策略对象上的屏幕上下文：居中基准与是否竖屏。 */
    private fun screenContext(policy: Any?): ScreenContext? {
        val windowBounds = OemReflection.readField(policy, "mWindowBounds") as? Rect
        return if (windowBounds != null && windowBounds.width() > 0 && windowBounds.height() > 0) {
            ScreenContext(
                centerX = windowBounds.centerX(),
                screenWidth = windowBounds.width(),
                portrait = windowBounds.height() > windowBounds.width(),
            )
        } else {
            val width = OemReflection.readField(policy, "mScreenWidth") as? Int ?: return null
            val height = OemReflection.readField(policy, "mScreenHeight") as? Int ?: return null
            ScreenContext(centerX = width / 2, screenWidth = width, portrait = height > width)
        }
    }

    private data class ScreenContext(
        val centerX: Int,
        val screenWidth: Int,
        val portrait: Boolean,
    )

    private companion object {
        const val TAG = ModuleLog.TAG
        const val POLICY_CLASS = "com.android.server.wm.OplusFlexibleTaskLayoutPolicy"
        const val AVOID_METHOD = "avoidOverlappingAreas"
        const val CALC_METHOD = "calcLaunchBounds"
        const val APPLIED_INFO_LIMIT = 8

        /**
         * 复用小窗任务时的落点出口。
         *
         * 除与 LandscapeZoomSideHook 同一组的三个布局方法外，还包含最终将 Rect 交给
         * 任务/控制器的 `setLaunchBounds`（两个重载）：21:13 的日志中第三次点击
         * 既无 calcLaunchBounds 也无布局日志，最终 bounds 却为系统默认的 168，
         * 说明落点直至最后一步才确定。
         */
        val LAYOUT_METHODS =
            setOf(
                "getDefaultLaunchBounds",
                "layoutLaunchBounds",
                "layoutLaunchBoundsWhenDisplayChanged",
                "setLaunchBounds",
                "calDefaultLaunchBounds",
                "updateLaunchBoundsAndCalScale",
            )
    }
}

/**
 * 小窗位置：横屏时将系统计算出的落点固定到屏幕左侧或右侧。
 *
 * 落点由 OplusFlexibleTaskLayoutPolicy 计算（calcLaunchBounds / layoutLaunchBounds /
 * layoutLaunchBoundsWhenDisplayChanged）；此处仅改写计算完成后 Rect 的横向位置，
 * 宽高、比例、动画均不变。
 *
 * 屏幕范围取策略对象自己的 mScreenWidth / mScreenHeight / mWindowBounds：
 * 候选区列表经常为空（无其它窗口时系统直接采用默认落点），据其判断横屏与边界不可靠。
 * 仅在横屏（宽 > 高）接管；「跟随系统」时整段逻辑不执行。每条提前返回路径均留一行诊断。
 */
internal class LandscapeZoomSideHook(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    private val handler = Handler(Looper.getMainLooper())
    private val reported = HashSet<String>()
    /** 密度现取：安装期缓存会在显示大小变更后漂移贴边间隙的 dp 折算。 */
    private val density: Float
        get() = android.content.res.Resources.getSystem().displayMetrics.density

    fun install(classLoader: ClassLoader) {
        val cls = runCatching { classLoader.loadClass(LAYOUT_POLICY_CLASS) }.getOrNull()
        if (cls == null) {
            ModuleLog.warn("ZOOM_SIDE_NO_CLASS", null)
            return
        }
        val methods =
            cls.declaredMethods.filter { method ->
                PLACEMENT_METHODS.contains(method.name) &&
                    method.parameterTypes.any { it == Rect::class.java }
            }
        if (methods.isEmpty()) {
            ModuleLog.warn("ZOOM_SIDE_NO_METHOD", null)
            return
        }
        methods.forEach { method ->
            runCatching {
                method.apply { isAccessible = true }
                module
                    .hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.zoom_side." + method.name + "." + method.parameterCount)
                    .intercept { hookCall ->
                        val proceeded = hookCall.proceed()
                        runCatching { apply(hookCall.thisObject, hookCall.args, method.name) }
                        proceeded
                    }
            }.onFailure { ModuleLog.warn("ZOOM_SIDE_HOOK_FAILED_" + method.name, it) }
        }
        ModuleLog.info("ZOOM_SIDE_HOOK_INSTALLED_" + methods.size)
    }

    /** 窗口显示缩放：布局尺寸 × 缩放值才是屏幕上可见宽高。取不到时按 1 处理。 */
    private fun taskScale(args: List<Any?>?): Float {
        args.orEmpty().forEach { arg ->
            if (arg == null) return@forEach
            val direct = OemReflection.callNoArg(arg, "getScale") as? Float
            if (direct != null && direct > 0.05f && direct <= 1.05f) return direct
            val wrapper = OemReflection.callNoArg(arg, "getWrapper")
            val ext = wrapper?.let { OemReflection.callNoArg(it, "getExtImpl") }
            val scale = ext?.let { OemReflection.callNoArg(it, "getScale") } as? Float
            if (scale != null && scale > 0.05f && scale <= 1.05f) return scale
        }
        return 1f
    }

    /** 将目标矩形移至选定一侧；仅在横屏且屏幕参数可用时执行。 */
    private fun apply(policy: Any?, args: List<Any?>?, methodName: String) {
        val snapshot = configuration.snapshot
        if (!snapshot.zoomLandscapeSideActive) {
            report("ZOOM_SIDE_SKIP_INACTIVE_" + snapshot.zoomLandscapeSide.storedValue)
            return
        }
        val side = snapshot.zoomLandscapeSide
        val target = args.orEmpty().firstOrNull { it is Rect } as? Rect
        if (target == null) {
            report("ZOOM_SIDE_SKIP_NO_RECT_" + methodName)
            return
        }
        if (target.width() <= 0) {
            report("ZOOM_SIDE_SKIP_EMPTY_" + methodName)
            return
        }
        val screenW = OemReflection.readField(policy, "mScreenWidth") as? Int ?: 0
        val screenH = OemReflection.readField(policy, "mScreenHeight") as? Int ?: 0
        if (screenW <= 0 || screenH <= 0) {
            report("ZOOM_SIDE_SKIP_NO_SCREEN_" + methodName)
            return
        }
        if (screenW <= screenH) {
            report("ZOOM_SIDE_SKIP_PORTRAIT_" + screenW + "x" + screenH)
            return
        }
        val windowBounds = OemReflection.readField(policy, "mWindowBounds") as? Rect
        val left = windowBounds?.left?.takeIf { it >= 0 && it < screenW } ?: 0
        val right =
            windowBounds?.right?.takeIf { it > left && it <= screenW } ?: screenW
        // 与屏幕边缘保留间隙：紧贴物理边缘时，圆角与阴影会被屏幕边缘裁切。
        val margin = (SIDE_MARGIN_DP * density).toInt()
        // Rect 为**布局尺寸**，窗口还会按 scale 缩小显示；右侧落点必须使用可见宽度，
        // 否则会按布局宽度将窗口推向内侧，距屏幕边缘过远（日志显示差 500+px）。
        val scale = taskScale(args)
        val visibleWidth = (target.width() * scale).toInt().coerceAtLeast(1)
        val x =
            when (side) {
                LandscapeZoomSide.Left -> (left + margin)
                LandscapeZoomSide.Right ->
                    (right - visibleWidth - margin).coerceAtLeast(left)
                LandscapeZoomSide.FollowSystem -> return
            }
        if (target.left == x) {
            report("ZOOM_SIDE_ALREADY_" + side.name + "_x" + x)
            return
        }
        target.offsetTo(x, target.top)
        report("ZOOM_SIDE_APPLIED_" + side.name + "_x" + x + "_w" + screenW + "x" + screenH)
    }

    private fun report(code: String) {
        if (!reported.add(code)) return
        handler.post { ModuleLog.warn(code, null) }
    }

    private companion object {
        const val LAYOUT_POLICY_CLASS = "com.android.server.wm.OplusFlexibleTaskLayoutPolicy"

        /** 贴边时与物理屏幕边缘的间隙（dp）。 */
        const val SIDE_MARGIN_DP = 36f

        val PLACEMENT_METHODS =
            setOf("calcLaunchBounds", "layoutLaunchBounds", "layoutLaunchBoundsWhenDisplayChanged")
    }
}

/**
 * 气泡窗口的触摸区裁成可见圆形。
 *
 * 气泡窗口随气泡缩放同步缩放 92dp 设计尺寸（可见核心半径 29dp），外侧保留阴影、角标与动画余量。
 * WMS 默认按整个窗口矩形做命中测试：点击气泡「附近」会被窗口接收，下层应用收不到；
 * 气泡靠近屏幕边缘时，贴边一侧几乎无法点穿。
 *
 * ColorOS 17 已移除客户端可用的 touchableRegion 链路（WindowState 只认自身
 * mTouchableInsets），因此直接在 WMS 的 WindowState#getTouchableRegion 中改写输出区域：
 * 仅处理标题以 [TITLE_PREFIX] 开头的窗口，其它窗口原样返回。
 *
 * 标题中携带气泡缩放（Bubble notification#0.85），据此换算核心半径：
 * 92dp 设计下核心半径 29dp，另加 8dp 点按余量。
 */
internal class BubbleTouchRegionHook(
    private val module: XposedModule,
) {
    private val reported = AtomicBoolean()

    fun install(classLoader: ClassLoader) {
        val type = runCatching { classLoader.loadClass(WINDOW_STATE_CLASS) }.getOrNull() ?: return
        var installed = 0
        for (method in type.declaredMethods) {
            if (method.name != TOUCHABLE_METHOD) continue
            val types = method.parameterTypes
            if (types.size != 1 || types[0] != Region::class.java) continue
            method.apply { isAccessible = true }
            runCatching {
                module
                    .hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.bubble.touch_region." + installed)
                    .intercept { hookCall ->
                        val proceeded = hookCall.proceed()
                        val region = hookCall.getArg(0) as? Region
                        if (region != null) applyCircle(hookCall.thisObject, region)
                        proceeded
                    }
                installed++
            }.onFailure { ModuleLog.warn("BUBBLE_TOUCH_REGION_HOOK_FAILED", it) }
        }
        if (installed == 0) {
            ModuleLog.warn("BUBBLE_TOUCH_REGION_NO_METHOD")
        } else {
            ModuleLog.info("BUBBLE_TOUCH_REGION_HOOKED_" + installed)
        }
    }

    private fun applyCircle(window: Any?, region: Region) {
        val attrs = OemReflection.readField(window, "mAttrs") as? WindowManager.LayoutParams ?: return
        val title = attrs.title?.toString() ?: return
        // 只认单个气泡；"Bubble notification row"（堆叠行）与 "content"（内容卡）保持原区域。
        if (!title.startsWith(TITLE_PREFIX + "#")) return
        val bounds = Rect()
        region.getBounds(bounds)
        if (bounds.isEmpty) return
        val minSide = Math.min(bounds.width(), bounds.height()).toFloat()
        if (minSide <= 0f) return
        val scale = title.substringAfter('#', "1").toFloatOrNull()?.coerceIn(0.5f, 1.5f) ?: 1f
        val radius = BubbleGeometry.touchRadiusPx(minSide, scale)
        val path = Path().apply {
            addCircle(bounds.exactCenterX(), bounds.exactCenterY(), radius, Path.Direction.CW)
        }
        region.setPath(path, Region(bounds))
        if (reported.compareAndSet(false, true)) {
            ModuleLog.info(
                "BUBBLE_TOUCH_REGION_APPLIED_r" + radius.toInt() +
                    "_w" + bounds.width() + "_scale" + scale,
            )
        }
    }

    private companion object {
        const val WINDOW_STATE_CLASS = "com.android.server.wm.WindowState"
        const val TOUCHABLE_METHOD = "getTouchableRegion"
        const val TITLE_PREFIX = "Bubble notification"
    }
}

/**
 * 小窗默认落点的水平居中换算（纯数值，可单测）。
 *
 * ColorOS 的 launch bounds 取「缩放前」矩形：可见宽度为
 * `rect.width * scale`，起点仍为 rect.left。系统居中分支使用
 * `left = displayCenterX - visibleWidth / 2`、`right = left + targetWidth`，
 * 此处保持一致，仅计算水平位置。
 */
internal object ZoomCenterGeometry {
    /** 系统在明确要求靠边时使用的 flag：13/22 为左，14 为右，31 为其它靠边路径。 */
    val SIDE_FLAGS = intArrayOf(13, 14, 22, 31)

    fun isSideFlag(flag: Int): Boolean = SIDE_FLAGS.contains(flag)

    /** 居中后的左沿；与系统居中分支一致，不做额外 clamp。 */
    fun centeredLeft(displayCenterX: Int, visibleWidth: Int): Int =
        displayCenterX - visibleWidth / 2

    /** 居中后的右沿：系统按「缩放前宽度」计算 right = left + targetWidth。 */
    fun centeredRight(left: Int, targetWidth: Int): Int = left + targetWidth
}

/**
 * 系统设置首页入口。
 *
 * 设置首页是 androidx 偏好树：`res/xml/top_level_settings_oplus.xml` 展开成
 * `PreferenceScreen`，下面挂若干 `SettingsPreferenceCategory`，每类再挂条目。
 * 模块入口作为一条普通偏好插进「OPPO AI」所在的组，外观由系统条目自己的布局决定。
 *
 * 挂点分两层：基类 `PreferenceFragmentCompat` 收不到回调（首页 Fragment 覆盖了生命周期
 * 且不调基类），因此同时按具体类名挂 `OplusTopLevelSettings` 的 `onCreate` /
 * `onCreatePreferences`，在视图创建之前完成插入。
 */
internal class SettingsHookInstaller(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    private val dumped = ConcurrentHashMap.newKeySet<String>()
    private val emitted = AtomicInteger(0)

    fun install(classLoader: ClassLoader) {
        // 首页（设置应用）用 Compat 版基类；自由浮窗设置（com.oplus.pscanvas）用
        // androidx.preference.PreferenceFragment（android.app.Fragment 系），
        // 两个类的方法签名一致，按存在性回退。
        val fragmentClass =
            OemReflection.loadOrNull(classLoader, OemClasses.PREFERENCE_FRAGMENT_COMPAT)
                ?: OemReflection.loadOrNull(classLoader, PREFERENCE_FRAGMENT_LEGACY)
        if (fragmentClass == null) {
            emit("SETTINGS_PROBE_FRAGMENT_CLASS_MISSING")
            return
        }
        emit("SETTINGS_HOOK_ENTER")
        hookLifecycle(fragmentClass, "onCreate", Bundle::class.java, "create")
        hookLifecycle(fragmentClass, "onResume", null, "resume")
        hookCreatePreferences(fragmentClass)
        hookAddPreferencesFromResource(fragmentClass)
        hookConcreteHomeFragment(classLoader)
        hookZoomSettingFragment(classLoader)
        hookOperationRedirect(classLoader)
        emit("SETTINGS_HOOK_DONE")
    }

    /**
     * 在首页 Fragment 自己的生命周期里插入条目。
     *
     * 基类挂点收不到回调：`OplusTopLevelSettings` 覆盖了 `onCreate` / `onCreatePreferences`
     * 且不调用基类实现。若等到 `onResume` 才插入，列表已完成绑定与布局；后插入的条目
     * 可绘制内容却接不到自身点击，命中会落到下一行。
     */
    private fun hookConcreteHomeFragment(fragmentLoader: ClassLoader) {
        val type =
            OemReflection.loadOrNull(fragmentLoader, OemClasses.SETTINGS_HOME_FRAGMENT)
                ?: return emit("SETTINGS_PROBE_HOME_FRAGMENT_MISSING")
        listOf(
            "onCreate" to arrayOf<Class<*>>(Bundle::class.java),
            "onCreatePreferences" to arrayOf<Class<*>>(Bundle::class.java, String::class.java),
        ).forEach { (name, parameters) ->
            val method = OemReflection.findMethod(type, name, *parameters) ?: return@forEach
            runCatching {
                module
                    .hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.settings.entry_before_view_" + name)
                    .intercept { hookCall ->
                        val proceeded = hookCall.proceed()
                        runCatching { handleFragment(hookCall.thisObject) }
                            .onFailure {
                                emit("SETTINGS_ENTRY_INJECT_FAILED_" + it.javaClass.simpleName)
                            }
                        proceeded
                    }
                emit("SETTINGS_HOOK_CONCRETE_" + name)
            }.onFailure {
                emit("SETTINGS_HOOK_CONCRETE_FAIL_" + name + "_" + it.javaClass.simpleName)
            }
        }
    }

    /**
     * 自由浮窗设置页（com.oplus.pscanvas）的偏好 Fragment 是独立实现，
     * 既不继承 Compat 也不继承 legacy 基类，只能对具体类挂钩。
     * 找不到方法就跳过（该页可能改版），不影响其它注入点。
     */
    private fun hookZoomSettingFragment(fragmentLoader: ClassLoader) {
        val type =
            OemReflection.loadOrNull(fragmentLoader, ZOOM_SETTING_FRAGMENT)
                ?: return emit("SETTINGS_PROBE_ZOOM_FRAGMENT_MISSING")
        listOf(
            "onCreate" to arrayOf<Class<*>>(Bundle::class.java),
            "onCreatePreferences" to arrayOf<Class<*>>(
                Bundle::class.java,
                String::class.java,
            ),
            "onCreateView" to arrayOf<Class<*>>(
                android.view.LayoutInflater::class.java,
                android.view.ViewGroup::class.java,
                Bundle::class.java,
            ),
            "onViewCreated" to arrayOf<Class<*>>(
                android.view.View::class.java,
                Bundle::class.java,
            ),
            "onActivityCreated" to arrayOf<Class<*>>(Bundle::class.java),
            "onResume" to arrayOf<Class<*>>(),
        ).forEach { (name, parameters) ->
            val method = OemReflection.findMethod(type, name, *parameters)
            // 厂商自定义实现：偏好树构建完成的时机不确定，每个生命周期点各挂一次；
            // 找不到的方法记录缺失点，避免「静默未挂载」难以排查。
            if (method == null) {
                emit("SETTINGS_PROBE_ZOOM_METHOD_MISSING_" + name)
                return@forEach
            }
            runCatching {
                module
                    .hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.settings.zoom." + name)
                    .intercept { hookCall ->
                        val proceeded = hookCall.proceed()
                        runCatching { handleFragment(hookCall.thisObject) }
                        proceeded
                    }
            }
        }
        emit("SETTINGS_HOOK_ZOOM_DONE")
    }

    private fun hookLifecycle(
        fragmentClass: Class<*>,
        name: String,
        parameterType: Class<*>?,
        idSuffix: String,
    ) {
        val method =
            if (parameterType == null) {
                OemReflection.findMethod(fragmentClass, name)
            } else {
                OemReflection.findMethod(fragmentClass, name, parameterType)
            }
        if (method == null) {
            emit("SETTINGS_PROBE_" + name + "_MISSING")
            return
        }
        runCatching {
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.settings.entry." + idSuffix)
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    runCatching { handleFragment(hookCall.thisObject) }
                        .onFailure { emit("SETTINGS_ENTRY_INJECT_FAILED_" + it.javaClass.simpleName) }
                    proceeded
                }
        }.onFailure { emit("SETTINGS_HOOK_FAILED_" + idSuffix) }
    }

    /** 偏好树在 super 调用里构建完成，因此插桩点取在 proceed 之后。 */
    private fun hookCreatePreferences(fragmentClass: Class<*>) {
        val method =
            OemReflection.findMethod(
                fragmentClass,
                "onCreatePreferences",
                Bundle::class.java,
                String::class.java,
            ) ?: return
        runCatching {
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.settings.probe.create_preferences")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    runCatching { handleFragment(hookCall.thisObject) }
                        .onFailure { emit("SETTINGS_ENTRY_INJECT_FAILED_" + it.javaClass.simpleName) }
                    proceeded
                }
        }.onFailure { emit("SETTINGS_HOOK_FAILED_create_preferences") }
    }

    /** XML 资源名直接给出首页用的是哪一份布局，省去按 key 反推。 */
    private fun hookAddPreferencesFromResource(fragmentClass: Class<*>) {
        val method =
            OemReflection.findMethod(
                fragmentClass,
                "addPreferencesFromResource",
                Int::class.javaObjectType,
            ) ?: return
        runCatching {
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.settings.probe.resource")
                .intercept { hookCall ->
                    val resourceId = hookCall.args.getOrNull(0) as? Int
                    if (resourceId != null) {
                        emit("SETTINGS_XML_" + resourceName(hookCall.thisObject, resourceId))
                    }
                    hookCall.proceed()
                }
        }.onFailure { emit("SETTINGS_HOOK_FAILED_resource") }
    }

    private fun handleFragment(fragment: Any?) {
        val fragmentName = fragment?.javaClass?.name ?: return
        // 偏好树只在诊断模式开启时展开：正常使用时不在设置进程里产生诊断输出。
        if (configuration.snapshot.verboseLogEnabled && dumped.add(fragmentName)) {
            dumpTree(fragment)
        }
    }

    /**
     * 「操作教程」入口改道：该条目点击后进入 OperationActivity（自由浮窗操作引导页）；
     * hook 其 onCreate，改道启动 Free 模块，原引导页不再显示。
     *
     * 页面主体为 COUI 自绘列表，偏好框架仅作外壳（混淆方法表中无 addPreference 链路），
     * 逐条目注入不可行；将「操作教程」作为模块入口是用户选定的方案。
     */
    private fun hookOperationRedirect(fragmentLoader: ClassLoader) {
        val activityClass =
            OemReflection.loadOrNull(fragmentLoader, OPERATION_ACTIVITY_CLASS)
                ?: return emit("SETTINGS_PROBE_OPERATION_ACTIVITY_MISSING")
        val onCreate = OemReflection.findMethod(activityClass, "onCreate", Bundle::class.java)
            ?: return emit("SETTINGS_PROBE_OPERATION_ONCREATE_MISSING")
        runCatching {
            module
                .hook(onCreate)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.settings.zoom.operation_redirect")
                .intercept { hookCall ->
                    val activity = hookCall.thisObject as? android.app.Activity
                    if (activity == null) {
                        // thisObject 非 Activity（不应发生），保守放行原流程。
                        return@intercept hookCall.proceed()
                    }
                    runCatching {
                        val intent = android.content.Intent()
                            .setComponent(
                                android.content.ComponentName(MODULE_PACKAGE, MODULE_ACTIVITY_CLASS),
                            )
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        activity.startActivity(intent)
                        activity.finish()
                    }.onFailure {
                        // 启动失败时不拦截原页面：放行原 onCreate，操作教程保持可用。
                        emit("SETTINGS_OPERATION_REDIRECT_FAILED_" + it.javaClass.simpleName)
                        return@intercept hookCall.proceed()
                    }
                    // 改道后跳过原 onCreate，不构建引导页。
                    null
                }
            emit("SETTINGS_HOOK_OPERATION_REDIRECT_OK")
        }.onFailure { emit("SETTINGS_HOOK_OPERATION_REDIRECT_FAILED_" + it.javaClass.simpleName) }
    }

    private fun resourceName(fragment: Any?, resourceId: Int): String {
        val resources =
            OemReflection.callNoArg(fragment, "getResources") as? android.content.res.Resources
        return resources?.let { runCatching { it.getResourceName(resourceId) }.getOrNull() }
            ?: ("0x" + Integer.toHexString(resourceId))
    }

    private fun dumpTree(fragment: Any?) {
        val screen = OemReflection.callNoArg(fragment, "getPreferenceScreen")
        if (screen == null) {
            emit("SETTINGS_SCREEN_ABSENT_" + shortName(fragment?.javaClass?.name))
            return
        }
        emit("SETTINGS_SCREEN_k" + keyOf(screen))
        walk(screen, 0)
    }

    private fun walk(group: Any?, depth: Int) {
        if (group == null || depth > MAX_DEPTH) return
        val count = OemReflection.callNoArg(group, "getPreferenceCount") as? Int ?: return
        for (index in 0 until count) {
            val child = OemReflection.call(group, "getPreference", index) ?: continue
            emit(
                "SETTINGS_PREF_" + depth +
                    "_k" + keyOf(child) +
                    "_t" + titleOf(child) +
                    "_c" + shortName(child.javaClass.name),
            )
            walk(child, depth + 1)
        }
    }

    private fun keyOf(preference: Any?): String =
        (OemReflection.callNoArg(preference, "getKey") as? String)?.let(::clean) ?: "null"

    private fun titleOf(preference: Any?): String =
        (OemReflection.callNoArg(preference, "getTitle") as? CharSequence)?.let {
            clean(it.toString())
        } ?: "null"

    /** 日志按行写入，标题中的换行会破坏字段解析；统一压为单行并截断。 */
    private fun clean(value: String): String {
        val single = value.replace('\n', ' ').replace('\r', ' ').trim()
        return if (single.length <= MAX_TITLE_LENGTH) single else single.take(MAX_TITLE_LENGTH)
    }

    private fun shortName(className: String?): String =
        className?.substringAfterLast('.') ?: "unknown"

    private fun emit(code: String) {
        if (emitted.incrementAndGet() > MAX_ENTRIES) return
        ModuleLog.info(code)
    }

    private companion object {


        /** 自由浮窗的操作引导页：点「操作教程」进入，hook 其 onCreate 改道。 */
        const val OPERATION_ACTIVITY_CLASS = "com.oplus.flexibletask.setting.OperationActivity"
        const val MODULE_PACKAGE = KnownPackages.MODULE
        const val MODULE_ACTIVITY_CLASS = "$MODULE_PACKAGE.MainActivity"
        /** 自由浮窗设置页的偏好 Fragment（com.oplus.pscanvas，独立实现）。 */
        const val ZOOM_SETTING_FRAGMENT = "com.oplus.flexibletask.setting.fragment.SettingFragment"
        /** pscanvas 侧的老版偏好 Fragment 基类（android.app.Fragment 系）。 */
        const val PREFERENCE_FRAGMENT_LEGACY = "androidx.preference.PreferenceFragment"
        const val MAX_DEPTH = 3
        const val MAX_ENTRIES = 400
        const val MAX_TITLE_LENGTH = 60
    }
}

/**
 * 设置快照的跨进程推送接收器：每个作用域进程只装一份。
 *
 * 集中实现的三点：
 * - **注册时机**：接收器使用 applicationContext，并由 [ScopeRestartInstaller] 在
 *   `Instrumentation.callApplicationOnCreate` 中调用，保证进程早期即可安装——
 *   侧边栏的 `:edgepanel` 等既走不到 install()、也不 bind 服务的子进程因此也能收到推送。
 * - **置位顺序**：仅在注册成功时置位；注册抛异常的进程仍保留下次机会，不会一次性锁死。
 * - **发送方校验**：接收器若为 EXPORTED 且不校验发送方，任意应用发送一条携带
 *   `settings_map` 的广播即可改写这些进程的内存配置。注册时要求发送方持有模块签名级
 *   权限 [PUSH_PERMISSION]，由系统在投递前校验，不依赖 `sentFromUid`；若模块未持有
 *   该权限则退回无权限注册，仍由 [isTrustedSender] 按模块 UID 校验，读不到 UID 时
 *   保持放行（不因无法取得身份而丢弃真实推送）。
 */
internal object SettingsPushRegistrar {
    private val installed = AtomicBoolean(false)

    /**
     * 注册失败 WARN 的一次性去重标记，键为 tag+日志码。
     *
     * 永久失败时调用方的重试循环（如 system_server 的 2s→15s 退避）每轮都会触发同一
     * WARN，不去重约每天刷上万行。每 tag 首次保留 WARN 供诊断，后续重复静默。
     * 必须按 tag 而非进程级共享：侧边栏/桌面/媒体进程同装 SCOPE 与自身 tag
     * （见 ModuleMain 的作用域安装），共享标记会让 SCOPE 先失败吞掉自身 tag 的首次 WARN。
     */
    private val warnedOnce = ConcurrentHashMap<String, AtomicBoolean>()

    /** 同一 tag+日志码只 warn 一次；注册/重试/权限校验逻辑不受影响。 */
    private fun warnOnce(code: String, throwable: Throwable?) {
        if (warnedOnce.getOrPut(code) { AtomicBoolean(false) }.compareAndSet(false, true)) {
            ModuleLog.warn(code, throwable)
        }
    }

    /** 本进程是否已经装好接收器（供需要重试拿 Context 的调用方判断）。 */
    val isRegistered: Boolean get() = installed.get()

    /**
     * 安装一次。传入 null 或不合适的 Context 时不做任何操作，调用方可稍后重试。
     *
     * @param tag 日志前缀，用于区分由哪个作用域注册成功。
     */
    fun install(context: Context?, configuration: ProcessConfiguration, tag: String) {
        if (installed.get()) return
        val host = runCatching { context?.applicationContext ?: context }.getOrNull() ?: return
        synchronized(this) {
            if (installed.get()) return
            val receiver =
                object : BroadcastReceiver() {
                    override fun onReceive(receiverContext: Context?, intent: Intent?) {
                        if (intent?.action != ModulePreferences.ACTION_PINNED_TARGETS_CHANGED) return
                        // sentFromUid 是 BroadcastReceiver 上的方法（发送端已开 shareIdentity）。
                        val senderUid = runCatching { sentFromUid }.getOrNull()
                        if (!isTrustedSender(host, senderUid)) {
                            ModuleLog.info(tag + "_SETTINGS_REJECTED_SENDER")
                            return
                        }
                        val pushed =
                            SettingsBridge.readMap(intent.extras)?.let { map ->
                                runCatching { SettingsBridge.decode(map) }.getOrNull()
                            }
                        if (pushed != null) {
                            configuration.override(pushed)
                        } else {
                            configuration.forceReload()
                        }
                    }
                }
            val registered = registerPushReceiver(host, receiver, tag)
            if (!registered) {
                warnOnce(tag + "_SETTINGS_SYNC_FAILED", null)
                return
            }
            installed.set(true)
            // 注册成功前遗漏的推送不会重放：补读一次磁盘，将内存快照更新至最新。
            runCatching { configuration.forceReload() }
            ModuleLog.info(tag + "_SETTINGS_SYNC_REGISTERED")
        }
    }

    /**
     * 优先以模块签名级权限限制发送方：系统在投递时校验发送方是否持有该权限，
     * 任意第三方应用因此无法靠伪造广播写入内存快照，也不受 `sentFromUid` 取不到的影响。
     * 模块未授予该权限或 ROM 不接受带权限的动态注册时，退回原注册方式保持兼容。
     */
    private fun registerPushReceiver(
        host: Context,
        receiver: BroadcastReceiver,
        tag: String,
    ): Boolean {
        val filter = IntentFilter(ModulePreferences.ACTION_PINNED_TARGETS_CHANGED)
        if (senderPermissionGranted(host)) {
            val restricted =
                runCatching {
                    host.registerReceiver(
                        receiver,
                        filter,
                        PUSH_PERMISSION,
                        null,
                        Context.RECEIVER_EXPORTED,
                    )
                }
            if (restricted.isSuccess) return true
            warnOnce(tag + "_SETTINGS_SYNC_PERMISSION_FALLBACK", restricted.exceptionOrNull())
        }
        return runCatching {
            host.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        }.isSuccess
    }

    /** 模块应用是否已持有清单中声明的签名级推送权限。 */
    private fun senderPermissionGranted(host: Context): Boolean =
        runCatching {
            host.packageManager.checkPermission(
                PUSH_PERMISSION,
                ScopeRestartProtocol.MODULE_PACKAGE,
            ) == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)

    /**
     * 权限层之外的第二道校验：只拒绝**明确来自其它应用**的推送。
     *
     * 日志显示在 SystemUI / 媒体存储 / 侧边栏等进程中，`sentFromUid` 与 UID→包名解析
     * 经常不可用（返回 -1 或空）；严格校验会连同模块应用自身的推送一并拒绝，
     * 表现为「所有开关不再实时」。因此判定口径为：能确认身份且非模块应用才拒绝，
     * 读不到身份一律放行——功能正确性优先于该层纵深防御。
     */
    private fun isTrustedSender(host: Context, senderUid: Int?): Boolean {
        val uid = senderUid ?: return true
        if (uid <= 0) return true
        val packages =
            runCatching { host.packageManager.getPackagesForUid(uid)?.toList() }.getOrNull()
        if (packages.isNullOrEmpty()) return true
        return packages.any { it == ScopeRestartProtocol.MODULE_PACKAGE }
    }

    /** 清单中定义的模块签名级权限（protectionLevel="signature"）。 */
    private const val PUSH_PERMISSION =
        ScopeRestartProtocol.MODULE_PACKAGE + ".permission.REQUEST_ENTRY_CATALOG"
}

/**
 * 安装项的统一执行入口：[installStep] 原样执行安装块；安装块抛出异常时只记录失败码与异常，不向外抛出。
 *
 * 不经此入口的安装项一旦在安装阶段抛出异常，异常会沿安装器的 `install()` 外抛：
 * 同一安装器内其后的安装项全部不安装，日志里也没有对应的失败码可查。
 *
 * 取舍：
 * - 形态取 `inline` 函数，不取安装项列表或包装类。安装块保持原有书写形式
 *   （先构造再安装、多行实参、块前注释），列表化要求逐项改写并调整控制流；
 *   `inline` 把安装块原位展开，不增加对象分配，栈轨迹与就地书写 `try` 一致。
 * - 捕获范围取 [Throwable]。安装阶段的异常既有反射查找失败与 [LinkageError]，
 *   也有挂钩注册、目标方法抛出的运行时异常，按类型逐个列举必然遗漏；
 *   该范围与既有 `runCatching` 包裹的安装项一致。
 * - 失败只经 [ModuleLog.warn] 输出。`warn` 不受「诊断模式」开关影响，
 *   安装阶段并入 `InstallReport` 的失败汇总，失败码即汇总行里的项目名；成功路径不产生日志。
 * - 已自带 `runCatching` 的安装项不套用本入口，同一次失败只保留一条记录。
 *   自带 `try` 的安装函数只处理反射查找失败，挂钩注册抛出的其它异常仍会外抛，
 *   因此这类函数的调用点照常经本入口执行；函数内已处理的异常不会再次抛出，同一次失败同样只记录一次。
 *
 * 失败码沿用既有命名：安装器前缀、安装项、`_FAILED` 或 `_INSTALL_FAILED`，与安装项自身的诊断码相互区分。
 */
internal inline fun installStep(failureCode: String, block: () -> Unit) {
    try {
        block()
    } catch (caught: Throwable) {
        ModuleLog.warn(failureCode, caught)
    }
}

/** ColorOS Quickstep 输入入口；命中角落的指针流从 DOWN 起不再进入系统手势链。 */
@SuppressLint("DiscouragedPrivateApi", "PrivateApi")
internal class LauncherHookInstaller(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    private val gestureEngine = CornerGestureEngine()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val environmentState = ModuleEnvironmentState(configuration) { code, exception ->
        ModuleLog.warn(code, exception)
    }
    /** 环境监听只挂一次；start 本身可重入，瞬时失败后由下次 DOWN 重试。 */
    private var environmentObserversBound = false
    private var activeConfig: CornerGestureConfig? = null
    private var activePointerId = -1
    private var suppressUntilTerminal = false
    private var pilfered = false
    private var inputMonitorField: Field? = null
    private var pilferPointers: ((Any) -> Unit)? = null
    private var lastClaimLogAt = -CLAIM_LOG_INTERVAL_MS
    private var lastPilferFailureAt = -PILFER_FAILURE_LOG_INTERVAL_MS

    private val installationStarted = AtomicBoolean(false)
    private val settingsSyncInstalled = AtomicBoolean(false)
    @Volatile private var recentsWindows: RecentsWindowState? = null

    /** 最近一次挂过返回手势排除区的桌面根视图：设置一变就要按新开关重算一次。 */
    private var backGestureRoot: java.lang.ref.WeakReference<android.view.View>? = null
    private val backGestureObserverBound = AtomicBoolean(false)

    fun install(classLoader: ClassLoader, applicationInfo: ApplicationInfo) {
        if (!installationStarted.compareAndSet(false, true)) return
        val apk = File(applicationInfo.sourceDir)
        val cache = File(applicationInfo.dataDir, "code_cache/free/launcher-symbols")
        val settled = AtomicBoolean(false)
        val executor = Executors.newSingleThreadExecutor { task ->
            Thread(task, "Free-LauncherDex").apply { isDaemon = true }
        }
        val deadline = Runnable {
            if (settled.compareAndSet(false, true)) {
                executor.shutdownNow()
                ModuleLog.warn("LAUNCHER_DEX_RESOLUTION_TIMEOUT")
            }
        }
        // 底角手势支持 ColorOS 15+；桌面返回（返回手势桌面桥）仍仅支持 ColorOS 17+。
        val cornerSupported = ColorOsPlatform.isCornerGestureSupported
        val desktopBackSupported = ColorOsPlatform.isGestureFeaturesSupported
        if (cornerSupported) mainHandler.postDelayed(deadline, RESOLUTION_TIMEOUT_MS)
        // 解析前的事件完整交给桌面；发布 Hook 后也只从下一次 DOWN 开始接管。
        executor.execute {
            if (cornerSupported) {
                try {
                    val resolved = ColorOsLauncherInputTarget.resolve(classLoader, apk, cache) { code, exception ->
                        ModuleLog.forward(if (exception == null) Log.INFO else Log.WARN, code, exception)
                    }
                    mainHandler.post {
                        if (settled.compareAndSet(false, true)) {
                            mainHandler.removeCallbacks(deadline)
                            installResolved(resolved)
                        }
                    }
                } catch (caught: ReflectiveOperationException) {
                    ModuleLog.warn("LAUNCHER_CORNER_INPUT_TARGET_UNAVAILABLE", caught)
                } catch (caught: IOException) {
                    ModuleLog.warn("LAUNCHER_DEX_IO_FAILED", caught)
                } catch (caught: RuntimeException) {
                    ModuleLog.warn("LAUNCHER_DEX_RESOLUTION_FAILED", caught)
                } catch (caught: LinkageError) {
                    ModuleLog.warn("LAUNCHER_CORNER_INPUT_TARGET_LINKAGE_FAILED", caught)
                } finally {
                    mainHandler.post {
                        if (settled.compareAndSet(false, true)) mainHandler.removeCallbacks(deadline)
                    }
                }
            } else {
                ModuleLog.info("LAUNCHER_CORNER_INPUT_SKIPPED_UNSUPPORTED_ROM")
            }
            // 最近任务卡片过滤：与底角手势互不依赖，失败只影响这个开关（非手势功能，不受 17+ 门禁）。
            runCatching { installRecentsCardFilter(apk, classLoader) }
                .onFailure { ModuleLog.warn("LAUNCHER_RECENTS_FILTER_FAILED", it as? RuntimeException) }
        }
        // 这里只跑这一项任务，跑完线程即退出，不留线程池也不做重试。
        executor.shutdown()
        // 桌面返回：允许系统侧滑手势在桌面生效，从而显示系统原生的侧滑预览。
        // 只去掉桌面根视图的全屏手势排除，不改动任何触摸事件与返回键路径。
        if (desktopBackSupported) {
            runCatching { installDesktopBackGestureBridge(classLoader) }
                .onFailure { ModuleLog.warn("LAUNCHER_BACK_EXCLUSION_HOOK_FAILED", it as? RuntimeException) }
        } else {
            ModuleLog.info("LAUNCHER_BACK_EXCLUSION_SKIPPED_UNSUPPORTED_ROM")
        }
    }

    /**
     * 桌面返回开启时，撤掉桌面根视图发布的「全屏系统手势排除区」。
     *
     * ColorOS 桌面在正常主屏状态会调用 OplusLauncherRootView.setDisallowBackGesture
     * 将整块根视图排除在系统手势之外；SystemUI 的侧滑检测据此拒绝整条边缘手势，
     * 因此桌面上既无系统预览也不会开始返回手势。此处仅在模块「桌面返回」生效时
     * 清空排除区，由 SystemUI 自行绘制原生侧滑预览；桌面返回动作仍由 system_server
     * 输入监视器判定与执行，SystemUI 侧仅负责预览与方向提示，不重复触发动作。
     */
    private fun installDesktopBackGestureBridge(classLoader: ClassLoader) {
        // 桌面返回属于系统手势功能，仅支持 ColorOS 17+。
        if (!ColorOsPlatform.isGestureFeaturesSupported) {
            ModuleLog.info("LAUNCHER_BACK_EXCLUSION_SKIPPED_UNSUPPORTED_ROM")
            return
        }
        val oplusRootClass =
            runCatching { classLoader.loadClass("com.android.launcher3.OplusLauncherRootView") }.getOrNull()
        val rootClass =
            oplusRootClass
                ?: runCatching { classLoader.loadClass("com.android.launcher3.LauncherRootView") }.getOrNull()
                ?: run {
                    ModuleLog.warn("LAUNCHER_BACK_EXCLUSION_TARGET_UNAVAILABLE", null)
                    return
                }
        val setDisallowMethod =
            runCatching {
                rootClass
                    .getDeclaredMethod("setDisallowBackGesture", Boolean::class.javaPrimitiveType)
                    .apply { isAccessible = true }
            }.getOrNull()
        if (setDisallowMethod == null) {
            ModuleLog.warn("LAUNCHER_BACK_EXCLUSION_METHOD_UNAVAILABLE", null)
            return
        }
        val updateMethod =
            oplusRootClass?.let { cls ->
                runCatching {
                    cls.getDeclaredMethod("updateSystemGestureExclusionRects").apply { isAccessible = true }
                }.getOrNull()
            }
        if (updateMethod != null) {
            runCatching {
                module
                    .hook(updateMethod)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.launcher.back_exclusion_update")
                    .intercept { hookCall ->
                        val proceeded = hookCall.proceed()
                        val view = hookCall.thisObject as? View ?: return@intercept proceeded
                        if (desktopBackExclusionAllowed(view)) {
                            runCatching { view.setSystemGestureExclusionRects(emptyList()) }
                        }
                        proceeded
                    }
            }.onFailure { ModuleLog.warn("LAUNCHER_BACK_EXCLUSION_UPDATE_HOOK_FAILED", it) }
        }
        module
            .hook(setDisallowMethod)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.launcher.back_exclusion_state")
            .intercept { hookCall ->
                val proceeded = hookCall.proceed()
                val view = hookCall.thisObject as? View ?: return@intercept proceeded
                runCatching {
                    backGestureRoot = java.lang.ref.WeakReference(view)
                    // 桌面进程尽早挂上设置同步：切回桌面时才能拿到最新的「桌面返回」开关。
                    installSettingsSync(view.context)
                    applyLauncherBackExclusion(view)
                }.onFailure { ModuleLog.warn("LAUNCHER_BACK_EXCLUSION_APPLY_FAILED", it as? RuntimeException) }
                proceeded
            }
        ModuleLog.info("LAUNCHER_BACK_EXCLUSION_HOOK_INSTALLED")
    }

    /** 桌面返回生效且当前不是「启动过渡期强制隐藏返回」时才撤掉排除区。 */
    private fun desktopBackExclusionAllowed(view: View): Boolean {
        val settings = configuration.snapshot
        if (!ColorOsPlatform.isColorOs17OrNewer) return false
        if (!settings.predictiveBackDesktopEffective) return false
        val forceHide = OemReflection.readField(view, "mForceHideBackArrow") as? Boolean ?: false
        return !forceHide
    }

    /**
     * 按桌面根视图当前状态与模块开关设置排除区。
     *
     * 桌面开启支持时清空排除区；关闭时按桌面自身维护的 mLastBackGestureState 与
     * mSystemGestureSettings 还原原有的整屏/双边距排除区。桌面调用可能因状态未变
     * 提前返回，因此此处不能依赖其内部再次调用刷新方法。
     */
    private fun applyLauncherBackExclusion(view: View) {
        if (desktopBackExclusionAllowed(view)) {
            view.setSystemGestureExclusionRects(emptyList())
            return
        }
        val lastState = OemReflection.readField(view, "mLastBackGestureState") as? Boolean
        if (lastState == false) {
            view.setSystemGestureExclusionRects(emptyList())
            return
        }
        if (lastState == null) {
            val disallow = OemReflection.readField(view, "mDisallowBackGesture") as? Boolean ?: false
            val forceHide = OemReflection.readField(view, "mForceHideBackArrow") as? Boolean ?: false
            view.setSystemGestureExclusionRects(
                if (disallow || forceHide) fullScreenRect(view) else emptyList(),
            )
            return
        }
        val systemGestureSettings = OemReflection.readField(view, "mSystemGestureSettings") as? Int ?: 3
        val staticFieldName =
            if (systemGestureSettings != 3) "SYSTEM_GESTURE_EXCLUSION_RECT" else "GESTURE_EXCLUSION_RECT"
        val rects = launcherExclusionRects(view, staticFieldName) ?: fullScreenRect(view)
        view.setSystemGestureExclusionRects(rects)
    }

    @Suppress("UNCHECKED_CAST")
    private fun launcherExclusionRects(view: View, fieldName: String): List<android.graphics.Rect>? {
        var type: Class<*>? = view.javaClass
        while (type != null && type != View::class.java) {
            val current: Class<*> = type
            val field = runCatching { current.getDeclaredField(fieldName) }.getOrNull()
            if (field != null) {
                field.isAccessible = true
                return runCatching { field.get(null) as? List<android.graphics.Rect> }.getOrNull()
            }
            type = current.superclass
        }
        return null
    }

    private fun fullScreenRect(view: View): List<android.graphics.Rect> =
        listOf(android.graphics.Rect(0, 0, view.width, view.height))

    /** 两个入口只装其一。当前 View 有独立重载证据时才主动刷新，永不保存或重播历史任务列表。 */
    private fun installRecentsCardFilter(apk: File, classLoader: ClassLoader) {
        try {
            val target = RecentsFilterQuery.resolve(classLoader, apk)
            val reader = RecentsCardReader()
            var currentView: WeakReference<View>? = null
            var refreshFailed = false
            val refresh = Runnable {
                if (refreshFailed) return@Runnable
                val view = currentView?.get()?.takeIf { it.isAttachedToWindow } ?: return@Runnable
                runCatching { target.refresh?.refresh(view) }
                    .onFailure {
                        refreshFailed = true
                        ModuleLog.warn("LAUNCHER_RECENTS_REFRESH_FAILED", null)
                    }
            }
            val windows = RecentsWindowState(configuration) {
                if (target.refresh != null) {
                    mainHandler.removeCallbacks(refresh)
                    mainHandler.post(refresh)
                }
            }
            module.hook(target.method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.launcher.recents_hide")
                .intercept { hookCall ->
                    if (target.viewBinding) {
                        val view = hookCall.thisObject as? View ?: return@intercept hookCall.proceed()
                        if (Looper.myLooper() != Looper.getMainLooper()) return@intercept hookCall.proceed()
                        if (currentView?.get() !== view) currentView = WeakReference(view)
                        if (!configuration.snapshot.hideZoomInRecentsEffective) return@intercept hookCall.proceed()
                        val source = hookCall.getArg(0) as? List<*> ?: return@intercept hookCall.proceed()
                        val visible = runCatching {
                            RecentsCardRules.visibleCards(source, true, windows.current(), reader::keys)
                        }.getOrNull()
                        if (visible == null || visible === source) hookCall.proceed()
                        else hookCall.proceed(arrayOf<Any?>(visible))
                    } else {
                        val result = hookCall.proceed()
                        if (result != false || !configuration.snapshot.hideZoomInRecentsEffective) return@intercept result
                        val hidden = runCatching {
                            val live = windows.current()
                            if (live != null && live.isEmpty()) return@runCatching false
                            val members = reader.members(hookCall.getArg(2))
                            if (live != null) {
                                RecentsCardRules.hideGroup(members.map(reader::key), live)
                            } else {
                                // 只允许本次新取的 Shell TaskInfo 作为降级证据，不使用缓存 TaskKey 的旧形态。
                                members.isNotEmpty() && members.all { task ->
                                    task is android.app.TaskInfo && reader.key(task) != null &&
                                        RecentsCardRules.isSmallWindowTask(taskWindowSnapshot(task))
                                }
                            }
                        }.getOrDefault(false)
                        if (hidden) true else result
                    }
                }
            windows.start()
            recentsWindows = windows
            if (target.viewBinding) ModuleLog.info("LAUNCHER_RECENTS_VIEW_BINDING")
            if (target.refresh == null) ModuleLog.info("LAUNCHER_RECENTS_NATURAL_RELOAD_ONLY")
            ModuleLog.info("LAUNCHER_RECENTS_FILTER_HOOK_INSTALLED")
        } catch (caught: ReflectiveOperationException) {
            ModuleLog.warn("LAUNCHER_RECENTS_FILTER_UNAVAILABLE", caught)
        } catch (caught: IOException) {
            ModuleLog.warn("LAUNCHER_RECENTS_FILTER_FAILED", caught)
        } catch (caught: LinkageError) {
            ModuleLog.warn("LAUNCHER_RECENTS_FILTER_LINKAGE_FAILED", caught)
        } catch (caught: RuntimeException) {
            ModuleLog.warn("LAUNCHER_RECENTS_FILTER_FAILED", caught)
        }
    }

    private fun taskWindowSnapshot(taskInfo: android.app.TaskInfo): RecentsCardRules.TaskWindowSnapshot {
        val mode = runCatching {
            taskInfo.javaClass.getMethod("getWindowingMode").invoke(taskInfo) as? Int
        }.getOrNull() ?: 0
        val configuration =
            OemReflection.readField(taskInfo, "configuration") as? android.content.res.Configuration
        val window = OemReflection.readField(configuration, "windowConfiguration")
        val bounds = rectOf(window, "getBounds")
        val max = rectOf(window, "getMaxBounds")
        return RecentsCardRules.TaskWindowSnapshot(
            windowingMode = mode,
            boundsWidth = bounds?.width() ?: 0,
            boundsHeight = bounds?.height() ?: 0,
            maxWidth = max?.width() ?: 0,
            maxHeight = max?.height() ?: 0,
            flexibleState = flexibleState(taskInfo),
        )
    }

    private fun rectOf(owner: Any?, method: String): android.graphics.Rect? = runCatching {
        val target = owner ?: return null
        target.javaClass.getMethod(method).invoke(target) as? android.graphics.Rect
    }.getOrNull()

    /** 厂商加在 TaskInfo extras 里的窗口形态；读不到返回 null。 */
    private fun flexibleState(taskInfo: android.app.TaskInfo): Int? = runCatching {
        val bundle = OemReflection.readField(taskInfo, "mOplusExtraBundle") as? Bundle ?: return null
        if (!bundle.containsKey(RecentsCardRules.KEY_FLEXIBLE_STATE)) return null
        bundle.getInt(RecentsCardRules.KEY_FLEXIBLE_STATE)
    }.getOrNull()

    private fun installResolved(target: ColorOsLauncherInputTarget) {
        try {
            inputMonitorField = target.monitorField
            pilferPointers = { wrapper ->
                try {
                    target.pilferMethod.invoke(wrapper)
                } catch (caught: InvocationTargetException) {
                    throw caught.targetException
                }
            }
            module
                .hook(target.inputMethod)
                .setPriority(XposedInterface.PRIORITY_HIGHEST)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.launcher.corner_input_owner")
                .intercept { hookCall ->
                    val motion = hookCall.getArg(0) as? MotionEvent
                        ?: return@intercept hookCall.proceed()
                    val hostContext = hookCall.thisObject as? Context
                        ?: return@intercept hookCall.proceed()
                    // 已校验的桌面入口在底角功能关闭时也接收 DOWN。只预取，不改事件与原手势判定。
                    if (motion.actionMasked == MotionEvent.ACTION_DOWN) {
                        runCatching { recentsWindows?.prefetchOnDown(hostContext, motion) }
                    }
                    if (shouldSuppress(hostContext, motion)) {
                        null
                    } else {
                        hookCall.proceed()
                    }
                }
            ModuleLog.info("LAUNCHER_CORNER_INPUT_HOOK_INSTALLED")
        } catch (caught: IllegalArgumentException) {
            ModuleLog.warn("LAUNCHER_CORNER_INPUT_HOOK_REJECTED", caught)
        } catch (caught: LinkageError) {
            ModuleLog.warn("LAUNCHER_CORNER_INPUT_TARGET_LINKAGE_FAILED", caught)
        }
    }

    private fun shouldSuppress(owner: Context, event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            resetStream()
            val config = createEligibleConfig(owner, event) ?: return false
            activePointerId = event.getPointerId(0)
            gestureEngine.down(activePointerId, event.rawX, event.rawY, config)
            if (gestureEngine.phase == GesturePhase.Armed) {
                activeConfig = config
                suppressUntilTerminal = true
                return true
            }
            resetStream()
            return false
        }
        if (!suppressUntilTerminal) return false

        if (!environmentState.isGestureAllowed()) cancelClaim()

        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val config = activeConfig
                val pointerIndex = event.findPointerIndex(activePointerId)
                if (config != null && pointerIndex >= 0) {
                    val action =
                        gestureEngine.move(
                            pointerId = activePointerId,
                            pointerCount = event.pointerCount,
                            x = event.getRawX(pointerIndex),
                            y = event.getRawY(pointerIndex),
                            config = config,
                        )
                    // 只接管已识别的斜向角区手势，普通点击、水平拖动和系统上滑不抢流。
                    if (!pilfered && event.pointerCount == 1 && action is GestureAction.Activate) {
                        pilfered = forcePilferPointers(owner)
                        if (pilfered) logClaimed()
                    }
                } else {
                    gestureEngine.cancel()
                }
            }

            MotionEvent.ACTION_POINTER_DOWN -> cancelClaim()

            MotionEvent.ACTION_UP -> {
                gestureEngine.up(event.getPointerId(event.actionIndex))
                resetStream()
            }

            MotionEvent.ACTION_CANCEL -> resetStream()

            else -> Unit
        }
        return true
    }

    private fun createEligibleConfig(
        owner: Context,
        event: MotionEvent,
    ): CornerGestureConfig? {
        if (event.actionMasked != MotionEvent.ACTION_DOWN) return null
        // 无条件挂载设置通道：若仅在「模块未启用」时注册广播接收器，桌面进程
        // 开启模块时将收不到后续设置推送；关闭「启用交互」后
        // 仍持有启动时的旧快照继续抢占底角输入。方法内部具备幂等保护，重复调用无额外代价。
        // 底角手势支持 ColorOS 15+。
        if (!ColorOsPlatform.isCornerGestureSupported) return null
        installSettingsSync(owner)
        val settings = configuration.snapshot
        if (!settings.enabled) return null
        // 「启用交互」关闭即整套底角手势关闭：桌面侧也不再接管上滑与菜单呼出。
        if (!settings.cornerInteractionActive || !configuration.isAvailable) return null
        if (!event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN)) return null
        val singleFinger = event.pointerCount == 1 && event.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER
        if (!singleFinger) return null
        startEnvironment(owner)
        if (!environmentState.isGestureAllowed(refreshKeyguard = true)) return null

        val metrics = owner.resources.displayMetrics
        val width = metrics.widthPixels.toFloat()
        val height = metrics.heightPixels.toFloat()
        if (width <= 0f || height <= 0f) return null
        return AdaptiveCornerGestureConfig.create(
            displayWidth = width,
            displayHeight = height,
            touchSlop = ViewConfiguration.get(owner).scaledTouchSlop.toFloat(),
            density = metrics.density,
            triggerRangeDp = settings.cornerTriggerRangeDp,
            leftEnabled = settings.leftCornerEnabled,
            rightEnabled = settings.rightCornerEnabled,
        ).takeIf { config ->
            CornerTriggerRegion.detectSide(
                x = event.rawX,
                y = event.rawY,
                displayWidth = config.displayWidth,
                displayHeight = config.displayHeight,
                radius = config.triggerRadius,
                leftEnabled = config.leftEnabled,
                rightEnabled = config.rightEnabled,
            ) != null
        }
    }

    private fun resetStream() {
        gestureEngine.cancel()
        activeConfig = null
        activePointerId = -1
        suppressUntilTerminal = false
        pilfered = false
    }

    private fun startEnvironment(owner: Context) {
        val start = {
            // start 可重入：已运行直接返回；瞬时失败时内部已回滚 running，
            // 下次 DOWN 再试，不得一次失败后永久 ENV_UNAVAILABLE。
            environmentState.start(owner)
            if (!environmentObserversBound) {
                environmentObserversBound = true
                environmentState.observe {
                    if (!environmentState.isGestureAllowed()) cancelClaim()
                }
                configuration.observe {
                    mainHandler.post {
                        // 环境不允许或「启用交互」已关闭时，须立即放弃已接管的事件流。
                        if (!environmentState.isGestureAllowed() ||
                            !configuration.snapshot.cornerInteractionActive
                        ) {
                            cancelClaim()
                        }
                    }
                }
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) start() else mainHandler.post { start() }
    }

    private fun cancelClaim() {
        gestureEngine.cancel()
        activeConfig = null
        // 已拦截 DOWN 的旧事件流继续收尾，不得将缺少 DOWN 的 MOVE/UP 交回桌面。
    }

    private fun forcePilferPointers(owner: Context): Boolean {
        return try {
            val monitor = inputMonitorField?.get(owner) ?: return false
            val pilfer = pilferPointers ?: return false
            pilfer(monitor)
            true
        } catch (caught: ReflectiveOperationException) {
            logPilferFailure(caught)
            false
        } catch (caught: RuntimeException) {
            logPilferFailure(caught)
            false
        }
    }

    private fun logPilferFailure(exception: Throwable) {
        val timestamp = SystemClock.uptimeMillis()
        if (timestamp - lastPilferFailureAt < PILFER_FAILURE_LOG_INTERVAL_MS) return
        lastPilferFailureAt = timestamp
        ModuleLog.warn("LAUNCHER_CORNER_INPUT_PILFER_FAILED", exception)
    }

    private fun logClaimed() {
        val timestamp = SystemClock.uptimeMillis()
        if (timestamp - lastClaimLogAt < CLAIM_LOG_INTERVAL_MS) return
        lastClaimLogAt = timestamp
        ModuleLog.info("LAUNCHER_CORNER_INPUT_CLAIMED")
    }

    /**
     * 接收模块应用的设置变更广播并重读远程偏好。
     *
     * 桌面进程仅在底角按下时读取设置；不重读将一直持有开机时的快照。
     * 广播中的整份快照由 SystemUI / 侧边栏等已校验身份的作用域进程消费。
     */
    /**
     * 设置同步：统一入口负责注册时机、幂等与发送方校验。
     *
     * 这里保留一个本地标记，只用来避免每次触摸都重复调用（注册本身也是幂等的）。
     */
    private fun installSettingsSync(context: android.content.Context) {
        if (settingsSyncInstalled.compareAndSet(false, true)) {
            // 「桌面返回」等开关仅影响排除区，桌面自身不会因此重新计算：
            // 快照变更后即按新开关重算最近的根视图，无需等待下次回到桌面。
            backGestureObserverBound.set(true)
            configuration.observe { _ ->
                mainHandler.post {
                    val view = backGestureRoot?.get() ?: return@post
                    runCatching { applyLauncherBackExclusion(view) }
                        .onFailure {
                            ModuleLog.warn("LAUNCHER_BACK_EXCLUSION_REFRESH_FAILED", it as? RuntimeException)
                        }
                }
            }
        }
        SettingsPushRegistrar.install(context, configuration, "LAUNCHER")
    }

    private companion object {

        const val RESOLUTION_TIMEOUT_MS = 10_000L
        const val CLAIM_LOG_INTERVAL_MS = 2_000L
        const val PILFER_FAILURE_LOG_INTERVAL_MS = 10_000L
    }

}

/** 仅注入侧栏 UI 进程：服务方法照常执行一次，应用与工具仍由原厂路由拉起。 */
internal class SidebarHookInstaller(private val module: XposedModule, private val configuration: ProcessConfiguration) {
    private var endpoint: ColorOsAllAppsEndpoint? = null

    @Volatile
    private var visualTarget: ColorOsSidebarVisualTarget? = null
    /** 异步能力解析是否已有结果（成功或确定失败）；false 表示仍可等待。 */
    @Volatile
    private var visualTargetSettled = false
    private val resolutionStarted = AtomicBoolean(false)

    /**
     * 工具区统一启动抓取（侧边栏进程）。
     *
     * 拦截工具 handle() 发出的所有 Context 启动调用（Activity / 前台服务 / 普通服务），
     * 将原始 Intent 交给 system_server 的 [ToolLaunchDispatcher] 统一打补丁并代发；
     * 不按工具类名或 alias 维护白名单。AppPlatformUtils.m(Intent) 在侧边栏进程内
     * 走 Epona/OplusActivityManager（不经过 ContextImpl），单独挂载同一转发。
     *
     * 只处理包名为侧边栏的 Context、排除自引用和中继自身；无可用 Context 或发送失败时
     * 全部 proceed 原厂路径。模块关闭时完全不接管。
     */
    private fun installToolLaunchRelay(loader: ClassLoader, auto: SidebarAutoMapResult?) {
        var installed = 0
        val contextImpl =
            runCatching { Class.forName("android.app.ContextImpl") }.getOrNull()
        if (contextImpl != null) {
            installed += hookSidebarContextMethod(
                contextImpl,
                "startForegroundService",
                ToolLaunchPolicy.Kind.FOREGROUND_SERVICE,
            )
            installed += hookSidebarContextMethod(contextImpl, "startService", ToolLaunchPolicy.Kind.SERVICE)
            installed += hookSidebarContextMethod(contextImpl, "startActivity", ToolLaunchPolicy.Kind.ACTIVITY)
            installed += hookSidebarContextMethod(
                contextImpl,
                "startActivity",
                ToolLaunchPolicy.Kind.ACTIVITY,
                android.os.Bundle::class.java,
            )
        } else {
            log(Log.WARN, "SIDEBAR_TOOL_LAUNCH_CONTEXT_IMPL_UNAVAILABLE", null)
        }
        installed += hookSidebarAppPlatform(loader, auto)
        if (installed > 0) {
            log(Log.INFO, "SIDEBAR_TOOL_LAUNCH_RELAY_INSTALLED_" + installed, null)
        } else {
            log(Log.WARN, "SIDEBAR_TOOL_LAUNCH_RELAY_NONE", null)
        }
    }

    private fun hookSidebarContextMethod(
        contextImpl: Class<*>,
        methodName: String,
        kind: ToolLaunchPolicy.Kind,
        vararg extraParams: Class<*>,
    ): Int {
        val params = arrayOf<Class<*>>(Intent::class.java) + extraParams
        val method =
            runCatching { contextImpl.getDeclaredMethod(methodName, *params) }.getOrNull() ?: run {
                log(Log.WARN, "SIDEBAR_TOOL_LAUNCH_METHOD_MISSING_" + methodName + "_" + params.size, null)
                return 0
            }
        return runCatching {
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.sidebar.tool_launch." + methodName + "." + params.size)
                .intercept { hookCall ->
                    if (!configuration.snapshot.morePanelBridgeActive) {
                        return@intercept hookCall.proceed()
                    }
                    val context = hookCall.thisObject as? android.content.Context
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
                    val code = relayLabel(facts)
                    if (ToolLaunchRelay.relayFromSidebar(context, kind, intent, code)) {
                        null
                    } else {
                        hookCall.proceed()
                    }
                }
            1
        }.getOrElse {
            log(Log.WARN, "SIDEBAR_TOOL_LAUNCH_HOOK_FAILED_" + methodName, it)
            0
        }
    }

    /** 侧边栏进程里 AppPlatformUtils.m(Intent) 走 Epona，不经过 ContextImpl，单独挂同一个转发。 */
    private fun hookSidebarAppPlatform(loader: ClassLoader, auto: SidebarAutoMapResult?): Int {
        val resolved = auto ?: return 0
        val platformName = resolved.appPlatformClass?.let { panelClassName(it) } ?: return 0
        val launchName = resolved.appPlatformLaunch ?: return 0
        val platformClass = runCatching { loader.loadClass(platformName) }.getOrNull() ?: return 0
        val method =
            runCatching { platformClass.getDeclaredMethod(launchName, Intent::class.java) }
                .getOrNull()
                ?: platformClass.declaredMethods.firstOrNull { m ->
                    m.name == launchName && m.parameterCount == 1 &&
                        m.parameterTypes[0] == Intent::class.java
                }
                ?: return 0
        method.apply { isAccessible = true }
        return runCatching {
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.sidebar.tool_launch.appplatform")
                .intercept { hookCall ->
                    if (!configuration.snapshot.morePanelBridgeActive) {
                        return@intercept hookCall.proceed()
                    }
                    val intent = hookCall.getArg(0) as? Intent
                    if (intent == null) return@intercept hookCall.proceed()
                    val facts = ToolLaunchRelay.facts(intent, ToolLaunchPolicy.Kind.ACTIVITY)
                    if (!ToolLaunchPolicy.shouldCapture(facts)) return@intercept hookCall.proceed()
                    val context = relayContext() ?: return@intercept hookCall.proceed()
                    val code = relayLabel(facts)
                    if (ToolLaunchRelay.relayFromSidebar(
                            context,
                            ToolLaunchPolicy.Kind.ACTIVITY,
                            intent,
                            code,
                        )
                    ) {
                        null
                    } else {
                        hookCall.proceed()
                    }
                }
            1
        }.getOrElse {
            log(Log.WARN, "SIDEBAR_TOOL_LAUNCH_APP_PLATFORM_FAILED", it)
            0
        }
    }

    private fun relayLabel(facts: ToolLaunchPolicy.Facts): String =
        (facts.effectiveTarget ?: "implicit") + "_" + (facts.action?.substringAfterLast('.') ?: "-")

    @Volatile
    private var hostContext: android.content.Context? = null

    private fun rememberContext(context: android.content.Context?) {
        if (context == null) return
        if (hostContext == null) hostContext = context.applicationContext ?: context
    }

    private fun relayContext(): android.content.Context? {
        hostContext?.let { return it }
        val current = OemReflection.currentApplicationContext()
        rememberContext(current)
        return hostContext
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

    /** 诊断用：列出类的全部方法名（截断至 700 字符），便于针对新 ROM 补充适配。 */
    private fun panelMethodSummary(panelType: Class<*>): String =
        panelType.declaredMethods
            .joinToString(";") { m ->
                m.name + "(" + m.parameterTypes.joinToString(",") { it.simpleName } + ")"
            }
            .take(700)

    fun install(loader: ClassLoader, applicationInfo: ApplicationInfo) {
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
            // 新 ROM 可能对该状态回调改名或改签名；解析不到即跳过此条 hook 并告警，
            // 不按类名后缀扫描兜底。其余 hook（绑定、更多面板、启动等）照常安装。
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
                    rememberContext(boundService)
                    val boundIntent = hookCall.getArg(0) as? Intent
                    // 首次被模块侧 action 绑定时补齐设置通道：install() 时
                    // ActivityThread.currentApplication() 常为 null，无法取得 Context。
                    // 必须放在「启用交互」判断之前：侧边栏可能在模块关闭时启动，此后用户
                    // 再启用模块时只能依靠该广播更新快照；否则进程会一直停留在关闭
                    // 状态，原生面板通道无法接入，只能退回内建面板。
                    if (boundService != null &&
                        boundIntent?.action == ColorOsSidebarTarget.BIND_ACTION
                    ) {
                        installSettingsSync(boundService)
                    }
                    // 模块停用：侧边栏按原厂逻辑走，完全不接管面板与目录。
                    // 底角开关不参与：返回手势（含桌面返回）打开的面板同样要这份原生桥。
                    if (!configuration.snapshot.morePanelBridgeActive) return@intercept proceeded
                    // 仅保留「更多」面板的原生桥。目录读取由各进程自行直读侧边栏 APK，
                    // 不向侧边栏进程请求数据，不存在跨进程目录通道。
                    if (boundService != null && boundIntent?.action == ColorOsSidebarTarget.BIND_ACTION) {
                        if (endpoint == null) {
                            val peerUid = ColorOsSidebarTarget.supportedUid(boundService)
                            if (peerUid == Process.myUid()) {
                                // 「更多」面板的列表改写（面板过滤、最近去重）需读取模块设置；
                                // 注入本进程同一份快照，修改设置后广播会重读，无需重开面板。
                                io.github.hoerire.free.platform.coloros.allapps.FavoriteGroupInjector
                                    .bindSettings { configuration.snapshot }
                                endpoint = ColorOsAllAppsEndpoint(
                                    boundService,
                                    loader,
                                    configuration,
                                    { visualTarget },
                                    // 冷启动时视觉目标仍在后台解析：让 PREPARE 在期限内等待，
                                    // 不要立即判定失败并退回自绘面板；解析确定失败后才快速回退。
                                    { !visualTargetSettled && visualTarget == null },
                                    ::log,
                                    auto,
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
            val notifySymbols = ArrayList<io.github.hoerire.free.apps.automap.PanelSymbol>()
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
                val app = OemReflection.currentApplicationContext()
                if (app != null) installSettingsSync(app)
            }.onFailure { log(Log.WARN, "SIDEBAR_SETTINGS_SYNC_INSTALL_FAILED", it) }
            // 工具区统一启动抓取：所有工具的 Context / AppPlatformUtils 启动都转 system_server 代发。
            rememberContext(OemReflection.currentApplicationContext())
            runCatching { installToolLaunchRelay(loader, auto) }
                .onFailure { log(Log.WARN, "SIDEBAR_TOOL_LAUNCH_RELAY_FAILED", it) }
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
     * 侧边栏进程的设置来自 LSPosed 远程偏好；模块重装后该存储会变空，进程会一直停留在
     * 「总开关关闭」的旧快照。此处接收模块应用每次修改设置时发出的广播，载荷含整份快照，
     * 直接覆盖内存快照即可。
     */
    private fun installSettingsSync(context: android.content.Context) {
        rememberContext(context)
        // 设置通道交给统一入口：它自己幂等、校验发送方 UID、并在注册成功后补读一次磁盘。
        SettingsPushRegistrar.install(context, configuration, "SIDEBAR")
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
                visualTargetSettled = true
                worker.shutdownNow()
                log(Log.WARN, "SIDEBAR_DEX_RESOLUTION_TIMEOUT", null)
            }
        }
        handler.postDelayed(deadline, 10_000L)
        worker.execute {
            // 解析结果仅通过主线程的 post 落地：工作线程结束前不得抢占 settled；
            // 否则 post 回调尚未执行，finally 先占用状态，visualTarget 将始终为 null。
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
                        visualTargetSettled = true
                        log(Log.INFO, "SIDEBAR_DEX_TARGET_READY", null)
                    } else {
                        visualTargetSettled = true
                        log(Log.WARN, "SIDEBAR_DEX_TARGET_UNAVAILABLE", null)
                    }
                }
            }
        }
        worker.shutdown()
    }

    private fun log(priority: Int, code: String, throwable: Throwable?) = ModuleLog.forward(priority, code, throwable)
}

/**
 * 媒体存储进程里的私有目录文件保存监听。
 *
 * SystemUI 没有 Android/data 的读取权限；com.android.providers.media.module
 * 进程属于 ext_data_rw 组，可读取各 App 的私有下载目录。此处作为文件保存监听的
 * 唯一来源，覆盖各用户公共保存目录与私有下载目录；捕获保存完成后通过广播将路径
 * 交给 SystemUI，后者仅负责接收并渲染场景提示气泡。
 *
 * 需要在 LSPosed 中额外给本模块勾选「媒体存储」作用域才会注入。
 */
internal class MediaProviderFileWatcherInstaller(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    private val handler = Handler(Looper.getMainLooper())
    private val started = AtomicBoolean(false)
    private val contextHookInstalled = AtomicBoolean(false)

    /** 文件缩略图的解码线程：视频取帧可达数百毫秒，不占媒体存储进程的主线程；进程内只建一条。 */
    private val thumbnailExecutor =
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "FreeFileSaveThumb").apply { isDaemon = true }
        }

    fun install(classLoader: ClassLoader) {
        ModuleLog.info("MEDIA_PROVIDER_INSTALL")
        installContextHook()
        handler.post { pollCurrentApplication(0) }
    }

    private fun installContextHook() {
        if (!contextHookInstalled.compareAndSet(false, true)) return
        val method =
            runCatching {
                android.content.ContextWrapper::class.java.getDeclaredMethod(
                    "attachBaseContext",
                    Context::class.java,
                )
            }.getOrNull()
        if (method == null) {
            ModuleLog.warn("MEDIA_PROVIDER_CONTEXT_METHOD_MISSING", null)
            return
        }
        runCatching {
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.media_provider.file_watcher.context")
                .intercept { call ->
                    val proceeded = call.proceed()
                    runCatching {
                        val context = call.thisObject as? Context
                        if (context != null) startWithContext(context)
                    }
                    proceeded
                }
        }.onFailure { ModuleLog.warn("MEDIA_PROVIDER_CONTEXT_HOOK_FAILED", it) }
    }

    private fun pollCurrentApplication(attempt: Int) {
        if (started.get()) return
        val context = currentApplication()
        if (context != null) {
            startWithContext(context)
            return
        }
        if (attempt < MAX_POLL_ATTEMPTS) {
            handler.postDelayed({ pollCurrentApplication(attempt + 1) }, POLL_INTERVAL_MS)
        }
    }

    private fun currentApplication(): Context? =
        runCatching {
            val activityThread = Class.forName("android.app.ActivityThread")
            val application =
                activityThread.getMethod("currentApplication").invoke(null) as? Context
            application?.applicationContext ?: application
        }.getOrNull()

    private fun startWithContext(rawContext: Context) {
        if (started.get()) return
        val context = runCatching { rawContext.applicationContext ?: rawContext }.getOrNull() ?: return
        val packageName = runCatching { context.packageName }.getOrNull()
        if (packageName != KnownPackages.MEDIA_PROVIDER &&
            packageName != KnownPackages.MEDIA_PROVIDER_LEGACY
        ) {
            return
        }
        if (!started.compareAndSet(false, true)) return
        ModuleLog.info("MEDIA_PROVIDER_WATCHER_INIT_" + packageName)
        installStep("MEDIA_PROVIDER_SETTINGS_OBSERVER_INSTALL_FAILED") {
            installSettingsObserver(context)
        }
        try {
            val watcher =
                FileSaveWatcher(
                    isEnabled = {
                        configuration.snapshot.suggestionsActive &&
                            configuration.snapshot.suggestionFileSave
                    },
                    onFileSaved = { file -> sendSuggestion(context, file) },
                    watchRoots = { watchRoots(context) },
                )
            configuration.observe { snapshot ->
                handler.post {
                    if (snapshot.suggestionsActive && snapshot.suggestionFileSave) {
                        watcher.start()
                    } else {
                        watcher.stop()
                    }
                }
            }
            ModuleLog.info("MEDIA_PROVIDER_FILE_WATCHER_READY")
            installMediaStoreObserver(context, watcher)
        } catch (error: Throwable) {
            ModuleLog.warn("MEDIA_PROVIDER_WATCHER_INIT_FAILED", error)
        }
    }

    /**
     * 媒体库事件兜底：任何被 MediaStore 索引到的新文件均会进入此路径，与目录深度无关。
     *
     * inotify 只能监视有限层目录（百度网盘会将文件存入
     * Download/BaiduNetdisk/我的资源/…/xxx.txt 这种五六层深的位置）；此处用媒体库
     * 补充该类情况，两者共用同一套静默/稳定校验与气泡去重。
     */
    private fun installMediaStoreObserver(context: Context, watcher: FileSaveWatcher) {
        if (!MEDIA_OBSERVER_ENABLED) return
        val resolver = runCatching { context.contentResolver }.getOrNull() ?: return
        val scan =
            Runnable {
                if (!configuration.snapshot.suggestionsActive ||
                    !configuration.snapshot.suggestionFileSave
                ) {
                    return@Runnable
                }
                reportRecentMedia(context, watcher)
            }
        val observer =
            object : ContentObserver(handler) {
                override fun onChange(selfChange: Boolean, uri: Uri?) {
                    handler.removeCallbacks(scan)
                    handler.postDelayed(scan, MEDIA_OBSERVER_DEBOUNCE_MS)
                }
            }
        runCatching {
            resolver.registerContentObserver(
                MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL),
                true,
                observer,
            )
            ModuleLog.info("MEDIA_PROVIDER_MEDIASTORE_OBSERVER_READY")
        }.onFailure { ModuleLog.warn("MEDIA_PROVIDER_MEDIASTORE_OBSERVER_FAILED", it) }
    }

    private fun reportRecentMedia(context: Context, watcher: FileSaveWatcher) {
        val since = (System.currentTimeMillis() / 1000L - MEDIA_OBSERVER_WINDOW_S).toString()
        val projection = arrayOf(MediaStore.Files.FileColumns.DATA)
        val selection = MediaStore.Files.FileColumns.DATE_ADDED + ">=?"
        val sort = MediaStore.Files.FileColumns.DATE_ADDED + " DESC"
        runCatching {
            context.contentResolver
                .query(
                    MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL),
                    projection,
                    selection,
                    arrayOf(since),
                    sort,
                )
                ?.use { cursor ->
                    var seen = 0
                    while (cursor.moveToNext() && seen < MEDIA_OBSERVER_MAX_ROWS) {
                        val path = cursor.getString(0) ?: continue
                        seen++
                        if (!isMediaStoreCandidate(path)) continue
                        watcher.report(File(path))
                    }
                }
        }.onFailure { ModuleLog.warn("MEDIA_PROVIDER_MEDIASTORE_QUERY_FAILED", it) }
    }

    /** 媒体库里的照片、录屏、缩略图和 Android/data 不算「保存文件」。 */
    private fun isMediaStoreCandidate(path: String): Boolean {
        if (!path.startsWith("/storage/") && !path.startsWith("/data/user/")) return false
        val lower = path.lowercase(Locale.ROOT)
        if (lower.contains("/android/")) return false
        return MEDIA_NOISE_DIRS.none { lower.contains(it) }
    }

    private fun installSettingsObserver(context: Context) {
        // 统一入口：幂等 + 校验发送方 UID + 注册后补读一次磁盘。
        SettingsPushRegistrar.install(context, configuration, "MEDIA_PROVIDER")
        retrySettingsObserver(context, 0)
    }

    /**
     * 设置接收器注册失败后的重试：与 system_server 那边同节奏（60 × 500ms）。
     *
     * 只注册一次不够：进程早期 `registerReceiver` 抛异常后若不重试，
     * 保存文件建议开关会停留在进程启动时的值，直至进程重启。
     * 注册成功后立即停止；若本进程已由别处（如侧边栏作用域）注册，
     * [SettingsPushRegistrar.isRegistered] 为真，此处不执行任何操作。
     */
    private fun retrySettingsObserver(context: Context, attempt: Int) {
        if (SettingsPushRegistrar.isRegistered) return
        if (attempt >= SETTINGS_PUSH_RETRY_TRIES) {
            ModuleLog.warn("MEDIA_PROVIDER_SETTINGS_OBSERVER_FAILED", null)
            return
        }
        handler.postDelayed(
            {
                if (!SettingsPushRegistrar.isRegistered) {
                    SettingsPushRegistrar.install(context, configuration, "MEDIA_PROVIDER")
                    retrySettingsObserver(context, attempt + 1)
                }
            },
            SETTINGS_PUSH_RETRY_INTERVAL_MS,
        )
    }

    private fun sendSuggestion(context: Context, file: File) {
        if (!fileSaveSuggestionEnabled()) return
        // 只有图片与视频带缩略图：媒体存储进程读得到应用私有目录，SystemUI 读不到，
        // 缩略图只能在这里解好随广播带过去。其它类型直接广播，气泡显示文件字形。
        if (!ImmediateSuggestionFileSaveThumbnail.isCandidate(file.name)) {
            broadcastSuggestion(context, file, null)
            return
        }
        thumbnailExecutor.execute {
            if (!fileSaveSuggestionEnabled()) return@execute
            val thumbnail = decodeThumbnail(context, file)
            broadcastSuggestion(context, file, thumbnail)
        }
    }

    private fun fileSaveSuggestionEnabled(): Boolean =
        configuration.snapshot.suggestionsActive && configuration.snapshot.suggestionFileSave

    /** 解码文件缩略图；不支持、文件损坏或解码失败时记一条日志并返回 null。 */
    private fun decodeThumbnail(context: Context, file: File): Bitmap? {
        val targetPx =
            ImmediateSuggestionFileSaveThumbnail.targetPx(context.resources.displayMetrics.density)
        val thumbnail = FileSaveThumbnailDecoder(targetPx).decode(context, file.absolutePath)
        if (thumbnail == null) {
            ModuleLog.warn("FILE_SAVE_THUMB_NONE_" + file.name, null)
        } else {
            ModuleLog.debug("FILE_SAVE") {
                "FILE_SAVE_THUMB_" + thumbnail.width + "x" + thumbnail.height + "_" + file.name
            }
        }
        return thumbnail
    }

    private fun broadcastSuggestion(context: Context, file: File, thumbnail: Bitmap?) {
        if (!fileSaveSuggestionEnabled()) return
        try {
            val intent =
                Intent(ModulePreferences.ACTION_FILE_SAVE_SUGGESTION)
                    .setPackage(KnownPackages.SYSTEM_UI)
                    .putExtra(ModulePreferences.EXTRA_FILE_SAVE_PATH, file.absolutePath)
                    .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            if (thumbnail != null) {
                intent.putExtra(ModulePreferences.EXTRA_FILE_SAVE_THUMBNAIL, thumbnail)
            }
            // 公开发送方 UID：SystemUI 接收端据此只接受媒体存储/系统进程的保存文件建议。
            val options = BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle()
            context.sendBroadcast(intent, null, options)
        } catch (error: Throwable) {
            ModuleLog.warn("MEDIA_PROVIDER_FILE_SAVE_BROADCAST_FAILED", error)
        }
    }

    private fun join(base: String, relative: String): String =
        if (relative.isEmpty()) base else base + "/" + relative

    /**
     * 每个系统用户（主用户 0、分身/多用户 998/999 等）分别监听：
     * - 用户公共存储根目录（递归两层，不硬编码任何 App 目录，BaiduNetdisk、Browser、
     *   MyFiles 这类新落点均可覆盖）；
     * - 所有用户的 Android/data 下常见下载目录（动态扫描，不硬编码 App 包名）。
     *
     * SystemUI 不自行监听文件。
     */
    private fun watchRoots(context: Context): List<Pair<String, Int>> {
        val roots = LinkedHashMap<String, Int>()
        val emulated = File("/storage/emulated")
        val userDirs =
            runCatching { emulated.listFiles() }.getOrNull()
                ?.filter { it.isDirectory && it.name.all(Char::isDigit) }
                .orEmpty()
        if (userDirs.isNotEmpty()) {
            for (userDir in userDirs) {
                for ((relative, depth) in PRIVATE_DATA_ROOTS) {
                    roots[userDir.absolutePath + "/" + relative] = depth
                }
                for ((relative, depth) in PUBLIC_ROOTS) {
                    roots[join(userDir.absolutePath, relative)] = depth
                }
                discoverDownloadDirs(
                    context,
                    File(userDir, "Android/data"),
                    roots,
                )
            }
            return roots.map { (path, depth) -> path to depth }
        }
        val root = runCatching { Environment.getExternalStorageDirectory() }.getOrNull()
            ?.absolutePath ?: "/storage/emulated/0"
        for ((relative, depth) in PRIVATE_DATA_ROOTS) {
            roots[root + "/" + relative] = depth
        }
        for ((relative, depth) in PUBLIC_ROOTS) {
            roots[join(root, relative)] = depth
        }
        discoverDownloadDirs(context, File(root, "Android/data"), roots)
        return roots.map { (path, depth) -> path to depth }
    }

    /**
     * 扫描 Android/data/<pkg>/... 下名字像下载目录的子目录。
     *
     * 仅扫描非系统应用；跳过 cache/temp/log/ad/sdk 等自动资源目录，避免将
     * App 后台资源下载误判为用户手动保存。目录名匹配 download(s) / ThunderDownload /
     * QQfile_recv 等常见下载落点。
     */
    private fun discoverDownloadDirs(
        context: Context,
        dataRoot: File,
        out: MutableMap<String, Int>,
    ) {
        if (!dataRoot.isDirectory) return
        if (out.size >= MAX_WATCH_ROOTS) return
        val packages = runCatching { dataRoot.listFiles() }.getOrNull() ?: return
        for (packageDir in packages) {
            if (out.size >= MAX_WATCH_ROOTS) return
            if (!packageDir.isDirectory) continue
            val packageName = packageDir.name
            if (packageName.startsWith(".")) continue
            if (!isEligiblePackage(context, packageName)) continue
            walkAppDirectory(packageDir, 0, out)
        }
    }

    private fun isEligiblePackage(context: Context, packageName: String): Boolean {
        val info =
            runCatching {
                context.packageManager.getApplicationInfo(packageName, 0)
            }.getOrNull() ?: return false
        // 系统应用（除浏览器外）多数把资源包写进 files/download，不当作手动保存。
        if (info.flags and ApplicationInfo.FLAG_SYSTEM == 0) return true
        return packageName.contains("browser", ignoreCase = true)
    }

    private fun walkAppDirectory(dir: File, depth: Int, out: MutableMap<String, Int>) {
        if (depth > MAX_SCAN_DEPTH || out.size >= MAX_WATCH_ROOTS) return
        val children = runCatching { dir.listFiles() }.getOrNull() ?: return
        for (child in children) {
            if (out.size >= MAX_WATCH_ROOTS) return
            if (!child.isDirectory) continue
            val lower = child.name.lowercase(Locale.ROOT)
            if (lower.startsWith(".") || lower in IGNORED_SCAN_DIRS) continue
            if (isDownloadDirName(lower)) {
                out[child.absolutePath] = 1
                continue
            }
            walkAppDirectory(child, depth + 1, out)
        }
    }

    private fun isDownloadDirName(lower: String): Boolean =
        lower == "download" ||
            lower == "downloads" ||
            lower == "thunderdownload" ||
            lower == "qqfile_recv" ||
            lower.endsWith("file_recv")

    private companion object {
        const val MAX_POLL_ATTEMPTS = 100
        const val POLL_INTERVAL_MS = 200L
        const val SETTINGS_PUSH_RETRY_TRIES = 60
        const val SETTINGS_PUSH_RETRY_INTERVAL_MS = 500L
        const val MEDIA_OBSERVER_ENABLED = true
        const val MEDIA_OBSERVER_DEBOUNCE_MS = 300L
        const val MEDIA_OBSERVER_WINDOW_S = 20L
        const val MEDIA_OBSERVER_MAX_ROWS = 12
        const val MAX_SCAN_DEPTH = 4
        const val MAX_WATCH_ROOTS = 220

        val PRIVATE_DATA_ROOTS: List<Pair<String, Int>> =
            listOf(
                "Android/data/com.tencent.mobileqq/Tencent/QQfile_recv" to 1,
                "Android/data/com.tencent.tim/Tencent/QQfile_recv" to 1,
                "Android/data/com.tencent.mm/MicroMsg/Download" to 1,
            )

        /** 空路径 = 用户存储根目录本身，递归两层：任何 App 的公共保存目录都覆盖。 */
        val PUBLIC_ROOTS: List<Pair<String, Int>> = listOf("" to 2)

        val MEDIA_NOISE_DIRS: List<String> =
            listOf(
                "/dcim/",
                "/pictures/screenshots/",
                "/pictures/screenrecords/",
                "/.thumbnails/",
                "/notifpreview/",
                "/pictures/.",
            )

        val IGNORED_SCAN_DIRS: Set<String> =
            setOf(
                "cache",
                "caches",
                "code_cache",
                "temp",
                "tmp",
                "logs",
                "log",
                "thumbs",
                "thumbnails",
                "ad",
                "ads",
                "advert",
                "sdk",
                "nebula",
                "cloud",
                "cloudkit",
                "opex",
                "skin",
                "theme",
                "resource",
                "resources",
                "snapshot",
                "snapshots",
                "backup",
                "offline",
            )
    }
}

/**
 * 全面屏手势指示条的「沉浸式隐藏」（设置项：系统相关 → 手势横条 → 沉浸）。
 * 与 [ExternalHandleHookInstaller] 共用同一个开关（externalHandleEnabled 仍统管手势横条与小窗横条）。
 *
 * 同一条 `handleValidTouchEvent` 钩子还把事件转发给 [GestureBarTapHook] 识别「轻击」动作
 * （在原方法执行后转发，不改触摸链路；沉浸隐藏态下的轻击由本钩子恢复显示，同时该次轻击直接触发）。
 *
 * ## 它解决什么
 *
 * ColorOS 自带的「隐藏手势指示条」会将整条导航栏连同其 inset 一并移除，应用因此
 * **重新布局、内容整体下沉**。此处不采用该做法：inlay 与布局完全不变，
 * 仅让横条**空闲时不绘制**，手指触碰屏幕底部时再出现。
 *
 * 结果：应用位置始终不变，横条平时不可见，需要时立即出现。
 *
 * ## 实现
 *
 * 仅涉及 `OplusNavigationHandle`（ColorOS 手势导航横条的 View）的两个方法：
 *
 * - `onDraw(Canvas)`：空闲时不调用原方法，View 自身透明，等同未绘制。**不改可见性、
 *   不改布局参数、不修改 inset**，因此不会触发重新测量或应用位移。
 * - `handleValidTouchEvent(MotionEvent)`：ColorOS 将底部手势区的触摸送入此方法
 *   （`SideGestureDetector` 内两条路径均调用它），因此它是"手指触及底部"的准确信号。
 *   收到后立即显示并 `invalidate()`，抬手后延时 [HIDE_DELAY_MS] 再返回空闲态。
 *
 * ## 为什么不改 `setAlpha`
 *
 * `OplusNavigationHandle.setAlpha` 已被厂商重写，且与长按/跟手动画共用同一属性；
 * 从外部修改会被动画下一次采样覆盖。`onDraw` 不受此限：每帧都会重新调用，
 * 判定结果始终最新。
 *
 * ## 与官方开关的关系
 *
 * 官方「隐藏手势指示条」开启时，该 View 通常不会创建或绘制，本钩子自然不生效，
 * 也不会产生"重复隐藏"的副作用。三分键导航下无此 View，同样不生效。
 */
@SuppressLint("PrivateApi")
internal class NavigationHandleImmersiveHook(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    private val installed = AtomicBoolean(false)
    private val handler = Handler(Looper.getMainLooper())
    private val gestureBarTap = GestureBarTapHook(configuration)

    /** 当前是否处于「显示」状态：触摸期间与触摸后的短暂停留期内为 true。 */
    @Volatile private var revealed = false

    /** 本次触摸是否按住中：按住期间不逐帧重排 handler 回调，抬手才安排收回。 */
    private var touching = false

    /** 触摸诊断日志限流时刻：只记非 MOVE 且 1 秒最多一行。 */
    private var lastTouchLogAt = 0L

    /** 最近一次绘制/触摸的手柄；延时收回与设置关闭时用它重绘。弱引用，不拖住已被销毁的窗口。 */
    private var lastHandle: WeakReference<View>? = null

    private val hideAction =
        Runnable {
            touching = false
            revealed = false
            lastHandle?.get()?.invalidate()
        }

    fun install(classLoader: ClassLoader) {
        // 手势横条（沉浸与轻击）属于系统手势功能，仅支持 ColorOS 17+（ColorOS 16 未验证）。
        if (!ColorOsPlatform.isGestureFeaturesSupported) {
            ModuleLog.info("NAV_HANDLE_IMMERSIVE_SKIPPED_UNSUPPORTED_ROM")
            return
        }
        val handleClass = OemReflection.loadOrNull(classLoader, HANDLE_CLASS)
        if (handleClass == null) {
            ModuleLog.info("NAV_HANDLE_IMMERSIVE_CLASS_MISSING")
            return
        }
        if (!installed.compareAndSet(false, true)) return

        val draw =
            runCatching {
                handleClass.getDeclaredMethod("onDraw", Canvas::class.java)
                    .apply { isAccessible = true }
            }.getOrNull()
        val touch =
            runCatching {
                handleClass.getDeclaredMethod("handleValidTouchEvent", MotionEvent::class.java)
                    .apply { isAccessible = true }
            }.getOrNull()
        if (draw == null && touch == null) {
            ModuleLog.warn("NAV_HANDLE_IMMERSIVE_TARGET_UNAVAILABLE", null)
            return
        }
        if (draw != null) hookDraw(draw)
        if (touch != null) {
            hookTouch(touch)
            ModuleLog.info("GESTURE_BAR_TAP_HOOK_INSTALLED")
        }
        // 绘制闸门只影响后续 onDraw：开关变化后须主动请求重绘，
        // 否则横条停留在上一帧的状态（关闭后仍隐藏、开启后仍显示）。
        configuration.observe { snapshot ->
            handler.post {
                if (!snapshot.externalHandleEffective) {
                    touching = false
                    revealed = false
                    handler.removeCallbacks(hideAction)
                }
                lastHandle?.get()?.invalidate()
            }
        }
        ModuleLog.info("NAV_HANDLE_IMMERSIVE_INSTALLED")
    }

    /**
     * 空闲时不绘制。
     *
     * 返回 null 表示本次调用不执行任何操作；对返回 void 的 `onDraw` 即跳过本次绘制。
     * 遗留的脏区域由 [View.invalidate] 负责刷新，不会留下残影。
     */
    private fun hookDraw(draw: java.lang.reflect.Method) {
        module
            .hook(draw)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.systemui.nav_handle_immersive_draw")
            .intercept { hookCall ->
                // 记下最近绘制的手柄：设置关闭时用它请求重绘；
                // 只在触摸时记录的话，从未被触摸过的手柄关闭后得不到刷新。
                val handle = hookCall.thisObject as? View
                if (handle != null && lastHandle?.get() !== handle) {
                    lastHandle = WeakReference(handle)
                }
                if (!revealed && configuration.snapshot.externalHandleEffective) {
                    return@intercept null
                }
                hookCall.proceed()
            }
    }

    /**
     * 手指碰到底部手势区就显示并重新计时收回；同一次触摸转发给轻击识别（原方法执行后）。
     *
     * 沉浸隐藏态下仍照常 reveal 显示横条，但不再吞掉该次轻击：轻击识别直接按选项触发动作。
     */
    private fun hookTouch(touch: java.lang.reflect.Method) {
        module
            .hook(touch)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.systemui.nav_handle_immersive_touch")
            .intercept { hookCall ->
                val handle = hookCall.thisObject as? View
                val motion = hookCall.getArg(0) as? MotionEvent
                if (handle != null && motion != null && configuration.snapshot.externalHandleEffective) {
                    onHandleTouchEvent(handle, motion.actionMasked)
                }
                // 触摸诊断：ColorOS 将底部手势区的触摸送入此处。MOVE 每 ~8ms 一次，
                // 若逐帧反射+落盘会拖慢 SystemUI 显示线程；这里只记非 MOVE 且限流 1 秒。
                if (io.github.hoerire.free.log.VerboseLog.enabled && motion != null) {
                    val action = motion.actionMasked
                    if (action != MotionEvent.ACTION_MOVE) {
                        val now = android.os.SystemClock.uptimeMillis()
                        if (now - lastTouchLogAt >= NAV_HANDLE_TOUCH_LOG_INTERVAL_MS) {
                            lastTouchLogAt = now
                            io.github.hoerire.free.log.ModuleLog.debug(
                                io.github.hoerire.free.log.ModuleLog.TAG,
                            ) {
                                "NAV_HANDLE_TOUCH_a" + action +
                                    "_x" + motion.rawX.toInt() + "_y" + motion.rawY.toInt() +
                                    "_v" + (if (revealed) 1 else 0)
                            }
                        }
                    }
                }
                val result = hookCall.proceed()
                if (handle != null && motion != null) {
                    runCatching { gestureBarTap.onHandleTouch(handle, motion) }
                        .onFailure { ModuleLog.warn("GESTURE_BAR_TAP_HANDLE_FAILED", it) }
                }
                result
            }
    }

    /** 触摸期间保持显示；MOVE 不重复 remove/post，抬手统一安排延时收回。 */
    private fun onHandleTouchEvent(handle: View, action: Int) {
        when (action) {
            MotionEvent.ACTION_DOWN -> {
                touching = true
                handler.removeCallbacks(hideAction)
                // 兜底：异常丢失 UP/CANCEL 时也能收回，避免横条常亮。
                handler.postDelayed(hideAction, MAX_TOUCH_HOLD_MS)
                showHandle(handle)
            }
            MotionEvent.ACTION_MOVE -> {
                if (!touching) {
                    touching = true
                    handler.removeCallbacks(hideAction)
                    handler.postDelayed(hideAction, MAX_TOUCH_HOLD_MS)
                }
                if (!revealed) showHandle(handle)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                touching = false
                handler.removeCallbacks(hideAction)
                if (revealed) handler.postDelayed(hideAction, HIDE_DELAY_MS)
            }
        }
    }

    private fun showHandle(handle: View) {
        lastHandle = WeakReference(handle)
        if (!revealed) {
            revealed = true
            handle.invalidate()
        }
    }

    private companion object {
        /** ColorOS 手势导航的家条 View。 */
        const val HANDLE_CLASS =
            "com.oplus.systemui.navigationbar.gesture.sidegesture.OplusNavigationHandle"

        /**
         * 抬手后停留多久再收回空闲态（毫秒）。
         *
         * 过短会在手指离开瞬间闪烁；过长则上滑回桌面后横条仍停留。
         * 1.2 秒与系统自身操作提示节奏相当。
         */
        const val HIDE_DELAY_MS = 1200L

        /** 异常丢失 UP/CANCEL 时按住态的最长兜底显示时间（毫秒）。 */
        const val MAX_TOUCH_HOLD_MS = 5_000L

        /** NAV_HANDLE_TOUCH 诊断日志最短间隔（毫秒）：避免每个触摸帧写盘。 */
        const val NAV_HANDLE_TOUCH_LOG_INTERVAL_MS = 1_000L
    }
}
