package io.github.hoerire.free.logic

import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.config.PinnedTargetCodec
import io.github.hoerire.free.config.RadialGroup
import io.github.hoerire.free.config.ZoomScenario

/**
 * 设置写入前的内容合并：把界面提交的修改折进当前快照，并维护设置版本号。
 *
 * 合并与版本号在同一步完成：
 * - 只比内容，不比版本号，否则每一笔提交都会被当成有变化而落盘；
 * - 每落一笔设置就抬一版，接收方据此丢弃自己的过期读数（见 ProcessConfiguration）。
 */
internal object FrameworkConnectionSettingsMerge {
    /**
     * 把 [change] 应用到 [current]，得到待写入的快照。
     *
     * @return 内容没有变化时为 null，调用方据此整笔放弃：不抬版本号，也不进入写入流程。
     */
    fun merge(
        current: ModuleSettingsSnapshot,
        change: (ModuleSettingsSnapshot) -> ModuleSettingsSnapshot,
    ): ModuleSettingsSnapshot? {
        val changed = change(current)
        if (changed.copy(revision = current.revision) == current) return null
        return changed.copy(revision = current.revision + 1)
    }

    /**
     * 左右两侧的底角开关。
     *
     * 两侧同时提交关闭时按两侧开启保存：底角手势总开关另有一个字段，
     * 两侧全关会让总开关仍然开着，却没有任何一角能呼出菜单。
     */
    fun cornerSides(
        current: ModuleSettingsSnapshot,
        leftEnabled: Boolean,
        rightEnabled: Boolean,
    ): ModuleSettingsSnapshot {
        val bothOff = !leftEnabled && !rightEnabled
        return current.copy(
            leftCornerEnabled = leftEnabled || bothOff,
            rightCornerEnabled = rightEnabled || bothOff,
        )
    }

    /** 隐藏图标的键：去掉首尾空白并去重，顺序按提交的保留。 */
    fun hiddenStatusIcons(
        current: ModuleSettingsSnapshot,
        keys: List<String>,
    ): ModuleSettingsSnapshot =
        current.copy(hiddenStatusIcons = keys.map { it.trim() }.distinct())

    /** 包名列表的规整：换行拼接后逐条校验，非法条目丢弃、重复条目去重。 */
    fun decodePackageList(raw: List<String>): List<String> =
        ModulePreferences.decodePackages(raw.joinToString("\n"))

    /** 滚动通知过滤列表的规整：按气泡键的格式（包名，或 `包名#userId`）过滤后回写。 */
    fun statusScrollExcluded(keys: List<String>): List<String> =
        ModulePreferences.decodeBubbleKeys(ModulePreferences.encodeBubbleKeys(keys))

    /**
     * 按场景排除：只改 [scenario] 的名单，其余场景不动。
     *
     * 名单清空后移除该场景的条目，不保留空列表。
     */
    fun zoomSceneExcluded(
        current: ModuleSettingsSnapshot,
        scenario: ZoomScenario,
        packages: List<String>,
    ): ModuleSettingsSnapshot {
        val table = current.zoomSceneExcluded.toMutableMap()
        val cleaned = decodePackageList(packages)
        if (cleaned.isEmpty()) {
            table.remove(scenario)
        } else {
            table[scenario] = cleaned
        }
        return current.copy(zoomSceneExcluded = table)
    }

    /**
     * 某一组菜单的固定项。
     *
     * 同一项不允许同时出现在两组：写入前按另一组过滤一遍，界面拦截之外再兜一层。
     * 写入默认组时同时标记固定项已保存；第二组不参与该标记。
     */
    fun pinnedTargets(
        current: ModuleSettingsSnapshot,
        group: RadialGroup,
        components: List<PinnedTarget>,
    ): ModuleSettingsSnapshot {
        val takenElsewhere = current.pinsFor(group.opposite).toSet()
        val kept = PinnedTargetCodec.normalize(components.filterNot { pin -> pin in takenElsewhere })
        return when (group) {
            RadialGroup.Primary -> current.copy(pinsSaved = true, pinnedTargets = kept)
            RadialGroup.Alternate -> current.copy(alternatePinnedTargets = kept)
        }
    }
}
