package io.github.hoerire.free.logic

import java.util.Locale

/**
 * 即时建议各场景的触发与撤回条件。
 *
 * 每个条件对应场景入口处的一道提前返回。宿主读取（设置开关、前台应用、手电筒与耳机状态）一律经 lambda 传入，
 * 轮到该条件时才读取：开关关闭的场景不读取其余宿主状态，前台应用只在前置条件都满足后读取。
 */
internal object ImmediateSuggestionTriggerRules {
    /**
     * 「打开手电」建议是否弹出：建议开关打开、仍有摄像头处于手电筒开启状态、前台不是相机。
     *
     * @param isEnabled 「打开手电」的建议开关；每次读取都取最新设置。
     * @param torchActive 仍有摄像头处于手电筒开启状态；开关打开后才读取。
     * @param foregroundPackage 前台应用包名；开关打开且手电筒仍开启时才读取。
     */
    fun torchSuggestionAllowed(
        isEnabled: () -> Boolean,
        torchActive: () -> Boolean,
        foregroundPackage: () -> String?,
    ): Boolean {
        if (!isEnabled() || !torchActive()) return false
        return !isCameraForeground(foregroundPackage())
    }

    /** 前台应用的包名含 camera 即视为相机，匹配不区分大小写。 */
    fun isCameraForeground(foregroundPackage: String?): Boolean =
        foregroundPackage != null &&
            foregroundPackage.lowercase(Locale.ROOT).contains(CAMERA_PACKAGE_MARKER)

    /**
     * 「耳机音乐」建议是否继续解析音乐应用：建议开关打开、音频服务可用、当前没有音乐在播放、有耳机连接。
     *
     * @param hasAudioService 宿主是否提供音频服务；没有时后两项都无法读取。
     * @param isMusicActive 当前是否有音乐在播放；开关打开且音频服务可用后才读取。
     * @param headsetConnected 是否有耳机连接；没有音乐在播放时才读取。
     */
    fun musicSuggestionAllowed(
        isEnabled: () -> Boolean,
        hasAudioService: Boolean,
        isMusicActive: () -> Boolean,
        headsetConnected: () -> Boolean,
    ): Boolean {
        if (!isEnabled() || !hasAudioService) return false
        return !isMusicActive() && headsetConnected()
    }

    /** 这批音频设备里是否有耳机：设备类型落在耳机类型集合内即算。 */
    fun containsHeadsetType(deviceTypes: Collection<Int>, headsetTypes: Set<Int>): Boolean =
        deviceTypes.any { headsetTypes.contains(it) }

    /** 音频设备移除后「耳机音乐」建议是否撤回：没有任何耳机保持连接时撤回。 */
    fun musicSuggestionRevoked(headsetConnected: Boolean): Boolean = !headsetConnected

    /**
     * 「应用安装」建议是否弹出：建议开关打开，且新装的应用不是收到安装广播时的前台应用。
     *
     * 新装应用在建议弹出前已被切到前台时不再弹出：用户已经在使用它。
     *
     * @param foregroundAtReceive 收到安装广播时的前台应用包名。
     */
    fun installedAppSuggestionAllowed(
        isEnabled: () -> Boolean,
        packageName: String,
        foregroundAtReceive: String?,
    ): Boolean = isEnabled() && packageName != foregroundAtReceive

    /**
     * 「文件保存」建议的路径是否可用：非空，且位于共享存储或应用私有目录之下。
     * 路径不可用时不读取建议开关。
     */
    fun savedFilePathAccepted(path: String): Boolean {
        if (path.isEmpty()) return false
        return path.startsWith(SAVED_FILE_STORAGE_PREFIX) || path.startsWith(SAVED_FILE_PRIVATE_PREFIX)
    }

    /**
     * 剪贴板文本是否进入分类：非空、不超过 [CLIPBOARD_TEXT_MAX_CHARS]、与上一次记录的文本不同、
     * 不是文件或 URI 载荷。
     *
     * 文件载荷的判定只在前三道闸都通过后执行。
     *
     * @param previousText 上一次进入分类、或由文件保存建议写入剪贴板的文本。
     * @param isFileOrUriPayload 文本是否为文件或 URI 载荷；前三道闸都通过后才读取。
     */
    fun clipboardTextAccepted(
        text: String,
        previousText: String?,
        isFileOrUriPayload: (String) -> Boolean,
    ): Boolean {
        if (text.isEmpty() || text.length > CLIPBOARD_TEXT_MAX_CHARS || text == previousText) return false
        return !isFileOrUriPayload(text)
    }

    /** 建议标识为空时按「复制内容」的主条目处理。 */
    fun suggestionId(requestedId: String): String =
        if (requestedId.isEmpty()) ImmediateSuggestionTypes.CLIPBOARD else requestedId

    /**
     * 建议是否让位给 ColorOS 原生剪贴板浮层、延迟展示。
     *
     * 只有「复制内容」的主条目（建议 id 恰为类型标识）让位；同一次复制的其余结果立即出现，
     * 否则一批建议会被逐条拖延。
     *
     * @param nativeClipboardAvailable 原生剪贴板浮层是否可用；只对主条目读取。
     */
    fun yieldsToNativeClipboard(suggestionId: String, nativeClipboardAvailable: () -> Boolean): Boolean =
        suggestionId == ImmediateSuggestionTypes.CLIPBOARD && nativeClipboardAvailable()

    /**
     * 用户亲手划掉建议气泡后，哪些场景需要据此改变后续行为。
     *
     * 只有「保持常亮」需要：它有跨轮冷却，被划掉一次后，下一轮变暗起点即解除冷却；
     * 其余场景的建议没有跨轮冷却，划掉即结束。
     */
    fun releasesCooldownOnUserDismiss(suggestionId: String): Boolean =
        suggestionId == ImmediateSuggestionTypes.KEEP_AWAKE

    /** 相机类应用包名的识别片段。 */
    private const val CAMERA_PACKAGE_MARKER = "camera"

    /** 文件保存建议接受的共享存储路径前缀。 */
    private const val SAVED_FILE_STORAGE_PREFIX = "/storage/"

    /** 文件保存建议接受的应用私有目录路径前缀。 */
    private const val SAVED_FILE_PRIVATE_PREFIX = "/data/user/"

    /** 参与分类的剪贴板文本长度上限（字符数）。 */
    private const val CLIPBOARD_TEXT_MAX_CHARS = 4096
}
