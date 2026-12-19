package io.github.hoerire.free.apps

import io.github.hoerire.free.logic.SidebarStructure

/** 快捷方式助手类的定位结果；为 null 的项表示该项证据不足。 */
internal class SidebarShortcutHelperApi(
    val getShortcut: String?,
    val shortcutSingletonField: String?,
)

/** 快捷方式类的定位结果；为 null 的项表示该项证据不足。 */
internal class SidebarShortcutApi(
    val shortcutIconField: String?,
    val shortcutGetIcon: String?,
)

/**
 * 快捷方式助手类与快捷方式类的定位规则。
 *
 * 每组规则在独立的 runCatching 里执行：出错只记录该组的 SIDEBAR_AUTOMAP_RULE_* 日志并保留已定位的部分，
 * 其余规则照常执行；一组出错就放弃整个结果会让其余可用的能力一并缺失。
 */
internal class SidebarAutoMapShortcutRules(private val graph: SidebarAutoMapClassGraph) {
    /** 定位快捷方式助手类的按标识取快捷方式方法与静态单例字段。 */
    fun resolveShortcutHelper(structure: SidebarStructure): SidebarShortcutHelperApi {
        var getShortcut: String? = null
        var shortcutSingletonField: String? = null
        runCatching {
            val shortcutHelper = structure.shortcutHelper ?: return@runCatching
            val shortcutDesc = structure.shortcut?.name
            val helperData = shortcutHelper.data() ?: return@runCatching
            getShortcut =
                helperData.methods.firstOrNull { m ->
                    !m.isStatic && !m.isAbstract && !graph.isCtor(m.name) && m.params.size == 1 &&
                        m.params[0] == DexAutoMapConstants.DESC_STRING && (shortcutDesc == null || m.ret == shortcutDesc)
                }?.name
            shortcutSingletonField =
                helperData.fields.firstOrNull { it.isStatic && it.type == shortcutHelper.name }?.name
        }.onFailure { graph.logWarn("SIDEBAR_AUTOMAP_RULE_SHORTCUT_HELPER_FAILED", it) }
        return SidebarShortcutHelperApi(getShortcut, shortcutSingletonField)
    }

    /** 定位快捷方式类里唯一的 byte[] 实例字段与无参的取图标方法。 */
    fun resolveShortcut(structure: SidebarStructure): SidebarShortcutApi {
        var shortcutIconField: String? = null
        var shortcutGetIcon: String? = null
        runCatching {
            val shortcut = structure.shortcut ?: return@runCatching
            val data = shortcut.data() ?: return@runCatching
            val byteFields = data.fields.filter { !it.isStatic && it.type == "[B" }
            shortcutIconField = byteFields.singleOrNull()?.name
            shortcutGetIcon =
                data.methods.firstOrNull { m ->
                    !m.isStatic && !m.isAbstract && !graph.isCtor(m.name) &&
                        m.params.isEmpty() && m.ret == "[B"
                }?.name
        }.onFailure { graph.logWarn("SIDEBAR_AUTOMAP_RULE_SHORTCUT_FAILED", it) }
        return SidebarShortcutApi(shortcutIconField, shortcutGetIcon)
    }
}
