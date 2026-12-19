package io.github.hoerire.free.hook

import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.platform.coloros.ColorOsPlatform
import io.github.libxposed.api.XposedModule
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.runtime.OemClasses

/**
 * 「贴边挂机」：小窗收成贴边浮标后，不把它的任务停掉。
 *
 * 宿主把窗口收成贴边浮标时会把任务移回后台（`Task.moveTaskToBack`），可见性遍历随后让
 * ActivityRecord 走 `makeInvisible()`，状态落到 STOPPED；进程变成 cached，随后即被冻结
 * 或回收，正在下载或更新的应用也就停了。
 *
 * 贴边挂机只做一件事：贴边浮标列表里的任务不参与这次可见性收尾——跳过 `makeInvisible()`、
 * 拒绝把 visibleRequested 改回 false、拦掉宿主那次显式的 `addToStopping`，并挡住到
 * STOPPING/STOPPED 的状态迁移。ActivityRecord 因此维持「可见但未置顶」的状态，进程
 * 留在 perceptible 档，不会被冻结。窗口本身仍由宿主隐藏，用户只看到贴边浮标。
 *
 * 本类是安装入口与事件转发点，只负责解析宿主类、按既定顺序安装各守卫：
 * - [FloatKeepAliveState]：保活登记表与接管判定入口；
 * - [FloatKeepAliveVisibilityGuard]：可见性、状态迁移、暂停与停止的拦截；
 * - [FloatKeepAliveGameDetector]：游戏应用识别；
 * - [FloatKeepAliveEjectGuard]：不把贴边浮标里的任务移出贴边浮标；
 * - [FloatKeepAliveRelayoutGuard]：横竖屏切换与解锁过渡期间不重新提交窗口；
 * - [FloatKeepAliveFloatListSync]：贴边浮标列表变化同步到放行窗与省电豁免；
 * - [FloatKeepAliveFreezeGuard]：息屏后不冻结保活应用；
 * - [FloatKeepAliveEnvironmentGuard]：向保活应用代答电源、锁屏与广播查询。
 */
internal class FloatKeepAliveHook(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    private val state = FloatKeepAliveState(configuration)
    private val gameDetector = FloatKeepAliveGameDetector(module)
    private val visibilityGuard = FloatKeepAliveVisibilityGuard(module, state, gameDetector)
    private val ejectGuard = FloatKeepAliveEjectGuard(module, state, gameDetector)
    private val relayoutGuard = FloatKeepAliveRelayoutGuard(module, state)
    private val floatListSync = FloatKeepAliveFloatListSync(module, state)
    private val freezeGuard = FloatKeepAliveFreezeGuard(module, state)
    private val environmentGuard = FloatKeepAliveEnvironmentGuard(module, state)

    fun install(classLoader: ClassLoader) {
        // 贴边挂机只在 ColorOS 16+ 启用：ColorOS 15 贴边不可用，旧开关配置也不接线。
        if (!ColorOsPlatform.isDockingSupported) {
            ModuleLog.info("FLOAT_KEEP_ALIVE_SKIPPED_UNSUPPORTED_ROM")
            return
        }
        state.serverLoader = classLoader
        val recordClass =
            runCatching { classLoader.loadClass(OemClasses.ACTIVITY_RECORD) }.getOrElse {
                ModuleLog.warn("FLOAT_KEEP_ALIVE_RECORD_UNAVAILABLE", it)
                return
            }
        state.resolveController(classLoader)
        state.exemption.resolveHans()

        visibilityGuard.install(recordClass, classLoader)
        gameDetector.install(classLoader)
        ejectGuard.installSelfStartObserver(classLoader)
        ejectGuard.installEjectGuard(classLoader)
        relayoutGuard.installRotationGuard(classLoader)
        floatListSync.installUnfloatObserver(classLoader)
        floatListSync.installHandleObserver(classLoader)
        floatListSync.installFloatHandleSync(classLoader)
        freezeGuard.installHansGuard(classLoader)
        freezeGuard.installLowLevelGuard(classLoader)
        relayoutGuard.installKeyguardSnapshot(classLoader)
        ejectGuard.installFullScreenResetGuard(classLoader)
        installFullScreenDiagnostics(classLoader)
        environmentGuard.installAudioFocusGuard(classLoader)
        environmentGuard.installAwakeGuard(classLoader)
        environmentGuard.installScreenOffGuard(classLoader)
        environmentGuard.installClientVisibleKeepOn(classLoader)
        environmentGuard.installDisplayStateGuard(classLoader)
        environmentGuard.installKeyguardLockGuard(classLoader)
        state.exemption.installIdleExemption()
        ModuleLog.install("FLOAT_KEEP_ALIVE_HOOK_INSTALLED")
    }

    /**
     * 全屏化路径诊断：把控制器里所有名字带 fullScreen 的方法挂一遍，保活的贴边浮标被这些方法
     * 处理时打一行（每个方法只打一次），用来定位「换集后贴边浮标自己展开」走的是哪条路径。
     */
    fun installFullScreenDiagnostics(classLoader: ClassLoader) {
        ejectGuard.installFullScreenDiagnostics(classLoader)
    }

    /**
     * 保活的贴边浮标应用回到前台（点图标、任务栏、最近任务，不经贴边浮标）时打开可见性放行窗。
     *
     * 不打开的话，非游戏应用的可见性请求会被拒绝，应用已恢复到前台却只剩黑屏
     * （日志显示：自动贴边后切到别的应用再切回来时窗口黑屏）。
     * 只对仍在贴边浮标列表里的任务放行，不依赖自动贴边名单（非名单内手动贴边同样生效），
     * 正常全屏应用不受影响。
     */
    fun onForeground(record: Any?, packageName: String?) {
        if (!ColorOsPlatform.isDockingSupported) return
        if (record == null || packageName == null) return
        if (!configuration.snapshot.floatKeepAliveEffective) return
        val taskId = state.taskIdOfRecord(record)
        if (taskId <= 0 || !state.isFloating(taskId)) return
        state.markForeground(taskId)
        ModuleLog.info("FLOAT_KEEP_ALIVE_FOREGROUND_ALLOW_task" + taskId + "_" + packageName)
    }
}
