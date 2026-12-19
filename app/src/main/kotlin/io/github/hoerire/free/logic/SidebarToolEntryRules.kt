package io.github.hoerire.free.logic

import io.github.hoerire.free.config.PinnedTarget

/** 目录条目的整理结果：类别、固定项与展示字段；取图标所需的别名、包名、用户 id 与资源 id 一并给出。 */
internal data class SidebarToolEntry(
    val pinned: PinnedTarget.Sidebar,
    val kind: PinnedTarget.Kind,
    val alias: String,
    val packageName: String,
    val entryUserId: Int,
    val iconRes: Int,
    val title: String,
    val pkg: String,
)

/**
 * 侧边栏目录条目（EntryBean）的识别规则与数据整理。
 *
 * 字段名来自 SidebarAutoMap 的结构解析结果；字段值经 lambda 按需读取，前一项缺失或条目被排除时其后的字段不再读取。
 */
internal object SidebarToolEntryRules {
    /** type 为 2 的条目里，category 等于此值的归为应用入口；分身的判定不使用这个值。 */
    const val LAUNCHER_SHORTCUT_CATEGORY = 11

    /** 标题的长度上限，超出部分截断。 */
    const val MAX_TITLE_CHARS = 160

    /** 包名的长度上限，超出部分截断。 */
    const val MAX_PACKAGE_CHARS = 256

    /**
     * 条目类别判定，与原生侧边栏一致。
     *
     * - type 为 0 且不是分身：工具。
     * - type 为 1 且不是分身：快捷方式。
     * - type 为 2 且不是分身，category 为应用入口类别：应用入口。
     * - type 为 2 的分身，category 不是应用入口类别，用户 id 有效且不等于目录所属用户：分身应用。
     *
     * 其余组合返回 null，条目不进目录。
     */
    fun kindOf(
        type: Int,
        category: Int,
        cloned: Boolean,
        entryUserId: Int,
        ownerUserId: Int,
    ): PinnedTarget.Kind? =
        when {
            type == 0 && !cloned -> PinnedTarget.Kind.Tool
            type == 1 && !cloned -> PinnedTarget.Kind.Shortcut
            type == 2 && !cloned && category == LAUNCHER_SHORTCUT_CATEGORY -> PinnedTarget.Kind.AppEntry
            type == 2 && cloned && category != LAUNCHER_SHORTCUT_CATEGORY &&
                SidebarToolUserIds.isCloneUserId(entryUserId) && entryUserId != ownerUserId ->
                PinnedTarget.Kind.CloneApp

            else -> null
        }

    /**
     * 按固定顺序读取一条 EntryBean 并整理为目录条目；返回 null 表示该条不进目录。
     *
     * 必填字段（type / category / isHidden / alias / pkg / label / iconRes）缺任一项即放弃该条。
     * 字段名全部来自结构解析，不按写死的字段名或 getter 分支补读：宿主升级后写死的名字会读到别的成员。
     * mutiUserId 与 isCloned 至少要有其一：17 的 EntryBean 以 mutiUserId != 0 表示分身；ColorOS 15 没有
     * mutiUserId 字段，退回读取 isCloned 布尔。
     *
     * 分身条目的固定项按应用侧约定生成：别名 = 包名#用户id，userId = 条目自己的用户 id。这样与气泡通知的
     * 分身目录产出同一个固定项，不会重复；按目录所属用户生成则会在所属用户为 0 时误启动主用户。
     *
     * @param entryFields 语义名 → 实际字段名。
     * @param ownerUserId 读取目录的进程所属用户；非分身条目的固定项使用它。
     * @param read 按实际字段名读值，只在轮到该字段时调用。
     */
    fun decode(
        entryFields: Map<String, String>,
        ownerUserId: Int,
        read: (field: String) -> Any?,
    ): SidebarToolEntry? {
        val typeField = entryFields["type"] ?: return null
        val categoryField = entryFields["category"] ?: return null
        // 17 的 EntryBean 记录分身用户 id；ColorOS 15（15.5.7）只有一个 isCloned 布尔。
        val userIdField = entryFields["mutiUserId"]
        val clonedField = entryFields["isCloned"]
        if (userIdField == null && clonedField == null) return null
        val hiddenField = entryFields["isHidden"] ?: return null
        val aliasField = entryFields["alias"] ?: return null
        val pkgField = entryFields["pkg"] ?: return null
        val labelField = entryFields["label"] ?: return null
        val iconField = entryFields["iconRes"] ?: return null
        val nativeType = read(typeField) as? Int ?: return null
        val category = read(categoryField) as? Int ?: return null
        val entryUserId = (userIdField?.let { read(it) } as? Int) ?: 0
        val cloned =
            if (userIdField != null) {
                entryUserId != 0
            } else {
                (clonedField?.let { read(it) } as? Boolean) == true
            }
        val hidden = (read(hiddenField) as? Boolean) == true
        if (hidden) return null
        val kind = kindOf(nativeType, category, cloned, entryUserId, ownerUserId) ?: return null
        val aliasRaw = read(aliasField) as? String
        val alias = aliasRaw?.takeIf { it.isNotBlank() } ?: return null
        val packageName = (read(pkgField) as? String).orEmpty()
        val label = (read(labelField) as? String)?.takeIf { it.isNotBlank() } ?: alias
        val pinned =
            if (kind == PinnedTarget.Kind.CloneApp) {
                PinnedTarget.Sidebar(kind, packageName + "#" + entryUserId, entryUserId)
            } else {
                PinnedTarget.Sidebar(kind, alias, ownerUserId)
            }
        val iconRes = (read(iconField) as? Int) ?: 0
        return SidebarToolEntry(
            pinned = pinned,
            kind = kind,
            alias = alias,
            packageName = packageName,
            entryUserId = entryUserId,
            iconRes = iconRes,
            title = label.take(MAX_TITLE_CHARS),
            pkg = packageName.take(MAX_PACKAGE_CHARS),
        )
    }
}
