/** 气泡通知一组的读写：应用范围、外观、超时与呈现开关、免打扰、来电通知与场景提示。 */
package io.github.hoerire.free.config

import android.content.SharedPreferences

/** 读入气泡通知的应用范围、外观、超时与呈现开关。 */
internal fun ModuleSettingsSnapshot.readBubble(
    preferences: SharedPreferences,
): ModuleSettingsSnapshot =
    copy(
        bubbleEnabled =
            preferences.getBoolean(
                ModulePreferences.KEY_BUBBLE_ENABLED,
                ModulePreferences.DEFAULT_BUBBLE_ENABLED,
            ),
        bubbleWhitelist = ModulePreferences.decodeBubbleKeys(
            preferences.getString(ModulePreferences.KEY_BUBBLE_WHITELIST, null),
        ),
        bubbleCloneWhitelist = ModulePreferences.decodeBubbleKeys(
            preferences.getString(ModulePreferences.KEY_BUBBLE_CLONE_WHITELIST, null),
        ),
        bubbleSizePercent = ModulePreferences.coerceBubbleSizePercent(
            preferences.getInt(
                ModulePreferences.KEY_BUBBLE_SIZE_PERCENT,
                ModulePreferences.DEFAULT_BUBBLE_SIZE_PERCENT,
            ),
        ),
        bubbleIconPercent = ModulePreferences.coerceBubbleIconPercent(
            preferences.getInt(
                ModulePreferences.KEY_BUBBLE_ICON_PERCENT,
                ModulePreferences.DEFAULT_BUBBLE_ICON_PERCENT,
            ),
        ),
        bubbleBadgePercent = ModulePreferences.coerceBubbleBadgePercent(
            preferences.getInt(
                ModulePreferences.KEY_BUBBLE_BADGE_PERCENT,
                ModulePreferences.DEFAULT_BUBBLE_BADGE_PERCENT,
            ),
        ),
        bubbleTimeoutSeconds = ModulePreferences.coerceBubbleTimeoutSeconds(
            preferences.getInt(
                ModulePreferences.KEY_BUBBLE_TIMEOUT_SECONDS,
                ModulePreferences.DEFAULT_BUBBLE_TIMEOUT_SECONDS,
            ),
        ),
        bubbleDimOnTimeout = preferences.getBoolean(
            ModulePreferences.KEY_BUBBLE_DIM_ON_TIMEOUT,
            ModulePreferences.DEFAULT_BUBBLE_DIM_ON_TIMEOUT,
        ),
        bubblePreviewEnabled = preferences.getBoolean(
            ModulePreferences.KEY_BUBBLE_PREVIEW_ENABLED,
            ModulePreferences.DEFAULT_BUBBLE_PREVIEW_ENABLED,
        ),
        // 气泡通知是否生效只看「接管横幅」；尚未写合并标记的旧数据仍与「启用气泡」的值相与。
        bubblePreviewSuppressBanner =
            preferences.getBoolean(
                ModulePreferences.KEY_BUBBLE_PREVIEW_SUPPRESS_BANNER,
                ModulePreferences.DEFAULT_BUBBLE_PREVIEW_SUPPRESS_BANNER,
            ) &&
                (
                    preferences.getBoolean(ModulePreferences.KEY_BUBBLE_SWITCH_MERGED, false) ||
                        preferences.getBoolean(
                            ModulePreferences.KEY_BUBBLE_ENABLED,
                            ModulePreferences.DEFAULT_BUBBLE_ENABLED,
                        )
                ),
        bubblePreviewEdgeOnly = preferences.getBoolean(
            ModulePreferences.KEY_BUBBLE_PREVIEW_EDGE_ONLY,
            ModulePreferences.DEFAULT_BUBBLE_PREVIEW_EDGE_ONLY,
        ),
        bubblePreviewAlpha = ModulePreferences.coerceBubblePreviewAlpha(
            preferences.getInt(
                ModulePreferences.KEY_BUBBLE_PREVIEW_ALPHA,
                ModulePreferences.DEFAULT_BUBBLE_PREVIEW_ALPHA,
            ),
        ),
        bubbleMotionContinuous = preferences.getBoolean(
            ModulePreferences.KEY_BUBBLE_MOTION_CONTINUOUS,
            ModulePreferences.DEFAULT_BUBBLE_MOTION_CONTINUOUS,
        ),
        bubbleAutoDismiss = preferences.getBoolean(
            ModulePreferences.KEY_BUBBLE_AUTO_DISMISS,
            ModulePreferences.DEFAULT_BUBBLE_AUTO_DISMISS,
        ),
        bubbleDismissOnTimeout = preferences.getBoolean(
            ModulePreferences.KEY_BUBBLE_DISMISS_ON_TIMEOUT,
            ModulePreferences.DEFAULT_BUBBLE_DISMISS_ON_TIMEOUT,
        ),
        bubbleNoticeOnly = preferences.getBoolean(
            ModulePreferences.KEY_BUBBLE_NOTICE_ONLY,
            ModulePreferences.DEFAULT_BUBBLE_NOTICE_ONLY,
        ),
    )

/** 读入气泡通知的免打扰三项、来电通知与场景提示的开关。 */
internal fun ModuleSettingsSnapshot.readBubbleSkipAndSuggestions(
    preferences: SharedPreferences,
): ModuleSettingsSnapshot =
    copy(
        bubbleSkipForeground = preferences.getBoolean(
            ModulePreferences.KEY_BUBBLE_SKIP_FOREGROUND,
            ModulePreferences.DEFAULT_BUBBLE_SKIP_FOREGROUND,
        ),
        bubbleSkipGame = preferences.getBoolean(
            ModulePreferences.KEY_BUBBLE_SKIP_GAME,
            ModulePreferences.DEFAULT_BUBBLE_SKIP_GAME,
        ),
        bubbleSkipLocked = preferences.getBoolean(
            ModulePreferences.KEY_BUBBLE_SKIP_LOCKED,
            ModulePreferences.DEFAULT_BUBBLE_SKIP_LOCKED,
        ),
        takeoverFullscreen = preferences.getBoolean(
            ModulePreferences.KEY_TAKEOVER_FULLSCREEN,
            ModulePreferences.DEFAULT_TAKEOVER_FULLSCREEN,
        ),
        suggestionsEnabled = preferences.getBoolean(
            ModulePreferences.KEY_SUGGESTIONS_ENABLED,
            ModulePreferences.DEFAULT_SUGGESTIONS_ENABLED,
        ),
        suggestionFlashlight = preferences.getBoolean(
            ModulePreferences.KEY_SUGGESTION_FLASHLIGHT,
            ModulePreferences.DEFAULT_SUGGESTION_FLASHLIGHT,
        ),
        suggestionMusic = preferences.getBoolean(
            ModulePreferences.KEY_SUGGESTION_MUSIC,
            ModulePreferences.DEFAULT_SUGGESTION_MUSIC,
        ),
        suggestionAppInstall = preferences.getBoolean(
            ModulePreferences.KEY_SUGGESTION_APP_INSTALL,
            ModulePreferences.DEFAULT_SUGGESTION_APP_INSTALL,
        ),
        suggestionClipboard = preferences.getBoolean(
            ModulePreferences.KEY_SUGGESTION_CLIPBOARD,
            ModulePreferences.DEFAULT_SUGGESTION_CLIPBOARD,
        ),
        suggestionKeepAwake = preferences.getBoolean(
            ModulePreferences.KEY_SUGGESTION_KEEP_AWAKE,
            ModulePreferences.DEFAULT_SUGGESTION_KEEP_AWAKE,
        ),
        suggestionFileSave = preferences.getBoolean(
            ModulePreferences.KEY_SUGGESTION_FILE_SAVE,
            ModulePreferences.DEFAULT_SUGGESTION_FILE_SAVE,
        ),
    )

/** 写入气泡通知的应用范围、外观、超时与呈现开关。 */
internal fun ModuleSettingsSnapshot.writeBubble(
    editor: SharedPreferences.Editor,
) {
    editor
        // 气泡通知是否生效只看「接管横幅」；「启用气泡」键按原值保留以兼容旧数据，
        // 合并标记每次写入都置为 true，首次写入即完成迁移。
        .putBoolean(ModulePreferences.KEY_BUBBLE_ENABLED, bubbleEnabled)
        .putBoolean(ModulePreferences.KEY_BUBBLE_SWITCH_MERGED, true)
        .putString(
            ModulePreferences.KEY_BUBBLE_WHITELIST,
            ModulePreferences.encodeBubbleKeys(bubbleWhitelist),
        )
        .putString(
            ModulePreferences.KEY_BUBBLE_CLONE_WHITELIST,
            ModulePreferences.encodeBubbleKeys(bubbleCloneWhitelist),
        )
        .putInt(
            ModulePreferences.KEY_BUBBLE_SIZE_PERCENT,
            ModulePreferences.coerceBubbleSizePercent(bubbleSizePercent),
        )
        .putInt(
            ModulePreferences.KEY_BUBBLE_ICON_PERCENT,
            ModulePreferences.coerceBubbleIconPercent(bubbleIconPercent),
        )
        .putInt(
            ModulePreferences.KEY_BUBBLE_BADGE_PERCENT,
            ModulePreferences.coerceBubbleBadgePercent(bubbleBadgePercent),
        )
        .putInt(
            ModulePreferences.KEY_BUBBLE_TIMEOUT_SECONDS,
            ModulePreferences.coerceBubbleTimeoutSeconds(bubbleTimeoutSeconds),
        )
        .putBoolean(ModulePreferences.KEY_BUBBLE_DIM_ON_TIMEOUT, bubbleDimOnTimeout)
        .remove(ModulePreferences.LEGACY_KEY_BUBBLE_DIM_ON_TIMEOUT)
        .putBoolean(ModulePreferences.KEY_BUBBLE_PREVIEW_ENABLED, bubblePreviewEnabled)
        .putBoolean(
            ModulePreferences.KEY_BUBBLE_PREVIEW_SUPPRESS_BANNER,
            bubblePreviewSuppressBanner,
        )
        .putBoolean(ModulePreferences.KEY_BUBBLE_PREVIEW_EDGE_ONLY, bubblePreviewEdgeOnly)
        .putInt(
            ModulePreferences.KEY_BUBBLE_PREVIEW_ALPHA,
            ModulePreferences.coerceBubblePreviewAlpha(bubblePreviewAlpha),
        )
        .putBoolean(ModulePreferences.KEY_BUBBLE_MOTION_CONTINUOUS, bubbleMotionContinuous)
        .putBoolean(ModulePreferences.KEY_BUBBLE_AUTO_DISMISS, bubbleAutoDismiss)
        .putBoolean(
            ModulePreferences.KEY_BUBBLE_DISMISS_ON_TIMEOUT,
            bubbleDismissOnTimeout,
        )
        .putBoolean(ModulePreferences.KEY_BUBBLE_NOTICE_ONLY, bubbleNoticeOnly)
}

/** 写入气泡通知的免打扰三项、来电通知与场景提示的开关。 */
internal fun ModuleSettingsSnapshot.writeBubbleSkipAndSuggestions(
    editor: SharedPreferences.Editor,
) {
    editor
        .putBoolean(ModulePreferences.KEY_SUGGESTIONS_ENABLED, suggestionsEnabled)
        .putBoolean(ModulePreferences.KEY_SUGGESTION_FLASHLIGHT, suggestionFlashlight)
        .putBoolean(ModulePreferences.KEY_SUGGESTION_MUSIC, suggestionMusic)
        .putBoolean(ModulePreferences.KEY_SUGGESTION_APP_INSTALL, suggestionAppInstall)
        .putBoolean(ModulePreferences.KEY_SUGGESTION_CLIPBOARD, suggestionClipboard)
        .putBoolean(ModulePreferences.KEY_SUGGESTION_KEEP_AWAKE, suggestionKeepAwake)
        .putBoolean(ModulePreferences.KEY_SUGGESTION_FILE_SAVE, suggestionFileSave)
        .putBoolean(ModulePreferences.KEY_BUBBLE_SKIP_FOREGROUND, bubbleSkipForeground)
        .putBoolean(ModulePreferences.KEY_BUBBLE_SKIP_GAME, bubbleSkipGame)
        .putBoolean(ModulePreferences.KEY_BUBBLE_SKIP_LOCKED, bubbleSkipLocked)
        .putBoolean(ModulePreferences.KEY_TAKEOVER_FULLSCREEN, takeoverFullscreen)
}
