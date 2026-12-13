package io.github.hoerire.free.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.hoerire.free.R
import io.github.hoerire.free.ui.component.SectionTitle
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 随 APK 分发的许可文本：本项目在前，其次直接依赖。 */
private val LicenseAssets =
    listOf(
        "licenses/GPL-3.0.txt" to "GNU General Public License v3.0",
        "licenses/coui-APACHE-2.0.txt" to "COUI · Apache License 2.0",
        "licenses/dexkit-APACHE-2.0.txt" to "DexKit · Apache License 2.0",
        "licenses/dexkit-LGPL-3.0.txt" to "DexKit Core · GNU LGPL v3.0",
        "licenses/coloros-enhance-MIT.txt" to "coloros-mod 参考 · MIT License",
    )

/**
 * 开源许可页：展示随 APK 一起分发的许可文本。
 *
 * 文本来自 assets/licenses，和 APK 里的文件是同一份；不在代码里重复粘贴，
 * 升级依赖时只替换 assets 即可。段落按空行拆成多个 LazyColumn 条目，
 * GPL 这种长文本也不会成为单个超高 item。
 */
@Composable
internal fun LicensesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val licenses by
        produceState<List<Pair<String, String>>?>(initialValue = null) {
            value =
                withContext(Dispatchers.IO) {
                    LicenseAssets.mapNotNull { (path, label) ->
                        runCatching {
                            label to
                                context.assets.open(path).bufferedReader().use { it.readText() }
                        }.getOrNull()
                    }
                }
        }
    SettingsPage(title = stringResource(R.string.licenses_title), onBack = onBack) {
        item(key = "intro") {
            Text(
                text = stringResource(R.string.licenses_intro),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                style = COUITheme.textStyles.bodyS,
                color = COUITheme.colorScheme.labelSecondary,
            )
        }
        licenses?.forEach { (label, body) ->
            item(key = "title_$label") {
                SectionTitle(text = label)
            }
            // 许可文本自带 70 列硬换行；先合并成一个自然段，交给 Compose 自己折行，
            // 否则窄屏上会出现「copy and distribute verbatim / copies / of this…」这种断句。
            body.split(Regex("\\n\\s*\\n")).forEachIndexed { index, paragraph ->
                val text =
                    paragraph
                        .lineSequence()
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .joinToString(" ")
                if (text.isNotEmpty()) {
                    item(key = "${label}_$index") {
                        SelectionContainer {
                            Text(
                                text = text,
                                modifier = Modifier.padding(horizontal = 16.dp),
                                style = COUITheme.textStyles.bodyS,
                                color = COUITheme.colorScheme.labelPrimary,
                            )
                        }
                    }
                }
            }
        }
    }
}
