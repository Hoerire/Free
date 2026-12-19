package io.github.hoerire.free.logic

import java.util.Locale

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
