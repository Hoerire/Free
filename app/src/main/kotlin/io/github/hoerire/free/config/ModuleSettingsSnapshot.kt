package io.github.hoerire.free.config

import android.content.SharedPreferences

internal data class ModuleSettingsSnapshot(
    val enabled: Boolean = ModulePreferences.DEFAULT_ENABLED,
    val leftCornerEnabled: Boolean = ModulePreferences.DEFAULT_CORNER_ENABLED,
    val rightCornerEnabled: Boolean = ModulePreferences.DEFAULT_CORNER_ENABLED,
    val cornerTriggerRangeDp: Int = ModulePreferences.DEFAULT_CORNER_TRIGGER_RANGE_DP,
    val radialHitRangeDp: Int = ModulePreferences.DEFAULT_RADIAL_HIT_RANGE_DP,
    /** 菜单图标基准直径（dp）：应用图标、「更多」圆盘与面板图标都按它缩放。 */
    val radialIconSizeDp: Int = ModulePreferences.DEFAULT_RADIAL_ICON_SIZE_DP,

    /** 菜单展开/收回的动画时长（毫秒）；同时驱动背景压暗与模糊的渐变量。 */
    val radialExpandDurationMs: Int = ModulePreferences.DEFAULT_RADIAL_EXPAND_DURATION_MS,
    val radialRetractDurationMs: Int = ModulePreferences.DEFAULT_RADIAL_RETRACT_DURATION_MS,
    val pinsSaved: Boolean = false,
    val pinnedTargets: List<PinnedTarget> = emptyList(),
    /**
     * 第二组菜单固定项：与 [pinnedTargets] 完全独立，同一项不得同时出现在两组。
     *
     * 默认空：升级上来的用户左右两侧仍按 [pinnedTargets] 显示，行为不变。
     */
    val alternatePinnedTargets: List<PinnedTarget> = emptyList(),
    /**
     * 第二组的生效位置：[RadialGroupSide.Disabled] 表示不启用，两侧都显示默认组。
     *
     * 默认不启用：升级上来的用户看不到任何变化；启用后只有所选那一侧换成第二组。
     */
    val secondaryGroupSide: RadialGroupSide = RadialGroupSide.Disabled,
    val outsideTapCloseMode: OutsideTapCloseMode =
        ModulePreferences.DEFAULT_OUTSIDE_TAP_CLOSE_MODE,
    val handleSwipeUpToMiniEnabled: Boolean =
        ModulePreferences.DEFAULT_HANDLE_SWIPE_UP_TO_MINI_ENABLED,
    /** 横条沉浸：小窗横条与三点、全面屏手势指示条平时隐藏，触摸后重新显示。 */
    val externalHandleEnabled: Boolean =
        ModulePreferences.DEFAULT_EXTERNAL_HANDLE_ENABLED,
    /** 网速刷新：每秒自己采样并接管状态栏网速的数值来源与刷新频率。 */
    val netSpeedRefresh: Boolean = ModulePreferences.DEFAULT_NET_SPEED_REFRESH,
    /** 通知图标：跟随系统 / 单色图标（与滚动通知的图标选项取值相同、设置独立）。 */
    val notificationIconStyle: StatusTickerIconMode = ModulePreferences.DEFAULT_NOTIFICATION_ICON_STYLE,
    /** 息屏显示（AOD）通知图标：跟随系统 / 单色图标（与状态栏的「通知图标」互不影响）。 */
    val aodIconStyle: StatusTickerIconMode = ModulePreferences.DEFAULT_AOD_ICON_STYLE,
    /** 隐藏解锁：锁屏顶部的锁标识（上锁 / 解锁两种状态）都不显示。 */
    val hideLockIcon: Boolean = ModulePreferences.DEFAULT_HIDE_LOCK_ICON,
    /** 隐藏状态：锁屏页面下隐藏整条状态栏。 */
    val hideKeyguardStatusBar: Boolean = ModulePreferences.DEFAULT_HIDE_KEYGUARD_STATUSBAR,
    val pauseInLandscape: Boolean = ModulePreferences.DEFAULT_PAUSE_IN_LANDSCAPE,
    val pauseInGameMode: Boolean = ModulePreferences.DEFAULT_PAUSE_IN_GAME_MODE,
    /** 屏蔽键盘：输入法弹出时暂停菜单手势（默认关闭）。 */
    val pauseInKeyboard: Boolean = ModulePreferences.DEFAULT_PAUSE_IN_KEYBOARD,
    val verboseLogEnabled: Boolean = ModulePreferences.DEFAULT_VERBOSE_LOG,
    /** 这些应用在前台时不触发菜单。 */
    val blacklistPackages: List<String> = emptyList(),
    /** 横屏时小窗固定落在哪一侧；默认跟随系统。 */
    val zoomLandscapeSide: LandscapeZoomSide = LandscapeZoomSide.FollowSystem,
    /** 小窗扩展·数量上限：系统允许的最大小窗数至少要达到该值。 */
    val zoomMaxWindowCount: Int = ModulePreferences.DEFAULT_ZOOM_MAX_WINDOW_COUNT,
    /** 贴边浮标同时保留的个数（2–12）。 */
    val floatHandleMaxCount: Int = ModulePreferences.DEFAULT_FLOAT_HANDLE_MAX_COUNT,
    /** 小窗扩展·解除应用准入：isSupportFlexibleWindow 一律放行。 */
    val zoomAllowAnyApp: Boolean = ModulePreferences.DEFAULT_ZOOM_ALLOW_ANY_APP,
    // 小窗跳转按入口拆成几项，各自独立存盘、独立判定。
    // 全部默认关闭：未写入时取 false。

    /** 通知中心：点通知以小窗打开。 */
    val zoomLaunchNotice: Boolean = false,

    /** 通知横幅：横幅展开时直接以小窗呈现。 */
    val zoomLaunchHeadsUp: Boolean = false,

    /** 控制中心：磁贴长按打开的目标页面以小窗呈现。 */
    val zoomLaunchControlCenter: Boolean = false,

    /** 应用互跳：一个应用普通地拉起另一个应用（无结果回传要求）时改小窗。 */
    val zoomLaunchInterApp: Boolean = false,

    /** 复制链接：复制链接弹窗与系统分发服务代发的启动。 */
    val zoomLaunchClipboard: Boolean = false,
    /**
     * 禁用浮窗：这些应用不会被以任何形式的自由浮窗打开，作为目标、发起方或前台都算。
     *
     * 与 [blacklistPackages] 分开存：那份是「暂停模块增强」，这份只关启动改写。
     */
    val zoomExcludedPackages: List<String> = emptyList(),
    /**
     * 按场景排除：这些应用在该场景下保持系统原有启动方式（默认空，即不排除）。
     *
     * 与 [zoomExcludedPackages] 不同：那份是「任何场景都不许浮窗」，这份只关指定场景，
     * 其它场景仍按各自的开关处理。
     */
    val zoomSceneExcluded: Map<ZoomScenario, List<String>> = emptyMap(),
    /** 背景滑条：负值为黑色遮罩浓度，正值为系统模糊，0 为不处理背景。 */
    val backdropLevel: Int = ModulePreferences.DEFAULT_BACKDROP_LEVEL,
    val autoCloseWindow: Boolean = ModulePreferences.DEFAULT_AUTO_CLOSE_WINDOW,
    /** 最近任务里隐藏小窗任务；默认关闭，开启后小窗应用不再出现在最近任务卡片里。 */
    val hideZoomInRecents: Boolean = ModulePreferences.DEFAULT_HIDE_ZOOM_IN_RECENTS,
    /** 长按迷你窗静音，再次长按恢复；普通小窗不响应。 */
    val longPressMuteEnabled: Boolean = ModulePreferences.DEFAULT_LONG_PRESS_MUTE,
    /** 返回手势的触发距离（dp）：内滑后上滑或下拉超过该距离才接管。 */
    val predictiveBackSwipeDistanceDp: Int =
        ModulePreferences.DEFAULT_PREDICTIVE_BACK_SWIPE_DISTANCE_DP,
    /** 返回手势：跟随系统 / 四个单向动作 / 两个双向方案，见 [PredictiveBackMode]。 */
    val predictiveBackMode: PredictiveBackMode = ModulePreferences.DEFAULT_PREDICTIVE_BACK_MODE,
    /** 方向提示：返回箭头随上滑/下拉倾斜 45°；默认关闭。 */
    val predictiveBackTilt: Boolean = ModulePreferences.DEFAULT_PREDICTIVE_BACK_TILT,
    /** 桌面支持：系统桌面上也识别返回手势·侧滑并触发相同方向动作；默认关闭。 */
    val predictiveBackDesktop: Boolean = ModulePreferences.DEFAULT_PREDICTIVE_BACK_DESKTOP,
    /** 桌面手势：桌面下快速上滑再折返下滑打开「更多」面板；默认关闭，沿用旧键。 */
    val desktopSwipePanel: Boolean = ModulePreferences.DEFAULT_DESKTOP_SWIPE_PANEL,
    /**
     * 面板过滤：不出现在「更多」面板的列表里（收藏、最近、全部三处一起生效）。
     *
     * 只影响面板展示，不碰侧边栏自己的配置；与 [blacklistPackages]（暂停模块增强）、
     * [zoomExcludedPackages]（禁用浮窗）是三条互不相干的语义。
     */
    val panelHiddenPackages: List<String> = emptyList(),
    /** 「更多」面板的数据来源：系统原生 / 模块数据（默认模块数据）。 */
    val panelDataSource: PanelDataSource = ModulePreferences.DEFAULT_PANEL_DATA_SOURCE,
    /** 贴边挂机：收成贴边浮标后保持应用继续运行。 */
    val floatKeepAlive: Boolean = ModulePreferences.DEFAULT_FLOAT_KEEP_ALIVE,
    /** 贴边白条：浮标收起时显示为白色竖条；只换外观，展开与打开仍用系统逻辑。 */
    val floatHandleWhiteBar: Boolean = ModulePreferences.DEFAULT_FLOAT_HANDLE_WHITE_BAR,
    /** 贴边白条的透明程度（0–100，100 为完全透明）；只与白条开关绑定。 */
    val floatHandleWhiteBarAlpha: Int = ModulePreferences.DEFAULT_FLOAT_HANDLE_WHITE_BAR_ALPHA,
    /**
     * 自动贴边：这些应用回到桌面时自动收成贴边浮标（名单为空即关闭）。
     *
     * 与 [floatKeepAlive] 分开存：收成浮标由这里决定，收走之后还跑不跑由那份开关决定。
     */
    val autoDockPackages: List<String> = emptyList(),
    /** 菜单呼出后未选择任何条目时保持显示，不自动收起。 */
    val radialKeepOpen: Boolean = ModulePreferences.DEFAULT_RADIAL_KEEP_OPEN,
    /** 底角圆盘不再显示「更多」入口，只保留应用格。 */
    val radialHideMore: Boolean = ModulePreferences.DEFAULT_RADIAL_HIDE_MORE,
    /** 底角手势总开关：关闭后底角不再呼出菜单，其余配置保留。 */
    val radialInteractionEnabled: Boolean = ModulePreferences.DEFAULT_RADIAL_INTERACTION_ENABLED,
    /** 灵动小窗总开关：关闭后所有小窗改写一并退出，其余配置保留。 */
    val zoomInteractionEnabled: Boolean = ModulePreferences.DEFAULT_ZOOM_INTERACTION_ENABLED,
    /**
     * 内容拖拽：给名单里的应用补一份通用拖拽配置，任意页面都能长按拖起文字/图片。
     * 只影响「能不能拖」，不参与「拖给谁」；名单为空即关闭，不再默认全局生效。
     */
    val dragUnlockPackages: List<String> = emptyList(),
    /** 左右拖动：把小窗的左右边向外拉时变成全屏。 */
    val edgeDragFullScreen: Boolean = ModulePreferences.DEFAULT_EDGE_DRAG_FULLSCREEN,
    /** 流光特效：选中项外沿的动效（光圈、星头、轨迹），独立于选中光圈。 */
    val radialShimmerEnabled: Boolean = ModulePreferences.DEFAULT_RADIAL_SHIMMER_ENABLED,
    /** 选中流光的参数（速度、亮度、宽度、发光等）。 */
    val radialShimmer: RadialShimmer = RadialShimmer(),
    /** 菜单半径百分比：左右两侧同步放大或缩小。 */
    val radialRadiusPercent: Int = ModulePreferences.DEFAULT_RADIAL_RADIUS_PERCENT,

    // ---- 气泡通知 ----------------------------------------------------------
    /** 旧版的「启用气泡」开关，界面已移除，仅保留字段兼容旧数据（不参与任何判定）。 */
    val bubbleEnabled: Boolean = ModulePreferences.DEFAULT_BUBBLE_ENABLED,
    /** 主应用白名单键（包名）。 */
    val bubbleWhitelist: List<String> = emptyList(),
    /** 分身白名单键（`包名#userId`），与 [bubbleWhitelist] 各存各的。 */
    val bubbleCloneWhitelist: List<String> = emptyList(),
    val bubbleSizePercent: Int = ModulePreferences.DEFAULT_BUBBLE_SIZE_PERCENT,
    val bubbleIconPercent: Int = ModulePreferences.DEFAULT_BUBBLE_ICON_PERCENT,
    val bubbleBadgePercent: Int = ModulePreferences.DEFAULT_BUBBLE_BADGE_PERCENT,
    val bubbleTimeoutSeconds: Int = ModulePreferences.DEFAULT_BUBBLE_TIMEOUT_SECONDS,
    val bubbleDimOnTimeout: Boolean = ModulePreferences.DEFAULT_BUBBLE_DIM_ON_TIMEOUT,
    /** 内容浮层：点气泡后展开的预览卡。 */
    val bubblePreviewEnabled: Boolean = ModulePreferences.DEFAULT_BUBBLE_PREVIEW_ENABLED,
    /** 接管横幅：白名单应用不再弹系统横幅，改用气泡呈现。独立开关，不连带其它选项。 */
    val bubblePreviewSuppressBanner: Boolean =
        ModulePreferences.DEFAULT_BUBBLE_PREVIEW_SUPPRESS_BANNER,
    /** 贴边浮层：气泡贴边时补弹内容卡（未贴边时内容卡仍照常自动展开）。 */
    val bubblePreviewEdgeOnly: Boolean = ModulePreferences.DEFAULT_BUBBLE_PREVIEW_EDGE_ONLY,
    val bubblePreviewAlpha: Int = ModulePreferences.DEFAULT_BUBBLE_PREVIEW_ALPHA,
    /** 到点后气泡自动消失；关闭则一直停留。 */
    val bubbleAutoDismiss: Boolean = ModulePreferences.DEFAULT_BUBBLE_AUTO_DISMISS,
    /** 到点直接消失（既不贴边收起也不原地变暗）。 */
    val bubbleDismissOnTimeout: Boolean = ModulePreferences.DEFAULT_BUBBLE_DISMISS_ON_TIMEOUT,
    /** 只通知：气泡不接收触摸，点按与拖动直接穿透到下层应用。 */
    val bubbleNoticeOnly: Boolean = ModulePreferences.DEFAULT_BUBBLE_NOTICE_ONLY,
    /** 来电通知：解锁时拦下所有应用的全屏来电通知，改用气泡呈现（不受应用范围约束）。 */
    val takeoverFullscreen: Boolean = ModulePreferences.DEFAULT_TAKEOVER_FULLSCREEN,
    /** 装饰动效是否常驻（贴边呼吸、色散边）；关闭后只在交互时重绘。 */
    val bubbleMotionContinuous: Boolean = ModulePreferences.DEFAULT_BUBBLE_MOTION_CONTINUOUS,
    /** 隐藏图标：状态栏收起时隐藏的图标键（下拉展开后恢复显示）。 */
    val hiddenStatusIcons: List<String> = emptyList(),
    /** 状态栏滚动：最新通知在时钟位置滚动显示。独立开关，只受模块总开关约束。 */
    val statusScrollEnabled: Boolean = ModulePreferences.DEFAULT_STATUS_SCROLL_ENABLED,
    val statusScrollRounds: Int = ModulePreferences.DEFAULT_STATUS_SCROLL_ROUNDS,
    /** 滚动速度（像素/秒）。 */
    val statusScrollSpeed: Int = ModulePreferences.DEFAULT_STATUS_SCROLL_SPEED,
    /**
     * 滚动通知的过滤列表：表内应用的通知不进状态栏滚动，其余应用照常滚。
     *
     * 键与气泡白名单同一套（主应用 `包名`、分身 `包名#userId`），与 [statusScrollEnabled]
     * 互相独立：关掉滚动时这份名单原样保留。
     */
    val statusScrollExcluded: List<String> = emptyList(),
    /** 状态栏短消息停留时长（秒）：长通知滚完即收，不看这个值。 */
    val statusTickerDwellSeconds: Int = ModulePreferences.DEFAULT_STATUS_TICKER_DWELL_SECONDS,
    /** 免打扰：当前应用 / 游戏 / 锁屏与息屏三种场景各自独立。 */
    val bubbleSkipForeground: Boolean = ModulePreferences.DEFAULT_BUBBLE_SKIP_FOREGROUND,
    val bubbleSkipGame: Boolean = ModulePreferences.DEFAULT_BUBBLE_SKIP_GAME,
    val bubbleSkipLocked: Boolean = ModulePreferences.DEFAULT_BUBBLE_SKIP_LOCKED,
    /** 即时建议总开关。 */
    val suggestionsEnabled: Boolean = ModulePreferences.DEFAULT_SUGGESTIONS_ENABLED,
    val suggestionFlashlight: Boolean = ModulePreferences.DEFAULT_SUGGESTION_FLASHLIGHT,
    val suggestionMusic: Boolean = ModulePreferences.DEFAULT_SUGGESTION_MUSIC,
    val suggestionAppInstall: Boolean = ModulePreferences.DEFAULT_SUGGESTION_APP_INSTALL,
    val suggestionClipboard: Boolean = ModulePreferences.DEFAULT_SUGGESTION_CLIPBOARD,
    /** 常亮建议：屏幕即将休眠时可点气泡保持常亮。 */
    val suggestionKeepAwake: Boolean = ModulePreferences.DEFAULT_SUGGESTION_KEEP_AWAKE,
    /** 文件保存建议：保存文件后用 MT管理器打开所在路径（默认关闭）。 */
    val suggestionFileSave: Boolean = ModulePreferences.DEFAULT_SUGGESTION_FILE_SAVE,
    /** 建议气泡不贴边（保持自由位置）。 */

    /**
     * 快照版本号：每写一笔设置 +1，随快照一起落盘并广播。
     *
     * 接收方用它丢弃过期读数——hook 进程里的远程偏好句柄读不到刚写入的新值时，
     * 兜底重读会取得更旧的 revision，此时必须放弃覆盖，否则新快照会被改回旧值。
     */
    val revision: Int = 0,
) {

    /**
     * 底角手势是否参与：模块总开关 ×「启用交互」× 至少一侧角区开启。
     *
     * 关掉「启用交互」等价于把整套底角手势关掉 —— 菜单、抢流、防穿透、
     * 桌面端上滑接管、系统手势抑制都不再介入，触摸原样交给系统。
     */
    val cornerInteractionActive: Boolean
        get() = enabled && radialInteractionEnabled &&
            (leftCornerEnabled || rightCornerEnabled)

    /**
     * 小窗相关 hook 的总闸：模块总开关 ×「启用交互」。
     *
     * 下面每个布尔 xxxEffective 判定都是「总闸 && 该项开关」；数值型的
     * [zoomMaxWindowCountEffective] 仅保留配置值，使用处须自行与总闸相与。
     * **贴边浮标整组例外**，只跟模块总开关走。
     * hook 一律只读这些派生值：
     * 总闸关闭时整组能力都不介入系统，而不是只把界面变灰 —— 与其它同类模块
     * 同时装时，用户关掉这一项就等于把整条小窗链路让出去。
     */
    val zoomInteractionActive: Boolean
        get() = enabled && zoomInteractionEnabled

    val zoomAllowAnyAppEffective: Boolean get() = zoomInteractionActive && zoomAllowAnyApp
    val zoomLaunchNoticeEffective: Boolean get() = zoomInteractionActive && zoomLaunchNotice
    val zoomLaunchHeadsUpEffective: Boolean get() = zoomInteractionActive && zoomLaunchHeadsUp
    val zoomLaunchControlCenterEffective: Boolean get() = zoomInteractionActive && zoomLaunchControlCenter
    val zoomLaunchInterAppEffective: Boolean get() = zoomInteractionActive && zoomLaunchInterApp
    val zoomLaunchClipboardEffective: Boolean
        get() = zoomInteractionActive && zoomLaunchClipboard
    val autoCloseWindowEffective: Boolean
        get() = zoomInteractionActive && autoCloseWindow
    // 隐藏卡片 / 横屏小窗位置都搬进了「灵动小窗」，因此跟着「启用交互」总闸走：
    // 总闸关掉时，灰掉的不只是界面，行为也一起停。
    val hideZoomInRecentsEffective: Boolean get() = zoomInteractionActive && hideZoomInRecents
    // **贴边浮标整组（贴边挂机 / 贴边白条 / 自动贴边 / 贴边数量）不受「启用交互」总闸管理**：
    // 它管的是窗口收成浮标之后的生命周期与绘制，与「改写小窗行为」互不相干；
    // 只跟模块总开关走，关掉「启用交互」时这些开关照旧生效。
    val floatKeepAliveEffective: Boolean get() = enabled && floatKeepAlive
    val floatHandleWhiteBarActive: Boolean
        get() = enabled && floatHandleWhiteBar

    /** 白条透明程度（已钳位）：100 为完全透明，0 为不透明。 */
    val floatHandleWhiteBarAlphaEffective: Int
        get() = ModulePreferences.coerceFloatHandleWhiteBarAlpha(floatHandleWhiteBarAlpha)

    /** 白条的不透明度（0f–1f）：钩子直接写进浮标容器，只在白条生效时使用。 */
    val floatHandleWhiteBarRestAlpha: Float
        get() = ModulePreferences.floatHandleWhiteBarOpacity(floatHandleWhiteBarAlphaEffective)
    val autoDockActive: Boolean get() = enabled && autoDockPackages.isNotEmpty()
    val zoomLandscapeSideActive: Boolean
        get() = zoomInteractionActive && zoomLandscapeSide != LandscapeZoomSide.FollowSystem
    /** 长按迷你窗跟灵动小窗总闸走（属于「手势交互」页）。 */
    val longPressMuteEffective: Boolean get() = zoomInteractionActive && longPressMuteEnabled
    /** 返回手势链路是否生效：模块总开关成立且模式不是「跟随系统」。 */
    val predictiveBackSwipeActive: Boolean
        get() = enabled && predictiveBackMode != PredictiveBackMode.Disabled

    /** 方向提示：返回手势生效且提示开关打开。 */
    val predictiveBackTiltEffective: Boolean get() = predictiveBackSwipeActive && predictiveBackTilt

    /** 桌面支持是否生效：返回手势链路已接管（非「跟随系统」），且用户打开「桌面支持」。 */
    val predictiveBackDesktopEffective: Boolean
        get() = predictiveBackSwipeActive && predictiveBackDesktop

    /**
     * 桌面手势是否生效：只跟模块总开关走。
     *
     * 旧版的「手势相关」页总闸（predictive_back_enabled_v1）已在 4.2 移除，不再作为门禁；
     * 也不依赖返回手势模式——桌面手势不是返回手势的方向动作，返回手势选「跟随系统」时仍可用。
     */
    val desktopSwipePanelEffective: Boolean
        get() = enabled && desktopSwipePanel

    /**
     * 「更多」面板是否可能被某个入口打开。
     *
     * 三个入口互相独立：底角菜单、桌面手势、返回手势下拉。底角只是其中一个触发器，
     * 关掉它不该把另外两条的宿主一起关掉；需要「面板在不在用」的地方一律读这里。
     */
    val morePanelTriggerActive: Boolean
        get() = cornerInteractionActive || predictiveBackSwipeActive || desktopSwipePanelEffective

    /**
     * 原生「更多」面板桥是否该装。
     *
     * 只看模块总开关：桥本身不打开面板，只在面板被打开时改写列表与工具入口。
     * 若按触发器安装，「关底角 → 再开返回手势」必须重启侧边栏进程才能取得原生面板。
     */
    val morePanelBridgeActive: Boolean get() = enabled

    /**
     * system_server 指针监视器是否还有消费者。
     *
     * 同一条输入流同时喂四件事：底角菜单、桌面手势、桌面返回手势、迷你窗长按静音。
     * 任一需要就保持注册；只按底角判断会让其它入口在关掉底角后收不到任何事件。
     */
    val systemInputMonitorActive: Boolean
        get() = cornerInteractionActive ||
            desktopSwipePanelEffective || predictiveBackDesktopEffective || longPressMuteEffective



    /** 返回手势的触发距离（dp），已按上下限钳位。 */
    val predictiveBackSwipeDistanceDpEffective: Int
        get() =
            ModulePreferences.coercePredictiveBackSwipeDistanceDp(predictiveBackSwipeDistanceDp)
    /** 快速上滑转迷你独立于启动场景开关，跟灵动小窗总闸走。 */
    val handleSwipeUpToMiniEffective: Boolean
        get() = zoomInteractionActive && handleSwipeUpToMiniEnabled

    /** 横条沉浸属于「系统相关」，只跟模块总开关走。 */
    val externalHandleEffective: Boolean get() = enabled && externalHandleEnabled

    /** 网速刷新属于「系统相关」，只跟模块总开关走。 */
    val netSpeedRefreshEffective: Boolean get() = enabled && netSpeedRefresh

    /** 通知图标属于「系统相关」，只跟模块总开关走。 */
    val notificationIconStyleEffective: StatusTickerIconMode
        get() = if (enabled) notificationIconStyle else StatusTickerIconMode.FollowSystem

    /** 息屏显示同样是「系统相关」，只跟模块总开关走。 */
    val aodIconStyleEffective: StatusTickerIconMode
        get() = if (enabled) aodIconStyle else StatusTickerIconMode.FollowSystem

    /** 隐藏解锁属于「系统相关」，只跟模块总开关走。 */
    val hideLockIconEffective: Boolean get() = enabled && hideLockIcon

    /** 隐藏状态属于「系统相关」，只跟模块总开关走。 */
    val hideKeyguardStatusBarEffective: Boolean get() = enabled && hideKeyguardStatusBar

    /** 隐藏图标属于「系统相关」，只跟模块总开关走；关闭时返回空列表（不隐藏、不补位）。 */
    val hiddenStatusIconsEffective: List<String>
        get() = if (enabled) hiddenStatusIcons else emptyList()

    /** 内容拖拽属于「系统相关」，只跟模块总开关走；名单为空即关。 */
    val dragUnlockActive: Boolean get() = enabled && dragUnlockPackages.isNotEmpty()

    /** 左右拖动属于灵动小窗，与「启用交互」总开关一起开关。 */
    val edgeDragFullScreenActive: Boolean
        get() = zoomInteractionActive && edgeDragFullScreen

    /**
     * 气泡通知是否生效：模块总开关 ×「接管横幅」。
     *
     * 白名单应用的通知以气泡呈现这件事本身，就是在「接管」系统横幅：
     * 关掉接管时系统横幅照常弹出，气泡不再出现，避免同一通知出现两份提示。
     * 该判定只影响行为，不影响界面可编辑性（配置项一律不因此置灰）。
     */
    val bubbleActive: Boolean get() = enabled && bubblePreviewSuppressBanner

    /** 接管全屏：只跟模块总开关走，与气泡通知、即时建议互不连带（气泡仅作为呈现方式）。 */
    val takeoverFullscreenActive: Boolean get() = enabled && takeoverFullscreen

    /** 状态栏滚动：独立开关，不看气泡通知与「应用范围」名单；只跟模块总开关走。 */
    val statusScrollActive: Boolean get() = enabled && statusScrollEnabled

    /**
     * 即时建议总闸：**只跟模块总开关与自己的开关走**。
     *
     * 即时建议与气泡通知是两项独立功能：气泡只是它复用的一种呈现方式。
     * 以前这里乘了 [bubbleActive]，关掉「气泡通知」会把剪贴板、文件保存、常亮、手电筒
     * 这些建议一并停掉，表现为「关气泡把建议也关了」。
     */
    val suggestionsActive: Boolean get() = enabled && suggestionsEnabled

    /** 该身份是否在气泡白名单里；主应用与分身各查各的组。 */
    fun acceptsBubble(packageName: String?, userId: Int): Boolean {
        if (!bubbleActive || packageName == null) return false
        val key = if (userId > 0) "$packageName#$userId" else packageName
        return if (userId > 0) {
            bubbleCloneWhitelist.any { it == key }
        } else {
            bubbleWhitelist.any { it == key }
        }
    }
    /**
     * 小窗数量：数值型派生值，**只跟模块总开关走**，不在此处乘「启用交互」总闸。
     *
     * 配置值原样保留（总闸关闭时不清零），避免关一次总闸就丢失数量设置；
     * 是否真正改写数量由使用处与 [zoomInteractionActive] 相与决定（与界面置灰口径一致，
     * 总闸关闭时不生效）。
     */
    val zoomMaxWindowCountEffective: Int
        get() =
            if (enabled) {
                ModulePreferences.coerceZoomMaxWindowCount(zoomMaxWindowCount)
            } else {
                ModulePreferences.DEFAULT_ZOOM_MAX_WINDOW_COUNT
            }

    val floatHandleMaxCountEffective: Int
        get() =
            if (enabled) floatHandleMaxCount else ModulePreferences.DEFAULT_FLOAT_HANDLE_MAX_COUNT

    fun isBlacklisted(packageName: String?): Boolean =
        packageName != null && blacklistPackages.any { it == packageName }

    /** 指定分组的固定项；分组的读写点只有这一处。 */
    fun pinsFor(group: RadialGroup): List<PinnedTarget> =
        when (group) {
            RadialGroup.Primary -> pinnedTargets
            RadialGroup.Alternate -> alternatePinnedTargets
        }

    /**
     * 该目标是否属于任一组菜单固定项。
     *
     * 启动前的准入校验必须按「两组都算」判断：只看默认组时，
     * 第二组里的工具/快捷方式会被判成不在固定项里而静默丢弃。
     */
    fun isPinned(target: PinnedTarget): Boolean =
        pinnedTargets.any { it == target } || alternatePinnedTargets.any { it == target }

    /**
     * 某一侧底角实际使用哪一组。
     *
     * 生效位置选「不启用」时两侧一律默认组；选了某一侧后只有那一侧换成第二组。
     */
    fun groupForSide(left: Boolean): RadialGroup =
        when (secondaryGroupSide) {
            RadialGroupSide.Disabled -> RadialGroup.Primary
            RadialGroupSide.Left -> if (left) RadialGroup.Alternate else RadialGroup.Primary
            RadialGroupSide.Right -> if (left) RadialGroup.Primary else RadialGroup.Alternate
        }

    /** 该应用在前台时是否等同关闭小窗跳转。 */
    fun isZoomLaunchExcluded(packageName: String?): Boolean =
        packageName != null && zoomExcludedPackages.any { it == packageName }

    /** 该应用在该场景下是否保持系统原有启动方式。 */
    fun isZoomSceneExcluded(scenario: ZoomScenario, packageName: String?): Boolean =
        packageName != null && zoomSceneExcluded[scenario]?.any { it == packageName } == true

    fun isPausedByEnvironment(landscape: Boolean, gameMode: Boolean): Boolean =
        (landscape && pauseInLandscape) || (gameMode && pauseInGameMode)

    fun writeTo(editor: SharedPreferences.Editor): SharedPreferences.Editor {
        editor
            .writeBool(ModulePreferences.KEY_MODULE_ENABLED, enabled)
            .writeBool(ModulePreferences.KEY_LEFT_CORNER_ENABLED, leftCornerEnabled)
            .writeBool(ModulePreferences.KEY_RIGHT_CORNER_ENABLED, rightCornerEnabled)
            .writeBool(ModulePreferences.KEY_PAUSE_IN_LANDSCAPE, pauseInLandscape)
            .writeBool(ModulePreferences.KEY_PAUSE_IN_GAME_MODE, pauseInGameMode)
            .writeBool(ModulePreferences.KEY_PAUSE_IN_KEYBOARD, pauseInKeyboard)
            .putBoolean(ModulePreferences.KEY_VERBOSE_LOG, verboseLogEnabled)
            .putInt(
                ModulePreferences.KEY_ZOOM_MAX_WINDOW_COUNT,
                ModulePreferences.coerceZoomMaxWindowCount(zoomMaxWindowCount),
            )
            .putInt(
                ModulePreferences.KEY_FLOAT_HANDLE_MAX_COUNT,
                ModulePreferences.coerceFloatHandleMaxCount(floatHandleMaxCount),
            )
            .putBoolean(ModulePreferences.KEY_ZOOM_ALLOW_ANY_APP, zoomAllowAnyApp)
            .putBoolean(ModulePreferences.KEY_ZOOM_LAUNCH_NOTICE, zoomLaunchNotice)
            .putBoolean(ModulePreferences.KEY_ZOOM_LAUNCH_HEADS_UP, zoomLaunchHeadsUp)
            .putBoolean(ModulePreferences.KEY_ZOOM_LAUNCH_CONTROL_CENTER, zoomLaunchControlCenter)
            .putBoolean(ModulePreferences.KEY_ZOOM_LAUNCH_INTER_APP, zoomLaunchInterApp)
            .putBoolean(ModulePreferences.KEY_ZOOM_LAUNCH_CLIPBOARD, zoomLaunchClipboard)
            // 「登录授权」「应用分享」两个场景已交给官方处理，残留键一并清掉。
            .remove(ModulePreferences.LEGACY_KEY_ZOOM_LAUNCH_INTER_APP_RESULT)
            .remove(ModulePreferences.LEGACY_KEY_ZOOM_LAUNCH_SHARE_RELAY)
            .putBoolean(ModulePreferences.KEY_AUTO_CLOSE_WINDOW, autoCloseWindow)
            .putBoolean(ModulePreferences.KEY_HIDE_ZOOM_IN_RECENTS, hideZoomInRecents)
            .putBoolean(ModulePreferences.KEY_FLOAT_KEEP_ALIVE, floatKeepAlive)
            .putBoolean(ModulePreferences.KEY_FLOAT_HANDLE_WHITE_BAR, floatHandleWhiteBar)
            .putInt(
                ModulePreferences.KEY_FLOAT_HANDLE_WHITE_BAR_ALPHA,
                ModulePreferences.coerceFloatHandleWhiteBarAlpha(floatHandleWhiteBarAlpha),
            )
            .putBoolean(ModulePreferences.KEY_LONG_PRESS_MUTE, longPressMuteEnabled)
            .putInt(
                ModulePreferences.KEY_PREDICTIVE_BACK_SWIPE_DISTANCE_DP,
                ModulePreferences.coercePredictiveBackSwipeDistanceDp(predictiveBackSwipeDistanceDp),
            )
            .putInt(ModulePreferences.KEY_PREDICTIVE_BACK_MODE, predictiveBackMode.storedValue)
            .putBoolean(ModulePreferences.KEY_PREDICTIVE_BACK_TILT, predictiveBackTilt)
            .putBoolean(ModulePreferences.KEY_PREDICTIVE_BACK_DESKTOP, predictiveBackDesktop)
            .putBoolean(ModulePreferences.KEY_DESKTOP_SWIPE_PANEL, desktopSwipePanel)
            .putString(
                ModulePreferences.KEY_PANEL_HIDDEN_PACKAGES,
                ModulePreferences.encodePackages(panelHiddenPackages),
            )
            .putInt(
                ModulePreferences.KEY_PANEL_DATA_SOURCE,
                panelDataSource.storedValue,
            )
            .putString(
                ModulePreferences.KEY_AUTO_DOCK_PACKAGES,
                ModulePreferences.encodePackages(autoDockPackages),
            )
            .putInt(ModulePreferences.KEY_ZOOM_LANDSCAPE_SIDE, zoomLandscapeSide.storedValue)
            // 已退役的旧键（按时长触发/三选一动作、旧页面总闸「启用扩展」）：升级后清掉，避免残留值干扰排查。
            .remove(ModulePreferences.LEGACY_KEY_PREDICTIVE_BACK_HOLD_MS)
            .remove(ModulePreferences.LEGACY_KEY_PREDICTIVE_BACK_ACTION)
            .remove(ModulePreferences.LEGACY_KEY_PREDICTIVE_BACK_ENABLED)
            // 旧分项键不再写入，升级后一并清除，避免残留值干扰排查。
            .remove(ModulePreferences.LEGACY_KEY_ZOOM_INTERACTION_ENABLED)
            .putBoolean(ModulePreferences.KEY_RADIAL_INTERACTION_ENABLED, radialInteractionEnabled)
            .putBoolean(ModulePreferences.KEY_ZOOM_INTERACTION_ENABLED, zoomInteractionEnabled)
            .putString(
                ModulePreferences.KEY_DRAG_UNLOCK_PACKAGES,
                ModulePreferences.encodePackages(dragUnlockPackages),
            )
            .putBoolean(ModulePreferences.KEY_EDGE_DRAG_FULLSCREEN, edgeDragFullScreen)
            // 旧的总开关：不再写，升级后清掉。
            .remove(ModulePreferences.KEY_DRAG_UNLOCK)
            .putBoolean(ModulePreferences.KEY_RADIAL_KEEP_OPEN, radialKeepOpen)
            .putBoolean(ModulePreferences.KEY_RADIAL_HIDE_MORE, radialHideMore)
            .putBoolean(ModulePreferences.KEY_RADIAL_SHIMMER_ENABLED, radialShimmerEnabled)
            .putString(ModulePreferences.KEY_RADIAL_SHIMMER, radialShimmer.encode())
            .putInt(
                ModulePreferences.KEY_RADIAL_RADIUS_PERCENT,
                ModulePreferences.coerceRadialRadiusPercent(radialRadiusPercent),
            )
            // 合并「启用气泡」与「接管横幅」后：本键原样保留（旧数据兼容），
            // 气泡是否启用只看「接管横幅」；标记写入一次即完成迁移。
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
            .putBoolean(ModulePreferences.KEY_BUBBLE_AUTO_DISMISS, bubbleAutoDismiss)
            .putBoolean(
                ModulePreferences.KEY_BUBBLE_DISMISS_ON_TIMEOUT,
                bubbleDismissOnTimeout,
            )
            .putBoolean(ModulePreferences.KEY_BUBBLE_NOTICE_ONLY, bubbleNoticeOnly)
            .putString(
                ModulePreferences.KEY_BLACKLIST_PACKAGES,
                blacklistPackages.joinToString("\n"),
            )
            .putString(
                ModulePreferences.KEY_ZOOM_EXCLUDED_PACKAGES,
                zoomExcludedPackages.joinToString("\n"),
            )
            .putString(
                ModulePreferences.KEY_ZOOM_SCENE_EXCLUDED,
                ModulePreferences.encodeZoomSceneExcluded(zoomSceneExcluded),
            )
            .putBoolean(ModulePreferences.KEY_ZOOM_EXCLUDED_LINKER_MIGRATED, true)
            .putInt(
                ModulePreferences.KEY_CORNER_TRIGGER_RANGE_DP,
                ModulePreferences.coerceCornerTriggerRangeDp(cornerTriggerRangeDp),
            )
            .putInt(
                ModulePreferences.KEY_RADIAL_HIT_RANGE_DP,
                ModulePreferences.coerceRadialHitRangeDp(radialHitRangeDp),
            )
            .putInt(
                ModulePreferences.KEY_BACKDROP_LEVEL,
                ModulePreferences.coerceBackdropLevel(backdropLevel),
            )
            // 分项时代的两个键不再写入，升级后一并清除。
            .remove(ModulePreferences.LEGACY_KEY_SHADE_PERCENT)
            .remove(ModulePreferences.LEGACY_KEY_RADIAL_BLUR_ENABLED)
            .putInt(
                ModulePreferences.KEY_RADIAL_ICON_SIZE_DP,
                ModulePreferences.coerceRadialIconSizeDp(radialIconSizeDp),
            )
            .putInt(
                ModulePreferences.KEY_RADIAL_EXPAND_DURATION_MS,
                ModulePreferences.coerceRadialExpandDurationMs(radialExpandDurationMs),
            )
            .putInt(
                ModulePreferences.KEY_RADIAL_RETRACT_DURATION_MS,
                ModulePreferences.coerceRadialRetractDurationMs(radialRetractDurationMs),
            )
            .putInt(
                ModulePreferences.KEY_OUTSIDE_TAP_CLOSE_MODE,
                outsideTapCloseMode.storedValue,
            )
            .putBoolean(
                ModulePreferences.KEY_HANDLE_SWIPE_UP_TO_MINI_ENABLED,
                handleSwipeUpToMiniEnabled,
            )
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
        if (pinsSaved) {
            editor.putString(
                ModulePreferences.KEY_PINNED_TARGETS,
                PinnedTargetCodec.encodeList(pinnedTargets),
            )
        } else {
            editor.remove(ModulePreferences.KEY_PINNED_TARGETS)
        }
        // 第二组没有「历史迁移」概念：始终写一份（空列表写空串），读回来仍是空列表。
        editor.putString(
            ModulePreferences.KEY_PINNED_TARGETS_ALTERNATE,
            PinnedTargetCodec.encodeList(alternatePinnedTargets),
        )
        editor
            .putInt(ModulePreferences.KEY_SECONDARY_GROUP_SIDE, secondaryGroupSide.storedValue)
        editor.remove(ModulePreferences.KEY_CORNER_PINS)
        editor.putInt(ModulePreferences.KEY_SETTINGS_REVISION, revision)
        return editor
    }

    companion object {
        fun readFrom(preferences: SharedPreferences): ModuleSettingsSnapshot {
            val enabled =
                preferences.readBool(
                    ModulePreferences.KEY_MODULE_ENABLED,
                    ModulePreferences.DEFAULT_ENABLED,
                )
            val leftEnabled =
                preferences.readBool(
                    ModulePreferences.KEY_LEFT_CORNER_ENABLED,
                    ModulePreferences.DEFAULT_CORNER_ENABLED,
                )
            val rightEnabled =
                preferences.readBool(
                    ModulePreferences.KEY_RIGHT_CORNER_ENABLED,
                    ModulePreferences.DEFAULT_CORNER_ENABLED,
                )
            val cornerTriggerRangeDp =
                ModulePreferences.coerceCornerTriggerRangeDp(
                    preferences.getInt(
                        ModulePreferences.KEY_CORNER_TRIGGER_RANGE_DP,
                        ModulePreferences.DEFAULT_CORNER_TRIGGER_RANGE_DP,
                    ),
                )
            val radialHitRangeDp =
                ModulePreferences.coerceRadialHitRangeDp(
                    preferences.getInt(
                        ModulePreferences.KEY_RADIAL_HIT_RANGE_DP,
                        ModulePreferences.DEFAULT_RADIAL_HIT_RANGE_DP,
                    ),
                )
            val radialExpandDurationMs =
                ModulePreferences.coerceRadialExpandDurationMs(
                    preferences.getInt(
                        ModulePreferences.KEY_RADIAL_EXPAND_DURATION_MS,
                        ModulePreferences.DEFAULT_RADIAL_EXPAND_DURATION_MS,
                    ),
                )
            val radialRetractDurationMs =
                ModulePreferences.coerceRadialRetractDurationMs(
                    preferences.getInt(
                        ModulePreferences.KEY_RADIAL_RETRACT_DURATION_MS,
                        ModulePreferences.DEFAULT_RADIAL_RETRACT_DURATION_MS,
                    ),
                )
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
            val externalHandleEnabled =
                preferences.readBool(
                    ModulePreferences.KEY_EXTERNAL_HANDLE_ENABLED,
                    ModulePreferences.DEFAULT_EXTERNAL_HANDLE_ENABLED,
                )
            val netSpeedRefresh =
                preferences.getBoolean(
                    ModulePreferences.KEY_NET_SPEED_REFRESH,
                    ModulePreferences.DEFAULT_NET_SPEED_REFRESH,
                )
            val notificationIconStyle =
                if (preferences.contains(ModulePreferences.KEY_NOTIFICATION_ICON_STYLE)) {
                    StatusTickerIconMode.fromStoredValue(
                        preferences.getInt(ModulePreferences.KEY_NOTIFICATION_ICON_STYLE, 0),
                    )
                } else if (
                    preferences.getBoolean(
                        ModulePreferences.KEY_MONO_NOTIFICATION_ICONS,
                        ModulePreferences.DEFAULT_MONO_NOTIFICATION_ICONS,
                    )
                ) {
                    // 旧版是布尔开关：开着就迁移成「单色图标」。
                    StatusTickerIconMode.Monochrome
                } else {
                    ModulePreferences.DEFAULT_NOTIFICATION_ICON_STYLE
                }
            val aodIconStyle =
                StatusTickerIconMode.fromStoredValue(
                    preferences.getInt(
                        ModulePreferences.KEY_AOD_ICON_STYLE,
                        ModulePreferences.DEFAULT_AOD_ICON_STYLE.storedValue,
                    ),
                )
            val hideLockIcon =
                preferences.getBoolean(
                    ModulePreferences.KEY_HIDE_LOCK_ICON,
                    ModulePreferences.DEFAULT_HIDE_LOCK_ICON,
                )
            val hideKeyguardStatusBar =
                preferences.getBoolean(
                    ModulePreferences.KEY_HIDE_KEYGUARD_STATUSBAR,
                    ModulePreferences.DEFAULT_HIDE_KEYGUARD_STATUSBAR,
                )
            val hasTargets = preferences.hasKey(ModulePreferences.KEY_PINNED_TARGETS)
            val pinsSaved = hasTargets || preferences.hasKey(ModulePreferences.KEY_CORNER_PINS)
            val pins = if (hasTargets) {
                PinnedTargetCodec.decodeList(preferences.readString(ModulePreferences.KEY_PINNED_TARGETS, "").orEmpty())
            } else {
                PinnedTargetCodec.decodeLegacy(preferences.readString(ModulePreferences.KEY_CORNER_PINS, "").orEmpty())
            }
            val alternatePins =
                PinnedTargetCodec.decodeList(
                    preferences.getString(ModulePreferences.KEY_PINNED_TARGETS_ALTERNATE, "").orEmpty(),
                )
            val secondaryGroupSide =
                RadialGroupSide.fromStoredValue(
                    preferences.getInt(
                        ModulePreferences.KEY_SECONDARY_GROUP_SIDE,
                        RadialGroupSide.Disabled.storedValue,
                    ),
                )
            val bothCornersDisabled = !leftEnabled && !rightEnabled
            // 老配置迁移（升级路径）：
            // 1. 总开关「轻量打开」为停用状态但仍有值且为关 —— 说明升级前用户把小窗能力整体关着，
            //    那么所有场景都按关处理；第一次保存设置时这个键会被清掉，之后不再干预。
            // 2. 新拆出来的场景键（复制链接）没存过时继承旧「应用跳转」的值，
            //    避免升级后用户原本能小窗的场景突然变全屏。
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
            // 没存过的新键继承旧值；存过就以用户的选择为准。
            fun sceneInherit(key: String): Boolean =
                legacyMaster && preferences.getBoolean(key, legacyInterApp)
            return ModuleSettingsSnapshot(
                revision =
                    preferences.getInt(ModulePreferences.KEY_SETTINGS_REVISION, 0),
                enabled = enabled,
                zoomLaunchNotice = scene(ModulePreferences.KEY_ZOOM_LAUNCH_NOTICE),
                zoomLaunchHeadsUp = scene(ModulePreferences.KEY_ZOOM_LAUNCH_HEADS_UP),
                zoomLaunchControlCenter = scene(ModulePreferences.KEY_ZOOM_LAUNCH_CONTROL_CENTER),
                zoomLaunchInterApp = scene(ModulePreferences.KEY_ZOOM_LAUNCH_INTER_APP),
                zoomLaunchClipboard = sceneInherit(ModulePreferences.KEY_ZOOM_LAUNCH_CLIPBOARD),
                leftCornerEnabled = if (bothCornersDisabled) true else leftEnabled,
                rightCornerEnabled = if (bothCornersDisabled) true else rightEnabled,
                cornerTriggerRangeDp = cornerTriggerRangeDp,
                radialHitRangeDp = radialHitRangeDp,
                radialExpandDurationMs = radialExpandDurationMs,
                radialRetractDurationMs = radialRetractDurationMs,
                backdropLevel =
                    ModulePreferences.coerceBackdropLevel(
                        preferences.getInt(
                            ModulePreferences.KEY_BACKDROP_LEVEL,
                            // 分项时代：开着模糊的按那一版的固定半径折成正值，
                            // 否则把遮罩浓度折成负值；两者都没设过即不处理背景。
                            if (
                                preferences.getBoolean(
                                    ModulePreferences.LEGACY_KEY_RADIAL_BLUR_ENABLED,
                                    false,
                                )
                            ) {
                                ModulePreferences.LEGACY_BLUR_LEVEL
                            } else {
                                -preferences.getInt(ModulePreferences.LEGACY_KEY_SHADE_PERCENT, 0)
                            },
                        ),
                    ),
                radialIconSizeDp =
                    ModulePreferences.coerceRadialIconSizeDp(
                        preferences.getInt(
                            ModulePreferences.KEY_RADIAL_ICON_SIZE_DP,
                            ModulePreferences.DEFAULT_RADIAL_ICON_SIZE_DP,
                        ),
                    ),
                pinsSaved = pinsSaved,
                pinnedTargets = pins,
                alternatePinnedTargets = alternatePins,
                secondaryGroupSide = secondaryGroupSide,
                outsideTapCloseMode = outsideTapCloseMode,
                handleSwipeUpToMiniEnabled = handleSwipeUpToMiniEnabled,
                externalHandleEnabled = externalHandleEnabled,
                netSpeedRefresh = netSpeedRefresh,
                notificationIconStyle = notificationIconStyle,
                aodIconStyle = aodIconStyle,
                hideLockIcon = hideLockIcon,
                hideKeyguardStatusBar = hideKeyguardStatusBar,
                pauseInLandscape = preferences.getBoolean(
                    ModulePreferences.KEY_PAUSE_IN_LANDSCAPE,
                    ModulePreferences.DEFAULT_PAUSE_IN_LANDSCAPE,
                ),
                pauseInGameMode = preferences.getBoolean(
                    ModulePreferences.KEY_PAUSE_IN_GAME_MODE,
                    ModulePreferences.DEFAULT_PAUSE_IN_GAME_MODE,
                ),
                pauseInKeyboard = preferences.getBoolean(
                    ModulePreferences.KEY_PAUSE_IN_KEYBOARD,
                    ModulePreferences.DEFAULT_PAUSE_IN_KEYBOARD,
                ),
                verboseLogEnabled = preferences.getBoolean(
                    ModulePreferences.KEY_VERBOSE_LOG,
                    ModulePreferences.DEFAULT_VERBOSE_LOG,
                ),
                blacklistPackages = ModulePreferences.decodePackages(
                    preferences.getString(ModulePreferences.KEY_BLACKLIST_PACKAGES, null),
                ),
                zoomSceneExcluded =
                    ModulePreferences.decodeZoomSceneExcluded(
                        preferences.getString(ModulePreferences.KEY_ZOOM_SCENE_EXCLUDED, null),
                    ),
                zoomExcludedPackages =
                    ModulePreferences.decodePackages(
                        preferences.getString(ModulePreferences.KEY_ZOOM_EXCLUDED_PACKAGES, null),
                    ).let { stored ->
                        // 设备互联默认屏蔽：老配置一次性补进去；用户手动删掉后写回标记，
                        // 之后不再自动加回，避免“删了又回来”。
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
                zoomMaxWindowCount =
                    ModulePreferences.coerceZoomMaxWindowCount(
                        preferences.getInt(
                            ModulePreferences.KEY_ZOOM_MAX_WINDOW_COUNT,
                            ModulePreferences.DEFAULT_ZOOM_MAX_WINDOW_COUNT,
                        ),
                    ),
                floatHandleMaxCount =
                    ModulePreferences.coerceFloatHandleMaxCount(
                        preferences.getInt(
                            ModulePreferences.KEY_FLOAT_HANDLE_MAX_COUNT,
                            ModulePreferences.DEFAULT_FLOAT_HANDLE_MAX_COUNT,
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
                longPressMuteEnabled = preferences.getBoolean(
                    ModulePreferences.KEY_LONG_PRESS_MUTE,
                    ModulePreferences.DEFAULT_LONG_PRESS_MUTE,
                ),
                predictiveBackSwipeDistanceDp =
                    ModulePreferences.coercePredictiveBackSwipeDistanceDp(
                        preferences.getInt(
                            ModulePreferences.KEY_PREDICTIVE_BACK_SWIPE_DISTANCE_DP,
                            ModulePreferences.DEFAULT_PREDICTIVE_BACK_SWIPE_DISTANCE_DP,
                        ),
                    ),
                predictiveBackMode =
                    PredictiveBackMode.fromStoredValue(
                        preferences.getInt(
                            ModulePreferences.KEY_PREDICTIVE_BACK_MODE,
                            ModulePreferences.DEFAULT_PREDICTIVE_BACK_MODE.storedValue,
                        ),
                    ),
                predictiveBackTilt = preferences.getBoolean(
                    ModulePreferences.KEY_PREDICTIVE_BACK_TILT,
                    ModulePreferences.DEFAULT_PREDICTIVE_BACK_TILT,
                ),
                predictiveBackDesktop = preferences.getBoolean(
                    ModulePreferences.KEY_PREDICTIVE_BACK_DESKTOP,
                    ModulePreferences.DEFAULT_PREDICTIVE_BACK_DESKTOP,
                ),
                desktopSwipePanel = preferences.getBoolean(
                    ModulePreferences.KEY_DESKTOP_SWIPE_PANEL,
                    ModulePreferences.DEFAULT_DESKTOP_SWIPE_PANEL,
                ),
                panelHiddenPackages = ModulePreferences.decodePackages(
                    preferences.getString(ModulePreferences.KEY_PANEL_HIDDEN_PACKAGES, null),
                ),
                panelDataSource = PanelDataSource.fromStoredValue(
                    preferences.getInt(
                        ModulePreferences.KEY_PANEL_DATA_SOURCE,
                        ModulePreferences.DEFAULT_PANEL_DATA_SOURCE.storedValue,
                    ),
                ),
                autoDockPackages = ModulePreferences.decodePackages(
                    preferences.getString(ModulePreferences.KEY_AUTO_DOCK_PACKAGES, null),
                ),
                zoomLandscapeSide =
                    LandscapeZoomSide.fromStoredValue(
                        preferences.getInt(
                            ModulePreferences.KEY_ZOOM_LANDSCAPE_SIDE,
                            LandscapeZoomSide.FollowSystem.storedValue,
                        ),
                    ),
                radialKeepOpen = preferences.getBoolean(
                    ModulePreferences.KEY_RADIAL_KEEP_OPEN,
                    ModulePreferences.DEFAULT_RADIAL_KEEP_OPEN,
                ),
                radialHideMore = preferences.getBoolean(
                    ModulePreferences.KEY_RADIAL_HIDE_MORE,
                    ModulePreferences.DEFAULT_RADIAL_HIDE_MORE,
                ),
                radialInteractionEnabled = preferences.getBoolean(
                    ModulePreferences.KEY_RADIAL_INTERACTION_ENABLED,
                    ModulePreferences.DEFAULT_RADIAL_INTERACTION_ENABLED,
                ),
                zoomInteractionEnabled = preferences.getBoolean(
                    ModulePreferences.KEY_ZOOM_INTERACTION_ENABLED,
                    ModulePreferences.DEFAULT_ZOOM_INTERACTION_ENABLED,
                ),
                dragUnlockPackages = ModulePreferences.decodePackages(
                    preferences.getString(ModulePreferences.KEY_DRAG_UNLOCK_PACKAGES, null),
                ),
                edgeDragFullScreen = preferences.getBoolean(
                    ModulePreferences.KEY_EDGE_DRAG_FULLSCREEN,
                    ModulePreferences.DEFAULT_EDGE_DRAG_FULLSCREEN,
                ),
                radialShimmerEnabled = preferences.getBoolean(
                    ModulePreferences.KEY_RADIAL_SHIMMER_ENABLED,
                    ModulePreferences.DEFAULT_RADIAL_SHIMMER_ENABLED,
                ),
                radialShimmer = RadialShimmer.decode(
                    preferences.getString(ModulePreferences.KEY_RADIAL_SHIMMER, null),
                ),
                radialRadiusPercent = ModulePreferences.coerceRadialRadiusPercent(
                    preferences.getInt(
                        ModulePreferences.KEY_RADIAL_RADIUS_PERCENT,
                        ModulePreferences.DEFAULT_RADIAL_RADIUS_PERCENT,
                    ),
                ),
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
                // 接管横幅现在就是气泡通知的总闸；未迁移的旧数据按旧口径与一次。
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
                hiddenStatusIcons =
                    ModulePreferences.decodeStatusIcons(
                        preferences.getString(
                            ModulePreferences.KEY_HIDDEN_STATUS_ICONS,
                            null,
                        ),
                    ),
                statusScrollEnabled =
                    preferences.getBoolean(
                        ModulePreferences.KEY_STATUS_SCROLL_ENABLED,
                        ModulePreferences.DEFAULT_STATUS_SCROLL_ENABLED,
                    ),
                statusScrollRounds = ModulePreferences.coerceStatusScrollRounds(
                    preferences.getInt(
                        ModulePreferences.KEY_STATUS_SCROLL_ROUNDS,
                        ModulePreferences.DEFAULT_STATUS_SCROLL_ROUNDS,
                    ),
                ),
                statusScrollSpeed = ModulePreferences.coerceStatusScrollSpeed(
                    preferences.getInt(
                        ModulePreferences.KEY_STATUS_SCROLL_SPEED,
                        ModulePreferences.DEFAULT_STATUS_SCROLL_SPEED,
                    ),
                ),
                statusScrollExcluded = ModulePreferences.decodeBubbleKeys(
                    preferences.getString(ModulePreferences.KEY_STATUS_SCROLL_EXCLUDED, null),
                ),
                statusTickerDwellSeconds = ModulePreferences.coerceStatusTickerDwellSeconds(
                    preferences.getInt(
                        ModulePreferences.KEY_STATUS_TICKER_DWELL_SECONDS,
                        ModulePreferences.DEFAULT_STATUS_TICKER_DWELL_SECONDS,
                    ),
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
        }

    }
}

// ---- SharedPreferences 读写短扩展（仅本文件） ------------------------------
// 键名、默认值、类型与读写顺序仍由调用处逐条写明，这里只把 get/put 的重复样板收起来：
// 每个设置项的读写因此只剩「读哪个键、默认取什么」这一层。

private fun SharedPreferences.readBool(key: String, default: Boolean): Boolean =
    getBoolean(key, default)

private fun SharedPreferences.readInt(key: String, default: Int): Int =
    getInt(key, default)

private fun SharedPreferences.readString(key: String, default: String?): String? =
    getString(key, default)

private fun SharedPreferences.hasKey(key: String): Boolean = contains(key)

private fun SharedPreferences.Editor.writeBool(
    key: String,
    value: Boolean,
): SharedPreferences.Editor = putBoolean(key, value)

