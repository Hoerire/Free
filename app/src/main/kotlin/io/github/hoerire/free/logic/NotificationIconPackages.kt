package io.github.hoerire.free.logic

/**
 * 按包名适配单色通知图标的包名总表（纯 JVM，单一来源）。
 *
 * - 手绘 / 系统更新 / 描摹字形的包名由 logic/NotificationIconOverrideRules（登记表）
 *   使用，字形数据本身仍维护在该对象的 GLYPHS / TRACED_GLYPHS 中；
 * - [HAND_DRAWN_PACKAGES] 供 [MonoIconLogic.HAND_DRAWN_PACKAGES] 与核对/单测使用；
 * - 新增按包名适配的应用时只改这一张表，并同步在 NotificationIconOverrideRules 的登记表与 NotificationIconOverrideGlyphData 的数据表中添加字形。
 */
internal object NotificationIconPackages {
    /** 短信。 */
    val SMS_PACKAGES: Set<String> =
        setOf(
            "com.android.mms",
            "com.android.messaging",
            "com.google.android.apps.messaging",
        )

    /** 一加社区（老版本包名为 com.oneplus.community，一并涵盖）。 */
    val ONEPLUS_COMMUNITY_PACKAGES: Set<String> =
        setOf(
            "com.oneplus.member",
            "com.oneplus.community",
        )

    /** CC 加速器。 */
    const val CC_SPEED_PACKAGE = "cn.ccspeed.hw"

    /** 应用商店：ColorOS（可可商店）与老 OPPO 机型。 */
    val APP_STORE_PACKAGES: Set<String> =
        setOf(
            "com.heytap.market",
            "com.oppo.market",
        )

    /** 时钟：ColorOS / OPLUS / AOSP / Google。 */
    val CLOCK_PACKAGES: Set<String> =
        setOf(
            "com.coloros.alarmclock",
            "com.oplus.alarmclock",
            "com.android.deskclock",
            "com.google.android.deskclock",
        )

    /** 安全隐私（权限管理）：ColorOS 17 为 com.oplus.securitypermission，老版本为 com.coloros.securitypermission。 */
    val SECURITY_PERMISSION_PACKAGES: Set<String> =
        setOf(
            "com.oplus.securitypermission",
            "com.coloros.securitypermission",
        )

    /** 相册（ColorOS 相册，回收站/删除提醒等系统通知）。 */
    const val GALLERY_PACKAGE = "com.coloros.gallery3d"

    /** 淘宝。 */
    const val TAOBAO_PACKAGE = "com.taobao.taobao"

    /** 百度网盘。 */
    const val BAIDU_NETDISK_PACKAGE = "com.baidu.netdisk"

    /** 天气。 */
    val WEATHER_PACKAGES: Set<String> =
        setOf(
            "com.coloros.weather2",
            "com.coloros.weather",
            "com.oplus.weather",
        )

    /** 软件更新 / 系统升级。 */
    val SOFTWARE_UPDATE_PACKAGES: Set<String> =
        setOf(
            "com.oplus.ota",
            "com.oplus.romupdate",
            "com.oplus.cota",
        )

    /** 描摹字形：京东 / 美团外卖 / 支付宝 / FinShell 钱包 / 中国电信 / 拼多多 / 闲鱼 / Nano。 */
    const val JD_PACKAGE = "com.jingdong.app.mall"
    const val MEITUAN_TAKEOUT_PACKAGE = "com.sankuai.meituan.takeoutnew"
    const val ALIPAY_PACKAGE = "com.eg.android.AlipayGphone"
    const val FINSHELL_WALLET_PACKAGE = "com.finshell.wallet"
    const val CHINA_TELECOM_PACKAGE = "com.ct.client"

    /**
     * 拼多多：按包名写死手绘/描摹字形。
     *
     * 用户要求「无论拼多多如何更新、图标如何变化均使用该字形」：新版本启动图/应用图标/
     * 通知内容图标再怎么换，单色通知图标始终渲染这张描摹好的「拼多多」字样，
     * 不会再被应用图标更新或通知自带图标覆盖。
     */
    const val PINDUODUO_PACKAGE = "com.xunmeng.pinduoduo"

    /**
     * 闲鱼：用「闲鱼」两个中文字的字形当单色通知图标。
     *
     * 原图标是黄底 + 白色「闲鱼」字样 + 鱼头，抠图在状态栏尺寸下只剩碎块、认不出是哪个应用；
     * 直接把两个字描摹成 24 网格字形（见 NotificationIconOverrideGlyphData 的 TRACED_GLYPHS），
     * 与闲鱼怎么更新、通知自带的图标怎么变化无关，始终渲染这一张。
     */
    const val IDLEFISH_PACKAGE = "com.taobao.idlefish"

    /**
     * Nano：用 logo 里那个「R」当单色通知图标。
     *
     * 用户要求「就用它里面那个 R 就行了」：从 1254px 的应用 logo（紫渐层底 + 白色粗体 R）里把那个 R
     * 整块描摹成 24 网格字形（见 NotificationIconOverrideGlyphData 的 TRACED_GLYPHS），
     * 中间那道斜切口原样保留、不补成完整字母；与 Nano 自身怎么更新、通知自带图标怎么变化无关。
     */
    const val NANO_PACKAGE = "com.nanocloud"

    val TRACED_PACKAGES: Set<String> =
        setOf(
            JD_PACKAGE,
            MEITUAN_TAKEOUT_PACKAGE,
            ALIPAY_PACKAGE,
            FINSHELL_WALLET_PACKAGE,
            CHINA_TELECOM_PACKAGE,
            PINDUODUO_PACKAGE,
            IDLEFISH_PACKAGE,
            NANO_PACKAGE,
        )

    /** 所有登记了手绘 / 描摹 / 软件更新字形 override 的包名。 */
    val HAND_DRAWN_PACKAGES: Set<String> =
        buildSet {
            addAll(SMS_PACKAGES)
            addAll(ONEPLUS_COMMUNITY_PACKAGES)
            add(CC_SPEED_PACKAGE)
            addAll(APP_STORE_PACKAGES)
            addAll(CLOCK_PACKAGES)
            add(GALLERY_PACKAGE)
            add(TAOBAO_PACKAGE)
            add(BAIDU_NETDISK_PACKAGE)
            addAll(WEATHER_PACKAGES)
            addAll(SECURITY_PERMISSION_PACKAGES)
            addAll(SOFTWARE_UPDATE_PACKAGES)
            addAll(TRACED_PACKAGES)
        }
}
