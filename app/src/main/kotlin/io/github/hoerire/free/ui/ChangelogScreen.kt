package io.github.hoerire.free.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.hoerire.free.R
import io.github.hoerire.free.config.Changelog
import io.github.hoerire.free.ui.component.FreeText
import io.github.hoerire.free.ui.component.SectionTitle
import io.github.hoerire.free.ui.component.SettingsGroup
import io.github.hoerire.free.ui.theme.FreeUI

/**
 * 更新记录页：按版本倒序列出已发布的变更。
 *
 * 每个版本 = 一个分组标题 + 一张卡片；正文来自 [Changelog]（纯 Kotlin 常量），
 * 发版时只改那一处。
 */
@Composable
internal fun ChangelogScreen(onBack: () -> Unit) {
    SettingsPage(title = stringResource(R.string.changelog_title), onBack = onBack) {
        Changelog.ENTRIES.forEach { entry ->
            item(key = "version_" + entry.version) {
                SectionTitle(text = entry.version)
            }
            item(key = "body_" + entry.version) {
                VersionCard(entry)
            }
        }
    }
}

/** 一个版本的变更卡片：分组标题用主色，条目用次级色，条目前统一一个圆点。 */
@Composable
private fun VersionCard(entry: Changelog.Entry) {
    SettingsGroup {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            entry.groups.forEachIndexed { groupIndex, group ->
                if (groupIndex > 0) Spacer(modifier = Modifier.height(10.dp))
                group.title?.let { title ->
                    FreeText(
                        text = title,
                        modifier = Modifier.padding(bottom = 4.dp),
                        style = FreeUI.textStyles.bodyM,
                        color = FreeUI.colors.labelPrimary,
                    )
                }
                group.items.forEach { line ->
                    Row(
                        modifier = Modifier.padding(vertical = 3.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        FreeText(
                            text = "·",
                            modifier = Modifier.width(12.dp),
                            style = FreeUI.textStyles.bodyS,
                            color = FreeUI.colors.labelSecondary,
                        )
                        FreeText(
                            text = line,
                            modifier = Modifier.weight(1f),
                            style = FreeUI.textStyles.bodyS,
                            color = FreeUI.colors.labelSecondary,
                        )
                    }
                }
            }
        }
    }
}
