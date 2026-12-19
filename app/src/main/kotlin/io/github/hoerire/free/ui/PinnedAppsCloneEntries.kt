package io.github.hoerire.free.ui

import androidx.core.graphics.drawable.toBitmap
import io.github.hoerire.free.apps.SelectableEntry
import io.github.hoerire.free.bubble.CloneApp
import io.github.hoerire.free.config.PinnedTarget

/**
 * 「添加应用」弹层里的分身应用条目。
 *
 * 模块进程没有 `INTERACT_ACROSS_USERS`，自己枚举不到其他用户，因此直接使用气泡通知已在用的
 * 分身目录（SystemUI 侧扫描后广播过来），不新增任何通道。
 *
 * 别名固定为 `包名#用户id`：应用侧与 system_server 侧必须算出同一个值，否则固定项在菜单里匹配不上。
 * 启动 Activity 由 system_server 侧按目标用户现查，不写进别名：同一个包在不同用户下解析到的入口可能不同。
 */
internal fun cloneEntries(context: android.content.Context, clones: List<CloneApp>): List<SelectableEntry> {
    if (clones.isEmpty()) return emptyList()
    val size = io.github.hoerire.free.platform.coloros.SidebarEntryProtocol.ICON_SIZE
    return clones.map { clone ->
        SelectableEntry(
            pinned = PinnedTarget.Sidebar(
                PinnedTarget.Kind.CloneApp,
                clone.packageName + "#" + clone.userId,
                clone.userId,
            ),
            title = clone.label.take(160),
            pkg = clone.packageName.take(256),
            glyph = clone.icon ?: runCatching {
                context.packageManager.getApplicationIcon(clone.packageName).toBitmap(size, size)
            }.getOrElse { context.packageManager.defaultActivityIcon.toBitmap(size, size) },
            overlay = io.github.hoerire.free.apps.CloneBadges.of(context, clone.userId),
        )
    }
}
