package io.github.hoerire.free.hook.launch

import android.os.Bundle
import io.github.hoerire.free.platform.coloros.OplusZoomWindow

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
    // 但 system_server 读不到 SystemUI 写入 options 的键（实测 alwaysZoom/ex 均为 0），
    // 只能按「两个开关任一开启即接管」判定，表现为：关闭横幅、仅保留通知中心时，
    // 点击横幅仍被改为小窗。
    //
    // 此处以 Settings.Global 传递一次性临时标记：SystemUI 写入，system_server 读取，读后清零。

    const val KEY_SCENE_AT = "free_notif_zoom_scene_at"
    const val KEY_SCENE_KIND = "free_notif_zoom_scene_kind"
    const val SCENE_HEADS_UP = 1
    const val SCENE_NOTICE = 2

    /** 标记有效期：自点击到 system_server 判定通常 <200ms，此处留足余量。 */
    private const val SCENE_TTL_MS = 1_500L

    /**
     * 同一次启动的后续回调（execute/executeRequest 中的 preempt 与 inject）会在同线程
     * 紧邻重复读取；标记已清零，只在此时长内回放刚消费的场景，避免第二次读到 0 误判。
     */
    private const val SCENE_REPLAY_MS = 300L

    /** 本次启动刚消费的场景（场景值 + 消费时刻），仅所属线程短时有效。 */
    private val consumedScene = ThreadLocal<Pair<Int, Long>?>()

    /** SystemUI 侧：记录本次通知点击所属场景。写入失败不影响主流程。 */
    fun publishScene(resolver: android.content.ContentResolver?, scene: Int) {
        if (resolver == null) return
        runCatching {
            android.provider.Settings.Global.putInt(resolver, KEY_SCENE_KIND, scene)
            android.provider.Settings.Global.putLong(
                resolver,
                KEY_SCENE_AT,
                android.os.SystemClock.elapsedRealtime(),
            )
        }
    }

    /** system_server 侧：取出刚发布的场景标记并立即作废；过期、不存在或已作废时返回 0（未知）。 */
    fun consumeScene(resolver: android.content.ContentResolver?): Int {
        if (resolver == null) return 0
        val now = android.os.SystemClock.elapsedRealtime()
        val scene = runCatching {
            val at = android.provider.Settings.Global.getLong(resolver, KEY_SCENE_AT, 0L)
            if (at <= 0L) return@runCatching 0
            val age = now - at
            if (age < 0L || age > SCENE_TTL_MS) return@runCatching 0
            val kind = android.provider.Settings.Global.getInt(resolver, KEY_SCENE_KIND, 0)
            // 读后立即作废：先清零时间戳（有效性依据），再清零场景值。
            // 清零失败不阻断本次判定，由外层忽略。
            runCatching {
                android.provider.Settings.Global.putLong(resolver, KEY_SCENE_AT, 0L)
                android.provider.Settings.Global.putInt(resolver, KEY_SCENE_KIND, 0)
            }
            if (kind == SCENE_HEADS_UP || kind == SCENE_NOTICE) kind else 0
        }.getOrDefault(0)
        if (scene != 0) {
            consumedScene.set(scene to now)
            return scene
        }
        // 同一次启动的重复回调：只回放同线程刚消费的结果，超时即丢弃、按未知处理。
        val replay = consumedScene.get() ?: return 0
        val elapsed = now - replay.second
        if (elapsed in 0L..SCENE_REPLAY_MS) return replay.first
        consumedScene.remove()
        return 0
    }

    /** 判定原始 options 是否已携带系统写入的小窗参数；已存在则不再写入。 */
    fun alreadyZoom(original: Bundle?): Boolean =
        original != null && original.getInt(KEY_WINDOW_MODE, 0) == WINDOW_MODE_ZOOM

    /** 在原始 options 之上写入小窗参数，其余键保持原值。 */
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
