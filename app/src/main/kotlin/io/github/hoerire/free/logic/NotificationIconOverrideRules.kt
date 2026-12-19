package io.github.hoerire.free.logic

/** 按包名登记的手绘字形种类；每种在 hook/NotificationIconOverrideGlyphPaths 里有一个对应的 Path 构造函数。 */
internal enum class NotificationIconOverrideGlyph {
    CHAT,
    PHONE,
    ONEPLUS_COMMUNITY,
    CC,
    SOFTWARE_UPDATE,
    APP_STORE,
    CLOCK,
    GALLERY,
    TAOBAO,
    BAIDU_NETDISK,
    WEATHER,
    SECURITY_PERMISSION,
}

/** 一条通知选中的字形来源；[NotificationIconOverrideSelection.None] 表示没有命中，由自动链路取图。 */
internal sealed class NotificationIconOverrideSelection {
    /** 手绘字形。 */
    data class HandDrawn(val glyph: NotificationIconOverrideGlyph) : NotificationIconOverrideSelection()

    /** 描摹字形的轮廓数据串，格式见 [NotificationIconOverrideGlyphData.TRACED_GLYPHS]。 */
    data class Traced(val data: String) : NotificationIconOverrideSelection()

    /** 没有命中任何字形表。 */
    object None : NotificationIconOverrideSelection()
}

/**
 * 通知图标按包名替换字形的选择规则：只做字符串与集合判断，不构造绘制对象。
 *
 * 候选顺序：未接来电（按通知元数据）→ 手绘登记表（按包名）→ 描摹数据表（按包名）→
 * 软件更新（按包名与通知元数据）。前一项命中即返回，不再看后一项。
 */
internal object NotificationIconOverrideRules {
    private val SMS_PACKAGES: Set<String> = NotificationIconPackages.SMS_PACKAGES

    /** 一加社区：旧版本包名为 com.oneplus.community，一并覆盖。 */
    private val ONEPLUS_COMMUNITY_PACKAGES: Set<String> =
        NotificationIconPackages.ONEPLUS_COMMUNITY_PACKAGES

    /** CC 加速器。 */
    private val CC_PACKAGES: Set<String> = setOf(NotificationIconPackages.CC_SPEED_PACKAGE)

    /**
     * 应用商店：ColorOS 是 com.heytap.market（可可商店），老 OPPO 机型是 com.oppo.market。
     *
     * 原图标是渐变底上的购物袋，抠图后只剩一圈碎边，认不出是商店。
     */
    private val APP_STORE_PACKAGES: Set<String> = NotificationIconPackages.APP_STORE_PACKAGES

    /**
     * 时钟：ColorOS 是 com.coloros.alarmclock（Clock.apk），AOSP / 一加各留一个包名。
     *
     * 原图标是白底表盘 + 60 个刻钟 + 12/3/6/9 数字 + 蓝针；单色下只保留表圈、刻钟和指针。
     */
    private val CLOCK_PACKAGES: Set<String> = NotificationIconPackages.CLOCK_PACKAGES

    /** 天气：原图标是蓝底 + 云 + 后面的太阳。 */
    private val WEATHER_PACKAGES: Set<String> = NotificationIconPackages.WEATHER_PACKAGES

    /**
     * 安全隐私（权限管理）：原图标是蓝底 + 细线白盾牌 + 钥匙孔。
     * 自动抠图只剩 1px 细线，状态栏尺寸下几乎看不见，因此按原图标加粗重画。
     */
    private val SECURITY_PERMISSION_PACKAGES: Set<String> =
        NotificationIconPackages.SECURITY_PERMISSION_PACKAGES

    /** 相册：系统通知的图标经状态栏包装后提取失败，直接画相册相框 + 山 + 太阳。 */
    private val GALLERY_PACKAGES: Set<String> = setOf(NotificationIconPackages.GALLERY_PACKAGE)

    /** 淘宝：原图标是橙底白「淘」+ 左上黄点，通知里解析不出来，直接描字形。 */
    private val TAOBAO_PACKAGES: Set<String> = setOf(NotificationIconPackages.TAOBAO_PACKAGE)

    private val BAIDU_NETDISK_PACKAGES: Set<String> =
        setOf(NotificationIconPackages.BAIDU_NETDISK_PACKAGE)

    /**
     * 软件更新 / 系统升级：不同机型包名不同，三个均覆盖。
     * channel / tag 中带 OTA 关键词的通知另由 [isSoftwareUpdate] 识别。
     */
    private val SOFTWARE_UPDATE_PACKAGES: Set<String> =
        NotificationIconPackages.SOFTWARE_UPDATE_PACKAGES

    /**
     * 手绘字形的包名登记表：包名集合 → 字形种类，先登记的先匹配。
     *
     * 只登记自动链路认不出来的应用，不以「手绘更好看」为由登记；自动链路的多层取图见
     * hook/NotificationIconMonoViewProcessor.onView。未接来电与软件更新按通知元数据识别，
     * 不在本表，分别由 [isMissedCall] 与 [isSoftwareUpdate] 判定。
     *
     * 登记原因（自动链路认不出来的表现）：
     * - 短信：ColorOS 给的图标是「绿底板 + 两个浅色气泡」，抠掉底板只剩前一个气泡，改画标准气泡；
     * - 一加社区：原生图标是「红底 + 白色数字 1」，抠图后只剩一个数字，认不出是哪个应用，
     *   改画 OnePlus 的「1+」标记；
     * - CC 加速器：通知图标就是桌面图标（深色底 + 青色 CC 旋涡 + 发光 +「永久免费」文字），
     *   区域生长会沿发光区域覆盖主图案，仅余文字碎片，改画「CC」两个环；
     * - 应用商店、时钟、相册、淘宝、天气、安全隐私：见各自包名集合的说明。
     */
    val HAND_DRAWN_GLYPHS: List<Pair<Set<String>, NotificationIconOverrideGlyph>> =
        listOf(
            SMS_PACKAGES to NotificationIconOverrideGlyph.CHAT,
            ONEPLUS_COMMUNITY_PACKAGES to NotificationIconOverrideGlyph.ONEPLUS_COMMUNITY,
            CC_PACKAGES to NotificationIconOverrideGlyph.CC,
            APP_STORE_PACKAGES to NotificationIconOverrideGlyph.APP_STORE,
            CLOCK_PACKAGES to NotificationIconOverrideGlyph.CLOCK,
            GALLERY_PACKAGES to NotificationIconOverrideGlyph.GALLERY,
            TAOBAO_PACKAGES to NotificationIconOverrideGlyph.TAOBAO,
            BAIDU_NETDISK_PACKAGES to NotificationIconOverrideGlyph.BAIDU_NETDISK,
            WEATHER_PACKAGES to NotificationIconOverrideGlyph.WEATHER,
            SECURITY_PERMISSION_PACKAGES to NotificationIconOverrideGlyph.SECURITY_PERMISSION,
        )

    /**
     * 按通知与包名选出一个字形来源。
     *
     * 未接来电、软件更新用通知元数据识别；调用方没有通知元数据时各参数传 null，
     * 此时只按 pkg 匹配包名表。
     *
     * @param pkg      通知所属应用包名
     * @param category 通知 category（未接来电 = missed_call）
     * @param tag      通知 tag（ColorOS 是 MissedCallNotifierImplExt）
     * @param channel  通知 channel id（ColorOS 是 contacts_missed_call_notification_channel_id）
     */
    fun select(
        pkg: String?,
        category: String?,
        tag: String?,
        channel: String?,
    ): NotificationIconOverrideSelection {
        if (isMissedCall(category, tag, channel)) {
            return NotificationIconOverrideSelection.HandDrawn(NotificationIconOverrideGlyph.PHONE)
        }
        if (pkg != null) {
            HAND_DRAWN_GLYPHS.firstOrNull { pkg in it.first }?.let {
                return NotificationIconOverrideSelection.HandDrawn(it.second)
            }
            NotificationIconOverrideGlyphData.TRACED_GLYPHS[pkg]?.let {
                return NotificationIconOverrideSelection.Traced(it)
            }
        }
        if (isSoftwareUpdate(pkg, category, tag, channel)) {
            return NotificationIconOverrideSelection.HandDrawn(NotificationIconOverrideGlyph.SOFTWARE_UPDATE)
        }
        return NotificationIconOverrideSelection.None
    }

    /** 该包名是否在描摹数据表里（这类字形用 EVEN_ODD 挖空）。 */
    fun isTracedGlyph(pkg: String?): Boolean =
        pkg != null && pkg in NotificationIconOverrideGlyphData.TRACED_GLYPHS

    /**
     * 该包名是否在按包名登记的手绘 / 描摹 / 软件更新字形表里。
     *
     * 只查字符串集合，也不看通知的 category / tag / channel。
     */
    fun hasPackageOverride(pkg: String?): Boolean =
        pkg != null &&
            (HAND_DRAWN_GLYPHS.any { pkg in it.first } ||
                pkg in NotificationIconOverrideGlyphData.TRACED_GLYPHS ||
                pkg in SOFTWARE_UPDATE_PACKAGES)

    /**
     * 未接来电识别：category 精确匹配 missed_call，或 tag / channel 含 missedcall / missed_call。
     *
     * ColorOS 的未接来电通知沿用联系人应用图标，需要靠这些字段换成听筒。
     */
    fun isMissedCall(category: String?, tag: String?, channel: String?): Boolean {
        if (category == "missed_call") return true
        val haystack =
            ((tag ?: "") + " " + (channel ?: "")).lowercase()
        return haystack.contains("missedcall") || haystack.contains("missed_call")
    }

    /**
     * 软件更新通知的识别：包名优先，其次看 channel / tag / category 里的关键词。
     *
     * 各机型 OTA 的包名与 channel 都不一样（ColorOS 是 com.oplus.ota，
     * 升级包又可能走 romupdate / cota），只按包名匹配会漏掉其余机型。
     */
    fun isSoftwareUpdate(
        pkg: String?,
        category: String?,
        tag: String?,
        channel: String?,
    ): Boolean {
        if (pkg != null && pkg in SOFTWARE_UPDATE_PACKAGES) return true
        val haystack = ((tag ?: "") + " " + (channel ?: "") + " " + (category ?: "")).lowercase()
        return haystack.contains("software_update") ||
            haystack.contains("softwareupdate") ||
            haystack.contains("ota_update") ||
            haystack.contains("rom_update")
    }
}
