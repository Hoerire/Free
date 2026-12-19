package io.github.hoerire.free.logic

/**
 * 设置变更后气泡通知队列的保留判定。
 */
internal object BubbleSettingsRules {
    /**
     * 设置变更后队列中的条目是否仍然保留，按条目类型分流。
     *
     * 气泡通知失效（模块总开关关闭）时，「来电通知」接管的通话气泡与即时建议仍然保留：前者按设计不受
     * 「应用范围」名单约束，后者是与气泡通知并列的独立功能，只是复用了气泡窗口。
     *
     * @param suggestionType 即时建议的类型（建议 id 冒号之前的部分）；普通通知与通话为 null。
     * @param takeoverApplies 「来电通知」接管是否开启。
     * @param suggestionsActive 即时建议总开关。
     * @param suggestionEnabled 某一类即时建议的开关；只为即时建议读取。
     * @param bubbleAccepts 条目在当前设置下仍被气泡通知接纳（含气泡通知总闸）；只为普通通知读取。
     */
    fun keepsAfterSettingsChange(
        isCall: Boolean,
        suggestionType: String?,
        takeoverApplies: Boolean,
        suggestionsActive: Boolean,
        suggestionEnabled: (String) -> Boolean,
        bubbleAccepts: () -> Boolean,
    ): Boolean =
        when {
            isCall -> takeoverApplies
            suggestionType != null -> suggestionsActive && suggestionEnabled(suggestionType)
            else -> bubbleAccepts()
        }
}
