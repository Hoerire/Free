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
