package io.github.hoerire.free.config

/** 设置 App 与各 Hook 进程共用的配置协议：键名与类型一旦发布就不能再挪用。 */
internal object ModulePreferences {
    const val GROUP = "module_runtime"
    const val ACTION_PINNED_TARGETS_CHANGED =
        "io.github.hoerire.free.action.PINNED_TARGETS_CHANGED"

    /**
     * 设置页拖动「命中范围」滑条时的实时预览。
     *
     * 载荷是命中半径（dp，int，见 [EXTRA_RADIAL_HIT_RANGE_DP]），system_server 里的浮层
     * 协调器收到后把菜单以「仅展示」形态拉到当前界面底部角落，每格图标外再套一圈
     * 命中范围的虚线圆。广播只在拖动期间存在，抬手后发 [ACTION_RADIAL_PREVIEW_END]。
     */
    const val ACTION_RADIAL_PREVIEW = "io.github.hoerire.free.RADIAL_PREVIEW"

    /** 结束命中范围预览：浮层按现有的收起动画退场。 */
    const val ACTION_RADIAL_PREVIEW_END = "io.github.hoerire.free.RADIAL_PREVIEW_END"

    /** [ACTION_RADIAL_PREVIEW] 的载荷：命中半径（dp）。 */
    const val EXTRA_RADIAL_HIT_RANGE_DP = "radial_preview_hit_range_dp"

    /**
     * 启动标记：模块自己代发的启动（如更多面板里的快捷方式）不希望被改成小窗。
     *
     * 快捷方式指向应用内的具体页面，开成小窗会让流程变形；用显式标记而不是按组件猜，
     * 才不会误伤真正该开小窗的应用启动。
     */
    const val EXTRA_SKIP_ZOOM = "io.github.hoerire.free.extra.SKIP_ZOOM"

    /**
     * system_server → 侧边栏进程：最近任务（新的在前）。
     *
     * 侧边栏进程是普通应用 uid，拿不到 `getRecentTasks`；而 ColorOS 不把游戏写进
     * UsageStats（王者荣耀 7 天内 0 条 ACTIVITY_RESUMED），「最近」分组就会漏掉它。
     * 由 system_server 把最近任务顺序推过去，侧边栏只做合并。
     *
     * 每项是 `包名` 或 `包名#userId`：分身（u998/u999）与主应用包名相同，
     * 只用包名会在去重时并成一条，分身就再也进不了「最近」。
     */
    const val ACTION_RECENTS_SYNC = "io.github.hoerire.free.action.RECENTS_SYNC"
    const val EXTRA_RECENT_PACKAGES = "recent_packages"

    /** 侧边栏应用：接收上面的最近任务推送。 */
    const val SIDEBAR_PACKAGE = KnownPackages.SIDEBAR
    const val EXTRA_PINNED_TARGETS = "pinned_targets"
    const val EXTRA_PINS_SAVED = "pins_saved"
    const val EXTRA_MODULE_ENABLED = "module_enabled"
    const val KEY_MODULE_ENABLED = "enabled"

    /**
     * 设置快照的单调递增版本号。
     *
     * 每写一笔设置就 +1，随快照一起写盘、一起广播。接收方据此丢弃「比自己手里的更旧」的读数：
     * hook 进程里的远程偏好句柄偶尔读不到刚写进去的新值（见 [SettingsBridge] 的说明），
     * 兜底重读若不比对版本号，就会把广播刚推下来的新快照覆盖回旧值——表现为「开关改完过几秒又自己变回去」。
     */
    const val KEY_SETTINGS_REVISION = "settings_revision_v1"
    const val KEY_LEFT_CORNER_ENABLED = "corner_left_enabled"
    const val KEY_RIGHT_CORNER_ENABLED = "corner_right_enabled"
    const val KEY_CORNER_TRIGGER_RANGE_DP = "corner_trigger_range_dp"
    const val KEY_RADIAL_HIT_RANGE_DP = "radial_hit_range_dp"

    /**
     * 菜单展开 / 收回的动画时长（毫秒），由用户自己调。
     *
     * 默认值展开 380、收回 500。上限 1000 是「再长就等得难受」
     * 的经验值；下限 100 保证动画仍然可读——再短等于没有动画。
     *
     * 这两个时长同时驱动入场/退场的图标动画与背景效果（压暗的淡入淡出、模糊的渐变量）。
     */
    const val KEY_RADIAL_EXPAND_DURATION_MS = "radial_expand_duration_ms_v1"
    const val KEY_RADIAL_RETRACT_DURATION_MS = "radial_retract_duration_ms_v1"

    /**
     * 菜单背景的合并滑条：负值为黑色遮罩浓度，正值为系统模糊，0 为不处理背景。
     *
     * 两个方向共用同一条滑块：往左压暗，往右模糊，中间即原样透出背后内容。
     */
    const val KEY_BACKDROP_LEVEL = "backdrop_level"

    /** 分项时代的遮罩浓度与布尔模糊开关，合并后只用于迁移。 */
    const val LEGACY_KEY_SHADE_PERCENT = "shade_percent"
    const val LEGACY_KEY_RADIAL_BLUR_ENABLED = "radial_blur_enabled"


    /** 菜单图标的基准直径（dp）；第三方主题图标与「更多」圆盘都按它对齐。 */
    const val KEY_RADIAL_ICON_SIZE_DP = "radial_icon_size_dp"
    const val KEY_PINNED_TARGETS = "corner_targets_v2"
    /** 第二组菜单固定项：与 [KEY_PINNED_TARGETS] 各存各的，互不影响。 */
    const val KEY_PINNED_TARGETS_ALTERNATE = "corner_targets_alt_v1"
    /** 第二组生效位置（[RadialGroupSide.storedValue]）：默认不启用，两侧都用默认组。 */
    const val KEY_SECONDARY_GROUP_SIDE = "secondary_group_side_v1"
    const val KEY_CORNER_PINS = "corner_pins_v1"
    const val KEY_OUTSIDE_TAP_CLOSE_MODE = "outside_tap_close_mode_v1"
    const val KEY_HANDLE_SWIPE_UP_TO_MINI_ENABLED = "handle_swipe_up_to_mini_enabled"

    /**
     * 横条沉浸：小窗的底部横条与顶部三点、以及全面屏手势指示条，
     * 平时隐藏、触摸后重新显示（不占位、应用不下沉）。
     *
     * 与其他手势项一致，只受模块总开关约束。默认关闭：关掉后系统显隐完全按原厂处理。
     */
    const val KEY_EXTERNAL_HANDLE_ENABLED = "external_handle_enabled_v1"

    /**
     * 网速刷新：自己每秒采样（只算物理网卡），接管状态栏网速的数值与刷新频率。
     *
     * 不改原厂定时器，也不负责创建图标：原厂网速显示仍要用户在系统设置里打开。
     * 默认关闭，关闭时 getSpeedText 原样放行。
     */
    const val KEY_NET_SPEED_REFRESH = "net_speed_refresh_v1"

    /**
     * 通知图标单色：把应用自带的彩色小图标压成系统当前的通知图标颜色。
     *
     * 不自己判壁纸：颜色直接用系统已经为通知图标算好的 tint（亮页黑 / 暗页亮），
     * 系统变化时重新上色。默认关闭，用户可在「系统相关 → 状态图标」打开。
     */
    /** 旧版布尔开关，仅用于迁移到 [KEY_NOTIFICATION_ICON_STYLE]。 */
    const val KEY_MONO_NOTIFICATION_ICONS = "mono_notification_icons_v1"

    /**
     * 通知图标（状态栏小图标）：跟随系统 / 单色图标。
     *
     * 滚动通知左侧的图标也跟随这一项——滚动通知自己不再有独立的图标样式设置。
     */
    const val KEY_NOTIFICATION_ICON_STYLE = "notification_icon_style_v1"

    /**
     * 息屏显示（AOD）通知图标：跟随系统 / 单色图标。
     *
     * 与 [KEY_NOTIFICATION_ICON_STYLE] **完全独立**：那边只管状态栏，这里只管息屏显示。
     * 默认跟随系统，跟模块总开关走（关掉模块即恢复系统原样）。
     */
    const val KEY_AOD_ICON_STYLE = "aod_icon_style_v1"

    /**
     * 隐藏解锁：锁屏顶部的锁标识（上锁 / 解锁两种状态）都不显示。
     *
     * 只改可见性（INVISIBLE，保留布局），不撤布局参数、不改位置。
     */
    const val KEY_HIDE_LOCK_ICON = "hide_lock_icon_v1"

    /** 隐藏状态：锁屏页面下隐藏整条状态栏（只影响锁屏，普通应用的状态栏不动）。 */
    const val KEY_HIDE_KEYGUARD_STATUSBAR = "hide_keyguard_statusbar_v1"

    /**
     * 隐藏状态栏图标：逗号分隔的图标键（见 [StatusIconOption]）。
     *
     * 状态栏收起时隐藏选中的图标，下拉面板一展开就全部恢复；空串 = 全部显示。
     */
    const val KEY_HIDDEN_STATUS_ICONS = "hidden_status_icons_v1"

    const val KEY_PAUSE_IN_LANDSCAPE = "pause_in_landscape"
    const val KEY_PAUSE_IN_GAME_MODE = "pause_in_game_mode"

    /** 屏蔽键盘：输入法弹出时暂停菜单手势（默认关闭）。 */
    const val KEY_PAUSE_IN_KEYBOARD = "pause_in_keyboard_v1"
    const val KEY_VERBOSE_LOG = "verbose_log_enabled"
    const val KEY_BLACKLIST_PACKAGES = "foreground_blacklist_v1"

    /**
     * 「禁用浮窗」：这些应用不会被以任何形式的自由浮窗打开。
     *
     * 与 [KEY_BLACKLIST_PACKAGES] 不是同一个语义，键必须分开：黑名单管的是「暂停模块增强」
     * （菜单、窗外关闭等），这份只影响启动改写。
     */
    const val KEY_ZOOM_EXCLUDED_PACKAGES = "zoom_launch_excluded_v1"
    const val KEY_ZOOM_MAX_WINDOW_COUNT = "zoom_max_window_count"
    /** 贴边浮标同时保留的个数上限（设置项「贴边数量」）。 */
    const val KEY_FLOAT_HANDLE_MAX_COUNT = "float_handle_max_count"
    const val KEY_ZOOM_ALLOW_ANY_APP = "zoom_allow_any_app"
    /** 已退役的「轻量打开」总开关：仅用于升级后清掉残留值。 */
    const val LEGACY_KEY_ZOOM_INTERACTION_ENABLED = "zoom_interaction_enabled"
    /** 小窗跳转细分场景：通知中心点击、通知横幅、控制中心磁贴、应用互跳、侧边栏。 */
    const val KEY_ZOOM_LAUNCH_NOTICE = "zoom_launch_notice_v2"
    const val KEY_ZOOM_LAUNCH_HEADS_UP = "zoom_launch_heads_up_v2"
    const val KEY_ZOOM_LAUNCH_CONTROL_CENTER = "zoom_launch_control_center_v2"
    const val KEY_ZOOM_LAUNCH_INTER_APP = "zoom_launch_inter_app_v2"

    /**
     * 已退役的两个启动场景：登录授权（带回传的跨应用跳转）与应用分享（分享中转页）。
     *
     * 官方自己就会把这两类流程放进浮窗，模块再改写反而会打断回传链路；代码已删，
     * 只保留键名，用来在升级后清掉残留值。
     */
    const val LEGACY_KEY_ZOOM_LAUNCH_INTER_APP_RESULT = "zoom_launch_inter_app_result_v1"
    const val LEGACY_KEY_ZOOM_LAUNCH_SHARE_RELAY = "zoom_launch_share_relay_v1"

    /** 复制链接：复制链接弹窗与系统分发服务代发的 VIEW 启动。 */
    const val KEY_ZOOM_LAUNCH_CLIPBOARD = "zoom_launch_clipboard_v1"

    /**
     * 按场景排除：这些应用在该场景下保持系统原有启动方式，不改写为轻量小窗。
     *
     * 存成 `场景:包名` 每行一条；没有条目即该场景不排除任何应用（默认）。
     */
    const val KEY_ZOOM_SCENE_EXCLUDED = "zoom_scene_excluded_v1"

    /** 窗口超过数量限制时，自动关闭旧窗口而不是收成贴边浮标。 */
    const val KEY_AUTO_CLOSE_WINDOW = "auto_close_window_v1"
    const val DEFAULT_AUTO_CLOSE_WINDOW = false

    /**
     * 气泡点开小窗的时刻（Settings.Global 毫秒时间戳）。
     *
     * 点击气泡与系统真正创建小窗之间隔着一次跨进程调用，模块用这个时间窗告诉
     * system_server「这次启动是气泡来的」。
     */
    const val KEY_BUBBLE_OPEN_AT = "free_bubble_open_at"


    /** 最近任务：把当前处于小窗状态的任务从最近任务卡片里隐藏。 */
    const val KEY_HIDE_ZOOM_IN_RECENTS = "hide_zoom_in_recents_v1"
    const val DEFAULT_HIDE_ZOOM_IN_RECENTS = false

    /** 长按静音：长按迷你窗把该应用静音，再次长按恢复；普通小窗不响应。 */
    const val KEY_LONG_PRESS_MUTE = "mini_long_press_v1"
    const val DEFAULT_LONG_PRESS_MUTE = false

    /**
     * 返回手势·侧滑：边缘内滑开始返回手势后，手指**上滑或下拉**超过设定距离执行对应动作。
     *
     * 方向即动作，具体由 [KEY_PREDICTIVE_BACK_MODE] 决定：
     * 跟随系统 / 四个单向方案 / 两个双向方案。判据是方向 + 距离，没有时长：
     * 手指停多久都不会触发，停住期间滑回去就等于取消。
     *
     * 默认「跟随系统」（不接管），避免升级后行为突变。
     *
     * 旧版页面总闸「启用扩展」已移除，只保留键名用于写盘时清掉残留值。
     */
    const val LEGACY_KEY_PREDICTIVE_BACK_ENABLED = "predictive_back_enabled_v1"

    /** 侧滑方向提示：返回箭头随上滑/下拉倾斜；默认关闭，个别机型绘制异常时可整体停用。 */
    const val KEY_PREDICTIVE_BACK_TILT = "predictive_back_tilt_v1"
    const val DEFAULT_PREDICTIVE_BACK_TILT = false

    /**
     * 桌面支持：系统桌面（启动器前台、无返回目标）也能使用返回手势·侧滑，
     * 触发与应用内相同的方向动作；默认关闭，桌面行为保持原样。
     */
    const val KEY_PREDICTIVE_BACK_DESKTOP = "predictive_back_desktop_v1"
    const val DEFAULT_PREDICTIVE_BACK_DESKTOP = false

    /**
     * 桌面手势：桌面下快速上滑再折返下滑，打开「更多」面板。
     *
     * 沿用旧键 desktop_swipe_panel_v1（4.2 移除功能时未清理该键，旧用户的值原样复用）；
     * 默认关闭，与旧版一致。旧版还受已移除的「手势相关」页总闸约束，现在只跟模块总开关走。
     */
    const val KEY_DESKTOP_SWIPE_PANEL = "desktop_swipe_panel_v1"
    const val DEFAULT_DESKTOP_SWIPE_PANEL = false

    const val KEY_PREDICTIVE_BACK_MODE = "predictive_back_mode_v1"

    /**
     * 侧滑动作：跟随系统 / 四个单向动作 / 两个双向方案，见 [PredictiveBackMode]。
     *
     * 默认 [PredictiveBackMode.Disabled]（跟随系统）：不接管、不改写，用户主动选了动作才介入。
     */
    val DEFAULT_PREDICTIVE_BACK_MODE = PredictiveBackMode.Disabled

    /** 按时长/三选一动作时代的旧键：只用于写盘时清除残留。 */
    const val LEGACY_KEY_PREDICTIVE_BACK_ACTION = "predictive_back_action_v1"
    const val LEGACY_KEY_PREDICTIVE_BACK_HOLD_MS = "predictive_back_hold_ms_v1"

    /**
     * 触发用的滑动距离（dp）：边缘内滑后上滑或下拉超过这个距离才执行动作。
     *
     * 默认 50dp：现在竖向距离只从「拉出来之后」开始算，50dp 就是 50dp，
     * 手感比过去从手势起点累计时要直接；下限 16dp 保证还能和抖动分开，
     * 上限 200dp 让手上留有余量而不至于要拉满半屏。
     */
    const val KEY_PREDICTIVE_BACK_SWIPE_DISTANCE_DP = "predictive_back_swipe_distance_dp_v1"
    const val DEFAULT_PREDICTIVE_BACK_SWIPE_DISTANCE_DP = 50
    const val MIN_PREDICTIVE_BACK_SWIPE_DISTANCE_DP = 16
    const val MAX_PREDICTIVE_BACK_SWIPE_DISTANCE_DP = 200

    fun coercePredictiveBackSwipeDistanceDp(value: Int): Int =
        value.coerceIn(
            MIN_PREDICTIVE_BACK_SWIPE_DISTANCE_DP,
            MAX_PREDICTIVE_BACK_SWIPE_DISTANCE_DP,
        )

    /** 上滑：焦点应用在「全屏 ↔ 小窗」之间切换，由 SystemUI 在松手前发出。 */
    const val ACTION_PREDICTIVE_BACK_ZOOM =
        "io.github.hoerire.free.action.PREDICTIVE_BACK_ZOOM"

    /**
     * 「更多」面板里点中**当前前台应用**：侧边栏进程拦截原生启动，改请 system_server
     * 把前台任务原地切成小窗（原生路径会提示「该应用已打开」）。
     */
    const val ACTION_PANEL_SWITCH_ZOOM = "io.github.hoerire.free.action.PANEL_SWITCH_ZOOM"

    /** 「最近文件」：收起「更多」面板，让原生侧边栏自己弹面板（文件袋在那里）。 */
    const val ACTION_PANEL_OPEN_NATIVE = "io.github.hoerire.free.action.PANEL_OPEN_NATIVE"

    /** 面板打开那一刻的前台应用（system_server → 侧边栏进程）。 */
    const val ACTION_PANEL_FOCUS = "io.github.hoerire.free.action.PANEL_FOCUS"
    const val EXTRA_PANEL_FOCUS_PACKAGE = "panel_focus_package"

    /** 焦点任务所在用户：分身与主应用包名相同，只靠包名区分不了。 */
    const val EXTRA_PANEL_FOCUS_USER = "panel_focus_user"
    const val EXTRA_PANEL_SWITCH_ZOOM_PACKAGE = "panel_switch_zoom_package"

    /** 要切成小窗的那个实例所在用户。 */
    const val EXTRA_PANEL_SWITCH_ZOOM_USER = "panel_switch_zoom_user"

    /** 下拉：打开「更多」面板。 */
    const val ACTION_PREDICTIVE_BACK_MORE_PANEL =
        "io.github.hoerire.free.action.PREDICTIVE_BACK_MORE_PANEL"


    /**
     * 面板过滤：这些应用不出现在「更多」面板的列表里（收藏、最近、全部三处一起生效）。
     *
     * 只影响面板展示，不改动侧边栏自己的配置：面板数据由 [FavoriteGroupInjector] 在
     * 写入 adapter 前过滤（系统原生数据源下也会过滤原厂列表）。与
     * [KEY_BLACKLIST_PACKAGES]（暂停模块增强）和 [KEY_ZOOM_EXCLUDED_PACKAGES]（禁用浮窗）
     * 语义都不同，键必须分开。
     *
     * 沿用旧键名 panel_hidden_packages_v1：UI 改名为「面板过滤」但键不变，老用户名单不丢。
     */
    const val KEY_PANEL_HIDDEN_PACKAGES = "panel_hidden_packages_v1"

    /**
     * 「更多」面板的数据来源：系统原生 / 模块数据（默认模块数据，见 [PanelDataSource]）。
     *
     * 旧版本没有这个键：缺省读 [DEFAULT_PANEL_DATA_SOURCE]（模块数据），与升级前行为一致。
     */
    const val KEY_PANEL_DATA_SOURCE = "panel_data_source_v1"
    val DEFAULT_PANEL_DATA_SOURCE: PanelDataSource = PanelDataSource.ModuleData

    /** 横屏时小窗固定落在一侧；只在横屏生效，见 [LandscapeZoomSide]。 */
    const val KEY_ZOOM_LANDSCAPE_SIDE = "zoom_landscape_side_v1"

    /**
     * 自动贴边：这些应用在「回到桌面」时自动收成贴边浮标。
     *
     * 没有独立开关——名单为空就是关闭。只在回桌面这一下动作，切到其它应用不触发。
     */
    const val KEY_AUTO_DOCK_PACKAGES = "auto_dock_packages_v1"

    /** 打开面板时起手的位置：从哪一侧起手、按下的坐标（像素）。 */
    const val EXTRA_GESTURE_SIDE = "gesture_side_left"
    const val EXTRA_GESTURE_X = "gesture_x"
    const val EXTRA_GESTURE_Y = "gesture_y"


    /** 贴边挂机：收成贴边浮标后保持应用继续运行，不停止任务。 */
    const val KEY_FLOAT_KEEP_ALIVE = "float_keep_alive_v1"
    const val DEFAULT_FLOAT_KEEP_ALIVE = false

    /**
     * 贴边白条：贴边浮标收起时显示为白色胶囊竖条，而不是应用图标。
     *
     * 只换外观：点开仍走系统原来的展开/打开逻辑（单浮标直接打开，多浮标先展开图标列表）。
     */
    const val KEY_FLOAT_HANDLE_WHITE_BAR = "float_handle_white_bar_v1"
    const val DEFAULT_FLOAT_HANDLE_WHITE_BAR = false

    /**
     * 贴边白条的透明程度（百分比）：0 完全不透明，100 完全透明。
     *
     * 与白条开关绑定：白条关掉时不参与任何绘制。默认 50 与引入设置前的观感一致，
     * 升级后已开着白条的用户看不到变化。
     */
    const val KEY_FLOAT_HANDLE_WHITE_BAR_ALPHA = "float_handle_white_bar_alpha_v1"
    const val DEFAULT_FLOAT_HANDLE_WHITE_BAR_ALPHA = 50
    const val MIN_FLOAT_HANDLE_WHITE_BAR_ALPHA = 0
    const val MAX_FLOAT_HANDLE_WHITE_BAR_ALPHA = 100

    fun coerceFloatHandleWhiteBarAlpha(value: Int): Int =
        value.coerceIn(MIN_FLOAT_HANDLE_WHITE_BAR_ALPHA, MAX_FLOAT_HANDLE_WHITE_BAR_ALPHA)

    /** 白条的不透明度（0f–1f）：由透明程度换算，钩子直接写进浮标容器的 alpha。 */
    fun floatHandleWhiteBarOpacity(transparency: Int): Float =
        1f - coerceFloatHandleWhiteBarAlpha(transparency) / 100f

    /** 「禁用浮窗」默认屏蔽项的一次性迁移标记；写过一次设置后就不再自动补。 */
    const val KEY_ZOOM_EXCLUDED_LINKER_MIGRATED = "zoom_excluded_linker_migrated_v1"

    /**
     * 设备互联（OPPO 互联）包名。
     *
     * 它既没有启动入口、也不走系统通知，靠服务在后台代发启动，
     * 普通判定拦不住，因此默认放进「禁用浮窗」。
     */
    const val DEVICE_LINK_PACKAGE = "com.oplus.linker"


    /**
     * 灵动小窗总闸（默认开）。
     *
     * 关掉后整组小窗改写全部退出：启动改写、数量裁决、自动收窗、隐藏卡片、
     * 点窗外关闭、快速上滑转迷你、长按静音、解除限制。
     * **不含贴边浮标整组**（贴边挂机 / 贴边白条 / 自动贴边 / 贴边数量）：那一组是
     * 「收成浮标之后怎么活」，只跟模块总开关走，关掉本项不影响它。
     * 与其它同类模块同时装时，用它一次性让出这条链路，不必逐项去关。
     */
    const val KEY_ZOOM_INTERACTION_ENABLED = "zoom_interaction_enabled_v1"

    /**
     * 旧键：全局「自由拖拽」开关。**已删除，只在写盘时清掉**，不要重新读取——
     * 全局补白名单会随 provider 数放大 binder 载荷，部分机型/应用在 bind 阶段直接崩。
     */
    const val KEY_DRAG_UNLOCK = "drag_unlock_enabled_v1"

    /** 左右拖动：把小窗的左右边向外拉时变成全屏（系统默认只有下拉底部会变全屏）。 */
    const val KEY_EDGE_DRAG_FULLSCREEN = "edge_drag_fullscreen_v1"

    /** 内容拖拽：给这些应用补通用拖拽白名单（名单为空即关闭，不再默认全局生效）。 */
    const val KEY_DRAG_UNLOCK_PACKAGES = "drag_unlock_packages_v1"

    const val KEY_RADIAL_KEEP_OPEN = "radial_keep_open"

    /** 底角圆盘：隐藏最后一格「更多」入口，只保留应用格（最多 7 格）。 */
    const val KEY_RADIAL_HIDE_MORE = "radial_hide_more_v1"

    /**
     * 底角手势总开关（默认开）。
     *
     * 关掉后底角不再呼出菜单，monitor 一并拆掉、手势原样交回系统；
     * 已配置的应用、特效与尺寸全部保留，重新打开即可恢复。
     */
    const val KEY_RADIAL_INTERACTION_ENABLED = "radial_interaction_enabled_v1"

    /**
     * 流光特效：选中项外沿的白色光圈、星头与运动轨迹（一直在转的动效）。
     *
     * 选中反馈的其余部分（选中放大、外顶距离）在 [KEY_RADIAL_SHIMMER] 里，
     * 关掉本开关只停动效，几何反馈照旧。
     */
    const val KEY_RADIAL_SHIMMER_ENABLED = "radial_shimmer_enabled_v1"

    /** 选中流光的参数集合；存成一行分隔串，见 [RadialShimmer]。 */
    const val KEY_RADIAL_SHIMMER = "radial_shimmer_v1"

    /** 菜单半径（百分比）：左右两侧共用同一个值，同时放大或缩小。 */
    const val KEY_RADIAL_RADIUS_PERCENT = "radial_radius_percent_v1"

    // ---- 气泡通知 ----------------------------------------------------------
    //
    // 白名单分两组：主应用键是包名，分身键是 `包名#userId`。两组各自存盘，
    // 勾选互不牵连；匹配只看键，不做任何别名/目录推断。

    const val KEY_BUBBLE_ENABLED = "bubble_enabled_v1"

    /**
     * 「启用气泡」与「接管横幅」合并为一项后的一次性迁移标记。
     *
     * 合并前两个开关是「与」关系（总闸 × 接管横幅）；合并后只留接管横幅当总闸。
     * 未迁移时读到的值按旧口径「与」一次，迁移后再只看接管横幅——否则原本关着气泡的
     * 用户升级后会被「接管横幅默认开」带成自动开启。
     */
    const val KEY_BUBBLE_SWITCH_MERGED = "bubble_switch_merged_v1"
    const val KEY_BUBBLE_WHITELIST = "bubble_whitelist_v1"
    const val KEY_BUBBLE_CLONE_WHITELIST = "bubble_clone_whitelist_v1"
    const val KEY_BUBBLE_SIZE_PERCENT = "bubble_size_percent_v1"
    const val KEY_BUBBLE_ICON_PERCENT = "bubble_icon_percent_v1"
    const val KEY_BUBBLE_BADGE_PERCENT = "bubble_badge_percent_v1"
    const val KEY_BUBBLE_TIMEOUT_SECONDS = "bubble_timeout_seconds_v1"
    /**
     * 到点变暗留置。v2 把默认改成 false：到点默认「贴边收起」而不是原地变暗。
     * 旧的 v1 值不再读取，首次保存时清掉，避免升级用户继续停在变暗状态。
     */
    const val KEY_BUBBLE_DIM_ON_TIMEOUT = "bubble_dim_on_timeout_v2"
    const val LEGACY_KEY_BUBBLE_DIM_ON_TIMEOUT = "bubble_dim_on_timeout_v1"
    const val KEY_BUBBLE_PREVIEW_ENABLED = "bubble_preview_enabled_v1"
    const val KEY_BUBBLE_PREVIEW_SUPPRESS_BANNER = "bubble_preview_suppress_banner_v1"
    const val KEY_BUBBLE_PREVIEW_EDGE_ONLY = "bubble_preview_edge_only_v1"
    const val KEY_BUBBLE_PREVIEW_ALPHA = "bubble_preview_alpha_v1"
    const val KEY_BUBBLE_AUTO_DISMISS = "bubble_auto_dismiss_v1"
    /** 到点行为：true = 直接消失（不贴边、不变暗）。 */
    const val KEY_BUBBLE_DISMISS_ON_TIMEOUT = "bubble_dismiss_on_timeout_v1"
    /**
     * 只通知：气泡从出现起就不接收触摸，点按与拖动直接穿透到下层应用。
     *
     * 与三种到点行为互相独立——开启后气泡到点一律直接消失（见 BubbleCoordinator.timeoutFor），
     * 因为一颗点不掉、拖不走的残留气泡若还贴着边，就再也收不回去了。
     */
    const val KEY_BUBBLE_NOTICE_ONLY = "bubble_notice_only_v1"
    const val KEY_BUBBLE_MOTION_CONTINUOUS = "bubble_motion_continuous_v1"

    /** 状态栏滚动开关：独立于气泡总闸，可以只滚不出气泡。 */
    const val KEY_STATUS_SCROLL_ENABLED = "status_scroll_enabled_v1"
    const val KEY_STATUS_SCROLL_ROUNDS = "status_scroll_rounds_v1"
    /** 滚动速度（像素/秒）：恒定速度，不随文本长度变化。 */
    const val KEY_STATUS_SCROLL_SPEED = "status_scroll_speed_px_v1"
    /**
     * 滚动通知的过滤列表：表内应用的通知不进状态栏滚动。
     *
     * 键与气泡白名单同一套，读写复用 [decodeBubbleKeys] / [encodeBubbleKeys]：
     * 主应用是 `包名`，分身是 `包名#userId`——分身与主应用同包名，只能靠这一位区分。
     */
    const val KEY_STATUS_SCROLL_EXCLUDED = "status_scroll_excluded_v1"
    /**
     * 滚动通知左侧图标：跟随系统 / 单色图标。
     *
     * 单色走的是「系统相关 → 单色通知」同一套取图，但**不受它的开关影响**。
     */

    /**
     * 状态栏**短消息**的停留时长（秒）。
     *
     * 只对不滚动的短通知生效：长通知滚完就收，不受这个值影响。
     */
    const val KEY_STATUS_TICKER_DWELL_SECONDS = "status_ticker_dwell_seconds_v1"
    /**
     * 免打扰：三种场景下不出气泡与建议。
     *
     * - 当前应用：通知/建议指向正在使用的应用时没有信息增量；
     * - 游戏：全屏游戏里弹气泡会打断操作；
     * - 锁屏与息屏：锁屏上气泡被挡在后面，息屏时更不该有任何浮层。
     */
    const val KEY_BUBBLE_SKIP_FOREGROUND = "bubble_skip_foreground_v1"
    const val KEY_BUBBLE_SKIP_GAME = "bubble_skip_game_v1"
    const val KEY_BUBBLE_SKIP_LOCKED = "bubble_skip_locked_v1"

    /**
     * 来电通知：解锁时拦下**所有应用**的全屏来电通知，改用气泡呈现。
     *
     * **不受「气泡通知 → 应用范围」约束**：没加进白名单的应用（例如微信）也会出气泡，
     * 否则拦掉全屏后只剩响铃、没有任何提示。锁屏时不拦，保持系统原样。
     */
    const val KEY_TAKEOVER_FULLSCREEN = "takeover_fullscreen_v1"

    // ---- 即时建议 ----------------------------------------------------------
    const val KEY_SUGGESTIONS_ENABLED = "suggestions_enabled_v1"
    const val KEY_SUGGESTION_FLASHLIGHT = "suggestion_flashlight_v1"
    const val KEY_SUGGESTION_MUSIC = "suggestion_music_v1"
    const val KEY_SUGGESTION_APP_INSTALL = "suggestion_app_install_v1"
    /** 剪贴板建议默认关闭：涉及读取剪贴板，由用户主动开启。 */
    const val KEY_SUGGESTION_CLIPBOARD = "suggestion_clipboard_v1"
    /** 常亮建议：屏幕即将休眠时建议保持常亮。 */
    const val KEY_SUGGESTION_KEEP_AWAKE = "suggestion_keep_awake_v1"
    /** 文件保存建议：保存文件后建议用 MT管理器打开所在目录；默认关闭。 */
    const val KEY_SUGGESTION_FILE_SAVE = "suggestion_file_save_v1"

    /**
     * system_server → SystemUI：屏幕正处于「连续变暗、即将休眠」的状态。
     *
     * 写进 `Settings.Global`：1 = 正在连续变暗，0 = 已回到常亮。只做一件事——
     * 告诉 SystemUI 该弹「保持常亮」气泡了；SystemUI 侧按固定间隔轮询该标志，
     * 并要求它连续保持一段时间才真的弹（视频播放时的瞬时抖动不算）。
     */
    const val KEY_PRE_SLEEP_ARMED = "free_pre_sleep_armed"

    /**
     * system_server → SystemUI：分身通知的深链 Intent 短命缓存。
     *
     * 分身通知的 `contentIntent` 是不透明的 PendingIntent，直接发送只会按它的签发用户
     * 落到主应用；要进分身的聊天页，必须拿到原始 Intent 后在目标用户上下文里重建再发送。
     * 记录由 system_server 在通知入库时捕获、SystemUI 在点气泡时读取，
     * 格式见 `bubble/CloneDeepLinkStore.kt`。
     */
    const val KEY_CLONE_DEEP_LINK = "free_bubble_clone_deep_link"

    /** system_server → SystemUI：剪贴板分类结果（即时建议）。 */
    const val ACTION_CLIPBOARD_SUGGESTION =
        "io.github.hoerire.free.action.CLIPBOARD_SUGGESTION"
    const val EXTRA_CLIP_KINDS = "clip_kinds"
    const val EXTRA_CLIP_VALUES = "clip_values"
    const val EXTRA_CLIP_DISPLAYS = "clip_displays"
    const val EXTRA_CLIP_APPS = "clip_apps"

    /** 媒体存储进程 → SystemUI：私有目录文件保存完成（即时建议 - 文件保存）。 */
    const val ACTION_FILE_SAVE_SUGGESTION =
        "io.github.hoerire.free.action.FILE_SAVE_SUGGESTION"
    const val EXTRA_FILE_SAVE_PATH = "file_save_path"

    /** SystemUI → system_server：以 system_server 身份拉起 MT 并传递文件路径（规避 file:// 暴露限制）。 */
    const val ACTION_MT_OPEN_PATH = "io.github.hoerire.free.action.MT_OPEN_PATH"
    const val EXTRA_MT_PACKAGE = "mt_package"
    const val EXTRA_MT_FILE_PATH = "mt_file_path"

    const val DEFAULT_BUBBLE_ENABLED = false
    const val DEFAULT_BUBBLE_SIZE_PERCENT = 100
    const val MIN_BUBBLE_SIZE_PERCENT = 60
    const val MAX_BUBBLE_SIZE_PERCENT = 140
    const val DEFAULT_BUBBLE_ICON_PERCENT = 100
    const val MIN_BUBBLE_ICON_PERCENT = 60
    const val MAX_BUBBLE_ICON_PERCENT = 150
    const val DEFAULT_BUBBLE_BADGE_PERCENT = 100
    const val MIN_BUBBLE_BADGE_PERCENT = 50
    const val MAX_BUBBLE_BADGE_PERCENT = 180
    const val DEFAULT_BUBBLE_TIMEOUT_SECONDS = 7
    const val MIN_BUBBLE_TIMEOUT_SECONDS = 3
    const val MAX_BUBBLE_TIMEOUT_SECONDS = 60
    const val DEFAULT_BUBBLE_DIM_ON_TIMEOUT = false
    const val DEFAULT_BUBBLE_PREVIEW_ENABLED = true
    const val DEFAULT_BUBBLE_PREVIEW_SUPPRESS_BANNER = true
    const val DEFAULT_BUBBLE_PREVIEW_EDGE_ONLY = false
    const val DEFAULT_BUBBLE_PREVIEW_ALPHA = 88
    const val MIN_BUBBLE_PREVIEW_ALPHA = 35
    const val MAX_BUBBLE_PREVIEW_ALPHA = 100
    const val DEFAULT_BUBBLE_AUTO_DISMISS = true
    const val DEFAULT_BUBBLE_DISMISS_ON_TIMEOUT = false
    const val DEFAULT_BUBBLE_NOTICE_ONLY = false
    const val DEFAULT_BUBBLE_MOTION_CONTINUOUS = true
    const val DEFAULT_STATUS_SCROLL_ENABLED = false
    const val DEFAULT_STATUS_SCROLL_ROUNDS = 1
    /** 默认跟随系统：不改变现有观感。 */

    const val DEFAULT_SUGGESTIONS_ENABLED = false
    const val DEFAULT_SUGGESTION_FLASHLIGHT = true
    const val DEFAULT_SUGGESTION_MUSIC = true
    const val DEFAULT_SUGGESTION_APP_INSTALL = true
    const val DEFAULT_SUGGESTION_CLIPBOARD = false
    const val DEFAULT_SUGGESTION_KEEP_AWAKE = false
    const val DEFAULT_SUGGESTION_FILE_SAVE = false

    const val DEFAULT_BUBBLE_SKIP_FOREGROUND = true
    const val DEFAULT_BUBBLE_SKIP_GAME = true
    const val DEFAULT_BUBBLE_SKIP_LOCKED = true
    const val DEFAULT_TAKEOVER_FULLSCREEN = false
    const val MIN_STATUS_SCROLL_ROUNDS = 1
    const val MAX_STATUS_SCROLL_ROUNDS = 5
    /**
     * 滚动速度区间（px/s）：恒定速度，与文本长度无关。
     * 默认 150px/s 大约是每秒 8 个汉字，长通知也不会滚太久；
     * 下限 100 适合慢慢读，上限 500 给习惯快读的人。
     */
    const val DEFAULT_STATUS_SCROLL_SPEED = 150
    const val MIN_STATUS_SCROLL_SPEED = 100
    const val MAX_STATUS_SCROLL_SPEED = 500

    /** 短消息停留时长区间（秒）：默认沿用一直以来的 5 秒。 */
    const val DEFAULT_STATUS_TICKER_DWELL_SECONDS = 5
    const val MIN_STATUS_TICKER_DWELL_SECONDS = 1
    const val MAX_STATUS_TICKER_DWELL_SECONDS = 15
    private const val MAX_BUBBLE_WHITELIST = 200

    fun coerceBubbleSizePercent(value: Int): Int =
        value.coerceIn(MIN_BUBBLE_SIZE_PERCENT, MAX_BUBBLE_SIZE_PERCENT)

    fun coerceBubbleIconPercent(value: Int): Int =
        value.coerceIn(MIN_BUBBLE_ICON_PERCENT, MAX_BUBBLE_ICON_PERCENT)

    fun coerceBubbleBadgePercent(value: Int): Int =
        value.coerceIn(MIN_BUBBLE_BADGE_PERCENT, MAX_BUBBLE_BADGE_PERCENT)

    fun coerceBubbleTimeoutSeconds(value: Int): Int =
        value.coerceIn(MIN_BUBBLE_TIMEOUT_SECONDS, MAX_BUBBLE_TIMEOUT_SECONDS)

    fun coerceBubblePreviewAlpha(value: Int): Int =
        value.coerceIn(MIN_BUBBLE_PREVIEW_ALPHA, MAX_BUBBLE_PREVIEW_ALPHA)

    fun coerceStatusScrollRounds(value: Int): Int =
        value.coerceIn(MIN_STATUS_SCROLL_ROUNDS, MAX_STATUS_SCROLL_ROUNDS)

    fun coerceStatusScrollSpeed(value: Int): Int =
        value.coerceIn(MIN_STATUS_SCROLL_SPEED, MAX_STATUS_SCROLL_SPEED)

    fun coerceStatusTickerDwellSeconds(value: Int): Int =
        value.coerceIn(MIN_STATUS_TICKER_DWELL_SECONDS, MAX_STATUS_TICKER_DWELL_SECONDS)

    /** 隐藏图标名单：逗号分隔、去重、忽略未知键。 */
    fun decodeStatusIcons(raw: String?): List<String> =
        raw.orEmpty()
            .split(',')
            .map { it.trim() }
            .filter { StatusIconOption.ofKey(it) != null }
            .distinct()

    fun encodeStatusIcons(keys: List<String>): String =
        keys.map { it.trim() }
            .filter { StatusIconOption.ofKey(it) != null }
            .distinct()
            .joinToString(",")

    /**
     * 气泡白名单键：包名，或 `包名#userId`。
     *
     * 解析与编码只在这里做一次，UI 和 hook 都调它，避免两边各拼一份字符串。
     */
    fun decodeBubbleKeys(raw: String?): List<String> =
        raw.orEmpty()
            .lineSequence()
            .map { it.trim() }
            .filter { BUBBLE_KEY_PATTERN.matches(it) }
            .distinct()
            .take(MAX_BUBBLE_WHITELIST)
            .toList()

    fun encodeBubbleKeys(keys: List<String>): String =
        keys.filter { BUBBLE_KEY_PATTERN.matches(it) }
            .distinct()
            .take(MAX_BUBBLE_WHITELIST)
            .joinToString("\n")

    private val BUBBLE_KEY_PATTERN = Regex("[A-Za-z_][A-Za-z0-9_]*(?:\\.[A-Za-z_][A-Za-z0-9_]*)+(?:#[1-9][0-9]{0,5})?")

    const val DEFAULT_ENABLED = false
    const val DEFAULT_CORNER_ENABLED = true
    const val DEFAULT_CORNER_TRIGGER_RANGE_DP = 84
    const val DEFAULT_RADIAL_HIT_RANGE_DP = 100
    const val DEFAULT_RADIAL_ICON_SIZE_DP = 44
    const val MIN_RADIAL_ICON_SIZE_DP = 32
    const val MAX_RADIAL_ICON_SIZE_DP = 56

    /** 菜单展开/收回时长：默认与引入设置之前的固定值一致，升级后观感不变。 */
    const val DEFAULT_RADIAL_EXPAND_DURATION_MS = 380
    const val DEFAULT_RADIAL_RETRACT_DURATION_MS = 500
    const val MIN_RADIAL_DURATION_MS = 100
    const val MAX_RADIAL_DURATION_MS = 1000

    val DEFAULT_OUTSIDE_TAP_CLOSE_MODE = OutsideTapCloseMode.Disabled
    const val DEFAULT_HANDLE_SWIPE_UP_TO_MINI_ENABLED = false
    const val DEFAULT_EXTERNAL_HANDLE_ENABLED = false
    const val DEFAULT_NET_SPEED_REFRESH = false
    const val DEFAULT_MONO_NOTIFICATION_ICONS = false
    val DEFAULT_NOTIFICATION_ICON_STYLE = StatusTickerIconMode.FollowSystem
    val DEFAULT_AOD_ICON_STYLE = StatusTickerIconMode.FollowSystem
    const val DEFAULT_HIDE_LOCK_ICON = false
    const val DEFAULT_HIDE_KEYGUARD_STATUSBAR = false
    const val DEFAULT_PAUSE_IN_LANDSCAPE = true
    const val DEFAULT_PAUSE_IN_GAME_MODE = true
    const val DEFAULT_PAUSE_IN_KEYBOARD = false
    const val DEFAULT_VERBOSE_LOG = false
    /** 默认不处理背景：呼出菜单时既不压暗也不模糊。 */
    const val DEFAULT_BACKDROP_LEVEL = 0
    const val MIN_BACKDROP_LEVEL = -100
    const val MAX_BACKDROP_LEVEL = 100
    /** 滑条正值满格对应的模糊半径（dp）。 */
    const val MAX_RADIAL_BLUR_DP = 100
    /** 布尔开关时代开着模糊的机器迁移到的程度：对应上一版固定半径 24dp。 */
    const val LEGACY_BLUR_LEVEL = 24

    const val DEFAULT_ZOOM_MAX_WINDOW_COUNT = 1
    const val MIN_ZOOM_MAX_WINDOW_COUNT = 1
    /** 上限 12：再多窗口在手机上已无法同时看清，但放开到 12 不增加任何栈内风险。 */
    const val MAX_ZOOM_MAX_WINDOW_COUNT = 12
    /** 贴边数量：系统手机默认 2 个，只放大不缩小，上限 12。 */
    const val DEFAULT_FLOAT_HANDLE_MAX_COUNT = 2
    const val MIN_FLOAT_HANDLE_MAX_COUNT = 2
    const val MAX_FLOAT_HANDLE_MAX_COUNT = 12
    const val DEFAULT_ZOOM_ALLOW_ANY_APP = false

    /** 左右拖动默认关闭：属于增强交互，用户主动打开才接管。 */
    const val DEFAULT_EDGE_DRAG_FULLSCREEN = false
    const val DEFAULT_RADIAL_KEEP_OPEN = false
    const val DEFAULT_RADIAL_HIDE_MORE = false
    /** 底角手势默认开启：不想要菜单的用户在设置里关掉即可。 */
    const val DEFAULT_RADIAL_INTERACTION_ENABLED = true
    /** 灵动小窗默认开启：与其它同类模块冲突时由用户主动关掉。 */
    const val DEFAULT_ZOOM_INTERACTION_ENABLED = true
    const val DEFAULT_RADIAL_SHIMMER_ENABLED = false
    /**
     * 菜单最多能放几个应用（收藏上限同值）。须定义在引用它的常量之前。
     *
     * 菜单里还有一个常驻的「更多」格，所以实际槽位是 [MAX_PINNED_APPS] + 1，
     * 最多 8 格；`RadialIconGeometry` 按槽位数反推最小半径，保证不互相贴住。
     */
    const val MAX_PINNED_APPS = 7
    const val MIN_CORNER_TRIGGER_RANGE_DP = 24
    const val MAX_CORNER_TRIGGER_RANGE_DP = 160
    const val MIN_RADIAL_HIT_RANGE_DP = 40
    /**
     * 上限 220：图标圆心在半径 242 基准 dp 的圆弧上，命中半径到这个量级
     * 才能一直覆盖到屏幕直角本身；再大也不会有新的覆盖区域。
     */
    const val MAX_RADIAL_HIT_RANGE_DP = 220

    /** 菜单半径的允许区间与默认值（百分比，100 为基准半径）。 */
    const val MIN_RADIAL_RADIUS_PERCENT = 70
    const val MAX_RADIAL_RADIUS_PERCENT = 140
    const val DEFAULT_RADIAL_RADIUS_PERCENT = 100

    fun coerceRadialRadiusPercent(value: Int): Int =
        value.coerceIn(MIN_RADIAL_RADIUS_PERCENT, MAX_RADIAL_RADIUS_PERCENT)

    fun coerceCornerTriggerRangeDp(value: Int): Int =
        value.coerceIn(MIN_CORNER_TRIGGER_RANGE_DP, MAX_CORNER_TRIGGER_RANGE_DP)

    fun coerceRadialHitRangeDp(value: Int): Int =
        value.coerceIn(MIN_RADIAL_HIT_RANGE_DP, MAX_RADIAL_HIT_RANGE_DP)

    fun coerceRadialIconSizeDp(value: Int): Int =
        value.coerceIn(MIN_RADIAL_ICON_SIZE_DP, MAX_RADIAL_ICON_SIZE_DP)

    fun coerceRadialExpandDurationMs(value: Int): Int =
        value.coerceIn(MIN_RADIAL_DURATION_MS, MAX_RADIAL_DURATION_MS)

    fun coerceRadialRetractDurationMs(value: Int): Int =
        value.coerceIn(MIN_RADIAL_DURATION_MS, MAX_RADIAL_DURATION_MS)

    fun coerceFloatHandleMaxCount(value: Int): Int =
        value.coerceIn(MIN_FLOAT_HANDLE_MAX_COUNT, MAX_FLOAT_HANDLE_MAX_COUNT)

    fun coerceZoomMaxWindowCount(value: Int): Int =
        value.coerceIn(MIN_ZOOM_MAX_WINDOW_COUNT, MAX_ZOOM_MAX_WINDOW_COUNT)

    fun coerceBackdropLevel(value: Int): Int =
        value.coerceIn(MIN_BACKDROP_LEVEL, MAX_BACKDROP_LEVEL)

    /** 遮罩不透明度（0–1）：只有滑条的负值部分参与压暗。 */
    fun backdropShadeAlpha(level: Int): Float =
        (-coerceBackdropLevel(level).coerceAtMost(0)).toFloat() / -MIN_BACKDROP_LEVEL

    /** 模糊半径（dp）：只有滑条的正值部分参与模糊。 */
    fun backdropBlurDp(level: Int): Int =
        coerceBackdropLevel(level).coerceAtLeast(0) * MAX_RADIAL_BLUR_DP / MAX_BACKDROP_LEVEL


    /**
     * 按场景排除名单：`场景:包名` 每行一条。
     *
     * 未知场景、非法包名与重复项直接忽略；每个场景最多保留 200 条，与其它名单一致。
     */
    fun decodeZoomSceneExcluded(raw: String?): Map<ZoomScenario, List<String>> =
        raw.orEmpty()
            .lineSequence()
            .map { it.trim() }
            .mapNotNull { line ->
                val separator = line.indexOf(':')
                if (separator <= 0) return@mapNotNull null
                val scenario = ZoomScenario.entries.firstOrNull { it.storedValue == line.substring(0, separator) }
                    ?: return@mapNotNull null
                val packageName = line.substring(separator + 1)
                if (!PACKAGE_PATTERN.matches(packageName)) return@mapNotNull null
                scenario to packageName
            }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, packages) -> packages.distinct().take(MAX_BLACKLIST_PACKAGES) }

    /** 编码按场景固定顺序输出，同样的配置写出同样的字符串，便于比较与排查。 */
    fun encodeZoomSceneExcluded(excluded: Map<ZoomScenario, List<String>>): String =
        ZoomScenario.entries
            .flatMap { scenario ->
                excluded[scenario].orEmpty()
                    .filter { PACKAGE_PATTERN.matches(it) }
                    .distinct()
                    .take(MAX_BLACKLIST_PACKAGES)
                    .map { scenario.storedValue + ":" + it }
            }
            .joinToString("\n")

    /** 黑名单包名：换行分隔，逐条校验，最多 200 条。 */
    fun decodePackages(raw: String?): List<String> =
        raw.orEmpty()
            .lineSequence()
            .map { it.trim() }
            .filter { PACKAGE_PATTERN.matches(it) }
            .distinct()
            .take(MAX_BLACKLIST_PACKAGES)
            .toList()

    fun encodePackages(packages: List<String>): String =
        packages
            .filter { PACKAGE_PATTERN.matches(it) }
            .distinct()
            .take(MAX_BLACKLIST_PACKAGES)
            .joinToString("\n")

    private val PACKAGE_PATTERN = Regex("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)+")
    private const val MAX_BLACKLIST_PACKAGES = 200
}
