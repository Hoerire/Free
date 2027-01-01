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

/** 广播中没有任务数据。只接受系统桌面本人的订阅，名单只通过它的私有 Messenger 回复。 */
internal class RecentsWindowPublisher(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    private val main = Handler(Looper.getMainLooper())
    private val pending = AtomicBoolean()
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
        val add = handles.declaredMethods.filter {
            it.name == "addFloatHandle" && (it.parameterCount == 2 || it.parameterCount == 3) &&
                it.parameterTypes[0].name == "com.android.server.wm.floathandle.FloatHandleInfo" &&
                it.parameterTypes[1] == number && (it.parameterCount == 2 || it.parameterTypes[2] == bool)
        }.maxByOrNull { it.parameterCount }
        val events = listOfNotNull(
            add,
            OemReflection.findMethod(windows, "addFlexibleTask", task),
            OemReflection.findMethod(windows, "resetFlexibleTaskToFullScreen", task, number),
            OemReflection.findMethod(windows, "exitFlexibleTask", task, bool, number, number),
            OemReflection.findMethod(handles, "removeFloatHandleInner", number, bool, number)
                ?: OemReflection.findMethod(handles, "removeFloatHandle", number, Any::class.java, bool, number),
        )
        events.forEach { method ->
            runCatching {
                module.hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.recents.observe." + method.name)
                    .intercept { call ->
                        val result = call.proceed()
                        if (recipient != null && configuration.snapshot.hideZoomInRecentsEffective &&
                            pending.compareAndSet(false, true)
                        ) {
                            main.postDelayed({
                                pending.set(false)
                                publish(settling = true)
                                // 升窗、摘标和重新入列不是同一事务。合并一次转场收尾，而非按事件增删旧集合。
                                main.removeCallbacks(settled)
                                main.postDelayed(settled, 420L)
                            }, 40L)
                        }
                        result
                    }
            }.onFailure { ModuleLog.warn("RECENTS_WINDOWS_EVENT_UNAVAILABLE", null) }
        }
    }

    private val settled = Runnable { publish() }

    private fun clear() {
        runCatching { recipient?.binder?.unlinkToDeath(death, 0) }
        recipient = null
        last = null
        main.removeCallbacks(settled)
    }

    private fun publish(settling: Boolean = false) {
        val reply = recipient ?: return
        if (!configuration.snapshot.hideZoomInRecentsEffective || !reply.binder.isBinderAlive) return clear()
        runCatching {
            val keys = runCatching {
                val profiles = requireNotNull(context.getSystemService(UserManager::class.java)?.userProfiles)
                source.read()?.filterTo(HashSet<Key>()) {
                    it.userId <= Int.MAX_VALUE / 100_000 && UserHandle.getUserHandleForUid(it.userId * 100_000) in profiles
                }
            }.getOrNull()
            // 摘标和重新入窗间可能暂空。短暂推迟纯移除，新增立即发布；收尾一定重新取整份名单。
            if (settling && RecentsCardRules.deferRemoval(last, keys)) return
            // 小窗转贴边时集合可相同，仍更新采集时间；由桌面仅对实际展示变化触发刷新。
            val msg = Message.obtain()
            msg.data.putLong(GENERATION, generation)
            msg.data.putLong(CAPTURED, SystemClock.elapsedRealtime())
            msg.data.putIntArray(KEYS, keys?.let(RecentsCardRules::encode))
            reply.send(msg)
            last = keys
        }.onFailure { clear() }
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
                val refresh = cache.accept(
                    data.getLong(GENERATION), data.getLong(CAPTURED, -1L),
                    data.getIntArray(KEYS), SystemClock.elapsedRealtime(),
                )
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
