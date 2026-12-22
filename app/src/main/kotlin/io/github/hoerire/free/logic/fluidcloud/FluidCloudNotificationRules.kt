package io.github.hoerire.free.logic.fluidcloud

// 流体云通知：通知是否进原生胶囊的纯规则、过滤名单匹配。
//
// 这一层不依赖 Android：通知特征由钩子层（hook/fluidcloud）从 StatusBarNotification /
// Ranking 预处理成布尔值后传入，这里只做判定，便于在 JVM 里逐条验证。

/**
 * 一条通知的流体云特征。
 *
 * 所有布尔都由调用方预处理：钩子层读取 [android.app.Notification] 的 category、flags、extras
 * 与 Ranking 后填入，规则本身不接触任何 Android 类型。
 *
 * @param packageName 通知来源包名。
 * @param userId 通知所属用户（分身用户大于 0）。
 * @param isOngoing 常驻通知（FLAG_ONGOING_EVENT、FLAG_NO_CLEAR 或前台服务通知，含进度类）；一律不进胶囊。
 * @param isGroupSummary 分组汇总行（FLAG_GROUP_SUMMARY）；真正的子通知各自判定。
 * @param isCall 来电或通话中通知（category=call、电话／通话界面包、voip 渠道）。
 * @param isAlarm 闹钟通知（category=alarm）。
 * @param isEmergency 紧急广播类通知（小区广播包名或渠道）。
 * @param isFullScreen 带全屏意图的通知。
 * @param isMedia 媒体播放通知（category=transport 或 MediaStyle 模板）。
 * @param isNativeLiveAlert ColorOS 自己的流体云通道（extras 含 oplusLiveAlertOptions
 *   或任一 oplus.livealert.* / oplus.aod.* 键）；这类通知交给系统原生呈现。
 * @param isFiltered 在用户的应用过滤名单里。
 * @param isSuspended 应用被挂起（Ranking.isSuspended）。
 * @param hasSmallIcon 通知自带小图标；没有图标时原生胶囊左侧为空，不进胶囊。
 * @param isSystemSource 系统来源（android / SystemUI / category=sys / 全部用户）。
 */
internal data class FluidCloudNotificationFacts(
    val packageName: String,
    val userId: Int,
    val isOngoing: Boolean = false,
    val isGroupSummary: Boolean = false,
    val isCall: Boolean = false,
    val isAlarm: Boolean = false,
    val isEmergency: Boolean = false,
    val isFullScreen: Boolean = false,
    val isMedia: Boolean = false,
    val isNativeLiveAlert: Boolean = false,
    val isFiltered: Boolean = false,
    val isSuspended: Boolean = false,
    val hasSmallIcon: Boolean = true,
    val isSystemSource: Boolean = false,
)

/** 规则结论。 */
internal enum class FluidCloudVerdict {
    /** 交给系统原生呈现（原生流体云通道），不进我们的胶囊。 */
    Native,

    /** 进原生胶囊。 */
    Capsule,

    /** 不进胶囊，也不改原通知。 */
    Exclude,
}

/**
 * 流体云通知的判定规则。
 *
 * 判定顺序固定，每一条都对应一条可搜索的诊断码（见钩子层 FluidCloudHookInstaller）：
 * 1. 过滤名单命中 → [FluidCloudVerdict.Exclude]；
 * 2. ColorOS 原生流体云通知 → [FluidCloudVerdict.Native]，避免同一通知出现两个胶囊；
 * 3. 来电／闹钟／紧急广播／全屏／媒体／分组汇总 → [FluidCloudVerdict.Exclude]；
 * 4. 常驻通知 → [FluidCloudVerdict.Exclude]：这类通知长期留在通知栏，进胶囊就会常驻状态栏，
 *    进度类还会每秒刷新；来电、媒体等通知通常同时是常驻通知，由前一条更具体的原因先行排除；
 * 5. 应用被挂起、没有小图标、系统来源 → [FluidCloudVerdict.Exclude]；
 * 6. 其余 → [FluidCloudVerdict.Capsule]。
 */
internal object FluidCloudNotificationRules {
    /** 与 android.app.Notification.CATEGORY_* 常量相同的字符串；此处不引用 Android 类。 */
    private const val CATEGORY_CALL = "call"
    private const val CATEGORY_ALARM = "alarm"
    private const val CATEGORY_TRANSPORT = "transport"
    private const val CATEGORY_SYSTEM = "sys"

    /** 电话与通话界面：这些包的通知不进胶囊，由系统按来电样式呈现。 */
    private val CALL_PACKAGES =
        setOf(
            "com.android.server.telecom",
            "com.android.phone",
            "com.android.incallui",
        )

    /** 系统来源的包名。 */
    private val SYSTEM_PACKAGES =
        setOf(
            "android",
            "com.android.systemui",
        )

    /** UserHandle.USER_ALL：发给全部用户的通知不进胶囊。 */
    private const val USER_ALL = -1

    private const val NATIVE_OPTION_KEY = "oplusLiveAlertOptions"
    private val NATIVE_KEY_PREFIXES = listOf("oplus.livealert.", "oplus.aod.")

    /**
     * 判定一条通知的归宿。
     *
     * 调用方只需保证各布尔已按通知特征填好；这里不再读取任何对象。
     * 具体原因见 [reason]，两者顺序一致。
     */
    fun classify(facts: FluidCloudNotificationFacts): FluidCloudVerdict =
        when (val cause = reason(facts)) {
            null -> FluidCloudVerdict.Capsule
            REASON_NATIVE -> FluidCloudVerdict.Native
            else -> FluidCloudVerdict.Exclude
        }

    /** 不进胶囊（或交给原生）的第一条原因；可进胶囊时返回 null。钩子层用它拼诊断码。 */
    fun reason(facts: FluidCloudNotificationFacts): String? {
        if (facts.isFiltered) return "FILTERED"
        if (facts.isNativeLiveAlert) return REASON_NATIVE
        if (facts.isCall) return "CALL"
        if (facts.isAlarm) return "ALARM"
        if (facts.isEmergency) return "EMERGENCY"
        if (facts.isFullScreen) return "FULLSCREEN"
        if (facts.isMedia) return "MEDIA"
        if (facts.isGroupSummary) return "GROUP_SUMMARY"
        if (facts.isOngoing) return "ONGOING"
        if (facts.isSuspended) return "SUSPENDED"
        if (!facts.hasSmallIcon) return "NO_ICON"
        if (facts.isSystemSource) return "SYSTEM_SOURCE"
        return null
    }

    /** [reason] 里表示「交给系统原生呈现」的取值。 */
    const val REASON_NATIVE = "NATIVE_LIVE_ALERT"

    /**
     * extras 里是否带 ColorOS 原生流体云／息屏通道的键。
     *
     * [extrasKeys] 为通知 extras 的全部键名；命中 [NATIVE_OPTION_KEY] 或任一
     * [NATIVE_KEY_PREFIXES] 前缀即视为原生通道。
     */
    fun isNativeLiveAlert(extrasKeys: Collection<String>?): Boolean {
        if (extrasKeys.isNullOrEmpty()) return false
        return extrasKeys.any { key -> isNativeLiveAlertKey(key) }
    }

    /** 单个键是否属于原生流体云通道。 */
    fun isNativeLiveAlertKey(key: String?): Boolean {
        if (key.isNullOrEmpty()) return false
        if (key == NATIVE_OPTION_KEY) return true
        return NATIVE_KEY_PREFIXES.any { key.startsWith(it) }
    }

    /**
     * 是否在过滤名单里。
     *
     * 名单元素沿用气泡／滚动通知的编码：主应用为 `包名`，分身为 `包名#userId`；
     * 为了容忍设置层统一带后缀的写法，主用户同时接受 `包名#0`。
     */
    fun isFiltered(filter: Set<String>, packageName: String?, userId: Int): Boolean {
        if (filter.isEmpty() || packageName.isNullOrEmpty()) return false
        if (userId > 0) return filter.contains("$packageName#$userId")
        return filter.contains(packageName) || filter.contains("$packageName#0")
    }

    /** 是否为来电／通话类通知。 */
    fun isCall(packageName: String?, category: String?, channelId: String?): Boolean {
        if (category == CATEGORY_CALL) return true
        if (packageName != null && packageName in CALL_PACKAGES) return true
        return channelId?.contains("voip", ignoreCase = true) == true
    }

    /** 是否为闹钟通知。 */
    fun isAlarm(category: String?): Boolean = category == CATEGORY_ALARM

    /**
     * 是否为紧急广播类通知：小区广播包名，或渠道 id 含广播／紧急字样。
     */
    fun isEmergency(packageName: String?, channelId: String?): Boolean {
        val pkg = packageName?.lowercase() ?: return false
        if (pkg.contains("cellbroadcastreceiver") || pkg.contains("emergency")) return true
        val channel = channelId?.lowercase() ?: return false
        return channel.contains("broadcastmessages") || channel.contains("emergency")
    }

    /** 是否为媒体播放通知：category=transport，或模板名含 MediaStyle（装饰类模板也包含这个词）。 */
    fun isMedia(category: String?, template: String?): Boolean {
        if (category == CATEGORY_TRANSPORT) return true
        return !template.isNullOrEmpty() && template.contains("MediaStyle", ignoreCase = true)
    }

    /** 是否为系统来源：框架／SystemUI 包、category=sys 或发给全部用户。 */
    fun isSystemSource(packageName: String?, category: String?, userId: Int): Boolean {
        if (category == CATEGORY_SYSTEM) return true
        if (userId == USER_ALL) return true
        return packageName != null && packageName in SYSTEM_PACKAGES
    }

    /** 分组汇总行（FLAG_GROUP_SUMMARY）。 */
    fun isGroupSummary(flags: Int): Boolean = (flags and 0x200) != 0

    /**
     * 是否带 FLAG_ONGOING_EVENT。
     *
     * 只读这一个标志位；[FluidCloudNotificationFacts.isOngoing] 要的是完整的常驻判定
     * （另含 FLAG_NO_CLEAR 与前台服务标志），由钩子层复用滚动通知的同一份判定后传入。
     */
    fun isOngoing(flags: Int): Boolean = (flags and 0x2) != 0
}
