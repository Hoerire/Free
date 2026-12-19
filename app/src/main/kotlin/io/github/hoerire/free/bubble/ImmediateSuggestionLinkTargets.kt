package io.github.hoerire.free.bubble

import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.net.Uri
import io.github.hoerire.free.logic.ImmediateSuggestionClipboardRules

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
