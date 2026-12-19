package io.github.hoerire.free.hook

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import io.github.hoerire.free.log.ModuleLog
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.hoerire.free.platform.coloros.ColorOsSystemUiApplicationTarget
import io.github.hoerire.free.platform.coloros.RomFlavor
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
import io.github.hoerire.free.platform.coloros.LauncherRestartSupport
import android.app.BroadcastOptions
import android.content.BroadcastReceiver
import android.content.IntentFilter
import io.github.hoerire.free.logic.ScopeRestartPolicy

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
                            io.github.hoerire.free.bubble.BubbleCoordinator(
                                module,
                                host,
                                configuration,
                            ).start(classLoader)
                        }.onFailure {
                            ModuleLog.warn("SYSTEMUI_BUBBLE_INSTALL_FAILED", it)
                        }
                        // 设置推送注册同样是裸调用：失败只降级为「开关改了要重启」，不能中断后续装配。
                        installSettingsPush(host)
                        // 工具启动兜底中继：system_server 主路径失败时由 SystemUI 代发（持有全部 OEM safe 权限）。
                        runCatching {
                            io.github.hoerire.free.platform.coloros.ToolLaunchSystemUiRelay(host).start()
                        }.onFailure {
                            ModuleLog.warn("SYSTEMUI_TOOL_LAUNCH_RELAY_INSTALL_FAILED", it)
                        }
                        // 作用域自重启：只接受模块应用 UID 的显式广播，结束当前 SystemUI 进程，
                        // 由系统自动重新拉起（persistent 进程）；不涉及 system_server/root。
                        installScopeRestart(host)
                        // 任一通道未装好即按 60 × 500ms 重试，避免一次性失败锁死到进程重启。
                        if (!isChannelReady()) startRetry(host)
                        // 全面屏手势指示条：与「横条沉浸」共用一个开关，空闲时不绘制、触摸时出现。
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
                        // 角区抢流（SystemUI 侧 InputMonitor + pilferPointers）**只在 ColorOS 17+ 启用**。
                        //
                        // 这条通道在低版本系统上会引起 SystemUI 崩溃循环；17 上角区抢流已改由
                        // system_server 内建 monitor 承担，本通道在 17 上全程收不到事件
                        //（日志可见 CORNER_TRACK 始终为 0）。因此低版本不启动该通道：
                        // 角区手势退回 WMS 旁观者（菜单可用、左滑穿透存在）；
                        // 低版本以系统界面稳定性优先。
                        if (RomFlavor.isColorOs17OrNewer) {
                            runCatching {
                                CornerInputPilferMonitor(configuration).start(host)
                            }.onSuccess {
                                io.github.hoerire.free.log.ModuleLog.info(
                                    "SYSTEMUI_CORNER_SPY_STARTED",
                                )
                            }.onFailure {
                                ModuleLog.warn("SYSTEMUI_CORNER_SPY_FAILED", it)
                            }
                        } else {
                            ModuleLog.info(
                                "SYSTEMUI_CORNER_SPY_SKIPPED_LEGACY_ROM_" +
                                    android.os.Build.VERSION.SDK_INT,
                            )
                        }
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
