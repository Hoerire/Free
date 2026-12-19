package io.github.hoerire.free.bubble

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.logic.ImmediateSuggestionTypes
import io.github.hoerire.free.platform.coloros.ToolLaunchPolicy

/**
 * 常亮建议：屏幕进入「即将变暗」阶段时弹出一条气泡，点击气泡保持屏幕常亮。
 *
 * 半暗状态由 system_server 侧写入 [ModulePreferences.KEY_PRE_SLEEP_ARMED]（见
 * `hook/PreSleepDetectionHook`），这里按固定间隔轮询该标志：
 *
 * 1. 连续变暗且屏幕仍可交互 → 弹出一条「保持常亮」气泡（只提醒，不替用户点亮屏幕）；
 * 2. 点中 → 拿一把屏幕常亮锁 + 挂一个带 `FLAG_KEEP_SCREEN_ON` 的辅助窗口；
 * 3. 只有锁屏/灭屏才结束：这期间切应用、换界面都继续亮着。
 *
 * 没有变暗信号时不铺任何窗口、也不持锁。
 */
internal class PreSleepKeepAwakeController(
    context: Context,
    private val host: Host,
) {
    interface Host {
        fun isEnabled(): Boolean

        fun foregroundPackage(): String?

        /** 弹出一条建议气泡；用户点击时执行 [engage]。 */
        fun showKeepAwakeSuggestion(engage: () -> Unit)

        fun dismissSuggestion(id: String)

        fun log(code: String, error: Throwable?)
    }

    private val appContext = context.applicationContext ?: context
    private val handler = Handler(Looper.getMainLooper())
    private val windowManager: WindowManager? =
        context.getSystemService(WindowManager::class.java)
    private val powerManager: PowerManager? =
        context.getSystemService(PowerManager::class.java)
    private val keyguardManager: KeyguardManager? =
        context.getSystemService(KeyguardManager::class.java)

    /** 上一次因变暗弹出建议的时刻；同一轮变暗只弹一次。 */
    private var lastSuggestionAt = 0L
    private var keepWindow: View? = null
    private var keepLock: PowerManager.WakeLock? = null
    private var keepAwake = false
    private var engagedAt = 0L
    private var lastAliveLogAt = 0L
    private var polling = false
    /** 用户点过一次之后，这一轮亮屏周期内不再自动弹（灭屏后复位）。 */
    private var consumedThisProcess = false

    /** 用户划掉了建议气泡：冷却在下一轮变暗起点解除（一次性，见 [maybeSuggest]）。 */
    private var resetCooldownOnNextEpisode = false

    /** 本次「变暗」信号是从什么时候开始连续保持的；0 表示当前不在变暗。 */
    private var armedSince = 0L
    private var receiverRegistered = false

    private val pollAction = Runnable { poll() }

    private val screenOffReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                if (intent?.action != Intent.ACTION_SCREEN_OFF) return
                handler.post {
                    clearArmed()
                    release()
                    // 灭屏即本轮使用结束：下次点亮后再次变暗时重新给出建议，
                    // 否则进程长时间运行后该项将不再提醒。
                    consumedThisProcess = false
                    lastSuggestionAt = 0L
                    armedSince = 0L
                    resetCooldownOnNextEpisode = false
                }
            }
        }

    /** 设置变化时调用：总开关或常亮建议关掉就立即停手，不留任何残留。 */
    fun setEnabled(enabled: Boolean) {
        if (enabled == polling) return
        // 开关翻转即新的一轮：「变暗已确认」的起点一并复位到未记录，否则重新打开后会沿用
        // 上一轮的起点，直接跳过 DIM_CONFIRM_MS 的连续确认，视频播放时的瞬时抖动会触发误弹。
        // 与注入侧对齐：注入侧的 lastArmed 镜像在同样的翻转上作废成「未记录」。
        armedSince = 0L
        if (enabled) {
            registerReceiver()
            clearArmed()
            // 关掉再打开视为重新要这个功能：把「已经用过」的标记清掉。
            consumedThisProcess = false
            lastSuggestionAt = 0L
            resetCooldownOnNextEpisode = false
            polling = true
            handler.post(pollAction)
            host.log("PRE_SLEEP_WATCH_STARTED", null)
        } else {
            polling = false
            handler.removeCallbacks(pollAction)
            release()
            clearArmed()
            host.log("PRE_SLEEP_WATCH_STOPPED", null)
        }
    }

    fun stop() = setEnabled(false)

    /**
     * 用户亲手划掉了常亮建议气泡（协调器回调）：下一轮变暗起点解除冷却。
     * 划掉的触摸会点亮屏幕、结束本轮变暗，下次变暗即新一轮——届时建议照常再弹；
     * 同一轮变暗内不立即重弹，未划掉时冷却照旧（视频抖动的防抖不受影响）。
     * 点中（[engage]）后的「本轮已使用」语义不变。
     */
    fun onSuggestionDismissedByUser() {
        resetCooldownOnNextEpisode = true
    }

    private fun poll() {
        if (!polling) return
        runCatching {
            val interactive = powerManager?.isInteractive ?: true
            val armed = interactive && !isLocked() && isArmed()
            if (!armed) armedSince = 0L
            when {
                // 唯一的自然结束点：用户锁屏/息屏。
                !interactive -> release()
                // 常亮期间什么都不做：切应用、换界面都继续亮着，直到锁屏或息屏。
                keepAwake -> logKeepAlive()
                armed -> maybeSuggest()
            }
        }.onFailure { host.log("PRE_SLEEP_POLL_FAILED", it) }
        handler.postDelayed(pollAction, POLL_MS)
    }

    /**
     * 变暗只需连续保持 [DIM_CONFIRM_MS]（一个轮询周期）就弹，不做 1.5 秒级等待。
     *
     * 播放视频时系统会把用户活动汇总瞬时置成 DIMMED 再回到明亮，那种抖动只持续几十毫秒，
     * 等不到下一个轮询周期就会消失；真正开始变暗则会持续下去。这样既不会误判，
     * 又能在屏幕刚开始变暗时即显示气泡。
     */
    private fun maybeSuggest() {
        val now = SystemClock.elapsedRealtime()
        if (armedSince == 0L) {
            armedSince = now
            // 新一轮变暗起点：用户划掉过的，上一轮冷却到此解除（一次性）。
            // 只在轮起点生效——同一轮内不重弹；没有划掉则冷却原样保留，
            // 视频播放的瞬时 DIMMED 抖动不会每轮误弹。
            val reset = resetCooldownOnNextEpisode
            lastSuggestionAt = cooldownAtEpisodeStart(lastSuggestionAt, reset)
            resetCooldownOnNextEpisode = false
            if (reset) {
                io.github.hoerire.free.log.ModuleLog.debug("PRE_SLEEP") {
                    "PRE_SLEEP_COOLDOWN_RESET_AFTER_USER_DISMISS"
                }
            }
        }
        if (now - armedSince < DIM_CONFIRM_MS) return
        onDimDetected()
    }

    /**
     * 进入变暗阶段：弹出一条「保持常亮」气泡等待用户点击。
     *
     * 只提醒，不替用户把屏幕点亮——用户不点就照常熄灭，这是他们自己的选择。
     * 气泡的停留时间跟随「气泡停留」设置（多久消失由用户决定），模块不主动撤回。
     *
     * 用户点击过一次之后，本轮亮屏周期内不再自动弹出：表示本轮已使用，而非每次变暗都提醒。
     * 灭屏（[screenOffReceiver]）即视为本轮结束，下次点亮后再变暗会重新提醒一次。
     * 用户划掉（[onSuggestionDismissedByUser]）则下一轮变暗起点解除冷却，照常再弹。
     */
    private fun onDimDetected() {
        val now = SystemClock.elapsedRealtime()
        if (!suggestionAllowed(consumedThisProcess, lastSuggestionAt, now)) return
        lastSuggestionAt = now
        // 不要清 armed 标志：它由 system_server 侧按真实状态维护。
        // 此处不清信号：清掉后下一次轮询会认为「变暗信号消失」而撤掉刚弹出的气泡，
        // 表现为气泡瞬即消失、用户来不及点击。
        host.log("PRE_SLEEP_DIM_DETECTED", null)
        if (!host.isEnabled()) return
        runCatching { host.showKeepAwakeSuggestion { engage() } }
            .onFailure { host.log("PRE_SLEEP_SUGGESTION_FAILED", it) }
    }

    private fun engage() {
        if (keepAwake) return
        runCatching {
            keepAwake = true
            consumedThisProcess = true
            engagedAt = SystemClock.elapsedRealtime()
            lastAliveLogAt = 0L
            pokeUserActivity()
            acquireKeepLock()
            attachKeepWindow()
            // 气泡职责已完成：常亮由窗口/锁维持，保留气泡只会遮挡视线。
            host.dismissSuggestion(ImmediateSuggestionController.TYPE_KEEP_AWAKE)
            host.log("PRE_SLEEP_KEEP_AWAKE_ENGAGED", null)
        }.onFailure {
            keepAwake = false
            host.log("PRE_SLEEP_KEEP_AWAKE_FAILED", it)
        }
    }

    /**
     * 屏幕常亮最硬的一层：直接拿一把「屏幕常亮」锁。
     *
     * 窗口那条路要靠 WMS 把带 `FLAG_KEEP_SCREEN_ON` 的窗口选成 hold-screen 窗口，
     * 一个 1×1 的辅助窗口并不总被识别（日志显示经常不生效）。锁是 PowerManagerService
     * 自己的语义：亮屏期间屏不会自己变暗/休眠；用户按电源键仍然正常灭屏，
     * 灭屏后由 [screenOffReceiver] 与 [poll] 立刻释放。
     */
    @Suppress("DEPRECATION")
    private fun acquireKeepLock() {
        if (keepLock != null) return
        val power = powerManager ?: return
        runCatching {
            val lock = power.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK, KEEP_LOCK_TAG)
            lock.setReferenceCounted(false)
            lock.acquire()
            keepLock = lock
            host.log("PRE_SLEEP_KEEP_LOCK_ACQUIRED", null)
        }.onFailure { host.log("PRE_SLEEP_KEEP_LOCK_FAILED", it) }
    }

    private fun releaseKeepLock() {
        val lock = keepLock ?: return
        keepLock = null
        runCatching { lock.release() }
    }

    /** 1×1 的不可触摸窗口：`FLAG_KEEP_SCREEN_ON` 靠窗口存在维持。 */
    private fun attachKeepWindow() {
        val manager = windowManager ?: return
        if (keepWindow != null) return
        runCatching {
            val view = View(appContext)
            val params =
                WindowManager.LayoutParams(
                    KEEP_WINDOW_SIZE,
                    KEEP_WINDOW_SIZE,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT,
                ).apply {
                    // 必须落在屏幕内：完全在屏外的窗口不会被 WMS 当成 hold-screen 窗口。
                    gravity = Gravity.TOP or Gravity.START
                    x = 0
                    y = 0
                    title = KEEP_WINDOW_TITLE
                }
            manager.addView(view, params)
            keepWindow = view
            host.log("PRE_SLEEP_KEEP_WINDOW_ATTACHED", null)
        }.onFailure { host.log("PRE_SLEEP_KEEP_WINDOW_FAILED", it) }
    }

    /**
     * 常亮期间每 [ALIVE_PROBE_MS] 记一行：屏幕到底有没有被钉住。
     *
     * 走 DEBUG 通道（不去重），连续几行的时间戳就是"钉住了多久"的直接证据；
     * 如果屏幕提前熄灭，这一串会在熄灭那一刻断掉，同时收到 SCREEN_OFF 释放。
     */
    private fun logKeepAlive() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastAliveLogAt < ALIVE_PROBE_MS) return
        lastAliveLogAt = now
        io.github.hoerire.free.log.ModuleLog.debug("PRE_SLEEP") {
            "PRE_SLEEP_ALIVE_+" + (now - engagedAt) +
                "_fg" + host.foregroundPackage() +
                "_interactive" + (powerManager?.isInteractive == true) +
                "_lock" + (keepLock != null) +
                "_win" + (keepWindow != null)
        }
    }

    private fun releaseKeepWindow() {
        val view = keepWindow ?: return
        keepWindow = null
        runCatching { windowManager?.removeView(view) }
    }

    private fun release() {
        val wasAwake = keepAwake
        keepAwake = false
        engagedAt = 0L
        lastAliveLogAt = 0L
        // 锁无条件回收：engage 中途失败时也可能已经拿到。
        releaseKeepLock()
        if (!wasAwake) {
            // 未点在常亮上：灭屏时将可能仍存在的气泡一并收回（未灭屏时由「气泡停留」自行结束）。
            host.dismissSuggestion(ImmediateSuggestionController.TYPE_KEEP_AWAKE)
            return
        }
        releaseKeepWindow()
        host.dismissSuggestion(ImmediateSuggestionController.TYPE_KEEP_AWAKE)
        host.log("PRE_SLEEP_KEEP_AWAKE_RELEASED", null)
    }

    private fun isLocked(): Boolean =
        runCatching { keyguardManager?.isKeyguardLocked == true }.getOrDefault(false)

    /** 用户点了气泡才把屏幕点亮：这是用户的选择，模块不替用户决定。 */
    private fun pokeUserActivity() {
        val power = powerManager ?: return
        runCatching {
            val method =
                PowerManager::class.java.getDeclaredMethod(
                    "userActivity",
                    Long::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                )
            method.apply { isAccessible = true }
            method.invoke(power, SystemClock.uptimeMillis(), USER_ACTIVITY_EVENT_TOUCH, 0)
        }.onFailure { host.log("PRE_SLEEP_POKE_FAILED", it) }
    }

    private fun isArmed(): Boolean =
        runCatching {
            Settings.Global.getInt(
                appContext.contentResolver,
                ModulePreferences.KEY_PRE_SLEEP_ARMED,
                0,
            ) == 1
        }.getOrDefault(false)

    private fun clearArmed() {
        runCatching {
            if (isArmed()) {
                Settings.Global.putInt(
                    appContext.contentResolver,
                    ModulePreferences.KEY_PRE_SLEEP_ARMED,
                    0,
                )
            }
        }
    }

    private fun registerReceiver() {
        if (receiverRegistered) return
        receiverRegistered = true
        runCatching {
            appContext.registerReceiver(
                screenOffReceiver,
                IntentFilter(Intent.ACTION_SCREEN_OFF),
                Context.RECEIVER_NOT_EXPORTED,
            )
        }.onFailure {
            receiverRegistered = false
            host.log("PRE_SLEEP_RECEIVER_FAILED", it)
        }
    }

    internal companion object {
        const val POLL_MS = 250L

        /**
         * 变暗要连续保持这么久才弹建议（毫秒）。
         *
         * 视频播放期间系统会反复短暂进入 DIMMED（日志显示约 0.04 至 0.6 秒一次，数秒内多次），
         * 这是播放器常亮与系统超时相互冲突所致，并非「即将息屏」；真正的变暗会持续到息屏。
         */
        const val DIM_CONFIRM_MS = 250L

        const val KEEP_WINDOW_TITLE = "FreeKeepScreenOn"
        const val KEEP_LOCK_TAG = "Free:KeepScreenOn"

        /** 常亮窗口的边长（px）：小到看不见，但必须真的落在屏幕里。 */
        const val KEEP_WINDOW_SIZE = 8

        /** 常亮诊断日志的间隔。 */
        const val ALIVE_PROBE_MS = 10_000L

        /**
         * 两次自动弹出之间的最小间隔：被忽略（到点自动收起）的一次之后，十分钟内不再提醒；
         * 用户亲手划掉不算忽略——下一轮变暗起点解除冷却（见 [cooldownAtEpisodeStart]）。
         */
        const val SUGGESTION_COOLDOWN_MS = 10 * 60_000L

        /**
         * 纯判定（供 JVM 单测）：新一轮变暗起点的冷却处置。
         * 用户划掉过（resetPending）才把上一轮冷却清零；否则原样保留——
         * 视频播放的瞬时 DIMMED 抖动没有划掉，不能每轮误弹。
         */
        fun cooldownAtEpisodeStart(lastSuggestionAt: Long, resetPending: Boolean): Long =
            if (resetPending) 0L else lastSuggestionAt

        /** 纯判定（供 JVM 单测）：「本轮已使用」与冷却两道闸之后是否允许弹出。 */
        fun suggestionAllowed(consumed: Boolean, lastSuggestionAt: Long, now: Long): Boolean =
            !consumed && now - lastSuggestionAt >= SUGGESTION_COOLDOWN_MS

        /** 触摸事件：PowerManager.USER_ACTIVITY_EVENT_TOUCH */
        const val USER_ACTIVITY_EVENT_TOUCH = 2
    }
}

/**
 * 「保持常亮」建议接入即时建议通路的适配。
 *
 * 半暗检测、保持常亮与建议冷却都在 [PreSleepKeepAwakeController]；本类只把它的结果接到与其它场景相同的
 * 建议通路上，并把开关与用户划掉两件事转告给它。
 *
 * @param host 即时建议控制器的宿主接口：读开关、展示与撤回建议、记录日志。
 */
internal class ImmediateSuggestionKeepAwake(
    context: Context,
    private val host: ImmediateSuggestionController.Host,
) {
    private val controller =
        PreSleepKeepAwakeController(
            context,
            object : PreSleepKeepAwakeController.Host {
                override fun isEnabled(): Boolean =
                    host.isSuggestionEnabled(ImmediateSuggestionTypes.KEEP_AWAKE)

                override fun foregroundPackage(): String? = host.getForegroundPackage()

                override fun showKeepAwakeSuggestion(engage: () -> Unit) {
                    host.showSuggestion(
                        ImmediateSuggestionController.Suggestion(
                            ImmediateSuggestionTypes.KEEP_AWAKE,
                            context.packageName,
                            MaterialSuggestionIcon(MaterialSuggestionIcon.KEEP_AWAKE),
                            null,
                            "保持常亮",
                            "屏幕即将变暗，点击保持常亮",
                            engage,
                            // 0 = 跟随「气泡停留」设置：停留多久由用户定，到时自己消失。
                            ImmediateSuggestionTypes.USE_BUBBLE_TIMEOUT,
                        ),
                    )
                }

                override fun dismissSuggestion(id: String) {
                    host.dismissSuggestion(id)
                }

                override fun log(code: String, error: Throwable?) {
                    host.logSuggestion(code, error)
                }
            },
        )

    /** 「保持常亮」建议跟随自己的开关：总开关或该项关闭时立即停止半暗检测，不留常亮窗口与锁。 */
    fun syncEnabled() {
        controller.setEnabled(host.isSuggestionEnabled(ImmediateSuggestionTypes.KEEP_AWAKE))
    }

    /** 用户亲手划掉建议气泡：冷却在下一轮变暗起点解除，下一轮变暗照常再弹。 */
    fun onSuggestionDismissedByUser() {
        controller.onSuggestionDismissedByUser()
    }
}

/**
 * 屏幕翻译的系统侧代启。
 *
 * `com.coloros.translate` 的 `ScreenTranslationService` 要求调用方持有
 * `com.oplus.permission.safe.AI_APP` 权限——system_server（uid 1000）调用会被拒
 * （`am` 直接报 `Error: Not found`），而 SystemUI / 桌面 / 设置持有该权限。
 *
 * 模块本来就在 SystemUI 里有气泡子系统，所以把"启动翻译"这一件事转给 SystemUI 代发：
 * 两个进程之间只有一条单向广播，不传数据、不需要回执。
 */
internal class TranslationRelay(private val context: Context) {
    private val TAG = "FreeTranslationRelay"

    fun start() {
        runCatching {
            context.registerReceiver(
                receiver,
                IntentFilter(ACTION_REQUEST),
                Context.RECEIVER_EXPORTED,
            )
        }.onSuccess { Log.w(TAG, "TRANSLATION_RELAY_REGISTERED", null) }
            .onFailure { Log.w(TAG, "TRANSLATION_RELAY_REGISTER_FAILED", it) }
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(receiverContext: Context?, intent: Intent?) {
            if (intent?.action != ACTION_REQUEST) return
            // 合法发送方仅 system_server（ToolLaunchDispatcher 翻译代启）；requester 字符串可伪造，
            // 据此校验共享身份 UID，伪造广播丢弃。
            val senderUid = runCatching { sentFromUid }.getOrNull() ?: -1
            if (senderUid != Process.SYSTEM_UID) {
                Log.w(TAG, "TRANSLATION_RELAY_FOREIGN_SENDER_$senderUid", null)
                return
            }
            if (intent.getStringExtra(EXTRA_REQUESTER) != REQUESTER_PACKAGE) return
            launch(receiverContext ?: context)
        }
    }

    private fun launch(context: Context) {
        val service = runCatching {
            context.packageManager
                .queryIntentServices(Intent(ACTION_TRANSLATE), PackageManager.ResolveInfoFlags.of(0))
                .firstOrNull()
                ?.serviceInfo
        }.getOrNull()
        if (service == null) {
            Log.w(TAG, "TRANSLATION_RELAY_NO_SERVICE", null)
            return
        }
        // 服务为 START_STICKY，且进程内持有「已初始化」静态标志：先让其自行退出再启动，
        // 否则第二次点击不会重新显示。
        runCatching {
            context.sendBroadcast(Intent(ACTION_EXIT).setPackage(service.packageName))
        }
        Log.w(TAG, "TRANSLATION_RELAY_LAUNCH_" + service.packageName, null)
        Handler(Looper.getMainLooper()).postDelayed({
            val started = runCatching {
                context.startForegroundService(
                    Intent(ACTION_TRANSLATE).setClassName(service.packageName, service.name),
                )
            }.onFailure { Log.w(TAG, "TRANSLATION_RELAY_START_FAILED", it) }.isSuccess
            Log.w(TAG, "TRANSLATION_RELAY_START_" + started, null)
        }, RESTART_DELAY_MS)
    }

    internal companion object {
        const val ACTION_REQUEST = "io.github.hoerire.free.action.START_SCREEN_TRANSLATION"
        const val EXTRA_REQUESTER = "requester"
        const val REQUESTER_PACKAGE = KnownPackages.MODULE

        private const val ACTION_TRANSLATE = ToolLaunchPolicy.ACTION_GLOBAL_TRANSLATION
        private const val ACTION_EXIT = "oplus.intent.action.GLOBAL_TRANSLATION_EXIT"
        private const val RESTART_DELAY_MS = 350L
    }
}
