package io.github.hoerire.free.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.hoerire.free.R
import io.github.hoerire.free.ui.shell.LocalFreeTabBarVisibility
import io.github.hoerire.free.theme.FreeTokens
import io.github.hoerire.free.theme.FreeUI
import io.github.hoerire.free.theme.FreeText
import io.github.hoerire.free.theme.FreeIconSpec
import io.github.hoerire.free.theme.FreeIcon
import io.github.hoerire.free.theme.FreeVectorIcon
import androidx.compose.foundation.Image
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import io.github.hoerire.free.apps.SelectableEntry
import io.github.hoerire.free.theme.AppEntryIconShape

/**
 * 设置界面的公共部件，全部落在自研组件（FreeKit）与主题令牌（[FreeUI]）的语义上。
 *
 * 页面骨架、分组、行与控件在这里一次性定义，各页面只组合这些部件；
 * 换外观或调间距时不必逐页修改。
 *
 * **列表一律不画分割线**（产品要求）：分组用 [FreeCard] + 普通 `Column`，
 * 不使用会自动绘制行间分隔线的列表组件，
 * 各行之间的界面区隔靠卡片底色与行内边距表达。
 */

/** 顶栏高度：小标题栏。 */
private val SmallTopBarHeight = 56.dp

/** 首页大标题栏高度。 */
private val LargeTopBarHeight = 68.dp

/**
 * 页面顶栏：不透明、不参与模糊。
 *
 * 内容在它下面滚动，所以列表用 contentPadding 让出「状态栏 + 顶栏」的高度，
 * 顶栏自身占位由 [statusBarsPadding] 补偿。
 */
@Composable
private fun PageTopBar(
    title: String,
    subtitle: String?,
    onBack: (() -> Unit)?,
    onTitleClick: (() -> Unit)?,
    titleClickLabel: String?,
    large: Boolean,
) {
    val height = if (large) LargeTopBarHeight else SmallTopBarHeight
    // 标题点击（仅首页大标题传入）：无按压态，保留无障碍动作标签与按钮角色。
    val titleClickModifier =
        if (onTitleClick != null) {
            Modifier.clickable(
                interactionSource = null,
                indication = null,
                onClickLabel = titleClickLabel,
                role = Role.Button,
                onClick = onTitleClick,
            )
        } else {
            Modifier
        }
    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(FreeUI.colors.background)
                .statusBarsPadding()
                .height(height),
    ) {
        // 标题整行居中（产品要求）：返回按钮单独贴左边，标题按整屏宽度居中，
        // 有返回键时给两侧留出同样的空间，避免长标题压到按钮上。
        val sideInset = if (onBack != null) 56.dp else 16.dp
        Column(
            modifier = Modifier.fillMaxSize().then(titleClickModifier).padding(horizontal = sideInset),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            FreeText(
                text = title,
                modifier = Modifier.fillMaxWidth(),
                style = if (large) FreeUI.textStyles.pageTitle else FreeUI.textStyles.barTitle,
                color = FreeUI.colors.labelPrimary,
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
            if (!subtitle.isNullOrEmpty()) {
                FreeText(
                    text = subtitle,
                    modifier = Modifier.fillMaxWidth(),
                    style = TextStyle(fontSize = 12.sp),
                    color = FreeUI.colors.labelSecondary,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                )
            }
        }
        if (onBack != null) {
            Box(modifier = Modifier.align(Alignment.CenterStart).padding(start = 8.dp)) {
                BackButton(onBack)
            }
        }
    }
}

/** 所有设置页共用的骨架：不透明页面 + 铺满的列表 + 浮在顶部的标题栏。 */
@Composable
private fun PageScaffold(
    title: String,
    subtitle: String?,
    onBack: (() -> Unit)?,
    large: Boolean,
    onTitleClick: (() -> Unit)? = null,
    titleClickLabel: String? = null,
    overlay: @Composable () -> Unit,
    content: LazyListScope.() -> Unit,
) {
    val barHeight = if (large) LargeTopBarHeight else SmallTopBarHeight
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    // 列表滚动位置用显式保存键：不随页面骨架的源码位置变化，后续拆分页面文件也能恢复。
    // 每个页面各自处在独立的 SaveableStateProvider 作用域内，该键不会跨页冲突；
    // 带下划线前缀，不与自动生成的位置键（三十六进制）重名。
    val listState =
        rememberSaveable(key = "page_list_state", saver = LazyListState.Saver) {
            LazyListState()
        }
    AutoHideTabBarOnScroll(listState)
    Box(modifier = Modifier.fillMaxSize().background(FreeUI.colors.background)) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding =
                PaddingValues(
                    top = statusTop + barHeight,
                    bottom =
                        FreeTokens.tabBarHeight +
                            FreeTokens.pageHorizontal * 2 +
                            FreeTokens.bottomPadding +
                            navBottom,
                ),
            verticalArrangement = Arrangement.spacedBy(FreeTokens.itemGap),
        ) {
            content()
        }
        PageTopBar(
            title = title,
            subtitle = subtitle,
            onBack = onBack,
            onTitleClick = onTitleClick,
            titleClickLabel = titleClickLabel,
            large = large,
        )
        overlay()
    }
}

/** 滚动多少距离才切换一次底栏显隐：太小会被手指的细微抖动来回触发。 */
private val TabBarScrollThreshold = 8.dp

/**
 * 列表往上滚时收起悬浮底栏，往回滚或回到顶部时放出。
 *
 * 只看第一个可见项的位置变化：手指拖动和惯性滑动都落到同一份 [LazyListState] 上，
 * 不依赖嵌套滚动的正负号约定；位置没变的帧（到顶/到底、布局重排）不算方向，
 * 避免底栏来回闪。累计到 [TabBarScrollThreshold] 才切换，防止轻微抖动反复开关。
 */
@Composable
private fun AutoHideTabBarOnScroll(listState: LazyListState) {
    val tabBar = LocalFreeTabBarVisibility.current ?: return
    val threshold = with(LocalDensity.current) { TabBarScrollThreshold.toPx() }
    LaunchedEffect(listState, tabBar) {
        var lastIndex = listState.firstVisibleItemIndex
        var lastOffset = listState.firstVisibleItemScrollOffset
        var accumulated = 0f
        snapshotFlow {
            Triple(
                listState.firstVisibleItemIndex,
                listState.firstVisibleItemScrollOffset,
                listState.isScrollInProgress,
            )
        }.collect { (index, offset, scrolling) ->
            if (scrolling) {
                // 跨越一项时 offset 会重置，直接将方向视为一次完整阈值，不参考具体数值。
                val step =
                    when {
                        index > lastIndex -> threshold
                        index < lastIndex -> -threshold
                        else -> (offset - lastOffset).toFloat()
                    }
                when {
                    // 回到顶部：后面没有被遮挡的内容，底栏必须回来。
                    index == 0 && offset == 0 -> {
                        accumulated = 0f
                        tabBar.show()
                    }
                    step > 0f -> {
                        accumulated = (accumulated + step).coerceAtMost(threshold)
                        if (accumulated >= threshold) {
                            accumulated = 0f
                            tabBar.hide()
                        }
                    }
                    step < 0f -> {
                        accumulated = (accumulated + step).coerceAtLeast(-threshold)
                        if (accumulated <= -threshold) {
                            accumulated = 0f
                            tabBar.show()
                        }
                    }
                }
            }
            lastIndex = index
            lastOffset = offset
        }
    }
}

/** 设置页骨架：小标题顶栏 + 返回按钮 + 列表页面。 */
@Composable
internal fun SettingsPage(
    title: String,
    onBack: () -> Unit,
    /** 一级标签的根页没有上级：不显示返回箭头。 */
    showBack: Boolean = true,
    subtitle: String? = null,
    /** 压在列表上方的浮层（例如首页的更新提示）：默认没有。 */
    overlay: @Composable () -> Unit = {},
    content: LazyListScope.() -> Unit,
) {
    PageScaffold(
        title = title,
        subtitle = subtitle,
        onBack = if (showBack) onBack else null,
        large = false,
        overlay = overlay,
        content = content,
    )
}

/** 首页骨架：大标题顶栏（无返回按钮）+ 列表页面。 */
@Composable
internal fun HomeScaffold(
    title: String,
    overlay: @Composable () -> Unit = {},
    /** 首页标题点击（仅首页传入）：用于打开重启系统界面确认弹窗。 */
    onTitleClick: (() -> Unit)? = null,
    titleClickLabel: String? = null,
    content: LazyListScope.() -> Unit,
) {
    PageScaffold(
        title = title,
        subtitle = null,
        onBack = null,
        large = true,
        onTitleClick = onTitleClick,
        titleClickLabel = titleClickLabel,
        overlay = overlay,
        content = content,
    )
}

/** 分组容器：一页里的若干行共用一个圆角底板。 */
@Composable
internal fun SettingsGroup(
    modifier: Modifier = Modifier,
    /** 是否绘制卡片底色；嵌在弹窗等已有表面的容器里时关掉，避免多出一层色块。 */
    framed: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (framed) {
        FreeCard(modifier = modifier.fillMaxWidth().padding(horizontal = FreeTokens.pageHorizontal)) {
            Column { content() }
        }
    } else {
        Column(modifier = modifier.fillMaxWidth()) { content() }
    }
}

/** 分组标题。 */
@Composable
internal fun SectionTitle(text: String) {
    FreeCategoryTitle(text = text)
}

/** 行首图标：用模块自己的矢量图，不依赖第三方图标字体。 */
@Composable
internal fun PreferenceIcon(icon: FreeIconSpec, enabled: Boolean = true) {
    FreeIcon(
        spec = icon,
        contentDescription = null,
        modifier = Modifier.size(22.dp),
        tint =
            if (enabled) {
                FreeUI.colors.primary
            } else {
                FreeUI.colors.labelTertiary
            },
    )
}

/** 行首图标：随包分发的 drawable 版本。 */
@Composable
internal fun PreferenceVectorIcon(@androidx.annotation.DrawableRes resId: Int, enabled: Boolean = true) {
    FreeVectorIcon(
        resId = resId,
        contentDescription = null,
        modifier = Modifier.size(22.dp),
        tint =
            if (enabled) {
                FreeUI.colors.primary
            } else {
                FreeUI.colors.labelTertiary
            },
    )
}

/** 返回按钮。 */
@Composable
internal fun BackButton(onBack: () -> Unit) {
    FreeIconButton(onClick = onBack) {
        FreeIcon(
            spec = FreeIcons.ArrowBack,
            contentDescription = stringResource(R.string.back_action),
            modifier = Modifier.size(22.dp),
            tint = FreeUI.colors.labelPrimary,
        )
    }
}

/** 开关行。 */
@Composable
internal fun SwitchPreference(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    title: String,
    summary: String? = null,
    enabled: Boolean = true,
    startAction: (@Composable () -> Unit)? = null,
    /** 保留参数：自研列表不画行间分割线，值被忽略。 */
    @Suppress("UNUSED_PARAMETER") showTopSeparator: Boolean = false,
) {
    FreeRow(
        title = title,
        summary = summary,
        startAction = startAction,
        enabled = enabled,
        endActions = {
            FreeSwitch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                enabled = enabled,
            )
        },
    )
}

/** 可点进二级页的行。 */
@Composable
internal fun ArrowPreference(
    title: String,
    summary: String? = null,
    onClick: () -> Unit,
    enabled: Boolean = true,
    startAction: (@Composable () -> Unit)? = null,
    /** 保留参数：自研列表不画行间分割线，值被忽略。 */
    @Suppress("UNUSED_PARAMETER") showTopSeparator: Boolean = false,
) {
    FreeRow(
        title = title,
        summary = summary,
        startAction = startAction,
        onClick = onClick,
        enabled = enabled,
        showChevron = true,
    )
}

/** 只有文字与可选尾部的行。 */
@Composable
internal fun BasicComponent(
    title: String,
    summary: String? = null,
    startAction: (@Composable () -> Unit)? = null,
    endActions: (@Composable androidx.compose.foundation.layout.RowScope.() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    /** 保留参数：自研列表不画行间分割线，值被忽略。 */
    @Suppress("UNUSED_PARAMETER") showTopSeparator: Boolean = false,
) {
    FreeRow(
        title = title,
        summary = summary,
        startAction = startAction,
        endActions = { endActions?.invoke(this) },
        onClick = onClick,
        enabled = enabled,
    )
}

/** 数值滑条行：标题、说明、滑条与右侧当前值。 */
@Composable
internal fun SliderRow(
    title: String,
    summary: String? = null,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    valueText: String,
    icon: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
    /** 保留参数：自研列表不画行间分割线，值被忽略。 */
    @Suppress("UNUSED_PARAMETER") showTopSeparator: Boolean = false,
) {
    // 数值交给组件的 valueText：自研滑条行按固定宽度排版行尾数值，
    // 拖动时列宽不再随「9 dp」与「200 dp」的宽度差变化，标题列不会重新折行、行高也不会跳。
    FreeSliderRow(
        title = title,
        summary = summary,
        value = value,
        valueRange = valueRange,
        onValueChange = onValueChange,
        onValueChangeFinished = onValueChangeFinished,
        valueText = valueText,
        startAction = icon,
        enabled = enabled,
    )
}

/**
 * 选项行：点击后由自研组件弹出底部单选面板。
 *
 * 副标题固定显示当前选中的选项，而不是泛泛的说明文字：
 * 这类行的用途是随时确认「当前选中项」；说明文字在需要时可进列表查看。
 */
@Composable
internal fun <T> ListChoicePreference(
    title: String,
    icon: (@Composable () -> Unit)? = null,
    selected: T,
    values: List<T>,
    valueText: @Composable (T) -> String,
    onSelected: (T) -> Unit,
    enabled: Boolean = true,
    /**
     * 是否在标题下再显示一次当前选中项。
     *
     * 右侧值区本已显示当前选中项；对「值本身就很短」的行（如生效位置）重复一次
     * 只是多出一行灰字，这类场景传 false。
     */
    showSummary: Boolean = true,
    /**
     * 标题下的一行说明文字；传了就不再显示选中项（右侧值区本来就有）。
     *
     * 用于「该行作用需要展开解释」的场景，例如手势类选项。
     */
    description: String? = null,
    /** 保留参数：自研列表不画行间分割线，值被忽略。 */
    @Suppress("UNUSED_PARAMETER") showTopSeparator: Boolean = false,
) {
    val labels = values.map { valueText(it) }
    val selectedIndex = values.indexOf(selected)
    FreeListChoiceRow(
        title = title,
        summary = description ?: if (showSummary) labels.getOrNull(selectedIndex) else null,
        labels = labels,
        selectedIndex = selectedIndex,
        startAction = icon,
        onSelected = { index -> values.getOrNull(index)?.let(onSelected) },
        enabled = enabled,
    )
}

/**
 * 应用行的统一外观：图标 + 名称 + 包名，尾部由调用方决定（已添加勾 / 移除横杠）。
 *
 * 「排除列表」「禁用浮窗」「自动贴边」「状态滚动过滤」「气泡通知」「小窗场景排除」
 * 这些页面的应用列表都走这一套，避免每处各画一种图标尺寸或标记样式。
 */
@Composable
internal fun AppEntryRow(
    title: String,
    packageName: String,
    entry: SelectableEntry? = null,
    /** 没有 SelectableEntry 时（例如分身）直接给图标。 */
    icon: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    added: Boolean = false,
    /** 已选中时的尾部标记：默认一个蓝色对勾；选中列表需显示「移除」时传 false 并给 [trailing]。 */
    trailing: (@Composable () -> Unit)? = null,
) {
    BasicComponent(
        title = title,
        summary = packageName,
        startAction = icon ?: { AppEntryIcon(entry) },
        endActions =
            when {
                trailing != null -> {
                    { trailing() }
                }
                added -> {
                    { AppEntryAddedMark() }
                }
                else -> null
            },
        onClick = onClick,
        enabled = enabled,
    )
}


/** 应用图标：列表里统一 32dp，右侧留 6dp 与文字隔开。 */
@Composable
internal fun AppEntryIcon(entry: SelectableEntry?) {
    if (entry == null) return
    Image(
        bitmap = entry.glyph.asImageBitmap(),
        contentDescription = null,
        modifier = Modifier.padding(end = 6.dp).size(32.dp).clip(AppEntryIconShape),
    )
}

/** 位图图标（分身等场景）：与 [AppEntryIcon] 同一尺寸、留白与圆角。 */
@Composable
internal fun AppEntryBitmapIcon(bitmap: android.graphics.Bitmap?) {
    if (bitmap == null) return
    Image(
        bitmap = bitmap.asImageBitmap(),
        contentDescription = null,
        modifier = Modifier.padding(end = 6.dp).size(32.dp).clip(AppEntryIconShape),
    )
}

/** 已经加入名单的标记：蓝色对勾，所有选择列表共用。 */
@Composable
internal fun AppEntryAddedMark() {
    FreeIcon(
        spec = FreeIcons.Check,
        contentDescription = null,
        modifier = Modifier.size(20.dp),
        tint = FreeUI.colors.primary,
    )
}

/**
 * 名单里的「移除」按钮：统一为 32dp 点击区 + 20dp 灰色横杠，不用红底圆钮。
 *
 * 排除列表、滚动通知的过滤列表、气泡通知、底角应用这批页面的移除按钮全部走这一处。
 */
@Composable
internal fun AppEntryRemoveButton(
    contentDescription: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Box(
        modifier =
            Modifier
                .size(32.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    enabled = enabled,
                    onClick = onClick,
                ),
        contentAlignment = Alignment.Center,
    ) {
        FreeIcon(
            spec = FreeIcons.Remove,
            contentDescription = contentDescription,
            modifier = Modifier.size(20.dp),
            tint = FreeUI.colors.labelSecondary,
        )
    }
}

/**
 * 系统 / 版本不支持提示行：沿用设置行的图标 + 标题 + 说明布局，标题用错误色突出。
 * 直接放在所在 SettingsGroup 的最前面，跟着分组一起滚动。
 */
@Composable
internal fun SupportNoticeRow(
    title: String,
    summary: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FreeIcon(
            spec = FreeIcons.Info,
            contentDescription = null,
            modifier = Modifier.size(22.dp),
            tint = FreeUI.colors.error,
        )
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            FreeText(text = title, style = FreeUI.textStyles.rowTitle, color = FreeUI.colors.error)
            Spacer(Modifier.height(2.dp))
            FreeText(
                text = summary,
                style = FreeUI.textStyles.bodyS,
                color = FreeUI.colors.labelSecondary,
            )
        }
    }
}
