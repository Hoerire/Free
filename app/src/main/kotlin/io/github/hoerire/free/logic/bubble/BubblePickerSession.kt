package io.github.hoerire.free.logic.bubble

/** 查询变化不换弹层；重新打开才换 id。过期回调只返回当前会话，不影响新弹层。 */
internal class BubblePickerSession private constructor(
    val id: Any,
    val query: String,
    val show: Boolean,
) {
    constructor() : this(Any(), "", true)

    fun accepts(current: BubblePickerSession?): Boolean = current != null && current.id === id && current.show

    fun changeQuery(current: BubblePickerSession?, value: String): BubblePickerSession? =
        if (accepts(current)) BubblePickerSession(id, value, true) else current

    fun dismiss(current: BubblePickerSession?): BubblePickerSession? =
        if (current != null && accepts(current)) BubblePickerSession(id, current.query, false) else current

    fun finish(current: BubblePickerSession?): BubblePickerSession? =
        if (current != null && current.id === id && !current.show) null else current
}
