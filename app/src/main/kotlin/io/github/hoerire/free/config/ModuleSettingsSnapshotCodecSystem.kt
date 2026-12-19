/** 「系统相关」一组的读写：横条沉浸、网速刷新、通知图标与息屏通知、锁定标识、隐藏状态、隐藏图标、滚动通知、内容拖拽。 */
package io.github.hoerire.free.config

import android.content.SharedPreferences

/** 写入「系统相关」一组：横条沉浸、网速刷新、通知图标与息屏通知、锁定标识、隐藏状态、隐藏图标、滚动通知、内容拖拽。 */
internal fun ModuleSettingsSnapshot.writeSystemEnhance(
    editor: SharedPreferences.Editor,
) {
    editor
        .putBoolean(
            ModulePreferences.KEY_EXTERNAL_HANDLE_ENABLED,
            externalHandleEnabled,
        )
        .putBoolean(
            ModulePreferences.KEY_NET_SPEED_REFRESH,
            netSpeedRefresh,
        )
        .putInt(
            ModulePreferences.KEY_NOTIFICATION_ICON_STYLE,
            notificationIconStyle.storedValue,
        )
        .putInt(
            ModulePreferences.KEY_AOD_ICON_STYLE,
            aodIconStyle.storedValue,
        )
        .putBoolean(
            ModulePreferences.KEY_HIDE_LOCK_ICON,
            hideLockIcon,
        )
        .putBoolean(
            ModulePreferences.KEY_HIDE_KEYGUARD_STATUSBAR,
            hideKeyguardStatusBar,
        )
        .putString(
            ModulePreferences.KEY_HIDDEN_STATUS_ICONS,
            ModulePreferences.encodeStatusIcons(hiddenStatusIcons),
        )
        .putBoolean(ModulePreferences.KEY_STATUS_SCROLL_ENABLED, statusScrollEnabled)
        .putInt(
            ModulePreferences.KEY_STATUS_SCROLL_ROUNDS,
            ModulePreferences.coerceStatusScrollRounds(statusScrollRounds),
        )
        .putInt(
            ModulePreferences.KEY_STATUS_SCROLL_SPEED,
            ModulePreferences.coerceStatusScrollSpeed(statusScrollSpeed),
        )
        .putString(
            ModulePreferences.KEY_STATUS_SCROLL_EXCLUDED,
            ModulePreferences.encodeBubbleKeys(statusScrollExcluded),
        )
        .putInt(
            ModulePreferences.KEY_STATUS_TICKER_DWELL_SECONDS,
            ModulePreferences.coerceStatusTickerDwellSeconds(statusTickerDwellSeconds),
        )
        .putString(
            ModulePreferences.KEY_DRAG_UNLOCK_PACKAGES,
            ModulePreferences.encodePackages(dragUnlockPackages),
        )
        // 内容拖拽只按名单开关：全局总开关的旧键不再写入，写入时清除。
        .remove(ModulePreferences.KEY_DRAG_UNLOCK)
}
