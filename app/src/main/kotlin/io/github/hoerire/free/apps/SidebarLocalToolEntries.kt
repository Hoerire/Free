package io.github.hoerire.free.apps

import android.content.Context
import io.github.hoerire.free.apps.SidebarLocalToolReflection.fieldValue
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.logic.SidebarToolEntryRules

/**
 * 目录条目对象（EntryBean）→ 目录条目：字段按 SidebarToolEntryRules 的顺序读取并整理，再按类别取图标。
 *
 * @param autoMap 侧边栏 APK 的结构解析结果；每次整理都取当前值。
 * @param icons 目录条目的图标。
 */
internal class SidebarLocalToolEntries(
    private val autoMap: () -> SidebarAutoMapResult?,
    private val icons: SidebarLocalToolIcons,
) {
    /**
     * 把目录条目对象逐条整理为目录条目，固定项相同的条目只保留第一条。
     * 单条整理抛出异常时经 [onBeanFailed] 报告并跳过该条，其余条目照常整理。
     *
     * @param ownerUserId 读取目录的进程所属用户。
     */
    fun entries(
        beans: List<Any>,
        packageContext: Context,
        loader: ClassLoader,
        ownerUserId: Int,
        onBeanFailed: (Throwable) -> Unit,
    ): List<SelectableEntry> {
        val result = ArrayList<SelectableEntry>(beans.size)
        val seen = HashSet<PinnedTarget>()
        for (bean in beans) {
            try {
                val entry = entry(packageContext, loader, bean, ownerUserId) ?: continue
                if (seen.add(entry.pinned)) result.add(entry)
            } catch (caught: Throwable) {
                onBeanFailed(caught)
            }
        }
        return result
    }

    /**
     * 整理一条目录条目对象；返回 null 表示该条不进目录。
     * 图标按类别选取：工具取资源图标，分身取启动器图标（取不到时退回应用图标），
     * 快捷方式与应用入口取快捷方式图标（取不到时退回应用图标）。
     */
    fun entry(
        packageContext: Context,
        loader: ClassLoader,
        bean: Any,
        ownerUserId: Int,
    ): SelectableEntry? {
        val fields = autoMap() ?: return null
        val decoded =
            SidebarToolEntryRules.decode(fields.entryFields, ownerUserId) { name ->
                fieldValue(bean, name)
            } ?: return null
        val cloneInfo =
            if (decoded.kind == PinnedTarget.Kind.CloneApp) {
                icons.cloneActivity(decoded.packageName, decoded.entryUserId)
            } else {
                null
            }
        val icon = when (decoded.kind) {
            PinnedTarget.Kind.Tool -> icons.toolIcon(packageContext, decoded.iconRes)
            PinnedTarget.Kind.CloneApp ->
                cloneInfo?.let { icons.launcherIcon(it) }
                    ?: icons.appIconBitmap(packageContext, decoded.packageName)
            else ->
                icons.shortcutIcon(loader, decoded.alias)
                    ?: icons.appIconBitmap(packageContext, decoded.packageName)
        }
        return SelectableEntry(
            pinned = decoded.pinned,
            title = decoded.title,
            pkg = decoded.pkg,
            glyph = icon,
            overlay = cloneInfo?.let { icons.cloneBadge(it) },
        )
    }
}
