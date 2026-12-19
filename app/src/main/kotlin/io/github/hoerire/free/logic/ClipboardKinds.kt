package io.github.hoerire.free.logic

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
