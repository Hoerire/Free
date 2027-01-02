package io.github.hoerire.free.config

import android.app.Notification
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.SharedPreferences
import java.util.Base64

/**
 * 通话类通知与启动的特判。
 *
 * 通话界面（voip / incall 类 Activity）不参与小窗改写；不在 ActivityStarter 拦截主动拨号。
 * 通话通知也不参与分身深链捕获。来电接管是独立选项，由 SystemUI 判断新通知：
 * 只有开启「来电通知」、确认已解锁且来源为第三方应用时，才接管符合条件的非汇总通话。
 * 全屏提示、横幅与气泡使用相同的准入规则；无法确认时保留系统提示。
 *
 * 通话识别依据类别或渠道，不要求通知带有 fullScreenIntent。
 */
internal object CallNotificationGuard {
    /** 是否为通话邀请通知：category=call，或走 voip 通道。 */
    fun isCallNotification(notification: Notification?): Boolean {
        if (notification == null) return false
        if (notification.category == Notification.CATEGORY_CALL) return true
        val channel = notification.channelId ?: return false
        return channel.contains("voip", ignoreCase = true)
    }

    /**
     * 是否由模块接管通话类通知/全屏拉起。
     *
     * 只接管**第三方应用**：系统来电（telecom / dialer / incallui）与系统应用一律保持原样，
     * 全屏拉起和气泡呈现两处都用这一个判据，避免一边放行、另一边又建气泡。
     */
    fun shouldTakeOver(context: Context?, packageName: String?): Boolean {
        if (context == null || packageName.isNullOrEmpty()) return false
        if (packageName in SYSTEM_KEEP) return false
        return runCatching {
            val flags = context.packageManager.getApplicationInfo(packageName, 0).flags
            (flags and ApplicationInfo.FLAG_SYSTEM) == 0
        }.getOrDefault(false)
    }

    private val SYSTEM_KEEP =
        setOf(
            "com.android.server.telecom",
            "com.android.phone",
            "com.android.incallui",
            "com.android.dialer",
            "com.google.android.dialer",
            "com.android.settings",
            KnownPackages.SYSTEM_UI,
            "com.android.deskclock",
            "com.coloros.alarmclock",
            "com.oplus.alarmclock",
            "android",
        )

    /** 启动目标是否为通话界面（voip / incall 类 Activity）。 */
    fun isCallActivity(intent: Intent?): Boolean {
        val className = intent?.component?.className ?: return false
        return className.contains("voip", ignoreCase = true) ||
            className.contains("incall", ignoreCase = true)
    }
}

/**
 * 关于页「更新记录」的内容：只保留 4.2 及之后的版本。
 *
 * 只放**已发布**的版本：发版时在 [ENTRIES] 顶部加一条 [Entry]，条目文案与仓库根目录的
 * CHANGELOG.md 保持一致（未发布的改动先只写进 CHANGELOG.md）。界面见 `ui/screen/system/SystemScreens.kt`。
 */
internal object Changelog {
    data class Entry(val version: String, val groups: List<Group>)

    /** 一个版本里的一个分组；[title] 为空表示该版本不分组。 */
    data class Group(val title: String?, val items: List<String>)

    private fun flat(vararg items: String): List<Group> = listOf(Group(null, items.toList()))

    val ENTRIES: List<Entry> =
        listOf(
            Entry(
                "5.0",
                listOf(
                    Group(
                        "优化",
                        listOf(
                            "新年新气象，祝大家新年快乐",
                            "UI 焕新，采用 ColorOS 17 系统设置风格",
                            "优化后台管理面板显示效果，新增后台占用信息展示",
                        ),
                    ),
                ),
            ),
            Entry(
                "4.3.7",
                listOf(
                    Group(
                        "新增",
                        listOf(
                            "关闭小窗新增「贴边浮标」：单击窗外收成贴边浮标，快速上滑自动关闭并置灰",
                            "后台管理点开卡片统一按自由浮窗打开",
                        ),
                    ),
                    Group(
                        "变更",
                        listOf(
                            "「挂机管理」改名「后台管理」、「贴边挂机」改名「后台挂机」、「桌面支持」改名「桌面返回」、「手势相关」改名「系统手势」、「首页」改名「主页」",
                            "手势横条移至「系统手势」页底部；小窗手势（快速上滑、左右拖动、关闭方式）移至「系统手势」页；移除「长按静音」；关闭小窗各选项增加简短说明；界面取消装饰性分隔线",
                            "后台管理实时画面与保活依赖后台挂机；更多面板取消版本限制；底角手势支持 ColorOS 15+",
                            "二级页面不再支持左右滑动",
                        ),
                    ),
                    Group(
                        "优化",
                        listOf(
                            "手势横条连续轻击等待动画结束后再切换，四态切换更顺滑",
                            "界面 UI 调整：优化设置页入口与分组布局",
                            "自研纯 Kotlin DEX 查询引擎替换旧方案，移除原生库依赖",
                        ),
                    ),
                    Group(
                        "修复",
                        listOf(
                            "修复手势横条快速连点闪烁或需要多次点击",
                            "修复关闭后台挂机后仍被保活、开启后台挂机后点开贴边应用无法操作",
                            "修复后台管理预览尖角/模糊/残影，以及迷你窗收贴边后仍按迷你窗打开",
                        ),
                    ),
                ),
            ),
            Entry(
                "4.3.6",
                listOf(
                    Group(
                        "新增",
                        listOf(
                            "后台管理（ColorOS 17+）：贴边浮标页新增「后台管理」开关，点按收起态贴边浮标会弹出无标题的系统风格收纳面板，采用局部毛玻璃背景（不可用时自动回退磨砂）并保证预览区域清晰；实时显示后台与贴边应用画面（优先跟随屏幕刷新率，异常时自动回退），点卡片切换前台后自动收起，点面板外或返回也会收起，面板不抢桌面/输入法焦点；面板显示时自动隐藏贴边白条、收起后恢复，无内容时不显示白条；底部「清除」将应用退回后台保留热启动并停止视频/短剧后台播放，卡片三点菜单保留静音与真正关闭",
                            "手势横条（ColorOS 17+）：「系统相关」新增「手势横条」设置页，提供「沉浸」（隐藏全面屏手势横条与小窗横条，触摸时恢复）与「轻击」两个选项；轻击可选跟随系统、自由浮窗或贴边浮标，选「自由浮窗」时连续轻击可按 全屏 → 自由浮窗 → 迷你窗 → 贴边浮标 四态依次切换，选「贴边浮标」时先回到桌面再收窗；并优化了转场节奏与连续轻击排队，切换更稳定顺滑",
                        ),
                    ),
                    Group(
                        "优化",
                        listOf(
                            "界面系统风格统一：设置页、二级页、开关/滑条/列表行、卡片、对话框、更新弹窗、更新记录页与协议页统一为 ColorOS 系统风格（中性表面、圆角卡片、细分隔线、紧凑字号与系统蓝强调色）",
                            "功能精简与版本门槛：移除自动贴边，保留手势横条轻击「贴边浮标」手动贴边；移除底角手势菜单中「当前应用变自由浮窗/迷你窗」与更多面板中「当前应用变小窗」入口；后台管理与系统手势功能（底角手势、手势横条、返回手势、桌面手势、桌面返回、更多面板）仅支持 ColorOS 17 及以上，低版本自动置灰并停用相关功能；后台挂机、贴边白条、贴边数量等非手势能力保持原有版本门槛",
                        ),
                    ),
                ),
            ),
            Entry(
                "4.3.5",
                flat("修复部分已知问题"),
            ),
            Entry(
                "4.3.4",
                listOf(
                    Group(
                        "优化",
                        listOf(
                            "灵动通知胶囊显示优化：采用透明无边框外观，图标与文字间距更紧凑、高度一致，并随状态栏亮暗自动切换前景色；优化胶囊布局与状态栏时钟避让",
                        ),
                    ),
                    Group(
                        "变更",
                        listOf(
                            "通知相关设置集中到「通知中心」：通知图标、息屏锁屏、气泡通知移入通知中心，并精简页面层级与入口顺序",
                            "悬浮底栏四个顶层页面按系统返回改为回到桌面，保留后台任务与页面状态",
                            "气泡通知可与滚动通知或灵动通知同时开启；开启任一显示方式时自动关闭气泡通知的内容浮层",
                        ),
                    ),
                    Group(
                        "修复",
                        listOf(
                            "修复开启「隐藏状态栏图标」中的「信号」后，部分机型或系统版本蜂窝信号未被隐藏、仍显示并导致状态栏图标补位错位的问题",
                            "修正过滤列表说明：过滤列表仅过滤滚动通知和灵动通知",
                        ),
                    ),
                ),
            ),
            Entry(
                "4.3.3",
                listOf(
                    Group(
                        "变更",
                        listOf(
                            "「滚动通知」页改名「通知中心」，原「接管通知」开关改名「滚动通知」",
                            "「滚动通知」的长消息先静止显示「停留时长」，再从开头向左滚动一遍，滚完直接收起，移除「滚动轮数」滑条",
                            "「通知中心」页「停留时长」对短消息和长消息都生效（1–15 秒，默认 3 秒）",
                            "保存文件建议不再把文件路径复制到剪贴板；用户协议相应更新，升级后需重新同意一次",
                            "滚动通知、灵动通知与气泡通知的内容浮层三选一：选中任意一项后其余两项置灰不可开启",
                        ),
                    ),
                    Group(
                        "新增",
                        listOf(
                            "通知中心新增「灵动通知」显示方式（仅限 ColorOS 17）：通知以状态栏胶囊显示，替代滚动显示",
                            "剪贴板建议对外语文本追加「翻译」气泡，点击直达系统翻译面板",
                        ),
                    ),
                    Group(
                        "修复",
                        listOf(
                            "底角手势统一按会话门禁决定是否抢流：键盘、排除列表与关键系统界面等拒绝场景和菜单/「更多」面板在屏时不再抢流；入场展开未完成前，松手落在终态命中格内可正常提交；「更多」面板会话忙或打开失败时正常收掉菜单；移除 ColorOS 17 上不承担功能的旧 SystemUI 抢流通道",
                            "修复开启「锁屏息屏」免打扰时，手电筒建议在锁屏或息屏后消失、解锁后无法找回的问题",
                            "修复复制长文本不出搜索建议气泡的问题：超长文本截取开头作为搜索词",
                            "诊断模式不再限速丢行，开启期间显示一条常驻通知并保持日志在应用退到后台后继续记录，关闭后自动停止",
                        ),
                    ),
                ),
            ),
            Entry(
                "4.3.2",
                listOf(
                    Group(
                        "优化",
                        listOf(
                            "优化即时建议里面的保存文件气泡显示效果，按文件类型显示图标",
                        ),
                    ),
                ),
            ),
            Entry(
                "4.3.1",
                listOf(
                    Group(
                        "变更",
                        listOf(
                            "设置页整理：移除「灵动通知」顶层标签，滚动通知与气泡通知移入「系统相关」下的两个二级页",
                            "底角手势设置页整理：新增「识别范围」与「场景屏蔽」二级页，" +
                                "触发范围与命中范围归入「识别范围」，横屏模式、游戏模式与屏蔽键盘归入「场景屏蔽」",
                        ),
                    ),
                    Group(
                        "修复",
                        listOf(
                            "修复小窗开启窗外点击关闭后，收起键盘瞬间点击仍会穿透到下层应用的问题：" +
                                "触摸区不再挖除键盘区域，改由输入法窗口层级优先接收键盘区域内的点击，" +
                                "输入法完全收起后立即恢复窗外点击关闭",
                        ),
                    ),
                    Group(
                        "优化",
                        listOf(
                            "单色通知图标：新增高德地图纸飞机图标，按包名固定为描摹字形，仅保留应用图标中的纸飞机主体",
                            "单色通知图标：支持从彩色纯色或渐变底板中提取浅色图案，" +
                                "适用于系统通知小图标与应用图标，避免直接回退原图或黑白灰",
                        ),
                    ),
                ),
            ),
            Entry(
                "4.3.0",
                listOf(
                    Group(
                        "变更",
                        listOf(
                            "「桌面手势」位置调整：从「更多面板」页移到「系统手势」页，位于「桌面返回」下方",
                        ),
                    ),
                    Group(
                        "修复",
                        listOf(
                            "修复分身应用的通知不以灵动小窗打开：通知中心、通知横幅和气泡通知点开分身应用时，" +
                                "现在与主应用使用同一套小窗场景和开关；复制链接、应用跳转、控制中心入口同样适用",
                            "修复底角菜单在应用目录为空时导致系统触摸卡死",
                            "修复底角菜单刚呼出时，松手或点选会误打开扫过的应用",
                            "修复锁屏解锁后，状态栏隐藏图标的位置留下空档",
                            "修复开启「隐藏图标」后，控制中心里的图标也被一起隐藏（ColorOS 17）",
                            "修复开启「变暗留置」后，即时建议气泡到点只在原地变暗、不会收起",
                        ),
                    ),
                ),
            ),
            Entry(
                "4.2.5",
                listOf(
                    Group(
                        "变更",
                        listOf(
                            "移除「启用气泡」开关：白名单应用是否改用气泡，统一由「接管横幅」决定",
                            "关闭「接管横幅」时保留系统横幅、不再出气泡，避免同一通知出现两份提示",
                            "「通知模式」「内容浮层」移入通知总览；「气泡停留」只保留停留相关设置",
                            "滚动通知图标改为跟随「系统相关 → 通知图标」，不再单独设置",
                            "气泡通知、来电通知、即时建议为三个独立功能：开关互不影响，共用气泡外观、内容浮层与停留时长",
                            "来电通知不受停留时长与到点行为影响，点开或对方挂断时收起",
                            "即时建议不受「应用范围」「通知模式」约束；免打扰中仅「游戏」与「锁屏与息屏」生效，不受「当前应用」约束",
                        ),
                    ),
                    Group(
                        "修复",
                        listOf("修复大部分已知问题"),
                    ),
                    Group(
                        "新增",
                        listOf(
                            "文件保存建议：下载或保存文件后弹出「用 MT管理器打开」气泡，" +
                                "点按由 MT 定位并高亮文件，同时把路径写入剪贴板",
                            "文件保存建议需在 LSPosed 勾选「媒体存储」作用域（部分系统显示为「媒体选择工具」）",
                            "文件保存监听覆盖整个公共存储与各应用 Android/data 下载目录，" +
                                "排除截图、录屏、相机照片与缩略图",
                        ),
                    ),
                    Group(
                        "优化",
                        listOf(
                            "更多面板：常驻绑定侧边栏 UI 服务，打开耗时 2.3s → 0.85s；" +
                                "收藏与最近列表落盘缓存，侧边栏子进程也能同步设置",
                            "单色通知图标：新增相册、百度网盘、闲鱼、Nano 手绘图标；" +
                                "安全隐私改为加粗手绘盾牌；系统通知优先使用 SBN smallIcon",
                        ),
                    ),
                ),
            ),
            Entry(
                "4.2.3",
                flat(
                    "适配 ColorOS 15 智能侧边栏：支持解析、模块数据（收藏/最近）及应用点击打开",
                    "优化更多面板：修复资源缺失、布局异常与打开稳定性",
                    "恢复桌面手势：桌面快速上滑再折返下滑打开「更多」面板",
                    "修复识屏、翻译、小窗等工具在更多面板/底角菜单中点击无反应",
                    "修复返回手势打不开更多面板的问题",
                    "优化单色通知图标：统一亮暗效果，适配主题与图标包，" +
                        "修复 QQ、手机管家、系统/Shell 通知图标等问题，新增拼多多手绘图标",
                    "修复小窗打字时偶发被关闭的问题",
                    "优化气泡通知：修复内容卡、贴边与变暗留置、未读角标大小及位置等问题",
                    "新增 ColorOS 系统与版本支持检测提示",
                    "适配 ColorOS 17.0.2.300 系统",
                ),
            ),
            Entry(
                "4.2.2",
                flat(
                    "首页标题支持重启所有作用域（不含系统框架）",
                    "更多面板新增「数据来源」与「面板过滤」，提升打开稳定性",
                    "修复工具区及识屏、翻译、小窗等冷启动无反应问题",
                    "优化单色通知图标：修复方块/发灰/毛边，适配主题与图标包，新增 FinShell 钱包图标",
                    "滚动通知：音乐切歌重新滚动、流体云遮挡短消息时自动滚动",
                    "诊断日志仅保存本地，关闭时清空历史",
                ),
            ),
            Entry(
                "4.2.1",
                flat(
                    "优化单色通知图标：统一使用应用图标，适配豆包及多款游戏应用",
                    "修复暗色页面通知图标细节丢失等问题",
                    "修复「更多」面板收藏区分身条目无法打开及重复显示的问题",
                ),
            ),
            Entry(
                "4.2",
                listOf(
                    Group(
                        "侧边栏与更多面板",
                        listOf(
                            "侧边栏目录、更多面板和底角手势工具统一改为结构化自动解析，" +
                                "兼容新旧版本及系统更新后的混淆变化",
                            "更多面板独立展示「全部应用」面板，不再误弹原生侧边栏主面板",
                            "面板视觉链路（模糊、阴影、方向等）与宿主初始化完成结构化适配",
                        ),
                    ),
                    Group(
                        "返回手势",
                        listOf(
                            "返回手势设置新增「桌面返回」，桌面边缘内滑可使用系统原生返回手势预览与动作",
                            "优化返回手势判定与方向提示，左右两侧箭头语义与外观统一",
                            "移除旧「桌面手势」功能及相关代码",
                        ),
                    ),
                    Group(
                        "导航栏与页面切换",
                        listOf(
                            "悬浮导航栏支持跟手滑动切换标签：手指位于哪个标签区域即切换到该标签，可来回切换",
                            "选中蓝色胶囊仅在拖动时出现并跟随手指，加入拉伸、弹性回弹等动效",
                            "标签切换加入系统震动反馈",
                            "优化标签切换过渡，去掉整页淡入造成的顿挫与页面间竖缝，" +
                                "邻页预加载并保留各页滚动状态",
                        ),
                    ),
                    Group(
                        "界面与图标",
                        listOf(
                            "UI 界面整体重构，设置项标题居中、弹层标题对齐、移除按钮统一",
                            "全部界面图标重新设计，统一圆角风格，提升语义准确性与清晰度",
                            "应用图标换新并适配深浅色与主题图标，控制中心磁贴同步换新",
                            "修复弹层下滑关闭后的压暗残影",
                            "框架服务等待连接时置灰，诊断模式允许临时调整其它设置",
                        ),
                    ),
                    Group(
                        "通知、状态栏与剪贴板",
                        listOf(
                            "滚动通知优化：新增短消息停留时长，图标可选跟随系统/单色图标",
                            "状态图标改为「通知图标」，同样可选跟随系统/单色图标",
                            "新增「息屏锁屏」：息屏通知、锁定标识、隐藏状态栏",
                            "剪贴板建议：单字可搜索，文件复制不再误弹，优化多链接识别，移除悬浮建议",
                        ),
                    ),
                    Group(
                        "关于页与日志",
                        listOf(
                            "关于页新增日志导出，通过系统分享发送日志文件",
                            "仅诊断模式开启时记录详细诊断日志，关闭时零开销；关闭状态导出入口置灰",
                            "日志自动轮转与脱敏，每次导出成功后清空历史日志",
                            "隐藏桌面图标入口移到诊断模式上方",
                        ),
                    ),
                    Group(
                        "其它",
                        listOf(
                            "移除 COUI 第三方组件库与 Flyna 相关代码",
                            "修复部分已知问题，优化性能与体验，精简无用资源与代码",
                            "新增相关单测与自动解析验证脚本",
                        ),
                    ),
                ),
            ),
        )
}

/**
 * 读取/监听 ColorOS 系统设置时用到的键名（单一来源）。
 *
 * 这些键由系统或其他进程写入，不是模块配置，不能随意改名；集中登记避免各进程写错字符串。
 */
internal object ColorOsSystemSettings {
    /** 游戏模式开关（Settings.Global）：游戏空间内为 1。 */
    const val GAME_MODE = "debug_gamemode_value"

    /** 导航方式（Settings.Secure）：2 = 手势导航，0 = 三键导航。 */
    const val NAVIGATION_MODE = "navigation_mode"

    /** 侧边栏总开关（Settings.Secure）：1 = 开启。 */
    const val EDGE_PANEL_TOGGLE = "edge_panel_toggle"
}

/**
 * 模块跨进程识别用到的固定包名（单一来源）。
 *
 * 这些包名同时用于广播协议、Hook 作用域判定、日志镜像白名单、框架快照推送与厂商接口调用；
 * 集中登记后，适配新机型或核对作用域时只需要看这一处。
 */
internal object KnownPackages {
    /** 模块自身。 */
    const val MODULE = "io.github.hoerire.free"

    /** 系统框架、SystemUI 与系统伪作用域。 */
    const val ANDROID = "android"
    const val SYSTEM = "system"
    const val SYSTEM_SERVER = "system_server"
    const val SYSTEM_UI = "com.android.systemui"

    /** ColorOS 侧边栏与自由浮窗设置宿主。 */
    const val SIDEBAR = "com.coloros.smartsidebar"
    const val ZOOM_SETTINGS = "com.oplus.pscanvas"

    /** 媒体存储（FUSE 守护进程所在进程，拥有 Android/data 私有目录访问权限）。 */
    const val MEDIA_PROVIDER = "com.android.providers.media.module"
    const val MEDIA_PROVIDER_LEGACY = "com.android.providers.media"

    /** 桌面（ColorOS / AOSP / 一加等常见包名）。 */
    const val LAUNCHER = "com.android.launcher"
    const val LAUNCHER3 = "com.android.launcher3"
    const val OPLUS_LAUNCHER = "com.oplus.launcher"
    const val OPLUS_OHOME = "com.oplus.ohome"

    /** 各调用点既有口径的桌面包集合（不合并，避免改变各流程的识别范围）。 */
    val LAUNCHERS_COLOROS: Set<String> = setOf(LAUNCHER, OPLUS_LAUNCHER)
    val LAUNCHERS_COLOROS3: Set<String> = setOf(LAUNCHER, LAUNCHER3, OPLUS_LAUNCHER)
    val LAUNCHERS_OHOME: Set<String> = setOf(LAUNCHER, OPLUS_OHOME)
}

/**
 * 横屏时小窗落在屏幕哪一侧。
 *
 * 系统的摆放按「哪边还有空位」算，同一个应用两次打开可能一左一右；这里把它固定下来。
 * 只在横屏生效——竖屏的小窗位置由系统按比例摆，没有左右之分。
 */
internal enum class LandscapeZoomSide(val storedValue: Int) {
    /** 跟随系统：不干预。 */
    FollowSystem(0),

    /** 固定靠左。 */
    Left(1),

    /** 固定靠右。 */
    Right(2),
    ;

    companion object {
        fun fromStoredValue(value: Int): LandscapeZoomSide =
            entries.firstOrNull { it.storedValue == value } ?: FollowSystem
    }
}

/**
 * 名单类设置的落盘编解码：隐藏图标名单、气泡通知「应用范围」名单的键、按场景排除名单、包名名单。
 *
 * 解析与编码只有这一份实现，[ModulePreferences] 的同名成员转发到这里：设置应用与各 Hook 进程
 * 读写同一种字符串格式，两侧各拼一份会让同一份名单解析出不同的结果。
 */
internal object ModulePreferencesCodec {
    /**
     * 气泡通知「应用范围」名单的条数上限；滚动通知的过滤名单复用同一对函数，因此同受此限。
     * 解码与编码取同一个值，读出的名单原样写回时不会多丢条目。
     */
    const val MAX_BUBBLE_WHITELIST = 200

    /**
     * 包名名单与按场景排除名单的条数上限。解码与编码取同一个值，读出的名单原样写回时不会多丢条目。
     */
    const val MAX_BLACKLIST_PACKAGES = 200

    /**
     * 气泡通知「应用范围」名单的单行格式：包名，或 `包名#userId`。
     * userId 为 1–6 位且不以 0 开头：主应用的键不带后缀，带后缀的键只用于分身。
     */
    private val BUBBLE_KEY_PATTERN = Regex("[A-Za-z_][A-Za-z0-9_]*(?:\\.[A-Za-z_][A-Za-z0-9_]*)+(?:#[1-9][0-9]{0,5})?")

    /** 包名的规范写法：至少两段，每段以字母或下划线开头，其余字符为字母、数字或下划线。 */
    private val PACKAGE_PATTERN = Regex("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)+")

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

    fun canAddBubbleKey(keys: List<String>, key: String): Boolean =
        keys.size < MAX_BUBBLE_WHITELIST && key !in keys && BUBBLE_KEY_PATTERN.matches(key)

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

    /** 只有「禁用浮窗」给设备互联保留独立位置；其它名单仍按原上限计数。 */
    fun canAddPackage(packages: Collection<String>, packageName: String, zoomExcluded: Boolean): Boolean {
        if (packageName in packages || !PACKAGE_PATTERN.matches(packageName)) return false
        if (packages.size < MAX_BLACKLIST_PACKAGES) return true
        if (!zoomExcluded || packages.size != MAX_BLACKLIST_PACKAGES) return false
        return packageName == ModulePreferences.DEVICE_LINK_PACKAGE || ModulePreferences.DEVICE_LINK_PACKAGE in packages
    }

    fun normalizeZoomExcludedPackages(packages: Sequence<String>): List<String> {
        val kept = linkedSetOf<String>()
        for (value in packages) {
            val name = value.trim()
            if (canAddPackage(kept, name, zoomExcluded = true)) kept += name
            // 满 200 个普通包后仍要找可能落在末尾的设备互联，但无需缓存其它溢出项。
            if (kept.size > MAX_BLACKLIST_PACKAGES) break
        }
        return kept.toList()
    }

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
}

/**
 * 数值型设置的收口与换算，[ModulePreferences] 的同名成员转发到这里。
 *
 * 允许区间是对外引用的常量，只定义在 [ModulePreferences]；本对象按限定名引用，不另存一份数值，
 * 否则两处各改一半，收口结果会与界面滑条的范围不一致。
 * 换算函数一律先收口再折算，越界的输入值不会换算出越界或溢出的绘制参数。
 */
internal object ModulePreferencesNumbers {
    fun coercePredictiveBackSwipeDistanceDp(value: Int): Int =
        value.coerceIn(
            ModulePreferences.MIN_PREDICTIVE_BACK_SWIPE_DISTANCE_DP,
            ModulePreferences.MAX_PREDICTIVE_BACK_SWIPE_DISTANCE_DP,
        )

    fun coerceFloatHandleWhiteBarAlpha(value: Int): Int =
        value.coerceIn(
            ModulePreferences.MIN_FLOAT_HANDLE_WHITE_BAR_ALPHA,
            ModulePreferences.MAX_FLOAT_HANDLE_WHITE_BAR_ALPHA,
        )

    fun floatHandleWhiteBarOpacity(transparency: Int): Float =
        1f - coerceFloatHandleWhiteBarAlpha(transparency) / 100f

    fun coerceBubbleSizePercent(value: Int): Int =
        value.coerceIn(
            ModulePreferences.MIN_BUBBLE_SIZE_PERCENT,
            ModulePreferences.MAX_BUBBLE_SIZE_PERCENT,
        )

    fun coerceBubbleIconPercent(value: Int): Int =
        value.coerceIn(
            ModulePreferences.MIN_BUBBLE_ICON_PERCENT,
            ModulePreferences.MAX_BUBBLE_ICON_PERCENT,
        )

    fun coerceBubbleBadgePercent(value: Int): Int =
        value.coerceIn(
            ModulePreferences.MIN_BUBBLE_BADGE_PERCENT,
            ModulePreferences.MAX_BUBBLE_BADGE_PERCENT,
        )

    fun coerceBubbleTimeoutSeconds(value: Int): Int =
        value.coerceIn(
            ModulePreferences.MIN_BUBBLE_TIMEOUT_SECONDS,
            ModulePreferences.MAX_BUBBLE_TIMEOUT_SECONDS,
        )

    fun coerceBubblePreviewAlpha(value: Int): Int =
        value.coerceIn(
            ModulePreferences.MIN_BUBBLE_PREVIEW_ALPHA,
            ModulePreferences.MAX_BUBBLE_PREVIEW_ALPHA,
        )

    fun coerceStatusScrollRounds(value: Int): Int =
        value.coerceIn(
            ModulePreferences.MIN_STATUS_SCROLL_ROUNDS,
            ModulePreferences.MAX_STATUS_SCROLL_ROUNDS,
        )

    fun coerceStatusScrollSpeed(value: Int): Int =
        value.coerceIn(
            ModulePreferences.MIN_STATUS_SCROLL_SPEED,
            ModulePreferences.MAX_STATUS_SCROLL_SPEED,
        )

    fun coerceStatusTickerDwellSeconds(value: Int): Int =
        value.coerceIn(
            ModulePreferences.MIN_STATUS_TICKER_DWELL_SECONDS,
            ModulePreferences.MAX_STATUS_TICKER_DWELL_SECONDS,
        )

    fun coerceRadialRadiusPercent(value: Int): Int =
        value.coerceIn(
            ModulePreferences.MIN_RADIAL_RADIUS_PERCENT,
            ModulePreferences.MAX_RADIAL_RADIUS_PERCENT,
        )

    fun coerceCornerTriggerRangeDp(value: Int): Int =
        value.coerceIn(
            ModulePreferences.MIN_CORNER_TRIGGER_RANGE_DP,
            ModulePreferences.MAX_CORNER_TRIGGER_RANGE_DP,
        )

    fun coerceRadialHitRangeDp(value: Int): Int =
        value.coerceIn(
            ModulePreferences.MIN_RADIAL_HIT_RANGE_DP,
            ModulePreferences.MAX_RADIAL_HIT_RANGE_DP,
        )

    fun coerceRadialIconSizeDp(value: Int): Int =
        value.coerceIn(
            ModulePreferences.MIN_RADIAL_ICON_SIZE_DP,
            ModulePreferences.MAX_RADIAL_ICON_SIZE_DP,
        )

    fun coerceRadialExpandDurationMs(value: Int): Int =
        value.coerceIn(
            ModulePreferences.MIN_RADIAL_DURATION_MS,
            ModulePreferences.MAX_RADIAL_DURATION_MS,
        )

    fun coerceRadialRetractDurationMs(value: Int): Int =
        value.coerceIn(
            ModulePreferences.MIN_RADIAL_DURATION_MS,
            ModulePreferences.MAX_RADIAL_DURATION_MS,
        )

    fun coerceFloatHandleMaxCount(value: Int): Int =
        value.coerceIn(
            ModulePreferences.MIN_FLOAT_HANDLE_MAX_COUNT,
            ModulePreferences.MAX_FLOAT_HANDLE_MAX_COUNT,
        )

    fun coerceZoomMaxWindowCount(value: Int): Int =
        value.coerceIn(
            ModulePreferences.MIN_ZOOM_MAX_WINDOW_COUNT,
            ModulePreferences.MAX_ZOOM_MAX_WINDOW_COUNT,
        )

    fun coerceBackdropLevel(value: Int): Int =
        value.coerceIn(ModulePreferences.MIN_BACKDROP_LEVEL, ModulePreferences.MAX_BACKDROP_LEVEL)

    fun backdropShadeAlpha(level: Int): Float =
        (-coerceBackdropLevel(level).coerceAtMost(0)).toFloat() /
            -ModulePreferences.MIN_BACKDROP_LEVEL

    fun backdropBlurDp(level: Int): Int =
        coerceBackdropLevel(level).coerceAtLeast(0) * ModulePreferences.MAX_RADIAL_BLUR_DP /
            ModulePreferences.MAX_BACKDROP_LEVEL
}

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
    /** 沉浸：手势横条与小窗横条（含顶部三点）平时隐藏，触摸后重新显示。 */
    val externalHandleEnabled: Boolean =
        ModulePreferences.DEFAULT_EXTERNAL_HANDLE_ENABLED,
    /** 手势横条·轻击：底部横条轻击时执行的窗口动作（默认跟随系统/不做动作）。 */
    val gestureBarTapAction: GestureBarTapAction =
        ModulePreferences.DEFAULT_GESTURE_BAR_TAP_ACTION,
    /** 网速刷新：每秒自己采样并接管状态栏网速的数值来源与刷新频率。 */
    val netSpeedRefresh: Boolean = ModulePreferences.DEFAULT_NET_SPEED_REFRESH,
    /** 通知图标：跟随系统 / 单色图标（与滚动通知的图标选项取值相同、设置独立）。 */
    val notificationIconStyle: StatusTickerIconMode = ModulePreferences.DEFAULT_NOTIFICATION_ICON_STYLE,
    /** 息屏显示（AOD）通知图标：跟随系统 / 单色图标（与状态栏的「通知图标」互不影响）。 */
    val aodIconStyle: StatusTickerIconMode = ModulePreferences.DEFAULT_AOD_ICON_STYLE,
    /** 锁定标识：锁屏顶部的锁标识（上锁 / 解锁两种状态）都不显示。 */
    val hideLockIcon: Boolean = ModulePreferences.DEFAULT_HIDE_LOCK_ICON,
    /** 隐藏状态：锁屏页面下隐藏整条状态栏。 */
    val hideKeyguardStatusBar: Boolean = ModulePreferences.DEFAULT_HIDE_KEYGUARD_STATUSBAR,
    val pauseInLandscape: Boolean = ModulePreferences.DEFAULT_PAUSE_IN_LANDSCAPE,
    val pauseInGameMode: Boolean = ModulePreferences.DEFAULT_PAUSE_IN_GAME_MODE,
    /** 拉起键盘：输入法弹出时暂停菜单手势（默认关闭）。 */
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
     * 与 [zoomExcludedPackages] 不同：那份是「任何场景都不以小窗打开」，这份只关指定场景，
     * 其它场景仍按各自的开关处理。
     */
    val zoomSceneExcluded: Map<ZoomScenario, List<String>> = emptyMap(),
    /** 背景滑条：负值为黑色遮罩浓度，正值为系统模糊，0 为不处理背景。 */
    val backdropLevel: Int = ModulePreferences.DEFAULT_BACKDROP_LEVEL,
    val autoCloseWindow: Boolean = ModulePreferences.DEFAULT_AUTO_CLOSE_WINDOW,
    /** 最近任务里隐藏小窗任务；默认关闭，开启后小窗应用不再出现在最近任务卡片里。 */
    val hideZoomInRecents: Boolean = ModulePreferences.DEFAULT_HIDE_ZOOM_IN_RECENTS,
    /** 返回手势的触发距离（dp）：内滑后上滑或下拉超过该距离才接管。 */
    val predictiveBackSwipeDistanceDp: Int =
        ModulePreferences.DEFAULT_PREDICTIVE_BACK_SWIPE_DISTANCE_DP,
    /** 返回手势：跟随系统 / 四个单向动作 / 两个双向方案，见 [PredictiveBackMode]。 */
    val predictiveBackMode: PredictiveBackMode = ModulePreferences.DEFAULT_PREDICTIVE_BACK_MODE,
    /** 方向提示：返回箭头随上滑/下拉倾斜 45°；默认关闭。 */
    val predictiveBackTilt: Boolean = ModulePreferences.DEFAULT_PREDICTIVE_BACK_TILT,
    /** 桌面返回：系统桌面上也识别返回手势·侧滑并触发相同方向动作；默认关闭。 */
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
    /** 后台挂机：收成贴边浮标后保持应用继续运行。 */
    val floatKeepAlive: Boolean = ModulePreferences.DEFAULT_FLOAT_KEEP_ALIVE,
    /** 贴边白条：贴边浮标收起时显示为白色竖条；只换外观，展开与打开仍用系统逻辑。 */
    val floatHandleWhiteBar: Boolean = ModulePreferences.DEFAULT_FLOAT_HANDLE_WHITE_BAR,
    /** 贴边白条的透明程度（0–100，100 为完全透明）；只与白条开关绑定。 */
    val floatHandleWhiteBarAlpha: Int = ModulePreferences.DEFAULT_FLOAT_HANDLE_WHITE_BAR_ALPHA,
    /** 浮标收纳：点按贴边浮标时弹出收纳卡片面板（默认关闭）。 */
    val floatPanelEnabled: Boolean = ModulePreferences.DEFAULT_FLOAT_PANEL_ENABLED,
    /** 菜单呼出后未选择任何条目时保持显示，不自动收起。 */
    val radialKeepOpen: Boolean = ModulePreferences.DEFAULT_RADIAL_KEEP_OPEN,
    /** 底角圆盘不显示「更多」入口，只保留应用格。 */
    val radialHideMore: Boolean = ModulePreferences.DEFAULT_RADIAL_HIDE_MORE,
    /** 底角手势总开关：关闭后底角不再呼出菜单，其余配置保留。 */
    val radialInteractionEnabled: Boolean = ModulePreferences.DEFAULT_RADIAL_INTERACTION_ENABLED,
    /** 灵动小窗总开关：关闭后所有小窗改写一并退出，其余配置保留。 */
    val zoomInteractionEnabled: Boolean = ModulePreferences.DEFAULT_ZOOM_INTERACTION_ENABLED,
    /**
     * 内容拖拽：给名单里的应用补一份通用拖拽配置，任意页面都能长按拖起文字/图片。
     * 只影响「能不能拖」，不参与「拖给谁」；名单为空即关闭，不默认全局生效。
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
    /** 「启用气泡」开关仅保留字段兼容旧数据：界面无对应入口，不参与任何判定。 */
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
    /** 内容浮层：点气泡后展开的预览卡；滚动通知或灵动通知接管状态栏时由规则自动关闭。 */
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
    /** 来电通知：独立接管解锁时符合条件的第三方非汇总通话通知，不受普通气泡名单约束。 */
    val takeoverFullscreen: Boolean = ModulePreferences.DEFAULT_TAKEOVER_FULLSCREEN,
    /** 装饰动效是否常驻（贴边呼吸、色散边）；关闭后只在交互时重绘。 */
    val bubbleMotionContinuous: Boolean = ModulePreferences.DEFAULT_BUBBLE_MOTION_CONTINUOUS,
    /** 隐藏图标：状态栏收起时隐藏的图标键（下拉展开后恢复显示）。 */
    val hiddenStatusIcons: List<String> = emptyList(),
    /** 滚动通知：最新通知在时钟位置滚动显示。独立开关，只受模块总开关约束。 */
    val statusScrollEnabled: Boolean = ModulePreferences.DEFAULT_STATUS_SCROLL_ENABLED,
    val statusScrollRounds: Int = ModulePreferences.DEFAULT_STATUS_SCROLL_ROUNDS,
    /** 滚动速度（像素/秒）。 */
    val statusScrollSpeed: Int = ModulePreferences.DEFAULT_STATUS_SCROLL_SPEED,
    /**
     * 「通知中心」的过滤列表，滚动通知与流体云通知共用：表内应用的通知既不滚动也不显示胶囊。
     *
     * 键与气泡白名单同一套（主应用 `包名`、分身 `包名#userId`），与 [statusScrollEnabled]
     * 互相独立：关掉显示方式时这份名单原样保留。
     */
    val statusScrollExcluded: List<String> = emptyList(),
    /**
     * 流体云通知的原始开关：「通知中心」里与滚动通知并列的显示方式，通知以系统流体云胶囊显示（仅 ColorOS 17）。
     *
     * 胶囊固定使用透明无边框外观，沿用滚动通知的停留时长、滚动速度与过滤列表。滚动固定一轮，旧轮数仅兼容保存。
     * 是否生效看 [fluidCloudActive]；与滚动通知互斥，归一口径见 [FluidCloudSettingsRules.normalize]。
     */
    val fluidCloudEnabled: Boolean = ModulePreferences.DEFAULT_FLUID_CLOUD_ENABLED,
    /** 状态栏停留时长（秒）：静态通知到时收起；需滚动的通知在起滚前停留。 */
    val statusTickerDwellSeconds: Int = ModulePreferences.DEFAULT_STATUS_TICKER_DWELL_SECONDS,
    /** 免打扰：当前应用 / 游戏 / 锁屏与息屏三种场景各自独立。 */
    val bubbleSkipForeground: Boolean = ModulePreferences.DEFAULT_BUBBLE_SKIP_FOREGROUND,
    val bubbleSkipGame: Boolean = ModulePreferences.DEFAULT_BUBBLE_SKIP_GAME,
    val bubbleSkipLocked: Boolean = ModulePreferences.DEFAULT_BUBBLE_SKIP_LOCKED,
    /** 场景提示总开关。 */
    val suggestionsEnabled: Boolean = ModulePreferences.DEFAULT_SUGGESTIONS_ENABLED,
    val suggestionFlashlight: Boolean = ModulePreferences.DEFAULT_SUGGESTION_FLASHLIGHT,
    val suggestionMusic: Boolean = ModulePreferences.DEFAULT_SUGGESTION_MUSIC,
    val suggestionAppInstall: Boolean = ModulePreferences.DEFAULT_SUGGESTION_APP_INSTALL,
    val suggestionClipboard: Boolean = ModulePreferences.DEFAULT_SUGGESTION_CLIPBOARD,
    /** 常亮建议：屏幕即将休眠时可点气泡保持常亮。 */
    val suggestionKeepAwake: Boolean = ModulePreferences.DEFAULT_SUGGESTION_KEEP_AWAKE,
    /** 保存文件建议：保存文件后用 MT管理器打开所在路径（默认关闭）。 */
    val suggestionFileSave: Boolean = ModulePreferences.DEFAULT_SUGGESTION_FILE_SAVE,
    /** 建议气泡不贴边（保持自由位置）。 */

    /**
     * 快照版本号：每写一笔设置 +1，随快照一起落盘并广播。
     *
     * 接收方用它丢弃过期读数——hook 进程里的远程偏好句柄读不到刚写入的新值时，
     * 兜底重读会取得更旧的 revision，此时必须放弃覆盖，否则新快照会被改回旧值。
     */
    val revision: Int = 0,
    /**
     * 运行期能力标记（不落盘）：当前进程所在系统是否为 ColorOS 17+。
     *
     * 由注入进程的 ProcessConfiguration 按 ColorOsPlatform 判定写入；false 时
     * 后台管理与其它系统手势功能（手势横条、返回手势、桌面手势/桌面返回）
     * 的派生生效值强制关闭，原始开关配置在磁盘上保留不变。
     * 底角手势按 ColorOS 15+ 单独由 [cornerGestureSupported] 控制，不随本标记关闭；
     * 更多面板没有 ColorOS 版本限制，也不随本标记关闭。
     */
    val colorOs17FeaturesSupported: Boolean = true,
    /**
     * 运行期能力标记（不落盘）：当前进程所在系统是否支持底角手势（ColorOS 15+）。
     *
     * 由注入进程的 ProcessConfiguration 按 ColorOsPlatform 判定写入；false 时
     * 底角手势派生生效值强制关闭，原始配置保留。ColorOS 15/16 上本标记为 true，
     * 但 [colorOs17FeaturesSupported] 为 false，仅底角手势可用。
     */
    val cornerGestureSupported: Boolean = true,
) {

    /**
     * 底角手势是否参与：ColorOS 15+ 能力标记 × 模块总开关 ×「启用交互」× 至少一侧角区开启。
     *
     * 关掉「启用交互」等价于把整套底角手势关掉 —— 菜单、抢流、防穿透、
     * 桌面端上滑接管、系统手势抑制都不再介入，触摸原样交给系统。
     */
    val cornerInteractionActive: Boolean
        get() = cornerGestureSupported && enabled && radialInteractionEnabled &&
            (leftCornerEnabled || rightCornerEnabled)

    /**
     * 小窗相关 hook 的总闸：模块总开关 ×「启用交互」。
     *
     * 下面每个布尔 xxxEffective 判定都是「总闸 && 该项开关」；数值型的
     * [zoomMaxWindowCountEffective] 仅保留配置值，使用处须自行与总闸相与。
     * **贴边浮标整组（后台挂机/贴边白条/贴边数量）与小窗手势（快速上滑/关闭小窗）例外**，
     * 只跟模块总开关走；后台管理与其它系统手势功能另受 ColorOS 17+ 能力标记约束；底角手势受 ColorOS 15+ 标记约束；
     * 更多面板没有版本限制。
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
    /** 隐藏卡片：开关放在「系统相关 → 贴边浮标」页，只跟模块总开关走，不受「启用交互」总闸管理。 */
    val hideZoomInRecentsEffective: Boolean get() = enabled && hideZoomInRecents

    val autoCloseWindowEffective: Boolean
        get() = zoomInteractionActive && autoCloseWindow
    // **贴边浮标整组（后台挂机 / 贴边白条 / 贴边数量）不受「启用交互」总闸管理**：
    // 它管的是窗口收成贴边浮标之后的生命周期与绘制，与「改写小窗行为」互不相干；
    // 只跟模块总开关走，关掉「启用交互」时这些开关照旧生效。
    val floatKeepAliveEffective: Boolean get() = enabled && floatKeepAlive
    val floatHandleWhiteBarActive: Boolean
        get() = enabled && floatHandleWhiteBar

    /** 白条透明程度（已钳位）：100 为完全透明，0 为不透明。 */
    val floatHandleWhiteBarAlphaEffective: Int
        get() = ModulePreferences.coerceFloatHandleWhiteBarAlpha(floatHandleWhiteBarAlpha)

    /** 白条的不透明度（0f–1f）：钩子直接写进贴边浮标容器，只在白条生效时使用。 */
    val floatHandleWhiteBarRestAlpha: Float
        get() = ModulePreferences.floatHandleWhiteBarOpacity(floatHandleWhiteBarAlphaEffective)
    // 后台管理（浮标收纳）只跟模块总开关走，不受小窗「启用交互」总闸管理；仅 ColorOS 17+ 生效。
    val floatPanelActive: Boolean
        get() = colorOs17FeaturesSupported && enabled && floatPanelEnabled

    /**
     * 浮标收纳实时画面/动态保活是否生效：必须同时开启后台管理与后台挂机。
     * 后台挂机关闭时面板只显示静态快照、仅做收纳；系统支持判断（ColorOS 17+ 与抓帧/镜像 API 可用）
     * 由实时运行时内部完成。
     */
    val floatPanelLiveActive: Boolean get() = floatPanelActive && floatKeepAliveEffective
    val zoomLandscapeSideActive: Boolean
        get() = zoomInteractionActive && zoomLandscapeSide != LandscapeZoomSide.FollowSystem
    /** 返回手势链路是否生效：ColorOS 17+、模块总开关成立且模式不是「跟随系统」。 */
    val predictiveBackSwipeActive: Boolean
        get() = colorOs17FeaturesSupported && enabled &&
            predictiveBackMode != PredictiveBackMode.Disabled

    /** 方向提示：返回手势生效且提示开关打开。 */
    val predictiveBackTiltEffective: Boolean get() = predictiveBackSwipeActive && predictiveBackTilt

    /** 桌面返回是否生效：返回手势链路已接管（非「跟随系统」），且用户打开「桌面返回」。 */
    val predictiveBackDesktopEffective: Boolean
        get() = predictiveBackSwipeActive && predictiveBackDesktop

    /**
     * 桌面手势是否生效：ColorOS 17+ 且模块总开关成立。
     *
     * 旧版的「系统手势」页总闸（predictive_back_enabled_v1）不作为门禁；
     * 也不依赖返回手势模式——桌面手势不是返回手势的方向动作，返回手势选「跟随系统」时仍可用。
     */
    val desktopSwipePanelEffective: Boolean
        get() = colorOs17FeaturesSupported && enabled && desktopSwipePanel

    /**
     * 「更多」面板是否可能被某个入口打开。
     *
     * 三个入口互相独立：底角菜单（ColorOS 15+）、桌面手势与返回手势下拉（均 17+）。
     * 底角只是其中一个触发器，关掉它不该把另外两条的宿主一起关掉；需要「面板在不在用」的地方一律读这里。
     * 更多面板本身没有 ColorOS 版本限制。
     */
    val morePanelTriggerActive: Boolean
        get() = cornerInteractionActive || predictiveBackSwipeActive || desktopSwipePanelEffective

    /**
     * 原生「更多」面板桥是否该装。
     *
     * 更多面板不属于手势功能，没有 ColorOS 版本限制；只看模块总开关。桥本身不打开面板，
     * 只在面板被打开时改写列表与工具入口。
     * 若按触发器安装，「关底角 → 再开返回手势」必须重启侧边栏进程才能取得原生面板。
     */
    val morePanelBridgeActive: Boolean get() = enabled

    /**
     * system_server 指针监视器是否还有消费者。
     *
     * 同一条输入流同时喂三件事：底角菜单、桌面手势、桌面返回手势。
     * 任一需要就保持注册；只按底角判断会让其它入口在关掉底角后收不到任何事件。
     */
    val systemInputMonitorActive: Boolean
        get() = cornerInteractionActive ||
            desktopSwipePanelEffective || predictiveBackDesktopEffective



    /** 返回手势的触发距离（dp），已按上下限钳位。 */
    val predictiveBackSwipeDistanceDpEffective: Int
        get() =
            ModulePreferences.coercePredictiveBackSwipeDistanceDp(predictiveBackSwipeDistanceDp)
    /**
     * 「关闭小窗」为贴边浮标时，快速上滑让位给窗外收贴边。
     *
     * 只影响派生生效值与 UI 置灰，不改写用户原始偏好；切回其它关闭模式后按原设置恢复。
     */
    val handleSwipeUpToMiniBlockedByDock: Boolean
        get() = outsideTapCloseMode == OutsideTapCloseMode.Dock

    /**
     * 快速上滑转迷你独立于启动场景开关，只跟模块总开关走，不受小窗「启用交互」总闸管理；
     * 关闭小窗为贴边浮标时强制关闭（见 [handleSwipeUpToMiniBlockedByDock]）。
     */
    val handleSwipeUpToMiniEffective: Boolean
        get() = enabled &&
            handleSwipeUpToMiniEnabled &&
            !handleSwipeUpToMiniBlockedByDock

    /** 沉浸属于「系统相关」手势横条，只跟 ColorOS 17+ 与模块总开关走（手势横条与小窗横条共用）。 */
    val externalHandleEffective: Boolean
        get() = colorOs17FeaturesSupported && enabled && externalHandleEnabled

    /** 手势横条·轻击生效动作：属于「系统相关」手势横条，只跟 ColorOS 17+ 与模块总开关走；不支持或模块关闭时归一为跟随系统。 */
    val gestureBarTapEffective: GestureBarTapAction
        get() = if (colorOs17FeaturesSupported && enabled) {
            gestureBarTapAction
        } else {
            GestureBarTapAction.FollowSystem
        }

    /** 网速刷新属于「系统相关」，只跟模块总开关走。 */
    val netSpeedRefreshEffective: Boolean get() = enabled && netSpeedRefresh

    /** 通知图标属于「系统相关」，只跟模块总开关走。 */
    val notificationIconStyleEffective: StatusTickerIconMode
        get() = if (enabled) notificationIconStyle else StatusTickerIconMode.FollowSystem

    /** 息屏显示同样是「系统相关」，只跟模块总开关走。 */
    val aodIconStyleEffective: StatusTickerIconMode
        get() = if (enabled) aodIconStyle else StatusTickerIconMode.FollowSystem

    /** 锁定标识属于「系统相关」，只跟模块总开关走。 */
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

    /** 接管全屏：只跟模块总开关走，与气泡通知、场景提示互不连带（气泡仅作为呈现方式）。 */
    val takeoverFullscreenActive: Boolean get() = enabled && takeoverFullscreen

    /**
     * 流体云通知与滚动通知的互斥归一（两者都接管状态栏，不能同时生效）。
     *
     * 流体云通知优先：`fluidCloudActive` = 总闸 × 流体云开关；滚动通知还要再要求流体云未接管。
     * 两个原始开关都保留在快照里，总闸关闭时两者皆不生效、原始值不变。SystemUI 侧只读这两个派生值。
     */
    private val scrollFluidGate: FluidCloudSettingsRules.Gate
        get() = FluidCloudSettingsRules.normalize(enabled, statusScrollEnabled, fluidCloudEnabled)

    /** 流体云通知是否生效：只跟模块总开关与自己的开关走，与气泡通知互不影响。 */
    val fluidCloudActive: Boolean get() = scrollFluidGate.fluidCloudActive

    /** 滚动通知是否生效：独立开关，不看气泡通知与「应用范围」名单；流体云通知接管时停用。 */
    val statusScrollActive: Boolean get() = scrollFluidGate.statusScrollActive

    /**
     * 场景提示总闸：**只跟模块总开关与自己的开关走**。
     *
     * 场景提示与气泡通知是两项独立功能：气泡只是它复用的一种呈现方式。
     * 总闸若与 [bubbleActive] 相乘，关掉「气泡通知」会把剪贴板、文件保存、常亮、手电筒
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

    /** 写入偏好的实现见 [writeToPreferences]；本函数只做转发，调用处保持成员函数的写法。 */
    fun writeTo(editor: SharedPreferences.Editor): SharedPreferences.Editor =
        writeToPreferences(editor)

    companion object {
        /** 读取偏好的实现见 [readModuleSettingsSnapshot]；本函数只做转发，调用处保持 [ModuleSettingsSnapshot.readFrom] 的写法。 */
        fun readFrom(preferences: SharedPreferences): ModuleSettingsSnapshot =
            readModuleSettingsSnapshot(preferences)
    }
}

/**
 * 设置快照的读写入口；各功能组的读写实现见同前缀的其余文件，读取与写入在每个功能组内成对出现。
 *
 * [ModuleSettingsSnapshot.readFrom] 与 [ModuleSettingsSnapshot.writeTo] 只做转发，
 * 数据类文件因此只保留字段与派生判定。
 *
 * 键名、类型与默认值一经发布不得改动：设置应用与各注入进程按同一套键读写已落盘的偏好，
 * 改动任何一项都会让已保存的设置读不回来，或让新旧进程对同一个键读出不同的值。
 * 新增设置项时在所属功能组内同时补上读取与写入。
 */


/**
 * 先以快照版本号建一份默认快照，再由各功能组逐个覆盖自己负责的字段。
 * 每个字段只由一个功能组赋值，结果与一次性传满全部构造参数相同。
 */
internal fun readModuleSettingsSnapshot(preferences: SharedPreferences): ModuleSettingsSnapshot =
    ModuleSettingsSnapshot(
        revision = preferences.getInt(ModulePreferences.KEY_SETTINGS_REVISION, 0),
    )
        .readCornerSwitchesAndRanges(preferences)
        .readRadialMenu(preferences)
        .readPinsAndMorePanel(preferences)
        .readBackGesture(preferences)
        .readZoom(preferences)
        .readZoomGestures(preferences)
        .readFloatHandle(preferences)
        .readSystemEnhance(preferences)
        .readBubble(preferences)
        .readBubbleSkipAndSuggestions(preferences)

/**
 * 写入按功能组分段调用。同一个键在一次写入里只出现一次，各段的先后因此不影响写入结果；
 * 对同一个键的第二次写入或先写后删会让结果取决于分段顺序，新增写入时不得出现。
 */
internal fun ModuleSettingsSnapshot.writeToPreferences(
    editor: SharedPreferences.Editor,
): SharedPreferences.Editor {
    writeModuleAndCornerSwitches(editor)
    writeRadialMenu(editor)
    writePinsAndMorePanel(editor)
    writeBackGesture(editor)
    writeZoom(editor)
    writeZoomGestures(editor)
    writeFloatHandle(editor)
    writeSystemEnhance(editor)
    writeBubble(editor)
    writeBubbleSkipAndSuggestions(editor)
    editor.putInt(ModulePreferences.KEY_SETTINGS_REVISION, revision)
    return editor
}

// ---- SharedPreferences 读写短扩展（供各功能组的编解码文件共用） --------------
// 键名、默认值与类型由各功能组的读写函数逐条写明，这里只收起 get/put 的重复样板：
// 每个设置项的读写因此只剩「读哪个键、默认取什么」这一层。

internal fun SharedPreferences.readBool(key: String, default: Boolean): Boolean =
    getBoolean(key, default)

internal fun SharedPreferences.readInt(key: String, default: Int): Int =
    getInt(key, default)

internal fun SharedPreferences.readString(key: String, default: String?): String? =
    getString(key, default)

internal fun SharedPreferences.hasKey(key: String): Boolean = contains(key)

internal fun SharedPreferences.Editor.writeBool(
    key: String,
    value: Boolean,
): SharedPreferences.Editor = putBoolean(key, value)

/** 气泡通知一组的读写：应用范围、外观、超时与呈现开关、免打扰、来电通知与场景提示。 */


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

/** 底角手势一组的读写：模块总开关与底角开关、底角手势菜单、固定项与「更多」面板、返回手势与桌面手势。 */


/** 读入模块总开关、两侧底角开关与底角手势的数值项；数值项在读取时钳位。 */
internal fun ModuleSettingsSnapshot.readCornerSwitchesAndRanges(
    preferences: SharedPreferences,
): ModuleSettingsSnapshot {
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
    val bothCornersDisabled = !leftEnabled && !rightEnabled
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
    return copy(
        enabled = enabled,
        leftCornerEnabled = if (bothCornersDisabled) true else leftEnabled,
        rightCornerEnabled = if (bothCornersDisabled) true else rightEnabled,
        cornerTriggerRangeDp = cornerTriggerRangeDp,
        radialHitRangeDp = radialHitRangeDp,
        radialExpandDurationMs = radialExpandDurationMs,
        radialRetractDurationMs = radialRetractDurationMs,
        backdropLevel =
            ModulePreferences.coerceBackdropLevel(
                // 新键存在就不访问旧键；getInt 的默认参数会提前求值，不能把迁移写在那里。
                if (preferences.contains(ModulePreferences.KEY_BACKDROP_LEVEL)) {
                    preferences.getInt(ModulePreferences.KEY_BACKDROP_LEVEL, ModulePreferences.DEFAULT_BACKDROP_LEVEL)
                } else if (preferences.getBoolean(ModulePreferences.LEGACY_KEY_RADIAL_BLUR_ENABLED, false)) {
                    ModulePreferences.LEGACY_BLUR_LEVEL
                } else {
                    -preferences.getInt(ModulePreferences.LEGACY_KEY_SHADE_PERCENT, 0)
                },
            ),
        radialIconSizeDp =
            ModulePreferences.coerceRadialIconSizeDp(
                preferences.getInt(
                    ModulePreferences.KEY_RADIAL_ICON_SIZE_DP,
                    ModulePreferences.DEFAULT_RADIAL_ICON_SIZE_DP,
                ),
            ),
    )
}

/** 读入底角手势菜单的交互开关与外观参数，以及暂停开关、诊断模式与排除列表。 */
internal fun ModuleSettingsSnapshot.readRadialMenu(
    preferences: SharedPreferences,
): ModuleSettingsSnapshot =
    copy(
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
    )

/**
 * 读入两组固定项、「更多」面板的过滤与数据来源，以及桌面手势。
 *
 * 固定项只在 [ModulePreferences.KEY_PINNED_TARGETS] 不存在时才回退旧键 [ModulePreferences.KEY_CORNER_PINS]，
 * 显式保存的空列表因此不会被旧键覆盖。
 */
internal fun ModuleSettingsSnapshot.readPinsAndMorePanel(
    preferences: SharedPreferences,
): ModuleSettingsSnapshot {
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
    return copy(
        pinsSaved = pinsSaved,
        pinnedTargets = pins,
        alternatePinnedTargets = alternatePins,
        secondaryGroupSide = secondaryGroupSide,
        panelHiddenPackages = ModulePreferences.decodePackages(
            preferences.getString(ModulePreferences.KEY_PANEL_HIDDEN_PACKAGES, null),
        ),
        panelDataSource = PanelDataSource.fromStoredValue(
            preferences.getInt(
                ModulePreferences.KEY_PANEL_DATA_SOURCE,
                ModulePreferences.DEFAULT_PANEL_DATA_SOURCE.storedValue,
            ),
        ),
        desktopSwipePanel = preferences.getBoolean(
            ModulePreferences.KEY_DESKTOP_SWIPE_PANEL,
            ModulePreferences.DEFAULT_DESKTOP_SWIPE_PANEL,
        ),
    )
}

/** 读入返回手势的触发距离、模式、方向提示与桌面返回；触发距离在读取时钳位。 */
internal fun ModuleSettingsSnapshot.readBackGesture(
    preferences: SharedPreferences,
): ModuleSettingsSnapshot =
    copy(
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
    )

/** 写入模块总开关、两侧底角开关、暂停开关、诊断模式与底角手势的数值项；数值项先钳位再写入。 */
internal fun ModuleSettingsSnapshot.writeModuleAndCornerSwitches(
    editor: SharedPreferences.Editor,
) {
    editor
        .writeBool(ModulePreferences.KEY_MODULE_ENABLED, enabled)
        .writeBool(ModulePreferences.KEY_LEFT_CORNER_ENABLED, leftCornerEnabled)
        .writeBool(ModulePreferences.KEY_RIGHT_CORNER_ENABLED, rightCornerEnabled)
        .writeBool(ModulePreferences.KEY_PAUSE_IN_LANDSCAPE, pauseInLandscape)
        .writeBool(ModulePreferences.KEY_PAUSE_IN_GAME_MODE, pauseInGameMode)
        .writeBool(ModulePreferences.KEY_PAUSE_IN_KEYBOARD, pauseInKeyboard)
        .putBoolean(ModulePreferences.KEY_VERBOSE_LOG, verboseLogEnabled)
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
        // 「背景遮罩」合并为单键之前的两个分项键不再写入，写入时清除。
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
}

/** 写入底角手势菜单的交互开关与外观参数，以及排除列表。 */
internal fun ModuleSettingsSnapshot.writeRadialMenu(
    editor: SharedPreferences.Editor,
) {
    editor
        .putBoolean(ModulePreferences.KEY_RADIAL_INTERACTION_ENABLED, radialInteractionEnabled)
        .putBoolean(ModulePreferences.KEY_RADIAL_KEEP_OPEN, radialKeepOpen)
        .putBoolean(ModulePreferences.KEY_RADIAL_HIDE_MORE, radialHideMore)
        .putBoolean(ModulePreferences.KEY_RADIAL_SHIMMER_ENABLED, radialShimmerEnabled)
        .putString(ModulePreferences.KEY_RADIAL_SHIMMER, radialShimmer.encode())
        .putInt(
            ModulePreferences.KEY_RADIAL_RADIUS_PERCENT,
            ModulePreferences.coerceRadialRadiusPercent(radialRadiusPercent),
        )
        .putString(
            ModulePreferences.KEY_BLACKLIST_PACKAGES,
            blacklistPackages.joinToString("\n"),
        )
}

/**
 * 写入两组固定项、「更多」面板的过滤与数据来源，以及桌面手势。
 *
 * 固定项未保存过时不落固定项键，读回后仍按未保存处理。第二组没有需要迁移的旧数据，因此始终写入，
 * 空列表写空串，读回仍是空列表。
 */
internal fun ModuleSettingsSnapshot.writePinsAndMorePanel(
    editor: SharedPreferences.Editor,
) {
    editor
        .putBoolean(ModulePreferences.KEY_DESKTOP_SWIPE_PANEL, desktopSwipePanel)
        .putString(
            ModulePreferences.KEY_PANEL_HIDDEN_PACKAGES,
            ModulePreferences.encodePackages(panelHiddenPackages),
        )
        .putInt(
            ModulePreferences.KEY_PANEL_DATA_SOURCE,
            panelDataSource.storedValue,
        )
    if (pinsSaved) {
        editor.putString(
            ModulePreferences.KEY_PINNED_TARGETS,
            PinnedTargetCodec.encodeList(pinnedTargets),
        )
    } else {
        editor.remove(ModulePreferences.KEY_PINNED_TARGETS)
    }
    editor.putString(
        ModulePreferences.KEY_PINNED_TARGETS_ALTERNATE,
        PinnedTargetCodec.encodeList(alternatePinnedTargets),
    )
    editor.putInt(ModulePreferences.KEY_SECONDARY_GROUP_SIDE, secondaryGroupSide.storedValue)
    editor.remove(ModulePreferences.KEY_CORNER_PINS)
}

/** 写入返回手势的触发距离、模式、方向提示与桌面返回；返回手势的旧键随写入清除。 */
internal fun ModuleSettingsSnapshot.writeBackGesture(
    editor: SharedPreferences.Editor,
) {
    editor
        .putInt(
            ModulePreferences.KEY_PREDICTIVE_BACK_SWIPE_DISTANCE_DP,
            ModulePreferences.coercePredictiveBackSwipeDistanceDp(predictiveBackSwipeDistanceDp),
        )
        .putInt(ModulePreferences.KEY_PREDICTIVE_BACK_MODE, predictiveBackMode.storedValue)
        .putBoolean(ModulePreferences.KEY_PREDICTIVE_BACK_TILT, predictiveBackTilt)
        .putBoolean(ModulePreferences.KEY_PREDICTIVE_BACK_DESKTOP, predictiveBackDesktop)
        // 按时长触发、三选一动作与旧页面总闸「启用扩展」对应的键不再读取，写入时清除：
        // 残留值会干扰排查。
        .remove(ModulePreferences.LEGACY_KEY_PREDICTIVE_BACK_HOLD_MS)
        .remove(ModulePreferences.LEGACY_KEY_PREDICTIVE_BACK_ACTION)
        .remove(ModulePreferences.LEGACY_KEY_PREDICTIVE_BACK_ENABLED)
}

/** 「系统相关」一组的读写：手势横条、网速刷新、通知图标与息屏通知、锁定标识、隐藏状态、隐藏图标、通知中心（滚动通知与流体云通知）、浮标收纳、内容拖拽。 */


/** 读入「系统相关」一组：手势横条、网速刷新、通知图标与息屏通知、锁定标识、隐藏状态、隐藏图标、通知中心（滚动通知与流体云通知）、浮标收纳、内容拖拽。 */
internal fun ModuleSettingsSnapshot.readSystemEnhance(
    preferences: SharedPreferences,
): ModuleSettingsSnapshot {
    val externalHandleEnabled =
        preferences.readBool(
            ModulePreferences.KEY_EXTERNAL_HANDLE_ENABLED,
            ModulePreferences.DEFAULT_EXTERNAL_HANDLE_ENABLED,
        )
    val gestureBarTapAction =
        GestureBarTapAction.fromStoredValue(
            preferences.readInt(
                ModulePreferences.KEY_GESTURE_BAR_TAP_ACTION,
                ModulePreferences.DEFAULT_GESTURE_BAR_TAP_ACTION.storedValue,
            ),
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
            // 旧数据是布尔开关：新键不存在且旧开关为开时读成「单色图标」。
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
    return copy(
        externalHandleEnabled = externalHandleEnabled,
        gestureBarTapAction = gestureBarTapAction,
        netSpeedRefresh = netSpeedRefresh,
        notificationIconStyle = notificationIconStyle,
        aodIconStyle = aodIconStyle,
        hideLockIcon = hideLockIcon,
        hideKeyguardStatusBar = hideKeyguardStatusBar,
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
        fluidCloudEnabled =
            preferences.getBoolean(
                ModulePreferences.KEY_FLUID_CLOUD_ENABLED,
                ModulePreferences.DEFAULT_FLUID_CLOUD_ENABLED,
            ),
        statusTickerDwellSeconds = ModulePreferences.coerceStatusTickerDwellSeconds(
            preferences.getInt(
                ModulePreferences.KEY_STATUS_TICKER_DWELL_SECONDS,
                ModulePreferences.DEFAULT_STATUS_TICKER_DWELL_SECONDS,
            ),
        ),
        floatPanelEnabled =
            preferences.getBoolean(
                ModulePreferences.KEY_FLOAT_PANEL_ENABLED,
                ModulePreferences.DEFAULT_FLOAT_PANEL_ENABLED,
            ),
        dragUnlockPackages = ModulePreferences.decodePackages(
            preferences.getString(ModulePreferences.KEY_DRAG_UNLOCK_PACKAGES, null),
        ),
    )
}

/** 写入「系统相关」一组：手势横条、网速刷新、通知图标与息屏通知、锁定标识、隐藏状态、隐藏图标、通知中心（滚动通知与流体云通知）、浮标收纳、内容拖拽。 */
internal fun ModuleSettingsSnapshot.writeSystemEnhance(
    editor: SharedPreferences.Editor,
) {
    editor
        .putBoolean(
            ModulePreferences.KEY_EXTERNAL_HANDLE_ENABLED,
            externalHandleEnabled,
        )
        .putInt(
            ModulePreferences.KEY_GESTURE_BAR_TAP_ACTION,
            gestureBarTapAction.storedValue,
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
        // 流体云通知：只有开关落盘（原始值原样保存，与滚动通知的互斥由派生值归一，写入层不动另一方的开关）。
        .putBoolean(ModulePreferences.KEY_FLUID_CLOUD_ENABLED, fluidCloudEnabled)
        // 流体云通知专属的过滤名单、点击胶囊、胶囊数量与自动隐藏已随独立二级页移除，
        // 设置全部沿用滚动通知：旧键不再读取，写入时清除，残留值会干扰排查。
        .remove(ModulePreferences.LEGACY_KEY_FLUID_CLOUD_FILTER_PACKAGES)
        .remove(ModulePreferences.LEGACY_KEY_FLUID_CLOUD_TAP_ACTION)
        .remove(ModulePreferences.LEGACY_KEY_FLUID_CLOUD_MAX_CAPSULES)
        .remove(ModulePreferences.LEGACY_KEY_FLUID_CLOUD_AUTO_HIDE_SECONDS)
        .putInt(
            ModulePreferences.KEY_STATUS_TICKER_DWELL_SECONDS,
            ModulePreferences.coerceStatusTickerDwellSeconds(statusTickerDwellSeconds),
        )
        .putBoolean(ModulePreferences.KEY_FLOAT_PANEL_ENABLED, floatPanelEnabled)
        .putString(
            ModulePreferences.KEY_DRAG_UNLOCK_PACKAGES,
            ModulePreferences.encodePackages(dragUnlockPackages),
        )
        // 内容拖拽只按名单开关：全局总开关的旧键不再写入，写入时清除。
        .remove(ModulePreferences.KEY_DRAG_UNLOCK)
}

/** 灵动小窗与贴边浮标两组的读写：启动场景与排除名单、手势项、贴边数量、后台挂机与贴边白条。 */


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
    // 仅缺键时沿用开启；远程读取失败须交给上层处理，不能当作用户开启了场景。
    val legacyMaster = preferences.getBoolean(ModulePreferences.LEGACY_KEY_ZOOM_INTERACTION_ENABLED, true)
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
            ModulePreferences.decodeZoomExcludedPackages(
                preferences.getString(ModulePreferences.KEY_ZOOM_EXCLUDED_PACKAGES, null),
                migrated = preferences.getBoolean(ModulePreferences.KEY_ZOOM_EXCLUDED_LINKER_MIGRATED, false),
            ),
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

/** 读入灵动小窗的手势项：关闭方式、快速上滑与左右拖动。 */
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
        edgeDragFullScreen = preferences.getBoolean(
            ModulePreferences.KEY_EDGE_DRAG_FULLSCREEN,
            ModulePreferences.DEFAULT_EDGE_DRAG_FULLSCREEN,
        ),
    )
}

/** 读入贴边浮标一组：贴边数量、后台挂机与贴边白条；数值项在读取时钳位。 */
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
            ModulePreferences.normalizeZoomExcludedPackages(zoomExcludedPackages).joinToString("\n"),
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

/** 写入灵动小窗的手势项：关闭方式、快速上滑与左右拖动。 */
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
        .putBoolean(ModulePreferences.KEY_EDGE_DRAG_FULLSCREEN, edgeDragFullScreen)
}

/** 写入贴边浮标一组：贴边数量、后台挂机与贴边白条；数值项先钳位再写入。 */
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
}

/**
 * 窗外短点击关闭协议。
 *
 * [storedValue] 属于已发布的配置格式：数值本身是对外含义，不得改作他用，
 * 新增档位只能往后追加。
 */
internal enum class OutsideTapCloseMode(val storedValue: Int) {
    /** 「跟随系统」：模块不处理窗外与横条点击，关闭行为交还系统。 */
    Disabled(0),
    SingleTap(1),
    DoubleTap(2),

    /**
     * 底部关闭：只认"点小窗底部横条"。
     *
     * 与其它档位单选。这一档**不做防穿透**：触摸区保持窗口原样，
     * 窗外点击照常落到下层应用，模块只处理横条上的那一下。
     */
    BottomTap(3),

    /**
     * 贴边浮标：窗外单击把当前自由浮窗收成贴边浮标（复用系统
     * `ExitFlexibleTaskToFloatStrategy` 收窗路径），不关闭应用、保持后台运行；
     * 后台挂机/白条等后续行为与手动收成贴边浮标一致。
     */
    Dock(4),
    ;

    companion object {
        /** 取值不线性扫描：存储值唯一，映射延迟建一次。 */
        private val byStoredValue by lazy { OutsideTapCloseMode.entries.associateBy { it.storedValue } }

        fun fromStoredValue(value: Int): OutsideTapCloseMode = byStoredValue[value] ?: Disabled
    }
}

/**
 * 手势横条的「轻击」动作（单选）：跟随系统 / 自由浮窗 / 贴边浮标。
 *
 * 手势横条属于系统手势功能，仅支持 ColorOS 17+（ColorOS 16 未验证）。
 * 存储值属于对外配置格式（本功能尚未发布，但键与值一旦发布不得改作他用）：
 * 0 = 跟随系统（默认，不做任何动作），1 = 自由浮窗，
 * 2 = 贴边浮标（动作属于手势横条功能，同样仅 17+；旧存储值 3 已移除）。
 * 未知值回落为跟随系统，避免脏数据导致误触发。
 */
internal enum class GestureBarTapAction(val storedValue: Int) {
    FollowSystem(0),
    Freeform(1),
    Dock(2),
    ;

    companion object {
        fun fromStoredValue(value: Int): GestureBarTapAction =
            entries.firstOrNull { it.storedValue == value } ?: FollowSystem
    }
}

/**
 * 「更多」面板的数据来源。
 *
 * 存储值属于已发布配置格式，不要改作其他含义：
 * 0 = [SystemNative]：使用系统原生「全部应用」列表，不做收藏/最近重排；
 * 1 = [ModuleData]：使用模块数据（按模块收藏 + 最近重排并应用面板过滤，默认）。
 */
internal enum class PanelDataSource(val storedValue: Int) {
    /** 系统原生数据：保留侧边栏原厂列表与分组。 */
    SystemNative(0),

    /** 模块数据：模块注入收藏/最近分组（默认）。 */
    ModuleData(1),
    ;

    /** 是否由模块接管列表数据（注入收藏/最近并校正标题）。 */
    val usesModuleData: Boolean
        get() = this == ModuleData

    /** 是否直接使用系统原生列表数据。 */
    val usesSystemNativeData: Boolean
        get() = this == SystemNative

    companion object {
        fun fromStoredValue(value: Int): PanelDataSource =
            entries.firstOrNull { it.storedValue == value } ?: ModuleData
    }
}

/** 固定项只记身份、不存可执行 Intent；侧栏目标每次都要按该用户的实时目录重新解析。 */
internal sealed interface PinnedTarget {
    data class App(val packageName: String, val className: String) : PinnedTarget
    data class Sidebar(val kind: Kind, val alias: String, val userId: Int) : PinnedTarget
    enum class Kind { Tool, Shortcut, AppEntry, CloneApp }
}

/**
 * 固定项的落盘编解码。
 *
 * 线上格式是老版本就定下的契约（`标签|userId|Base64URL(alias)`，应用项 `A|包名/类名`），
 * 重写时只换实现，不动字节：解析一律做规范写法校验——解出来的值重新编码必须与原文逐字相同，
 * 否则当脏数据丢掉（前导零、多余填充、未知标签都在这一道被挡掉）。
 */
internal object PinnedTargetCodec {
    private const val MAX_TEXT = 16_384
    private const val MAX_PART = 1_024
    private const val MAX_USER_ID = 21_474
    private const val FIELD = '|'

    private val packageShape = Regex("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)*")
    private val classShape = Regex("[A-Za-z_$][A-Za-z0-9_$]*(\\.[A-Za-z_$][A-Za-z0-9_$]*)*")
    private val urlEncoder = Base64.getUrlEncoder().withoutPadding()
    private val urlDecoder = Base64.getUrlDecoder()

    /** 标签 ⇄ Kind 只有这一张表：新增类型改这里，编码解码不会各写一份。 */
    private enum class Tag(val mark: String, val kind: PinnedTarget.Kind) {
        Tool("T", PinnedTarget.Kind.Tool),
        Shortcut("S", PinnedTarget.Kind.Shortcut),
        Entry("N", PinnedTarget.Kind.AppEntry),
        Clone("C", PinnedTarget.Kind.CloneApp);

        companion object {
            fun of(mark: String): Tag? = entries.firstOrNull { it.mark == mark }
            fun of(kind: PinnedTarget.Kind): Tag = entries.first { it.kind == kind }
        }
    }

    fun encode(target: PinnedTarget): String = when (target) {
        is PinnedTarget.App -> APP_MARK + FIELD + target.packageName + "/" + target.className
        is PinnedTarget.Sidebar ->
            buildString {
                append(Tag.of(target.kind).mark).append(FIELD)
                append(target.userId).append(FIELD)
                append(urlEncoder.encodeToString(target.alias.toByteArray(Charsets.UTF_8)))
            }
    }

    fun decode(value: String): PinnedTarget? {
        if (value.length > MAX_TEXT) return null
        val fields = value.split(FIELD)
        return when (fields.size) {
            2 -> if (fields[0] == APP_MARK) decodeApp(fields[1]) else null
            3 -> decodeSidebar(fields)
            else -> null
        }
    }

    fun decodeApp(value: String): PinnedTarget.App? {
        if (value.length > MAX_PART) return null
        val parts = value.split('/')
        if (parts.size != 2 || !packageShape.matches(parts[0])) return null
        val qualified = if (parts[1].isEmpty() || parts[1][0] != '.') parts[1] else parts[0] + parts[1]
        if (!classShape.matches(qualified)) return null
        return PinnedTarget.App(parts[0], qualified)
    }

    fun decodeList(value: String): List<PinnedTarget> {
        if (value.length > MAX_TEXT) return emptyList()
        return normalize(value.lines().mapNotNull(::decode))
    }

    fun decodeLegacy(value: String): List<PinnedTarget> {
        if (value.length > MAX_TEXT) return emptyList()
        return normalize(value.lines().map(String::trim).mapNotNull(::decodeApp))
    }

    /** 去重 + 规范化 + 截断；顺序按调用方给的保留。 */
    fun normalize(targets: List<PinnedTarget>): List<PinnedTarget> =
        targets.mapNotNull { decode(encode(it)) }.distinct().take(ModulePreferences.MAX_PINNED_APPS)

    fun encodeList(targets: List<PinnedTarget>): String =
        normalize(targets).joinToString("\n") { encode(it) }

    private fun decodeSidebar(fields: List<String>): PinnedTarget? {
        val kind = Tag.of(fields[0])?.kind ?: return null
        val userId = fields[1].toIntOrNull() ?: return null
        if (userId !in 0..MAX_USER_ID || fields[1] != userId.toString()) return null
        val alias = decodeAlias(fields[2]) ?: return null
        val target = PinnedTarget.Sidebar(kind, alias, userId)
        return target.takeIf { encode(it) == fields.joinToString(FIELD.toString()) }
    }

    private fun decodeAlias(text: String): String? {
        if (text.length > MAX_PART * 2) return null
        val raw = try {
            urlDecoder.decode(text)
        } catch (_: IllegalArgumentException) {
            return null
        }
        if (raw.size > MAX_PART) return null
        val alias = String(raw, Charsets.UTF_8)
        if (alias.isEmpty() || alias.length > MAX_PART) return null
        if (alias.any { it.isISOControl() }) return null
        return alias
    }

    private const val APP_MARK = "A"
}

/**
 * 侧滑手势的方向动作；存储值属于已发布配置格式，不得改作其他含义。
 *
 * 界面顺序（= [entries] 顺序）：
 * 1. [Disabled]（4）：跟随系统，不接管、不改写任何事件（默认）；
 * 2. 上滑：[OnlyUpZoom]（5）切窗 / [OnlyUpMore]（6）更多；
 * 3. 下滑：[OnlyDownZoom]（7）切窗 / [OnlyDownMore]（8）更多；
 * 4. 合并：[ZoomUpMoreDown]（0）上滑切窗 + 下滑更多 / [ZoomDownMoreUp]（3）上滑更多 + 下滑切窗。
 *
 * 单向方案只对选中的方向动作，另一个方向不注入取消，按系统原本的返回手势走。
 *
 * 取值 1（下滑切窗）与 2（下滑更多）已删除且不得复用；新的单向方案用 5～8，
 * 旧安装里遗留的 1 / 2 仍按 [fromStoredValue] 回落到 0，不会被解读成新动作。
 */
internal enum class PredictiveBackMode(val storedValue: Int) {
    /** 跟随系统：不接管侧滑，完全不改写事件。默认。 */
    Disabled(4),
    /** 仅上滑：上滑切窗口形态；下滑交给系统。 */
    OnlyUpZoom(5),
    /** 仅上滑：上滑打开「更多」；下滑交给系统。 */
    OnlyUpMore(6),
    /** 仅下滑：下滑切窗口形态；上滑交给系统。 */
    OnlyDownZoom(7),
    /** 仅下滑：下滑打开「更多」；上滑交给系统。 */
    OnlyDownMore(8),
    /** 双向：上滑切窗，下滑更多。 */
    ZoomUpMoreDown(0),
    /** 双向：上滑更多，下滑切窗。 */
    ZoomDownMoreUp(3),
    ;

    companion object {
        fun fromStoredValue(value: Int): PredictiveBackMode =
            entries.firstOrNull { it.storedValue == value } ?: ZoomUpMoreDown
    }
}

/**
 * 底角应用的分组。
 *
 * 两组数据完全独立，同一个条目只能出现在其中一组。默认组始终生效；第二组由
 * [RadialGroupSide] 决定是否启用、以及只替换哪一侧底角，未启用时的行为与单组一致。
 */
internal enum class RadialGroup(val storedValue: Int) {
    /** 默认组：固定的基础项列表，始终存在。 */
    Primary(0),

    /** 第二组：默认不启用，启用后只替换一侧底角。 */
    Alternate(1),
    ;

    /** 另一组，用于「同一项不能同时在两组」的判定。 */
    val opposite: RadialGroup
        get() = if (this == Primary) Alternate else Primary

    companion object {
        fun fromStoredValue(value: Int): RadialGroup =
            entries.firstOrNull { it.storedValue == value } ?: Primary
    }
}

/** 第二组的生效位置；[Disabled] 表示第二组暂不参与，两侧都显示默认组。 */
internal enum class RadialGroupSide(val storedValue: Int) {
    Disabled(0),
    Left(1),
    Right(2),
    ;

    companion object {
        fun fromStoredValue(value: Int): RadialGroupSide =
            entries.firstOrNull { it.storedValue == value } ?: Disabled
    }
}

/**
 * 选中流光的可调参数。
 *
 * 全部以整数存盘，含义见各字段；界面上按区间滑杆调。
 * 存成一整串而不是每个一个键：这组参数只在「选中流光」展开时才会改，
 * 拆开会让设置快照、读写与界面各多七份样板代码。
 */
internal data class RadialShimmer(
    /** 高光弧的扫掠速度（度/秒）。0 表示不转。 */
    val speedDegPerSecond: Int = DEFAULT_SPEED,
    /** 高光弧的亮度（百分比）。 */
    val arcAlphaPercent: Int = DEFAULT_ARC_ALPHA,
    /** 高光弧的宽度（内边距的百分比，100 即一个内边距宽）。 */
    val arcWidthPercent: Int = DEFAULT_ARC_WIDTH,
    /** 高光弧离图标外沿的间隙（内边距的百分比）。 */
    val arcGapPercent: Int = DEFAULT_ARC_GAP,
    /** 外发光亮度（百分比）。 */
    val glowAlphaPercent: Int = DEFAULT_GLOW_ALPHA,
    /** 外发光半径（图标直径的百分比）。 */
    val glowRadiusPercent: Int = DEFAULT_GLOW_RADIUS,
    /** 选中时图标的放大比例（百分比，0 表示不放大）。 */
    val selectionScalePercent: Int = DEFAULT_SELECTION_SCALE,
    /** 选中项沿半径向外顶出的比例（百分比，相对图标直径）。 */
    val selectedPushPercent: Int = DEFAULT_SELECTED_PUSH_PERCENT,
) {
    fun encode(): String =
        listOf(
            speedDegPerSecond,
            arcAlphaPercent,
            arcWidthPercent,
            arcGapPercent,
            glowAlphaPercent,
            glowRadiusPercent,
            selectionScalePercent,
            selectedPushPercent,
            // 预留位：保持 9 段格式，避免把旧的 8 段（末位是「光圈大小」）误读成外顶。
            0,
        ).joinToString(SEPARATOR)

    companion object {
        val SPEED_RANGE = 0..600
        val PERCENT_RANGE = 0..100
        val ARC_WIDTH_RANGE = 20..200
        val ARC_GAP_RANGE = 0..200
        val GLOW_RADIUS_RANGE = 40..160
        val SELECTION_SCALE_RANGE = 0..40
        /** 选中外顶：0（不顶）到 40%（约 0.4 个图标）。 */
        val SELECTED_PUSH_RANGE = 0..40

        const val DEFAULT_SPEED = 210
        const val DEFAULT_ARC_ALPHA = 55
        const val DEFAULT_ARC_WIDTH = 90
        const val DEFAULT_ARC_GAP = 55
        const val DEFAULT_GLOW_ALPHA = 18
        const val DEFAULT_GLOW_RADIUS = 85
        const val DEFAULT_SELECTION_SCALE = 0
        const val DEFAULT_SELECTED_PUSH_PERCENT = 5

        private const val SEPARATOR = ","

        fun decode(raw: String?): RadialShimmer {
            if (raw.isNullOrBlank()) return RadialShimmer()
            val parts = raw.split(SEPARATOR)
            // 9 段是当前格式；7 段（最老）与 8 段（含已删除的「光圈大小」）的老存档都要能读。
            if (parts.size !in 7..9) return RadialShimmer()
            val values = parts.map { it.trim().toIntOrNull() }
            if (values.any { it == null }) return RadialShimmer()
            fun at(index: Int, range: IntRange, fallback: Int): Int =
                values.getOrNull(index)?.let { coerce(it, range) } ?: fallback
            return RadialShimmer(
                speedDegPerSecond = at(0, SPEED_RANGE, DEFAULT_SPEED),
                arcAlphaPercent = at(1, PERCENT_RANGE, DEFAULT_ARC_ALPHA),
                arcWidthPercent = at(2, ARC_WIDTH_RANGE, DEFAULT_ARC_WIDTH),
                arcGapPercent = at(3, ARC_GAP_RANGE, DEFAULT_ARC_GAP),
                glowAlphaPercent = at(4, PERCENT_RANGE, DEFAULT_GLOW_ALPHA),
                glowRadiusPercent = at(5, GLOW_RADIUS_RANGE, DEFAULT_GLOW_RADIUS),
                selectionScalePercent = at(6, SELECTION_SCALE_RANGE, DEFAULT_SELECTION_SCALE),
                // 7 段是旧格式；8 段的第 8 个值是被删除的「光圈大小」，不能当外顶读。
                selectedPushPercent =
                    if (parts.size >= 9) {
                        at(7, SELECTED_PUSH_RANGE, DEFAULT_SELECTED_PUSH_PERCENT)
                    } else {
                        DEFAULT_SELECTED_PUSH_PERCENT
                    },
            )
        }

        private fun coerce(value: Int, range: IntRange): Int = value.coerceIn(range.first, range.last)
    }
}

/**
 * 「重启所有作用域」的无 root 通信协议。
 *
 * 模块应用 → 各作用域进程（模块当前被 LSPosed 注入的包）：显式广播请求，
 * 进程内由 [io.github.hoerire.free.hook.system.ScopeRestartHook] 校验发送者 UID 后回执并结束自身进程，
 * 由系统/宿主按原生命周期重新拉起，LSPosed 注入当前安装的新版模块。
 *
 * 系统框架（system_server，作用域条目 system/android）是硬限制：
 * 不安装自重启接收器、不在作用域列表中、不发送任何请求。
 *
 * 系统界面（SystemUI）在模块更新后可能还在运行旧版模块（没有新的 ScopeRestartHook）。
 * 兜底路径：模块应用启动 SystemUI 导出的辅助 Activity（运行在 SystemUI 独立子进程，
 * LSPosed 会在新进程加载当前安装的新版模块）；该进程与 SystemUI 主进程同 UID，
 * 向 SystemUI 自带的 SysuiRestartReceiver 发同 UID 广播，由它结束 SystemUI 主进程；
 * 桌面目标则由辅助进程直接停止桌面包进程（ActivityManager.stopPackageForUser），
 * 由系统自动重新拉起新进程并加载新版模块。全程不碰 system_server。
 */
internal object ScopeRestartProtocol {
    const val MODULE_PACKAGE = KnownPackages.MODULE
    const val ANDROID_PACKAGE = KnownPackages.ANDROID
    const val SYSTEM_UI_PACKAGE = KnownPackages.SYSTEM_UI

    /** 模块应用 → 作用域进程：探测进程内模块是否在线。 */
    const val ACTION_PROBE = "io.github.hoerire.free.action.PROBE_SCOPE"

    /** 模块应用 → 作用域进程：请求结束当前进程。 */
    const val ACTION_RESTART = "io.github.hoerire.free.action.RESTART_SCOPE"

    /** 作用域进程 → 模块应用：探测 / 重启请求的回执。 */
    const val ACTION_ACK = "io.github.hoerire.free.action.SCOPE_ACK"

    const val EXTRA_REQUEST_ID = "scope_request_id"
    const val EXTRA_KIND = "scope_request_kind"
    const val EXTRA_TARGET_PID = "scope_target_pid"
    const val EXTRA_ACCEPTED = "scope_accepted"

    const val KIND_PROBE = "probe"
    const val KIND_RESTART = "restart"

    /** 模块应用 → SystemUI 辅助进程：启动导出的辅助 Activity 并带此标记。 */
    const val ACTION_SYSTEM_UI_HELPER = "io.github.hoerire.free.action.SYSTEM_UI_HELPER"
    const val EXTRA_SYSTEM_UI_HELPER = "io.github.hoerire.free.extra.SYSTEM_UI_HELPER"
    /** 模块应用 → 辅助进程：目标桌面包；存在时走桌面强制重启兜底，而不是重启 SystemUI。 */
    const val EXTRA_HELPER_TARGET_PACKAGE = "io.github.hoerire.free.extra.HELPER_TARGET_PACKAGE"
    /**
     * SystemUI 辅助 Activity 候选（均为 SystemUI 导出、无权限、且在独立子进程中运行）：
     * LSPosed 会在新拉起的子进程里加载当前安装的新版模块，由 SystemUiAuxProcessHook 处理辅助 Intent。
     *
     * ColorOS 17 的 SystemUI 清单把 com.android.systemui.tuner.TunerActivity 标为
     * android:enabled="false"，运行时又列在 disabledComponents 里，显式启动会直接失败
     * （日志只有启动调用、没有任何辅助进程日志）。因此优先使用系统默认启用且可解析的组件，
     * `:tuner` 的旧入口仅作为最后的兼容候选。
     */
    val SYSTEM_UI_HELPER_ACTIVITIES: List<String> =
        listOf(
            // 普通 Activity（只 setContentView，不会像 DialogActivity 那样在 onCreate 里
            // 单独 addView 一个弹窗窗口），且运行在独立的 :sweetsweetdesserts 子进程。
            "com.android.systemui.DessertCase",
            "com.android.systemui.ForegroundServicesDialog",
            "com.android.systemui.DemoMode",
            "com.android.systemui.tuner.TunerActivity",
        )

    /** SystemUI 自带的同 UID 重启入口（exported=false，仅同 UID 可送达）。 */
    const val ACTION_SYSTEM_UI_RESTART = "com.android.systemui.action.RESTART"
    const val SYSTEM_UI_RESTART_RECEIVER = "com.android.systemui.SysuiRestartReceiver"

    /**
     * SysuiRestartReceiver 会取 data.toString().substring(10) 作为 tag，
     * 取消 SystemUI 自身 id=6 的通知后结束自身进程；这里取一个不会撞到系统通知的 tag。
     */
    const val SYSTEM_UI_RESTART_DATA = "restartui://io.github.hoerire.free"
}

/**
 * 设置快照的跨进程编解码。
 *
 * 模块应用改完设置后经 [ModulePreferences.ACTION_PINNED_TARGETS_CHANGED] 把整份快照
 * 直接推给各作用域进程，接收方用本对象还原成 [ModuleSettingsSnapshot] 覆盖内存快照。
 * 载荷只走广播 extras，没有落盘与回执。
 */
internal object SettingsBridge {
    const val EXTRA_SETTINGS_MAP = "settings_map"

    fun encode(snapshot: ModuleSettingsSnapshot): HashMap<String, Any?> {
        val map = HashMap<String, Any?>()
        snapshot.writeTo(MapPreferences(map).edit()).commit()
        return map
    }

    fun decode(map: Map<String, Any?>): ModuleSettingsSnapshot =
        ModuleSettingsSnapshot.readFrom(MapPreferences(HashMap(map)))

    fun putMap(bundle: android.os.Bundle, map: Map<String, Any?>) {
        bundle.putSerializable(EXTRA_SETTINGS_MAP, HashMap(map))
    }

    @Suppress("UNCHECKED_CAST")
    fun readMap(bundle: android.os.Bundle?): Map<String, Any?>? =
        try {
            bundle?.getSerializable(EXTRA_SETTINGS_MAP) as? Map<String, Any?>
        } catch (_: RuntimeException) {
            null
        }
}

/**
 * 只用于搬移快照的 [SharedPreferences]：读写落在内存映射上。
 *
 * 复用 [ModuleSettingsSnapshot.writeTo] / [ModuleSettingsSnapshot.readFrom]，键名与类型
 * 因此只有一处定义，通道两端不需要各自维护字段清单。
 */
internal class MapPreferences(private val map: MutableMap<String, Any?>) : SharedPreferences {
    override fun getAll(): MutableMap<String, *> = HashMap(map)

    override fun getString(key: String, defValue: String?): String? =
        map[key] as? String ?: defValue

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
        when (val value = map[key]) {
            is Set<*> -> value.filterIsInstance<String>().toMutableSet()
            else -> defValues
        }

    override fun getInt(key: String, defValue: Int): Int = map[key] as? Int ?: defValue

    override fun getLong(key: String, defValue: Long): Long = map[key] as? Long ?: defValue

    override fun getFloat(key: String, defValue: Float): Float = map[key] as? Float ?: defValue

    override fun getBoolean(key: String, defValue: Boolean): Boolean =
        map[key] as? Boolean ?: defValue

    override fun contains(key: String): Boolean = map.containsKey(key)

    override fun edit(): SharedPreferences.Editor = MapEditor(map)

    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = Unit

    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = Unit

    private class MapEditor(private val map: MutableMap<String, Any?>) : SharedPreferences.Editor {
        private val removals = ArrayList<String>()

        override fun putString(key: String, value: String?): SharedPreferences.Editor =
            apply(key, value)

        override fun putStringSet(
            key: String,
            values: MutableSet<String>?,
        ): SharedPreferences.Editor = apply(key, values?.toMutableSet())

        override fun putInt(key: String, value: Int): SharedPreferences.Editor = apply(key, value)

        override fun putLong(key: String, value: Long): SharedPreferences.Editor = apply(key, value)

        override fun putFloat(key: String, value: Float): SharedPreferences.Editor =
            apply(key, value)

        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor =
            apply(key, value)

        override fun remove(key: String): SharedPreferences.Editor {
            removals += key
            return this
        }

        override fun clear(): SharedPreferences.Editor {
            map.clear()
            return this
        }

        override fun commit(): Boolean {
            removals.forEach { key -> map.remove(key) }
            return true
        }

        override fun apply() = Unit

        private fun apply(key: String, value: Any?): SharedPreferences.Editor {
            removals -= key
            if (value == null) map.remove(key) else map[key] = value
            return this
        }
    }
}

/**
 * 「隐藏图标」里可选的图标项，列表与 ColorOS 自带的「状态栏图标」页对齐。
 *
 * key 会写进 [ModulePreferences.KEY_HIDDEN_STATUS_ICONS]；key 一旦发布就不能改，
 * 否则已保存的选择会失效。状态栏视图归属到哪个选项，由 `logic/icon/IconRules.kt` 按 slot 关键字匹配。
 */
internal enum class StatusIconOption(val key: String) {
    StatusBar("statusbar"),
    Signal("signal"),
    NetworkActivity("activity"),
    NetworkType("type"),
    NetSpeed("netspeed"),
    Battery("battery"),
    Clock("clock"),
    Bluetooth("bluetooth"),
    Hd("hd"),
    Volume("volume"),
    Nfc("nfc"),
    Headset("headset"),
    Alarm("alarm"),
    Saver("saver"),
    Performance("performance"),
    Zen("zen"),
    Vpn("vpn"),
    Location("location"),
    ;

    companion object {
        /** 「信号」打开时整套一起隐藏的网络图标（含信号本身）。 */
        val SIGNAL_GROUP: Set<StatusIconOption> = setOf(Signal, NetworkType, NetworkActivity)

        fun ofKey(key: String): StatusIconOption? = entries.firstOrNull { it.key == key }
    }
}

/**
 * 滚动通知左侧图标的来源。
 *
 * 存储值属于已发布配置格式，不要改作其他含义：
 * 1. [FollowSystem]（0）：用通知自带的小图标（默认）；
 * 2. [Monochrome]（1）：复用「系统相关 → 通知图标 → 图标样式」的取图逻辑，把图标压成单色字形。
 *
 * 单色图标走的是同一份取图逻辑，**但不看「图标样式」的开关**——
 * 那边关掉不影响这里，滚动通知要单色就单色。
 */
internal enum class StatusTickerIconMode(val storedValue: Int) {
    /** 跟随系统：直接用通知的小图标。 */
    FollowSystem(0),

    /** 单色图标：与「图标样式」同一套取图。 */
    Monochrome(1),
    ;

    companion object {
        fun fromStoredValue(value: Int): StatusTickerIconMode =
            entries.firstOrNull { it.storedValue == value } ?: FollowSystem
    }
}

/** 「轻量打开」的启动场景；存储值参与 `场景:包名` 名单编码。 */
internal enum class ZoomScenario(val storedValue: String) {
    Notice("notice"),
    HeadsUp("heads_up"),
    ControlCenter("control_center"),
    InterApp("inter_app"),
    Clipboard("clipboard"),
}
