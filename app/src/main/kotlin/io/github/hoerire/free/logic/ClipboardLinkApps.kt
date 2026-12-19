package io.github.hoerire.free.logic

import java.util.Locale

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
