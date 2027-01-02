package io.github.hoerire.free.hook.system

import android.app.BroadcastOptions
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.os.SystemClock
import android.os.UserHandle
import android.os.UserManager
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.log.VerboseLog
import io.github.hoerire.free.logic.window.RecentsCardRules
import io.github.hoerire.free.logic.window.RecentsCardRules.Key
import io.github.hoerire.free.logic.window.RecentsCardRules.WindowCache
import io.github.hoerire.free.platform.coloros.launcher.ColorOsRecentsTasks
import io.github.hoerire.free.runtime.OemClasses
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.util.concurrent.atomic.AtomicBoolean

private const val QUERY = "io.github.hoerire.free.action.READ_RECENTS_WINDOWS_V1"
private const val CALLBACK = "callback"
private const val GENERATION = "generation"
private const val CAPTURED = "captured"
private const val KEYS = "keys"
private const val DOCK_SETTLED = "dock_settled"
private const val EXIT_TO_FLOAT = 16

/** 两端只在各自主线程调用。仅诊断模式记录阶段和任务数字身份，无包名或内容。 */
private object RecentsTrace {
    private var until = 0L
    private var count = 0

    fun log(message: () -> String) {
        if (!VerboseLog.enabled) return
        val now = SystemClock.elapsedRealtime()
        if (now >= until) {
            until = now + 10_000L
            count = 0
        }
        if (count < 32) {
            count++
            runCatching { ModuleLog.debug("RECENTS_DOCK", message) }
        }
    }
}

/** 广播中没有任务数据。只接受系统桌面本人的订阅，名单只通过它的私有 Messenger 回复。 */
internal class RecentsWindowPublisher(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    private val main = Handler(Looper.getMainLooper())
    private var pending = false
    private val dockRefresh = RecentsCardRules.DockRefresh()
    @Volatile private var recipient: Messenger? = null
    private var generation = 0L
    private var last: Set<Key>? = null
    private lateinit var source: ColorOsRecentsTasks
    private lateinit var context: Context
    private val death = IBinder.DeathRecipient { main.post { if (recipient?.binder?.isBinderAlive == false) clear() } }

    fun attach(controller: Any, loader: ClassLoader) {
        // systemReady 自身可能还持有宿主锁，不在回调内注册、遍历或 IPC。
        main.post {
            runCatching {
                context = OemReflection.systemContext() ?: return@post
                source = ColorOsRecentsTasks(controller, loader)
                val pm = context.packageManager
                val uid = pm.getPackageUid(KnownPackages.LAUNCHER, PackageManager.MATCH_SYSTEM_ONLY)
                val permission = listOf(
                    "android.permission.START_TASKS_FROM_RECENTS", "android.permission.MANAGE_ACTIVITY_TASKS",
                    "android.permission.REAL_GET_TASKS",
                ).firstOrNull { pm.checkPermission(it, KnownPackages.LAUNCHER) == PackageManager.PERMISSION_GRANTED }
                    ?: error("No trusted launcher permission")
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(host: Context?, intent: Intent?) {
                        if (intent?.action != QUERY || intent.getPackage() != "android") return
                        runCatching {
                            if (sentFromUid != uid || sentFromPackage != KnownPackages.LAUNCHER) return
                            if (!configuration.snapshot.hideZoomInRecentsEffective) return
                            val request = intent.getLongExtra(GENERATION, 0L)
                            if (request <= generation || request > SystemClock.elapsedRealtimeNanos()) return
                            val reply = intent.getParcelableExtra(CALLBACK, Messenger::class.java) ?: return
                            if (reply != recipient) {
                                clear()
                                reply.binder.linkToDeath(death, 0)
                                recipient = reply
                            }
                            generation = request
                            publish()
                        }
                    }
                }
                context.registerReceiver(receiver, IntentFilter(QUERY), permission, main, Context.RECEIVER_EXPORTED)
                configuration.observe { settings ->
                    if (!settings.hideZoomInRecentsEffective) main.post {
                        if (!configuration.snapshot.hideZoomInRecentsEffective) clear()
                    }
                }
                observeChanges(loader)
            }.onFailure { ModuleLog.warn("RECENTS_WINDOWS_SOURCE_UNAVAILABLE", null) }
        }
    }

    // 只观察已核对的形态入口；不再注册可能替换面板监听器的第二个 handle view listener。
    private fun observeChanges(loader: ClassLoader) {
        val task = loader.loadClass(OemClasses.TASK)
        val windows = loader.loadClass(OemClasses.FLEXIBLE_TASK_CONTROLLER)
        val handles = loader.loadClass(OemClasses.FLOAT_HANDLE_CONTROLLER)
        val number = Int::class.javaPrimitiveType!!
        val bool = Boolean::class.javaPrimitiveType!!
        val additions = ColorOsRecentsTasks.additions(handles)
        val exit = OemReflection.findMethod(windows, "exitFlexibleTask", task, bool, number, number)
        val events = additions + listOfNotNull(
            OemReflection.findMethod(windows, "addFlexibleTask", task),
            OemReflection.findMethod(windows, "resetFlexibleTaskToFullScreen", task, number),
            exit,
            OemReflection.findMethod(handles, "removeFloatHandleInner", number, bool, number)
                ?: OemReflection.findMethod(handles, "removeFloatHandle", number, Any::class.java, bool, number),
        )
        events.forEach { method ->
            val addsDock = method in additions
            val removesDock = method.name == "removeFloatHandleInner" || method.name == "removeFloatHandle"
            val fullscreen = method.name == "resetFlexibleTaskToFullScreen"
            runCatching {
                module.hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.recents.observe." + method.name + "." + method.parameterCount)
                    .intercept { call ->
                        val result = call.proceed()
                        val subscriber = recipient
                        val enabled = configuration.snapshot.hideZoomInRecentsEffective
                        if ((subscriber != null && enabled) || VerboseLog.enabled) {
                            val ended = method == exit && call.getArg(2) == EXIT_TO_FLOAT
                            val dock = addsDock || ended
                            val key = if (dock || fullscreen) ColorOsRecentsTasks.dockHint(call.getArg(0), addsDock) else null
                            val removedId = if (removesDock) call.getArg(0) as? Int else if (fullscreen) key?.taskId else null
                            // 仅认直建调用的 (info,1[,true]) 和 (task,true,16,1)，还需同批同身份及原生回读。
                            val direct = if (addsDock) {
                                call.getArg(1) == 1 && (method.parameterCount == 2 || call.getArg(2) == true)
                            } else {
                                ended && call.getArg(1) == true && call.getArg(3) == 1
                            }
                            val at = SystemClock.elapsedRealtime()
                            // WM 回调不查列表或 IPC；只传数值提示。同一订阅续期保留，换订阅丢弃。
                            main.post {
                                if (dock) RecentsTrace.log {
                                    val event = if (ended) "exit" else "add"
                                    "evt=$event t=${key?.taskId} u=${key?.userId} direct=$direct on=$enabled " +
                                        "sub=${subscriber != null && recipient === subscriber}"
                                }
                                if (!enabled || subscriber == null || recipient !== subscriber) return@post
                                if (removedId != null) dockRefresh.removed(removedId)
                                if (dock) dockRefresh.signal(key, ended, at, direct)
                                if (!pending) {
                                    pending = true
                                    main.removeCallbacks(settled)
                                    main.postDelayed(changed, 40L)
                                }
                            }
                        }
                        result
                    }
            }.onFailure { ModuleLog.warn("RECENTS_WINDOWS_EVENT_UNAVAILABLE", null) }
        }
    }

    private val settled = Runnable { publish(fallback = true) }

    private val changed = Runnable {
        pending = false
        publish(settling = true)
        if (recipient != null) main.postDelayed(settled, dockRefresh.settleDelayMs)
    }

    private fun clear() {
        runCatching { recipient?.binder?.unlinkToDeath(death, 0) }
        recipient = null
        last = null
        dockRefresh.clear()
        main.removeCallbacks(changed)
        main.removeCallbacks(settled)
        pending = false
    }

    private fun publish(settling: Boolean = false, fallback: Boolean = false) {
        val reply = recipient ?: return
        if (!configuration.snapshot.hideZoomInRecentsEffective || !reply.binder.isBinderAlive) return clear()
        runCatching {
            val docked = HashSet<Key>()
            val hints = dockRefresh.lookupHints(SystemClock.elapsedRealtime())
            var points: Set<Key> = emptySet()
            val keys = runCatching read@{
                val profiles = requireNotNull(context.getSystemService(UserManager::class.java)?.userProfiles)
                val current = source.read(hints) ?: return@read null
                points = current.pointHits
                val allowed = current.keys.filterTo(HashSet<Key>()) {
                    it.userId <= Int.MAX_VALUE / 100_000 && UserHandle.getUserHandleForUid(it.userId * 100_000) in profiles
                }
                current.docked.filterTo(docked) { it in allowed }
                allowed
            }.getOrNull()
            // 摘标和重新入窗间可能暂空。短暂推迟纯移除，新增立即发布；收尾一定重新取整份名单。
            if (settling && RecentsCardRules.deferRemoval(last, keys)) {
                dockRefresh.observe(null)
                RecentsTrace.log { "defer n=" + keys?.size }
                return
            }
            // 身份提示仅与本次已验证的浮标子集相交，原 IPC 仍只传布尔重绑提示。
            val pairs = keys?.let(RecentsCardRules::encode)
            val rebind = dockRefresh.observe(
                if (pairs == null) null else docked, baseline = !settling && !fallback, fallback = fallback,
            )
            val msg = Message.obtain()
            msg.data.putLong(GENERATION, generation)
            msg.data.putLong(CAPTURED, SystemClock.elapsedRealtime())
            msg.data.putIntArray(KEYS, pairs)
            if (rebind) msg.data.putBoolean(DOCK_SETTLED, true)
            reply.send(msg)
            last = keys
            RecentsTrace.log {
                val stage = if (fallback) "stable" else if (settling) "first" else "sync"
                val hits = hints.take(4).joinToString(",") { k ->
                    val via = when {
                        k !in docked -> "miss"
                        k in points -> "point"
                        else -> "native"
                    }
                    "${k.taskId}u${k.userId}:$via"
                }
                "sent=$stage n=${keys?.size} dock=${docked.size} hints=$hits rebind=$rebind"
            }
        }.onFailure {
            RecentsTrace.log { "send_failed" }
            clear()
        }
    }
}

/** 桌面只读内存。首次开启、临期的底部手势和过期装载共用认证握手，不逐卡 IPC。 */
internal class RecentsWindowState(
    private val configuration: ProcessConfiguration,
    private val changed: () -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private val scheduled = AtomicBoolean()
    private var enabled = false
    private var confirmed = false
    private val cache = WindowCache()
    // 进程启动或两个进程到达新配置的先后可能不同，只在开关切入后补一次握手，不周期轮询。
    private val initialRequest = Runnable {
        if (enabled && cache.needsRequest(SystemClock.elapsedRealtime())) request()
    }
    private val replies = Messenger(Handler(Looper.getMainLooper()) { message ->
        if (message.sendingUid == Process.SYSTEM_UID && configuration.snapshot.hideZoomInRecentsEffective) {
            runCatching {
                val data = message.peekData() ?: return@runCatching
                val pairs = data.getIntArray(KEYS)
                val rebind = data.getBoolean(DOCK_SETTLED)
                val refresh = cache.accept(
                    data.getLong(GENERATION), data.getLong(CAPTURED, -1L), pairs, SystemClock.elapsedRealtime(), rebind,
                )
                RecentsTrace.log { "received n=" + pairs?.size?.div(2) + " rebind=$rebind changed=$refresh" }
                if (!confirmed && cache.current(SystemClock.elapsedRealtime()) != null) {
                    confirmed = true
                    ModuleLog.info("LAUNCHER_RECENTS_WINDOWS_SNAPSHOT_READY")
                }
                if (refresh) changed()
            }
        }
        true
    })

    fun start() {
        configuration.observe { settings ->
            val next = settings.hideZoomInRecentsEffective
            main.post {
                if (enabled == next) return@post
                enabled = next
                cache.begin(0L)
                main.removeCallbacks(initialRequest)
                if (next) {
                    request()
                    main.postDelayed(initialRequest, RecentsCardRules.REQUEST_TIMEOUT_MS)
                } else {
                    changed()
                }
            }
        }
    }

    fun current(): Set<Key>? {
        if (!configuration.snapshot.hideZoomInRecentsEffective) return null
        cache.current(SystemClock.elapsedRealtime())?.let { return it }
        scheduleRead(prefetch = false)
        return null
    }

    /** 已有 Quickstep 输入入口的旁路，绝不在输入回调内反射、读取任务或 IPC。 */
    fun prefetchOnDown(context: Context, event: android.view.MotionEvent) {
        if (!configuration.snapshot.hideZoomInRecentsEffective || event.pointerCount != 1 ||
            !cache.needsRequest(SystemClock.elapsedRealtime(), prefetch = true)
        ) return
        val metrics = context.resources.displayMetrics
        val finger = event.isFromSource(android.view.InputDevice.SOURCE_TOUCHSCREEN) &&
            event.getToolType(0) == android.view.MotionEvent.TOOL_TYPE_FINGER
        if (RecentsCardRules.bottomDown(event.pointerCount, finger, event.rawY, metrics.heightPixels, metrics.density)) {
            scheduleRead(prefetch = true)
        }
    }

    private fun scheduleRead(prefetch: Boolean) {
        if (!cache.needsRequest(SystemClock.elapsedRealtime(), prefetch) || !scheduled.compareAndSet(false, true)) return
        main.post {
            try {
                if (enabled && cache.needsRequest(SystemClock.elapsedRealtime(), prefetch)) request()
            } finally {
                scheduled.set(false)
            }
        }
    }

    private fun request() {
        if (!configuration.snapshot.hideZoomInRecentsEffective) return
        val host = OemReflection.currentApplicationContext() ?: return
        runCatching {
            val generation = SystemClock.elapsedRealtimeNanos()
            cache.begin(generation)
            val query = Intent(QUERY).setPackage("android")
                .addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY or Intent.FLAG_RECEIVER_FOREGROUND)
                .putExtra(GENERATION, generation).putExtra(CALLBACK, replies)
            host.sendBroadcast(query, null, BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle())
        }
    }
}
