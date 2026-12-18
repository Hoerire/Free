package io.github.hoerire.free.bubble

import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.config.StatusTickerIconMode
import io.github.hoerire.free.logic.StatusScrollFilter

/**
 * 气泡的只读配置：从整份设置快照切出来。
 *
 * 视觉层不直接接触偏好键与快照；协调器只读这里的派生值。
 * 更换设置通道时，唯一需要修改之处是 [from]。
 */
internal data class BubbleSettings(
    val active: Boolean,
    val whitelist: Set<String>,
    val cloneWhitelist: Set<String>,
    val sizePercent: Int,
    val iconPercent: Int,
    val badgePercent: Int,
    val timeoutSeconds: Int,
    val dimOnTimeout: Boolean,
    val previewEnabled: Boolean,
    val previewSuppressBanner: Boolean,
    val previewEdgeOnly: Boolean,
    val previewAlpha: Int,
    val autoDismiss: Boolean,
    /** 到点直接消失（既不贴边收起也不原地变暗）。 */
    val dismissOnTimeout: Boolean = ModulePreferences.DEFAULT_BUBBLE_DISMISS_ON_TIMEOUT,
    /**
     * 只通知：气泡从出现起就不接收触摸。
     *
     * 生效时到点一律按 [dismissOnTimeout] 处理（见 BubbleCoordinator.timeoutFor）——
     * 无法关闭、无法拖动的贴边气泡会永久残留。
     */
    val noticeOnly: Boolean = ModulePreferences.DEFAULT_BUBBLE_NOTICE_ONLY,
    val continuousMotion: Boolean,
    /** 内容卡宽度：auto 时按内容自适应。 */
    val previewAutoWidth: Boolean = true,
    val previewWidthDp: Int = 280,
    val previewOverlayAlpha: Int = 18,
    val previewPosition: Int = BubbleMetrics.CONTENT_AUTO,
    /** 原始开关；是否生效看 [statusScrollActive]（模块总开关）。 */
    val statusScrollEnabled: Boolean = ModulePreferences.DEFAULT_STATUS_SCROLL_ENABLED,
    val statusScrollActive: Boolean = false,
    val statusScrollRounds: Int = ModulePreferences.DEFAULT_STATUS_SCROLL_ROUNDS,
    /** 滚动速度（像素/秒），恒定，不随文本长度变化。 */
    val statusScrollSpeed: Int = ModulePreferences.DEFAULT_STATUS_SCROLL_SPEED,
    /** 滚动通知的过滤列表：键与气泡白名单同一套（主应用 `包名`、分身 `包名#userId`）。 */
    val statusScrollExcluded: Set<String> = emptySet(),
    /**
     * 滚动通知左侧图标：直接跟随「系统相关 → 状态图标 → 通知图标」。
     *
     * 滚动通知自己不再有独立的图标样式开关（那一项连同设置项一起移除）。
     */
    val notificationIconStyle: StatusTickerIconMode =
        ModulePreferences.DEFAULT_NOTIFICATION_ICON_STYLE,
    /** 状态栏短消息停留时长（秒）：只对不滚动的短通知生效。 */
    val statusTickerDwellSeconds: Int = ModulePreferences.DEFAULT_STATUS_TICKER_DWELL_SECONDS,
    /** 免打扰：三种场景各自独立，见 [BubbleEnvironmentGate]。 */
    val skipForeground: Boolean = ModulePreferences.DEFAULT_BUBBLE_SKIP_FOREGROUND,
    val skipGame: Boolean = ModulePreferences.DEFAULT_BUBBLE_SKIP_GAME,
    val skipLocked: Boolean = ModulePreferences.DEFAULT_BUBBLE_SKIP_LOCKED,
    /** 接管全屏：解锁时全屏通知改用气泡呈现，**不受 [whitelist] 约束**。 */
    val takeoverFullscreen: Boolean = ModulePreferences.DEFAULT_TAKEOVER_FULLSCREEN,
    val suggestionsActive: Boolean = false,
    val suggestionFlashlight: Boolean = true,
    val suggestionMusic: Boolean = true,
    val suggestionAppInstall: Boolean = true,
    val suggestionClipboard: Boolean = false,
    val suggestionKeepAwake: Boolean = false,
    val suggestionFileSave: Boolean = false,

) {
    val previewActive: Boolean get() = active && previewEnabled

    /**
     * 某一类气泡的内容卡闸门。
     *
     * 即时建议属独立功能，不受气泡通知状态约束；但其内容卡仍受「内容浮层」开关控制。
     */
    fun previewActiveFor(isSuggestion: Boolean): Boolean =
        if (isSuggestion) previewEnabled else previewActive

    /** 某类即时建议是否开启；type 取自 [ImmediateSuggestionController.TYPE_FLASHLIGHT] 等常量。 */
    fun isSuggestionEnabled(type: String): Boolean {
        if (!suggestionsActive) return false
        return when (type) {
            ImmediateSuggestionController.TYPE_FLASHLIGHT -> suggestionFlashlight
            ImmediateSuggestionController.TYPE_MUSIC -> suggestionMusic
            ImmediateSuggestionController.TYPE_APP_INSTALL -> suggestionAppInstall
            ImmediateSuggestionController.TYPE_CLIPBOARD -> suggestionClipboard
            ImmediateSuggestionController.TYPE_KEEP_AWAKE -> suggestionKeepAwake
            ImmediateSuggestionController.TYPE_FILE_SAVE -> suggestionFileSave
            else -> false
        }
    }

    fun accepts(identity: BubbleIdentity): Boolean =
        accepts(identity.packageName, identity.userId)

    fun accepts(packageName: String, userId: Int): Boolean =
        active && inScope(packageName, userId)

    /**
     * 「应用范围」判定：只看名单，不看气泡总闸。
     *
     * 这份名单只决定「哪些应用的通知以气泡呈现」，即时建议不受它约束——
     * 建议不是某个应用的通知，来源常是系统本身，按名单过滤会误伤。
     * 因此 [inScope] 只被 [accepts] 使用。
     */
    fun inScope(packageName: String, userId: Int): Boolean {
        val key = BubbleKey.key(packageName, userId)
        return if (userId > 0) cloneWhitelist.contains(key) else whitelist.contains(packageName)
    }

    /** 滚动通知是否接管这个身份：过滤列表里的键不进状态栏滚动。 */
    fun statusScrollAccepts(identity: BubbleIdentity): Boolean =
        StatusScrollFilter.accepts(statusScrollExcluded, identity.whitelistKey)

    companion object {
        val INACTIVE =
            BubbleSettings(
                active = false,
                whitelist = emptySet(),
                cloneWhitelist = emptySet(),
                sizePercent = ModulePreferences.DEFAULT_BUBBLE_SIZE_PERCENT,
                iconPercent = ModulePreferences.DEFAULT_BUBBLE_ICON_PERCENT,
                badgePercent = ModulePreferences.DEFAULT_BUBBLE_BADGE_PERCENT,
                timeoutSeconds = ModulePreferences.DEFAULT_BUBBLE_TIMEOUT_SECONDS,
                dimOnTimeout = ModulePreferences.DEFAULT_BUBBLE_DIM_ON_TIMEOUT,
                previewEnabled = ModulePreferences.DEFAULT_BUBBLE_PREVIEW_ENABLED,
                previewSuppressBanner = ModulePreferences.DEFAULT_BUBBLE_PREVIEW_SUPPRESS_BANNER,
                previewEdgeOnly = ModulePreferences.DEFAULT_BUBBLE_PREVIEW_EDGE_ONLY,
                previewAlpha = ModulePreferences.DEFAULT_BUBBLE_PREVIEW_ALPHA,
                autoDismiss = ModulePreferences.DEFAULT_BUBBLE_AUTO_DISMISS,
                dismissOnTimeout = ModulePreferences.DEFAULT_BUBBLE_DISMISS_ON_TIMEOUT,
                noticeOnly = ModulePreferences.DEFAULT_BUBBLE_NOTICE_ONLY,
                continuousMotion = ModulePreferences.DEFAULT_BUBBLE_MOTION_CONTINUOUS,
                statusScrollEnabled = ModulePreferences.DEFAULT_STATUS_SCROLL_ENABLED,
                statusScrollActive = false,
                statusScrollRounds = ModulePreferences.DEFAULT_STATUS_SCROLL_ROUNDS,
                statusScrollSpeed = ModulePreferences.DEFAULT_STATUS_SCROLL_SPEED,
                statusScrollExcluded = emptySet(),
                notificationIconStyle = ModulePreferences.DEFAULT_NOTIFICATION_ICON_STYLE,
                statusTickerDwellSeconds = ModulePreferences.DEFAULT_STATUS_TICKER_DWELL_SECONDS,
                suggestionsActive = false,
            )

        fun from(snapshot: ModuleSettingsSnapshot): BubbleSettings =
            BubbleSettings(
                active = snapshot.bubbleActive,
                whitelist = snapshot.bubbleWhitelist.toSet(),
                cloneWhitelist = snapshot.bubbleCloneWhitelist.toSet(),
                sizePercent = ModulePreferences.coerceBubbleSizePercent(snapshot.bubbleSizePercent),
                iconPercent = ModulePreferences.coerceBubbleIconPercent(snapshot.bubbleIconPercent),
                badgePercent = ModulePreferences.coerceBubbleBadgePercent(snapshot.bubbleBadgePercent),
                timeoutSeconds =
                    ModulePreferences.coerceBubbleTimeoutSeconds(snapshot.bubbleTimeoutSeconds),
                dimOnTimeout = snapshot.bubbleDimOnTimeout,
                previewEnabled = snapshot.bubblePreviewEnabled,
                previewSuppressBanner = snapshot.bubblePreviewSuppressBanner,
                previewEdgeOnly = snapshot.bubblePreviewEdgeOnly,
                previewAlpha = ModulePreferences.coerceBubblePreviewAlpha(snapshot.bubblePreviewAlpha),
                autoDismiss = snapshot.bubbleAutoDismiss,
                dismissOnTimeout = snapshot.bubbleDismissOnTimeout,
                noticeOnly = snapshot.bubbleNoticeOnly,
                continuousMotion = snapshot.bubbleMotionContinuous,
                statusScrollEnabled = snapshot.statusScrollEnabled,
                statusScrollActive = snapshot.statusScrollActive,
                statusScrollRounds =
                    ModulePreferences.coerceStatusScrollRounds(snapshot.statusScrollRounds),
                statusScrollSpeed =
                    ModulePreferences.coerceStatusScrollSpeed(snapshot.statusScrollSpeed),
                statusScrollExcluded = snapshot.statusScrollExcluded.toSet(),
                notificationIconStyle = snapshot.notificationIconStyleEffective,
                statusTickerDwellSeconds =
                    ModulePreferences.coerceStatusTickerDwellSeconds(snapshot.statusTickerDwellSeconds),
                skipForeground = snapshot.bubbleSkipForeground,
                skipGame = snapshot.bubbleSkipGame,
                skipLocked = snapshot.bubbleSkipLocked,
                // 取有效值：模块总开关关闭时应与 FullScreenNotificationHook 的判断一致，
    // 否则会出现「全屏页不再拦截、气泡却仍在」的不一致。
    takeoverFullscreen = snapshot.takeoverFullscreenActive,
                suggestionsActive = snapshot.suggestionsActive,
                suggestionFlashlight = snapshot.suggestionFlashlight,
                suggestionMusic = snapshot.suggestionMusic,
                suggestionAppInstall = snapshot.suggestionAppInstall,
                suggestionClipboard = snapshot.suggestionClipboard,
                suggestionKeepAwake = snapshot.suggestionKeepAwake,
                suggestionFileSave = snapshot.suggestionFileSave,
        
            )
    }
}

/**
 * 视觉层的外观读取口：把「配置」和「运行时位置」拼成 [BubbleVisualConfig]。
 *
 * 位置不属于用户设置（拖动只改变这一次的落点），因此由 [BubblePlacementStore] 提供；
 * 其余参数来自 [BubbleSettings]。
 */
internal class BubbleAppearance(
    private val settings: BubbleSettings,
    private val placement: BubblePlacementStore,
) : BubbleVisualConfig {
    override fun positionX(landscape: Boolean): Int = placement.positionX(landscape)

    override fun positionY(landscape: Boolean): Int = placement.positionY(landscape)

    override fun dockEdge(landscape: Boolean): Int = placement.dockEdge(landscape)

    override fun bubbleSizePercent(): Int = settings.sizePercent

    override fun iconSizePercent(): Int = settings.iconPercent

    override fun badgeSizePercent(): Int = settings.badgePercent

    override fun continuousMotion(): Boolean = settings.continuousMotion
}
