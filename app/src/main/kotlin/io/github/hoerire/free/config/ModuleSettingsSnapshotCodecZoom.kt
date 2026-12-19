/** 灵动小窗与贴边浮标两组的读写：启动场景与排除名单、手势项、贴边数量、贴边挂机、贴边白条与自动贴边。 */
package io.github.hoerire.free.config

import android.content.SharedPreferences

/**
 * 读入灵动小窗的启动场景、排除名单、数量上限与各项开关。
 *
 * 场景开关的旧数据迁移只在读取时进行，不写回：
 * 1. 拆成两个「启用交互」开关之前的单键存过且为关，说明升级前小窗能力已被整体关闭，
 *    所有场景一律按关读取；该键在下一次写入时清除，此后不再参与读取。
 * 2. 「复制链接」是从「应用跳转」拆出的场景：「复制链接」没存过时继承「应用跳转」的值，
 *    否则升级后原本能以小窗打开的场景会变回全屏。
 */
internal fun ModuleSettingsSnapshot.readZoom(
    preferences: SharedPreferences,
): ModuleSettingsSnapshot {
    val legacyMaster =
        runCatching {
            if (!preferences.contains(ModulePreferences.LEGACY_KEY_ZOOM_INTERACTION_ENABLED)) {
                true
            } else {
                preferences.getBoolean(
                    ModulePreferences.LEGACY_KEY_ZOOM_INTERACTION_ENABLED,
                    true,
                )
            }
        }.getOrDefault(true)
    val legacyInterApp =
        preferences.getBoolean(ModulePreferences.KEY_ZOOM_LAUNCH_INTER_APP, false)
    fun scene(key: String): Boolean = legacyMaster && preferences.getBoolean(key, false)
    // 没存过的「复制链接」继承「应用跳转」的值；存过则以存值为准。
    fun sceneInherit(key: String): Boolean =
        legacyMaster && preferences.getBoolean(key, legacyInterApp)
    return copy(
        zoomLaunchNotice = scene(ModulePreferences.KEY_ZOOM_LAUNCH_NOTICE),
        zoomLaunchHeadsUp = scene(ModulePreferences.KEY_ZOOM_LAUNCH_HEADS_UP),
        zoomLaunchControlCenter = scene(ModulePreferences.KEY_ZOOM_LAUNCH_CONTROL_CENTER),
        zoomLaunchInterApp = scene(ModulePreferences.KEY_ZOOM_LAUNCH_INTER_APP),
        zoomLaunchClipboard = sceneInherit(ModulePreferences.KEY_ZOOM_LAUNCH_CLIPBOARD),
        zoomExcludedPackages =
            ModulePreferences.decodePackages(
                preferences.getString(ModulePreferences.KEY_ZOOM_EXCLUDED_PACKAGES, null),
            ).let { stored ->
                // 设备互联默认在「禁用浮窗」名单内：迁移标记未写入时补进名单；
                // 写入会落下标记，用户手动移除后不再被自动补回。
                val migrated =
                    preferences.getBoolean(
                        ModulePreferences.KEY_ZOOM_EXCLUDED_LINKER_MIGRATED,
                        false,
                    )
                if (!migrated && ModulePreferences.DEVICE_LINK_PACKAGE !in stored) {
                    stored + ModulePreferences.DEVICE_LINK_PACKAGE
                } else {
                    stored
                }
            },
        zoomSceneExcluded =
            ModulePreferences.decodeZoomSceneExcluded(
                preferences.getString(ModulePreferences.KEY_ZOOM_SCENE_EXCLUDED, null),
            ),
        zoomMaxWindowCount =
            ModulePreferences.coerceZoomMaxWindowCount(
                preferences.getInt(
                    ModulePreferences.KEY_ZOOM_MAX_WINDOW_COUNT,
                    ModulePreferences.DEFAULT_ZOOM_MAX_WINDOW_COUNT,
                ),
            ),
        zoomAllowAnyApp = preferences.getBoolean(
            ModulePreferences.KEY_ZOOM_ALLOW_ANY_APP,
            ModulePreferences.DEFAULT_ZOOM_ALLOW_ANY_APP,
        ),
        autoCloseWindow = preferences.getBoolean(
            ModulePreferences.KEY_AUTO_CLOSE_WINDOW,
            ModulePreferences.DEFAULT_AUTO_CLOSE_WINDOW,
        ),
        hideZoomInRecents = preferences.getBoolean(
            ModulePreferences.KEY_HIDE_ZOOM_IN_RECENTS,
            ModulePreferences.DEFAULT_HIDE_ZOOM_IN_RECENTS,
        ),
        zoomLandscapeSide =
            LandscapeZoomSide.fromStoredValue(
                preferences.getInt(
                    ModulePreferences.KEY_ZOOM_LANDSCAPE_SIDE,
                    LandscapeZoomSide.FollowSystem.storedValue,
                ),
            ),
        zoomInteractionEnabled = preferences.getBoolean(
            ModulePreferences.KEY_ZOOM_INTERACTION_ENABLED,
            ModulePreferences.DEFAULT_ZOOM_INTERACTION_ENABLED,
        ),
    )
}

/** 读入灵动小窗的手势项：关闭方式、快速上滑、长按迷你窗静音与左右拖动。 */
internal fun ModuleSettingsSnapshot.readZoomGestures(
    preferences: SharedPreferences,
): ModuleSettingsSnapshot {
    val outsideTapCloseMode =
        OutsideTapCloseMode.fromStoredValue(
            preferences.readInt(
                ModulePreferences.KEY_OUTSIDE_TAP_CLOSE_MODE,
                ModulePreferences.DEFAULT_OUTSIDE_TAP_CLOSE_MODE.storedValue,
            ),
        )
    val handleSwipeUpToMiniEnabled =
        preferences.readBool(
            ModulePreferences.KEY_HANDLE_SWIPE_UP_TO_MINI_ENABLED,
            ModulePreferences.DEFAULT_HANDLE_SWIPE_UP_TO_MINI_ENABLED,
        )
    return copy(
        outsideTapCloseMode = outsideTapCloseMode,
        handleSwipeUpToMiniEnabled = handleSwipeUpToMiniEnabled,
        longPressMuteEnabled = preferences.getBoolean(
            ModulePreferences.KEY_LONG_PRESS_MUTE,
            ModulePreferences.DEFAULT_LONG_PRESS_MUTE,
        ),
        edgeDragFullScreen = preferences.getBoolean(
            ModulePreferences.KEY_EDGE_DRAG_FULLSCREEN,
            ModulePreferences.DEFAULT_EDGE_DRAG_FULLSCREEN,
        ),
    )
}

/** 读入贴边浮标一组：贴边数量、贴边挂机、贴边白条与自动贴边；数值项在读取时钳位。 */
internal fun ModuleSettingsSnapshot.readFloatHandle(
    preferences: SharedPreferences,
): ModuleSettingsSnapshot =
    copy(
        floatHandleMaxCount =
            ModulePreferences.coerceFloatHandleMaxCount(
                preferences.getInt(
                    ModulePreferences.KEY_FLOAT_HANDLE_MAX_COUNT,
                    ModulePreferences.DEFAULT_FLOAT_HANDLE_MAX_COUNT,
                ),
            ),
        floatKeepAlive = preferences.getBoolean(
            ModulePreferences.KEY_FLOAT_KEEP_ALIVE,
            ModulePreferences.DEFAULT_FLOAT_KEEP_ALIVE,
        ),
        floatHandleWhiteBar = preferences.getBoolean(
            ModulePreferences.KEY_FLOAT_HANDLE_WHITE_BAR,
            ModulePreferences.DEFAULT_FLOAT_HANDLE_WHITE_BAR,
        ),
        floatHandleWhiteBarAlpha =
            ModulePreferences.coerceFloatHandleWhiteBarAlpha(
                preferences.getInt(
                    ModulePreferences.KEY_FLOAT_HANDLE_WHITE_BAR_ALPHA,
                    ModulePreferences.DEFAULT_FLOAT_HANDLE_WHITE_BAR_ALPHA,
                ),
            ),
        autoDockPackages = ModulePreferences.decodePackages(
            preferences.getString(ModulePreferences.KEY_AUTO_DOCK_PACKAGES, null),
        ),
    )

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
