/** 气泡通知一组的读写：应用范围、外观、超时与呈现开关、免打扰、来电通知与场景提示。 */
package io.github.hoerire.free.config

import android.content.SharedPreferences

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
