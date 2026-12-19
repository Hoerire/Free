// 剪贴板：内容分类、地址/电话/链接识别、链接应用匹配与文本规则。

package io.github.hoerire.free.logic

import java.util.Locale
import kotlin.math.abs

/**
 * 地址与坐标判定。
 *
 * 判定依据是地图应用复制到剪贴板的内容：一行完整地址（如「省市区街道门牌」），或分享链接下面的
 * 分行结构（地点名、地址、电话、营业时间）。地址逐行打分并取最像地址的一行，元数据行不计入；
 * 坐标对规整为「纬度,经度」。
 */
internal object ClipboardAddressRules {
    // --- 地址 / 坐标 ---------------------------------------------------------
    private val SENTENCE_END = Regex("[。！？!?；;]")
    private val CITY_WORDS = arrayOf("省", "自治区", "特别行政区", "市", "州")
    private val DISTRICT_WORDS = arrayOf("区", "县", "镇", "街道", "乡", "开发区", "新区")
    private val STREET_WORDS = arrayOf(
        "路", "街", "道", "巷", "号", "小区", "大厦", "广场", "村", "园", "苑", "里", "弄",
        "胡同", "大道", "号楼", "座", "栋", "中心", "商场", "酒店", "公寓", "产业园", "科技园",
    )

    /** 门牌号 / 楼栋号：一行文本成为地址的关键部分。 */
    private val HOUSE_NUMBER = Regex("\\d+\\s*(?:号|栋|座|楼|层|室|弄)")

    /** 地图应用在地址前面加的引导词。 */
    private val ADDRESS_LABEL = Regex(
        "(?i)^(?:详细)?(?:地址|位置|地点|导航到|目的地|收货地址|所在位置)\\s*[:：]\\s*",
    )

    /** 分享地点卡片的元数据行，不属于地址。 */
    private val MAP_METADATA_LINE = Regex(
        "电话|营业时间|人均|评分|点评|距离|距您|公里|千米|导航|路线|公交|驾车|步行|骑行|" +
            "分享|复制|收藏|来源|打开|查看|停车场|停车场入口|出入口|楼层|营业中|休息|" +
            "地图|高德|百度地图|腾讯地图|Google Maps|Apple 地图",
    )

    /** 「116.481028,39.989643」这类坐标对（十进制度）。 */
    private val COORDINATE_PAIR = Regex(
        "(-?\\d{1,3}\\.\\d{3,9})\\s*[,，]\\s*(-?\\d{1,3}\\.\\d{3,9})",
    )

    /** 英文地址样式：「1600 Amphitheatre Pkwy, Mountain View, CA 94043」。 */
    private val ADDRESS_EN = Regex(
        "^\\d{1,6}\\s+[^,]{2,60},\\s*[^,]{2,40}(?:,\\s*[A-Z]{2})?\\s*\\d{5}(?:-\\d{4})?$",
    )
    private val ADDRESS_EN_SUFFIX = Regex(
        "(?i)\\b(?:st|street|ave|avenue|rd|road|blvd|boulevard|dr|drive|ln|lane|way|" +
            "pkwy|parkway|ct|court|pl|place|hwy|highway|sq|square|ter|terrace)\\b",
    )

    /**
     * 保守的中文地址识别：一行文本必须含街道词，并且含门牌号或同时含省与市、区一类的行政区划，
     * 才算地址；只提到「市 / 区」的普通句子不算。
     *
     * 判定依据是地图应用复制到剪贴板的内容：一行完整地址（如「省市区街道门牌」），
     * 或分享链接下面的分行结构（地点名、地址、电话、营业时间）。
     * 因此逐行打分并取最像地址的一行，元数据行直接忽略。
     */
    fun address(text: String?): String? {
        if (text == null) return null
        val value = stripLabels(ClipboardTextRules.javaTrim(text))
        if (value.length < 6) return null

        var best: String? = null
        var bestScore = 0
        for (rawLine in ClipboardTextRules.LINE_BREAK.split(value)) {
            val line = stripLabels(ClipboardTextRules.javaTrim(rawLine))
            if (line.length < 6 || line.length > 120) continue
            val score = addressScore(line)
            if (score > bestScore) {
                bestScore = score
                best = line
            }
        }
        // 单行地址也要过与地点卡片单行相同的判定门槛。
        if (best == null && !value.contains("\n")) {
            if (addressScore(value) > 0) best = value
        }
        return best
    }

    fun addressScore(line: String): Int {
        if (line.length < 6 || line.length > 120) return 0
        if (!ClipboardTextRules.HAS_CJK.containsMatchIn(line) && !ADDRESS_EN.matches(line)) return 0
        if (SENTENCE_END.containsMatchIn(line)) return 0
        if (ClipboardLinkRules.firstUrl(line) != null || ClipboardPhoneRules.phoneNumber(line) != null) return 0

        if (ADDRESS_EN.matches(line) && ADDRESS_EN_SUFFIX.containsMatchIn(line)) {
            return 6
        }
        if (!ClipboardTextRules.HAS_CJK.containsMatchIn(line)) return 0

        val city = ClipboardTextRules.containsAny(line, CITY_WORDS)
        val district = ClipboardTextRules.containsAny(line, DISTRICT_WORDS)
        val street = ClipboardTextRules.containsAny(line, STREET_WORDS)
        val house = HOUSE_NUMBER.containsMatchIn(line) || ClipboardTextRules.HAS_DIGIT.containsMatchIn(line)
        if (MAP_METADATA_LINE.containsMatchIn(line)) return 0
        if (!street) return 0
        // 省市区 + 街道/门牌、市区 + 门牌、街道 + 门牌，都算合理的地址。
        if (city && district) return if (house) 5 else 4
        if (district) return if (house) 4 else 0
        if (city) return if (house) 3 else 0
        return if (house) 2 else 0
    }

    /** 去掉「地址：」这类前置标签与首尾标点。 */
    fun stripLabels(text: String): String {
        var value = text
        for (i in 0 until 3) {
            val next = ADDRESS_LABEL.replaceFirst(value, "")
            if (next == value) break
            value = next
        }
        value = value.replace(Regex("^[\\s:：,，、。.]+"), "")
        value = value.replace(Regex("[\\s,，、;；]+$"), "")
        return ClipboardTextRules.javaTrim(value)
    }

    /**
     * 地图应用复制出来的坐标对，规整为「纬度,经度」。国内地图应用通常
     * 复制「经度,纬度」，Google 复制「纬度,经度」；按数值量级区分这两种。
     */
    fun coordinates(text: String?): String? {
        if (text == null) return null
        val value = ClipboardTextRules.javaTrim(text)
        if (value.isEmpty() || value.length > 200) return null
        if (ClipboardLinkRules.firstUrl(value) != null) return null
        for (match in COORDINATE_PAIR.findAll(value)) {
            val groups = match.groupValues
            var normalized: String? = null
            try {
                val first = groups[1].toDouble()
                val second = groups[2].toDouble()
                var lat: Double
                var lng: Double
                if (abs(first) > 90 && abs(second) <= 90) {
                    lng = first
                    lat = second
                } else if (abs(second) > 90 && abs(first) <= 90) {
                    lat = first
                    lng = second
                } else if (first > 72 && first < 136 && second > 3 && second < 56) {
                    // 中国大陆范围：经度的数值通常更大。
                    lng = first
                    lat = second
                } else {
                    lat = first
                    lng = second
                }
                if (abs(lat) <= 90 && abs(lng) <= 180) {
                    normalized = String.format(Locale.ROOT, "%.6f,%.6f", lat, lng)
                }
            } catch (ignored: Throwable) {
            }
            if (normalized != null) return normalized
        }
        return null
    }
}

/**
 * 剪贴板文本的分类编排：按固定顺序调用各类别规则，再去重并限制条数。
 *
 * 各类别的先后顺序即优先级：电话、坐标、链接、快递单号、地址；前面都没有结果时才轮到普通文字搜索，
 * 有可执行结果时不追加搜索，避免一次复制弹出过多建议气泡。存在 http(s) 链接时不再判断 app 深链。
 */
internal object ClipboardClassifyRules {
    /**
     * 文本里全部可执行条目，按优先级排序、去重并限制条数。
     *
     * 一张地点卡片会同时含地址、电话与分享链接，每一条各自成为一条建议气泡。
     */
    fun classifyAll(text: String?): List<ClipboardMatch> {
        val results = mutableListOf<ClipboardMatch>()
        if (text == null) return results
        val value = ClipboardTextRules.javaTrim(text)
        if (value.isEmpty() || value.length > 4096) return results
        val display = ClipboardTextRules.shorten(value, 140)

        // 分享卡片把链接与地址 / 电话混在一起：去掉 URL 后再扫描，
        // 链接旁边的条目才不会被漏掉。
        val plain = ClipboardLinkRules.stripUrls(value)
        var phone = ClipboardPhoneRules.phoneNumber(value)
        if (phone == null) phone = ClipboardPhoneRules.phoneInLines(plain)
        if (phone != null) results.add(ClipboardMatch(ClipboardKinds.PHONE, phone, display, null))

        val coords = ClipboardAddressRules.coordinates(plain)
        if (coords != null) {
            results.add(ClipboardMatch(ClipboardKinds.COORDINATES, coords, display, null))
        }

        // 一次复制的文本里可能有多条链接（聊天记录、收藏夹、分享合集）。
        // 每条链接各成一条建议，在气泡队列里并排存在；只取第一条时，
        // 复制三个链接只会出现一条「打开链接」。
        val urls = ClipboardLinkRules.allUrls(value)
        if (urls.isNotEmpty()) {
            // 闲鱼分享用的是 m.tb.cn 短链，与淘宝同域，只能靠分享文案里的闲鱼标记区分归属。
            val xianyuShare = ClipboardLinkApps.isXianyuShare(value)
            for (url in urls) {
                val shopping = ClipboardLinkApps.isShoppingUrl(url)
                val appPackage =
                    if (xianyuShare && ClipboardLinkApps.isTaobaoFamilyHost(url)) {
                        ClipboardLinkApps.IDLEFISH_PACKAGE
                    } else {
                        ClipboardLinkApps.appPackageForUrl(url)
                    }
                results.add(
                    ClipboardMatch(
                        if (shopping) ClipboardKinds.SHOPPING else ClipboardKinds.LINK,
                        url,
                        ClipboardLinkRules.linkDisplay(url),
                        appPackage,
                    ),
                )
            }
        } else {
            val deep = ClipboardLinkRules.deepLink(value)
            if (deep != null) {
                results.add(
                    ClipboardMatch(ClipboardKinds.APP_LINK, deep, display, ClipboardLinkApps.appPackageForScheme(deep)),
                )
            }
        }

        val express = ClipboardExpressRules.expressNumber(plain)
        if (express != null) results.add(ClipboardMatch(ClipboardKinds.EXPRESS, express, display, null))

        val addr = ClipboardAddressRules.address(plain)
        if (addr != null) results.add(ClipboardMatch(ClipboardKinds.ADDRESS, addr, display, null))

        // 普通文字（一个词或一小段话）没有电话 / 链接 / 地址 / 快递单号等可执行内容时，
        // 退化为「用浏览器搜索」；有可执行结果时不追加搜索，避免一次复制弹出过多建议气泡。
        if (results.isEmpty()) {
            val query = ClipboardSearchRules.searchQuery(value)
            if (query != null) {
                results.add(ClipboardMatch(ClipboardKinds.SEARCH, query, ClipboardTextRules.shorten(query, 140), null))
            }
        }

        // 只保留优先级最高的若干条，同一个值不重复出现。
        val unique = mutableListOf<ClipboardMatch>()
        for (candidate in results) {
            var duplicate = false
            for (kept in unique) {
                if (kept.value == candidate.value) {
                    duplicate = true
                    break
                }
            }
            if (!duplicate) unique.add(candidate)
            if (unique.size >= ClipboardKinds.MAX_RESULTS) break
        }
        return unique
    }
}

/**
 * 快递单号判定。
 *
 * 整段文本形似运单号时直接采用；文本含「快递」「顺丰」一类关键词时，再从中取出长度合适的
 * 运单号片段，分享文案里的单号因此同样能被识别。返回的单号已去掉空白与连字符并转为大写。
 */
internal object ClipboardExpressRules {
    // --- 快递 -------------------------------------------------------------------------
    private val UPU_CODE = Regex("^[A-Z]{2}\\d{9}[A-Z]{2}$")
    private val PREFIXED_EXPRESS = Regex(
        "^(?:SF|YT|YD|ZTO|STO|JT|JD|DPK|EMS|CNS|CN|LP|RB|1Z)[A-Z0-9]{6,22}$",
    )
    private val DIGIT_EXPRESS = Regex("^\\d{10,20}$")
    private val TRACKING_TOKEN = Regex("(?i)[A-Z]{0,2}\\d{9,20}[A-Z]{0,2}")
    private val EXPRESS_KEYWORDS = Regex(
        "快递|物流|包裹|运单|揽收|派送|派件|签收|驿站|菜鸟|顺丰|中通|圆通|申通|韵达|极兔|德邦|邮政|京东物流",
    )

    /** 快递单号；没有时返回 null。纯数字且长度足够的文本按运单号接受。 */
    fun expressNumber(text: String?): String? {
        if (text == null) return null
        val value = ClipboardTextRules.javaTrim(text)
        val compact = value.replace(Regex("[\\s\\-]"), "").uppercase(Locale.ROOT)
        if (UPU_CODE.matches(compact) ||
            PREFIXED_EXPRESS.matches(compact) ||
            DIGIT_EXPRESS.matches(compact)
        ) {
            return compact
        }
        if (EXPRESS_KEYWORDS.containsMatchIn(value)) {
            for (match in TRACKING_TOKEN.findAll(compact)) {
                val token = match.value
                if (token.length >= 10 && token.length <= 24) return token
            }
        }
        return null
    }
}

/**
 * 剪贴板文本的一条分类结果。
 *
 * @property kind 类别，取值为 [ClipboardKinds] 的常量。
 * @property value 规整后的载荷：可拨号码、URL、app 深链、快递单号、地址、坐标或搜索词。
 * @property display 气泡正文：链接取去掉 scheme 后的地址，其余取截短后的原始剪贴板文本。
 * @property appPackage 按域名或 scheme 得到的包名，可能为空。
 */
internal data class ClipboardMatch(
    val kind: Int,
    val value: String,
    val display: String,
    val appPackage: String?,
)

/**
 * 剪贴板建议的类别。数值是跨进程的稳定标签，不得改动：system_server 的剪贴板钩子
 * 把类别数值经广播 extra 传给 SystemUI，气泡通知一侧按数值选择动作；数值一旦变化，
 * 两侧对同一条建议的理解就不一致。
 */
internal object ClipboardKinds {
    const val PHONE = 1
    const val EXPRESS = 2
    const val LINK = 3
    const val SHOPPING = 4
    const val APP_LINK = 5
    const val ADDRESS = 6
    const val COORDINATES = 7
    const val SEARCH = 8

    /** 一次复制最多给出这么多条建议气泡。 */
    const val MAX_RESULTS = 4

    /** 类别的稳定标签，用于建议 id 与日志（如 `clipboard:phone`）；未登记的类别直接输出数值。 */
    fun tagOf(kind: Int): String =
        when (kind) {
            PHONE -> "phone"
            EXPRESS -> "express"
            SHOPPING -> "shopping"
            LINK -> "link"
            APP_LINK -> "app_link"
            ADDRESS -> "address"
            COORDINATES -> "coordinates"
            SEARCH -> "search"
            else -> kind.toString()
        }
}

/**
 * 链接的归属应用：按域名、深链 scheme 与分享文案判断一条链接该由哪个应用打开，以及它是否属于购物站点。
 *
 * 系统自身的 App Link 只覆盖在 manifest 里声明过域名的应用；大量国内应用把分享短链放在自己的
 * 短域名上，或者声明了域名却没有通过验证，只靠系统解析时链接会落到浏览器。本表补充常见域名，
 * 优先避免链接落到浏览器。命中后仍由气泡通知一侧经 PackageManager 校验该应用能处理这条链接，
 * 应用未安装或解析不到时退回。
 */
internal object ClipboardLinkApps {
    /** 闲鱼（com.taobao.idlefish）：与淘宝共用短链域名，只能靠分享文案区分。 */
    const val IDLEFISH_PACKAGE = "com.taobao.idlefish"

    private val XIANYU_MARKERS = arrayOf("闲鱼", "goofish", "idlefish", "xianyu")

    /** 购物站点：命中后一律按「打开购物应用」处理，类别记为购物而不是普通链接。 */
    private val SHOPPING_HOSTS = arrayOf(
        "taobao.com", "tmall.com", "tb.cn", "tmall.hk", "jd.com", "jd.hk", "3.cn",
        "pinduoduo.com", "yangkeduo.com", "suning.com", "vip.com", "kaola.com",
        "you.163.com", "mogujie.com", "dangdang.com", "smzdm.com",
    )

    /**
     * 分享域名到应用的映射：命中的域名优先用对应应用打开。
     *
     * 域名等于键或以「.键」结尾都算命中，按表的书写顺序取第一个；补充这张表的依据见对象说明。
     */
    private val HOST_APPS: Map<String, String> = linkedMapOf(
        // --- 微信 / 办公 ---
        "mp.weixin.qq.com" to "com.tencent.mm",
        "weixin.qq.com" to "com.tencent.mm",
        "work.weixin.qq.com" to "com.tencent.wework",
        "docs.qq.com" to "com.tencent.mobileqq",

        // --- 短视频 / 社区 ---
        "douyin.com" to "com.ss.android.ugc.aweme",
        "iesdouyin.com" to "com.ss.android.ugc.aweme",
        "kuaishou.com" to "com.smile.gifmaker",
        "gifshow.com" to "com.smile.gifmaker",
        "chenzhongtech.com" to "com.smile.gifmaker",
        "b23.tv" to "tv.danmaku.bili",
        "bilibili.com" to "tv.danmaku.bili",
        "bili2233.cn" to "tv.danmaku.bili",
        "xhslink.com" to "com.xingin.xhs",
        "xiaohongshu.com" to "com.xingin.xhs",
        "zhihu.com" to "com.zhihu.android",
        "weibo.com" to "com.sina.weibo",
        "weibo.cn" to "com.sina.weibo",
        "t.cn" to "com.sina.weibo",
        "tieba.baidu.com" to "com.baidu.tieba",
        "douban.com" to "com.douban.frodo",
        "toutiao.com" to "com.ss.android.article.news",
        "ixigua.com" to "com.ss.android.article.video",
        "coolapk.com" to "com.coolapk.market",
        "jianshu.com" to "com.jianshu.haruki",
        "csdn.net" to "net.csdn.csdnplus",

        // --- 视频 ---
        "v.qq.com" to "com.tencent.qqlive",
        "iqiyi.com" to "com.qiyi.video",
        "qiyi.com" to "com.qiyi.video",
        "youku.com" to "com.youku.phone",
        "mgtv.com" to "com.hunantv.imgo.activity",
        "tv.sohu.com" to "com.sohu.sohuvideo",

        // --- 音乐 / 有声 ---
        "music.163.com" to "com.netease.cloudmusic",
        "163cn.tv" to "com.netease.cloudmusic",
        "y.qq.com" to "com.tencent.qqmusic",
        "c.y.qq.com" to "com.tencent.qqmusic",
        "kugou.com" to "com.kugou.android",
        "kuwo.cn" to "cn.kuwo.player",
        "ximalaya.com" to "com.ximalaya.ting.android",
        "qingting.fm" to "com.qingting.fm",
        "qtfm.cn" to "com.qingting.fm",
        "lizhi.fm" to "com.lizhi.fm",

        // --- 阅读 / 短剧 ---
        "changdunovel.com" to "com.phoenix.read",
        "novelquickapp.com" to "com.phoenix.read",
        "novel8662.ugurl.cn" to "com.phoenix.read",
        "fqnovel.ugurl.cn" to "com.dragon.read",
        "fanqienovel.com" to "com.dragon.read",
        "qidian.com" to "com.qidian.QDReader",
        "weread.qq.com" to "com.tencent.weread",
        "jjwxc.net" to "com.jjwxc.reader",

        // --- 购物 / 生活服务 ---
        "taobao.com" to "com.taobao.taobao",
        "tmall.com" to "com.tmall.wireless",
        "tmall.hk" to "com.tmall.wireless",
        "tb.cn" to "com.taobao.taobao",
        "jd.com" to "com.jingdong.app.mall",
        "jd.hk" to "com.jingdong.app.mall",
        "3.cn" to "com.jingdong.app.mall",
        "pinduoduo.com" to "com.xunmeng.pinduoduo",
        "yangkeduo.com" to "com.xunmeng.pinduoduo",
        "suning.com" to "com.suning.mobile.ebuy",
        "vip.com" to "com.vip.vipapp",
        "kaola.com" to "com.kaola",
        "you.163.com" to "com.netease.yanxuan",
        "mogujie.com" to "com.mogujie",
        "dangdang.com" to "com.dangdang.buy2",
        "smzdm.com" to "com.smzdm.client.android",
        "goofish.com" to "com.taobao.idlefish",
        "2.taobao.com" to "com.taobao.idlefish",
        "dewu.com" to "com.shizhuang.duapp",
        "meituan.com" to "com.sankuai.meituan",
        "dpurl.cn" to "com.sankuai.meituan",
        "dianping.com" to "com.dianping.v1",
        "ele.me" to "me.ele",
        "12306.cn" to "com.MobileTicket",
        "ctrip.com" to "ctrip.android.view",
        "trip.com" to "ctrip.android.view",
        "qunar.com" to "com.Qunar",
        "mafengwo.cn" to "com.mfw.roadbook",
        "alipay.com" to "com.eg.android.AlipayGphone",

        // --- 地图 ---
        "surl.amap.com" to "com.autonavi.minimap",
        "uri.amap.com" to "com.autonavi.minimap",
        "amap.com" to "com.autonavi.minimap",
        "ditu.amap.com" to "com.autonavi.minimap",
        "j.map.baidu.com" to "com.baidu.BaiduMap",
        "map.baidu.com" to "com.baidu.BaiduMap",
        "map.qq.com" to "com.tencent.map",
        "maps.app.goo.gl" to "com.google.android.apps.maps",
        "maps.google.com" to "com.google.android.apps.maps",
        "maps.apple.com" to "com.apple.maps",
        "maps.yandex.com" to "ru.yandex.yandexmaps",

        // --- 海外 ---
        "youtube.com" to "com.google.android.youtube",
        "youtu.be" to "com.google.android.youtube",
        "twitter.com" to "com.twitter.android",
        "x.com" to "com.twitter.android",
        "instagram.com" to "com.instagram.android",
        "tiktok.com" to "com.zhiliaoapp.musically",
        "t.me" to "org.telegram.messenger",
        "facebook.com" to "com.facebook.katana",
        "reddit.com" to "com.reddit.frontpage",
        "spotify.com" to "com.spotify.music",
        "discord.gg" to "com.discord",
        "twitch.tv" to "tv.twitch.android.app",
        "pinterest.com" to "com.pinterest",
        "netflix.com" to "com.netflix.mediaclient",
        "github.com" to "com.github.android",
        "wikipedia.org" to "org.wikipedia",
        "linkedin.com" to "com.linkedin.android",
    )

    /** 深链 scheme 与其对应应用的映射。 */
    private val SCHEME_APPS: Map<String, String?> = linkedMapOf<String, String?>(
        "androidamap" to "com.autonavi.minimap",
        "baidumap" to "com.baidu.BaiduMap",
        "qqmap" to "com.tencent.map",
        "google.navigation" to "com.google.android.apps.maps",
        "geo" to null,
        "taobao" to "com.taobao.taobao",
        "tmall" to "com.tmall.wireless",
        "weixin" to "com.tencent.mm",
        "alipays" to "com.eg.android.AlipayGphone",
        "alipay" to "com.eg.android.AlipayGphone",
        "bilibili" to "tv.danmaku.bili",
        "snssdk1128" to "com.ss.android.ugc.aweme",
        "xhsdiscover" to "com.xingin.xhs",
        "zhihu" to "com.zhihu.android",
        "sinaweibo" to "com.sina.weibo",
        "weibo" to "com.sina.weibo",
        "qqmusic" to "com.tencent.qqmusic",
        "orpheus" to "com.netease.cloudmusic",
        "mqqapi" to "com.tencent.mobileqq",
        "mqq" to "com.tencent.mobileqq",
        "qqlink" to "com.tencent.mobileqq",
        "kwai" to "com.smile.gifmaker",
        "kuaishou" to "com.smile.gifmaker",
        "douyin" to "com.ss.android.ugc.aweme",
        "coolapk" to "com.coolapk.market",
        "tbopen" to "com.taobao.taobao",
        "openapp.jdmobile" to "com.jingdong.app.mall",
        "pinduoduo" to "com.xunmeng.pinduoduo",
        "imeituan" to "com.sankuai.meituan",
        "dianping" to "com.dianping.v1",
        "weread" to "com.tencent.weread",
        "qidian" to "com.qidian.QDReader",
        "youtube" to "com.google.android.youtube",
        "instagram" to "com.instagram.android",
        "snssdk" to "com.ss.android.ugc.aweme",
    )

    /** 取链接 scheme 的正则；scheme 之后的内容不参与判断。 */
    private val SCHEME_ONLY = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*):.*")

    /** 淘宝系域名与短链：闲鱼分享和淘宝分享共用这些域名。 */
    fun isTaobaoFamilyHost(url: String?): Boolean {
        val host = ClipboardLinkRules.hostOf(url) ?: return false
        return host == "tb.cn" ||
            host.endsWith(".tb.cn") ||
            host == "taobao.com" ||
            host.endsWith(".taobao.com") ||
            host == "tmall.com" ||
            host.endsWith(".tmall.com")
    }

    fun isShoppingUrl(url: String?): Boolean {
        val host = ClipboardLinkRules.hostOf(url) ?: return false
        for (shopping in SHOPPING_HOSTS) {
            if (host == shopping || host.endsWith(".$shopping")) return true
        }
        return false
    }

    fun appPackageForUrl(url: String?): String? {
        val host = ClipboardLinkRules.hostOf(url) ?: return null
        for ((key, value) in HOST_APPS) {
            if (host == key || host.endsWith(".$key")) return value
        }
        return null
    }

    /** 深链 scheme 对应的包名；scheme 未登记或登记为空（如 `geo`）时返回 null。 */
    fun appPackageForScheme(uri: String?): String? {
        if (uri == null) return null
        val match = SCHEME_ONLY.matchEntire(ClipboardTextRules.javaTrim(uri)) ?: return null
        return SCHEME_APPS[match.groupValues[1].lowercase(Locale.ROOT)]
    }

    /** 分享文案是否带有闲鱼标记，不区分大小写。 */
    fun isXianyuShare(text: String): Boolean = XIANYU_MARKERS.any { text.contains(it, ignoreCase = true) }
}

/**
 * 链接判定：从剪贴板文本里取出 http(s) 链接或 app 深链，并给出气泡正文与域名。
 *
 * 分享文案会把链接裹在推广语里，因此按子串查找链接而不是要求整行匹配；
 * 整段文本只在没有任何 http(s) 链接时才当作 app 深链，先后顺序见 [ClipboardClassifyRules]。
 */
internal object ClipboardLinkRules {
    /** 链接建议正文（去掉 scheme 后）的最大长度：同域的不同分享链接靠路径区分，正文保留域名与路径，超过这个长度则截断，避免撑破气泡。 */
    private const val LINK_DISPLAY_MAX = 64

    private val HTTP_URL = Regex("(?i)https?://[^\\s<>\"'，。；、）】》〉」』]+")
    private val URL_TRAILING = Regex("[.,;:!?)\\]}>]+$")
    private val BARE_HOST = Regex(
        "(?i)^(?:[a-z0-9-]+\\.)+[a-z]{2,}(?::\\d{1,5})?(?:[/?#]\\S*)?$",
    )
    private val DEEP_LINK = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*)://(\\S{3,})$")

    /** 去掉文本中全部 http(s) 链接后的文本：分享卡片里的地址与电话要在这份文本上扫描。 */
    fun stripUrls(text: String): String = HTTP_URL.replace(text, " ")

    /** 文本里的第一个 http(s) URL；分享文案会把链接裹在推广语里，因此按子串查找。 */
    fun firstUrl(text: String?): String? {
        if (text == null) return null
        val value = ClipboardTextRules.javaTrim(text)
        val found = HTTP_URL.find(value)
        if (found != null) return stripTrailingUrlPunctuation(found.value)
        if (BARE_HOST.matches(value)) {
            return "https://" + stripTrailingUrlPunctuation(value)
        }
        return null
    }

    /**
     * 文本里的每一条 http(s) 链接，按出现顺序、去掉重复。
     *
     * 复制聊天记录、收藏夹或分享合集时一次会有多条链接，每条各自成为一条建议，因此全部返回；
     * 没有链接时返回空列表（再由 [deepLink] 判断是不是 app 深链）。
     */
    fun allUrls(text: String): List<String> {
        val value = ClipboardTextRules.javaTrim(text)
        val found = mutableListOf<String>()
        for (match in HTTP_URL.findAll(value)) {
            val url = stripTrailingUrlPunctuation(match.value)
            if (url.isNotEmpty() && !found.contains(url)) found.add(url)
            if (found.size >= ClipboardKinds.MAX_RESULTS) break
        }
        if (found.isEmpty() && BARE_HOST.matches(value)) {
            found.add("https://" + stripTrailingUrlPunctuation(value))
        }
        return found
    }

    /**
     * 链接建议的气泡正文：去掉 scheme、保留域名与路径，过长截断。
     *
     * 多条链接同域时（三个微博分享链接）只有路径能区分它们，
     * 所以正文不能只写域名。
     */
    fun linkDisplay(url: String): String {
        var value = url
        val scheme = value.indexOf("://")
        if (scheme >= 0) value = value.substring(scheme + 3)
        return if (value.length <= LINK_DISPLAY_MAX) {
            value
        } else {
            value.substring(0, LINK_DISPLAY_MAX - 1) + "…"
        }
    }

    /** app 深链：整段文本是 `scheme://...` 形式且 scheme 不是 http / https，例如 `taobao://item/123`；不是时返回 null。 */
    fun deepLink(text: String?): String? {
        if (text == null) return null
        val value = ClipboardTextRules.javaTrim(text)
        val match = DEEP_LINK.matchEntire(value) ?: return null
        val scheme = match.groupValues[1].lowercase(Locale.ROOT)
        if (scheme == "http" || scheme == "https") return null
        return value
    }

    /** URL 的域名：转小写并去掉 scheme、端口、路径与查询串；为空时返回 null。 */
    fun hostOf(url: String?): String? {
        if (url == null) return null
        var value = ClipboardTextRules.javaTrim(url)
        val scheme = value.indexOf("://")
        if (scheme >= 0) value = value.substring(scheme + 3)
        val slash = value.indexOf('/')
        if (slash >= 0) value = value.substring(0, slash)
        val query = value.indexOf('?')
        if (query >= 0) value = value.substring(0, query)
        val fragment = value.indexOf('#')
        if (fragment >= 0) value = value.substring(0, fragment)
        val at = value.indexOf('@')
        if (at >= 0) value = value.substring(at + 1)
        val port = value.indexOf(':')
        if (port >= 0) value = value.substring(0, port)
        value = value.lowercase(Locale.ROOT)
        return if (value.isEmpty()) null else value
    }

    private fun stripTrailingUrlPunctuation(url: String): String {
        var value = URL_TRAILING.replace(url, "")
        while (value.endsWith(")") && count(value, '(') < count(value, ')')) {
            value = value.substring(0, value.length - 1)
        }
        return value
    }

    private fun count(value: String, target: Char): Int {
        var total = 0
        for (element in value) {
            if (element == target) total++
        }
        return total
    }
}

/**
 * 剪贴板载荷的文本判定：哪些内容不参与分类，多个条目的文本如何合并成一份。
 *
 * system_server 的剪贴板钩子与 SystemUI 的即时建议监听共用这些判定，两条来路的结论一致。
 */
internal object ClipboardPayloadRules {
    /**
     * 文件 / 图片 / URI 的复制不属于可执行文本，不产生建议。
     *
     * 文件管理器、相册、下载管理器复制文件时 ClipData 里是 `content://` 或 `file://`，
     * `coerceToText` 多数情况下退化成 `/storage/emulated/0/...` 形式的路径，按这些前缀判定。
     */
    fun isFileOrUriPayload(text: String?): Boolean {
        val value = text?.trim().orEmpty()
        if (value.isEmpty()) return true
        return value.startsWith("/") ||
            value.startsWith("content://") ||
            value.startsWith("file://") ||
            value.startsWith("media://") ||
            value.startsWith("storage/")
    }

    /**
     * 各条目的文本合并成参与分类的文本。
     *
     * 多数应用把一次复制的内容放入一个条目，多段选中后批量复制的应用会给出多个条目；
     * 全部条目都要参与分类，只取第一个条目会漏掉其后条目里的链接。
     * 条目按原顺序以换行连接，重复的条目只保留第一个。
     *
     * @param itemCount 剪贴板的条目数。
     * @param partAt 读取指定条目的文本；按条目下标逐个调用，读取失败或没有文本时返回 null。
     */
    fun textOf(itemCount: Int, partAt: (Int) -> String?): String {
        if (itemCount == 0) return ""
        if (itemCount == 1) {
            return partAt(0)
                .orEmpty()
                .trim()
        }
        val parts = ArrayList<String>(itemCount)
        for (index in 0 until itemCount) {
            val part =
                partAt(index)
                    .orEmpty()
                    .trim()
            if (part.isNotEmpty() && !parts.contains(part)) parts.add(part)
        }
        return parts.joinToString("\n")
    }
}

/**
 * 电话号码判定。
 *
 * 整段文本是可拨号码时直接采用；否则在去掉链接后的文本里按行查找「电话：」一类的电话行
 * （分享地点卡片会把电话单独写成一行）。返回的号码已去掉空白、括号、连字符一类分隔符。
 */
internal object ClipboardPhoneRules {
    // --- 电话 -------------------------------------------------------------------------
    private val PHONE_TEXT = Regex("(?i)^(?:tel:)?[+]?[\\d\\s()\\-—–]{5,28}$")
    private val PHONE_SEPARATORS = Regex("[\\s()\\-—–]")
    private val CN_MOBILE = Regex("^1[3-9]\\d{9}$")
    private val CN_LANDLINE = Regex("^0\\d{9,11}$")
    private val CN_LOCAL = Regex("^[2-9]\\d{6,7}$")
    private val CN_SERVICE = Regex("^(?:[48]00\\d{3,7}|\\d{5})$")
    private val INTL_PHONE = Regex("^\\+\\d{8,15}$")

    /** 分享地点卡片里电话行的引导词。 */
    private val PHONE_LABEL = Regex(
        "(?i)^(?:联系)?(?:电话|手机|手机号|手机号码|座机|热线|tel|phone)\\s*[:：]?\\s*",
    )

    /** 可拨号码；不是电话号码时返回 null。 */
    fun phoneNumber(text: String?): String? {
        if (text == null) return null
        val value = ClipboardTextRules.javaTrim(text)
        if (value.length < 5 || value.length > 40) return null
        if (!PHONE_TEXT.matches(value)) return null
        var digits = PHONE_SEPARATORS.replace(value, "")
        if (digits.regionMatches(0, "tel:", 0, 4, ignoreCase = true)) digits = digits.substring(4)
        if (digits.startsWith("0086")) digits = "+86" + digits.substring(4)
        if (digits.startsWith("+")) {
            return if (INTL_PHONE.matches(digits)) digits else null
        }
        if (CN_MOBILE.matches(digits) ||
            CN_LANDLINE.matches(digits) ||
            CN_LOCAL.matches(digits) ||
            CN_SERVICE.matches(digits)
        ) {
            return digits
        }
        return null
    }

    /** 独立成行的第一个电话号码（地点卡片会写成「电话：xxx」）。 */
    fun phoneInLines(text: String?): String? {
        if (text == null || !text.contains("\n")) return null
        for (rawLine in ClipboardTextRules.LINE_BREAK.split(text)) {
            val line = ClipboardTextRules.javaTrim(PHONE_LABEL.replaceFirst(ClipboardTextRules.javaTrim(rawLine), ""))
            val number = phoneNumber(line)
            if (number != null) return number
        }
        return null
    }
}

/**
 * 普通文字搜索判定：剪贴板文本是一个词或一小段话时，给出「用浏览器搜索」的建议。
 *
 * 至少含一个字母或汉字才产生建议，纯数字、标点、emoji 不产生建议；
 * 较长、无空格且不含汉字的单个片段更像口令、密钥或哈希，同样不产生建议。
 */
internal object ClipboardSearchRules {
    /** 普通文字搜索的最大长度：更长的文本不像一个词或一小段话，不作为搜索建议。 */
    private const val SEARCH_MAX_CHARS = 120

    /** 至少含一个字母或汉字才作为搜索建议；纯数字、标点、emoji 不产生建议。 */
    private val SEARCHABLE = Regex("[A-Za-z\\u4e00-\\u9fa5]")

    /** 折叠连续空白（含全角空格），多行文本压成一行再搜。 */
    private val SEARCH_WHITESPACE = Regex("[\\s\\u3000]+")

    /** 搜索词，即折叠空白后的文本；不满足搜索条件时返回 null。 */
    fun searchQuery(text: String?): String? {
        if (text == null) return null
        val normalized = SEARCH_WHITESPACE.replace(text, " ").trim()
        // 单字同样允许搜索：过滤条件只有空串与超长。
        if (normalized.isEmpty() || normalized.length > SEARCH_MAX_CHARS) return null
        if (!SEARCHABLE.containsMatchIn(normalized)) return null
        // 较长、无空格且不含汉字的单个片段更像口令、密钥或哈希，不作为搜索建议。
        if (normalized.length > 40 && !normalized.contains(' ') &&
            !ClipboardTextRules.HAS_CJK.containsMatchIn(normalized)
        ) {
            return null
        }
        return normalized
    }
}

/**
 * 剪贴板文本共用的字符判定与规整：行分隔、汉字 / 数字判定、裁剪与截断。
 *
 * 电话、链接、地址、搜索各条规则引用同一处定义，保证各类别看到的是同一份文本。
 */
internal object ClipboardTextRules {
    /** 含汉字。 */
    val HAS_CJK = Regex("[\\u4e00-\\u9fa5]")

    /** 含数字。 */
    val HAS_DIGIT = Regex("\\d")

    /** 地点卡片扫描用的行分隔符。 */
    val LINE_BREAK = Regex("[\\r\\n]+")

    /** 文本含其中任意一个词时为真。 */
    fun containsAny(value: String, words: Array<String>): Boolean {
        for (word in words) {
            if (value.contains(word)) return true
        }
        return false
    }

    /**
     * 与 Java `String.trim()` 相同的裁剪：只去掉 <= ' ' 的字符。
     *
     * Kotlin 的 trim() 还会去掉中文分享文本里常见的全角空格 U+3000 等 Unicode 空白，
     * 改变电话 / URL / 地址正则看到的内容，因此各类别统一使用这一处裁剪。
     */
    fun javaTrim(value: String): String = value.trim { it <= ' ' }

    /** 超过 [max] 个字符时截取前 [max] 个字符。 */
    fun shorten(value: String, max: Int): String {
        return if (value.length <= max) value else value.substring(0, max)
    }
}
