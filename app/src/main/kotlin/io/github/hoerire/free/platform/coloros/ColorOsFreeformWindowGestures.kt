// ColorOS 自由窗窗口手势：迷你窗长按静音与窗口关闭事件出口。
package io.github.hoerire.free.platform.coloros

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Rect
import android.os.Handler
import android.os.UserHandle
import android.view.MotionEvent
import android.view.ViewConfiguration
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.log.ModuleLog
import java.util.concurrent.ConcurrentHashMap

/**
 * 长按**迷你窗**静音/恢复。
 *
 * 命中条件：按下时窗口已经处于系统的迷你窗形态（`isTaskInFlexibleState(task, 2)` 或
 * `getFlexibleZoomState() == 2`），按压点落在它的可见范围内，持续超过系统长按阈值、
 * 位移不超过触摸 slop。
 *
 * 只在迷你窗上生效：长按普通小窗是系统自己的「缩成迷你窗」手势，模块不能在同一段
 * 长按里去静音，否则用户每次想把窗口缩小都会把应用静音。形态必须在 **ACTION_DOWN
 * 那一刻**判定——等到长按阈值再判，普通小窗已经先被系统缩成迷你窗了，照样误判。
 *
 * 静音是写进 AudioService 的 per-uid 音量（`PlaybackActivityMonitor.mPamExt.
 * setVolumeForUid`），不会整体静音、不影响别的应用；但它会一直留在 AudioService 里，
 * 模块不主动回收就是「这个应用被永久静音」。所以静音只跟着**这个窗口**走：迷你窗、
 * 点开成的普通小窗、收成的贴边浮标都继续静音，窗口真的关掉之后由
 * [WindowMuteEvents] 的事件恢复音量（退场到后台 / 任务被移除），不轮询。
 */
@SuppressLint("PrivateApi")
internal class ColorOsWindowGestures(
    private val context: Context,
    private val controller: Any,
    private val configuration: ProcessConfiguration,
    private val handler: Handler,
) {
    private val longPressTimeout = ViewConfiguration.getLongPressTimeout().toLong()

    /**
     * 按压状态锁：onEvent（输入监视线程）写、fire（主线程）读改、onWindowClosed
     * （WM/binder 线程，可能正持窗口锁）读改，状态段必须同锁。
     * 锁内只动状态字段与 Handler 回调登记；miniWindowAt / taskStillPresent 等反射
     * 可能取窗口锁，一律放锁外，避免与持窗口锁的 onWindowClosed 形成锁序反转。
     */
    private val stateLock = Any()

    @Volatile private var pressedTask: Any? = null
    @Volatile private var armed = false
    @Volatile private var downX = 0f
    @Volatile private var downY = 0f
    @Volatile private var fired = false

    /** 按压代次：每次 DOWN 递增；fire 提交前核对，期间被取消或换新按压则放弃。 */
    private var pressSeq = 0

    /** 静音时按下的窗口：任务号用于匹配「窗口已关闭」事件。 */
    private class MutedWindow(val pkg: String, val taskId: Int)

    /** 被本功能静音的 uid → 静音时按下的那个窗口。 */
    private val muted = ConcurrentHashMap<Int, MutedWindow>()

    init {
        WindowMuteEvents.observe(::onWindowClosed)
    }

    /**
     * 窗口关闭：退场到后台（`exitFlexibleTaskWindowInnerLocked` 非浮动策略）或任务被移除。
     *
     * 收成贴边浮标不算「已关闭」：该路径不发事件，静音保持。
     * 事件来自系统的退场/移除路径（可能正持着窗口锁），恢复动作交由主线程执行。
     */
    private fun onWindowClosed(taskId: Int) {
        synchronized(stateLock) {
            val pressed = pressedTask
            // taskIdOf 只读 mTaskId 字段，不取窗口锁，可在状态锁内执行。
            if (pressed != null && taskIdOf(pressed) == taskId) cancelLocked()
        }
        if (muted.isEmpty()) return
        handler.post { restoreForClosedTask(taskId) }
    }

    private fun restoreForClosedTask(taskId: Int) {
        val target = muted.entries.firstOrNull { it.value.taskId == taskId } ?: return
        if (setVolumeForUid(RESTORE_VOLUME, target.key, target.value.pkg)) {
            muted.remove(target.key)
            ModuleLog.info("MINI_LONG_PRESS_AUTO_UNMUTE_" + target.value.pkg)
        } else {
            // 恢复失败就把台账留着：关功能/停用模块时的 releaseAll 还会再试一次。
            ModuleLog.warn("MINI_LONG_PRESS_MUTE_UNAVAILABLE_" + target.value.pkg)
        }
    }

    private val fire =
        Runnable {
            val (task, seq) =
                synchronized(stateLock) {
                    if (!armed) return@Runnable
                    val pressed = pressedTask ?: return@Runnable
                    pressed to pressSeq
                }
            // 长按期间开关可能被关掉：触发前复查，关闭后不得再静音。
            if (!configuration.snapshot.longPressMuteEffective) {
                abandonPress(seq)
                return@Runnable
            }
            if (!taskStillPresent(task)) {
                ModuleLog.info("MINI_LONG_PRESS_STALE_TASK")
                abandonPress(seq)
                return@Runnable
            }
            // 与 cancel 同锁提交：复查期间按压被取消（移出 slop / 窗口关闭 / 新按压）
            // 则放弃本次触发，不得在用户已移开后静音。
            val committed =
                synchronized(stateLock) {
                    if (!armed || pressSeq != seq) {
                        false
                    } else {
                        armed = false
                        pressedTask = null
                        fired = true
                        true
                    }
                }
            if (!committed) return@Runnable
            runCatching { toggleMute(task) }
                .onFailure { ModuleLog.warn("WINDOW_MUTE_FAILED", it) }
        }

    /** 返回 true 表示这一下已经触发过静音，交给上层决定是否消费。 */
    fun onEvent(event: MotionEvent): Boolean {
        if (!configuration.snapshot.longPressMuteEffective) {
            cancel()
            return false
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                synchronized(stateLock) {
                    cancelLocked()
                    fired = false
                    downX = event.x
                    downY = event.y
                }
                // 形态判定走反射、可能取窗口锁，必须在状态锁外。
                val task = miniWindowAt(event.x, event.y) ?: return false
                synchronized(stateLock) {
                    pressedTask = task
                    armed = true
                    pressSeq++
                    handler.postDelayed(fire, longPressTimeout)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                synchronized(stateLock) {
                    if (!armed) return fired
                    val dx = event.x - downX
                    val dy = event.y - downY
                    if (dx * dx + dy * dy > SLOP_PX * SLOP_PX) cancelLocked()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                synchronized(stateLock) {
                    val wasFired = fired
                    cancelLocked()
                    fired = false
                    return wasFired
                }
            }
        }
        return false
    }

    private fun cancel() {
        synchronized(stateLock) { cancelLocked() }
    }

    /** 须持 stateLock。置空 pressedTask，释放对 Task 的强引用。 */
    private fun cancelLocked() {
        armed = false
        pressedTask = null
        handler.removeCallbacks(fire)
    }

    /** fire 复查放弃时清按压态：释放 Task 强引用。核对代次，期间已有新按压则不动新状态。 */
    private fun abandonPress(seq: Int) {
        synchronized(stateLock) {
            if (pressSeq == seq) {
                armed = false
                pressedTask = null
            }
        }
    }

    private fun taskIdOf(task: Any): Int {
        var type: Class<*>? = task.javaClass
        while (type != null) {
            val field = runCatching { type!!.getDeclaredField("mTaskId") }.getOrNull()
            if (field != null) {
                field.apply { isAccessible = true }
                return (runCatching { field.get(task) }.getOrNull() as? Int) ?: -1
            }
            type = type.superclass
        }
        return -1
    }

    /** 任务所属用户；取不到返回 -1，调用方退回旧的主用户解析。 */
    private fun userIdOf(task: Any): Int {
        runCatching { task.javaClass.getField("userId").getInt(task) }
            .getOrNull()
            ?.let { return it }
        (OemReflection.readField(task, "mUserId") as? Int)?.let { return it }
        for (name in ACTIVITY_ACCESSORS) {
            val record =
                runCatching { OemReflection.requireMethod(task.javaClass, name, 0).invoke(task) }
                    .getOrNull()
                    ?: continue
            (OemReflection.readField(record, "mUserId") as? Int)?.let { return it }
            val info =
                OemReflection.readField(record, "info")
                    ?: OemReflection.readField(record, "mActivityInfo")
            val appInfo = info?.let { OemReflection.readField(it, "applicationInfo") }
            val uid = appInfo?.let { OemReflection.readField(it, "uid") as? Int } ?: continue
            return uid / PER_USER_RANGE
        }
        return -1
    }

    /**
     * 解析任务所属用户的 uid。
     *
     * system_server 的 Context 默认落在用户 0，分身迷你窗必须按任务 userId 查询；
     * 取不到 userId 时退回旧的主用户查询。
     */
    private fun uidOf(task: Any, pkg: String): Int? {
        val userId = userIdOf(task)
        if (userId <= 0) {
            return runCatching { context.packageManager.getApplicationInfo(pkg, 0).uid }.getOrNull()
        }
        val pm = context.packageManager
        OemReflection.findMethod(
            pm.javaClass,
            "getApplicationInfoAsUser",
            String::class.java,
            Int::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!,
        )?.let { method ->
            val info =
                runCatching { method.invoke(pm, pkg, 0, userId) as? ApplicationInfo }.getOrNull()
            if (info != null) return info.uid
        }
        OemReflection.findMethod(
            pm.javaClass,
            "getApplicationInfoAsUser",
            String::class.java,
            Int::class.javaPrimitiveType!!,
            UserHandle::class.java,
        )?.let { method ->
            val user = UserHandle.getUserHandleForUid(userId * PER_USER_RANGE)
            val info =
                runCatching { method.invoke(pm, pkg, 0, user) as? ApplicationInfo }.getOrNull()
            if (info != null) return info.uid
        }
        return runCatching {
            val user = UserHandle.getUserHandleForUid(userId * PER_USER_RANGE)
            OemReflection.contextAsUser(context, user)
                ?.packageManager
                ?.getApplicationInfo(pkg, 0)
                ?.uid
        }.getOrNull()
    }

    /** 触发前确认按下的任务仍是顶层浮动任务（已关闭或被替换则不再操作）。 */
    private fun taskStillPresent(task: Any): Boolean {
        val taskId = taskIdOf(task)
        if (taskId <= 0) return false
        val top = OemReflection.call(controller, "getTopZoomTask") ?: return false
        return top === task || taskIdOf(top) == taskId
    }

    /**
     * 按下位置所在的迷你窗任务；普通小窗、贴边悬挂、没有浮动窗口都返回 null。
     *
     * 形态必须在 DOWN 当帧判定并锁定：等到长按阈值再判，系统可能已经把普通小窗缩成了
     * 迷你窗，同一段长按就会被误当成迷你窗长按。
     */
    private fun miniWindowAt(x: Float, y: Float): Any? {
        val task = OemReflection.call(controller, "getTopZoomTask") ?: return null
        val taskBounds = OemReflection.call(task, "getBounds") as? Rect ?: return null
        // 迷你窗是缩放后的窗口：task 的 bounds 仍是整块显示区域，长按屏幕任何位置都会落进去。
        // 系统的 getFlexibleTaskVisibleBounds() 给的是实际可见（缩放后）的矩形，按它判定，
        // 「在迷你窗外面长按」才不会被算成迷你窗长按；取不到时退回 task bounds。
        val visible = visibleBoundsOf(task) ?: taskBounds
        if (!visible.contains(x.toInt(), y.toInt())) return null
        val metrics = context.resources.displayMetrics
        val apiSaysMini =
            ColorOsFlexibleWindowState.isInState(controller, task, ColorOsFlexibleWindowState.MINI)
        val state = ColorOsFlexibleWindowState.zoomStateOf(task)
        val size =
            "vb" + visible.width() + "x" + visible.height() +
                "_tb" + taskBounds.width() + "x" + taskBounds.height()
        if (ColorOsFlexibleWindowState.isMiniWindow(
                apiSaysMini,
                state,
                visible.width(),
                visible.height(),
                metrics.widthPixels,
                metrics.heightPixels,
            )
        ) {
            ModuleLog.info("MINI_LONG_PRESS_ARMED_api" + apiSaysMini + "_zoom" + state + "_" + size)
            return task
        }
        // 普通小窗上的长按要留给系统的「缩成迷你窗」，这里只记录被放过（诊断模式才输出）。
        ModuleLog.info(
            "MINI_LONG_PRESS_IGNORED_api" + apiSaysMini + "_zoom" + state + "_" + size + "_" +
                (OemReflection.call(task, "getBasePackageName") as? String),
        )
        return null
    }

    /** 系统给出的实际可见矩形；取不到或为空返回 null。 */
    private fun visibleBoundsOf(task: Any): Rect? {
        val rect =
            OemReflection.call(controller, "getFlexibleTaskVisibleBounds", task) as? Rect ?: return null
        return if (rect.isEmpty) null else rect
    }

    fun toggleMute(task: Any?) {
        val target = task ?: return
        val pkg = OemReflection.call(target, "getBasePackageName") as? String ?: return
        val uid = uidOf(target, pkg) ?: return
        val previous = muted.remove(uid)
        if (previous != null) {
            if (setVolumeForUid(RESTORE_VOLUME, uid, pkg)) {
                ModuleLog.info("MINI_LONG_PRESS_unmute_" + pkg)
            } else {
                // 恢复失败就记回台账：窗口关掉时还会再试一次，不能让应用留在静音里。
                muted[uid] = previous
                ModuleLog.warn("MINI_LONG_PRESS_MUTE_UNAVAILABLE_" + pkg)
            }
            return
        }
        val taskId = taskIdOf(target)
        if (taskId <= 0) {
            // 取不到任务号即无法跟踪「窗口已关闭」事件：宁可不静音，也不将应用永久静音。
            ModuleLog.warn("MINI_LONG_PRESS_NO_TASK_ID_" + pkg)
            return
        }
        if (!setVolumeForUid(MUTED_VOLUME, uid, pkg)) {
            ModuleLog.warn("MINI_LONG_PRESS_MUTE_UNAVAILABLE_" + pkg)
            return
        }
        muted[uid] = MutedWindow(pkg, taskId)
        ModuleLog.info("MINI_LONG_PRESS_mute_" + pkg)
    }

    /** 把已经静音的应用全部恢复回去，并取消挂起的长按：关闭功能、模块停用时调用。 */
    fun releaseAll() {
        cancel()
        if (muted.isEmpty()) return
        for ((uid, entry) in muted) {
            if (setVolumeForUid(RESTORE_VOLUME, uid, entry.pkg)) muted.remove(uid)
        }
        if (muted.isEmpty()) ModuleLog.info("MINI_LONG_PRESS_RELEASED_ALL")
    }

    /**
     * 只改这一个 uid 的播放音量：AudioService.mPlaybackMonitor.mPamExt.setVolumeForUid(...)。
     * 依次尝试 ext 与 monitor 本身，接口不存在就返回 false（由调用方记 WARN）。
     */
    private fun setVolumeForUid(volume: Float, uid: Int, pkg: String): Boolean {
        val audioService = audioService() ?: return false
        val monitor = OemReflection.readField(audioService, "mPlaybackMonitor") ?: return false
        val ext = OemReflection.readField(monitor, "mPamExt")
        for (target in listOfNotNull(ext, monitor)) {
            var type: Class<*>? = target.javaClass
            while (type != null) {
                val method =
                    runCatching {
                        type!!.declaredMethods.firstOrNull {
                            it.name == "setVolumeForUid" && it.parameterCount == 4
                        }
                    }.getOrNull()
                if (method != null) {
                    method.apply { isAccessible = true }
                    return runCatching { method.invoke(target, volume, uid, pkg, true) }.isSuccess
                }
                type = type.superclass
            }
        }
        return false
    }

    private fun audioService(): Any? {
        audioServiceCache?.let { return it }
        val binder =
            runCatching {
                Class.forName("android.os.ServiceManager")
                    .getMethod("getService", String::class.java)
                    .invoke(null, "audio") as? android.os.IBinder
            }.getOrNull() ?: return null
        audioServiceCache = binder
        return binder
    }

    private var audioServiceCache: Any? = null

    private companion object {
        /** 位移超过这个像素数就不再算长按。 */
        const val SLOP_PX = 40f

        /** 静音态与恢复态的音量（per-uid 增益，1f = 正常）。 */
        const val MUTED_VOLUME = 0f
        const val RESTORE_VOLUME = 1f

        /** 每个用户占用的 uid 区间（UserHandle.PER_USER_RANGE）。 */
        const val PER_USER_RANGE = 100_000

        /** 从 Task 上取顶层 ActivityRecord 的入口，按可靠性排序。 */
        val ACTIVITY_ACCESSORS =
            listOf("getTopActivity", "getRootActivity", "topRunningActivity", "getTopNonFinishingActivity")
    }
}

/**
 * 窗口生命周期的极简事件出口：只关心「窗口已关闭」。
 *
 * 长按静音是写进 AudioService 的 per-uid 音量，必须由事件回收（轮询既慢又浪费）。
 * 两个事件源都往这里投：
 *
 * 1. `FlexibleTaskController.exitFlexibleTaskWindowInnerLocked(strategy)`：窗口退场。
 *    退到后台（含被「自动收窗」替换成关闭）才算窗口关闭；退成贴边浮标保持静音；
 * 2. `Task.removeImmediately()` / `removeIfPossible()`：任务被移除（划掉、被杀、被系统清理）。
 *
 * 由 `ColorOsWindowGestures` 在构造时订阅。
 */
internal object WindowMuteEvents {

    @Volatile
    private var listener: ((taskId: Int) -> Unit)? = null

    fun observe(next: ((taskId: Int) -> Unit)?) {
        listener = next
    }

    /** 窗口关闭：任务号无效时直接忽略。 */
    fun windowClosed(taskId: Int) {
        if (taskId <= 0) return
        listener?.invoke(taskId)
    }
}
