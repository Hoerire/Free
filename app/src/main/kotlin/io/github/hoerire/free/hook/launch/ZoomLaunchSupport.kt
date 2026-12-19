package io.github.hoerire.free.hook.launch

import android.os.Bundle
import io.github.hoerire.free.platform.coloros.OplusZoomWindow
import android.os.SystemClock
import io.github.hoerire.free.log.ModuleLog
import android.content.Context
import android.provider.Settings
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.logic.ZoomLaunchRules
import io.github.hoerire.free.platform.coloros.ColorOsFreeformRuntime
import android.os.Handler

/**
 * ColorOS 自由小窗的启动参数契约。
 *
 * 系统 zoom 启动由三项参数共同成立：窗口模式 100、zoomFlags 5、LaunchScenario 1。
 * 任意一项缺失，ActivityStarter 会退回窗口模式 0（全屏）。
 */
internal object ZoomLaunchSpec {
    /** 已注入标记，避免同一次启动被重复改写。 */
    const val EXTRA_APPLIED = "free_zoom_applied"

    const val KEY_WINDOW_MODE = OplusZoomWindow.EXTRA_WINDOW_MODE
    private const val KEY_WINDOWING_MODE = OplusZoomWindow.EXTRA_WINDOWING_MODE
    private const val KEY_ZOOM_FLAGS = OplusZoomWindow.EXTRA_ZOOM_LAUNCH_FLAGS
    private const val KEY_ADJUST_IME = OplusZoomWindow.EXTRA_ADJUST_IME
    private const val KEY_LAUNCH_SCENARIO = OplusZoomWindow.EXTRA_LAUNCH_SCENARIO
    private const val WINDOW_MODE_ZOOM = OplusZoomWindow.WINDOW_MODE_ZOOM
    private const val ZOOM_FLAGS = 5
    private const val LAUNCH_SCENARIO = 1

    // ---- 通知点击场景的跨进程标记 ------------------------------------------
    //
    // SystemUI 组装通知点击启动参数时**已知**本次是「通知横幅」还是「通知中心」；
    // 但 system_server 读不到 SystemUI 写入 options 的键（日志显示 alwaysZoom/ex 均为 0），
    // 只能按「两个开关任一开启即接管」判定，表现为：关闭横幅、仅保留通知中心时，
    // 点击横幅仍被改为小窗。
    //
    // 此处以 Settings.Global 传递一次性临时标记：SystemUI 写入，system_server 读取，读后清零。
    // 场景值与时间戳打包进同一个 long、单键写入：Settings 单键读写是原子的，
    // 两键分别写入/读取在连续点击时会错配出「新时间戳 + 旧场景」或误清对方的标记。

    const val KEY_SCENE = "free_notif_zoom_scene"
    const val SCENE_HEADS_UP = 1
    const val SCENE_NOTICE = 2

    /** 标记有效期：自点击到 system_server 判定通常 <200ms，此处留足余量。 */
    private const val SCENE_TTL_MS = 1_500L

    /**
     * 同一次启动的后续回调（execute/executeRequest 中的 preempt 与 inject）会在同线程
     * 紧邻重复读取；标记已清零，只在此时长内回放刚消费的场景，避免第二次读到 0 误判。
     * 回放限定同一次启动的身份，同线程的下一次无标记启动不会继承上次场景。
     */
    private const val SCENE_REPLAY_MS = 300L

    /** 时间戳占低 48 位（毫秒，约 8900 年余量），场景值占高 16 位。 */
    private const val SCENE_AT_BITS = 48
    private const val SCENE_AT_MASK = (1L shl SCENE_AT_BITS) - 1L

    /** 本次启动刚消费的场景（场景值 + 消费时刻 + 启动身份），仅所属线程短时有效。 */
    private val consumedScene = ThreadLocal<ConsumedScene?>()

    private class ConsumedScene(val scene: Int, val at: Long, val launchId: SceneLaunchId?)

    /** 旧版两键标记：首次发布时清理一次，避免陈旧键长期留在 Settings 里。 */
    private val legacySceneKeysCleared = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * 启动身份：显式组件 + action/包名/数据 两段。
     *
     * 隐式意图的组件可能在 execute 之后才解析出来，回放时任一侧缺组件即退而按
     * action/包名/数据 比对，保证同一次启动的后续回调仍能拿到场景。
     */
    internal data class SceneLaunchId(val component: String?, val base: String)

    /** 从 Intent 提取启动身份；intent 为 null 时返回 null（不参与回放）。 */
    fun sceneLaunchId(intent: android.content.Intent?): SceneLaunchId? {
        if (intent == null) return null
        val action = intent.action.orEmpty()
        val pkg = intent.getPackage().orEmpty()
        val data = intent.dataString.orEmpty()
        // 三段全空记为空 base：没有任何可区分信息的意图不参与回放。
        val base = if (action.isEmpty() && pkg.isEmpty() && data.isEmpty()) "" else "$action|$pkg|$data"
        return SceneLaunchId(intent.component?.flattenToShortString(), base)
    }

    /** 打包场景值与时间戳为单 long，供单键原子写入。 */
    internal fun encodeScene(scene: Int, at: Long): Long =
        (scene.toLong() shl SCENE_AT_BITS) or (at and SCENE_AT_MASK)

    /** 标记是否在有效期内：时间戳为正、无负向时钟漂移、未超 TTL。 */
    internal fun sceneFresh(value: Long, now: Long): Boolean {
        val at = value and SCENE_AT_MASK
        if (at <= 0L) return false
        val age = now - at
        return age in 0L..SCENE_TTL_MS
    }

    /** 解出场景值；非法值返回 0（未知）。 */
    internal fun sceneKindOf(value: Long): Int {
        val kind = (value ushr SCENE_AT_BITS).toInt()
        return if (kind == SCENE_HEADS_UP || kind == SCENE_NOTICE) kind else 0
    }

    /** 回放判定：同一次启动身份且在回放窗口内；任一侧身份缺失即不回放。 */
    internal fun replayMatches(stored: SceneLaunchId?, current: SceneLaunchId?, elapsed: Long): Boolean {
        if (elapsed !in 0L..SCENE_REPLAY_MS) return false
        if (stored == null || current == null) return false
        if (stored.component != null && current.component != null) return stored.component == current.component
        return stored.base.isNotEmpty() && stored.base == current.base
    }

    /** SystemUI 侧：记录本次通知点击所属场景。写入失败不影响主流程。 */
    fun publishScene(resolver: android.content.ContentResolver?, scene: Int) {
        if (resolver == null) return
        clearLegacySceneKeys(resolver)
        runCatching {
            android.provider.Settings.Global.putLong(
                resolver,
                KEY_SCENE,
                encodeScene(scene, android.os.SystemClock.elapsedRealtime()),
            )
        }
    }

    /** system_server 侧：取出刚发布的场景标记并立即作废；过期、不存在或已作废时返回 0（未知）。 */
    fun consumeScene(resolver: android.content.ContentResolver?, launchId: SceneLaunchId?): Int {
        if (resolver == null) return 0
        val now = android.os.SystemClock.elapsedRealtime()
        val scene = runCatching {
            val value = android.provider.Settings.Global.getLong(resolver, KEY_SCENE, 0L)
            if (!sceneFresh(value, now)) return@runCatching 0
            // 读后立即作废：单键清零，场景值与时间戳一并原子作废。
            // 清零失败不阻断本次判定，由外层忽略。
            runCatching { android.provider.Settings.Global.putLong(resolver, KEY_SCENE, 0L) }
            sceneKindOf(value)
        }.getOrDefault(0)
        if (scene != 0) {
            consumedScene.set(ConsumedScene(scene, now, launchId))
            return scene
        }
        // 同一次启动的重复回调：只回放同线程、同启动身份刚消费的结果，
        // 超时或身份变化即丢弃、按未知处理。
        val replay = consumedScene.get() ?: return 0
        if (replayMatches(replay.launchId, launchId, now - replay.at)) return replay.scene
        consumedScene.remove()
        return 0
    }

    private fun clearLegacySceneKeys(resolver: android.content.ContentResolver) {
        if (!legacySceneKeysCleared.compareAndSet(false, true)) return
        runCatching {
            android.provider.Settings.Global.putString(resolver, "free_notif_zoom_scene_at", null)
            android.provider.Settings.Global.putString(resolver, "free_notif_zoom_scene_kind", null)
        }
    }

    /** 判定原始 options 是否已携带系统写入的小窗参数；已存在则不再写入。 */
    fun alreadyZoom(original: Bundle?): Boolean =
        original != null && original.getInt(KEY_WINDOW_MODE, 0) == WINDOW_MODE_ZOOM

    /**
     * 在原始 options 之上写入小窗参数，其余键保持原值。
     *
     * 这套补参数只对主用户成立；分身/跨用户启动由执行层按目标用户改走系统 zoom 入口代发。
     */
    fun bundle(original: Bundle?): Bundle {
        val result = Bundle()
        if (original != null) result.putAll(original)
        result.putInt(KEY_ZOOM_FLAGS, ZOOM_FLAGS)
        result.putInt(KEY_WINDOW_MODE, WINDOW_MODE_ZOOM)
        result.putInt(KEY_WINDOWING_MODE, WINDOW_MODE_ZOOM)
        result.putBoolean(KEY_ADJUST_IME, true)
        result.putInt(KEY_LAUNCH_SCENARIO, LAUNCH_SCENARIO)
        return result
    }
}

/**
 * 跨应用跳转关系记录。
 *
 * 应用互相打开时，模块以小窗呈现目标应用；用户在目标应用内完成操作后，
 * 通常由目标应用重新唤起发起方。该次唤起的特征与主动跳转完全相同（跨包、携带
 * resultTo），不加区分则发起方也会被送入小窗。
 *
 * 此处仅保留最近一次跳转的发起方与目标，用于识别原路返回；关闭小窗交由系统
 * 返回入口处理，模块不介入。
 */
internal class InterAppLaunchTracker {
    private var caller: String? = null
    private var target: String? = null
    private var recordedAt = 0L

    /** 已判定为返回的调用指纹；覆盖同一次启动的多次回调。 */
    private var returnCaller: String? = null
    private var returnTarget: String? = null
    private var returnUntil = 0L

    /** 记录一次跨应用跳转；同一时刻只保留最近一条。 */
    fun record(callerPackage: String, targetPackage: String) {
        caller = callerPackage
        target = targetPackage
        recordedAt = SystemClock.uptimeMillis()
        ModuleLog.debug(TAG) { "INTER_APP_RECORD " + callerPackage + "->" + targetPackage }
    }

    /**
     * 当前启动是否为上一次跳转的原路返回。
     *
     * 命中后立即清除记录，防止后续同方向启动被重复判定为返回。
     * 超过 [PENDING_TTL_MS] 未出现返回则自动失效。
     */
    fun consumeIfReturning(callingPackage: String?, targetPackage: String): Boolean {
        val timestamp = SystemClock.uptimeMillis()
        // 同一次启动分别经过 execute 与 executeRequest 两次判定；
        // 命中后在该窗口内持续返回 true，避免第二次回调被当作新的跳转。
        if (timestamp < returnUntil &&
            callingPackage == returnTarget &&
            targetPackage == returnCaller
        ) {
            return true
        }
        val pendingCaller = caller ?: return false
        val pendingTarget = target ?: return false
        if (timestamp - recordedAt > PENDING_TTL_MS) {
            clear("EXPIRED")
            return false
        }
        if (callingPackage != pendingTarget || targetPackage != pendingCaller) return false
        returnCaller = pendingCaller
        returnTarget = pendingTarget
        returnUntil = timestamp + RETURN_WINDOW_MS
        clear(null)
        ModuleLog.debug(TAG) { "INTER_APP_RETURN_" + pendingTarget + "->" + pendingCaller }
        return true
    }

    private fun clear(reason: String?) {
        caller = null
        target = null
        recordedAt = 0L
        if (reason != null) ModuleLog.debug(TAG) { "INTER_APP_CLEAR_" + reason }
    }

    private companion object {
        const val TAG = "FFINTER"
        const val PENDING_TTL_MS = 120_000L

        /** 返回指纹的有效窗口：仅用于覆盖同一次启动的两次回调。 */
        const val RETURN_WINDOW_MS = 2_000L
    }
}

/**
 * 气泡通知点开小窗前的数量让位。
 *
 * 小窗数量已满时，先把最旧的普通小窗退成迷你窗再放行这次启动：迷你窗不占小窗数量额度，
 * 旧窗口得以保留，新窗口也能正常开成小窗。
 *
 * 气泡通知的点击与本判定之间隔一次跨进程调用：系统界面在点开前写一个时间戳，
 * 这里消费它，只在时间窗内生效一次，之后立即清零，不影响其它启动。
 */
internal class ZoomLaunchBubbleDemote(private val configuration: ProcessConfiguration) {
    /** 在系统做小窗数量裁决之前调用，[starter] 为本次启动的 ActivityStarter。 */
    fun demote(starter: Any?) {
        val settings = configuration.snapshot
        if (!settings.enabled || !settings.zoomInteractionActive) return
        val context = systemContext() ?: return
        val openAt = runCatching {
            Settings.Global.getLong(context.contentResolver, ModulePreferences.KEY_BUBBLE_OPEN_AT)
        }.getOrDefault(0L)
        if (!ZoomLaunchRules.isBubbleOpenPending(openAt, SystemClock.elapsedRealtime())) return
        runCatching {
            Settings.Global.putLong(context.contentResolver, ModulePreferences.KEY_BUBBLE_OPEN_AT, 0L)
        }
        val (targetPackage, targetUser) = ZoomLaunchStarterAccess.bubbleTargetIdentity(starter)
        val demoted = ColorOsFreeformRuntime.coordinator
            ?.demoteOldestOrdinaryToMini(targetPackage, targetUser) == true
        ModuleLog.debug(TAG) {
            "BUBBLE_DEMOTE_" + (if (demoted) "OK" else "SKIP") + "_" + targetPackage + "_u" + targetUser
        }
    }

    private fun systemContext(): Context? = OemReflection.systemContext()

    private companion object {
        const val TAG = ModuleLog.TAG
    }
}

/**
 * 收起通知中心与通知横幅的动作入口，只调用宿主自己的收起接口。
 *
 * 两种时机都经主线程 Handler 执行，不在 ActivityStarter 的调用栈内直接收起：
 * - 代发成功后立即收起：此时仍持有 WindowManagerGlobalLock（ActivityStarter.execute 的入参上下文），
 *   而收起请求要取 ActivityManagerService 锁，AMS 侧 attachApplicationLocked 又会反过来取 WM 锁。
 *   日志显示同一次点击中两侧互等 15 秒，宿主被看门狗重启，因此只向主线程投递，
 *   真正的收起在锁全部释放后的下一轮执行；
 * - 补参数注入后延迟收起：面板需等新窗口提交后再收，过早会被启动流程重新展开。
 */
internal class ZoomLaunchShadeCollapse(private val handler: Handler) {
    /** 代发成功后使用：不排延迟，调用即向主线程投递收起请求。 */
    fun collapseImmediately() {
        handler.post {
            collapsePanels(
                collapsedLog = "ZOOM_SHADE_IMMEDIATE",
                unavailableLog = null,
                failedLog = "ZOOM_SHADE_IMMEDIATE_FAILED",
            )
        }
    }

    /** 补参数注入后使用：延迟 [SHADE_COLLAPSE_DELAY_MS] 再收起。 */
    fun collapseAfterInjection() {
        handler.postDelayed(
            {
                collapsePanels(
                    collapsedLog = "ZOOM_SHADE_COLLAPSED",
                    unavailableLog = "ZOOM_SHADE_UNAVAILABLE",
                    failedLog = "ZOOM_SHADE_COLLAPSE_FAILED",
                )
            },
            SHADE_COLLAPSE_DELAY_MS,
        )
    }

    /**
     * 调用宿主的 collapsePanels。
     *
     * [unavailableLog] 为宿主没有状态栏服务时输出的日志码；为 null 表示该时机不输出。
     */
    private fun collapsePanels(collapsedLog: String, unavailableLog: String?, failedLog: String) {
        runCatching {
            val statusBar = systemContext()?.getSystemService("statusbar")
            if (statusBar != null) {
                statusBar.javaClass.getMethod("collapsePanels").invoke(statusBar)
                ModuleLog.debug(TAG) { collapsedLog }
            } else if (unavailableLog != null) {
                ModuleLog.debug(TAG) { unavailableLog }
            }
        }.onFailure { ModuleLog.warn(failedLog, it) }
    }

    private fun systemContext(): Context? = OemReflection.systemContext()

    private companion object {
        const val TAG = ModuleLog.TAG

        /** 收起面板的延迟（毫秒）：过早执行会被启动流程重新展开。 */
        const val SHADE_COLLAPSE_DELAY_MS = 60L
    }
}
