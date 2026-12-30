package io.github.hoerire.free

import android.util.Log
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import io.github.hoerire.free.hook.system.LauncherHookInstaller
import io.github.hoerire.free.hook.system.MediaProviderFileWatcherInstaller
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.hook.system.ScopeRestartInstaller
import io.github.hoerire.free.hook.system.SettingsHookInstaller
import io.github.hoerire.free.hook.system.SidebarHookInstaller
import io.github.hoerire.free.hook.system.SystemUiAuxProcessHook
import io.github.hoerire.free.platform.coloros.core.ColorOsPlatform
import io.github.hoerire.free.platform.coloros.sidebar.ColorOsSidebarTarget
import io.github.hoerire.free.hook.system.SystemServerHookInstaller
import io.github.hoerire.free.hook.system.SystemUiHookInstaller
import io.github.hoerire.free.log.InstallReport
import io.github.hoerire.free.log.LogMirror
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.config.KnownPackages

/** libxposed API 102 的入口点；手势、窗口与厂商接口各有专门实现，这里只做装配。 */
class ModuleMain : XposedModule() {
    private var hooksInstalled = false
    private var configuration: ProcessConfiguration? = null
    private var processName: String? = null

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        processName = param.processName
        if (!isExpectedProcess(param)) {
            // 侧边栏会派生 edgepanel 等子进程，它们不在作用域内；跳过属于预期行为，
            // 因此按调试级别记录进程名，避免在日志里造成「出错」的错觉。
            bail("MODULE_SKIPPED_UNEXPECTED_PROCESS_" + LogTag.of(param.processName), Log.DEBUG)
            return
        }
        // 无 root 日志导出：开启本地镜像发送端；是否采集仍由诊断模式闸门控制。
        LogMirror.enable(param.processName)

        val properties = getFrameworkProperties()
        if (properties and XposedInterface.PROP_CAP_REMOTE == 0L) {
            bail("MODULE_CONFIG_REMOTE_UNAVAILABLE", Log.WARN)
            return
        }
        if (param.isSystemServer && properties and XposedInterface.PROP_CAP_SYSTEM == 0L) {
            bail("MODULE_SYSTEM_CAPABILITY_UNAVAILABLE", Log.WARN)
            return
        }

        // 所有作用域进程统一走本地诊断日志：不再把日志写入 LSPosed 日志。
        io.github.hoerire.free.settings.ModuleRuntime.module = this
        io.github.hoerire.free.settings.HookRuntimeFlag.active = true

        try {
            val processConfiguration = ProcessConfiguration()
            val preferences =
                getRemotePreferences(
                    io.github.hoerire.free.config.ModulePreferences.GROUP,
                )
            processConfiguration.start(
                preferences,
                fluidCloudSupported = ColorOsPlatform.isFluidCloudSupported,
                colorOs17FeaturesSupported = ColorOsPlatform.isColorOs17OrNewer,
                cornerGestureSupported = ColorOsPlatform.isCornerGestureSupported,
            )
            configuration = processConfiguration
        } catch (caught: RuntimeException) {
            val code = when (caught) {
                is UnsupportedOperationException -> "MODULE_CONFIG_UNSUPPORTED"
                is SecurityException -> "MODULE_CONFIG_ACCESS_DENIED"
                is IllegalStateException -> "MODULE_CONFIG_NOT_READY"
                else -> "MODULE_CONFIG_FAILURE"
            }
            disableForConfigurationFailure(code, caught)
        }
        // 进程加载标记放在配置启动之后：VerboseLog 已在读入配置时同步，诊断开启时能立即输出；
        // 诊断关闭时也进启动摘要，开启后随之冲刷。
        io.github.hoerire.free.log.ModuleLog.brief("MODULE_LOG_ATTACHED_" + LogTag.of(processName))
        io.github.hoerire.free.log.ModuleLog.debug(io.github.hoerire.free.log.ModuleLog.TAG) {
            "MODULE_LOG_ATTACHED_" + LogTag.of(processName)
        }
        configuration?.snapshot?.let { settings ->
            // 配置摘要仅在诊断模式开启时输出，
            // 每个进程只留一条安装汇总（见 InstallReport）。
            io.github.hoerire.free.log.ModuleLog.debug(io.github.hoerire.free.log.ModuleLog.TAG) {
                "MODULE_CONFIG_READY_" + LogTag.of(processName) +
                    "_en" + settings.enabled +
                    "_zcount" + settings.zoomMaxWindowCount +
                    "_zapp" + settings.zoomAllowAnyApp +
                    // 小窗跳转各场景 + 手势，逐个列出来：
                    // 哪个功能不生效时，先看这一行就知道是开关没开还是 hook 没装上。
                    "_scnN" + settings.zoomLaunchNotice +
                    "_scnH" + settings.zoomLaunchHeadsUp +
                    "_scnC" + settings.zoomLaunchControlCenter +
                    "_scnI" + settings.zoomLaunchInterApp +
                    "_scnClip" + settings.zoomLaunchClipboard +
                    "_scnAc" + settings.autoCloseWindow +
                    "_scnSu" + settings.handleSwipeUpToMiniEnabled +
                    // 沉浸：手势横条与小窗横条，排查时先看这一位是否随设置变化。
                    "_exth" + settings.externalHandleEnabled +
                    // 手势横条·轻击：生效动作（0 跟随系统 / 1 自由浮窗 / 2 贴边浮标）。
                    "_gbarTap" + settings.gestureBarTapEffective.storedValue +
                    // 网速刷新：接管状态栏网速的数值来源与刷新频率（SystemUI 侧每秒 ticker）。
                    "_netSpeed" + settings.netSpeedRefreshEffective +
                    // 通知图标单色：跟随系统通知图标颜色，压掉应用彩色小图标（仅 ColorOS 17+ 生效）。
                    "_notifstyle" +
                        (if (ColorOsPlatform.isMonoIconSupported) {
                            settings.notificationIconStyleEffective.storedValue
                        } else {
                            0
                        }) +
                    // 息屏显示：AOD 图标行的显示方式，与状态栏那条独立（同样仅 ColorOS 17+ 生效）。
                    "_aodstyle" +
                        (if (ColorOsPlatform.isMonoIconSupported) {
                            settings.aodIconStyleEffective.storedValue
                        } else {
                            0
                        }) +
                    // 隐藏解锁：锁屏顶部锁标识是否隐藏。
                    "_hideLock" + settings.hideLockIconEffective +
                    // 隐藏状态：锁屏下整条状态栏是否隐藏。
                    "_hideKgsb" + settings.hideKeyguardStatusBarEffective +
                    // 隐藏图标：收起状态栏时隐藏的图标个数（0 = 不隐藏）。
                    "_hideIcons" + settings.hiddenStatusIcons.size +
                    // 底角手势总闸：关掉后抢流/防穿透/桌面接管都不参与，排查时先看这一位。
                    "_radial" + settings.cornerInteractionActive +
                    // 自由浮窗「启用交互」总闸：关掉时整组小窗改写不参与，排查冲突先看这一位。
                    "_zoom" + settings.zoomInteractionActive +
                    // 左右拖动：拖动小窗左右边变全屏（系统手势页；仍受「启用交互」总闸管制）。
                    "_edgeDrag" + settings.edgeDragFullScreenActive +
                    // 内容拖拽：只给名单里的应用补通用拖拽白名单（条数为 0 即关闭）。
                    "_drag" + settings.dragUnlockActive +
                    "_dragN" + settings.dragUnlockPackages.size +
                    "_keep" + settings.radialKeepOpen +
                    "_tap" + settings.outsideTapCloseMode.storedValue +
                    "_vlog" + settings.verboseLogEnabled +
                    "_pins" + settings.pinnedTargets.size +
                    "_bl" + settings.blacklistPackages.size +
                    "_psrc" + settings.panelDataSource.storedValue +
                    // 「禁用浮窗」的条目数。
                    "_zx" + settings.zoomExcludedPackages.size +
                    // 按场景排除的条目总数（各场景相加）；为 0 即默认不排除。
                    "_sx" + settings.zoomSceneExcluded.values.sumOf { it.size } +
                    // 返回手势·侧滑：侧滑链路开关与滑动距离（dp）。
                    "_pbSwipe" + settings.predictiveBackSwipeActive +
                    "_pbDp" + settings.predictiveBackSwipeDistanceDpEffective +
                    // 侧滑手势（0 上滑切窗+下滑更多 / 3 上滑更多+下滑切窗 / 4 跟随系统）。
                    "_pbMode" + settings.predictiveBackMode.storedValue +
                    // 桌面返回：返回手势在系统桌面是否也生效。
                    "_pbDesktop" + settings.predictiveBackDesktopEffective +
                    // 桌面手势：桌面上下滑打开「更多」面板是否生效。
                    "_deskSwipe" + settings.desktopSwipePanelEffective +
                    // 气泡「只通知模式」：开启后气泡不接收触摸、到点直接消失。
                    "_noti" + settings.bubbleNoticeOnly +
                    // 接管全屏：SystemUI 侧拦截解锁时的全屏拉起，改用气泡呈现。
                    "_fsi" + settings.takeoverFullscreenActive +
                    // 滚动通知的过滤列表条数：为 0 时表内应用照常滚，排查过滤不生效先看这一位。
                    "_ssf" + settings.statusScrollExcluded.size +
                    // 流体云通知是否生效（归一值，与滚动通知互斥；仅 ColorOS 17+）：排查胶囊不出现先看这一位。
                    "_fc" + (settings.fluidCloudActive && ColorOsPlatform.isFluidCloudSupported) +
                    // 贴边白条：只换贴边浮标收起态的外观，排查时先看这一位是否随设置变化（仅 17+）。
                    "_fwb" + (settings.floatHandleWhiteBarActive && ColorOsPlatform.isColorOs17OrNewer) +
                    // 白条透明程度（0–100，100 完全透明）：与上面一位配合看。
                    "_fwbA" + settings.floatHandleWhiteBarAlphaEffective +
                    // 后台管理（浮标收纳）：仅 ColorOS 17+ 生效（快照在低版本已归零）。
                    "_fpanel" + settings.floatPanelActive +
                    // 底角手势（ColorOS 15+）能力位：与 17+ 门禁分开，排查底角开关不生效先看这一位。
                    "_corner" + ColorOsPlatform.isCornerGestureSupported +
                    // 横屏小窗位置：0 跟随系统 / 1 靠左 / 2 靠右。
                    "_zside" + settings.zoomLandscapeSide.storedValue +
                    // ColorOS 识别结果：非 ColorOS 主页提示系统不支持；后台管理、其它系统手势功能与贴边白条要求 17+，底角手势要求 15+。
                    "_colorOs" + ColorOsPlatform.isColorOs +
                    "_colorOs17" + ColorOsPlatform.isColorOs17OrNewer +
                    // 贴边能力（贴边浮标整组/气泡贴边等非手势功能）仅在 ColorOS 16+ 生效。
                    "_dock" + ColorOsPlatform.isDockingSupported
            }
        }
        // 从这里开始进入安装阶段：关闭诊断模式时，每一步安装只累计数量，结束时汇总一行；
        // 失败项不受开关影响，始终带项目名与异常单独输出。见 [InstallReport]。
        InstallReport.begin(processName)
    }

    override fun onSystemServerStarting(param: XposedModuleInterface.SystemServerStartingParam) {
        val settings = configuration ?: return
        if (hooksInstalled) return
        hooksInstalled = true
        SystemServerHookInstaller(
            module = this,
            configuration = settings,
        ).install(param.classLoader)
        finishInstall()
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        val settings = configuration ?: return
        if (hooksInstalled) return
        val installed = installFor(param, settings)
        if (installed) {
            hooksInstalled = true
            finishInstall()
        }
    }

    /**
     * 安装阶段收尾：**只在一个时间点汇总一次**。
     *
     * 同步装上的项与随后几秒异步挂上的 hook（桌面 dex 解析、气泡管线重试、
     * system_server 的 systemReady）合并成一个数字，避免 `ok32 → ok5 → ok3`
     * 这种前后打架的分段汇总。
     * 汇总后立刻结束安装阶段：之后的运行期日志既不计入数量，
     * 也不会被误当成「安装失败」写进汇总行（失败本身仍会单独打 WARN）。
     */
    private fun finishInstall() {
        val settle =
            Runnable {
                InstallReport.flush()
                InstallReport.end()
            }
        try {
            android.os.Handler(android.os.Looper.getMainLooper())
                .postDelayed(settle, INSTALL_REPORT_SETTLE_MS)
        } catch (_: RuntimeException) {
            // 主线程消息循环不可用时同步收尾，避免安装阶段永远不结束。
            settle.run()
        }
    }

    override fun onHotReloading(param: XposedModuleInterface.HotReloadingParam): Boolean =
        false.also { ModuleLog.warn("HOT_RELOAD_REJECTED_RESTART_REQUIRED") }

    private fun isExpectedProcess(param: XposedModuleInterface.ModuleLoadedParam): Boolean = when {
        param.isSystemServer -> true
        param.processName == PROCESS_SYSTEM_UI -> true
        // SystemUI 子进程：辅助 Activity 可能落在任意 SystemUI 子进程（ColorOS 禁用了
        // :tuner 的 TunerActivity，实际入口在 :fgservices / :sweetsweetdesserts 等），
        // 这些进程只装辅助重启桥，不装包级重启接收器，不会产生重复回执。
        param.processName.startsWith(PROCESS_SYSTEM_UI + ":") -> true
        // 其余作用域包（包括用户后来加进 LSPosed 作用域的任意应用）都装通用自重启接收器。
        param.processName.isNotEmpty() -> true
        else -> false
    }

    /** 按进程类型装 hook；未在已知组件列表里的作用域进程只装通用的作用域自重启接收器。 */
    private fun installFor(
        param: XposedModuleInterface.PackageReadyParam,
        settings: ProcessConfiguration,
    ): Boolean {
        // 系统框架（system_server）是重启硬限制：绝不安装自重启接收器。
        if (param.packageName == "android" || processName == "android") return false
        val targetProcess = processName
        if (param.packageName == PROCESS_SYSTEM_UI) {
            if (targetProcess == PROCESS_SYSTEM_UI) {
                SystemUiHookInstaller(this, settings).install(param.classLoader)
                return true
            }
            if (
                targetProcess != null &&
                    targetProcess.startsWith(PROCESS_SYSTEM_UI + ":")
            ) {
                // 任意 SystemUI 子进程都可能承载辅助 Activity：只装轻量的辅助重启桥。
                SystemUiAuxProcessHook(this, settings).install(param.classLoader)
                return true
            }
            return true
        }
        // 除主 SystemUI 外的所有作用域进程：统一装通用自重启接收器。
        runCatching { ScopeRestartInstaller(this, settings).install(param.classLoader) }
            .onFailure { ModuleLog.warn("SCOPE_RESTART_INSTALL_FAILED", it) }
        return when {
            param.packageName == ColorOsSidebarTarget.PACKAGE_NAME && isSidebarProcess(targetProcess) -> {
                SidebarHookInstaller(this, settings).install(param.classLoader, param.applicationInfo)
                true
            }
            param.packageName == PROCESS_LAUNCHER && targetProcess == PROCESS_LAUNCHER -> {
                LauncherHookInstaller(this, settings).install(param.classLoader, param.applicationInfo)
                true
            }
            // SettingActivity 配置了 android:process，页面跑在 ":FlexibleAppControlService" 子进程；
            // 按 packageName 匹配，主进程与子进程都挂 hook（主进程没有偏好页，装了也无害）。
            param.packageName == PROCESS_ZOOM_SETTINGS -> {
                SettingsHookInstaller(this, settings).install(param.classLoader)
                true
            }
            param.packageName == KnownPackages.MEDIA_PROVIDER ||
                param.packageName == KnownPackages.MEDIA_PROVIDER_LEGACY -> {
                MediaProviderFileWatcherInstaller(this, settings).install(param.classLoader)
                true
            }
            else -> true
        }
    }

    /**
     * 是否侧边栏应用的进程。
     *
     * 不写死 `:ui`：不同机型/版本把面板服务放在哪个子进程并不一致（主进程、`:ui`
     * 或其它后缀）。按包名前缀匹配，具体是不是那个服务由安装时能否找到
     * `UIService` 决定 —— 找不到就当普通进程跳过，不会误挂。
     */
    private fun isSidebarProcess(name: String?): Boolean =
        name != null &&
            (
                name == ColorOsSidebarTarget.PACKAGE_NAME ||
                    name.startsWith(ColorOsSidebarTarget.PACKAGE_NAME + ":")
            )

    private fun bail(code: String, priority: Int) {
        if (priority >= Log.WARN) ModuleLog.warn(code) else ModuleLog.forward(priority, code)
        detach()
    }

    private fun disableForConfigurationFailure(reason: String, cause: RuntimeException) {
        configuration = null
        ModuleLog.warn(reason, cause)
        detach()
    }

    private companion object {
        const val PROCESS_SYSTEM_UI = KnownPackages.SYSTEM_UI
        const val PROCESS_LAUNCHER = KnownPackages.LAUNCHER

        /**
         * 自由浮窗的设置页独立成包（辅助与关怀 > 自由浮窗 的宿主），
         * 入口注入与偏好树转储都挂在这个进程，不再依赖设置应用。
         */
        const val PROCESS_ZOOM_SETTINGS = KnownPackages.ZOOM_SETTINGS

        /** 安装收尾的汇总点：等异步安装（dex 解析、systemReady 等）落定后再统计。 */
        const val INSTALL_REPORT_SETTLE_MS = 10_000L
    }

    /** 进程名转成日志里可安全拼接的短标记。 */
    private object LogTag {
        fun of(name: String?): String =
            (name ?: "unknown").replace(':', '_').replace('.', '_')
    }
}
