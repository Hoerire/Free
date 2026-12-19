package io.github.hoerire.free.bubble

import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.config.StatusTickerIconMode
import io.github.hoerire.free.logic.StatusScrollFilter
import android.content.Context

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
     * 滚动通知没有独立的图标样式开关。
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

    /** 滚动通知是否接管这个身份：过滤列表里的键不进滚动通知。 */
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

/**
 * 气泡的几何基准与外观读取口。
 *
 * 视觉层（气泡、展开层、内容卡）只依赖该接口，不直接读取 Settings 快照与偏好键。
 * 外观参数因此只有单一来源；hook 更换配置通道时，视觉层无需改动。
 */
internal interface BubbleVisualConfig {
    /** 横向位置（屏幕宽度百分比，0–100）。 */
    fun positionX(landscape: Boolean): Int

    /** 纵向位置（屏幕高度百分比，0–100）。 */
    fun positionY(landscape: Boolean): Int

    /** -1 左贴边，0 不贴边，1 右贴边。 */
    fun dockEdge(landscape: Boolean): Int

    /** 气泡整体缩放（60–140，100 为 92dp 原尺寸）。 */
    fun bubbleSizePercent(): Int

    /** 通知图标半径（60–150，100 为 20dp）。 */
    fun iconSizePercent(): Int

    /** 应用角标尺寸（50–180，100 为 16dp）。 */
    fun badgeSizePercent(): Int

    /** 装饰动效是否常驻（呼吸环、色散边）。关闭后只在交互时重绘。 */
    fun continuousMotion(): Boolean
}

/**
 * 展开列表的外观：直接取自当前气泡设置。
 *
 * 展开后的每个气泡与屏幕上的气泡使用同一套比例绘制：用户修改气泡大小 / 图标大小 /
 * 角标大小或动效常驻时，展开列表随之变化。
 */
internal data class BubbleStackAppearance(
    /** 气泡整体缩放（0.6–1.4）。 */
    val bubbleScale: Float,
    /** 通知图标缩放（0.6–1.5）。 */
    val iconScale: Float,
    /** 应用角标缩放（0.5–1.8）。 */
    val badgeScale: Float,
    /** 是否播放「跳动」动效（跟随「动效常驻」开关）。 */
    val animate: Boolean,
)

/** 视觉层共用的数值基准；单位一律 dp，绘制时再乘密度。 */
internal object BubbleMetrics {
    const val DEFAULT_PORTRAIT_X = 88
    const val DEFAULT_PORTRAIT_Y = 88
    const val DEFAULT_LANDSCAPE_X = 92
    const val DEFAULT_LANDSCAPE_Y = 82

    /** 尺寸比例的上下限直接取自设置定义，避免视觉层与设置页各写一套区间。 */
    const val MIN_BUBBLE_SIZE_PERCENT = ModulePreferences.MIN_BUBBLE_SIZE_PERCENT
    const val MAX_BUBBLE_SIZE_PERCENT = ModulePreferences.MAX_BUBBLE_SIZE_PERCENT

    const val MIN_ICON_SIZE_PERCENT = ModulePreferences.MIN_BUBBLE_ICON_PERCENT
    const val MAX_ICON_SIZE_PERCENT = ModulePreferences.MAX_BUBBLE_ICON_PERCENT

    const val MIN_BADGE_SIZE_PERCENT = ModulePreferences.MIN_BUBBLE_BADGE_PERCENT
    const val MAX_BADGE_SIZE_PERCENT = ModulePreferences.MAX_BUBBLE_BADGE_PERCENT

    /** 内容卡的偏好位置；实际取值仍由设置快照统一收口（见 `ModulePreferences`）。 */
    const val CONTENT_AUTO = 0
    const val CONTENT_ABOVE = 1
    const val CONTENT_BELOW = 2
}

/**
 * 气泡位置/停留状态机（纯逻辑）。
 *
 * 状态由三个正交事实组成：
 * - [edge]：0 浮动；-1 左贴边；1 右贴边。贴边时窗口左上角由
 *   [BubbleGeometry.dockWindowX] 唯一决定，窗口中心正好落在屏幕边缘，气泡露出一半。
 * - [dimmed]：是否已进入变暗留置（贴边后变暗或不可贴边时原地变暗）。
 * - [dragging]：是否正在被用户拖动。拖动期间视为浮动，不保留贴边与变暗。
 *
 * 状态转换：
 * - 展示：由持久化/运行时落点决定 Floating 或 Docked（不变量：Docked 必定 edge != 0，
 *   Dimmed 只能在没有拖动时出现）。
 * - 拖动开始：任意状态 -> Dragging（清掉贴边与变暗，拖动过程按浮动位置处理）。
 * - 拖动结束：靠近边缘且允许贴边 -> 贴边动画 -> Docked；否则 -> Floating。
 * - 到点：由 [BubbleTimeoutPolicy.steps] 决定 Dismiss / Dock / Dim：
 *   Dock 先进入 Docked，若下一步是 Dim 则在动画结束后进入 Docked+Dimmed；
 *   不可贴边且需要 Dim 时进入 Floating+Dimmed（原地变暗兜底）。
 * - 新消息/弹出：[float] 回到 Floating 并清掉变暗。
 */
internal data class BubbleDockState(
    val edge: Int = 0,
    val dimmed: Boolean = false,
    val dragging: Boolean = false,
) {
    val isDocked: Boolean get() = edge != 0

    /** 展示时按配置落点初始化：贴边优先于变暗标志。 */
    fun shown(edge: Int): BubbleDockState =
        BubbleDockState(edge = Integer.compare(edge, 0), dimmed = false, dragging = false)

    /** 方向切换等场景只改贴边方向，保留当前变暗状态。 */
    fun withEdge(edge: Int): BubbleDockState =
        copy(edge = Integer.compare(edge, 0), dragging = false)

    fun startDrag(): BubbleDockState =
        BubbleDockState(edge = 0, dimmed = false, dragging = true)

    fun stopDrag(): BubbleDockState = copy(dragging = false)

    fun float(): BubbleDockState =
        BubbleDockState(edge = 0, dimmed = false, dragging = false)

    fun dock(edge: Int): BubbleDockState =
        BubbleDockState(edge = Integer.compare(edge, 0), dimmed = false, dragging = false)

    fun dimAfterDock(edge: Int): BubbleDockState =
        BubbleDockState(edge = Integer.compare(edge, 0), dimmed = true, dragging = false)

    fun dimInPlace(): BubbleDockState =
        BubbleDockState(edge = 0, dimmed = true, dragging = false)

    fun undim(): BubbleDockState = copy(dimmed = false)
}

/**
 * 气泡是否允许吸附屏幕边缘。
 *
 * 只通知模式（窗口不接收触摸）与即时建议（临时气泡，到点按自己的时间消失）不参与贴边；
 * 普通通知允许贴边。必须在每次气泡切换通知内容时重新应用，不得沿用上一条通知的取值。
 */
internal object BubbleDockPolicy {
    fun dockingAllowed(noticeOnly: Boolean, isSuggestion: Boolean): Boolean =
        !noticeOnly && !isSuggestion
}

/**
 * 气泡落点的运行时存储。
 *
 * 拖动后的位置是**运行时状态**，不属于用户设置：写进 SystemUI 自己的偏好文件，
 * 不碰模块应用的 shared_prefs（root 往应用目录写 shared_prefs 会撞 SELinux，
 * 表现为设置不保存）。只存浮动坐标，贴边不入库，见 [dockEdge]。
 */
internal class BubblePlacementStore(context: Context) {
    private val preferences =
        context.getSharedPreferences(STORE_NAME, Context.MODE_PRIVATE)

    fun positionX(landscape: Boolean): Int =
        preferences.getInt(
            if (landscape) KEY_LANDSCAPE_X else KEY_PORTRAIT_X,
            if (landscape) BubbleMetrics.DEFAULT_LANDSCAPE_X else BubbleMetrics.DEFAULT_PORTRAIT_X,
        ).coerceIn(0, 100)

    fun positionY(landscape: Boolean): Int =
        preferences.getInt(
            if (landscape) KEY_LANDSCAPE_Y else KEY_PORTRAIT_Y,
            if (landscape) BubbleMetrics.DEFAULT_LANDSCAPE_Y else BubbleMetrics.DEFAULT_PORTRAIT_Y,
        ).coerceIn(0, 100)

    /**
     * 新气泡一律从浮动位置出现：贴边是**当前气泡**的临时状态（超时收起 / 拖到边缘），
     * 不写入偏好，也不影响下一条消息。历史存有 dock=1 的设备此处同样返回 0。
     */
    fun dockEdge(landscape: Boolean): Int = 0

    /** 只写浮动坐标；贴边状态由视图自己持有，不落盘。 */
    fun persist(landscape: Boolean, xPercent: Int, yPercent: Int) {
        runCatching {
            preferences
                .edit()
                .putInt(
                    if (landscape) KEY_LANDSCAPE_X else KEY_PORTRAIT_X,
                    xPercent.coerceIn(0, 100),
                )
                .putInt(
                    if (landscape) KEY_LANDSCAPE_Y else KEY_PORTRAIT_Y,
                    yPercent.coerceIn(0, 100),
                )
                .apply()
        }
    }

    private companion object {
        const val STORE_NAME = "free_bubble_placement"
        const val KEY_PORTRAIT_X = "portrait_x"
        const val KEY_PORTRAIT_Y = "portrait_y"
        const val KEY_LANDSCAPE_X = "landscape_x"
        const val KEY_LANDSCAPE_Y = "landscape_y"
    }
}

/**
 * 气泡通知的身份。
 *
 * 主应用与分身是**两个不同的 Android 用户**，同包名。任何「这是谁的消息」的判断都必须带
 * userId，否则点开分身会落回主应用。分身序号由调用方从 userId 派生
 *（设置页用 `cloneIndexByKey`），不放在身份里。
 *
 * 白名单键的拼装与拆解由 [BubbleKey] 负责：主应用 `pkg`，分身 `pkg#uid`。
 * 设置侧的 `ModulePreferences.decodeBubbleKeys` 只做格式校验与去重，不负责拼装规则。
 */
internal data class BubbleIdentity(
    val packageName: String,
    val userId: Int,
    /** 通知 key；只用于同一条通知的更新/移除，不参与身份比较。 */
    val notificationKey: String? = null,
) {
    val isClone: Boolean get() = userId > 0

    val whitelistKey: String
        get() = BubbleKey.key(packageName, userId)
}

/** 白名单键的唯一实现：`pkg` / `pkg#uid`。 */
internal object BubbleKey {
    fun key(packageName: String, userId: Int): String =
        if (userId > 0) "$packageName#$userId" else packageName

    fun parse(key: String): BubbleIdentity? {
        val hash = key.indexOf('#')
        if (hash < 0) {
            return key.takeIf { it.isNotEmpty() }?.let { BubbleIdentity(it, 0) }
        }
        val packageName = key.substring(0, hash)
        val userId = key.substring(hash + 1).toIntOrNull() ?: return null
        if (packageName.isEmpty() || userId <= 0) return null
        return BubbleIdentity(packageName, userId)
    }
}

/**
 * 气泡内容卡展示条件的纯逻辑。
 *
 * 「贴边浮层」（[BubbleSettings.previewEdgeOnly]）只负责气泡贴边时补弹内容卡，
 * 不能在气泡离开贴边时把内容卡收起：
 * 新气泡一律从浮动位置出现，若要求已贴边，内容卡就永远不会直接展示。
 */
internal object BubblePreviewPolicy {
    enum class SkipReason(val logCode: String) {
        OFF("BUBBLE_PREVIEW_SKIP_OFF"),
        CONSUMED("BUBBLE_PREVIEW_SKIP_CONSUMED"),
        NOTICE_ONLY("BUBBLE_PREVIEW_SKIP_NOTICE_ONLY"),
        EXISTING("BUBBLE_PREVIEW_SKIP_EXISTING"),
        STACK("BUBBLE_PREVIEW_SKIP_STACK"),
        LOCKED("BUBBLE_PREVIEW_SKIP_LOCKED"),
        EMPTY("BUBBLE_PREVIEW_SKIP_EMPTY"),
    }

    /**
     * 内容卡是否不能展示；返回 null 表示可以展示。
     *
     * 这里不接收「贴边浮层」和气泡位置参数：两者都不参与门禁。
     */
    fun skipReason(
        previewActive: Boolean,
        isCall: Boolean,
        noticeOnly: Boolean,
        previewExists: Boolean,
        stackOpen: Boolean,
        deviceLocked: Boolean,
        hasContent: Boolean,
        previewConsumed: Boolean = false,
    ): SkipReason? = when {
        // 呼叫类内容卡不受「内容卡」开关约束：来电必须留下可见入口。
        // 即时建议的闸门由调用方经 previewActiveFor() 传入：受「内容浮层」开关约束，不受气泡通知状态影响。
        !previewActive && !isCall -> SkipReason.OFF
        // 用户已经点开/交互过的气泡不再自动展示内容卡（包括被点开的气泡与队列里的其它气泡）。
        previewConsumed -> SkipReason.CONSUMED
        // 只通知：气泡本身已经不接收触摸，再挂一张可点的内容卡自相矛盾。
        // 即时建议不走这一条（见 BubbleCoordinator.noticeOnlyFor），它的内容卡仍可点。
        noticeOnly -> SkipReason.NOTICE_ONLY
        previewExists -> SkipReason.EXISTING
        stackOpen -> SkipReason.STACK
        deviceLocked -> SkipReason.LOCKED
        !hasContent -> SkipReason.EMPTY
        else -> null
    }

    /**
     * 气泡位置变化时是否需要补弹内容卡：
     * 仅当开启贴边浮层、气泡进入贴边且当前没有内容卡。
     * 离开贴边（docked=false）不返回任何动作——正在展示的内容卡继续保留。
     */
    fun shouldReplayWhenDocked(
        edgeOnly: Boolean,
        docked: Boolean,
        previewVisible: Boolean,
        previewEligible: Boolean = true,
    ): Boolean = edgeOnly && docked && !previewVisible && previewEligible

    /**
     * 用户切换设置后，已经挂在屏幕上的气泡是否应该立刻补弹内容卡。
     *
     * - 内容卡总开关由关变开：当前气泡直接补一张，不用等新通知或重新贴边。
     * - 贴边浮层由关变开且气泡已经贴边：立刻补弹；气泡仍浮动时不弹，
     *   等它之后贴边或新通知出现时按正常逻辑展示。
     * 已有内容卡时不重复弹；气泡窗口本身不存在或正在收起时不弹。
     */
    fun shouldReplayOnSettingsChange(
        previewActiveBefore: Boolean,
        previewActiveAfter: Boolean,
        edgeOnlyBefore: Boolean,
        edgeOnlyAfter: Boolean,
        bubbleVisible: Boolean,
        docked: Boolean,
        previewVisible: Boolean,
        previewEligible: Boolean = true,
    ): Boolean {
        if (!bubbleVisible || previewVisible || !previewEligible) return false
        if (previewActiveAfter && !previewActiveBefore) return true
        return edgeOnlyAfter && !edgeOnlyBefore && docked
    }

    /**
     * 用户点开/展开堆叠/点击其中一个气泡/点内容卡后：当前队列里的所有气泡都视为已交互。
     *
     * 其它气泡不会被删除，仍留在队列/堆叠里可继续手动点击；只是不再自动弹出内容卡。
     * 之后新到达的通知是新的 BubbleItem，previewEligible 仍为 true，照常获得首次内容卡。
     */
    fun consumeAfterInteraction(items: Iterable<BubbleItem>) {
        items.forEach { it.previewEligible = false }
    }

    /**
     * 队首离开后由下一条旧气泡顶替时，仅关闭该气泡的自动预览：
     * 队列中的旧通知都已获得过到达时的展示机会，不能因前一条被移除就自动展开内容卡。
     */
    fun suppressOnPromotion(item: BubbleItem?) {
        item?.previewEligible = false
    }

    /**
     * 这条通知是否由气泡内容卡承接、因而不该再触发滚动通知。
     *
     * 直接复用 [skipReason] 的运行期门禁：只有气泡通知命中（白名单 / 全屏接管）且内容卡
     * 在当前状态下确实会展示（开关开启/通话必显、未消费、非只通知、无已有卡、未展开堆叠、
     * 未锁屏、标题/正文非空）时才跳过滚动；任一条件不满足时内容卡不会出现，滚动照常进行，
     * 避免滚动和内容卡都不出现。音乐/流体云的既有滚动逻辑不受影响。
     */
    fun shouldSkipStatusScroll(
        bubbleEligible: Boolean,
        previewActive: Boolean,
        isCall: Boolean,
        noticeOnly: Boolean,
        hasContent: Boolean,
        previewExists: Boolean = false,
        stackOpen: Boolean = false,
        deviceLocked: Boolean = false,
        previewConsumed: Boolean = false,
    ): Boolean {
        if (!bubbleEligible || !hasContent) return false
        // 通话内容卡不受内容卡开关与只通知模式约束（与 skipReason 的 isCall 豁免同口径）。
        if (isCall) return true
        return skipReason(
            previewActive = previewActive,
            isCall = isCall,
            noticeOnly = noticeOnly,
            previewExists = previewExists,
            stackOpen = stackOpen,
            deviceLocked = deviceLocked,
            hasContent = hasContent,
            previewConsumed = previewConsumed,
        ) == null
    }
}

/**
 * 气泡到点后的处理步骤（纯逻辑，可在 JVM 单测里直接验证顺序）。
 *
 * - 自动消失 / 只通知模式：直接收起，不贴边、不变暗。
 * - 变暗留置：先自动贴边到最近边缘，再进入变暗留置（不可贴边时退回原地变暗）。
 * - 关闭变暗留置：按原规则贴边收起；不可贴边时直接收起。
 */
internal enum class BubbleTimeoutStep {
    Dismiss,
    Dock,
    Dim,
}

internal object BubbleTimeoutPolicy {
    fun steps(
        dismissOnTimeout: Boolean,
        noticeOnly: Boolean,
        dimOnTimeout: Boolean,
        dockingAllowed: Boolean,
    ): List<BubbleTimeoutStep> = when {
        dismissOnTimeout || noticeOnly -> listOf(BubbleTimeoutStep.Dismiss)
        dimOnTimeout && dockingAllowed ->
            listOf(BubbleTimeoutStep.Dock, BubbleTimeoutStep.Dim)
        dimOnTimeout -> listOf(BubbleTimeoutStep.Dim)
        dockingAllowed -> listOf(BubbleTimeoutStep.Dock)
        else -> listOf(BubbleTimeoutStep.Dismiss)
    }
}
