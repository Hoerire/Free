package io.github.hoerire.free.platform.coloros

import android.app.ActivityManager
import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.os.Handler
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.os.SystemClock
import android.os.UserHandle
import android.util.Log
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toBitmap
import androidx.core.graphics.drawable.toDrawable
import io.github.hoerire.free.apps.AppSelectionPolicy
import io.github.hoerire.free.apps.SelectableEntry
import io.github.hoerire.free.apps.SidebarLocalTools
import io.github.hoerire.free.bubble.CloneCatalogScanner
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.config.RadialGroup
import io.github.hoerire.free.logic.PanelListPolicy
import io.github.hoerire.free.window.IconContentMetrics
import java.text.Collator
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executor
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * 菜单里的固定项顺序 = 用户在设置页拖出来的顺序，不做任何重排。
 *
 * 工具与快捷方式不占用应用名额，因此这里做过一次「工具垫底」的稳定排序；
 * 代价是工具的顺序被永久钉死——设置页能拖，菜单不跟随（表现：小布识屏、截屏
 * 一直压在最后）。顺序应当只有一处来源，就是 pinnedTargets 本身。
 */
private fun radialPinOrder(targets: List<PinnedTarget>): List<PinnedTarget> = targets

internal data class RadialEntry(
    val target: PinnedTarget,
    val label: String,
    val icon: Bitmap,
    val badge: Bitmap? = null,
    val badgeLeftOffsetFraction: Float = 0f,
    /**
     * 可见内容直径占外框的比例（1 = 满幅）。
     *
     * 第三方主题图标常带透明内边距，同一个外框直径画出来会比系统图标小一圈；
     * 菜单里没有对应图标的「更多」圆盘要靠这个值缩到同样的视觉直径。
     */
    val iconContentRatio: Float = 1f,
)

internal data class AppCatalogSnapshot(
    val radialApps: List<RadialEntry> = emptyList(),
    /** 第二组固定项解析出的条目；与 [radialApps] 独立，左右两侧各取一组。 */
    val alternateRadialApps: List<RadialEntry> = emptyList(),
    val panelApps: List<RadialEntry> = emptyList(),
    val settings: ModuleSettingsSnapshot = ModuleSettingsSnapshot(),
) {
    /**
     * 目录是否需要重算。
     *
     * 菜单条目数由固定项决定（没有上限设置），因此只需比对固定项本身。
     */
    fun matches(settings: ModuleSettingsSnapshot): Boolean =
        this.settings.pinsSaved == settings.pinsSaved &&
            this.settings.pinnedTargets == settings.pinnedTargets &&
            this.settings.alternatePinnedTargets == settings.alternatePinnedTargets &&
            this.settings.panelHiddenPackages == settings.panelHiddenPackages

    /** 换成「某一侧实际要画的那一组」：菜单视图只认 [radialApps]，不需要知道分组。 */
    fun forGroup(group: RadialGroup): AppCatalogSnapshot = when (group) {
        RadialGroup.Alternate -> copy(radialApps = alternateRadialApps)
        else -> this
    }
}

/** 目录查询只在后台线程跑；产出的 Bitmap 与列表发布后仅由手势热路径只读访问。 */
internal class ColorOsAppCatalog(
    private val context: Context,
    private val workExecutor: Executor,
    logSink: (Int, String, Throwable?) -> Unit,
    private val onSnapshot: (AppCatalogSnapshot) -> Unit,
) {
    private val iconPainter = ColorOsRadialIconRenderer(context.resources, logSink)

    private val snapshotVersion = AtomicLong()

    /**
     * 最终图标（塑形 + 裁圆后的位图）按目标缓存。
     *
     * 最近任务变化会触发目录重建，而图标本身不受影响；不缓存时每次重建都要
     * 重新 getIcon/toBitmap/塑形/裁圆，正是呼出菜单时卡顿的来源。
     */
    private var contentSnapshot: CatalogContent? = null // 目录线程独占。

    private val shapedIcons = java.util.WeakHashMap<PinnedTarget, Bitmap>()

    @Volatile private var sidebarEntries: List<SelectableEntry> = emptyList()

    /** 侧边栏目录版本：内容一变就 +1，用来让目录缓存失效。 */
    @Volatile private var sidebarRevision = 0L


    fun updateSidebarEntries(entries: List<SelectableEntry>, settings: ModuleSettingsSnapshot) {
        // 侧边栏目录暂时不可用时不要用空表覆盖：固定位的工具/快捷项解析不到就会被最近应用顶替，
        // 用户会看到「快捷项变成空格」。保留上一次成功的目录，等恢复后自然替换。
        if (entries.isEmpty()) {
            io.github.hoerire.free.log.ModuleLog.debug(io.github.hoerire.free.log.ModuleLog.TAG) {
                "SIDEBAR_ENTRIES_EMPTY_KEPT_CACHED_" + sidebarEntries.size
            }
            return
        }
        val next = entries.toList()
        // 侧边栏会频繁推送同一份目录，内容没变就不重建。
        if (next == sidebarEntries) return
        sidebarEntries = next
        // 目录变了必须让缓存失效，否则复用旧快照，菜单里的快捷项会「消失」。
        sidebarRevision++
        refresh(settings)
    }

    fun refresh(
        settings: ModuleSettingsSnapshot,
        reloadApps: Boolean = true,
        /** 按最新「最近任务」重排：只在打开「更多」面板时用，呼出菜单不付这个代价。 */
        forceRecentOrder: Boolean = false,
    ) {
        if (reloadApps) snapshotVersion.incrementAndGet()
        workExecutor.execute {
            val revision = snapshotVersion.get()
            val cached = contentSnapshot
            // 最近任务会随时变化；「更多」面板每次打开都要反映最新结果，所以它必须参与缓存判定。
            val recentComponents = recentComponents()
            val recentKey = recentComponents.map { it.flattenToString() }
            val content =
                if (cached != null && cached.revision == revision &&
                    cached.sidebarRevision == sidebarRevision &&
                    cached.settings.pinsSaved == settings.pinsSaved &&
                    cached.settings.pinnedTargets == settings.pinnedTargets &&
                    cached.settings.alternatePinnedTargets == settings.alternatePinnedTargets &&
                    cached.settings.panelHiddenPackages == settings.panelHiddenPackages &&
                    // 只有显式要求（打开「更多」面板）时才按最近任务重建。
                    (!forceRecentOrder || cached.recentKey == recentKey)
                ) {
                    cached
                } else {
                    loadContent(settings, revision, recentKey, recentComponents) ?: return@execute
                }
            contentSnapshot = content
            val shape: (List<RadialEntry>) -> List<RadialEntry> = { entries ->
                entries.map { entry ->
                    val cachedIcon = shapedIcons[entry.target]
                    if (cachedIcon != null) {
                        entry.copy(
                            icon = cachedIcon,
                            iconContentRatio = IconContentMetrics.contentDiameterRatio(cachedIcon),
                        )
                    } else {
                        val drawable = content.radialSources[entry.target]
                        val base = if (drawable == null) {
                            entry.icon
                        } else {
                            try {
                                iconPainter.shapedIcon(drawable).toBitmap()
                            } catch (_: RuntimeException) {
                                entry.icon
                            }
                        }
                        // 菜单里的图标统一裁成圆：绘制期裁切对满底位图不生效，因此在生成阶段一次成圆。
                        val icon = IconContentMetrics.circular(base)
                        shapedIcons[entry.target] = icon
                        entry.copy(
                            icon = icon,
                            // 量一次「图形占外框多大」，绘制侧据此把「更多」圆盘缩到同一视觉直径。
                            iconContentRatio = IconContentMetrics.contentDiameterRatio(icon),
                        )
                    }
                }
            }
            val shapedRadial = shape(content.radialApps)
            val shapedAlternate = shape(content.alternateRadialApps)
            (shapedRadial + shapedAlternate).forEach { entry ->
                entry.icon.prepareToDraw()
                entry.badge?.prepareToDraw()
            }
            if (revision == snapshotVersion.get()) {
                onSnapshot(
                    AppCatalogSnapshot(
                        radialApps = shapedRadial,
                        alternateRadialApps = shapedAlternate,
                        panelApps = content.panelApps,
                        settings = settings,
                    ),
                )
            }
        }
    }

    private fun loadContent(
        settings: ModuleSettingsSnapshot,
        revision: Long,
        recentKey: List<String>,
        recentComponents: List<ComponentName>,
    ): CatalogContent? {
        val manager = context.getSystemService(LauncherApps::class.java) ?: return null
        val activities = manager.getActivityList(null, Process.myUserHandle())
        val entries =
            activities
                .asSequence()
                .filterNot { info -> info.componentName.packageName == MODULE_PACKAGE }
                .mapNotNull(::toEntry)
                .distinctBy(RadialEntry::target)
                .toList()
        val sidebar = sidebarEntries
        val nativeEntries = sidebar.map {
            RadialEntry(it.pinned, it.title, it.glyph, it.overlay, it.overlay?.leftOffsetFraction() ?: 0f)
        }
        val byComponent = (entries + nativeEntries).associateBy(RadialEntry::target)
        val recents =
            recentComponents
                .map { it.toTarget() }
                .mapNotNull(byComponent::get)
                .distinctBy(RadialEntry::target)
        val collator = Collator.getInstance(Locale.getDefault())
        val alphabetical =
            entries.sortedWith { first, second ->
                collator.compare(first.label, second.label)
            }
        val radial =
            AppSelectionPolicy.radialItems(
                availablePins = radialPinOrder(settings.pinnedTargets).mapNotNull(byComponent::get),
                identity = RadialEntry::target,
                limit = ModulePreferences.MAX_PINNED_APPS,
            )
        // 第二组与第一组各自独立解析，顺序同样只取用户在设置页拖出来的顺序。
        val alternate =
            AppSelectionPolicy.radialItems(
                availablePins =
                    radialPinOrder(settings.alternatePinnedTargets).mapNotNull(byComponent::get),
                identity = RadialEntry::target,
                limit = ModulePreferences.MAX_PINNED_APPS,
            )
        // 「更多」面板不重复出现已经在任一组菜单里的条目。
        val excluded = (radial + alternate).mapTo(HashSet(), RadialEntry::target)
        val panel =
            AppSelectionPolicy.panelItems(
                recent = recents,
                all = alphabetical,
                excluded = excluded,
                identity = RadialEntry::target,
            ).filterNot { entry ->
                // 面板过滤对自绘兜底面板同样生效；系统原生数据源在侧边栏进程里按同一名单过滤。
                PanelListPolicy.isHidden(panelPackageName(entry.target), settings.panelHiddenPackages)
            }
        val activityByComponent = activities.associateBy { it.componentName.toTarget() }
        // 分身和主应用共用一个图标资源；包里只有单个入口时直接复用主用户的自适应图标，塑形方式与普通应用一致。
        val clones = sidebar
            .asSequence()
            .filter { (it.pinned as? PinnedTarget.Sidebar)?.kind == PinnedTarget.Kind.CloneApp }
            .mapNotNull { entry -> cloneSource(entry, activities) }
            .toMap()
        val sources = (radial + alternate).mapNotNull { entry ->
            val info = activityByComponent[entry.target] ?: clones[entry.target]
            if (info == null) return@mapNotNull entry.target to entry.icon.toDrawable(context.resources)
            try {
                entry.target to info.getIcon(context.resources.displayMetrics.densityDpi)
            } catch (_: RuntimeException) {
                null
            }
        }.toMap()
        panel.forEach { it.icon.prepareToDraw() }
        return CatalogContent(
            revision = revision,
            settings = settings,
            radialApps = radial,
            alternateRadialApps = alternate,
            panelApps = panel,
            radialSources = sources,
            recentKey = recentKey,
            sidebarRevision = sidebarRevision,
        )
    }

    private data class CatalogContent(
        val revision: Long,
        val settings: ModuleSettingsSnapshot,
        val radialApps: List<RadialEntry>,
        val alternateRadialApps: List<RadialEntry>,
        val panelApps: List<RadialEntry>,
        val radialSources: Map<PinnedTarget, Drawable>,
        /** 生成这份目录时用到的最近任务序列；不一致就说明「最近应用」需要重排。 */
        val recentKey: List<String> = emptyList(),
        /** 生成这份目录时的侧边栏目录版本；不一致必须重建，否则快捷项会丢。 */
        val sidebarRevision: Long = 0L,
    )

    /** 在目录工作线程量可见范围；左侧只做角标平移，数字本身不能被镜像翻转。 */
    private fun Bitmap.leftOffsetFraction(): Float {
        val pixels = IntArray(width * height)
        getPixels(pixels, 0, width, 0, 0, width, height)
        var minX = width
        var maxX = -1
        for ((index, pixel) in pixels.withIndex()) {
            if (pixel ushr 24 == 0) continue
            val x = index % width
            if (x < minX) minX = x
            if (x > maxX) maxX = x
        }
        if (maxX < minX) return 0f
        val right = maxX + 1
        return (width - (minX + right)).toFloat() / width
    }

    /** 分身包在列表里只有单个入口时，给出该入口的图标来源。 */
    private fun cloneSource(
        entry: SelectableEntry,
        activities: List<LauncherActivityInfo>,
    ): Pair<PinnedTarget, LauncherActivityInfo>? =
        activities.singleOrNull { it.componentName.packageName == entry.pkg }
            ?.let { entry.pinned to it }

    private fun ComponentName.toTarget() = PinnedTarget.App(packageName, className)

    /** 面板条目用于「面板过滤」匹配的包名；工具 alias 不是包名，不参与过滤。 */
    private fun panelPackageName(target: PinnedTarget): String? =
        when (target) {
            is PinnedTarget.App -> target.packageName
            is PinnedTarget.Sidebar ->
                target.alias.substringBefore('#').takeIf { it.contains('.') }
        }

    private fun recentComponents(): List<ComponentName> {
        val activityManager = context.getSystemService(ActivityManager::class.java) ?: return emptyList()
        return try {
            @Suppress("DEPRECATION")
            activityManager.getRecentTasks(RECENT_LIMIT, ActivityManager.RECENT_WITH_EXCLUDED)
                .mapNotNull { task -> task.origActivity ?: task.baseIntent.component }
                .filterNot { component -> component.packageName == context.packageName }
        } catch (_: SecurityException) {
            emptyList()
        } catch (_: RuntimeException) {
            emptyList()
        }
    }

    private fun toEntry(info: LauncherActivityInfo): RadialEntry? = runCatching {
        val component = info.componentName
        RadialEntry(
            label = info.label?.toString()?.trim().orEmpty().ifEmpty { component.packageName },
            icon = info.getIcon(context.resources.displayMetrics.densityDpi).toBitmap(),
            target = component.toTarget(),
        )
    }.getOrNull()

    private fun Drawable.toBitmap(): Bitmap {
        val largeIconSize = context.getSystemService(ActivityManager::class.java)?.launcherLargeIconSize ?: 0
        val edge = when {
            largeIconSize > 0 -> largeIconSize
            else -> maxOf(intrinsicWidth, intrinsicHeight, 1)
        }.coerceAtLeast(1)
        if (this is BitmapDrawable && bitmap != null) {
            val source = bitmap
            if (source.width == edge && source.height == edge) return source
            return Bitmap.createScaledBitmap(source, edge, edge, true)
        }
        val result = createBitmap(edge, edge, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)
        setBounds(0, 0, canvas.width, canvas.height)
        draw(canvas)
        return result
    }

    private companion object {
        const val RECENT_LIMIT = 48
        const val MODULE_PACKAGE = KnownPackages.MODULE
    }
}

/**
 * 菜单用的侧边栏目录：**本进程直读**，没有广播、没有 system_server 转发、没有 bindService。
 *
 * 不走跨进程代理（广播 → system_server → 绑侧边栏 :ui → 回调）：部分机型上这条路的绑定
 * 必失败且不可自愈。system_server 自己打开侧边栏 APK 读同一份工具表（见 [SidebarLocalTools]），
 * 执行也在本进程完成——各进程各读各的，不存在跨进程通道。
 */
internal class ColorOsEntryCatalog(
    private val context: Context,
    private val handler: Handler,
    private val log: (Int, String, Throwable?) -> Unit,
    private val onCatalog: (List<SelectableEntry>) -> Unit,
) {
    private val local = SidebarLocalTools(context)
    private val worker = ThreadPoolExecutor(1, 1, 10, TimeUnit.SECONDS, ArrayBlockingQueue(4),
        { task -> Thread(task, "Free-LocalCatalog") }, ThreadPoolExecutor.AbortPolicy()).apply { allowCoreThreadTimeOut(true) }
    private val callbacks = mutableListOf<(List<SelectableEntry>?) -> Unit>()
    private var refreshing = false
    private var lastRequestAt = -1_000L

    fun start() = refresh()

    fun refresh(onComplete: ((List<SelectableEntry>?) -> Unit)? = null) {
        if (onComplete != null) callbacks += onComplete
        if (refreshing) return
        val timestamp = SystemClock.uptimeMillis()
        if (timestamp - lastRequestAt < 500L) return
        lastRequestAt = timestamp
        refreshing = true
        worker.execute {
            val entries = try {
                (local.load() + cloneEntries())
                    .map { entry -> entry.copy(pinned = canonicalTarget(entry.pinned)) }
                    .distinctBy { it.pinned }
            } catch (caught: Throwable) {
                log(Log.WARN, "ENTRY_CATALOG_LOCAL_FAILED", caught)
                emptyList()
            }
            handler.post {
                refreshing = false
                when {
                    entries.isEmpty() -> log(
                        Log.WARN,
                        "ENTRY_CATALOG_LOCAL_EMPTY_" + (local.lastError ?: "UNKNOWN"),
                        null,
                    )

                    else -> onCatalog(entries)
                }
                val done = callbacks.toList()
                callbacks.clear()
                done.forEach { it(entries.ifEmpty { null }) }
            }
        }
    }

    /**
     * 在本进程执行工具。`beforeLaunch` 是调用方要求的时机校验（浮层已消失、手势环境允许等），
     * 校验通过后才真正调用原生 `handle()`。
     */
    fun launch(target: PinnedTarget.Sidebar, beforeLaunch: () -> Boolean) {
        debug("ENTRY_CATALOG_LAUNCH_" + target.kind.name + "_" + target.alias)
        if (target.kind == PinnedTarget.Kind.CloneApp) {
            launchClone(target, beforeLaunch)
            return
        }
        // 所有工具（Activity / 前台服务 / 普通服务）都走原厂 handle()：
        // 其中的启动调用由 ToolLaunchSystemServerHook / SidebarAppPlatformHook 统一截获，
        // 补全冷启动契约后从 system_server 代发，不按 alias 维护特例。
        awaitGuard(target, beforeLaunch, GUARD_ATTEMPTS)
    }

    /**
     * 等时机：浮层要等 `removeViewImmediate` 之后才会真正消失，立刻判定必然失败。
     *
     * 这里显式重试；窗口内一直不满足才放弃。
     */
    private fun awaitGuard(target: PinnedTarget.Sidebar, beforeLaunch: () -> Boolean, remaining: Int) {
        val first = remaining == GUARD_ATTEMPTS
        handler.postDelayed({
            val allowed = try {
                beforeLaunch()
            } catch (caught: RuntimeException) {
                log(Log.WARN, "ENTRY_LAUNCH_GUARD_FAILED_" + target.alias, caught)
                false
            }
            if (allowed) {
                debug("ENTRY_GUARD_PASS_" + target.alias + "_try" + (GUARD_ATTEMPTS - remaining + 1))
                worker.execute {
                    debug("ENTRY_HANDLE_BEGIN_" + target.alias)
                    val launched = local.launch(target.alias) { true }
                    if (launched) {
                        debug("ENTRY_HANDLE_OK_" + target.alias)
                    } else {
                        log(
                            Log.WARN,
                            "ENTRY_HANDLE_FAILED_" + target.alias +
                                "_localErr" + (local.lastError ?: "none"),
                            null,
                        )
                    }
                }
            } else if (remaining > 1) {
                awaitGuard(target, beforeLaunch, remaining - 1)
            } else {
                log(Log.WARN, "ENTRY_LAUNCH_GUARD_BLOCKED_" + target.alias, null)
            }
        }, if (first) 0L else GUARD_RETRY_MS)
    }

    fun invalidate() {
        local.invalidate()
    }

    /**
     * 分身条目：system_server 自己持有 `INTERACT_ACROSS_USERS`，可以直接扫其他用户，
     * 不经过侧边栏、也不经过模块应用。
     *
     * 别名与 App 侧保持一致（`包名#用户id`），否则固定项在这里匹配不上。
     */
    private fun cloneEntries(): List<SelectableEntry> {
        val scanned = runCatching {
            CloneCatalogScanner(context) { code, throwable -> log(Log.WARN, code, throwable) }.scan()
        }.getOrElse {
            log(Log.WARN, "ENTRY_CATALOG_CLONE_FAILED", it)
            emptyList()
        }
        if (scanned.isEmpty()) return emptyList()
        val size = SidebarEntryProtocol.ICON_SIZE
        return scanned.mapNotNull { clone ->
            val icon = clone.icon ?: runCatching {
                context.packageManager.getApplicationIcon(clone.packageName).toBitmap(size, size)
            }.getOrElse { context.packageManager.defaultActivityIcon.toBitmap(size, size) }
            SelectableEntry(
                pinned = PinnedTarget.Sidebar(
                    PinnedTarget.Kind.CloneApp,
                    clone.packageName + "#" + clone.userId,
                    clone.userId,
                ),
                title = clone.label.take(160),
                pkg = clone.packageName.take(256),
                glyph = icon,
                overlay = io.github.hoerire.free.apps.CloneBadges.of(context, clone.userId),
            )
        }
    }

    /**
     * 分身：按包名在指定用户里拉起启动入口。
     *
     * 不在别名里写死 Activity：同一个包在不同用户下解析到的入口可能不同，
     * 这里让 `startActivityAsUser` 在目标用户里解析（ACTION_MAIN + LAUNCHER + 包名）。
     *
     * 分身用户的存储没挂载时，框架会抛 `SecurityException: MultiApp external storage is
     * not ready`。这时先用 `startUserInBackground` 把用户拉起来再重试一次。
     */
    private fun launchClone(target: PinnedTarget.Sidebar, beforeLaunch: () -> Boolean) {
        handler.post {
            if (!beforeLaunch()) return@post
            val alias = target.alias
            val separator = alias.indexOf('#')
            if (separator <= 0) {
                log(Log.WARN, "ENTRY_LAUNCH_CLONE_BAD_ALIAS", null)
                return@post
            }
            val packageName = alias.substring(0, separator)
            // 旧固定项可能只有别名里的 userId：解析不到目标用户时放弃，绝不回退主用户启动。
            val userId = cloneUserId(target)
            if (userId == 0) {
                log(Log.WARN, "ENTRY_LAUNCH_CLONE_BAD_USER_" + alias, null)
                return@post
            }
            debug("ENTRY_CLONE_BEGIN_" + alias + "_u" + userId)
            val user = UserHandle.getUserHandleForUid(userId * USER_OFFSET)
            startClone(userId, packageName, user, 0)
        }
    }

    /** 分身 target 统一为 `pkg#userId` + userId；其他类别原样返回。 */
    private fun canonicalTarget(target: PinnedTarget): PinnedTarget {
        if (target !is PinnedTarget.Sidebar || target.kind != PinnedTarget.Kind.CloneApp) return target
        val pkg = target.alias.substringBefore('#')
        val userId = cloneUserId(target)
        return if (pkg.isEmpty() || userId == 0) {
            target
        } else {
            target.copy(alias = pkg + "#" + userId, userId = userId)
        }
    }

    /** 分身用户 id：优先 target.userId，旧数据从 alias 末段（`pkg#userId` / `pkg#activity#userId`）解析。 */
    private fun cloneUserId(target: PinnedTarget.Sidebar): Int =
        target.userId.takeIf { it in 1..MAX_USER_ID }
            ?: target.alias.substringAfterLast('#').toIntOrNull()?.takeIf { it in 1..MAX_USER_ID }
            ?: 0

    private fun startClone(userId: Int, packageName: String, user: UserHandle, attempt: Int) {
        // 只给包名时，ColorOS 的 MultiApp 服务会把意图改写回 u0（日志里 START ... u=0），
        // 结果就是"点了没反应"。这里先按目标用户解析出明确组件，让它没有改写余地。
        val component = resolveCloneComponent(packageName, user)
        val intent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setPackage(packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        if (component != null) intent.component = component
        debug(
            "ENTRY_CLONE_INTENT_u" + userId + "_" + (component?.flattenToShortString() ?: "no_component")
        )
        try {
            // 小窗优先走厂商 zoom 入口（它的第四个参数就是目标用户，正好给分身用）；
            // 不可用时再退回带 zoom extras 的普通启动。
            if (startZoomWindow(intent, userId)) {
                debug("ENTRY_LAUNCH_CLONE_ZOOM_" + packageName + "_u" + userId)
                return
            }
            val userStart = Context::class.java.getMethod(
                "startActivityAsUser",
                Intent::class.java,
                Bundle::class.java,
                UserHandle::class.java,
            )
            userStart.invoke(context, intent, zoomOptions(), user)
            debug("ENTRY_LAUNCH_CLONE_" + packageName + "_u" + userId)
        } catch (caught: Throwable) {
            val cause = causeOf(caught)
            if (attempt == 0) {
                log(Log.WARN, "ENTRY_CLONE_RETRY_START_USER_u" + userId + "_" + cause, null)
                ensureUserStarted(user)
                handler.postDelayed({ startClone(userId, packageName, user, attempt + 1) }, CLONE_USER_RETRY_MS)
            } else {
                log(Log.WARN, "ENTRY_LAUNCH_CLONE_FAILED_" + cause, null)
            }
        }
    }

    /** 小窗启动参数，逐项对齐原生侧边栏（不传 windowingMode，见 ColorOsFreeformLauncher）。 */
    private fun zoomOptions(): Bundle = Bundle().apply {
        runCatching { ActivityOptions.makeBasic().toBundle() }.getOrNull()?.let(::putAll)
        putInt(OplusZoomWindow.EXTRA_ZOOM_LAUNCH_FLAGS, 0)
        putInt(OplusZoomWindow.EXTRA_LAUNCH_DISPLAY_ID, 0)
        putInt(OplusZoomWindow.EXTRA_SPLASH_SCREEN_STYLE, 1)
        putInt(OplusZoomWindow.EXTRA_WINDOW_MODE, OplusZoomWindow.WINDOW_MODE_ZOOM)
    }

    /**
     * 厂商平台服务入口：`startZoomWindow(Intent, Bundle, userId, callingPackage)`，返回码 <0 即失败。
     * 这是 ColorOS 框架服务 API（不在 SmartSideBar APK dex 内），作为平台契约保留。
     */
    private fun startZoomWindow(intent: Intent, userId: Int): Boolean =
        runCatching {
            OplusZoomWindow.start(intent, zoomOptions(), userId, context.packageName)
        }.getOrDefault(false)

    /** 按目标用户解析启动组件；取不到时退回「只给包名」。 */
    private fun resolveCloneComponent(packageName: String, user: UserHandle): ComponentName? =
        runCatching {
            context.getSystemService(LauncherApps::class.java)
                ?.getActivityList(packageName, user)
                ?.firstOrNull()?.componentName
        }.getOrNull()

    private fun ensureUserStarted(user: UserHandle) {
        runCatching {
            val service = Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null)
                ?: return@runCatching
            service.javaClass
                .getMethod("startUserInBackground", UserHandle::class.java)
                .invoke(service, user)
            debug("ENTRY_CLONE_USER_STARTED")
        }.onFailure { log(Log.WARN, "ENTRY_CLONE_USER_START_FAILED", it) }
    }

    /** 成功路径/细节诊断：只在「诊断模式」打开时输出，避免每次点击刷 WARN。 */
    private fun debug(code: String) {
        if (io.github.hoerire.free.log.VerboseLog.enabled) log(Log.DEBUG, code, null)
    }

    private fun causeOf(throwable: Throwable): Throwable =
        if (throwable is java.lang.reflect.InvocationTargetException) {
            throwable.targetException ?: throwable
        } else throwable

    private companion object {
        const val USER_OFFSET = 100_000
        const val MAX_USER_ID = 21_474

        /** 时机重试：约 400ms 窗口，足够浮层消失。 */
        const val GUARD_ATTEMPTS = 14
        const val GUARD_RETRY_MS = 30L

        /** 拉起分身用户后等存储就绪再重试。 */
        const val CLONE_USER_RETRY_MS = 1_200L
    }
}

/**
 * 目录共享常量。
 *
 * 这里原本是「广播 + Messenger + 绑定」那套跨进程协议的常量表；目录读取改成
 * 各进程自己直读侧边栏 APK 之后，只留下跨包引用得到的那几个值。
 */
internal object SidebarEntryProtocol {
    const val MODULE_PACKAGE = KnownPackages.MODULE
    const val ICON_SIZE = 96
}

/**
 * 模块与侧边栏进程之间的消息协议。
 *
 * 只允许出现框架类型（字符串/数字/Bundle）：系统视图、配置快照、应用列表一律不进协议。
 * 交易码与 Bundle 键是跨进程契约，数值写死，改动等于不兼容。
 */
internal object SidebarProtocol {
    const val VERSION: Int = 1
    const val DESCRIPTOR: String = "android.os.IMessenger"

    /** 模块 → 侧边栏：准备、打开、确认、取消。 */
    const val PREPARE: Int = 1
    const val OPEN: Int = 2
    const val CONFIRM: Int = 3
    const val CANCEL: Int = 4

    /** 侧边栏 → 模块：就绪、已显示、已提交、已清理、已中止、退场开始、隐藏背景、背景已隐藏。 */
    const val READY: Int = 10
    const val SHOWN: Int = 11
    const val COMMITTED: Int = 12
    const val CLEANED: Int = 13
    const val ABORTED: Int = 14
    const val EXIT_STARTED: Int = 15
    const val HIDE_BACKDROP: Int = 16
    const val BACKDROP_HIDDEN: Int = 17

    /** Bundle 键：请求 id、截止时刻（uptime 毫秒）、目标进程 uid。 */
    const val REQUEST_ID: String = "request_id"
    const val DEADLINE: String = "deadline_uptime"
    const val TARGET_UID: String = "target_uid"

    // 原生常驻端自己允许绑定等待 5 秒，这里再加框架加载与桥接握手的余量。
    const val PREPARE_TIMEOUT_MS: Long = 7_000L
    const val OPEN_TIMEOUT_MS: Long = 3_000L
    const val CLEANUP_TIMEOUT_MS: Long = 1_500L

    const val ACTION_USER_SWITCHED: String = "android.intent.action.USER_SWITCHED"

    /** UUID 的规范写法固定 36 位。 */
    private const val REQUEST_ID_LENGTH = 36

    /** 只认目标 uid 发来的、版本匹配的消息；负的期望 uid 表示还没拿到目标进程。 */
    fun isTrustedPeer(sendingUid: Int, expectedUid: Int, version: Int): Boolean {
        if (expectedUid < 0) return false
        if (sendingUid != expectedUid) return false
        return version == VERSION
    }

    /** UUID 必须是规范写法；非规范拼接、大小写变体、长度不对的一律拒绝。 */
    fun isValidRequestId(id: String): Boolean {
        if (id.length != REQUEST_ID_LENGTH) return false
        val parsed =
            try {
                UUID.fromString(id)
            } catch (malformed: IllegalArgumentException) {
                return false
            }
        return parsed.toString() == id
    }

    /** 截止时刻必须是未来、且离当前不超过 [maximumLifetime]；clock 无效时一律不认。 */
    fun isValidDeadline(deadline: Long, now: Long, maximumLifetime: Long): Boolean {
        if (now < 0) return false
        if (deadline <= now) return false
        return deadline - now <= maximumLifetime
    }

    fun message(
        what: Int,
        id: String,
        deadline: Long,
        targetUid: Int,
        replyTo: Messenger? = null,
    ): Message {
        val envelope = Bundle(3)
        envelope.putString(REQUEST_ID, id)
        envelope.putLong(DEADLINE, deadline)
        envelope.putInt(TARGET_UID, targetUid)
        val outbound = Message.obtain()
        outbound.what = what
        outbound.arg1 = VERSION
        outbound.replyTo = replyTo
        outbound.data = envelope
        return outbound
    }
}
