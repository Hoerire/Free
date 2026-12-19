package io.github.hoerire.free.bubble

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.net.Uri
import android.os.Handler
import android.os.SystemClock
import io.github.hoerire.free.logic.ClipboardClassifyRules
import io.github.hoerire.free.logic.ClipboardKinds
import io.github.hoerire.free.logic.ClipboardLinkRules
import io.github.hoerire.free.logic.ClipboardPayloadRules
import io.github.hoerire.free.logic.ImmediateSuggestionClipItem
import io.github.hoerire.free.logic.ImmediateSuggestionClipboardDedupe
import io.github.hoerire.free.logic.ImmediateSuggestionClipboardRules
import io.github.hoerire.free.logic.ImmediateSuggestionTriggerRules
import io.github.hoerire.free.logic.ImmediateSuggestionTypes
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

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

/**
 * 剪贴板内容的读取：判断条目是否为 URI，并把各条目转成参与分类的文本。
 *
 * 本对象只读取 ClipData，不做分类判断：条目的合并规则在 logic/ClipboardPayloadRules，
 * 分类规则经 [ClipboardClassifier] 调用。system_server 的剪贴板钩子与 SystemUI 的即时建议监听
 * 共用这一处读取。
 */
internal object ClipboardClipReader {
    /** 任一条目本身是 URI（复制文件 / 图片）时返回 true：这类内容不是可执行文本，调用方直接忽略。 */
    fun isUriClip(clip: ClipData?): Boolean {
        if (clip == null || clip.itemCount == 0) return false
        for (index in 0 until clip.itemCount) {
            if (clip.getItemAt(index).uri != null) return true
        }
        return false
    }

    /**
     * 剪贴板里参与分类的文本。
     *
     * 每个条目经 `coerceToText` 转成文本，单个条目读取失败时按空文本处理；
     * 条目的合并规则见 [ClipboardPayloadRules.textOf]。
     */
    fun textOf(clip: ClipData?, context: Context): String {
        if (clip == null || clip.itemCount == 0) return ""
        return ClipboardPayloadRules.textOf(clip.itemCount) { index ->
            runCatching { clip.getItemAt(index).coerceToText(context)?.toString() }
                .getOrNull()
        }
    }
}

/**
 * 「复制内容」场景：读取剪贴板文本、整批去重，并按类目逐条生成建议气泡。
 *
 * 结果有两条来路：system_server 的剪贴板钩子经广播送达一批结果（[showClassifiedSuggestions]），
 * 本进程的剪贴板监听自行分类（[inspectClipboard]）。两条来路共用同一个分类器与同一个去重窗口，
 * 因此同一次复制只弹一批。触发与去重判定在 logic/ImmediateSuggestion*；本类负责读取剪贴板、
 * 解析打开目标并展示。
 *
 * @param host 即时建议控制器的宿主接口：读开关、展示建议、记录日志。
 * @param handler 主线程 Handler：让位给原生剪贴板浮层的建议经它延时投递。
 * @param clipboardManager 宿主的剪贴板服务；取不到时不注册监听，本进程来路不产生建议。
 * @param packageManager 与控制器共用同一个实例。
 * @param apps 建议对应应用的解析与启动入口。
 * @param linkTargets 链接类目打开目标的解析入口。
 */
internal class ImmediateSuggestionClipboard(
    private val context: Context,
    private val host: ImmediateSuggestionController.Host,
    private val handler: Handler,
    clipboardManager: ClipboardManager?,
    private val packageManager: PackageManager,
    private val apps: ImmediateSuggestionAppLaunch,
    private val linkTargets: ImmediateSuggestionLinkTargets,
) {
    private val clipboardService: ClipboardManager? = clipboardManager
    private val dedupe = ImmediateSuggestionClipboardDedupe(SystemClock::elapsedRealtime)
    private var lastClipboardText: String? = null
    private var pendingClipboardFallback: Runnable? = null

    /** 剪贴板主条目变化即检查一次；是否弹出由 [inspectClipboard] 按设置与内容判定。 */
    val clipboardListener: ClipboardManager.OnPrimaryClipChangedListener =
        ClipboardManager.OnPrimaryClipChangedListener { inspectClipboard() }

    /** 注册剪贴板监听；注册失败只记录日志，不影响其它场景的注册。 */
    fun register() {
        try {
            clipboardService?.addPrimaryClipChangedListener(clipboardListener)
        } catch (error: Throwable) {
            host.logSuggestion("clipboard listener registration failed", error)
        }
    }

    /** 记下本实现自己写入剪贴板的文本：随后的主条目变化与它相同时不进入分类。 */
    fun rememberClipboardText(text: String) {
        lastClipboardText = text
    }

    /** 一批剪贴板结果的去重签名；协调器在两条来路上共用。 */
    fun signature(results: List<ClipboardClassifier.Result>): String =
        ImmediateSuggestionClipboardRules.signatureOf(clipItems(results))

    /** 这一批是不是刚刚已经弹过（两条来路共用同一时间窗）。 */
    fun isDuplicate(signature: String): Boolean = dedupe.isDuplicate(signature)

    private fun clipItems(results: List<ClipboardClassifier.Result>): List<ImmediateSuggestionClipItem> =
        results.map { ImmediateSuggestionClipItem(it.kind, it.value) }

    /**
     * 一次复制的全部结果：整批去重后逐条建气泡。
     *
     * 每条结果的建议 id 不同（clipboard:link:1、clipboard:link:2…），
     * 因此它们在气泡队列中并列存在，而非后一条覆盖前一条；
     * 复制三个链接即产生三条建议气泡。
     *
     * @return 是否真的弹了；false 表示这一次复制已经由另一条来路弹过，或没有可展示的结果。
     */
    fun showClassifiedSuggestions(results: List<ClipboardClassifier.Result>): Boolean {
        if (!host.isSuggestionEnabled(ImmediateSuggestionTypes.CLIPBOARD)) return false
        val items = results.filter { it.value.isNotEmpty() }
        if (items.isEmpty()) return false
        val batchSignature = signature(items)
        if (dedupe.isDuplicate(batchSignature)) {
            host.logSuggestion("clipboard: duplicate ignored", null)
            return false
        }
        dedupe.markShown(batchSignature)
        val ids = ImmediateSuggestionClipboardRules.suggestionIds(clipItems(items)) {
            ClipboardClassifier.kindTag(it)
        }
        // 气泡队列是「后进在前」：逆序入队，第一条结果才会留在队首。
        for (index in items.indices.reversed()) {
            showClassifiedSuggestion(ids[index], items[index])
        }
        return true
    }

    /**
     * 构建一条剪贴板建议气泡。
     *
     * 本进程的剪贴板监听与 system_server 侧的剪贴板钩子都经由本方法，保证两条来路行为一致。
     * 去重在上层按整批做（[showClassifiedSuggestions]），本方法只负责展示：同一次复制中的多条结果各自弹出。
     */
    fun showClassifiedSuggestion(suggestionId: String, result: ClipboardClassifier.Result) {
        if (result.value.isEmpty()) return
        if (!host.isSuggestionEnabled(ImmediateSuggestionTypes.CLIPBOARD)) return
        val id = ImmediateSuggestionTriggerRules.suggestionId(suggestionId)
        host.logSuggestion("clipboard suggestion: " + ClipboardClassifier.kindTag(result.kind), null)
        when (result.kind) {
            ClipboardClassifier.KIND_PHONE -> showPhoneSuggestion(id, result.value)

            ClipboardClassifier.KIND_EXPRESS -> showExpressSuggestion(id, result.value)

            ClipboardClassifier.KIND_ADDRESS -> showAddressSuggestion(id, result.value)

            ClipboardClassifier.KIND_COORDINATES -> showCoordinatesSuggestion(id, result.value)

            ClipboardClassifier.KIND_SEARCH -> showSearchSuggestion(id, result.value)

            ClipboardClassifier.KIND_SHOPPING,
            ClipboardClassifier.KIND_LINK -> showLinkSuggestion(id, result)

            ClipboardClassifier.KIND_APP_LINK -> showAppLinkSuggestion(id, result)
        }
    }

    private fun showPhoneSuggestion(id: String, value: String) {
        val dial = Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + value))
        showClipboardIntentSuggestion(
            id, dial, "拨打电话", value, MaterialSuggestionIcon.PHONE,
        )
    }

    private fun showExpressSuggestion(id: String, value: String) {
        val encoded = URLEncoder.encode(value, StandardCharsets.UTF_8)
        apps.showIntentSuggestion(
            id,
            Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://m.kuaidi100.com/result.jsp?nu=" + encoded),
            ),
            "查询快递", "快递单号 " + value, ImmediateSuggestionTypes.FIXED_TIMEOUT_SECONDS,
            MaterialSuggestionIcon.PACKAGE,
        )
    }

    private fun showAddressSuggestion(id: String, value: String) {
        val geo = Uri.parse("geo:0,0?q=" + Uri.encode(value))
        apps.showIntentSuggestion(
            id, Intent(Intent.ACTION_VIEW, geo),
            "查看地址", value, ImmediateSuggestionTypes.FIXED_TIMEOUT_SECONDS, MaterialSuggestionIcon.LOCATION,
        )
    }

    private fun showCoordinatesSuggestion(id: String, value: String) {
        // "lat,lng" 直接交给地图应用，不需要逆地理编码。
        val geo = Uri.parse("geo:" + value + "?q=" + value)
        apps.showIntentSuggestion(
            id, Intent(Intent.ACTION_VIEW, geo),
            "在地图中查看坐标", value, ImmediateSuggestionTypes.FIXED_TIMEOUT_SECONDS, MaterialSuggestionIcon.LOCATION,
        )
    }

    /**
     * 搜索类目固定使用 Bing 的搜索地址：ACTION_WEB_SEARCH 跟随浏览器的默认搜索引擎，
     * ColorOS 上按用户反馈会落到 Google。
     */
    private fun showSearchSuggestion(id: String, query: String) {
        val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8)
        val uri = Uri.parse("https://www.bing.com/search?q=" + encoded)
        val browser = linkTargets.browserTargetFor(uri)
        val intent =
            if (browser?.activityInfo != null) {
                Intent(Intent.ACTION_VIEW, uri).setClassName(
                    browser.activityInfo.packageName,
                    browser.activityInfo.name,
                )
            } else {
                Intent(Intent.ACTION_VIEW, uri)
            }
        if (packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY) == null) {
            return
        }
        val body = ImmediateSuggestionClipboardRules.searchBody(query)
        showClipboardIntentSuggestion(
            id, intent, "用 Bing 搜索", body, MaterialSuggestionIcon.SEARCH,
        )
    }

    /**
     * 链接与购物链接：认得出归属应用就用该应用打开，认不出时购物链接退回归属应用本身，
     * 再退回浏览器。
     */
    private fun showLinkSuggestion(id: String, result: ClipboardClassifier.Result) {
        val shopping = result.kind == ClipboardClassifier.KIND_SHOPPING
        val uri = Uri.parse(result.value)
        val hostName = ClipboardClassifier.hostOf(result.value)
        // 正文带上路径：一次复制多条同域链接（三个微博分享）时，
        // 只有路径能把它们区分开，仅写域名会生成三条相同建议。
        val body = ImmediateSuggestionClipboardRules.linkBody(result.display, hostName, result.value)
        val target = linkTargets.appTargetFor(uri, result.appPackage)
        val title: String
        val intent: Intent
        if (target != null) {
            title =
                ImmediateSuggestionClipboardRules.openAppTitle(
                    target.info.loadLabel(packageManager),
                )
            intent =
                Intent(Intent.ACTION_VIEW, target.uri).setClassName(
                    target.info.activityInfo.packageName,
                    target.info.activityInfo.name,
                )
        } else {
            // 购物链接的归属应用（闲鱼/淘宝）认不出这条短链时，至少把应用本身打开：
            // 分享文案通常会被应用自身从剪贴板读取，比交给浏览器更贴近用户意图。
            val appPackage = result.appPackage
            val shoppingApp =
                if (shopping && appPackage != null && apps.isInstalled(appPackage)) {
                    packageManager.getLaunchIntentForPackage(appPackage)
                } else {
                    null
                }
            if (shoppingApp != null && appPackage != null) {
                shoppingApp.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val label =
                    runCatching {
                        packageManager.getApplicationLabel(
                            packageManager.getApplicationInfo(appPackage, 0),
                        )
                    }.getOrNull()
                title = ImmediateSuggestionClipboardRules.openAppTitle(label ?: appPackage)
                intent = shoppingApp
            } else {
                // 认不出具体应用时交给浏览器：优先指名默认浏览器，气泡标题与其它建议一致。
                val browser = linkTargets.browserTargetFor(uri)
                title =
                    ImmediateSuggestionClipboardRules.browserFallbackTitle(shopping) {
                        browser?.loadLabel(packageManager)
                    }
                intent =
                    if (browser != null) {
                        Intent(Intent.ACTION_VIEW, uri).setClassName(
                            browser.activityInfo.packageName,
                            browser.activityInfo.name,
                        )
                    } else {
                        Intent(Intent.ACTION_VIEW, uri)
                    }
            }
        }
        host.logSuggestion(
            "clipboard link " + (hostName ?: "") + " -> " +
                (target?.info?.activityInfo?.packageName ?: "browser"),
            null,
        )
        showClipboardIntentSuggestion(
            id, intent, title, body,
            if (shopping) MaterialSuggestionIcon.PACKAGE else MaterialSuggestionIcon.LINK,
        )
    }

    /** 应用链接：限定在归属应用内打开，归属应用未安装时交给系统选择。 */
    private fun showAppLinkSuggestion(id: String, result: ClipboardClassifier.Result) {
        val uri = Uri.parse(result.value)
        val intent = Intent(Intent.ACTION_VIEW, uri)
        val appPackage = result.appPackage
        if (appPackage != null && apps.isInstalled(appPackage)) intent.setPackage(appPackage)
        val target: ResolveInfo? =
            packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
        val targetInfo = target?.activityInfo
        if (target == null || targetInfo == null) return
        showClipboardIntentSuggestion(
            id, intent,
            ImmediateSuggestionClipboardRules.openAppTitle(target.loadLabel(packageManager)),
            result.value, MaterialSuggestionIcon.LINK,
        )
    }

    /**
     * 需要点击后打开应用的剪贴板建议。
     *
     * 只有「复制内容」的主条目让位给 ColorOS 原生剪贴板浮层，延时 [NATIVE_CLIPBOARD_GRACE_MS] 后仍没有
     * 被替换才展示；同一份内容的其它结果立即出现。新到达的建议会取消尚未执行的延时。
     */
    private fun showClipboardIntentSuggestion(
        suggestionId: String,
        intent: Intent,
        title: String,
        body: String,
        iconKind: Int,
    ) {
        val id = ImmediateSuggestionTriggerRules.suggestionId(suggestionId)
        val fallback =
            Runnable {
                apps.showIntentSuggestion(
                    id, intent, title, body, ImmediateSuggestionTypes.FIXED_TIMEOUT_SECONDS, iconKind,
                )
            }
        pendingClipboardFallback?.let { handler.removeCallbacks(it) }
        pendingClipboardFallback = null
        val yields =
            ImmediateSuggestionTriggerRules.yieldsToNativeClipboard(id) {
                host.isNativeClipboardSuggestionAvailable()
            }
        if (!yields) {
            fallback.run()
            return
        }
        pendingClipboardFallback = fallback
        handler.postDelayed(fallback, NATIVE_CLIPBOARD_GRACE_MS)
    }

    /** 读取剪贴板主条目并分类；文本是否可用由 logic/ImmediateSuggestionTriggerRules.clipboardTextAccepted 判定。 */
    private fun inspectClipboard() {
        if (!host.isSuggestionEnabled(ImmediateSuggestionTypes.CLIPBOARD)) return
        val clipboard = clipboardService ?: return
        try {
            val description: ClipDescription? = clipboard.primaryClipDescription
            val extras = description?.extras
            if (extras != null && extras.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false)) {
                return
            }
            val clip: ClipData? = clipboard.primaryClip
            if (clip == null || clip.itemCount == 0) return
            // 复制文件 / 图片时剪贴板里是 URI，不该当成文本建议。
            if (ClipboardClassifier.isUriClip(clip)) return
            val text = ClipboardClassifier.textOf(clip, context)
            val accepted =
                ImmediateSuggestionTriggerRules.clipboardTextAccepted(text, lastClipboardText) {
                    ClipboardClassifier.isFileOrUriPayload(it)
                }
            if (!accepted) return
            lastClipboardText = text
            classifyClipboard(text)
        } catch (error: Throwable) {
            host.logSuggestion("clipboard inspection failed", error)
        }
    }

    private fun classifyClipboard(text: String) {
        val results = ClipboardClassifier.classifyAll(text)
        if (results.isEmpty()) {
            host.logSuggestion("clipboard: nothing actionable", null)
            return
        }
        // 与 system_server 侧广播路径共用同一套整批去重。
        showClassifiedSuggestions(results)
    }

    private companion object {
        /** 主剪贴板条目让位给原生剪贴板浮层的时长（毫秒）。 */
        const val NATIVE_CLIPBOARD_GRACE_MS = 1_800L
    }
}

/**
 * 「复制内容」链接类目的打开目标解析：决定一条链接用哪个应用、哪个 URI 打开。
 *
 * 三层优先级在 logic/ImmediateSuggestionClipboardRules.linkTarget；本类只查询宿主的应用信息：
 * 在归属应用内解析链接、改写成 applink 域名、查找默认浏览器，并维护浏览器包名缓存。
 *
 * @param packageManager 与控制器共用同一个实例。
 * @param apps 应用是否已安装的查询入口。
 */
internal class ImmediateSuggestionLinkTargets(
    private val packageManager: PackageManager,
    private val apps: ImmediateSuggestionAppLaunch,
) {
    /** 浏览器包名集合：进程内缓存，链接解析时用来区分「应用」与「浏览器」。 */
    private var browsers: Set<String>? = null

    /** 一条链接最终用哪个应用、哪个 URI 打开（URI 可能被改写成该应用声明的域名）。 */
    data class LinkTarget(val info: ResolveInfo, val uri: Uri)

    /**
     * 用哪个应用打开这条链接。
     *
     * 国内分享短链多是网页域名，应用只在自己的 applink 域名上注册了入口，因此归属应用处理不了
     * 原链接时还要试 applink 域名。三层都只命中浏览器时返回 null，由调用方退回浏览器。
     */
    fun appTargetFor(uri: Uri, appPackage: String?): LinkTarget? =
        ImmediateSuggestionClipboardRules.linkTarget(
            appPackage = appPackage,
            isInstalled = { apps.isInstalled(it) },
            resolveInApp = { packageName ->
                resolveInPackage(uri, packageName)?.let { LinkTarget(it, uri) }
            },
            resolveAppLinkInApp = { packageName ->
                appLinkUri(uri)?.let { rewritten ->
                    resolveInPackage(rewritten, packageName)?.let { LinkTarget(it, rewritten) }
                }
            },
            firstNonBrowser = { firstNonBrowserTarget(uri)?.let { LinkTarget(it, uri) } },
        )

    /** 系统列出的第一个非浏览器应用；只有浏览器或查询失败时返回 null。 */
    private fun firstNonBrowserTarget(uri: Uri): ResolveInfo? {
        val targets =
            runCatching {
                packageManager.queryIntentActivities(
                    Intent(Intent.ACTION_VIEW, uri),
                    PackageManager.MATCH_DEFAULT_ONLY,
                )
            }.getOrNull().orEmpty()
        return targets.firstOrNull {
            val info = it.activityInfo ?: return@firstOrNull false
            !isBrowserPackage(info.packageName)
        }
    }

    /** 在指定应用内解析链接；该应用是浏览器或解析不到时返回 null。 */
    private fun resolveInPackage(uri: Uri, packageName: String): ResolveInfo? = runCatching {
        packageManager.resolveActivity(
            Intent(Intent.ACTION_VIEW, uri).setPackage(packageName),
            PackageManager.MATCH_DEFAULT_ONLY,
        )
    }.getOrNull()?.takeIf { !isBrowserPackage(it.activityInfo?.packageName) }

    /** 网页分享域名 → 应用注册的 applink 域名；已经带前缀或没有域名时返回 null。 */
    private fun appLinkUri(uri: Uri): Uri? {
        val host = ImmediateSuggestionClipboardRules.appLinkHost(uri.host) ?: return null
        return runCatching { uri.buildUpon().authority(host).build() }.getOrNull()
    }

    /** 默认浏览器：认不出应用时用它兜底。 */
    fun browserTargetFor(uri: Uri): ResolveInfo? =
        runCatching {
            packageManager.resolveActivity(
                Intent(Intent.ACTION_VIEW, uri),
                PackageManager.MATCH_DEFAULT_ONLY,
            )
        }.getOrNull()?.takeIf { !it.activityInfo?.packageName.isNullOrEmpty() }

    /**
     * 浏览器包名集合：按 Android 的「浏览器」分类查，而不是猜包名。
     * 包名判断只作为补充：国内浏览器（Via、夸克、UC 等）不一定带 browser 字样。
     */
    private fun browserPackages(): Set<String> {
        browsers?.let { return it }
        val found = HashSet<String>()
        runCatching {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_BROWSER)
            packageManager.queryIntentActivities(intent, 0).forEach { target ->
                target.activityInfo?.packageName?.let(found::add)
            }
        }
        browsers = found
        return found
    }

    /** 包名是否为浏览器：先查浏览器分类，分类里没有再按包名判断。 */
    fun isBrowserPackage(packageName: String?): Boolean {
        val name = packageName ?: return false
        if (name in browserPackages()) return true
        return ImmediateSuggestionClipboardRules.isBrowserPackageName(name)
    }
}
