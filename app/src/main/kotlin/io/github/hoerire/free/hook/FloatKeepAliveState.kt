package io.github.hoerire.free.hook

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import io.github.hoerire.free.logic.FloatKeepAlivePermitWindows
import io.github.hoerire.free.logic.FloatKeepAlivePolicy
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.platform.coloros.ColorOsPlatform
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.runtime.OemClasses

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
