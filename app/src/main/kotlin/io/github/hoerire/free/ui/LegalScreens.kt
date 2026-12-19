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
import io.github.hoerire.free.theme.FreeText
import io.github.hoerire.free.ui.component.SectionTitle
import io.github.hoerire.free.ui.component.SettingsGroup
import io.github.hoerire.free.theme.FreeUI
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import io.github.hoerire.free.agreement.AgreementBlock
import io.github.hoerire.free.agreement.AgreementGate
import io.github.hoerire.free.agreement.AgreementText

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

/** 随 APK 分发的许可文本：本项目在前，其次直接依赖。 */
private val LicenseAssets =
    listOf(
        "licenses/GPL-3.0.txt" to "GNU General Public License v3.0",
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
            FreeText(
                text = stringResource(R.string.licenses_intro),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                style = FreeUI.textStyles.bodyS,
                color = FreeUI.colors.labelSecondary,
            )
        }
        licenses?.forEach { (label, body) ->
            item(key = "title_$label") {
                SectionTitle(text = label)
            }
            // 许可文本自带 70 列硬换行；先合并为自然段，交由 Compose 自动折行，
            // 否则窄屏上会出现「copy and distribute verbatim / copies / of this…」这类错误断句。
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
                            FreeText(
                                text = text,
                                modifier = Modifier.padding(horizontal = 16.dp),
                                style = FreeUI.textStyles.bodyS,
                                color = FreeUI.colors.labelPrimary,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 协议正文的加载状态。 */
private sealed interface AgreementUiState {
    data object Loading : AgreementUiState

    data object Failed : AgreementUiState

    data class Loaded(val blocks: List<AgreementBlock>) : AgreementUiState
}

/**
 * 首次启动的用户协议页。
 *
 * 全屏展示（不进入主界面），协议正文来自 res/raw/user_agreement.txt：顶部标题、中部可滚动正文、
 * 底部操作栏。正文必须滚动到最底部（带少量像素容错）后「同意并继续」才可用；在同意之前
 * 点击返回与点击「不同意并退出」一样退出应用，不能绕过。
 */
@Composable
internal fun UserAgreementScreen(
    onAgree: () -> Unit,
    onDecline: () -> Unit,
) {
    BackHandler(onBack = onDecline)

    val context = LocalContext.current
    var reloadToken by remember { mutableIntStateOf(0) }
    val uiState by
        produceState<AgreementUiState>(AgreementUiState.Loading, reloadToken) {
            value = AgreementUiState.Loading
            value =
                withContext(Dispatchers.IO) {
                    runCatching {
                        context.resources
                            .openRawResource(R.raw.user_agreement)
                            .bufferedReader(Charsets.UTF_8)
                            .use { reader -> AgreementText.parse(reader.readText()) }
                    }.fold(
                        onSuccess = { blocks ->
                            if (blocks.isEmpty()) {
                                AgreementUiState.Failed
                            } else {
                                AgreementUiState.Loaded(blocks)
                            }
                        },
                        onFailure = { AgreementUiState.Failed },
                    )
                }
        }
    val loadedBlocks = (uiState as? AgreementUiState.Loaded)?.blocks

    val colors = FreeUI.colors
    val scrollState = rememberScrollState()
    // 视口高度始终等于滚动容器自身高度；正文高度必须取滚动容器内层内容节点，
    // 否则会被外层视口约束成同高，导致 maxScrollPx 恒为 0、门禁失效。
    var viewportHeight by remember { mutableIntStateOf(0) }
    var contentHeight by remember { mutableIntStateOf(0) }
    val canAgree by
        remember(loadedBlocks) {
            derivedStateOf {
                AgreementGate.canAccept(
                    contentLoaded = loadedBlocks != null && viewportHeight > 0 && contentHeight > 0,
                    scrollOffsetPx = scrollState.value,
                    maxScrollPx = (contentHeight - viewportHeight).coerceAtLeast(0),
                    tolerancePx = AgreementGate.DEFAULT_BOTTOM_TOLERANCE_PX,
                )
            }
        }

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .background(colors.background)
                .statusBarsPadding()
                .navigationBarsPadding(),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 12.dp),
        ) {
            FreeText(
                text = stringResource(R.string.user_agreement_title),
                style = FreeUI.textStyles.pageTitle,
                color = colors.labelPrimary,
                modifier = Modifier.semantics { heading() },
            )
            Spacer(Modifier.height(8.dp))
            FreeText(
                text = stringResource(R.string.user_agreement_subtitle),
                style = FreeUI.textStyles.bodyS,
                color = colors.labelSecondary,
            )
        }

        Box(
            modifier =
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .onSizeChanged { viewportHeight = it.height },
        ) {
            when (val state = uiState) {
                AgreementUiState.Loading -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        FreeText(
                            text = stringResource(R.string.user_agreement_loading),
                            style = FreeUI.textStyles.bodyM,
                            color = colors.labelSecondary,
                        )
                    }
                }
                AgreementUiState.Failed -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(horizontal = 24.dp),
                        ) {
                            FreeText(
                                text = stringResource(R.string.user_agreement_load_failed),
                                style = FreeUI.textStyles.bodyM,
                                color = colors.labelSecondary,
                                textAlign = TextAlign.Center,
                            )
                            Spacer(Modifier.height(12.dp))
                            AgreementActionButton(
                                text = stringResource(R.string.user_agreement_retry_action),
                                onClick = { reloadToken += 1 },
                                modifier = Modifier.width(140.dp),
                            )
                        }
                    }
                }
                is AgreementUiState.Loaded -> {
                    // 与「更新记录」同一套排版：章节标题 + 一张圆角卡片，条目带序号列。
                    // 只把滚动偏移交给 derivedStateOf 读取：滚动时不会逐帧重组整页内容。
                    val sections = remember(state.blocks) { agreementSections(state.blocks) }
                    Column(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .verticalScroll(scrollState),
                    ) {
                        // 内层节点不受滚动视口高度约束，测得的才是正文完整高度。
                        Column(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .onSizeChanged { contentHeight = it.height },
                        ) {
                            sections.forEach { section ->
                                section.heading?.let { heading -> SectionTitle(text = heading) }
                                SettingsGroup {
                                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                                        section.paragraphs.forEachIndexed { index, paragraph ->
                                            if (index > 0) Spacer(Modifier.height(10.dp))
                                            AgreementParagraph(paragraph)
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                        }
                    }
                }
            }
        }

        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 12.dp),
        ) {
            if (loadedBlocks != null && !canAgree) {
                FreeText(
                    text = stringResource(R.string.user_agreement_scroll_hint),
                    style = FreeUI.textStyles.bodyS,
                    color = colors.labelSecondary,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    textAlign = TextAlign.Center,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AgreementActionButton(
                    text = stringResource(R.string.user_agreement_decline_action),
                    onClick = onDecline,
                    modifier = Modifier.weight(1f),
                )
                AgreementActionButton(
                    text = stringResource(R.string.user_agreement_agree_action),
                    onClick = onAgree,
                    modifier = Modifier.weight(1f),
                    enabled = canAgree,
                    primary = true,
                    disabledStateDescription =
                        stringResource(R.string.user_agreement_agree_disabled_a11y),
                )
            }
        }
    }
}

/** 协议的一个章节：标题为空表示正文开头那段没有章节的引导语。 */
private data class AgreementSection(val heading: String?, val paragraphs: List<String>)

/** 把解析结果按章节标题切成若干段，供排版成「标题 + 卡片」。 */
private fun agreementSections(blocks: List<AgreementBlock>): List<AgreementSection> {
    val sections = ArrayList<AgreementSection>()
    var heading: String? = null
    val paragraphs = ArrayList<String>()
    for (block in blocks) {
        if (block.heading) {
            if (heading != null || paragraphs.isNotEmpty()) {
                sections.add(AgreementSection(heading, paragraphs.toList()))
            }
            heading = block.text
            paragraphs.clear()
        } else {
            paragraphs.add(block.text)
        }
    }
    if (heading != null || paragraphs.isNotEmpty()) {
        sections.add(AgreementSection(heading, paragraphs.toList()))
    }
    return sections
}

/** 条款序号前缀：「1.」「2、」这种。 */
private val AGREEMENT_NUMBER = Regex("^(\\d+)[.、]\\s*")

/** 一条正文：带序号的排成「序号列 + 正文」，没有序号的整段排版。 */
@Composable
private fun AgreementParagraph(text: String) {
    val colors = FreeUI.colors
    val match = AGREEMENT_NUMBER.find(text)
    if (match == null) {
        FreeText(
            text = text,
            style = FreeUI.textStyles.bodyM,
            color = colors.labelPrimary,
            lineHeight = 22.sp,
        )
        return
    }
    Row(verticalAlignment = Alignment.Top) {
        FreeText(
            text = match.groupValues[1] + ".",
            modifier = Modifier.width(20.dp),
            style = FreeUI.textStyles.bodyS,
            color = colors.labelSecondary,
        )
        FreeText(
            text = text.substring(match.range.last + 1),
            modifier = Modifier.weight(1f),
            style = FreeUI.textStyles.bodyM,
            color = colors.labelPrimary,
            lineHeight = 22.sp,
        )
    }
}

/**
 * 协议页操作按钮：等宽 48dp 高。「同意」主按钮禁用时整块转为灰色并带无障碍禁用语义，
 * 与可用状态有明确区分。
 */
@Composable
private fun AgreementActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    primary: Boolean = false,
    disabledStateDescription: String? = null,
) {
    val colors = FreeUI.colors
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val background =
        when {
            primary && enabled -> colors.primary
            primary -> colors.switchOff
            else -> Color.Transparent
        }
    val pressedOverlay by
        animateColorAsState(
            targetValue =
                when {
                    !enabled || !pressed -> Color.Transparent
                    primary -> colors.onPrimary.copy(alpha = 0.12f)
                    else -> colors.labelPrimary.copy(alpha = 0.06f)
                },
            label = "agreement-button-press",
        )
    val contentColor =
        when {
            primary && enabled -> colors.onPrimary
            primary -> colors.labelSecondary
            enabled -> colors.labelSecondary
            else -> colors.disabledNeutral
        }
    val lockedHint = disabledStateDescription.orEmpty()
    Box(
        modifier =
            modifier
                .height(48.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(background)
                .background(pressedOverlay)
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    enabled = enabled,
                    role = Role.Button,
                    onClick = onClick,
                )
                .semantics {
                    if (!enabled) {
                        disabled()
                        if (lockedHint.isNotEmpty()) stateDescription = lockedHint
                    }
                },
        contentAlignment = Alignment.Center,
    ) {
        FreeText(text = text, style = FreeUI.textStyles.bodyM, color = contentColor)
    }
}
