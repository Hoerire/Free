package io.github.hoerire.free.hook.float

import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.platform.coloros.core.ColorOsPlatform
import io.github.libxposed.api.XposedModule
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.runtime.OemClasses
import java.lang.reflect.Method
import io.github.hoerire.free.runtime.OemReflection
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import io.github.hoerire.free.logic.window.FloatKeepAlivePermitWindows
import io.github.hoerire.free.logic.window.FloatKeepAlivePolicy
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import io.github.hoerire.free.logic.window.FloatKeepAliveBackgroundPolicy
import java.util.concurrent.Executors
import io.github.hoerire.free.logic.window.FloatKeepAliveGamePolicy
import io.github.hoerire.free.logic.window.FloatPanelBackgroundPolicy
import io.github.libxposed.api.XposedInterface
import io.github.hoerire.free.hook.system.TaskCloseGuard
import android.media.AudioAttributes
import android.os.Binder
import io.github.hoerire.free.logic.window.FloatKeepAliveFreezeMatch
import android.content.res.Configuration
import android.os.IBinder
import android.graphics.Point
import io.github.hoerire.free.logic.window.FloatHandleWhiteBarFadeRules
import io.github.hoerire.free.logic.window.FloatHandleWhiteBarRules
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.FrameLayout
import io.github.hoerire.free.logic.window.FloatHandleWhiteBarAction
import io.github.hoerire.free.logic.window.FloatHandleWhiteBarGeometry
import io.github.hoerire.free.log.VerboseLog
import java.util.WeakHashMap
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.res.Resources
import io.github.hoerire.free.logic.window.FloatHandleBarGeometry
import java.util.concurrent.CopyOnWriteArrayList
import android.annotation.SuppressLint
import android.graphics.Canvas
import android.view.MotionEvent
import android.view.ViewGroup
import android.graphics.Rect
import io.github.hoerire.free.gesture.HandleSwipeUpModeRemapper
import java.lang.reflect.Field
import java.lang.reflect.InvocationTargetException
import kotlin.math.abs
import io.github.hoerire.free.runtime.ModuleEnvironmentState
import io.github.hoerire.free.logic.window.GestureBarDockRules
import io.github.hoerire.free.logic.window.GestureBarRules
import io.github.hoerire.free.platform.coloros.dock.ColorOsDock
import io.github.hoerire.free.platform.coloros.dock.ColorOsHomeStarter

// 合并自：FloatKeepAliveHook、FloatKeepAliveReflection、FloatKeepAliveState、FloatKeepAliveExemption、FloatKeepAliveGameDetector



/**
 * 「后台挂机」：小窗收成贴边浮标后，不把它的任务停掉。
 *
 * 宿主把窗口收成贴边浮标时会把任务移回后台（`Task.moveTaskToBack`），可见性遍历随后让
 * ActivityRecord 走 `makeInvisible()`，状态落到 STOPPED；进程变成 cached，随后即被冻结
 * 或回收，正在下载或更新的应用也就停了。
 *
 * 后台挂机只做一件事：贴边浮标列表里的任务不参与这次可见性收尾——跳过 `makeInvisible()`、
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
    private val keepAliveActive = AtomicBoolean(false)

    fun install(classLoader: ClassLoader) {
        // 后台挂机只在 ColorOS 16+ 启用：ColorOS 15 贴边不可用，旧开关配置也不接线。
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
        keepAliveActive.set(configuration.snapshot.floatKeepAliveEffective)
        runCatching {
            configuration.observe { snapshot ->
                onKeepAliveSettingChanged(snapshot.floatKeepAliveEffective)
            }
        }.onFailure { ModuleLog.warn("FLOAT_KEEP_ALIVE_OBSERVE_FAILED", it) }
        ModuleLog.install("FLOAT_KEEP_ALIVE_HOOK_INSTALLED")
    }

    /** 后台挂机开关实时切换：关闭时立即释放保活记录/豁免/待收标记，并让已保活任务恢复系统后台生命周期；开启时接管既有贴边任务。 */
    private fun onKeepAliveSettingChanged(active: Boolean) {
        val was = keepAliveActive.getAndSet(active)
        if (FloatKeepAlivePolicy.shouldReleaseOnSettingChange(was, active)) {
            val records = state.snapshotKeptRecords()
            state.releaseAll("SETTINGS_OFF")
            relayoutGuard.releaseAll()
            records.forEach { (taskId, record) ->
                FloatKeepAliveBackgroundDelivery.schedule(
                    handler = state.handler,
                    taskId = taskId,
                    record = record,
                    reason = "SETTINGS_OFF",
                )
            }
            ModuleLog.infoRepeatable(
                "FLOAT_KEEP_ALIVE_RELEASE_BACKGROUND_n" + records.size + "_SETTINGS_OFF",
            )
            return
        }
        if (FloatKeepAlivePolicy.shouldInitializeOnSettingChange(was, active)) {
            // 关闭后台挂机时收成贴边的任务可能已被系统停止/冻结；开启时立即补登记保活、补豁免并解冻，
            // 之后从后台管理卡片点开才能正常恢复为可操作的普通自由浮窗。
            state.handler.post {
                runCatching { state.takeOverExistingFloatingTasks() }
                    .onFailure { ModuleLog.warn("FLOAT_KEEP_ALIVE_ENABLE_TAKEOVER_FAILED", it) }
            }
        }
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
     * （日志显示：贴边后切到别的应用再切回来时窗口黑屏）。
     * 只对仍在贴边浮标列表里的任务放行，手动贴边同样生效，
     * 正常全屏应用不受影响。
     */
    fun onForeground(record: Any?, packageName: String?) {
        // 前台记录无条件先记（与后台保活线一致）：应用内跳转豁免靠它区分「同任务旧页面」与
        // 「分身/本体不同任务」，不能被下面的放行窗 early return 挡掉。
        val taskId = state.taskIdOfRecord(record)
        if (taskId > 0) state.clearReleased(taskId)
        state.noteForeground(record, packageName)
        if (!ColorOsPlatform.isDockingSupported) return
        if (record == null || packageName == null) return
        if (!state.protectionActive) return
        if (taskId <= 0 || !state.isFloating(taskId)) return
        state.markForeground(taskId)
        ModuleLog.info("FLOAT_KEEP_ALIVE_FOREGROUND_ALLOW_task" + taskId + "_" + packageName)
    }

    /** 浮标收纳读取仍在贴边浮标列表里的保活任务（任务号 + ActivityRecord）；只读。 */
    fun floatingKeptRecords(): List<Pair<Int, Any>> = state.floatingKeptRecords()

    /** 浮标收纳点卡片打开前打开可见性放行窗；与点开贴边浮标共用同一条放行逻辑。 */
    fun markUnfloating(taskId: Int) {
        if (taskId > 0) state.markUnfloating(taskId)
    }

    /**
     * 灵动窗口「清除」/「关闭」：按任务号精确解除该任务的后台挂机/保活关系
     * （移除挂机记录、标记释放、清 pending dock/放行窗、按同包剩余任务撤销省电与 Hans 豁免）。
     * 只清理模块侧状态，不移动/暂停/结束系统任务，不影响同包其它任务与其它挂机应用。
     */
    fun releaseKeepAlive(taskId: Int, packageName: String?): Boolean =
        state.releaseKeepAlive(taskId, packageName)
}


/**
 * 后台挂机各守卫共用的反射读取：按方法名取全部重载、从调用参数里取任务号。
 *
 * 只做读取与查找，不做判断。宿主的签名随 ROM 版本变化，按方法名取全部重载再由调用方筛选，
 * 可以避免只挂一个固定签名时某台机器上守卫静默缺失。
 */
internal object FloatKeepAliveReflection {

    /**
     * 按方法名取全部重载，沿继承链向上收集。
     * 被子类覆写的方法会在子类与父类各出现一次，需要去重的调用方按参数列表自行处理。
     */
    fun declaredMethodsNamed(type: Class<*>, name: String): List<Method> {
        val found = ArrayList<Method>(4)
        var current: Class<*>? = type
        while (current != null) {
            for (method in current.declaredMethods) {
                if (method.name != name) continue
                runCatching { method.isAccessible = true }
                found.add(method)
            }
            current = current.superclass
        }
        return found
    }

    /**
     * 依次读取参数对象的任务号，返回第一个大于 0 的任务号；取不到返回 -1。
     *
     * ActivityRecord/Task 用 mTaskId；FloatHandleInfo 用公开字段 taskId。两条都要认，
     * 否则 startActivityByFloatInfo 钩子拿不到对象任务号，只能退回全局放行窗，且无法按任务解冻。
     */
    fun taskIdFromArgs(args: List<Any?>): Int {
        for (arg in args) {
            val taskId =
                (OemReflection.readField(arg, "mTaskId") as? Int)
                    ?: (OemReflection.readField(arg, "taskId") as? Int)
                    ?: continue
            if (taskId > 0) return taskId
        }
        return -1
    }
}


/**
 * 后台挂机的保活登记表：登记本轮接管过的贴边浮标任务，并回答「这个 ActivityRecord 现在是否接管」。
 *
 * 各守卫共用这一份登记：可见性守卫按它决定是否拦截，省电豁免按它维护白名单，
 * 冻结守卫与代答守卫按它识别调用方所属的保活应用。本类只读现场状态、只做登记与留痕，
 * 判定规则在 [FloatKeepAlivePolicy]。
 */
internal class FloatKeepAliveState(private val configuration: ProcessConfiguration) {
    private var getInstanceMethod: Method? = null
    private var isInFloatingListMethod: Method? = null

    private val loggedTasks = ConcurrentHashMap<Int, Boolean>()
    private val releasedTasks = ConcurrentHashMap<String, Boolean>()
    private val stateLogged = ConcurrentHashMap<String, Boolean>()
    private val raisedLogged = ConcurrentHashMap<Int, Boolean>()
    private val pendingDockLogged = ConcurrentHashMap.newKeySet<Int>()
    private val lastSnapshotReloadAt = AtomicLong(0)

    /** system_server 的 ClassLoader：Hans 白名单等反射调用靠它取类。 */
    var serverLoader: ClassLoader? = null

    /** 横竖屏切换期间为 true：可见性一律放行，避免贴边浮标里的窗口被重新显示出来。 */
    val rotationGuard = AtomicBoolean(false)

    /** 解锁过渡期间为 true：可见性一律放行，避免贴边浮标任务被重新提交成可见窗口。 */
    val unlockGuard = AtomicBoolean(false)

    /** 解锁后过渡窗口的终点（uptimeMillis）：这段时间里不把贴边浮标任务放回全屏。 */
    @Volatile
    var unlockSettledUntil: Long = 0L
        private set

    /** 贴边浮标任务 → ActivityRecord：登记本轮接管过的任务，供各守卫按任务号取回记录。 */
    val keptRecords = ConcurrentHashMap<Int, WeakReference<Any>>()

    /**
     * 灵动窗口「清除/关闭」按任务号明确释放的任务：释放后不再参与后台挂机接管与保护
     * （isKeptFloat/shouldKeep 直接让路），直到任务回到前台或再次进入贴边浮标列表。
     * 只按 taskId 记，不影响同包其它任务。
     */
    private val releasedTaskIds = ConcurrentHashMap.newKeySet<Int>()

    /** 主线程 Handler：过渡结束后的复查与延迟采样都在主线程执行。 */
    val handler = Handler(Looper.getMainLooper())

    /** 可见性放行窗：用户点开贴边浮标、贴边应用回到前台之后的短时段。 */
    val permits = FloatKeepAlivePermitWindows()

    /** 省电豁免与 Hans 白名单：任务被接管时加入，离开贴边浮标后撤销。 */
    val exemption = FloatKeepAliveExemption(this)

    /** 后台挂机当前是否生效。开关随时可改，每次读取都按当前快照判断。 */
    val effective: Boolean
        get() = configuration.snapshot.floatKeepAliveEffective

    /**
     * 保活总闸：只由后台挂机开关决定。面板实时画面已改为面板可见期的只读预览，
     * 不再借用贴边保活守卫改写任务可见性/暂停/停止状态。
     */
    val protectionActive: Boolean
        get() = effective

    /** 受自保守卫覆盖的任务：后台挂机开启时仍在贴边/本轮接管过的任务。 */
    fun isProtectedTask(taskId: Int): Boolean =
        taskId > 0 && effective && isKeptFloat(taskId)

    /** 当前前台包名（前台观察钩子维护）：已回前台的应用不再按后台挂机接管其旧页面。 */
    @Volatile
    private var foregroundPackage: String? = null

    /** 当前前台 ActivityRecord：同任务内非前台的旧页面（搜索页下的主界面）不接管。 */
    @Volatile
    private var foregroundRecord: WeakReference<Any>? = null

    /** 记录当前前台（无条件，见 FloatKeepAliveHook.onForeground）。 */
    fun noteForeground(record: Any?, packageName: String?) {
        if (packageName != null) {
            foregroundPackage = packageName
            foregroundRecord = record?.let { WeakReference(it) }
        }
    }

    /** 任务栈顶已是另一个同包 Activity 时，是应用内跳转而非离开应用（抖音进搜索页即此类）。 */
    fun isInternalNavigation(record: Any): Boolean {
        val task = OemReflection.readField(record, "task")
            ?: OemReflection.readField(record, "mTask") ?: return false
        val top = TOP_ACTIVITY_METHODS.firstNotNullOfOrNull { name ->
            runCatching {
                OemReflection.findMethod(task.javaClass, name)?.invoke(task)
            }.getOrNull()
        } ?: return false
        return FloatKeepAlivePolicy.isInternalNavigation(
            recordPackage = packageOfRecord(record),
            topPackage = packageOfRecord(top),
            topIsSameRecord = top === record,
        )
    }

    /** 解析贴边浮标控制器的两个入口：取实例、判断任务是否在贴边浮标列表里。 */
    fun resolveController(classLoader: ClassLoader) {
        runCatching {
            val type = classLoader.loadClass(CONTROLLER_CLASS)
            getInstanceMethod = type.getDeclaredMethod("getInstance").apply { isAccessible = true }
            isInFloatingListMethod =
                type
                    .getDeclaredMethod("isInFloatingList", Int::class.javaPrimitiveType!!)
                    .apply { isAccessible = true }
        }.onFailure {
            ModuleLog.warn("FLOAT_KEEP_ALIVE_CONTROLLER_UNAVAILABLE", it)
        }
    }

    /** 任务是否在宿主的贴边浮标列表里；控制器不可用时为 false。 */
    fun isFloating(taskId: Int): Boolean {
        if (taskId <= 0) return false
        val getInstance = getInstanceMethod ?: return false
        val isInList = isInFloatingListMethod ?: return false
        val controller = runCatching { getInstance.invoke(null) }.getOrNull() ?: return false
        return runCatching { isInList.invoke(controller, taskId) == true }.getOrDefault(false)
    }

    /** 任务是否已由灵动窗口清除/关闭明确释放（释放后守卫不再接管，直到回前台/再贴边）。 */
    fun isReleased(taskId: Int): Boolean = taskId > 0 && taskId in releasedTaskIds

    /** 任务回到前台或再次进入贴边浮标列表：解除释放标记，恢复正常后台挂机接管。 */
    fun clearReleased(taskId: Int) {
        if (taskId > 0) releasedTaskIds.remove(taskId)
    }

    /** 记一次「用户点开或摘掉贴边浮标」；已释放任务不再打开放行窗。 */
    fun markUnfloating(taskId: Int) {
        if (isReleased(taskId)) return
        permits.markUnfloating(taskId, SystemClock.uptimeMillis())
    }

    /**
     * 按任务号精确解除该任务的后台挂机/保活关系（灵动窗口「清除」与三点菜单「关闭」共用）：
     * 1. 移除 keptRecords[taskId]（只动该任务，同包其它任务保留）；
     * 2. 记入 releasedTaskIds：isKeptFloat/shouldKeep 立即让路，守卫不再拦截该任务的
     *    可见性/暂停/停止/冻结/HANS 代答，让系统按正常后台生命周期处理；
     * 3. 清该任务的 PendingDock 与可见性放行窗记录；
     * 4. 同包没有其它贴边/保活任务时，撤销该应用的省电白名单与 Hans 自定义白名单
     *    （同包仍有其它贴边任务时保留，避免误伤）。
     * 不移动/暂停/结束系统任务，也不杀进程。返回是否完成清理。
     */
    fun releaseKeepAlive(taskId: Int, packageName: String?): Boolean {
        if (taskId <= 0) return false
        val record = keptRecords.remove(taskId)?.get()
        val pkg =
            packageName?.takeIf { it.isNotBlank() }
                ?: record?.let { packageOfRecord(it) }
                ?: return false
        releasedTaskIds.add(taskId)
        pendingDockLogged.remove(taskId)
        permits.clearTask(taskId)
        PendingDock.clear(pkg, taskId)
        exemption.releaseForTask(taskId, pkg)
        ModuleLog.infoRepeatable("FLOAT_KEEP_ALIVE_RELEASE_task" + taskId + "_" + pkg)
        return true
    }

    /** 当前全部保活任务的强引用快照（用于关闭开关时让这些任务恢复系统后台生命周期）。 */
    fun snapshotKeptRecords(): List<Pair<Int, Any>> {
        val result = ArrayList<Pair<Int, Any>>(keptRecords.size)
        keptRecords.forEach { (taskId, reference) ->
            reference.get()?.let { result.add(taskId to it) }
        }
        return result
    }

    /**
     * 后台挂机关闭时释放全部模块侧保活状态：登记表、放行窗、待收标记、省电/Hans 豁免与重排守卫。
     * 守卫与代答均按 [effective] 实时判断，释放后不再接管任何任务；已保活任务由调用方补发系统后台生命周期。
     */
    fun releaseAll(reason: String) {
        val count = keptRecords.size
        keptRecords.clear()
        permits.clearAll()
        PendingDock.clearAll()
        exemption.releaseAll(reason)
        ModuleLog.infoRepeatable("FLOAT_KEEP_ALIVE_RELEASE_ALL_n" + count + "_" + reason)
    }

    /** 记一次「贴边应用回到前台」。 */
    fun markForeground(taskId: Int) {
        permits.markForeground(taskId, SystemClock.uptimeMillis())
    }

    /** 这个任务是否处于可见性放行窗内（点开贴边浮标/贴边应用回到前台后的短时放行）。 */
    fun isUnfloating(taskId: Int): Boolean =
        permits.isUnfloating(taskId, SystemClock.uptimeMillis())

    /** 解锁过渡开始：其后 [UNLOCK_SETTLE_MS] 内不把贴边浮标任务放回全屏。 */
    fun markUnlocked() {
        unlockSettledUntil = SystemClock.uptimeMillis() + UNLOCK_SETTLE_MS
    }

    /** 是否处于解锁后的过渡窗口内。 */
    fun isUnlockSettling(): Boolean = SystemClock.uptimeMillis() < unlockSettledUntil

    /** ActivityRecord → 任务号；取不到返回 -1。 */
    fun taskIdOfRecord(record: Any?): Int {
        val target = record ?: return -1
        val task = OemReflection.readField(target, "task") ?: OemReflection.readField(target, "mTask") ?: return -1
        return (OemReflection.readField(task, "mTaskId") as? Int) ?: -1
    }

    /** ActivityRecord 的包名：优先公开字段，取不到再退回 ActivityInfo。 */
    fun packageOfRecord(record: Any?): String? {
        val direct = OemReflection.readField(record, "packageName") as? String
        if (direct != null) return direct
        val info = OemReflection.readField(record, "info") ?: return null
        return OemReflection.readField(info, "packageName") as? String
    }

    /**
     * 这个 ActivityRecord 现在是否按后台挂机接管。接管的同时登记任务并加入省电豁免。
     * 判定规则见 [FloatKeepAlivePolicy]。
     */
    fun shouldKeep(record: Any?, userLeaving: Boolean = false, foregroundExempt: Boolean = false): Boolean {
        if (record == null) return false
        val task = OemReflection.readField(record, "task") ?: OemReflection.readField(record, "mTask")
        val taskId = (task?.let { OemReflection.readField(it, "mTaskId") } as? Int) ?: -1
        if (effective && snapshotReloadDue() && isFloating(taskId)) {
            // 广播可能丢失或迟到：保活判定节流重读一次快照，关闭后台挂机后不因旧快照继续接管。
            maybeReloadSnapshot()
        }
        if (!effective) {
            // 暂停时开关未生效，可能是设置广播没同步到 system_server 的快照（界面上已开、这里还是旧值）。
            // 任务仍在贴边浮标列表里时节流重读一次，手动贴边同样需要兜底。
            if (
                FloatKeepAlivePolicy.shouldReloadSnapshot(
                    dockingSupported = ColorOsPlatform.isDockingSupported,
                    userLeaving = userLeaving,
                    floating = { isFloating(taskIdOfRecord(record)) },
                )
            ) {
                maybeReloadSnapshot()
            }
            if (!effective) return false
        }
        if (OemReflection.readField(record, "finishing") == true) return false
        if (task == null || taskId <= 0) return false
        // 灵动窗口清除/关闭已按任务号释放：不再接管该任务的暂停/停止/可见性，交还系统正常后台生命周期。
        if (isReleased(taskId)) return false
        // 用户主动关窗时保活必须让路：贴边浮标展开的任务通常仍在贴边浮标列表里，
        // 不让路时关闭只会把应用暂停、窗口不消失。
        if (TaskCloseGuard.active(taskId)) return false
        val recordPackage = packageOfRecord(record)
        val foreground = foregroundRecord?.get()
        if (
            FloatKeepAlivePolicy.foregroundYields(
                recordPackage = recordPackage,
                recordTaskId = taskId,
                foregroundPackage = foregroundPackage,
                foregroundTaskId = if (foreground != null) taskIdOfRecord(foreground) else -1,
                recordIsForeground = foreground != null && record === foreground,
                userLeaving = userLeaving,
                foregroundExempt = foregroundExempt,
            )
        ) return false
        if (!isFloating(taskId)) {
            // 轻击横条「先回桌面再收窗」：贴边浮标要等回桌面转场结束才建立，
            // 应用在转场里就可能已被暂停或停止。命中待收标记时先按保活处理，
            // 否则后台挂机对手动轻击收窗的应用不生效（手动拖到边缘收窗时应用仍在运行，不受影响）。
            val pkg = recordPackage
            if (!PendingDock.matches(pkg, taskId)) return false
            if (pendingDockLogged.add(taskId)) {
                ModuleLog.infoRepeatable("FLOAT_KEEP_ALIVE_PENDING_DOCK_task" + taskId + "_" + pkg)
            }
        }
        if (keptRecords[taskId]?.get() !== record) {
            keptRecords[taskId] = WeakReference(record)
        }
        exemption.exemptFloat(record)
        return true
    }

    /** 贴边浮标控制器实例（不带异常）；控制器不可用时返回 null。 */
    private fun controllerInstance(): Any? {
        val getInstance = getInstanceMethod ?: return null
        return runCatching { getInstance.invoke(null) }.getOrNull()
    }

    /** 当前贴边浮标列表里的全部任务号。 */
    private fun floatingTaskIds(): List<Int> {
        val controller = controllerInstance() ?: return emptyList()
        val infos =
            (runCatching { OemReflection.callNoArg(controller, "getFloatHandleInfoList") }
                .getOrNull() as? List<*>)
                ?: return emptyList()
        return infos.mapNotNull { info ->
            val taskId =
                (OemReflection.readField(info, "taskId") as? Int)
                    ?: (OemReflection.callNoArg(info, "getTaskId") as? Int)
                    ?: return@mapNotNull null
            taskId.takeIf { it > 0 }
        }
    }

    /** 宿主任务树里按任务号取 Task；取不到返回 null。 */
    private fun findTaskById(taskId: Int): Any? {
        val controller = controllerInstance() ?: return null
        return runCatching {
            val atms = OemReflection.readField(controller, "mAtms") ?: return@runCatching null
            val root = OemReflection.readField(atms, "mRootWindowContainer")
                ?: return@runCatching null
            OemReflection.call(root, "anyTaskForId", taskId, 0)
        }.getOrNull()
    }

    /** 任务当前顶层未结束的 ActivityRecord；取不到返回 null。 */
    private fun topRecordOfTask(task: Any?): Any? {
        val target = task ?: return null
        for (name in TOP_ACTIVITY_METHODS) {
            val record =
                runCatching {
                    OemReflection.findMethodByArity(target.javaClass, name, 0)?.invoke(target)
                }.getOrNull() ?: continue
            if (OemReflection.readField(record, "finishing") != true) return record
        }
        return null
    }

    /**
     * 接管一个已在贴边浮标列表里的任务：补登记保活记录、补省电与 Hans 豁免，并解除可能已生效的系统冻结。
     *
     * 后台挂机开启时既有贴边任务可能是在关闭期间收窗的，ActivityRecord 已 STOPPED 且进程可能已被
     * Hans 冻结；不先接管/解冻，之后点开浮标时系统发出的恢复事务会落到冻结进程上，表现为
     * 「浮窗出现但页面无法操作」。这里只做模块侧登记、豁免与解冻，不移动任务、不抢焦点。
     */
    fun takeOverFloatingTask(taskId: Int): Boolean {
        if (!effective || taskId <= 0 || !isFloating(taskId)) return false
        if (isReleased(taskId) || TaskCloseGuard.active(taskId)) return false
        val record = topRecordOfTask(findTaskById(taskId)) ?: return false
        val kept = shouldKeep(record, foregroundExempt = true)
        if (kept) {
            exemption.unfreezeRecord(record)
            ModuleLog.infoRepeatable(
                "FLOAT_KEEP_ALIVE_TAKEOVER_task" + taskId + "_" +
                    (packageOfRecord(record) ?: "?"),
            )
        }
        return kept
    }

    /** 后台挂机开启时接管全部已在贴边浮标列表里的任务；返回成功接管数。 */
    fun takeOverExistingFloatingTasks(): Int {
        if (!effective) return 0
        val taskIds = floatingTaskIds()
        var taken = 0
        for (taskId in taskIds) {
            if (takeOverFloatingTask(taskId)) taken++
        }
        if (taskIds.isNotEmpty()) {
            ModuleLog.infoRepeatable(
                "FLOAT_KEEP_ALIVE_ENABLE_TAKEOVER_n" + taken + "_of" + taskIds.size,
            )
        }
        return taken
    }

    /**
     * 可见性守卫是否生效：接管的任务保持可见，宿主做整屏重排（横竖屏切换、解锁过渡）期间放行。
     * 锁屏与息屏期间同样保持可见，否则应用会自行停止播放。
     */
    fun shouldKeepVisible(record: Any?, foregroundExempt: Boolean = false): Boolean =
        FloatKeepAlivePolicy.shouldKeepVisible(
            kept = shouldKeep(record, foregroundExempt = foregroundExempt),
            relayouting = rotationGuard.get() || unlockGuard.get(),
        )

    /** 任务是否由后台挂机负责：开关生效、仍在贴边浮标列表里，或本轮接管过。 */
    fun isKeptFloat(taskId: Int): Boolean =
        FloatKeepAlivePolicy.keepAliveTask(
            keepAliveEffective = effective,
            closing = TaskCloseGuard.active(taskId),
            released = isReleased(taskId),
            keptFloat = isFloating(taskId) || keptRecords[taskId]?.get() != null,
        )

    /** 仍在贴边浮标列表里的保活任务及其 ActivityRecord；记录已被回收的任务不计入。 */
    fun floatingKeptRecords(): List<Pair<Int, Any>> {
        if (!effective) return emptyList()
        val floating = ArrayList<Pair<Int, Any>>(4)
        keptRecords.forEach { (taskId, reference) ->
            val record = reference.get() ?: return@forEach
            if (!isFloating(taskId)) return@forEach
            floating.add(taskId to record)
        }
        return floating
    }

    /** 受自保守卫覆盖的任务记录：后台挂机开启时仍在贴边浮标列表里的保活任务。 */
    fun protectedKeptRecords(): List<Pair<Int, Any>> {
        val result = ArrayList<Pair<Int, Any>>(4)
        keptRecords.forEach { (taskId, reference) ->
            val record = reference.get() ?: return@forEach
            if (!(effective && isFloating(taskId))) return@forEach
            result.add(taskId to record)
        }
        return result
    }

    /** 是否为调用方 uid 对应的保活任务号；调用方不属于任何保活应用时返回 -1。 */
    fun keptFloatTaskOfUid(uid: Int): Int {
        if (uid <= 0) return -1
        protectedKeptRecords().forEach { (taskId, record) ->
            if ((OemReflection.callNoArg(record, "getUid") as? Int) == uid) return taskId
        }
        return -1
    }

    /** 保活应用的 uid 与主进程 pid（宿主冻结调用的参数可能是任意一种）。 */
    fun keptFloatIdentities(): Set<Int> {
        val identities = HashSet<Int>(4)
        protectedKeptRecords().forEach { (_, record) ->
            (OemReflection.callNoArg(record, "getUid") as? Int)?.let { identities.add(it) }
            val app = OemReflection.readField(record, "app")
            (OemReflection.readField(app, "pid") as? Int)?.let { identities.add(it) }
        }
        return identities
    }

    /** 仍在贴边浮标列表里的保活应用包名，按首次出现的顺序去重。 */
    fun keptFloatPackages(): List<String> =
        protectedKeptRecords().mapNotNull { (_, record) ->
            OemReflection.readField(record, "packageName") as? String
        }.distinct()

    /** 同一应用的其它任务是否仍在贴边浮标列表里：白名单要等到该应用的最后一个任务离开才撤销。 */
    fun hasOtherFloatingTask(taskId: Int, packageName: String): Boolean =
        protectedKeptRecords().any { (otherId, record) ->
            otherId != taskId && OemReflection.readField(record, "packageName") == packageName
        }

    /** 距离上次快照重读是否已超过节流间隔。 */
    private fun snapshotReloadDue(): Boolean =
        SystemClock.uptimeMillis() - lastSnapshotReloadAt.get() >= SNAPSHOT_RELOAD_MIN_INTERVAL_MS

    /** 设置快照疑似未同步时节流重读（[SNAPSHOT_RELOAD_MIN_INTERVAL_MS] 内至多一次），避免暂停路径上反复读偏好。 */
    private fun maybeReloadSnapshot() {
        val now = SystemClock.uptimeMillis()
        val last = lastSnapshotReloadAt.get()
        if (now - last < SNAPSHOT_RELOAD_MIN_INTERVAL_MS) return
        if (!lastSnapshotReloadAt.compareAndSet(last, now)) return
        val before = effective
        runCatching { configuration.forceReload() }
        val after = effective
        if (before != after) {
            ModuleLog.info("FLOAT_KEEP_ALIVE_SNAPSHOT_RELOAD_effective" + after)
        }
    }

    /** 贴边浮标任务的一类拦截首次生效时记一行，之后同类不再重复。 */
    fun logSkip(record: Any?, reason: String) {
        val target = record ?: return
        val task = OemReflection.readField(target, "task") ?: OemReflection.readField(target, "mTask")
        val taskId = (task?.let { OemReflection.readField(it, "mTaskId") } as? Int) ?: -1
        if (loggedTasks.putIfAbsent(taskId, true) == null) {
            ModuleLog.infoRepeatable("FLOAT_KEEP_ALIVE_KEEP_task" + taskId + "_" + reason)
        }
    }

    /** 贴边浮标任务被放开可见时记一行，并持续采样一段时间的进程状态。 */
    fun logRelease(record: Any?, reason: String) {
        val target = record ?: return
        val task = OemReflection.readField(target, "task") ?: OemReflection.readField(target, "mTask")
        val taskId = (task?.let { OemReflection.readField(it, "mTaskId") } as? Int) ?: -1
        if (taskId > 0) {
            // 放开可见性之后，进程会不会被宿主按后台处理，需要持续采样一段时间才能确认。
            PROC_SAMPLE_DELAYS_MS.forEach { delay ->
                handler.postDelayed({ logProcState(target, taskId, "t" + (delay / 1000)) }, delay)
            }
        }
        if (releasedTasks.putIfAbsent("$taskId/$reason", true) == null) {
            ModuleLog.info("FLOAT_KEEP_ALIVE_RELEASE_task" + taskId + "_" + reason)
        }
    }

    /** 采样进程状态：/proc/<pid>/stat 的第三列（T = 被 freezer 停住）与 freezer cgroup。 */
    private fun logProcState(record: Any?, taskId: Int, phase: String) {
        val app = OemReflection.readField(record, "app") ?: return
        val pid = (OemReflection.readField(app, "pid") as? Int) ?: return
        val stat = runCatching { java.io.File("/proc/" + pid + "/stat").readText() }.getOrNull()
        val state = stat?.substringAfterLast(")")?.trim()?.split(" ")?.firstOrNull() ?: "?"
        val freezer =
            runCatching {
                java.io.File("/proc/" + pid + "/cgroup").readText().lineSequence()
                    .firstOrNull { line -> line.contains("freezer") }?.substringAfter(":")?.trim()
            }.getOrNull() ?: "?"
        ModuleLog.info("FLOAT_KEEP_ALIVE_PROC_task" + taskId + "_" + phase + "_state" + state + "_freezer" + freezer)
    }

    /** 贴边浮标任务每经历一个不同状态记一行，用于确认息屏期间它走到哪一步。 */
    fun logStateOnce(record: Any?, stateName: String) {
        val target = record ?: return
        val task = OemReflection.readField(target, "task") ?: OemReflection.readField(target, "mTask")
        val taskId = (task?.let { OemReflection.readField(it, "mTaskId") } as? Int) ?: return
        if (stateLogged.putIfAbsent(taskId.toString() + "/" + stateName, true) != null) return
        ModuleLog.info("FLOAT_KEEP_ALIVE_STATE_task" + taskId + "_" + stateName)
    }

    /** 贴边浮标任务被抬成可见时记一行，用于确认是谁把窗口顶出来的。 */
    fun logRaised(record: Any?) {
        val target = record ?: return
        val task = OemReflection.readField(target, "task") ?: OemReflection.readField(target, "mTask")
        val taskId = (task?.let { OemReflection.readField(it, "mTaskId") } as? Int) ?: return
        if (raisedLogged.putIfAbsent(taskId, true) != null) return
        ModuleLog.info("FLOAT_KEEP_ALIVE_RAISED_task" + taskId)
    }

    private companion object {
        const val CONTROLLER_CLASS = OemClasses.FLOAT_HANDLE_CONTROLLER

        /** 读取任务栈顶 Activity 的候选方法名：按系统版本从新到旧尝试。 */
        val TOP_ACTIVITY_METHODS = listOf(
            "getTopNonFinishingActivity",
            "topRunningActivity",
            "getTopActivity",
            "topRunningActivityLocked",
        )

        /** 解锁后不把贴边浮标任务放回全屏的过渡时长（毫秒）。 */
        const val UNLOCK_SETTLE_MS = 3_000L

        /** 放开可见性后采样进程状态的时间点（毫秒）。 */
        val PROC_SAMPLE_DELAYS_MS = longArrayOf(5_000L, 30_000L, 120_000L)

        /** 两次配置重读之间的最小间隔（毫秒）。 */
        const val SNAPSHOT_RELOAD_MIN_INTERVAL_MS = 5_000L
    }
}


/**
 * 后台挂机的省电豁免：贴边浮标出现时给该应用加系统省电白名单（等于「允许完全后台运行」），
 * 离开贴边浮标后撤销。
 *
 * 依据：锁屏后应用仍在播放，但换集要新建连接、解析新域名，会被打盹状态下的后台网络限制卡住，
 * 表现为「这一集播完就停、解锁立刻继续」。加入白名单后待机桶变为 EXEMPTED，不再受限。
 * 豁免只在保活期间生效，退出贴边浮标即撤销，不留长期副作用。
 *
 * ColorOS 的 Hans 冻结不看省电白名单，贴边后息屏时 Hans 会以 `LcdOff` 场景冻结应用
 * （表现为一息屏就停），因此同时维护 Hans 的自定义白名单。找不到 Hans（非 OPlus ROM）时跳过，
 * 不影响其余保活。
 */
internal class FloatKeepAliveExemption(private val state: FloatKeepAliveState) {
    private val exemptExecutor =
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "free-idle-exempt").apply { isDaemon = true }
        }

    /** 包名 -> userId，只记模块侧加过的。 */
    private val exemptedPackages = ConcurrentHashMap<String, Int>()

    private val exemptSweepScheduled = AtomicBoolean(false)

    private var deviceIdleControllerCache: Any? = null

    private var hansInstanceMethod: Method? = null
    private var hansAddMethod: Method? = null
    private var hansRemoveMethod: Method? = null
    private var hansUnfreeze2Method: Method? = null
    private var hansUnfreeze3Method: Method? = null
    private var hansResolved = false

    /** 模块启动时先扫描一次，撤销上次异常退出残留的豁免。 */
    fun installIdleExemption() {
        exemptExecutor.execute {
            sweepExemptions()
        }
    }

    /** 解析 Hans 的白名单接口；整个进程只解析一次，找不到时留一行告警。 */
    fun resolveHans() {
        if (hansResolved) return
        hansResolved = true
        val loader = state.serverLoader ?: return
        runCatching {
            val type = Class.forName(HANS_MANAGER_CLASS, false, loader)
            hansInstanceMethod = type.getDeclaredMethod("getInstance").apply { isAccessible = true }
            hansAddMethod = findHansWhiteMethod(type, "addCustomizeWhiteApp")
            hansRemoveMethod = findHansWhiteMethod(type, "removeCustomizeWhiteApp")
            hansUnfreeze2Method = findHansUnfreezeMethod(type, "unFreezeForwl", 2)
            hansUnfreeze3Method = findHansUnfreezeMethod(type, "unFreezeForwl", 3)
        }
        if (hansAddMethod != null && hansRemoveMethod != null) {
            ModuleLog.install("FLOAT_KEEP_ALIVE_HANS_API_READY")
        } else {
            ModuleLog.warn("FLOAT_KEEP_ALIVE_HANS_API_MISSING")
        }
    }

    /**
     * 解除保活任务可能已经生效的系统冻结。
     *
     * 后台挂机开启前收成贴边、或模块接管前已被系统冻结的进程，在点开浮标时只靠系统恢复事务
     * 无法真正唤醒（进程冻结期间收不到 onStart/onResume，浮窗出现但页面无响应）。这里先让
     * OplusHansManager 走正常解冻状态机，再兜底调用 Process.setProcessFrozen(..., false)；
     * 两者都是系统已有的解冻入口，不抢焦点、不改变任务可见性或输入。
     */
    fun unfreezeRecord(record: Any?) {
        val target = record ?: return
        val uid = recordUid(target)
        val pid = recordPid(target)
        if (uid <= 0 && pid <= 0) return
        val taskId = state.taskIdOfRecord(target)
        val hans = unfreezeViaHans(uid)
        val direct = if (pid > 0 && uid > 0) unfreezeProcessDirect(pid, uid) else false
        ModuleLog.infoRepeatable(
            "FLOAT_KEEP_ALIVE_UNFREEZE_task" + taskId +
                "_uid" + uid +
                "_pid" + pid +
                "_hans" + (if (hans) 1 else 0) +
                "_direct" + (if (direct) 1 else 0),
        )
    }

    private fun unfreezeViaHans(uid: Int): Boolean {
        if (uid <= 0) return false
        resolveHans()
        val instance =
            hansInstanceMethod?.let { method ->
                runCatching { method.invoke(null) }.getOrNull()
            } ?: return false
        return runCatching {
            val method3 = hansUnfreeze3Method
            if (method3 != null) {
                method3.invoke(instance, uid, UNFREEZE_REASON, "")
                true
            } else {
                val method2 = hansUnfreeze2Method ?: return@runCatching false
                method2.invoke(instance, uid, UNFREEZE_REASON)
                true
            }
        }.getOrDefault(false)
    }

    /** 底层解冻兜底：Process.setProcessFrozen(pid, uid, false)。 */
    private fun unfreezeProcessDirect(pid: Int, uid: Int): Boolean {
        if (pid <= 0 || uid <= 0) return false
        return runCatching {
            val type = Class.forName("android.os.Process")
            val method =
                OemReflection.findMethod(
                    type,
                    "setProcessFrozen",
                    Int::class.javaPrimitiveType!!,
                    Int::class.javaPrimitiveType!!,
                    Boolean::class.javaPrimitiveType!!,
                ) ?: return@runCatching false
            method.invoke(null, pid, uid, false)
            true
        }.getOrDefault(false)
    }

    private fun recordUid(record: Any): Int {
        (OemReflection.callNoArg(record, "getUid") as? Int)?.let { if (it > 0) return it }
        val info = OemReflection.readField(record, "info")
        val appInfo =
            OemReflection.readField(info, "applicationInfo")
                ?: OemReflection.readField(info, "mApplicationInfo")
        return (OemReflection.readField(appInfo, "uid") as? Int) ?: -1
    }

    private fun recordPid(record: Any): Int {
        val app = OemReflection.readField(record, "app")
        return (OemReflection.readField(app, "pid") as? Int)
            ?: (OemReflection.readField(app, "mPid") as? Int)
            ?: (OemReflection.callNoArg(record, "getPid") as? Int)
            ?: -1
    }

    /** 按名字与参数形状找 Hans 解冻入口（int uid + String reason [+ String info]）。 */
    private fun findHansUnfreezeMethod(type: Class<*>, name: String, parameterCount: Int): Method? =
        (type.methods.asList() + type.declaredMethods.asList())
            .filter { it.name == name && it.parameterCount == parameterCount }
            .firstOrNull { method ->
                val types = method.parameterTypes
                types[0] == Int::class.javaPrimitiveType &&
                    types.drop(1).all { it == String::class.java }
            }
            ?.apply { isAccessible = true }

    /** 贴边浮标任务被接管时加入省电白名单与 Hans 自定义白名单；同一包只加一次。 */
    fun exemptFloat(record: Any?) {
        if (!state.effective) return
        val pkg = OemReflection.readField(record, "packageName") as? String
        if (pkg.isNullOrEmpty()) return
        val userId = (OemReflection.readField(record, "mUserId") as? Int) ?: 0
        if (exemptedPackages.putIfAbsent(pkg, userId) != null) return
        exemptExecutor.execute {
            if (!state.effective) {
                exemptedPackages.remove(pkg)
                return@execute
            }
            val ok = runCatching { deviceIdleCall("addPowerSaveWhitelistApp", pkg) }.getOrDefault(false)
            if (ok) {
                ModuleLog.info("FLOAT_KEEP_ALIVE_EXEMPT_" + pkg)
            } else {
                ModuleLog.warn("FLOAT_KEEP_ALIVE_EXEMPT_FAILED_" + pkg)
            }
            // Hans 冻结不看 doze 白名单，另挂它那套自定义白名单（息屏 LcdOff 时用）。
            hansCustomWhite(pkg, true)
        }
        scheduleExemptSweep()
    }

    /**
     * 贴边动作本身同步白名单。
     *
     * 依据：一次放回全屏（`resetFlexibleTaskToFullScreen`）会让白名单复查把该包当成「已离开贴边浮标」
     * 而撤销白名单；重新贴边时没有任何 ActivityRecord 钩子被触发，接管判定不会重跑，下次息屏 Hans 仍会冻结。
     * 因此白名单在 `addFloatHandle*` 上补挂、在 `removeFloatHandle*` 上撤销，不依赖状态变化。
     */
    fun onFloatHandleAdded(args: List<Any?>) {
        if (!state.effective) return
        val taskId = FloatKeepAliveReflection.taskIdFromArgs(args)
        if (taskId <= 0) return
        val record = state.keptRecords[taskId]?.get()
        var pkg = OemReflection.readField(record, "packageName") as? String
        if (pkg.isNullOrEmpty()) {
            for (arg in args) {
                val candidate = OemReflection.readField(arg, "packageName") as? String
                if (!candidate.isNullOrEmpty()) {
                    pkg = candidate
                    break
                }
            }
        }
        if (pkg.isNullOrEmpty()) return
        hansCustomWhite(pkg, true)
        if (exemptedPackages.putIfAbsent(pkg, 0) == null) {
            val target = pkg
            exemptExecutor.execute {
                if (!state.effective) {
                    exemptedPackages.remove(target)
                    return@execute
                }
                runCatching { deviceIdleCall("addPowerSaveWhitelistApp", target) }
            }
            scheduleExemptSweep()
        }
    }

    /** 贴边浮标被摘时撤销白名单；同包还有别的贴边浮标就保留。 */
    fun onFloatHandleRemoved(taskId: Int) {
        val record = state.keptRecords[taskId]?.get() ?: return
        val pkg = OemReflection.readField(record, "packageName") as? String ?: return
        if (state.hasOtherFloatingTask(taskId, pkg)) return
        hansCustomWhite(pkg, false)
        exemptedPackages.remove(pkg)
        exemptExecutor.execute { runCatching { deviceIdleCall("removePowerSaveWhitelistApp", pkg) } }
    }

    /**
     * 灵动窗口清除/关闭后按任务号撤销应用豁免：同包仍有其它贴边/保活任务时保留
     * （避免误伤同包其它任务/微信等已挂机任务）。调用方已移除本任务 keptRecords，
     * 因此包名由调用方传入，派生自该任务记录或卡片包名。
     */
    fun releaseForTask(taskId: Int, pkg: String) {
        if (pkg.isBlank()) return
        if (state.hasOtherFloatingTask(taskId, pkg)) return
        hansCustomWhite(pkg, false)
        exemptedPackages.remove(pkg)
        exemptExecutor.execute { runCatching { deviceIdleCall("removePowerSaveWhitelistApp", pkg) } }
        ModuleLog.infoRepeatable("FLOAT_KEEP_ALIVE_EXEMPT_RELEASE_task" + taskId + "_" + pkg)
    }

    /** 后台挂机关闭时立即撤销全部省电与 Hans 自定义白名单，不等周期复查。 */
    fun releaseAll(reason: String) {
        val packages = exemptedPackages.keys.toList()
        packages.forEach { exemptedPackages.remove(it) }
        exemptExecutor.execute {
            packages.forEach { pkg ->
                val ok = runCatching { deviceIdleCall("removePowerSaveWhitelistApp", pkg) }.getOrDefault(false)
                if (ok) {
                    ModuleLog.info("FLOAT_KEEP_ALIVE_EXEMPT_OFF_" + pkg)
                } else {
                    ModuleLog.warn("FLOAT_KEEP_ALIVE_EXEMPT_OFF_FAILED_" + pkg)
                }
                hansCustomWhite(pkg, false)
            }
            if (packages.isNotEmpty()) {
                ModuleLog.infoRepeatable("FLOAT_KEEP_ALIVE_EXEMPT_RELEASE_ALL_n" + packages.size + "_" + reason)
            }
            // 并发在途的添加任务即使抢在同一执行队列前，也会被这次兜底复查清掉。
            sweepExemptions()
        }
    }

    private fun scheduleExemptSweep(delayMs: Long = EXEMPT_SWEEP_MS) {
        if (exemptSweepScheduled.compareAndSet(false, true)) {
            state.handler.postDelayed(
                {
                    exemptSweepScheduled.set(false)
                    exemptExecutor.execute { sweepExemptions() }
                },
                delayMs,
            )
        }
    }

    /** 撤销已离开贴边浮标/实时表的应用的豁免；保护全部关闭时全部撤销。 */
    private fun sweepExemptions() {
        val stillFloating = HashSet<String>()
        if (state.protectionActive) {
            state.protectedKeptRecords().forEach { (_, record) ->
                (OemReflection.readField(record, "packageName") as? String)?.let { stillFloating.add(it) }
            }
        }
        val released = FloatKeepAliveBackgroundPolicy.releasedPackages(exemptedPackages.keys, stillFloating)
        released.forEach { pkg ->
            exemptedPackages.remove(pkg)
            val ok = runCatching { deviceIdleCall("removePowerSaveWhitelistApp", pkg) }.getOrDefault(false)
            if (ok) {
                ModuleLog.info("FLOAT_KEEP_ALIVE_EXEMPT_OFF_" + pkg)
            } else {
                ModuleLog.warn("FLOAT_KEEP_ALIVE_EXEMPT_OFF_FAILED_" + pkg)
            }
            hansCustomWhite(pkg, false)
        }
        if (exemptedPackages.isNotEmpty()) scheduleExemptSweep()
    }

    private fun deviceIdleCall(method: String, pkg: String): Boolean {
        val iface = deviceIdleController() ?: return false
        val m = iface.javaClass.getMethod(method, String::class.java)
        m.invoke(iface, pkg)
        return true
    }

    private fun deviceIdleController(): Any? {
        deviceIdleControllerCache?.let { return it }
        val binder =
            Class.forName("android.os.ServiceManager")
                .getMethod("getService", String::class.java)
                .invoke(null, "deviceidle") as? android.os.IBinder ?: return null
        val stub = Class.forName("android.os.IDeviceIdleController\$Stub")
        val iface =
            stub.getMethod("asInterface", android.os.IBinder::class.java).invoke(null, binder)
                ?: return null
        deviceIdleControllerCache = iface
        return iface
    }

    /** 把包名加入或移出 Hans 的自定义白名单；接口不可用时静默跳过。 */
    private fun hansCustomWhite(pkg: String, add: Boolean) {
        resolveHans()
        val method = (if (add) hansAddMethod else hansRemoveMethod) ?: return
        val getInstance = hansInstanceMethod ?: return
        val instance = runCatching { getInstance.invoke(null) }.getOrNull() ?: return
        val value = if (method.parameterTypes[0].isArray) arrayOf(pkg) else arrayListOf(pkg)
        runCatching { method.invoke(instance, value) }
            .onSuccess { ModuleLog.info("FLOAT_KEEP_ALIVE_HANS_WHITE_" + (if (add) "+" else "-") + pkg) }
            .onFailure { ModuleLog.warn("FLOAT_KEEP_ALIVE_HANS_WHITE_FAILED_" + pkg, it) }
    }

    /** 按名字找单参重载：签名随 ROM 版本变化，参数是集合或 String[] 都接受，集合优先。 */
    private fun findHansWhiteMethod(type: Class<*>, name: String): Method? {
        val candidates =
            (type.methods.asList() + type.declaredMethods.asList())
                .filter { it.name == name && it.parameterCount == 1 }
        val method =
            candidates.firstOrNull { FloatKeepAliveBackgroundPolicy.acceptsCollection(it.parameterTypes[0]) }
                ?: candidates.firstOrNull {
                    FloatKeepAliveBackgroundPolicy.acceptsStringArray(it.parameterTypes[0])
                }
        return method?.apply { isAccessible = true }
    }

    private companion object {
        /** 复查豁免的时间间隔（毫秒）。 */
        const val EXEMPT_SWEEP_MS = 60_000L

        /** ColorOS 的 Hans 冻结管理器：贴边期间要挂它的自定义白名单，息屏才不会被冻结。 */
        const val HANS_MANAGER_CLASS = "com.android.server.am.OplusHansManager"

        /** 模块侧解冻原因串，便于系统日志识别；仅用于日志/场景状态。 */
        const val UNFREEZE_REASON = "FreeKeepAlive"
    }
}


/**
 * 游戏应用识别：判断包名是不是游戏，供可见性守卫与移出守卫区分游戏与其它应用。
 *
 * 判定依据见 [FloatKeepAliveGamePolicy]；本类只负责取数：先问 ColorOS 自己的游戏识别
 * （GameManagerServiceExtImpl，云端包名表），问不到再读 ApplicationInfo 的类别与引擎库目录。
 * 结果按包名缓存，每个包名只判定一次。
 */
internal class FloatKeepAliveGameDetector(private val module: XposedModule) {
    /** GameManagerServiceExtImpl 的实例与方法：宿主第一次调用 `isGamePkg` 时捕获，之后用来查询。 */
    private var gameExtInstance: Any? = null
    private var gameExtMethod: Method? = null

    /** 游戏判定缓存：包名 -> 是否游戏。 */
    private val gameCache = ConcurrentHashMap<String, Boolean>()
    private val gameDetectLogged = ConcurrentHashMap<String, Boolean>()

    /**
     * 捕获 ColorOS 的游戏识别入口。
     *
     * GameManagerServiceExtImpl 没有公开的取实例方法，宿主会频繁调用它的 `isGamePkg(String)`。
     * 这里挂观察钩子：第一次被调用时记住实例，之后就能按需查询任意包名，
     * 顺带把宿主已经判定的结果写入缓存。
     */
    fun install(classLoader: ClassLoader) {
        val type = runCatching { classLoader.loadClass(GAME_MANAGER_EXT) }.getOrNull()
        if (type == null) {
            ModuleLog.warn("FLOAT_KEEP_ALIVE_NO_GAME_EXT")
            return
        }
        val methods =
            FloatKeepAliveReflection.declaredMethodsNamed(type, "isGamePkg")
                .filter { it.parameterCount == 1 && it.parameterTypes[0] == String::class.java }
        if (methods.isEmpty()) {
            ModuleLog.warn("FLOAT_KEEP_ALIVE_NO_IS_GAME_PKG")
            return
        }
        methods.forEachIndexed { index, method ->
            if (gameExtMethod == null) gameExtMethod = method
            runCatching {
                module
                    .hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.game_detect_$index")
                    .intercept { hookCall ->
                        val proceeded = hookCall.proceed()
                        val instance = hookCall.thisObject
                        if (instance != null) gameExtInstance = instance
                        val pkg = hookCall.getArg(0) as? String
                        if (pkg != null && proceeded is Boolean) gameCache[pkg] = proceeded
                        proceeded
                    }
            }
        }
        ModuleLog.install("FLOAT_KEEP_ALIVE_GAME_DETECT_HOOKED_" + methods.size)
    }

    /** ActivityRecord 是否属于游戏应用：按记录的包名判断。 */
    fun isGameRecord(record: Any?): Boolean =
        isGamePackage(OemReflection.readField(record, "packageName") as? String)

    /**
     * 包名是否属于游戏应用。缓存未命中时先问宿主的游戏识别，再按应用类别与引擎库判定；
     * 每个包名的判定结果记一行日志。
     */
    fun isGamePackage(pkg: String?): Boolean {
        if (pkg.isNullOrEmpty()) return false
        gameCache[pkg]?.let { return it }
        var result = false
        runCatching {
            val method = gameExtMethod
            val instance = gameExtInstance
            if (method != null) {
                method.apply { isAccessible = true }
                val value = if (instance != null) method.invoke(instance, pkg) else method.invoke(null, pkg)
                if (value is Boolean) result = value
            }
        }
        if (!result) {
            runCatching {
                val pm = Class.forName("android.app.AppGlobals").getMethod("getPackageManager").invoke(null)
                val info =
                    pm.javaClass
                        .getMethod(
                            "getApplicationInfo",
                            String::class.java,
                            Int::class.javaPrimitiveType,
                            Int::class.javaPrimitiveType,
                        ).invoke(pm, pkg, 0, 0)
                val category =
                    info?.javaClass?.getField("category")?.getInt(info)
                        ?: FloatKeepAliveGamePolicy.CATEGORY_UNDEFINED
                result = FloatKeepAliveGamePolicy.isGame(category) { info != null && hasGameEngineLibrary(info) }
            }
        }
        gameCache[pkg] = result
        if (gameDetectLogged.putIfAbsent(pkg, true) == null) {
            ModuleLog.info("FLOAT_KEEP_ALIVE_GAME_DETECT_" + pkg + "_" + result)
        }
        return result
    }

    /**
     * 按 APK 自带的引擎库判定是不是游戏：只读 nativeLibraryDir 的目录名，不解析 APK，
     * 代价是一次目录列举。比 Activity 名更稳：游戏更换自定义启动 Activity 后引擎库仍然存在。
     */
    private fun hasGameEngineLibrary(info: Any): Boolean =
        runCatching {
            val dir = info.javaClass.getField("nativeLibraryDir").get(info) as? String ?: return false
            java.io.File(dir).list()?.any { it in FloatKeepAliveGamePolicy.GAME_ENGINE_LIBS } == true
        }.getOrDefault(false)

    private companion object {
        /** ColorOS 的游戏识别入口（云端包名表）。 */
        const val GAME_MANAGER_EXT = "com.android.server.app.GameManagerServiceExtImpl"
    }
}

// 合并自：FloatKeepAliveEnvironmentGuard、FloatKeepAliveEjectGuard、FloatKeepAliveFreezeGuard、FloatKeepAliveFloatListSync



/**
 * 后台挂机的代答守卫：对正在接管的贴边浮标应用伪装成「仍在亮屏前台运行」。
 *
 * 应用贴边成贴边浮标后，在宿主看来已是后台，省电与锁屏策略逐项生效；视频类应用在换集前
 * 会查询屏幕、锁屏、窗口可见性与电源状态，不满足即不连播。本类按调用方识别保活应用，
 * 只对它改写下列应答，其它进程不受影响：
 * - 音频焦点：允许申请；
 * - 电源与显示：亮屏、未进入省电、显示状态为亮屏；
 * - 锁屏：未锁屏；
 * - 息屏广播：不投递；窗口可见性：保持可见。
 * 开关随时可改，每次调用都按当前设置判断，不依赖安装时的取值。
 */
internal class FloatKeepAliveEnvironmentGuard(
    private val module: XposedModule,
    private val state: FloatKeepAliveState,
) {
    private val focusAllowedLogged = ConcurrentHashMap<String, Boolean>()
    private val awakeLogged = ConcurrentHashMap<String, Boolean>()
    private val screenOffLogged = ConcurrentHashMap<String, Boolean>()
    private val clientKeepLogged = ConcurrentHashMap<String, Boolean>()
    private val displayLogged = ConcurrentHashMap<String, Boolean>()
    private val keyguardLogged = ConcurrentHashMap<String, Boolean>()

    /** 保活应用包名缓存及其写入时刻：窗口可见性回调很频繁，不能每次都遍历任务。 */
    private var keptPackagesCache: Set<String>? = null
    private var keptPackagesAt = 0L

    /**
     * 保活期间放行音频焦点。
     *
     * ColorOS 的音频加固（`HardeningEnforcer.blockFocusMethod`）不允许后台应用申请音频焦点
     * （AppOps 只给前台）。应用贴边成贴边浮标后就是后台，换集或换曲时重新申请焦点被拒，
     * 播放自行停止，回到前台才恢复。后台挂机的语义是「这个应用仍在提供服务」，因此判为不拦截。
     */
    fun installAudioFocusGuard(classLoader: ClassLoader) {
        val enforcerClass = runCatching { classLoader.loadClass(HARDENING_ENFORCER_CLASS) }.getOrNull() ?: return
        val method =
            OemReflection.findMethod(
                enforcerClass,
                "blockFocusMethod",
                Int::class.javaPrimitiveType!!,
                Int::class.javaPrimitiveType!!,
                String::class.java,
                Int::class.javaPrimitiveType!!,
                String::class.java,
                String::class.java,
                Int::class.javaPrimitiveType!!,
                AudioAttributes::class.java,
            ) ?: return
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.float_keep_alive.audio_focus")
            .intercept { hookCall ->
                if (!state.protectionActive) return@intercept hookCall.proceed()
                val uid = hookCall.getArg(0) as? Int ?: -1
                val taskId = state.keptFloatTaskOfUid(uid)
                if (FloatKeepAliveBackgroundPolicy.isKeptCaller(taskId)) {
                    logFocusAllowed(taskId, uid)
                    false
                } else {
                    hookCall.proceed()
                }
            }
    }

    private fun logFocusAllowed(taskId: Int, uid: Int) {
        if (focusAllowedLogged.putIfAbsent(taskId.toString(), true) != null) return
        ModuleLog.info("FLOAT_KEEP_ALIVE_FOCUS_task" + taskId + "_uid" + uid + "_allowed")
    }

    /**
     * 对保活应用伪装成「亮屏、未进入省电」。
     *
     * 视频类应用在播放下一集前普遍会查询 `PowerManager.isInteractive()`，息屏时不自动连播，
     * 贴边浮标里的播放因此停在换集那一刻。只对调用方属于保活应用的查询改写应答。
     */
    fun installAwakeGuard(classLoader: ClassLoader) {
        val binderClass = runCatching { classLoader.loadClass(POWER_BINDER_CLASS) }.getOrNull() ?: return
        hookAwakeAnswer(binderClass, "isInteractive", true)
        hookAwakeAnswer(binderClass, "isDeviceIdleMode", false)
        hookAwakeAnswer(binderClass, "isLightDeviceIdleMode", false)
    }

    private fun hookAwakeAnswer(binderClass: Class<*>, name: String, answer: Boolean) {
        val method = OemReflection.findMethod(binderClass, name) ?: return
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.float_keep_alive.awake_" + name)
            .intercept { hookCall ->
                if (!state.protectionActive) return@intercept hookCall.proceed()
                val uid = Binder.getCallingUid()
                val taskId = state.keptFloatTaskOfUid(uid)
                if (FloatKeepAliveBackgroundPolicy.isKeptCaller(taskId)) {
                    logAwakeAnswer(name, taskId, uid)
                    answer
                } else {
                    hookCall.proceed()
                }
            }
    }

    private fun logAwakeAnswer(name: String, taskId: Int, uid: Int) {
        if (awakeLogged.putIfAbsent(name + "/" + taskId, true) != null) return
        ModuleLog.info("FLOAT_KEEP_ALIVE_AWAKE_" + name + "_task" + taskId + "_uid" + uid)
    }

    /**
     * 不把息屏广播投给正在接管的贴边浮标应用。
     *
     * 视频类应用收到 `ACTION_SCREEN_OFF` 后会把自己标成「息屏」，当前这一集继续播放，
     * 但下一集不自动连播；亮屏时同样的换集正常，因此判断依据是屏幕状态，不是焦点或进程档位。
     * 做法只在这一条广播上把保活应用的包名加进 `excludedPackages`，其它应用照常收到。
     */
    fun installScreenOffGuard(classLoader: ClassLoader) {
        val controllerClass = runCatching { classLoader.loadClass(BROADCAST_CONTROLLER_CLASS) }.getOrNull() ?: return
        val method =
            controllerClass.declaredMethods.firstOrNull {
                it.name == "broadcastIntentLocked" && it.parameterCount >= 20
            }?.apply { isAccessible = true } ?: return
        val excludedIdx = FloatKeepAliveBackgroundPolicy.excludedPackagesIndex(method.parameterTypes.asList())
        if (excludedIdx < 0) return
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.float_keep_alive.screen_off")
            .intercept { hookCall ->
                if (!state.protectionActive) return@intercept hookCall.proceed()
                val action = (hookCall.getArg(3) as? android.content.Intent)?.action
                if (action != android.content.Intent.ACTION_SCREEN_OFF) {
                    hookCall.proceed()
                } else {
                    val packages = state.keptFloatPackages()
                    if (packages.isEmpty()) {
                        hookCall.proceed()
                    } else {
                        val args = Array<Any?>(method.parameterCount) { hookCall.getArg(it) }
                        val previous = (args[excludedIdx] as? Array<*>)?.filterIsInstance<String>() ?: emptyList()
                        args[excludedIdx] = FloatKeepAliveBackgroundPolicy.mergeExcludedPackages(previous, packages)
                        logScreenOffSkipped(packages)
                        hookCall.proceed(args)
                    }
                }
            }
    }

    private fun logScreenOffSkipped(packages: List<String>) {
        val key = packages.joinToString(",")
        if (screenOffLogged.putIfAbsent(key, true) != null) return
        ModuleLog.info("FLOAT_KEEP_ALIVE_SCREEN_OFF_skipped_" + key)
    }

    /**
     * 锁屏期间仍然向应用报告「窗口可见」。
     *
     * 窗口管理器侧该任务照旧不可见（不会显示在锁屏上），这里只改下发给应用的那一个标志：
     * 应用侧 `onWindowVisibilityChanged(true)` 与 `View.isShown()` 保持可见。
     * 对视频类应用是关键路径：锁屏后播完当前集、准备连播下一集时，窗口被判为不可见就不连播；
     * 亮屏贴边时窗口可见，连播正常。
     */
    fun installClientVisibleKeepOn(classLoader: ClassLoader) {
        val tokenClass = runCatching { classLoader.loadClass(OemClasses.WINDOW_TOKEN) }.getOrNull() ?: return
        val method =
            OemReflection.findMethod(tokenClass, "setClientVisible", Boolean::class.javaPrimitiveType!!) ?: return
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.float_keep_alive.client_visible_keep")
            .intercept { hookCall ->
                if (!state.protectionActive) return@intercept hookCall.proceed()
                val visible = hookCall.getArg(0) as? Boolean
                val target = hookCall.thisObject
                if (visible == false && target != null) {
                    val keep =
                        (target.javaClass.name == OemClasses.ACTIVITY_RECORD && state.shouldKeep(target)) ||
                            tokenBelongsToKeptFloat(target)
                    if (keep) {
                        logClientKeep(target)
                        return@intercept hookCall.proceed(arrayOf<Any?>(true))
                    }
                }
                hookCall.proceed()
            }
    }

    /** 窗口级 token（不是 ActivityRecord）是否属于保活应用：看它自身或它下面窗口的包名。 */
    private fun tokenBelongsToKeptFloat(token: Any?): Boolean {
        val packages = keptFloatPackagesCached()
        if (packages.isEmpty()) return false
        val direct = OemReflection.readField(token, "packageName") as? String
        if (direct != null) return direct in packages
        val windows = OemReflection.readField(token, "mWindows") as? List<*> ?: return false
        for (window in windows) {
            val attrs = OemReflection.readField(window, "mAttrs") ?: continue
            val packageName = OemReflection.readField(attrs, "packageName") as? String ?: continue
            if (packageName in packages) return true
        }
        return false
    }

    /** 保活应用包名集合：[KEPT_PACKAGES_TTL_MS] 内复用上一次的结果。 */
    private fun keptFloatPackagesCached(): Set<String> {
        val now = SystemClock.uptimeMillis()
        FloatKeepAliveBackgroundPolicy.usablePackageCache(keptPackagesCache, now - keptPackagesAt, KEPT_PACKAGES_TTL_MS)
            ?.let { return it }
        val packages = state.keptFloatPackages().toHashSet()
        keptPackagesCache = packages
        keptPackagesAt = now
        return packages
    }

    private fun logClientKeep(record: Any?) {
        val taskId = state.taskIdOfRecord(record)
        if (clientKeepLogged.putIfAbsent(taskId.toString(), true) != null) return
        ModuleLog.info("FLOAT_KEEP_ALIVE_CLIENT_VISIBLE_task" + taskId + "_kept")
    }

    /**
     * 对保活应用把 `Display.getState()` 报成 STATE_ON。
     *
     * 除电源状态外，播放器还常用 `DisplayManager.getDisplayInfo(0).state` 判断屏幕是否可用；
     * 息屏时它是 STATE_OFF 或 STATE_DOZE，播放器据此不启动下一集。这里对保活应用返回一份
     * 显示状态为 STATE_ON 的副本，不修改宿主内部对象。
     */
    fun installDisplayStateGuard(classLoader: ClassLoader) {
        val cls = runCatching { classLoader.loadClass(DISPLAY_BINDER_CLASS) }.getOrNull() ?: return
        val method = OemReflection.findMethod(cls, "getDisplayInfo", Int::class.javaPrimitiveType!!) ?: return
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.float_keep_alive.display_state")
            .intercept { hookCall ->
                if (!state.protectionActive) return@intercept hookCall.proceed()
                val taskId = state.keptFloatTaskOfUid(Binder.getCallingUid())
                if (!FloatKeepAliveBackgroundPolicy.isKeptCaller(taskId)) {
                    hookCall.proceed()
                } else {
                    val info = hookCall.proceed()
                    val displayState = OemReflection.readField(info, "state") as? Int ?: -1
                    val patch =
                        FloatKeepAliveBackgroundPolicy.needsDisplayStatePatch(
                            hasDisplayInfo = info != null,
                            state = displayState,
                            screenOnState = DISPLAY_STATE_ON,
                        )
                    if (!patch) {
                        info
                    } else {
                        val patched = info?.let { copyAsScreenOn(it) }
                        if (patched == null) {
                            info
                        } else {
                            logDisplayState(taskId, displayState)
                            patched
                        }
                    }
                }
            }
    }

    /** 复制一份显示信息并把显示状态改为亮屏；宿主的内部对象保持不变，复制失败返回 null。 */
    private fun copyAsScreenOn(info: Any): Any? =
        runCatching {
            val ctor = info.javaClass.getDeclaredConstructor(info.javaClass).apply { isAccessible = true }
            val copy = ctor.newInstance(info)
            copy.javaClass.getDeclaredField("state").apply { isAccessible = true }.set(copy, DISPLAY_STATE_ON)
            copy
        }.getOrNull()

    private fun logDisplayState(taskId: Int, original: Int) {
        if (displayLogged.putIfAbsent(taskId.toString(), true) != null) return
        ModuleLog.info("FLOAT_KEEP_ALIVE_DISPLAY_task" + taskId + "_off" + original + "_reported_2")
    }

    /**
     * 对保活应用回答「没有锁屏」。
     *
     * 客户端的换集判断点是 `KeyguardManager.isKeyguardLocked()`：锁屏时整段跳过，换集不连播。
     * 它的服务端实现是 `WindowManagerService.isKeyguardLocked()`。只对保活应用的调用方返回 false，
     * 宿主内部组件走 LocalService，不受影响。
     */
    fun installKeyguardLockGuard(classLoader: ClassLoader) {
        val wmsClass = runCatching { classLoader.loadClass(OemClasses.WINDOW_MANAGER_SERVICE) }.getOrNull() ?: return
        val method = OemReflection.findMethod(wmsClass, "isKeyguardLocked") ?: return
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.float_keep_alive.keyguard_locked")
            .intercept { hookCall ->
                if (!state.protectionActive) return@intercept hookCall.proceed()
                val taskId = state.keptFloatTaskOfUid(Binder.getCallingUid())
                if (FloatKeepAliveBackgroundPolicy.isKeptCaller(taskId)) {
                    logKeyguardFaked(taskId)
                    false
                } else {
                    hookCall.proceed()
                }
            }
    }

    private fun logKeyguardFaked(taskId: Int) {
        if (keyguardLogged.putIfAbsent(taskId.toString(), true) != null) return
        ModuleLog.info("FLOAT_KEEP_ALIVE_KEYGUARD_task" + taskId + "_reported_unlocked")
    }

    private companion object {
        /** ColorOS 音频加固：决定要不要拒绝后台应用的音频焦点申请。 */
        const val HARDENING_ENFORCER_CLASS = "com.android.server.audio.HardeningEnforcer"

        /** 电源服务的 Binder 实现：应用的 isInteractive() 与省电查询都从这里过。 */
        const val POWER_BINDER_CLASS = "com.android.server.power.PowerManagerService\$BinderService"

        /** 广播分发的收口：在这里可以按包名排除某条广播的接收者。 */
        const val BROADCAST_CONTROLLER_CLASS = "com.android.server.am.BroadcastController"

        /** 显示服务的 Binder 实现：`Display.getState()` 等查询都从这里过。 */
        const val DISPLAY_BINDER_CLASS = "com.android.server.display.DisplayManagerService\$BinderService"

        /** 亮屏状态：Display.STATE_ON。 */
        const val DISPLAY_STATE_ON = 2

        /** 保活应用包名缓存的有效时长（毫秒）。 */
        const val KEPT_PACKAGES_TTL_MS = 1_000L
    }
}


/**
 * 后台挂机的移出守卫：保活期间不把贴边浮标里的任务移出贴边浮标。
 *
 * 贴边浮标里的应用仍在运行，它自己起新页面（短剧自动连播、换集）时宿主会把任务移回前台，
 * 锁屏期间则会把小窗任务直接放回全屏，解锁后用户看到的是一屏全屏窗口。三条路径各有一道拦截：
 * - `isAllowedToAdjustOptions`：识别「应用在贴边浮标内自己起新页面」，产出短时窗口；
 * - `moveTaskToFront`：窗口期内不把任务移回前台；
 * - `resetFlexibleTaskToFullScreen`：窗口来源任务在锁屏、息屏、应用内跳转或刚解锁时不放回全屏。
 * 另有一条全屏化路径诊断，不改变任何行为。
 */
internal class FloatKeepAliveEjectGuard(
    private val module: XposedModule,
    private val state: FloatKeepAliveState,
    private val gameDetector: FloatKeepAliveGameDetector,
) {
    private val floatSelfStartLogged = ConcurrentHashMap<String, Boolean>()
    private val ejectBlockedLogged = ConcurrentHashMap<Int, Boolean>()
    private val resetSkippedLogged = ConcurrentHashMap<Int, Boolean>()

    /** 贴边浮标内起新页面后的拦截窗口终点（uptimeMillis），按任务号记录：只对非游戏应用生效。 */
    private val suppressFloatEjectUntil = ConcurrentHashMap<Int, Long>()

    /**
     * 识别「贴边浮标里的非游戏应用自己起了新页面」：只识别、不改宿主的判定结果，
     * 产出是一个时间窗，供 [installEjectGuard] 使用。
     */
    fun installSelfStartObserver(classLoader: ClassLoader) {
        val flexibleClass =
            runCatching { classLoader.loadClass(OemClasses.FLEXIBLE_TASK_CONTROLLER) }.getOrNull() ?: return
        val methods =
            FloatKeepAliveReflection.declaredMethodsNamed(flexibleClass, "isAllowedToAdjustOptions")
                .filter { it.returnType == Int::class.javaPrimitiveType }
        if (methods.isEmpty()) {
            ModuleLog.warn("FLOAT_KEEP_ALIVE_NO_ADJUST_OPTIONS")
            return
        }
        methods.forEachIndexed { index, method ->
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.float_keep_alive.adjust_options_" + index)
                .intercept { hookCall ->
                    if (state.protectionActive) {
                        runCatching { noteFloatSelfStart(hookCall.args) }
                    }
                    hookCall.proceed()
                }
        }
        ModuleLog.install("FLOAT_KEEP_ALIVE_ADJUST_OPTIONS_INSTALLED_" + methods.size)
    }

    /** 从调用参数里找出仍在贴边浮标列表里的来源任务；命中「自己起新页面」时打开拦截窗口。 */
    private fun noteFloatSelfStart(args: List<Any?>) {
        var sourceTaskId = -1
        var sourcePackage: String? = null
        var lastPackage: String? = null
        var packageCount = 0
        for (arg in args) {
            val packageName = OemReflection.readField(arg, "packageName") as? String
            if (packageName != null) {
                lastPackage = packageName
                packageCount++
            }
            val task = OemReflection.readField(arg, "task") ?: OemReflection.readField(arg, "mTask")
            val taskId = (OemReflection.readField(task, "mTaskId") as? Int) ?: -1
            if (taskId > 0 && state.isFloating(taskId)) {
                sourceTaskId = taskId
                if (packageName != null) sourcePackage = packageName
            }
        }
        if (!FloatKeepAlivePolicy.isFloatSelfStart(sourceTaskId, sourcePackage, packageCount, lastPackage)) return
        if (gameDetector.isGamePackage(sourcePackage)) return
        val now = SystemClock.uptimeMillis()
        suppressFloatEjectUntil.entries.removeIf { it.value < now }
        suppressFloatEjectUntil[sourceTaskId] = now + FLOAT_EJECT_WINDOW_MS
        if (floatSelfStartLogged.putIfAbsent(sourceTaskId.toString() + "/" + sourcePackage, true) == null) {
            ModuleLog.info("FLOAT_KEEP_ALIVE_FLOAT_SELF_START_task" + sourceTaskId + "_pkg" + sourcePackage)
        }
    }

    /** 非游戏应用在贴边浮标内自己起新页面时，不让宿主把任务移回前台、摘掉贴边浮标（换集弹窗的根因）。 */
    fun installEjectGuard(classLoader: ClassLoader) {
        val controller =
            runCatching { classLoader.loadClass(OemClasses.FLOAT_HANDLE_CONTROLLER) }.getOrNull() ?: return
        val methods =
            FloatKeepAliveReflection.declaredMethodsNamed(controller, "moveTaskToFront")
                .filter { it.returnType == Void.TYPE }
        if (methods.isEmpty()) {
            ModuleLog.warn("FLOAT_KEEP_ALIVE_NO_MOVE_TASK_TO_FRONT")
            return
        }
        methods.forEachIndexed { index, method ->
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.float_keep_alive.eject_" + index)
                .intercept { hookCall ->
                    val taskId = FloatKeepAliveReflection.taskIdFromArgs(hookCall.args)
                    val guardActive = state.effective
                    val block =
                        guardActive &&
                            FloatKeepAlivePolicy.shouldBlockEject(
                                taskId = taskId,
                                floating = { state.isFloating(taskId) },
                                suppressActive = {
                                    FloatKeepAlivePolicy.isEjectSuppressed(
                                        SystemClock.uptimeMillis(),
                                        suppressFloatEjectUntil[taskId] ?: 0L,
                                    )
                                },
                            )
                    if (block) {
                        if (ejectBlockedLogged.putIfAbsent(taskId, true) == null) {
                            ModuleLog.info("FLOAT_KEEP_ALIVE_EJECT_BLOCKED_task" + taskId)
                        }
                        null
                    } else {
                        hookCall.proceed()
                    }
                }
        }
        ModuleLog.install("FLOAT_KEEP_ALIVE_EJECT_GUARD_INSTALLED_" + methods.size)
    }

    /**
     * 锁屏、息屏期间不让宿主把贴边浮标任务放回全屏。
     *
     * 宿主在 `isAllowedToAdjustOptions()` 里有一条：锁屏状态下若目标任务是小窗，直接把任务
     * `resetFlexibleTaskToFullScreen()`。保活时应用在锁屏期间还在运行，它自己启动一个新页面
     * （短剧自动连播）就会命中这条，贴边浮标被摘掉、任务变全屏。
     */
    fun installFullScreenResetGuard(classLoader: ClassLoader) {
        val flexibleClass =
            runCatching { classLoader.loadClass(OemClasses.FLEXIBLE_TASK_CONTROLLER) }.getOrNull() ?: return
        val taskClass = runCatching { classLoader.loadClass(OemClasses.TASK) }.getOrNull() ?: return
        val method =
            OemReflection.findMethod(
                flexibleClass,
                "resetFlexibleTaskToFullScreen",
                taskClass,
                Int::class.javaPrimitiveType!!,
            ) ?: return
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.float_keep_alive.fullscreen_reset")
            .intercept { hookCall ->
                val taskId = (OemReflection.readField(hookCall.getArg(0), "mTaskId") as? Int) ?: -1
                val guardActive = state.effective
                val skip =
                    FloatKeepAlivePolicy.shouldSkipFullScreenReset(
                        effective = guardActive,
                        keptFloat = { state.isProtectedTask(taskId) },
                        guarded = {
                            // 放回全屏也可能来自应用自己起新页面（短剧连播、换集），
                            // 此时任务仍是保活的贴边浮标，不能被放成全屏；用户明确从桌面
                            // 恢复该任务时让路，避免旧任务被按回贴边。
                            FloatKeepAlivePolicy.shouldGuardDesktopReturn(
                                userReturn = state.isUnfloating(taskId),
                                lockedOrOff = isLockedOrOff(hookCall.thisObject),
                                selfStartOrUnlock = FloatKeepAlivePolicy.isAppStartOnStack(Throwable().stackTrace) ||
                                    state.isUnlockSettling(),
                            )
                        },
                    )
                if (skip) {
                    logResetSkipped(taskId)
                    null
                } else {
                    hookCall.proceed()
                }
            }
    }

    private fun logResetSkipped(taskId: Int) {
        if (resetSkippedLogged.putIfAbsent(taskId, true) != null) return
        ModuleLog.info("FLOAT_KEEP_ALIVE_SKIP_FULLSCREEN_task" + taskId)
    }

    /** 宿主的小窗控制器是否处于锁屏或息屏状态。 */
    private fun isLockedOrOff(controller: Any?): Boolean {
        if (OemReflection.readField(controller, "mIsKeyGuardShowing") == true) return true
        val wms = OemReflection.readField(controller, "mFlexibleWindowManagerService")
        return OemReflection.callNoArg(wms, "isScreenOff") == true
    }

    /**
     * 全屏化路径诊断：把控制器里所有名字带 fullScreen 的方法挂一遍，
     * 保活的贴边浮标被这些方法处理时打一行（每个方法只打一次），
     * 用来定位「换集后贴边浮标自己展开」走的是哪条路径。
     */
    fun installFullScreenDiagnostics(classLoader: ClassLoader) {
        if (!ColorOsPlatform.isDockingSupported) return
        val flexibleClass =
            runCatching { classLoader.loadClass(OemClasses.FLEXIBLE_TASK_CONTROLLER) }.getOrNull() ?: return
        val seen = ConcurrentHashMap.newKeySet<String>()
        for (method in flexibleClass.declaredMethods) {
            if (!method.name.contains("ullScreen", ignoreCase = true)) continue
            runCatching {
                method.apply { isAccessible = true }
                module
                    .hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.keep.fullscreen_diag." + method.name + "." + method.parameterCount)
                    .intercept { hookCall ->
                        val taskId =
                            hookCall.args.firstOrNull()?.let { OemReflection.readField(it, "mTaskId") as? Int } ?: -1
                        if (state.isProtectedTask(taskId) && seen.add(method.name)) {
                            val frames = Throwable().stackTrace.take(6).joinToString("<-") { it.methodName }
                            ModuleLog.info(
                                "FLOAT_KEEP_ALIVE_FULLSCREEN_CALL_" + method.name + "_task" + taskId + "_" + frames,
                            )
                        }
                        hookCall.proceed()
                    }
            }
        }
    }

    private companion object {
        /** 贴边浮标内启动新页面后，覆盖「移出贴边浮标」的窗口期（毫秒）。 */
        const val FLOAT_EJECT_WINDOW_MS = 2_500L
    }
}


/**
 * 后台挂机的冻结守卫：保活的贴边浮标应用在息屏后不被冻结。
 *
 * Hans 的自定义白名单与 `secure no_frozen` 在 ColorOS 17 上不足以保证不冻结：
 * 贴边加息屏后 Hans 仍可能带着应用走 `freeze` 场景 `LcdOff`。这里在两个层面直接拦下冻结调用：
 * Hans 管理器里的 `freeze*` 方法，以及最终执行冻结的底层入口（`Process.setProcessFrozen`、
 * `CachedAppOptimizer.freezeProcess`）。参数里出现保活应用的 uid、pid 或包名即跳过这一次冻结。
 *
 * 开关关闭后不再豁免：只按「任务是否被接管过」判断，会让关闭后台挂机后已贴边的任务继续跳过冻结。
 */
internal class FloatKeepAliveFreezeGuard(
    private val module: XposedModule,
    private val state: FloatKeepAliveState,
) {
    private val hansFreezeCallLogged = ConcurrentHashMap<String, Boolean>()

    /**
     * 挂 Hans 管理器及其内部类里所有 `freeze*` 方法。
     * 返回 void 的方法命中时跳过；返回其它类型的方法无法用跳过表达结果，命中时只记一行。
     * 另挂 Hans 自己的「持有 wakelock 就免冻」判定：保活应用一律当免冻处理。
     */
    fun installHansGuard(classLoader: ClassLoader) {
        val outer = runCatching { classLoader.loadClass(HANS_MANAGER_CLASS) }.getOrNull() ?: return
        val types = ArrayList<Class<*>>(4)
        types.add(outer)
        runCatching { outer.declaredClasses.forEach { types.add(it) } }
        val methods = ArrayList<Method>(32)
        val names = ArrayList<String>(32)
        for (type in types) {
            for (method in type.declaredMethods) {
                if (!FloatKeepAliveFreezeMatch.isHansFreezeMethod(method.name.lowercase())) continue
                runCatching { method.isAccessible = true }
                methods.add(method)
                names.add(method.name + "(" + method.parameterTypes.joinToString(",") { it.simpleName } + ")")
            }
        }
        if (methods.isEmpty()) {
            ModuleLog.warn("FLOAT_KEEP_ALIVE_NO_HANS_FREEZE")
            return
        }
        ModuleLog.info("FLOAT_KEEP_ALIVE_HANS_FREEZE_METHODS_" + names.take(40).joinToString("|"))
        methods.forEachIndexed { index, method ->
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.hans.freeze_" + index)
                .intercept { hookCall ->
                    if (!state.protectionActive) {
                        return@intercept hookCall.proceed()
                    }
                    runCatching { logHansFreezeCall(method.name, hookCall.args) }
                    val kept = state.keptFloatIdentities()
                    val packages = state.keptFloatPackages().toSet()
                    val hit =
                        expandHansArguments(hookCall.args).any { argument ->
                            FloatKeepAliveFreezeMatch.hitsHansArgument(argument, kept, packages)
                        }
                    if (hit) {
                        ModuleLog.info("FLOAT_KEEP_ALIVE_HANS_FREEZE_HIT_" + method.name)
                        if (method.returnType == Void.TYPE) {
                            logHansFreezeSkipped(method.name)
                            null
                        } else {
                            hookCall.proceed()
                        }
                    } else {
                        hookCall.proceed()
                    }
                }
        }
        ModuleLog.install("FLOAT_KEEP_ALIVE_HANS_FREEZE_HOOKED_" + methods.size)
        val exempt =
            types.flatMap { it.declaredMethods.asList() }.filter {
                FloatKeepAliveFreezeMatch.isHansWakelockExemptMethod(
                    it.name,
                    returnsBoolean = it.returnType == Boolean::class.javaPrimitiveType,
                    parameterCount = it.parameterCount,
                )
            }
        exempt.forEach { method ->
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.hans.exempt_" + method.name.hashCode())
                .intercept { hookCall ->
                    if (!state.protectionActive) {
                        return@intercept hookCall.proceed()
                    }
                    val uid = hookCall.getArg(0) as? Int ?: -1
                    if (uid in state.keptFloatIdentities()) true else hookCall.proceed()
                }
        }
    }

    /**
     * 兜底：直接拦住真正执行冻结的底层入口。
     * Hans 那层的判断（白名单、wakelock 豁免）不足以保证不冻结，冻结最终要落到
     * `Process.setProcessFrozen` 或 `CachedAppOptimizer.freezeProcess`，因此这一层同样按 uid、pid 识别保活应用。
     */
    fun installLowLevelGuard(classLoader: ClassLoader) {
        var hooked = 0
        for (className in LOW_FREEZE_CLASSES) {
            val type = runCatching { classLoader.loadClass(className) }.getOrNull() ?: continue
            for (method in type.declaredMethods) {
                if (!FloatKeepAliveFreezeMatch.isLowLevelFreezeMethod(method.name.lowercase())) continue
                if (!FloatKeepAliveFreezeMatch.isGuardableReturnType(method.returnType)) continue
                runCatching { method.isAccessible = true }
                runCatching {
                    module
                        .hook(method)
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .setId("free.low_freeze_" + className.hashCode() + "_" + method.name.hashCode())
                        .intercept { hookCall ->
                            if (!state.protectionActive) {
                                return@intercept hookCall.proceed()
                            }
                            // 解冻调用（setProcessFrozen(..., false) 或 unfreeze*）必须放行：
                            // 拦下解冻会让已冻结的保活应用永远无法恢复，浮窗出现却无法操作。
                            if (!FloatKeepAliveFreezeMatch.isLowLevelFreezeCall(
                                    method.name,
                                    hookCall.args,
                                )
                            ) {
                                return@intercept hookCall.proceed()
                            }
                            val kept = state.keptFloatIdentities()
                            val hit = hookCall.args.any { argument ->
                                FloatKeepAliveFreezeMatch.hitsLowLevelArgument(argument, kept)
                            }
                            if (hit) {
                                ModuleLog.info("FLOAT_KEEP_ALIVE_LOW_FREEZE_SKIPPED_" + method.name)
                                if (method.returnType == Boolean::class.javaPrimitiveType) false else null
                            } else {
                                hookCall.proceed()
                            }
                        }
                }
                hooked++
            }
        }
        ModuleLog.install("FLOAT_KEEP_ALIVE_LOW_FREEZE_HOOKED_" + hooked)
    }

    /**
     * 展开 Hans 冻结参数里的 Bundle/集合/数组（如 freezeMultiWindows 的 freezeUids），
     * 让保活应用的 uid/pid/包名在嵌套结构里也能被命中，避免多窗场景把保活任务冻结。
     */
    private fun expandHansArguments(args: List<Any?>): List<Any?> {
        val out = ArrayList<Any?>(args.size + 4)
        fun add(value: Any?, depth: Int) {
            if (value == null || depth > 3) return
            when (value) {
                is android.os.Bundle -> {
                    for (key in value.keySet()) {
                        add(runCatching { value.get(key) }.getOrNull(), depth + 1)
                    }
                }
                is Iterable<*> -> value.forEach { add(it, depth + 1) }
                is Array<*> -> value.forEach { add(it, depth + 1) }
                is IntArray -> value.forEach { out.add(it) }
                else -> out.add(value)
            }
        }
        args.forEach { add(it, 0) }
        return out
    }

    /** 每个方法第一次被调用时打一行方法名与参数摘要，用来确认真正的冻结入口。 */
    private fun logHansFreezeCall(methodName: String, args: List<Any?>) {
        if (hansFreezeCallLogged.putIfAbsent(methodName, true) != null) return
        val summary = FloatKeepAliveFreezeMatch.summarize(args)
        ModuleLog.info("FLOAT_KEEP_ALIVE_HANS_FREEZE_CALL_" + methodName + "_" + summary)
    }

    private fun logHansFreezeSkipped(methodName: String) {
        ModuleLog.info("FLOAT_KEEP_ALIVE_HANS_FREEZE_SKIPPED_" + methodName)
    }

    private companion object {
        /** ColorOS 的 Hans 冻结管理器。 */
        const val HANS_MANAGER_CLASS = "com.android.server.am.OplusHansManager"

        /** 真正执行冻结的底层类。 */
        val LOW_FREEZE_CLASSES = listOf("android.os.Process", "com.android.server.am.CachedAppOptimizer")
    }
}


/**
 * 后台挂机的贴边浮标列表同步：观察宿主贴边浮标列表的变化，转给可见性放行窗与省电豁免。
 *
 * - 用户点开贴边浮标（`startActivityByFloatInfo`）：打开可见性放行窗，随后的展开请求才不会被拒绝；
 * - 贴边浮标被摘掉（`removeFloatHandle`）：同样打开放行窗，并同步撤销该应用的省电豁免；
 * - 贴边浮标建立（`addFloatHandle`）：补挂省电豁免，不依赖接管判定重跑。
 */
internal class FloatKeepAliveFloatListSync(
    private val module: XposedModule,
    private val state: FloatKeepAliveState,
) {
    private val handleRemovedLogged = ConcurrentHashMap<String, Boolean>()

    /**
     * 用户点开贴边浮标时打开可见性放行窗，随后的可见性请求放行。
     *
     * 宿主把「点贴边浮标展开成窗口」也走 `startActivityByFloatInfo`，展开依赖一次
     * `setVisibleRequested(true)`。那次请求如果被「非游戏应用拒绝抬可见」拦掉，
     * 窗口就停在 always_hidden，屏幕上只剩任务快照。
     */
    fun installUnfloatObserver(classLoader: ClassLoader) {
        val controller =
            runCatching { classLoader.loadClass(OemClasses.FLOAT_HANDLE_CONTROLLER) }.getOrNull() ?: return
        val methods = FloatKeepAliveReflection.declaredMethodsNamed(controller, "startActivityByFloatInfo")
        if (methods.isEmpty()) {
            ModuleLog.warn("FLOAT_KEEP_ALIVE_NO_START_BY_FLOAT_INFO")
            return
        }
        methods.forEachIndexed { index, method ->
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.float_keep_alive.unfloat_" + index)
                .intercept { hookCall ->
                    // 点开浮标/灵动窗口卡片前，按目标 Activity 请求方向与回桌面前记录修正
                    // FloatHandleInfo.appOrientation（横屏应用不再按竖屏重算小窗 bounds）。
                    runCatching {
                        FloatOpenOrientationRuntime.normalizeFloatInfo(
                            hookCall.args.firstOrNull(),
                            hookCall.thisObject,
                            "OPEN",
                        )
                    }
                    if (state.protectionActive) {
                        // 参数里不一定带任务号，拿不到时整段放行：
                        // 放行窗只覆盖「刚点开贴边浮标」这几秒，短剧换集不受影响。
                        val taskId = FloatKeepAliveReflection.taskIdFromArgs(hookCall.args)
                        state.markUnfloating(taskId)
                        if (taskId > 0) {
                            // 后台挂机开启前收成贴边、进程可能仍被冻结的任务：打开前补接管并解冻，
                            // 否则系统恢复事务会落到冻结进程，浮窗出现但页面无法操作。
                            runCatching { state.takeOverFloatingTask(taskId) }
                                .onFailure {
                                    ModuleLog.warn(
                                        "FLOAT_KEEP_ALIVE_UNFREEZE_OPEN_FAILED_task" + taskId,
                                        it,
                                    )
                                }
                        }
                        ModuleLog.info("FLOAT_KEEP_ALIVE_UNFLOAT_OPEN_task" + taskId)
                    }
                    hookCall.proceed()
                }
        }
        ModuleLog.install("FLOAT_KEEP_ALIVE_UNFLOAT_HOOKED_" + methods.size)
    }

    /**
     * 贴边浮标被摘掉时打开可见性放行窗、同步省电豁免，并记一行任务号与原因码：
     * 息屏期间宿主如果摘掉贴边浮标，可以直接看到是哪一个任务、原因码是什么。
     * 公开入口只做转发，实际清场在内部入口执行，两个入口都挂。
     */
    fun installHandleObserver(classLoader: ClassLoader) {
        val floatClass =
            runCatching { classLoader.loadClass(OemClasses.FLOAT_HANDLE_CONTROLLER) }.getOrNull() ?: return
        val publicMethod =
            OemReflection.findMethod(
                floatClass,
                "removeFloatHandle",
                Int::class.javaPrimitiveType!!,
                Any::class.java,
                Boolean::class.javaPrimitiveType!!,
                Int::class.javaPrimitiveType!!,
            ) ?: return
        module
            .hook(publicMethod)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.float_keep_alive.handle_removed")
            .intercept { hookCall ->
                val taskId = hookCall.getArg(0) as? Int ?: -1
                val flag = hookCall.getArg(3) as? Int ?: -1
                if (state.protectionActive) state.markUnfloating(taskId)
                logHandleRemoved(taskId, flag, "public")
                runCatching { state.exemption.onFloatHandleRemoved(taskId) }
                hookCall.proceed()
            }
        OemReflection.findMethod(
            floatClass,
            "removeFloatHandleInner",
            Int::class.javaPrimitiveType!!,
            Boolean::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!,
        )?.let { inner ->
            module
                .hook(inner)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.float_keep_alive.handle_removed_inner")
                .intercept { hookCall ->
                    val taskId = hookCall.getArg(0) as? Int ?: -1
                    val flag = hookCall.getArg(2) as? Int ?: -1
                    if (state.protectionActive) state.markUnfloating(taskId)
                    logHandleRemoved(taskId, flag, "inner")
                    runCatching { state.exemption.onFloatHandleRemoved(taskId) }
                    hookCall.proceed()
                }
        }
    }

    private fun logHandleRemoved(taskId: Int, flag: Int, source: String) {
        if (handleRemovedLogged.putIfAbsent(taskId.toString() + "/" + source, true) != null) return
        ModuleLog.info("FLOAT_KEEP_ALIVE_HANDLE_REMOVED_task" + taskId + "_flag" + flag + "_" + source)
    }

    /** 贴边浮标建立时补挂省电豁免，不依赖接管判定重跑；依据见 [FloatKeepAliveExemption.onFloatHandleAdded]。 */
    fun installFloatHandleSync(classLoader: ClassLoader) {
        val controller =
            runCatching { classLoader.loadClass(OemClasses.FLOAT_HANDLE_CONTROLLER) }.getOrNull() ?: return
        val methods =
            FloatKeepAliveReflection.declaredMethodsNamed(controller, "addFloatHandle") +
                FloatKeepAliveReflection.declaredMethodsNamed(controller, "addFloatHandleImmediately")
        methods
            .distinctBy { it.parameterTypes.joinToString(",") { type -> type.name } }
            .forEachIndexed { index, method ->
                module
                    .hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.float_keep_alive.float_added_" + index)
                    .intercept { hookCall ->
                        // 浮标入列时再校正一次方向：收窗/迷你窗转贴边在写入信息后、迁进浮标态前统一
                        // 以目标任务请求方向与回桌面前记录为准（普通竖屏/未指定不变）。
                        runCatching {
                            FloatOpenOrientationRuntime.normalizeFloatInfo(
                                hookCall.args.firstOrNull(),
                                hookCall.thisObject,
                                "ADD",
                            )
                        }
                        // 任务再次进入贴边浮标列表：解除此前「清除/关闭」写入的释放标记，恢复正常挂机接管。
                        val taskId = FloatKeepAliveReflection.taskIdFromArgs(hookCall.args)
                        if (taskId > 0) state.clearReleased(taskId)
                        if (state.effective) {
                            runCatching { state.exemption.onFloatHandleAdded(hookCall.args) }
                        }
                        hookCall.proceed()
                    }
            }
        ModuleLog.install("FLOAT_KEEP_ALIVE_FLOAT_ADD_HOOKED_" + methods.size)
    }
}

// 合并自：FloatKeepAliveRelayoutGuard、FloatKeepAliveVisibilityGuard



/**
 * 后台挂机的重排守卫：宿主做整屏可见性重排（横竖屏切换、解锁过渡）时，贴边浮标里的窗口不能重新出现。
 *
 * 保活为保住进程档位一直把 ActivityRecord 按成可见，宿主重排时会按「任务是否可见」重新提交浮动窗口。
 * 做法分三步：重排开始时置位守卫并主动收回贴边浮标任务的可见性（守卫期间可见性两道钩子整体放行，
 * 收回动作才不会被模块侧改回可见）；过渡结束后分几个时点复查，把又被按成可见的任务重新压回去；
 * 最后收回守卫。解锁是整屏重排的另一种来源，处理方式相同。
 */
internal class FloatKeepAliveRelayoutGuard(
    private val module: XposedModule,
    private val state: FloatKeepAliveState,
) {
    private val rotationEndRunnables = ConcurrentHashMap.newKeySet<Runnable>()
    private val unlockEndRunnables = ConcurrentHashMap.newKeySet<Runnable>()
    private val rotationLogged = ConcurrentHashMap<String, Boolean>()
    private val unlockLogged = ConcurrentHashMap<String, Boolean>()

    /**
     * 横竖屏切换：两个入口都挂。配置变化回调带新旧 Configuration，只有旋转才触发；
     * 旋转过渡自身的回调作为配置变化之外的第二个入口。
     */
    fun installRotationGuard(classLoader: ClassLoader) {
        val flexibleClass =
            runCatching { classLoader.loadClass(OemClasses.FLEXIBLE_TASK_CONTROLLER) }.getOrNull()
        if (flexibleClass != null) {
            val method =
                OemReflection.findMethod(
                    flexibleClass,
                    "onGlobalConfigurationChanged",
                    Int::class.javaPrimitiveType!!,
                    Configuration::class.java,
                    Configuration::class.java,
                    Int::class.javaPrimitiveType!!,
                )
            if (method != null) {
                module
                    .hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.float_keep_alive.rotation_config")
                    .intercept { hookCall ->
                        val rotated = isRotationChange(hookCall.getArg(1), hookCall.getArg(2))
                        if (rotated) beginRotation()
                        val proceeded = hookCall.proceed()
                        if (rotated) scheduleRotationEnd()
                        proceeded
                    }
            } else {
                ModuleLog.warn("FLOAT_KEEP_ALIVE_NO_ROTATION_CONFIG")
            }
        }
        val floatClass = runCatching { classLoader.loadClass(OemClasses.FLOAT_HANDLE_CONTROLLER) }.getOrNull()
        if (floatClass != null) {
            OemReflection.findMethod(floatClass, "onDisplayRotationTransitionStarting")?.let { method ->
                module
                    .hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.float_keep_alive.rotation_start")
                    .intercept { hookCall ->
                        beginRotation()
                        val proceeded = hookCall.proceed()
                        scheduleRotationEnd()
                        proceeded
                    }
            }
        }
    }

    /** 新旧 Configuration 的窗口旋转角度是否不同；任一侧读取不到时不算旋转。 */
    private fun isRotationChange(oldConfiguration: Any?, newConfiguration: Any?): Boolean {
        if (oldConfiguration == null || newConfiguration == null) return false
        val oldWindowConfiguration = OemReflection.readField(oldConfiguration, "windowConfiguration") ?: return false
        val newWindowConfiguration = OemReflection.readField(newConfiguration, "windowConfiguration") ?: return false
        val oldRotation = OemReflection.readField(oldWindowConfiguration, "mRotation") as? Int ?: return false
        val newRotation = OemReflection.readField(newWindowConfiguration, "mRotation") as? Int ?: return false
        return oldRotation != newRotation
    }

    /** 横竖屏切换开始：置位守卫，并把仍在贴边浮标列表里的保活任务的可见性收回去。 */
    private fun beginRotation() {
        if (!state.protectionActive) {
            clearTrackedOnDisabled()
            return
        }
        if (!state.rotationGuard.compareAndSet(false, true)) return
        state.floatingKeptRecords().forEach { (taskId, record) ->
            if (OemReflection.callBoolean(record, "setVisibleRequested", false)) {
                logRotation(taskId, "release")
            }
        }
    }

    /** 横竖屏切换结束：按 [FloatKeepAlivePolicy.ROTATION_CHECK_DELAYS_MS] 分几个时点复查。 */
    private fun scheduleRotationEnd() {
        if (!state.protectionActive) {
            clearTrackedOnDisabled()
            return
        }
        FloatKeepAlivePolicy.ROTATION_CHECK_DELAYS_MS.forEach { delay ->
            val runnable = object : Runnable {
                override fun run() {
                    rotationEndRunnables.remove(this)
                    if (!state.protectionActive) {
                        clearTrackedOnDisabled()
                        return
                    }
                    finishRotation(dropGuard = FloatKeepAlivePolicy.dropsRotationGuard(delay))
                }
            }
            rotationEndRunnables.add(runnable)
            state.handler.postDelayed(runnable, delay)
        }
    }

    /** 旋转过程中被重新提交成可见的保活任务再压回去一次；[dropGuard] 为 true 时随后收回守卫。 */
    private fun finishRotation(dropGuard: Boolean) {
        if (!state.protectionActive) {
            clearTrackedOnDisabled()
            return
        }
        state.floatingKeptRecords().forEach { (taskId, record) ->
            if (OemReflection.readField(record, "mVisibleRequested") == true) {
                if (OemReflection.callBoolean(record, "setVisibleRequested", false)) {
                    logRotation(taskId, "rehide")
                }
            }
        }
        if (dropGuard) state.rotationGuard.set(false)
    }

    /**
     * 锁屏状态变化时给每个保活任务拍一张快照：还在不在贴边浮标列表里、可见性是什么。
     * 用于判断「解锁后自己变全屏」是贴边浮标被摘掉了，还是窗口被抬起来了。
     * 解锁与横竖屏切换一样是一次整屏可见性重排：解锁时置位守卫，窗口才不会被顶出来。
     */
    fun installKeyguardSnapshot(classLoader: ClassLoader) {
        val flexibleClass =
            runCatching { classLoader.loadClass(OemClasses.FLEXIBLE_TASK_CONTROLLER) }.getOrNull() ?: return
        val method =
            OemReflection.findMethod(
                flexibleClass,
                "notifyKeyguardStateChanged",
                Boolean::class.javaPrimitiveType!!,
                Boolean::class.javaPrimitiveType!!,
                Int::class.javaPrimitiveType!!,
            ) ?: return
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.float_keep_alive.unlock_snapshot")
            .intercept { hookCall ->
                val showing = hookCall.getArg(1) as? Boolean
                if (showing == false) {
                    state.markUnlocked()
                    beginUnlockGuard()
                }
                val proceeded = hookCall.proceed()
                val phase = if (showing == false) "unlock" else "lock"
                if (showing == false) scheduleUnlockGuardEnd()
                state.handler.postDelayed({ snapshotTrackedTasks(phase) }, SNAPSHOT_DELAY_MS)
                proceeded
            }
    }

    /** 解锁过渡开始：置位守卫，并把被按成可见的保活任务压回不可见。 */
    private fun beginUnlockGuard() {
        if (!state.protectionActive) {
            clearTrackedOnDisabled()
            return
        }
        if (!state.unlockGuard.compareAndSet(false, true)) return
        rehideTracked("unlock")
    }

    /** 解锁过渡结束：按 [FloatKeepAlivePolicy.UNLOCK_CHECK_DELAYS_MS] 分几个时点复查。 */
    private fun scheduleUnlockGuardEnd() {
        if (!state.protectionActive) {
            clearTrackedOnDisabled()
            return
        }
        FloatKeepAlivePolicy.UNLOCK_CHECK_DELAYS_MS.forEach { delay ->
            val runnable = object : Runnable {
                override fun run() {
                    unlockEndRunnables.remove(this)
                    if (!state.protectionActive) {
                        clearTrackedOnDisabled()
                        return
                    }
                    // 先压回去，再收回守卫，否则这次压回会被模块侧自己的钩子改回可见。
                    rehideTracked("unlock" + (delay / 1000))
                    if (FloatKeepAlivePolicy.dropsUnlockGuard(delay)) state.unlockGuard.set(false)
                }
            }
            unlockEndRunnables.add(runnable)
            state.handler.postDelayed(runnable, delay)
        }
    }

    /** 仍是贴边浮标、却被按成可见的任务，重新压回不可见，让它回到贴边浮标状态。 */
    private fun rehideTracked(reason: String) {
        if (!state.protectionActive) {
            clearTrackedOnDisabled()
            return
        }
        state.floatingKeptRecords().forEach { (taskId, record) ->
            if (OemReflection.readField(record, "mVisibleRequested") == true) {
                if (OemReflection.callBoolean(record, "setVisibleRequested", false)) {
                    logUnlockRehide(taskId, reason)
                }
            }
        }
    }

    private fun logUnlockRehide(taskId: Int, reason: String) {
        if (unlockLogged.putIfAbsent(taskId.toString() + "/" + reason, true) != null) return
        ModuleLog.info("FLOAT_KEEP_ALIVE_UNLOCK_task" + taskId + "_rehide_" + reason)
    }

    /** 给每个保活任务记一行快照：任务号、是否仍在贴边浮标列表里、可见性请求的取值。 */
    private fun snapshotTrackedTasks(phase: String) {
        state.keptRecords.forEach { (taskId, reference) ->
            val record = reference.get() ?: return@forEach
            val floating = state.isFloating(taskId)
            val visibleRequested = OemReflection.readField(record, "mVisibleRequested")
            ModuleLog.info(
                "FLOAT_KEEP_ALIVE_SNAPSHOT_" + phase + "_task" + taskId +
                    "_floating" + floating + "_visibleReq" + visibleRequested,
            )
        }
    }

    /** 撤掉重排挂起回调并放下重排/解锁守卫，不再继续压任务可见性。 */
    fun releaseAll() {
        rotationEndRunnables.forEach { state.handler.removeCallbacks(it) }
        rotationEndRunnables.clear()
        unlockEndRunnables.forEach { state.handler.removeCallbacks(it) }
        unlockEndRunnables.clear()
        state.rotationGuard.set(false)
        state.unlockGuard.set(false)
    }

    /** 关闭后台挂机时清空贴边浮标记录并撤掉重排挂起回调，避免继续压任务可见性。 */
    private fun clearTrackedOnDisabled() {
        state.keptRecords.clear()
        releaseAll()
    }

    private fun logRotation(taskId: Int, reason: String) {
        if (rotationLogged.putIfAbsent(taskId.toString() + "/" + reason, true) != null) return
        ModuleLog.info("FLOAT_KEEP_ALIVE_ROTATION_task" + taskId + "_" + reason)
    }

    private companion object {
        /** 锁屏状态变化后延迟采样：等这次整屏重排先落地。 */
        const val SNAPSHOT_DELAY_MS = 500L
    }
}


/**
 * 后台挂机的可见性守卫：贴边浮标任务不做可见性收尾，保持「可见但未置顶」，进程留在 perceptible 档。
 *
 * 代价：锁屏、横竖屏切换、切换应用时宿主会按「任务仍可见」重排，窗口可能被重新提交出来；
 * 整屏重排期间的放行由 [FloatKeepAliveState.shouldKeepVisible] 与重排守卫处理。
 */
internal class FloatKeepAliveVisibilityGuard(
    private val module: XposedModule,
    private val state: FloatKeepAliveState,
    private val gameDetector: FloatKeepAliveGameDetector,
) {
    private val denyRaisedLogged = ConcurrentHashMap<Int, Boolean>()
    private val denyVisibilityLogged = ConcurrentHashMap<Int, Boolean>()
    private val pausePathLogged = ConcurrentHashMap<String, Boolean>()

    fun install(recordClass: Class<*>, classLoader: ClassLoader) {
        installWithoutVisibility(recordClass)
        installVisibleRequested(recordClass)
        installSetVisibilityGuard(recordClass)
        installStateGuard(recordClass)
        installStopGuard(recordClass)
        installPauseSkip(recordClass, classLoader)
        installPauseTimeout(recordClass)
    }

    /** 跳过 `makeInvisible`：贴边浮标里的游戏任务保持可见，不掉出感知档。 */
    private fun installWithoutVisibility(recordClass: Class<*>) {
        val method =
            OemReflection.findMethod(recordClass, "makeInvisible") ?: run {
                ModuleLog.warn("FLOAT_KEEP_ALIVE_NO_MAKE_INVISIBLE")
                return
            }
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.float_keep_alive.make_invisible")
            .intercept { hookCall ->
                val record = hookCall.thisObject
                val action =
                    FloatKeepAlivePolicy.makeInvisible(
                        keepVisible = { state.shouldKeepVisible(record, foregroundExempt = true) },
                        game = { gameDetector.isGameRecord(record) },
                    )
                if (action == FloatKeepAlivePolicy.VisibilityAction.KEEP_VISIBLE) {
                    state.logSkip(record, "invisible")
                    null
                } else {
                    hookCall.proceed()
                }
            }
    }

    private fun installVisibleRequested(recordClass: Class<*>) {
        val method =
            OemReflection.findMethod(recordClass, "setVisibleRequested", Boolean::class.javaPrimitiveType!!) ?: run {
                ModuleLog.warn("FLOAT_KEEP_ALIVE_NO_VISIBLE_REQUESTED")
                return
            }
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.float_keep_alive.visible_requested")
            .intercept { hookCall ->
                val record = hookCall.thisObject
                val taskId = state.taskIdOfRecord(record)
                val keep = state.shouldKeep(record, foregroundExempt = true)
                val action =
                    FloatKeepAlivePolicy.visibleRequested(
                        visible = hookCall.getArg(0) as? Boolean,
                        keep = keep,
                        game = keep && gameDetector.isGameRecord(record),
                        keepVisible = { state.shouldKeepVisible(record) },
                        stillKept = { state.shouldKeep(record) },
                        unfloating = { state.isUnfloating(taskId) },
                    )
                when (action) {
                    FloatKeepAlivePolicy.VisibilityAction.PROCEED_UNFLOATING -> {
                        // 用户刚点开贴边浮标：这次可见性是展开窗口，放行。
                        ModuleLog.info("FLOAT_KEEP_ALIVE_UNFLOAT_ALLOW_task" + state.taskIdOfRecord(record))
                        hookCall.proceed()
                    }
                    FloatKeepAlivePolicy.VisibilityAction.DENY_RAISE -> {
                        // 非游戏应用（视频、短剧）：拒绝抬成可见，换集时窗口不会弹出。
                        logDenyRaised(record)
                        hookCall.proceed(arrayOf<Any?>(false))
                    }
                    FloatKeepAlivePolicy.VisibilityAction.KEEP_VISIBLE -> {
                        state.logSkip(record, "visible_requested")
                        hookCall.proceed(arrayOf<Any?>(true))
                    }
                    FloatKeepAlivePolicy.VisibilityAction.PROCEED_RELEASED -> {
                        state.logRelease(record, "visible_requested")
                        hookCall.proceed()
                    }
                    FloatKeepAlivePolicy.VisibilityAction.PROCEED_RAISED -> {
                        state.logRaised(record)
                        hookCall.proceed()
                    }
                    FloatKeepAlivePolicy.VisibilityAction.PROCEED -> hookCall.proceed()
                }
            }
    }

    /** 非游戏应用的可见性请求被拒绝时，每个任务只记一行。 */
    private fun logDenyRaised(record: Any?) {
        val task = OemReflection.readField(record, "task") ?: OemReflection.readField(record, "mTask")
        val taskId = (task?.let { OemReflection.readField(it, "mTaskId") } as? Int) ?: return
        if (denyRaisedLogged.putIfAbsent(taskId, true) != null) return
        ModuleLog.info("FLOAT_KEEP_ALIVE_DENY_RAISED_task" + taskId)
    }

    /**
     * 另一条可见性通道：宿主的解锁与应用切换流程会直接写 `setVisibility(boolean)`，
     * 不经过 `setVisibleRequested`。贴边浮标里的非游戏应用同样拒绝「可见」。
     */
    private fun installSetVisibilityGuard(recordClass: Class<*>) {
        val methods =
            FloatKeepAliveReflection.declaredMethodsNamed(recordClass, "setVisibility")
                .filter { it.parameterCount == 1 && it.parameterTypes[0] == Boolean::class.javaPrimitiveType }
        if (methods.isEmpty()) {
            ModuleLog.warn("FLOAT_KEEP_ALIVE_NO_SET_VISIBILITY")
            return
        }
        methods.forEachIndexed { index, method ->
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.float_keep_alive.set_visibility_" + index)
                .intercept { hookCall ->
                    val record = hookCall.thisObject
                    val taskId = state.taskIdOfRecord(record)
                    val action =
                        FloatKeepAlivePolicy.visibilitySet(
                            visible = hookCall.getArg(0) as? Boolean,
                            keep = state.shouldKeep(record, foregroundExempt = true),
                            game = { gameDetector.isGameRecord(record) },
                            unfloating = { state.isUnfloating(taskId) },
                        )
                    when (action) {
                        FloatKeepAlivePolicy.VisibilityAction.PROCEED_UNFLOATING -> {
                            // 用户刚点开贴边浮标：这次可见性是展开窗口，放行。
                            ModuleLog.info(
                                "FLOAT_KEEP_ALIVE_UNFLOAT_ALLOW_VIS_task" + taskId,
                            )
                            hookCall.proceed()
                        }
                        FloatKeepAlivePolicy.VisibilityAction.DENY_RAISE -> {
                            logDenyVisibility(record)
                            hookCall.proceed(arrayOf<Any?>(false))
                        }
                        FloatKeepAlivePolicy.VisibilityAction.KEEP_VISIBLE -> {
                            state.logSkip(record, "set_visibility")
                            hookCall.proceed(arrayOf<Any?>(true))
                        }
                        FloatKeepAlivePolicy.VisibilityAction.PROCEED_RAISED -> {
                            state.logRaised(record)
                            hookCall.proceed()
                        }
                        else -> hookCall.proceed()
                    }
                }
        }
        ModuleLog.install("FLOAT_KEEP_ALIVE_SET_VISIBILITY_HOOKED_" + methods.size)
    }

    /** `setVisibility` 的拒绝每个任务只记一行。 */
    private fun logDenyVisibility(record: Any?) {
        val task = OemReflection.readField(record, "task") ?: OemReflection.readField(record, "mTask")
        val taskId = (task?.let { OemReflection.readField(it, "mTaskId") } as? Int) ?: return
        if (denyVisibilityLogged.putIfAbsent(taskId, true) != null) return
        ModuleLog.info("FLOAT_KEEP_ALIVE_DENY_VISIBILITY_task" + taskId)
    }

    /** 到 STOPPING/STOPPED 的状态迁移跳过；保活任务的其它状态迁移照常执行并留痕。 */
    private fun installStateGuard(recordClass: Class<*>) {
        val recordStateName = OemClasses.ACTIVITY_RECORD + "\$State"
        val stateClass =
            runCatching { recordClass.classLoader?.loadClass(recordStateName) ?: Class.forName(recordStateName) }
                .getOrNull()
                ?: return
        val method =
            OemReflection.findMethod(recordClass, "setState", stateClass, String::class.java) ?: run {
                ModuleLog.warn("FLOAT_KEEP_ALIVE_NO_SET_STATE")
                return
            }
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.float_keep_alive.set_state")
            .intercept { hookCall ->
                val record = hookCall.thisObject
                val stateName = (hookCall.getArg(0) as? Enum<*>)?.name
                val action = FloatKeepAlivePolicy.stateChange(stateName, kept = { state.shouldKeep(record) })
                when (action) {
                    FloatKeepAlivePolicy.StateAction.SKIP -> {
                        state.logSkip(record, "state_" + stateName)
                        null
                    }
                    FloatKeepAlivePolicy.StateAction.PROCEED_KEPT -> {
                        state.logStateOnce(record, stateName!!)
                        hookCall.proceed()
                    }
                    FloatKeepAlivePolicy.StateAction.PROCEED -> hookCall.proceed()
                }
            }
    }

    /**
     * 挡下停止：ActivityRecord 的所有 `addToStopping` 重载都挂上。
     *
     * 签名会随 ROM 版本变化（有的机器是 `(boolean, String)`，有的多一个 boolean），
     * 按名字遍历全部 void 重载，只挂一种签名会让这道保护在某台机器上静默缺失。
     */
    private fun installStopGuard(recordClass: Class<*>) {
        val overloads =
            generateSequence(recordClass as Class<*>?) { it.superclass }
                .flatMap { type -> type.declaredMethods.asSequence() }
                .filter { it.name == "addToStopping" && it.returnType == Void.TYPE }
                .distinctBy { method -> method.parameterTypes.joinToString { it.name } }
                .toList()
        if (overloads.isEmpty()) {
            ModuleLog.warn("FLOAT_KEEP_ALIVE_NO_ADD_TO_STOPPING")
            return
        }
        overloads.forEachIndexed { index, method ->
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.float_keep_alive.add_to_stopping_" + index)
                .intercept { hookCall ->
                    if (state.shouldKeep(hookCall.thisObject)) {
                        state.logSkip(hookCall.thisObject, "add_to_stopping")
                        null
                    } else {
                        hookCall.proceed()
                    }
                }
        }
    }

    /**
     * 暂停请求不发给客户端：服务端照常进入 PAUSING，再由这里补一次 activityPaused，
     * 让 AMS 完成暂停并继续恢复下一个应用；客户端收不到 onPause，画面与逻辑继续运行。
     *
     * 只挂一个固定签名会漏：`schedulePauseActivity` 在 TaskFragment 上还有带
     * `pauseInRecentsAnim` 等参数的重载，首次贴边时的暂停会从这些重载漏过去，应用当场暂停。
     * 因此按方法名把 TaskFragment 上所有带 ActivityRecord 参数的重载全部挂上。
     */
    private fun installPauseSkip(recordClass: Class<*>, classLoader: ClassLoader) {
        val fragmentClass =
            runCatching { classLoader.loadClass(OemClasses.TASK_FRAGMENT) }.getOrNull() ?: run {
                ModuleLog.warn("FLOAT_KEEP_ALIVE_NO_TASK_FRAGMENT")
                return
            }
        val methods =
            FloatKeepAliveReflection.declaredMethodsNamed(fragmentClass, "schedulePauseActivity")
                .filter { method -> method.parameterTypes.any { it == recordClass } }
        if (methods.isEmpty()) {
            ModuleLog.warn("FLOAT_KEEP_ALIVE_NO_SCHEDULE_PAUSE")
            return
        }
        methods.forEachIndexed { index, method ->
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.float_keep_alive.schedule_pause_" + index)
                .intercept { hookCall ->
                    val record = hookCall.args.firstOrNull { recordClass.isInstance(it) }
                    // schedulePauseActivity 的第一个 boolean 参数即 userLeaving：
                    // true = 用户离开这个应用（切走/回桌面），false 多是应用内跳转。
                    // 抖音内打开个人页/搜索页时 userLeaving 也为 true，不能靠它区分应用内跳转；
                    // 任务栈顶已是同包新页面时按内部跳转处理。
                    val userLeaving = FloatKeepAlivePolicy.userLeavingOf(hookCall.args)
                    val internal = record != null && state.isInternalNavigation(record)
                    if (record != null &&
                        // 豁免只给应用内跳转：小窗最小化回浮标时栈顶还是自己，
                        // 必须继续接管暂停，否则声音就停了。
                        state.shouldKeep(record, userLeaving = userLeaving && !internal, foregroundExempt = internal) &&
                        scheduleFakePause(record)
                    ) {
                        logPausePath(method)
                        state.logSkip(record, "pause")
                        markPausing(hookCall.thisObject, record)
                        null
                    } else {
                        hookCall.proceed()
                    }
                }
        }
        ModuleLog.install("FLOAT_KEEP_ALIVE_PAUSE_HOOKED_" + methods.size)
    }

    /** 每种签名只记一行，用于确认暂停实际走的是哪个重载。 */
    private fun logPausePath(method: Method) {
        val signature = method.parameterTypes.joinToString(",") { it.simpleName }
        if (pausePathLogged.putIfAbsent(signature, true) != null) return
        ModuleLog.info("FLOAT_KEEP_ALIVE_PAUSE_PATH_" + signature)
    }

    /** 暂停超时同样跳过：客户端不暂停，就不会有超时后的停止。 */
    private fun installPauseTimeout(recordClass: Class<*>) {
        val method = OemReflection.findMethod(recordClass, "schedulePauseTimeout") ?: return
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.float_keep_alive.pause_timeout")
            .intercept { hookCall ->
                if (state.shouldKeep(hookCall.thisObject)) {
                    null
                } else {
                    hookCall.proceed()
                }
            }
    }

    /** 把 fragment 的 `mPausingActivity` 指向被接管的记录，宿主随后按它完成暂停收尾。 */
    private fun markPausing(fragment: Any?, record: Any?) {
        if (fragment == null || record == null) return
        var type: Class<*>? = fragment.javaClass
        while (type != null) {
            val field = runCatching { type!!.getDeclaredField("mPausingActivity") }.getOrNull()
            if (field != null) {
                runCatching {
                    field.apply { isAccessible = true }
                    field.set(fragment, record)
                }
                return
            }
            type = type.superclass
        }
    }

    /**
     * 向 AMS 补一次 `activityPaused`，返回是否已投递。
     * 取不到 ATM 服务、主线程 Handler 或页面 token 时返回 false，这次暂停按原样执行。
     */
    private fun scheduleFakePause(record: Any?): Boolean {
        val target = record ?: return false
        val atmService = OemReflection.readField(target, "mAtmService") ?: return false
        val controller = OemReflection.readField(atmService, "mActivityClientController") ?: return false
        val atmHandler = OemReflection.readField(atmService, "mH") as? Handler ?: return false
        val token = OemReflection.readField(target, "token") as? IBinder ?: return false
        val pausedMethod =
            runCatching {
                controller.javaClass.getDeclaredMethod("activityPaused", IBinder::class.java)
                    .apply { isAccessible = true }
            }.getOrNull() ?: return false
        atmHandler.post {
            runCatching { pausedMethod.invoke(controller, token) }
                .onFailure {
                    ModuleLog.warn("FLOAT_KEEP_ALIVE_FAKE_PAUSE_FAILED", it)
                }
        }
        return true
    }
}

// 合并自：FloatHandleWhiteBarHook、FloatHandleWhiteBarAppearance、FloatHandleWhiteBarFade、FloatHandleWhiteBarHost、FloatHandleWhiteBarMetrics、FloatHandleWhiteBarViews



/**
 * 「贴边白条」的挂钩入口：把贴边浮标收起态的图标外观换成一条白色胶囊竖条。
 * 本类只探测宿主方法、安装钩子并转发参数；外观切换见 [FloatHandleWhiteBarAppearance]，空闲淡出见 [FloatHandleWhiteBarFade]，
 * 宿主状态读取见 [FloatHandleWhiteBarHost]，视图登记见 [FloatHandleWhiteBarViews]，判定见 logic/FloatHandleWhiteBarRules。
 *
 * 只改外观，不改交互。参考实现（rikumi/coloros-mod）把容器宽度永久压至 4dp、隐藏图标列表并跳过展开动画，
 * 结果是点击贴边浮标没有响应，多个贴边浮标时只会逐个打开最后一个应用。模块侧的做法：
 * - 只在系统处于半隐藏态（mode 4）时把容器换成白条（4dp 宽、距边 8dp）；出现后先保持不透明
 *   [FloatHandleWhiteBarFadeRules.FADE_DELAY_MS]，再用 [FloatHandleWhiteBarFadeRules.FADE_DURATION_MS]
 *   淡到「透明程度」设置值（ModuleSettingsSnapshot.floatHandleWhiteBarRestAlpha，默认 50%，与系统半隐藏态一致）；
 * - 进入展开流程（animateToNewMode(2)）时恢复原生容器宽度、背景与图标列表；展开动画、findViewHolderByScreenLocation
 *   的命中、单个贴边浮标直接打开、多个贴边浮标点图标打开均沿用系统逻辑；
 * - 收起动画开始前再套用白条；动画本身仍由系统 spring 执行，不用 setResult(null) 替换返回值。
 *
 * 因此：
 * - 单个贴边浮标：点击白条即系统原生的「打开这个应用」；
 * - 多个贴边浮标：点击白条即系统原生的展开图标列表，再点图标打开对应应用；
 * - 长按拖动沿边缘移动时不覆盖宽度（交给系统的自由态动画），松手后重新收成白条。
 *
 * 全部依赖宿主私有实现；系统升级后按 [install] 中的逐项探测重新核对，缺少任一项只输出诊断码。
 */
internal class FloatHandleWhiteBarHook(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    private val metrics = FloatHandleWhiteBarMetrics()
    private val host = FloatHandleWhiteBarHost()
    private val views = FloatHandleWhiteBarViews()
    private val fade =
        FloatHandleWhiteBarFade(
            host = host,
            active = { whiteBarActive() },
            restAlpha = { configuration.snapshot.floatHandleWhiteBarRestAlpha },
        )
    private val appearance = FloatHandleWhiteBarAppearance(host = host, fade = fade, metrics = metrics)

    /** 最近一次 animateToNewMode 请求的视图/目标/时刻，用于抑制同目标重复动画（避免 startReverse 来回闪）。 */
    private var lastAnimateView: WeakReference<Any>? = null
    private var lastAnimateToMode = -1
    private var lastAnimateAt = 0L

    /** 贴边白条的生效条件：功能开关与 ColorOS 17 版本门禁，与设置界面的置灰条件一致。 */
    private fun whiteBarActive(): Boolean =
        FloatHandleWhiteBarRules.active(
            supported = ColorOsPlatform.isColorOs17OrNewer,
            settingOn = { configuration.snapshot.floatHandleWhiteBarActive },
        )

    fun install(classLoader: ClassLoader) {
        // 贴边白条只支持 ColorOS 17 及以上；非 ColorOS 或旧版不装钩子，已保存的开关状态也不会生效。
        if (!ColorOsPlatform.isColorOs17OrNewer) {
            ModuleLog.info("FLOAT_WHITE_BAR_SKIPPED_UNSUPPORTED_ROM")
            return
        }
        val type = OemReflection.loadOrNull(classLoader, FLOAT_HANDLE_VIEW_CLASS)
        if (type == null) {
            ModuleLog.warn("FLOAT_WHITE_BAR_NO_CLASS", null)
            return
        }
        val installed =
            hookComputeCurrentPosition(type) +
                hookSetCurrentMode(type) +
                hookAnimateToNewMode(type) +
                hookUpdateIconStyle(type) +
                hookComputeAlphaByMode(type) +
                hookLongPressDrag(type) +
                hookRefreshOption(type) +
                hookScrollDrag(type)
        if (installed == 0) {
            ModuleLog.warn("FLOAT_WHITE_BAR_NO_METHOD", null)
        } else {
            ModuleLog.install("FLOAT_WHITE_BAR_INSTALLED_" + installed + "_w" + metrics.barWidthPx + "_e" + metrics.edgePx)
        }
        // 设置热切换：关掉时把已经改过外观的贴边浮标恢复原生外观，打开时把已经收起的贴边浮标立刻换成白条。
        // 监听回调可能来自广播线程，视图处理必须回到视图自身的线程。
        runCatching {
            configuration.observe { snapshot ->
                val active =
                    FloatHandleWhiteBarRules.active(
                        supported = ColorOsPlatform.isColorOs17OrNewer,
                        settingOn = { snapshot.floatHandleWhiteBarActive },
                    )
                // 不能统一投递到主线程：每个贴边浮标视图都要回到自己的 android.ui 线程。
                views.postToEach { view -> appearance.onSettingChanged(view, active) }
            }
        }.onFailure { ModuleLog.warn("FLOAT_WHITE_BAR_OBSERVE_FAILED", it) }
    }

    /**
     * 系统计算的收起点是半隐藏位置（紧贴屏幕边缘）。白条要距边 8dp，
     * 因此只在 mode 4 改写返回 Point 的 x；y 完全沿用系统值，模块侧不计算高度。
     */
    private fun hookComputeCurrentPosition(type: Class<*>): Int {
        val method =
            OemReflection.findMethod(type, "computeCurrentPosition", Int::class.javaPrimitiveType!!)
                ?: run {
                    ModuleLog.warn("FLOAT_WHITE_BAR_NO_POSITION", null)
                    return 0
                }
        return runCatching {
            method.apply { isAccessible = true }
            module.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.system.float_white_bar.position")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    if (!whiteBarActive()) return@intercept proceeded
                    val mode = hookCall.getArg(0) as? Int ?: return@intercept proceeded
                    if (!FloatHandleWhiteBarRules.isHalfHidden(mode)) return@intercept proceeded
                    val view = hookCall.thisObject ?: return@intercept proceeded
                    val point = proceeded as? Point ?: return@intercept proceeded
                    views.remember(view)
                    val screenWidth = host.screenWidthPx(view) ?: return@intercept proceeded
                    point.x = metrics.restX(side = host.sideOf(view), screenWidthPx = screenWidth)
                    proceeded
                }
            1
        }.getOrElse {
            ModuleLog.warn("FLOAT_WHITE_BAR_POSITION_HOOK_FAILED", it)
            0
        }
    }

    /**
     * 模式变化是外观切换的入口：进入半隐藏态即换成白条，进入展开态即恢复原生外观。
     *
     * 宽度、背景、图标透明度只在当前值不同时写入，宿主高频调用不会反复触发布局。
     */
    private fun hookSetCurrentMode(type: Class<*>): Int {
        val method =
            OemReflection.findMethod(type, "setCurrentMode", Int::class.javaPrimitiveType!!)
                ?: run {
                    ModuleLog.warn("FLOAT_WHITE_BAR_NO_MODE", null)
                    return 0
                }
        return runCatching {
            method.apply { isAccessible = true }
            module.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.system.float_white_bar.mode")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    val mode = hookCall.getArg(0) as? Int ?: return@intercept proceeded
                    val view = hookCall.thisObject ?: return@intercept proceeded
                    val dragging = host.isDragging(view)
                    if (dragging) return@intercept proceeded
                    views.remember(view)
                    appearance.settle(view, active = whiteBarActive(), dragging = dragging, mode = mode)
                    proceeded
                }
            1
        }.getOrElse {
            ModuleLog.warn("FLOAT_WHITE_BAR_MODE_HOOK_FAILED", it)
            0
        }
    }

    /**
     * 展开或收起动画开始前，先把容器几何切到目标形态。
     *
     * 必须在动画开始前切换：展开动画使用容器宽度与图标列表布局；
     * 动画结束后才恢复，整个展开过程会被 4dp 宽的容器裁切，表现为点击没有响应。
     */
    private fun hookAnimateToNewMode(type: Class<*>): Int {
        val method = OemReflection.findMethodByArity(type, "animateToNewMode", 2) ?: run {
            ModuleLog.warn("FLOAT_WHITE_BAR_NO_ANIM", null)
            return 0
        }
        return runCatching {
            method.apply { isAccessible = true }
            module.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.system.float_white_bar.anim")
                .intercept { hookCall ->
                    val toMode = hookCall.getArg(0) as? Int
                    val view = hookCall.thisObject
                    val callback = hookCall.getArg(1)
                    if (view != null && toMode != null) {
                        val now = SystemClock.uptimeMillis()
                        val skip =
                            configuration.snapshot.enabled &&
                                callback == null &&
                                FloatHandleWhiteBarRules.shouldSkipDuplicateAnimate(
                                    sameView = lastAnimateView?.get() === view,
                                    lastToMode = lastAnimateToMode,
                                    lastAtMs = lastAnimateAt,
                                    toMode = toMode,
                                    nowMs = now,
                                )
                        lastAnimateView = WeakReference(view)
                        lastAnimateToMode = toMode
                        lastAnimateAt = now
                        if (skip) {
                            // 同目标动画刚开始/进行中：忽略重复请求，避免 spring startReverse 反向播放。
                            ModuleLog.infoRepeatable("FLOAT_HANDLE_ANIM_DEDUP_to" + toMode)
                            return@intercept null
                        }
                        if (whiteBarActive()) {
                            views.remember(view)
                            appearance.beforeAnimateToMode(view, toMode)
                        }
                    }
                    hookCall.proceed()
                }
            1
        }.getOrElse {
            ModuleLog.warn("FLOAT_WHITE_BAR_ANIM_HOOK_FAILED", it)
            0
        }
    }

    /** 宿主每次刷新图标都会 setBackgroundColor，这里在它之后按当前模式补一次外观。 */
    private fun hookUpdateIconStyle(type: Class<*>): Int {
        val method = OemReflection.findMethodByArity(type, "updateIconStyle", 2) ?: run {
            ModuleLog.warn("FLOAT_WHITE_BAR_NO_STYLE", null)
            return 0
        }
        return runCatching {
            method.apply { isAccessible = true }
            module.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.system.float_white_bar.style")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    val view = hookCall.thisObject ?: return@intercept proceeded
                    val dragging = host.isDragging(view)
                    if (dragging) return@intercept proceeded
                    views.remember(view)
                    // 当前模式只读取一次：同一轮处理里宿主的模式不会变化。
                    appearance.settle(
                        view,
                        active = whiteBarActive(),
                        dragging = dragging,
                        mode = host.currentMode(view),
                    )
                    proceeded
                }
            1
        }.getOrElse {
            ModuleLog.warn("FLOAT_WHITE_BAR_STYLE_HOOK_FAILED", it)
            0
        }
    }

    /**
     * 半隐藏态按不透明返回（系统为 50%）：白条要求先保持一段时间的亮度，
     * 实际透明度由 [FloatHandleWhiteBarFade.scheduleFade] 在空闲后统一淡出，两处不交替写入 alpha。
     */
    private fun hookComputeAlphaByMode(type: Class<*>): Int {
        val method =
            OemReflection.findMethod(type, "computeAlphaByMode", Int::class.javaPrimitiveType!!) ?: run {
                ModuleLog.warn("FLOAT_WHITE_BAR_NO_ALPHA", null)
                return 0
            }
        return runCatching {
            method.apply { isAccessible = true }
            module.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.system.float_white_bar.alpha")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    if (!whiteBarActive()) return@intercept proceeded
                    FloatHandleWhiteBarFadeRules.alphaByMode(hookCall.getArg(0) as? Int, proceeded)
                }
            1
        }.getOrElse {
            ModuleLog.warn("FLOAT_WHITE_BAR_ALPHA_HOOK_FAILED", it)
            0
        }
    }

    /**
     * 长按拖动开始时把原生外观（宽度、背景、图标）恢复。
     *
     * 白条态下容器只有 4dp 宽、图标 alpha = 0；直接进入自由态，拖动过程中会出现一条逐渐变宽的白色圆角块且没有图标。
     * 这里只恢复外观，松手后由 setCurrentMode(4) 再收成白条。
     * 该入口缺失不影响点击与展开，只影响拖动时的观感，因此按可选项处理。
     */
    private fun hookLongPressDrag(type: Class<*>): Int {
        val method = OemReflection.findMethodByArity(type, "handleLongPressToDragFreeState", 0)
            ?: run {
                ModuleLog.warn("FLOAT_WHITE_BAR_NO_DRAG", null)
                return 0
            }
        return runCatching {
            method.apply { isAccessible = true }
            module.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.system.float_white_bar.drag")
                .intercept { hookCall ->
                    val view = hookCall.thisObject
                    if (view != null && whiteBarActive()) {
                        views.remember(view)
                        appearance.onDragStart(view)
                    }
                    hookCall.proceed()
                }
            1
        }.getOrElse {
            ModuleLog.warn("FLOAT_WHITE_BAR_DRAG_HOOK_FAILED", it)
            0
        }
    }

    /**
     * 旋转或刷新入口 exeRefreshOption() 会在末尾把容器背景写回系统颜色，
     * 该步骤排在 updateIconStyle 之后；因此必须在它执行完之后补一次白条，否则转屏后白条变回色块。
     */
    private fun hookRefreshOption(type: Class<*>): Int {
        val method = OemReflection.findMethodByArity(type, "exeRefreshOption", 0) ?: run {
            ModuleLog.warn("FLOAT_WHITE_BAR_NO_REFRESH", null)
            return 0
        }
        return runCatching {
            method.apply { isAccessible = true }
            module.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.system.float_white_bar.refresh")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    val view = hookCall.thisObject ?: return@intercept proceeded
                    if (!whiteBarActive()) return@intercept proceeded
                    views.remember(view)
                    appearance.afterOptionRefreshed(view)
                    proceeded
                }
            1
        }.getOrElse {
            ModuleLog.warn("FLOAT_WHITE_BAR_REFRESH_HOOK_FAILED", it)
            0
        }
    }

    /**
     * 直接上下滑动贴边浮标的手势补偿。
     *
     * 厂商 doScrollHandleView 要求整段位移与竖直方向的夹角不超过约 20°（SCROLL_MIN_ANGEL = 0.363）；
     * 白条只有 4dp 宽，沿白条上下滑动时总带一点向内位移，首个 MOVE 就被判为「向内拉」，
     * mScrollState 被置 0，整段手势作废（日志：right side over min angel），表现为必须先长按才能拖动。
     *
     * 这里只在位移以竖向为主（|dy| >= |dx|）时把 mScrollState 提前置为 1，
     * 随后由厂商代码继续执行位移与边界钳位；横向内拉仍按厂商行为不响应。
     */
    private fun hookScrollDrag(type: Class<*>): Int {
        val method = OemReflection.findMethodByArity(type, "doScrollHandleView", 4) ?: run {
            ModuleLog.warn("FLOAT_WHITE_BAR_NO_SCROLL", null)
            return 0
        }
        return runCatching {
            method.apply { isAccessible = true }
            module.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.system.float_white_bar.scroll")
                .intercept { hookCall ->
                    val view = hookCall.thisObject
                    if (view != null &&
                        whiteBarActive() &&
                        !host.isDragging(view)
                    ) {
                        val dx = hookCall.getArg(2) as? Float ?: 0f
                        val dy = hookCall.getArg(3) as? Float ?: 0f
                        if (FloatHandleWhiteBarRules.isVerticalScroll(dx, dy)) {
                            val state = OemReflection.readField(view, "mScrollState") as? Int
                            if (FloatHandleWhiteBarRules.needsScrollStart(state)) {
                                OemReflection.writeField(view, "mScrollState", FloatHandleWhiteBarRules.SCROLL_STATE_SCROLLING)
                                ModuleLog.debug(ModuleLog.TAG) {
                                    "FLOAT_WHITE_BAR_SCROLL_dx" + dx.toInt() + "_dy" + dy.toInt()
                                }
                            }
                        }
                    }
                    hookCall.proceed()
                }
            1
        }.getOrElse {
            ModuleLog.warn("FLOAT_WHITE_BAR_SCROLL_HOOK_FAILED", it)
            0
        }
    }

    private companion object {
        const val FLOAT_HANDLE_VIEW_CLASS = "com.android.server.wm.floathandle.FloatHandleView"
    }
}


/**
 * 贴边白条的外观切换：套白条与恢复原生外观，包括容器宽度、背景、图标透明度与收起位置。
 *
 * 套白条只换外观，不改交互：图标列表保持原有的可见性与布局，只把 alpha 置 0，
 * 系统的图标命中、单个贴边浮标直接打开、多个贴边浮标点图标打开因此都沿用原逻辑。
 *
 * 只在贴边浮标视图自身的 UI 线程执行：宿主调用钩子的线程，或经视图 Handler 投递的设置变更。
 * 何时切换、切换到哪种外观由 logic/FloatHandleWhiteBarRules 决定；本实现读取宿主状态并写入视图。
 *
 * @param host 贴边浮标视图的宿主状态读取。
 * @param fade 空闲淡出：套白条时排期，恢复原生外观时取消。
 * @param metrics 白条在当前显示密度下的像素尺寸与收起位置。
 */
internal class FloatHandleWhiteBarAppearance(
    private val host: FloatHandleWhiteBarHost,
    private val fade: FloatHandleWhiteBarFade,
    private val metrics: FloatHandleWhiteBarMetrics,
) {
    /** 已被贴边白条改过外观的贴边浮标视图；恢复原生外观时以此判断是否需要处理。 */
    private val styled = WeakHashMap<Any, Boolean>()

    /** 首次套白条之前容器的宽度；浮标控制器读不到宽度时用它恢复。 */
    private val originalWidths = WeakHashMap<Any, Int>()

    /** 每个视图复用一个白条 drawable，避免高频重建。 */
    private val drawables = WeakHashMap<Any, GradientDrawable>()

    private val appliedLogged = AtomicBoolean(false)
    private val restoredLogged = AtomicBoolean(false)

    /**
     * 模式已经确定之后的外观：setCurrentMode 与 updateIconStyle 执行之后共用。
     *
     * @param dragging 是否正在拖动；为 true 时外观交给系统的动画。
     * @param mode 贴边浮标当前所处的系统模式。
     */
    fun settle(view: Any, active: Boolean, dragging: Boolean, mode: Int) {
        runAction(view, FloatHandleWhiteBarRules.settle(active, dragging, mode))
    }

    /** 展开或收起动画开始之前的外观；贴边白条生效时才会调用。 */
    fun beforeAnimateToMode(view: Any, toMode: Int) {
        runAction(
            view,
            FloatHandleWhiteBarRules.beforeAnimateToMode(toMode, dragging = { host.isDragging(view) }),
        )
    }

    /** 刷新入口 exeRefreshOption 执行之后的外观；贴边白条生效时才会调用。 */
    fun afterOptionRefreshed(view: Any) {
        runAction(
            view,
            FloatHandleWhiteBarRules.afterOptionRefreshed(
                dragging = { host.isDragging(view) },
                mode = { host.currentMode(view) },
            ),
        )
    }

    /** 设置变更投递到贴边浮标视图之后的外观。 */
    fun onSettingChanged(view: Any, active: Boolean) {
        runAction(
            view,
            FloatHandleWhiteBarRules.onSettingChanged(
                active,
                mode = host.currentMode(view),
                dragging = { host.isDragging(view) },
            ),
        )
    }

    /**
     * 长按拖动开始时恢复原生外观（宽度、背景、图标），随后由系统的自由态动画接管。
     *
     * 白条态下容器只有 4dp 宽、图标 alpha 为 0；直接进入自由态，拖动过程中会出现一条逐渐变宽的白色圆角块且没有图标。
     * 这里只恢复外观，松手后由 setCurrentMode(4) 再收成白条。该入口缺失不影响点击与展开，只影响拖动时的观感。
     */
    fun onDragStart(view: Any) {
        restore(view, FloatHandleWhiteBarRules.MODE_FREE, clear = false)
        // 空闲淡出后 transitionAlpha 为「透明程度」设置值（默认 0.5）；自由态动画的起止值均为 1，不会自行修正。
        // 这里写回不透明，拖动过程中才不会保持半透明。
        host.containerOf(view)?.let { container ->
            writeTransitionAlpha(container, FloatHandleWhiteBarFadeRules.ALPHA_OPAQUE)
        }
    }

    /** 执行一次外观切换的决定。 */
    private fun runAction(view: Any, action: FloatHandleWhiteBarAction) {
        when (action) {
            is FloatHandleWhiteBarAction.Apply -> applyBar(view, action.reposition)
            is FloatHandleWhiteBarAction.Restore -> restore(view, action.mode, action.clear)
            FloatHandleWhiteBarAction.None -> Unit
        }
    }

    /**
     * 套白条：4dp 宽、白色胶囊、隐藏图标；[reposition] 为 true 时同时摆到距边 8dp。
     *
     * 宽度、背景、图标透明度、位置都只在当前值不同时写入：宿主高频调用这一处理，
     * 每次都写入会反复触发布局。
     */
    fun applyBar(view: Any, reposition: Boolean) {
        runCatching {
            val container = host.containerOf(view) as? FrameLayout ?: return
            if (styled[view] != true) {
                originalWidths[view] =
                    FloatHandleWhiteBarGeometry.originalWidthPx(
                        layoutWidth = container.layoutParams?.width,
                        controllerWidth = { host.containerWidthPx(view) },
                        barWidthPx = metrics.barWidthPx,
                    )
            }
            styled[view] = true

            writeWidth(container, metrics.barWidthPx)
            val bar = barDrawable(view)
            if (container.background !== bar) container.background = bar
            // 刚出现或刚刷新时先保持不透明，空闲一段时间后由空闲淡出淡到「透明程度」设置值。
            writeTransitionAlpha(container, FloatHandleWhiteBarFadeRules.ALPHA_OPAQUE)
            // 图标列表不设为 GONE：GONE 会改变布局与命中，是参考实现无法点击的原因之一。
            // alpha = 0 只是不绘制，列表自身的展开与堆叠状态照常推进，下一帧即可直接展开。
            host.iconListOf(view)?.let { list -> if (list.alpha != 0f) list.alpha = 0f }
            fade.scheduleFade(view)
            if (reposition && !host.isDragging(view)) {
                val screenWidth = host.screenWidthPx(view)
                if (screenWidth != null) {
                    val x = metrics.restTranslationX(host.sideOf(view), screenWidth)
                    if (container.translationX != x) container.translationX = x
                }
            }
            if (appliedLogged.compareAndSet(false, true) || VerboseLog.enabled) {
                ModuleLog.info("FLOAT_WHITE_BAR_APPLIED_w" + metrics.barWidthPx + "_e" + metrics.edgePx)
            }
        }
    }

    /**
     * 恢复原生外观：容器宽度、背景色、图标可见性，以及半隐藏态的原生位置与透明度。
     *
     * 未被贴边白条改过外观的视图直接跳过：设置持续关闭时模块不修改贴边浮标。
     *
     * @param mode 贴边浮标当前所处的系统模式；半隐藏态同时回到原生的位置与透明度。
     * @param clear 是否清除「已套白条」的登记。
     */
    fun restore(view: Any, mode: Int, clear: Boolean) {
        fade.cancelFade(view)
        if (styled[view] != true) return
        runCatching {
            val container = host.containerOf(view) as? FrameLayout ?: return
            writeWidth(
                container,
                FloatHandleWhiteBarGeometry.restoreWidthPx(
                    controllerWidth = host.containerWidthPx(view),
                    rememberedWidth = originalWidths[view],
                ),
            )
            val background = host.containerBackgroundColor(view)
            if (background != null) {
                container.setBackgroundColor(background)
            } else if (container.background is GradientDrawable) {
                container.background = null
            }
            host.iconListOf(view)?.let { list -> if (list.alpha != 1f) list.alpha = 1f }
            if (mode == FloatHandleWhiteBarRules.MODE_HALF && !host.isDragging(view)) {
                // 系统的半隐藏态为 50% 透明，位置由系统自己的 computeCurrentPosition(4) 给出。
                writeTransitionAlpha(container, FloatHandleWhiteBarFadeRules.ALPHA_HALF_MODE)
                val point = host.halfHiddenPosition(view)
                if (point != null && container.translationX != point.x.toFloat()) {
                    container.translationX = point.x.toFloat()
                }
            }
            if (clear) styled.remove(view)
            if (restoredLogged.compareAndSet(false, true) || VerboseLog.enabled) {
                ModuleLog.info("FLOAT_WHITE_BAR_RESTORED")
            }
        }
    }

    /** 把容器宽度写成 [targetWidth]；目标宽度不可用、与当前宽度相同、或布局参数缺失时不写。 */
    private fun writeWidth(container: FrameLayout, targetWidth: Int?) {
        val params = container.layoutParams
        val width = FloatHandleWhiteBarGeometry.widthToWrite(currentWidth = params?.width, targetWidth = targetWidth)
        if (params != null && width != null) {
            params.width = width
            container.layoutParams = params
        }
    }

    /** 写容器的过渡 alpha；当前值相同时不写入，宿主高频调用外观处理时不重复触发。 */
    private fun writeTransitionAlpha(view: View, alpha: Float) {
        if (view.transitionAlpha != alpha) view.transitionAlpha = alpha
    }

    /** 白条的胶囊 drawable：白色、两端为半圆；每个视图复用同一个实例。 */
    private fun barDrawable(view: Any): GradientDrawable {
        drawables[view]?.let { return it }
        val drawable =
            GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = metrics.cornerRadiusPx
            }
        drawables[view] = drawable
        return drawable
    }
}


/**
 * 贴边白条的空闲淡出：白条出现后保持不透明 [FloatHandleWhiteBarFadeRules.FADE_DELAY_MS]，
 * 再用 [FloatHandleWhiteBarFadeRules.FADE_DURATION_MS] 淡到「透明程度」设置值。
 *
 * 是否淡出、淡出的起止值由 logic/FloatHandleWhiteBarFadeRules 决定；本实现只负责排期、动画与取消。
 * 任务投递到视图自身的 Handler，在贴边浮标视图所在的 system_server 的 android.ui 线程上执行；
 * 经主线程访问贴边浮标视图会终止 system_server。
 *
 * @param host 贴边浮标视图的宿主状态读取。
 * @param active 贴边白条当前是否生效；淡出执行时才读取。
 * @param restAlpha 「透明程度」设置值对应的 alpha；淡出执行时才读取。
 */
internal class FloatHandleWhiteBarFade(
    private val host: FloatHandleWhiteBarHost,
    private val active: () -> Boolean,
    private val restAlpha: () -> Float,
) {
    /** 每个视图的「空闲变淡」任务：重新收起或重新套白条时取消，并重新计时。 */
    private val fades = WeakHashMap<Any, PendingFade>()

    /** 正在执行的变淡动画：展开或拖动时要立即取消，避免与系统的透明度动画争夺同一个值。 */
    private val fadeAnimators = WeakHashMap<Any, ValueAnimator>()

    private val fadeFailedLogged = AtomicBoolean(false)

    /**
     * 排期一次空闲淡出：先取消该视图已有的任务与动画，再保持不透明
     * [FloatHandleWhiteBarFadeRules.FADE_DELAY_MS] 后开始淡出。
     *
     * 期间重新收起或重新套白条会重新计时；展开或关闭设置由 [cancelFade] 立即取消。
     * 视图取不到 Handler 时不排期。
     */
    fun scheduleFade(view: Any) {
        cancelFade(view)
        // 必须使用视图自身的 Handler：贴边浮标视图位于 android.ui 线程，主线程访问会导致 system_server 崩溃。
        val uiHandler = (view as? View)?.handler ?: return
        val runnable = Runnable {
            // 这段代码在 system_server 的 android.ui 线程上直接运行，任何异常都会终止 system_server；
            // 线程已经正确仍然捕获一层，失败只输出诊断码，不升级为崩溃。
            runCatching { fadeNow(view) }.onFailure {
                if (fadeFailedLogged.compareAndSet(false, true)) {
                    ModuleLog.warn("FLOAT_WHITE_BAR_FADE_FAILED", it)
                }
            }
        }
        fades[view] = PendingFade(uiHandler, runnable)
        runCatching { uiHandler.postDelayed(runnable, FloatHandleWhiteBarFadeRules.FADE_DELAY_MS) }
    }

    /** 立即取消该视图的空闲淡出任务与正在执行的变淡动画。 */
    fun cancelFade(view: Any) {
        fades.remove(view)?.let { it.handler.removeCallbacks(it.runnable) }
        fadeAnimators.remove(view)?.let { runCatching { it.cancel() } }
    }

    private fun fadeNow(view: Any) {
        fades.remove(view)
        val allowed = FloatHandleWhiteBarFadeRules.shouldFade(
            active = active(),
            dragging = { host.isDragging(view) },
            mode = { host.currentMode(view) },
        )
        if (!allowed) return
        val container = host.containerOf(view) as? View ?: return
        if (!container.isAttachedToWindow) return
        val range =
            FloatHandleWhiteBarFadeRules.range(from = container.transitionAlpha, restAlpha = restAlpha())
                ?: return
        val animator =
            ValueAnimator.ofFloat(range.from, range.to).apply {
                duration = FloatHandleWhiteBarFadeRules.FADE_DURATION_MS
                addUpdateListener { animation ->
                    runCatching {
                        container.transitionAlpha = animation.animatedValue as Float
                    }
                }
                addListener(
                    object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) {
                            if (fadeAnimators[view] === animation) fadeAnimators.remove(view)
                        }
                    },
                )
            }
        fadeAnimators[view] = animator
        animator.start()
    }

    /** 一次待执行的变淡任务，绑定到视图所在的线程。 */
    private class PendingFade(val handler: Handler, val runnable: Runnable)
}


/**
 * 贴边浮标视图的宿主状态读取：容器、图标列表、浮标控制器、屏幕宽度、停靠侧、系统模式与拖动状态。
 *
 * 字段与方法一律经 [OemReflection] 访问；取不到值时返回 null 或退回默认值，由调用方决定是否跳过本次处理。
 * 有多个来源的读数（屏幕宽度）由 logic/FloatHandleWhiteBarGeometry 决定取值顺序：
 * 排在后面的来源以 lambda 传入，前一来源可用时不读取。
 */
internal class FloatHandleWhiteBarHost {

    /** 承载图标与背景的容器；套白条与恢复原生外观都写这个视图。 */
    fun containerOf(view: Any): View? =
        OemReflection.readField(view, "mFloatHandleViewContainer") as? View

    /** 图标列表：白条态下只把 alpha 置 0，可见性与布局保持不变。 */
    fun iconListOf(view: Any): View? =
        OemReflection.readField(view, "mFloatIconListAnimationLayout") as? View

    /** 贴边浮标所属的浮标控制器。 */
    fun controllerOf(view: Any): Any? =
        OemReflection.readField(view, "mFloatHandleController")

    /**
     * 收起位置所用的屏幕宽度：浮标控制器给出的值优先，其次取容器所在显示的宽度。
     * 两个来源都取不到可用值时为 null，调用方不改写位置。
     */
    fun screenWidthPx(view: Any): Int? =
        FloatHandleWhiteBarGeometry.screenWidthPx(
            controllerWidth = OemReflection.callNoArg(controllerOf(view), "getScreenWidth") as? Int,
            displayWidth = { containerOf(view)?.resources?.displayMetrics?.widthPixels },
        )

    /** 浮标控制器给出的容器宽度；取不到或不为正数时为 null。 */
    fun containerWidthPx(view: Any): Int? =
        (OemReflection.callNoArg(controllerOf(view), "getHandleViewContainerWidth") as? Int)
            ?.takeIf { it > 0 }

    /** 容器在原生外观下的背景色；浮标控制器取不到时为 null。 */
    fun containerBackgroundColor(view: Any): Int? =
        OemReflection.callNoArg(controllerOf(view), "getHandleViewContainerBackgroundColor") as? Int

    /** 停靠侧：0 = 左侧，其余 = 右侧；读取不到时按右侧处理。 */
    fun sideOf(view: Any): Int =
        (OemReflection.readField(view, "mCurrentSide") as? Int) ?: 1

    /** 当前系统模式：优先调用 getCurrentMode，其次读字段；都取不到时按不可见处理。 */
    fun currentMode(view: Any): Int =
        (OemReflection.callNoArg(view, "getCurrentMode") as? Int)
            ?: (OemReflection.readField(view, "mCurrentMode") as? Int)
            ?: FloatHandleWhiteBarRules.MODE_NONE

    /** 系统为半隐藏态计算的收起位置。 */
    fun halfHiddenPosition(view: Any): Point? =
        OemReflection.call(view, "computeCurrentPosition", FloatHandleWhiteBarRules.MODE_HALF) as? Point

    /** 是否处于长按拖动或全局拖动中。 */
    fun isDragging(view: Any): Boolean =
        OemReflection.readField(view, "mInLongPressDragging") == true ||
            OemReflection.readField(view, "mInGlobalDragMoving") == true
}


/**
 * 贴边白条在当前显示密度下的像素尺寸与收起位置。
 *
 * 显示参数每次读取时现取：在安装期固化，显示大小或分辨率变更后白条宽度与距边距离会偏移。
 * 白条宽度与距边距离的 dp 值以及收起位置的计算见 [FloatHandleBarGeometry]。
 */
internal class FloatHandleWhiteBarMetrics {
    private val density: Float get() = Resources.getSystem().displayMetrics.density

    /** 白条宽度（px）。 */
    val barWidthPx: Int get() = FloatHandleBarGeometry.barWidthPx(density)

    /** 白条到屏幕边缘的距离（px）。 */
    val edgePx: Int get() = FloatHandleBarGeometry.edgePx(density)

    /** 白条胶囊的圆角半径（px）。 */
    val cornerRadiusPx: Float get() = FloatHandleWhiteBarGeometry.cornerRadiusPx(barWidthPx)

    /**
     * 收起位置的 x（px）：白条距边 8dp，不沿用系统紧贴屏幕边缘的半隐藏位置。
     *
     * @param side 停靠侧：0 = 左侧，其余 = 右侧。
     * @param screenWidthPx 收起位置所用的屏幕宽度（px）。
     */
    fun restX(side: Int, screenWidthPx: Int): Int =
        FloatHandleBarGeometry.x(side, screenWidthPx, barWidthPx, edgePx)

    /** 收起位置的 x（px），用作容器的 translationX。 */
    fun restTranslationX(side: Int, screenWidthPx: Int): Float = restX(side, screenWidthPx).toFloat()
}


/**
 * 贴边浮标视图的登记表：记下见过的视图与各自所在线程的 Handler，设置变更时据此把处理逐个投递回视图。
 *
 * 设置从关到开时，已经收起的贴边浮标要立刻换成白条，不能等到下一次交互，因此见过的视图都要留有 Handler。
 * 贴边浮标视图位于 system_server 的 android.ui 线程，而设置变更的回调来自广播线程；
 * 日志显示线程错误会直接以 CalledFromWrongThreadException 终止 system_server。
 * 本实现因此不直接触碰视图，只把处理投递到视图自身的 Handler。
 */
internal class FloatHandleWhiteBarViews {

    /** 已登记过的贴边浮标视图：每个视图只登记一次。 */
    private val seen = WeakHashMap<Any, Boolean>()

    /** 已登记的贴边浮标视图及其 Handler；设置变更的回调在广播线程上遍历，因此使用写时复制列表。 */
    private val tracked = CopyOnWriteArrayList<TrackedView>()

    /**
     * 登记视图及其所在线程的 Handler；只在视图自身的 UI 线程（钩子回调）里调用。
     *
     * 登记新视图时一并移除已回收的视图：列表只增不减会随窗口重建累积条目。
     */
    fun remember(view: Any) {
        if (seen[view] == true) return
        val uiHandler = (view as? View)?.handler ?: return
        seen[view] = true
        tracked.removeIf { it.ref.get() == null }
        tracked += TrackedView(WeakReference(view), uiHandler)
    }

    /**
     * 把 [action] 投递到每个已登记视图自身的线程，每个视图投递一次。
     * 视图已回收时移除它的登记，不再投递。
     */
    fun postToEach(action: (view: Any) -> Unit) {
        for (entry in tracked) {
            val view = entry.ref.get()
            if (view == null) {
                tracked.remove(entry)
                continue
            }
            entry.handler.post { action(view) }
        }
    }

    /** 一个贴边浮标视图与它所在线程的 Handler；跨线程回调只经这个 Handler 投递。 */
    private class TrackedView(val ref: WeakReference<Any>, val handler: Handler)
}

// 合并自：EdgeDragFullScreenHook、ExternalHandleHookInstaller、HandleSwipeUpHookInstaller



/**
 * 「左右拖动」：向外拖动小窗左右边时转为全屏。
 *
 * 系统现状（反编译确认，ColorOS 17）：
 * - 窗口底部有缩放区，下拉到底部「最大化区域」会变全屏（`FlexibleTaskScaleManager#isInMaxingRegion`）；
 * - 左右两侧的缩放区只有在全景工作台 / 小屏多比例机型上才生成
 *   （`FlexibleCaptionViewTouchRegionMgr#updateTouchRegionInFlexible` 的两个分支），
 *   本机为空，因此「左右两侧无区域、无法拖动」。
 *
 * 此处补三处，均受「灵动小窗 → 左右拖动」控制：
 * 1. `updateTouchRegion`：把左右各 [EDGE_DP] 的一条并进 caption 的可触摸区域（否则触摸到不了）；
 * 2. `getFlexibleTaskActionFlag`：原始判定为「未命中任何区」时，将左右两条改判为 5 / 7
 *    （左右边缘缩放），侧边因此可拖动缩放；
 * 3. `isInMaxingRegion`：**只要向外拉**（手指与屏幕中心距离变大）即判定为最大化，
 *    松手后走系统自身的 `fullScreenByScale`。向内拉不触发任何动作。
 *
 * 不修改窗口尺寸、不自行执行全屏：仅放开系统原有的判定，动作仍由系统完成。
 */
internal class EdgeDragFullScreenHook(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    /** 密度现取：安装期缓存会在显示大小/分辨率变更后漂移 dp 折算。 */
    private val density: Float
        get() = android.content.res.Resources.getSystem().displayMetrics.density

    /** 本次拖动的起点横坐标（按任务记）：用来算「向外拉了多少」。 */
    private val startPoints = java.util.concurrent.ConcurrentHashMap<Int, Int>()

    /** 每个任务最后一次被询问的时刻：超过 GESTURE_GAP_MS 视为新一次拖动。 */
    private val lastSeen = java.util.concurrent.ConcurrentHashMap<Int, Long>()

    /** 本次拖动的是哪一侧：5 = 左边缘，7 = 右边缘（由动作判定钩子写入）。 */
    private val sides = java.util.concurrent.ConcurrentHashMap<Int, Int>()

    /**
     * 每个 caption 区域管理器当前的窗口缩放：分区域的尺寸必须除以它（见系统同名算法）。
     * 弱键 + 同步访问：强键会拖住已销毁窗口的区域管理器，system_server 慢泄漏。
     */
    private val regionScales = java.util.WeakHashMap<Any, Float>()

    /** 已见 caption（弱引用）：开关变化时逐个触发触摸区重算，及时并入/撤销左右触摸带。 */
    private val captions = java.util.WeakHashMap<Any, Unit>()

    /** caption 自身的无参 `updateTouchRegion()`，用于主动触发系统按当前开关重算触摸区。 */
    private var refreshTouchRegion: java.lang.reflect.Method? = null

    /** 最近一次已应用到触摸区的开关状态：仅变化时重算。 */
    @Volatile
    private var appliedActive: Boolean? = null

    fun install(classLoader: ClassLoader) {
        val regionClass = runCatching { classLoader.loadClass(TOUCH_REGION_MGR) }.getOrNull()
        val scaleClass = runCatching { classLoader.loadClass(SCALE_MANAGER) }.getOrNull()
        if (regionClass == null || scaleClass == null) {
            ModuleLog.warn("EDGE_DRAG_NO_CLASS", null)
            return
        }
        val installed = hookActionFlag(regionClass) + hookMaxingRegion(scaleClass) + hookTouchRegion(regionClass)
        if (installed == 0) {
            ModuleLog.warn("EDGE_DRAG_NO_METHOD", null)
            return
        }
        ModuleLog.install("EDGE_DRAG_INSTALLED_" + installed)
        refreshTouchRegion =
            runCatching {
                val captionClass = classLoader.loadClass(OemClasses.FLEXIBLE_CAPTION_VIEW)
                OemReflection.findMethod(captionClass, "updateTouchRegion")
            }.getOrNull()
        if (refreshTouchRegion == null) {
            ModuleLog.warn("EDGE_DRAG_REFRESH_METHOD_MISSING", null)
        }
        // 开关切换后已打开的 caption 不会自行重算，需主动触发，否则旧触摸带会残留到下次系统布局。
        configuration.observe { snapshot -> onSettingsChanged(snapshot.edgeDragFullScreenActive) }
    }

    /** 开关变化时重算所有已见 caption 的触摸区：关闭即撤销并入的左右触摸带，开启则重新并入。 */
    private fun onSettingsChanged(active: Boolean) {
        if (appliedActive == active) return
        appliedActive = active
        val refresh = refreshTouchRegion ?: return
        val seen = synchronized(captions) { captions.keys.toList() }
        for (caption in seen) {
            // 回调线程不定（设置推送/forceReload 兜底在调用方线程同步派发）；
            // caption 属 android.ui 线程，必须 post 回其自身 Handler 重算（与贴边白条同范式）。
            val handler = (caption as? android.view.View)?.handler
            if (handler == null) {
                // 未附着窗口：无触摸区可重算；重新附着时系统会再次触发 updateTouchRegion。
                continue
            }
            handler.post {
                runCatching { refresh.invoke(caption) }
                    .onFailure { ModuleLog.warn("EDGE_DRAG_TOUCH_REGION_REFRESH_FAILED", it) }
            }
        }
    }

    /** 侧边空白区改判为「左/右边缘缩放」。 */
    private fun hookActionFlag(regionClass: Class<*>): Int {
        val method = OemReflection.findMethodByArity(regionClass, "getFlexibleTaskActionFlag", 3) ?: return 0
        return runCatching {
            method.apply { isAccessible = true }
            module.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.system.edge_drag.flag")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed() as? Int ?: 0
                    if (!configuration.snapshot.edgeDragFullScreenActive) {
                        return@intercept proceeded
                    }
                    val x = hookCall.getArg(0) as? Int ?: return@intercept proceeded
                    val y = hookCall.getArg(1) as? Int ?: return@intercept proceeded
                    val caption = hookCall.getArg(2) ?: return@intercept proceeded
                    val width = (OemReflection.callNoArg(caption, "getWidth") as? Int) ?: 0
                    val height = (OemReflection.callNoArg(caption, "getHeight") as? Int) ?: 0
                    // 记录本次拖动所属侧：4/5 = 左，6/7 = 右。
                    // 横屏窗口较小时实际命中的是角部 4/6 而非侧边 5/7；不记录则
                    // 方向判断只能退回「离屏幕中心」，日志显示横屏下响应明显变慢。
                    val captionTask = OemReflection.readField(caption, "mTask")
                    val sideTaskId =
                        captionTask?.let { OemReflection.readField(it, "mTaskId") as? Int } ?: -1
                    when (proceeded) {
                        4, 5 -> if (sideTaskId >= 0) sides[sideTaskId] = 5
                        6, 7 -> if (sideTaskId >= 0) sides[sideTaskId] = 7
                    }
                    if (proceeded != 0) return@intercept proceeded
                    // 窗外防穿透会把坐标空间扩到窗口外，仅窗口内且位于可拖带内才改判。
                    if (width <= 0 || height <= 0 || x <= 0 || x >= width || y < 0) {
                        return@intercept proceeded
                    }
                    // 顶部留给横条/按钮（固定 dp，按缩放折算）。
                    // 不使用比例：横屏窗口较矮，按比例会占用大块侧边可拖区。
                    val scale = synchronized(regionScales) { regionScales[hookCall.thisObject] } ?: 1f
                    val topBar = ((TOP_BAR_DP * density) / scale).toInt()
                    if (y < topBar) return@intercept proceeded
                    // 底部同样让出（见 hookTouchRegion），与可触摸区域范围一致。
                    val bottomInset = ((BOTTOM_BAR_DP * density) / scale).toInt()
                    val bottom = height - bottomInset
                    if (y > bottom) return@intercept proceeded
                    // 侧边宽度必须按窗口缩放折算：系统自身的区域同样为 `dp * density / scale`。
                    // 日志显示不折算时横屏（scale 较小）实际仅一半宽度，横竖屏手感因此不一致。
                    val edge = ((EDGE_DP * density) / scale).toInt()
                    if (x <= edge || x >= width - edge) {
                        if (io.github.hoerire.free.log.VerboseLog.enabled) {
                            ModuleLog.debug(ModuleLog.TAG) {
                                "EDGE_DRAG_FLAG_x" + x + "_y" + y + "_w" + width + "_h" + height
                            }
                        }
                        val side = if (x <= edge) 5 else 7
                        return@intercept side
                    }
                    proceeded
                }
            1
        }.getOrElse {
            ModuleLog.warn("EDGE_DRAG_FLAG_HOOK_FAILED", it)
            0
        }
    }

    /** 左右边缘也算「最大化区域」，不必先滑到屏幕下方。 */
    private fun hookMaxingRegion(scaleClass: Class<*>): Int {
        val method =
            OemReflection.findMethodByArity(scaleClass, "isInMaxingRegion", 3) ?: return 0
        return runCatching {
            method.apply { isAccessible = true }
            module.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.system.edge_drag.maxing")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed() as? Boolean ?: false
                    if (proceeded || !configuration.snapshot.edgeDragFullScreenActive) {
                        return@intercept proceeded
                    }
                    val width = hookCall.getArg(0) as? Int ?: return@intercept proceeded
                    val point = hookCall.getArg(2) as? Point ?: return@intercept proceeded
                    val task = OemReflection.readField(hookCall.thisObject, "mTask")
                    if (width <= 0) return@intercept proceeded
                    val taskId = task?.let { OemReflection.readField(it, "mTaskId") as? Int } ?: -1
                    val center = width / 2f
                    // 一次拖动对应连续的一串询问；间隔超过 GESTURE_GAP_MS 视为重新开始。
                    val now = android.os.SystemClock.uptimeMillis()
                    val previousAt = lastSeen[taskId] ?: 0L
                    if (now - previousAt > GESTURE_GAP_MS) {
                        // 新拖动开始时顺带清理早已结束的其他任务：三张表只增不减，
                        // 不清理会在 system_server 慢泄漏。间隔超过 GESTURE_GAP_MS 即
                        // 不在拖动中，移除不影响进行中的手势。
                        for (entry in lastSeen.entries) {
                            val staleId = entry.key
                            if (staleId != taskId && now - entry.value > GESTURE_GAP_MS) {
                                lastSeen.remove(staleId)
                                startPoints.remove(staleId)
                                sides.remove(staleId)
                            }
                        }
                        startPoints[taskId] = point.x
                    }
                    lastSeen[taskId] = now
                    val startX = startPoints[taskId] ?: point.x
                    // 仅判断「被拖侧」是否朝屏幕外移动：横屏时左右两端到中心的距离差异很大，
                    // 日志显示横屏下用「是否远离屏幕中心」判定会出现单侧失效。
                    val side = sides[taskId] ?: 0
                    val movedOut: Float = when (side) {
                        5 -> (startX - point.x).toFloat()
                        7 -> (point.x - startX).toFloat()
                        else ->
                            kotlin.math.abs(point.x - center) -
                                kotlin.math.abs(startX - center)
                    }
                    // 判定口径：轻微向外拉动即计入（默认 12dp），松手即全屏。
                    var hit = movedOut >= OUTWARD_DP * density
                    // 兜底：已贴近屏幕左右边缘亦计入（竖屏窗口本就靠边）。
                    val margin =
                        (OemReflection.readField(hookCall.thisObject, "mMaxingHotRegionMargin") as? Int)
                            ?: (EDGE_DP * density).toInt()
                    if (!hit && margin > 0 && width > margin &&
                        point.x >= 0 && (point.x <= margin || point.x >= width - margin)
                    ) {
                        hit = true
                    }
                    if (io.github.hoerire.free.log.VerboseLog.enabled) {
                        ModuleLog.debug(ModuleLog.TAG) {
                            "EDGE_DRAG_EVAL_x" + point.x + "_sx" + startX + "_w" + width +
                                "_m" + movedOut.toInt() + "_hit" + (if (hit) 1 else 0)
                        }
                    }
                    hit
                }
            1
        }.getOrElse {
            ModuleLog.warn("EDGE_DRAG_MAXING_HOOK_FAILED", it)
            0
        }
    }

    /**
     * 把左右两条边加进 caption 的可触摸区域。
     *
     * 该步骤不可省略：系统仅将「已注册的缩放区」并入 mRegion；本机左右边为空，
     * 触摸无法到达 caption，后续改判 action flag 也不会执行。
     */
    private fun hookTouchRegion(regionClass: Class<*>): Int {
        val method = OemReflection.findMethodByArity(regionClass, "updateTouchRegion", 7) ?: return 0
        return runCatching {
            method.apply { isAccessible = true }
            module.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.system.edge_drag.region")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    val caption = hookCall.getArg(5)
                    if (caption != null) {
                        synchronized(captions) { captions[caption] = Unit }
                    }
                    if (caption == null || !configuration.snapshot.edgeDragFullScreenActive) {
                        return@intercept proceeded
                    }
                    runCatching {
                        val height = hookCall.getArg(0) as? Int ?: return@intercept proceeded
                        val width = hookCall.getArg(1) as? Int ?: return@intercept proceeded
                        if (width <= 0 || height <= 0) return@intercept proceeded
                        val region =
                            OemReflection.readField(hookCall.thisObject, "mRegion") as? android.graphics.Region
                                ?: return@intercept proceeded
                        val scale = (hookCall.getArg(4) as? Float)?.takeIf { it > 0f } ?: 1f
                        synchronized(regionScales) { regionScales[hookCall.thisObject] = scale }
                        val band = ((EDGE_DP * density) / scale).toInt()
                        val top = ((TOP_BAR_DP * density) / scale).toInt()
                        if (band <= 0 || top >= height) return@intercept proceeded
                        // 底部需让出：横屏小窗的输入框/发送按钮紧贴窗口下沿与右沿；
                        // 侧边可拖区若一直延伸到底部，会将「发送」这类边缘按钮的点击转给标题栏。
                        val bottomInset = ((BOTTOM_BAR_DP * density) / scale).toInt()
                        val bottom = (height - bottomInset).coerceAtLeast(top)
                        if (bottom <= top) return@intercept proceeded
                        val merged = android.graphics.Region(region)
                        merged.op(android.graphics.Region(0, top, band, bottom), android.graphics.Region.Op.UNION)
                        merged.op(
                            android.graphics.Region(width - band, top, width, bottom),
                            android.graphics.Region.Op.UNION,
                        )
                        if (io.github.hoerire.free.log.VerboseLog.enabled) {
                            ModuleLog.debug(ModuleLog.TAG) {
                                "EDGE_DRAG_REGION_w" + width + "_h" + height + "_band" + band
                            }
                        }
                        OemReflection.call(caption, "updateTouchableRegion", merged)
                    }
                    proceeded
                }
            1
        }.getOrElse {
            ModuleLog.warn("EDGE_DRAG_REGION_HOOK_FAILED", it)
            0
        }
    }

    private companion object {
        const val TOUCH_REGION_MGR = "com.android.server.wm.FlexibleCaptionViewTouchRegionMgr"
        const val SCALE_MANAGER = "com.android.server.wm.FlexibleTaskScaleManager"

        /**
         * 侧边可拖区域宽度（dp）：太宽会抢走应用内容边缘的点击。
         *
         * 2026-12-09 用户反馈「小窗右上角按钮无法点击 / 需多次点击」：18dp 的带子正好覆盖
         * 应用顶部工具栏按钮（窗口右沿向内 18dp、顶部 40dp 以下均为 caption 触摸区）。
         * 因此收窄至 12dp，并下移起拖点，既保留边缘拖拽，又让出应用自身的边缘按钮。
         */
        const val EDGE_DP = 12f

        /**
         * 顶部留给横条与按钮的高度（dp）：固定值，按窗口缩放折算，别用比例。
         *
         * 40dp 仅让出系统横条本身；应用自身的标题栏/工具栏通常还需 2～3 行，
         * 其返回键、菜单键正好落在左右两条可拖带内。因此提升至 72dp，让出常见应用顶栏。
         */
        const val TOP_BAR_DP = 72f

        /**
         * 侧边可拖区在窗口底部让出的高度（dp）。
         *
         * 横屏小窗输入行紧贴底部，发送按钮常落在右侧 ~18dp 带内；不让出该段，
         * 点击会被 caption 的可触摸区域接收，表现为「输入框可点、发送不可点」。
         */
        const val BOTTOM_BAR_DP = 96f

        /** 向外拉动该 dp 值即判定为「进入全屏」：轻微拉动即可，无需拖至屏幕边缘。 */
        const val OUTWARD_DP = 12f

        /** 两次询问间隔超过这么多毫秒，视为新的一次拖动。 */
        const val GESTURE_GAP_MS = 400L

    }
}


/**
 * 小窗的底部横条与顶部三点（设置项：手势横条 → 沉浸）。
 *
 * ## 行为
 *
 * - 平时**不绘制**，不看窗口大小、不看形态、不看谁触发的；
 * - 手指碰到底部**立刻显示**，拖动窗口期间全程显示；
 * - **抬手立即收回**（不需要等窗口失焦、不需要点别处）；
 * - 不撤 inset、不改布局参数、不改可见性、不改 alpha —— 小窗位置与内容始终不变。
 *
 * ## 为什么不改 vendor 的 alpha / 可见性
 *
 * 修改 vendor 状态（`updateThreeButtonVisibility(false)`、
 * 逐个将 `mControlView` / `mBottomHandleView` / 四个按钮的 alpha 归零）不可行：
 *
 * 1. `updateThreeButtonVisibility` 开头有 `if (mLastVisible == 请求值) return`，
 *    一旦 `mLastVisible` 已被写成 false，收尾那次调用直接返回，不执行任何操作。
 * 2. 实际绘制由 alpha 决定，而系统会**持续**通过
 *    `animateControlView` / `animateToolBarMode` / `animateBottomHandleView`
 *    将 alpha 拉回 1（日志中 `requestVisible = true` 连续出现）。
 *    逐字段修改始终追不上一帧之后的重绘。
 *
 * 因此**仅控制这一帧是否绘制**，不修改任何 vendor 状态：
 *
 * | 钩子 | 目标 | 作用 |
 * |---|---|---|
 * | `external_handle_draw` | `ViewGroup.dispatchDraw(Canvas)` | 命中 caption 且处于隐藏态时跳过绘制（整棵子树一帧都不画） |
 * | `external_handle_touch` | `FlexibleCaptionView.dispatchTouchEvent(MotionEvent)` | 触摸/拖动信号：落到小窗底部就显示，抬手立即收回 |
 *
 * 这与 [NavigationHandleImmersiveHook] 处理全面屏手势指示条思路相同：
 * 那边同样是"空闲时 `onDraw` 不调用原方法"，同样不改 inset、不改可见性、不触发重排。
 *
 * ## "不可见"仍可交互的原因
 *
 * 仅是不绘制。View 仍在布局中，命中判定依据
 * `mFlexibleCaptionViewRegionMgr` 的几何区域（`isInHandleButtonRegion()` /
 * `getFlexibleTaskActionFlag()`），与绘制、可见性、alpha 无关。
 * 因此点击横条关窗、横条上滑转迷你窗、三点菜单均照常工作。
 *
 * **不要改为 `setVisibility(GONE)`、不要移除触摸区域、不要修改 alpha**：
 * 前两者会使点击失效，后者会与 vendor 动画互相覆盖。
 */
@SuppressLint("PrivateApi")
internal class ExternalHandleHookInstaller(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    private val installed = AtomicBoolean(false)
    private val handler = Handler(Looper.getMainLooper())

    /** 当前是否处于「显示」状态：手指按住期间为 true，抬手即 false。 */
    @Volatile private var revealed = false

    /** caption 的类型，用于在 `dispatchDraw` 中判断本帧绘制的是否为该类型。 */
    @Volatile private var captionType: Class<*>? = null

    /**
     * 最近一次被隐藏/触摸的 caption。弱引用，不阻止已销毁窗口回收。
     * android.ui 线程（钩子）写、主线程（兜底收回/设置关闭）读，须 volatile。
     */
    @Volatile private var lastCaption: WeakReference<View>? = null

    /**
     * 兜底收回：正常路径依赖 `ACTION_UP` / `ACTION_CANCEL` 立即收回，
     * 此处仅处理"抬手事件丢失"的情况（窗口在拖动中被销毁、事件被上层拦截等）。
     */
    private val safetyHide =
        Runnable {
            if (revealed) {
                revealed = false
                // caption 属 android.ui 线程，主线程直接 invalidate 会抛
                // CalledFromWrongThreadException；postInvalidate 线程安全。
                lastCaption?.get()?.postInvalidate()
                ModuleLog.debug("EXTERNAL_HANDLE_AUTO_HIDE") { "timeout" }
            }
        }

    fun install(classLoader: ClassLoader) {
        // 手势横条（含沉浸）属于系统手势功能，仅支持 ColorOS 17+。
        if (!ColorOsPlatform.isGestureFeaturesSupported) {
            ModuleLog.info("EXTERNAL_HANDLE_SKIPPED_UNSUPPORTED_ROM")
            return
        }
        val captionClass = OemReflection.loadOrNull(classLoader, OemClasses.FLEXIBLE_CAPTION_VIEW)
        if (captionClass == null) {
            ModuleLog.warn("EXTERNAL_HANDLE_CAPTION_CLASS_MISSING", null)
            return
        }
        if (!installed.compareAndSet(false, true)) return
        captionType = captionClass

        hookDrawGate(classLoader)
        hookTouch(captionClass)

        configuration.observe { snapshot ->
            if (!snapshot.externalHandleEffective) handler.post { resetAll() }
        }
        ModuleLog.info("EXTERNAL_HANDLE_INSTALLED")
    }

    /**
     * 绘制闸门：隐藏态下 caption 的整棵子树一帧都不画。
     *
     * 仅挂 `ViewGroup.dispatchDraw(Canvas)` 一个点即可：它覆盖
     * `mThreeButtonFrame` / `mBottomFrame` / `mControlView` / `mBottomHandleView`
     * 以及工具条模式下四个按钮的全部绘制，无需逐个追赶 vendor 动画。
     *
     * 代价控制：`gateActive` 是 volatile 布尔，关闭本功能或处于显示态时
     * 只有一次读 + 一次 `proceed()`，不做类型判断、不做反射。
     */
    private fun hookDrawGate(classLoader: ClassLoader) {
        val target =
            runCatching {
                ViewGroup::class.java.getDeclaredMethod("dispatchDraw", Canvas::class.java)
                    .apply { isAccessible = true }
            }.getOrNull()
                ?: runCatching {
                    classLoader.loadClass("android.view.ViewGroup")
                        .getDeclaredMethod("dispatchDraw", Canvas::class.java)
                        .apply { isAccessible = true }
                }.getOrNull()
        if (target == null) {
            ModuleLog.warn("EXTERNAL_HANDLE_DRAW_TARGET_MISSING", null)
            return
        }
        module
            .hook(target)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.system.external_handle_draw")
            .intercept { hookCall ->
                if (gateActive() && captionType?.isInstance(hookCall.thisObject) == true) {
                    // 记下最近被隐藏的 caption：设置关闭时用它请求重绘；
                    // 只在触摸时记录的话，从未被触摸过的 caption 关闭后得不到刷新。
                    val caption = hookCall.thisObject as? View
                    if (caption != null && lastCaption?.get() !== caption) {
                        lastCaption = WeakReference(caption)
                    }
                    return@intercept null
                }
                hookCall.proceed()
            }
    }

    /**
     * 触摸信号：落到小窗底部就显示，抬手立即收回。
     *
     * 只观察、不消费事件——`chain.proceed()` 照常把事件交给原厂处理，
     * 所以点击关闭、拖拽缩放、底部上滑转迷你窗的行为完全不变。
     *
     * 续时覆盖整次触摸：拖动时手指很快离开底部条带；仅在"仍在条带内"的事件上续时
     * 会使横条在拖动中途消失。显示期内任何 DOWN/MOVE 均续时，抬手即收。
     */
    private fun hookTouch(captionClass: Class<*>) {
        val target =
            captionClass.declaredMethods.firstOrNull {
                it.name == "dispatchTouchEvent" &&
                    it.parameterCount == 1 &&
                    it.parameterTypes[0] == MotionEvent::class.java
            }?.apply { isAccessible = true } ?: run {
                ModuleLog.warn("EXTERNAL_HANDLE_TOUCH_TARGET_MISSING", null)
                return
            }
        module
            .hook(target)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.system.external_handle_touch")
            .intercept { hookCall ->
                val caption = hookCall.thisObject as? View
                val event = hookCall.getArg(0) as? MotionEvent
                if (caption != null && event != null && configuration.snapshot.externalHandleEffective) {
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN,
                        MotionEvent.ACTION_MOVE,
                        -> if (revealed || isInBottomBand(caption, event)) reveal(caption)

                        MotionEvent.ACTION_UP,
                        MotionEvent.ACTION_CANCEL,
                        -> if (revealed) hideNow()
                    }
                }
                hookCall.proceed()
            }
    }

    /** 闸门是否生效：功能开启且当前不处于显示态。 */
    private fun gateActive(): Boolean =
        !revealed && configuration.snapshot.externalHandleEffective

    private fun reveal(caption: View) {
        lastCaption = WeakReference(caption)
        if (!revealed) {
            revealed = true
            // 由"不绘制"切换到"绘制"必须请求重绘，否则需等待下一帧由其它原因触发。
            runCatching { caption.invalidate() }
            ModuleLog.debug("EXTERNAL_HANDLE_REVEALED") { "shown" }
        }
        // 丢失抬手事件时在超时后收回，避免横条持续显示。
        handler.removeCallbacks(safetyHide)
        handler.postDelayed(safetyHide, SAFETY_HIDE_MS)
    }

    private fun hideNow() {
        handler.removeCallbacks(safetyHide)
        if (!revealed) return
        revealed = false
        // 同理：由"绘制"切回"不绘制"时主动请求一帧清除残影。
        lastCaption?.get()?.let { caption -> runCatching { caption.invalidate() } }
        ModuleLog.debug("EXTERNAL_HANDLE_HIDDEN") { "released" }
    }

    /**
     * 触点是否落在小窗底部条带内。
     *
     * 优先使用 caption 自身的手柄区域判定（`isInHandleButtonRegion`，即横条的可点范围）；
     * 取不到时退回"底部四分之一"这一粗略判据，保证触摸总能唤出。
     */
    private fun isInBottomBand(caption: View, event: MotionEvent): Boolean {
        if (event.actionMasked != MotionEvent.ACTION_DOWN &&
            event.actionMasked != MotionEvent.ACTION_MOVE
        ) {
            return false
        }
        val y = event.y
        if (y <= 0f || y > caption.height) return false
        val precise =
            runCatching {
                OemReflection.call(caption, "isInHandleButtonRegion", event.x.toInt(), y.toInt()) as? Boolean
            }.getOrNull()
        if (precise == true) return true
        return y >= caption.height * BOTTOM_BAND_RATIO
    }

    /** 设置关闭：解除闸门，绘制立即回到系统原本的样子。 */
    private fun resetAll() {
        handler.removeCallbacks(safetyHide)
        revealed = false
        // 闸门只影响后续 dispatchDraw：不主动请求重绘，caption 会停留在
        // 上一帧的隐藏态，直到其它原因触发绘制才恢复。
        // 本方法在主线程执行，caption 属 android.ui 线程：直接 invalidate 会抛
        // CalledFromWrongThreadException（被吞则不重绘），用线程安全的 postInvalidate。
        lastCaption?.get()?.postInvalidate()
        lastCaption = null
        ModuleLog.info("EXTERNAL_HANDLE_RESTORED")
    }

    private companion object {
        /**
         * 兜底收回的超时（毫秒）。
         *
         * 正常路径抬手即收，该值仅在"抬手事件丢失"时生效；
         * 取明显长于一次拖拽的时长即可，不参与常规时序。
         */
        const val SAFETY_HIDE_MS = 3000L

        /** 兜底判据：触点落在小窗底部该范围内即视为"触及底部"。 */
        const val BOTTOM_BAND_RATIO = 0.75f
    }
}


/**
 * 把普通小窗上滑的「关闭」改成原生「变迷你」。
 *
 * 原厂手势分工：上滑关闭小窗（模式 0）、下拉伸全屏（模式 1）、角部快速滑动变迷你（模式 4）。
 * 此处将上滑映射到原生已有的 4：仅在目标进程、设置开关、前台策略、窗口状态均满足时
 * 才改写，其余模式原样返回；反射失败一律降级为「不改」——功能不生效只少一个特性，
 * 改错模式会直接影响系统手势。
 */
@SuppressLint("PrivateApi")
internal class HandleSwipeUpHookInstaller(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
    private val environment: ModuleEnvironmentState,
) {
    /** 只在第一次真正改写时留一条记录，避免每次滑动都刷日志。 */
    private val remappedOnce = AtomicBoolean(false)

    /** 本次手势是否由模块侧改写而来；只有改写过的 4 才能放宽下一道门槛。 */
    private val relaxedGate = ThreadLocal<Boolean>()


    /** 状态探测失败在滑动路径上高频发生，必须节流。 */
    private val failureLog = ThrottledFailureLog(FAILURE_LOG_INTERVAL_MS)

    fun install(classLoader: ClassLoader) {
        try {
            val target = SwipeTarget.resolve(classLoader)
            module
                .hook(target.gestureMode)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId(HOOK_ID)
                .intercept { hookCall -> remapGestureMode(hookCall, target) }
            module
                .hook(target.cornerQuickSwip)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId(QUICK_SWIP_HOOK_ID)
                .intercept { hookCall -> relaxCornerQuickSwip(hookCall) }
            ModuleLog.info("HANDLE_SWIPE_UP_HOOK_INSTALLED")
        } catch (caught: ReflectiveOperationException) {
            ModuleLog.warn("HANDLE_SWIPE_UP_TARGET_UNAVAILABLE", caught)
        } catch (caught: LinkageError) {
            ModuleLog.warn("HANDLE_SWIPE_UP_TARGET_LINKAGE_FAILED", caught)
        }
    }

    /** 先放行原厂实现拿原始模式，再决定是否覆盖；任何不确定都退回原值。 */
    private fun remapGestureMode(chain: XposedInterface.Chain, target: SwipeTarget): Any? {
        relaxedGate.remove()
        val returned = chain.proceed()
        val originalMode = (returned as? Number)?.toInt() ?: return returned
        if (!configuration.snapshot.handleSwipeUpToMiniEffective) {
            ModuleLog.info("ZOOM_SCENE_SWIPE_UP_OFF")
            return returned
        }
        if (!environment.isModuleActive() || environment.isForegroundExcluded()) {
            ModuleLog.info("ZOOM_SCENE_SWIPE_UP_BLOCKED")
            return returned
        }
        val actionFlag = (chain.getArg(1) as? Number)?.toInt() ?: return returned
        val flexibleState = if (probeOrdinaryTask(target, chain.thisObject)) {
            ORDINARY_FLEXIBLE_STATE
        } else {
            UNKNOWN_STATE
        }
        val remapped = HandleSwipeUpModeRemapper.remap(
            enabled = true,
            originalMode = originalMode,
            flexibleState = flexibleState,
        )
        if (remapped != originalMode) {
            relaxedGate.set(true)
            if (remappedOnce.compareAndSet(false, true)) {
                ModuleLog.info("HANDLE_SWIPE_UP_MODE_REMAPPED")
            }
        }
        return remapped
    }

    /**
     * 放宽「角部快速上滑」的距离/速度门槛。
     *
     * 原厂对模式 4 要求位移 ≥100dp、速度 ≥0.3×窗高；从「上滑全屏」改写过来的手势
     * 往往只达原厂全屏门槛的位移，因而被该判定退回 -1。此处仅对本次改写产生的 4
     * 生效：按窗高比例放宽门槛，未命中则原样交回原厂判定。
     */
    private fun relaxCornerQuickSwip(chain: XposedInterface.Chain): Any? {
        val ours = relaxedGate.get() == true
        relaxedGate.remove()
        if (!ours) return chain.proceed()
        val gestureMode = (chain.getArg(3) as? Number)?.toInt() ?: return chain.proceed()
        if (gestureMode != MINI_WINDOW_MODE) return chain.proceed()
        val bounds = chain.getArg(1) as? Rect ?: return chain.proceed()
        val currentY = (chain.getArg(2) as? Number)?.toInt() ?: return chain.proceed()
        val start = chain.getArg(4) as? Point ?: return chain.proceed()
        val height = bounds.height().coerceAtLeast(1)
        val travelled = abs(currentY - start.y)
        val speed = abs((chain.getArg(0) as? Number)?.toFloat() ?: 0f)
        val pass = travelled >= height * RELAXED_DISTANCE_RATIO || speed >= height * RELAXED_SPEED_RATIO
        return if (pass) MINI_WINDOW_MODE else chain.proceed()
    }

    /** 取不到窗口状态时按「非普通小窗」处理：宁可不变更，也不改错窗口的模式。 */
    private fun probeOrdinaryTask(target: SwipeTarget, scaleManager: Any?): Boolean {
        if (scaleManager == null) return false
        return try {
            target.isOrdinaryFlexibleTask(scaleManager)
        } catch (caught: ReflectiveOperationException) {
            failureLog.report("HANDLE_SWIPE_UP_STATE_REFLECTION_FAILED", caught)
            false
        } catch (caught: RuntimeException) {
            failureLog.report("HANDLE_SWIPE_UP_STATE_FAILED", caught)
            false
        }
    }

    /** 已校验过的系统成员绑定；绑定之后拦截路径只做调用。 */
    private class SwipeTarget(
        val gestureMode: Method,
        val cornerQuickSwip: Method,
        private val taskField: Field,
        private val controllerField: Field,
        private val flexibleStateQuery: Method,
    ) {
        fun isOrdinaryFlexibleTask(scaleManager: Any): Boolean {
            val task = taskField.get(scaleManager) ?: return false
            val controller = controllerField.get(scaleManager) ?: return false
            return flexibleStateQuery.callUnwrapped(controller, task, ORDINARY_FLEXIBLE_STATE) == true
        }

        companion object {
            fun resolve(classLoader: ClassLoader): SwipeTarget {
                val scaleService = classLoader.loadClass(OemClasses.FLEXIBLE_TASK_SCALE_MANAGER)
                val controller = classLoader.loadClass(OemClasses.FLEXIBLE_TASK_CONTROLLER)
                val task = classLoader.loadClass(OemClasses.TASK)
                // 方法本身不在父类上：换到父类去猜会绑错实现，因此只查声明类。
                val gestureParams = arrayOf(
                    Double::class.javaPrimitiveType!!,
                    Int::class.javaPrimitiveType!!,
                    Float::class.javaPrimitiveType!!,
                    Point::class.java,
                    Point::class.java,
                )
                val gestureModeMethod = scaleService
                    .getDeclaredMethod("getGestureMode", *gestureParams)
                    .apply { isAccessible = true }
                // 模式 4 的后续步骤在调用者中还需通过距离/速度判定，只有调用者自身识别该组阈值。
                val quickSwipMethod = scaleService
                    .getDeclaredMethod(
                        "startGestureCornerQuickSwip",
                        Float::class.javaPrimitiveType!!,
                        Rect::class.java,
                        Int::class.javaPrimitiveType!!,
                        Int::class.javaPrimitiveType!!,
                        Point::class.java,
                    ).apply { isAccessible = true }
                return SwipeTarget(
                    gestureMode = gestureModeMethod,
                    cornerQuickSwip = quickSwipMethod,
                    taskField = scaleService.hiddenField("mTask"),
                    controllerField = scaleService.hiddenField("mFlexibleTaskController"),
                    flexibleStateQuery =
                        controller.hiddenMethod(
                            "isTaskInFlexibleState",
                            arrayOf(task, Int::class.javaPrimitiveType!!),
                        ),
                )
            }
        }
    }
}

/** 计算类继承链（含自身），用于查私有成员。 */
private fun Class<*>.selfAndSupers(): List<Class<*>> {
    val chain = mutableListOf<Class<*>>()
    var current: Class<*>? = this
    while (current != null) {
        chain += current
        current = current.superclass
    }
    return chain
}

private fun Class<*>.hiddenField(name: String): Field =
    selfAndSupers()
        .firstNotNullOfOrNull { owner ->
            try {
                owner.getDeclaredField(name)
            } catch (_: NoSuchFieldException) {
                null
            }
        }?.apply { isAccessible = true }
        ?: throw NoSuchFieldException(name)

private fun Class<*>.hiddenMethod(name: String, parameters: Array<Class<*>>): Method =
    selfAndSupers()
        .firstNotNullOfOrNull { owner ->
            try {
                owner.getDeclaredMethod(name, *parameters)
            } catch (_: NoSuchMethodException) {
                null
            }
        }?.apply { isAccessible = true }
        ?: throw NoSuchMethodException(name)

/** 反射调用透传业务异常，避免包装为 InvocationTargetException 而丢失原因。 */
private fun Method.callUnwrapped(instance: Any?, vararg arguments: Any?): Any? =
    try {
        invoke(instance, *arguments)
    } catch (caught: InvocationTargetException) {
        throw caught.targetException
    }

/** 同一进程内按时间窗丢弃重复的失败日志：滑动路径上的失败会持续触发。 */
private class ThrottledFailureLog(private val intervalMs: Long) {
    private var lastAt = -intervalMs

    fun report(code: String, throwable: Throwable) {
        val timestamp = SystemClock.uptimeMillis()
        if (timestamp - lastAt < intervalMs) return
        lastAt = timestamp
        ModuleLog.warn(code, throwable)
    }
}

private const val HOOK_ID = "free.system.handle_up_to_mini"
private const val QUICK_SWIP_HOOK_ID = "free.system.handle_up_to_mini.quick_swip"
private const val MINI_WINDOW_MODE = 4
private const val RELAXED_DISTANCE_RATIO = 0.08f
private const val RELAXED_SPEED_RATIO = 0.15f
private const val ORDINARY_FLEXIBLE_STATE = 1
private const val UNKNOWN_STATE = -1
private const val FAILURE_LOG_INTERVAL_MS = 10_000L

// 手势横条轻击贴边（手动 Dock）与贴边待收标记

/**
 * 手势横条轻击选「贴边浮标」的手动收窗执行器：先回桌面，转场结束后再把目标任务收成贴边浮标。
 *
 * 入口是协调器调用 [startHomeThenDock]。先登记 pending（立即进入 busy 防重）并延迟
 * [GestureBarDockRules.HOME_START_DELAY_MS] 再调用系统回桌面（轻击抬手后 transient recents
 * 会还原应用任务，立刻回桌面会被覆盖）；由 `WindowOrganizerController#finishTransition`
 * 在转场结束后触发 [finishGestureDock]，超时也未回调时以定时兜底。
 * busy 期间的重复轻击只记 BUSY 并安全忽略，不覆盖/打断已有 pending。
 */
internal class GestureBarDockHook(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    private val handler = Handler(Looper.getMainLooper())

    @Volatile private var executor: ColorOsDock? = null

    /** 一条「轻击横条 → 先回桌面再收贴边浮标」的待执行请求（主线程写、前台观察线程读）。 */
    private data class GestureDockPending(
        val packageName: String,
        val taskId: Int,
        val userId: Int?,
        val startedAt: Long,
        val generation: Long,
        /** 最近一次实际调用系统回桌面的时刻；用于回桌面被过渡态吞掉时补发。 */
        val lastHomeAt: Long,
        /** 已补发回桌面的次数（上限见 GestureBarDockRules.HOME_MAX_RETRIES）。 */
        val homeRetries: Int,
    )

    private val gestureDockLock = Any()
    private var gestureDockPending: GestureDockPending? = null
    private var gestureDockGeneration = 0L
    private val gestureDockStart = Runnable { startGestureDockHome() }
    private val gestureDockTimeout = Runnable { finishGestureDock(fromTimeout = true) }
    private val gestureDockCheck = Runnable { finishGestureDock(fromTimeout = false) }

    /** 控制器在 `systemReady` 之后才有实例，由 SystemServerHookInstaller 回填。 */
    fun attach(controller: Any) {
        // 手势横条轻击贴边属于手势横条功能，仅支持 ColorOS 17+。
        if (!ColorOsPlatform.isGestureFeaturesSupported) return
        if (executor != null) return
        val ready = ColorOsDock(controller) { code, error -> logDeferred(code, error) }
        executor = ready
        runCatching { ready.logApiState() }
            .onFailure { ModuleLog.warn("GESTURE_BAR_TAP_DOCK_API_CHECK_THROWN", it as? RuntimeException) }
    }

    /**
     * 轻击横条选「贴边浮标」：先回桌面（系统回桌面动画），转场结束/超时后再把目标任务收成贴边浮标。
     *
     * 由 system_server 主线程的协调器调用（广播接收器已 post 到主线程），不另起线程。
     * 先登记 pending（立即进入 busy 防重）并延迟 [GestureBarDockRules.HOME_START_DELAY_MS]
     * 再调用系统回桌面：轻击抬手后约 12ms 系统会把 transient 最近任务取消并还原应用任务，
     * 立刻回桌面会被这次还原覆盖导致目标一直聚焦；延迟后回桌面稳定生效，若仍被吞，
     * [finishGestureDock] 会按 [GestureBarDockRules.shouldRetryHome] 在超时前补发。
     * busy 期间的重复轻击只记 BUSY 并安全忽略，返回 true（已有请求处理中），
     * 不覆盖/打断已有 pending。返回 false 仅表示未能登记（未就绪/非法任务号/回桌面失败）。
     */
    fun startHomeThenDock(packageName: String, taskId: Int, userId: Int?): Boolean {
        if (!ColorOsPlatform.isGestureFeaturesSupported) return false
        if (executor == null) {
            ModuleLog.warn("GESTURE_BAR_TAP_DOCK_NOT_READY", null)
            return false
        }
        if (taskId <= 0) {
            ModuleLog.warn("GESTURE_BAR_TAP_DOCK_NO_TASK_ID", null)
            return false
        }
        val now = SystemClock.uptimeMillis()
        var stale: GestureDockPending? = null
        synchronized(gestureDockLock) {
            val existing = gestureDockPending
            if (GestureBarDockRules.isBusy(existing?.startedAt, now)) {
                ModuleLog.infoRepeatable("GESTURE_BAR_TAP_DOCK_BUSY_" + (existing?.packageName ?: "?"))
                return true
            }
            stale = existing
            gestureDockPending =
                GestureDockPending(
                    packageName = packageName,
                    taskId = taskId,
                    userId = userId,
                    startedAt = now,
                    generation = ++gestureDockGeneration,
                    lastHomeAt = now,
                    homeRetries = 0,
                )
        }
        stale?.let {
            handler.removeCallbacks(gestureDockStart)
            handler.removeCallbacks(gestureDockCheck)
            handler.removeCallbacks(gestureDockTimeout)
            PendingDock.clear(it.packageName, it.taskId)
        }
        handler.removeCallbacks(gestureDockStart)
        handler.removeCallbacks(gestureDockTimeout)
        handler.removeCallbacks(gestureDockCheck)
        // 目标此刻仍在前台：先记下它的屏幕方向，收窗时写进贴边浮标信息，横屏应用点开才不会被算成竖屏。
        runCatching { executor?.rememberOrientation(packageName) }
            .onFailure { ModuleLog.warn("GESTURE_BAR_TAP_DOCK_ORIENT_RECORD_FAILED", it) }
        // 转场中目标可能先被暂停/停止：仅后台挂机开启时挂保活待收标记，收窗失败或放弃时清除。
        if (FloatKeepAlivePolicy.shouldArmPendingDock(configuration.snapshot.floatKeepAliveEffective)) {
            PendingDock.arm(packageName, taskId)
            ModuleLog.infoRepeatable(
                "GESTURE_BAR_TAP_DOCK_KEEP_ARMED_" + packageName + "_task" + taskId,
            )
        } else {
            PendingDock.clear(packageName, taskId)
        }
        ModuleLog.infoRepeatable("GESTURE_BAR_TAP_DOCK_HOME_FIRST_" + packageName + "_task" + taskId)
        ModuleLog.infoRepeatable(
            "GESTURE_BAR_TAP_DOCK_SCHEDULE_" + packageName + "_task" + taskId +
                "_delay" + GestureBarDockRules.HOME_START_DELAY_MS,
        )
        handler.postDelayed(gestureDockStart, GestureBarDockRules.HOME_START_DELAY_MS)
        handler.postDelayed(
            gestureDockTimeout,
            GestureBarDockRules.HOME_START_DELAY_MS + GestureBarDockRules.TRANSITION_TIMEOUT_MS,
        )
        return true
    }

    /** 延迟到系统 transient 过渡还原当前应用之后再真正请求回桌面。 */
    private fun startGestureDockHome() {
        val entry = synchronized(gestureDockLock) { gestureDockPending } ?: return
        val started = runCatching { ColorOsHomeStarter.startHome(HOME_REASON) }.getOrDefault(false)
        if (!started) {
            clearGestureDock(entry.packageName, entry.taskId)
            ModuleLog.warn("GESTURE_BAR_TAP_DOCK_HOME_FAILED_" + entry.packageName, null)
            return
        }
        val now = SystemClock.uptimeMillis()
        synchronized(gestureDockLock) {
            val current = gestureDockPending
            if (current != null && current.generation == entry.generation) {
                gestureDockPending = current.copy(lastHomeAt = now)
            }
        }
        ModuleLog.infoRepeatable("GESTURE_BAR_TAP_DOCK_WAIT_" + entry.packageName + "_task" + entry.taskId)
    }

    /** 当前是否有尚未结束的回桌面收窗请求（finishTransition 钩子据此决定是否排队检查）。 */
    private fun hasGestureDockPending(): Boolean =
        synchronized(gestureDockLock) { gestureDockPending != null }

    /** 清理回桌面收窗请求（只清理匹配的当前任务，避免误伤后来替换的新请求）。 */
    private fun clearGestureDock(packageName: String, taskId: Int) {
        synchronized(gestureDockLock) {
            val current = gestureDockPending
            if (current != null && current.packageName == packageName && current.taskId == taskId) {
                gestureDockPending = null
            }
        }
        handler.removeCallbacks(gestureDockStart)
        handler.removeCallbacks(gestureDockTimeout)
        handler.removeCallbacks(gestureDockCheck)
        PendingDock.clear(packageName, taskId)
    }

    /**
     * 回桌面后目标仍聚焦时补发一次回桌面（首次被系统 transient 过渡覆盖时的自愈）。
     *
     * 间隔与次数由 [GestureBarDockRules.shouldRetryHome] 控制；无论成败都记账，避免每次检查
     * 都重复发请求；返回是否本次尝试过补发。
     */
    private fun retryGestureDockHome(entry: GestureDockPending, now: Long): Boolean {
        if (!GestureBarDockRules.shouldRetryHome(now - entry.lastHomeAt, entry.homeRetries)) {
            return false
        }
        val started = runCatching { ColorOsHomeStarter.startHome(HOME_REASON) }.getOrDefault(false)
        val attempt = entry.homeRetries + 1
        synchronized(gestureDockLock) {
            val current = gestureDockPending
            if (current != null && current.generation == entry.generation) {
                gestureDockPending = current.copy(lastHomeAt = now, homeRetries = attempt)
            }
        }
        if (started) {
            ModuleLog.infoRepeatable(
                "GESTURE_BAR_TAP_DOCK_HOME_RETRY_" + entry.packageName +
                    "_task" + entry.taskId + "_n" + attempt,
            )
        } else {
            ModuleLog.warn("GESTURE_BAR_TAP_DOCK_HOME_RETRY_FAILED_" + entry.packageName, null)
        }
        return true
    }

    /**
     * 回桌面转场结束或超时兜底：按 [GestureBarDockRules.decision] 决定等待、放弃或收窗。
     *
     * @param fromTimeout true 表示由 [GestureBarDockRules.TRANSITION_TIMEOUT_MS] 超时兜底触发。
     */
    private fun finishGestureDock(fromTimeout: Boolean) {
        val entry =
            synchronized(gestureDockLock) {
                val current = gestureDockPending ?: return
                if (!fromTimeout &&
                    !GestureBarDockRules.shouldFinalizeOnFinish(
                        SystemClock.uptimeMillis() - current.startedAt,
                    )
                ) {
                    handler.removeCallbacks(gestureDockCheck)
                    handler.postDelayed(gestureDockCheck, GestureBarDockRules.RECHECK_DELAY_MS)
                    return
                }
                current
            }
        val ready = executor
        val probe =
            if (ready == null) {
                null
            } else {
                runCatching { ready.probeHomeDock(entry.packageName, entry.taskId, entry.userId) }
                    .onFailure {
                        ModuleLog.warn("GESTURE_BAR_TAP_DOCK_PROBE_FAILED", it as? RuntimeException)
                    }
                    .getOrNull()
            }
        val decision =
            GestureBarDockRules.decision(
                targetExists = probe?.targetExists == true,
                targetFocused = probe?.targetFocused == true,
                foregroundPackage = probe?.foregroundPackage,
                launcherPackages = HOME_PACKAGES,
                timedOut = fromTimeout,
            )
        when (decision) {
            is GestureBarDockRules.Decision.Wait -> {
                if (probe?.targetFocused == true) {
                    retryGestureDockHome(entry, SystemClock.uptimeMillis())
                }
                handler.removeCallbacks(gestureDockCheck)
                handler.postDelayed(gestureDockCheck, decision.delayMs)
            }
            is GestureBarDockRules.Decision.Abort -> {
                clearGestureDock(entry.packageName, entry.taskId)
                ModuleLog.infoRepeatable(
                    "GESTURE_BAR_TAP_DOCK_ABORT_" + decision.reason.codeSuffix +
                        "_" + entry.packageName + "_task" + entry.taskId,
                )
            }
            GestureBarDockRules.Decision.Dock -> {
                val stillCurrent =
                    synchronized(gestureDockLock) {
                        if (gestureDockPending?.generation != entry.generation) {
                            false
                        } else {
                            gestureDockPending = null
                            true
                        }
                    }
                if (!stillCurrent) return
                handler.removeCallbacks(gestureDockTimeout)
                handler.removeCallbacks(gestureDockCheck)
                val docked =
                    if (ready == null) {
                        false
                    } else {
                        runCatching {
                                ready.dockAfterHome(entry.packageName, entry.taskId, entry.userId)
                            }
                            .onFailure {
                                ModuleLog.warn(
                                    "GESTURE_BAR_TAP_DOCK_THROWN",
                                    it as? RuntimeException,
                                )
                            }
                            .getOrDefault(false)
                    }
                if (docked) {
                    ModuleLog.infoRepeatable(
                        "GESTURE_BAR_TAP_DOCK_OK_" + entry.packageName +
                            "_task" + entry.taskId +
                            (if (fromTimeout) "_fallback" else ""),
                    )
                    if (configuration.snapshot.floatKeepAliveEffective) {
                        PendingDock.arm(entry.packageName, entry.taskId, POST_DOCK_KEEP_MS)
                        ModuleLog.infoRepeatable(
                            "GESTURE_BAR_TAP_DOCK_KEEP_EXTENDED_" + entry.packageName +
                                "_task" + entry.taskId + "_ms" + POST_DOCK_KEEP_MS,
                        )
                    } else {
                        PendingDock.clear(entry.packageName, entry.taskId)
                    }
                } else {
                    PendingDock.clear(entry.packageName, entry.taskId)
                    ModuleLog.warn(
                        "GESTURE_BAR_TAP_DOCK_FAILED_" + entry.packageName +
                            "_task" + entry.taskId,
                        null,
                    )
                }
            }
        }
    }

    /**
     * 观察窗口转场结束：`WindowOrganizerController#finishTransition` 是 Shell 播完
     * 切换动画后回调 system_server 的入口。此处仅执行一次判断并 post，
     * 不跨进程，不涉及锁内逻辑。
     */
    fun install(classLoader: ClassLoader) {
        // 手势横条轻击贴边属于手势横条功能，仅支持 ColorOS 17+（ColorOS 16 未验证），不接线。
        if (!ColorOsPlatform.isGestureFeaturesSupported) {
            ModuleLog.info("GESTURE_BAR_TAP_DOCK_SKIPPED_UNSUPPORTED_ROM")
            return
        }
        val type =
            runCatching { classLoader.loadClass(WINDOW_ORGANIZER_CONTROLLER) }.getOrNull()
        if (type == null) {
            ModuleLog.warn("GESTURE_BAR_TAP_DOCK_NO_TRANSITION_CLASS", null)
            return
        }
        val method = OemReflection.findMethodByArity(type, "finishTransition", 2)
        if (method == null) {
            ModuleLog.warn("GESTURE_BAR_TAP_DOCK_NO_TRANSITION_FINISH", null)
            return
        }
        runCatching {
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.system.gesture_bar_dock.transition_finished")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    // 轻击横条回桌面收窗待执行时排队检查；proceed 已释放 WMS 锁。
                    if (hasGestureDockPending()) {
                        handler.postDelayed({ finishGestureDock(fromTimeout = false) }, POST_FINISH_SETTLE_MS)
                    }
                    proceeded
                }
            ModuleLog.install("GESTURE_BAR_TAP_DOCK_TRANSITION_HOOK_INSTALLED")
        }.onFailure { ModuleLog.warn("GESTURE_BAR_TAP_DOCK_TRANSITION_HOOK_FAILED", it) }
    }

    private fun logDeferred(code: String, error: Throwable? = null) {
        handler.post { ModuleLog.warn(code, error) }
    }

    private companion object {
        const val WINDOW_ORGANIZER_CONTROLLER = "com.android.server.wm.WindowOrganizerController"

        /** 回桌面原因串：写入系统转场/日志，便于区分轻击横条触发的回桌面。 */
        const val HOME_REASON = "FreeGestureBarTap"

        /** 桌面包名：回桌面收窗只在焦点确实回到桌面时执行。 */
        val HOME_PACKAGES: Set<String> = GestureBarRules.LAUNCHER_PACKAGES

        /** 转场 finish 回调后等这么久，让切换的收尾动画与 surface 清理先跑完。 */
        const val POST_FINISH_SETTLE_MS = 60L

        /** 收窗后保活标记的延长窗口：覆盖贴边浮标列表跟上之前的停止/可见性收尾。 */
        const val POST_DOCK_KEEP_MS = 15_000L
    }
}

/**
 * 手势横条「先回桌面再收窗」等待期间的短暂标记。
 *
 * 目标应用在贴边浮标建立之前就可能完成转场里的可见性收尾（pause / stop / makeInvisible）。
 * 挂边标记后，[FloatKeepAliveHook] 的保活守卫在贴边浮标列表尚未更新时也能识别该任务并拦下本次转场的暂停/停止；
 * 收窗结束、失败或放弃后清除，之后的任务状态与手动拖到边缘收窗一致。
 */
internal object PendingDock {

    /** 覆盖切换转场、收尾延迟与创建贴边浮标的余量。 */
    private const val WINDOW_MS = 4_000L

    private data class Key(val pkg: String, val taskId: Int)

    private val untilByTask = ConcurrentHashMap<Key, Long>()

    /** 标记精确任务，而不是同一包内仍未退到后台的其它页面。 */
    fun arm(pkg: String, taskId: Int, windowMs: Long = WINDOW_MS) {
        if (taskId <= 0) return
        val now = SystemClock.uptimeMillis()
        untilByTask.entries.removeIf { it.value < now }
        untilByTask[Key(pkg, taskId)] = now + windowMs
    }

    /** 在收窗结束或本次触发取消时清除。 */
    fun clear(pkg: String, taskId: Int) {
        untilByTask.remove(Key(pkg, taskId))
    }

    /** 后台挂机关闭时清除全部待收标记。 */
    fun clearAll() {
        untilByTask.clear()
    }

    fun matches(pkg: String?, taskId: Int): Boolean {
        if (pkg == null || taskId <= 0) return false
        val key = Key(pkg, taskId)
        val until = untilByTask[key] ?: return false
        if (SystemClock.uptimeMillis() <= until) return true
        untilByTask.remove(key, until)
        return false
    }
}

/**
 * 后台挂机关闭后，把此前被保活的贴边任务交还系统正常后台生命周期。
 *
 * 保活期间暂停/停止被模块拦截（服务端 fake pause 完成状态，客户端仍保持 RESUMED），仅清掉登记表
 * 不会让已贴边任务自行停止；这里对关闭瞬间仍在保活表中的任务顶层 ActivityRecord：
 * 1. 按 [FloatPanelBackgroundPolicy] 跳过当前焦点/顶层 resumed/已停止/未附着/正在结束的任务；
 * 2. 清掉残留的可见请求 setVisibleRequested(false)；
 * 3. 主线程顺序投递 TaskFragment.startPausing 发起真实 pause 事务（客户端 onPause → activityPaused →
 *    系统 completePause 在不可见时 addToStopping → stopIfPossible 下发 onStop），失败回退 stopIfPossible；
 * 4. 短延迟复核客户端是否停止，必要时补一次 stopIfPossible。
 * 只作用于保活表里的目标任务，不 removeTask / forceStopPackage，不触碰焦点任务。
 */
internal object FloatKeepAliveBackgroundDelivery {
    private const val DISPATCH_DELAY_MS = 120L
    private const val VERIFY_DELAY_MS = 450L
    private const val IN_FLIGHT_TIMEOUT_MS = 3_000L

    private val inFlight = ConcurrentHashMap.newKeySet<Int>()

    fun schedule(handler: Handler, taskId: Int, record: Any, reason: String) {
        if (taskId <= 0 || !inFlight.add(taskId)) return
        handler.postDelayed(
            {
                runCatching { deliver(handler, taskId, record, reason) }
                    .onFailure {
                        inFlight.remove(taskId)
                        ModuleLog.warn(
                            "FLOAT_KEEP_ALIVE_BACKGROUND_FAILED_task" + taskId + "_EXCEPTION",
                            it,
                        )
                    }
                handler.postDelayed({ inFlight.remove(taskId) }, IN_FLIGHT_TIMEOUT_MS)
            },
            DISPATCH_DELAY_MS,
        )
    }

    private fun deliver(handler: Handler, taskId: Int, record: Any, reason: String) {
        val pkg = OemReflection.readField(record, "packageName") as? String ?: "-"
        val stateName = recordStateName(record)
        val attached =
            runCatching {
                (OemReflection.callNoArg(record, "attachedToProcess") as? Boolean)
                    ?: (OemReflection.readField(record, "app") != null)
            }.getOrDefault(false)
        val clientStopped = OemReflection.readField(record, "mAppStopped") == true
        val finishing = OemReflection.readField(record, "finishing") == true
        val task = OemReflection.readField(record, "task") ?: OemReflection.readField(record, "mTask")
        val targetFocused =
            task?.let {
                runCatching { (OemReflection.callNoArg(it, "isFocused") as? Boolean) ?: false }
                    .getOrDefault(false)
            } ?: false
        val topResumed = topResumedTaskId(record)
        val action =
            FloatPanelBackgroundPolicy.decide(
                targetTaskId = taskId,
                targetFocused = targetFocused,
                topResumedTaskId = topResumed,
                recordState = stateName,
                attachedToProcess = attached,
                clientStopped = clientStopped,
                finishing = finishing,
            )
        val skipReason =
            FloatPanelBackgroundPolicy.skipReason(
                targetTaskId = taskId,
                targetFocused = targetFocused,
                topResumedTaskId = topResumed,
                recordState = stateName,
                attachedToProcess = attached,
                clientStopped = clientStopped,
                finishing = finishing,
            )
        if (action != FloatPanelBackgroundPolicy.Action.DELIVER_PAUSE || skipReason != null) {
            ModuleLog.infoRepeatable(
                "FLOAT_KEEP_ALIVE_BACKGROUND_SKIP_task" + taskId + "_" + pkg +
                    "_" + (skipReason ?: "SKIP") + "_" + reason,
            )
            return
        }
        runCatching { OemReflection.callBoolean(record, "setVisibleRequested", false) }
        val taskFragment = OemReflection.callNoArg(record, "getTaskFragment")
        val delivered = invokeStartPausing(record, taskFragment)
        if (delivered) {
            ModuleLog.infoRepeatable(
                "FLOAT_KEEP_ALIVE_BACKGROUND_DELIVER_task" + taskId + "_" + pkg +
                    "_state" + (stateName ?: "UNKNOWN") + "_" + reason,
            )
            scheduleVerify(handler, record, taskId, pkg, attempt = 1)
        } else {
            val stopped = invokeStopIfPossible(record)
            ModuleLog.infoRepeatable(
                "FLOAT_KEEP_ALIVE_BACKGROUND_FAILED_task" + taskId + "_" + pkg +
                    "_state" + (stateName ?: "UNKNOWN") +
                    (if (stopped) "_FALLBACK_STOP" else "_NO_FALLBACK") + "_" + reason,
            )
            if (stopped) scheduleVerify(handler, record, taskId, pkg, attempt = 2)
        }
    }

    private fun recordStateName(record: Any): String? =
        (OemReflection.readField(record, "mState") as? Enum<*>)?.name
            ?: ((OemReflection.callNoArg(record, "getState") as? Enum<*>)?.name)

    private fun topResumedTaskId(record: Any): Int =
        runCatching {
            val atms = OemReflection.readField(record, "mAtmService") ?: return@runCatching -1
            val root = OemReflection.readField(atms, "mRootWindowContainer") ?: return@runCatching -1
            val topRootTask =
                OemReflection.callNoArg(root, "getTopDisplayFocusedRootTask")
                    ?: return@runCatching -1
            val top =
                OemReflection.callNoArg(topRootTask, "getTopResumedActivity")
                    ?: OemReflection.callNoArg(topRootTask, "topRunningActivity")
                    ?: return@runCatching -1
            val task =
                OemReflection.readField(top, "task")
                    ?: OemReflection.readField(top, "mTask")
                    ?: return@runCatching -1
            (OemReflection.readField(task, "mTaskId") as? Int) ?: -1
        }.getOrDefault(-1)

    private fun invokeStartPausing(record: Any, taskFragment: Any?): Boolean {
        val fragment = taskFragment ?: return false
        return runCatching {
            val method =
                OemReflection.findMethod(
                    fragment.javaClass,
                    "startPausing",
                    java.lang.Boolean.TYPE,
                    java.lang.Boolean.TYPE,
                    record.javaClass,
                    record.javaClass,
                    String::class.java,
                ) ?: OemReflection.findMethodByArity(fragment.javaClass, "startPausing", 5)
                    ?: return@runCatching false
            method.invoke(fragment, false, false, record, null, "FreeKeepAliveOff")
            true
        }.getOrDefault(false)
    }

    private fun invokeStopIfPossible(record: Any): Boolean =
        runCatching {
            val method = OemReflection.findMethod(record.javaClass, "stopIfPossible")
                ?: return@runCatching false
            method.invoke(record)
            true
        }.getOrDefault(false)

    private fun scheduleVerify(
        handler: Handler,
        record: Any,
        taskId: Int,
        pkg: String,
        attempt: Int,
    ) {
        handler.postDelayed(
            {
                val state = recordStateName(record)
                val clientStopped = OemReflection.readField(record, "mAppStopped") == true
                if (clientStopped ||
                    state == "STOPPING" ||
                    state == "STOPPED" ||
                    state == "DESTROYED"
                ) {
                    ModuleLog.infoRepeatable(
                        "FLOAT_KEEP_ALIVE_BACKGROUND_VERIFY_task" + taskId + "_" + pkg +
                            "_state" + (state ?: "UNKNOWN") +
                            "_clientStopped" + (if (clientStopped) 1 else 0),
                    )
                    return@postDelayed
                }
                if (attempt == 1 && state == "PAUSING") {
                    scheduleVerify(handler, record, taskId, pkg, attempt = 2)
                    return@postDelayed
                }
                if (attempt == 1 && state == "PAUSED") {
                    val task =
                        OemReflection.readField(record, "task")
                            ?: OemReflection.readField(record, "mTask")
                    val targetFocused =
                        task != null &&
                            (OemReflection.callNoArg(task, "isFocused") as? Boolean) == true
                    val finishing = OemReflection.readField(record, "finishing") == true
                    if (!targetFocused && !finishing && topResumedTaskId(record) != taskId) {
                        val stopped = invokeStopIfPossible(record)
                        ModuleLog.infoRepeatable(
                            "FLOAT_KEEP_ALIVE_BACKGROUND_STOP_task" + taskId + "_" + pkg +
                                "_state" + state + (if (stopped) "_OK" else "_FAIL"),
                        )
                        if (stopped) {
                            scheduleVerify(handler, record, taskId, pkg, attempt = 2)
                            return@postDelayed
                        }
                    }
                }
                ModuleLog.infoRepeatable(
                    "FLOAT_KEEP_ALIVE_BACKGROUND_VERIFY_task" + taskId + "_" + pkg +
                        "_state" + (state ?: "UNKNOWN") +
                        "_clientStopped" + (if (clientStopped) 1 else 0),
                )
            },
            VERIFY_DELAY_MS,
        )
    }
}

