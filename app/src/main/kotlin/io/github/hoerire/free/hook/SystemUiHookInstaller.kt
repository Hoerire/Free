package io.github.hoerire.free.hook

import android.annotation.SuppressLint
import android.content.Context
import io.github.hoerire.free.log.ModuleLog
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.platform.coloros.ColorOsSystemUiApplicationTarget
import io.github.hoerire.free.platform.coloros.RomFlavor
import java.util.concurrent.atomic.AtomicBoolean

@SuppressLint("PrivateApi")
internal class SystemUiHookInstaller(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    private val bound = AtomicBoolean(false)

    fun install(classLoader: ClassLoader) {
        // 不在 onNotificationClicked / onStartFloatWindow 上接管通知点击。
        //
        // 这两个入口在 ColorOS 17 上回调不稳定：改写后一旦浮窗通道返回空值，原始点击即被丢弃，
        // 常驻通知与自动分组通知会表现为点击无响应。
        // 窗口形态改由 NotifBundleHook 组装启动参数，通知中心与通知横幅各自只受自己的开关约束。
        try {
            val applicationTarget =
                ColorOsSystemUiApplicationTarget.resolve { className ->
                    classLoader.loadClass(className)
                } ?: throw NoSuchMethodException("SystemUI application onCreate")
            val onCreateMethod = applicationTarget.onCreate
            // 隐藏图标：必须早于 SystemUIApplication.onCreate。
            // ColorOS 的下拉进度对象（OplusPanelAnimationExImpl$PanelExpandedFraction 等）
            // 是在启动阶段构造的，晚装就收不到通知中心的下拉比例（r28 控制中心正常、通知中心不恢复）。
            runCatching {
                val hider = StatusIconHider(module, configuration)
                hider.install(classLoader)
                // 绘制层（方案 B）：视图 GONE 藏不掉无缝镜像，必须在 drawChild / 镜像帧里绘制时隐藏。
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
                        // 通知点击小窗：改 Bundle（含剥离 remote 转场），让窗口不被横幅压住。
                        NotifBundleHook(module, configuration, host).install(classLoader)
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
                        installSettingsObserver(host)
                        // 工具启动兜底中继：system_server 主路径失败时由 SystemUI 代发（持有全部 OEM safe 权限）。
                        runCatching {
                            io.github.hoerire.free.platform.coloros.ToolLaunchSystemUiRelay(host).start()
                        }.onFailure {
                            ModuleLog.warn("SYSTEMUI_TOOL_LAUNCH_RELAY_INSTALL_FAILED", it)
                        }
                        // 作用域自重启：只接受模块应用 UID 的显式广播，结束当前 SystemUI 进程，
                        // 由系统自动重新拉起（persistent 进程）；不涉及 system_server/root。
                        runCatching {
                            ScopeRestartHook(host) { configuration.snapshot.enabled }.install()
                        }.onFailure {
                            ModuleLog.warn("SCOPE_RESTART_HOOK_FAILED", it)
                        }
                        // 全面屏手势指示条：与「横条沉浸」共用一个开关，空闲时不绘制、触摸时出现。
                        // 只跳过绘制，不改可见性、不改布局参数。
                        runCatching {
                            NavigationHandleImmersiveHook(module, configuration)
                                .install(classLoader)
                        }.onFailure {
                            ModuleLog.warn("SYSTEMUI_NAV_HANDLE_IMMERSIVE_FAILED", it)
                        }
                        // 返回手势·侧滑：边缘内滑后按方向执行动作。
                        // 只在 ColorOS 17+ 接线（侧滑手势与本地小窗切换都是这一代才有）。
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
                            // 隐藏解锁：锁屏页面顶部的锁标识，上锁/解锁两种状态都不显示。
                            runCatching {
                                LockIconHider(module, configuration).install(classLoader)
                            }.onFailure {
                                ModuleLog.warn("SYSTEMUI_LOCK_ICON_INSTALL_FAILED", it)
                            }
                            // 隐藏状态：锁屏页面下隐藏整条状态栏。
                            runCatching {
                                KeyguardStatusBarHider(module, configuration).install(classLoader)
                            }.onFailure {
                                ModuleLog.warn("SYSTEMUI_KGSB_INSTALL_FAILED", it)
                            }
                            // 不要在这里 hook SideGestureDetector 的竖向取消分支。
                            // 当前手势路径的诊断未命中该分支，
                            // 而跳过它的 cancelGesture 会连带跳过 injectAllEvent()，
                            // 那正是应用侧接收被扣事件的放行点——会让小窗内无法滚动。
                        } else {
                            // 单色图标、网速刷新、锁屏隐藏等 SystemUI 增强只在 ColorOS 17+ 接线；
                            // 单色图标单独留诊断码，便于确认 15/16 是版本门禁跳过而非安装失败。
                            ModuleLog.info("NOTIFICATION_ICON_MONO_SKIPPED_UNSUPPORTED_ROM")
                        }
                        // 角区抢流（SystemUI 侧 InputMonitor + pilferPointers）**只在 ColorOS 17+ 启用**。
                        //
                        // 这条通道在低版系统上会引起 SystemUI 崩溃循环；17 上角区抢流已改由
                        // system_server 内建 monitor 承担，本通道在 17 上整场收不到事件
                        //（日志可见 CORNER_TRACK 一直为 0）。所以低版直接不启动它：
                        // 角区手势退回 WMS 旁观者（菜单可用、左滑穿透存在）——
                        // 低版本以系统界面稳定性优先，不启动此抢流通道。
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
     * SystemUI 不在服务端的实时推送范围内时，本进程的开关会停在开机那一刻的取值，
     * 表现为「通知横幅」改完要重启才生效。这里只做重读，不校验发起者：
     * 伪造广播最多换来一次读盘，不影响任何判定。
     */
    private fun installSettingsObserver(context: Context) {
        val receiver =
            object : android.content.BroadcastReceiver() {
                override fun onReceive(receiverContext: Context?, intent: android.content.Intent?) {
                    when (intent?.action) {
                        ModulePreferences.ACTION_PINNED_TARGETS_CHANGED -> {
                            // 这条广播带的是整份设置快照：直接覆盖内存快照，改动即时生效。
                            // 只 reload 远程偏好不够——模块应用刚写进去的值，本进程的
                            // SharedPreferences 句柄未必看得到（「屏蔽键盘」等新开关就卡在这里）。
                            val pushed =
                                io.github.hoerire.free.config.SettingsBridge
                                    .readMap(intent.extras)
                                    ?.let { map ->
                                        runCatching {
                                            io.github.hoerire.free.config.SettingsBridge.decode(map)
                                        }.getOrNull()
                                    }
                            if (pushed != null) {
                                configuration.override(pushed)
                            } else {
                                configuration.forceReload()
                            }
                            io.github.hoerire.free.log.ModuleLog.info(
                                "SYSTEMUI_SETTINGS_RELOADED",
                            )
                        }
                    }
                }
            }
        runCatching {
            context.registerReceiver(
                receiver,
                android.content.IntentFilter().apply {
                    addAction(ModulePreferences.ACTION_PINNED_TARGETS_CHANGED)
                },
                Context.RECEIVER_EXPORTED,
            )
        }.onSuccess {
            io.github.hoerire.free.log.ModuleLog.info("SYSTEMUI_SETTINGS_OBSERVER_REGISTERED")
        }.onFailure {
            ModuleLog.warn("SYSTEMUI_SETTINGS_OBSERVER_FAILED", it as? RuntimeException)
        }
    }
}
