package io.github.hoerire.free.bubble

import android.content.ClipData
import android.content.Context
import io.github.hoerire.free.logic.ClipboardClassifyRules
import io.github.hoerire.free.logic.ClipboardKinds
import io.github.hoerire.free.logic.ClipboardLinkRules
import io.github.hoerire.free.logic.ClipboardPayloadRules

/**
 * 剪贴板建议的入口：类别常量、结果类型，以及对分类规则与剪贴板读取的转发。
 *
 * 注入在 SystemUI 的进程（负责弹出气泡通知）与 system_server 的剪贴板钩子共用这一处入口，
 * 两条来路对同一段剪贴板文本得到相同的分类结果；钩子只转发分类出的可执行条目，不转发整段剪贴板文本。
 *
 * 本对象不含判断：分类规则、正则与阈值在 logic/ 的 Clipboard* 规则文件里，入口是 [ClipboardClassifyRules]；
 * 读取 ClipData 在 [ClipboardClipReader]。类别常量与 [Result] 的名称、数值保持不变，
 * 气泡通知一侧与跨进程广播都按它们工作。
 */
internal object ClipboardClassifier {
    const val KIND_PHONE = ClipboardKinds.PHONE
    const val KIND_EXPRESS = ClipboardKinds.EXPRESS
    const val KIND_LINK = ClipboardKinds.LINK
    const val KIND_SHOPPING = ClipboardKinds.SHOPPING
    const val KIND_APP_LINK = ClipboardKinds.APP_LINK
    const val KIND_ADDRESS = ClipboardKinds.ADDRESS
    const val KIND_COORDINATES = ClipboardKinds.COORDINATES
    const val KIND_SEARCH = ClipboardKinds.SEARCH

    /** 一次复制最多给出这么多条建议气泡。 */
    const val MAX_RESULTS = ClipboardKinds.MAX_RESULTS

    /** 建议类型的稳定标签，用于建议 id 与日志（如 `clipboard:phone`）。 */
    fun kindTag(kind: Int): String = ClipboardKinds.tagOf(kind)

    data class Result(
        val kind: Int,
        /** 规整后的载荷：可拨号码、URL、app 深链、快递单号或地址。 */
        val value: String,
        /** 原始剪贴板文本（已截短），用作气泡正文。 */
        val display: String,
        /** 按域名或 scheme 猜出的包名，可能为空。 */
        val appPackage: String?,
    )

    /**
     * 文件 / 图片 / URI 的复制不是可执行文本；判定见 [ClipboardPayloadRules.isFileOrUriPayload]。
     * system_server 钩子与 SystemUI 监听共用这一处判定。
     */
    fun isFileOrUriPayload(text: String?): Boolean =
        ClipboardPayloadRules.isFileOrUriPayload(text)

    /** 剪贴板里参与分类的文本；读取见 [ClipboardClipReader.textOf]。 */
    fun textOf(clip: ClipData?, context: Context): String =
        ClipboardClipReader.textOf(clip, context)

    /** 剪贴板条目本身就是一条 URI（复制文件 / 图片）时为真。 */
    fun isUriClip(clip: ClipData?): Boolean = ClipboardClipReader.isUriClip(clip)

    /** 文本里所有可执行条目，按优先级排序且不重复；判定见 [ClipboardClassifyRules.classifyAll]。 */
    fun classifyAll(text: String?): List<Result> =
        ClipboardClassifyRules.classifyAll(text).map {
            Result(it.kind, it.value, it.display, it.appPackage)
        }

    /** URL 的域名：转小写并去掉 scheme、端口、路径与查询串；为空时返回 null。 */
    internal fun hostOf(url: String?): String? = ClipboardLinkRules.hostOf(url)
}
