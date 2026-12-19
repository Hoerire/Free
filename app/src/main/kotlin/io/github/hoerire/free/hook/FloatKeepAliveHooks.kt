// 合并自：FloatKeepAliveHook、FloatKeepAliveReflection、FloatKeepAliveState、FloatKeepAliveExemption、FloatKeepAliveGameDetector

package io.github.hoerire.free.hook

import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.platform.coloros.ColorOsPlatform
import io.github.libxposed.api.XposedModule
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.runtime.OemClasses
import java.lang.reflect.Method
import io.github.hoerire.free.runtime.OemReflection
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import io.github.hoerire.free.logic.FloatKeepAlivePermitWindows
import io.github.hoerire.free.logic.FloatKeepAlivePolicy
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import io.github.hoerire.free.logic.FloatKeepAliveBackgroundPolicy
import java.util.concurrent.Executors
import io.github.hoerire.free.logic.FloatKeepAliveGamePolicy
import io.github.libxposed.api.XposedInterface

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


/**
 * 贴边挂机各守卫共用的反射读取：按方法名取全部重载、从调用参数里取任务号。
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

    /** 依次读取参数对象的 `mTaskId`，返回第一个大于 0 的任务号；取不到返回 -1。 */
    fun taskIdFromArgs(args: List<Any?>): Int {
        for (arg in args) {
            val taskId = OemReflection.readField(arg, "mTaskId") as? Int ?: continue
            if (taskId > 0) return taskId
        }
        return -1
    }
}


/**
 * 贴边挂机的保活登记表：登记本轮接管过的贴边浮标任务，并回答「这个 ActivityRecord 现在是否接管」。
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

    /** 主线程 Handler：过渡结束后的复查与延迟采样都在主线程执行。 */
    val handler = Handler(Looper.getMainLooper())

    /** 可见性放行窗：用户点开贴边浮标、自动贴边名单应用回到前台之后的短时段。 */
    val permits = FloatKeepAlivePermitWindows()

    /** 省电豁免与 Hans 白名单：任务被接管时加入，离开贴边浮标后撤销。 */
    val exemption = FloatKeepAliveExemption(this)

    /** 贴边挂机当前是否生效。开关随时可改，每次读取都按当前快照判断。 */
    val effective: Boolean
        get() = configuration.snapshot.floatKeepAliveEffective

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

    /** 记一次「用户点开或摘掉贴边浮标」。 */
    fun markUnfloating(taskId: Int) {
        permits.markUnfloating(taskId, SystemClock.uptimeMillis())
    }

    /** 记一次「自动贴边名单应用回到前台」。 */
    fun markForeground(taskId: Int) {
        permits.markForeground(taskId, SystemClock.uptimeMillis())
    }

    /** 这个任务是否处于可见性放行窗内。 */
    fun isUnfloating(taskId: Int): Boolean = permits.isUnfloating(taskId, SystemClock.uptimeMillis())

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
     * 这个 ActivityRecord 现在是否按贴边挂机接管。接管的同时登记任务并加入省电豁免。
     * 判定规则见 [FloatKeepAlivePolicy]。
     */
    fun shouldKeep(record: Any?, userLeaving: Boolean = false): Boolean {
        if (record == null) return false
        if (!effective) {
            // 暂停时开关未生效，可能是设置广播没同步到 system_server 的快照（界面上已开、这里还是旧值）。
            // 任务仍在贴边浮标列表里时节流重读一次，不依赖自动贴边名单（名单为空或手动贴边同样需要兜底）。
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
        val task = OemReflection.readField(record, "task") ?: OemReflection.readField(record, "mTask") ?: return false
        val taskId = (OemReflection.readField(task, "mTaskId") as? Int) ?: return false
        // 用户主动关窗时保活必须让路：贴边浮标展开的任务通常仍在贴边浮标列表里，
        // 不让路时关闭只会把应用暂停、窗口不消失。
        if (TaskCloseGuard.active(taskId)) return false
        if (!isFloating(taskId)) {
            // 自动贴边：贴边浮标要等切换转场结束才建立，而应用在这次转场里就已经被暂停或停止。
            // 命中「即将收窗」的标记时先按保活处理，否则贴边挂机对自动贴边的应用不生效
            //（手动拖到边缘收窗时应用仍在运行，不受影响）。
            val pkg = packageOfRecord(record)
            val basis =
                FloatKeepAlivePolicy.dockBasis(
                    pendingMarked = PendingAutoDock.matches(pkg),
                    dockingSupported = ColorOsPlatform.isDockingSupported,
                    autoDockPackages = configuration.snapshot.autoDockPackages,
                    packageName = pkg,
                    userLeaving = userLeaving,
                )
            if (basis == FloatKeepAlivePolicy.DockBasis.NONE) return false
            if (basis == FloatKeepAlivePolicy.DockBasis.PAUSE_OF_LISTED_APP) {
                // 应用间切换时暂停比「新应用已恢复」的收窗判定更早，挂起标记还没挂上
                // （回桌面顺序不同，所以只有应用间切换不挂机）。在暂停这一刻按
                // 「名单应用 + 用户离开」直接接管，并补挂标记以拦截随后的停止与可见性收尾。
                PendingAutoDock.arm(pkg!!)
                ModuleLog.info("FLOAT_KEEP_ALIVE_AUTO_DOCK_PAUSE_task" + taskId + "_" + pkg)
            }
            if (pendingDockLogged.add(taskId)) {
                ModuleLog.info("FLOAT_KEEP_ALIVE_PENDING_DOCK_task" + taskId + "_" + pkg)
            }
        }
        if (keptRecords[taskId]?.get() !== record) {
            keptRecords[taskId] = WeakReference(record)
        }
        exemption.exemptFloat(record)
        return true
    }

    /**
     * 可见性守卫是否生效：接管的任务保持可见，宿主做整屏重排（横竖屏切换、解锁过渡）期间放行。
     * 锁屏与息屏期间同样保持可见，否则应用会自行停止播放。
     */
    fun shouldKeepVisible(record: Any?): Boolean =
        FloatKeepAlivePolicy.shouldKeepVisible(
            kept = shouldKeep(record),
            relayouting = rotationGuard.get() || unlockGuard.get(),
        )

    /** 任务是否由贴边挂机负责：仍在贴边浮标列表里，或本轮接管过。 */
    fun isKeptFloat(taskId: Int): Boolean =
        FloatKeepAlivePolicy.isKeptFloat(
            taskId = taskId,
            closing = TaskCloseGuard.active(taskId),
            floating = { isFloating(taskId) },
            tracked = keptRecords[taskId]?.get() != null,
        )

    /** 仍在贴边浮标列表里的保活任务及其 ActivityRecord；记录已被回收的任务不计入。 */
    fun floatingKeptRecords(): List<Pair<Int, Any>> {
        val floating = ArrayList<Pair<Int, Any>>(4)
        keptRecords.forEach { (taskId, reference) ->
            val record = reference.get() ?: return@forEach
            if (!isFloating(taskId)) return@forEach
            floating.add(taskId to record)
        }
        return floating
    }

    /** 是否为调用方 uid 对应的保活任务号；调用方不属于任何保活应用时返回 -1。 */
    fun keptFloatTaskOfUid(uid: Int): Int {
        if (uid <= 0) return -1
        floatingKeptRecords().forEach { (taskId, record) ->
            if ((OemReflection.callNoArg(record, "getUid") as? Int) == uid) return taskId
        }
        return -1
    }

    /** 保活应用的 uid 与主进程 pid（宿主冻结调用的参数可能是任意一种）。 */
    fun keptFloatIdentities(): Set<Int> {
        val identities = HashSet<Int>(4)
        floatingKeptRecords().forEach { (_, record) ->
            (OemReflection.callNoArg(record, "getUid") as? Int)?.let { identities.add(it) }
            val app = OemReflection.readField(record, "app")
            (OemReflection.readField(app, "pid") as? Int)?.let { identities.add(it) }
        }
        return identities
    }

    /** 仍在贴边浮标列表里的保活应用包名，按首次出现的顺序去重。 */
    fun keptFloatPackages(): List<String> =
        floatingKeptRecords().mapNotNull { (_, record) ->
            OemReflection.readField(record, "packageName") as? String
        }.distinct()

    /** 同一应用的其它任务是否仍在贴边浮标列表里：白名单要等到该应用的最后一个任务离开才撤销。 */
    fun hasOtherFloatingTask(taskId: Int, packageName: String): Boolean =
        floatingKeptRecords().any { (otherId, record) ->
            otherId != taskId && OemReflection.readField(record, "packageName") == packageName
        }

    /** 设置快照疑似未同步时节流重读（[SNAPSHOT_RELOAD_MIN_INTERVAL_MS] 内至多一次），避免暂停路径上反复读偏好。 */
    private fun maybeReloadSnapshot() {
        val now = SystemClock.uptimeMillis()
        val last = lastSnapshotReloadAt.get()
        if (now - last < SNAPSHOT_RELOAD_MIN_INTERVAL_MS) return
        if (!lastSnapshotReloadAt.compareAndSet(last, now)) return
        runCatching { configuration.forceReload() }
        ModuleLog.info(
            "FLOAT_KEEP_ALIVE_SNAPSHOT_RELOAD_effective" +
                configuration.snapshot.floatKeepAliveEffective,
        )
    }

    /** 贴边浮标任务的一类拦截首次生效时记一行，之后同类不再重复。 */
    fun logSkip(record: Any?, reason: String) {
        val target = record ?: return
        val task = OemReflection.readField(target, "task") ?: OemReflection.readField(target, "mTask")
        val taskId = (task?.let { OemReflection.readField(it, "mTaskId") } as? Int) ?: -1
        if (loggedTasks.putIfAbsent(taskId, true) == null) {
            ModuleLog.info("FLOAT_KEEP_ALIVE_KEEP_task" + taskId + "_" + reason)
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

        /** 解锁后不把贴边浮标任务放回全屏的过渡时长（毫秒）。 */
        const val UNLOCK_SETTLE_MS = 3_000L

        /** 放开可见性后采样进程状态的时间点（毫秒）。 */
        val PROC_SAMPLE_DELAYS_MS = longArrayOf(5_000L, 30_000L, 120_000L)

        /** 两次配置重读之间的最小间隔（毫秒）。 */
        const val SNAPSHOT_RELOAD_MIN_INTERVAL_MS = 5_000L
    }
}


/**
 * 贴边挂机的省电豁免：贴边浮标出现时给该应用加系统省电白名单（等于「允许完全后台运行」），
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
        }
        if (hansAddMethod != null && hansRemoveMethod != null) {
            ModuleLog.install("FLOAT_KEEP_ALIVE_HANS_API_READY")
        } else {
            ModuleLog.warn("FLOAT_KEEP_ALIVE_HANS_API_MISSING")
        }
    }

    /** 贴边浮标任务被接管时加入省电白名单与 Hans 自定义白名单；同一包只加一次。 */
    fun exemptFloat(record: Any?) {
        val pkg = OemReflection.readField(record, "packageName") as? String
        if (pkg.isNullOrEmpty()) return
        val userId = (OemReflection.readField(record, "mUserId") as? Int) ?: 0
        if (exemptedPackages.putIfAbsent(pkg, userId) != null) return
        exemptExecutor.execute {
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
                runCatching { deviceIdleCall("addPowerSaveWhitelistApp", target) }
            }
            scheduleExemptSweep()
        }
    }

    /** 贴边浮标被摘时撤销白名单；同包还有别的贴边浮标任务就保留。 */
    fun onFloatHandleRemoved(taskId: Int) {
        val record = state.keptRecords[taskId]?.get() ?: return
        val pkg = OemReflection.readField(record, "packageName") as? String ?: return
        if (state.hasOtherFloatingTask(taskId, pkg)) return
        hansCustomWhite(pkg, false)
        exemptedPackages.remove(pkg)
        exemptExecutor.execute { runCatching { deviceIdleCall("removePowerSaveWhitelistApp", pkg) } }
    }

    private fun scheduleExemptSweep() {
        if (exemptSweepScheduled.compareAndSet(false, true)) {
            state.handler.postDelayed(
                {
                    exemptSweepScheduled.set(false)
                    exemptExecutor.execute { sweepExemptions() }
                },
                EXEMPT_SWEEP_MS,
            )
        }
    }

    /** 撤销已离开贴边浮标的应用的豁免；开关关闭时贴边浮标列表不再计入，全部撤销。 */
    private fun sweepExemptions() {
        val stillFloating = HashSet<String>()
        if (state.effective) {
            state.floatingKeptRecords().forEach { (_, record) ->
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
