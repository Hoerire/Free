package io.github.hoerire.free.platform.coloros

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Process
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toDrawable
import io.github.hoerire.free.window.IconContentMetrics
import io.github.hoerire.free.apps.AppSelectionPolicy
import io.github.hoerire.free.apps.SelectableEntry
import io.github.hoerire.free.logic.PanelListPolicy
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.config.RadialGroup
import java.text.Collator
import java.util.Locale
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicLong
import io.github.hoerire.free.config.KnownPackages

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
     * 菜单条目数由固定项决定，不再有上限设置，因此只需比对固定项本身。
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
     * 最近任务变化会触发目录重建，而图标本身不受影响；不缓存的话每次重建都要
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