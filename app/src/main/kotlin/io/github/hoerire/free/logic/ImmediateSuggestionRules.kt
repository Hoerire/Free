// 即时建议：剪贴板规则、去重窗口、手电筒状态、触发条件与数据类型。

package io.github.hoerire.free.logic

import java.util.Locale

/**
 * 一条剪贴板分类结果里参与判定的部分。
 *
 * @param kind 类目编号，取值与剪贴板分类器的类目常量一致。
 * @param value 规整后的载荷文本。
 */
internal data class ImmediateSuggestionClipItem(val kind: Int, val value: String)

/**
 * 「复制内容」建议的纯判定：整批签名、建议编号、正文与标题的取值、链接打开目标的优先级。
 *
 * 类目的稳定标签由分类器提供，经 [kindTag] 传入；本对象不读取剪贴板，也不查询应用。
 */
internal object ImmediateSuggestionClipboardRules {
    /**
     * 一批剪贴板结果的去重签名：值非空的结果按「类目=文本」以分号连接。
     *
     * system_server 广播与本进程监听拿到的是同一份文本、同一个分类器，整批签名一定一致；
     * 只看第一条会把「一次复制多条链接」判错。
     */
    fun signatureOf(items: List<ImmediateSuggestionClipItem>): String =
        items.asSequence()
            .filter { it.value.isNotEmpty() }
            .joinToString(separator = SIGNATURE_SEPARATOR) { it.kind.toString() + "=" + it.value }

    /**
     * 每条结果的建议 id。
     *
     * 同一个类目在一批里出现多次时（多个链接）按出现顺序编号，各占一个队列位，
     * 不会在气泡队列中相互覆盖；只出现一次的类目不加编号。
     *
     * @param kindTag 类目的稳定标签。
     */
    fun suggestionIds(
        items: List<ImmediateSuggestionClipItem>,
        kindTag: (Int) -> String,
    ): List<String> {
        val totals = HashMap<Int, Int>()
        for (item in items) totals[item.kind] = (totals[item.kind] ?: 0) + 1
        val seen = HashMap<Int, Int>()
        return items.map { item ->
            val number = (seen[item.kind] ?: 0) + 1
            seen[item.kind] = number
            val base = ImmediateSuggestionTypes.CLIPBOARD + ":" + kindTag(item.kind)
            if ((totals[item.kind] ?: 1) > 1) base + ":" + number else base
        }
    }

    /** 搜索类目的气泡正文：超过 [SEARCH_BODY_MAX_CHARS] 个字符时截断并加省略号。 */
    fun searchBody(query: String): String =
        if (query.length <= SEARCH_BODY_MAX_CHARS) {
            query
        } else {
            query.substring(0, SEARCH_BODY_MAX_CHARS) + SEARCH_BODY_ELLIPSIS
        }

    /**
     * 链接类目的气泡正文：优先用原始复制文本，其次域名，最后用链接本身。
     *
     * 正文要带上路径：一次复制多条同域链接时只有路径能把它们区分开，仅写域名会生成多条相同建议。
     *
     * @param display 原始复制文本（已截短）。
     * @param hostName 链接的域名。
     * @param value 链接本身。
     */
    fun linkBody(display: String, hostName: String?, value: String): String =
        display.takeIf { it.isNotEmpty() }
            ?: hostName?.takeIf { it.isNotEmpty() }
            ?: value

    /** 用指定应用打开的气泡标题。 */
    fun openAppTitle(label: CharSequence): String =
        OPEN_TITLE_PREFIX + label + OPEN_TITLE_SUFFIX

    /**
     * 认不出具体应用时链接的气泡标题：有浏览器就写明用哪个浏览器打开，没有则按类目给出通用标题。
     *
     * @param shopping 是否为购物链接。
     * @param browserLabel 浏览器的应用名；返回 null 表示没有可指名的浏览器。
     */
    fun browserFallbackTitle(shopping: Boolean, browserLabel: () -> CharSequence?): String =
        browserLabel()?.let { openAppTitle(it) }
            ?: if (shopping) SHOPPING_LINK_TITLE else LINK_TITLE

    /**
     * 网页分享域名对应的应用注册域名（`applink.<host>`）。
     * 国内分享短链多是网页域名，应用只在自己的 applink 域名上注册了入口。
     * 没有域名或已经带前缀时返回 null。
     */
    fun appLinkHost(host: String?): String? {
        if (host == null || host.startsWith(APP_LINK_PREFIX)) return null
        return APP_LINK_PREFIX + host
    }

    /**
     * 包名是否为浏览器：按包名判断。
     *
     * 包名判断只是「浏览器」分类查询的补充，不能代替分类查询：国内浏览器（Via、夸克、UC 等）的
     * 包名不一定带 browser 字样，只按包名判断会漏掉它们。
     */
    fun isBrowserPackageName(packageName: String): Boolean {
        val normalized = packageName.lowercase(Locale.ROOT)
        return normalized.contains("browser") || normalized.contains("chrome") ||
            normalized.contains("edge") || normalized.contains("firefox") ||
            normalized.contains("opera") || normalized.contains("quark") ||
            normalized == "mark.via" || normalized.contains("ucmobile") ||
            normalized.contains("sogou") || normalized.contains("baidu.searchbox") ||
            normalized.contains("qihoo") || normalized.contains("vivo.browser") ||
            normalized.contains("mi.globalbrowser") || normalized.contains("miui.browser")
    }

    /**
     * 一条链接优先由哪个目标打开：三层依次判断，前一层没有结果才轮到后一层。
     *
     * 1. 归属应用能处理原链接；
     * 2. 归属应用能处理改写成 applink 域名后的链接；
     * 3. 系统列出的第一个非浏览器应用。
     *
     * 归属应用未安装时跳过前两层。三层都没有结果时返回 null，由调用方退回浏览器。
     *
     * @param appPackage 分类器给出的归属应用包名，可能为空。
     * @param isInstalled 应用是否已安装。
     * @param resolveInApp 在归属应用内解析原链接。
     * @param resolveAppLinkInApp 在归属应用内解析改写成 applink 域名后的链接。
     * @param firstNonBrowser 系统列出的第一个非浏览器应用。
     */
    fun <T> linkTarget(
        appPackage: String?,
        isInstalled: (String) -> Boolean,
        resolveInApp: (String) -> T?,
        resolveAppLinkInApp: (String) -> T?,
        firstNonBrowser: () -> T?,
    ): T? {
        if (appPackage != null && isInstalled(appPackage)) {
            resolveInApp(appPackage)?.let { return it }
            resolveAppLinkInApp(appPackage)?.let { return it }
        }
        return firstNonBrowser()
    }

    private const val SIGNATURE_SEPARATOR = ";"

    /** 搜索类目气泡正文的最大长度（字符数）。 */
    private const val SEARCH_BODY_MAX_CHARS = 40

    /** 搜索类目正文截断后的省略号。 */
    private const val SEARCH_BODY_ELLIPSIS = "…"

    private const val OPEN_TITLE_PREFIX = "用"
    private const val OPEN_TITLE_SUFFIX = "打开"
    private const val SHOPPING_LINK_TITLE = "打开购物链接"
    private const val LINK_TITLE = "打开链接"
    private const val APP_LINK_PREFIX = "applink."
}

/**
 * 「文件保存」建议的去重窗口：同一路径在 [DEDUPE_WINDOW_MS] 内再次到达时不再弹出。
 *
 * 每个通过去重的路径都会被记录，记录先于其后的条件（MT管理器是否安装）判断：
 * 没有安装 MT管理器时的到达同样占用窗口，随后同一路径的到达按重复处理。
 *
 * @param now 单调时钟的当前时刻（毫秒）；由调用方注入，判定本身不依赖时钟来源。
 */
internal class ImmediateSuggestionFileSaveDedupe(private val now: () -> Long) {
    private var lastPath: String? = null
    private var lastAcceptedAt = 0L

    /** 这条路径是否可以弹出；可以弹出时记录路径与时刻，判为重复时不改动记录。 */
    fun accepts(path: String): Boolean {
        val time = now()
        if (path == lastPath && time - lastAcceptedAt < DEDUPE_WINDOW_MS) return false
        lastPath = path
        lastAcceptedAt = time
        return true
    }

    private companion object {
        /** 同一路径重复到达仍判为重复的时间窗（毫秒）。 */
        const val DEDUPE_WINDOW_MS = 2_500L
    }
}

/**
 * 「复制内容」建议的整批去重窗口：system_server 广播与本进程监听两条来路共用。
 *
 * 同一批结果在 [DEDUPE_WINDOW_MS] 内再次到达时判为重复。只有 [markShown] 刷新窗口，
 * 判为重复的到达不延长窗口。
 *
 * @param now 单调时钟的当前时刻（毫秒）；由调用方注入，判定本身不依赖时钟来源。
 */
internal class ImmediateSuggestionClipboardDedupe(private val now: () -> Long) {
    private var lastSignature: String? = null
    private var lastShownAt = 0L

    /**
     * 这一批是不是刚刚已经弹过。
     * 空签名不参与去重；时钟只在签名与上一批相同时读取。
     */
    fun isDuplicate(signature: String): Boolean =
        signature.isNotEmpty() &&
            signature == lastSignature &&
            now() - lastShownAt < DEDUPE_WINDOW_MS

    /** 记录这一批已经弹出，从此刻起计算去重窗口。 */
    fun markShown(signature: String) {
        lastSignature = signature
        lastShownAt = now()
    }

    private companion object {
        /** 同一批结果重复到达仍判为重复的时间窗（毫秒）。 */
        const val DEDUPE_WINDOW_MS = 2_500L
    }
}

/** 手电筒状态变化后，「打开手电」建议要执行的动作。 */
internal enum class ImmediateSuggestionTorchStep {
    /** 仍有其它摄像头开着：既不重新计时也不撤回。 */
    Unchanged,

    /** 重新计时：延时到达后由触发条件决定是否弹出。 */
    ScheduleSuggestion,

    /** 撤回建议，并取消尚未执行的延时。 */
    DismissSuggestion,
}

/**
 * 手电筒开启状态的跟踪，以及「打开手电」建议的计时与撤回条件。
 *
 * 任一摄像头开启手电筒都重新计时；关闭后已没有摄像头处于手电筒开启状态时撤回建议。
 * 关闭后仍有摄像头开着时，既不重新计时也不撤回：常驻的建议继续有效。
 */
internal class ImmediateSuggestionTorchState {
    private val activeIds = HashSet<String>()

    /** 当前处于手电筒开启状态的摄像头。 */
    val activeCameraIds: Set<String> get() = activeIds

    /** 记录一次手电筒状态变化，并给出建议要执行的动作。 */
    fun onTorchModeChanged(cameraId: String, enabled: Boolean): ImmediateSuggestionTorchStep {
        if (enabled) {
            activeIds.add(cameraId)
            return ImmediateSuggestionTorchStep.ScheduleSuggestion
        }
        activeIds.remove(cameraId)
        return if (activeIds.isEmpty()) {
            ImmediateSuggestionTorchStep.DismissSuggestion
        } else {
            ImmediateSuggestionTorchStep.Unchanged
        }
    }
}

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

/**
 * 即时建议各场景的类型标识与停留时间取值。
 *
 * 类型标识有三处用途，取值必须一致：建议气泡的建议 id、气泡队列键的后缀（`suggestion:<id>`）、
 * 设置界面按类型选择对应的开关。SystemUI 侧的入口类以同名常量转出这些取值，定义只保留在这一处。
 */
internal object ImmediateSuggestionTypes {
    /** 打开手电：手电筒持续开启时建议关闭。 */
    const val FLASHLIGHT = "flashlight"

    /** 耳机音乐：耳机接入且没有音乐在播放时建议打开音乐应用。 */
    const val MUSIC = "music"

    /** 应用安装：新装应用后建议打开。 */
    const val APP_INSTALL = "app_install"

    /** 复制内容：剪贴板文本可执行时按类目给出建议。 */
    const val CLIPBOARD = "clipboard"

    /** 保持常亮：屏幕即将变暗时建议保持常亮。 */
    const val KEEP_AWAKE = "keep_awake"

    /** 文件保存：文件保存后建议用 MT管理器打开。 */
    const val FILE_SAVE = "file_save"

    /** 建议停留时间：0 = 跟随「气泡停留」设置，停留多久由用户决定，到时自行消失。 */
    const val USE_BUBBLE_TIMEOUT = 0

    /** 建议停留时间：-1 = 不按「气泡停留」计时，一直保留到场景结束或用户操作（仅「打开手电」建议）。 */
    const val KEEP_UNTIL_DISMISSED = -1

    /** 建议弹出后的停留秒数；取值非 0，即覆盖「气泡停留」设置。 */
    const val FIXED_TIMEOUT_SECONDS = 10
}
