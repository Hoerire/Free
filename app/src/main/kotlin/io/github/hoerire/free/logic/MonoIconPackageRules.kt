package io.github.hoerire.free.logic

/**
 * 通知图标按包名的取图策略（纯逻辑，不依赖 android.*，可在 JVM 单测验证）。
 *
 * 只回答「这个包名走哪条取图链路」：是否使用内置 logo、是否填内部透明孔、是否允许线稿提取、
 * 单色来源取应用图标还是通知自带图标。本对象不产生像素；提取、上色与适配画布由其它对象与
 * hook 层完成。
 */
internal object MonoIconPackageRules {
    /** 按包名定制的单色策略用到的包名（调用方与纯 JVM 单测共享）。 */
    const val QQ_PACKAGE = "com.tencent.mobileqq"
    const val DOUBAO_PACKAGE = "com.larus.nova"
    const val FANQIE_PACKAGE = "com.dragon.read"

    /** 美团：强制走应用图标黑白灰，不做抠图/剪影；灰度映射固定为亮色页面反相、暗色页面原样（见 [MonoIconTintRules.grayscaleValue]）。 */
    const val MEITUAN_PACKAGE = "com.sankuai.meituan"

    /** 豆包通知图标优先使用的内置用户提供 logo 资源名（res/drawable-nodpi/<name>.webp）。 */
    const val DOUBAO_LOGO_RESOURCE = "doubao_notification_logo"

    /**
     * 内置用户提供 logo 的唯一包名表：包名 → 资源名（res/drawable-nodpi/<资源名>.webp）。
     *
     * 覆盖 9 款游戏（含和平精英旧包名共 10 个包名），只提供 alpha 墨迹掩码，由调用方按当前
     * 目标色上色。新增游戏/内置 logo 时只需：
     * 1. 在下面加一行「包名 to 资源名」（行尾注释应用名）；
     * 2. 把对应的 <资源名>.webp 放进 app/src/main/res/drawable-nodpi/；
     * 3. 新增内置 logo 时还需把资源名加入 res/raw/keep.xml 的 tools:keep，避免 R8 资源收缩删除动态引用资源。
     * 调用方通过 resources.getIdentifier 按资源名解析，不需要再改 when / R.drawable 映射。
     */
    val PROVIDED_LOGO_RESOURCES: Map<String, String> =
        linkedMapOf(
            "com.tencent.tmgp.sgame" to "honor_of_kings_notification_logo", // 王者荣耀
            "com.tencent.tmgp.cf" to "crossfire_notification_logo", // 穿越火线
            "com.tencent.tmgp.pubgmhd" to "game_for_peace_notification_logo", // 和平精英
            "com.tencent.tmgp.pubgm" to "game_for_peace_notification_logo", // 和平精英（旧版/渠道包名）
            "com.tencent.KiHan" to "naruto_notification_logo", // 火影忍者
            "com.tencent.tmgp.speedmobile" to "qq_speed_notification_logo", // QQ飞车
            "com.tencent.tmgp.cod" to "cod_notification_logo", // 使命召唤手游
            "com.tencent.tmgp.dnf" to "dnf_notification_logo", // 地下城与勇士手游
            "com.tencent.jkchess" to "golden_spatula_notification_logo", // 金铲铲之战
            "com.tencent.lolm" to "lol_mobile_notification_logo", // 英雄联盟手游
        )

    /** 所有使用内置游戏 logo 的包名集合（9 款游戏，含和平精英旧包名共 10 个），派生自 [PROVIDED_LOGO_RESOURCES]。 */
    val GAME_LOGO_PACKAGES: Set<String> = PROVIDED_LOGO_RESOURCES.keys

    /**
     * 手绘 / 描摹字形 / 软件更新字形使用的包名（仅用于集中登记与核对）。
     *
     * 包名唯一来源是 [NotificationIconPackages.HAND_DRAWN_PACKAGES]；字形数据本身仍维护在
     * NotificationIconOverrides 中（GLYPHS / TRACED_GLYPHS / SOFTWARE_UPDATE_PACKAGES），
     * 增删字形时只改包名表与 NotificationIconOverrides，本表自动跟随。
     */
    val HAND_DRAWN_PACKAGES: Set<String> = NotificationIconPackages.HAND_DRAWN_PACKAGES

    /**
     * 所有按包名适配的应用包名总表（供核对/排查/单测使用，不参与运行时判断）。
     *
     * 汇总所有按包名适配的应用：
     * - QQ / 豆包 / 番茄 / 美团：各有独立的特殊策略常量与函数，见本对象上方常量；
     * - 内置 logo 游戏：全部派生自 [PROVIDED_LOGO_RESOURCES] 的 keys，新增时只改这张表；
     * - 手绘 / 描摹 / 软件更新字形：派生自 [HAND_DRAWN_PACKAGES]，字形自身数据仍在
     *   NotificationIconOverrides 中维护。
     */
    val ADAPTED_PACKAGES: Set<String> =
        buildSet {
            add(QQ_PACKAGE)
            add(DOUBAO_PACKAGE)
            add(FANQIE_PACKAGE)
            add(MEITUAN_PACKAGE)
            addAll(PROVIDED_LOGO_RESOURCES.keys)
            addAll(HAND_DRAWN_PACKAGES)
        }

    /** 框架包（framework-res）：系统服务以该包名发通知（如 LSPosed 状态/模块更新通知）。 */
    const val ANDROID_PACKAGE = "android"

    /** Shell：常代发其它模块/工具的通知（如 BatteryRecorder）。 */
    const val SHELL_PACKAGE = "com.android.shell"

    /** SystemUI：开发者选项、截图等系统提示通知。 */
    const val SYSTEMUI_PACKAGE = "com.android.systemui"

    /** QQ：亮色页面与暗色页面都统一成实心剪影（唯一启用内部孔填充的应用）。 */
    fun isAlwaysSolidSilhouette(pkg: String?): Boolean = pkg == QQ_PACKAGE

    /** 豆包：优先直接展示内置的用户提供 logo（原样保留白底/脸部/黑发/围巾与透明背景）。 */
    fun usesProvidedDoubaoLogo(pkg: String?): Boolean = pkg == DOUBAO_PACKAGE

    /**
     * 王者荣耀 / 穿越火线 / 和平精英 / 火影忍者 / QQ飞车 / 使命召唤 / 地下城与勇士 /
     * 金铲铲之战 / 英雄联盟手游：优先使用内置的用户提供 logo。
     *
     * 与豆包不同，游戏 logo 是透明底黑色墨迹，只取 alpha 作为掩码，由调用方按当前 tint 上色。
     */
    fun usesProvidedGameLogo(pkg: String?): Boolean =
        pkg != null && PROVIDED_LOGO_RESOURCES.containsKey(pkg)

    /** 游戏包名对应的内置 logo 资源名（res/drawable-nodpi/<name>.webp）；非游戏返回 null。 */
    fun gameLogoResourceName(pkg: String?): String? =
        if (pkg == null) null else PROVIDED_LOGO_RESOURCES[pkg]

    /** 豆包：logo 资源不可用时的回退，从原应用图标生成保留头像细节的单色掩码。 */
    fun usesOriginalAppIconSilhouette(pkg: String?): Boolean = pkg == DOUBAO_PACKAGE

    /**
     * 是否填充被外轮廓包住的内部透明孔。
     *
     * - QQ：亮色页面（深 tint）与暗色页面（亮 tint）都填，统一为实心企鹅剪影；
     * - 番茄小说：恒不填，亮色与暗色页面都保留原始透明细节；
     * - 豆包：不填（主路径走头像细节 [MonoIconInkExtraction.doubaoDetailMask]；回退到默认链路时也保留原始透明细节）；
     * - 其它所有应用（含微信、DSH 等默认应用）：无论亮色还是暗色页面都不填，
     *   保留图标原始 alpha 与透明镂空细节，避免暗色页面被填成实心而丢失细节。
     *
     * [targetColor] 仅为保持调用方与测试签名兼容而保留，不影响判定。
     * [packages] 可同时传通知包名与图标视图包名；任一命中特殊包名即按特殊策略处理，
     * 番茄 / 豆包优先于 QQ，避免通知包名不一致时误命中。
     */
    @Suppress("UNUSED_PARAMETER")
    fun shouldFillEnclosedHoles(targetColor: Int, vararg packages: String?): Boolean {
        if (packages.any { it == FANQIE_PACKAGE }) return false
        if (packages.any { it == DOUBAO_PACKAGE }) return false
        return packages.any { it == QQ_PACKAGE }
    }

    /**
     * 是否允许走「不透明多色底板 + 深色线稿」提取分支（Tiger Trade）。
     *
     * 番茄 / QQ / 豆包不走线稿提取：三者各有固定的取图链路（豆包走头像细节链路），线稿提取会改变它们的输出。
     */
    fun allowsPlateInkExtraction(vararg packages: String?): Boolean =
        packages.none { it == FANQIE_PACKAGE || it == QQ_PACKAGE || it == DOUBAO_PACKAGE }

    /**
     * 系统 / Shell / 框架通知是否改用「通知自带的 smallIcon」作为单色来源。
     *
     * 普通第三方应用仍保持「应用图标唯一来源」；但系统组件（framework pkg=android、
     * Shell、SystemUI，以及 PackageManager 判定为系统包/系统 uid 的预装系统应用）发出的
     * 通知，其 PackageManager 应用图标往往只是通用系统图标（framework 的
     * android.R.mipmap.ic_launcher_android、Shell 无自带图标时的默认图标等），并不代表
     * 通知身份；真正身份在通知自己的 smallIcon 里（LSPosed 的 BITMAP 图标、Shell 代发
     * 的 BatteryRecorder 资源图标、SystemUI 的 stat_* 图标等）。这类通知改用通知自带图标，
     * 保留其 alpha / 图案做统一单色 tint，不套用 PackageManager 应用图标。
     *
     * 已登记包名适配的包（[ADAPTED_PACKAGES]：QQ/豆包/番茄/美团/游戏/手绘/描摹/软件更新等）
     * 即使预装在系统分区也仍走各自既有链路，避免系统包判定覆盖既有适配。
     *
     * @param isSystemPackage 调用方按 PackageManager 判定的系统包（FLAG_SYSTEM /
     *   FLAG_UPDATED_SYSTEM_APP 或系统 uid）；纯逻辑单测直接传入。
     */
    fun usesNotificationIconSource(pkg: String?, isSystemPackage: Boolean): Boolean {
        if (pkg.isNullOrEmpty()) return false
        if (pkg in ADAPTED_PACKAGES) return false
        return isSystemPackage ||
            pkg == ANDROID_PACKAGE ||
            pkg == SHELL_PACKAGE ||
            pkg == SYSTEMUI_PACKAGE
    }
}
