/** 灵动小窗与贴边浮标两组的读写：启动场景与排除名单、手势项、贴边数量、贴边挂机、贴边白条与自动贴边。 */
package io.github.hoerire.free.config

import android.content.SharedPreferences

/** 写入灵动小窗的启动场景、排除名单、数量上限与各项开关；迁移标记与旧键的清除随写入完成。 */
internal fun ModuleSettingsSnapshot.writeZoom(
    editor: SharedPreferences.Editor,
) {
    editor
        .putInt(
            ModulePreferences.KEY_ZOOM_MAX_WINDOW_COUNT,
            ModulePreferences.coerceZoomMaxWindowCount(zoomMaxWindowCount),
        )
        .putBoolean(ModulePreferences.KEY_ZOOM_ALLOW_ANY_APP, zoomAllowAnyApp)
        .putBoolean(ModulePreferences.KEY_ZOOM_LAUNCH_NOTICE, zoomLaunchNotice)
        .putBoolean(ModulePreferences.KEY_ZOOM_LAUNCH_HEADS_UP, zoomLaunchHeadsUp)
        .putBoolean(ModulePreferences.KEY_ZOOM_LAUNCH_CONTROL_CENTER, zoomLaunchControlCenter)
        .putBoolean(ModulePreferences.KEY_ZOOM_LAUNCH_INTER_APP, zoomLaunchInterApp)
        .putBoolean(ModulePreferences.KEY_ZOOM_LAUNCH_CLIPBOARD, zoomLaunchClipboard)
        // 「登录授权」「应用分享」两个场景由系统自行处理，模块侧不读取；残留键随写入清除。
        .remove(ModulePreferences.LEGACY_KEY_ZOOM_LAUNCH_INTER_APP_RESULT)
        .remove(ModulePreferences.LEGACY_KEY_ZOOM_LAUNCH_SHARE_RELAY)
        .putString(
            ModulePreferences.KEY_ZOOM_EXCLUDED_PACKAGES,
            zoomExcludedPackages.joinToString("\n"),
        )
        .putString(
            ModulePreferences.KEY_ZOOM_SCENE_EXCLUDED,
            ModulePreferences.encodeZoomSceneExcluded(zoomSceneExcluded),
        )
        // 迁移标记每次写入都置为 true：读入时只在标记缺失时把设备互联补进「禁用浮窗」名单，
        // 标记落下后用户手动移除的结果得以保留。
        .putBoolean(ModulePreferences.KEY_ZOOM_EXCLUDED_LINKER_MIGRATED, true)
        // 拆成两个「启用交互」开关之前的单键不再写入，写入时清除：残留值会干扰排查。
        .remove(ModulePreferences.LEGACY_KEY_ZOOM_INTERACTION_ENABLED)
        .putBoolean(ModulePreferences.KEY_ZOOM_INTERACTION_ENABLED, zoomInteractionEnabled)
        .putBoolean(ModulePreferences.KEY_AUTO_CLOSE_WINDOW, autoCloseWindow)
        .putBoolean(ModulePreferences.KEY_HIDE_ZOOM_IN_RECENTS, hideZoomInRecents)
        .putInt(ModulePreferences.KEY_ZOOM_LANDSCAPE_SIDE, zoomLandscapeSide.storedValue)
}

/** 写入灵动小窗的手势项：关闭方式、快速上滑、长按迷你窗静音与左右拖动。 */
internal fun ModuleSettingsSnapshot.writeZoomGestures(
    editor: SharedPreferences.Editor,
) {
    editor
        .putInt(
            ModulePreferences.KEY_OUTSIDE_TAP_CLOSE_MODE,
            outsideTapCloseMode.storedValue,
        )
        .putBoolean(
            ModulePreferences.KEY_HANDLE_SWIPE_UP_TO_MINI_ENABLED,
            handleSwipeUpToMiniEnabled,
        )
        .putBoolean(ModulePreferences.KEY_LONG_PRESS_MUTE, longPressMuteEnabled)
        .putBoolean(ModulePreferences.KEY_EDGE_DRAG_FULLSCREEN, edgeDragFullScreen)
}

/** 写入贴边浮标一组：贴边数量、贴边挂机、贴边白条与自动贴边；数值项先钳位再写入。 */
internal fun ModuleSettingsSnapshot.writeFloatHandle(
    editor: SharedPreferences.Editor,
) {
    editor
        .putInt(
            ModulePreferences.KEY_FLOAT_HANDLE_MAX_COUNT,
            ModulePreferences.coerceFloatHandleMaxCount(floatHandleMaxCount),
        )
        .putBoolean(ModulePreferences.KEY_FLOAT_KEEP_ALIVE, floatKeepAlive)
        .putBoolean(ModulePreferences.KEY_FLOAT_HANDLE_WHITE_BAR, floatHandleWhiteBar)
        .putInt(
            ModulePreferences.KEY_FLOAT_HANDLE_WHITE_BAR_ALPHA,
            ModulePreferences.coerceFloatHandleWhiteBarAlpha(floatHandleWhiteBarAlpha),
        )
        .putString(
            ModulePreferences.KEY_AUTO_DOCK_PACKAGES,
            ModulePreferences.encodePackages(autoDockPackages),
        )
}
