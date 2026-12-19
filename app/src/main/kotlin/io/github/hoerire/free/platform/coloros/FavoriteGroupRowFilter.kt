package io.github.hoerire.free.platform.coloros

import io.github.hoerire.free.apps.PanelAutoMapResult
import io.github.hoerire.free.logic.FavoriteGroupRowRules

/**
 * 面板行列表的两种筛选：按「面板过滤」名单剔除应用条目，按别名白名单保留条目。
 *
 * 判断在 logic/FavoriteGroupRowRules；本类只负责读取条目的包名与别名、取当前隐藏名单并输出日志。
 *
 * @param settings 模块设置的读取入口。
 * @param log 排障日志；受「诊断模式」控制。
 */
internal class FavoriteGroupRowFilter(
    private val settings: FavoriteGroupSettingsSource,
    private val log: (Throwable?, () -> String) -> Unit,
) {
    private fun d(throwable: Throwable? = null, message: () -> String) = log(throwable, message)

    private val access = FavoriteGroupRowAccess

    /** 按允许的别名白名单保留条目，顺序跟随原列表。 */
    fun keepByAlias(items: List<Any?>, allowed: List<String>, panel: PanelAutoMapResult): List<Any?> =
        FavoriteGroupRowRules.keepByAlias(items, allowed) { access.aliasOf(it, panel) }

    /** 按面板过滤名单剔除应用；非应用条目（分组标题、工具）原样保留。 */
    fun dropHidden(items: List<Any?>, panel: PanelAutoMapResult): List<Any?> {
        val kept = FavoriteGroupRowRules.dropHidden(items, settings.hiddenPackages()) { access.packageOf(it, panel) }
        if (kept.dropped > 0) d { "hidden dropped=" + kept.dropped }
        return kept.rows
    }
}
