package io.github.hoerire.free.logic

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
