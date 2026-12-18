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
    // SystemUI 组装通知点击的启动参数时**就知道**这次是「通知横幅」还是「通知中心」，
    // 但 system_server 这边读不到 SystemUI 写进 options 的键（实测 alwaysZoom/ex 都是 0），
    // 于是只能按「两个开关任一开就接管」判定，表现为：关掉横幅、只留通知中心时，
    // 点横幅仍然被改成小窗。
    //
    // 这里用 Settings.Global 传一次临时标记：SystemUI 写，system_server 读，读后作废。

    const val KEY_SCENE_AT = "free_notif_zoom_scene_at"
    const val KEY_SCENE_KIND = "free_notif_zoom_scene_kind"
    const val SCENE_HEADS_UP = 1
    const val SCENE_NOTICE = 2

    /** 标记有效期：从点击到 system_server 判定通常 <200ms，留足余量。 */
    private const val SCENE_TTL_MS = 1_500L

    /** SystemUI 侧：记录这次通知点击属于哪个场景。写失败不影响主流程。 */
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

    /** system_server 侧：取出刚发布不久的场景标记；过期或没有返回 0（未知）。 */
    fun consumeScene(resolver: android.content.ContentResolver?): Int {
        if (resolver == null) return 0
        return runCatching {
            val at = android.provider.Settings.Global.getLong(resolver, KEY_SCENE_AT, 0L)
            if (at <= 0L) return@runCatching 0
            val age = android.os.SystemClock.elapsedRealtime() - at
            if (age < 0L || age > SCENE_TTL_MS) return@runCatching 0
            android.provider.Settings.Global.getInt(resolver, KEY_SCENE_KIND, 0)
        }.getOrDefault(0)
    }

    /** 判定原始 options 是否已携带系统写入的小窗参数；已存在时不重复写入。 */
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
